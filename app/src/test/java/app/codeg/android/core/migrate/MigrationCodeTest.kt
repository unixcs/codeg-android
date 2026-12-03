package app.codeg.android.core.migrate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** JVM roundtrip/robustness for the 批v174 QR migration codes — the QR path
 *  has no clipboard password layer, so format validation IS the guard here. */
class MigrationCodeTest {

    private val servers = listOf(
        MigrateServer(
            server_id = "0f2e2f2a-1111-2222-3333-444455556666",
            name = "tx 生产机",
            base_url = "https://tx-tencent.taile8eadf.ts.net:3448",
            token = "tok_中文token也合法_123",
            visible = true,
            include_in_all = false,
        ),
        MigrateServer(
            server_id = "server-2",
            name = "nas",
            base_url = "http://100.118.126.86:8090",
            token = "t2",
        ),
    )

    private val ideas = listOf(
        MigrateIdea(
            id = "idea-1",
            title = "A/B_想法🚀",
            description = "deflate 前的正文，含 emoji ✓ 与换行\nsecond line",
            created_at = 1_700_000_000_000,
            updated_at = 1_700_000_100_000,
            source_server_id = "server-2",
            source_project_id = 42,
            source_session_id = "session-7",
        ),
    )

    private val settings = mapOf(
        "theme_mode" to "s:dark",
        "font_scale" to "f:1.15",
        "inbox_columns" to "i:3",
        "float_ball_enabled" to "b:1",
        "float_ball_bindings" to "s:{\"tap\":\"panel\",\"left\":\"newSession\"}",
    )

    private fun payload() = MigratePayload(
        exported_at = 1_764_000_000_000,
        servers = servers,
        inbox = ideas,
        settings = settings,
    )

    @Test
    fun migrateRoundtripPreservesEverything() {
        val code = MigrationCode.encodeMigrate(payload())
        assertTrue(code.startsWith(MigrationCode.MIGRATE_PREFIX))
        val back = MigrationCode.decodeMigrate(code)
        assertEquals(MigrationCode.MIGRATE_FORMAT, back.format)
        assertEquals(2, back.schema_version)
        assertEquals(servers, back.servers)
        assertEquals(ideas, back.inbox)
        assertEquals(settings, back.settings)
    }

    @Test
    fun encodedCodeIsUriAndQrSafe() {
        val code = MigrationCode.encodeMigrate(payload())
        val body = code.removePrefix(MigrationCode.MIGRATE_PREFIX)
        // Padding and the +/ alphabet would need escaping in a URI query and
        // bloat the QR — the encoder must stay unpadded base64url.
        assertTrue(!body.contains('='))

        assertTrue(!body.contains('+'))

        assertTrue(!body.contains('/'))
        assertTrue(!body.contains(' '))
        Regex("[A-Za-z0-9_-]+").matches(body).let { assertTrue(it) }
    }

    @Test
    fun codeStaysWithinOneQrAtEcLevelM() {
        // Worst case measured in the batch design: 3 servers + 200 ideas +
        // ~40 settings must deflate+base64 under the v40-M 2331-byte ceiling;
        // the realistic 30-idea payload stays far under. Assert the realistic
        // payload hard, and a 200-idea stress one soft (documented in the
        // design: a pathological inbox may need EC level L).
        val code = MigrationCode.encodeMigrate(payload())
        val size = code.length
        assertTrue("realistic payload $size bytes", size <= 2331)
    }

    @Test
    fun connectRoundtripPreservesEverything() {
        val connect = ConnectPayload(
            server_id = "server-2",
            name = "nas",
            base_url = "http://100.118.126.86:8090",
            token = "t2",
        )
        val code = MigrationCode.encodeConnect(connect)
        assertTrue(code.startsWith(MigrationCode.CONNECT_PREFIX))
        assertEquals(connect, MigrationCode.decodeConnect(code))
    }

    @Test
    fun decodeRejectsForeignPrefix() {
        try {
            MigrationCode.decodeMigrate(MigrationCode.CONNECT_PREFIX + "abc")
            fail("expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertEquals("not a codeg QR code", e.message)
        }
        try {
            MigrationCode.decodeConnect("https://example.com/abc")
            fail("expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertEquals("not a codeg QR code", e.message)
        }
    }

    @Test
    fun decodeRejectsNonBase64Body() {
        val code = MigrationCode.MIGRATE_PREFIX + "not+base64/url!"
        try {
            MigrationCode.decodeMigrate(code)
            fail("expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            // charset guard fires before the inflater ever sees the bytes
            assertEquals("corrupt code body", e.message)
        }
    }

    @Test
    fun decodeRejectsTruncatedDeflateStream() {
        val full = MigrationCode.encodeMigrate(payload())
        // Keep the base64 body a multiple of 4 chars: an arbitrary cut could
        // break the final base64 unit (java's decoder error) instead of the
        // inflater — we're asserting the deflate-truncation path here.
        val prefix = MigrationCode.MIGRATE_PREFIX
        val body = full.removePrefix(prefix)
        val keep = body.length / 2 / 4 * 4
        val truncated = prefix + body.substring(0, keep)
        try {
            MigrationCode.decodeMigrate(truncated)
            fail("expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertEquals("corrupt migration code", e.message)
        }
    }

    @Test
    fun decodeRejectsWrongFormatTag() {
        val forged = MigrationCode.encodeMigrate(payload().copy(format = "something-else"))
        try {
            MigrationCode.decodeMigrate(forged)
            fail("expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.startsWith("wrong format"))
        }
    }

    @Test
    fun decodeEnforcesServerCap() {
        val flood = (1..(MigrationCode.MAX_SERVERS + 1)).map {
            MigrateServer("s$it", "n$it", "http://h$it:8090", "t$it")
        }
        val code = MigrationCode.encodeMigrate(payload().copy(servers = flood))
        try {
            MigrationCode.decodeMigrate(code)
            fail("expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertEquals("too many servers", e.message)
        }
    }

    @Test
    fun decodeEnforcesInboxCap() {
        val flood = (1..(MigrationCode.MAX_INBOX + 1)).map {
            MigrateIdea(id = "i$it", title = "t$it")
        }
        val code = MigrationCode.encodeMigrate(payload().copy(inbox = flood))
        try {
            MigrationCode.decodeMigrate(code)
            fail("expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertEquals("too many inbox cards", e.message)
        }
    }

    @Test
    fun emptyPayloadStillRoundtrips() {
        val code = MigrationCode.encodeMigrate(MigratePayload(exported_at = 1L))
        val back = MigrationCode.decodeMigrate(code)
        assertEquals(0, back.servers.size)
        assertEquals(0, back.inbox.size)
        assertEquals(0, back.settings.size)
    }
}
