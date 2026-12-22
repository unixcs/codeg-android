package app.codeg.android.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/** Light / Dark / System appearance, mirroring the iOS `AppearanceMode`. */
enum class ThemeMode(val id: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark");

    companion object {
        fun from(id: String?): ThemeMode = entries.firstOrNull { it.id == id } ?: SYSTEM
    }
}

/** App-wide appearance preferences. [accentId] maps to a design-system palette. */
data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val accentId: String = DEFAULT_ACCENT,
    /** Bottom-tab display order as route names ("chats", "folders", …). Missing
     *  entries fall back to their enum order; unknown names are dropped. */
    val homeTabOrder: List<String> = emptyList(),
    /** 批v152: bottom-tab routes hidden by the user (Settings shows all five, the
     *  bar/rail renders `all - hidden`). SETTINGS is never hideable — the settings
     *  page is the only way back, so it is filtered out of the stored list too. */
    val hiddenHomeTabs: List<String> = emptyList(),
    /** Route name of the tab the app opens on cold start (default: activity). */
    val startTab: String = DEFAULT_START_TAB,
    /** 批v180-B: opt-in sixth bottom tab into the devices overview. Default OFF —
     *  the projects tab (文件) and the ball's devicesOverview action already reach
     *  the same screen; the tab is for people who want it pinned in the bar. */
    val devicesTabEnabled: Boolean = false,
    /** 批v152: workbench 总览区 (stats + quick row) folded by default on cold start.
     *  A per-session manual toggle still wins for the rest of the process. */
    val workbenchOverviewExpandedDefault: Boolean = true,
    /** 批v152: workbench 需要处理区 folded by default on cold start. */
    val workbenchAttentionExpandedDefault: Boolean = true,
    /** v1.0.1-fengx.78: 会话详情页「本会话产物」卡默认展开与否（本地偏好）。
     *  未设置 = false = 默认收起；面板始终可手动展开。 */
    val sessionArtifactsExpandedDefault: Boolean = false,
    /** Horizontal swipe between devices while on the Activity tab (default: off).
     *  批v150: the Folders twin toggle retired with the Folders tab. */
    val activityDeviceSwipe: Boolean = false,
    /** Floating ball on/off (batch v126; default on — it's a primary nav surface). */
    val floatBallEnabled: Boolean = true,
    /** Floating ball size tier: "small" | "medium" | "large" (unknown → medium). */
    val floatBallSize: String = DEFAULT_FLOAT_BALL_SIZE,
    /** 批v160: how many recent sessions 「循环切最近会话」 walks (1..10, running
     *  sessions first per the list registration order). */
    val floatBallCycleDepth: Int = DEFAULT_FLOAT_BALL_CYCLE_DEPTH,
    /** Inbox "new idea" button placement (批v151): "corner" = classic M3 FAB
     *  bottom-right (default) | "centerWide" = bottom-center pill half the
     *  screen wide (either thumb reaches it). */
    val inboxNewIdeaStyle: String = DEFAULT_INBOX_IDEA_STYLE,
    /** 批v160: idea list columns — 1 = classic single column (default),
     *  2 = two-column grid for denser scanning. */
    val inboxColumns: Int = DEFAULT_INBOX_COLUMNS,
    /** 批v160 W8: system notification when an agent blocks waiting on the user
     *  (permission / question / plan approval). Default ON. */
    val notifyInteractiveEnabled: Boolean = true,
    /** 系统级通知体系: task-board outcomes (done / failed) + turn completions
     *  posted on the task_results channel. Default ON. */
    val notifyTaskResultsEnabled: Boolean = true,
    /** 批v176: 任务完成 · 悬浮提醒 — ON posts result notifications on the HIGH
     *  `task_results_priority` channel (banner + lock-screen), OFF falls back to
     *  the DEFAULT `task_results` channel (shade only). Default ON. */
    val notifyTaskHeadsUp: Boolean = true,
    /** 批v179: 回合完成提醒 — its own gate (was lumped in with task results).
     *  批v199 default ON (was OFF): the shipped OFF default silently ate every
     *  per-turn alert for upgraders who never touched the new switch — reported
     *  as "最新几个版本收不到任务完成通知". Pre-v179 behaviour (alert on) is the
     *  expectation; the heads-up switch already carries the noise. Users who
     *  explicitly turned it off keep their stored value. */
    val notifyTurnEnabled: Boolean = true,
    /** 系统级通知体系: device-offline alerts on the silent device_events channel.
     *  Default ON. */
    val notifyDeviceEventsEnabled: Boolean = true,
    /** 批v160 W8: keep the interaction listener alive in the background via a
     *  foreground service (dataSync). 批v176 default ON: notifications are the
     *  feature's whole point and a killed process is blind to every event
     *  stream; the owner is a single user who prefers reliability, and the
     *  persistent LOW-priority shade row can be dismissed. Users who explicitly
     *  turned it off keep their stored value. */
    val keepAliveEnabled: Boolean = true,
    /** 批v177: show a native-share button in each AI reply's footer (session
     *  detail timeline). Default ON. */
    val shareAssistantMessages: Boolean = true,
    /** 批v195: the doc preview's last-used share format — "text"/"file"; null
     *  = first use, the smart default applies (long doc → file). */
    val docShareMode: String? = null,
    /** fengx.81: the HTML preview's remembered open mode — "browser"/"text"/
     *  "file"; null = ask every time via the bottom sheet. */
    val htmlOpenMode: String? = null,
    /** 批v208: tag of the last OTA update the app POSTED a notification for.
     *  Device-local by design (NOT in the SyncPref list) — knowing that phone A
     *  already saw fengx.66 says nothing about phone B. Startup check only
     *  re-announces when the tag differs. */
    val otaLastNotifiedTag: String = "",
    /** 批v160 W5: the Tasks tab's horizontal-swipe semantics — "segments" =
     *  step between the board's four kanban columns (default), "devices" =
     *  the cross-device sequence (the pre-v160 behavior). */
    val taskSwipeMode: String = DEFAULT_TASK_SWIPE_MODE,
    /** 批v161: the task board's shape — "kanban" (default, the web-parity
     *  board) or "list" (the pre-v160 four-status tabs + one list). */
    val taskBoardLayout: String = DEFAULT_TASK_BOARD_LAYOUT,
    /** 批v161: columns shown per kanban page — 1 or 2 (default 2 on phones so a
     *  narrow screen sees two complete columns; tablets keep all four). */
    val taskBoardKanbanColumns: Int = DEFAULT_TASK_BOARD_KANBAN_COLUMNS,
    /** 批v161: list mode's column count — 1 (default, the classic single list)
     *  or 2 (a denser two-column grid). */
    val taskBoardListColumns: Int = DEFAULT_TASK_BOARD_LIST_COLUMNS,
    /** 批v174 P2: the projects tab's layout — 1 (the classic single grouped
     *  list) or 2 (a card grid; actual columns scale with width, 2 on phones
     *  / 3 on tablets). Default 2 per 拍板 P2 (卡片网格 + 顶栏切换 + 记忆). */
    val projectListColumns: Int = DEFAULT_PROJECT_LIST_COLUMNS,
    /** 批v179: the 添加到项目 sheet's grid columns — 1 (classic single list),
     *  2 (default, denser two-column cards) or 3 (wide screens). */
    val addToProjectColumns: Int = DEFAULT_ADD_TO_PROJECT_COLUMNS,
    /** 批v181: the devices-overview folder-chip grid — 1 (full-width rows)
     *  or 2 (default, two equal-width columns per row). */
    val deviceChipColumns: Int = DEFAULT_DEVICE_CHIP_COLUMNS,
    /** 批v196: agent-options model picker layout — 1 = the official-style,
     *  easy-to-hit single rows; 2 = an optional denser two-column grid. */
    val agentOptionsModelColumns: Int = DEFAULT_AGENT_OPTIONS_MODEL_COLUMNS,
    /** 批v197: agent-options mode/effort/config layout — 0 = automatic
     *  (1..3 columns from label length), or an explicit 1..3 columns. Long
     *  labels still fall back to a single column at render time. */
    val agentOptionsConfigColumns: Int = DEFAULT_AGENT_OPTIONS_CONFIG_COLUMNS,
    /** v1.0.1-fengx.80: agents settings screen — compact rows (name + controls
     *  only, description/version hidden) vs the detailed three-line cards. */
    val agentsListCompact: Boolean = false,
    /** v1.0.1-fengx.80: agents settings screen column count (1..2). Two columns
     *  + compact rows keep every launch/visibility toggle one tap away without
     *  scrolling. */
    val agentsListColumns: Int = DEFAULT_AGENTS_LIST_COLUMNS,
    /** 批v179: the sheet's project order — "count" (most sessions first, the
     *  拍板 default), "manual" (sortOrder), "name", "created" (newest first). */
    val addToProjectSort: String = DEFAULT_ADD_TO_PROJECT_SORT,
    /** 批v183: the file browsers' sort — "name" (dirs first, alpha, the legacy
     *  order), "size" (dirs first by name, then biggest files first), 批v194 adds
     *  "time" (mtime, dirs keep alpha) and "type" (extension alpha). */
    val fileSortMode: String = DEFAULT_FILE_SORT_MODE,
    /** 批v194: the sort direction. The absent-flag default resolves per mode at
     *  read time ([defaultFileSortDesc]) — legacy "size" was biggest-first and
     *  "time" exists to surface the just-written file, so both ship descending. */
    val fileSortDesc: Boolean = false,
    /** 批v179: the 动态 tab's RECENT window in hours — 24 (default), 48, 72
     *  (3 days), 120 (5), 168 (7) or 0 = everything the feed has loaded. */
    val activityWindowHours: Int = DEFAULT_ACTIVITY_WINDOW_HOURS,
    /** 批v179: show only RECENT sessions that finished unread (the blue dot). */
    val activityUnreadOnly: Boolean = false,
    /** 批v160 W9: the top chip row's dimension on 动态/会话 — "devices" (default,
     *  the pre-v160 row) or "projects" (全部 + project chips + 未添加). */
    val sessionChipMode: String = DEFAULT_SESSION_CHIP_MODE,
    /** 批v168: the session row's swipe bindings — action ids from the long-press
     *  menu catalog, or "none" to disable that direction (right swipe defaults
     *  to 加入任务板, left swipe to 复制会话引用). The feature layer resolves the
     *  id ([app.codeg.android.feature.sessions.SessionSwipeAction.from]). */
    val sessionSwipeLeftAction: String = DEFAULT_SESSION_SWIPE_LEFT,
    val sessionSwipeRightAction: String = DEFAULT_SESSION_SWIPE_RIGHT,
    /** 批v171: master switch for the session-row swipe gestures (default on). */
    val sessionSwipeEnabled: Boolean = true,
    /** 批v171: the inbox idea card's swipe bindings (默认左=复制引用 右=派发).
     *  Ids from INBOX_SWIPE_ACTIONS, or "none". */
    val inboxSwipeLeftAction: String = DEFAULT_INBOX_SWIPE_LEFT,
    val inboxSwipeRightAction: String = DEFAULT_INBOX_SWIPE_RIGHT,
    /** 批v171: master switch for the inbox card swipe gestures (default on). */
    val inboxSwipeEnabled: Boolean = true,
    /** 批v160 W9: the projects' manual left-to-right chip order (project ids).
     *  Missing ids append after the known ones; stale ids are ignored. */
    val projectChipOrder: List<String> = emptyList(),
    /** 批v160 W9: order projects by session count (desc) instead of the manual
     *  order. Default OFF — the manual order wins. */
    val projectChipSortByCount: Boolean = false,
    /** Multiplier ladder over the system font scale (0.85 / 1.0 / 1.15 / 1.3). */
    val fontScale: Float = 1f,
    /** 批v172 D3: per-interface font scale — ABSOLUTE multiplier over the SYSTEM
     *  scale, replacing the global one for that interface. 0 = follow global.
     *  Legal values are the FONT_STEPS ladder (or 0); anything else is cleaned
     *  on read back into the usable band. */
    val sessionFontScale: Float = 0f,
    val inboxFontScale: Float = 0f,
    val taskhubFontScale: Float = 0f,
    /** 批v171（经典外观）: false = restrained selected-state (v170 浅灰, default),
     *  true = the pre-v170 accent-fill skin — one toggle, four colour roles. */
    val classicLook: Boolean = false,
    /** 批v172 D4: light-mode paper variant ("default"/"parchment"/"sage"/"gray");
     *  dark mode ignores it. Unknown ids fall back at the theme layer. */
    val lightSurfaceId: String = DEFAULT_LIGHT_SURFACE,
    /** 批v172 D5: app-wide body font ("system"/"wenkai"/"serif"); unknown ids
     *  fall back to the platform default at the theme layer. */
    val appFontId: String = DEFAULT_APP_FONT,
    /** Dispatch-sheet defaults (v1.0.1-fengx.34): preselected device id, folder
     *  id/name and agent wire name. Blank device / id <= 0 / blank agent = unset
     *  (the sheet opens with its previous no-default behavior). */
    val dispatchDefaultDevice: String = "",
    val dispatchDefaultFolderId: Int = -1,
    val dispatchDefaultFolderName: String = "",
    val dispatchDefaultAgent: String = "",
    /** P0: remember the board form's 「创建后立即开始」 choice (default off —
     *  a tap on 创建任务 must not silently start a run). */
    val taskAutoStartDefault: Boolean = false,
    /** 批v172 补充1: which workbench quick-row cards are visible, in their fixed
     *  catalog order ("quickTask"/"folders"/"search"/"quickSave"/"newSession").
     *  Unknown/stale ids are ignored at the widget layer. */
    val workbenchQuickCards: List<String> = DEFAULT_WORKBENCH_QUICK_CARDS,
    /** 批v172 D7: the quick-save sheet's last-used device + root-relative dir,
     *  re-prefilled on the next open (dir only honoured when the device matches). */
    val quickSaveLastServer: String = "",
    val quickSaveLastDir: String = "",
) {
    companion object {
        // 批v150 §2.1 克制的青蓝：持久化层默认值必须与 AccentPalette.DEFAULT 的
        // id 一致（那边只兜「未知 id」，新用户拿到的是这里的值）。显式选过
        // 配色的用户存的是自己的 id，不受影响。
        const val DEFAULT_ACCENT = "teal"
        const val DEFAULT_LIGHT_SURFACE = "default"
        const val DEFAULT_APP_FONT = "system"
        /** 批v172 补充1: the pre-v172 quick row (4 cards) is the no-pref default;
         *  quickSave stays opt-in via settings so the row never crowds unprompted. */
        val DEFAULT_WORKBENCH_QUICK_CARDS = listOf("quickTask", "folders", "search", "newSession")
        // The app opens on the workbench unless the user picked another start tab.
        const val DEFAULT_START_TAB = "activity"
        const val DEFAULT_FLOAT_BALL_SIZE = "medium"
        const val DEFAULT_FLOAT_BALL_CYCLE_DEPTH = 5
        const val DEFAULT_INBOX_IDEA_STYLE = INBOX_IDEA_STYLE_CORNER
        const val DEFAULT_INBOX_COLUMNS = 1
        // 批v171: inbox card swipe defaults mirror the session row's spirit —
        // 左滑复制引用，右滑该域的高频主动作（收件箱=派发）。
        const val DEFAULT_INBOX_SWIPE_LEFT = "copy"
        const val DEFAULT_INBOX_SWIPE_RIGHT = "dispatch"
        const val DEFAULT_TASK_SWIPE_MODE = TASK_SWIPE_SEGMENTS
        const val DEFAULT_TASK_BOARD_LAYOUT = TASK_BOARD_KANBAN
        const val DEFAULT_TASK_BOARD_KANBAN_COLUMNS = 2
        const val DEFAULT_TASK_BOARD_LIST_COLUMNS = 1
        // 批v174 P2: the projects tab defaults to the card grid (拍板 P2) — the
        // top-bar toggle flips back to the single grouped list.
        const val DEFAULT_PROJECT_LIST_COLUMNS = 2
        // 批v179: the 添加到项目 sheet defaults to two-column cards ordered by
        // session count (拍板 2026-11-14 — 常用项目沉底要下滑的痛点).
        const val DEFAULT_ADD_TO_PROJECT_COLUMNS = 2
        // 批v181: overview chips default to two columns — the rc.18 single
        // stack was the "界面乱" complaint.
        const val DEFAULT_DEVICE_CHIP_COLUMNS = 2
        // 批v196: default to the precise single-row model picker; density is
        // opt-in so the first experience keeps generous touch targets.
        const val DEFAULT_AGENT_OPTIONS_MODEL_COLUMNS = 1
        const val DEFAULT_AGENTS_LIST_COLUMNS = 1
        const val DEFAULT_AGENT_OPTIONS_CONFIG_COLUMNS = 0
        const val DEFAULT_ADD_TO_PROJECT_SORT = ADD_TO_PROJECT_SORT_COUNT
        const val DEFAULT_FILE_SORT_MODE = FILE_SORT_MODE_NAME
        const val DEFAULT_ACTIVITY_WINDOW_HOURS = 24
        const val DEFAULT_SESSION_CHIP_MODE = SESSION_CHIP_DEVICES
        const val DEFAULT_SESSION_SWIPE_LEFT = "copy"
        const val DEFAULT_SESSION_SWIPE_RIGHT = "board"
        /** The initial value [AppSettingsStore.settings] exposes before DataStore's
         *  first emission; used to detect "settings not loaded yet". */
        val INITIAL = AppSettings()
    }
}

