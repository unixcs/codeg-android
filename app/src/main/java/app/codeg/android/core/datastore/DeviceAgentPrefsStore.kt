package app.codeg.android.core.datastore

import app.codeg.android.core.model.AgentType
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/** Per-device, per-server agent prefs: hidden set + the user's display order
 *  (fengx.80): `{ servers: { "<profileId>": { hidden: [...], order: [...] } } }`.
 *  Both layers are THIS PHONE's view only — the server's `enabled`/`sortOrder`
 *  stays the source of truth for what exists and where it ranks by default. */
@Serializable
data class DeviceAgentPrefs(val servers: Map<String, ServerAgentPrefs> = emptyMap()) {
    @Serializable
    data class ServerAgentPrefs(val hidden: List<String> = emptyList(), val order: List<String> = emptyList())
}

/**
 * The device-local half of agent visibility AND ordering (batch v123 / fengx.80).
 * The server's agent `enabled` flag (acp_update_agent_env) already differs per
 * server; this store adds a THIS PHONE layer on top — hide an agent on one phone
 * without touching the server or the other phones, and rank it by personal use
 * frequency instead of the server's static `sortOrder` (the new-session agent
 * bar and this settings screen follow the same order). Keyed by
 * [app.codeg.android.core.datastore.ServerProfile] id (the local profile UUID),
 * agent values are [AgentType.wire] strings.
 *
 * Deliberately NOT part of [AppSettings]: the JSON decode must not ride the
 * app-wide settings flow (same reasoning as sessionReadMarks).
 */
@Singleton
class DeviceAgentPrefsStore @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) {
    private val json = Json { ignoreUnknownKeys = true }

    /** Agents hidden for [profileId] (empty when none). */
    fun hiddenFor(profileId: String?): Flow<Set<String>> = dataStore.data.map { prefs ->
        hiddenIn(prefs[KEY], profileId)
    }

    /** One-shot read for the draft-loading path (already inside a coroutine). */
    suspend fun hiddenNow(profileId: String?): Set<String> =
        hiddenIn(dataStore.data.firstOrNull()?.get(KEY), profileId)

    /** Display order for [profileId] (empty = server `sortOrder` wins). */
    fun orderFor(profileId: String?): Flow<List<String>> = dataStore.data.map { prefs ->
        orderIn(prefs[KEY], profileId)
    }

    /** One-shot read for the draft-loading path (already inside a coroutine). */
    suspend fun orderNow(profileId: String?): List<String> =
        orderIn(dataStore.data.firstOrNull()?.get(KEY), profileId)

    /** Persist the user's ranking ([order] = AgentType.wire list, head = first). */
    suspend fun setOrder(profileId: String?, order: List<String>) {
        if (profileId == null) return
        dataStore.edit { prefs ->
            val current = decode(prefs[KEY])
            val servers = current.servers.toMutableMap()
            val prev = servers[profileId] ?: DeviceAgentPrefs.ServerAgentPrefs()
            servers[profileId] = prev.copy(order = order)
            prefs[KEY] = json.encodeToString(DeviceAgentPrefs.serializer(), DeviceAgentPrefs(servers))
        }
    }
    suspend fun setHidden(profileId: String?, hidden: Set<String>) {
        if (profileId == null) return
        dataStore.edit { prefs ->
            val current = decode(prefs[KEY])
            val servers = current.servers.toMutableMap()
            // Preserve the stored order (fengx.80) — the hidden toggle must not
            // wipe the user's ranking.
            val order = servers[profileId]?.order ?: emptyList()
            if (hidden.isEmpty() && order.isEmpty()) servers.remove(profileId)
            else servers[profileId] = DeviceAgentPrefs.ServerAgentPrefs(hidden.toList(), order)
            prefs[KEY] = json.encodeToString(DeviceAgentPrefs.serializer(), DeviceAgentPrefs(servers))
        }
    }

    /** Toggle helper for the settings row: returns the new hidden state. */
    suspend fun toggle(profileId: String?, wire: String): Boolean {
        if (profileId == null) return false
        val current = hiddenIn(dataStore.data.firstOrNull()?.get(KEY), profileId)
        val next = if (wire in current) current - wire else current + wire
        setHidden(profileId, next)
        return wire in next
    }

    internal fun decode(raw: String?): DeviceAgentPrefs =
        raw?.let { runCatching { json.decodeFromString(DeviceAgentPrefs.serializer(), it) }.getOrNull() }
            ?: DeviceAgentPrefs()

    private fun hiddenIn(raw: String?, profileId: String?): Set<String> =
        if (profileId == null) emptySet() else decode(raw).servers[profileId]?.hidden?.toSet() ?: emptySet()

    private fun orderIn(raw: String?, profileId: String?): List<String> =
        if (profileId == null) emptyList() else decode(raw).servers[profileId]?.order ?: emptyList()

    private companion object {
        val KEY = stringPreferencesKey("device_agent_prefs")
    }
}

/**
 * Pure filter applied AFTER the draft-picker's `ifEmpty` fallback (batch v123):
 * folding it into the earlier chain would let the fallback re-admit hidden
 * agents when a server reports no enabled ones. The result may be empty — an
 * empty picker is the honest rendering of "everything on this phone is hidden".
 */
fun filterHiddenAgents(candidates: List<AgentType>, hidden: Set<String>): List<AgentType> =
    candidates.filter { it.wire !in hidden }

/**
 * Apply THIS PHONE's ranking on top of a server-ordered list (fengx.80). Items
 * named in [order] (via [wireOf]) move to the front in that order; everything
 * else trails in the incoming (server `sortOrder`) sequence — a ranking that
 * names only the two favorites re-orders exactly those two without disturbing
 * the rest. Unknown wires and duplicates in [order] are ignored. Extracted for
 * unit testing; consumed by the agents settings screen (drag-to-sort), the
 * new-session agent bar and the experts quick panel.
 */
fun <T> applyAgentOrder(candidates: List<T>, order: List<String>, wireOf: (T) -> String): List<T> {
    if (order.isEmpty() || candidates.isEmpty()) return candidates
    val byWire = candidates.associateBy { wireOf(it) }
    val ranked = ArrayList<T>(candidates.size)
    val seen = HashSet<String>(order.size * 2)
    for (wire in order) {
        if (!seen.add(wire)) continue
        byWire[wire]?.let(ranked::add)
    }
    for (item in candidates) {
        if (wireOf(item) !in seen) ranked.add(item)
    }
    return ranked
}

/** [applyAgentOrder] over [AgentType]s — the wire is the value itself. */
fun applyAgentOrder(candidates: List<AgentType>, order: List<String>): List<AgentType> =
    applyAgentOrder(candidates, order) { it.wire }
