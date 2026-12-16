package app.codeg.android.core.ota

/** JVM tests for the 批v208 OTA decision layer (see OtaModels doc). */
class OtaModelsTest {

    private fun release(tag: String, vararg assets: Pair<String, String>) =
        GitHubRelease(
            tagName = tag,
            body = "notes",
            assets = assets.map { GitHubAsset(name = it.first, url = it.second, size = 1L) },
        )

    // ── isNewer ────────────────────────────────────────────────────────────

    @org.junit.Test
    fun newerSerialClaimsUpdate() {
        org.junit.Assert.assertTrue(OtaModels.isNewer("1.0.1-fengx.65", "v1.0.1-fengx.66"))
        org.junit.Assert.assertTrue(OtaModels.isNewer("1.0.1-fengx.65", "1.0.1-fengx.99"))
        // Same serial (tag prefix `v` is cosmetic) is NOT an update.
        org.junit.Assert.assertFalse(OtaModels.isNewer("1.0.1-fengx.65", "v1.0.1-fengx.65"))
        org.junit.Assert.assertFalse(OtaModels.isNewer("1.0.1-fengx.66-legacy", "v1.0.1-fengx.66"))
        org.junit.Assert.assertFalse(OtaModels.isNewer("1.0.1-fengx.66", "v1.0.1-fengx.65"))
    }

    @org.junit.Test
    fun unparseableSideNeverClaimsUpdate() {
        org.junit.Assert.assertFalse(OtaModels.isNewer("1.0.1-fengx.65", "v9.9.9"))
        org.junit.Assert.assertFalse(OtaModels.isNewer("weird", "v1.0.1-fengx.66"))
        org.junit.Assert.assertFalse(OtaModels.isNewer("", ""))
        // fengx serials only — an unrelated `fengx.` lookalike still parses,
        // which is fine: it only ever compares against our own scheme.
        org.junit.Assert.assertTrue(OtaModels.isNewer("1.0.1-fengx.1", "1.0.1-fengx.2"))
    }

    @org.junit.Test
    fun serialExtraction() {
        org.junit.Assert.assertEquals(65, OtaModels.releaseSerial("1.0.1-fengx.65"))
        org.junit.Assert.assertEquals(66, OtaModels.releaseSerial("v1.0.1-fengx.66"))
        org.junit.Assert.assertEquals(66, OtaModels.releaseSerial("1.0.1-fengx.66-legacy"))
        org.junit.Assert.assertNull(OtaModels.releaseSerial("v9.9.9"))
    }

    // ── asset selection ────────────────────────────────────────────────────

    private val assets = arrayOf(
        "codeg-android-v1.0.1-fengx.66.apk" to "https://x/modern.apk",
        "codeg-android-v1.0.1-fengx.66.apk.sha256" to "https://x/modern.sha256",
        "codeg-android-v1.0.1-fengx.66-legacy.apk" to "https://x/legacy.apk",
        "codeg-android-v1.0.1-fengx.66-legacy.apk.sha256" to "https://x/legacy.sha256",
    )

    @org.junit.Test
    fun modernFlavorPicksModernAssets() {
        val r = OtaModels.selectRelease(release("v1.0.1-fengx.66", *assets), legacy = false)
        org.junit.Assert.assertNotNull(r)
        org.junit.Assert.assertEquals("https://x/modern.apk", r!!.apkUrl)
        org.junit.Assert.assertEquals("https://x/modern.sha256", r.sha256Url)
        org.junit.Assert.assertEquals("v1.0.1-fengx.66", r.tag)
    }

    @org.junit.Test
    fun legacyFlavorPicksLegacyAssets() {
        val r = OtaModels.selectRelease(release("v1.0.1-fengx.66", *assets), legacy = true)
        org.junit.Assert.assertNotNull(r)
        org.junit.Assert.assertEquals("https://x/legacy.apk", r!!.apkUrl)
        org.junit.Assert.assertEquals("https://x/legacy.sha256", r.sha256Url)
    }

    @org.junit.Test
    fun missingShaSurvivesButMissingApkDoesNot() {
        val noSha = release(
            "v1",
            "codeg-android-v1.0.1-fengx.66.apk" to "https://x/modern.apk",
        )
        val r = OtaModels.selectRelease(noSha, legacy = false)
        org.junit.Assert.assertNotNull(r)
        org.junit.Assert.assertNull(r!!.sha256Url)

        val empty = release("v1", "readme.txt" to "https://x/txt")
        org.junit.Assert.assertNull(OtaModels.selectRelease(empty, legacy = false))
        org.junit.Assert.assertNull(OtaModels.selectRelease(empty, legacy = true))
    }

