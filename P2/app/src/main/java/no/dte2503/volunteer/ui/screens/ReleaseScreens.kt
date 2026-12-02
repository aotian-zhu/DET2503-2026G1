package no.dte2503.volunteer.ui.screens

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import no.dte2503.volunteer.BuildConfig
import no.dte2503.volunteer.MainViewModel
import no.dte2503.volunteer.R
import no.dte2503.volunteer.data.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DetailScreen(title: String, tag: String, onBack: () -> Unit, content: @Composable (PaddingValues) -> Unit) {
    Scaffold(
        modifier = Modifier.fillMaxSize().testTag(tag),
        topBar = { TopAppBar(title = { Text(title) }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
        }) },
    ) { padding -> content(padding) }
}

@Composable
fun SyncReviewScreen(model: MainViewModel, onBack: () -> Unit) {
    val state by model.uiState.collectAsStateWithLifecycle()
    DetailScreen("Review saved changes", "sync_review_screen", onBack) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize().testTag("sync_review_list"), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            item {
                Text("The event service rejected these updates. The latest server version is shown in your shift; your attempted changes are kept below until you decide what to do.")
            }
            if (state.syncConflictCount == 0) item { InfoCard { Text("No changes need review.", modifier = Modifier.testTag("sync_review_empty")) } }
            state.taskSyncConflicts.forEach { (id, conflict) -> item(key = "task_$id") {
                val task = state.tasks.firstOrNull { it.id == id }
                val locked = conflict.status != TaskStatus.DONE && state.submissions.filter { it.taskId == id }.maxByOrNull { it.submittedAt }?.status in listOf(ReviewStatus.SUBMITTED, ReviewStatus.APPROVED)
                InfoCard {
                    Text(task?.title ?: "Task no longer assigned", style = MaterialTheme.typography.titleMedium)
                    Text("Your attempted change: ${conflict.status.displayLabel()}")
                    Text("Server version: ${task?.status?.displayLabel() ?: "No longer assigned"}")
                    Text(conflict.reason, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { model.resolveTaskSyncConflict(id, false) }, enabled = !state.refreshing, modifier = Modifier.testTag("keep_server_task_$id")) { Text("Keep server version") }
                    if (task != null && !locked) OutlinedButton(onClick = { model.resolveTaskSyncConflict(id, true) }, enabled = !state.refreshing, modifier = Modifier.testTag("retry_conflict_task_$id")) { Text("Retry my change") }
                    if (locked) Text("A submitted or approved result prevents reopening. Contact your coordinator if it needs changing.", style = MaterialTheme.typography.bodySmall)
                }
            } }
            state.readSyncConflicts.forEach { (id, reason) -> item(key = "read_$id") {
                val announcement = state.announcements.firstOrNull { it.id == id }
                InfoCard {
                    Text(announcement?.title ?: "Announcement no longer available", style = MaterialTheme.typography.titleMedium)
                    Text("Your attempted change: mark as read")
                    Text(reason, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { model.resolveReadSyncConflict(id, false) }, enabled = !state.refreshing, modifier = Modifier.testTag("keep_server_read_$id")) { Text("Keep server version") }
                    if (announcement != null) OutlinedButton(onClick = { model.resolveReadSyncConflict(id, true) }, enabled = !state.refreshing, modifier = Modifier.testTag("retry_conflict_read_$id")) { Text("Retry mark as read") }
                }
            } }
        }
    }
}

private fun TaskStatus.displayLabel() = name.lowercase().replace('_', ' ').replaceFirstChar(Char::uppercase)

@Composable
@OptIn(ExperimentalLayoutApi::class)
fun SettingsScreen(model: MainViewModel, onBack: () -> Unit) {
    val state by model.uiState.collectAsStateWithLifecycle()
    DetailScreen("Settings", "settings_screen", onBack) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize().testTag("settings_list"), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            item { InfoCard {
                Text("Appearance", style = MaterialTheme.typography.titleLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemeMode.entries.forEach { mode -> FilterChip(
                        selected = state.themeMode == mode, onClick = { model.setTheme(mode) },
                        label = { Text(mode.name.lowercase().replaceFirstChar(Char::uppercase)) },
                        modifier = Modifier.testTag("settings_theme_" + mode.name),
                    ) }
                }
                Text("Your choice is saved on this device.", style = MaterialTheme.typography.bodyMedium)
            } }
            item { InfoCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Outdoor map markers", style = MaterialTheme.typography.titleMedium)
                        Text("Larger symbols, bold outlines and a visible selection ring. Strong colors are used in both themes.", style = MaterialTheme.typography.bodyMedium)
                    }
                    Switch(checked = state.outdoorMarkers, onCheckedChange = model::setOutdoorMarkers, modifier = Modifier.testTag("outdoor_markers").semantics { contentDescription = "Outdoor map markers" })
                }
            } }
            item { InfoCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Arrival alerts", style = MaterialTheme.typography.titleMedium)
                        Text("Show an in-app alert when accurate location confirms entry into your watched 150 m zone. Only while the app is visible.", style = MaterialTheme.typography.bodyMedium)
                    }
                    Switch(checked = state.arrivalAlertsEnabled, onCheckedChange = model::setArrivalAlerts, modifier = Modifier.testTag("arrival_alerts").semantics { contentDescription = "Arrival alerts while the app is visible" })
                }
            } }
            item { InfoCard {
                Text("Language · English", style = MaterialTheme.typography.titleMedium)
                Text("The current release is available in English. Text follows your device's font size; screen labels and map lists provide alternatives to symbols.", style = MaterialTheme.typography.bodyMedium)
            } }
            item { InfoCard {
                Text("Location and saved data", style = MaterialTheme.typography.titleMedium)
                Text("GPS is used while this app is visible. Your position is not shared with other volunteers. Cached shift data, drafts and preferences remain on this device.", style = MaterialTheme.typography.bodyMedium)
                Text("Clearing app data or uninstalling removes local drafts and caches. Install updates over the existing app.", style = MaterialTheme.typography.bodySmall)
            } }
        }
    }
}

