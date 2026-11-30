package no.dte2503.volunteer.data

import kotlin.math.pow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class FinalReleaseTest {
    @Test fun facilitySymbolsHaveReadableContrastAndDistinctMeanings() {
        assertEquals(FacilityKind.entries.size, FacilityKind.entries.map { it.symbol }.distinct().size)
        FacilityKind.entries.forEach { kind ->
            fun channel(shift: Int): Double {
                val v = ((kind.color ushr shift) and 255) / 255.0
                return if (v <= .04045) v / 12.92 else ((v + .055) / 1.055).pow(2.4)
            }
            val luminance = .2126 * channel(16) + .7152 * channel(8) + .0722 * channel(0)
            assertTrue(kind.name + " must contrast with its white symbol", 1.05 / (luminance + .05) >= 4.5)
        }
    }

    @Test fun allDemoFacilityCategoriesAreRecognizable() {
        assertEquals(FacilityKind.entries.toSet(), MockRepository.locations.map(::facilityKind).toSet())
    }

    @Test fun facilitySearchCombinesCategoryAndCaseInsensitiveText() {
        val all = MockRepository.locations
        assertEquals(listOf("event_toilets"), filterFacilities(all, "  ACCESSIBLE  ", FacilityKind.TOILETS).map { it.id })
        assertEquals(listOf("medical_point"), filterFacilities(all, "first", FacilityKind.MEDICAL).map { it.id })
        assertTrue(filterFacilities(all, "toilet", FacilityKind.MEDICAL).isEmpty())
        assertEquals(all, filterFacilities(all, "  ", null))
    }

    @Test fun legacyP1SnapshotKeepsDraftsAndGetsSafeDefaults() {
        val saved = Json.decodeFromString<LocalState>("""{"schemaVersion":1,"sessionMode":"DEMO","themeMode":"DARK","demoMessageDrafts":{"task_02":"Keep this draft"}}""")
        assertTrue(saved.outdoorMarkers)
        assertTrue(saved.arrivalAlertsEnabled)
        assertEquals(ThemeMode.DARK, saved.themeMode)
        assertEquals("Keep this draft", saved.messageDrafts["task_02"])
        assertEquals("", saved.handoverNote)
    }

    @Test fun newDemoPointsDoNotResetSavedTaskProgressOrDrafts() = runTest {
        val old = MockRepository.data.copy(locations = MockRepository.locations.take(5),
            tasks = MockRepository.tasks.map { if (it.id == "task_04") it.copy(status = TaskStatus.DONE) else it })
        val store = RoundTripStore(LocalState(sessionMode = SessionMode.DEMO, demoData = old, demoMessageDrafts = mapOf("task_02" to "Preserved")))
        val repo = repository(store)
        repo.initialize()
        repo.initialize()
        assertEquals(MockRepository.locations.size, store.state.value.demoData.locations.size)
        assertEquals(TaskStatus.DONE, store.state.value.demoData.tasks.first { it.id == "task_04" }.status)
        assertEquals("Preserved", store.state.value.messageDrafts["task_02"])
    }

    @Test fun preferencesAndHandoverSurviveSerialization() = runTest {
        val store = RoundTripStore(LocalState(sessionMode = SessionMode.DEMO))
        val repo = repository(store)
        repo.setOutdoorMarkers(false)
        repo.setArrivalAlerts(false)
        repo.saveHandoverNote("Collect the radio at the welcome desk.")
        val restored = Json.decodeFromString<LocalState>(Json.encodeToString(store.state.value))
        assertFalse(restored.outdoorMarkers)
        assertFalse(restored.arrivalAlertsEnabled)
        assertEquals("Collect the radio at the welcome desk.", restored.handoverNote)
    }

    @Test fun handoverNotesAreIsolatedBetweenAccountsAndDemo() = runTest {
        val first = MockRepository.data.copy(profile = MockRepository.profile.copy(id = "first"))
        val second = MockRepository.data.copy(profile = MockRepository.profile.copy(id = "second"))
        val store = RoundTripStore(LocalState(sessionMode = SessionMode.REMOTE, activeUserId = "first",
            accounts = mapOf("first" to CachedAccount(first), "second" to CachedAccount(second))))
        val repo = repository(store)
        repo.saveHandoverNote("First account note")
        store.update { it.copy(activeUserId = "second") }
        assertEquals("", store.state.value.handoverNote)
        repo.saveHandoverNote("Second account note")
        repo.startDemo()
        assertEquals("", store.state.value.handoverNote)
        repo.saveHandoverNote("Demo note")
        assertEquals("First account note", store.state.value.accounts["first"]?.handoverNote)
        assertEquals("Second account note", store.state.value.accounts["second"]?.handoverNote)
    }

    @Test fun accountChangeDuringHandoverSaveCannotLeakTheNote() = runTest {
        val base = RoundTripStore(LocalState(sessionMode = SessionMode.REMOTE, activeUserId = "first",
            accounts = mapOf("first" to CachedAccount(MockRepository.data), "second" to CachedAccount(MockRepository.data))))
        val switching = object : LocalStore by base {
            override suspend fun update(change: (LocalState) -> LocalState) {
                base.update { it.copy(activeUserId = "second") }
                base.update(change)
            }
        }
        assertTrue(runCatching { repository(switching).saveHandoverNote("First volunteer private note") }.isFailure)
        assertEquals("", base.state.value.accounts["first"]?.handoverNote)
        assertEquals("", base.state.value.accounts["second"]?.handoverNote)
    }

    @Test fun invalidHandoverInputDoesNotOverwriteSavedNotes() = runTest {
        val store = RoundTripStore(LocalState(sessionMode = SessionMode.DEMO, demoHandoverNote = "Keep this"))
        val repo = repository(store)
        assertTrue(runCatching { repo.saveHandoverNote("x".repeat(1201)) }.isFailure)
        assertEquals("Keep this", store.state.value.handoverNote)
        repo.signOut()
        assertTrue(runCatching { repo.saveHandoverNote("Logged out") }.isFailure)
    }

    @Test fun handoverShowsOnlyOutstandingTasksAndHonestSyncState() {
        val summary = handoverSummary(MockRepository.data, "Bring the spare radio.", 2, false, "Test time")
        assertTrue(summary.contains("2 saved changes still waiting"))
        assertTrue(summary.contains("Bring the spare radio."))
        assertTrue(summary.contains("Welcome arriving fans"))
        assertFalse(summary.contains("Prepare the welcome desk"))
        assertFalse(summary.contains("17.4272"))
        assertFalse(summary.contains(MockRepository.profile.email))
    }

    @Test fun completedDemoHandoverDoesNotClaimServerSynchronization() {
        val data = MockRepository.data.copy(tasks = MockRepository.tasks.map { it.copy(status = TaskStatus.DONE) })
        val summary = handoverSummary(data, " ", 0, true, "Test time")
        assertTrue(summary.contains("No unfinished assignments."))
        assertTrue(summary.contains("Demo changes stay on this device."))
        assertTrue(summary.contains("No additional notes."))
    }

    private fun repository(store: LocalStore) = ArenaRepository(store, MutableStateFlow(false), WeatherSource { error("Offline test must not fetch weather") })
    private class RoundTripStore(initial: LocalState) : LocalStore {
        private val mutable = MutableStateFlow(initial)
        override val state = mutable
        override suspend fun initialize() = Unit
        override suspend fun update(change: (LocalState) -> LocalState) {
            mutable.value = Json.decodeFromString<LocalState>(Json.encodeToString(change(mutable.value)))
        }
    }
}
