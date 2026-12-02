package no.dte2503.volunteer

import android.util.AtomicFile
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import no.dte2503.volunteer.data.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource

class SyncReviewDeviceTest {
    private val testFile get() = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "sync-review-test.json")
    private val backend = ReviewBackend()
    @get:Rule(order = 0) val isolatedStorage = object : ExternalResource() {
        override fun before() {
            AtomicFile(testFile).delete()
            val data = MockRepository.data
            testFile.writeText(Json.encodeToString(LocalState(
                sessionMode = SessionMode.REMOTE, activeUserId = data.profile.id,
                accounts = mapOf(data.profile.id to CachedAccount(
                    data,
                    taskSyncConflicts = mapOf(
                        "task_01" to TaskSyncConflict(TaskStatus.IN_PROGRESS, "Submitted or approved result prevents reopening"),
                        "task_03" to TaskSyncConflict(TaskStatus.DONE, "Invalid task status"),
                    ),
                    readSyncConflicts = mapOf("removed-announcement" to "Announcement not found"),
                    submissions = listOf(TaskSubmission("reviewed-result", "task_01", "Finished", submittedAt = "2026-12-02T12:00:00Z", status = ReviewStatus.APPROVED)),
                )),
            )))
            RepositoryProvider.testStateFile = testFile
            RepositoryProvider.testBackend = backend
            RepositoryProvider.testOnline = MutableStateFlow(true)
        }
        override fun after() {
            RepositoryProvider.testStateFile = null
            RepositoryProvider.testBackend = null
            RepositoryProvider.testOnline = null
            AtomicFile(testFile).delete()
        }
    }
    @get:Rule(order = 1) val ui = createAndroidComposeRule<MainActivity>()

    @Test fun reviewCanKeepServerOrRetryWithoutHidingNavigationOrUnlockingReviewedResults() {
        ui.waitUntil(10_000) { ui.onAllNodesWithTag("review_sync_banner").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("nav_tasks").assertIsDisplayed()
        ui.onNodeWithTag("review_sync_banner").performClick()
        ui.onNodeWithTag("sync_review_screen").assertIsDisplayed()
        ui.onNodeWithTag("retry_conflict_task_task_01").assertDoesNotExist()
        clickWhenReady("keep_server_task_task_01")
        ui.waitUntil(10_000) { ui.onAllNodesWithTag("keep_server_task_task_01").fetchSemanticsNodes().isEmpty() }
        clickWhenReady("retry_conflict_task_task_03")
        ui.waitUntil(10_000) { backend.data.tasks.first { it.id == "task_03" }.status == TaskStatus.DONE }
        clickWhenReady("keep_server_read_removed-announcement")
        ui.waitUntil(10_000) { ui.onAllNodesWithTag("sync_review_empty").fetchSemanticsNodes().isNotEmpty() }
        ui.activityRule.scenario.recreate()
        ui.waitUntil(10_000) { ui.onAllNodesWithTag("sync_review_empty").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("sync_review_empty").assertIsDisplayed()
        ui.onNodeWithTag("review_sync_banner").assertDoesNotExist()
    }

    private fun clickWhenReady(tag: String) {
        ui.onNodeWithTag(tag).performScrollTo()
        ui.waitUntil(10_000) {
            ui.onAllNodesWithTag(tag).fetchSemanticsNodes().any {
                !it.config.contains(androidx.compose.ui.semantics.SemanticsProperties.Disabled)
            }
        }
        ui.onNodeWithTag(tag).assertIsEnabled().performClick()
    }

    private class ReviewBackend : VolunteerRepository {
        @Volatile var data = MockRepository.data
        override val isRemote = true
        override val signedInUserId = MockRepository.profile.id
        override suspend fun restoreSession() = true
        override suspend fun signIn(email: String, password: String) = Unit
        override suspend fun signOut() = Unit
        override suspend fun loadVolunteerData() = data
        override suspend fun loadTaskSubmissions() = listOf(TaskSubmission("reviewed-result", "task_01", "Finished", submittedAt = "2026-12-02T12:00:00Z", status = ReviewStatus.APPROVED))
        override suspend fun updateTaskStatus(taskId: String, status: TaskStatus) { data = data.copy(tasks = data.tasks.map { if (it.id == taskId) it.copy(status = status) else it }) }
        override suspend fun markAnnouncementRead(announcementId: String) = Unit
        override suspend fun sendMessage(taskId: String, body: String): TaskConversation = error("Unexpected message")
        override suspend fun checkIn(payload: String): CheckInResult = error("Unexpected check-in")
        override suspend fun submitIncident(draft: IncidentDraft, photoBytes: ByteArray?, photoMimeType: String?): IncidentReceipt = error("Unexpected report")
    }
}