/** The tab routes in the enum's default order. Kept as plain strings so the
 *  data layer stays free of UI types (feature/main's HomeTab mirrors this list).
 *  批v180-B: "devices" joins (the opt-in overview tab). */
private val HOME_TAB_ROUTES = listOf("activity", "chats", "inbox", "tasks", "devices", "settings")

/**
 * 批v152 read-side migration: orders saved before 会话 returned as a tab never
 * mention its route, and the tab order resolver appends unknown tabs AFTER the
 * saved ones — which would park 会话 behind 设置. Insert it right after 动态 so an
 * upgraded bar matches the fresh-install default instead of a surprise tail slot.
 */
internal fun migrateHomeTabOrder(saved: List<String>): List<String> {
    // 批v153: dedupe like the other resolvers — a corrupted stored order must not
    // leak duplicate routes into the bar (the writer can't produce them; the
    // storage layer can). Same defense HomeTab.orderedBy got in v153 R1.
    val clean = saved.distinct()
    if (clean.isEmpty() || "chats" in clean) return clean
    val after = clean.indexOf("activity")
    return if (after < 0) listOf("chats") + clean
    else clean.toMutableList().apply { add(after + 1, "chats") }
}

/** The order a cold start/bar renders: saved known routes first, then every tab
 *  the order does not mention yet (same rule as HomeTab.orderedBy). */
