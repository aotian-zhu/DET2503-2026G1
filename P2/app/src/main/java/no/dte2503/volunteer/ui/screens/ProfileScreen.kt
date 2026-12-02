package no.dte2503.volunteer.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import no.dte2503.volunteer.MainViewModel
import no.dte2503.volunteer.data.ThemeMode
import no.dte2503.volunteer.BuildConfig
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
@OptIn(ExperimentalLayoutApi::class)
fun ProfileScreen(model: MainViewModel, onLogout: () -> Unit, onDeviceChecks: () -> Unit, onSettings: () -> Unit = {}, onAbout: () -> Unit = {}, onHandover: () -> Unit = {}, onSyncReview: () -> Unit = {}) {
    val state by model.uiState.collectAsStateWithLifecycle()
    LazyColumn(contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(18.dp), modifier = Modifier.fillMaxSize().testTag("profile_screen")) {
        item {
            InfoCard(highlighted = true) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(64.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
                        Text(state.signedInName.take(1).uppercase(), color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.headlineMedium)
                    }
                    Column(Modifier.padding(start = 16.dp).weight(1f)) {
                        Text(state.signedInName, style = MaterialTheme.typography.titleLarge)
                        Text(if (state.isDemoMode) "Narvik 2029 · Demo volunteer" else "Narvik 2029 · Volunteer", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        item { InfoCard(onClick = onSettings, modifier = Modifier.testTag("open_settings")) {
            Text("Settings", style = MaterialTheme.typography.titleMedium)
            Text("Appearance, outdoor map markers and arrival alerts →", style = MaterialTheme.typography.bodyMedium)
        } }
        item { InfoCard(onClick = onHandover, modifier = Modifier.testTag("open_handover")) {
            Text("Shift handover", style = MaterialTheme.typography.titleMedium)
            Text("Prepare and share a summary from your saved assignments →", style = MaterialTheme.typography.bodyMedium)
        } }
        item { InfoCard(onClick = onAbout, modifier = Modifier.testTag("open_about")) {
            Text("About Arena Companion", style = MaterialTheme.typography.titleMedium)
            Text("Our purpose, development team and data credits →", style = MaterialTheme.typography.bodyMedium)
        } }
        item { SectionTitle("Volunteer details") }
        item {
            InfoCard {
                Text(state.signedInEmail, style = MaterialTheme.typography.bodyMedium)
                if (state.profile.phone.isNotBlank()) Text(state.profile.phone)
                Text("Volunteer ID · ${state.profile.id}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text(state.shift.title, style = MaterialTheme.typography.titleMedium)
                Text("${state.shift.startTime} – ${state.shift.endTime} · ${state.locations.firstOrNull { it.id == state.shift.meetingPointId }?.name ?: "Meeting point unassigned"}", style = MaterialTheme.typography.bodyMedium)
            }
        }
        item { SectionTitle("Your team roles") }
        if (model.assignedFunctions().isEmpty()) item { InfoCard { Text("Your coordinator has not assigned a team role yet.") } }
        model.assignedFunctions().forEach { function -> item(key = function.id) {
            InfoCard {
                Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Rounded.Badge, null, tint = MaterialTheme.colorScheme.primary); Text(function.name, Modifier.padding(start = 10.dp), style = MaterialTheme.typography.titleMedium) }
                Text(function.description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } }
        item {
            InfoCard {
                Text("Work access", style = MaterialTheme.typography.titleMedium)
                model.effectivePermissions().forEach { permission -> Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Rounded.CheckCircleOutline, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.secondary); Text(permission.label, Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium) } }
            }
        }
        item {
            InfoCard {
                Text("Saved data and connection", style = MaterialTheme.typography.titleMedium)
                Text(when {
                    state.isDemoMode -> "Demo changes are saved on this phone. They are not sent to the event service."
                    state.refreshing -> "Synchronizing saved updates…"
                    state.syncConflictCount > 0 -> "${state.syncConflictCount} saved changes need review. Other updates can still sync."
                    state.pendingCount > 0 -> "${state.pendingCount} saved task or read updates waiting to sync."
                    state.syncError != null -> state.syncError.orEmpty()
                    else -> "All task and read updates are synchronized."
                }, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("sync_status"))
                if (!state.isDemoMode) state.lastSyncedAtMillis?.let { time ->
                    Text("Last successful account refresh · ${Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd MMM HH:mm"))}", style = MaterialTheme.typography.bodySmall)
                }
                Text(if (state.isOnline) "Internet available" else "Offline · Your saved shift remains available", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
                if (!state.isDemoMode) TextButton(onClick = model::refresh, enabled = state.isOnline && !state.refreshing, modifier = Modifier.testTag("retry_sync")) { Text("Refresh and retry sync") }
                if (state.syncConflictCount > 0) TextButton(onClick = onSyncReview, modifier = Modifier.testTag("review_sync_profile")) { Text("Review saved changes") }
            }
        }
        item {
            InfoCard(onClick = onDeviceChecks, modifier = Modifier.testTag("open_device_checks")) {
                Text("Check this device", style = MaterialTheme.typography.titleMedium)
                Text("Record your expected and observed test results, then export the report.", style = MaterialTheme.typography.bodyMedium)
                val current = state.deviceChecks.values.filter { it.appVersion == BuildConfig.VERSION_NAME }
                Text("${current.size} of 8 scenarios recorded for ${BuildConfig.VERSION_NAME} →", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
        }
        item {
            InfoCard {
                Text("Make yourself at home", style = MaterialTheme.typography.titleMedium)
                Text("Choose your appearance", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemeMode.entries.forEach { mode -> FilterChip(selected = state.themeMode == mode, onClick = { model.setTheme(mode) }, label = { Text(mode.name.lowercase().replaceFirstChar(Char::uppercase)) }, modifier = Modifier.testTag("theme_${mode.name}")) }
                }
            }
        }
        item {
            InfoCard {
                Text("Available offline", style = MaterialTheme.typography.titleMedium)
                Text("Your shift, tasks, locations and team updates stay saved on this device.", style = MaterialTheme.typography.bodyMedium)
                if (state.isDemoMode) Text("${state.checkInCount} demo check-ins · ${state.incidentCount} demo reports\nDemo messages and reports stay on this device.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else Text("${state.pendingCount} task or read updates waiting to sync. Team messages and reports require a connection.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item { OutlinedButton(onClick = onLogout, modifier = Modifier.fillMaxWidth().testTag("sign_out")) { Text(if (state.isDemoMode) "Leave demo" else "Sign out") } }
        item { Text("Arena Companion ${BuildConfig.VERSION_NAME}\nProgramming for Mobile Devices 2 · P2", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("app_version")) }
    }
}
