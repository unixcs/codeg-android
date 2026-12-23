package app.codeg.android.feature.sessiondetail

import app.codeg.android.core.model.ContentBlock
import app.codeg.android.core.model.MessageTurn
import app.codeg.android.core.model.TurnRole
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 批v194 M3: the transcript → artifacts pure function. */
class SessionArtifactsTest {

    private fun turn(blocks: List<ContentBlock>, role: TurnRole = TurnRole.ASSISTANT) =
        MessageTurn(id = "t${Instant.now().nano}", role = role, blocks = blocks, timestamp = Instant.now())

    private fun use(id: String, name: String, input: String) =
        ContentBlock.ToolUse(id = id, name = name, inputPreview = input)

    private fun result(id: String, error: Boolean = false) =
        ContentBlock.ToolResult(id = id, outputPreview = "", isError = error)

    @Test
    fun `write tool result yields an added doc artifact`() {
        val turns = listOf(
            turn(listOf(use("1", "write_file", """{"file_path":"/w/report.md","content":"hi"}"""))),
            turn(listOf(result("1"))),
        )
        val arts = SessionArtifacts.derive(turns, workingDir = null)
        assertEquals(1, arts.size)
        val a = arts[0]
        assertEquals("/w/report.md", a.path)
        assertEquals("report.md", a.name)
        assertEquals("w", a.dirTail)
        assertEquals("md", a.ext)
        assertTrue(a.isDocLike)
        assertEquals(ArtifactOp.ADDED, a.op)
        assertEquals("Write", a.toolLabel)
    }

    @Test
    fun `failed call is not an artifact`() {
        val turns = listOf(
            turn(listOf(use("1", "write_file", """{"file_path":"/w/a.md"}"""))),
            turn(listOf(result("1", error = true))),
            turn(listOf(use("2", "edit", """{"file_path":"/w/b.md"}"""))),
            turn(listOf(result("2"))),
        )
        val arts = SessionArtifacts.derive(turns, workingDir = null)
        assertEquals(listOf("/w/b.md"), arts.map { it.path })
        assertEquals(ArtifactOp.MODIFIED, arts[0].op)
    }

    @Test
    fun `unresolved running call produces nothing`() {
        val turns = listOf(turn(listOf(use("1", "write_file", """{"file_path":"/w/a.md"}"""))))
        assertTrue(SessionArtifacts.derive(turns, workingDir = null).isEmpty())
    }

    // fengx.82: Windows 服务器（feng-1）— 盘符绝对路径不能被再拼一层 workingDir，
    // 名字按 `\` 也切。

    @Test
    fun `windows drive-absolute artifact is not re-prefixed`() {
        val turns = listOf(
            turn(listOf(use("1", "write_file", """{"file_path":"D:\\mnt\\Projects\\929\\ROUTE.md","content":"x"}"""))),
            turn(listOf(result("1"))),
        )
        val arts = SessionArtifacts.derive(turns, workingDir = "D:\\mnt\\Projects\\929")
        assertEquals(1, arts.size)
        assertEquals("D:\\mnt\\Projects\\929\\ROUTE.md", arts[0].path)
        assertEquals("ROUTE.md", arts[0].name)
        assertEquals("929", arts[0].dirTail)
    }

    @Test
    fun `apply_patch body yields one entry per file with multi count`() {
        val patch = """
            *** Begin Patch
            *** Add File: docs/plan.md
            +hello
            *** Update File: src/App.kt
             old
            *** Delete File: junk.log
            *** End Patch
        """.trimIndent()
        val turns = listOf(
            turn(listOf(use("1", "apply_patch", """{"patch":${jsonStr(patch)}}"""))),
            turn(listOf(result("1"))),
        )
        val arts = SessionArtifacts.derive(turns, workingDir = "/w")
        assertEquals(listOf("/w/junk.log", "/w/src/App.kt", "/w/docs/plan.md"), arts.map { it.path })
        assertEquals("Patch (3)", arts[0].toolLabel)
        assertEquals(ArtifactOp.DELETED, arts.first { it.path == "/w/junk.log" }.op)
        assertEquals(ArtifactOp.MODIFIED, arts.first { it.path == "/w/src/App.kt" }.op)
        assertTrue(arts.first { it.path == "/w/docs/plan.md" }.isDocLike)
        assertFalse(arts.first { it.path == "/w/src/App.kt" }.isDocLike)
    }

