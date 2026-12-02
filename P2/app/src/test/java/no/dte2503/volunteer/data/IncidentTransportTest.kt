package no.dte2503.volunteer.data

import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.storage.Storage
import io.ktor.client.engine.HttpClientEngineBase
import io.ktor.client.engine.HttpClientEngineConfig
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.*
import io.ktor.http.content.OutgoingContent
import io.ktor.utils.io.InternalAPI
import io.ktor.util.date.GMTDate
import io.ktor.utils.io.ByteReadChannel
import java.io.IOException
import io.ktor.client.engine.callContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.After
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(InternalAPI::class, ExperimentalCoroutinesApi::class)
class IncidentTransportTest {
    @Before fun setUp() { Dispatchers.setMain(StandardTestDispatcher()) }
    @After fun tearDown() { Dispatchers.resetMain() }
    private val userId = "00000000-0000-0000-0000-000000000001"
    private val incidentId = "00000000-0000-0000-0000-000000000002"
    private val draft get() = IncidentDraft(description = "Missing route sign", id = incidentId)

    @Test fun committedResponseLossRecoversWithoutDeletingReferencedPhoto() = runTest {
        val engine = IncidentEngine(commit = true, loseResponse = true)
        withBackend(engine) { backend ->
            val receipt = backend.submitIncident(draft, byteArrayOf(1, 2, 3), "image/png")
            assertEquals(incidentId, receipt.id)
            assertEquals(engine.photoPath, receipt.photoPath)
            assertEquals("image/png", engine.mime)
            assertEquals(0, engine.deletes)
            backend.submitIncident(draft, byteArrayOf(1, 2, 3), "image/png")
            assertEquals(1, engine.uploads)
            assertEquals(1, engine.rpcCalls)
        }
    }

    @Test fun unavailableRecoveryKeepsPhotoAndRetryUsesOriginalId() = runTest {
        val engine = IncidentEngine(commit = true, loseResponse = true, failRecovery = true)
        withBackend(engine) { backend ->
            assertTrue(runCatching { backend.submitIncident(draft, byteArrayOf(1), "image/webp") }.isFailure)
            assertEquals(0, engine.deletes)
            engine.failRecovery = false
            val receipt = backend.submitIncident(draft, byteArrayOf(1), "image/webp")
            assertEquals(incidentId, receipt.id)
            assertEquals(1, engine.uploads)
            assertEquals(listOf(incidentId), engine.ids)
        }
    }

    @Test fun uncommittedTimeoutCanRetryWithoutCreatingAnotherIdentity() = runTest {
        val engine = IncidentEngine(commit = false, loseResponse = true)
        withBackend(engine) { backend ->
            assertTrue(runCatching { backend.submitIncident(draft, null, null) }.isFailure)
            engine.commit = true
            engine.loseResponse = false
            assertEquals(incidentId, backend.submitIncident(draft, null, null).id)
            assertEquals(listOf(incidentId, incidentId), engine.ids)
        }
    }

    @Test fun cancellationNeverDeletesUploadedPhotoOrRunsRecovery() = runTest {
        val engine = IncidentEngine(cancel = true)
        withBackend(engine) { backend ->
            assertTrue(runCatching { backend.submitIncident(draft, byteArrayOf(1), "image/jpeg") }.exceptionOrNull() is CancellationException)
            assertEquals(0, engine.deletes)
            assertEquals(1, engine.lookups)
        }
    }

    @Test fun missingRpcKeepsSavedIdentityAndExplainsBackendRequirementWithoutLegacyFallback() = runTest {
        val engine = IncidentEngine(missingRpc = true)
        withBackend(engine) { backend ->
            assertTrue(runCatching { backend.submitIncident(draft, null, null) }.exceptionOrNull() is IncidentsNotDeployedException)
            assertEquals(listOf(incidentId), engine.ids)
            assertEquals(0, engine.uploads)
            assertEquals(0, engine.deletes)
        }
    }

