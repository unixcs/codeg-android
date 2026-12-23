package app.codeg.android.feature.sessiondetail

import app.codeg.android.core.model.ContentBlock
import app.codeg.android.core.model.MessageTurn
import app.codeg.android.core.model.TurnRole
import app.codeg.android.core.designsystem.component.lastPathSegment
import app.codeg.android.core.designsystem.component.unifiedPath
import app.codeg.android.feature.sessiondetail.rendering.ToolDerive
import kotlinx.serialization.json.JsonObject

/**
 * 批v194 M3: derive the files a session produced from its persisted transcript —
 * zero storage, zero server involvement (the MindFS card's data path is a server
 * dual-channel; here the transcript already carries the truth, so the card is a
 * pure function of the turns the screen already holds).
 *
 * A file counts as an artifact only when its write/edit tool call RESOLVED with a
 * non-error result (a running or failed call is not yet a product). Paths come
 * from the tool input (same keys [ToolDerive] uses) or from `*** … File:` headers
 * of an apply_patch body; relative paths resolve against the session working dir.
 * The same path written twice collapses to the latest state, ordered most-recent
 * first — the chip row's "find the doc the agent just made" need.
 *
 * 批v201 (Bug A): two real-world transcript shapes defeat naive matching, and
 * both showed up as "本会话产物 missing" on live sessions:
 *  1. ZCode/ACP sessions — the server sends `tool_name` as the HUMAN TITLE
 *     ("Write: /abs/path.md", "Bash: cmd"); the clean identity only survives in
 *     `meta.claudeCode.toolName`. We now resolve identity from meta, then from a
 *     "Tool: rest" title prefix, then from the raw name — and the title remainder
 *     doubles as the path (large writes truncate `input_preview` before the
 *     content-last `file_path` key, so the title is the only intact source).
 *  2. Large writes in general — the server caps `input_preview` (~4 KB) and
 *     every agent orders content before the path, so JSON parsing fails and the
 *     path key is cut off. Fallbacks, in order: title remainder → regex scan of
 *     the raw input for a path key → regex mining of the paired RESULT output
 *     ("Successfully wrote to /abs/path", "The file /abs/path has been updated").
 *  3. 批v202 (user report: a Word doc built through the docx skill never showed):
 *     files created by SHELL calls (bash/python/pandoc — the only way binary
 *     docs get made) were invisible, and so were the doc paths an agent reports
 *     in its own summary text ("已生成：/abs/path.docx"). Shell identities now
 *     enter derivation with a CONSERVATIVE result mining (the specific wrote-to
 *     verbs only — no generic abs-path scan, too noisy for shell output), and
 *     assistant text is mined for document-family absolute paths as a fallback
 *     net that no creation method can dodge.
 *  4. fengx.61 (user report: an HTML report converted by a shell python script
 *     never showed): html/htm join the assistant-text doc family — conversion
 *     scripts don't echo wrote-to verbs, so the summary line is the only
 *     remaining path source (see [docAbsPath]).
 */
enum class ArtifactOp { ADDED, MODIFIED, DELETED }

data class SessionArtifact(
    val path: String,
    val name: String,
    val dirTail: String,
    val ext: String,
    val toolLabel: String,
    val op: ArtifactOp,
    val isDocLike: Boolean,
    /** Monotonic last-seen counter; the display list sorts this descending. */
    val lastSeen: Int,
)

object SessionArtifacts {

    /** One resolved write call awaiting its (non-error) result; [writes] may be
     *  empty when only the identity survived truncation — the result output is
     *  mined before giving up (shell calls arrive with empty writes BY DESIGN:
     *  what a command writes is only knowable from its output, mined
     *  conservatively via [conservativeMining]). Ops are PER FILE (patch headers
     *  carry Add/Update/Delete; the flat [op] backs mined paths). */
    private data class Call(val op: ArtifactOp, val writes: List<Pair<String, ArtifactOp>>, val label: String, val conservativeMining: Boolean = false)

    private const val PATH_KEYS = "file_path,path,filename,file,target_file"
    private val docExts = setOf(
        "md", "markdown", "txt", "html", "htm",
        // 批v202: the office/pdf family the card's 「仅文档」 filter is really
        // asked for — a generated Word/Excel/PPT/PDF is the archetypal artifact.
        "doc", "docx", "xls", "xlsx", "ppt", "pptx", "pdf",
    )