private fun resolvedTabOrder(saved: List<String>): List<String> =
    (saved.filter { it in HOME_TAB_ROUTES } + HOME_TAB_ROUTES.filterNot { it in saved }).distinct()

/**
 * Persists appearance + shell settings (theme, accent, bottom-tab order, cold-start
 * tab). Applied app-wide instantly; never synced to the server (matches iOS).
 */
@Singleton
class AppSettingsStore @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) {
    /** Last settings emission (null until DataStore's first read). A ViewModel
     *  created after the app reports settings loaded can seed derived state from
     *  the real values instead of flashing the defaults for a frame. */
    @Volatile
    private var latest: AppSettings? = null
    val current: AppSettings? get() = latest

    val settings: Flow<AppSettings> = dataStore.data.map { prefs ->
        AppSettings(
            themeMode = ThemeMode.from(prefs[MODE]),
            accentId = prefs[ACCENT] ?: AppSettings.DEFAULT_ACCENT,
            // Comma-joined route names: DataStore's stringSet doesn't guarantee order,
            // and the whole point of this pref is the ordering. Route names contain
            // no commas.
            homeTabOrder = migrateHomeTabOrder(
                prefs[TAB_ORDER]?.split(',')?.filter { it.isNotBlank() }.orEmpty(),
            ),
            hiddenHomeTabs = prefs[HIDDEN_TABS]?.split(',')?.filter { it.isNotBlank() }.orEmpty(),
            startTab = prefs[START_TAB] ?: AppSettings.DEFAULT_START_TAB,
            devicesTabEnabled = prefs[DEVICES_TAB_ENABLED] ?: false,
            workbenchOverviewExpandedDefault = prefs[WORKBENCH_OVERVIEW_DEFAULT] ?: true,
            workbenchAttentionExpandedDefault = prefs[WORKBENCH_ATTENTION_DEFAULT] ?: true,
            sessionArtifactsExpandedDefault = prefs[SESSION_ARTIFACTS_EXPANDED_DEFAULT] ?: false,
            activityDeviceSwipe = prefs[ACTIVITY_DEVICE_SWIPE] ?: false,
            floatBallEnabled = prefs[FLOAT_BALL_ENABLED] ?: true,
            floatBallSize = prefs[FLOAT_BALL_SIZE]?.takeIf { it in FLOAT_BALL_SIZES } ?: AppSettings.DEFAULT_FLOAT_BALL_SIZE,
            floatBallCycleDepth = (prefs[FLOAT_BALL_CYCLE_DEPTH] ?: AppSettings.DEFAULT_FLOAT_BALL_CYCLE_DEPTH)
                .coerceIn(FLOAT_BALL_CYCLE_MIN, FLOAT_BALL_CYCLE_MAX),
            inboxNewIdeaStyle = prefs[INBOX_NEW_IDEA_STYLE]?.takeIf { it in INBOX_IDEA_STYLES }
                ?: AppSettings.DEFAULT_INBOX_IDEA_STYLE,
            inboxColumns = (prefs[INBOX_COLUMNS] ?: AppSettings.DEFAULT_INBOX_COLUMNS).coerceIn(1, 2),
            notifyInteractiveEnabled = prefs[NOTIFY_INTERACTIVE_ENABLED] ?: true,
            notifyTaskResultsEnabled = prefs[NOTIFY_TASK_RESULTS_ENABLED] ?: true,
            notifyTaskHeadsUp = prefs[NOTIFY_TASK_HEADS_UP] ?: true,
            notifyTurnEnabled = prefs[NOTIFY_TURN_ENABLED] ?: true,
            notifyDeviceEventsEnabled = prefs[NOTIFY_DEVICE_EVENTS_ENABLED] ?: true,
            keepAliveEnabled = prefs[KEEP_ALIVE_ENABLED] ?: true,
            shareAssistantMessages = prefs[SHARE_ASSISTANT_MESSAGES] ?: true,
            docShareMode = prefs[DOC_SHARE_MODE]?.takeIf { it in DOC_SHARE_MODES },
            htmlOpenMode = prefs[HTML_OPEN_MODE]?.takeIf { it in HTML_OPEN_MODES },
            otaLastNotifiedTag = prefs[OTA_LAST_NOTIFIED_TAG] ?: "",
            taskSwipeMode = prefs[TASK_SWIPE_MODE]?.takeIf { it in TASK_SWIPE_MODES }
                ?: AppSettings.DEFAULT_TASK_SWIPE_MODE,
            taskBoardLayout = prefs[TASK_BOARD_LAYOUT]?.takeIf { it in TASK_BOARD_LAYOUTS }
                ?: AppSettings.DEFAULT_TASK_BOARD_LAYOUT,
            taskBoardKanbanColumns = (prefs[TASK_BOARD_KANBAN_COLUMNS]
                ?: AppSettings.DEFAULT_TASK_BOARD_KANBAN_COLUMNS).coerceIn(1, 2),
            taskBoardListColumns = (prefs[TASK_BOARD_LIST_COLUMNS]
                ?: AppSettings.DEFAULT_TASK_BOARD_LIST_COLUMNS).coerceIn(1, 2),
            projectListColumns = (prefs[PROJECT_LIST_COLUMNS]
                ?: AppSettings.DEFAULT_PROJECT_LIST_COLUMNS).coerceIn(1, 2),
            addToProjectColumns = (prefs[ADD_TO_PROJECT_COLUMNS]
                ?: AppSettings.DEFAULT_ADD_TO_PROJECT_COLUMNS).coerceIn(1, 3),
            deviceChipColumns = (prefs[DEVICE_CHIP_COLUMNS]
                ?: AppSettings.DEFAULT_DEVICE_CHIP_COLUMNS).coerceIn(1, 2),
            agentOptionsModelColumns = (prefs[AGENT_OPTIONS_MODEL_COLUMNS]
                ?: AppSettings.DEFAULT_AGENT_OPTIONS_MODEL_COLUMNS).coerceIn(1, 2),
            agentOptionsConfigColumns = (prefs[AGENT_OPTIONS_CONFIG_COLUMNS]
                ?: AppSettings.DEFAULT_AGENT_OPTIONS_CONFIG_COLUMNS).coerceIn(0, 3),
            agentsListCompact = prefs[AGENTS_LIST_COMPACT] ?: false,
            agentsListColumns = (prefs[AGENTS_LIST_COLUMNS]
                ?: AppSettings.DEFAULT_AGENTS_LIST_COLUMNS).coerceIn(1, 2),
            addToProjectSort = prefs[ADD_TO_PROJECT_SORT]?.takeIf { it in ADD_TO_PROJECT_SORTS }
                ?: AppSettings.DEFAULT_ADD_TO_PROJECT_SORT,
            fileSortMode = prefs[FILE_SORT_MODE]?.takeIf { it in FILE_SORT_MODES }
                ?: AppSettings.DEFAULT_FILE_SORT_MODE,
            fileSortDesc = prefs[FILE_SORT_DESC]
                ?: defaultFileSortDesc(prefs[FILE_SORT_MODE]),
            activityWindowHours = (prefs[ACTIVITY_WINDOW_HOURS]
                ?: AppSettings.DEFAULT_ACTIVITY_WINDOW_HOURS)
                .takeIf { it in ACTIVITY_WINDOW_HOURS_CHOICES }
                ?: AppSettings.DEFAULT_ACTIVITY_WINDOW_HOURS,
            activityUnreadOnly = prefs[ACTIVITY_UNREAD_ONLY] ?: false,
            sessionChipMode = prefs[SESSION_CHIP_MODE]?.takeIf { it in SESSION_CHIP_MODES }
                ?: AppSettings.DEFAULT_SESSION_CHIP_MODE,
            sessionSwipeLeftAction = sanitizeSessionSwipeAction(
                prefs[SESSION_SWIPE_LEFT_ACTION],
                AppSettings.DEFAULT_SESSION_SWIPE_LEFT,
            ),
            sessionSwipeRightAction = sanitizeSessionSwipeAction(
                prefs[SESSION_SWIPE_RIGHT_ACTION],
                AppSettings.DEFAULT_SESSION_SWIPE_RIGHT,
            ),
            sessionSwipeEnabled = prefs[SESSION_SWIPE_ENABLED] ?: true,
            inboxSwipeLeftAction = sanitizeInboxSwipeAction(
                prefs[INBOX_SWIPE_LEFT_ACTION],
                AppSettings.DEFAULT_INBOX_SWIPE_LEFT,
            ),
            inboxSwipeRightAction = sanitizeInboxSwipeAction(
                prefs[INBOX_SWIPE_RIGHT_ACTION],
                AppSettings.DEFAULT_INBOX_SWIPE_RIGHT,
            ),
            inboxSwipeEnabled = prefs[INBOX_SWIPE_ENABLED] ?: true,
            classicLook = prefs[CLASSIC_LOOK] ?: false,
            lightSurfaceId = prefs[LIGHT_SURFACE_ID] ?: AppSettings.DEFAULT_LIGHT_SURFACE,
            appFontId = prefs[APP_FONT_ID] ?: AppSettings.DEFAULT_APP_FONT,
            projectChipOrder = prefs[PROJECT_CHIP_ORDER]?.split(',')?.filter { it.isNotBlank() }
                ?: emptyList(),
            projectChipSortByCount = prefs[PROJECT_CHIP_SORT_BY_COUNT] ?: false,
            fontScale = (prefs[FONT_SCALE] ?: 1f).coerceIn(0.5f, 2f),
            sessionFontScale = cleanInterfaceScale(prefs[SESSION_FONT_SCALE]),
            inboxFontScale = cleanInterfaceScale(prefs[INBOX_FONT_SCALE]),
            taskhubFontScale = cleanInterfaceScale(prefs[TASKHUB_FONT_SCALE]),
            dispatchDefaultDevice = prefs[DISPATCH_DEFAULT_DEVICE] ?: "",
            dispatchDefaultFolderId = prefs[DISPATCH_DEFAULT_FOLDER_ID] ?: -1,
            dispatchDefaultFolderName = prefs[DISPATCH_DEFAULT_FOLDER_NAME] ?: "",
            dispatchDefaultAgent = prefs[DISPATCH_DEFAULT_AGENT] ?: "",
            taskAutoStartDefault = prefs[TASK_AUTOSTART_DEFAULT] ?: false,
            // Missing key = the pre-v172 default four (upgrade must not change the
            // row); an existing key — even an empty string, i.e. all cards off —
            // is the user's explicit choice.
            workbenchQuickCards = prefs[WORKBENCH_QUICK_CARDS]
                ?.split(',')?.filter { it.isNotBlank() }
                ?: AppSettings.DEFAULT_WORKBENCH_QUICK_CARDS,
            quickSaveLastServer = prefs[QUICK_SAVE_LAST_SERVER] ?: "",
            quickSaveLastDir = prefs[QUICK_SAVE_LAST_DIR] ?: "",
        ).also { latest = it }
    }

