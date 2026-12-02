package no.dte2503.volunteer

import android.util.AtomicFile
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import no.dte2503.volunteer.data.*
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource

class StartupRecoveryDeviceTest {
    private val testFile get() = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "startup-recovery-test.json")
    private val damaged = "{damaged snapshot"
    @get:Rule(order = 0) val isolatedStorage = object : ExternalResource() {
        override fun before() {
            AtomicFile(testFile).delete()
            testFile.writeText(damaged)
            RepositoryProvider.testStateFile = testFile
        }
        override fun after() {
            RepositoryProvider.testStateFile = null
            AtomicFile(testFile).delete()
        }
    }
    @get:Rule(order = 1) val ui = createAndroidComposeRule<MainActivity>()

    @Test fun damagedStartupKeepsOriginalDataAndRetriesAfterAValidSnapshotIsRestored() {
        ui.waitUntil(10_000) { ui.onAllNodesWithTag("retry_initialization").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("initialization_error").assertIsDisplayed()
        ui.onNodeWithTag("nav_home").assertDoesNotExist()
        ui.onNodeWithTag("retry_initialization").performClick()
        ui.waitForIdle()
        ui.waitUntil(10_000) { ui.onAllNodesWithTag("retry_initialization").fetchSemanticsNodes().any { !it.config.contains(androidx.compose.ui.semantics.SemanticsProperties.Disabled) } }
        assertEquals(damaged, testFile.readText())
        testFile.writeText(Json.encodeToString(LocalState(sessionMode = SessionMode.DEMO)))
        ui.onNodeWithTag("retry_initialization").performClick()
        ui.waitUntil(10_000) { ui.onAllNodesWithTag("nav_home").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("nav_home").assertIsDisplayed()
        ui.onNodeWithTag("initialization_error").assertDoesNotExist()
    }
}
