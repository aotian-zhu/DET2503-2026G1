package no.dte2503.volunteer.data

import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class TaskResultsTest {
    private val weather = WeatherSource { error("Weather not needed") }
    private fun repo(store: ResultStore, online: MutableStateFlow<Boolean>, backend: ResultsBackend? = null) = ArenaRepository(store, online, weather, backend)

    @Test fun draftsPersistAndAreIsolatedByAccountTaskAndDemo() = runTest {
        val store = ResultStore()
        val backend = ResultsBackend()
        val repo = repo(store, MutableStateFlow(true), backend)
        repo.signIn("first@example.org", "password")
        repo.saveResultDraft("task_03", "First result", "content://photos/1")
        repo.saveResultDraft("task_02", "Other task result", null)
        repo.signOut()
        backend.data = backend.data.copy(profile = backend.data.profile.copy(id = "second"))
        repo.signIn("second@example.org", "password")
        assertTrue(store.state.value.resultDrafts.isEmpty())
        repo.saveResultDraft("task_03", "Second result", null)
        repo.startDemo()
        assertTrue(store.state.value.resultDrafts.isEmpty())
        repo.saveResultDraft("task_03", "Demo result", null)
        val restored = Json.decodeFromString<LocalState>(Json.encodeToString(store.state.value))
        assertEquals("First result", restored.accounts[MockRepository.profile.id]!!.resultDrafts["task_03"]!!.description)
        assertEquals("content://photos/1", restored.accounts[MockRepository.profile.id]!!.resultDrafts["task_03"]!!.photoUri)
        assertEquals("Other task result", restored.accounts[MockRepository.profile.id]!!.resultDrafts["task_02"]!!.description)
        assertEquals("Second result", restored.accounts["second"]!!.resultDrafts["task_03"]!!.description)
        assertEquals("Demo result", restored.resultDrafts["task_03"]!!.description)
    }

    @Test fun offlineAndFailedSubmissionKeepDraftAndSuccessClearsOnlyThatTask() = runTest {
        val store = ResultStore()
        val backend = ResultsBackend()
        val online = MutableStateFlow(true)
        val repo = repo(store, online, backend)
        repo.signIn("first@example.org", "password")
        repo.advanceTask("task_03")
        repo.advanceTask("task_03")
        repo.saveResultDraft("task_03", "  Route now clear  ", null)
        repo.saveResultDraft("task_02", "Keep this", null)
        val draft = store.state.value.resultDrafts["task_03"]!!
        online.value = false
        assertTrue(runCatching { repo.submitTaskResult("task_03", null, null) }.isFailure)
        assertEquals(draft, store.state.value.resultDrafts["task_03"])
        online.value = true
        backend.fail = true
        assertTrue(runCatching { repo.submitTaskResult("task_03", null, null) }.isFailure)
        assertEquals(draft, store.state.value.resultDrafts["task_03"])
        backend.fail = false
        repo.submitTaskResult("task_03", null, null)
        assertNull(store.state.value.resultDrafts["task_03"])
        assertEquals("Keep this", store.state.value.resultDrafts["task_02"]!!.description)
        assertEquals("Route now clear", store.state.value.submissions.single().description)
        assertTrue(store.state.value.demoIncidents.isEmpty())
        assertTrue(store.state.value.activeAccount!!.pendingTaskStatuses.isEmpty())
    }

    @Test fun uncertainSuccessRetriesSameUuidAndReviewRulesAreEnforced() = runTest {
        val store = ResultStore()
        val backend = ResultsBackend()
        val repo = repo(store, MutableStateFlow(true), backend)
        repo.signIn("first@example.org", "password")
        repo.advanceTask("task_03"); repo.advanceTask("task_03")
        repo.saveResultDraft("task_03", "Completed result", null)
        val id = store.state.value.resultDrafts["task_03"]!!.id
        backend.loseResponse = true
        assertTrue(runCatching { repo.submitTaskResult("task_03", null, null) }.isFailure)
        assertEquals(id, store.state.value.resultDrafts["task_03"]!!.id)
        repo.submitTaskResult("task_03", null, null)
        assertEquals(1, backend.results.size)
        assertEquals(id, store.state.value.submissions.single().id)
        assertTrue(runCatching { repo.reopenTask("task_03") }.isFailure)
        repo.saveResultDraft("task_03", "Not allowed while pending", null)
        assertTrue(runCatching { repo.submitTaskResult("task_03", null, null) }.isFailure)
        backend.results = backend.results.map { it.copy(status = ReviewStatus.APPROVED) }
        assertTrue(runCatching { repo.submitTaskResult("task_03", null, null) }.isFailure)
        backend.results = backend.results.map { it.copy(status = ReviewStatus.CHANGES_REQUESTED, feedback = "Please add detail", reviewedAt = "2026-11-05T11:00:00Z") }
        repo.refresh()
        assertEquals("Please add detail", store.state.value.submissions.single().feedback)
        repo.saveResultDraft("task_03", "Updated result with detail", null)
        repo.submitTaskResult("task_03", null, null)
        assertEquals(2, backend.results.size)
    }

    @Test fun missingMigrationDoesNotBreakLoginOrCoreSync() = runTest {
        val store = ResultStore()
        val backend = ResultsBackend().apply { missing = true }
        val repo = repo(store, MutableStateFlow(true), backend)
        repo.signIn("first@example.org", "password")
        assertEquals(SessionMode.REMOTE, store.state.value.sessionMode)
        assertTrue(repo.refreshStatus.value.resultsError!!.contains("task_results.sql"))
        repo.advanceTask("task_03")
        repo.refresh()
        assertEquals(TaskStatus.IN_PROGRESS, backend.data.tasks.first { it.id == "task_03" }.status)
        assertNull(repo.refreshStatus.value.syncError)
    }

    @Test fun stableUuidSurvivesEditsAndSnapshotReload() = runTest {
        val store = ResultStore(LocalState(sessionMode = SessionMode.DEMO))
        val repo = repo(store, MutableStateFlow(false))
        repo.saveResultDraft("task_03", "Initial text", null)
        val id = store.state.value.resultDrafts["task_03"]!!.id
        repo.saveResultDraft("task_03", "Updated text", "content://photo")
        val restored = ResultStore(Json.decodeFromString<LocalState>(Json.encodeToString(store.state.value)))
        assertEquals(id, restored.state.value.resultDrafts["task_03"]!!.id)
        assertEquals("Updated text", restored.state.value.resultDrafts["task_03"]!!.description)
        assertEquals("content://photo", restored.state.value.resultDrafts["task_03"]!!.photoUri)
        assertTrue(Json.decodeFromString<LocalState>("{}").resultDrafts.isEmpty())
    }

    @Test fun pendingWireStatusAndOldCacheDecodeCompatibly() {
        val old = "\"SUBMITTED\""
        assertEquals(ReviewStatus.SUBMITTED, Json.decodeFromString<ReviewStatus>(old))
        assertEquals(ReviewStatus.SUBMITTED, Json.decodeFromString<ReviewStatus>("\"PENDING\""))
        assertEquals("\"PENDING\"", Json.encodeToString(ReviewStatus.SUBMITTED))
    }

    @Test fun historyReloadPreservesReviewAndBlocksReopen() = runTest {
        val store = ResultStore()
        val backend = ResultsBackend()
        val repo = repo(store, MutableStateFlow(true), backend)
        repo.signIn("first@example.org", "password")
        repo.advanceTask("task_03"); repo.advanceTask("task_03")
        repo.saveResultDraft("task_03", "Completed route", null)
        repo.submitTaskResult("task_03", null, null)
        backend.results = backend.results.map { it.copy(status = ReviewStatus.APPROVED, feedback = "Verified", reviewedAt = "2026-11-05T14:00:00Z") }
        repo.refresh()
        val restored = ResultStore(Json.decodeFromString<LocalState>(Json.encodeToString(store.state.value)))
        val reloaded = repo(restored, MutableStateFlow(false), backend)
        assertEquals(ReviewStatus.APPROVED, restored.state.value.submissions.single().status)
        assertEquals("Verified", restored.state.value.submissions.single().feedback)
        assertTrue(runCatching { reloaded.reopenTask("task_03") }.isFailure)
    }

    @Test fun networkHistoryFailureIsNotMisreportedAsMissingMigration() = runTest {
        val store = ResultStore()
        val backend = ResultsBackend().apply { historyError = IOException("Network unavailable") }
        val repo = repo(store, MutableStateFlow(true), backend)
        repo.signIn("first@example.org", "password")
        assertTrue(repo.refreshStatus.value.resultsError!!.contains("could not refresh"))
        assertFalse(repo.refreshStatus.value.resultsError!!.contains("Deploy"))
        backend.historyError = IllegalStateException("Unexpected permission/session failure")
        repo.refresh()
        assertFalse(repo.refreshStatus.value.resultsError!!.contains("Deploy"))
    }

    @Test fun validationAndDemoNeverInventRealApproval() = runTest {
        val store = ResultStore(LocalState(sessionMode = SessionMode.DEMO))
        val repo = repo(store, MutableStateFlow(false))
        repo.saveResultDraft("task_03", "Valid description", null)
        assertTrue(runCatching { repo.submitTaskResult("task_03", null, null) }.isFailure)
        repo.advanceTask("task_03"); repo.advanceTask("task_03")
        repo.saveResultDraft("task_03", "  ", null)
        assertTrue(runCatching { repo.submitTaskResult("task_03", null, null) }.isFailure)
        repo.saveResultDraft("task_03", "Valid description", "content://photo")
        assertTrue(runCatching { repo.submitTaskResult("task_03", ByteArray(5_242_881), "image/png") }.isFailure)
        assertTrue(runCatching { repo.submitTaskResult("task_03", byteArrayOf(1), "image/gif") }.isFailure)
        assertTrue(runCatching { repo.submitTaskResult("task_03", null, null) }.isFailure)
        repo.saveResultDraft("task_03", "Valid description", null)
        repo.submitTaskResult("task_03", null, null)
        assertEquals(ReviewStatus.SUBMITTED, store.state.value.submissions.single().status)
        assertNull(store.state.value.submissions.single().reviewedAt)
        repo.saveResultDraft("task_03", "Duplicate", null)
        assertTrue(runCatching { repo.submitTaskResult("task_03", null, null) }.isFailure)
    }
}

