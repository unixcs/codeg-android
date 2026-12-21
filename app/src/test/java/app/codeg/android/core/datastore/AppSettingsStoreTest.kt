package app.codeg.android.core.datastore

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Pure mapping tests for the AppSettings decode (batch v123 regression follow-up):
 * the Activity device-swipe toggle defaults to false and stands alone.
 * 批v150: the Folders twin toggle retired with the Folders tab; the floating-ball
 * prefs joined the same guard in batch v126.
 */
class AppSettingsStoreTest {

    @Test
    fun `defaults are off`() {
        val s = AppSettings()
        assertFalse(s.activityDeviceSwipe)
    }

    @Test
    fun `floating ball defaults are on medium and system font`() {
        val s = AppSettings()
        assertTrue("the ball is a primary nav surface — ships on", s.floatBallEnabled)
        assertEquals("medium", s.floatBallSize)
        assertEquals(1f, s.fontScale)
    }

    @Test
    fun `size tiers coerce to the three known ids`() {
        assertTrue(FLOAT_BALL_SIZES.containsAll(listOf("small", "medium", "large")))
        assertEquals(3, FLOAT_BALL_SIZES.size)
    }

    @Test
    fun `cycle depth defaults to five and clamps to the one-to-ten band`() {
        // 批v160 循环切最近会话: the depth is the ring size of recent sessions the
        // ball walks. Loader clamps corrupt prefs into the band, so the store can
        // never hand the hub a 0 / negative / huge ring.
        val s = AppSettings()
        assertEquals(5, s.floatBallCycleDepth)
        assertEquals(1, FLOAT_BALL_CYCLE_MIN)
        assertEquals(10, FLOAT_BALL_CYCLE_MAX)
    }

    @Test
    fun `session alert defaults are notify on and keepalive on`() {
        // 批v160 W8: the "agent needs you" notification ships ON (it is the point
        // of the batch). 批v176: the keep-alive foreground service also ships ON —
        // a killed process is blind to every event stream, and notifications are
        // the feature's whole point (the persistent LOW-priority row can be
        // dismissed); users who explicitly opt out keep their stored value.
        val s = AppSettings()
        assertTrue(s.notifyInteractiveEnabled)
        assertTrue(s.keepAliveEnabled)
        assertTrue(s.notifyTaskHeadsUp)
    }

    @Test
    fun `task result and device event notification defaults are both on`() {
        // 系统级通知体系: the second/third tiers ship ON like the interactive
        // tier — they are the point of the feature; each channel switch is
        // independent so users mute outcomes without losing alerts (or voice).
        val s = AppSettings()
        assertTrue(s.notifyTaskResultsEnabled)
        assertTrue(s.notifyDeviceEventsEnabled)
    }