    // ── sha256 parsing / hashing ───────────────────────────────────────────

    private val hex = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"

    @org.junit.Test
    fun shaParsing() {
        org.junit.Assert.assertEquals(hex, OtaModels.parseSha256("$hex  codeg-android-x.apk\n"))
        org.junit.Assert.assertEquals(hex, OtaModels.parseSha256(hex.uppercase()))
        org.junit.Assert.assertNull(OtaModels.parseSha256("nothex"))
        org.junit.Assert.assertNull(OtaModels.parseSha256("abc123"))
        org.junit.Assert.assertNull(OtaModels.parseSha256(""))
    }

    @org.junit.Test
    fun cleanNotesStripsMarkdownNoise() {
        val notes = """
            |## v1.0.1-fengx.68
            |
            |- **应用内自更新**：修复交互
            |- 下载超时独立
            |
            |**Full Changelog**: https://github.com/unixcs/codeg-android/compare/v1.0.1-fengx.66...v1.0.1-fengx.68
        """.trimMargin()
        val cleaned = OtaModels.cleanNotes(notes)
        org.junit.Assert.assertFalse(cleaned.contains("**"))
        org.junit.Assert.assertFalse(cleaned.contains("##"))
        org.junit.Assert.assertFalse(cleaned.contains("compare/"))
        org.junit.Assert.assertTrue(cleaned.contains("· 应用内自更新"))
        org.junit.Assert.assertTrue(cleaned.contains("· 下载超时独立"))
    }

    @org.junit.Test
    fun cleanNotesCapsLineCount() {
        val notes = (1..20).joinToString("\n") { "- line $it" }
        val cleaned = OtaModels.cleanNotes(notes, maxLines = 5)
        org.junit.Assert.assertEquals(6, cleaned.lines().size) // 5 + ellipsis
        org.junit.Assert.assertTrue(cleaned.endsWith("…"))
        org.junit.Assert.assertTrue(cleaned.contains("· line 5"))
        org.junit.Assert.assertFalse(cleaned.contains("line 6"))
    }

    @org.junit.Test
    fun errorKindFromThrowableClassifiesTimeoutsAndDns() {
        org.junit.Assert.assertEquals(
            OtaErrorKind.TIMEOUT,
            OtaErrorKind.fromThrowable(java.net.SocketTimeoutException("t")),
        )
        org.junit.Assert.assertEquals(
            OtaErrorKind.NETWORK,
            OtaErrorKind.fromThrowable(java.net.UnknownHostException("gh")),
        )
        org.junit.Assert.assertEquals(
            OtaErrorKind.UNKNOWN,
            OtaErrorKind.fromThrowable(java.io.IOException("mid-stream")),
        )
    }

    @org.junit.Test
    fun shaDigestKnownVectors() {
        // "hello" (no newline) → the well-known vector from sha256sum.
        org.junit.Assert.assertEquals(
            "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824",
            OtaModels.sha256Hex("hello".toByteArray()),
        )
        org.junit.Assert.assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            OtaModels.sha256Hex(ByteArray(0)),
        )
    }

    // ── 批v214: install route selection (pure) ────────────────────────────

    @org.junit.Test
    fun silentRouteOnlyWhenLionAndShizukuPresent() {
        org.junit.Assert.assertEquals(
            OtaInstallRoute.SILENT_THIRD_PARTY,
            OtaInstallPolicy.select(
                installLionPresent = true,
                shizukuPresent = true,
                notificationsEnabled = false,
            ),
        )
        // 安装狮在但 Shizuku 不在 → 不能静默（否则失败不可见）。
        org.junit.Assert.assertEquals(
            OtaInstallRoute.SESSION,
            OtaInstallPolicy.select(
                installLionPresent = true,
                shizukuPresent = false,
                notificationsEnabled = true,
            ),
        )
    }

    @org.junit.Test
    fun fallbackRouteRespectsNotificationPermission() {
        org.junit.Assert.assertEquals(
            OtaInstallRoute.SESSION,
            OtaInstallPolicy.select(false, false, notificationsEnabled = true),
        )
        org.junit.Assert.assertEquals(
            OtaInstallRoute.SYSTEM,
            OtaInstallPolicy.select(false, false, notificationsEnabled = false),
        )
    }

    @org.junit.Test
    fun shouldNotifyRequiresRealVersionBump() {
        org.junit.Assert.assertFalse(OtaInstallPolicy.shouldNotify(122L, 122L))
        org.junit.Assert.assertFalse(OtaInstallPolicy.shouldNotify(0L, 123L))
        org.junit.Assert.assertTrue(OtaInstallPolicy.shouldNotify(122L, 123L))
    }
}