    /** Persist the dispatch-sheet defaults in one write (they change together). */
    suspend fun setDispatchDefaults(
        device: String,
        folderId: Int,
        folderName: String,
        agentWire: String,
    ) {
        dataStore.edit {
            it[DISPATCH_DEFAULT_DEVICE] = device
            it[DISPATCH_DEFAULT_FOLDER_ID] = folderId
            it[DISPATCH_DEFAULT_FOLDER_NAME] = folderName
            it[DISPATCH_DEFAULT_AGENT] = agentWire
        }
    }

    /** P0: persist the board form's auto-start choice for the next open. */
    suspend fun setTaskAutoStartDefault(value: Boolean) {
        dataStore.edit { it[TASK_AUTOSTART_DEFAULT] = value }
    }

    /** Clear the dispatch defaults (sheet falls back to no preselection). */
    suspend fun clearDispatchDefaults() {
        dataStore.edit {
            it.remove(DISPATCH_DEFAULT_DEVICE)
            it.remove(DISPATCH_DEFAULT_FOLDER_ID)
            it.remove(DISPATCH_DEFAULT_FOLDER_NAME)
            it.remove(DISPATCH_DEFAULT_AGENT)
        }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        dataStore.edit { it[MODE] = mode.id }
    }

    suspend fun setAccent(accentId: String) {
        dataStore.edit { it[ACCENT] = accentId }
    }

    /** 批v172 D4: light paper variant; the theme layer coerces unknown ids. */
    suspend fun setLightSurface(id: String) {
        dataStore.edit { it[LIGHT_SURFACE_ID] = id }
    }

    /** 批v172 D5: body font; the theme layer coerces unknown ids. */
    suspend fun setAppFont(id: String) {
        dataStore.edit { it[APP_FONT_ID] = id }
    }

    /** 批v172 补充1: the workbench quick-row's visible cards (fixed catalog
     *  order at the widget layer; unknown ids stored verbatim, ignored on read). */
    suspend fun setWorkbenchQuickCards(cards: List<String>) {
        dataStore.edit { it[WORKBENCH_QUICK_CARDS] = cards.filter { id -> id.isNotBlank() }.joinToString(",") }
    }

    /** 批v172 D7: persist the quick-save sheet's last device + dir in one write. */
    suspend fun setQuickSaveLast(serverId: String, dir: String) {
        dataStore.edit {
            it[QUICK_SAVE_LAST_SERVER] = serverId
            it[QUICK_SAVE_LAST_DIR] = dir
        }
    }

    /** Persist the bottom-tab order as an ordered list of route names. */
    suspend fun setHomeTabOrder(routes: List<String>) {
        dataStore.edit { it[TAB_ORDER] = routes.joinToString(",") }
    }

    /** Persist the cold-start tab by route name. */
    suspend fun setStartTab(route: String) {
        dataStore.edit { it[START_TAB] = route }
    }

    /** 批v152: hide/show a bottom tab by route. SETTINGS is force-kept — without
     *  it the settings page itself would be unreachable (self-lock). */
    suspend fun setTabHidden(route: String, hidden: Boolean) {
        if (route == "settings") return
        dataStore.edit { prefs ->
            val current = prefs[HIDDEN_TABS]?.split(',')?.filter { it.isNotBlank() }.orEmpty()
            val next = if (hidden) (current + route).distinct() else current - route
            prefs[HIDDEN_TABS] = next.joinToString(",")
            // A hidden tab cannot be a cold-start destination: repoint the saved
            // start tab to the first still-visible one (SETTINGS can never be
            // hidden, so the fallback list is non-empty). The running shell keeps
            // its bound start destination — its bar renders regardless (MainShell).
            if (hidden && prefs[START_TAB] == route) {
                // 批v153: run the raw order through the read-side migration first —
                // the bar renders migrateHomeTabOrder → ordered order, so the repoint
                // must pick the first visible of the SAME sequence (a pre-v152 order
                // would otherwise append 会话 last and repoint straight past it).
                val visible = resolvedTabOrder(
                    migrateHomeTabOrder(
                        prefs[TAB_ORDER]?.split(',')?.filter { it.isNotBlank() }.orEmpty(),
                    ),
                ).filterNot { it in next }
                prefs[START_TAB] = visible.firstOrNull() ?: "settings"
            }
        }
    }

    /** 批v152: cold-start default for the workbench 总览区. */
    suspend fun setWorkbenchOverviewExpandedDefault(expanded: Boolean) {
        dataStore.edit { it[WORKBENCH_OVERVIEW_DEFAULT] = expanded }
    }

    /** 批v152: cold-start default for the workbench 需要处理区. */
    suspend fun setWorkbenchAttentionExpandedDefault(expanded: Boolean) {
        dataStore.edit { it[WORKBENCH_ATTENTION_DEFAULT] = expanded }
    }

    /** v1.0.1-fengx.78: 会话产物卡默认展开（未设置 = 收起）。 */
    suspend fun setSessionArtifactsExpandedDefault(expanded: Boolean) {
        dataStore.edit { it[SESSION_ARTIFACTS_EXPANDED_DEFAULT] = expanded }
    }

    /** Persist the Activity-tab device-swipe toggle. */
    suspend fun setActivityDeviceSwipe(enabled: Boolean) {
        dataStore.edit { it[ACTIVITY_DEVICE_SWIPE] = enabled }
    }

    /** Persist the floating-ball on/off toggle (batch v126). */
    suspend fun setFloatBallEnabled(enabled: Boolean) {
        dataStore.edit { it[FLOAT_BALL_ENABLED] = enabled }
    }

    /** Persist the floating-ball size tier; unknown tiers coerce to the default. */
    suspend fun setFloatBallSize(size: String) {
        dataStore.edit { it[FLOAT_BALL_SIZE] = size.takeIf { s -> s in FLOAT_BALL_SIZES } ?: AppSettings.DEFAULT_FLOAT_BALL_SIZE }
    }

    /** 批v160: persist the 「循环切最近会话」 depth (clamped to 1..10). */
    suspend fun setFloatBallCycleDepth(depth: Int) {
        dataStore.edit { it[FLOAT_BALL_CYCLE_DEPTH] = depth.coerceIn(FLOAT_BALL_CYCLE_MIN, FLOAT_BALL_CYCLE_MAX) }
    }

    /** Persist the inbox "new idea" button placement; unknown values coerce back. */
    suspend fun setInboxNewIdeaStyle(style: String) {
        dataStore.edit { it[INBOX_NEW_IDEA_STYLE] = style.takeIf { s -> s in INBOX_IDEA_STYLES } ?: AppSettings.DEFAULT_INBOX_IDEA_STYLE }
    }

    /** 批v160: persist the idea-list column count (1 or 2). */
    suspend fun setInboxColumns(columns: Int) {
        dataStore.edit { it[INBOX_COLUMNS] = columns.coerceIn(1, 2) }
    }

    /** 批v160 W9: persist the top chip row's dimension (devices|projects). */
    suspend fun setSessionChipMode(mode: String) {
        dataStore.edit {
            it[SESSION_CHIP_MODE] = mode.takeIf { m -> m in SESSION_CHIP_MODES }
                ?: AppSettings.DEFAULT_SESSION_CHIP_MODE
        }
    }

    /** 批v168: persist the session row's left/right swipe bindings; unknown ids
     *  coerce back to the defaults. */
    suspend fun setSessionSwipeLeftAction(action: String) {
        dataStore.edit {
            it[SESSION_SWIPE_LEFT_ACTION] = sanitizeSessionSwipeAction(
                action,
                AppSettings.DEFAULT_SESSION_SWIPE_LEFT,
            )
        }
    }

    suspend fun setSessionSwipeRightAction(action: String) {
        dataStore.edit {
            it[SESSION_SWIPE_RIGHT_ACTION] = sanitizeSessionSwipeAction(
                action,
                AppSettings.DEFAULT_SESSION_SWIPE_RIGHT,
            )
        }
    }

    /** 批v171: master switches for the two swipe surfaces. */
    suspend fun setSessionSwipeEnabled(enabled: Boolean) {
        dataStore.edit { it[SESSION_SWIPE_ENABLED] = enabled }
    }

