# Direct Chat Mode — Engineering Blueprint

**Architecture principle:** Direct Chat is an independent execution path, not a lightweight configuration of Agent mode. Share presentation components, settings infrastructure, and attachment utilities, but never initialize or depend on `codex app-server` for Direct Chat.

```text
HomeScreen
 ├─ Agent       → SessionScreen → CodexRepository → WebSocket JSON-RPC
 └─ Direct Chat → DirectChatScreen → DirectChatRepository
                                      ├─ DirectChatClient → HTTPS SSE
                                      └─ DirectChatStore  → Local JSON
```

Target near-zero application-added prompt overhead (~20 tokens for simple messages; actual API framing varies), with no agent instructions, tool schemas, workspace context, or implicit system prompt.

## 1. Data & Security

Extend `data/CodexSettings.kt`:

| Identifier | Default | Storage |
|---|---|---|
| `directApiKey` | `""` | Keystore AES-GCM encrypted |
| `directBaseUrl` | `https://api.openai.com/v1` | Preferences |
| `directDefaultModel` | `"gpt-5-mini"` | Preferences |
| `directSystemPrompt` | `""` | Preferences |
| `directReasoningEffort` | `null` | Preferences |
| `lastChatMode` | `AGENT` | Preferences |

Reuse existing `authToken` encryption helpers with a separate preference entry and fresh encryption IV.

- Never log authorization headers, image payloads, or API keys.
- Require HTTPS by default; disable automatic redirects for authenticated requests.
- Bind credentials to the configured endpoint; require confirmation/re-entry when changing hosts.
- Exclude secrets and direct conversation files from Android backups.
- Keep Agent credentials and Direct Chat credentials completely independent.

## 2. Streaming Client — `data/DirectChatClient.kt`

Use existing OkHttp and kotlinx-serialization dependencies. No OpenAI SDK required.

```kotlin
interface DirectChatClient {
    fun stream(request: DirectRequest): Flow<DirectEvent>
    suspend fun fetchModels(): List<String>
}
```

### Request construction

`POST ${directBaseUrl.trimEnd('/')}/responses`

```json
{
  "model": "gpt-5-mini",
  "stream": true,
  "store": false,
  "input": [
    {
      "role": "user",
      "content": [
        {"type": "input_text", "text": "Explain this image"},
        {
          "type": "input_image",
          "image_url": "data:image/jpeg;base64,..."
        }
      ]
    }
  ],
  "reasoning": {
    "effort": "low",
    "summary": "auto"
  }
}
```

- Send previous conversation turns as input history; assistant text can use string `content`.
- Include `instructions` only when `directSystemPrompt.isNotBlank()`.
- Emit `reasoning` fields only for supported models; make summaries opt-in.
- Maintain `DirectModelCapabilities` for supported effort values, vision, and summaries. Unknown compatible models default to minimal request fields.
- Reuse `Attachments.kt` for image decoding, resizing, MIME detection, and Base64 encoding.

### SSE processing

Read `ResponseBody.source()` on `Dispatchers.IO`. Parse complete SSE frames, joining multiline `data:` fields until blank-line delimiters.

| SSE event | `DirectEvent` |
|---|---|
| `response.output_text.delta` | `TextDelta(text)` |
| `response.reasoning_summary_text.delta` | `ReasoningDelta(text)` |
| `response.completed` | `Completed(usage)` |
| `response.incomplete` | `Incomplete(reason)` |
| `response.failed`, `error` | `Failed(message)` |

Use `Json { ignoreUnknownKeys = true }`. Ignore unknown events and SSE comments. Treat unexpected EOF as interrupted, not completed.

Connect coroutine cancellation to `Call.cancel()` and close response bodies reliably. Configure a streaming-appropriate read timeout.

`GET $baseUrl/models` → parse `data[].id`, sort, cache per endpoint, and allow manual model entry.

## 3. Persistence & Repository

### `data/DirectChatModels.kt`

```kotlin
@Serializable
data class DirectUsage(
    val input: Long = 0,
    val cached: Long = 0,
    val output: Long = 0,
    val reasoning: Long = 0
)

enum class DirectMessageStatus {
    STREAMING, COMPLETE, CANCELLED, INTERRUPTED, FAILED
}
```

