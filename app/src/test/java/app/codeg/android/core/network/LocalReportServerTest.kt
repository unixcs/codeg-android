package app.codeg.android.core.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL

/**
 * fengx.81: routing/security tests for the loopback report server — pure
 * functions first, then a live-socket round trip (plain JVM: ServerSocket and
 * HttpURLConnection need no Android runtime).
 */
class LocalReportServerTest {

    private val token = "a1b2c3d4e5f60718293a4b5c"

    // ---- parseReportRequest ----

    @Test
    fun `root and bare token paths route to the report`() {
        assertEquals(ReportRoute.Html, parseReportRequest("/$token", token))
        assertEquals(ReportRoute.Html, parseReportRequest("/$token/", token))
    }

    @Test
    fun `single segment is the report only when it matches the report file name`() {
        assertEquals(
            ReportRoute.Html,
            parseReportRequest("/$token/95-Wiki.html", token, "95-Wiki.html"),
        )
        // sibling styles.css must be a resource — never the report page
        assertEquals(
            ReportRoute.Resource("styles.css"),
            parseReportRequest("/$token/styles.css", token, "95-Wiki.html"),
        )
        assertEquals(
            ReportRoute.Resource("styles.css"),
            parseReportRequest("/$token/styles.css", token),
        )
    }

    @Test
    fun `query strings are stripped before routing`() {
        assertEquals(ReportRoute.Html, parseReportRequest("/$token?x=1&y=2", token))
        assertEquals(
            ReportRoute.Html,
            parseReportRequest("/$token/report.html?x=1&y=2", token, "report.html"),
        )
    }

    @Test
    fun `multi segment paths route to resources`() {
        assertEquals(
            ReportRoute.Resource("images/pic.png"),
            parseReportRequest("/$token/images/pic.png", token),
        )
        assertEquals(
            ReportRoute.Resource("assets/子目录/图 片.png"),
            parseReportRequest("/$token/assets/%E5%AD%90%E7%9B%AE%E5%BD%95/%E5%9B%BE%20%E7%89%87.png", token),
        )
    }

    @Test
    fun `wrong token is rejected`() {
        assertNull(parseReportRequest("/deadbeef/", token))
        assertNull(parseReportRequest("/", token))
        assertNull(parseReportRequest("/", ""))
    }

    @Test
    fun `traversal is rejected raw encoded and mixed`() {
        assertNull(parseReportRequest("/$token/../secret.txt", token))
        assertNull(parseReportRequest("/$token/%2e%2e/secret.txt", token))
        assertNull(parseReportRequest("/$token/images/%2e%2e/x.png", token))
        assertNull(parseReportRequest("/$token/res/%2F..%2F..%2Fetc%2Fpasswd", token))
        assertNull(parseReportRequest("/$token/a/%2e%2e/b", token))
        // a decoded %2F inside one segment splits into traversal — rejected
        assertNull(parseReportRequest("/$token/a%2F..%2Fb", token))
    }

    @Test
    fun `backslashes and dot segments are rejected`() {
        assertNull(parseReportRequest("/$token/images\\x.png", token))
        assertNull(parseReportRequest("/$token/.", token))
        assertNull(parseReportRequest("/$token//images/x.png", token))
        assertNull(parseReportRequest("/$token/images//x.png", token))
    }

    // ---- decodePathSegment behaviour (via decodeAndValidateSegments) ----

    @Test
    fun `literal plus survives decoding`() {
        // form-encoding's +→space must not corrupt path segment names
        assertEquals(listOf("a+b.png"), decodeAndValidateSegments(listOf("a+b.png")))
        assertEquals(listOf("a b.png"), decodeAndValidateSegments(listOf("a%20b.png")))
        assertEquals(listOf("100%.png"), decodeAndValidateSegments(listOf("100%25.png")))
    }

