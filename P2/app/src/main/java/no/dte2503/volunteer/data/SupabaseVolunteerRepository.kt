package no.dte2503.volunteer.data

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.storage.storage
import java.util.UUID
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class SupabaseVolunteerRepository(private val client: SupabaseClient) : VolunteerRepository {
    override val isRemote = true
    override val signedInUserId get() = client.auth.currentUserOrNull()?.id
    override suspend fun restoreSession(): Boolean {
        client.auth.awaitInitialization()
        return client.auth.currentSessionOrNull() != null
    }
    override suspend fun signIn(email: String, password: String) { client.auth.signInWith(Email) { this.email = email; this.password = password } }
    override suspend fun signOut() = client.auth.signOut()

    override suspend fun loadVolunteerData(): VolunteerData {
        // Aggregate account-scoped tables into the snapshot consumed by the local repository.
        val user = requireNotNull(client.auth.currentUserOrNull()) { "No authenticated user" }
        val profile = client.from("profiles").select { filter { eq("id", user.id) } }.decodeSingle<ProfileDto>().toModel(user.email.orEmpty())
        val shifts = client.from("shifts").select { filter { eq("volunteer_id", user.id) } }.decodeList<ShiftDto>()
        val locations = client.from("locations").select().decodeList<LocationDto>().map(LocationDto::toModel)
        val tasks = client.from("tasks").select { filter { eq("volunteer_id", user.id) } }.decodeList<TaskDto>().map(TaskDto::toModel)
        val reads = client.from("announcement_reads").select { filter { eq("volunteer_id", user.id) } }.decodeList<AnnouncementReadDto>().map { it.announcementId }.toSet()
        val announcements = client.from("announcements").select().decodeList<AnnouncementDto>().map { it.toModel(it.id in reads) }
        val conversationDtos = client.from("conversations").select().decodeList<ConversationDto>()
        val taskIds = tasks.map { it.id }.toSet()
        val conversations = conversationDtos.filter { it.taskId in taskIds }.map { conversation ->
            val messages = client.from("messages").select { filter { eq("conversation_id", conversation.id) } }.decodeList<MessageDto>()
            conversation.toModel(messages.sortedBy { it.sentAt })
        }
        return VolunteerData(profile, shifts.firstOrNull()?.toModel() ?: Shift("", "No active shift", "", "", ""), locations, tasks, announcements, conversations)
    }

    override suspend fun updateTaskStatus(taskId: String, status: TaskStatus) {
        // The RPC validates authentication, assignment and allowed status values.
        client.postgrest.rpc("update_own_task_status", buildJsonObject { put("task_id", taskId); put("new_status", status.name) })
    }

    override suspend fun markAnnouncementRead(announcementId: String) {
        client.postgrest.rpc("mark_announcement_read", buildJsonObject { put("announcement_id", announcementId) })
    }

    override suspend fun sendMessage(taskId: String, body: String): TaskConversation {
        val conversationId = client.postgrest.rpc("send_task_message", buildJsonObject { put("task_id", taskId); put("message_body", body) }).decodeAs<String>()
        val conversation = client.from("conversations").select { filter { eq("id", conversationId) } }.decodeSingle<ConversationDto>()
        val messages = client.from("messages").select { filter { eq("conversation_id", conversationId) } }.decodeList<MessageDto>()
        return conversation.toModel(messages.sortedBy { it.sentAt })
    }

    override suspend fun checkIn(payload: String): CheckInResult = client.postgrest.rpc(
        "check_in_with_qr", buildJsonObject { put("qr_payload", payload) },
    ).decodeSingle<CheckInDto>().toModel()

    override suspend fun loadResultPhoto(path: String): ByteArray = client.storage.from("task-results").downloadAuthenticated(path)

    override suspend fun loadTaskSubmissions(): List<TaskSubmission> = try {
        client.from("task_submissions").select().decodeList<SubmissionDto>().map { it.toModel() }
    } catch (error: io.github.jan.supabase.postgrest.exception.PostgrestRestException) {
        if (error.code in listOf("42P01", "PGRST205")) throw ResultsNotDeployedException()
        throw error
    }

    override suspend fun submitTaskResult(taskId: String, draft: TaskResultDraft, photoBytes: ByteArray?, photoMimeType: String?): TaskSubmission {
        // 上传前查回不确定的首次提交，避免重复附件。
        loadTaskSubmissions().firstOrNull { it.id == draft.id }?.let {
            require(it.taskId == taskId) { "This submission ID belongs to another task." }
            return it
        }
        val userId = requireNotNull(signedInUserId)
        val path = photoBytes?.let { bytes ->
            val extension = when (photoMimeType) { "image/png" -> "png"; "image/webp" -> "webp"; else -> "jpg" }
            "$userId/${draft.id}/${UUID.randomUUID()}.$extension".also {
                client.storage.from("task-results").upload(it, bytes) { upsert = false; contentType = io.ktor.http.ContentType.parse(requireNotNull(photoMimeType)) }
            }
        }
        try {
            val result = client.postgrest.rpc("submit_task_result", buildJsonObject {
                put("result_id", draft.id); put("result_task_id", taskId); put("result_description", draft.description.trim())
                path?.let { put("result_photo_path", it) }
            }).decodeSingle<SubmissionDto>().toModel()
            if (path != null && result.photoPath != path) runCatching { client.storage.from("task-results").delete(path) }
            return result
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            val recovered = runCatching { loadTaskSubmissions().firstOrNull { it.id == draft.id } }.getOrNull()
            if (recovered != null) {
                if (path != null && recovered.photoPath != path) runCatching { client.storage.from("task-results").delete(path) }
                return recovered
            }
            // 仅明确校验回滚时清理；超时可能已提交，不能删除引用图片。
            if (path != null && (error as? io.github.jan.supabase.postgrest.exception.PostgrestRestException)?.code == "P0001") {
                runCatching { client.storage.from("task-results").delete(path) }
            }
            throw error
        }
    }

    override suspend fun submitIncident(draft: IncidentDraft, photoBytes: ByteArray?, photoMimeType: String?): IncidentReceipt {
        val id = requireNotNull(draft.id) { "Save the report ID before submitting." }
        val userId = requireNotNull(signedInUserId)
        suspend fun lookup(): IncidentReceipt? = try {
            client.from("incidents").select {
                filter { eq("id", id); eq("volunteer_id", userId) }
            }.decodeList<IncidentDto>().singleOrNull()?.toModel()
        } catch (error: io.github.jan.supabase.postgrest.exception.PostgrestRestException) {
            if (error.code in listOf("42P01", "PGRST205")) throw IncidentsNotDeployedException()
            throw error
        }
        lookup()?.let { return it }
        val photoPath = photoBytes?.let { bytes ->
            val extension = when (photoMimeType) { "image/png" -> "png"; "image/webp" -> "webp"; "image/jpeg" -> "jpg"; else -> error("Choose a JPEG, PNG or WebP photo.") }
            "$userId/$id/${UUID.randomUUID()}.$extension".also { path ->
                client.storage.from("incident-photos").upload(path, bytes) {
                    upsert = false
                    contentType = io.ktor.http.ContentType.parse(requireNotNull(photoMimeType))
                }
            }
        }
        suspend fun deleteUnusedPhoto(receipt: IncidentReceipt) {
            if (photoPath != null && receipt.photoPath != photoPath) {
                try { client.storage.from("incident-photos").delete(photoPath) }
                catch (error: Exception) { if (error is kotlinx.coroutines.CancellationException) throw error }
            }
        }
        try {
            val receipt = client.postgrest.rpc("submit_incident_idempotent", buildJsonObject {
                put("incident_id", id)
                put("incident_category", draft.category.name)
                put("incident_description", draft.description.trim())
                draft.locationId?.let { put("incident_location_id", it) }
                draft.taskId?.let { put("incident_task_id", it) }
                photoPath?.let { put("incident_photo_path", it) }
            }).decodeSingle<IncidentDto>().toModel()
            deleteUnusedPhoto(receipt)
            return receipt
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            val recovered = try { lookup() } catch (lookupError: Exception) {
                if (lookupError is kotlinx.coroutines.CancellationException) throw lookupError
                null
            }
            if (recovered != null) {
                deleteUnusedPhoto(recovered)
                return recovered
            }
            // A failed lookup cannot prove rollback. Keep the upload for uncertain retries.
            if ((error as? io.github.jan.supabase.postgrest.exception.PostgrestRestException)?.code == "PGRST202") throw IncidentsNotDeployedException()
            throw error
        }
    }
}

