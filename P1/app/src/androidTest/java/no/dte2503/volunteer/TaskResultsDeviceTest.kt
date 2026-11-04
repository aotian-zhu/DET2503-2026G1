package no.dte2503.volunteer

import android.graphics.Bitmap
import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.logging.LogLevel
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.exception.PostgrestRestException
import io.github.jan.supabase.storage.Storage
import io.github.jan.supabase.storage.storage
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.put
import no.dte2503.volunteer.data.*
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.AssumptionViolatedException
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

@RunWith(AndroidJUnit4::class)
class TaskResultsDeviceTest {
    private var client: SupabaseClient? = null
    private var stage = "setup"
    private var scope = "READ_ONLY"
    @get:Rule val suppressRequestDetails = TestRule { base, _ -> object : Statement() {
        override fun evaluate() {
            try { base.evaluate() }
            catch (skip: AssumptionViolatedException) { throw skip }
            catch (failure: Throwable) {
                report("stage=$stage result=FAIL ${codes(failure)}")
                throw AssertionError("Task results test failed at $stage; request details suppressed")
            }
        }
    } }
    @After fun closeClient() = runBlocking { client?.close(); client = null }

    private fun codes(failure: Throwable): String {
        val sql = (failure as? PostgrestRestException)?.code?.takeIf { it.matches(Regex("(?:[A-Z0-9]{5}|PGRST[0-9]{3})")) } ?: "NONE_OR_OTHER"
        val http = (failure as? RestException)?.statusCode?.takeIf { it in 100..599 }?.toString() ?: "NONE"
        return "sqlstate=$sql http=$http"
    }

