package no.dte2503.volunteer.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import no.dte2503.volunteer.AppUiState
import no.dte2503.volunteer.MainViewModel
import no.dte2503.volunteer.data.*

@Composable
fun TasksScreen(model: MainViewModel, onContactCoordinator: (String) -> Unit, onViewOnMap: (String) -> Unit) {
    val state by model.uiState.collectAsStateWithLifecycle()
    var filter by rememberSaveable { mutableStateOf("All") }
    var nearby by rememberSaveable { mutableStateOf(false) }
    val filtered = state.tasks.filter { when (filter) { "Open" -> it.status != TaskStatus.DONE; "Done" -> it.status == TaskStatus.DONE; else -> true } }
    val items = if (nearby && state.currentPosition != null) tasksByDistance(filtered, state.currentPosition) else filtered.map { TaskWithDistance(it, state.currentPosition?.let { position -> distanceMetres(position, it.place.position) }) }
    LazyColumn(contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.fillMaxSize().testTag("tasks_screen")) {
        item {
            Text("Your assigned tasks", style = MaterialTheme.typography.headlineMedium)
            Text("${state.tasks.count { it.status != TaskStatus.DONE }} remaining · ${state.shift.startTime} – ${state.shift.endTime}", Modifier.padding(top = 6.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("All", "Open", "Done").forEach { label -> FilterChip(selected = filter == label, onClick = { filter = label }, label = { Text(label) }, modifier = Modifier.testTag("filter_$label")) }
                if (state.currentPosition != null) FilterChip(selected = nearby, onClick = { nearby = !nearby }, label = { Text("Nearest") })
            }
        }
        state.resultsError?.let { message -> item { InfoCard { Text(message, color = MaterialTheme.colorScheme.error); TextButton(onClick = model::refresh) { Text("Refresh result history") } } } }
        if (items.isEmpty()) item { InfoCard { Text("Nothing here for now.", style = MaterialTheme.typography.titleMedium); Text("Try another filter or check back after your next update.") } }
        items(items, key = { it.task.id }) { item ->
            val task = item.task
            InfoCard(modifier = Modifier.testTag("task_${task.id}")) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(task.dueTime, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                    StatusPill(task.status)
                }
                Text(task.title, style = MaterialTheme.typography.titleLarge)
                Row(verticalAlignment = Alignment.Top) {
                    Icon(Icons.Rounded.Place, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.secondary)
                    Column(Modifier.padding(start = 8.dp)) {
                        Text(state.locations.firstOrNull { it.id == task.locationId }?.name ?: task.place.area, fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyMedium)
                        Text(listOfNotNull(task.place.area, task.place.floor).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                item.distanceMetres?.let { Text("${formatDistance(it)} away · straight-line", color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.labelMedium) }
                item.distanceMetres?.let { Text(walkingEstimate(it, state.accuracyMetres), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (task.id in state.pendingTaskIds) Text("Saved on this phone · Waiting to sync", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary, modifier = Modifier.testTag("pending_${task.id}"))
                Text(task.details, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (task.status != TaskStatus.DONE) Button(onClick = { model.advanceTask(task.id) }, enabled = task.id !in state.busyTasks, modifier = Modifier.weight(1f).testTag("advance_${task.id}")) {
                        Text(if (task.id in state.busyTasks) "Saving…" else if (task.status == TaskStatus.TODO) "Start task" else "Complete task")
                    }
                    else OutlinedButton(onClick = { model.reopenTask(task.id) }, enabled = task.id !in state.busyTasks && state.submissions.filter { it.taskId == task.id }.maxByOrNull { it.submittedAt }?.status !in listOf(ReviewStatus.SUBMITTED, ReviewStatus.APPROVED), modifier = Modifier.weight(1f).testTag("reopen_${task.id}")) {
                        Icon(Icons.Rounded.Undo, null, Modifier.size(18.dp))
                        Text(if (task.id in state.busyTasks) "Saving…" else " Reopen task")
                    }
                    OutlinedButton(onClick = { onViewOnMap(task.id) }, modifier = Modifier.weight(1f).testTag("map_${task.id}")) { Icon(Icons.Rounded.Map, null, Modifier.size(18.dp)); Text(" View map") }
                }
                TaskResultPanel(model, task, state)
                TextButton(onClick = { onContactCoordinator(task.id) }, contentPadding = PaddingValues(0.dp), modifier = Modifier.testTag("contact_${task.id}")) { Icon(Icons.Rounded.ChatBubbleOutline, null, Modifier.size(18.dp)); Text(" Contact coordinator", style = MaterialTheme.typography.labelLarge) }
            }
        }
    }
}

@Composable
private fun TaskResultPanel(model: MainViewModel, task: VolunteerTask, state: AppUiState) {
    val history = state.submissions.filter { it.taskId == task.id }.sortedByDescending { it.submittedAt }
    val latest = history.firstOrNull()
    var preview by remember(task.id, state.signedInEmail, state.isDemoMode) { mutableStateOf<android.graphics.Bitmap?>(null) }
    if (preview != null) AlertDialog(onDismissRequest = { preview = null }, confirmButton = { TextButton(onClick = { preview = null }) { Text("Close") } }, text = { Image(checkNotNull(preview).asImageBitmap(), "Your task result photo", Modifier.fillMaxWidth().heightIn(max = 500.dp)) })
    val draft = state.resultDrafts[task.id]
    var expanded by rememberSaveable(task.id, state.signedInEmail) { mutableStateOf(false) }
    var text by remember(task.id, state.signedInEmail, draft?.id) { mutableStateOf(draft?.description.orEmpty()) }
    val canSubmit = task.status == TaskStatus.DONE && (latest == null || latest.status == ReviewStatus.CHANGES_REQUESTED || (!state.isDemoMode && draft != null && history.any { it.id == draft.id }))
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { model.attachResultPhoto(task.id, text, it) }
    }
    HorizontalDivider()
    TextButton(onClick = { expanded = !expanded }, modifier = Modifier.testTag("results_${task.id}")) { Text("Task results · ${history.size}") }
    if (expanded) {
        Text("Results are separate from task completion and incident reports.", style = MaterialTheme.typography.bodySmall)
        if (state.isDemoMode) Text("DEMO · Local submissions only. No real review.", color = MaterialTheme.colorScheme.secondary)
        history.forEach { result ->
            Text("${if (state.isDemoMode) "DEMO · " else ""}${if (result.status == ReviewStatus.SUBMITTED) "Pending review" else result.status.name.replace('_', ' ')} · ${result.submittedAt}", style = MaterialTheme.typography.labelMedium)
            Text(result.description)
            if (result.photoPath != null) TextButton(onClick = { model.loadResultPhoto(result.id) { preview = it } }) { Text("View private photo") }
            result.feedback?.let { Text("Feedback: $it") }
            result.reviewedAt?.let { Text("Reviewed: $it") }
        }
        if (canSubmit) {
            OutlinedTextField(text, { value -> if (value.length <= 2000) { text = value; model.saveResultDraft(task.id, value, draft?.photoUri) } }, enabled = !state.isSubmittingWorkflow, label = { Text("Result description") }, supportingText = { Text("${text.length}/2000 · At least 3 characters · Draft saved locally") }, minLines = 3, modifier = Modifier.fillMaxWidth().testTag("result_description_${task.id}"))
            OutlinedButton(onClick = { picker.launch(arrayOf("image/jpeg", "image/png", "image/webp")) }, enabled = !state.isSubmittingWorkflow) { Text(if (draft?.photoUri == null) "Attach one photo (up to 5 MB)" else "Replace attached photo") }
            if (draft?.photoUri != null) TextButton(onClick = { model.saveResultDraft(task.id, text, null) }, enabled = !state.isSubmittingWorkflow) { Text("Remove attached photo") }
            if (!state.isDemoMode && !state.isOnline) Text("Offline draft kept. Connect before submitting.")
            Button(onClick = { model.submitTaskResult(task.id) }, enabled = !state.isSubmittingWorkflow && text.trim().length in 3..2000 && draft?.description == text && (state.isDemoMode || state.isOnline), modifier = Modifier.testTag("submit_result_${task.id}")) { Text(if (state.isSubmittingWorkflow) "Submitting…" else if (state.isDemoMode) "Submit demo result" else "Submit task result") }
        } else Text(if (task.status != TaskStatus.DONE) "Complete the task before submitting results." else "Submission locked while pending review or approved. Review is read-only.", style = MaterialTheme.typography.bodySmall)
    }
}