    fun derive(turns: List<MessageTurn>, workingDir: String?): List<SessionArtifact> {
        val pending = HashMap<String, Call>()
        val byPath = LinkedHashMap<String, SessionArtifact>()
        var seen = 0

        for (turn in turns) {
            for (block in turn.blocks) {
                when (block) {
                    is ContentBlock.ToolUse -> {
                        val call = readCall(block.name, block.inputPreview, block.meta, workingDir) ?: continue
                        val id = block.id ?: continue
                        pending[id] = call
                    }
                    is ContentBlock.ToolResult -> {
                        val id = block.id ?: continue
                        if (block.isError) {
                            pending.remove(id)
                            continue
                        }
                        val call = pending.remove(id) ?: continue
                        // 批v201: identity known but path truncated away → mine the
                        // result output as the last intact path source. 批v202: shell
                        // calls always arrive write-less — their output is the only
                        // path source there is, mined conservatively.
                        val writes = call.writes.ifEmpty {
                            mineResultPaths(block.outputPreview, conservative = call.conservativeMining)
                                .map { resolve(it, workingDir) to call.op }
                        }
                        for ((path, op) in writes) {
                            seen += 1
                            byPath[path] = toArtifact(path, op, call.label, seen)
                        }
                    }
                    is ContentBlock.Text -> {
                        // 批v202: the assistant's own summary is the net no creation
                        // method dodges — "已生成：/mnt/…/x.docx" names the product even
                        // when the creating call was a skill-internal shell whose
                        // output never echoed the path. Absolute doc-family paths
                        // only (prose mentions of relative paths or random code
                        // files are far too noisy), and never overriding a
                        // call-derived entry (those carry truer ops).
                        if (turn.role == TurnRole.ASSISTANT) {
                            for (p in mineDocPaths(block.text)) {
                                val path = resolve(p, workingDir)
                                if (path in byPath) continue
                                seen += 1
                                byPath[path] = toArtifact(path, ArtifactOp.ADDED, "Doc", seen)
                            }
                        }
                    }
                    else -> Unit
                }
            }
        }
        return byPath.values.sortedByDescending { it.lastSeen }
    }

    private fun toArtifact(path: String, op: ArtifactOp, label: String, lastSeen: Int) = SessionArtifact(
        path = path,
        // fengx.82: Windows 路径按 `\` 也切 — 否则 chip 上显示整串路径、dirTail 恒空。
        name = lastPathSegment(path),
        dirTail = run {
            val norm = unifiedPath(path)
            if (norm.contains('/')) norm.substringBeforeLast('/').substringAfterLast('/') else ""
        },
        ext = path.substringAfterLast('.', "").lowercase(),
        toolLabel = label,
        op = op,
        isDocLike = path.substringAfterLast('.', "").lowercase() in docExts,
        lastSeen = lastSeen,
    )

