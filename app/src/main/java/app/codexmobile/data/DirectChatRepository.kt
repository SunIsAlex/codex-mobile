package app.codexmobile.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

data class DirectChatUiState(
    val provider: DirectProvider = DirectProvider.OPENAI,
    val conversations: List<DirectChatSummary> = emptyList(),
    val activeChat: DirectConversation? = null,
    val streamingChat: DirectConversation? = null,
    val models: List<String> = DirectModelCatalog.FALLBACK_MODELS,
    val fetchingModels: Boolean = false,
    val lastError: String? = null,
) {
    val isStreaming: Boolean get() = streamingChat != null
    fun isStreamingChat(chatId: String): Boolean = streamingChat?.id == chatId
}

class DirectChatRepository(
    val settings: CodexSettings,
    private val store: DirectChatStore,
    private val client: DirectChatClient = OkHttpDirectChatClient(),
) {
    constructor(context: Context, settings: CodexSettings) : this(
        settings = settings,
        store = DirectChatStore(File(context.filesDir, "direct_chats")),
        client = OkHttpDirectChatClient(),
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(
        DirectChatUiState(
            provider = settings.directProvider,
            models = settings.cachedModelsFor(settings.directProvider)
                .ifEmpty { DirectModelCatalog.fallbackModelsFor(settings.directProvider) },
        ),
    )
    val state: StateFlow<DirectChatUiState> = _state.asStateFlow()

    private val streams = StreamController(scope) { error ->
        _state.update { it.copy(lastError = error.message ?: "Chat operation failed") }
    }

    init {
        refreshList()
    }

    fun setProvider(provider: DirectProvider) {
        settings.directProvider = provider
        val models = settings.cachedModelsFor(provider)
            .ifEmpty { DirectModelCatalog.fallbackModelsFor(provider) }
        _state.update {
            it.copy(
                provider = provider,
                models = models,
                lastError = null,
            )
        }
    }

    fun toggleProvider(): DirectProvider {
        val next = settings.directProvider.toggled()
        setProvider(next)
        return next
    }

    fun clearError() {
        _state.update { it.copy(lastError = null) }
    }

    fun refreshList() {
        scope.launch {
            val list = store.list()
            _state.update { it.copy(conversations = list) }
        }
    }

    suspend fun createChat(
        model: String = settings.directDefaultModel,
        effort: String? = settings.directReasoningEffort.ifBlank { null },
    ): DirectConversation {
        val now = System.currentTimeMillis()
        val conv = DirectConversation(
            id = UUID.randomUUID().toString(),
            title = "New chat",
            model = model.ifBlank { CodexSettings.DEFAULT_DIRECT_MODEL },
            effort = effort,
            messages = emptyList(),
            createdAtMs = now,
            updatedAtMs = now,
        )
        store.save(conv)
        val list = store.list()
        _state.update { it.copy(conversations = list, activeChat = conv, lastError = null) }
        return conv
    }

    suspend fun createChatAndSend(
        text: String,
        attachments: List<PendingAttachment> = emptyList(),
        model: String = settings.directDefaultModel,
        effort: String? = settings.directReasoningEffort.ifBlank { null },
    ): String {
        val conv = createChat(model = model, effort = effort)
        send(chatId = conv.id, text = text, attachments = attachments, model = model, effort = effort)
        return conv.id
    }

    fun openChat(chatId: String) {
        streams.enqueue {
            // A live answer may be newer than the last disk checkpoint.
            while (true) {
                val current = _state.value
                if (!current.isStreamingChat(chatId)) break
                if (_state.compareAndSet(current, current.copy(activeChat = current.streamingChat, lastError = null))) {
                    return@enqueue
                }
            }
            val loaded = store.load(chatId, recoverInterrupted = !isRunning(chatId))
            if (loaded != null) {
                _state.update { it.copy(
                    activeChat = it.streamingChat?.takeIf { live -> live.id == chatId } ?: loaded,
                    lastError = null,
                ) }
            }
        }
    }

    fun updateChatModel(chatId: String, model: String, effort: String?) {
        streams.enqueue {
            if (isRunning(chatId)) error("Wait for the answer to finish before changing the model.")
            val cur = currentOrLoad(chatId) ?: return@enqueue
            val updated = cur.copy(model = model, effort = effort, updatedAtMs = System.currentTimeMillis())
            store.save(updated)
            val list = store.list()
            _state.update { st ->
                st.copy(
                    conversations = list,
                    activeChat = if (st.activeChat?.id == chatId) updated else st.activeChat,
                )
            }
        }
    }

    fun renameChat(chatId: String, title: String) {
        streams.enqueue {
            if (isRunning(chatId)) error("Wait for the answer to finish before renaming the chat.")
            val updated = store.rename(chatId, title) ?: return@enqueue
            val list = store.list()
            _state.update { st ->
                st.copy(
                    conversations = list,
                    activeChat = if (st.activeChat?.id == chatId) updated else st.activeChat,
                )
            }
        }
    }

    fun deleteChat(chatId: String) {
        streams.enqueue {
            if (isRunning(chatId)) stopAndJoin()
            store.delete(chatId)
            val list = store.list()
            _state.update { st ->
                st.copy(
                    conversations = list,
                    activeChat = if (st.activeChat?.id == chatId) null else st.activeChat,
                )
            }
        }
    }

    fun clearAllChats() {
        streams.enqueue {
            stopAndJoin()
            store.clear()
            _state.update { it.copy(conversations = emptyList(), activeChat = null) }
        }
    }

    suspend fun fetchModels(
        baseUrl: String = settings.directBaseUrl,
        apiKey: String = settings.directApiKey,
        provider: DirectProvider = settings.directProvider,
    ): Result<List<String>> {
        if (apiKey.isBlank()) {
            return Result.failure(IllegalStateException("Enter an API key first"))
        }
        _state.update { it.copy(fetchingModels = true, lastError = null) }
        val res = client.fetchModels(baseUrl, apiKey, provider)
        res.onSuccess { list ->
            val finalModels = list.ifEmpty { DirectModelCatalog.fallbackModelsFor(provider) }
            settings.setCachedModelsFor(provider, finalModels)
            _state.update { st ->
                st.copy(
                    models = if (st.provider == provider) finalModels else st.models,
                    fetchingModels = false,
                    lastError = null,
                )
            }
        }.onFailure { err ->
            _state.update { it.copy(fetchingModels = false, lastError = err.message ?: "Failed to fetch models") }
        }
        return res
    }

    fun stop() {
        streams.enqueue { stopAndJoin() }
    }

    fun send(
        chatId: String,
        text: String,
        attachments: List<PendingAttachment> = emptyList(),
        model: String? = null,
        effort: String? = null,
    ) {
        val apiKey = settings.directApiKey
        if (apiKey.isBlank()) {
            _state.update { it.copy(lastError = "Configure your OpenAI API key in Settings → Direct Chat first.") }
            return
        }
        if (text.isBlank() && attachments.isEmpty()) return
        streams.start(chatId) {
            val baseConv = currentOrLoad(chatId) ?: return@start
            val targetModel = model?.takeIf { it.isNotBlank() } ?: baseConv.model
            val targetEffort = effort ?: baseConv.effort

            // Persist image attachments to disk (never duplicate base64 inside conversation JSON)
            val savedAttachments = mutableListOf<DirectAttachment>()
            for (att in attachments) {
                if (att.isImage) {
                    savedAttachments += store.saveAttachment(
                        conversationId = baseConv.id,
                        attachmentId = att.id,
                        name = att.name,
                        mimeType = att.mimeType,
                        bytes = att.bytes,
                    )
                }
            }

            val now = System.currentTimeMillis()
            val userMsg = DirectMessage(
                id = UUID.randomUUID().toString(),
                role = "user",
                text = text.trim(),
                attachments = savedAttachments,
                status = DirectMessageStatus.COMPLETE,
                createdAtMs = now,
            )
            val autoTitle = if (baseConv.messages.isEmpty() && baseConv.title == "New chat") {
                text.trim().lineSequence().firstOrNull()?.take(60)?.ifBlank { "Image chat" } ?: "New chat"
            } else {
                baseConv.title
            }
            val withUser = baseConv.copy(
                title = autoTitle,
                model = targetModel,
                effort = targetEffort,
                messages = baseConv.messages + userMsg,
                updatedAtMs = now,
            )
            runGeneration(withUser, targetModel, targetEffort)
        }
    }

    fun regenerate(chatId: String, assistantMessageId: String) {
        val apiKey = settings.directApiKey
        if (apiKey.isBlank()) {
            _state.update { it.copy(lastError = "Configure your OpenAI API key in Settings → Direct Chat first.") }
            return
        }
        streams.start(chatId) {
            val conv = currentOrLoad(chatId) ?: return@start
            val trimmed = conv.beforeRegeneration(assistantMessageId) ?: return@start
            runGeneration(trimmed, conv.model, conv.effort, original = conv)
        }
    }

    private suspend fun runGeneration(
        convBeforeAssistant: DirectConversation,
        model: String,
        effort: String?,
        original: DirectConversation? = null,
    ) {
        val assistantId = UUID.randomUUID().toString()
        val initialAssistant = DirectMessage(
            id = assistantId,
            role = "assistant",
            text = "",
            reasoningSummary = "",
            model = model,
            effort = effort,
            status = DirectMessageStatus.STREAMING,
            createdAtMs = System.currentTimeMillis(),
        )
        var working = convBeforeAssistant.copy(
            messages = convBeforeAssistant.messages + initialAssistant,
            updatedAtMs = System.currentTimeMillis(),
        )

        val textBuf = StringBuilder()
        val reasonBuf = StringBuilder()
        var finalStatus = DirectMessageStatus.INTERRUPTED
        var finalError: String? = null
        var finalUsage: DirectUsage? = null
        var lastUiEmitMs = 0L
        var lastCheckpointMs = System.currentTimeMillis()

        try {
            // Keep the previous answer on disk until a replacement succeeds.
            if (original == null) store.save(working)
            publishWorking(working)
            // Build clean history from prior turns (no agent prompts, no tools)
            val history = mutableListOf<DirectHistoryTurn>()
            for (m in convBeforeAssistant.messages) {
                if (m.role == "user") {
                    val imgs = m.attachments.mapNotNull { att ->
                        if (!att.isImage) null
                        else store.readAttachmentBytes(att.localPath)?.let { DirectHistoryImage(att.mimeType, it) }
                    }
                    history += DirectHistoryTurn(role = "user", text = m.text, images = imgs)
                } else if (m.role == "assistant" && m.text.isNotBlank()) {
                    history += DirectHistoryTurn(role = "assistant", text = m.text)
                }
            }

            val activeProvider = settings.directProvider
            val req = DirectRequest(
                baseUrl = settings.baseUrlFor(activeProvider),
                apiKey = settings.apiKeyFor(activeProvider),
                model = model,
                history = history,
                systemPrompt = settings.directSystemPrompt,
                reasoningEffort = effort,
                includeReasoningSummary = settings.directReasoningSummary,
                provider = activeProvider,
            )

            client.stream(req).collect { ev ->
                when (ev) {
                    is DirectEvent.TextDelta -> {
                        textBuf.append(ev.delta)
                    }
                    is DirectEvent.ReasoningDelta -> {
                        reasonBuf.append(ev.delta)
                    }
                    is DirectEvent.Completed -> {
                        finalStatus = DirectMessageStatus.COMPLETE
                        finalUsage = ev.usage
                    }
                    is DirectEvent.Incomplete -> {
                        finalStatus = DirectMessageStatus.INTERRUPTED
                        finalUsage = ev.usage
                        finalError = ev.reason
                    }
                    is DirectEvent.Failed -> {
                        finalStatus = DirectMessageStatus.FAILED
                        finalError = ev.message
                    }
                }
                val now = System.currentTimeMillis()
                if (now - lastUiEmitMs >= 50L) {
                    lastUiEmitMs = now
                    working = replaceAssistant(working, assistantId, textBuf.toString(), reasonBuf.toString(), DirectMessageStatus.STREAMING, null, null)
                    publishWorking(working, refreshIndex = false)
                }
                if (original == null && now - lastCheckpointMs >= 1000L) {
                    lastCheckpointMs = now
                    working = replaceAssistant(working, assistantId, textBuf.toString(), reasonBuf.toString(), DirectMessageStatus.STREAMING, null, null)
                    store.save(working)
                }
            }
        } catch (_: kotlinx.coroutines.CancellationException) {
            finalStatus = DirectMessageStatus.CANCELLED
        } catch (t: Throwable) {
            finalStatus = DirectMessageStatus.FAILED
            finalError = t.message ?: "Streaming failed"
        } finally {
            withContext(NonCancellable) {
                working = replaceAssistant(
                    conv = working,
                    assistantId = assistantId,
                    text = textBuf.toString(),
                    reasoning = reasonBuf.toString().trim(),
                    status = finalStatus,
                    error = finalError,
                    usage = finalUsage,
                )
                val restored = original != null && finalStatus != DirectMessageStatus.COMPLETE
                if (original != null && restored) working = original
                val list = try {
                    store.save(working)
                    store.list()
                } catch (e: Exception) {
                    _state.update { it.copy(
                        activeChat = if (it.activeChat?.id == working.id) working else it.activeChat,
                        streamingChat = null,
                    ) }
                    throw e
                }
                _state.update { st ->
                    st.copy(
                        conversations = list,
                        activeChat = if (st.activeChat?.id == working.id) working else st.activeChat,
                        streamingChat = null,
                        lastError = when {
                            finalStatus == DirectMessageStatus.FAILED -> finalError
                            restored && finalStatus == DirectMessageStatus.INTERRUPTED -> finalError ?: "Regeneration interrupted"
                            else -> st.lastError
                        },
                    )
                }
            }
        }
    }

    private fun replaceAssistant(
        conv: DirectConversation,
        assistantId: String,
        text: String,
        reasoning: String,
        status: DirectMessageStatus,
        error: String?,
        usage: DirectUsage?,
    ): DirectConversation {
        val updatedMsgs = conv.messages.map { m ->
            if (m.id == assistantId) {
                m.copy(text = text, reasoningSummary = reasoning, status = status, error = error, usage = usage)
            } else m
        }
        return conv.copy(messages = updatedMsgs, updatedAtMs = System.currentTimeMillis())
    }

    private suspend fun publishWorking(
        conv: DirectConversation,
        refreshIndex: Boolean = true,
    ) {
        val list = if (refreshIndex) store.list() else null
        _state.update { st ->
            st.copy(
                conversations = list ?: st.conversations,
                activeChat = if (st.activeChat?.id == conv.id || st.activeChat == null) conv else st.activeChat,
                streamingChat = conv,
            )
        }
    }

    private suspend fun currentOrLoad(chatId: String): DirectConversation? {
        val active = _state.value.activeChat
        if (active != null && active.id == chatId) return active
        return store.load(chatId)
    }

    suspend fun loadAttachmentBytes(path: String): ByteArray? = store.readAttachmentBytes(path)
}

internal fun DirectConversation.beforeRegeneration(assistantId: String): DirectConversation? {
    val last = messages.lastOrNull() ?: return null
    if (messages.size < 2 || last.id != assistantId || last.role != "assistant") return null
    return copy(messages = messages.dropLast(1), updatedAtMs = System.currentTimeMillis())
}

// Only the command loop owns the job. A replacement or deletion waits for
// the previous generation's non-cancellable disk writes to finish.
internal class StreamController(
    private val scope: CoroutineScope,
    private val onError: (Exception) -> Unit,
) {
    private val commands = Channel<suspend StreamController.() -> Unit>(Channel.UNLIMITED)
    private var job: Job? = null
    private var owner: String? = null

    init {
        scope.launch {
            for (command in commands) {
                try {
                    command()
                } catch (e: Exception) {
                    onError(e)
                }
            }
        }
    }

    fun enqueue(command: suspend StreamController.() -> Unit) {
        commands.trySend(command).getOrThrow()
    }

    fun isRunning(id: String) = owner == id && job?.isCompleted == false

    suspend fun stopAndJoin() {
        job?.cancelAndJoin()
        job = null
        owner = null
    }

    fun start(id: String, block: suspend () -> Unit) = enqueue {
        stopAndJoin()
        owner = id
        job = scope.launch {
            try {
                block()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                onError(e)
            }
        }
    }
}
