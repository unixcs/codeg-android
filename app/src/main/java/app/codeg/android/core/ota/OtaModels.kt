package app.codeg.android.core.ota

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * 批v208 OTA 自更新（方案 A，纯 App 侧）— pure models + parsing. No Android
 * imports, so every decision here is JVM-unit-testable (OtaModelsTest).
 *
 * Version discovery compares the fork release serial (`fengx.N`, monotonically
 * incremented per release, same discipline as versionCode) rather than raw
 * strings — release names carry suffixes (`-legacy`) and the `v` tag prefix.
 */
@Serializable
data class GitHubAsset(
    val name: String,
    @SerialName("browser_download_url") val url: String,
    val size: Long = 0,
)

@Serializable
data class GitHubRelease(
    @SerialName("tag_name") val tagName: String,
    val body: String = "",
    @SerialName("published_at") val publishedAt: String? = null,
    val assets: List<GitHubAsset> = emptyList(),
)

/** A release resolved down to the two assets THIS app flavor cares about. */
data class OtaRelease(
    /** Raw GitHub tag, e.g. `v1.0.1-fengx.66`. */
    val tag: String,
    /** Release notes body (CHANGELOG section, fengx.54+). */
    val notes: String,
    val apkUrl: String,
    val apkName: String,
    val sha256Url: String?,
    val sizeBytes: Long,
)

object OtaModels {

    /** Matches the fork serial in `v1.0.1-fengx.66` / `1.0.1-fengx.66-legacy`. */
    private val SERIAL = Regex("""fengx\.(\d+)""")

    /**
     * Extract the release serial from a tag or version name. Returns null when
     * the string carries no recognizable serial (never a reason to update).
     */
    fun releaseSerial(raw: String): Int? =
        SERIAL.find(raw.trim())?.groupValues?.get(1)?.toIntOrNull()

    /**
     * Is [candidate] (a tag from GitHub) newer than the running version?
     * Conservative by construction: an update is only claimed when BOTH sides
     * parse to serials and the candidate's is strictly greater — anything
     * malformed, exotic or merely different answers false. Serial comparison
     * is equivalent to versionCode comparison (both increment +1 per release,
     * SOP §一) without having to read the APK header.
     */
    fun isNewer(currentVersionName: String, candidateTag: String): Boolean {
        val cur = releaseSerial(currentVersionName) ?: return false
        val cand = releaseSerial(candidateTag) ?: return false
        return cand > cur
    }

    /**
     * Pick this flavor's APK (modern ships `codeg-android-<tag>.apk`, legacy
     * `codeg-android-<tag>-legacy.apk`) plus its `.sha256` asset. The two
     * flavors are separate apps with distinct applicationIds — each updates
     * only itself, selected by flavor rather than by device probing.
     */
    fun selectRelease(release: GitHubRelease, legacy: Boolean): OtaRelease? {
        val apks = release.assets.filter { it.name.endsWith(".apk") }
        val apk = apks.firstOrNull {
            if (legacy) it.name.endsWith("-legacy.apk") else !it.name.endsWith("-legacy.apk")
        } ?: return null
        val sha = release.assets.firstOrNull { it.name == apk.name + ".sha256" }
        return OtaRelease(
            tag = release.tagName,
            notes = release.body,
            apkUrl = apk.url,
            apkName = apk.name,
            sha256Url = sha?.url,
            sizeBytes = apk.size,
        )
    }

    /** `.sha256` asset body is `HEX  filename` (sha256sum output) — take the hex. */
    fun parseSha256(body: String): String? =
        body.trim().split(Regex("\\s+")).firstOrNull()?.lowercase()
            ?.takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }

    /** 批v208 审查 R1-P2: digest lives here (pure JVM) so the unit test doesn't
     *  need to touch the Context-bound OtaClient. */
    fun sha256Hex(bytes: ByteArray): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
}

/** Typed OTA failures (surfaced on the System screen as [message]). */
class OtaException(message: String) : Exception(message)