    @Test
    fun `rewrite collapses to latest state and newest sorts first`() {
        val turns = listOf(
            turn(listOf(use("1", "write_file", """{"file_path":"/w/a.md"}"""))),
            turn(listOf(result("1"))),
            turn(listOf(use("2", "edit", """{"file_path":"/w/a.md"}"""))),
            turn(listOf(result("2"))),
            turn(listOf(use("3", "write_file", """{"file_path":"/w/z.md"}"""))),
            turn(listOf(result("3"))),
        )
        val arts = SessionArtifacts.derive(turns, workingDir = null)
        assertEquals(listOf("/w/z.md", "/w/a.md"), arts.map { it.path })
        assertEquals(ArtifactOp.MODIFIED, arts[1].op)
    }

    @Test
    fun `relative path resolves against working dir and mcp prefix strips`() {
        val turns = listOf(
            turn(listOf(use("1", "mcp__fs__write_file", """{"path":"out/notes.txt"}"""))),
            turn(listOf(result("1"))),
        )
        val arts = SessionArtifacts.derive(turns, workingDir = "/w/proj")
        assertEquals("/w/proj/out/notes.txt", arts[0].path)
        assertEquals("Write", arts[0].toolLabel)
    }

    @Test
    fun `non-write tools are ignored`() {
        val turns = listOf(
            turn(listOf(use("1", "read", """{"file_path":"/w/a.md"}"""))),
            turn(listOf(result("1"))),
            turn(listOf(use("2", "bash", """{"command":"echo hi > x.md"}"""))),
            turn(listOf(result("2"))),
        )
        assertTrue(SessionArtifacts.derive(turns, workingDir = null).isEmpty())
    }

    @Test
    fun `multiedit changes array yields one artifact per entry`() {
        val turns = listOf(
            turn(
                listOf(
                    use(
                        "1",
                        "multiedit",
                        """{"changes":[{"file_path":"/w/a.kt","old":"x","new":"y"},{"file_path":"/w/b.md","old":"p","new":"q"},{"note":"no path"}]}""",
                    ),
                ),
            ),
            turn(listOf(result("1"))),
        )
        val arts = SessionArtifacts.derive(turns, workingDir = null)
        // newest-first: derive sorts by lastSeen descending, and changes[] order
        // makes b.md the later write.
        assertEquals(listOf("/w/b.md", "/w/a.kt"), arts.map { it.path })
        assertEquals("Edit", arts[0].toolLabel)
        assertEquals(ArtifactOp.MODIFIED, arts[0].op)
        assertTrue(arts[0].isDocLike) // b.md
        assertFalse(arts[1].isDocLike) // a.kt
    }

    @Test
    fun `edits array without per-entry paths falls back to top-level path`() {
        val turns = listOf(
            turn(listOf(use("1", "edit", """{"file_path":"/w/a.kt","edits":[{"old":"x","new":"y"}]}"""))),
            turn(listOf(result("1"))),
        )
        val arts = SessionArtifacts.derive(turns, workingDir = null)
        assertEquals(listOf("/w/a.kt"), arts.map { it.path })
    }