Define `DirectConversation`, `DirectMessage`, `DirectAttachment`, and `DirectChatSummary` with UUIDs, timestamps, model, effort, text, reasoning summary, attachment references, status and nullable usage.

### `data/DirectChatStore.kt`

```text
filesDir/direct_chats/
 ├─ index.json
 ├─ <conversationId>.json
 └─ attachments/<conversationId>/<imageId>.jpg
```

- Use `AtomicFile`, `Mutex`, `Dispatchers.IO`, and versioned JSON.
- Treat conversation files as authoritative; rebuild corrupt/stale indexes.
- Persist images separately, never duplicate Base64 in JSON.
- Implement `list()`, `load()`, `save()`, `rename()`, `delete()`, `clear()`.
- Recover stale `STREAMING` messages as `INTERRUPTED` after process death.

### `data/DirectChatRepository.kt`

Expose:

```kotlin
val conversations: StateFlow<List<DirectChatSummary>>
val activeChat: StateFlow<DirectConversation?>
val streaming: StateFlow<Boolean>

fun createChat()
fun send(text: String, images: List<DirectAttachment>)
fun stop()
fun regenerate(messageId: String)
```

Accumulate deltas in memory, publish UI updates every ~50 ms, checkpoint every ~1 second, and flush immediately on terminal events. Serialize generations per conversation.

Map usage from `response.usage`:

- `input_tokens`
- `input_tokens_details.cached_tokens`
- `output_tokens`
- `output_tokens_details.reasoning_tokens`

Cached and reasoning tokens are subsets, **not additional tokens**. Total = input + output. Display unavailable usage as `—`.

## 4. UX Integration

### `HomeScreen.kt` / `NavHost.kt`

Add `ChatMode.AGENT` and `ChatMode.DIRECT` segmented selector.

- Agent retains existing connection-dependent behavior.
- Direct displays local conversations and **New Chat**, regardless of server connectivity.
- Register `direct/{conversationId}` independently of Agent connection guards.

### `ui/DirectChatScreen.kt`

```text
‹  Conversation title              ⋮
   gpt-5-mini ▾      Effort: Low ▾
────────────────────────────────────
                     User message
                     [Image thumbnail]

 ▸ Reasoning summary
 Assistant RichText response
 [Inline SVG / HTML preview]

 ↑ 128  Cached 64  ↓ 312  Reason 80
 Copy · Regenerate
────────────────────────────────────
 ＋  Message...              Send ■
```

- Reuse `RichText`, `InlineArtifactCard`, `ArtifactPreviewDialog`, and `ImageUi` without duplicating rendering logic.
- Collapsible reasoning summary displays only API-provided summaries.
- `LazyColumn` with stable message IDs and scroll-aware auto-follow.
- Replace Send with Stop while streaming; preserve partial output.
- Regenerate from history preceding the selected assistant response.
- Show model-specific effort choices and disable unsupported attachments.

### `SettingsScreen.kt`

Add **Direct Chat** section:

- Masked API Key with reveal/replace.
- Editable Base URL.
- **Test & Fetch Models** with actionable HTTP errors.
- Default model and reasoning effort.
- Optional short System Prompt with token-overhead hint.
- Clear local conversations with confirmation.

## 5. Test Plan

| Layer | Coverage |
|---|---|
| Request builder | Empty prompt omission, role history, image encoding, capability gating |
| `MockWebServer` | Fragmented SSE, multiline frames, Unicode, summaries, completion usage |
| Failure handling | 401/429/500, malformed events, premature EOF, cancellation |
| Store | Atomic writes, corrupted index recovery, process restart, attachment cleanup |
| Repository | Delta ordering, regeneration, partial persistence, token accounting |
| Compose UI | Disconnected Agent → Direct Chat works, model selection, previews, Stop |

**Delivery order:** Settings → Client + SSE tests → Store → Repository → Navigation → Chat UI → Settings UI → regression testing.

**Acceptance criterion:** With Termux and `codex app-server` completely stopped, users can launch the app, configure their API key, send streaming multimodal messages, render LaTeX/SVG/HTML, inspect token usage, and reopen persisted conversations.