package app.codeg.android.feature.sessiondetail

import app.codeg.android.core.model.ContentBlock
import app.codeg.android.core.model.ImageData
import app.codeg.android.core.model.MessageTurn
import app.codeg.android.core.model.PendingUserMessageSnapshot
import app.codeg.android.core.model.TurnRole
import app.codeg.android.core.model.UserMessageBlock
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

/** The cross-client viewer user-turn merge (official `pending_user_message` parity):
 *  sender-guard, id-dedup, block mapping — the rules that keep an attach-mid-turn
 *  client showing the user's prompt exactly once, then only via the real transcript. */
class MergeViewerUserTurnTest {

    private val now: Instant = Instant.parse("2026-12-11T12:00:00Z")

    private fun pending(
        id: String = "m1",
        vararg blocks: UserMessageBlock,
    ) = PendingUserMessageSnapshot(id, blocks.toList())

    private fun userTurn(id: String = "t1", text: String = "之前的问题") = MessageTurn(
        id = id,
        role = TurnRole.USER,
        blocks = listOf(ContentBlock.Text(text)),
        timestamp = now,
    )

    @Test
    fun `synthesizes a user turn from the pending message`() {
        val merged = mergeViewerUserTurn(
            existing = listOf(userTurn()),
            pending = pending("m1", UserMessageBlock.Text("接着排查"), UserMessageBlock.Image(ImageData("aGk=", "image/png", null))),
            senderInFlight = false,
            now = now,
        )
        assertEquals(2, merged.size)
        val viewer = merged[1]
        assertEquals("m1", viewer.id)
        assertEquals(TurnRole.USER, viewer.role)
        assertEquals(
            listOf(
                ContentBlock.Text("接着排查"),
                ContentBlock.Image(ImageData("aGk=", "image/png", null)),
            ),
            viewer.blocks,
        )
    }

    @Test
    fun `blank text and unknown blocks are dropped`() {
        val merged = mergeViewerUserTurn(
            existing = emptyList(),
            pending = pending(
                "m1",
                UserMessageBlock.Text("  "),
                UserMessageBlock.Unknown,
                UserMessageBlock.Text("真正的消息"),
            ),
            senderInFlight = false,
            now = now,
        )
        assertEquals(1, merged.size)
        assertEquals(listOf<ContentBlock>(ContentBlock.Text("真正的消息")), merged[0].blocks)
    }

    @Test
    fun `sender in flight keeps the optimistic copy alone`() {
        val existing = listOf(userTurn())
        assertEquals(
            existing,
            mergeViewerUserTurn(existing, pending("m1", UserMessageBlock.Text("重复")), senderInFlight = true, now = now),
        )
    }

    @Test
    fun `an id already in the transcript dedups away`() {
        // The server persists the prompt under the pending message id — once the
        // turn-end refetch lands that turn, the viewer copy must not double it.
        val existing = listOf(userTurn("m1"), userTurn("t9"))
        assertEquals(
            existing,
            mergeViewerUserTurn(existing, pending("m1", UserMessageBlock.Text("重复")), senderInFlight = false, now = now),
        )
    }

    @Test
    fun `nothing to render leaves the transcript untouched`() {
        val existing = listOf(userTurn())
        assertEquals(existing, mergeViewerUserTurn(existing, null, senderInFlight = false, now = now))
        assertEquals(
            existing,
            mergeViewerUserTurn(existing, pending("", UserMessageBlock.Text("x")), senderInFlight = false, now = now),
        )
        assertEquals(
            existing,
            mergeViewerUserTurn(existing, pending("m1", UserMessageBlock.Text(" ")), senderInFlight = false, now = now),
        )
        assertEquals(
            existing,
            mergeViewerUserTurn(existing, pending("m1"), senderInFlight = false, now = now),
        )
    }
}
