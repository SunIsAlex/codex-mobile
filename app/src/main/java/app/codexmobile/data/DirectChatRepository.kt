package app.codexmobile.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
    val conversations: List<DirectChatSummary> = emptyList(),
    val activeChat: DirectConversation? = null,
    val streamingChatId: String? = null,
    val models: List<String> = DirectModelCatalog.FALLBACK_MODELS,
    val fetchingModels: Boolean = false,
    val lastError: String? = null,
) {
    val isStreaming: Boolean get() = streamingChatId != null
    fun isStreamingChat(chatId: String): Boolean = streamingChatId == chatId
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
    private var activeStreamJob: Job? = null

    private val _state = MutableStateFlow(
        DirectChatUiState(
            models = settings.directCachedModels.ifEmpty { DirectModelCatalog.FALLBACK_MODELS },
        ),
    )
    val state: StateFlow<DirectChatUiState> = _state.asStateFlow()

    init {
        refreshList()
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
        scope.launch {
            val loaded = store.load(chatId)
            if (loaded != null) {
                _state.update { it.copy(activeChat = loaded, lastError = null) }
            }
        }
    }

    fun updateChatModel(chatId: String, model: String, effort: String?) {
        scope.launch {
            val cur = currentOrLoad(chatId) ?: return@launch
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
        scope.launch {
            val updated = store.rename(chatId, title) ?: return@launch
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
        if (_state.value.streamingChatId == chatId) stop()
        scope.launch {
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
        stop()
        scope.launch {
            store.clear()
            _state.update { it.copy(conversations = emptyList(), activeChat = null) }
        }
    }

    suspend fun fetchModels(
        baseUrl: String = settings.directBaseUrl,
        apiKey: String = settings.directApiKey,
    ): Result<List<String>> {
        if (apiKey.isBlank()) {
            return Result.failure(IllegalStateException("Enter an API key first"))
        }
        _state.update { it.copy(fetchingModels = true, lastError = null) }
        val res = client.fetchModels(baseUrl, apiKey)
        res.onSuccess { list ->
            val finalModels = list.ifEmpty { DirectModelCatalog.FALLBACK_MODELS }
            settings.directCachedModels = finalModels
            _state.update { it.copy(models = finalModels, fetchingModels = false, lastError = null) }
        }.onFailure { err ->
            _state.update { it.copy(fetchingModels = false, lastError = err.message ?: "Failed to fetch models") }
        }
        return res
    }

    fun stop() {
        val job = activeStreamJob ?: return
        activeStreamJob = null
        job.cancel()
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
        if (_state.value.streamingChatId != null) stop()

        activeStreamJob = scope.launch {
            val baseConv = currentOrLoad(chatId) ?: createChat()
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
        if (_state.value.streamingChatId != null) stop()

        activeStreamJob = scope.launch {
            val conv = currentOrLoad(chatId) ?: return@launch
            val idx = conv.messages.indexOfFirst { it.id == assistantMessageId }
            if (idx <= 0) return@launch
            val prefix = conv.messages.subList(0, idx)
            val trimmed = conv.copy(messages = prefix, updatedAtMs = System.currentTimeMillis())
            runGeneration(trimmed, conv.model, conv.effort)
        }
    }

    private suspend fun runGeneration(
        convBeforeAssistant: DirectConversation,
        model: String,
        effort: String?,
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
        store.save(working)
        publishWorking(working, streamingId = working.id)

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

        val req = DirectRequest(
            baseUrl = settings.directBaseUrl,
            apiKey = settings.directApiKey,
            model = model,
            history = history,
            systemPrompt = settings.directSystemPrompt,
            reasoningEffort = effort,
            includeReasoningSummary = settings.directReasoningSummary,
        )

        val textBuf = StringBuilder()
        val reasonBuf = StringBuilder()
        var finalStatus = DirectMessageStatus.COMPLETE
        var finalError: String? = null
        var finalUsage: DirectUsage? = null
        var lastUiEmitMs = 0L
        var lastCheckpointMs = System.currentTimeMillis()

        try {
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
                    publishWorking(working, streamingId = working.id, refreshIndex = false)
                }
                if (now - lastCheckpointMs >= 1000L) {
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
                store.save(working)
                val list = store.list()
                _state.update { st ->
                    st.copy(
                        conversations = list,
                        activeChat = if (st.activeChat?.id == working.id) working else st.activeChat,
                        streamingChatId = if (st.streamingChatId == working.id) null else st.streamingChatId,
                        lastError = if (finalStatus == DirectMessageStatus.FAILED) finalError else st.lastError,
                    )
                }
                activeStreamJob = null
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
        streamingId: String?,
        refreshIndex: Boolean = true,
    ) {
        val list = if (refreshIndex) store.list() else _state.value.conversations
        _state.update { st ->
            st.copy(
                conversations = list,
                activeChat = if (st.activeChat?.id == conv.id || st.activeChat == null) conv else st.activeChat,
                streamingChatId = streamingId,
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