    suspend fun setInboxSwipeEnabled(enabled: Boolean) {
        dataStore.edit { it[INBOX_SWIPE_ENABLED] = enabled }
    }

    /** 批v171: persist the inbox card's left/right swipe bindings. */
    suspend fun setInboxSwipeLeftAction(action: String) {
        dataStore.edit {
            it[INBOX_SWIPE_LEFT_ACTION] = sanitizeInboxSwipeAction(
                action,
                AppSettings.DEFAULT_INBOX_SWIPE_LEFT,
            )
        }
    }

    suspend fun setInboxSwipeRightAction(action: String) {
        dataStore.edit {
            it[INBOX_SWIPE_RIGHT_ACTION] = sanitizeInboxSwipeAction(
                action,
                AppSettings.DEFAULT_INBOX_SWIPE_RIGHT,
            )
        }
    }

    /** 批v171（经典外观）: persist the selected-state skin toggle. */
    suspend fun setClassicLook(enabled: Boolean) {
        dataStore.edit { it[CLASSIC_LOOK] = enabled }
    }

    /** 批v160 W9: persist the projects' manual chip order (ids, left→right). */
    suspend fun setProjectChipOrder(order: List<String>) {
        dataStore.edit { it[PROJECT_CHIP_ORDER] = order.filter { id -> id.isNotBlank() }.joinToString(",") }
    }

    /** 批v160 W9: persist the sort-by-session-count toggle. */
    suspend fun setProjectChipSortByCount(enabled: Boolean) {
        dataStore.edit { it[PROJECT_CHIP_SORT_BY_COUNT] = enabled }
    }

    /** 批v160 W8: persist the "agent needs you" system-notification toggle. */
    suspend fun setNotifyInteractiveEnabled(enabled: Boolean) {
        dataStore.edit { it[NOTIFY_INTERACTIVE_ENABLED] = enabled }
    }

    /** 系统级通知体系: persist the task-results notification toggle. */
    suspend fun setNotifyTaskResultsEnabled(enabled: Boolean) {
        dataStore.edit { it[NOTIFY_TASK_RESULTS_ENABLED] = enabled }
    }

    /** 批v176: persist the task-result heads-up toggle (channel choice). */
    suspend fun setNotifyTaskHeadsUp(enabled: Boolean) {
        dataStore.edit { it[NOTIFY_TASK_HEADS_UP] = enabled }
    }

    /** 批v179: persist the 回合完成提醒 toggle (its own gate; default ON since 批v199/fac1b11). */
    suspend fun setNotifyTurnEnabled(enabled: Boolean) {
        dataStore.edit { it[NOTIFY_TURN_ENABLED] = enabled }
    }

