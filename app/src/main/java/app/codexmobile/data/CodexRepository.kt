package app.codexmobile.data

import android.content.Context
import android.util.Base64
import app.codexmobile.data.CodexParser.arr
import app.codexmobile.data.CodexParser.obj
import app.codexmobile.data.CodexParser.str
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.nio.charset.StandardCharsets
import java.util.UUID

data class CodexUiState(
    val connection: ConnectionStatus = ConnectionStatus.Disconnected,
    val statusDetail: String = "",
    val lastError: String? = null,
    val serverUserAgent: String = "",
    val codexHome: String = "",
    val account: AccountInfo? = null,
    val rateLimits: List<RateLimitInfo> = emptyList(),
    val models: List<ModelInfo> = emptyList(),
    val skills: List<SkillInfo> = emptyList(),
    val threads: List<ThreadSummary> = emptyList(),
    val archivedThreads: List<ThreadSummary> = emptyList(),
    val threadDetails: Map<String, ThreadState> = emptyMap(),
    val activeThreadId: String? = null,
    val pendingInteractions: List<PendingInteraction> = emptyList(),
    val terminals: List<TerminalTabState> = emptyList(),
    val activeTerminalId: String? = null,
    val pendingPairConfirm: PairInput? = null,
    val selectedWorkspaceCwd: String = CodexSettings.DEFAULT_WORKDIR,
    val isAppForeground: Boolean = true,
) {
    val activeThread: ThreadState? get() = activeThreadId?.let { threadDetails[it] }
    val runningThreads: List<ThreadSummary>
        get() = threads.filter { t -> t.isRunning || threadDetails[t.id]?.isRunning == true }
}

sealed class TerminalStreamChunk {
    data class Output(val processId: String, val text: String) : TerminalStreamChunk()
    data class Exited(val processId: String, val exitCode: Int?) : TerminalStreamChunk()
}

