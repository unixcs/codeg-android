package app.codeg.android.core.notify

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.codeg.android.core.data.ServerRepository
import app.codeg.android.core.data.TaskRow
import app.codeg.android.core.data.TaskTransition
import app.codeg.android.core.data.taskBaseline
import app.codeg.android.core.data.taskTransitions
import app.codeg.android.core.model.WorkTaskInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/** 系统级通知体系: a device that answered every poll just stopped answering. */
data class DeviceDownEvent(
    val serverId: String,
    val serverName: String,
)

/**
 * App-scoped watcher for task-board outcomes (系统级通知体系). Mirrors
 * [app.codeg.android.core.data.InteractiveRequestWatcher]'s shape: a 30s poll
 * of every aggregate-subscribed device (`visible && includeInAll` — the same
 * device set the task board's 「全部」 mode shows), diffed against the previous
 * round by the pure [taskTransitions] function. Two hot streams come out:
 * task transitions (done / failed arrivals) and device-down events (a device
 * that had answered before went silent — reported once per outage, recovery is
 * silent). No bus of record: the poll diff IS the event source, so a killed
 * process simply rebuilds its baseline on the first round back.
 *
 * Device-down judgment (批v161.3 R1): ONE dropped round is not an outage — a
 * wifi hiccup or a slow server restart used to announce itself instantly. A
 * device must now fail TWO CONSECUTIVE rounds (armed in [downCandidates] on
 * the first, announced on the second, un-armed by any success) before the
 * silent alert fires.
 *
 * Transport notes: `client(profile)` returns null for a token-less profile and
 * the shared OkHttp engine caps every POST at 30s (connect/read/write), so a
 * hung device degrades to a null round within one interval.
 *
 * Lifecycle is reference-counted ([start]/[stop]); the Application holds the
 * process-lifetime reference (notifications must work in the background).
 */