    /** 批v180-B: persist the devices-overview bottom-tab toggle (default OFF).
     *  Enabling also parks "devices" in the saved order — inside the SAME edit,
     *  on the RESOLVED order: a never-customized order is empty, and appending
     *  to it would let the resolver put DEVICES at the bar's HEAD (orderedBy
     *  renders known routes first) — the opposite of "right before 设置".
     *  批v180 审查R1. */
    suspend fun setDevicesTabEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[DEVICES_TAB_ENABLED] = enabled
            if (!enabled) return@edit
            val saved = prefs[TAB_ORDER]?.split(',')?.filter { it.isNotBlank() }.orEmpty()
            if ("devices" in saved) return@edit
            val resolved = resolvedTabOrder(saved)
            val before = resolved.indexOf("settings")
            val next = if (before < 0) resolved + "devices"
            else resolved.toMutableList().apply { add(before, "devices") }
            prefs[TAB_ORDER] = next.joinToString(",")
        }
    }

    /** 系统级通知体系: persist the device-offline notification toggle. */
    suspend fun setNotifyDeviceEventsEnabled(enabled: Boolean) {
        dataStore.edit { it[NOTIFY_DEVICE_EVENTS_ENABLED] = enabled }
    }

    /** 批v160 W8: persist the keep-alive foreground-service toggle (the service
     *  itself is started/stopped by whoever observes this flow — Application). */
    suspend fun setKeepAliveEnabled(enabled: Boolean) {
        dataStore.edit { it[KEEP_ALIVE_ENABLED] = enabled }
    }

    /** 批v177: persist the AI-reply share-button toggle. */
    suspend fun setShareAssistantMessages(enabled: Boolean) {
        dataStore.edit { it[SHARE_ASSISTANT_MESSAGES] = enabled }
    }

    /** 批v208: remember which OTA release already announced (device-local). */
    suspend fun setOtaLastNotifiedTag(tag: String) {
        dataStore.edit { it[OTA_LAST_NOTIFIED_TAG] = tag }
    }

    /** 批v160 W5: persist the Tasks tab's swipe semantics; unknown values coerce back. */
    suspend fun setTaskSwipeMode(mode: String) {
        dataStore.edit { it[TASK_SWIPE_MODE] = mode.takeIf { m -> m in TASK_SWIPE_MODES } ?: AppSettings.DEFAULT_TASK_SWIPE_MODE }
    }

    /** 批v161: persist the task board's layout; unknown values coerce back. */
    suspend fun setTaskBoardLayout(layout: String) {
        dataStore.edit {
            it[TASK_BOARD_LAYOUT] = layout.takeIf { l -> l in TASK_BOARD_LAYOUTS }
                ?: AppSettings.DEFAULT_TASK_BOARD_LAYOUT
        }
    }

    /** 批v161: persist the kanban page's column count (1 or 2). */
    suspend fun setTaskBoardKanbanColumns(columns: Int) {
        dataStore.edit { it[TASK_BOARD_KANBAN_COLUMNS] = columns.coerceIn(1, 2) }
    }

    /** 批v161: persist the list mode's column count (1 or 2). */
    suspend fun setTaskBoardListColumns(columns: Int) {
        dataStore.edit { it[TASK_BOARD_LIST_COLUMNS] = columns.coerceIn(1, 2) }
    }

    /** 批v174 P2: persist the projects tab's layout (1 = single list, 2 = card grid). */
    suspend fun setProjectListColumns(columns: Int) {
        dataStore.edit { it[PROJECT_LIST_COLUMNS] = columns.coerceIn(1, 2) }
    }

    /** 批v179: persist the 添加到项目 sheet's column count (1..3). */
    suspend fun setAddToProjectColumns(columns: Int) {
        dataStore.edit { it[ADD_TO_PROJECT_COLUMNS] = columns.coerceIn(1, 3) }
    }

    /** 批v181: persist the overview folder-chip column count (1..2). */
    suspend fun setDeviceChipColumns(columns: Int) {
        dataStore.edit { it[DEVICE_CHIP_COLUMNS] = columns.coerceIn(1, 2) }
    }

    /** 批v196: persist the agent-options model picker column count (1..2). */
    suspend fun setAgentOptionsModelColumns(columns: Int) {
        dataStore.edit { it[AGENT_OPTIONS_MODEL_COLUMNS] = columns.coerceIn(1, 2) }
    }

    /** 批v197: persist the mode/effort/config column count (0 = auto, 1..3). */
    suspend fun setAgentOptionsConfigColumns(columns: Int) {
        dataStore.edit { it[AGENT_OPTIONS_CONFIG_COLUMNS] = columns.coerceIn(0, 3) }
    }

    /** v1.0.1-fengx.80: persist the agents screen's compact toggle. */
    suspend fun setAgentsListCompact(compact: Boolean) {
        dataStore.edit { it[AGENTS_LIST_COMPACT] = compact }
    }

    /** v1.0.1-fengx.80: persist the agents screen's column count (1..2). */
    suspend fun setAgentsListColumns(columns: Int) {
        dataStore.edit { it[AGENTS_LIST_COLUMNS] = columns.coerceIn(1, 2) }
    }

    /** 批v179: persist the sheet's project order mode (whitelist-guarded). */
    suspend fun setAddToProjectSort(sort: String) {
        dataStore.edit {
            it[ADD_TO_PROJECT_SORT] = if (sort in ADD_TO_PROJECT_SORTS) {
                sort
            } else {
                AppSettings.DEFAULT_ADD_TO_PROJECT_SORT
            }
        }
    }

    /** 批v183: persist the file browsers' sort mode (whitelist-guarded). */
    suspend fun setFileSortMode(mode: String) {
        dataStore.edit {
            it[FILE_SORT_MODE] = if (mode in FILE_SORT_MODES) {
                mode
            } else {
                AppSettings.DEFAULT_FILE_SORT_MODE
            }
            // R1-B: direction re-defaults per mode (time → desc). Keeping a stale
            // persisted direction would leave TIME on ascending (oldest first),
            // defeating the mode's purpose.
            it.remove(FILE_SORT_DESC)
        }
    }

    /** 批v194: persist the file browsers' sort direction. */
    suspend fun setFileSortDesc(desc: Boolean) {
        dataStore.edit { it[FILE_SORT_DESC] = desc }
    }

    /** 批v195: persist the doc preview's share format ("text"/"file"). */
    suspend fun setDocShareMode(mode: String) {
        dataStore.edit {
            if (mode in DOC_SHARE_MODES) {
                it[DOC_SHARE_MODE] = mode
            } else {
                it.remove(DOC_SHARE_MODE)
            }
        }
    }

    /** fengx.81: persist the HTML preview's open mode ("browser"/"text"/"file");
     *  null or a value outside the set clears back to ask-every-time. */
    suspend fun setHtmlOpenMode(mode: String?) {
        dataStore.edit {
            if (mode != null && mode in HTML_OPEN_MODES) {
                it[HTML_OPEN_MODE] = mode
            } else {
                it.remove(HTML_OPEN_MODE)
            }
        }
    }

    /** 批v179: persist the 动态 RECENT window (whitelist-guarded, 0 = all). */
    suspend fun setActivityWindowHours(hours: Int) {
        dataStore.edit {
            it[ACTIVITY_WINDOW_HOURS] = if (hours in ACTIVITY_WINDOW_HOURS_CHOICES) {
                hours
            } else {
                AppSettings.DEFAULT_ACTIVITY_WINDOW_HOURS
            }
        }
    }

    /** 批v179: persist the 未读-only RECENT filter. */
    suspend fun setActivityUnreadOnly(enabled: Boolean) {
        dataStore.edit { it[ACTIVITY_UNREAD_ONLY] = enabled }
    }

    /** Persist the font-scale multiplier (coerced to the usable band on read too). */
    suspend fun setFontScale(scale: Float) {
        dataStore.edit { it[FONT_SCALE] = scale.coerceIn(0.5f, 2f) }
    }

    /** 批v172 D3: per-interface scale; 0 = follow the global setting. */
    suspend fun setSessionFontScale(scale: Float) = setInterfaceScale(SESSION_FONT_SCALE, scale)

    suspend fun setInboxFontScale(scale: Float) = setInterfaceScale(INBOX_FONT_SCALE, scale)

    suspend fun setTaskhubFontScale(scale: Float) = setInterfaceScale(TASKHUB_FONT_SCALE, scale)

    private suspend fun setInterfaceScale(key: Preferences.Key<Float>, scale: Float) {
        // 0 is the "follow global" sentinel; anything else lands in the band.
        val v = if (scale <= 0f) 0f else scale.coerceIn(0.5f, 2f)
        dataStore.edit { it[key] = v }
    }

    private fun cleanInterfaceScale(raw: Float?): Float =
        raw?.takeIf { it > 0f }?.coerceIn(0.5f, 2f) ?: 0f

    /** Floating-ball position as screen-fraction (fx, fy) in 0..1, or null until the
     *  user first drags the ball. Same separate-flow pattern as [sessionReadMarks]:
     *  the JSON decode must not ride the app-wide settings flow. */
    val floatBallPos: Flow<Pair<Float, Float>?> = dataStore.data.map { prefs ->
        prefs[FLOAT_BALL_POS]?.let { raw ->
            runCatching { Json.decodeFromString(PosSerde.serializer(), raw) }
                .getOrNull()
                ?.takeIf { it.fx.isFinite() && it.fy.isFinite() }
                ?.let { it.fx.coerceIn(0f, 1f) to it.fy.coerceIn(0f, 1f) }
        }
    }

    suspend fun setFloatBallPos(fx: Float, fy: Float) {
        dataStore.edit {
            it[FLOAT_BALL_POS] = Json.encodeToString(
                PosSerde.serializer(),
                PosSerde(fx.coerceIn(0f, 1f), fy.coerceIn(0f, 1f)),
            )
        }
    }

    /** Gesture→action bindings for the floating ball. Values are action ids; an
     *  explicit JSON null means "deliberately unbound" (distinct from a missing
     *  key = "use the default"). Sanitizing to the known gesture/action catalogs
     *  is the feature layer's job ([app.codeg.android.feature.floatingball.
     *  FloatingBallCatalog.sanitize]) — the store stays a dumb map. */
    val floatBallBindings: Flow<Map<String, String?>> = dataStore.data.map { prefs ->
        prefs[FLOAT_BALL_BINDINGS]?.let { raw ->
            runCatching { Json.decodeFromString(BindingsSerde.serializer(), raw).bindings }
                .getOrDefault(emptyMap())
        } ?: emptyMap()
    }

    suspend fun setFloatBallBindings(bindings: Map<String, String?>) {
        dataStore.edit {
            it[FLOAT_BALL_BINDINGS] = Json.encodeToString(BindingsSerde.serializer(), BindingsSerde(bindings))
        }
    }

    /** Local read marks, keyed `"<serverId>:<conversationId>"` → opened-at epochMilli.
     *  Deliberately NOT part of [AppSettings]: the JSON map decode must not ride the
     *  app-wide settings flow. Server has no read tracking, so this is device-local. */
    val sessionReadMarks: Flow<Map<String, Long>> = dataStore.data.map { prefs ->
        prefs[SESSION_READ_MARKS]?.let { raw ->
            runCatching { Json.decodeFromString(ReadMarksSerde.serializer(), raw).marks }
                .getOrDefault(emptyMap())
        } ?: emptyMap()
    }

    suspend fun markSessionRead(key: String, at: Long = System.currentTimeMillis()) {
        dataStore.edit { prefs ->
            val current = prefs[SESSION_READ_MARKS]?.let { raw ->
                runCatching { Json.decodeFromString(ReadMarksSerde.serializer(), raw).marks }
                    .getOrDefault(emptyMap())
            } ?: emptyMap()
            val next = pruneReadMarks(current + (key to at))
            prefs[SESSION_READ_MARKS] = Json.encodeToString(ReadMarksSerde.serializer(), ReadMarksSerde(next))
        }
    }

    /** 批v200 (R10 #7): sweep a deleted device's read marks — its keys are
     *  never hit again and only grow the map. No-op (and no write) when the
     *  map has no such keys. */
    suspend fun clearReadMarksForServer(serverId: String) {
        dataStore.edit { prefs ->
            val current = prefs[SESSION_READ_MARKS]?.let { raw ->
                runCatching { Json.decodeFromString(ReadMarksSerde.serializer(), raw).marks }
                    .getOrDefault(emptyMap())
            } ?: return@edit
            val next = current.filterKeys { !it.startsWith("$serverId:") }
            if (next.size == current.size) return@edit
            prefs[SESSION_READ_MARKS] = Json.encodeToString(ReadMarksSerde.serializer(), ReadMarksSerde(next))
        }
    }

    /** 批v174 QR migration: the whitelisted, type-tagged snapshot of every
     *  appearance/behavior preference the new phone should adopt. Keys are the
     *  DataStore preference names (see [syncable]); each value carries a tag
     *  prefix ("b:"/"i:"/"f:"/"s:") so the importer can write the right key type.
     *  Device-local state is deliberately out: SESSION_READ_MARKS (per-session
     *  history), QUICK_SAVE_LAST_* (session references), DISPATCH_DEFAULT_*
     *  (folder/agent ids tied to one server's data). */
    suspend fun exportSyncable(): Map<String, String> {
        val prefs = dataStore.data.first()
        val out = LinkedHashMap<String, String>()
        for (e in SYNCABLE) when (e) {
            is SyncPref.S -> prefs[e.key]?.let { out[e.name] = "s:$it" }
            is SyncPref.B -> prefs[e.key]?.let { out[e.name] = if (it) "b:1" else "b:0" }
            is SyncPref.I -> prefs[e.key]?.let { out[e.name] = "i:$it" }
            is SyncPref.F -> prefs[e.key]?.let { out[e.name] = "f:$it" }
        }
        return out
    }

    /** 批v174 QR migration: apply a synced settings map. Unknown keys are
     *  dropped (whitelist, not "apply whatever arrived"), wrong-tag values are
     *  skipped — a String must never land in a boolean/int/float key, where
     *  DataStore would throw ClassCastException and kill the whole import.
     *  Returns the number of entries actually written. */
    suspend fun applySynced(values: Map<String, String>): Int {
        if (values.isEmpty()) return 0
        val known = SYNCABLE.associateBy { it.name }
        var applied = 0
        dataStore.edit { prefs ->
            for ((name, raw) in values) {
                val e = known[name] ?: continue
                val idx = raw.indexOf(':')
                if (idx <= 0) continue
                val tag = raw.substring(0, idx)
                val body = raw.substring(idx + 1)
                try {
                    val ok = when (e) {
                        is SyncPref.S -> if (tag == "s") { prefs[e.key] = body; true } else false
                        is SyncPref.B -> if (tag == "b") { prefs[e.key] = body == "1"; true } else false
                        is SyncPref.I -> body.toIntOrNull()?.let { v ->
                            if (tag == "i") { prefs[e.key] = v; true } else false
                        } ?: false
                        is SyncPref.F -> body.toFloatOrNull()?.let { v ->
                            if (tag == "f") { prefs[e.key] = v; true } else false
                        } ?: false
                    }
                    if (ok) applied++
                } catch (_: Exception) {
                    // One bad entry must not fail the import — skip it.
                }
            }
        }
        return applied
    }

    /** 批v174: whitelist entries for the QR migration settings sync — the
     *  single place that decides what travels between phones. */
    private sealed interface SyncPref {
        val name: String
        data class S(override val name: String, val key: Preferences.Key<String>) : SyncPref
        data class B(override val name: String, val key: Preferences.Key<Boolean>) : SyncPref
        data class I(override val name: String, val key: Preferences.Key<Int>) : SyncPref
        data class F(override val name: String, val key: Preferences.Key<Float>) : SyncPref
    }

    private companion object {
        val MODE = stringPreferencesKey("theme_mode")
        val ACCENT = stringPreferencesKey("accent_id")
        val TAB_ORDER = stringPreferencesKey("home_tab_order")
        val HIDDEN_TABS = stringPreferencesKey("hidden_home_tabs")
        val START_TAB = stringPreferencesKey("start_tab")
        val DEVICES_TAB_ENABLED = booleanPreferencesKey("devices_tab_enabled")
        val WORKBENCH_OVERVIEW_DEFAULT = booleanPreferencesKey("workbench_overview_expanded_default")
        val WORKBENCH_ATTENTION_DEFAULT = booleanPreferencesKey("workbench_attention_expanded_default")
        val SESSION_ARTIFACTS_EXPANDED_DEFAULT = booleanPreferencesKey("session_artifacts_expanded_default")
        val ACTIVITY_DEVICE_SWIPE = booleanPreferencesKey("activity_device_swipe")
        val SESSION_READ_MARKS = stringPreferencesKey("session_read_marks")
        val FLOAT_BALL_ENABLED = booleanPreferencesKey("float_ball_enabled")
        val FLOAT_BALL_SIZE = stringPreferencesKey("float_ball_size")
        val FLOAT_BALL_CYCLE_DEPTH = intPreferencesKey("float_ball_cycle_depth")
        val FONT_SCALE = floatPreferencesKey("font_scale")
        val SESSION_FONT_SCALE = floatPreferencesKey("session_font_scale")
        val INBOX_FONT_SCALE = floatPreferencesKey("inbox_font_scale")
        val TASKHUB_FONT_SCALE = floatPreferencesKey("taskhub_font_scale")
        val LIGHT_SURFACE_ID = stringPreferencesKey("light_surface_id")
        val APP_FONT_ID = stringPreferencesKey("app_font_id")
        val WORKBENCH_QUICK_CARDS = stringPreferencesKey("workbench_quick_cards")
        val QUICK_SAVE_LAST_SERVER = stringPreferencesKey("quick_save_last_server")
        val QUICK_SAVE_LAST_DIR = stringPreferencesKey("quick_save_last_dir")
        val FLOAT_BALL_POS = stringPreferencesKey("float_ball_pos")
        val FLOAT_BALL_BINDINGS = stringPreferencesKey("float_ball_bindings")
        val DISPATCH_DEFAULT_DEVICE = stringPreferencesKey("dispatch_default_device")
        val DISPATCH_DEFAULT_FOLDER_ID = intPreferencesKey("dispatch_default_folder_id")
        val DISPATCH_DEFAULT_FOLDER_NAME = stringPreferencesKey("dispatch_default_folder_name")
        val DISPATCH_DEFAULT_AGENT = stringPreferencesKey("dispatch_default_agent")
        val TASK_AUTOSTART_DEFAULT = booleanPreferencesKey("task_autostart_default")
        val INBOX_NEW_IDEA_STYLE = stringPreferencesKey("inbox_new_idea_style")
        val INBOX_COLUMNS = intPreferencesKey("inbox_columns")
        val NOTIFY_INTERACTIVE_ENABLED = booleanPreferencesKey("notify_interactive_enabled")
        val NOTIFY_TASK_RESULTS_ENABLED = booleanPreferencesKey("notify_task_results")
        val NOTIFY_TASK_HEADS_UP = booleanPreferencesKey("notify_task_heads_up")
        val NOTIFY_TURN_ENABLED = booleanPreferencesKey("notify_turn_enabled")
        val NOTIFY_DEVICE_EVENTS_ENABLED = booleanPreferencesKey("notify_device_events")
        val KEEP_ALIVE_ENABLED = booleanPreferencesKey("keep_alive_enabled")
        val OTA_LAST_NOTIFIED_TAG = stringPreferencesKey("ota_last_notified_tag")
        val SHARE_ASSISTANT_MESSAGES = booleanPreferencesKey("share_assistant_messages")
        val DOC_SHARE_MODE = stringPreferencesKey("doc_share_mode")
        val HTML_OPEN_MODE = stringPreferencesKey("html_open_mode")
        val TASK_SWIPE_MODE = stringPreferencesKey("task_swipe_mode")
        val TASK_BOARD_LAYOUT = stringPreferencesKey("task_board_layout")
        val TASK_BOARD_KANBAN_COLUMNS = intPreferencesKey("task_board_kanban_columns")
        val TASK_BOARD_LIST_COLUMNS = intPreferencesKey("task_board_list_columns")
        val PROJECT_LIST_COLUMNS = intPreferencesKey("project_list_columns")
        val ADD_TO_PROJECT_COLUMNS = intPreferencesKey("add_to_project_columns")
        val DEVICE_CHIP_COLUMNS = intPreferencesKey("device_chip_columns")
        val AGENT_OPTIONS_MODEL_COLUMNS = intPreferencesKey("agent_options_model_columns")
        val AGENT_OPTIONS_CONFIG_COLUMNS = intPreferencesKey("agent_options_config_columns")
        val AGENTS_LIST_COMPACT = booleanPreferencesKey("agents_list_compact")
        val AGENTS_LIST_COLUMNS = intPreferencesKey("agents_list_columns")
        val ADD_TO_PROJECT_SORT = stringPreferencesKey("add_to_project_sort")
        val FILE_SORT_MODE = stringPreferencesKey("file_sort_mode")
        val FILE_SORT_DESC = booleanPreferencesKey("file_sort_desc")
        val ACTIVITY_WINDOW_HOURS = intPreferencesKey("activity_window_hours")
        val ACTIVITY_UNREAD_ONLY = booleanPreferencesKey("activity_unread_only")
        val SESSION_CHIP_MODE = stringPreferencesKey("session_chip_mode")
        val SESSION_SWIPE_LEFT_ACTION = stringPreferencesKey("session_swipe_left_action")
        val SESSION_SWIPE_RIGHT_ACTION = stringPreferencesKey("session_swipe_right_action")
        val SESSION_SWIPE_ENABLED = booleanPreferencesKey("session_swipe_enabled")
        val INBOX_SWIPE_LEFT_ACTION = stringPreferencesKey("inbox_swipe_left_action")
        val INBOX_SWIPE_RIGHT_ACTION = stringPreferencesKey("inbox_swipe_right_action")
        val INBOX_SWIPE_ENABLED = booleanPreferencesKey("inbox_swipe_enabled")
        val CLASSIC_LOOK = booleanPreferencesKey("classic_look")
        val PROJECT_CHIP_ORDER = stringPreferencesKey("project_chip_order")
        val PROJECT_CHIP_SORT_BY_COUNT = booleanPreferencesKey("project_chip_sort_by_count")

        /** 批v174 QR migration whitelist — every preference that should follow the
         *  user to a new phone. Order mirrors the key declarations above; a key
         *  added without an entry here simply won't migrate (safe default). */
        val SYNCABLE: List<SyncPref> = listOf(
            // Strings
            SyncPref.S("theme_mode", MODE),
            SyncPref.S("accent_id", ACCENT),
            SyncPref.S("home_tab_order", TAB_ORDER),
            SyncPref.S("hidden_home_tabs", HIDDEN_TABS),
            SyncPref.S("start_tab", START_TAB),
            SyncPref.S("float_ball_size", FLOAT_BALL_SIZE),
            SyncPref.S("light_surface_id", LIGHT_SURFACE_ID),
            SyncPref.S("app_font_id", APP_FONT_ID),
            SyncPref.S("workbench_quick_cards", WORKBENCH_QUICK_CARDS),
            SyncPref.S("float_ball_pos", FLOAT_BALL_POS),
            SyncPref.S("float_ball_bindings", FLOAT_BALL_BINDINGS),
            SyncPref.S("inbox_new_idea_style", INBOX_NEW_IDEA_STYLE),
            SyncPref.S("doc_share_mode", DOC_SHARE_MODE),
            SyncPref.S("html_open_mode", HTML_OPEN_MODE),
            SyncPref.S("task_swipe_mode", TASK_SWIPE_MODE),
            SyncPref.S("task_board_layout", TASK_BOARD_LAYOUT),
            SyncPref.S("add_to_project_sort", ADD_TO_PROJECT_SORT),
            SyncPref.S("file_sort_mode", FILE_SORT_MODE),
            SyncPref.S("session_chip_mode", SESSION_CHIP_MODE),
            SyncPref.S("session_swipe_left_action", SESSION_SWIPE_LEFT_ACTION),
            SyncPref.S("session_swipe_right_action", SESSION_SWIPE_RIGHT_ACTION),
            SyncPref.S("inbox_swipe_left_action", INBOX_SWIPE_LEFT_ACTION),
            SyncPref.S("inbox_swipe_right_action", INBOX_SWIPE_RIGHT_ACTION),
            SyncPref.S("project_chip_order", PROJECT_CHIP_ORDER),
            // Booleans
            SyncPref.B("devices_tab_enabled", DEVICES_TAB_ENABLED),
            SyncPref.B("workbench_overview_expanded_default", WORKBENCH_OVERVIEW_DEFAULT),
            SyncPref.B("workbench_attention_expanded_default", WORKBENCH_ATTENTION_DEFAULT),
            SyncPref.B("session_artifacts_expanded_default", SESSION_ARTIFACTS_EXPANDED_DEFAULT),
            SyncPref.B("activity_device_swipe", ACTIVITY_DEVICE_SWIPE),
            SyncPref.B("float_ball_enabled", FLOAT_BALL_ENABLED),
            SyncPref.B("task_autostart_default", TASK_AUTOSTART_DEFAULT),
            SyncPref.B("notify_interactive_enabled", NOTIFY_INTERACTIVE_ENABLED),
            SyncPref.B("notify_task_results", NOTIFY_TASK_RESULTS_ENABLED),
            SyncPref.B("notify_task_heads_up", NOTIFY_TASK_HEADS_UP),
            SyncPref.B("notify_turn_enabled", NOTIFY_TURN_ENABLED),
            SyncPref.B("notify_device_events", NOTIFY_DEVICE_EVENTS_ENABLED),
            SyncPref.B("keep_alive_enabled", KEEP_ALIVE_ENABLED),
            SyncPref.B("share_assistant_messages", SHARE_ASSISTANT_MESSAGES),
            SyncPref.B("file_sort_desc", FILE_SORT_DESC),
            SyncPref.B("activity_unread_only", ACTIVITY_UNREAD_ONLY),
            SyncPref.B("session_swipe_enabled", SESSION_SWIPE_ENABLED),
            SyncPref.B("inbox_swipe_enabled", INBOX_SWIPE_ENABLED),
            SyncPref.B("classic_look", CLASSIC_LOOK),
            SyncPref.B("project_chip_sort_by_count", PROJECT_CHIP_SORT_BY_COUNT),
            // Ints
            SyncPref.I("float_ball_cycle_depth", FLOAT_BALL_CYCLE_DEPTH),
            SyncPref.I("inbox_columns", INBOX_COLUMNS),
            SyncPref.I("task_board_kanban_columns", TASK_BOARD_KANBAN_COLUMNS),
            SyncPref.I("task_board_list_columns", TASK_BOARD_LIST_COLUMNS),
            SyncPref.I("project_list_columns", PROJECT_LIST_COLUMNS),
            SyncPref.I("add_to_project_columns", ADD_TO_PROJECT_COLUMNS),
            SyncPref.I("device_chip_columns", DEVICE_CHIP_COLUMNS),
            SyncPref.I("agent_options_model_columns", AGENT_OPTIONS_MODEL_COLUMNS),
            SyncPref.I("agent_options_config_columns", AGENT_OPTIONS_CONFIG_COLUMNS),
            SyncPref.B("agents_list_compact", AGENTS_LIST_COMPACT),
            SyncPref.I("agents_list_columns", AGENTS_LIST_COLUMNS),
            SyncPref.I("activity_window_hours", ACTIVITY_WINDOW_HOURS),
            // Floats (font scale)
            SyncPref.F("font_scale", FONT_SCALE),
            SyncPref.F("session_font_scale", SESSION_FONT_SCALE),
            SyncPref.F("inbox_font_scale", INBOX_FONT_SCALE),
            SyncPref.F("taskhub_font_scale", TASKHUB_FONT_SCALE),
        )
    }
}