    @Test
    fun `preferences key names stay distinct`() {
        // The Key constants pin the wire keys: a copy-paste that made two toggles
        // read the same DataStore key would pass compile and silently corrupt
        // settings. Same risk class for the batch-v126 ball keys (pos vs bindings
        // especially — both JSON strings). The retired folders_device_swipe key is
        // NOT asserted: an old install's stored value is simply ignored now.
        // (Kotlin hoists companion constants to static fields on the OUTER class —
        // the Companion object's own field table is empty; probe-verified.)
        val keys = AppSettingsStore::class.java.declaredFields
            .filter { it.type.simpleName == "Key" }
            .map { it.isAccessible = true; (it.get(null) as androidx.datastore.preferences.core.Preferences.Key<*>).name }
        assertEquals(1, keys.count { it == "activity_device_swipe" })
        assertEquals(1, keys.count { it == "float_ball_enabled" })
        assertEquals(1, keys.count { it == "float_ball_size" })
        assertEquals(1, keys.count { it == "font_scale" })
        assertEquals(1, keys.count { it == "float_ball_pos" })
        assertEquals(1, keys.count { it == "float_ball_bindings" })
        assertEquals(1, keys.count { it == "float_ball_cycle_depth" })
        assertEquals(1, keys.count { it == "notify_interactive_enabled" })
        assertEquals(1, keys.count { it == "notify_task_results" })
        assertEquals(1, keys.count { it == "notify_task_heads_up" })
        assertEquals(1, keys.count { it == "notify_device_events" })
        assertEquals(1, keys.count { it == "keep_alive_enabled" })
        assertEquals(1, keys.count { it == "task_swipe_mode" })
        // 批v160 W9: the session chip row's dimension, order and count sort.
        assertEquals(1, keys.count { it == "session_chip_mode" })
        assertEquals(1, keys.count { it == "project_chip_order" })
        assertEquals(1, keys.count { it == "project_chip_sort_by_count" })
        // 批v161: task-board shape + the two per-layout column counts.
        assertEquals(1, keys.count { it == "task_board_layout" })
        assertEquals(1, keys.count { it == "task_board_kanban_columns" })
        assertEquals(1, keys.count { it == "task_board_list_columns" })
        // 批v172 D3: the three per-interface font-scale keys.
        assertEquals(1, keys.count { it == "session_font_scale" })
        assertEquals(1, keys.count { it == "inbox_font_scale" })
        assertEquals(1, keys.count { it == "taskhub_font_scale" })
        // 批v172 D4/D5: light paper variant + body font ids.
        assertEquals(1, keys.count { it == "light_surface_id" })
        assertEquals(1, keys.count { it == "app_font_id" })
        // 批v196: agent-options sheet density keys.
        assertEquals(1, keys.count { it == "agent_options_model_columns" })
        assertEquals(1, keys.count { it == "agent_options_config_columns" })
        // 批v172 D7/补充1: quick-save memory + the workbench quick-card list.
        assertEquals(1, keys.count { it == "workbench_quick_cards" })
        // v1.0.1-fengx.78: 会话产物卡默认展开。
        assertEquals(1, keys.count { it == "session_artifacts_expanded_default" })
        assertEquals(1, keys.count { it == "quick_save_last_server" })
        assertEquals(1, keys.count { it == "quick_save_last_dir" })
        // And no key collides with another at all.
        assertEquals(keys.size, keys.toSet().size)
    }