    private suspend fun withBackend(engine: IncidentEngine, test: suspend (SupabaseVolunteerRepository) -> Unit) {
        val client = createSupabaseClient("https://incident-test.invalid", "fixture-key") {
            httpEngine = engine
            install(Auth) {
                sessionManager = io.github.jan.supabase.auth.MemorySessionManager()
                codeVerifierCache = io.github.jan.supabase.auth.MemoryCodeVerifierCache()
                autoLoadFromStorage = false; autoSaveToStorage = false; alwaysAutoRefresh = false
                enableLifecycleCallbacks = false
            }
            install(Postgrest)
            install(Storage) { resumable { cache = io.github.jan.supabase.storage.resumable.MemoryResumableCache() } }
        }
        try {
            client.auth.signInWith(Email) { email = "fixture@example.org"; password = "fixture-password" }
            test(SupabaseVolunteerRepository(client))
        } finally { client.close() }
    }

    private inner class IncidentEngine(
        var commit: Boolean = true, var loseResponse: Boolean = false, var failRecovery: Boolean = false, val cancel: Boolean = false, val missingRpc: Boolean = false,
    ) : HttpClientEngineBase("isolated-incident-test") {
        override val config = HttpClientEngineConfig()
        override val supportedCapabilities = setOf(io.ktor.client.plugins.HttpTimeoutCapability)
        var uploads = 0
        var deletes = 0
        var rpcCalls = 0
        var lookups = 0
        var photoPath: String? = null
        var mime: String? = null
        var committed = false
        val ids = mutableListOf<String>()
        override suspend fun execute(data: HttpRequestData): HttpResponseData {
            val path = data.url.encodedPath
            var responseStatus = HttpStatusCode.OK
            val body = when {
                path == "/auth/v1/token" -> """{"access_token":"fixture-token","token_type":"bearer","expires_in":3600,"refresh_token":"fixture-refresh","user":{"id":"$userId","aud":"authenticated","role":"authenticated","email":"fixture@example.org","app_metadata":{},"user_metadata":{},"created_at":"2026-12-01T00:00:00Z"}}"""
                path == "/rest/v1/incidents" -> {
                    lookups++
                    assertEquals("eq.$incidentId", data.url.parameters["id"])
                    assertEquals("eq.$userId", data.url.parameters["volunteer_id"])
                    if (rpcCalls > 0 && failRecovery) throw IOException("Lookup unavailable")
                    if (committed) receipt() else "[]"
                }
                path.startsWith("/storage/v1/object/incident-photos/") && data.method == HttpMethod.Post -> {
                    uploads++
                    photoPath = path.substringAfter("/incident-photos/")
                    assertTrue(photoPath!!.startsWith("$userId/$incidentId/"))
                    mime = (data.body as OutgoingContent).contentType?.toString() ?: data.headers[HttpHeaders.ContentType]
                    buildJsonObject { put("Key", "incident-photos/$photoPath"); put("Id", incidentId) }.toString()
                }
                path == "/rest/v1/rpc/submit_incident_idempotent" -> {
                    rpcCalls++
                    val json = Json.parseToJsonElement((data.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()).jsonObject
                    ids += json.getValue("incident_id").jsonPrimitive.content
                    if (cancel) throw CancellationException("Cancelled request")
                    if (missingRpc) {
                        responseStatus = HttpStatusCode.NotFound
                        """{"code":"PGRST202","message":"Could not find the function public.submit_incident_idempotent in the schema cache","details":null,"hint":null}"""
                    } else {
                        committed = commit
                        if (loseResponse) throw IOException("Response lost")
                        receipt()
                    }
                }
                path.startsWith("/storage/v1/object/incident-photos") && data.method == HttpMethod.Delete -> { deletes++; "[]" }
                else -> error("Unexpected isolated request: ${data.method.value} $path")
            }
            return HttpResponseData(responseStatus, GMTDate(), Headers.build { append(HttpHeaders.ContentType, "application/json") }, HttpProtocolVersion.HTTP_1_1, ByteReadChannel(body), callContext())
        }
        private fun receipt() = buildJsonArray { add(buildJsonObject {
            put("id", incidentId); put("submitted_at", "2026-12-01T00:00:00Z"); put("photo_path", photoPath?.let(::JsonPrimitive) ?: JsonNull)
        }) }.toString()
    }
}
