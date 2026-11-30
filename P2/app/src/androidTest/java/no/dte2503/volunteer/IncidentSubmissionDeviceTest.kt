package no.dte2503.volunteer

import android.util.AtomicFile
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import no.dte2503.volunteer.data.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource

class IncidentSubmissionDeviceTest {
    private val testFile get() = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "incident-submission-test.json")
    private val backend = DelayedBackend()
    @get:Rule(order = 0) val isolatedStorage = object : ExternalResource() {
        override fun before() {
            AtomicFile(testFile).delete()
            val data = MockRepository.data
            testFile.writeText(Json.encodeToString(LocalState(
                sessionMode = SessionMode.REMOTE, activeUserId = data.profile.id,
                accounts = mapOf(data.profile.id to CachedAccount(data, incidentDraft = IncidentDraft(description = "Missing route sign"))),
            )))
            RepositoryProvider.testStateFile = testFile
            RepositoryProvider.testBackend = backend
            RepositoryProvider.testOnline = MutableStateFlow(true)
        }
        override fun after() {
            backend.release.complete(Unit)
            RepositoryProvider.testStateFile = null
            RepositoryProvider.testBackend = null
            RepositoryProvider.testOnline = null
            AtomicFile(testFile).delete()
        }
    }
    @get:Rule(order = 1) val ui = createAndroidComposeRule<MainActivity>()

    @Test fun delayedResponseDisablesEveryReportControlUntilCompletion() {
        ui.waitUntil(10_000) { ui.onAllNodesWithTag("nav_home").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("open_actions").performClick()
        ui.onNodeWithTag("report_tab").performClick()
        ui.onNodeWithTag("submit_incident").performScrollTo().performClick()
        ui.waitUntil(10_000) { backend.started.isCompleted }
        ui.onNodeWithTag("incident_description").assertIsNotEnabled().assertTextContains("Missing route sign")
        ui.onNodeWithText("Other").assertIsNotEnabled()
        ui.onNodeWithText("Choose a location").assertIsNotEnabled()
        ui.onNodeWithText("Optional").assertIsNotEnabled()
        ui.onNodeWithTag("incident_photo").assertIsNotEnabled()
        ui.onNodeWithTag("submit_incident").assertIsNotEnabled()
        backend.release.complete(Unit)
        ui.waitUntil(10_000) {
            ui.onAllNodesWithTag("incident_description").fetchSemanticsNodes().any {
                it.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.EditableText) { androidx.compose.ui.text.AnnotatedString("pending") }.text.isEmpty()
            }
        }
        ui.onNodeWithTag("incident_description").assertIsEnabled()
        ui.onNodeWithTag("incident_photo").assertIsEnabled()
    }

    private class DelayedBackend : VolunteerRepository {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        override val isRemote = true
        override val signedInUserId = MockRepository.profile.id
        override suspend fun restoreSession() = true
        override suspend fun loadVolunteerData() = MockRepository.data
        override suspend fun loadTaskSubmissions() = emptyList<TaskSubmission>()
        override suspend fun signIn(email: String, password: String) = Unit
        override suspend fun signOut() = Unit
        override suspend fun updateTaskStatus(taskId: String, status: TaskStatus) = Unit
        override suspend fun markAnnouncementRead(announcementId: String) = Unit
        override suspend fun sendMessage(taskId: String, body: String): TaskConversation = error("Unexpected message")
        override suspend fun checkIn(payload: String): CheckInResult = error("Unexpected check-in")
        override suspend fun submitIncident(draft: IncidentDraft, photoBytes: ByteArray?, photoMimeType: String?): IncidentReceipt {
            started.complete(Unit)
            release.await()
            return IncidentReceipt(requireNotNull(draft.id), "2026-12-01T00:00:00Z", null)
        }
    }
}
