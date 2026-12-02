package no.dte2503.volunteer.data

import io.github.jan.supabase.postgrest.exception.PostgrestRestException
import io.ktor.client.HttpClient
import io.ktor.client.call.HttpClientCall
import io.ktor.client.engine.HttpClientEngineBase
import io.ktor.client.engine.HttpClientEngineConfig
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.Headers
import io.ktor.http.HttpProtocolVersion
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.InternalAPI
import io.ktor.util.date.GMTDate
import io.ktor.utils.io.ByteReadChannel
import java.io.IOException
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class ArenaRepositoryTest {
    private val weather = WeatherSource { WeatherSnapshot(2.0, -1.0, 12.0, 3, "2026-10-12T10:00", System.currentTimeMillis()) }
    private fun repository(store: MemoryStore, online: MutableStateFlow<Boolean>, backend: FakeBackend? = null, source: WeatherSource = weather) = ArenaRepository(store, online, source, backend)

    @Test fun demoChangesSurviveSerializationAndReload() = runTest {
        val first = MemoryStore()
        val repo = repository(first, MutableStateFlow(false))
        repo.startDemo()
        repo.advanceTask("task_03")
        repo.markAnnouncementRead("announcement_01")
        repo.sendMessage("task_03", "The entrance is clear.")
        repo.saveDraft(IncidentDraft(description = "A route sign is missing."))
        val encoded = Json.encodeToString(first.state.value)
        val reopened = MemoryStore(Json.decodeFromString(encoded))
        assertEquals(SessionMode.DEMO, reopened.state.value.sessionMode)
        assertEquals(TaskStatus.IN_PROGRESS, reopened.state.value.demoData.tasks.first { it.id == "task_03" }.status)
        assertTrue(reopened.state.value.demoData.announcements.first { it.id == "announcement_01" }.isRead)
        assertEquals("The entrance is clear.", reopened.state.value.demoData.conversations.first { it.taskId == "task_03" }.messages.last().body)
        assertEquals("A route sign is missing.", reopened.state.value.incidentDraft.description)
    }

    @Test fun reopenedDemoTaskSurvivesRestartAndPreservesOtherTasks() = runTest {
        val store = MemoryStore(LocalState(sessionMode = SessionMode.DEMO))
        val repo = repository(store, MutableStateFlow(false))
        val untouched = store.state.value.activeData!!.tasks.first { it.id == "task_02" }
        repo.advanceTask("task_03")
        repo.advanceTask("task_03")
        assertEquals(TaskStatus.DONE, store.state.value.activeData!!.tasks.first { it.id == "task_03" }.status)
        repo.reopenTask("task_03")
        val reopened = Json.decodeFromString<LocalState>(Json.encodeToString(store.state.value))
        assertEquals(TaskStatus.IN_PROGRESS, reopened.activeData!!.tasks.first { it.id == "task_03" }.status)
        assertEquals(untouched, reopened.activeData!!.tasks.first { it.id == "task_02" })
    }

    @Test fun reopenedBackendTaskCoalescesOfflineAndRetriesAfterFailure() = runTest {
        val store = MemoryStore()
        val online = MutableStateFlow(true)
        val backend = FakeBackend()
        val repo = repository(store, online, backend)
        repo.signIn("volunteer@example.org", "password")
        online.value = false
        repo.advanceTask("task_03")
        repo.advanceTask("task_03")
        repo.reopenTask("task_03")
        val restored = MemoryStore(Json.decodeFromString<LocalState>(Json.encodeToString(store.state.value)))
        val resumed = repository(restored, online, backend)
        assertEquals(mapOf("task_03" to TaskStatus.IN_PROGRESS), restored.state.value.activeAccount!!.pendingTaskStatuses)
        online.value = true
        backend.failWrites = true
        resumed.refresh()
        assertEquals(1, restored.state.value.pendingCount)
        assertEquals(TaskStatus.IN_PROGRESS, restored.state.value.activeData!!.tasks.first { it.id == "task_03" }.status)
        backend.failWrites = false
        resumed.refresh()
        assertEquals(0, restored.state.value.pendingCount)
        assertEquals(TaskStatus.IN_PROGRESS, backend.data.tasks.first { it.id == "task_03" }.status)
    }

    @Test fun reopeningUnknownTaskCannotChangeAssignments() = runTest {
        val store = MemoryStore(LocalState(sessionMode = SessionMode.DEMO))
        val repo = repository(store, MutableStateFlow(false))
        val before = store.state.value
        assertTrue(runCatching { repo.reopenTask("not-assigned") }.exceptionOrNull() is IllegalArgumentException)
        assertEquals(before, store.state.value)
    }

    @Test fun messageDraftSurvivesReloadAndOnlySentTaskIsCleared() = runTest {
        val first = MemoryStore(LocalState(sessionMode = SessionMode.DEMO))
        val repo = repository(first, MutableStateFlow(false))
        repo.saveMessageDraft("task_02", "Please confirm the arrival time.")
        repo.saveMessageDraft("task_03", "I still need a radio.")
        val reopened = MemoryStore(Json.decodeFromString<LocalState>(Json.encodeToString(first.state.value)))
        val next = repository(reopened, MutableStateFlow(false))
        assertEquals("Please confirm the arrival time.", reopened.state.value.messageDrafts["task_02"])
        next.sendMessage("task_02", "Please confirm the arrival time.")
        assertNull(reopened.state.value.messageDrafts["task_02"])
        assertEquals("I still need a radio.", reopened.state.value.messageDrafts["task_03"])
        assertEquals("Please confirm the arrival time.", reopened.state.value.activeData!!.conversations.first { it.taskId == "task_02" }.messages.last().body)
    }

    @Test fun failedRemoteSendKeepsMessageDraft() = runTest {
        val store = MemoryStore()
        val backend = FakeBackend()
        val repo = repository(store, MutableStateFlow(true), backend)
        repo.signIn("volunteer@example.org", "password")
        repo.saveMessageDraft("task_02", "Please confirm my meeting point.")
        backend.failWrites = true
        assertTrue(runCatching { repo.sendMessage("task_02", "Please confirm my meeting point.") }.exceptionOrNull() is IOException)
        assertEquals("Please confirm my meeting point.", store.state.value.messageDrafts["task_02"])
        assertEquals(1, backend.sendCalls)
    }

    @Test fun typingDuringRemoteSendKeepsTheNewDraft() = runTest {
        val store = MemoryStore()
        val backend = FakeBackend()
        val repo = repository(store, MutableStateFlow(true), backend)
        repo.signIn("volunteer@example.org", "password")
        repo.saveMessageDraft("task_02", "First message.")
        backend.beforeMessageResult = { repo.saveMessageDraft("task_02", "Another question.") }
        repo.sendMessage("task_02", "First message.")
        assertEquals("Another question.", store.state.value.messageDrafts["task_02"])
        assertEquals("First message.", store.state.value.activeData!!.conversations.first { it.taskId == "task_02" }.messages.last().body)
    }

    @Test fun offlineUpdatesCoalesceAndRetryWithoutLosingLocalProgress() = runTest {
        val store = MemoryStore()
        val online = MutableStateFlow(true)
        val backend = FakeBackend()
        val repo = repository(store, online, backend)
        repo.signIn("volunteer@example.org", "password")
        online.value = false
        repo.advanceTask("task_03")
        repo.advanceTask("task_03")
        repo.markAnnouncementRead("announcement_01")
        assertEquals(2, store.state.value.pendingCount)
        assertEquals(TaskStatus.DONE, store.state.value.activeData!!.tasks.first { it.id == "task_03" }.status)
        repo.refresh()
        assertEquals(0, backend.updateCalls)
        online.value = true
        backend.failWrites = true
        repo.refresh()
        assertEquals(2, store.state.value.pendingCount)
        assertNotNull(repo.refreshStatus.value.syncError)
        backend.failWrites = false
        repo.refresh()
        assertEquals(0, store.state.value.pendingCount)
        assertEquals(TaskStatus.DONE, backend.data.tasks.first { it.id == "task_03" }.status)
        assertTrue(backend.data.announcements.first { it.id == "announcement_01" }.isRead)
        assertNull(repo.refreshStatus.value.syncError)
    }

    @Test fun permanentlyRejectedFirstTaskDoesNotBlockRemainingWritesOrSnapshot() = runTest {
        val store = MemoryStore()
        val backend = FakeBackend()
        val repo = repository(store, MutableStateFlow(true), backend)
        repo.signIn("volunteer@example.org", "password")
        repo.reopenTask("task_01")
        repo.advanceTask("task_03")
        repo.markAnnouncementRead("announcement_01")
        backend.taskFailures = mapOf("task_01" to rpcFailure("Submitted or approved result prevents reopening"))
        backend.data = backend.data.copy(profile = backend.data.profile.copy(displayName = "Updated volunteer"))
        repo.refresh()
        assertEquals(listOf("task_01", "task_03"), backend.updatedTaskIds)
        assertEquals(1, backend.readCalls)
        assertEquals(2, backend.loadCalls)
        assertEquals(2, backend.resultCalls)
        assertEquals(0, store.state.value.pendingCount)
        assertEquals(TaskStatus.DONE, store.state.value.activeData!!.tasks.first { it.id == "task_01" }.status)
        assertEquals(TaskStatus.IN_PROGRESS, store.state.value.activeData!!.tasks.first { it.id == "task_03" }.status)
        assertTrue(store.state.value.activeData!!.announcements.first { it.id == "announcement_01" }.isRead)
        assertEquals("Updated volunteer", store.state.value.activeData!!.profile.displayName)
        assertTrue(repo.refreshStatus.value.syncError!!.contains("task_01 (IN_PROGRESS) was rejected"))
        assertTrue(repo.refreshStatus.value.syncError!!.contains("Submitted or approved result prevents reopening"))
        assertTrue(store.state.value.taskUpdates.any { it.taskId == "task_01" && it.status == TaskStatus.IN_PROGRESS })
        repo.refresh()
        assertEquals(listOf("task_01", "task_03"), backend.updatedTaskIds)
        assertEquals(TaskStatus.DONE, store.state.value.activeData!!.tasks.first { it.id == "task_01" }.status)
    }

    @Test fun transientFirstTaskFailureKeepsPendingAndStillRefreshesOtherItems() = runTest {
        val store = MemoryStore()
        val backend = FakeBackend()
        val repo = repository(store, MutableStateFlow(true), backend)
        repo.signIn("volunteer@example.org", "password")
        repo.reopenTask("task_01")
        repo.advanceTask("task_03")
        repo.markAnnouncementRead("announcement_01")
        backend.taskFailures = mapOf("task_01" to IOException("Temporarily unavailable"))
        backend.data = backend.data.copy(profile = backend.data.profile.copy(displayName = "Fresh snapshot"))
        repo.refresh()
        assertEquals(mapOf("task_01" to TaskStatus.IN_PROGRESS), store.state.value.activeAccount!!.pendingTaskStatuses)
        assertTrue(store.state.value.activeAccount!!.pendingReadIds.isEmpty())
        assertEquals(listOf("task_01", "task_03"), backend.updatedTaskIds)
        assertEquals(TaskStatus.IN_PROGRESS, store.state.value.activeData!!.tasks.first { it.id == "task_01" }.status)
        assertEquals(TaskStatus.IN_PROGRESS, backend.data.tasks.first { it.id == "task_03" }.status)
        assertEquals("Fresh snapshot", store.state.value.activeData!!.profile.displayName)
        assertNotNull(repo.refreshStatus.value.syncError)
        backend.taskFailures = emptyMap()
        repo.refresh()
        assertEquals(listOf("task_01", "task_03", "task_01"), backend.updatedTaskIds)
        assertEquals(0, store.state.value.pendingCount)
        assertEquals(TaskStatus.IN_PROGRESS, backend.data.tasks.first { it.id == "task_01" }.status)
        assertNull(repo.refreshStatus.value.syncError)
    }

    @Test fun unknownAndAuthenticationRpcFailuresRemainPending() = runTest {
        val failures = listOf(
            rpcFailure("Authentication required"),
            rpcFailure("Unexpected database failure"),
            rpcFailure("Submitted or approved result prevents reopening", "40001"),
            IllegalStateException("Submitted or approved result prevents reopening"),
        )
        failures.forEach { failure ->
            val store = MemoryStore()
            val backend = FakeBackend()
            val repo = repository(store, MutableStateFlow(true), backend)
            repo.signIn("volunteer@example.org", "password")
            repo.reopenTask("task_01")
            backend.taskFailures = mapOf("task_01" to failure)
            repo.refresh()
            assertEquals(mapOf("task_01" to TaskStatus.IN_PROGRESS), store.state.value.activeAccount!!.pendingTaskStatuses)
            assertEquals(2, backend.loadCalls)
            assertTrue(repo.refreshStatus.value.syncError!!.contains("still pending"))
        }
    }

    @Test fun rejectedAnnouncementDoesNotBlockLaterReadsOrSnapshot() = runTest {
        val store = MemoryStore()
        val backend = FakeBackend()
        val repo = repository(store, MutableStateFlow(true), backend)
        repo.signIn("volunteer@example.org", "password")
        repo.markAnnouncementRead("removed-announcement")
        repo.markAnnouncementRead("announcement_01")
        backend.readFailures = mapOf("removed-announcement" to rpcFailure("Announcement not found"))
        repo.refresh()
        assertEquals(2, backend.readCalls)
        assertEquals(2, backend.loadCalls)
        assertEquals(0, store.state.value.pendingCount)
        assertTrue(store.state.value.activeData!!.announcements.first { it.id == "announcement_01" }.isRead)
        assertTrue(repo.refreshStatus.value.syncError!!.contains("removed-announcement"))
    }

    @Test fun cancelledReplayPropagatesAndReleasesRefreshLock() = runTest {
        listOf(false, true).forEach { cancelRead ->
            val store = MemoryStore()
            val backend = FakeBackend()
            val repo = repository(store, MutableStateFlow(true), backend)
            repo.signIn("volunteer@example.org", "password")
            repo.advanceTask("task_03")
            repo.markAnnouncementRead("announcement_01")
            val cancelled = CancellationException("Refresh cancelled")
            if (cancelRead) backend.readFailures = mapOf("announcement_01" to cancelled)
            else backend.taskFailures = mapOf("task_03" to cancelled)
            assertSame(cancelled, runCatching { repo.refresh() }.exceptionOrNull())
            assertEquals(1, backend.loadCalls)
            assertEquals(if (cancelRead) 1 else 2, store.state.value.pendingCount)
            assertEquals(if (cancelRead) 1 else 0, backend.readCalls)
            assertFalse(repo.refreshStatus.value.refreshing)
            backend.taskFailures = emptyMap()
            backend.readFailures = emptyMap()
            repo.refresh()
            assertEquals(0, store.state.value.pendingCount)
            assertEquals(2, backend.loadCalls)
        }
    }

    @Test fun rejectedTaskStaysPendingUntilSnapshotIsSaved() = runTest {
        listOf(false, true).forEach { failDisk ->
            val store = MemoryStore()
            val backend = FakeBackend()
            val repo = repository(store, MutableStateFlow(true), backend)
            repo.signIn("volunteer@example.org", "password")
            repo.reopenTask("task_01")
            backend.taskFailures = mapOf("task_01" to rpcFailure("Submitted or approved result prevents reopening"))
            if (failDisk) store.failWrites = true else backend.failLoads = true
            repo.refresh()
            assertEquals(mapOf("task_01" to TaskStatus.IN_PROGRESS), store.state.value.activeAccount!!.pendingTaskStatuses)
            assertEquals(TaskStatus.IN_PROGRESS, store.state.value.activeData!!.tasks.first { it.id == "task_01" }.status)
            assertNotNull(repo.refreshStatus.value.syncError)
            store.failWrites = false
            backend.failLoads = false
            repo.refresh()
            assertEquals(0, store.state.value.pendingCount)
            assertEquals(TaskStatus.DONE, store.state.value.activeData!!.tasks.first { it.id == "task_01" }.status)
        }
    }

    @Test fun failedReplayDiskCommitDoesNotContinueAsARemoteFailure() = runTest {
        val store = MemoryStore()
        val backend = FakeBackend()
        val repo = repository(store, MutableStateFlow(true), backend)
        repo.signIn("volunteer@example.org", "password")
        repo.reopenTask("task_01")
        repo.advanceTask("task_03")
        repo.markAnnouncementRead("announcement_01")
        store.failWrites = true
        repo.refresh()
        assertEquals(listOf("task_01"), backend.updatedTaskIds)
        assertEquals(0, backend.readCalls)
        assertEquals(1, backend.loadCalls)
        assertEquals(3, store.state.value.pendingCount)
        assertNotNull(repo.refreshStatus.value.syncError)
    }

    @Test fun accountSwitchKeepsOutboxesSeparate() = runTest {
        val store = MemoryStore()
        val online = MutableStateFlow(true)
        val backend = FakeBackend()
        val repo = repository(store, online, backend)
        repo.signIn("first@example.org", "password")
        repo.saveMessageDraft("task_02", "First volunteer's unfinished message.")
        online.value = false
        repo.advanceTask("task_03")
        repo.signOut()
        backend.data = MockRepository.data.copy(profile = MockRepository.profile.copy(id = "second-user"))
        online.value = true
        repo.signIn("second@example.org", "password")
        assertEquals("second-user", store.state.value.activeUserId)
        assertEquals(0, store.state.value.pendingCount)
        assertTrue(store.state.value.messageDrafts.isEmpty())
        repo.saveMessageDraft("task_02", "Second volunteer's message.")
        assertEquals("First volunteer's unfinished message.", store.state.value.accounts[MockRepository.profile.id]!!.messageDrafts["task_02"])
        assertEquals("Second volunteer's message.", store.state.value.messageDrafts["task_02"])
        assertEquals(TaskStatus.TODO, store.state.value.activeData!!.tasks.first { it.id == "task_03" }.status)
        assertEquals(1, store.state.value.accounts[MockRepository.profile.id]!!.pendingTaskStatuses.size)
    }

    @Test fun unexpectedBackendAccountCannotReceiveQueuedReads() = runTest {
        val store = MemoryStore()
        val online = MutableStateFlow(true)
        val backend = FakeBackend()
        val repo = repository(store, online, backend)
        repo.signIn("volunteer@example.org", "password")
        online.value = false
        repo.markAnnouncementRead("announcement_01")
        backend.userOverride = "different-user"
        online.value = true
        repo.refresh()
        assertEquals(0, backend.readCalls)
        assertEquals(1, store.state.value.pendingCount)
    }

    @Test fun cachedWeatherRemainsWhenExternalServiceFails() = runTest {
        val saved = WeatherSnapshot(-3.0, -6.0, 10.0, 71, "2026-10-12T09:00", 1)
        val store = MemoryStore(LocalState(weather = saved))
        val repo = repository(store, MutableStateFlow(true), source = WeatherSource { throw IOException("Service unavailable") })
        repo.refresh(forceWeather = true)
        assertEquals(saved, store.state.value.weather)
        assertNotNull(repo.refreshStatus.value.weatherError)
        assertFalse(repo.refreshStatus.value.refreshing)
    }

    @Test fun duplicateCheckInSurvivesRepositoryRecreation() = runTest {
        val store = MemoryStore()
        val repo = repository(store, MutableStateFlow(false))
        repo.startDemo()
        val first = repo.checkIn(MockRepository.demoQr)
        val reopened = repository(MemoryStore(Json.decodeFromString<LocalState>(Json.encodeToString(store.state.value))), MutableStateFlow(false))
        val second = reopened.checkIn(MockRepository.demoQr)
        assertEquals(first.id, second.id)
        assertTrue(second.duplicate)
        assertEquals(1, store.state.value.demoCheckIns.size)
    }

    @Test fun paddedDemoQrUsesTheSameSavedCheckIn() = runTest {
        val store = MemoryStore(LocalState(sessionMode = SessionMode.DEMO))
        val repo = repository(store, MutableStateFlow(false))
        val first = repo.checkIn("  ${MockRepository.demoQr}\n")
        val second = repo.checkIn(MockRepository.demoQr)
        assertEquals(first.id, second.id)
        assertTrue(second.duplicate)
        assertEquals(setOf(MockRepository.demoQr), store.state.value.demoCheckIns.keys)
    }

    @Test fun remoteQrForAnotherAssignedShiftIsValidatedByTheServer() = runTest {
        val store = MemoryStore()
        val backend = FakeBackend()
        val repo = repository(store, MutableStateFlow(true), backend)
        repo.signIn("volunteer@example.org", "password")
        val qr = MockRepository.demoQr.replace("narvik-morning", "second-assigned-shift")
        repo.checkIn(" $qr ")
        assertEquals(qr, backend.lastQr)
        assertTrue(store.state.value.demoCheckIns.isEmpty())
    }

    @Test fun offlineAndSignedOutCheckInsNeverReachBackend() = runTest {
        val store = MemoryStore()
        val backend = FakeBackend()
        val online = MutableStateFlow(true)
        val repo = repository(store, online, backend)
        assertTrue(runCatching { repo.checkIn(MockRepository.demoQr) }.isFailure)
        repo.signIn("volunteer@example.org", "password")
        online.value = false
        assertTrue(runCatching { repo.checkIn(MockRepository.demoQr) }.isFailure)
        assertNull(backend.lastQr)
    }

    @Test fun remoteIncidentFailureKeepsDraftAndSuccessClearsIt() = runTest {
        val store = MemoryStore()
        val backend = FakeBackend()
        val repo = repository(store, MutableStateFlow(true), backend)
        repo.signIn("volunteer@example.org", "password")
        val draft = IncidentDraft(description = "  Missing accessible route sign  ")
        repo.saveDraft(draft)
        backend.failWrites = true
        assertTrue(runCatching { repo.submitIncident(draft, null, null) }.exceptionOrNull() is IOException)
        assertEquals(draft, store.state.value.incidentDraft.copy(id = null))
        val savedId = requireNotNull(store.state.value.incidentDraft.id)
        backend.failWrites = false
        val receipt = repo.submitIncident(draft, null, null)
        assertEquals("incident-test", receipt.id)
        assertEquals("Missing accessible route sign", backend.lastIncident!!.description)
        assertEquals(savedId, backend.lastIncident!!.id)
        assertEquals(IncidentDraft(), store.state.value.incidentDraft)
        assertTrue(store.state.value.demoIncidents.isEmpty())
    }

    @Test fun incidentRetryIdSurvivesRestartAndCancellation() = runTest {
        val store = MemoryStore()
        val backend = FakeBackend()
        val repo = repository(store, MutableStateFlow(true), backend)
        repo.signIn("volunteer@example.org", "password")
        repo.saveDraft(IncidentDraft(description = "Missing route sign"))
        backend.incidentFailure = CancellationException("Cancelled after send")
        assertTrue(runCatching { repo.submitIncident(store.state.value.incidentDraft, null, null) }.exceptionOrNull() is CancellationException)
        val persisted = Json.decodeFromString<LocalState>(Json.encodeToString(store.state.value))
        val id = requireNotNull(persisted.incidentDraft.id)
        val reopened = MemoryStore(persisted)
        backend.incidentFailure = null
        repository(reopened, MutableStateFlow(true), backend).submitIncident(persisted.incidentDraft, null, null)
        assertEquals(listOf(id, id), backend.incidentIds)
        assertEquals(IncidentDraft(), reopened.state.value.incidentDraft)
    }

    @Test fun delayedIncidentSuccessPreservesNewContentAndNewRetryIdentity() = runTest {
        val store = MemoryStore()
        val backend = FakeBackend()
        val repo = repository(store, MutableStateFlow(true), backend)
        repo.signIn("volunteer@example.org", "password")
        val original = IncidentDraft(description = "First report")
        repo.saveDraft(original)
        backend.beforeIncidentResult = { repo.saveDraft(IncidentDraft(description = "Another report")) }
        repo.submitIncident(original, null, null)
        assertEquals("Another report", store.state.value.incidentDraft.description)
        assertNull(store.state.value.incidentDraft.id)
        val firstId = backend.incidentIds.single()
        backend.beforeIncidentResult = null
        repo.submitIncident(store.state.value.incidentDraft, null, null)
        assertNotEquals(firstId, backend.incidentIds.last())
    }

    @Test fun incidentDiskFailureAndWrongAccountNeverSend() = runTest {
        val store = MemoryStore()
        val backend = FakeBackend()
        val repo = repository(store, MutableStateFlow(true), backend)
        repo.signIn("volunteer@example.org", "password")
        val draft = IncidentDraft(description = "Missing route sign")
        repo.saveDraft(draft)
        store.failWrites = true
        assertTrue(runCatching { repo.submitIncident(draft, null, null) }.exceptionOrNull() is IOException)
        assertTrue(backend.incidentIds.isEmpty())
        store.failWrites = false
        backend.userOverride = "another-account"
        assertTrue(runCatching { repo.submitIncident(draft, null, null) }.isFailure)
        assertTrue(backend.incidentIds.isEmpty())
        assertEquals(draft, store.state.value.incidentDraft.copy(id = null))
    }

    @Test fun reviewCanKeepServerVersionOfflineWithoutResendingRejectedAttempt() = runTest {
        val store = MemoryStore()
        val backend = FakeBackend()
        val online = MutableStateFlow(true)
        val repo = repository(store, online, backend)
        repo.signIn("volunteer@example.org", "password")
        repo.reopenTask("task_01")
        backend.taskFailures = mapOf("task_01" to rpcFailure("Submitted or approved result prevents reopening"))
        repo.refresh()
        online.value = false
        repo.resolveTaskSyncConflict("task_01", retry = false)
        val reopened = Json.decodeFromString<LocalState>(Json.encodeToString(store.state.value))
        assertTrue(reopened.activeAccount!!.taskSyncConflicts.isEmpty())
        assertEquals(0, reopened.pendingCount)
        assertEquals(TaskStatus.DONE, reopened.activeData!!.tasks.first { it.id == "task_01" }.status)
        assertEquals(listOf("task_01"), backend.updatedTaskIds)
        assertNull(repo.refreshStatus.value.syncError)
    }

    @Test fun reviewRetrySurvivesRestartAndSyncsWhenAllowed() = runTest {
        val store = MemoryStore()
        val backend = FakeBackend()
        val online = MutableStateFlow(true)
        val repo = repository(store, online, backend)
        repo.signIn("volunteer@example.org", "password")
        repo.reopenTask("task_01")
        backend.taskFailures = mapOf("task_01" to rpcFailure("Submitted or approved result prevents reopening"))
        repo.refresh()
        online.value = false
        repo.resolveTaskSyncConflict("task_01", retry = true)
        val reopened = MemoryStore(Json.decodeFromString<LocalState>(Json.encodeToString(store.state.value)))
        assertTrue(reopened.state.value.activeAccount!!.taskSyncConflicts.isEmpty())
        assertEquals(mapOf("task_01" to TaskStatus.IN_PROGRESS), reopened.state.value.activeAccount!!.pendingTaskStatuses)
        backend.taskFailures = emptyMap()
        online.value = true
        repository(reopened, online, backend).refresh()
        assertEquals(0, reopened.state.value.pendingCount)
        assertEquals(TaskStatus.IN_PROGRESS, backend.data.tasks.first { it.id == "task_01" }.status)
    }

    @Test fun newTaskAndReadIntentsSupersedeOnlyTheirOwnOldConflicts() = runTest {
        val data = MockRepository.data
        val old = TaskSyncConflict(TaskStatus.DONE, "Invalid task status")
        val store = MemoryStore(LocalState(sessionMode = SessionMode.REMOTE, activeUserId = data.profile.id, accounts = mapOf(
            data.profile.id to CachedAccount(data, taskSyncConflicts = mapOf("task_03" to old, "task_01" to old), readSyncConflicts = mapOf("announcement_01" to "Announcement not found")),
            "other-user" to CachedAccount(data, taskSyncConflicts = mapOf("task_03" to old)),
        )))
        val repo = repository(store, MutableStateFlow(false))
        repo.advanceTask("task_03")
        repo.markAnnouncementRead("announcement_01")
        assertEquals(setOf("task_01"), store.state.value.activeAccount!!.taskSyncConflicts.keys)
        assertTrue(store.state.value.activeAccount!!.readSyncConflicts.isEmpty())
        assertEquals(2, store.state.value.pendingCount)
        assertEquals(mapOf("task_03" to old), store.state.value.accounts["other-user"]!!.taskSyncConflicts)
    }

    @Test fun conflictReviewCannotRetryRemovedAssignmentsOrLockedResults() = runTest {
        val data = MockRepository.data
        val conflict = TaskSyncConflict(TaskStatus.IN_PROGRESS, "Task not found or not assigned to current user")
        val account = CachedAccount(data,
            taskSyncConflicts = mapOf("removed-task" to conflict, "task_01" to conflict),
            readSyncConflicts = mapOf("removed-announcement" to "Announcement not found"),
            submissions = listOf(TaskSubmission("result", "task_01", "Finished", submittedAt = "2026-12-02T12:00:00Z", status = ReviewStatus.APPROVED)),
        )
        val store = MemoryStore(LocalState(sessionMode = SessionMode.REMOTE, activeUserId = data.profile.id, accounts = mapOf(data.profile.id to account)))
        val repo = repository(store, MutableStateFlow(false))
        val before = store.state.value
        assertTrue(runCatching { repo.resolveTaskSyncConflict("removed-task", true) }.isFailure)
        assertTrue(runCatching { repo.resolveTaskSyncConflict("task_01", true) }.isFailure)
        assertTrue(runCatching { repo.resolveReadSyncConflict("removed-announcement", true) }.isFailure)
        assertEquals(before, store.state.value)
        repo.resolveTaskSyncConflict("removed-task", false)
        repo.resolveReadSyncConflict("removed-announcement", false)
        assertEquals(setOf("task_01"), store.state.value.activeAccount!!.taskSyncConflicts.keys)
        assertTrue(store.state.value.activeAccount!!.readSyncConflicts.isEmpty())
    }

    @Test fun successfulReplayClearsLegacyOverlappingConflicts() = runTest {
        val data = MockRepository.data
        val store = MemoryStore(LocalState(sessionMode = SessionMode.REMOTE, activeUserId = data.profile.id, accounts = mapOf(data.profile.id to CachedAccount(
            data, pendingTaskStatuses = mapOf("task_03" to TaskStatus.IN_PROGRESS), pendingReadIds = setOf("announcement_01"),
            taskSyncConflicts = mapOf("task_03" to TaskSyncConflict(TaskStatus.DONE, "Invalid task status")),
            readSyncConflicts = mapOf("announcement_01" to "Announcement not found"),
        ))))
        repository(store, MutableStateFlow(true), FakeBackend()).refresh()
        assertEquals(0, store.state.value.pendingCount)
        assertTrue(store.state.value.activeAccount!!.taskSyncConflicts.isEmpty())
        assertTrue(store.state.value.activeAccount!!.readSyncConflicts.isEmpty())
    }

    @Test fun demoIncidentClearFailureRetryReusesReceiptAndPhoto() = runTest {
        val store = MemoryStore(LocalState(sessionMode = SessionMode.DEMO))
        var photoWrites = 0
        val photos = object : PhotoStore {
            override suspend fun save(id: String, bytes: ByteArray, mimeType: String): String { photoWrites++; return "private/$id.png" }
            override suspend fun delete(path: String) = error("A saved receipt still references this photo")
        }
        val repo = ArenaRepository(store, MutableStateFlow(false), weather, photos = photos)
        repo.saveDraft(IncidentDraft(description = "Missing route sign", photoUri = "content://saved/photo"))
        store.failOnUpdate = store.updateCalls + 3 // Persist ID, save receipt, then fail clearing the draft.
        assertTrue(runCatching { repo.submitIncident(store.state.value.incidentDraft, byteArrayOf(1), "image/png") }.exceptionOrNull() is IOException)
        val first = store.state.value.demoIncidents.single().receipt
        val reopened = MemoryStore(Json.decodeFromString<LocalState>(Json.encodeToString(store.state.value)))
        val receipt = ArenaRepository(reopened, MutableStateFlow(false), weather, photos = photos).submitIncident(reopened.state.value.incidentDraft, byteArrayOf(1), "image/png")
        assertEquals(first, receipt)
        assertEquals(1, reopened.state.value.demoIncidents.size)
        assertEquals(1, photoWrites)
        assertEquals(IncidentDraft(), reopened.state.value.incidentDraft)
    }

    @Test fun permanentConflictsSurviveRestartAndStayWithTheirAccount() = runTest {
        val store = MemoryStore()
        val backend = FakeBackend()
        val repo = repository(store, MutableStateFlow(true), backend)
        repo.signIn("first@example.org", "password")
        repo.reopenTask("task_01")
        backend.taskFailures = mapOf("task_01" to rpcFailure("Submitted or approved result prevents reopening"))
        repo.refresh()
        repo.refresh()
        val persisted = Json.decodeFromString<LocalState>(Json.encodeToString(store.state.value))
        assertEquals(TaskStatus.IN_PROGRESS, persisted.activeAccount!!.taskSyncConflicts["task_01"]!!.status)
        assertEquals(TaskStatus.DONE, persisted.activeData!!.tasks.first { it.id == "task_01" }.status)
        assertEquals(listOf("task_01"), backend.updatedTaskIds)
        repo.signOut()
        backend.data = backend.data.copy(profile = backend.data.profile.copy(id = "second-user"))
        repo.signIn("second@example.org", "password")
        assertTrue(store.state.value.activeAccount!!.taskSyncConflicts.isEmpty())
        assertTrue(store.state.value.accounts[MockRepository.profile.id]!!.taskSyncConflicts.isNotEmpty())
    }

    @Test fun p1IncidentDraftLoadsWithoutRetryId() {
        val restored = Json.decodeFromString<LocalState>("""{"schemaVersion":1,"sessionMode":"DEMO","demoIncidentDraft":{"description":"Keep the P1 draft","photoUri":"content://saved/photo"}}""")
        assertEquals("Keep the P1 draft", restored.incidentDraft.description)
        assertEquals("content://saved/photo", restored.incidentDraft.photoUri)
        assertNull(restored.incidentDraft.id)
    }

    @Test fun failedDiskCommitDoesNotPublishTaskProgress() = runTest {
        val store = MemoryStore(LocalState(sessionMode = SessionMode.DEMO))
        val repo = repository(store, MutableStateFlow(false))
        store.failWrites = true
        assertTrue(runCatching { repo.advanceTask("task_03") }.exceptionOrNull() is IOException)
        assertEquals(TaskStatus.TODO, store.state.value.demoData.tasks.first { it.id == "task_03" }.status)
    }

    @Test fun pendingLocalChangesOverlayAnOlderServerSnapshot() {
        val cached = CachedAccount(MockRepository.data, mapOf("task_03" to TaskStatus.DONE), setOf("announcement_01"))
        val merged = mergePending(MockRepository.data, cached)
        assertEquals(TaskStatus.DONE, merged.tasks.first { it.id == "task_03" }.status)
        assertTrue(merged.announcements.first { it.id == "announcement_01" }.isRead)
    }

    @Test fun taskActivityRecordsRealChangesAndSurvivesReload() = runTest {
        val store = MemoryStore(LocalState(sessionMode = SessionMode.DEMO))
        val repo = repository(store, MutableStateFlow(false))
        repo.advanceTask("task_03")
        repo.advanceTask("task_03")
        repo.advanceTask("task_03") // A second completion must not invent another event.
        repo.reopenTask("task_03")
        val restored = Json.decodeFromString<LocalState>(Json.encodeToString(store.state.value))
        assertEquals(3, restored.taskUpdates.size)
        assertEquals(TaskStatus.DONE, restored.taskUpdates.first().previousStatus)
        assertEquals(TaskStatus.IN_PROGRESS, restored.taskUpdates.first().status)
        assertEquals("task_03", restored.taskUpdates.first().taskId)
        assertEquals(0, restored.pendingCount)
        repeat(50) { repo.advanceTask("task_03"); repo.reopenTask("task_03") }
        assertEquals(40, store.state.value.taskUpdates.size)
    }

    @Test fun arrivalSelectionAndActivityAreIsolatedBetweenAccounts() = runTest {
        val store = MemoryStore()
        val backend = FakeBackend()
        val repo = repository(store, MutableStateFlow(true), backend)
        repo.signIn("first@example.org", "password")
        repo.watchArrival("volunteer_hub")
        repo.advanceTask("task_03")
        assertTrue(runCatching { repo.watchArrival("unknown-place") }.isFailure)
        repo.signOut()
        backend.data = MockRepository.data.copy(profile = MockRepository.profile.copy(id = "second-user"))
        repo.signIn("second@example.org", "password")
        assertNull(store.state.value.arrivalLocationId)
        assertTrue(store.state.value.taskUpdates.isEmpty())
        val first = store.state.value.accounts[MockRepository.profile.id]!!
        assertEquals("volunteer_hub", first.arrivalLocationId)
        assertEquals(1, first.taskUpdates.size)
        assertNotNull(first.lastSyncedAtMillis)
    }

    @Test fun manualDeviceResultsRequireAnObservationAndAreVersioned() = runTest {
        val store = MemoryStore(LocalState(sessionMode = SessionMode.DEMO))
        val repo = repository(store, MutableStateFlow(false))
        assertTrue(runCatching { repo.saveDeviceCheck("navigation", " ", true, "0.5.2") }.isFailure)
        assertTrue(runCatching { repo.saveDeviceCheck("unknown", "Opened correctly", true, "0.5.2") }.isFailure)
        assertTrue(store.state.value.deviceChecks.isEmpty())
        repo.saveDeviceCheck("navigation", " All five screens opened on this emulator. ", true, "0.5.2")
        repo.watchArrival("volunteer_hub")
        val restored = Json.decodeFromString<LocalState>(Json.encodeToString(store.state.value))
        assertEquals("volunteer_hub", restored.arrivalLocationId)
        assertEquals("All five screens opened on this emulator.", restored.deviceChecks["navigation"]!!.observed)
        val report = deviceTestReport("0.5.2", "Test emulator", restored.deviceChecks)
        assertTrue(report.contains("Navigation: PASS"))
        assertTrue(report.contains("Backend synchronization: NOT RUN"))
        assertFalse(deviceTestReport("0.5.3", "Test emulator", restored.deviceChecks).contains(": PASS"))
    }

    @Test fun version051SnapshotLoadsWithoutNewFields() {
        val old = """{"schemaVersion":1,"sessionMode":"DEMO","themeMode":"DARK","demoMessageDrafts":{"task_02":"Keep this draft"}}"""
        val restored = Json.decodeFromString<LocalState>(old)
        assertEquals(SessionMode.DEMO, restored.sessionMode)
        assertEquals(ThemeMode.DARK, restored.themeMode)
        assertEquals("Keep this draft", restored.messageDrafts["task_02"])
        assertTrue(restored.taskUpdates.isEmpty())
        assertTrue(restored.deviceChecks.isEmpty())
        assertNull(restored.arrivalLocationId)
    }

    @Test fun invalidCheckpointAndIncidentAreRejectedBeforeSaving() = runTest {
        val store = MemoryStore(LocalState(sessionMode = SessionMode.DEMO))
        val repo = repository(store, MutableStateFlow(false))
        assertTrue(runCatching { repo.checkIn("unrelated-qr") }.isFailure)
        assertTrue(runCatching { repo.checkIn(MockRepository.demoQr.replace("narvik-morning", "another-shift")) }.isFailure)
        assertTrue(runCatching { repo.submitIncident(IncidentDraft(description = " "), null, null) }.isFailure)
        assertTrue(store.state.value.demoCheckIns.isEmpty())
        assertTrue(store.state.value.demoIncidents.isEmpty())
    }
}

