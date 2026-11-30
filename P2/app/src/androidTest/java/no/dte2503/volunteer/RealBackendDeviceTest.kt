package no.dte2503.volunteer

import android.graphics.Bitmap
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.logging.LogLevel
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.postgrest.exception.PostgrestRestException
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.query.Count
import io.github.jan.supabase.storage.Storage
import io.github.jan.supabase.storage.storage
import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull
import no.dte2503.volunteer.data.IncidentCategory
import no.dte2503.volunteer.data.IncidentDraft
import no.dte2503.volunteer.data.SupabaseVolunteerRepository
import no.dte2503.volunteer.data.TaskStatus
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.AssumptionViolatedException
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/** Opt-in only. Leaves REALTEST messages/incidents and explicitly authorized read/check-in records. */
@RunWith(AndroidJUnit4::class)
class RealBackendDeviceTest {
    private val arguments get() = InstrumentationRegistry.getArguments()
    private val useCurrentAccount get() = arguments.getString("useCurrentAccount") == "true"
    private var client: SupabaseClient? = null
    private val backend get() = checkNotNull(client)
    private lateinit var repository: SupabaseVolunteerRepository
    private lateinit var userId: String
    private var stage = "setup"
    private var sqlState = "NONE"
    private var httpStatus = "NONE"

    private fun atStage(value: String) {
        stage = value
        sqlState = "NONE"
        httpStatus = "NONE"
        report("STAGE", value)
    }

    private fun captureStatus(failure: Throwable) {
        sqlState = (failure as? PostgrestRestException)?.code
            ?.takeIf { it in setOf("P0001", "42883", "22P02", "42501", "42P01", "42703", "23503", "23505", "PGRST202") }
            ?: "OTHER_OR_NONE"
        httpStatus = (failure as? RestException)?.statusCode?.takeIf { it in 100..599 }?.toString() ?: "NONE"
    }

    private fun safeDiagnostic() = "stage=$stage sqlstate=$sqlState http=$httpStatus"

    // Supabase exceptions may contain request headers. Never pass their messages/causes to JUnit.
    @get:Rule val safeResults = TestRule { base, description ->
        object : Statement() {
            override fun evaluate() {
                try {
                    base.evaluate()
                    report(description.methodName, "PASS")
                } catch (skip: AssumptionViolatedException) {
                    report(description.methodName, "SKIP")
                    throw skip
                } catch (failure: Throwable) {
                    if (failure is RestException) captureStatus(failure)
                    report(description.methodName, "FAIL ${safeDiagnostic()}")
                    throw AssertionError("REALTEST ${description.methodName}: FAIL ${safeDiagnostic()}; request details suppressed")
                }
            }
        }
    }

    @Before fun restoreInstalledAppSession() = runBlocking {
        assumeTrue("SKIP: explicitly supply runRealBackendTests=true to allow real backend writes",
            arguments.getString("runRealBackendTests") == "true")
        val expectedUserId = arguments.getString("expectedTestUserId")
        assumeTrue("SKIP: supply expectedTestUserId or explicitly authorize useCurrentAccount=true",
            useCurrentAccount || !expectedUserId.isNullOrBlank())
        assumeTrue("SKIP: BuildConfig Supabase URL/anon key missing",
            BuildConfig.SUPABASE_URL.isNotBlank() && BuildConfig.SUPABASE_ANON_KEY.isNotBlank())
        // Same default Android Auth storage as RepositoryProvider; do not clear app data or sign out.
        client = createSupabaseClient(BuildConfig.SUPABASE_URL.trim(), BuildConfig.SUPABASE_ANON_KEY.trim()) {
            defaultLogLevel = LogLevel.NONE
            install(Auth)
            install(Postgrest)
            install(Storage)
        }
        repository = SupabaseVolunteerRepository(backend)
        val restored = withTimeout(30_000) { repository.restoreSession() }
        assumeTrue("SKIP: no cached Supabase session; log into the installed app first", restored)
        val restoredId = repository.signedInUserId
        assumeTrue("SKIP: cached session has no authenticated user", !restoredId.isNullOrBlank())
        userId = checkNotNull(restoredId)
        if (!expectedUserId.isNullOrBlank()) verify(userId == expectedUserId)
        // A cached token alone is not proof of an accepted server-side session.
        verify(withTimeout(30_000) { repository.loadVolunteerData().profile.id } == userId)
    }

    @After fun closeClient() = runBlocking {
        client?.close()
        client = null
    }

