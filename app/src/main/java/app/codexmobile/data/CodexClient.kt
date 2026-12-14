package app.codexmobile.data

import app.codexmobile.data.CodexParser.obj
import app.codexmobile.data.CodexParser.str
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

sealed class CodexWireEvent {
    data class Notification(val method: String, val params: JsonObject) : CodexWireEvent()
    data class ServerRequest(val idRaw: JsonElement, val method: String, val params: JsonObject) : CodexWireEvent()
    data class Closed(val reason: String?) : CodexWireEvent()
}

class CodexRpcException(val code: Int, message: String) : IOException("RPC $code: $message")

/**
 * Direct OkHttp WebSocket JSON-RPC 2.0 client for `codex app-server`.
 * Supports optional Bearer capability-token auth, `/healthz` + `/readyz` checks,
 * concurrent RPC request routing, server notifications, and bidirectional server requests.
 */
class CodexClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .pingInterval(25, TimeUnit.SECONDS)
        .build(),
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val nextId = AtomicInteger(1)
    private val pending = ConcurrentHashMap<String, CompletableDeferred<JsonElement>>()

    @Volatile
    private var webSocket: WebSocket? = null

    @Volatile
    private var connectedFlag: Boolean = false

    private val _events = MutableSharedFlow<CodexWireEvent>(extraBufferCapacity = 512)
    val events: SharedFlow<CodexWireEvent> = _events

    val isConnected: Boolean get() = connectedFlag && webSocket != null

    suspend fun probeHealth(httpBaseUrl: String): Boolean = withContext(Dispatchers.IO) {
        val url = "${httpBaseUrl.trimEnd('/')}/healthz"
        runCatching {
            val req = Request.Builder().url(url).get().build()
            httpClient.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }

    suspend fun connect(wsUrl: String, authToken: String?, timeoutMs: Long = 12_000L): JsonObject {
        disconnect("reconnecting")

        val openSignal = CompletableDeferred<Unit>()
        val reqBuilder = Request.Builder().url(wsUrl)
        if (!authToken.isNullOrBlank()) {
            reqBuilder.header("Authorization", "Bearer ${authToken.trim()}")
        }

        val listener = object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                connectedFlag = true
                openSignal.complete(Unit)
            }

            override fun onMessage(ws: WebSocket, text: String) {
                handleIncoming(text)
            }

            override fun onClosing(ws: WebSocket, code: Int, reason: String) {
                ws.close(1000, null)
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                val msg = reason.ifBlank { "Closed ($code)" }
                handleDrop(ws, msg)
                if (!openSignal.isCompleted) {
                    openSignal.completeExceptionally(IOException(msg))
                }
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                val msg = response?.let { "HTTP ${it.code}: ${it.message}" } ?: (t.message ?: "Connection failed")
                handleDrop(ws, msg)
                if (!openSignal.isCompleted) {
                    openSignal.completeExceptionally(IOException(msg, t))
                }
            }
        }

        val ws = httpClient.newWebSocket(reqBuilder.build(), listener)
        webSocket = ws

        withTimeout(timeoutMs) { openSignal.await() }

        // Mandatory Codex app-server handshake: initialize -> initialized
        val initParams = buildJsonObject {
            put("clientInfo", buildJsonObject {
                put("name", "codex-mobile")
                put("version", "0.1.0")
            })
            put("capabilities", buildJsonObject {
                put("experimentalApi", true)
            })
        }
        val initRes = call("initialize", initParams, timeoutMs = timeoutMs)
        notify("initialized", buildJsonObject {})
        return initRes as? JsonObject ?: buildJsonObject {}
    }

    fun disconnect(reason: String = "client_disconnect") {
        val ws = webSocket
        webSocket = null
        connectedFlag = false
        failAllPending(IOException(reason))
        ws?.close(1000, reason.take(120))
    }

    suspend fun call(
        method: String,
        params: JsonObject = buildJsonObject {},
        timeoutMs: Long = 30_000L,
    ): JsonElement {
        val ws = webSocket ?: throw IOException("Not connected to codex app-server")
        val idNum = nextId.getAndIncrement()
        val idKey = idNum.toString()
        val deferred = CompletableDeferred<JsonElement>()
        pending[idKey] = deferred

        val frame = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", idNum)
            put("method", method)
            put("params", params)
        }
        if (!ws.send(frame.toString())) {
            pending.remove(idKey)
            throw IOException("Failed to send RPC $method")
        }

        return try {
            withTimeout(timeoutMs) { deferred.await() }
        } catch (t: Throwable) {
            pending.remove(idKey)
            throw t
        }
    }

    fun notify(method: String, params: JsonObject = buildJsonObject {}): Boolean {
        val ws = webSocket ?: return false
        val frame = buildJsonObject {
            put("jsonrpc", "2.0")
            put("method", method)
            put("params", params)
        }
        return ws.send(frame.toString())
    }

    fun respondToServerRequest(idRaw: JsonElement, result: JsonObject): Boolean {
        val ws = webSocket ?: return false
        val frame = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", idRaw)
            put("result", result)
        }
        return ws.send(frame.toString())
    }

    fun respondErrorToServerRequest(idRaw: JsonElement, code: Int, message: String): Boolean {
        val ws = webSocket ?: return false
        val frame = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", idRaw)
            put("error", buildJsonObject {
                put("code", code)
                put("message", message)
            })
        }
        return ws.send(frame.toString())
    }

    private fun handleIncoming(text: String) {
        val obj = runCatching { codexJson.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return
        val idEl = obj["id"]
        val method = obj.str("method")

        if (idEl != null && method == null) {
            // Response to a client request
            val idKey = when (idEl) {
                is JsonPrimitive -> idEl.content
                else -> idEl.toString()
            }
            val waiter = pending.remove(idKey) ?: return
            val errObj = obj.obj("error")
            if (errObj != null) {
                val code = (errObj["code"] as? JsonPrimitive)?.content?.toIntOrNull() ?: -1
                val msg = errObj.str("message") ?: "Unknown RPC error"
                waiter.completeExceptionally(CodexRpcException(code, msg))
            } else {
                waiter.complete(obj["result"] ?: buildJsonObject {})
            }
            return
        }

        if (idEl != null && method != null) {
            // Server -> Client interactive request (approval, requestUserInput, elicitation)
            val params = obj.obj("params") ?: buildJsonObject {}
            scope.launch {
                _events.emit(CodexWireEvent.ServerRequest(idEl, method, params))
            }
            return
        }

        if (method != null) {
            // Server notification
            val params = obj.obj("params") ?: buildJsonObject {}
            scope.launch {
                _events.emit(CodexWireEvent.Notification(method, params))
            }
        }
    }

    private fun handleDrop(ws: WebSocket, reason: String) {
        if (webSocket !== ws) return
        webSocket = null
        connectedFlag = false
        failAllPending(IOException(reason))
        scope.launch {
            _events.emit(CodexWireEvent.Closed(reason))
        }
    }

    private fun failAllPending(cause: Throwable) {
        val keys = pending.keys.toList()
        for (k in keys) {
            pending.remove(k)?.completeExceptionally(cause)
        }
    }
}
