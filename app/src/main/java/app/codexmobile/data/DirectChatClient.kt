package app.codexmobile.data

import app.codexmobile.data.CodexParser.arr
import app.codexmobile.data.CodexParser.long
import app.codexmobile.data.CodexParser.obj
import app.codexmobile.data.CodexParser.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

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
    val provider: DirectProvider = DirectProvider.OPENAI,
) {
    val usesChatCompletions: Boolean
        get() = provider == DirectProvider.OPENROUTER || baseUrl.contains("openrouter.ai", ignoreCase = true)
}

sealed class DirectEvent {
    data class TextDelta(val delta: String) : DirectEvent()
    data class ReasoningDelta(val delta: String) : DirectEvent()
    data class Completed(val usage: DirectUsage?) : DirectEvent()
    data class Incomplete(val reason: String, val usage: DirectUsage?) : DirectEvent()
    data class Failed(val message: String) : DirectEvent()
}

interface DirectChatClient {
    fun stream(request: DirectRequest): Flow<DirectEvent>
    suspend fun fetchModels(
        baseUrl: String,
        apiKey: String,
        provider: DirectProvider = DirectProvider.OPENAI,
    ): Result<List<String>>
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

    override fun stream(request: DirectRequest): Flow<DirectEvent> = flow {
        val isChatCompletions = request.usesChatCompletions
        val endpoint = if (isChatCompletions) "chat/completions" else "responses"
        val url = "${request.baseUrl.trimEnd('/')}/$endpoint"
        val bodyJson = if (isChatCompletions) {
            buildChatCompletionsPayload(request).toString()
        } else {
            buildRequestPayload(request).toString()
        }

        val reqBuilder = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${request.apiKey.trim()}")
            .header("Content-Type", "application/json")
            .header("Accept", "text/event-stream")
            .post(bodyJson.toRequestBody(JSON_MEDIA))
        if (isChatCompletions) {
            reqBuilder.header("HTTP-Referer", OPENROUTER_REFERER)
            reqBuilder.header("X-Title", OPENROUTER_TITLE)
        }

        val call = httpClient.newCall(reqBuilder.build())
        val cancelHandle = coroutineContext[Job]?.invokeOnCompletion {
            call.cancel()
        }
        try {
            val response = suspendCancellableCoroutine<Response> { cont ->
                cont.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (cont.isActive) cont.resumeWithException(e)
                    }

                    override fun onResponse(call: Call, response: Response) {
                        if (cont.isActive) {
                            cont.resume(response)
                        } else {
                            response.close()
                        }
                    }
                })
            }

            response.use { resp ->
                if (!resp.isSuccessful) {
                    val errBody = runCatching { resp.body?.string().orEmpty() }.getOrDefault("")
                    val errMsg = extractApiErrorMessage(resp.code, errBody)
                    emit(DirectEvent.Failed(errMsg))
                    return@flow
                }

                val source = resp.body?.source()
                if (source == null) {
                    emit(DirectEvent.Failed("Empty response stream"))
                    return@flow
                }

                var currentEvent: String? = null
                val dataLines = mutableListOf<String>()
                var sawTerminal = false
                var latestUsage: DirectUsage? = null
                var sawDone = false

                suspend fun dispatchFrame() {
                    if (dataLines.isEmpty()) {
                        currentEvent = null
                        return
                    }
                    val payload = dataLines.joinToString("\n").trim()
                    dataLines.clear()
                    val evName = currentEvent
                    currentEvent = null
                    if (payload.isEmpty()) return
                    if (payload == "[DONE]") {
                        sawDone = true
                        if (isChatCompletions && !sawTerminal) {
                            sawTerminal = true
                            emit(DirectEvent.Completed(latestUsage))
                        }
                        return
                    }

                    if (isChatCompletions) {
                        val events = parseChatCompletionsChunk(payload)
                        for (ev in events) {
                            when (ev) {
                                is DirectEvent.Completed -> {
                                    if (ev.usage != null) latestUsage = ev.usage
                                }
                                is DirectEvent.Incomplete -> {
                                    sawTerminal = true
                                    emit(ev.copy(usage = ev.usage ?: latestUsage))
                                }
                                is DirectEvent.Failed -> {
                                    sawTerminal = true
                                    emit(ev)
                                }
                                else -> emit(ev)
                            }
                        }
                    } else {
                        val parsed = parseSsePayload(evName, payload)
                        if (parsed != null) {
                            if (parsed is DirectEvent.Completed || parsed is DirectEvent.Incomplete || parsed is DirectEvent.Failed) {
                                sawTerminal = true
                            }
                            emit(parsed)
                        }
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
                    if (isChatCompletions && sawDone) {
                        emit(DirectEvent.Completed(latestUsage))
                    } else {
                        emit(DirectEvent.Incomplete("Stream ended unexpectedly", latestUsage))
                    }
                }
            }
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            if (!call.isCanceled()) {
                val msg = when (t) {
                    is IOException -> t.message ?: "Network error"
                    else -> t.message ?: t.javaClass.simpleName
                }
                emit(DirectEvent.Failed(msg))
            }
        } finally {
            cancelHandle?.dispose()
            call.cancel()
        }
    }.flowOn(Dispatchers.IO)

    override suspend fun fetchModels(
        baseUrl: String,
        apiKey: String,
        provider: DirectProvider,
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatching {
            val url = "${baseUrl.trimEnd('/')}/models"
            val builder = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer ${apiKey.trim()}")
                .get()
            if (provider == DirectProvider.OPENROUTER || baseUrl.contains("openrouter.ai", ignoreCase = true)) {
                builder.header("HTTP-Referer", OPENROUTER_REFERER)
                builder.header("X-Title", OPENROUTER_TITLE)
            }
            httpClient.newCall(builder.build()).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IOException(extractApiErrorMessage(resp.code, raw))
                }
                val obj = codexJson.parseToJsonElement(raw).jsonObject
                val ids = obj.arr("data")?.mapNotNull { el ->
                    (el as? JsonObject)?.str("id")
                }.orEmpty()
                DirectModelCatalog.filterChatModels(ids, provider)
            }
        }
    }

    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private const val OPENROUTER_REFERER = "https://github.com/SunIsAlex/codex-mobile"
        private const val OPENROUTER_TITLE = "Codex Mobile"

        /** Builds an OpenAI `/v1/responses` streaming request payload. */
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

        /** Builds an OpenRouter / Chat Completions `/v1/chat/completions` streaming request payload. */
        fun buildChatCompletionsPayload(request: DirectRequest): JsonObject {
            val caps = DirectModelCatalog.capabilitiesFor(request.model)
            return buildJsonObject {
                put("model", request.model)
                put("stream", true)
                put("stream_options", buildJsonObject {
                    put("include_usage", true)
                })

                put("messages", buildJsonArray {
                    if (request.systemPrompt.isNotBlank()) {
                        add(buildJsonObject {
                            put("role", "system")
                            put("content", request.systemPrompt.trim())
                        })
                    }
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
                                                put("type", "text")
                                                put("text", turn.text)
                                            })
                                        }
                                        for (img in turn.images) {
                                            val b64 = Base64.getEncoder().encodeToString(img.bytes)
                                            add(buildJsonObject {
                                                put("type", "image_url")
                                                put("image_url", buildJsonObject {
                                                    put("url", "data:${img.mimeType};base64,$b64")
                                                })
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
                if (caps.supportsReasoning && eff != null) {
                    put("reasoning", buildJsonObject {
                        put("effort", eff)
                        if (!request.includeReasoningSummary) {
                            put("exclude", true)
                        }
                    })
                }
            }
        }

        /** Parses an OpenRouter / Chat Completions SSE chunk into zero or more [DirectEvent]s. */
        fun parseChatCompletionsChunk(payload: String): List<DirectEvent> {
            val obj = runCatching { codexJson.parseToJsonElement(payload) as? JsonObject }.getOrNull() ?: return emptyList()
            val errObj = obj.obj("error")
            if (errObj != null) {
                val msg = errObj.str("message") ?: "OpenRouter stream error"
                return listOf(DirectEvent.Failed(msg))
            }

            val out = mutableListOf<DirectEvent>()
            val choice = obj.arr("choices")?.firstOrNull() as? JsonObject
            val delta = choice?.obj("delta")
            if (delta != null) {
                val reasoning = delta.str("reasoning") ?: delta.str("reasoning_content")
                if (!reasoning.isNullOrEmpty()) {
                    out += DirectEvent.ReasoningDelta(reasoning)
                }
                val content = delta.str("content")
                if (!content.isNullOrEmpty()) {
                    out += DirectEvent.TextDelta(content)
                }
            }
            val usageObj = obj.obj("usage")
            if (usageObj != null) {
                out += DirectEvent.Completed(parseChatCompletionsUsage(usageObj))
            }
            val finishReason = choice?.str("finish_reason")
            if (finishReason == "length" || finishReason == "content_filter") {
                out += DirectEvent.Incomplete(finishReason, usageObj?.let { parseChatCompletionsUsage(it) })
            }
            return out
        }

        fun parseChatCompletionsUsage(u: JsonObject): DirectUsage {
            val promptDetails = u.obj("prompt_tokens_details")
            val compDetails = u.obj("completion_tokens_details")
            return DirectUsage(
                input = u.long("prompt_tokens") ?: u.long("input_tokens") ?: 0L,
                cached = promptDetails?.long("cached_tokens") ?: 0L,
                output = u.long("completion_tokens") ?: u.long("output_tokens") ?: 0L,
                reasoning = compDetails?.long("reasoning_tokens") ?: 0L,
            )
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