/** Legal floating-ball size tiers (mirrors the feature layer's dp ladder). */
val FLOAT_BALL_SIZES = setOf("small", "medium", "large")

/** Legal 「循环切最近会话」 depths (批v160). */
const val FLOAT_BALL_CYCLE_MIN = 1
const val FLOAT_BALL_CYCLE_MAX = 10

/** Legal inbox "new idea" button placements (批v151) — screens branch on the
 *  constants, not raw literals, so a future style can't silently fall back. */
const val INBOX_IDEA_STYLE_CORNER = "corner"
const val INBOX_IDEA_STYLE_CENTER_WIDE = "centerWide"
val INBOX_IDEA_STYLES = setOf(INBOX_IDEA_STYLE_CORNER, INBOX_IDEA_STYLE_CENTER_WIDE)

/** Legal Tasks-tab swipe semantics (批v160 W5) — screens branch on the constants. */
const val TASK_SWIPE_SEGMENTS = "segments"
const val TASK_SWIPE_DEVICES = "devices"
val TASK_SWIPE_MODES = setOf(TASK_SWIPE_SEGMENTS, TASK_SWIPE_DEVICES)

/** Legal task-board layouts (批v161) — screens branch on the constants. */
const val TASK_BOARD_KANBAN = "kanban"
const val TASK_BOARD_LIST = "list"
val TASK_BOARD_LAYOUTS = setOf(TASK_BOARD_KANBAN, TASK_BOARD_LIST)