    /** The single write-path extraction for one tool call; null when the tool wrote nothing we can name. */
    private fun readCall(
        name: String,
        inputPreview: String?,
        meta: JsonObject?,
        workingDir: String?,
    ): Call? {
        val (n, titlePath) = resolveIdentity(name, meta) ?: return null
        val parsed = ToolDerive.parseJson(inputPreview)
        val args = ToolDerive.effectiveArgs(parsed)

        if (n in patchNames) {
            val body = args.string("patch") ?: args.string("input")
            val entries = body?.let { patchEntries(it) }.orEmpty()
                .ifEmpty { inputPreview?.let { patchEntriesFromRaw(it) }.orEmpty() }
            if (entries.isNotEmpty()) {
                val resolved = entries.map { resolve(it.first, workingDir) to it.second }
                val label = if (resolved.size > 1) "Patch (${resolved.size})" else "Patch"
                return Call(ArtifactOp.MODIFIED, resolved, label)
            }
            // Headers truncated away entirely → defer to result-output mining.
            return Call(ArtifactOp.MODIFIED, emptyList(), "Patch")
        }

        if (n in shellNames) {
            // 批v202: shell calls create the files no write/edit tool names
            // (pandoc/python building a Word doc through the docx skill). What
            // they write is unknowable up front → the paired result output is
            // the only path source, mined CONSERVATIVELY: explicit wrote-to
            // verbs only, never the generic abs-path scan (shell output echoes
            // every path it merely reads — cat/ls/stat would poison the card).
            return Call(ArtifactOp.ADDED, emptyList(), "Bash", conservativeMining = true)
        }

        val isWrite = n in writeNames
        val isEdit = n in editNames
        if (!isWrite && !isEdit) return null
        val op = if (isWrite) ArtifactOp.ADDED else ArtifactOp.MODIFIED
        // Multi-file edit tools (multiedit-style) carry one path PER entry in a
        // changes[]/edits[] array (mirror ToolDerive.editFileCount). Entries
        // without a path fall through to the top-level key, never drop the call.
        for (arrKey in listOf("changes", "edits")) {
            val arr = args?.get(arrKey) as? kotlinx.serialization.json.JsonArray ?: continue
            val writes = arr.mapNotNull { el ->
                val obj = el as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
                PATH_KEYS.split(',').firstNotNullOfOrNull { k -> obj.string(k)?.trim()?.takeUnless { it.isEmpty() } }
                    ?.let { resolve(it, workingDir) }
            }.distinct()
            if (writes.isNotEmpty()) return Call(op, writes.map { it to op }, labelOf(n))
        }
        for (key in PATH_KEYS.split(',')) {
            val raw = args.string(key)?.trim().takeUnless { it.isNullOrEmpty() } ?: continue
            return Call(op, listOf(resolve(raw, workingDir) to op), labelOf(n))
        }
        // 批v201 fallbacks for truncated input: the "Write: /abs/path" title
        // remainder first (exact path, agent-stamped), then a raw scan for a
        // path key that survived truncation.
        titlePath?.let { return Call(op, listOf(resolve(it, workingDir) to op), labelOf(n)) }
        scanRawPathKey(inputPreview)?.let { return Call(op, listOf(resolve(it, workingDir) to op), labelOf(n)) }
        return Call(op, emptyList(), labelOf(n))
    }

    private val writeNames = setOf(
        "write", "write_file", "writefile", "create_file", "notebookedit", "notebook_edit", "write_to_file",
    )
    private val editNames = setOf(
        "edit", "str_replace", "str_replace_editor", "str_replace_based_edit_tool",
        "multiedit", "edit_file", "update_file", "replace_in_file",
    )
    private val patchNames = setOf("apply_patch", "applypatch", "patch")

    // 批v202: shell identities (mirror ToolDerive's list) — the only way binary
    // documents (docx/pdf) get created, yet previously invisible to this card.
    private val shellNames = setOf(
        "bash", "shell", "sh", "exec", "exec_command", "execute", "execute_command",
        "run_command", "command", "run_terminal_cmd", "terminal",
    )

    /**
     * Resolve the canonical tool identity behind a persisted `tool_name`.
     * Priority: `meta.claudeCode.toolName` (zcode/ACP's clean stamp) → a
     * `"Tool: rest"` title prefix → the raw name. Returns the canonical name
     * plus the title remainder (a path candidate for Write/Edit titles); null
     * when nothing maps to a write/edit/patch/shell tool.
     */
    private fun resolveIdentity(name: String, meta: JsonObject?): Pair<String, String?>? {
        var titlePath: String? = null
        val idx = name.indexOf(": ")
        if (idx > 0) {
            val prefix = canonical(name.substring(0, idx).trim())
            if (prefix in writeNames || prefix in editNames) {
                val rest = name.substring(idx + 2).trim()
                if (isPathLike(rest)) titlePath = rest
            }
        }
        meta?.get("claudeCode")?.let { cc ->
            (cc as? JsonObject)?.string("toolName")?.let { tn ->
                val c = canonical(tn)
                if (c in writeNames || c in editNames || c in patchNames || c in shellNames) return c to titlePath
            }
        }
        val n = canonical(name)
        if (n in writeNames || n in editNames || n in patchNames || n in shellNames) return n to null
        if (idx > 0) {
            val prefix = canonical(name.substring(0, idx).trim())
            if (prefix in writeNames || prefix in editNames || prefix in patchNames || prefix in shellNames) {
                return prefix to titlePath
            }
        }
        return null
    }