    @Test
    fun `quick cards default to the pre-v172 four and roundtrip`() = runBlocking {
        // 批v172 补充1/D7: a missing key must NOT read as "no cards" — upgrade
        // has to keep the row the user already had. An explicitly stored empty
        // string IS "all off" (the user's choice, not corruption). quickSave is
        // opt-in: it joins only when the toggle adds it.
        val tmp = TemporaryFolder()
        tmp.create()
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            val dataStore = PreferenceDataStoreFactory.create(scope = scope) {
                File(tmp.root, "settings.preferences_pb")
            }
            val store = AppSettingsStore(dataStore)
            assertEquals(
                AppSettings.DEFAULT_WORKBENCH_QUICK_CARDS,
                store.settings.first().workbenchQuickCards,
            )
            assertEquals(listOf("quickTask", "folders", "search", "newSession"), store.settings.first().workbenchQuickCards)
            store.setWorkbenchQuickCards(listOf("quickTask", "quickSave", "stale-id"))
            store.setQuickSaveLast("srv-1", "notes/sub")
            val s = store.settings.first()
            assertEquals(listOf("quickTask", "quickSave", "stale-id"), s.workbenchQuickCards)
            assertEquals("srv-1", s.quickSaveLastServer)
            assertEquals("notes/sub", s.quickSaveLastDir)
            // All-off is a legal explicit state.
            store.setWorkbenchQuickCards(emptyList())
            assertTrue(store.settings.first().workbenchQuickCards.isEmpty())
        } finally {
            scope.cancel()
            tmp.delete()
        }
    }

    @Test
    fun `task swipe mode defaults to segments and only two modes are legal`() {
        // 批v160 W5: the task board's horizontal swipe steps the four status
        // columns by default; switching devices is the explicit opt-in. The
        // loader coerces unknown stored values back to the default, so a corrupt
        // pref can never strand the board.
        val s = AppSettings()
        assertEquals(TASK_SWIPE_SEGMENTS, s.taskSwipeMode)
        assertEquals(setOf("segments", "devices"), TASK_SWIPE_MODES)
        assertTrue(TASK_SWIPE_MODES.contains(TASK_SWIPE_SEGMENTS))
        assertTrue(TASK_SWIPE_MODES.contains(TASK_SWIPE_DEVICES))
    }

    @Test
    fun `task board layout defaults to a two-column kanban and a single list`() {
        // 批v161: phones open on the double-column kanban (the whole board in two
        // pages); list mode keeps the classic single column. Both counts are legal
        // only in 1..2 — the store coerces corrupt prefs into that band.
        val s = AppSettings()
        assertEquals(TASK_BOARD_KANBAN, s.taskBoardLayout)
        assertEquals(setOf("kanban", "list"), TASK_BOARD_LAYOUTS)
        assertEquals(2, s.taskBoardKanbanColumns)
        assertEquals(1, s.taskBoardListColumns)
    }

    @Test
    fun `interface font scales default to follow global`() {
        // 批v172 D3: 0 = follow the global font scale — existing users keep
        // today's look until they set a per-interface value.
        val s = AppSettings()
        assertEquals(0f, s.sessionFontScale)
        assertEquals(0f, s.inboxFontScale)
        assertEquals(0f, s.taskhubFontScale)
    }

    @Test
    fun `v161 board layout and column counts survive a real datastore roundtrip`() = runBlocking {
        // Read-side guard for the three v161 keys: a wrong Key, a missing map
        // branch or an unclamped int would silently show the defaults forever.
        val tmp = TemporaryFolder()
        tmp.create()
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            val dataStore = PreferenceDataStoreFactory.create(scope = scope) {
                File(tmp.root, "settings.preferences_pb")
            }
            val store = AppSettingsStore(dataStore)
            store.setTaskBoardLayout(TASK_BOARD_LIST)
            store.setTaskBoardKanbanColumns(1)
            store.setTaskBoardListColumns(2)
            val s = store.settings.first()
            assertEquals(TASK_BOARD_LIST, s.taskBoardLayout)
            assertEquals(1, s.taskBoardKanbanColumns)
            assertEquals(2, s.taskBoardListColumns)
            // Corrupt layout + out-of-band counts coerce instead of poisoning the board.
            store.setTaskBoardLayout("nonsense")
            store.setTaskBoardKanbanColumns(9)
            store.setTaskBoardListColumns(-3)
            val coerced = store.settings.first()
            assertEquals(TASK_BOARD_KANBAN, coerced.taskBoardLayout)
            assertEquals(2, coerced.taskBoardKanbanColumns)
            assertEquals(1, coerced.taskBoardListColumns)
        } finally {
            scope.cancel()
            tmp.delete()
        }
    }

    @Test
    fun `v78 session artifacts default collapsed and survives a real datastore roundtrip`() = runBlocking {
        // v1.0.1-fengx.78: 未设置 = 收起（默认 false）；开关写入后真实 DataStore
        // 回读为 true（读写双闸，同 v161 先例）。
        val tmp = TemporaryFolder()
        tmp.create()
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            val dataStore = PreferenceDataStoreFactory.create(scope = scope) {
                File(tmp.root, "settings.preferences_pb")
            }
            val store = AppSettingsStore(dataStore)
            assertFalse("未设置时默认收起", store.settings.first().sessionArtifactsExpandedDefault)
            store.setSessionArtifactsExpandedDefault(true)
            assertTrue(store.settings.first().sessionArtifactsExpandedDefault)
            store.setSessionArtifactsExpandedDefault(false)
            assertFalse(store.settings.first().sessionArtifactsExpandedDefault)
        } finally {
            scope.cancel()
            tmp.delete()
        }
    }

    @Test
    fun `session chip row defaults to devices, manual order empty, count sort off`() {
        // 批v160 W9: the chip row keeps its pre-W9 shape for existing users —
        // device chips, creation-ordered projects, no count sort.
        val s = AppSettings()
        assertEquals(SESSION_CHIP_DEVICES, s.sessionChipMode)
        assertEquals(setOf("devices", "projects"), SESSION_CHIP_MODES)
        assertTrue(SESSION_CHIP_MODES.contains(SESSION_CHIP_PROJECTS))
        assertTrue(s.projectChipOrder.isEmpty())
        assertFalse(s.projectChipSortByCount)
    }

    @Test
    fun `w9 chip keys survive a real datastore roundtrip`() = runBlocking {
        // R2-A P3: the pure-default tests above never exercise the READ side
        // (prefs → AppSettings). A real DataStore round-trip pins the three W9
        // keys end to end, including the unknown-mode coerce branch.
        val tmp = TemporaryFolder()
        tmp.create()
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            val dataStore = PreferenceDataStoreFactory.create(scope = scope) {
                File(tmp.root, "settings.preferences_pb")
            }
            val store = AppSettingsStore(dataStore)
            store.setSessionChipMode("projects")
            store.setProjectChipOrder(listOf("a", "b"))
            store.setProjectChipSortByCount(true)
            val s = store.settings.first()
            assertEquals("projects", s.sessionChipMode)
            assertEquals(listOf("a", "b"), s.projectChipOrder)
            assertTrue(s.projectChipSortByCount)
            // Corrupt input coerces instead of poisoning the chip row.
            store.setSessionChipMode("nonsense")
            assertEquals(SESSION_CHIP_DEVICES, store.settings.first().sessionChipMode)
        } finally {
            scope.cancel()
            tmp.delete()
        }
    }

    @Test
    fun `w5 swipe mode and w8 toggles survive a real datastore roundtrip`() = runBlocking {
        // Same read-side gap the w9 test closes, for the W5 board swipe and the
        // W8 notification/keepalive toggles — including the corrupt-mode coerce.
        val tmp = TemporaryFolder()
        tmp.create()
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            val dataStore = PreferenceDataStoreFactory.create(scope = scope) {
                File(tmp.root, "settings.preferences_pb")
            }
            val store = AppSettingsStore(dataStore)
            store.setTaskSwipeMode(TASK_SWIPE_DEVICES)
            store.setNotifyInteractiveEnabled(false)
            store.setKeepAliveEnabled(true)
            val s = store.settings.first()
            assertEquals(TASK_SWIPE_DEVICES, s.taskSwipeMode)
            assertFalse(s.notifyInteractiveEnabled)
            assertTrue(s.keepAliveEnabled)
            // Corrupt swipe mode coerces back to the default instead of
            // stranding the board.
            store.setTaskSwipeMode("nonsense")
            assertEquals(TASK_SWIPE_SEGMENTS, store.settings.first().taskSwipeMode)
        } finally {
            scope.cancel()
            tmp.delete()
        }
    }

    @Test
    fun `notification channel toggles survive a real datastore roundtrip`() = runBlocking {
        // 系统级通知体系: read-side guard for the two new channel switches —
        // the pure-default test above never exercises prefs → AppSettings.
        // Plain booleans: no coerce branch to probe, just the persisted value.
        val tmp = TemporaryFolder()
        tmp.create()
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            val dataStore = PreferenceDataStoreFactory.create(scope = scope) {
                File(tmp.root, "settings.preferences_pb")
            }
            val store = AppSettingsStore(dataStore)
            store.setNotifyTaskResultsEnabled(false)
            store.setNotifyDeviceEventsEnabled(false)
            var s = store.settings.first()
            assertFalse(s.notifyTaskResultsEnabled)
            assertFalse(s.notifyDeviceEventsEnabled)
            store.setNotifyTaskResultsEnabled(true)
            store.setNotifyDeviceEventsEnabled(true)
            s = store.settings.first()
            assertTrue(s.notifyTaskResultsEnabled)
            assertTrue(s.notifyDeviceEventsEnabled)
            // The untouched interactive switch stays at its default; keepalive's
            // default flipped to true in 批v176 (reliability-first), so a fresh
            // store decodes true — then an explicit OFF roundtrip proves the
            // setter still persists (the default must not mask a broken write).
            assertTrue(s.notifyInteractiveEnabled)
            assertTrue(s.keepAliveEnabled)
            store.setKeepAliveEnabled(false)
            assertFalse(store.settings.first().keepAliveEnabled)
        } finally {
            scope.cancel()
            tmp.delete()
        }
    }

    @Test
    fun `project chip order drops blank ids and keeps a reordered sequence`() = runBlocking {
        // R3-B defense in depth: a blank between commas (corrupt pref) is
        // filtered on BOTH the write and the read side, so orderedProjectChips
        // never even sees it.
        val tmp = TemporaryFolder()
        tmp.create()
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            val dataStore = PreferenceDataStoreFactory.create(scope = scope) {
                File(tmp.root, "settings.preferences_pb")
            }
            val store = AppSettingsStore(dataStore)
            store.setProjectChipOrder(listOf("b", "", "a"))
            store.setProjectChipSortByCount(true)
            val s = store.settings.first()
            assertEquals(listOf("b", "a"), s.projectChipOrder)
            assertTrue(s.projectChipSortByCount)
            store.setProjectChipSortByCount(false)
            assertFalse(store.settings.first().projectChipSortByCount)
        } finally {
            scope.cancel()
            tmp.delete()
        }
    }

    @Test
    fun `v172 interface font scales survive a real datastore roundtrip`() = runBlocking {
        // 批v172 D3: read-side guard for the three per-interface scales — the
        // setter band (0.5..2) and the 0 = follow-global sentinel must both
        // survive prefs → AppSettings, or the shell would scale the wrong tab.
        val tmp = TemporaryFolder()
        tmp.create()
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            val dataStore = PreferenceDataStoreFactory.create(scope = scope) {
                File(tmp.root, "settings.preferences_pb")
            }
            val store = AppSettingsStore(dataStore)
            store.setSessionFontScale(1.3f)
            store.setInboxFontScale(0.85f)
            store.setTaskhubFontScale(1.15f)
            val s = store.settings.first()
            assertEquals(1.3f, s.sessionFontScale)
            assertEquals(0.85f, s.inboxFontScale)
            assertEquals(1.15f, s.taskhubFontScale)
            // Out-of-band values clamp into 0.5..2; ≤0 means "follow global".
            store.setSessionFontScale(9f)
            store.setInboxFontScale(-3f)
            store.setTaskhubFontScale(0f)
            val coerced = store.settings.first()
            assertEquals(2f, coerced.sessionFontScale)
            assertEquals(0f, coerced.inboxFontScale)
            assertEquals(0f, coerced.taskhubFontScale)
        } finally {
            scope.cancel()
            tmp.delete()
        }
    }

    @Test
    fun `v172 light surface and app font default to stock ids`() {
        // 批v172 D4/D5: existing users keep today's look until they pick one.
        val s = AppSettings()
        assertEquals("default", s.lightSurfaceId)
        assertEquals("system", s.appFontId)
    }

    @Test
    fun `v172 light surface and app font ids survive a datastore roundtrip`() = runBlocking {
        // The store persists raw ids; LightSurface.from / AppFont.from coerce
        // unknown ones at the theme layer — pin that contract end to end.
        val tmp = TemporaryFolder()
        tmp.create()
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            val dataStore = PreferenceDataStoreFactory.create(scope = scope) {
                File(tmp.root, "settings.preferences_pb")
            }
            val store = AppSettingsStore(dataStore)
            store.setLightSurface("parchment")
            store.setAppFont("wenkai")
            val s = store.settings.first()
            assertEquals("parchment", s.lightSurfaceId)
            assertEquals("wenkai", s.appFontId)
            // Unknown ids pass through raw (the theme coerces, not the store).
            store.setLightSurface("nonsense")
            store.setAppFont("nonsense")
            val raw = store.settings.first()
            assertEquals("nonsense", raw.lightSurfaceId)
            assertEquals("nonsense", raw.appFontId)
        } finally {
            scope.cancel()
            tmp.delete()
        }
    }

    @Test
    fun `v196 agent option column prefs default and roundtrip`() = runBlocking {
        // Model density is opt-in (1); lower options default to automatic.
        // Corrupt numeric prefs clamp at read time so a bad write can't break UI.
        val tmp = TemporaryFolder()
        tmp.create()
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            val dataStore = PreferenceDataStoreFactory.create(scope = scope) {
                File(tmp.root, "settings.preferences_pb")
            }
            val store = AppSettingsStore(dataStore)
            assertEquals(1, store.settings.first().agentOptionsModelColumns)
            assertEquals(0, store.settings.first().agentOptionsConfigColumns)
            store.setAgentOptionsModelColumns(2)
            store.setAgentOptionsConfigColumns(3)
            val expanded = store.settings.first()
            assertEquals(2, expanded.agentOptionsModelColumns)
            assertEquals(3, expanded.agentOptionsConfigColumns)
            store.setAgentOptionsModelColumns(9)
            store.setAgentOptionsConfigColumns(4)
            val coerced = store.settings.first()
            assertEquals(2, coerced.agentOptionsModelColumns)
            assertEquals(3, coerced.agentOptionsConfigColumns)
            store.setAgentOptionsConfigColumns(0)
            assertEquals(0, store.settings.first().agentOptionsConfigColumns)
        } finally {
            scope.cancel()
            tmp.delete()
        }
    }

    @Test
    fun `审查R1 - enabling devices on a never-customized order materializes the full bar`() = runBlocking {
        val tmp = TemporaryFolder()
        tmp.create()
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            val dataStore = PreferenceDataStoreFactory.create(scope = scope) {
                File(tmp.root, "settings.preferences_pb")
            }
            val store = AppSettingsStore(dataStore)
            store.setDevicesTabEnabled(true)
            val settings = store.settings.first()
            assertTrue(settings.devicesTabEnabled)
            // Empty saved order → the whole bar materialized, DEVICES before 设置
            // (plain appending would have put DEVICES at the HEAD via the resolver).
            assertEquals(
                listOf("activity", "chats", "inbox", "tasks", "devices", "settings"),
                settings.homeTabOrder,
            )
        } finally {
            scope.cancel()
            tmp.delete()
        }
    }

    @Test
    fun `审查R1 - enabling with a saved order parks devices right before settings`() = runBlocking {
        val tmp = TemporaryFolder()
        tmp.create()
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            val dataStore = PreferenceDataStoreFactory.create(scope = scope) {
                File(tmp.root, "settings.preferences_pb")
            }
            val store = AppSettingsStore(dataStore)
            store.setHomeTabOrder(listOf("chats", "settings"))
            store.setDevicesTabEnabled(true)
            // The setter resolves against the full route list, so the saved pair
            // grows its missing tabs as a TAIL; devices lands right before the
            // saved settings. Contains "chats" → the read-side migration is a no-op.
            assertEquals(
                listOf("chats", "devices", "settings", "activity", "inbox", "tasks"),
                store.settings.first().homeTabOrder,
            )
        } finally {
            scope.cancel()
            tmp.delete()
        }
    }

    @Test
    fun `审查R1 - a saved order already mentioning devices stays untouched`() = runBlocking {
        val tmp = TemporaryFolder()
        tmp.create()
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            val dataStore = PreferenceDataStoreFactory.create(scope = scope) {
                File(tmp.root, "settings.preferences_pb")
            }
            val store = AppSettingsStore(dataStore)
            store.setHomeTabOrder(listOf("activity", "settings", "devices"))
            store.setDevicesTabEnabled(true)
            // The setter must not touch an order that already mentions devices.
            // The READ-side migrateHomeTabOrder (v152 spec: a saved order without
            // 会话 gains it right after 动态) still applies on the way out.
            assertEquals(
                listOf("activity", "chats", "settings", "devices"),
                store.settings.first().homeTabOrder,
            )
        } finally {
            scope.cancel()
            tmp.delete()
        }
    }

    @Test
    fun `审查R1 - disabling keeps the order and only flips the flag`() = runBlocking {
        val tmp = TemporaryFolder()
        tmp.create()
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            val dataStore = PreferenceDataStoreFactory.create(scope = scope) {
                File(tmp.root, "settings.preferences_pb")
            }
            val store = AppSettingsStore(dataStore)
            store.setDevicesTabEnabled(true)
            store.setDevicesTabEnabled(false)
            val settings = store.settings.first()
            assertFalse(settings.devicesTabEnabled)
            assertEquals(
                listOf("activity", "chats", "inbox", "tasks", "devices", "settings"),
                settings.homeTabOrder,
            )
        } finally {
            scope.cancel()
            tmp.delete()
        }
    }
    @Test
    fun `批v181 - device chip columns defaults to two and setter coerces into range`() = runBlocking {
        val tmp = TemporaryFolder()
        tmp.create()
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            val dataStore = PreferenceDataStoreFactory.create(scope = scope) {
                File(tmp.root, "settings-chip.preferences_pb")
            }
            val store = AppSettingsStore(dataStore)
            assertEquals(2, store.settings.first().deviceChipColumns)

            store.setDeviceChipColumns(3)
            assertEquals(2, store.settings.first().deviceChipColumns)
            store.setDeviceChipColumns(0)
            assertEquals(1, store.settings.first().deviceChipColumns)
            store.setDeviceChipColumns(1)
            assertEquals(1, store.settings.first().deviceChipColumns)
        } finally {
            scope.cancel()
            tmp.delete()
        }
    }
}
