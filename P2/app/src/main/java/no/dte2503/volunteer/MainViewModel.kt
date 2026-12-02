package no.dte2503.volunteer

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import no.dte2503.volunteer.data.*

private data class TransientState(
    val initialized: Boolean = false,
    val loading: Boolean = false,
    val error: String? = null,
    val notice: String? = null,
    val position: GeoPointData? = null,
    val accuracyMetres: Float? = null,
    val locationMessage: String? = null,
    val selectedTaskId: String? = null,
    val selectedLocationId: String? = null,
    val conversationTaskId: String? = null,
    val sendingMessage: Boolean = false,
    val submitting: Boolean = false,
    val busyTasks: Set<String> = emptySet(),
    val demoWalkPointId: String? = null,
    val locationRefreshToken: Int = 0,
    val arrival: ArrivalResult = ArrivalResult(),
)

data class AppUiState(
    val isInitialized: Boolean = false,
    val isLoading: Boolean = false,
    val isLoggedIn: Boolean = false,
    val isDemoMode: Boolean = true,
    val hasBackend: Boolean = false,
    val isOnline: Boolean = false,
    val refreshing: Boolean = false,
    val pendingCount: Int = 0,
    val syncError: String? = null,
    val taskSyncConflicts: Map<String, TaskSyncConflict> = emptyMap(),
    val readSyncConflicts: Map<String, String> = emptyMap(),
    val weatherError: String? = null,
    val errorMessage: String? = null,
    val actionMessage: String? = null,
    val data: VolunteerData = MockRepository.data,
    val currentPosition: GeoPointData? = null,
    val accuracyMetres: Float? = null,
    val locationMessage: String? = null,
    val selectedTaskId: String? = null,
    val selectedLocationId: String? = null,
    val selectedConversationTaskId: String? = null,
    val isSendingMessage: Boolean = false,
    val isSubmittingWorkflow: Boolean = false,
    val busyTasks: Set<String> = emptySet(),
    val weather: WeatherSnapshot? = null,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val incidentDraft: IncidentDraft = IncidentDraft(),
    val messageDrafts: Map<String, String> = emptyMap(),
    val incidentCount: Int = 0,
    val checkInCount: Int = 0,
    val demoWalkPointId: String? = null,
    val locationRefreshToken: Int = 0,
    val arrival: ArrivalResult = ArrivalResult(),
    val arrivalLocationId: String? = null,
    val taskUpdates: List<TaskUpdate> = emptyList(),
    val pendingTaskIds: Set<String> = emptySet(),
    val lastSyncedAtMillis: Long? = null,
    val resultDrafts: Map<String, TaskResultDraft> = emptyMap(),
    val submissions: List<TaskSubmission> = emptyList(),
    val resultsError: String? = null,
    val deviceChecks: Map<String, DeviceTestObservation> = emptyMap(),
    val outdoorMarkers: Boolean = true,
    val arrivalAlertsEnabled: Boolean = true,
    val handoverNote: String = "",
) {
    val locationIsPreview get() = isDemoMode && demoWalkPointId != null
    val tasks get() = data.tasks
    val profile get() = data.profile
    val shift get() = data.shift
    val locations get() = data.locations
    val announcements get() = data.announcements
    val conversations get() = data.conversations
    val signedInName get() = profile.displayName
    val signedInEmail get() = profile.email
    val syncConflictCount get() = taskSyncConflicts.size + readSyncConflicts.size
}