    /** Loose-but-safe path shape for a title remainder / mined path: one token,
     *  no JSON braces, and at least one separator or dot. */
    private fun isPathLike(s: String): Boolean {
        if (s.isEmpty() || s.length > 400) return false
        if (s.any { it.isWhitespace() || it == '{' || it == '[' || it == '"' || it == '\'' }) return false
        return s.startsWith("/") || s.startsWith("./") || s.startsWith("~") || s.contains('/') || s.contains('.')
    }

    /** Scan a truncated raw input preview for the first absolute path value of a
     *  known path key (paths survive only when they precede the content field). */
    private val rawPathKey =
        Regex("\"(?:file_path|path|filename|file|target_file)\"\\s*:\\s*\"(/[^\"\\\\]*)\"")
    private fun scanRawPathKey(inputPreview: String?): String? {
        if (inputPreview.isNullOrEmpty()) return null
        val m = rawPathKey.find(inputPreview) ?: return null
        return m.groupValues[1].takeIf { isPathLike(it) }
    }

    /** `*** Add/Update/Delete File: path` headers parsed from a real patch body. */
    private fun patchEntries(body: String): List<Pair<String, ArtifactOp>> {
        val paths = mutableListOf<Pair<String, ArtifactOp>>()
        for (line in body.split("\n")) {
            val t = line.trim()
            val idx = t.indexOf(':')
            if (idx <= 0) continue
            val head = t.substring(0, idx).trim()
            val rest = t.substring(idx + 1).trim()
            if (rest.isEmpty()) continue
            val op = when (head) {
                "*** Add File" -> ArtifactOp.ADDED
                "*** Update File" -> ArtifactOp.MODIFIED
                "*** Delete File" -> ArtifactOp.DELETED
                else -> continue
            }
            paths.add(rest to op)
        }
        return paths
    }

    /** Same headers regex-mined from a raw (escaped, truncated) input preview:
     *  inside the JSON string the header text is intact between `\n` escapes. */
    private val rawPatchHeader = Regex("""\*\*\* (Add|Update|Delete) File: ([^"\\\n]+)""")
    private fun patchEntriesFromRaw(inputPreview: String): List<Pair<String, ArtifactOp>> =
        rawPatchHeader.findAll(inputPreview).mapNotNull { m ->
            val op = when (m.groupValues[1]) {
                "Add" -> ArtifactOp.ADDED
                "Update" -> ArtifactOp.MODIFIED
                else -> ArtifactOp.DELETED
            }
            val p = m.groupValues[2].trim()
            if (isPathLike(p)) p to op else null
        }.toList()

    /** Mine the paired result output for the written path — the last source the
     *  server cannot truncate away (write tools echo what they did). Shell
     *  calls mine [conservatively][conservative]: the explicit wrote-to verbs
     *  only, because the generic abs-path scan below would swallow every path
     *  a command merely reads. */
    private val resultWroteTo =
        Regex("""(?:Successfully wrote to|File created successfully(?: at)?[:\s]+|Written to|Saved to)\s*([^\s"'`,]+)""")

    // 批v202: Chinese agents report the same event with these verbs
    // (CodeBuddy: 「已生成：/mnt/…/x.docx」). The separator is mandatory so the
    // captured path can't glue onto preceding prose ("已生成了" → 了 sep).
    private val resultWroteToCn =
        Regex("""(?:已生成|已创建|已写入|已保存到?)[：:至到\s了]\s*([^\s"'`,，。；！？（）「」『』【】、]+)""")
    private val resultUpdated = Regex("""(?:The file|File)\s+(/[^\s"'`]+\.\w{1,8})\s+(?:has been|was)\s+(?:updated|created|written|edited)""")
    private val genericAbsPath = Regex("""/[^\s"'`)\]]+\.[A-Za-z0-9]{1,8}""")