    private fun report(value: String) {
        InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply {
            putString("stream", "TASK_RESULTS_$scope $value\n")
        })
    }

    private suspend fun <T> step(name: String, action: suspend () -> T): T {
        stage = name
        return action().also { report("stage=$stage result=PASS") }
    }

    private suspend fun repository(): SupabaseVolunteerRepository {
        val args = InstrumentationRegistry.getArguments()
        val expectedUser = args.getString("expectedTestUserId")
        assumeTrue("Authorize current account or supply expected user", args.getString("useCurrentAccount") == "true" || !expectedUser.isNullOrBlank())
        assumeTrue("Backend not configured", BuildConfig.SUPABASE_URL.isNotBlank() && BuildConfig.SUPABASE_ANON_KEY.isNotBlank())
        val backend = createSupabaseClient(BuildConfig.SUPABASE_URL.trim(), BuildConfig.SUPABASE_ANON_KEY.trim()) {
            defaultLogLevel = LogLevel.NONE
            install(Auth); install(Postgrest); install(Storage)
        }
        client = backend
        val repo = SupabaseVolunteerRepository(backend)
        step("restore_session") { check(repo.restoreSession()) }
        step("server_identity") {
            val userId = checkNotNull(repo.signedInUserId)
            if (!expectedUser.isNullOrBlank()) check(userId == expectedUser)
            check(backend.auth.retrieveUserForCurrentSession(updateSession = false).id == userId)
        }
        return repo
    }

    private suspend fun snapshot(repo: SupabaseVolunteerRepository) {
        val tasks = repo.loadVolunteerData().tasks
        val submissions = repo.loadTaskSubmissions()
        listOf("task-test-102", "task-test-103", "task-test-104").forEach { id ->
            val task = tasks.single { it.id == id }
            val results = submissions.filter { it.taskId == id }
            val raw = decodeResponse(checkNotNull(client).from("task_submissions").select { filter { eq("task_id", id) } }.data)
            val statuses = raw.joinToString { it.jsonObject.getValue("status").jsonPrimitive.content }
            val reviewEmpty = raw.all { it.jsonObject.getValue("feedback").toString() == "null" && it.jsonObject.getValue("reviewed_at").toString() == "null" }
            report("stage=snapshot taskId=$id taskStatus=${task.status} resultCount=${results.size} databaseStatuses=$statuses reviewFieldsEmpty=$reviewEmpty")
        }
    }

    @Test fun readOnlyDeploymentAndCandidateTasks() = runBlocking {
        assumeTrue("Explicit read-only opt-in required", InstrumentationRegistry.getArguments().getString("runTaskResultsReadOnlyCheck") == "true")
        withTimeout(90_000) {
            val repo = repository()
            step("snapshot") { snapshot(repo) }
            step("bucket_authenticated_list") { checkNotNull(client).storage.from("task-results").list(checkNotNull(repo.signedInUserId)) { limit = 1 }; Unit }
        }
    }

    @Test fun authorizedTextResultIsReadBackAndIdempotent() = runBlocking { verifyResult(false) }
    @Test fun authorizedPhotoResultIsPrivateAndReadBack() = runBlocking { verifyResult(true) }

    private suspend fun verifyResult(photo: Boolean) {
        val args = InstrumentationRegistry.getArguments()
        scope = if (photo) "PHOTO" else "TEXT"
        assumeTrue("Explicit opt-in and deployed migration required", args.getString("runTaskResultsTests") == "true" && args.getString("taskResultsMigrationDeployed") == "true")
        val taskId = args.getString(if (photo) "resultPhotoTaskId" else "resultTextTaskId")
        assumeTrue("Explicit authorized task required", !taskId.isNullOrBlank())
        check(taskId == if (photo) "task-test-103" else "task-test-102")
        withTimeout(120_000) {
            val repo = repository()
            val backend = checkNotNull(client)
            val userId = checkNotNull(repo.signedInUserId)
            val tasks = step("load_account_tasks") { repo.loadVolunteerData().tasks }
            check(tasks.single { it.id == taskId }.status == TaskStatus.DONE)
            val protectedTask = tasks.single { it.id == "task-test-104" }
            val before = step("load_results_before") { repo.loadTaskSubmissions() }
            val id = UUID.nameUUIDFromBytes("REALTEST_TASK_RESULT_v1:$userId:$taskId".toByteArray()).toString()
            report("stage=stable_id resultId=$id taskId=$taskId")
            assumeTrue("Do not repeat successful writes; stable ID retained for read-only recovery", before.none { it.taskId == taskId })
            val description = "REALTEST_TASK_RESULT_${if (photo) "PHOTO" else "TEXT"}_$id"
            suspend fun rpc(resultId: String, target: String, text: String, path: String? = null): String = backend.postgrest.rpc("submit_task_result", buildJsonObject {
                put("result_id", resultId); put("result_task_id", target); put("result_description", text)
                path?.let { put("result_photo_path", it) }
            }).data
            step("missing_photo_rejected") {
                val missing = UUID.randomUUID().toString()
                expectRejected("P0001", 400) { rpc(missing, checkNotNull(taskId), "REALTEST missing photo", "$userId/$missing/${UUID.randomUUID()}.png") }
            }
            step("foreign_photo_path_rejected") {
                expectRejected("P0001", 400) { rpc(UUID.randomUUID().toString(), checkNotNull(taskId), "REALTEST foreign photo", "${UUID.randomUUID()}/${UUID.randomUUID()}/${UUID.randomUUID()}.png") }
            }
            val bytes = if (photo) {
                val bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
                try { ByteArrayOutputStream().use { output -> check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)); output.toByteArray() } } finally { bitmap.recycle() }
            } else null
            val path = if (photo) "$userId/$id/$id.png" else null
            if (bytes != null) step("upload_2x2_png") {
                backend.storage.from("task-results").upload(checkNotNull(path), bytes) { upsert = false; contentType = io.ktor.http.ContentType.Image.PNG }
            }
            // Direct RPC avoids any repository orphan-cleanup DELETE under the no-deletion authorization.
            val response = step("submit_rpc") {
                try { rpc(id, checkNotNull(taskId), description, path) }
                catch (failure: Exception) {
                    report("stage=submit_response_uncertain ${codes(failure)} resultId=$id")
                    stage = "recover_same_id_read_only"
                    val recovered = repo.loadTaskSubmissions().singleOrNull { it.id == id }
                    report("stage=$stage found=${recovered != null}")
                    if (recovered == null) throw failure
                    null
                }
            }
            val first = step("read_back") {
                repo.loadTaskSubmissions().single { it.id == id }.also {
                    check(it.taskId == taskId && it.description == description && it.photoPath == path)
                    check(it.status == ReviewStatus.SUBMITTED && it.feedback == null && it.reviewedAt == null)
                    if (response != null) check(decodeResponse(response) == decodeResponse(backend.from("task_submissions").select { filter { eq("id", id) } }.data))
                }
            }
            step("stable_id_rpc_idempotency") {
                val repeated = rpc(id, checkNotNull(taskId), "REALTEST retry must not overwrite")
                val read = backend.from("task_submissions").select { filter { eq("id", id) } }.data
                check(decodeResponse(repeated) == decodeResponse(read))
                check(repo.loadTaskSubmissions().single { it.id == id } == first)
            }
            if (bytes != null) {
                step("authenticated_photo_download") { check(repo.loadResultPhoto(checkNotNull(path)).contentEquals(bytes)) }
                step("public_photo_access_denied") {
                    val status = withContext(Dispatchers.IO) {
                        val connection = URL("${BuildConfig.SUPABASE_URL.trim().trimEnd('/')}/storage/v1/object/public/task-results/$path").openConnection() as HttpURLConnection
                        try { connection.connectTimeout = 15000; connection.readTimeout = 15000; connection.instanceFollowRedirects = false; connection.responseCode } finally { connection.disconnect() }
                    }
                    check(status in setOf(400, 403, 404))
                    report("stage=public_photo_access_denied http=$status")
                }
                report("stage=referenced_photo_delete result=NOT_TESTED reason=USER_PROHIBITS_DELETE_REQUESTS")
            }
            step("new_id_duplicate_rejected") {
                expectRejected("P0001", 400) { rpc(UUID.randomUUID().toString(), checkNotNull(taskId), "REALTEST duplicate rejected") }
            }
            step("nonexistent_task_rejected") {
                val nonexistent = "REALTEST_NONEXISTENT_${UUID.randomUUID()}"
                check(tasks.none { it.id == nonexistent })
                expectRejected("P0001", 400) { rpc(UUID.randomUUID().toString(), nonexistent, "REALTEST nonexistent task") }
            }
            val foreignTask = args.getString("unauthorizedResultTaskId")
            if (foreignTask.isNullOrBlank()) report("stage=other_users_task result=NOT_TESTED reason=NO_AUTHORIZED_FOREIGN_TASK")
            else step("authorized_foreign_task_rejected") {
                check(tasks.none { it.id == foreignTask })
                expectRejected("P0001", 400) { rpc(UUID.randomUUID().toString(), foreignTask, "REALTEST unauthorized task") }
            }
            stage = "review_fields_permission_denied"
            var denied = false
            try {
                backend.from("task_submissions").update(buildJsonObject { put("status", "APPROVED"); put("feedback", "REALTEST forbidden review") }) { filter { eq("id", id) } }
            } catch (failure: PostgrestRestException) {
                report("stage=$stage ${codes(failure)}")
                check(failure.code == "42501" && failure.statusCode == 403)
                denied = true
            } finally {
                step("review_fields_unchanged_database") {
                    val raw = decodeResponse(backend.from("task_submissions").select { filter { eq("id", id) } }.data).single().jsonObject
                    check(raw.getValue("status").jsonPrimitive.content == "PENDING")
                    check(raw.getValue("feedback").toString() == "null" && raw.getValue("reviewed_at").toString() == "null")
                }
            }
            step("review_fields_permission_denied") { check(denied) }
            step("task_reopening_rejected") { expectRejected("P0001", 400) { repo.updateTaskStatus(checkNotNull(taskId), TaskStatus.IN_PROGRESS) } }
            step("final_read_only_invariants") {
                val after = repo.loadTaskSubmissions()
                check(after.size == before.size + 1 && after.count { it.taskId == taskId } == 1)
                check(after.single { it.id == id } == first)
                check(after.filter { it.id != id } == before)
                val finalTasks = repo.loadVolunteerData().tasks
                check(finalTasks.single { it.id == taskId }.status == TaskStatus.DONE)
                check(finalTasks.single { it.id == "task-test-104" } == protectedTask)
                snapshot(repo)
            }
        }
    }

    private fun decodeResponse(data: String) = Json.parseToJsonElement(data).jsonArray

    private suspend fun expectRejected(code: String, http: Int, action: suspend () -> Unit) {
        var rejected = false
        try { action() } catch (failure: PostgrestRestException) {
            report("stage=$stage ${codes(failure)}")
            check(failure.code == code && failure.statusCode == http)
            rejected = true
        }
        check(rejected)
    }
}