// Compose only observes this StateFlow. Repositories own network, persistence and sync.
class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val dependencies = RepositoryProvider.create(application)
    private val repository = dependencies.repository
    private val transient = MutableStateFlow(TransientState())
    private val arrivalMonitor = ArrivalMonitor()
    val uiState = combine(repository.local, repository.online, repository.refreshStatus, transient) { saved, online, refresh, temp ->
        AppUiState(
            isInitialized = temp.initialized, isLoading = temp.loading,
            isLoggedIn = saved.sessionMode != SessionMode.NONE && saved.activeData != null,
            isDemoMode = saved.sessionMode != SessionMode.REMOTE, hasBackend = repository.hasBackend,
            isOnline = online, refreshing = refresh.refreshing, pendingCount = saved.pendingCount,
            syncError = if (saved.sessionMode == SessionMode.REMOTE && refresh.syncError != null) {
                if (saved.pendingCount > 0) "Some saved updates are still waiting. Refresh to retry."
                else if (saved.activeAccount?.let { it.taskSyncConflicts.isNotEmpty() || it.readSyncConflicts.isNotEmpty() } == true) null
                else "Latest account data could not refresh. Your saved shift is kept."
            } else null,
            taskSyncConflicts = if (saved.sessionMode == SessionMode.REMOTE) saved.activeAccount?.taskSyncConflicts.orEmpty() else emptyMap(),
            readSyncConflicts = if (saved.sessionMode == SessionMode.REMOTE) saved.activeAccount?.readSyncConflicts.orEmpty() else emptyMap(),
            weatherError = refresh.weatherError,
            errorMessage = temp.error, actionMessage = temp.notice, data = saved.activeData ?: MockRepository.data,
            currentPosition = demoWalkPoints.firstOrNull { it.id == temp.demoWalkPointId && saved.sessionMode == SessionMode.DEMO }?.position ?: temp.position,
            accuracyMetres = if (temp.demoWalkPointId != null && saved.sessionMode == SessionMode.DEMO) 5f else temp.accuracyMetres,
            locationMessage = temp.locationMessage,
            selectedTaskId = temp.selectedTaskId, selectedLocationId = temp.selectedLocationId,
            selectedConversationTaskId = temp.conversationTaskId, isSendingMessage = temp.sendingMessage,
            isSubmittingWorkflow = temp.submitting, busyTasks = temp.busyTasks,
            weather = saved.weather, themeMode = saved.themeMode, incidentDraft = saved.incidentDraft,
            messageDrafts = saved.messageDrafts,
            incidentCount = saved.demoIncidents.size, checkInCount = saved.demoCheckIns.size,
            demoWalkPointId = temp.demoWalkPointId, locationRefreshToken = temp.locationRefreshToken,
            arrival = temp.arrival, arrivalLocationId = saved.arrivalLocationId,
            taskUpdates = saved.taskUpdates,
            pendingTaskIds = if (saved.sessionMode == SessionMode.REMOTE) saved.activeAccount?.pendingTaskStatuses?.keys.orEmpty() else emptySet(),
            lastSyncedAtMillis = saved.activeAccount?.lastSyncedAtMillis,
            resultDrafts = saved.resultDrafts, submissions = saved.submissions,
            resultsError = if (saved.sessionMode == SessionMode.REMOTE) refresh.resultsError else null,
            deviceChecks = saved.deviceChecks,
            outdoorMarkers = saved.outdoorMarkers,
            arrivalAlertsEnabled = saved.arrivalAlertsEnabled,
            handoverNote = saved.handoverNote,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, AppUiState())

    init {
        viewModelScope.launch {
            repository.local.map { saved ->
                Triple(saved.sessionMode, saved.activeUserId, saved.activeData?.locations?.firstOrNull { it.id == saved.arrivalLocationId })
            }.distinctUntilChanged().collect { updateArrival() }
        }
        retryInitialization()
    }

    fun retryInitialization() {
        if (transient.value.initialized || transient.value.loading) return
        transient.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            try {
                repository.initialize()
                transient.update { it.copy(initialized = true, loading = false) }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                transient.update { it.copy(loading = false, error = "Saved data could not be opened (damaged file, unsupported version or storage unavailable). The original snapshot is kept; no changes are allowed. Retry after restoring access or updating the app.") }
                return@launch
            }
            combine(repository.online, repository.local.map { it.sessionMode }.distinctUntilChanged()) { online, mode -> online && mode != SessionMode.NONE }
                .distinctUntilChanged().collect { ready -> if (ready) repository.refresh() }
        }
    }

    fun enterDemo() = runAction {
        repository.startDemo()
        transient.update { it.copy(error = null) }
    }

    fun login(email: String, password: String) {
        if (transient.value.loading) return
        transient.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            try { repository.signIn(email, password) } catch (error: Exception) { showError(error) }
            finally { transient.update { it.copy(loading = false) } }
        }
    }

    fun logout() = runAction {
        repository.signOut()
        transient.value = TransientState(initialized = true)
    }
    fun refresh() = runAction {
        if (repository.refreshStatus.value.refreshing) return@runAction
        if (!repository.online.value) {
            notifyUser("You are offline. Your saved shift and drafts are still available.")
        } else {
            repository.refresh(forceWeather = true)
            val result = repository.refreshStatus.value
            notifyUser(result.syncError ?: result.weatherError ?: "Latest updates loaded.")
        }
    }
    fun onResume() { if (uiState.value.isLoggedIn) runAction { repository.refresh() } }
    fun setTheme(mode: ThemeMode) = runAction { repository.setTheme(mode) }
    fun setOutdoorMarkers(enabled: Boolean) = runAction { repository.setOutdoorMarkers(enabled) }
    fun setArrivalAlerts(enabled: Boolean) = runAction { repository.setArrivalAlerts(enabled) }
    fun saveHandoverNote(note: String) = runAction { repository.saveHandoverNote(note) }
    fun clearError() = transient.update { it.copy(error = null) }
    fun clearActionMessage() = transient.update { it.copy(notice = null) }
    fun notifyUser(message: String) = transient.update { it.copy(notice = message) }
    fun setCurrentPosition(latitude: Double, longitude: Double, accuracy: Float = 0f) {
        transient.update { it.copy(position = GeoPointData(latitude, longitude), accuracyMetres = accuracy, locationMessage = if (it.demoWalkPointId == null) null else it.locationMessage) }
        updateArrival()
    }
    fun setLocationMessage(message: String?, clearPosition: Boolean = false) {
        if (transient.value.demoWalkPointId != null) return
        transient.update { it.copy(locationMessage = message, position = if (clearPosition) null else it.position, accuracyMetres = if (clearPosition) null else it.accuracyMetres) }
        updateArrival()
    }
    fun requestLocationRefresh() { setDemoWalk(null); transient.update { it.copy(locationRefreshToken = it.locationRefreshToken + 1) } }
    fun setDemoWalk(id: String?) {
        if (id != null && repository.local.value.sessionMode != SessionMode.DEMO) return
        if (id != null && demoWalkPoints.none { it.id == id }) return
        transient.update { it.copy(demoWalkPointId = id, position = null, accuracyMetres = null, locationMessage = if (id == null) "Finding your phone's location…" else null) }
        updateArrival()
    }
    fun watchArrival(id: String?) = runAction { repository.watchArrival(id); updateArrival() }
    private fun updateArrival() {
        val saved = repository.local.value
        val temp = transient.value
        val target = saved.activeData?.locations?.firstOrNull { it.id == saved.arrivalLocationId }
        val practice = demoWalkPoints.firstOrNull { it.id == temp.demoWalkPointId && saved.sessionMode == SessionMode.DEMO }
        val key = if (saved.sessionMode == SessionMode.NONE || target == null) null else "${saved.sessionMode}:${saved.activeUserId}:${target.id}:${practice != null}"
        val result = arrivalMonitor.evaluate(key, target?.position, practice?.position ?: temp.position, if (practice != null) 5f else temp.accuracyMetres)
        transient.update { it.copy(arrival = result, notice = if (result.entered && saved.arrivalAlertsEnabled) "${if (practice != null) "Practice arrival" else "You are nearby"} · ${target?.name}" else it.notice) }
    }
    fun saveDeviceCheck(id: String, observed: String, passed: Boolean) = runAction {
        repository.saveDeviceCheck(id, observed, passed, BuildConfig.VERSION_NAME)
        transient.update { it.copy(notice = "Your observed test result was saved.") }
    }
    fun selectTask(id: String?) = transient.update { it.copy(selectedTaskId = id, selectedLocationId = null) }
    fun selectLocation(id: String?) = transient.update { it.copy(selectedLocationId = id, selectedTaskId = null) }
    fun assignedFunctions() = MockRepository.functions.filter { it.id in uiState.value.profile.assignedFunctionIds }
    fun effectivePermissions() = assignedFunctions().flatMap { function -> MockRepository.permissions.filter { it.id in function.permissionIds } }.distinctBy { it.id }
    fun tasksWithDistance(position: GeoPointData?, tasks: List<VolunteerTask> = uiState.value.tasks) = tasksByDistance(tasks, position)

    fun advanceTask(id: String) = changeTask(id) { repository.advanceTask(id) }
    fun reopenTask(id: String) = changeTask(id) {
        repository.reopenTask(id)
        transient.update { it.copy(notice = "Task reopened. Find it under Open.") }
    }

    private fun changeTask(id: String, action: suspend () -> Unit) {
        if (id in transient.value.busyTasks) return
        transient.update { it.copy(busyTasks = it.busyTasks + id) }
        viewModelScope.launch {
            try { action() } catch (error: Exception) { showError(error) }
            finally { transient.update { it.copy(busyTasks = it.busyTasks - id) } }
            repository.refresh()
        }
    }
    fun markAnnouncementRead(id: String) = runAction { repository.markAnnouncementRead(id); repository.refresh() }
    fun resolveTaskSyncConflict(id: String, retry: Boolean) = runAction { repository.resolveTaskSyncConflict(id, retry); repository.refresh() }
    fun resolveReadSyncConflict(id: String, retry: Boolean) = runAction { repository.resolveReadSyncConflict(id, retry); repository.refresh() }
    fun openConversation(taskId: String?) {
        transient.update { it.copy(conversationTaskId = taskId) }
        if (taskId != null) runAction { repository.readConversation(taskId) }
    }

    fun saveMessageDraft(taskId: String, text: String) = runAction { repository.saveMessageDraft(taskId, text) }
    fun sendMessage(taskId: String, text: String, onSaved: () -> Unit = {}) {
        if (transient.value.sendingMessage) return
        transient.update { it.copy(sendingMessage = true, error = null) }
        viewModelScope.launch {
            try { repository.sendMessage(taskId, text); onSaved() }
            catch (error: Exception) { showError(error) }
            finally { transient.update { it.copy(sendingMessage = false) } }
        }
    }
    fun saveIncidentDraft(draft: IncidentDraft) = runAction { repository.saveDraft(draft) }
    fun checkIn(payload: String) = submitWorkflow {
        val result = repository.checkIn(payload.trim())
        transient.update { it.copy(notice = if (result.duplicate) "Already checked in at this checkpoint." else if (uiState.value.isDemoMode) "Demo check-in saved on this device." else "Check-in confirmed.") }
    }

    fun submitIncident(draft: IncidentDraft, photo: Uri?, onSaved: () -> Unit) {
        val owner = repository.local.value.let { it.sessionMode to it.activeUserId }
        submitWorkflow {
            val attachment = photo?.let { readPhoto(it) }
            check(repository.local.value.let { it.sessionMode to it.activeUserId } == owner) { "The account changed. Reopen your report." }
            repository.submitIncident(draft, attachment?.first, attachment?.second)
            if (repository.local.value.let { it.sessionMode to it.activeUserId } == owner) {
                if (repository.local.value.incidentDraft == IncidentDraft()) onSaved()
                transient.update { it.copy(notice = if (uiState.value.isDemoMode) "Demo report saved on this device." else "Report sent to your coordinator.") }
            }
        }
    }

    fun saveResultDraft(taskId: String, description: String, photoUri: String?) = runAction {
        repository.saveResultDraft(taskId, description, photoUri)
    }

    fun attachResultPhoto(taskId: String, description: String, uri: Uri) = runAction {
        val resolver = getApplication<Application>().contentResolver
        try { resolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        catch (_: SecurityException) { error("This provider cannot keep photo access after restart. Choose a photo from Files instead.") }
        readResultPhoto(uri)
        repository.saveResultDraft(taskId, description, uri.toString())
    }

    fun loadResultPhoto(id: String, onLoaded: (android.graphics.Bitmap) -> Unit) = runAction {
        val owner = repository.local.value.let { it.sessionMode to it.activeUserId }
        val bytes = repository.loadResultPhoto(id)
        val bitmap = withContext(Dispatchers.IO) {
            val options = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            options.inJustDecodeBounds = false
            options.inSampleSize = 1
            while (options.outWidth / options.inSampleSize > 1600 || options.outHeight / options.inSampleSize > 1600) options.inSampleSize *= 2
            requireNotNull(android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)) { "This photo could not be displayed." }
        }
        if (repository.local.value.let { it.sessionMode to it.activeUserId } == owner) onLoaded(bitmap)
    }

    private suspend fun readResultPhoto(uri: Uri): Pair<ByteArray, String> = readPhoto(uri)

    private suspend fun readPhoto(uri: Uri): Pair<ByteArray, String> = withContext(Dispatchers.IO) {
        val resolver = getApplication<Application>().contentResolver
        val mime = resolver.getType(uri)
        require(mime in listOf("image/jpeg", "image/png", "image/webp")) { "Choose a JPEG, PNG or WebP photo." }
        val bytes = try {
            requireNotNull(resolver.openInputStream(uri)).use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var count = input.read(buffer)
                while (count != -1) {
                    require(output.size() + count <= 5_242_880) { "Choose a photo up to 5 MB." }
                    output.write(buffer, 0, count)
                    count = input.read(buffer)
                }
                output.toByteArray()
            }
        } catch (_: SecurityException) { error("Photo access expired. Choose it again or remove the attachment. Your description is saved.") }
        require(bytes.isNotEmpty()) { "This photo is empty. Choose it again." }
        bytes to requireNotNull(mime)
    }

    fun submitTaskResult(taskId: String) = submitWorkflow {
        val draft = requireNotNull(repository.local.value.resultDrafts[taskId]) { "Save a result description first." }
        val photo = draft.photoUri?.let { readResultPhoto(Uri.parse(it)) }
        repository.submitTaskResult(taskId, photo?.first, photo?.second)
        transient.update { it.copy(notice = if (uiState.value.isDemoMode) "Demo task result saved locally. No real review takes place." else "Task result submitted. Review status is read-only.") }
    }

    private fun submitWorkflow(action: suspend () -> Unit) {
        if (transient.value.submitting) return
        transient.update { it.copy(submitting = true, error = null, notice = null) }
        viewModelScope.launch {
            try { action() } catch (error: Exception) { showError(error) }
            finally { transient.update { it.copy(submitting = false) } }
        }
    }
    private fun runAction(action: suspend () -> Unit) = viewModelScope.launch {
        try { action() } catch (error: Exception) { showError(error) }
    }
    private fun showError(error: Exception) {
        if (error is CancellationException) throw error
        transient.update { it.copy(error = if (error is IllegalArgumentException || error is IllegalStateException) error.message ?: "Please try again." else "This action could not be completed. Your saved data is kept. Please try again.") }
    }
    override fun onCleared() { dependencies.network.close(); super.onCleared() }
}