@Serializable private data class ProfileDto(val id: String, @SerialName("display_name") val displayName: String, val phone: String = "", @SerialName("assigned_function_ids") val assignedFunctionIds: List<String> = emptyList()) { fun toModel(email: String) = VolunteerProfile(id, displayName, email, phone, assignedFunctionIds.toSet()) }
@Serializable private data class ShiftDto(val id: String, val title: String, @SerialName("start_time") val startTime: String, @SerialName("end_time") val endTime: String, @SerialName("meeting_point_id") val meetingPointId: String) { fun toModel() = Shift(id, title, startTime, endTime, meetingPointId) }
@Serializable private data class LocationDto(val id: String, val name: String, val description: String, val latitude: Double, val longitude: Double, @SerialName("scenario_ids") val scenarioIds: List<String> = emptyList()) { fun toModel() = ServiceLocation(id, name, description, GeoPointData(latitude, longitude), scenarioIds.toSet()) }
@Serializable private data class TaskDto(val id: String, val title: String, val details: String, @SerialName("location_id") val locationId: String, val latitude: Double, val longitude: Double, val area: String, val floor: String? = null, @SerialName("scenario_id") val scenarioId: String, @SerialName("required_permission_ids") val requiredPermissionIds: List<String> = emptyList(), @SerialName("due_time") val dueTime: String, val status: TaskStatus) { fun toModel() = VolunteerTask(id, title, details, locationId, TaskPlace(GeoPointData(latitude, longitude), area, floor), scenarioId, requiredPermissionIds.toSet(), dueTime, status) }
@Serializable private data class AnnouncementReadDto(@SerialName("announcement_id") val announcementId: String)
@Serializable private data class AnnouncementDto(val id: String, val title: String, val body: String, val sender: String, @SerialName("sent_at") val sentAt: String, val priority: MessagePriority) { fun toModel(read: Boolean) = Announcement(id, title, body, sender, sentAt.formatTime(), priority, read) }
@Serializable private data class ConversationDto(val id: String, @SerialName("task_id") val taskId: String, @SerialName("coordinator_name") val coordinatorName: String) { fun toModel(messages: List<MessageDto>) = TaskConversation(id, taskId, coordinatorName, messages.map(MessageDto::toModel), 0) }
@Serializable private data class MessageDto(val id: String, val sender: String, val body: String, @SerialName("sent_at") val sentAt: String, @SerialName("is_from_volunteer") val isFromVolunteer: Boolean) { fun toModel() = ChatMessage(id, sender, body, sentAt.formatTime(), isFromVolunteer) }
@Serializable private data class CheckInDto(val id: String, @SerialName("checked_in_at") val checkedInAt: String, val duplicate: Boolean) { fun toModel() = CheckInResult(id, checkedInAt, duplicate) }
@Serializable private data class IncidentDto(val id: String, @SerialName("submitted_at") val submittedAt: String, @SerialName("photo_path") val photoPath: String? = null) { fun toModel() = IncidentReceipt(id, submittedAt, photoPath) }
@Serializable private data class SubmissionDto(val id: String, @SerialName("task_id") val taskId: String, val description: String, @SerialName("photo_path") val photoPath: String? = null, @SerialName("submitted_at") val submittedAt: String, val status: ReviewStatus, val feedback: String? = null, @SerialName("reviewed_at") val reviewedAt: String? = null) {
    fun toModel() = TaskSubmission(id, taskId, description, photoPath, submittedAt, status, feedback, reviewedAt)
}
private fun String.formatTime() = substringAfter('T', this).take(5)