    private fun mineResultPaths(output: String?, conservative: Boolean = false): List<String> {
        if (output.isNullOrEmpty()) return emptyList()
        val trim = { s: String -> s.trimEnd('.', ',', ':', '"', '\'', ')', '，', '。', '；', '：', '）') }
        val wrote = (resultWroteTo.findAll(output) + resultWroteToCn.findAll(output)).mapNotNull { m ->
            val p = trim(m.groupValues[1])
            if (isPathLike(p)) p else null
        }.toList()
        if (wrote.isNotEmpty()) return wrote.distinct()
        resultUpdated.findAll(output).mapNotNull { m ->
            trim(m.groupValues[1]).takeIf { isPathLike(it) }
        }.toList().takeIf { it.isNotEmpty() }?.let { return it.distinct() }
        // 批v202: conservative mining (shell) stops here — see [resultWroteTo].
        if (conservative) return emptyList()
        // Last resort: any absolute path with an extension (patch results echo
        // `+++ /abs/path` diff lines; codex says "M /abs/path").
        return genericAbsPath.findAll(output).firstOrNull()?.let { m ->
            listOf(m.value).filter { isPathLike(it) }
        } ?: emptyList()
    }

    /** 批v202: document-family absolute paths mined from ASSISTANT summary text
     *  — the fallback net for products no write/edit/shell call ever named (a
     *  docx built inside a skill's own Bash, whose output never echoed the
     *  path). Absolute + office/pdf extensions only, URL-proofed via the
     *  lookbehind: prose mentions of relative paths or random code files are
     *  far too noisy to trust. The lookbehind rejects BOTH the scheme slashes
     *  (`://`) AND a URL's path slash (`example.com/a.pdf` — the `/a.pdf`
     *  candidate is preceded by a word char), so links can't leak in.
     *
     *  fengx.61 (user report: an HTML report built by a shell python script
     *  never showed): html/htm join the family — a converted report is exactly
     *  the artifact the card exists for, and the shell output of conversion
     *  scripts rarely echoes the wrote-to verbs, so the summary line ("文件：
     *  /root/x.html") is the only path source left. Backticked paths still
     *  match: a backtick isn't in the lookbehind set nor the excluded chars. */
    private val docAbsPath =
        Regex("""(?<![:/\w])/[^\s"'`(){}\[\]!?,;:，。；：！？（）「」『』《》、]+\.(?:docx|doc|xlsx|xls|pptx|ppt|pdf|html|htm)(?![.\w])""")

    private fun mineDocPaths(text: String?): List<String> {
        if (text.isNullOrEmpty()) return emptyList()
        // A sentence-ending dot would defeat the extension lookahead
        // ("…a.docx. Next" → ".docx." fails `(?![.\w])`); drop dots directly
        // followed by whitespace/end first.
        val cleaned = text.replace(Regex("""\.(?=\s|$)"""), " ")
        return docAbsPath.findAll(cleaned).map { it.value }.distinct().toList()
    }

    private fun labelOf(n: String): String = when (n) {
        in writeNames -> "Write"
        else -> "Edit"
    }

    /** Mirror ToolDerive's canonicalization: lowercase, strip the `mcp__x__` prefix. */
    private fun canonical(name: String): String {
        var n = name.lowercase()
        val idx = n.lastIndexOf("__")
        if (idx >= 0) n = n.substring(idx + 2)
        return n
    }

    private fun resolve(path: String, workingDir: String?): String {
        // fengx.82: Windows 服务器（feng-1）的产物/工作目录是 `D:\…` 盘符绝对路径 —
        // 不能当相对路径再拼 workingDir（会拼出 `D:\…/D:\…` 的伪相对串，服务器仍报
        // "Path must be relative"），识别后原样返回。分隔符必须跟在冒号后，POSIX
        // 文件名里的冒号（`x:y.md`，Linux 合法）不会误判。
        if (path.startsWith("/") ||
            (path.length >= 3 && path[0].isLetter() && path[1] == ':' && (path[2] == '/' || path[2] == '\\'))
        ) {
            return path
        }
        val wd = workingDir?.trim()?.trimEnd('/') ?: return path
        if (wd.isEmpty()) return path
        return "$wd/${path.removePrefix("./")}"
    }
}

/** Read a string field from a (possibly null) JsonObject; null if absent/non-string. */
private fun kotlinx.serialization.json.JsonObject?.string(key: String): String? {
    val prim = this?.get(key) as? kotlinx.serialization.json.JsonPrimitive ?: return null
    return if (prim.isString) prim.content else null
}