    @Test
    fun `edits array with per-entry paths yields one artifact each`() {
        val turns = listOf(
            turn(
                listOf(
                    use(
                        "1",
                        "multiedit",
                        """{"edits":[{"file_path":"/w/x.kt","old_string":"a","new_string":"b"},{"file_path":"/w/y.md","old_string":"c","new_string":"d"}]}""",
                    ),
                ),
            ),
            turn(listOf(result("1"))),
        )
        val arts = SessionArtifacts.derive(turns, workingDir = null)
        // newest-first (lastSeen descending): y.md is the later write.
        assertEquals(listOf("/w/y.md", "/w/x.kt"), arts.map { it.path })
        assertEquals(listOf(ArtifactOp.MODIFIED, ArtifactOp.MODIFIED), arts.map { it.op })
    }

    @Test
    fun `garbage input does not throw`() {
        val turns = listOf(
            turn(listOf(use("1", "write_file", "not-json{"))),
            turn(listOf(result("1"))),
        )
        assertTrue(SessionArtifacts.derive(turns, workingDir = null).isEmpty())
    }

    // ---- 批v201: real-world transcript shapes that defeated naive matching ----

    /** zcode/ACP: tool_name is the human TITLE; the clean identity lives in
     *  meta.claudeCode.toolName, and the title remainder is the path. */
    @Test
    fun `zcode title-name write with meta recovers identity and path`() {
        val big = """{"content":"${"x".repeat(8000)}","file_path":"/tmp/big.md"}"""
        val turns = listOf(
            turn(
                listOf(
                    ContentBlock.ToolUse(
                        id = "1",
                        name = "Write: /tmp/big.md",
                        inputPreview = big.take(4003), // server-truncated, path key cut off
                        meta = kotlinx.serialization.json.buildJsonObject {
                            put("claudeCode", kotlinx.serialization.json.buildJsonObject {
                                put("toolName", kotlinx.serialization.json.JsonPrimitive("Write"))
                            })
                        },
                    ),
                ),
            ),
            turn(listOf(result("1"))),
        )
        val arts = SessionArtifacts.derive(turns, workingDir = null)
        assertEquals(listOf("/tmp/big.md"), arts.map { it.path })
        assertEquals(ArtifactOp.ADDED, arts[0].op)
        assertEquals("Write", arts[0].toolLabel)
        assertTrue(arts[0].isDocLike)
    }

    /** zcode Edit title without meta: identity + path both come from the title. */
    @Test
    fun `zcode title-name edit without meta still resolves`() {
        val turns = listOf(
            turn(listOf(use("1", "Edit: /w/inject.py", """{"file_path":"/w/inject.py","old_string":"a"}"""))),
            turn(listOf(result("1"))),
        )
        val arts = SessionArtifacts.derive(turns, workingDir = null)
        assertEquals(listOf("/w/inject.py"), arts.map { it.path })
        assertEquals(ArtifactOp.MODIFIED, arts[0].op)
    }

    /** pi: clean name, no meta, content-first JSON truncated before "path" →
     *  the result output ("Successfully wrote to …") is the last path source. */
    @Test
    fun `pi truncated write mines the path from the result output`() {
        val big = """{"content":"${"字".repeat(4000)}","path":"/mnt/Projects/929/报告.md"}"""
        val turns = listOf(
            turn(listOf(use("1", "write", big.take(4003)))),
            turn(listOf(ContentBlock.ToolResult(id = "1", outputPreview = "Successfully wrote to /mnt/Projects/929/报告.md", isError = false))),
        )
        val arts = SessionArtifacts.derive(turns, workingDir = null)
        assertEquals(listOf("/mnt/Projects/929/报告.md"), arts.map { it.path })
        assertEquals(ArtifactOp.ADDED, arts[0].op)
    }

    /** Claude Code Edit result format mined when the input JSON is unusable. */
    @Test
    fun `str_replace result format is mined for the path`() {
        val turns = listOf(
            // Truncated mid old_string: JSON unparseable, no path key survives.
            turn(listOf(use("1", "str_replace", "{\"old_string\":\"" + "x".repeat(9000)))),
            turn(listOf(ContentBlock.ToolResult(id = "1", outputPreview = "The file /w/b.py has been updated successfully.", isError = false))),
        )
        val arts = SessionArtifacts.derive(turns, workingDir = null)
        assertEquals(listOf("/w/b.py"), arts.map { it.path })
        assertEquals(ArtifactOp.MODIFIED, arts[0].op)
    }

