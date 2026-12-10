package app.codeg.android.feature.sessiondetail

import app.codeg.android.core.model.ContentBlock
import app.codeg.android.core.model.ConversationOutline
import app.codeg.android.core.model.MessageTurn
import app.codeg.android.core.model.TurnRole
import java.time.Instant

/** One user message in the navigator: what it said, when, and where it is. */
data class MessageNavEntry(
    val turnId: String,
    /** 1-based, across the whole conversation. */
    val ordinal: Int,
    /** The message's first text, cut to [MessageNav.LABEL_MAX]; null for one with no text. */
    val label: String?,
    val sentAt: Instant,
    /** Its global turn index while it sits above the loaded window (the history must be paged
     *  in through it first); null once it is loaded. */
    val turnIndex: Int?,
)

/**
 * The message navigator's list (codeg web 0.44 `buildMessageNavEntries`; 批v203 D7 port of the
 * official MessageNav): one entry per user message, the ones above the loaded window from the
 * outline, numbered across the whole conversation. Pure, for tests.
 *
 * The fork's session opens on a tail window (fleet M1, `tailTurns = 120`); a tool-heavy session
 * spends that window on assistant turns, so the navigator must read the user messages above the
 * window from the server's outline or it would list only the loaded tail (dell pi session 411:
 * 1745 turns, 20 user messages, 19 of them above the tail window).
 */
object MessageNav {

    const val LABEL_MAX = 80

    /**
     * Whether [outline] can stand for the history above the window at [offset] whose seam is
     * [prefixHash] (web `outlinePrefix`): it must reach the window, and its first [offset] turns
     * must fingerprint to the window's prefix — otherwise the history was rewritten since, and
     * the positions name other turns. The usable prefix, or null.
     */
    fun outlinePrefix(outline: ConversationOutline, offset: Int, prefixHash: String?): List<MessageTurn>? {
        if (offset <= 0 || prefixHash == null) return null
        if (outline.turns.size < offset) return null
        if (outline.turns.size == offset) return outline.turns.takeIf { outline.prefixHash == prefixHash }
        val prefix = outline.turns.subList(0, offset)
        return prefix.takeIf { extendPrefixFingerprint(FNV_SEED_HEX, it) == prefixHash }
    }

    /**
     * [above] (the usable outline prefix, global turns `0 until offset`) then [loaded] (the
     * window and what this client folded in after it), one entry per user message; a turn listed
     * in both counts once.
     */
    fun entries(above: List<MessageTurn>, loaded: List<MessageTurn>): List<MessageNavEntry> {
        val out = ArrayList<MessageNavEntry>()
        val seen = HashSet<String>()
        fun add(turn: MessageTurn, index: Int?) {
            if (turn.role != TurnRole.USER || !seen.add(turn.id)) return
            out += MessageNavEntry(turn.id, out.size + 1, label(turn), turn.timestamp, index)
        }
        above.forEachIndexed { i, turn -> add(turn, i) }
        loaded.forEach { add(it, null) }
        return out
    }

    /** The first text, trimmed, cut at [LABEL_MAX] (web `extractUserMessage`). */
    fun label(turn: MessageTurn): String? {
        val text = turn.blocks.firstNotNullOfOrNull { (it as? ContentBlock.Text)?.text?.trim()?.takeIf { t -> t.isNotEmpty() } }
            ?: return null
        val line = text.replace(Regex("\\s+"), " ")
        return if (line.length > LABEL_MAX) line.take(LABEL_MAX - 3) + "..." else line
    }
}

/** The fingerprint of an empty prefix: FNV-1a 64's offset basis. */
internal const val FNV_SEED_HEX = "cbf29ce484222325"

private const val FNV_PRIME = 0x100000001b3UL
private val HEX16 = Regex("^[0-9a-f]{16}$")

/**
 * Chain-extend a transcript prefix fingerprint over [turns], bit for bit the server's
 * (`commands::turn_window::prefix_fingerprint`): per turn, FNV-1a 64 over the role tag byte
 * (user 0, assistant 1, system 2), then the timestamp's epoch milliseconds as 8 little-endian
 * bytes. No ids, on purpose: the server rewrites the in-flight prompt's id. Verified against a
 * production 0.47.1001 outline (session prefix hash matched exactly).
 *
 * [seedHex] is a prior fingerprint ([FNV_SEED_HEX] for an empty prefix). Null when it isn't
 * one — a caller can then not verify, and must not guess.
 */
internal fun extendPrefixFingerprint(seedHex: String, turns: List<MessageTurn>): String? {
    if (!HEX16.matches(seedHex)) return null
    var hash = seedHex.toULong(16)
    fun extend(byte: Int) {
        hash = (hash xor (byte and 0xff).toULong()) * FNV_PRIME
    }
    for (turn in turns) {
        extend(
            when (turn.role) {
                TurnRole.USER -> 0
                TurnRole.ASSISTANT -> 1
                TurnRole.SYSTEM -> 2
            },
        )
        var millis = turn.timestamp.toEpochMilli()
        repeat(8) {
            extend((millis and 0xff).toInt())
            millis = millis ushr 8
        }
    }
    return hash.toString(16).padStart(16, '0')
}