    @Test fun announcementReadIsSelectedBack() = runBlocking {
        val data = repository.loadVolunteerData()
        val requested = arguments.getString("announcementId")
        assumeTrue("SKIP: supply announcementId or explicitly authorize useCurrentAccount=true",
            useCurrentAccount || !requested.isNullOrBlank())
        val announcement = if (requested.isNullOrBlank() && useCurrentAccount) {
            data.announcements.firstOrNull { !it.isRead }
        } else {
            data.announcements.firstOrNull { it.id == requested && !it.isRead }
        }
        assumeTrue("SKIP: no matching visible unread announcement", announcement != null)
        val id = checkNotNull(announcement).id
        val filters = mapOf("volunteer_id" to userId, "announcement_id" to id)
        verify(rowCount("announcement_reads", filters) == 0L)
        repository.markAnnouncementRead(id)
        verify(rowCount("announcement_reads", filters) == 1L)
        verify(rows("announcement_reads", filters).single().text("announcement_id") == id)
        verify(SupabaseVolunteerRepository(backend).loadVolunteerData().announcements.any { it.id == id && it.isRead })
        report(id, "READBACK_OK")
    }

    @Test fun uniqueMessageSurvivesRepositoryRecreation() = runBlocking {
        val tasks = repository.loadVolunteerData().tasks
        val requested = arguments.getString("taskId")
        assumeTrue("SKIP: supply taskId or explicitly authorize useCurrentAccount=true",
            useCurrentAccount || !requested.isNullOrBlank())
        val task = if (requested.isNullOrBlank() && useCurrentAccount) tasks.firstOrNull()
            else tasks.firstOrNull { it.id == requested }
        assumeTrue("SKIP: specified test task must be assigned to this account", task != null)
        val body = marker("MESSAGE")
        val conversation = repository.sendMessage(checkNotNull(task).id, body)
        val selected = rows("messages", mapOf("conversation_id" to conversation.id, "body" to body))
        verify(selected.size == 1)
        val message = selected.single()
        verify(message.text("sender_id") == userId)
        val restarted = SupabaseVolunteerRepository(backend)
        verify(restarted.restoreSession())
        val loaded = restarted.loadVolunteerData().conversations.single { it.id == conversation.id }
        verify(loaded.messages.count { it.id == message.text("id") && it.body == body && it.isFromVolunteer } == 1)
        report(message.text("id"), "MESSAGE_READBACK_OK")
    }

    @Test fun textIncidentIsSelectedBack() = runBlocking {
        val description = marker("TEXT_INCIDENT")
        val receipt = repository.submitIncident(IncidentDraft(description = description), null, null)
        val row = rows("incidents", mapOf("id" to receipt.id, "volunteer_id" to userId)).single()
        verify(row.text("description") == description && row.text("category") == IncidentCategory.OTHER.name)
        verify(row["photo_path"]?.jsonPrimitive?.contentOrNull == null && receipt.photoPath == null)
        report(receipt.id, "TEXT_INCIDENT_READBACK_OK")
    }

