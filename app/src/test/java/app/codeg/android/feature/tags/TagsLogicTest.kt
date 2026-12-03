package app.codeg.android.feature.tags

import app.codeg.android.core.model.ConversationTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-logic tests for the tags rules (批v203 D6). The network paths are
 * integration-tested against a real server; here we lock the pieces that are cheap
 * to get subtly wrong: scope fitting, the filter's ANY/ALL matching and dead-tag
 * pruning, and TagAssignment's clock rule (a toggle during an in-flight write stands).
 */
class TagsLogicTest {

    private fun tag(id: Int, folderId: Int? = null, name: String = "t$id", sortOrder: Int = 0) =
        ConversationTag(id = id, folderId = folderId, name = name, color = "#cf222e", sortOrder = sortOrder)

    // ---- ConversationTags ----

    @Test
    fun globalFitsEverywhereAndFolderTagsFitOnlyTheirRoot() {
        val global = tag(1)
        val root = tag(2, folderId = 7)
        assertTrue(ConversationTags.fitsScope(global, scope = null))
        assertTrue(ConversationTags.fitsScope(global, scope = 7))
        assertTrue(ConversationTags.fitsScope(root, scope = 7))
        assertFalse(ConversationTags.fitsScope(root, scope = null))
        assertFalse(ConversationTags.fitsScope(root, scope = 9))
    }

    @Test
    fun chatFoldersOwnNoTagsAndWorktreesFollowTheirRoot() {
        // FolderDetail(id, name, path, …, parentId, isChat).
        val chat = app.codeg.android.core.model.FolderDetail(id = 3, name = "chat", path = "/c", isChat = true)
        val root = app.codeg.android.core.model.FolderDetail(id = 4, name = "repo", path = "/r")
        val worktree = app.codeg.android.core.model.FolderDetail(id = 5, name = "wt", path = "/r-wt", parentId = 4)
        assertNull(ConversationTags.scopeFolderId(chat))
        assertEquals(4, ConversationTags.scopeFolderId(root))
        assertEquals(4, ConversationTags.scopeFolderId(worktree))
    }

    @Test
    fun resolveDropsUnknownIdsAndSortsIntoDisplayOrder() {
        val byId = mapOf(
            1 to tag(1, sortOrder = 2),
            2 to tag(2, sortOrder = 1),
        )
        // Unknown id 9 dropped; the rest ordered by sortOrder.
        assertEquals(listOf(2, 1), ConversationTags.resolve(listOf(1, 9, 2), byId).map { it.id })
        assertEquals(emptyList<Int>(), ConversationTags.resolve(emptyList(), byId).map { it.id })
    }

    @Test
    fun nextColorTakesTheFirstStrongPresetNotUsedBeside() {
        val taken = listOf(tag(1, name = "a"), tag(2, name = "b")).map { it.copy(color = "#cf222e") } +
            tag(3).copy(color = "#bc4c00")
        assertEquals("#9a6700", ConversationTags.nextColor(taken))
        // An all-taken board cycles by count.
        val allStrong = ConversationTags.COLOR_PRESETS.take(9).mapIndexed { i, c -> tag(i).copy(color = c) }
        assertEquals("#cf222e", ConversationTags.nextColor(allStrong))
    }

    // ---- TagFilter ----

    @Test
    fun inactiveFilterPassesEverythingAndAnyNeedsOneAllNeedsEvery() {
        val conversation = app.codeg.android.core.model.ConversationSummary(
            id = 1,
            folderId = 0,
            agentType = app.codeg.android.core.model.AgentType.CLAUDE_CODE,
            status = app.codeg.android.core.model.ConversationStatus.COMPLETED,
            createdAt = java.time.Instant.EPOCH,
            updatedAt = java.time.Instant.EPOCH,
            tagIds = listOf(1, 2),
        )
        assertTrue(TagFilter.NONE.matches(conversation))
        assertTrue(TagFilter(tagIds = listOf(1)).matches(conversation))
        assertTrue(TagFilter(tagIds = listOf(1, 3)).matches(conversation)) // ANY
        assertFalse(TagFilter(tagIds = listOf(1, 3), mode = TagFilterMode.ALL).matches(conversation))
        assertTrue(TagFilter(tagIds = listOf(1, 2), mode = TagFilterMode.ALL).matches(conversation))
        assertFalse(TagFilter(tagIds = listOf(1)).matches(conversation.copy(tagIds = emptyList())))
    }

    @Test
    fun prunedDropsDeadIdsAndKeepsOrder() {
        val filter = TagFilter(tagIds = listOf(1, 2, 3))
        assertEquals(listOf(1, 3), filter.pruned(setOf(1, 3, 4)).tagIds)
        assertEquals(filter, filter.pruned(setOf(1, 2, 3, 4))) // same ids, same instance semantics
    }

    // ---- TagAssignment ----

    @Test
    fun toggleThenWriteCarriesEverythingAndSuccessAdoptsTheServer() {
        val a = TagAssignment(confirmed = setOf(1))
        a.toggle(2)
        a.toggle(1) // remove
        val write = a.nextWrite()!!
        assertEquals(listOf(2), write.add)
        assertEquals(listOf(1), write.remove)
        a.succeeded(write, server = setOf(2))
        assertEquals(setOf(2), a.desired)
        assertNull(a.nextWrite())
    }

    @Test
    fun aToggleDuringAnInFlightWriteStandsEitherWay() {
        val a = TagAssignment(confirmed = setOf(1))
        a.toggle(2) // write out: add 2
        val write = a.nextWrite()!!
        a.toggle(3) // while the write is out
        a.succeeded(write, server = setOf(1, 2))
        // 1 and 2 settled (the server has both); 3 was toggled after the write
        // was computed — it was never settled, so it stays wanted either way.
        assertEquals(setOf(1, 2, 3), a.desired)
        assertEquals(listOf(3), a.nextWrite()!!.add)
    }

    @Test
    fun failurePutsUntouchedTagsBackWhereTheServerHasThem() {
        val a = TagAssignment(confirmed = setOf(1))
        a.toggle(2)
        val write = a.nextWrite()!!
        a.failed(write)
        assertEquals(setOf(1), a.desired)
        assertNull(a.nextWrite())
    }
}