class CodexRepository(
    private val context: Context,
    val settings: CodexSettings = CodexSettings(context),
    private val client: CodexClient = CodexClient(),
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val connectMutex = Mutex()
    private val retry = ReconnectBackoff()
    private var threadRefresh: Job? = null
    @Volatile private var currentSearch: String? = null
    private var reconnectJob: Job? = null
    private var lastAutoReviveMs: Long = 0L

    private val _state = MutableStateFlow(
        CodexUiState(selectedWorkspaceCwd = settings.lastWorkspaceCwd),
    )
    val state: StateFlow<CodexUiState> = _state.asStateFlow()

    private val _terminalOutput = MutableSharedFlow<TerminalStreamChunk>(extraBufferCapacity = 512)
    val terminalOutput: SharedFlow<TerminalStreamChunk> = _terminalOutput

    init {
        scope.launch {
            client.events.collect { event -> handleWireEvent(event) }
        }
    }

    fun setForeground(foreground: Boolean) {
        _state.update { it.copy(isAppForeground = foreground) }
        if (foreground && settings.isConfigured() && _state.value.connection == ConnectionStatus.Disconnected) {
            connectAsync()
        }
    }

    fun clearError() {
        _state.update { it.copy(lastError = null) }
    }

    fun reportError(message: String) {
        _state.update { it.copy(lastError = message) }
    }

    fun setWorkspaceCwd(cwd: String) {
        val clean = cwd.trim().ifBlank { CodexSettings.DEFAULT_WORKDIR }
        settings.lastWorkspaceCwd = clean
        _state.update { it.copy(selectedWorkspaceCwd = clean) }
    }

    fun receivePairingDeepLink(rawUri: String) {
        val parsed = CodexSettings.parsePairingInput(rawUri)
        if (parsed == null) {
            reportError("Invalid pairing link")
            return
        }
        _state.update { it.copy(pendingPairConfirm = parsed) }
    }

    fun dismissPairConfirm() {
        _state.update { it.copy(pendingPairConfirm = null) }
    }

    fun confirmPair(input: PairInput) {
        settings.applyPair(input)
        _state.update { it.copy(pendingPairConfirm = null, lastError = null) }
        connectAsync(forceReconnect = true)
    }

    fun startLocalServerAndPair(replace: Boolean = false) {
        if (!ServerLauncher.termuxInstalled(context)) {
            reportError("Termux is not installed. Run codex-server.sh manually on your host.")
            return
        }
        if (!ServerLauncher.permitted(context)) {
            reportError("Grant Termux RUN_COMMAND permission first, or run: ${ServerLauncher.manualCommand(settings.port)}")
            return
        }
        _state.update { it.copy(statusDetail = "Starting codex app-server in Termux…", lastError = null) }
        ServerLauncher.start(context, settings.port, pair = true, replace = replace)
    }

    fun connectAsync(forceReconnect: Boolean = false) {
        reconnectJob?.cancel()
        retry.reset()
        scope.launch {
            connectInternal(forceReconnect)
        }
    }

    fun disconnect() {
        reconnectJob?.cancel()
        retry.reset()
        client.disconnect("user_disconnect")
        _state.update {
            it.copy(
                connection = ConnectionStatus.Disconnected,
                statusDetail = "Disconnected",
            )
        }
    }

    private suspend fun connectInternal(forceReconnect: Boolean) {
        connectMutex.withLock {
            if (!settings.isConfigured()) {
                _state.update { it.copy(connection = ConnectionStatus.Disconnected, statusDetail = "Not paired") }
                return
            }
            if (!forceReconnect && _state.value.connection == ConnectionStatus.Ready && client.isConnected) {
                return
            }
            _state.update {
                it.copy(
                    connection = ConnectionStatus.Connecting,
                    statusDetail = "Connecting to ${settings.wsUrl}…",
                    lastError = null,
                )
            }
            val result = runCatching {
                _state.update { it.copy(connection = ConnectionStatus.Initializing) }
                client.connect(settings.wsUrl, settings.authToken.ifBlank { null })
            }
            result.onSuccess { initObj ->
                retry.reset()
                _state.update {
                    it.copy(
                        connection = ConnectionStatus.Ready,
                        statusDetail = "Connected",
                        serverUserAgent = initObj.str("userAgent").orEmpty(),
                        codexHome = initObj.str("codexHome").orEmpty(),
                        lastError = null,
                    )
                }
                refreshBootstrapData()
                // Re-hydrate currently opened thread if any
                _state.value.activeThreadId?.let { tid ->
                    scope.launch { openThread(tid) }
                }
            }.onFailure { err ->
                val msg = err.message ?: "Connection failed"
                _state.update {
                    it.copy(
                        connection = ConnectionStatus.Reconnecting,
                        statusDetail = msg,
                        lastError = msg,
                    )
                }
                maybeAutoReviveLocalServer()
                scheduleReconnect()
            }
        }
    }

    private fun maybeAutoReviveLocalServer() {
        if (!settings.reviveServer || !settings.isLocalLoopback()) return
        val now = System.currentTimeMillis()
        if (now - lastAutoReviveMs < 15_000L) return
        if (!ServerLauncher.termuxInstalled(context) || !ServerLauncher.permitted(context)) return
        lastAutoReviveMs = now
        ServerLauncher.start(context, settings.port, pair = false, replace = false)
    }

    @Synchronized
    private fun scheduleReconnect() {
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(retry.delayMs)
            retry.advance()
            if (!settings.isConfigured()) return@launch
            connectInternal(forceReconnect = true)
        }
    }

    fun refreshAll() {
        scope.launch { refreshBootstrapData() }
    }

    private suspend fun refreshBootstrapData() {
        if (!client.isConnected) return
        launchSafely {
            val acc = client.call("account/read") as? JsonObject ?: return@launchSafely
            _state.update { it.copy(account = CodexParser.parseAccount(acc)) }
        }
        launchSafely {
            val rl = client.call("account/rateLimits/read") as? JsonObject ?: return@launchSafely
            _state.update { it.copy(rateLimits = CodexParser.parseRateLimits(rl)) }
        }
        launchSafely {
            val ml = client.call("model/list", buildJsonObject { put("limit", 50) }) as? JsonObject
                ?: return@launchSafely
            val models = CodexParser.parseModels(ml)
            if (settings.defaultModel.isBlank()) {
                val def = models.firstOrNull { it.isDefault } ?: models.firstOrNull()
                if (def != null) {
                    settings.defaultModel = def.model
                    settings.defaultReasoningEffort = def.defaultReasoningEffort
                }
            }
            _state.update { it.copy(models = models) }
        }
        launchSafely {
            val sk = client.call("skills/list", buildJsonObject {
                put("cwds", buildJsonArray { add(JsonPrimitive(settings.lastWorkspaceCwd)) })
            }) as? JsonObject ?: return@launchSafely
            _state.update { it.copy(skills = CodexParser.parseSkills(sk)) }
        }
        refreshThreads()
    }

    @Synchronized
    fun refreshThreads(searchTerm: String? = currentSearch) {
        currentSearch = searchTerm
        threadRefresh?.cancel()
        threadRefresh = scope.launch {
            if (!client.isConnected) return@launch
            runCatching {
                val activeParams = buildJsonObject {
                    put("limit", 50)
                    put("archived", false)
                    if (!searchTerm.isNullOrBlank()) put("searchTerm", searchTerm)
                }
                val res = client.call("thread/list", activeParams) as? JsonObject
                val activeList = res?.arr("data")?.mapNotNull {
                    (it as? JsonObject)?.let { o -> CodexParser.parseThreadSummary(o, archived = false) }
                }.orEmpty()

                val archList = archivedPages(searchTerm) { params ->
                    client.call("thread/list", params) as? JsonObject
                }.mapNotNull { CodexParser.parseThreadSummary(it, archived = true) }

                _state.update { st ->
                    val mergedDetails = st.threadDetails.toMutableMap()
                    for (t in activeList + archList) {
                        val existing = mergedDetails[t.id]
                        if (existing != null) {
                            mergedDetails[t.id] = existing.copy(summary = t)
                        }
                    }
                    st.copy(threads = activeList, archivedThreads = archList, threadDetails = mergedDetails)
                }
            }.onFailure {
                if (it is kotlinx.coroutines.CancellationException) throw it
                reportError("Failed to list threads: ${it.message}")
            }
        }
    }

    suspend fun openThread(threadId: String): Result<ThreadState> = runCatching {
        _state.update { it.copy(activeThreadId = threadId) }
        val readRes = client.call(
            "thread/read",
            buildJsonObject {
                put("threadId", threadId)
                put("includeTurns", true)
            },
        ) as JsonObject
        val threadObj = readRes.obj("thread") ?: error("Missing thread payload")
        val isArch = _state.value.archivedThreads.any { it.id == threadId }
        var hydrated = CodexReducer.hydrateThread(_state.value.threadDetails[threadId], threadObj, isArch)
        _state.update { st ->
            st.copy(
                activeThreadId = threadId,
                threadDetails = st.threadDetails + (threadId to hydrated),
            )
        }
        // Subscribe / resume thread in app-server so live notifications stream to us
        runCatching {
            val resumeRes = client.call(
                "thread/resume",
                buildJsonObject { put("threadId", threadId) },
            ) as? JsonObject
            resumeRes?.obj("thread")?.let { resumed ->
                hydrated = CodexReducer.hydrateThread(_state.value.threadDetails[threadId], resumed, isArch).withPermissions(resumeRes)
                _state.update { st -> st.copy(threadDetails = st.threadDetails + (threadId to hydrated)) }
            }
        }
        hydrated
    }.onFailure { reportError("Failed to open thread: ${it.message}") }

    suspend fun createThreadAndSend(
        prompt: String,
        cwd: String = settings.lastWorkspaceCwd,
        model: String = settings.defaultModel,
        effort: String = settings.defaultReasoningEffort,
        approvalPolicy: String = settings.defaultApprovalPolicy,
        sandbox: String = settings.defaultSandbox,
        attachments: List<PendingAttachment> = emptyList(),
        selectedSkills: List<SkillInfo> = emptyList(),
    ): Result<String> = runCatching {
        val startParams = buildJsonObject {
            if (cwd.isNotBlank()) put("cwd", cwd)
            if (model.isNotBlank()) put("model", model)
            if (approvalPolicy.isNotBlank()) put("approvalPolicy", approvalPolicy)
            if (sandbox.isNotBlank()) put("sandbox", sandbox)
        }
        val res = client.call("thread/start", startParams) as JsonObject
        val threadObj = res.obj("thread") ?: error("thread/start returned no thread")
        val hydrated = CodexReducer.hydrateThread(null, threadObj, archived = false).withPermissions(res)
        val threadId = hydrated.summary.id
        setWorkspaceCwd(cwd)
        _state.update { st ->
            st.copy(
                activeThreadId = threadId,
                threads = listOf(hydrated.summary) + st.threads.filterNot { it.id == threadId },
                threadDetails = st.threadDetails + (threadId to hydrated),
            )
        }
        if (prompt.isNotBlank() || attachments.isNotEmpty() || selectedSkills.isNotEmpty()) {
            sendTurn(
                threadId = threadId,
                prompt = prompt,
                model = model,
                effort = effort,
                approvalPolicy = approvalPolicy,
                attachments = attachments,
                selectedSkills = selectedSkills,
            ).getOrThrow()
        }
        threadId
    }.onFailure { reportError("Couldn't start thread: ${it.message}") }

    suspend fun sendTurn(
        threadId: String,
        prompt: String,
        model: String = settings.defaultModel,
        effort: String = settings.defaultReasoningEffort,
        approvalPolicy: String = settings.defaultApprovalPolicy,
        attachments: List<PendingAttachment> = emptyList(),
        selectedSkills: List<SkillInfo> = emptyList(),
        steer: Boolean = false,
        sandboxOverride: String? = null,
    ): Result<Unit> = runCatching {
        val uploadedPaths = uploadAttachments(threadId, attachments)
        val inputArray = buildJsonArray {
            val textParts = buildString {
                if (prompt.isNotBlank()) append(prompt)
                val nonImages = uploadedPaths.filter { !it.second }
                if (nonImages.isNotEmpty()) {
                    if (isNotEmpty()) append("\n\n")
                    append("Attached files:\n")
                    for ((path, _) in nonImages) append("- ").append(path).append("\n")
                }
            }
            if (textParts.isNotBlank()) {
                add(buildJsonObject {
                    put("type", "text")
                    put("text", textParts)
                })
            }
            for ((path, isImage) in uploadedPaths) {
                if (isImage) {
                    add(buildJsonObject {
                        put("type", "localImage")
                        put("path", path)
                    })
                }
            }
            for (sk in selectedSkills) {
                if (sk.path.isNotBlank()) {
                    add(buildJsonObject {
                        put("type", "skill")
                        put("name", sk.name)
                        put("path", sk.path)
                    })
                }
            }
        }

        val currentTurnId = _state.value.threadDetails[threadId]?.activeTurnId
        if (steer && !currentTurnId.isNullOrBlank()) {
            val steerParams = buildJsonObject {
                put("threadId", threadId)
                put("expectedTurnId", currentTurnId)
                put("input", inputArray)
            }
            client.call("turn/steer", steerParams)
        } else {
            val turnParams = turnStartParams(threadId, inputArray, model, effort, approvalPolicy, sandboxOverride)
            val res = client.call("turn/start", turnParams) as? JsonObject
            val turnObj = res?.obj("turn")
            if (turnObj != null) {
                val turn = CodexParser.parseTurn(turnObj)
                _state.update { st ->
                    val ts = st.threadDetails[threadId] ?: return@update st
                    st.copy(
                        threadDetails = st.threadDetails + (
                            threadId to ts.copy(
                                activeTurnId = turn.id,
                                sandboxMode = sandboxOverride ?: ts.sandboxMode,
                                approvalPolicy = approvalPolicy.ifBlank { ts.approvalPolicy },
                                summary = ts.summary.copy(statusType = "active"),
                            )
                        ),
                    )
                }
            }
        }
        settings.setDraft(threadId, "")
    }.onFailure { reportError("Send failed: ${it.message}") }

    private suspend fun uploadAttachments(
        threadId: String,
        attachments: List<PendingAttachment>,
    ): List<Pair<String, Boolean>> {
        if (attachments.isEmpty()) return emptyList()
        val home = _state.value.codexHome.substringBeforeLast("/.codex", CodexSettings.DEFAULT_WORKDIR)
        val dir = "$home/.local/state/codex-mobile/attachments/$threadId"
        runCatching {
            client.call("fs/createDirectory", buildJsonObject {
                put("path", dir)
                put("recursive", true)
            })
        }
        val results = mutableListOf<Pair<String, Boolean>>()
        for (att in attachments) {
            val targetPath = "$dir/${att.id.take(8)}_${att.name}"
            val b64 = Base64.encodeToString(att.bytes, Base64.NO_WRAP)
            client.call("fs/writeFile", buildJsonObject {
                put("path", targetPath)
                put("dataBase64", b64)
            })
            results += (targetPath to att.isImage)
        }
        return results
    }

    fun interruptTurn(threadId: String) {
        scope.launch {
            runCatching {
                val turnId = _state.value.threadDetails[threadId]?.activeTurnId
                val params = buildJsonObject {
                    put("threadId", threadId)
                    if (!turnId.isNullOrBlank()) put("turnId", turnId)
                }
                client.call("turn/interrupt", params)
            }.onFailure { reportError("Interrupt failed: ${it.message}") }
        }
    }

    fun renameThread(threadId: String, newName: String) {
        scope.launch {
            runCatching {
                client.call("thread/name/set", buildJsonObject {
                    put("threadId", threadId)
                    put("name", newName.trim())
                })
                refreshThreads()
            }.onFailure { reportError("Rename failed: ${it.message}") }
        }
    }

    fun archiveThread(threadId: String, archive: Boolean) {
        scope.launch {
            runCatching {
                val method = if (archive) "thread/archive" else "thread/unarchive"
                client.call(method, buildJsonObject { put("threadId", threadId) })
                refreshThreads()
            }.onFailure { reportError("Archive action failed: ${it.message}") }
        }
    }

    fun deleteThread(threadId: String) {
        scope.launch {
            runCatching {
                client.call("thread/delete", buildJsonObject { put("threadId", threadId) })
                _state.update { st ->
                    st.copy(
                        threads = st.threads.filterNot { it.id == threadId },
                        archivedThreads = st.archivedThreads.filterNot { it.id == threadId },
                        threadDetails = st.threadDetails - threadId,
                        activeThreadId = if (st.activeThreadId == threadId) null else st.activeThreadId,
                    )
                }
            }.onFailure { reportError("Delete failed: ${it.message}") }
        }
    }

    suspend fun forkThread(threadId: String): Result<String> = runCatching {
        val res = client.call("thread/fork", buildJsonObject { put("threadId", threadId) }) as JsonObject
        val forkedObj = res.obj("thread") ?: error("Missing forked thread")
        val hydrated = CodexReducer.hydrateThread(null, forkedObj, archived = false)
        _state.update { st ->
            st.copy(
                activeThreadId = hydrated.summary.id,
                threads = listOf(hydrated.summary) + st.threads,
                threadDetails = st.threadDetails + (hydrated.summary.id to hydrated),
            )
        }
        hydrated.summary.id
    }.onFailure { reportError("Fork failed: ${it.message}") }

    fun compactThread(threadId: String) {
        scope.launch {
            runCatching {
                client.call("thread/compact/start", buildJsonObject { put("threadId", threadId) })
            }.onFailure { reportError("Compact failed: ${it.message}") }
        }
    }

    /**
     * Responds to a Codex server approval request (`accept`, `acceptForSession`, `decline`, `cancel`).
     */
    fun respondApproval(requestId: String, decision: String) {
        val item = _state.value.pendingInteractions.firstOrNull { it.requestId == requestId } ?: return
        val result = when (item.kind) {
            InteractionKind.PermissionsApproval -> {
                val scopeVal = if (decision == "acceptForSession") "session" else "turn"
                if (decision == "decline" || decision == "cancel") {
                    buildJsonObject {
                        put("permissions", buildJsonObject {})
                        put("scope", "turn")
                    }
                } else {
                    val requested = item.rawParams.obj("permissions") ?: buildJsonObject {}
                    buildJsonObject {
                        put("permissions", requested)
                        put("scope", scopeVal)
                    }
                }
            }
            InteractionKind.McpElicitation -> buildJsonObject {
                put("action", if (decision == "accept" || decision == "acceptForSession") "accept" else "decline")
            }
            else -> buildJsonObject {
                put("decision", decision)
            }
        }
        client.respondToServerRequest(item.rpcIdRaw, result)
        removeInteraction(requestId)
    }

    /**
     * Responds to `item/tool/requestUserInput` with map of questionId -> selected/typed answers.
     */
    fun respondUserInput(requestId: String, answers: Map<String, List<String>>) {
        val item = _state.value.pendingInteractions.firstOrNull { it.requestId == requestId } ?: return
        val payload = buildJsonObject {
            put("answers", buildJsonObject {
                for ((qid, vals) in answers) {
                    put(qid, buildJsonObject {
                        put("answers", JsonArray(vals.map { JsonPrimitive(it) }))
                    })
                }
            })
        }
        client.respondToServerRequest(item.rpcIdRaw, payload)
        removeInteraction(requestId)
    }

    private fun removeInteraction(requestId: String) {
        _state.update { st ->
            st.copy(pendingInteractions = st.pendingInteractions.filterNot { it.requestId == requestId })
        }
    }

    // --- Workspace Files & Search ---

    suspend fun listDirectory(path: String): Result<List<FsEntry>> = runCatching {
        val clean = path.ifBlank { CodexSettings.DEFAULT_WORKDIR }
        val res = client.call("fs/readDirectory", buildJsonObject { put("path", clean) }) as JsonObject
        val base = clean.trimEnd('/')
        res.arr("entries")?.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val name = o.str("fileName") ?: return@mapNotNull null
            val isDir = (o["isDirectory"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull() ?: false
            val isFile = (o["isFile"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull() ?: false
            FsEntry(
                name = name,
                fullPath = if (base.isEmpty()) "/$name" else "$base/$name",
                isDirectory = isDir,
                isFile = isFile,
            )
        }.orEmpty().sortedWith(compareBy<FsEntry> { !it.isDirectory }.thenBy { it.name.lowercase() })
    }

    suspend fun readFileBytes(path: String): Result<ByteArray> = runCatching {
        val res = client.call("fs/readFile", buildJsonObject { put("path", path) }) as JsonObject
        val b64 = res.str("dataBase64").orEmpty()
        Base64.decode(b64, Base64.DEFAULT)
    }

    suspend fun readFileText(path: String): Result<String> = readFileBytes(path).map {
        String(it, StandardCharsets.UTF_8)
    }

    suspend fun fuzzySearchFiles(root: String, query: String): Result<List<FuzzySearchMatch>> = runCatching {
        val res = client.call("fuzzyFileSearch", buildJsonObject {
            put("query", query)
            put("roots", buildJsonArray { add(JsonPrimitive(root)) })
        }) as JsonObject
        res.arr("files")?.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val p = o.str("path") ?: return@mapNotNull null
            FuzzySearchMatch(
                root = o.str("root") ?: root,
                path = p,
                fileName = o.str("file_name") ?: p.substringAfterLast('/'),
                score = (o["score"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0,
            )
        }.orEmpty()
    }

    // --- Interactive PTY Terminal via `command/exec` ---

    fun openTerminalTab(cwd: String = settings.lastWorkspaceCwd, cols: Int = 80, rows: Int = 24): String {
        val processId = "pty-${UUID.randomUUID().toString().take(8)}"
        val tabIndex = _state.value.terminals.size + 1
        val tab = TerminalTabState(
            processId = processId,
            title = "Shell $tabIndex",
            cwd = cwd,
            running = true,
        )
        _state.update { st ->
            st.copy(terminals = st.terminals + tab, activeTerminalId = processId)
        }
        scope.launch {
            val res = runCatching {
                client.call(
                    "command/exec",
                    buildJsonObject {
                        put("command", buildJsonArray {
                            add(JsonPrimitive("/data/data/com.termux/files/usr/bin/bash"))
                            add(JsonPrimitive("-l"))
                        })
                        put("cwd", cwd)
                        put("processId", processId)
                        put("tty", true)
                        put("streamStdin", true)
                        put("streamStdoutStderr", true)
                        put("disableTimeout", true)
                        put("disableOutputCap", true)
                        put("size", buildJsonObject {
                            put("rows", rows)
                            put("cols", cols)
                        })
                    },
                    timeoutMs = 86_400_000L, // long-lived interactive shell
                ) as? JsonObject
            }
            val exitCode = res.getOrNull()?.let { (it["exitCode"] as? JsonPrimitive)?.content?.toIntOrNull() }
            _state.update { st ->
                st.copy(
                    terminals = st.terminals.map {
                        if (it.processId == processId) it.copy(running = false, exitCode = exitCode) else it
                    },
                )
            }
            _terminalOutput.emit(TerminalStreamChunk.Exited(processId, exitCode))
        }
        return processId
    }

    fun selectTerminalTab(processId: String) {
        _state.update { it.copy(activeTerminalId = processId) }
    }

    fun writeTerminalInput(processId: String, data: String) {
        scope.launch {
            runCatching {
                val b64 = Base64.encodeToString(data.toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)
                client.call("command/exec/write", buildJsonObject {
                    put("processId", processId)
                    put("deltaBase64", b64)
                })
            }
        }
    }

    fun resizeTerminal(processId: String, cols: Int, rows: Int) {
        if (cols <= 0 || rows <= 0) return
        scope.launch {
            runCatching {
                client.call("command/exec/resize", buildJsonObject {
                    put("processId", processId)
                    put("size", buildJsonObject {
                        put("cols", cols)
                        put("rows", rows)
                    })
                })
            }
        }
    }

    fun closeTerminalTab(processId: String) {
        scope.launch {
            runCatching {
                client.call("command/exec/terminate", buildJsonObject { put("processId", processId) })
            }
            _state.update { st ->
                val remaining = st.terminals.filterNot { it.processId == processId }
                val nextActive = if (st.activeTerminalId == processId) remaining.lastOrNull()?.processId else st.activeTerminalId
                st.copy(terminals = remaining, activeTerminalId = nextActive)
            }
        }
    }

    // --- Wire Event Handling ---

    private suspend fun handleWireEvent(event: CodexWireEvent) {
        when (event) {
            is CodexWireEvent.Closed -> {
                if (_state.value.connection != ConnectionStatus.Disconnected) {
                    _state.update {
                        it.copy(
                            connection = ConnectionStatus.Reconnecting,
                            statusDetail = event.reason ?: "Connection lost",
                        )
                    }
                    maybeAutoReviveLocalServer()
                    scheduleReconnect()
                }
            }
            is CodexWireEvent.ServerRequest -> {
                val interaction = CodexParser.parseServerRequest(event.idRaw, event.method, event.params)
                _state.update { st ->
                    val filtered = st.pendingInteractions.filterNot { it.requestId == interaction.requestId }
                    st.copy(pendingInteractions = filtered + interaction)
                }
            }
            is CodexWireEvent.Notification -> handleNotification(event.method, event.params)
        }
    }

    private suspend fun handleNotification(method: String, params: JsonObject) {
        when (method) {
            "command/exec/outputDelta" -> {
                val pid = params.str("processId") ?: return
                val b64 = params.str("deltaBase64").orEmpty()
                if (b64.isEmpty()) return
                val decoded = runCatching {
                    String(Base64.decode(b64, Base64.DEFAULT), StandardCharsets.UTF_8)
                }.getOrDefault("")
                if (decoded.isNotEmpty()) {
                    _state.update { st ->
                        st.copy(
                            terminals = st.terminals.map { tab ->
                                if (tab.processId == pid) {
                                    tab.copy(outputChunks = (tab.outputChunks + decoded).takeLast(400))
                                } else tab
                            },
                        )
                    }
                    _terminalOutput.emit(TerminalStreamChunk.Output(pid, decoded))
                }
            }
            "serverRequest/resolved" -> {
                val rid = params["requestId"]?.let {
                    if (it is JsonPrimitive) it.content else it.toString()
                } ?: return
                removeInteraction(rid)
            }
            "account/rateLimits/updated" -> {
                val snap = params.obj("rateLimits") ?: return
                val parsed = CodexParser.parseRateLimitSnapshot(snap)
                _state.update { st ->
                    val others = st.rateLimits.filterNot { it.limitId == parsed.limitId }
                    st.copy(rateLimits = listOf(parsed) + others)
                }
            }
            "account/updated" -> {
                launchSafely {
                    val acc = client.call("account/read") as? JsonObject ?: return@launchSafely
                    _state.update { it.copy(account = CodexParser.parseAccount(acc)) }
                }
            }
            "thread/started" -> {
                val to = params.obj("thread") ?: return
                val sum = CodexParser.parseThreadSummary(to) ?: return
                _state.update { st ->
                    st.copy(threads = listOf(sum) + st.threads.filterNot { it.id == sum.id })
                }
            }
            "thread/archived", "thread/unarchived", "thread/deleted" -> {
                refreshThreads()
            }
            "error" -> {
                val errMsg = params.obj("error")?.str("message") ?: params.str("message") ?: return
                reportError(errMsg)
            }
            else -> {
                val threadId = params.str("threadId") ?: return
                _state.update { st ->
                    val existing = st.threadDetails[threadId]
                        ?: st.threads.firstOrNull { it.id == threadId }?.let { ThreadState(it) }
                        ?: ThreadState(ThreadSummary(id = threadId, title = "", preview = "", cwd = st.selectedWorkspaceCwd))
                    val next = CodexReducer.applyNotification(existing, method, params)
                    val updatedList = st.threads.map { if (it.id == threadId) next.summary else it }
                    st.copy(
                        threads = updatedList,
                        threadDetails = st.threadDetails + (threadId to next),
                    )
                }
            }
        }
    }

    private fun launchSafely(block: suspend () -> Unit) {
        scope.launch { runCatching { block() } }
    }
}

internal class ReconnectBackoff {
    @Volatile var delayMs = 1500L
        private set
    fun advance() { delayMs = (delayMs * 2).coerceAtMost(20_000L) }
    fun reset() { delayMs = 1500L }
}

internal suspend fun archivedPages(
    searchTerm: String?,
    fetch: suspend (JsonObject) -> JsonObject?,
): List<JsonObject> {
    val results = mutableListOf<JsonObject>()
    val seen = mutableSetOf<String>()
    var cursor: String? = null
    do {
        val page = fetch(buildJsonObject {
            put("limit", 30)
            put("archived", true)
            if (!searchTerm.isNullOrBlank()) put("searchTerm", searchTerm)
            cursor?.let { put("cursor", it) }
        }) ?: break
        page.arr("data")?.filterIsInstance<JsonObject>()?.let { results.addAll(it) }
        cursor = page.str("nextCursor")
    } while (!searchTerm.isNullOrBlank() && !cursor.isNullOrBlank() && seen.add(cursor))
    return results
}
