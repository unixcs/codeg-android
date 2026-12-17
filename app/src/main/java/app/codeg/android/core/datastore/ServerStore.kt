package app.codeg.android.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Persists the list of [ServerProfile]s and which one is selected, in a
 * DataStore (the profiles list is JSON-encoded under one key). The selected id
 * survives restarts, mirroring the iOS `codeg.lastSelectedServerID`.
 */
@Singleton
class ServerStore @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) {
    private val json = Json { ignoreUnknownKeys = true }

    // DataStore is ONE preferences file shared by every store in the app (settings,
    // drafts, read marks, recent searches, …), so `dataStore.data` re-emits on any
    // write anywhere. Without the equality gate, storing an unrelated key looks like
    // a profile change to every collector — the search screen wiped its results on
    // the "recent searches" write that followed each successful query.
    val profiles: Flow<List<ServerProfile>> =
        dataStore.data.map { decode(it[PROFILES]) }.distinctUntilChanged()

    val selectedId: Flow<String?> =
        dataStore.data.map { it[SELECTED] }.distinctUntilChanged()

    /** Insert or replace a profile (matched by id). First profile auto-selects. */
    suspend fun upsert(profile: ServerProfile) {
        dataStore.edit { prefs ->
            val list = decodeForWrite(prefs).toMutableList()
            val idx = list.indexOfFirst { it.id == profile.id }
            if (idx >= 0) list[idx] = profile else list.add(profile)
            prefs[PROFILES] = json.encodeToString(list)
            if (prefs[SELECTED] == null) prefs[SELECTED] = autoSelectId(list, profile)
        }
    }

    /** 批v200 (R10 #3): the recovery pick for a selection-less store must not
     *  focus a HIDDEN device (delete() explicitly refuses to; update/upsert
     *  used to — touching a hidden device's flag made the shell point at a
     *  device no day-to-day surface lists). Falls back to the touched profile
     *  only when nothing visible exists. */
    private fun autoSelectId(list: List<ServerProfile>, touched: ServerProfile): String =
        list.firstOrNull { it.visible }?.id ?: touched.id

    /** Atomic transform of one profile, evaluated inside the DataStore transaction.
     *  Read-modify-write across two `edit` calls (read `profiles.first()`, then
     *  `upsert(copy)`) can lose a concurrent flag flip — e.g. the Servers screen's
     *  visibility toggle racing the device bar's "Skip in All" sheet. */
    suspend fun update(id: String, transform: (ServerProfile) -> ServerProfile) {
        dataStore.edit { prefs ->
            val list = decodeForWrite(prefs)
            val idx = list.indexOfFirst { it.id == id }
            if (idx < 0) return@edit
            val updated = list.toMutableList()
            updated[idx] = transform(list[idx])
            prefs[PROFILES] = json.encodeToString(updated)
            // Parity with [upsert]: a store with no selection (e.g. every device was
            // hidden, which clears it) recovers as soon as one is touched again —
            // 批v200 (R10 #3): recovery prefers a VISIBLE device (see [autoSelectId]).
            if (prefs[SELECTED] == null) prefs[SELECTED] = autoSelectId(updated, updated[idx])
        }
    }

    /** Remove a profile; if it was selected, fall back to the first remaining
     *  VISIBLE one (a hidden device must not become the app's focused device just
     *  because the previous one was deleted — the day-to-day surfaces don't list it). */
    suspend fun delete(id: String) {
        dataStore.edit { prefs ->
            val list = decodeForWrite(prefs).filterNot { it.id == id }
            prefs[PROFILES] = json.encodeToString(list)
            if (prefs[SELECTED] == id) {
                val next = list.firstOrNull { it.visible }?.id
                if (next != null) prefs[SELECTED] = next else prefs.remove(SELECTED)
            }
        }
    }