    /** TodoWrite titles (and other non-write tools) stay ignored even with a
     *  meta stamp present. */
    @Test
    fun `todowrite title is not an artifact`() {
        val turns = listOf(
            turn(
                listOf(
                    use("1", """TodoWrite: {"todos":[]}""", """{"todos":[]}"""),
                    result("1"),
                ),
            ),
        )
        assertTrue(SessionArtifacts.derive(turns, workingDir = null).isEmpty())
    }

    /** Relative title paths resolve against the session working dir. */
    @Test
    fun `relative title path resolves against working dir`() {
        val turns = listOf(
            turn(listOf(use("1", "Write: out/notes.md", "not-json{"))),
            turn(listOf(result("1"))),
        )
        val arts = SessionArtifacts.derive(turns, workingDir = "/w/proj")
        assertEquals(listOf("/w/proj/out/notes.md"), arts.map { it.path })
    }

    // ---- 批v202: shell-built docs (the missing-Word-file user report) ----

    /** A docx built through a shell call (the docx skill's pandoc/python path)
     *  shows up via the wrote-to verb in the paired result output. */
    @Test
    fun `shell result with wrote-to verb yields the doc artifact`() {
        val turns = listOf(
            turn(listOf(use("1", "bash", """{"command":"pandoc x.md -o /mnt/Projects/卖房中介案/01_说明.docx"}"""))),
            turn(listOf(ContentBlock.ToolResult(id = "1", outputPreview = "已生成：/mnt/Projects/卖房中介案/01_说明.docx", isError = false))),
        )
        val arts = SessionArtifacts.derive(turns, workingDir = null)
        assertEquals(listOf("/mnt/Projects/卖房中介案/01_说明.docx"), arts.map { it.path })
        assertEquals(ArtifactOp.ADDED, arts[0].op)
        assertEquals("Bash", arts[0].toolLabel)
        assertTrue(arts[0].isDocLike)
    }

    /** Shell output is mined CONSERVATIVELY: a command that merely reads paths
     *  (cat/ls) with no wrote-to verb must not poison the card. */
    @Test
    fun `shell read-only output mines nothing`() {
        val turns = listOf(
            turn(listOf(use("1", "bash", """{"command":"ls /w"}"""))),
            turn(listOf(ContentBlock.ToolResult(id = "1", outputPreview = "/w/a.md\n/w/b.docx\ntotal 2", isError = false))),
        )
        assertTrue(SessionArtifacts.derive(turns, workingDir = null).isEmpty())
    }

    /** The assistant's summary line names the doc even when the creating shell
     *  output never echoed the path. */
    @Test
    fun `assistant summary line yields the doc artifact`() {
        val turns = listOf(
            turn(
                listOf(
                    use("1", "bash", """{"command":"python3 build_docx.py"}"""),
                    ContentBlock.ToolResult(id = "1", outputPreview = "exit 0", isError = false),
                    ContentBlock.Text("已完成。文档已生成：/mnt/Projects/卖房中介案/01_情况说明-呈住建局中介监管科-2026-12-03.docx，可下载查看。"),
                ),
            ),
        )
        val arts = SessionArtifacts.derive(turns, workingDir = null)
        assertEquals(listOf("/mnt/Projects/卖房中介案/01_情况说明-呈住建局中介监管科-2026-12-03.docx"), arts.map { it.path })
        assertEquals("Doc", arts[0].toolLabel)
        assertTrue(arts[0].isDocLike)
    }

