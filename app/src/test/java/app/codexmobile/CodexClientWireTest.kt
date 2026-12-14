package app.codexmobile

import app.codexmobile.data.CodexClient
import app.codexmobile.data.CodexRpcException
import app.codexmobile.data.CodexWireEvent
import app.codexmobile.data.codexJson
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class CodexClientWireTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun handshakeRpcAndBidirectionalApprovalRoundtrip() = runBlocking {
        val approvalReplyReceived = CompletableDeferred<JsonObject>()
        val authHeaderCaptured = CompletableDeferred<String?>()

        server.enqueue(
            MockResponse().withWebSocketUpgrade(
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        // Recorded in recordedRequest below
                    }

                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                        webSocket.close(1000, null)
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        val msg = codexJson.parseToJsonElement(text).jsonObject
                        val method = msg["method"]?.jsonPrimitive?.content
                        val id = msg["id"]
                        when {
                            method == "initialize" -> {
                                webSocket.send(
                                    """{"id":$id,"result":{"userAgent":"codex-test/0.156.1","codexHome":"/home/.codex"}}""",
                                )
                            }
                            method == "initialized" -> {
                                // Emit a server notification and a server approval request
                                webSocket.send(
                                    """{"method":"item/agentMessage/delta","params":{"threadId":"t1","turnId":"u1","itemId":"m1","delta":"hi"}}""",
                                )
                                webSocket.send(
                                    """{"id":77,"method":"item/commandExecution/requestApproval","params":{"threadId":"t1","turnId":"u1","itemId":"c1","command":"echo ok","startedAtMs":1}}""",
                                )
                            }
                            method == "model/list" -> {
                                webSocket.send("""{"id":$id,"result":{"data":[]}}""")
                            }
                            method == "fail/test" -> {
                                webSocket.send("""{"id":$id,"error":{"code":-32601,"message":"Method not found"}}""")
                            }
                            method == null && id?.jsonPrimitive?.content == "77" -> {
                                approvalReplyReceived.complete(msg["result"]!!.jsonObject)
                            }
                        }
                    }
                },
            ),
        )

        val client = CodexClient()
        val wsUrl = server.url("/").toString().replaceFirst("http://", "ws://")

        val deltaDeferred = CompletableDeferred<CodexWireEvent.Notification>()
        val reqDeferred = CompletableDeferred<CodexWireEvent.ServerRequest>()
        val collector = launch {
            client.events.collect { ev ->
                if (ev is CodexWireEvent.Notification && ev.method == "item/agentMessage/delta") {
                    deltaDeferred.complete(ev)
                } else if (ev is CodexWireEvent.ServerRequest && ev.method == "item/commandExecution/requestApproval") {
                    reqDeferred.complete(ev)
                }
            }
        }

        val initRes = client.connect(wsUrl, authToken = "secret-cap-token")
        assertEquals("codex-test/0.156.1", initRes["userAgent"]?.jsonPrimitive?.content)

        val recorded = server.takeRequest()
        authHeaderCaptured.complete(recorded.getHeader("Authorization"))
        assertEquals("Bearer secret-cap-token", authHeaderCaptured.await())

        // Verify unary RPC
        val modelsRes = client.call("model/list") as JsonObject
        assertTrue(modelsRes.containsKey("data"))

        // Verify RPC error mapping
        try {
            client.call("fail/test")
            fail("Expected CodexRpcException")
        } catch (e: CodexRpcException) {
            assertEquals(-32601, e.code)
        }

        // Verify streaming notification arrived
        val delta = withTimeout(5000) { deltaDeferred.await() }
        assertEquals("hi", delta.params["delta"]?.jsonPrimitive?.content)

        // Verify server -> client approval request & client response roundtrip
        val srvReq = withTimeout(5000) { reqDeferred.await() }
        assertEquals(JsonPrimitive(77), srvReq.idRaw)
        client.respondToServerRequest(srvReq.idRaw, buildJsonObject { put("decision", "accept") })

        val reply = withTimeout(5000) { approvalReplyReceived.await() }
        assertEquals("accept", reply["decision"]?.jsonPrimitive?.content)

        collector.cancel()
        client.disconnect()
    }
}
