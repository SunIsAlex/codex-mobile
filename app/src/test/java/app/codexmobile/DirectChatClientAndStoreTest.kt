package app.codexmobile

import app.codexmobile.data.DirectChatStore
import app.codexmobile.data.DirectConversation
import app.codexmobile.data.DirectEvent
import app.codexmobile.data.DirectHistoryImage
import app.codexmobile.data.DirectHistoryTurn
import app.codexmobile.data.DirectMessage
import app.codexmobile.data.DirectMessageStatus
import app.codexmobile.data.DirectRequest
import app.codexmobile.data.OkHttpDirectChatClient
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DirectChatClientAndStoreTest {
    private lateinit var server: MockWebServer
    private lateinit var tmpDir: File

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        tmpDir = Files.createTempDirectory("direct-chat-test").toFile()
    }

    @After
    fun tearDown() {
        server.shutdown()
        tmpDir.deleteRecursively()
    }

    @Test
    fun requestBuilderRespectsTokenMinimalismAndCapabilities() {
        // Non-reasoning model with empty system prompt must omit `instructions` and `reasoning`
        val leanReq = DirectRequest(
            baseUrl = "https://api.openai.com/v1",
            apiKey = "sk-test",
            model = "gpt-4o-mini",
            history = listOf(DirectHistoryTurn("user", "Hi")),
            systemPrompt = "",
            reasoningEffort = "low",
            includeReasoningSummary = true,
        )
        val leanPayload = OkHttpDirectChatClient.buildRequestPayload(leanReq)
        assertFalse(leanPayload.containsKey("instructions"))
        assertFalse(leanPayload.containsKey("reasoning"))
        assertEquals("false", leanPayload["store"]?.jsonPrimitive?.content)

        // Reasoning model with image + instructions includes reasoning + data URL
        val richReq = DirectRequest(
            baseUrl = "https://api.openai.com/v1",
            apiKey = "sk-test",
            model = "gpt-6.3-astra",
            history = listOf(
                DirectHistoryTurn(
                    role = "user",
                    text = "Describe",
                    images = listOf(DirectHistoryImage("image/jpeg", byteArrayOf(1, 2, 3))),
                ),
            ),
            systemPrompt = "Be concise.",
            reasoningEffort = "low",
            includeReasoningSummary = true,
        )
        val richPayload = OkHttpDirectChatClient.buildRequestPayload(richReq)
        assertEquals("Be concise.", richPayload["instructions"]?.jsonPrimitive?.content)
        val reasoning = richPayload["reasoning"]?.jsonObject
        assertNotNull(reasoning)
        assertEquals("low", reasoning!!["effort"]?.jsonPrimitive?.content)
        assertEquals("auto", reasoning["summary"]?.jsonPrimitive?.content)
        val contentArr = richPayload["input"]!!.jsonArray[0].jsonObject["content"]!!.jsonArray
        assertEquals(2, contentArr.size)
        assertTrue(contentArr[1].jsonObject["image_url"]!!.jsonPrimitive.content.startsWith("data:image/jpeg;base64,"))
    }

    @Test
    fun sseStreamParsesMultilineFramesUnicodeAndUsageWithoutDoubleCounting() = runBlocking {
        val sseBody = buildString {
            append(": keepalive\n\n")
            append("event: response.reasoning_summary_text.delta\n")
            append("data: {\"type\":\"response.reasoning_summary_text.delta\",\"delta\":\"Thinking...\"}\n\n")
            append("event: response.output_text.delta\n")
            append("data: {\"type\":\"response.output_text.delta\",\n")
            append("data: \"delta\":\"你好, \"}\n\n")
            append("event: response.output_text.delta\n")
            append("data: {\"type\":\"response.output_text.delta\",\"delta\":\"Astra!\"}\n\n")
            append("event: response.unknown_future_event\n")
            append("data: {\"type\":\"response.unknown_future_event\"}\n\n")
            append("event: response.completed\n")
            append("data: {\"type\":\"response.completed\",\"response\":{\"usage\":{\"input_tokens\":128,\"input_tokens_details\":{\"cached_tokens\":64},\"output_tokens\":312,\"output_tokens_details\":{\"reasoning_tokens\":80}}}}\n\n")
        }
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(sseBody),
        )

        val client = OkHttpDirectChatClient()
        val req = DirectRequest(
            baseUrl = server.url("/v1").toString().trimEnd('/'),
            apiKey = "sk-test-123",
            model = "gpt-6.3-astra",
            history = listOf(DirectHistoryTurn("user", "Hi")),
        )

        val events = client.stream(req).toList()
        val recorded = server.takeRequest()
        assertEquals("Bearer sk-test-123", recorded.getHeader("Authorization"))
        assertEquals("/v1/responses", recorded.path)

        val text = events.filterIsInstance<DirectEvent.TextDelta>().joinToString("") { it.delta }
        val reason = events.filterIsInstance<DirectEvent.ReasoningDelta>().joinToString("") { it.delta }
        val completed = events.filterIsInstance<DirectEvent.Completed>().single()

        assertEquals("你好, Astra!", text)
        assertEquals("Thinking...", reason)
        assertNotNull(completed.usage)
        assertEquals(128L, completed.usage!!.input)
        assertEquals(64L, completed.usage!!.cached)
        assertEquals(312L, completed.usage!!.output)
        assertEquals(80L, completed.usage!!.reasoning)
        assertEquals(440L, completed.usage!!.total) // input + output, NOT double counting subsets
    }

    @Test
    fun sseHandlesHttpErrorsAndPrematureEof() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(401)
                .setBody("""{"error":{"message":"Incorrect API key provided"}}"""),
        )
        val client = OkHttpDirectChatClient()
        val baseUrl = server.url("/v1").toString().trimEnd('/')
        val errEvents = client.stream(
            DirectRequest(baseUrl, "bad-key", "gpt-6-luna", listOf(DirectHistoryTurn("user", "hi"))),
        ).toList()
        val failed = errEvents.filterIsInstance<DirectEvent.Failed>().single()
        assertTrue(failed.message.contains("401"))
        assertTrue(failed.message.contains("Incorrect API key"))

        // Premature EOF without response.completed -> Incomplete
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody("event: response.output_text.delta\ndata: {\"type\":\"response.output_text.delta\",\"delta\":\"partial\"}\n\n"),
        )
        val eofEvents = client.stream(
            DirectRequest(baseUrl, "sk-ok", "gpt-6-luna", listOf(DirectHistoryTurn("user", "hi"))),
        ).toList()
        assertTrue(eofEvents.any { it is DirectEvent.Incomplete })
    }

    @Test
    fun storeRecoversStreamingCrashRebuildsCorruptIndexAndCleansAttachments() = runBlocking {
        val store = DirectChatStore(tmpDir)
        val att = store.saveAttachment("c1", "img1", "pic.jpg", "image/jpeg", byteArrayOf(9, 8, 7))
        assertTrue(File(att.localPath).exists())

        val conv = DirectConversation(
            id = "c1",
            title = "Crash test",
            model = "gpt-6-luna",
            messages = listOf(
                DirectMessage(id = "u1", role = "user", text = "hi", attachments = listOf(att)),
                DirectMessage(id = "a1", role = "assistant", text = "half", status = DirectMessageStatus.STREAMING),
            ),
        )
        store.save(conv)

        // Corrupt index.json to verify auto-rebuild from authoritative conversation files
        File(tmpDir, "index.json").writeText("{corrupt json")
        val list = store.list()
        assertEquals(1, list.size)
        assertEquals("Crash test", list[0].title)

        // Loading recovers stale STREAMING as INTERRUPTED
        val loaded = store.load("c1")
        assertNotNull(loaded)
        assertEquals(DirectMessageStatus.INTERRUPTED, loaded!!.messages[1].status)

        // Deleting cleans up conversation JSON and attachment directory
        store.delete("c1")
        assertNull(store.load("c1"))
        assertFalse(File(att.localPath).exists())
        assertTrue(store.list().isEmpty())
    }
}