    /** Text mining is absolute + doc-family only, ASSISTANT-only: user-quoted
     *  paths and relative mentions stay out. */
    @Test
    fun `user text and relative mentions do not become artifacts`() {
        val turns = listOf(
            turn(listOf(ContentBlock.Text("刚才那个 out/notes.md 和 /mnt/x/报告.docx 好了吗？")), role = TurnRole.USER),
            turn(listOf(ContentBlock.Text("收到，我先看看 out/notes.md 的内容。"))),
        )
        assertTrue(SessionArtifacts.derive(turns, workingDir = "/w").isEmpty())
    }

    /** URLs in assistant text must not leak in as doc artifacts — a link's
     *  path slash is preceded by a word char (`example.com/a.pdf`), and the
     *  lookbehind rejects word-char-preceded candidates, not just `://`. */
    @Test
    fun `urls in assistant text do not become artifacts`() {
        val turns = listOf(
            turn(
                listOf(
                    ContentBlock.Text("报告已上线：https://example.com/reports/a.pdf，备份在 https://example.com/docs/b.docx。"),
                ),
            ),
        )
        assertTrue(SessionArtifacts.derive(turns, workingDir = null).isEmpty())
    }

    /** English shell verb works; the title-prefix shell identity resolves; and
     *  a URL in the same output must not leak in as a fake artifact. */
    @Test
    fun `english wrote-to verb works and urls do not leak in`() {
        val turns = listOf(
            turn(
                listOf(
                    use("1", "Bash: pandoc x.md -o /w/o.docx", """{"command":"pandoc x.md -o /w/o.docx"}"""),
                    ContentBlock.ToolResult(id = "1", outputPreview = "Saved to /w/o.docx. See https://example.com/a.pdf for docs.", isError = false),
                ),
            ),
        )
        val arts = SessionArtifacts.derive(turns, workingDir = null)
        assertEquals(listOf("/w/o.docx"), arts.map { it.path })
    }

    /** fengx.61 (user report): an HTML report converted by a shell python script
     *  whose output echoes no wrote-to verb — only the assistant's summary line
     *  names it ("文件：`/root/x.html`"), backticks and fullwidth parens and
     *  all. html/htm join the mined doc family; the URL-proofing must survive
     *  (`example.com/preview.html` still stays out). */
    @Test
    fun `assistant-reported html from a shell conversion becomes an artifact`() {
        val turns = listOf(
            turn(
                listOf(
                    use("1", "bash", """{"command":"cd /tmp/work && python3 md2html.py"}"""),
                    ContentBlock.ToolResult(id = "1", outputPreview = "exit 0", isError = false),
                    ContentBlock.Text(
                        "HTML 报告已生成。\n文件：`/root/bot-compare-2026-12-09.html`（50.7 KB，单文件、零外部依赖，双击即可离线打开）\n" +
                            "- 同目录仍保留 Markdown 源：`/root/bot-compare-2026-12-09.md`。预览见 https://example.com/preview.html。",
                    ),
                ),
            ),
        )
        val arts = SessionArtifacts.derive(turns, workingDir = null)
        assertEquals(listOf("/root/bot-compare-2026-12-09.html"), arts.map { it.path })
        assertEquals("html", arts[0].ext)
        assertTrue(arts[0].isDocLike)
        assertEquals(ArtifactOp.ADDED, arts[0].op)
    }

    /** htm works too; `.htmlx`-style longer tokens must not match — the same
     *  `(?![.\w])` guard the office family relies on. */
    @Test
    fun `htm extension matches and longer tokens do not`() {
        val turns = listOf(
            turn(
                listOf(
                    ContentBlock.Text("已生成：/root/a.htm 和 /root/b.htmlx；正式页面是 /root/real.html。"),
                ),
            ),
        )
        val arts = SessionArtifacts.derive(turns, workingDir = null)
        // derive sorts by lastSeen DESC (latest-mentioned first), so the paths
        // come back in reverse text order — not the text's own order.
        assertEquals(listOf("/root/real.html", "/root/a.htm"), arts.map { it.path })
    }
}

private fun jsonStr(s: String): String = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""
