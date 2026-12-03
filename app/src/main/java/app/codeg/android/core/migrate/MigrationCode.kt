package app.codeg.android.core.migrate

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.DataFormatException
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * 批v174 QR migration — the full-phone handoff code. One QR on the old phone
 * carries servers (with tokens) + inbox cards + whitelisted appearance/behavior
 * settings; the new phone scans it (M2) and imports after a preview.
 *
 * Plaintext by design (owner decision): the servers are Tailscale-only URLs, so
 * a code captured by a device outside the tailnet can't reach anything, and the
 * 60s auto-hide on the display screen is the only exposure window. Passwords /
 * chunked QRs / LAN transfer were evaluated and dropped — one QR must be enough
 * (measured worst case ~1.5KB base64url against a 2331-byte v40-M ceiling).
 *
 * Same-family format as the clipboard ConfigSync payload but versioned
 * separately: `codeg-migrate://v2` for the handoff, `codeg-connect://v1` for
 * the per-server quick-connect code (M3).
 */

@Serializable
data class MigrateServer(
    val server_id: String,
    val name: String,
    val base_url: String,
    val token: String,
    val visible: Boolean = true,
    val include_in_all: Boolean = true,
)

/** Inbox card for migration. Attachments are intentionally absent — they live in
 *  app-private storage and are uploaded at dispatch time, so they can't travel
 *  in a QR; the exporter reports how many were dropped. */
@Serializable
data class MigrateIdea(
    val id: String,
    val title: String,
    val description: String = "",
    val created_at: Long = 0,
    val updated_at: Long = 0,
    val source_server_id: String? = null,
    val source_project_id: Int? = null,
    val source_session_id: String? = null,
)

@Serializable
data class MigratePayload(
    val format: String = MigrationCode.MIGRATE_FORMAT,
    val schema_version: Int = 2,
    val exported_at: Long,
    val servers: List<MigrateServer> = emptyList(),
    val inbox: List<MigrateIdea> = emptyList(),
    /** Whitelisted, type-tagged settings from [AppSettingsStore.exportSyncable] —
     *  keys are the DataStore preference names, values are "b:1"/"i:3"/"f:1.2"/"s:dark". */
    val settings: Map<String, String> = emptyMap(),
)

@Serializable
data class ConnectPayload(
    val format: String = MigrationCode.CONNECT_FORMAT,
    val schema_version: Int = 1,
    val server_id: String,
    val name: String,
    val base_url: String,
    val token: String,
    val visible: Boolean = true,
    val include_in_all: Boolean = true,
)

object MigrationCode {
    const val MIGRATE_FORMAT = "codeg-mobile-migrate"
    const val CONNECT_FORMAT = "codeg-mobile-connect"
    const val MIGRATE_PREFIX = "codeg-migrate://v2?d="
    const val CONNECT_PREFIX = "codeg-connect://v1?d="

    /** Same caps as the clipboard sync (preview 200-server cap) and the inbox's
     *  own export ceiling. */
    const val MAX_SERVERS = 200
    const val MAX_INBOX = 200
    const val MAX_SETTINGS_ENTRIES = 128

    /** base64url without padding — the `-`/`_` alphabet survives a URI query
     *  value and a QR byte-mode payload with no escaping. */
    private val b64url = Base64.getUrlEncoder().withoutPadding()
    private val b64urlDecode = Base64.getUrlDecoder()

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val codeBody = Regex("[A-Za-z0-9_-]+")

    /** Old phone → QR string. Deflate + base64url keeps a full handoff well
     *  under one v40 QR (measured 14.1KB raw → ~1.5KB). */
    fun encodeMigrate(payload: MigratePayload): String =
        MIGRATE_PREFIX + b64url.encodeToString(deflate(json.encodeToString(MigratePayload.serializer(), payload).toByteArray(Charsets.UTF_8)))

    fun decodeMigrate(code: String): MigratePayload {
        val raw = inflate(bodyAfterPrefix(code, MIGRATE_PREFIX)).decodeToString()
        val payload = json.decodeFromString(MigratePayload.serializer(), raw)
        require(payload.format == MIGRATE_FORMAT) { "wrong format: ${payload.format}" }
        require(payload.servers.size <= MAX_SERVERS) { "too many servers" }
        require(payload.inbox.size <= MAX_INBOX) { "too many inbox cards" }
        require(payload.settings.size <= MAX_SETTINGS_ENTRIES) { "too many settings" }
        return payload
    }

    /** Per-server quick-connect code (M3): tiny (~116B), so no compression —
     *  scanning tolerates low-EC codes better than dense ones. */
    fun encodeConnect(payload: ConnectPayload): String =
        CONNECT_PREFIX + b64url.encodeToString(json.encodeToString(ConnectPayload.serializer(), payload).toByteArray(Charsets.UTF_8))

    fun decodeConnect(code: String): ConnectPayload {
        // bodyAfterPrefix already base64url-decodes (connect codes are not
        // compressed — a second decode here would feed raw JSON bytes into the
        // b64 alphabet and throw on the first `{`).
        val raw = bodyAfterPrefix(code, CONNECT_PREFIX).decodeToString()
        val payload = json.decodeFromString(ConnectPayload.serializer(), raw)
        require(payload.format == CONNECT_FORMAT) { "wrong format: ${payload.format}" }
        return payload
    }

    /** Strips the fixed prefix, then validates the remainder is pure base64url —
     *  a scanner can hand us any text; fail with a single clear error instead of
     *  letting malformed bytes explode deep inside the inflater. */
    private fun bodyAfterPrefix(code: String, prefix: String): ByteArray {
        if (!code.startsWith(prefix)) throw IllegalArgumentException("not a codeg QR code")
        val body = code.substring(prefix.length)
        if (!codeBody.matches(body)) throw IllegalArgumentException("corrupt code body")
        return b64urlDecode.decode(body)
    }

    private fun deflate(bytes: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.BEST_COMPRESSION, false)
        val out = ByteArrayOutputStream(bytes.size / 2 + 64)
        try {
            deflater.setInput(bytes)
            deflater.finish()
            val buf = ByteArray(8192)
            while (!deflater.finished()) {
                out.write(buf, 0, deflater.deflate(buf))
            }
        } finally {
            deflater.end()
        }
        return out.toByteArray()
    }

    private fun inflate(bytes: ByteArray): ByteArray {
        val inflater = Inflater()
        val out = ByteArrayOutputStream(bytes.size * 8 + 64)
        try {
            inflater.setInput(bytes)
            val buf = ByteArray(8192)
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n == 0 && inflater.needsInput()) {
                    throw DataFormatException("truncated stream")
                }
                out.write(buf, 0, n)
            }
        } catch (e: DataFormatException) {
            throw IllegalArgumentException("corrupt migration code", e)
        } finally {
            inflater.end()
        }
        return out.toByteArray()
    }
}
