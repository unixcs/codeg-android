package app.codeg.android.feature.sessiondetail

import app.codeg.android.core.model.ContentBlock
import app.codeg.android.core.model.MessageTurn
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
     *  mined before giving up. Ops are PER FILE (patch headers carry Add/Update/
     *  Delete; the flat [op] backs mined paths). */
    private data class Call(val op: ArtifactOp, val writes: List<Pair<String, ArtifactOp>>, val label: String)

    private const val PATH_KEYS = "file_path,path,filename,file,target_file"
    private val docExts = setOf("md", "markdown", "txt", "html", "htm")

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
                        // result output as the last intact path source.
                        val writes = call.writes.ifEmpty {
                            mineResultPaths(block.outputPreview).map { resolve(it, workingDir) to call.op }
                        }
                        for ((path, op) in writes) {
                            seen += 1
                            byPath[path] = SessionArtifact(
                                path = path,
                                name = path.substringAfterLast('/'),
                                dirTail = if (path.contains('/')) path.substringBeforeLast('/').substringAfterLast('/') else "",
                                ext = path.substringAfterLast('.', "").lowercase(),
                                toolLabel = call.label,
                                op = call.op,
                                isDocLike = path.substringAfterLast('.', "").lowercase() in docExts,
                                lastSeen = seen,
                            )
                        }
                    }
                    else -> Unit
                }
            }
        }
        return byPath.values.sortedByDescending { it.lastSeen }
    }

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

    /**
     * Resolve the canonical tool identity behind a persisted `tool_name`.
     * Priority: `meta.claudeCode.toolName` (zcode/ACP's clean stamp) → a
     * `"Tool: rest"` title prefix → the raw name. Returns the canonical name
     * plus the title remainder (a path candidate for Write/Edit titles); null
     * when nothing maps to a write/edit/patch tool.
     */
    private fun resolveIdentity(name: String, meta: JsonObject?): Pair<String, String?> {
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
                if (c in writeNames || c in editNames || c in patchNames) return c to titlePath
            }
        }
        val n = canonical(name)
        if (n in writeNames || n in editNames || n in patchNames) return n to null
        if (idx > 0) {
            val prefix = canonical(name.substring(0, idx).trim())
            if (prefix in writeNames || prefix in editNames || prefix in patchNames) return prefix to titlePath
        }
        // Pair is invariant: `null to null` infers Pair<Nothing?, Nothing?> and
        // will not assign to Pair<String, String?> — construct with explicit types.
        return Pair<String, String?>(null, null)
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
     *  server cannot truncate away (write tools echo what they did). */
    private val resultWroteTo = Regex("""(?:Successfully wrote to|File created successfully[:\s]+|Written to)\s*([^\s"'`,]+)""")
    private val resultUpdated = Regex("""(?:The file|File)\s+(/[^\s"'`]+\.\w{1,8})\s+(?:has been|was)\s+(?:updated|created|written|edited)""")
    private val genericAbsPath = Regex("""/[^\s"'`)\]]+\.[A-Za-z0-9]{1,8}""")

    private fun mineResultPaths(output: String?): List<String> {
        if (output.isNullOrEmpty()) return emptyList()
        val trim = { s: String -> s.trimEnd('.', ',', ':', '"', '\'', ')') }
        resultWroteTo.findAll(output).mapNotNull { m ->
            val p = trim(m.groupValues[1])
            if (isPathLike(p)) p else null
        }.toList()
            .takeIf { it.isNotEmpty() }
            ?.let { return it.distinct() }
        resultUpdated.findAll(output).mapNotNull { m ->
            trim(m.groupValues[1]).takeIf { isPathLike(it) }
        }.toList().takeIf { it.isNotEmpty() }?.let { return it.distinct() }
        // Last resort: any absolute path with an extension (patch results echo
        // `+++ /abs/path` diff lines; codex says "M /abs/path").
        return genericAbsPath.findAll(output).firstOrNull()?.let { m ->
            listOf(m.value).filter { isPathLike(it) }
        } ?: emptyList()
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
        if (path.startsWith("/")) return path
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
