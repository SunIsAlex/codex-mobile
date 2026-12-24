package app.codexmobile

import app.codexmobile.data.CodexParser
import app.codexmobile.data.CodexReducer
import app.codexmobile.data.CodexSettings
import app.codexmobile.data.DiffLine
import app.codexmobile.data.DiffParser
import app.codexmobile.data.InteractionKind
import app.codexmobile.data.ThreadState
import app.codexmobile.data.ThreadSummary
import app.codexmobile.data.codexJson
import app.codexmobile.data.turnStartParams
import app.codexmobile.data.withPermissions
import kotlinx.serialization.json.JsonArray
import app.codexmobile.ui.ArtifactKind
import app.codexmobile.ui.LatexBlock
import app.codexmobile.ui.MarkdownSegment
import app.codexmobile.ui.MediaEmbed
import app.codexmobile.ui.RenderableFence
import app.codexmobile.ui.classifyArtifactKind
import app.codexmobile.ui.isLocalAttachmentTarget
import app.codexmobile.ui.isRenderableCodeFence
import app.codexmobile.ui.parseBlocks
import app.codexmobile.ui.resolveAttachmentPath
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CodexProtocolAndReducerTest {
    @Test
    fun neverDoesNotGrantAccessAndExplicitSandboxUsesTurnSchema() {
        fun params(mode: String?) = turnStartParams("t1", JsonArray(emptyList()), "", "", "never", mode)
        assertFalse("sandboxPolicy" in params(null))
        for ((mode, type) in mapOf(
            "workspace-write" to "workspaceWrite",
            "danger-full-access" to "dangerFullAccess",
            "read-only" to "readOnly",
        )) {
            val payload = params(mode)
            assertEquals(JsonPrimitive("never"), payload["approvalPolicy"])
            assertEquals(JsonObject(mapOf("type" to JsonPrimitive(type))), payload["sandboxPolicy"])
            assertFalse("sandbox" in payload)
        }
    }

    @Test
    fun resumedThreadUsesServerPermissionsAndTracksUpdates() {
        val state = ThreadState(ThreadSummary(id = "t1", title = "", preview = "", cwd = "/home"))
        val resumed = state.withPermissions(codexJson.parseToJsonElement(
            """{"approvalPolicy":"never","sandbox":{"type":"workspaceWrite"}}""",
        ).jsonObject)
        assertEquals("never", resumed.approvalPolicy)
        assertEquals("workspace-write", resumed.sandboxMode)
        val updated = CodexReducer.applyNotification(resumed, "thread/settings/updated", codexJson.parseToJsonElement(
            """{"threadSettings":{"approvalPolicy":"on-request","sandboxPolicy":{"type":"readOnly"}}}""",
        ).jsonObject)
        assertEquals("read-only", updated.sandboxMode)
        assertEquals("on-request", updated.approvalPolicy)
    }


    @Test
    fun parsePairingDeepLinksAndUrls() {
        val dl = CodexSettings.parsePairingInput("codexmobile://pair?host=127.0.0.1&port=8780&token=abc123")
        assertNotNull(dl)
        assertEquals("127.0.0.1", dl!!.host)
        assertEquals(8780, dl.port)
        assertEquals("ws", dl.scheme)
        assertEquals("abc123", dl.token)
        assertTrue(dl.isLoopback)
        assertEquals("ws://127.0.0.1:8780", dl.wsUrl)

        val remote = CodexSettings.parsePairingInput("codexmobile://pair?url=wss%3A%2F%2F100.64.0.5%3A9443&token=xyz")
        assertNotNull(remote)
        assertEquals("100.64.0.5", remote!!.host)
        assertEquals(9443, remote.port)
        assertEquals("wss", remote.scheme)
        assertEquals("xyz", remote.token)
        assertFalse(remote.isLoopback)

        val bare = CodexSettings.parsePairingInput("127.0.0.1:8780")
        assertNotNull(bare)
        assertEquals("ws://127.0.0.1:8780", bare!!.wsUrl)
    }

    @Test
    fun parseModelsAndRateLimitsFromCodex0156Fixture() {
        val modelsJson = codexJson.parseToJsonElement(
            """
            {
              "data": [
                {
                  "id": "gpt-6-luna",
                  "model": "gpt-6-luna",
                  "displayName": "GPT-6-Luna",
                  "description": "Fast model",
                  "hidden": false,
                  "isDefault": true,
                  "defaultReasoningEffort": "medium",
                  "supportedReasoningEfforts": [
                    {"reasoningEffort": "low", "description": "Fast"},
                    {"reasoningEffort": "high", "description": "Deep"}
                  ],
                  "inputModalities": ["text", "image"]
                }
              ]
            }
            """.trimIndent(),
        ).jsonObject
        val models = CodexParser.parseModels(modelsJson)
        assertEquals(1, models.size)
        assertEquals("GPT-6-Luna", models[0].displayName)
        assertTrue(models[0].isDefault)
        assertEquals(2, models[0].supportedReasoningEfforts.size)

        val rlJson = codexJson.parseToJsonElement(
            """
            {
              "ordinaryUsageAllowed": true,
              "rateLimits": {
                "limitId": "codex",
                "primary": {"usedPercent": 17, "windowDurationMins": 43200, "resetsAt": 1799653122},
                "secondary": null,
                "credits": {"hasCredits": false, "unlimited": false, "balance": null},
                "planType": "free"
              }
            }
            """.trimIndent(),
        ).jsonObject
        val limits = CodexParser.parseRateLimits(rlJson)
        assertEquals(1, limits.size)
        assertEquals(17, limits[0].primary?.usedPercent)
        assertEquals("free", limits[0].planType)
    }

    @Test
    fun reducerMergesStreamingDeltasAndCompletionSnapshots() {
        var state = ThreadState(
            ThreadSummary(id = "t1", title = "", preview = "", cwd = "/home"),
        )

        state = CodexReducer.applyNotification(
            state,
            "turn/started",
            codexJson.parseToJsonElement("""{"threadId":"t1","turn":{"id":"turn1","status":"inProgress"}}""").jsonObject,
        )
        assertTrue(state.isRunning)
        assertEquals("turn1", state.activeTurnId)

        state = CodexReducer.applyNotification(
            state,
            "item/reasoning/summaryTextDelta",
            codexJson.parseToJsonElement("""{"threadId":"t1","turnId":"turn1","itemId":"r1","delta":"Checking files"}""").jsonObject,
        )
        state = CodexReducer.applyNotification(
            state,
            "item/agentMessage/delta",
            codexJson.parseToJsonElement("""{"threadId":"t1","turnId":"turn1","itemId":"m1","delta":"Hello "}""").jsonObject,
        )
        state = CodexReducer.applyNotification(
            state,
            "item/agentMessage/delta",
            codexJson.parseToJsonElement("""{"threadId":"t1","turnId":"turn1","itemId":"m1","delta":"Codex!"}""").jsonObject,
        )
        state = CodexReducer.applyNotification(
            state,
            "item/commandExecution/outputDelta",
            codexJson.parseToJsonElement("""{"threadId":"t1","turnId":"turn1","itemId":"c1","delta":"line1\n"}""").jsonObject,
        )
        state = CodexReducer.applyNotification(
            state,
            "item/completed",
            codexJson.parseToJsonElement(
                """{"threadId":"t1","turnId":"turn1","item":{"type":"commandExecution","id":"c1","command":"ls","cwd":"/home","status":"completed","exitCode":0,"aggregatedOutput":"line1\nline2\n"}}""",
            ).jsonObject,
        )
        state = CodexReducer.applyNotification(
            state,
            "turn/diff/updated",
            codexJson.parseToJsonElement("""{"threadId":"t1","turnId":"turn1","diff":"--- a/foo.txt\n+++ b/foo.txt\n@@ -1,1 +1,2 @@\n a\n+b\n"}""").jsonObject,
        )
        // Unknown notification must be safely ignored
        state = CodexReducer.applyNotification(
            state,
            "future/unknownNotification",
            JsonObject(emptyMap()),
        )
        state = CodexReducer.applyNotification(
            state,
            "turn/completed",
            codexJson.parseToJsonElement("""{"threadId":"t1","turn":{"id":"turn1","status":"completed"}}""").jsonObject,
        )

        assertFalse(state.isRunning)
        assertEquals(3, state.orderedItems.size)
        assertEquals("Checking files", state.itemsById["r1"]?.reasoningSummary)
        assertEquals("Hello Codex!", state.itemsById["m1"]?.text)
        assertEquals(0, state.itemsById["c1"]?.exitCode)
        assertTrue(state.itemsById["c1"]?.commandOutput?.contains("line2") == true)

        val diffs = DiffParser.parseUnifiedDiff(state.latestDiff)
        assertEquals(1, diffs.size)
        assertEquals("foo.txt", diffs[0].path)
        assertEquals(1, diffs[0].additions)
        assertEquals(0, diffs[0].deletions)
        assertTrue(diffs[0].lines.any { it.type == DiffLine.Type.Add && it.text == "b" })
    }

    @Test
    fun parseServerApprovalAndUserInputRequests() {
        val approval = CodexParser.parseServerRequest(
            JsonPrimitive(42),
            "item/commandExecution/requestApproval",
            codexJson.parseToJsonElement(
                """{"threadId":"t1","turnId":"u1","itemId":"c1","command":"rm -rf build","cwd":"/tmp","reason":"Clean build"}""",
            ).jsonObject,
        )
        assertEquals("42", approval.requestId)
        assertEquals(InteractionKind.CommandApproval, approval.kind)
        assertEquals("rm -rf build", approval.command)

        val question = CodexParser.parseServerRequest(
            JsonPrimitive("req-9"),
            "item/tool/requestUserInput",
            codexJson.parseToJsonElement(
                """{"threadId":"t1","turnId":"u1","itemId":"q1","isBlocking":true,"questions":[{"id":"env","header":"Target","question":"Which env?","options":[{"label":"Staging","description":"Safe"}]}]}""",
            ).jsonObject,
        )
        assertEquals(InteractionKind.UserInput, question.kind)
        assertEquals(1, question.questions.size)
        assertEquals("Staging", question.questions[0].options[0].label)
    }

    @Test
    fun parsesMarkdownSvgHtmlAttachmentsAndResolvesPaths() {
        val md = """
            Created a neon-themed SVG.

            [Download the SVG](./intelligence.svg)

            ![AI Intelligence Rankings](./intelligence.svg)
        """.trimIndent()
        val blocks = parseBlocks(md)
        val media = blocks.filterIsInstance<MediaEmbed>()
        assertEquals(1, media.size)
        assertEquals("AI Intelligence Rankings", media[0].alt)
        assertEquals("./intelligence.svg", media[0].target)

        assertTrue(isLocalAttachmentTarget("./intelligence.svg"))
        assertTrue(isLocalAttachmentTarget("demo.html"))
        assertFalse(isLocalAttachmentTarget("https://example.com/a.svg"))

        assertEquals(
            "/data/data/com.termux/files/home/.agy-termux-musl/intelligence.svg",
            resolveAttachmentPath("./intelligence.svg", "/data/data/com.termux/files/home/.agy-termux-musl"),
        )
        assertEquals(
            "/tmp/report.html",
            resolveAttachmentPath("file:///tmp/report.html", "/home"),
        )
        assertEquals(ArtifactKind.Svg, classifyArtifactKind("intelligence.svg"))
        assertEquals(ArtifactKind.Html, classifyArtifactKind("index.html"))
        assertEquals(ArtifactKind.Image, classifyArtifactKind("shot.png"))
        assertEquals(ArtifactKind.Svg, isRenderableCodeFence("svg", "<svg></svg>"))
        assertEquals(ArtifactKind.Html, isRenderableCodeFence("html", "<div>hi</div>"))

        // GFM tables stay intact in MarkdownSegment for multiplatform-markdown-renderer-m3
        val tableMd = """
            | Model | Score |
            | --- | ---: |
            | GPT-6.3 | 98 |

            $$ E = mc^2 $$

            ```svg
            <svg viewBox="0 0 10 10"></svg>
            ```
        """.trimIndent()
        val tBlocks = parseBlocks(tableMd)
        assertTrue(tBlocks.any { it is MarkdownSegment && it.markdown.contains("| Model | Score |") })
        assertTrue(tBlocks.any { it is LatexBlock && it.formula == "E = mc^2" })
        assertTrue(tBlocks.any { it is RenderableFence && it.kind == ArtifactKind.Svg })
    }
}