/** Legal top chip-row dimensions (批v160 W9) — screens branch on the constants. */
const val SESSION_CHIP_DEVICES = "devices"
const val SESSION_CHIP_PROJECTS = "projects"
val SESSION_CHIP_MODES = setOf(SESSION_CHIP_DEVICES, SESSION_CHIP_PROJECTS)

/** Legal file-browser sort modes (批v183, 批v194 adds time/type) — the shared
 *  sortItems branches on these. */
const val FILE_SORT_MODE_NAME = "name"
const val FILE_SORT_MODE_SIZE = "size"
const val FILE_SORT_MODE_TIME = "time"
const val FILE_SORT_MODE_TYPE = "type"
val FILE_SORT_MODES = setOf(FILE_SORT_MODE_NAME, FILE_SORT_MODE_SIZE, FILE_SORT_MODE_TIME, FILE_SORT_MODE_TYPE)

/** 批v195: legal doc-preview share formats — the store branches on these. */
const val DOC_SHARE_MODE_TEXT = "text"
const val DOC_SHARE_MODE_FILE = "file"
val DOC_SHARE_MODES = setOf(DOC_SHARE_MODE_TEXT, DOC_SHARE_MODE_FILE)

/** fengx.81: legal HTML-preview open modes — "browser" opens via the loopback
 *  server / content fallback, "text"/"file" mirror the share paths. */
const val HTML_OPEN_MODE_BROWSER = "browser"
const val HTML_OPEN_MODE_TEXT = "text"
const val HTML_OPEN_MODE_FILE = "file"
val HTML_OPEN_MODES = setOf(HTML_OPEN_MODE_BROWSER, HTML_OPEN_MODE_TEXT, HTML_OPEN_MODE_FILE)

/** 批v194: default direction when the flag pref is absent — size/time descend
 *  (the legacy "size" was biggest-first; "time" exists to surface the newest
 *  file), name/type ascend. A corrupt mode string reads as ascending, matching
 *  the "name" fallback. */
internal fun defaultFileSortDesc(mode: String?): Boolean =
    mode == FILE_SORT_MODE_SIZE || mode == FILE_SORT_MODE_TIME

/** Legal 添加到项目 order modes (批v179) — sheets branch on the constants. */
const val ADD_TO_PROJECT_SORT_COUNT = "count"
const val ADD_TO_PROJECT_SORT_MANUAL = "manual"
const val ADD_TO_PROJECT_SORT_NAME = "name"
const val ADD_TO_PROJECT_SORT_CREATED = "created"
val ADD_TO_PROJECT_SORTS = setOf(
    ADD_TO_PROJECT_SORT_COUNT,
    ADD_TO_PROJECT_SORT_MANUAL,
    ADD_TO_PROJECT_SORT_NAME,
    ADD_TO_PROJECT_SORT_CREATED,
)

/** Legal 动态 RECENT windows in hours (批v179); 0 = no cutoff ("全部"). */
val ACTIVITY_WINDOW_HOURS_CHOICES = setOf(24, 48, 72, 120, 168, 0)

/** Legal session-row swipe bindings (批v168): the long-press menu catalog's raw
 *  ids plus [SESSION_SWIPE_NONE] ("direction off"). The feature layer owns the
 *  typed enum; this whitelist is the storage-side sanitize source of truth. */
const val SESSION_SWIPE_NONE = "none"
val SESSION_SWIPE_ACTIONS = setOf(
    SESSION_SWIPE_NONE,
    "board",
    "copy",
    "pin",
    "handoff",
    "rename",
    "add_project",
    "delete",
)

/** 批v171: the inbox card's bindable swipe actions（对齐长按菜单+派发）. */
val INBOX_SWIPE_ACTIONS = setOf(
    "none",
    "dispatch",
    "edit",
    "copy",
    "append",
    "insert_board", // 批v193 一挂一定: InboxSwipeAction.INSERT_TO_BOARD — whitelist or sanitize reverts the binding
    "delete",
)

/** 批v171: unknown ids coerce to the given default (same contract as
 *  [sanitizeSessionSwipeAction]). */
fun sanitizeInboxSwipeAction(raw: String?, default: String): String =
    raw?.takeIf { it in INBOX_SWIPE_ACTIONS } ?: default

/** Pure read/set-side sanitize: unknown or blank ids fall back to [default]. */
fun sanitizeSessionSwipeAction(raw: String?, default: String): String =
    raw?.takeIf { it in SESSION_SWIPE_ACTIONS } ?: default

/** JSON envelope for the read-marks map (DataStore carries one string). */
@Serializable
private data class ReadMarksSerde(val marks: Map<String, Long> = emptyMap())

/** JSON envelope for the ball position (screen fractions). */
@Serializable
private data class PosSerde(val fx: Float = 0.85f, val fy: Float = 0.55f)

/** JSON envelope for the gesture→action map (null value = deliberately unbound). */
@Serializable
private data class BindingsSerde(val bindings: Map<String, String?> = emptyMap())

/** Max stored read marks — beyond this the OLDEST marks (by opened-at) are dropped.
 *  A session that vanished from the lists years ago must not pin its entry forever. */
const val READ_MARKS_CAP = 500

/** Pure LRU-ish prune: keep the newest [READ_MARKS_CAP] entries by timestamp. */
fun pruneReadMarks(marks: Map<String, Long>): Map<String, Long> =
    if (marks.size <= READ_MARKS_CAP) marks
    else marks.entries.sortedByDescending { it.value }.take(READ_MARKS_CAP).associate { it.toPair() }

/** Pure unread predicate for the Activity feed's Last-24h rows: a row is unread when
 *  it changed after the last time the user opened it (or was never opened). Live rows
 *  pulse instead — never double-flagged. */
fun isSessionUnread(statusLive: Boolean, updatedAt: Long, readMark: Long?): Boolean =
    !statusLive && updatedAt > (readMark ?: Long.MIN_VALUE)
