package no.dte2503.volunteer.data

import java.time.Instant
import java.time.LocalTime
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class ResultsNotDeployedException : IllegalStateException("Task results are not enabled for this event yet. Your draft is saved. Ask your coordinator for help.")
class IncidentsNotDeployedException : IllegalStateException("Incident reporting is not enabled for this event yet. Your draft is saved. Ask your coordinator to enable it, then retry.")

data class RefreshStatus(val refreshing: Boolean = false, val syncError: String? = null, val weatherError: String? = null, val resultsError: String? = null)

class ArenaRepository(
    private val store: LocalStore,
    val online: StateFlow<Boolean>,
    private val weatherSource: WeatherSource,
    private val remote: VolunteerRepository? = null,
    private val photos: PhotoStore? = null,
) {
    val local = store.state
    val hasBackend get() = remote != null
    private val refreshMutex = Mutex()
    private val operationMutex = Mutex()
    private val mutableRefresh = MutableStateFlow(RefreshStatus())
    val refreshStatus = mutableRefresh.asStateFlow()
    suspend fun initialize() {
        store.initialize()
        // Add new demo facilities without resetting saved tasks, drafts or real accounts.
        if (MockRepository.locations.any { fresh -> local.value.demoData.locations.none { it.id == fresh.id } }) {
            store.update { saved -> saved.copy(demoData = saved.demoData.copy(
                locations = (saved.demoData.locations + MockRepository.locations).distinctBy { it.id }
            )) }
        }
    }
    suspend fun startDemo() {
        store.update { it.copy(sessionMode = SessionMode.DEMO, activeUserId = null) }
        mutableRefresh.value = mutableRefresh.value.copy(syncError = null)
    }
    suspend fun setTheme(mode: ThemeMode) = store.update { it.copy(themeMode = mode) }
    suspend fun setOutdoorMarkers(enabled: Boolean) = store.update { it.copy(outdoorMarkers = enabled) }
    suspend fun setArrivalAlerts(enabled: Boolean) = store.update { it.copy(arrivalAlertsEnabled = enabled) }
    suspend fun saveHandoverNote(note: String) {
        val mode = local.value.sessionMode
        val owner = local.value.activeUserId
        check(mode != SessionMode.NONE) { "Open your volunteer session first." }
        require(note.length <= 1200) { "Keep handover notes within 1,200 characters." }
        store.update { saved ->
            check(saved.sessionMode == mode && saved.activeUserId == owner) { "The account changed. Reopen the handover before editing." }
            if (mode == SessionMode.REMOTE) {
                val id = requireNotNull(owner)
                val account = requireNotNull(saved.accounts[id])
                saved.copy(accounts = saved.accounts + (id to account.copy(handoverNote = note)))
            } else saved.copy(demoHandoverNote = note)
        }
    }

    suspend fun signIn(email: String, password: String) = operationMutex.withLock {
        require(online.value) { "Connect to the internet for your first sign-in. The demo works offline." }
        require(email.contains('@') && password.isNotBlank()) { "Enter your volunteer email and password." }
        val backend = requireNotNull(remote) { "The event account service has not been configured." }
        backend.signIn(email.trim(), password)
        val fresh = backend.loadVolunteerData()
        store.update { saved ->
            val previous = saved.accounts[fresh.profile.id]
            val account = previous?.copy(data = mergePending(fresh, previous), lastSyncedAtMillis = System.currentTimeMillis()) ?: CachedAccount(fresh, lastSyncedAtMillis = System.currentTimeMillis())
            saved.copy(sessionMode = SessionMode.REMOTE, activeUserId = fresh.profile.id, accounts = saved.accounts + (fresh.profile.id to account))
        }
        mutableRefresh.value = mutableRefresh.value.copy(syncError = null)
        loadResultsLocked()
    }

    suspend fun signOut() = operationMutex.withLock {
        val remoteMode = local.value.sessionMode == SessionMode.REMOTE
        store.update { it.copy(sessionMode = SessionMode.NONE, activeUserId = null) }
        // A2 auth tokens are cleared if possible; cached outboxes remain account-isolated.
        if (remoteMode && remote != null) try { remote.signOut() } catch (error: Exception) { if (error is CancellationException) throw error }
    }

    suspend fun advanceTask(taskId: String) = changeTaskStatus(taskId) { status ->
        when (status) { TaskStatus.TODO -> TaskStatus.IN_PROGRESS; TaskStatus.IN_PROGRESS -> TaskStatus.DONE; TaskStatus.DONE -> TaskStatus.DONE }
    }

    suspend fun reopenTask(taskId: String) = changeTaskStatus(taskId) { status ->
        if (status == TaskStatus.DONE) TaskStatus.IN_PROGRESS else status
    }

    private suspend fun changeTaskStatus(taskId: String, change: (TaskStatus) -> TaskStatus) = operationMutex.withLock {
        store.update { saved ->
            check(saved.sessionMode != SessionMode.NONE) { "Open a volunteer session first." }
            val task = requireNotNull(saved.activeData?.tasks?.firstOrNull { it.id == taskId }) { "This task is no longer assigned to you." }
            val status = change(task.status)
            if (status == task.status) return@update saved
            check(status == TaskStatus.DONE || saved.submissions.filter { it.taskId == taskId }.maxByOrNull { it.submittedAt }?.status !in listOf(ReviewStatus.SUBMITTED, ReviewStatus.APPROVED)) { "A submitted or approved result prevents reopening this task." }
            val event = TaskUpdate(UUID.randomUUID().toString(), task.id, task.title, task.status, status, System.currentTimeMillis())
            updateActive(saved) { data ->
                data.copy(tasks = data.tasks.map { if (it.id == taskId) it.copy(status = status) else it })
            }.let { updated ->
                if (saved.sessionMode != SessionMode.REMOTE) updated.copy(demoTaskUpdates = (listOf(event) + saved.demoTaskUpdates).take(40)) else {
                    val id = requireNotNull(saved.activeUserId)
                    val account = requireNotNull(updated.accounts[id])
                    updated.copy(accounts = updated.accounts + (id to account.copy(pendingTaskStatuses = account.pendingTaskStatuses + (taskId to status), taskSyncConflicts = account.taskSyncConflicts - taskId, taskUpdates = (listOf(event) + account.taskUpdates).take(40))))
                }
            }
        }
    }

    suspend fun watchArrival(locationId: String?) = store.update { saved ->
        check(saved.sessionMode != SessionMode.NONE) { "Open a volunteer session first." }
        require(locationId == null || saved.activeData?.locations?.any { it.id == locationId } == true) { "Choose a location from your saved shift." }
        if (saved.sessionMode == SessionMode.REMOTE) {
            val id = requireNotNull(saved.activeUserId)
            val account = requireNotNull(saved.accounts[id])
            saved.copy(accounts = saved.accounts + (id to account.copy(arrivalLocationId = locationId)))
        } else saved.copy(demoArrivalLocationId = locationId)
    }

    suspend fun saveDeviceCheck(id: String, observed: String, passed: Boolean, version: String) = store.update { saved ->
        check(saved.sessionMode != SessionMode.NONE) { "Open a volunteer session first." }
        require(deviceTestScenarios.any { it.id == id }) { "Choose a valid test scenario." }
        require(observed.trim().length in 3..2000) { "Write the result you observed using 3–2000 characters." }
        val result = DeviceTestObservation(id, observed.trim(), passed, version, System.currentTimeMillis())
        saved.copy(deviceChecks = saved.deviceChecks + (id to result))
    }

    suspend fun markAnnouncementRead(id: String) = operationMutex.withLock { store.update { saved ->
        val updated = updateActive(saved) { data -> data.copy(announcements = data.announcements.map { if (it.id == id) it.copy(isRead = true) else it }) }
        if (saved.sessionMode != SessionMode.REMOTE) updated else {
            val user = requireNotNull(saved.activeUserId)
            val account = requireNotNull(updated.accounts[user])
            updated.copy(accounts = updated.accounts + (user to account.copy(pendingReadIds = account.pendingReadIds + id, readSyncConflicts = account.readSyncConflicts - id)))
        }
    } }

    suspend fun resolveTaskSyncConflict(taskId: String, retry: Boolean) = operationMutex.withLock {
        store.update { saved ->
            check(saved.sessionMode == SessionMode.REMOTE) { "Open your volunteer account first." }
            val user = requireNotNull(saved.activeUserId)
            val account = requireNotNull(saved.accounts[user])
            val conflict = account.taskSyncConflicts[taskId] ?: return@update saved
            var next = account.copy(taskSyncConflicts = account.taskSyncConflicts - taskId)
            if (retry) {
                require(account.data.tasks.any { it.id == taskId }) { "This task is no longer assigned to you. Keep the server version." }
                check(conflict.status == TaskStatus.DONE || account.submissions.filter { it.taskId == taskId }.maxByOrNull { it.submittedAt }?.status !in listOf(ReviewStatus.SUBMITTED, ReviewStatus.APPROVED)) { "A submitted or approved result prevents reopening this task." }
                next = next.copy(
                    data = next.data.copy(tasks = next.data.tasks.map { if (it.id == taskId) it.copy(status = conflict.status) else it }),
                    pendingTaskStatuses = next.pendingTaskStatuses + (taskId to conflict.status),
                )
            }
            saved.copy(accounts = saved.accounts + (user to next))
        }
        mutableRefresh.value = mutableRefresh.value.copy(syncError = null)
    }

    suspend fun resolveReadSyncConflict(id: String, retry: Boolean) = operationMutex.withLock {
        store.update { saved ->
            check(saved.sessionMode == SessionMode.REMOTE) { "Open your volunteer account first." }
            val user = requireNotNull(saved.activeUserId)
            val account = requireNotNull(saved.accounts[user])
            if (id !in account.readSyncConflicts) return@update saved
            var next = account.copy(readSyncConflicts = account.readSyncConflicts - id)
            if (retry) {
                require(account.data.announcements.any { it.id == id }) { "This announcement is no longer available. Keep the server version." }
                next = next.copy(
                    data = next.data.copy(announcements = next.data.announcements.map { if (it.id == id) it.copy(isRead = true) else it }),
                    pendingReadIds = next.pendingReadIds + id,
                )
            }
            saved.copy(accounts = saved.accounts + (user to next))
        }
        mutableRefresh.value = mutableRefresh.value.copy(syncError = null)
    }

    suspend fun readConversation(taskId: String) = store.update { saved -> updateActive(saved) { data ->
        data.copy(conversations = data.conversations.map { if (it.taskId == taskId) it.copy(unreadCount = 0) else it })
    } }

    suspend fun saveDraft(draft: IncidentDraft) {
        val owner = local.value
        check(owner.sessionMode != SessionMode.NONE) { "Open a volunteer session first." }
        store.update { saved ->
            check(saved.sessionMode == owner.sessionMode && saved.activeUserId == owner.activeUserId) { "The account changed. Reopen your report." }
            val previous = saved.incidentDraft
            val next = draft.copy(id = previous.id.takeIf { previous.copy(id = null) == draft.copy(id = null) })
            updateIncidentDraft(saved, next)
        }
    }

    private fun updateIncidentDraft(saved: LocalState, draft: IncidentDraft): LocalState {
        if (saved.sessionMode != SessionMode.REMOTE) return saved.copy(demoIncidentDraft = draft)
        val id = requireNotNull(saved.activeUserId)
        val account = requireNotNull(saved.accounts[id])
        return saved.copy(accounts = saved.accounts + (id to account.copy(incidentDraft = draft)))
    }

    suspend fun saveMessageDraft(taskId: String, body: String) {
        require(body.length <= 2000) { "Messages must contain no more than 2,000 characters." }
        // Capture the owner before waiting for disk IO, so a logout cannot move a draft to another account.
        val owner = local.value
        check(owner.sessionMode != SessionMode.NONE) { "Open a volunteer session first." }
        require(owner.activeData?.tasks?.any { it.id == taskId } == true) { "This task is no longer assigned to you." }
        store.update { saved ->
            updateMessageDrafts(saved, owner.sessionMode, owner.activeUserId) { drafts ->
                if (body.isEmpty()) drafts - taskId else drafts + (taskId to body)
            }
        }
    }

    suspend fun sendMessage(taskId: String, body: String) = operationMutex.withLock {
        val text = body.trim()
        require(text.length in 1..2000) { "Messages must contain 1–2000 characters." }
        val data = requireNotNull(local.value.activeData)
        require(data.tasks.any { it.id == taskId }) { "This task is no longer assigned to you." }
        val updated = if (local.value.sessionMode == SessionMode.REMOTE) {
            requireOnlineAction()
            requireNotNull(remote).sendMessage(taskId, text)
        } else {
            val message = ChatMessage(UUID.randomUUID().toString(), data.profile.displayName, text, LocalTime.now().toString().take(5), true)
            data.conversations.firstOrNull { it.taskId == taskId }?.let { it.copy(messages = it.messages + message, unreadCount = 0) }
                ?: TaskConversation("conversation_$taskId", taskId, "Shift coordinator", listOf(message), 0)
        }
        store.update { saved ->
            val withMessage = updateActive(saved) { current -> current.copy(conversations = current.conversations.filterNot { it.taskId == taskId } + updated) }
            updateMessageDrafts(withMessage) { drafts ->
                // Preserve anything the volunteer typed while the request was running.
                if (drafts[taskId] == body) drafts - taskId else drafts
            }
        }
    }

    suspend fun checkIn(payload: String): CheckInResult = operationMutex.withLock {
        val saved = local.value
        check(saved.sessionMode != SessionMode.NONE) { "Open a volunteer session first." }
        val code = payload.trim()
        validateCheckIn(code, if (saved.sessionMode == SessionMode.REMOTE) null else requireNotNull(saved.activeData).shift.id)
        if (saved.sessionMode == SessionMode.REMOTE) {
            requireOnlineAction()
            return@withLock requireNotNull(remote).checkIn(code)
        }
        require(code == MockRepository.demoQr) { "Use the checkpoint code for this demo shift." }
        saved.demoCheckIns[code]?.let { return@withLock it.copy(duplicate = true) }
        val result = CheckInResult(UUID.randomUUID().toString(), Instant.now().toString(), false)
        store.update { it.copy(demoCheckIns = it.demoCheckIns + (code to result)) }
        result
    }

    suspend fun submitIncident(draft: IncidentDraft, bytes: ByteArray?, mime: String?): IncidentReceipt = operationMutex.withLock {
        require(draft.description.trim().length in 3..2000) { "Describe the issue using 3–2000 characters." }
        val data = requireNotNull(local.value.activeData)
        require(draft.locationId == null || data.locations.any { it.id == draft.locationId }) { "Choose a valid location." }
        require(draft.taskId == null || data.tasks.any { it.id == draft.taskId }) { "Choose an assigned task." }
        if (bytes != null) {
            require(bytes.size in 1..5_242_880) { "Choose a photo smaller than 5 MB." }
            require(mime in listOf("image/jpeg", "image/png", "image/webp")) { "Choose a JPEG, PNG or WebP photo." }
        }
        val owner = local.value
        check(owner.sessionMode != SessionMode.NONE) { "Open a volunteer session first." }
        val stored = owner.incidentDraft
        check(stored.copy(id = null) == draft.copy(id = null)) { "Your report changed. Review the saved draft before submitting." }
        require((draft.photoUri == null) == (bytes == null)) { "Choose the attached photo again or remove it." }
        val submitted = stored.copy(id = stored.id ?: UUID.randomUUID().toString())
        store.update { saved ->
            check(saved.sessionMode == owner.sessionMode && saved.activeUserId == owner.activeUserId && saved.incidentDraft == stored) { "Your report changed. Review the saved draft before submitting." }
            updateIncidentDraft(saved, submitted)
        }
        val receipt = if (owner.sessionMode == SessionMode.REMOTE) {
            requireOnlineAction()
            val backend = requireNotNull(remote)
            check(backend.restoreSession() && backend.signedInUserId == owner.activeUserId) { "Sign in again to submit this report." }
            backend.submitIncident(submitted.copy(description = submitted.description.trim()), bytes, mime)
        } else {
            val id = requireNotNull(submitted.id)
            // A receipt may already be saved if the final draft-clear write failed.
            owner.demoIncidents.firstOrNull { it.receipt.id == id }?.receipt ?: run {
                val path = bytes?.let { requireNotNull(photos).save(id, it, requireNotNull(mime)) }
                val result = IncidentReceipt(id, Instant.now().toString(), path)
                try { store.update { it.copy(demoIncidents = it.demoIncidents + SavedIncident(submitted, result)) } }
                catch (error: Exception) {
                    if (error is CancellationException) throw error
                    path?.let { photos?.delete(it) }
                    throw error
                }
                result
            }
        }
        store.update { saved ->
            check(saved.sessionMode == owner.sessionMode && saved.activeUserId == owner.activeUserId) { "The account changed. Reopen your report." }
            if (saved.incidentDraft == submitted) updateIncidentDraft(saved, IncidentDraft()) else saved
        }
        receipt
    }

    suspend fun saveResultDraft(taskId: String, description: String, photoUri: String?) {
        val owner = local.value
        operationMutex.withLock {
            check(local.value.sessionMode == owner.sessionMode && local.value.activeUserId == owner.activeUserId) { "The account changed. Open your task again." }
            require(description.length <= 2000) { "Use no more than 2000 characters." }
            check(owner.sessionMode != SessionMode.NONE) { "Open a volunteer session first." }
            require(owner.activeData?.tasks?.any { it.id == taskId } == true) { "This task is no longer assigned to you." }
            val draft = (local.value.resultDrafts[taskId] ?: TaskResultDraft(UUID.randomUUID().toString())).copy(description = description, photoUri = photoUri)
            store.update { updateResults(it, it.resultDrafts + (taskId to draft), it.submissions) }
        }
    }

    suspend fun submitTaskResult(taskId: String, bytes: ByteArray?, mime: String?) = operationMutex.withLock {
        val saved = local.value
        check(saved.sessionMode != SessionMode.NONE) { "Open a volunteer session first." }
        val draft = requireNotNull(saved.resultDrafts[taskId]) { "Save a result description first." }
        require(draft.description.trim().length in 3..2000) { "Describe your result using 3–2000 characters." }
        require(saved.activeData?.tasks?.any { it.id == taskId && it.status == TaskStatus.DONE } == true) { "Complete this assigned task first." }
        require((draft.photoUri == null) == (bytes == null)) { "Choose the attached photo again or remove it." }
        if (bytes != null) {
            require(bytes.size in 1..5_242_880 && mime in listOf("image/jpeg", "image/png", "image/webp")) { "Choose one JPEG, PNG or WebP photo up to 5 MB." }
        }
        val remoteMode = saved.sessionMode == SessionMode.REMOTE
        val result: TaskSubmission
        if (remoteMode) {
            check(online.value) { "Connect to submit. Your task result draft stays saved." }
            val backend = requireNotNull(remote)
            check(backend.restoreSession() && backend.signedInUserId == saved.activeUserId) { "Sign in again to submit this result." }
            val pending = saved.activeAccount?.pendingTaskStatuses?.get(taskId)
            if (pending != null) {
                backend.updateTaskStatus(taskId, pending)
                store.update { current ->
                    val id = requireNotNull(current.activeUserId)
                    val account = requireNotNull(current.accounts[id])
                    current.copy(accounts = current.accounts + (id to account.copy(pendingTaskStatuses = account.pendingTaskStatuses - taskId)))
                }
            }
            // 服务端先按 UUID 处理不确定重试，再校验最新审核状态。
            result = backend.submitTaskResult(taskId, draft, bytes, mime)
        } else {
            val latest = saved.submissions.filter { it.taskId == taskId }.maxByOrNull { it.submittedAt }
            check(latest == null || latest.status == ReviewStatus.CHANGES_REQUESTED) { "This result is already submitted or approved." }
            val path = bytes?.let { requireNotNull(photos).save(draft.id, it, requireNotNull(mime)) }
            result = TaskSubmission(draft.id, taskId, draft.description.trim(), path, Instant.now().toString())
        }
        store.update { current -> updateResults(current, current.resultDrafts - taskId, current.submissions.filterNot { it.id == result.id } + result) }
        if (remoteMode) loadResultsLocked()
    }

    suspend fun loadResultPhoto(submissionId: String): ByteArray = operationMutex.withLock {
        val saved = local.value
        val result = requireNotNull(saved.submissions.firstOrNull { it.id == submissionId }) { "This result is not in your saved history." }
        val path = requireNotNull(result.photoPath)
        if (saved.sessionMode == SessionMode.REMOTE) {
            check(online.value) { "Connect to view your private photo." }
            val backend = requireNotNull(remote)
            check(backend.restoreSession() && backend.signedInUserId == saved.activeUserId) { "Sign in again to view this photo." }
            backend.loadResultPhoto(path)
        } else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { java.io.File(path).readBytes() }
    }

    private fun updateResults(saved: LocalState, drafts: Map<String, TaskResultDraft>, results: List<TaskSubmission>): LocalState {
        if (saved.sessionMode == SessionMode.DEMO) return saved.copy(demoResultDrafts = drafts, demoSubmissions = results)
        val id = requireNotNull(saved.activeUserId)
        val account = requireNotNull(saved.accounts[id])
        return saved.copy(accounts = saved.accounts + (id to account.copy(resultDrafts = drafts, submissions = results)))
    }

    private suspend fun loadResultsLocked() {
        try {
            val results = requireNotNull(remote).loadTaskSubmissions()
            store.update { updateResults(it, it.resultDrafts, results) }
            mutableRefresh.value = mutableRefresh.value.copy(resultsError = null)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            val code = (error as? io.github.jan.supabase.postgrest.exception.PostgrestRestException)?.code
            mutableRefresh.value = mutableRefresh.value.copy(resultsError = if (code in listOf("42P01", "PGRST205", "PGRST202") || error is ResultsNotDeployedException) "Task results unavailable. Deploy supabase/migrations/task_results.sql, then refresh." else "Task result history could not refresh. Saved history and drafts are kept; refresh to retry.")
        }
    }

    // Foreground sync replays idempotent task/read writes before fetching a new snapshot.
    // Serializing account changes and writes prevents an account switch during replay.
    suspend fun refresh(forceWeather: Boolean = false) {
        if (!online.value || !refreshMutex.tryLock()) return
        mutableRefresh.value = mutableRefresh.value.copy(refreshing = true)
        try {
            val syncErrors = mutableListOf<String>()
            if (local.value.sessionMode == SessionMode.REMOTE) try {
                operationMutex.withLock {
                    val backend = requireNotNull(remote) { "Configure the event account service to sync." }
                    check(backend.restoreSession()) { "Sign in again to sync your saved changes." }
                    val userId = requireNotNull(local.value.activeUserId)
                    check(backend.signedInUserId == userId) { "The account changed. Please sign in again." }
                    val pending = requireNotNull(local.value.accounts[userId])
                    val rejectedTasks = mutableMapOf<String, TaskSyncConflict>()
                    val rejectedReads = mutableMapOf<String, String>()
                    pending.pendingTaskStatuses.forEach { (id, status) ->
                        val failure = replayPending { backend.updateTaskStatus(id, status) }
                        if (failure == null) {
                            store.update { saved ->
                                val current = requireNotNull(saved.accounts[userId])
                                saved.copy(accounts = saved.accounts + (userId to current.copy(pendingTaskStatuses = current.pendingTaskStatuses - id, taskSyncConflicts = current.taskSyncConflicts - id)))
                            }
                        } else {
                            val reason = pendingRejection(failure)
                            if (reason != null) rejectedTasks[id] = TaskSyncConflict(status, reason)
                            syncErrors += if (reason != null) "Task $id (${status.name}) was rejected: $reason. Review the server status before changing it again." else "Task $id is still pending. Refresh to retry."
                        }
                    }
                    pending.pendingReadIds.forEach { id ->
                        val failure = replayPending { backend.markAnnouncementRead(id) }
                        if (failure == null) {
                            store.update { saved ->
                                val current = requireNotNull(saved.accounts[userId])
                                saved.copy(accounts = saved.accounts + (userId to current.copy(pendingReadIds = current.pendingReadIds - id, readSyncConflicts = current.readSyncConflicts - id)))
                            }
                        } else {
                            val reason = pendingRejection(failure)
                            if (reason != null) rejectedReads[id] = reason
                            syncErrors += if (reason != null) "Announcement $id read acknowledgement was rejected: $reason." else "Announcement $id is still pending. Refresh to retry."
                        }
                    }
                    loadResultsLocked()
                    val fresh = backend.loadVolunteerData()
                    check(fresh.profile.id == userId) { "The account changed. Please sign in again." }
                    store.update { saved ->
                        val current = requireNotNull(saved.accounts[userId])
                        // Move rejections to durable conflicts only with the authoritative snapshot.
                        val accepted = current.copy(
                            pendingTaskStatuses = current.pendingTaskStatuses - rejectedTasks.keys,
                            pendingReadIds = current.pendingReadIds - rejectedReads.keys,
                            taskSyncConflicts = current.taskSyncConflicts + rejectedTasks,
                            readSyncConflicts = current.readSyncConflicts + rejectedReads,
                        )
                        saved.copy(accounts = saved.accounts + (userId to accepted.copy(data = mergePending(fresh, accepted), lastSyncedAtMillis = System.currentTimeMillis())))
                    }
                }
                mutableRefresh.value = mutableRefresh.value.copy(syncError = syncErrors.takeIf { it.isNotEmpty() }?.joinToString("\n"))
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                syncErrors += "Saved changes or the latest snapshot could not sync. Refresh to retry."
                mutableRefresh.value = mutableRefresh.value.copy(syncError = syncErrors.joinToString("\n"))
            }
            val weather = local.value.weather
            if (forceWeather || weather == null || System.currentTimeMillis() - weather.fetchedAtMillis > 15 * 60_000) try {
                val fresh = weatherSource.fetch()
                store.update { it.copy(weather = fresh) }
                mutableRefresh.value = mutableRefresh.value.copy(weatherError = null)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                mutableRefresh.value = mutableRefresh.value.copy(weatherError = "Weather could not refresh. Your last reading is kept.")
            }
        } finally { mutableRefresh.value = mutableRefresh.value.copy(refreshing = false); refreshMutex.unlock() }
    }

    private suspend fun replayPending(write: suspend () -> Unit): Exception? = try {
        write()
        null
    } catch (error: Exception) {
        if (error is CancellationException) throw error
        error
    }

    private fun pendingRejection(error: Exception): String? {
        val response = error as? io.github.jan.supabase.postgrest.exception.PostgrestRestException ?: return null
        if (response.code != "P0001") return null
        return response.error.takeIf { it in setOf(
            "Invalid task status",
            "Task not found or not assigned to current user",
            "Submitted or approved result prevents reopening",
            "Announcement not found",
        ) }
    }

    private fun requireOnlineAction() {
        check(online.value) { "Connect to send this to your coordinator. Your incident draft stays saved." }
    }

    private fun updateMessageDrafts(
        saved: LocalState,
        mode: SessionMode = saved.sessionMode,
        userId: String? = saved.activeUserId,
        change: (Map<String, String>) -> Map<String, String>,
    ): LocalState = if (mode == SessionMode.REMOTE) {
        val id = requireNotNull(userId)
        val account = requireNotNull(saved.accounts[id])
        saved.copy(accounts = saved.accounts + (id to account.copy(messageDrafts = change(account.messageDrafts))))
    } else saved.copy(demoMessageDrafts = change(saved.demoMessageDrafts))

    private fun updateActive(saved: LocalState, change: (VolunteerData) -> VolunteerData): LocalState {
        check(saved.sessionMode != SessionMode.NONE) { "Open a volunteer session first." }
        return if (saved.sessionMode == SessionMode.REMOTE) {
            val id = requireNotNull(saved.activeUserId)
            val account = requireNotNull(saved.accounts[id])
            saved.copy(accounts = saved.accounts + (id to account.copy(data = change(account.data))))
        } else saved.copy(demoData = change(saved.demoData))
    }
}

internal fun mergePending(fresh: VolunteerData, account: CachedAccount) = fresh.copy(
    tasks = fresh.tasks.map { task -> account.pendingTaskStatuses[task.id]?.let { task.copy(status = it) } ?: task },
    announcements = fresh.announcements.map { if (it.id in account.pendingReadIds) it.copy(isRead = true) else it },
)
