package app.codeg.android.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 批v205 (fengx.76): drag-to-sort device order. Covers the pure reorder
 * transform and the DataStore persistence contract (order survives, selection
 * untouched, partial lists never drop hidden devices, corrupt blobs still get
 * quarantined).
 */
class ServerStoreReorderTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val scopes = mutableListOf<CoroutineScope>()
    private val executors = mutableListOf<ExecutorService>()

    @After
    fun tearDown() {
        scopes.forEach { it.cancel() }
        executors.forEach { it.shutdownNow() }
    }

    private fun testDispatcher(): ExecutorCoroutineDispatcher {
        val executor = Executors.newFixedThreadPool(2)
        executors += executor
        return executor.asCoroutineDispatcher()
    }

    private fun testScopeHandler() = CoroutineExceptionHandler { _, throwable ->
        println("ServerStoreReorderTest: swallowed scaffolding exception: $throwable")
    }

    private fun newDataStore(): DataStore<Preferences> {
        val dir = tmp.newFolder()
        val scope = CoroutineScope(testDispatcher() + SupervisorJob() + testScopeHandler())
            .also { scopes += it }
        return PreferenceDataStoreFactory.create(scope = scope) {
            File(dir, "codeg_prefs.preferences_pb")
        }
    }

    private fun profile(id: String) =
        ServerProfile(id = id, name = id.uppercase(), baseUrl = "https://$id.test")

    private fun profiles(vararg ids: String) = ids.map(::profile)

    private suspend fun ServerStore.ids(timeoutMs: Long = 90_000): List<String> =
        withTimeout(timeoutMs) { profiles.first().map { it.id } }

    // ---- pure transform ----

    @Test
    fun `reorderProfiles moves third to first and first to last`() {
        val list = profiles("a", "b", "c")
        assertEquals(listOf("c", "a", "b"), reorderProfiles(list, listOf("c", "a", "b")).map { it.id })
        assertEquals(listOf("b", "c", "a"), reorderProfiles(list, listOf("b", "c", "a")).map { it.id })
    }

    @Test
    fun `reorderProfiles appends omitted profiles in relative order`() {
        val list = profiles("a", "b", "c", "d")
        val reordered = reorderProfiles(list, listOf("c", "a"))
        assertEquals(listOf("c", "a", "b", "d"), reordered.map { it.id })
    }

    @Test
    fun `reorderProfiles ignores unknown and duplicate ids`() {
        val list = profiles("a", "b", "c")
        val reordered = reorderProfiles(list, listOf("zzz", "c", "c", "a"))
        assertEquals(listOf("c", "a", "b"), reordered.map { it.id })
    }

    @Test
    fun `reorderProfiles returns input unchanged for empty ids`() {
        val list = profiles("a", "b")
        assertEquals(list, reorderProfiles(list, emptyList()))
        assertEquals(emptyList<ServerProfile>(), reorderProfiles(emptyList(), listOf("a")))
    }

    // ---- persistence ----

    @Test
    fun `reorder persists new order and keeps selection`() = runBlocking {
        val store = ServerStore(newDataStore())
        store.upsert(profile("a"))
        store.upsert(profile("b"))
        store.upsert(profile("c"))
        store.select("b")
        assertEquals(listOf("a", "b", "c"), store.ids())

        store.reorder(listOf("c", "a", "b"))
        assertEquals(listOf("c", "a", "b"), store.ids())
        assertEquals("b", withTimeout(90_000) { store.selectedId.first() })

        // Drag first straight to the end.
        store.reorder(listOf("a", "b", "c"))
        assertEquals(listOf("a", "b", "c"), store.ids())
        assertEquals("b", withTimeout(90_000) { store.selectedId.first() })
    }

    @Test
    fun `partial reorder does not drop hidden devices`() = runBlocking {
        val store = ServerStore(newDataStore())
        store.upsert(profile("a"))
        store.upsert(profile("b").copy(visible = false))
        store.upsert(profile("c"))

        store.reorder(listOf("c", "a"))
        assertEquals(listOf("c", "a", "b"), store.ids())
    }

    @Test
    fun `empty reorder and unchanged order are no-ops`() = runBlocking {
        val store = ServerStore(newDataStore())
        store.upsert(profile("a"))
        store.upsert(profile("b"))
        store.select("a")

        store.reorder(emptyList())
        assertEquals(listOf("a", "b"), store.ids())
        store.reorder(listOf("a", "b"))
        assertEquals(listOf("a", "b"), store.ids())
        assertEquals("a", withTimeout(90_000) { store.selectedId.first() })
    }

    @Test
    fun `corrupt profile blob is quarantined and reorder does not crash`() = runBlocking {
        val dataStore = newDataStore()
        val raw = "[{\"id\":\"broken\""
        dataStore.edit { prefs ->
            prefs[stringPreferencesKey("server_profiles")] = raw
            prefs[stringPreferencesKey("selected_server_id")] = "a"
        }
        val store = ServerStore(dataStore)

        store.reorder(listOf("a", "b"))
        assertEquals(emptyList<String>(), store.ids())
        val quarantined = withTimeout(90_000) {
            dataStore.data.first()[stringPreferencesKey("server_profiles_quarantine")]
        }
        assertEquals(raw, quarantined)
    }
}