@OptIn(InternalAPI::class)
private fun rpcFailure(message: String, code: String = "P0001"): PostgrestRestException {
    val engine = object : HttpClientEngineBase("rpc-failure-test") {
        override val config = HttpClientEngineConfig()
        override suspend fun execute(data: HttpRequestData): HttpResponseData = error("No network requests expected")
    }
    try {
        return HttpClient(engine).use { client ->
            val response = HttpClientCall(
                client, HttpRequestBuilder().build(),
                HttpResponseData(HttpStatusCode.BadRequest, GMTDate(), Headers.Empty, HttpProtocolVersion.HTTP_1_1, ByteReadChannel.Empty, EmptyCoroutineContext),
            ).response
            PostgrestRestException(message, null, null, code, response)
        }
    } finally { engine.close() }
}

private class MemoryStore(initial: LocalState = LocalState()) : LocalStore {
    override val state = MutableStateFlow(initial)
    var failWrites = false
    var updateCalls = 0
    var failOnUpdate: Int? = null
    override suspend fun initialize() = Unit
    override suspend fun update(change: (LocalState) -> LocalState) { updateCalls++; if (failWrites || updateCalls == failOnUpdate) throw IOException("Disk full"); state.value = change(state.value) }
}

private class FakeBackend : VolunteerRepository {
    override val isRemote = true
    var data = MockRepository.data
    var failWrites = false
    var updateCalls = 0
    var readCalls = 0
    var sendCalls = 0
    var loadCalls = 0
    var resultCalls = 0
    var failLoads = false
    val updatedTaskIds = mutableListOf<String>()
    var taskFailures: Map<String, Exception> = emptyMap()
    var readFailures: Map<String, Exception> = emptyMap()
    var beforeMessageResult: (suspend () -> Unit)? = null
    var userOverride: String? = null
    override val signedInUserId get() = userOverride ?: data.profile.id
    override suspend fun restoreSession() = true
    override suspend fun signIn(email: String, password: String) = Unit
    override suspend fun signOut() = Unit
    override suspend fun loadVolunteerData(): VolunteerData {
        loadCalls++
        if (failLoads) throw IOException("Snapshot unavailable")
        return data
    }
    override suspend fun loadTaskSubmissions(): List<TaskSubmission> { resultCalls++; return emptyList() }
    override suspend fun updateTaskStatus(taskId: String, status: TaskStatus) {
        updateCalls++
        updatedTaskIds += taskId
        taskFailures[taskId]?.let { throw it }
        if (failWrites) throw IOException("Offline")
        data = data.copy(tasks = data.tasks.map { if (it.id == taskId) it.copy(status = status) else it })
    }
    override suspend fun markAnnouncementRead(announcementId: String) {
        readCalls++
        readFailures[announcementId]?.let { throw it }
        if (failWrites) throw IOException("Offline")
        data = data.copy(announcements = data.announcements.map { if (it.id == announcementId) it.copy(isRead = true) else it })
    }
    override suspend fun sendMessage(taskId: String, body: String): TaskConversation {
        sendCalls++
        if (failWrites) throw IOException("Service unavailable")
        beforeMessageResult?.invoke()
        val previous = data.conversations.firstOrNull { it.taskId == taskId } ?: TaskConversation("test_$taskId", taskId, "Coordinator", emptyList(), 0)
        val updated = previous.copy(messages = previous.messages + ChatMessage("sent_$sendCalls", "Volunteer", body, "10:00", true))
        data = data.copy(conversations = data.conversations.filterNot { it.taskId == taskId } + updated)
        return updated
    }
    var lastQr: String? = null
    var lastIncident: IncidentDraft? = null
    override suspend fun checkIn(payload: String): CheckInResult {
        if (failWrites) throw IOException("Service unavailable")
        lastQr = payload
        return CheckInResult("checkin-test", "2026-11-05T10:00:00Z", false)
    }
    val incidentIds = mutableListOf<String>()
    var incidentFailure: Exception? = null
    var beforeIncidentResult: (suspend () -> Unit)? = null
    override suspend fun submitIncident(draft: IncidentDraft, photoBytes: ByteArray?, photoMimeType: String?): IncidentReceipt {
        incidentIds += requireNotNull(draft.id)
        incidentFailure?.let { throw it }
        if (failWrites) throw IOException("Service unavailable")
        lastIncident = draft
        beforeIncidentResult?.invoke()
        return IncidentReceipt("incident-test", "2026-11-05T10:00:00Z", null)
    }
}