@Singleton
class TaskResultWatcher @Inject constructor(
    private val repository: ServerRepository,
    private val dataStore: DataStore<Preferences>,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val supervisor = SupervisorJob()
    private val scope = kotlinx.coroutines.CoroutineScope(supervisor + Dispatchers.Default)

    private val _taskTransitions = MutableSharedFlow<TaskTransition>(
        // 批v161.3 R2: widened alongside the other notification buffers — 16
        // drop-oldest slots were thin for a burst round (many tasks finishing
        // during one 30s window plus a cold-start diff).
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val taskTransitions: SharedFlow<TaskTransition> = _taskTransitions.asSharedFlow()

    private val _deviceDown = MutableSharedFlow<DeviceDownEvent>(
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val deviceDown: SharedFlow<DeviceDownEvent> = _deviceDown.asSharedFlow()

    /** Last round's "serverId:taskId" → status. Kept across stop/start so a
     *  watcher restart never replays stale transitions as fresh events. */
    @Volatile
    private var baseline: Map<String, String> = emptyMap()

    /** Devices with at least one SUCCESSFUL round since this process started —
     *  "上一轮成功" so a device that was offline at cold start is not announced. */
    private val knownOk = ConcurrentHashMap.newKeySet<String>()

    /** 批v161.3 R1: devices that failed the LAST round while in [knownOk] —
     *  armed but not yet announced. A second consecutive failed round converts
     *  the candidate into a [downReported] announcement; any success un-arms. */
    private val downCandidates = ConcurrentHashMap.newKeySet<String>()

    /** Outages already announced; cleared silently on recovery. */
    private val downReported = ConcurrentHashMap.newKeySet<String>()

    private var pollJob: Job? = null
    private val refCount = AtomicInteger(0)

    /** 批v176: serializes [pollOnce] — the 30s loop and a [poke]-triggered
     *  round can otherwise interleave mid-body and diff two rounds against the
     *  SAME baseline (double-emitting one transition) or corrupt the
     *  outage bookkeeping. Concurrency is mutual exclusion, not reordering. */
    private val pollMutex = Mutex()

    /** 批v176: the debounced poke job — active means a round is already due. */
    private var pokeJob: Job? = null

    /**
     * 批v176: WS push (`task://changed` on the firehose) → an immediate poll
     * instead of waiting up to [POLL_INTERVAL_MS] for the next tick. Debounced:
     * a burst of pushes (every task status flip fires one) collapses into one
     * round per debounce window; [pollOnce] diffs against the baseline, so
     * redundant rounds emit nothing. Safe to call from any thread / while the
     * loop is stopped (a poke before start just does one standalone round).
     */
    @Synchronized
    fun poke() {
        if (pokeJob?.isActive == true) return
        pokeJob = scope.launch {
            kotlinx.coroutines.delay(POKE_DEBOUNCE_MS)
            try {
                pollOnce()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Same tolerance as the loop: one bad round must not kill the poke path.
            }
        }
    }

    /** Idempotent: N holders share one running watcher. The @Synchronized
     *  closes the check-then-act race (批v161.3 R2): two start()s (or a
     *  start/stop pair) interleaving on the refcount could launch two loops or
     *  drop the only reference while a loop was mid-launch. */
    @Synchronized
    fun start() {
        if (refCount.incrementAndGet() > 1) return
        pollJob = scope.launch { pollLoop() }
    }

    @Synchronized
    fun stop() {
        val n = refCount.decrementAndGet()
        if (n > 0) return
        if (n < 0) { refCount.set(0); return }
        pollJob?.cancel()
        pollJob = null
        // A pending poke would relaunch a poll into a stopped watcher.
        pokeJob?.cancel()
        pokeJob = null
    }

    private suspend fun pollLoop() {
        while (scope.isActive) {
            try {
                pollOnce()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // One bad round (DataStore read, transport) must not kill the loop.
            }
            delay(POLL_INTERVAL_MS)
        }
    }

    /** 批v176: the loop and [poke] both funnel here; the mutex keeps their
     *  rounds from interleaving (see the field kdoc). */
    private suspend fun pollOnce() = pollMutex.withLock { pollOnceLocked() }

    private suspend fun pollOnceLocked() {
        restoreBaselineOnce()
        // 批v200 (R10 #2): the NOTIFICATION layer follows `visible` only. The old
        // `includeInAll` filter made 「全部中跳过」 silently kill task-result and
        // device-down alerts for that device — a global background notifier is
        // not an aggregate feed, and the contract (ServerProfile.includeInAll)
        // only promises aggregate-UI opt-out. InteractiveRequestWatcher and
        // GlobalEventWatcher already filter `visible` alone.
        val profiles = repository.profiles.first()
            .filter { it.visible }
        // Nothing aggregated → nothing to watch, and nothing may be misreported.
        if (profiles.isEmpty()) return
        val liveIds = profiles.map { it.id }.toSet()
        // Devices removed from the aggregate must not keep stale outage state.
        knownOk.retainAll(liveIds)
        downCandidates.retainAll(liveIds)
        downReported.retainAll(liveIds)

        // 批v161.3 R2: the per-device requests run CONCURRENTLY (same
        // coroutineScope+launch shape as TaskHubViewModel.fetchDevices) — the
        // serial sweep let the slowest device stretch the round toward the 30s
        // transport ceiling and delayed every notification behind it. Each
        // worker records its own outcome; per-device CancellationException
        // propagates through coroutineScope and out of pollOnce.
        val successes = ConcurrentHashMap<String, List<WorkTaskInfo>>()
        coroutineScope {
            profiles.forEach { profile ->
                launch {
                    // Null = transport failure / old server / missing token.
                    // try/catch, not runCatching (批v161.3 R2): runCatching
                    // swallows the coroutine's CancellationException and turned
                    // a watcher stop into a "device failed" round — a candidate
                    // step toward a false offline alert.
                    val tasks = try {
                        repository.client(profile)?.workTaskList()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                    if (tasks != null) successes[profile.id] = tasks
                }
            }
        }

        val rows = mutableListOf<TaskRow>()
        for (profile in profiles) {
            val tasks = successes[profile.id]
            if (tasks == null) {
                // Two-consecutive-failed gate (批v161.3 R1): the first failed
                // round arms a candidate silently; the second announces once.
                if (profile.id in knownOk) {
                    if (!downCandidates.add(profile.id) && downReported.add(profile.id)) {
                        downCandidates.remove(profile.id)
                        _deviceDown.tryEmit(DeviceDownEvent(profile.id, profile.name))
                    }
                }
                continue
            }
            downCandidates.remove(profile.id)
            downReported.remove(profile.id)
            tasks.forEach { task -> rows += TaskRow(profile.id, profile.name, task) }
        }
        knownOk.addAll(successes.keys)

        val previous = baseline
        val next = taskBaseline(rows)
        // 批v200 (R1 🟠4): persist BEFORE the emit — a crash in the microsecond
        // gap between the two loses the notification, but can never replay it
        // (an emit-then-persist order would duplicate on the next cold start).
        if (previous != next) persistBaseline(next)
        baseline = next
        taskTransitions(previous, rows).forEach { _taskTransitions.tryEmit(it) }
    }

    /** 批v200 (R1 🟠4): the diff baseline was MEMORY-ONLY — a killed process
     *  rebuilt it empty on the first round back, silently absorbing every task
     *  that finished during the death window (the overnight-LMK variant of
     *  "任务执行完收不到通知"). Persist per round, restore once per process:
     *  the cold-start round then diffs like any live round and replays gap
     *  completions. Restored keys only ENABLE diffs (taskTransitions skips
     *  unknown previous keys), so nothing spams on restore. A baseline older
     *  than [BASELINE_STALE_MS] still cold-starts — week-old completions
     *  must not fire on the first open after days of disuse. */
    @Volatile
    private var baselineRestored = false

    private suspend fun restoreBaselineOnce() {
        if (baselineRestored) return
        baselineRestored = true
        try {
            val prefs = dataStore.data.first()
            val raw = prefs[BASELINE_KEY] ?: return
            val at = prefs[BASELINE_AT_KEY] ?: return
            if (System.currentTimeMillis() - at > BASELINE_STALE_MS) return
            val restored = runCatching { json.decodeFromString<Map<String, String>>(raw) }.getOrNull() ?: return
            baseline = restored
        } catch (_: Exception) {
            // A failed restore just means cold start — never kill the poll.
        }
    }

    private suspend fun persistBaseline(map: Map<String, String>) {
        try {
            dataStore.edit { prefs ->
                prefs[BASELINE_KEY] = json.encodeToString(map)
                prefs[BASELINE_AT_KEY] = System.currentTimeMillis()
            }
        } catch (_: Exception) {
            // Best-effort: an unwritable baseline degrades to memory-only behavior.
        }
    }

    companion object {
        /** Same cadence as [app.codeg.android.core.data.InteractiveRequestWatcher]
         *  — the two polls ride the same 30s heartbeat. */
        const val POLL_INTERVAL_MS = 30_000L

        /** 批v176: poke debounce — pushes inside this window collapse into one
         *  extra round; anything slower falls through to the regular tick. */
        const val POKE_DEBOUNCE_MS = 1_000L

        /** 批v200 (R1 🟠4): persisted diff baseline — covers overnight process
         *  deaths; a baseline older than this cold-starts silently. */
        const val BASELINE_STALE_MS = 24 * 60 * 60 * 1000L
        private val BASELINE_KEY = stringPreferencesKey("task_baseline_v1")
        private val BASELINE_AT_KEY = longPreferencesKey("task_baseline_at_v1")
    }
}
