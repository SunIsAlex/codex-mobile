package app.codexmobile.data

import app.codexmobile.data.CodexParser.arr
import app.codexmobile.data.CodexParser.long
import app.codexmobile.data.CodexParser.obj
import app.codexmobile.data.CodexParser.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.Base64
import java.util.concurrent.TimeUnit

data class DirectHistoryImage(
    val mimeType: String,
    val bytes: ByteArray,
)

data class DirectHistoryTurn(
    val role: String,
    val text: String,
    val images: List<DirectHistoryImage> = emptyList(),
)

data class DirectRequest(
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val history: List<DirectHistoryTurn>,
    val systemPrompt: String = "",
    val reasoningEffort: String? = null,
    val includeReasoningSummary: Boolean = false,
)

sealed class DirectEvent {
    data class TextDelta(val delta: String) : DirectEvent()
    data class ReasoningDelta(val delta: String) : DirectEvent()
    data class Completed(val usage: DirectUsage?) : DirectEvent()
    data class Incomplete(val reason: String, val usage: DirectUsage?) : DirectEvent()
    data class Failed(val message: String) : DirectEvent()
}

interface DirectChatClient {
    fun stream(request: DirectRequest): Flow<DirectEvent>
    suspend fun fetchModels(baseUrl: String, apiKey: String): Result<List<String>>
}

class OkHttpDirectChatClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        // Never leak Authorization headers across unexpected HTTP redirects.
        .followRedirects(false)
        .followSslRedirects(false)
        .build(),
) : DirectChatClient {

    override fun stream(request: DirectRequest): Flow<DirectEvent> = callbackFlow {
        val url = "${request.baseUrl.trimEnd('/')}/responses"
        val bodyJson = buildRequestPayload(request).toString()
        val httpReq = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${request.apiKey.trim()}")
            .header("Content-Type", "application/json")
            .header("Accept", "text/event-stream")
            .post(bodyJson.toRequestBody(JSON_MEDIA))
            .build()

        val call = httpClient.newCall(httpReq)
        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) {
                    val errBody = runCatching { resp.body?.string().orEmpty() }.getOrDefault("")
                    val errMsg = extractApiErrorMessage(resp.code, errBody)
                    trySend(DirectEvent.Failed(errMsg))
                    close()
                    return@callbackFlow
                }

                val source = resp.body?.source()
                if (source == null) {
                    trySend(DirectEvent.Failed("Empty response stream"))
                    close()
                    return@callbackFlow
                }

                var currentEvent: String? = null
                val dataLines = mutableListOf<String>()
                var sawTerminal = false

                fun dispatchFrame() {
                    if (dataLines.isEmpty()) {
                        currentEvent = null
                        return
                    }
                    val payload = dataLines.joinToString("\n").trim()
                    dataLines.clear()
                    val evName = currentEvent
                    currentEvent = null
                    if (payload.isEmpty() || payload == "[DONE]") return

                    val parsed = parseSsePayload(evName, payload)
                    if (parsed != null) {
                        if (parsed is DirectEvent.Completed || parsed is DirectEvent.Incomplete || parsed is DirectEvent.Failed) {
                            sawTerminal = true
                        }
                        trySend(parsed)
                    }
                }

                while (!source.exhausted()) {
                    val line = source.readUtf8Line() ?: break
                    when {
                        line.isEmpty() -> dispatchFrame()
                        line.startsWith(":") -> Unit // SSE comment / keepalive
                        line.startsWith("event:") -> currentEvent = line.removePrefix("event:").trim()
                        line.startsWith("data:") -> dataLines += line.removePrefix("data:").trimStart()
                    }
                }
                // Flush trailing frame if stream closed without final blank line
                dispatchFrame()

                if (!sawTerminal && !call.isCanceled()) {
                    trySend(DirectEvent.Incomplete("Stream ended unexpectedly", null))
                }
            }
        } catch (t: Throwable) {
            if (!call.isCanceled()) {
                val msg = when (t) {
                    is IOException -> t.message ?: "Network error"
                    else -> t.message ?: t.javaClass.simpleName
                }
                trySend(DirectEvent.Failed(msg))
            }
        } finally {
            close()
        }

        awaitClose {
            call.cancel()
        }
    }.flowOn(Dispatchers.IO)

    override suspend fun fetchModels(baseUrl: String, apiKey: String): Result<List<String>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val url = "${baseUrl.trimEnd('/')}/models"
                val req = Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer ${apiKey.trim()}")
                    .get()
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        throw IOException(extractApiErrorMessage(resp.code, raw))
                    }
                    val obj = codexJson.parseToJsonElement(raw).jsonObject
                    val ids = obj.arr("data")?.mapNotNull { el ->
                        (el as? JsonObject)?.str("id")
                    }.orEmpty()
                    DirectModelCatalog.filterChatModels(ids)
                }
            }
        }

    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        fun buildRequestPayload(request: DirectRequest): JsonObject {
            val caps = DirectModelCatalog.capabilitiesFor(request.model)
            return buildJsonObject {
                put("model", request.model)
                put("stream", true)
                put("store", false)

                if (request.systemPrompt.isNotBlank()) {
                    put("instructions", request.systemPrompt.trim())
                }

                put("input", buildJsonArray {
                    for (turn in request.history) {
                        if (turn.role == "assistant") {
                            add(buildJsonObject {
                                put("role", "assistant")
                                put("content", turn.text)
                            })
                        } else {
                            val hasImages = caps.supportsVision && turn.images.isNotEmpty()
                            if (!hasImages) {
                                add(buildJsonObject {
                                    put("role", "user")
                                    put("content", turn.text)
                                })
                            } else {
                                add(buildJsonObject {
                                    put("role", "user")
                                    put("content", buildJsonArray {
                                        if (turn.text.isNotBlank()) {
                                            add(buildJsonObject {
                                                put("type", "input_text")
                                                put("text", turn.text)
                                            })
                                        }
                                        for (img in turn.images) {
                                            val b64 = Base64.getEncoder().encodeToString(img.bytes)
                                            add(buildJsonObject {
                                                put("type", "input_image")
                                                put("image_url", "data:${img.mimeType};base64,$b64")
                                            })
                                        }
                                    })
                                })
                            }
                        }
                    }
                })

                val eff = request.reasoningEffort?.trim()?.lowercase()?.takeIf {
                    it.isNotEmpty() && it != "default" && it != "none"
                }
                if (caps.supportsReasoning && (eff != null || request.includeReasoningSummary)) {
                    put("reasoning", buildJsonObject {
                        if (eff != null && (caps.supportedEfforts.isEmpty() || eff in caps.supportedEfforts)) {
                            put("effort", eff)
                        }
                        if (request.includeReasoningSummary && caps.supportsSummary) {
                            put("summary", "auto")
                        }
                    })
                }
            }
        }

        fun parseSsePayload(eventName: String?, payload: String): DirectEvent? {
            val obj = runCatching { codexJson.parseToJsonElement(payload) as? JsonObject }.getOrNull() ?: return null
            val type = obj.str("type") ?: eventName.orEmpty()
            return when (type) {
                "response.output_text.delta" -> {
                    val delta = obj.str("delta").orEmpty()
                    if (delta.isNotEmpty()) DirectEvent.TextDelta(delta) else null
                }
                "response.reasoning_summary_text.delta" -> {
                    val delta = obj.str("delta").orEmpty()
                    if (delta.isNotEmpty()) DirectEvent.ReasoningDelta(delta) else null
                }
                "response.reasoning_summary_part.added" -> DirectEvent.ReasoningDelta("\n")
                "response.completed" -> {
                    val respObj = obj.obj("response")
                    val usage = respObj?.obj("usage")?.let { parseUsage(it) }
                        ?: obj.obj("usage")?.let { parseUsage(it) }
                    DirectEvent.Completed(usage)
                }
                "response.incomplete" -> {
                    val respObj = obj.obj("response")
                    val reason = respObj?.obj("incomplete_details")?.str("reason")
                        ?: obj.str("reason")
                        ?: "incomplete"
                    val usage = respObj?.obj("usage")?.let { parseUsage(it) }
                    DirectEvent.Incomplete(reason, usage)
                }
                "response.failed" -> {
                    val respObj = obj.obj("response")
                    val msg = respObj?.obj("error")?.str("message")
                        ?: obj.obj("error")?.str("message")
                        ?: obj.str("message")
                        ?: "Response failed"
                    DirectEvent.Failed(msg)
                }
                "error" -> {
                    val msg = obj.obj("error")?.str("message")
                        ?: obj.str("message")
                        ?: "API stream error"
                    DirectEvent.Failed(msg)
                }
                else -> null
            }
        }

        fun parseUsage(u: JsonObject): DirectUsage {
            val inDetails = u.obj("input_tokens_details")
            val outDetails = u.obj("output_tokens_details")
            return DirectUsage(
                input = u.long("input_tokens") ?: 0L,
                cached = inDetails?.long("cached_tokens") ?: 0L,
                output = u.long("output_tokens") ?: 0L,
                reasoning = outDetails?.long("reasoning_tokens") ?: 0L,
            )
        }

        fun extractApiErrorMessage(httpCode: Int, rawBody: String): String {
            val parsedMsg = runCatching {
                val o = codexJson.parseToJsonElement(rawBody).jsonObject
                o.obj("error")?.str("message") ?: o.str("message")
            }.getOrNull()
            return when {
                !parsedMsg.isNullOrBlank() -> "HTTP $httpCode: $parsedMsg"
                httpCode == 401 -> "HTTP 401: Invalid API key"
                httpCode == 429 -> "HTTP 429: Rate limit or quota exceeded"
                else -> "HTTP $httpCode"
            }
        }
    }
}