    /** 批v205 (fengx.76): persist the device-bar order. A single DataStore edit
     *  re-reads the list atomically — the UI's drag order can race a concurrent
     *  visibility toggle, and a read-then-upsert loop would clobber it. Never
     *  touches [SELECTED]: reordering must not change the focused device. */
    suspend fun reorder(orderedIds: List<String>) {
        if (orderedIds.isEmpty()) return
        dataStore.edit { prefs ->
            val list = decodeForWrite(prefs)
            val reordered = reorderProfiles(list, orderedIds)
            if (reordered != list) prefs[PROFILES] = json.encodeToString(reordered)
        }
    }

    /** 批v200 (R7 🟡): the Servers screen's HIDE path — flag flip and the
     *  selected-device fallback land in ONE edit. The two-write version
     *  (update, then select) left the shell pointing at a freshly hidden device
     *  when the process died (or the second write threw) in between. Mirrors
     *  [delete]'s atomic fallback. */
    suspend fun hideAndReselect(id: String) {
        dataStore.edit { prefs ->
            val list = decodeForWrite(prefs)
            val idx = list.indexOfFirst { it.id == id }
            if (idx >= 0) {
                val updated = list.toMutableList()
                updated[idx] = updated[idx].copy(visible = false)
                prefs[PROFILES] = json.encodeToString(updated)
            }
            if (prefs[SELECTED] == id) {
                val next = list.firstOrNull { it.id != id && it.visible }?.id
                if (next != null) prefs[SELECTED] = next else prefs.remove(SELECTED)
            }
        }
    }

    suspend fun select(id: String?) {
        dataStore.edit { prefs ->
            if (id == null) prefs.remove(SELECTED) else prefs[SELECTED] = id
        }
    }

    private fun decode(raw: String?): List<ServerProfile> =
        raw?.let { runCatching { json.decodeFromString<List<ServerProfile>>(it) }.getOrNull() }
            ?: emptyList()

    /** 批v200 (R4 F2): decode for WRITE paths. A present-but-undecodable blob
     *  (partial write, storage damage) used to decode as an empty list and then
     *  be silently overwritten by the edit — one corrupt write wiped every
     *  saved device. Quarantine the raw string verbatim under a backup key
     *  (kept on the FIRST corruption; never overwritten by a later one) and
     *  continue with an empty list so the write still lands. Reads stay
     *  lenient WITHOUT quarantining: a transient read must not touch storage. */
    private fun decodeForWrite(prefs: MutablePreferences): List<ServerProfile> {
        val raw = prefs[PROFILES] ?: return emptyList()
        return runCatching { json.decodeFromString<List<ServerProfile>>(raw) }.getOrElse {
            if (prefs[PROFILES_QUARANTINE] == null) {
                // Log is a no-op under JVM unit tests (not mocked) — never let
                // a diagnostic call abort the quarantine.
                runCatching { android.util.Log.w(TAG, "server_profiles undecodable (${it.message}); quarantined") }
                prefs[PROFILES_QUARANTINE] = raw
            }
            emptyList()
        }
    }

    private companion object {
        val TAG = "ServerStore"
        val PROFILES = stringPreferencesKey("server_profiles")
        val SELECTED = stringPreferencesKey("selected_server_id")
        val PROFILES_QUARANTINE = stringPreferencesKey("server_profiles_quarantine")
    }
}

/** 批v205 (fengx.76): pure reorder transform for the drag-to-sort Servers
 *  screen. Known ids come first in [orderedIds] order (unknown / duplicate ids
 *  ignored), and any profile the caller omitted keeps its relative position at
 *  the tail — a partial list (e.g. only visible devices) must never drop the
 *  hidden ones from storage. Empty input returns [profiles] untouched. */
internal fun reorderProfiles(
    profiles: List<ServerProfile>,
    orderedIds: List<String>,
): List<ServerProfile> {
    if (orderedIds.isEmpty() || profiles.size <= 1) return profiles
    val byId = profiles.associateBy { it.id }
    val seen = HashSet<String>(orderedIds.size * 2)
    val ordered = ArrayList<ServerProfile>(profiles.size)
    for (id in orderedIds) {
        if (!seen.add(id)) continue
        byId[id]?.let(ordered::add)
    }
    if (ordered.size == profiles.size) return ordered
    for (profile in profiles) {
        if (profile.id !in seen) ordered.add(profile)
    }
    return ordered
}