    @Test fun pngIncidentIsSelectedAndDownloadedFromPrivateStorage() = runBlocking {
        val bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        val bytes = try {
            ByteArrayOutputStream().use { output ->
                verify(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
                output.toByteArray()
            }
        } finally { bitmap.recycle() }
        val description = marker("PNG_INCIDENT")
        val receipt = repository.submitIncident(IncidentDraft(description = description), bytes, "image/png")
        val path = checkNotNull(receipt.photoPath)
        verify(path.startsWith("$userId/") && path.endsWith(".png"))
        val row = rows("incidents", mapOf("id" to receipt.id, "volunteer_id" to userId)).single()
        verify(row.text("description") == description && row.text("photo_path") == path)
        val bucket = backend.storage.from("incident-photos")
        verify(bucket.downloadAuthenticated(path).contentEquals(bytes))
        var publicDownloadRejected = false
        try { bucket.downloadPublic(path) } catch (_: RestException) { publicDownloadRejected = true }
        verify(publicDownloadRejected)
        report(receipt.id, "PNG_PRIVATE_DOWNLOAD_OK")
    }

    @Test fun invalidTaskWritesAreRejectedWithoutNewRecords() = runBlocking {
        val invalidTask = marker("MISSING_TASK")
        verify(rowCount("tasks", mapOf("id" to invalidTask)) == 0L)
        val incidentFilters = mapOf("volunteer_id" to userId)
        val messageFilters = mapOf("sender_id" to userId)
        val incidentCount = rowCount("incidents", incidentFilters)
        val messageCount = rowCount("messages", messageFilters)
        val conversationCount = rowCount("conversations")
        val taskCount = rowCount("tasks", mapOf("volunteer_id" to userId))
        expectValidationRejection { repository.updateTaskStatus(invalidTask, TaskStatus.DONE) }
        expectValidationRejection { repository.sendMessage(invalidTask, marker("INVALID_TASK_MESSAGE")) }
        expectValidationRejection {
            repository.submitIncident(IncidentDraft(description = marker("INVALID_TASK_INCIDENT"), taskId = invalidTask), null, null)
        }
        verify(rowCount("incidents", incidentFilters) == incidentCount)
        verify(rowCount("messages", messageFilters) == messageCount)
        verify(rowCount("conversations") == conversationCount)
        verify(rowCount("tasks", mapOf("volunteer_id" to userId)) == taskCount)
        verify(rowCount("tasks", mapOf("id" to invalidTask)) == 0L)
        report(invalidTask, "INVALID_TASK_REJECTED_NO_NEW_RECORDS")
    }

    @Test fun invalidQrIsRejectedWithoutNewCheckIns() = runBlocking {
        val filters = mapOf("volunteer_id" to userId)
        atStage("invalid_qr.count_before")
        val before = rowCount("check_ins", filters)
        val cases = listOf(
            "structure" to "arena-checkin:v1",
            "invalid_uuid" to "arena-checkin:v1:${marker("MISSING_SHIFT")}:not-a-uuid:${marker("INVALID_TOKEN")}",
            "missing_checkpoint" to "arena-checkin:v1:${marker("MISSING_SHIFT")}:${UUID.randomUUID()}:${marker("INVALID_TOKEN")}",
        )
        var firstFailure: Triple<String, String, String>? = null
        for ((name, payload) in cases) {
            atStage("invalid_qr.$name.rpc")
            val rejection = runCatching { expectValidationRejection { repository.checkIn(payload) } }
            rejection.exceptionOrNull()?.let { failure ->
                if (failure is RestException) captureStatus(failure)
                report("REJECTION_FAILED", safeDiagnostic())
                if (firstFailure == null) firstFailure = Triple(stage, sqlState, httpStatus)
            }
            atStage("invalid_qr.$name.count_after")
            verify(rowCount("check_ins", filters) == before)
            report("ROW_COUNT", "stage=$stage unchanged=true")
        }
        firstFailure?.let { (failedStage, failedSqlState, failedHttpStatus) ->
            stage = failedStage
            sqlState = failedSqlState
            httpStatus = failedHttpStatus
            verify(false)
        }
        report("REALTEST_INVALID_QR", "REJECTED_NO_NEW_RECORDS")
    }

    @Test fun suppliedCheckpointQrCreatesExactlyOneCheckInOnDuplicateScan() = runBlocking {
        assumeTrue("SKIP: confirm allowTestCheckIn=true for an authorized disposable test checkpoint",
            arguments.getString("allowTestCheckIn") == "true")
        val qr = arguments.getString("checkpointQr")
        assumeTrue("SKIP: checkpointQr parameter missing; no real QR is guessed or logged", !qr.isNullOrBlank())
        val parts = checkNotNull(qr).split(':')
        verify(parts.size == 5 && parts[0] == "arena-checkin" && parts[1] == "v1")
        verify(rows("shifts", mapOf("id" to parts[2], "volunteer_id" to userId)).size == 1)
        val filters = mapOf("volunteer_id" to userId, "shift_id" to parts[2], "checkpoint_id" to parts[3])
        assumeTrue("SKIP: checkpoint already checked in; first-scan test requires an unused assigned checkpoint",
            rowCount("check_ins", filters) == 0L)
        val first = repository.checkIn(qr)
        verify(!first.duplicate)
        verify(rowCount("check_ins", filters) == 1L)
        val repeated = SupabaseVolunteerRepository(backend).checkIn(qr)
        verify(repeated.duplicate && repeated.id == first.id && repeated.checkedInAt == first.checkedInAt)
        verify(rowCount("check_ins", filters) == 1L)
        verify(rows("check_ins", filters).single().text("id") == first.id)
        report(first.id, "FIRST_AND_DUPLICATE_SCAN_ONE_RECORD")
    }

    private suspend fun rows(table: String, filters: Map<String, String>): List<JsonObject> =
        backend.from(table).select { filter { filters.forEach { (column, value) -> eq(column, value) } } }.decodeList<JsonObject>()

    private suspend fun rowCount(table: String, filters: Map<String, String> = emptyMap()): Long =
        checkNotNull(backend.from(table).select {
            count(Count.EXACT)
            limit(1)
            filter { filters.forEach { (column, value) -> eq(column, value) } }
        }.countOrNull())

    private suspend fun expectValidationRejection(block: suspend () -> Unit) {
        var rejected = false
        try { block() } catch (failure: PostgrestRestException) {
            // Only a server-side validation exception counts, not network/auth/missing-RPC errors.
            captureStatus(failure)
            report("REJECTION", safeDiagnostic())
            verify(failure.code == "P0001")
            rejected = true
        }
        verify(rejected)
    }

    private fun JsonObject.text(name: String) = getValue(name).jsonPrimitive.content
    private fun marker(kind: String) = "REALTEST_${kind}_${UUID.randomUUID()}"
    private fun verify(result: Boolean) { check(result) { "REALTEST verification failed" } }
    private fun report(id: String, result: String) {
        Log.i("RealBackendDeviceTest", "${id.replace(Regex("[^A-Za-z0-9_-]"), "_")} $result")
    }
}