    @Test
    fun `malformed percent escapes are rejected`() {
        assertNull(decodeAndValidateSegments(listOf("100%.png")))
        assertNull(decodeAndValidateSegments(listOf("%zz")))
        assertNull(decodeAndValidateSegments(listOf("%2")))
    }

    @Test
    fun `raw non-ascii segments are rejected`() {
        // browsers percent-encode; raw multibyte bytes never become path pieces
        assertNull(decodeAndValidateSegments(listOf("图.png")))
        assertNull(decodeAndValidateSegments(listOf("caf\u00e9.png")))
    }

    // ---- joinReportResourcePath ----

    @Test
    fun `resource path joins under the report directory`() {
        assertEquals("95-Wiki/images/x.png", joinReportResourcePath("95-Wiki", "images/x.png"))
        assertEquals("images/x.png", joinReportResourcePath("", "images/x.png"))
    }

    @Test
    fun `resource join refuses traversal and blanks`() {
        assertNull(joinReportResourcePath("dir", "../x.png"))
        assertNull(joinReportResourcePath("dir", ""))
        assertNull(joinReportResourcePath("dir", "a/ /b"))
        assertNull(joinReportResourcePath("dir", "a\\b.png"))
        assertNull(joinReportResourcePath("dir", "sub/../x.png"))
    }

    // ---- live round trip ----

    @Test
    fun `server serves html resources and rejects wrong tokens`() {
        val server = LocalReportServer()
        val html = "<html><body>报告</body></html>".toByteArray(Charsets.UTF_8)
        val url = runCatching {
            kotlinx.coroutines.runBlocking {
                server.start(
                    htmlProvider = { html },
                    resourceProvider = { rel ->
                        if (rel == "images/x.png") byteArrayOf(1, 2, 3) to "image/png"
                        else if (rel == "styles.css") "body{}".toByteArray() to "text/css"
                        else null
                    },
                )
            }
        }.getOrNull() ?: return // environment without loopback networking — skip
        try {
            val htmlConn = URL(url).openConnection() as HttpURLConnection
            htmlConn.requestMethod = "GET"
            assertEquals(200, htmlConn.responseCode)
            assertEquals("text/html; charset=utf-8", htmlConn.contentType)
            assertEquals(
                html.toString(Charsets.UTF_8),
                htmlConn.inputStream.readBytes().toString(Charsets.UTF_8),
            )

            val resourceUrl = url + "images/x.png"
            val resConn = URL(resourceUrl).openConnection() as HttpURLConnection
            assertEquals(200, resConn.responseCode)
            assertEquals("image/png", resConn.contentType)
            assertTrue(resConn.inputStream.readBytes().contentEquals(byteArrayOf(1, 2, 3)))

            val missingUrl = url + "images/missing.png"
            assertEquals(404, (URL(missingUrl).openConnection() as HttpURLConnection).responseCode)

            // text/* resources gain charset=utf-8 (serveResource), media don't
            val cssConn = URL(url + "styles.css").openConnection() as HttpURLConnection
            assertEquals(200, cssConn.responseCode)
            assertEquals("text/css; charset=utf-8", cssConn.contentType)

            // the url carries the SERVER's random token — swap that one out,
            // not the test constant, or nothing changes and it stays 200
            val realToken = url.trimEnd('/').substringAfterLast('/')
            val foreignToken = url.replace(realToken, "0".repeat(24))
            assertEquals(404, (URL(foreignToken).openConnection() as HttpURLConnection).responseCode)

            val traversalUrl = url + "../top.png"
            assertEquals(404, (URL(traversalUrl).openConnection() as HttpURLConnection).responseCode)
        } finally {
            server.stop()
        }
    }

    @Test
    fun `non get methods are rejected`() {
        val server = LocalReportServer()
        val url = runCatching {
            kotlinx.coroutines.runBlocking {
                server.start(htmlProvider = { null }, resourceProvider = { null })
            }
        }.getOrNull() ?: return
        try {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.doOutput = true
            assertEquals(405, conn.responseCode)
        } finally {
            server.stop()
        }
    }
}
