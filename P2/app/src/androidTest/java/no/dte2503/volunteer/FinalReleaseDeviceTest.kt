package no.dte2503.volunteer

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import android.util.AtomicFile
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.Json
import no.dte2503.volunteer.data.*
import org.junit.Assert.*
import org.junit.Before
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource

class FinalReleaseDeviceTest {
    private val testFile get() = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "final-release-device-test.json")
    private val fetches = AtomicInteger()
    private val online = MutableStateFlow(true)
    @get:Rule(order = 0) val storage = object : ExternalResource() {
        override fun before() {
            AtomicFile(testFile).delete()
            RepositoryProvider.testStateFile = testFile
            RepositoryProvider.testOnline = online
            RepositoryProvider.testWeatherSource = WeatherSource {
                val number = fetches.incrementAndGet()
                WeatherSnapshot(number.toDouble(), 0.0, 5.0, 3, "2026-11-29T12:00", System.currentTimeMillis())
            }
        }
        override fun after() {
            RepositoryProvider.testStateFile = null
            RepositoryProvider.testOnline = null
            RepositoryProvider.testWeatherSource = null
            AtomicFile(testFile).delete()
        }
    }
    @get:Rule(order = 1) val ui = createAndroidComposeRule<MainActivity>()

    @Before fun enterDemo() {
        ui.waitUntil(15_000) { ui.onAllNodesWithTag("explore_demo").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("explore_demo").performScrollTo().performClick()
        ui.waitUntil(15_000) { ui.onAllNodesWithTag("nav_home").fetchSemanticsNodes().isNotEmpty() && fetches.get() > 0 }
    }
    @After fun restoreOrientation() {
        ui.activityRule.scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }
    private val json = Json { ignoreUnknownKeys = true }
    private fun saved(): LocalState? = runCatching { json.decodeFromString<LocalState>(testFile.readText()) }.getOrNull()
    private fun profile() { ui.onNodeWithTag("nav_profile").performClick() }

    @Test fun aboutAndSettingsAreRealDestinations() {
        profile()
        ui.onNodeWithTag("open_about").performScrollTo().performClick()
        ui.onNodeWithTag("about_screen").assertIsDisplayed()
        ui.onNodeWithText("Narvik 2029 · Version " + BuildConfig.VERSION_NAME).assertIsDisplayed()
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNodeWithTag("open_settings").performScrollTo().performClick()
        ui.onNodeWithTag("settings_screen").assertIsDisplayed()
        ui.onNodeWithTag("outdoor_markers").assertIsOn()
    }

    @Test fun pullGestureActuallyFetchesNewData() {
        ui.waitForIdle()
        val before = fetches.get()
        ui.onNodeWithTag("home_screen").performTouchInput { swipeDown(durationMillis = 600) }
        ui.waitUntil(15_000) { fetches.get() > before }
        ui.onNodeWithTag("nav_tasks").performClick()
        val afterHome = fetches.get()
        ui.onNodeWithTag("tasks_screen").performTouchInput { swipeDown(durationMillis = 600) }
        ui.waitUntil(15_000) { fetches.get() > afterHome }
    }

    @Test fun offlinePullKeepsTheSavedShiftAndExplainsItsState() {
        online.value = false
        ui.waitForIdle()
        val before = fetches.get()
        ui.onNodeWithTag("home_screen").performTouchInput { swipeDown(durationMillis = 600) }
        ui.waitUntil(15_000) { ui.onAllNodesWithText("You are offline. Your saved shift and drafts are still available.").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(before, fetches.get())
        ui.onNodeWithTag("nav_tasks").performClick()
        ui.onNodeWithTag("tasks_screen").assertIsDisplayed()
    }

    @Test fun facilitySearchAndCategoryFilteringStayConsistent() {
        ui.onNodeWithTag("nav_map").performClick()
        ui.onNodeWithTag("facilities_filter").performClick()
        ui.onNodeWithTag("facility_kind_MEDICAL").performScrollTo().performClick()
        ui.onNodeWithTag("map_points_list").performScrollToNode(hasTestTag("facility_medical_point"))
        ui.onNodeWithTag("facility_medical_point").assertIsDisplayed()
        ui.onNodeWithTag("facility_medical_point").performClick()
        ui.onNodeWithTag("facility_kind_MEDICAL").assertIsSelected()
        ui.onNodeWithTag("facility_volunteer_hub").assertDoesNotExist()
        ui.onNodeWithTag("map_search").performTextInput("toilet")
        ui.onNodeWithText("No matching points. Clear the search or choose All facilities.").assertIsDisplayed()
        ui.onNodeWithTag("facility_all").performScrollTo().performClick()
        ui.onNodeWithTag("map_points_list").performScrollToNode(hasTestTag("facility_event_toilets"))
        ui.onNodeWithTag("facility_event_toilets").assertIsDisplayed()
    }

    @Test fun settingsAndHandoverNotesSurviveActivityRecreation() {
        profile()
        ui.onNodeWithTag("open_settings").performScrollTo().performClick()
        ui.onNodeWithTag("outdoor_markers").performClick()
        ui.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("arrival_alerts"))
        ui.onNodeWithTag("arrival_alerts").performClick()
        ui.waitUntil(15_000) { saved()?.let { !it.outdoorMarkers && !it.arrivalAlertsEnabled } == true }
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNodeWithTag("open_handover").performScrollTo().performClick()
        ui.onNodeWithTag("handover_note").performScrollTo().performTextInput("Collect the spare radio from the hub.")
        ui.waitUntil(15_000) { saved()?.handoverNote == "Collect the spare radio from the hub." }
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNodeWithTag("nav_home").performClick()
        ui.activityRule.scenario.recreate()
        ui.waitUntil(15_000) { ui.onAllNodesWithTag("nav_profile").fetchSemanticsNodes().isNotEmpty() }
        profile()
        ui.onNodeWithTag("open_handover").performScrollTo().performClick()
        ui.onNodeWithTag("handover_note").performScrollTo().assertTextContains("Collect the spare radio from the hub.")
        assertFalse(requireNotNull(saved()).outdoorMarkers)
        assertFalse(requireNotNull(saved()).arrivalAlertsEnabled)
    }

    @Test fun landscapeMapAndNavigationRemainUsable() {
        ui.activityRule.scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        ui.waitUntil(15_000) {
            runCatching {
                val bounds = ui.onRoot().fetchSemanticsNode().boundsInRoot
                ui.activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE && bounds.width > bounds.height
            }.getOrDefault(false)
        }
        ui.waitForIdle()
        ui.onNodeWithTag("nav_map").performClick()
        ui.waitUntil(15_000) { runCatching { ui.onNodeWithTag("map_screen").assertIsDisplayed() }.isSuccess }
        ui.onNodeWithTag("map_screen").assertIsDisplayed()
        ui.onNodeWithTag("map_search").assertIsDisplayed()
        ui.onNodeWithTag("map_zoom_in").assertIsDisplayed()
        ui.onNodeWithTag("nav_profile").performScrollTo().performClick()
        ui.onNodeWithTag("profile_screen").assertIsDisplayed()
    }
}