private class ResultStore(initial: LocalState = LocalState()) : LocalStore {
    override val state = MutableStateFlow(initial)
    override suspend fun initialize() = Unit
    override suspend fun update(change: (LocalState) -> LocalState) { state.value = change(state.value) }
}

private class ResultsBackend : VolunteerRepository {
    override val isRemote = true
    var data = MockRepository.data
    override val signedInUserId get() = data.profile.id
    var results = emptyList<TaskSubmission>()
    var fail = false
    var loseResponse = false
    var missing = false
    var historyError: Exception? = null
    override suspend fun restoreSession() = true
    override suspend fun signIn(email: String, password: String) = Unit
    override suspend fun signOut() = Unit
    override suspend fun loadVolunteerData() = data
    override suspend fun updateTaskStatus(taskId: String, status: TaskStatus) {
        if (fail) throw IOException("Offline")
        data = data.copy(tasks = data.tasks.map { if (it.id == taskId) it.copy(status = status) else it })
    }
    override suspend fun markAnnouncementRead(announcementId: String) = Unit
    override suspend fun sendMessage(taskId: String, body: String): TaskConversation = error("Not used")
    override suspend fun checkIn(payload: String): CheckInResult = error("Not used")
    override suspend fun submitIncident(draft: IncidentDraft, photoBytes: ByteArray?, photoMimeType: String?): IncidentReceipt = error("Not used")
    override suspend fun loadTaskSubmissions(): List<TaskSubmission> {
        if (missing) throw ResultsNotDeployedException()
        historyError?.let { throw it }
        return results
    }
    override suspend fun submitTaskResult(taskId: String, draft: TaskResultDraft, photoBytes: ByteArray?, photoMimeType: String?): TaskSubmission {
        if (fail) throw IOException("Offline")
        results.firstOrNull { it.id == draft.id }?.let { return it }
        check(data.tasks.any { it.id == taskId && it.status == TaskStatus.DONE })
        check(results.lastOrNull { it.taskId == taskId }?.status !in listOf(ReviewStatus.SUBMITTED, ReviewStatus.APPROVED))
        val result = TaskSubmission(draft.id, taskId, draft.description.trim(), submittedAt = "2026-11-05T12:00:0${results.size}Z")
        results = results + result
        if (loseResponse) { loseResponse = false; throw IOException("Response lost") }
        return result
    }
}