@Composable
fun AboutScreen(onBack: () -> Unit) {
    DetailScreen("About Arena Companion", "about_screen", onBack) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            item { ArcticHero {
                Icon(Icons.Rounded.Landscape, null, Modifier.size(42.dp))
                Text("ARENA COMPANION", style = MaterialTheme.typography.headlineMedium)
                Text("Narvik 2029 · Version " + BuildConfig.VERSION_NAME)
                Text("Volunteer coordination, from briefing to handover.", style = MaterialTheme.typography.bodyLarge)
            } }
            item { InfoCard {
                Text("Our purpose", style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
                Text("Help volunteers find their assignments and facilities, receive team updates, report issues and prepare a useful handover, even with unreliable connectivity.")
                Text("Programming for Mobile Devices 2 · P2 final project", style = MaterialTheme.typography.labelLarge)
            } }
            item { InfoCard {
                Text("Developed by", style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.team_credits), modifier = Modifier.testTag("team_credits"))
                Text("Built on our A2 and P1 work using Kotlin, Jetpack Compose, Material 3, repositories, ViewModels and StateFlow.")
            } }
            item { InfoCard {
                Text("Data and credits", style = MaterialTheme.typography.titleLarge)
                Text("Map data © OpenStreetMap contributors · osmdroid\nCurrent weather: Open-Meteo (CC BY 4.0)\nQR scanning: ZXing Embedded\nIcons: Material Icons")
                Text("Demo people, shifts and event facilities are fictional. This is a student application, not an official Narvik 2029 service.", style = MaterialTheme.typography.bodySmall)
            } }
            item { InfoCard {
                Text("What works offline", style = MaterialTheme.typography.titleMedium)
                Text("Saved tasks, facilities, announcements, drafts, GPS distances and handover preparation. New map tiles, fresh weather and remote messages/results need connectivity.")
                Text("Arrival reminders are foreground-only. Walking times and the direction line are straight-line aids, not pedestrian routing.", style = MaterialTheme.typography.bodySmall)
            } }
        }
    }
}

@Composable
fun HandoverScreen(model: MainViewModel, onBack: () -> Unit) {
    val state by model.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val preparedAt = remember { ZonedDateTime.now().format(DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm z")) }
    var note by rememberSaveable(state.isDemoMode, state.profile.id) { mutableStateOf(state.handoverNote) }
    // Repository-backed text survives leaving, rotation and an offline restart.
    val summary = handoverSummary(state.data, note, state.pendingCount, state.isDemoMode, preparedAt)
    DetailScreen("Shift handover", "handover_screen", onBack) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize().imePadding().testTag("handover_list"), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            item { InfoCard(highlighted = true) {
                Text("Leave the next team ready.", style = MaterialTheme.typography.headlineMedium)
                Text("Prepare a summary from your saved shift. Check it before sharing with your coordinator; sharing opens Android's chooser.")
            } }
            item { OutlinedTextField(
                value = note, onValueChange = { if (it.length <= 1200) { note = it; model.saveHandoverNote(it) } },
                label = { Text("Notes for the next shift") }, minLines = 3,
                supportingText = { Text(note.length.toString() + "/1200 · Saved on this device") },
                modifier = Modifier.fillMaxWidth().testTag("handover_note"),
            ) }
            item { InfoCard { Text(summary, modifier = Modifier.testTag("handover_summary"), style = MaterialTheme.typography.bodyMedium) } }
            item { Button(onClick = {
                val intent = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_SUBJECT, "Arena Companion shift handover"); putExtra(Intent.EXTRA_TEXT, summary) }
                context.startActivity(Intent.createChooser(intent, "Share checked handover"))
            }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("share_handover")) { Icon(Icons.Rounded.Share, null); Text(" Share handover") } }
        }
    }
}
