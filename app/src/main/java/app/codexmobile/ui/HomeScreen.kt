package app.codexmobile.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.codexmobile.R
import app.codexmobile.data.Attachments
import app.codexmobile.data.ChatMode
import app.codexmobile.data.CodexRepository
import app.codexmobile.data.ConnectionStatus
import app.codexmobile.data.DirectChatRepository
import app.codexmobile.data.DirectChatSummary
import app.codexmobile.data.DirectModelCatalog
import app.codexmobile.data.PendingAttachment
import app.codexmobile.data.SkillInfo
import app.codexmobile.data.ThreadSummary
import app.codexmobile.notify.CodexService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val APPROVAL_POLICIES = listOf("on-request", "untrusted", "on-failure", "never")
private val SANDBOX_MODES = listOf("workspace-write", "read-only", "danger-full-access")
private val FALLBACK_EFFORTS = listOf("low", "medium", "high")

@Composable
fun HomeScreen(
    repo: CodexRepository,
    directRepo: DirectChatRepository,
    onOpenThread: (String) -> Unit,
    onOpenDirectChat: (String) -> Unit,
    onOpenFiles: (String) -> Unit,
    onOpenTerminal: (String) -> Unit,
    onOpenUsage: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by repo.state.collectAsStateWithLifecycle()
    val directState by directRepo.state.collectAsStateWithLifecycle()

    var chatMode by remember { mutableStateOf(ChatMode.fromKey(repo.settings.lastChatMode)) }
    var showArchived by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var showFolderDialog by remember { mutableStateOf(false) }
    var pendingDeleteThread by remember { mutableStateOf<ThreadSummary?>(null) }
    var pendingDeleteDirect by remember { mutableStateOf<DirectChatSummary?>(null) }

    // Direct chat composer state
    var directPrompt by remember { mutableStateOf("") }
    var directAttachments by remember { mutableStateOf<List<PendingAttachment>>(emptyList()) }
    var directModel by remember { mutableStateOf(repo.settings.directDefaultModel) }
    var directEffort by remember { mutableStateOf(repo.settings.directReasoningEffort.ifBlank { "low" }) }
    var directSending by remember { mutableStateOf(false) }
    var directSearch by remember { mutableStateOf("") }

    LaunchedEffect(directState.provider) {
        directModel = repo.settings.defaultModelFor(directState.provider)
    }

    // New task composer state
    var prompt by remember { mutableStateOf("") }
    var attachments by remember { mutableStateOf<List<PendingAttachment>>(emptyList()) }
    var selectedSkills by remember { mutableStateOf<List<SkillInfo>>(emptyList()) }
    var selectedModel by remember { mutableStateOf(repo.settings.defaultModel) }
    var selectedEffort by remember { mutableStateOf(repo.settings.defaultReasoningEffort) }
    var selectedApproval by remember { mutableStateOf(repo.settings.defaultApprovalPolicy) }
    var selectedSandbox by remember { mutableStateOf(repo.settings.defaultSandbox) }
    var sending by remember { mutableStateOf(false) }

    // Sync default model once models load if user hasn't picked one yet
    LaunchedEffect(state.models) {
        if (selectedModel.isBlank() && state.models.isNotEmpty()) {
            val def = state.models.firstOrNull { it.isDefault } ?: state.models.first()
            selectedModel = def.model
            if (selectedEffort.isBlank()) selectedEffort = def.defaultReasoningEffort
        }
    }

    // Debounced server-side thread search
    LaunchedEffect(searchQuery, state.connection) {
        if (state.connection != ConnectionStatus.Ready) return@LaunchedEffect
        delay(300)
        repo.refreshThreads(searchQuery.trim().ifBlank { null })
    }

    val attachmentPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetMultipleContents(),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val remainingSlots = (Attachments.MAX_ATTACHMENTS - attachments.size).coerceAtLeast(0)
            val added = mutableListOf<PendingAttachment>()
            for (uri in uris.take(remainingSlots)) {
                val res = withContext(Dispatchers.IO) { Attachments.readFromUri(context, uri) }
                res.onSuccess { added += it }
                    .onFailure { repo.reportError(it.message ?: "Failed to attach file") }
            }
            if (added.isNotEmpty()) {
                attachments = (attachments + added).take(Attachments.MAX_ATTACHMENTS)
            }
        }
    }

    val directImagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetMultipleContents(),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val remainingSlots = (Attachments.MAX_ATTACHMENTS - directAttachments.size).coerceAtLeast(0)
            val added = mutableListOf<PendingAttachment>()
            for (uri in uris.take(remainingSlots)) {
                val res = withContext(Dispatchers.IO) { Attachments.readFromUri(context, uri) }
                res.onSuccess { if (it.isImage) added += it }
            }
            if (added.isNotEmpty()) {
                directAttachments = (directAttachments + added).take(Attachments.MAX_ATTACHMENTS)
            }
        }
    }

    val primaryRatePercent = remember(state.rateLimits) {
        state.rateLimits.mapNotNull { it.primary?.usedPercent }.maxOrNull() ?: 0
    }
    val usageTint = when {
        primaryRatePercent >= 100 -> C.Red
        primaryRatePercent >= 80 -> C.Amber
        else -> C.Text
    }

    val rawThreads = if (showArchived) state.archivedThreads else state.threads
    val visibleThreads = remember(rawThreads, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) rawThreads
        else rawThreads.filter { t ->
            t.displayTitle.lowercase().contains(q) ||
                t.preview.lowercase().contains(q) ||
                t.cwd.lowercase().contains(q)
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(C.Bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        // Top bar
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = "Codex Mobile",
                    color = C.Text,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (chatMode == ChatMode.AGENT) {
                    ConnectionPill(state.connection)
                } else {
                    val activeProvider = directState.provider
                    val providerConfigured = repo.settings.isDirectConfigured(activeProvider)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        StatusDot(if (providerConfigured) C.Green else C.Amber, size = 7.dp)
                        Text(
                            text = if (providerConfigured) "${activeProvider.label} API · Low token" else "${activeProvider.label} API · Setup key",
                            color = C.Muted,
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (chatMode == ChatMode.AGENT) {
                IconBtn(R.drawable.ic_gauge, "Usage", onClick = onOpenUsage, tint = usageTint)
                IconBtn(R.drawable.ic_folder, "Files", onClick = { onOpenFiles(state.selectedWorkspaceCwd) })
                IconBtn(R.drawable.ic_terminal, "Terminal", onClick = { onOpenTerminal(state.selectedWorkspaceCwd) })
            }
            IconBtn(R.drawable.ic_settings, "Settings", onClick = onOpenSettings)
        }

        // Top-level mode switch: Agent (codex app-server) vs Direct Chat (lean API)
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Segmented(
                options = listOf(
                    ChatMode.AGENT to "Agent",
                    ChatMode.DIRECT to "Direct Chat (${directState.conversations.size})",
                ),
                selected = chatMode,
                onSelect = { mode ->
                    chatMode = mode
                    repo.settings.lastChatMode = mode.key
                    if (mode == ChatMode.DIRECT) directRepo.refreshList()
                },
            )
        }

        if (chatMode == ChatMode.DIRECT) {
            DirectHomeContent(
                directRepo = directRepo,
                directState = directState,
                searchQuery = directSearch,
                onSearchChange = { directSearch = it },
                prompt = directPrompt,
                onPromptChange = { directPrompt = it },
                attachments = directAttachments,
                onAddImage = { directImagePicker.launch("image/*") },
                onRemoveAttachment = { id -> directAttachments = directAttachments.filterNot { it.id == id } },
                selectedModel = directModel,
                onSelectModel = { m ->
                    directModel = m
                    repo.settings.directDefaultModel = m
                },
                selectedEffort = directEffort,
                onSelectEffort = { e ->
                    directEffort = e
                    repo.settings.directReasoningEffort = e
                },
                sending = directSending,
                onOpenChat = onOpenDirectChat,
                onDeleteChat = { pendingDeleteDirect = it },
                onOpenSettings = onOpenSettings,
                onSend = {
                    if (directSending) return@DirectHomeContent
                    val p = directPrompt.trim()
                    val atts = directAttachments
                    if (p.isEmpty() && atts.isEmpty()) return@DirectHomeContent
                    directSending = true
                    val caps = DirectModelCatalog.capabilitiesFor(directModel)
                    val eff = if (caps.supportsReasoning) directEffort else null
                    scope.launch {
                        val newId = directRepo.createChatAndSend(
                            text = p,
                            attachments = atts,
                            model = directModel,
                            effort = eff,
                        )
                        directSending = false
                        directPrompt = ""
                        directAttachments = emptyList()
                        onOpenDirectChat(newId)
                    }
                },
                modifier = Modifier.weight(1f),
            )
        } else {

        // Connection banner when not Ready
        if (state.connection != ConnectionStatus.Ready) {
            ConnectionActionBanner(
                connection = state.connection,
                detail = state.statusDetail.ifBlank { state.lastError ?: "Not connected to Codex app-server" },
                onStartLocal = { repo.startLocalServerAndPair() },
                onReconnect = {
                    repo.connectAsync(forceReconnect = true)
                    if (repo.settings.isConfigured()) CodexService.start(context)
                },
                onSettings = onOpenSettings,
            )
        } else if (!state.lastError.isNullOrBlank()) {
            StatusBanner(
                text = state.lastError.orEmpty(),
                tone = BannerTone.Error,
                trailingLabel = "Dismiss",
                onClick = { repo.clearError() },
            )
        }

        // Pending interaction alert banner
        if (state.pendingInteractions.isNotEmpty()) {
            val first = state.pendingInteractions.first()
            val count = state.pendingInteractions.size
            val label = if (count == 1) {
                "Action needed: ${first.title}"
            } else {
                "$count actions needed · ${first.title}"
            }
            StatusBanner(
                text = label,
                tone = BannerTone.Warning,
                trailingLabel = "Review",
                onClick = {
                    if (first.threadId.isNotBlank()) onOpenThread(first.threadId)
                },
            )
        }

        // Workspace selector + Active/Archived segmented control + Search
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Chip(
                    text = shortenWorkspacePath(state.selectedWorkspaceCwd),
                    onClick = { showFolderDialog = true },
                    icon = R.drawable.ic_folder,
                    on = true,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Box(Modifier.weight(1f))
                IconBtn(
                    res = R.drawable.ic_refresh,
                    label = "Refresh threads",
                    onClick = { repo.refreshThreads(searchQuery.trim().ifBlank { null }) },
                    tint = C.Muted,
                    enabled = state.connection == ConnectionStatus.Ready,
                )
            }

            Segmented(
                options = listOf(
                    false to "Active (${state.threads.size})",
                    true to "Archived (${state.archivedThreads.size})",
                ),
                selected = showArchived,
                onSelect = { showArchived = it },
            )

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Search threads…", color = C.Faint, fontSize = 13.5.sp) },
                leadingIcon = { CodexIcon(R.drawable.ic_search, tint = C.Muted, size = 17.dp) },
                trailingIcon = if (searchQuery.isNotEmpty()) {
                    {
                        IconButton(onClick = { searchQuery = "" }, modifier = Modifier.size(32.dp)) {
                            CodexIcon(R.drawable.ic_x, tint = C.Muted, size = 15.dp, contentDescription = "Clear search")
                        }
                    }
                } else null,
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = C.Surface,
                    unfocusedContainerColor = C.Surface,
                    focusedBorderColor = C.Accent,
                    unfocusedBorderColor = C.Border,
                    focusedTextColor = C.Text,
                    unfocusedTextColor = C.Text,
                ),
            )
        }

        // Thread list
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (visibleThreads.isEmpty()) {
                item(key = "empty") {
                    EmptyState(
                        title = when {
                            state.connection != ConnectionStatus.Ready -> "Connect to view threads"
                            searchQuery.isNotBlank() -> "No matching threads"
                            showArchived -> "No archived threads"
                            else -> "No threads yet"
                        },
                        subtitle = when {
                            state.connection != ConnectionStatus.Ready -> "Start the local Codex app-server in Termux or configure a remote endpoint in Settings."
                            searchQuery.isNotBlank() -> "Try a different search term."
                            showArchived -> "Archived threads will appear here."
                            else -> "Type a prompt below to launch your first Codex task."
                        },
                        icon = R.drawable.ic_list,
                    )
                }
            } else {
                items(visibleThreads, key = { it.id }) { thread ->
                    val detail = state.threadDetails[thread.id]
                    val isRunning = thread.isRunning || detail?.isRunning == true
                    val hasPending = state.pendingInteractions.any { it.threadId == thread.id }
                    ThreadListCard(
                        thread = thread,
                        isRunning = isRunning,
                        hasPendingApproval = hasPending,
                        onClick = { onOpenThread(thread.id) },
                        onToggleArchive = { repo.archiveThread(thread.id, !thread.archived) },
                        onDelete = { pendingDeleteThread = thread },
                    )
                }
            }
        }

        // Bottom "New task" composer card
        NewTaskComposerCard(
            connected = state.connection == ConnectionStatus.Ready,
            prompt = prompt,
            onPromptChange = { prompt = it },
            attachments = attachments,
            onAddAttachment = { attachmentPicker.launch("*/*") },
            onRemoveAttachment = { id -> attachments = attachments.filterNot { it.id == id } },
            availableSkills = state.skills,
            selectedSkills = selectedSkills,
            onToggleSkill = { sk ->
                selectedSkills = if (selectedSkills.any { it.name == sk.name }) {
                    selectedSkills.filterNot { it.name == sk.name }
                } else {
                    selectedSkills + sk
                }
            },
            availableModels = state.models.filter { !it.hidden },
            selectedModel = selectedModel,
            onSelectModel = { m ->
                selectedModel = m.model
                repo.settings.defaultModel = m.model
                if (m.supportedReasoningEfforts.isNotEmpty() &&
                    m.supportedReasoningEfforts.none { it.effort == selectedEffort }
                ) {
                    selectedEffort = m.defaultReasoningEffort
                    repo.settings.defaultReasoningEffort = m.defaultReasoningEffort
                }
            },
            selectedEffort = selectedEffort,
            onSelectEffort = { eff ->
                selectedEffort = eff
                repo.settings.defaultReasoningEffort = eff
            },
            selectedApproval = selectedApproval,
            onSelectApproval = { pol ->
                selectedApproval = pol
                repo.settings.defaultApprovalPolicy = pol
            },
            localServer = repo.settings.isLocalLoopback(),
            selectedSandbox = selectedSandbox,
            onSelectSandbox = { sb ->
                selectedSandbox = sb
                repo.settings.defaultSandbox = sb
            },
            sending = sending,
            onSend = {
                if (sending) return@NewTaskComposerCard
                sending = true
                val promptToSend = prompt.trim()
                val attsToSend = attachments
                val skillsToSend = selectedSkills
                scope.launch {
                    val res = repo.createThreadAndSend(
                        prompt = promptToSend,
                        cwd = state.selectedWorkspaceCwd,
                        model = selectedModel,
                        effort = selectedEffort,
                        approvalPolicy = selectedApproval,
                        sandbox = selectedSandbox,
                        attachments = attsToSend,
                        selectedSkills = skillsToSend,
                    )
                    sending = false
                    res.onSuccess { newId ->
                        prompt = ""
                        attachments = emptyList()
                        selectedSkills = emptyList()
                        onOpenThread(newId)
                    }
                }
            },
        )
        }
    }

    val delDirect = pendingDeleteDirect
    if (delDirect != null) {
        AlertDialog(
            onDismissRequest = { pendingDeleteDirect = null },
            containerColor = C.Card,
            title = { Text("Delete chat?", color = C.Text, fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    "Permanently delete \"${delDirect.title}\" and its local attachments?",
                    color = C.TextSoft,
                    fontSize = 14.sp,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        directRepo.deleteChat(delDirect.id)
                        pendingDeleteDirect = null
                    },
                ) {
                    Text("Delete", color = C.Red, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteDirect = null }) {
                    Text("Cancel", color = C.Muted)
                }
            },
        )
    }

    if (showFolderDialog) {
        FolderBrowserDialog(
            repo = repo,
            initialPath = state.selectedWorkspaceCwd,
            onSelect = { path ->
                repo.setWorkspaceCwd(path)
                showFolderDialog = false
            },
            onDismiss = { showFolderDialog = false },
        )
    }

    val delThread = pendingDeleteThread
    if (delThread != null) {
        AlertDialog(
            onDismissRequest = { pendingDeleteThread = null },
            containerColor = C.Card,
            title = { Text("Delete thread?", color = C.Text, fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    "Permanently delete \"${delThread.displayTitle}\"? This cannot be undone.",
                    color = C.TextSoft,
                    fontSize = 14.sp,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        repo.deleteThread(delThread.id)
                        pendingDeleteThread = null
                    },
                ) {
                    Text("Delete", color = C.Red, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteThread = null }) {
                    Text("Cancel", color = C.Muted)
                }
            },
        )
    }
}

@Composable
private fun ConnectionPill(status: ConnectionStatus) {
    val (label, dot, fg, bg) = when (status) {
        ConnectionStatus.Ready -> Quad("Connected", C.Green, C.GreenPill, C.GreenBg)
        ConnectionStatus.Connecting -> Quad("Connecting…", C.Amber, C.Amber, C.AmberBg)
        ConnectionStatus.Initializing -> Quad("Initializing…", C.Amber, C.Amber, C.AmberBg)
        ConnectionStatus.Reconnecting -> Quad("Reconnecting…", C.Amber, C.Amber, C.AmberBg)
        ConnectionStatus.Disconnected -> Quad("Disconnected", C.Faint, C.Muted, C.Surface2)
    }
    Row(
        Modifier
            .height(21.dp)
            .clip(CircleShape)
            .background(bg)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        StatusDot(dot, size = 6.dp)
        Text(label, color = fg, fontSize = 11.sp, fontWeight = FontWeight.Medium)
    }
}

private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

@Composable
private fun ConnectionActionBanner(
    connection: ConnectionStatus,
    detail: String,
    onStartLocal: () -> Unit,
    onReconnect: () -> Unit,
    onSettings: () -> Unit,
) {
    val isWarn = connection == ConnectionStatus.Reconnecting ||
        connection == ConnectionStatus.Connecting ||
        connection == ConnectionStatus.Initializing
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (isWarn) C.AmberBg else C.Surface)
            .border(1.dp, if (isWarn) C.Amber.copy(alpha = 0.4f) else C.Border, RoundedCornerShape(14.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CodexIcon(
                R.drawable.ic_alert,
                tint = if (isWarn) C.Amber else C.Muted,
                size = 16.dp,
            )
            Text(
                text = detail,
                color = if (isWarn) C.Amber else C.TextSoft,
                fontSize = 12.5.sp,
                lineHeight = 17.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Chip("Start local server", onClick = onStartLocal, icon = R.drawable.ic_terminal, on = true)
            Chip("Reconnect", onClick = onReconnect, icon = R.drawable.ic_refresh)
            Chip("Settings", onClick = onSettings, icon = R.drawable.ic_settings)
        }
    }
}

@Composable
private fun ThreadListCard(
    thread: ThreadSummary,
    isRunning: Boolean,
    hasPendingApproval: Boolean,
    onClick: () -> Unit,
    onToggleArchive: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val cwdName = remember(thread.cwd) {
        thread.cwd.trimEnd('/').substringAfterLast('/').ifBlank { thread.cwd.ifBlank { "~" } }
    }
    val timeLabel = remember(thread.updatedAtSec) {
        if (thread.updatedAtSec > 0L) relativeTime(thread.updatedAtSec * 1000L) else ""
    }

    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(C.Card)
            .border(
                1.dp,
                when {
                    hasPendingApproval -> C.Amber.copy(alpha = 0.6f)
                    isRunning -> C.PermBorder
                    else -> C.Border
                },
                RoundedCornerShape(14.dp),
            )
            .clickable(onClick = onClick)
            .padding(start = 14.dp, end = 4.dp, top = 11.dp, bottom = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        StatusDot(
            color = when {
                hasPendingApproval -> C.Amber
                isRunning -> C.Accent
                thread.archived -> C.Faint
                else -> C.Green
            },
            size = 8.dp,
        )

        Column(
            Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = thread.displayTitle,
                    color = C.Text,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (timeLabel.isNotBlank()) {
                    Text(timeLabel, color = C.Faint, fontSize = 11.5.sp)
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = cwdName,
                    color = C.Muted,
                    fontSize = 12.sp,
                    fontFamily = Mono,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (!thread.model.isNullOrBlank()) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(C.Surface2)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = thread.model,
                            color = C.TextSoft,
                            fontSize = 11.sp,
                            fontFamily = Mono,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (isRunning) {
                    Text(
                        text = "Running",
                        color = C.AccentText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }

        Box {
            IconButton(
                onClick = { menuExpanded = true },
                modifier = Modifier.size(36.dp),
            ) {
                CodexIcon(R.drawable.ic_more, tint = C.Muted, size = 18.dp, contentDescription = "Thread actions")
            }
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
                containerColor = C.Surface,
            ) {
                DropdownMenuItem(
                    text = {
                        Text(
                            if (thread.archived) "Unarchive" else "Archive",
                            color = C.Text,
                        )
                    },
                    onClick = {
                        menuExpanded = false
                        onToggleArchive()
                    },
                )
                DropdownMenuItem(
                    text = { Text("Delete", color = C.Red) },
                    onClick = {
                        menuExpanded = false
                        onDelete()
                    },
                )
            }
        }
    }
}

@Composable
private fun NewTaskComposerCard(
    connected: Boolean,
    prompt: String,
    onPromptChange: (String) -> Unit,
    attachments: List<PendingAttachment>,
    onAddAttachment: () -> Unit,
    onRemoveAttachment: (String) -> Unit,
    availableSkills: List<SkillInfo>,
    selectedSkills: List<SkillInfo>,
    onToggleSkill: (SkillInfo) -> Unit,
    availableModels: List<app.codexmobile.data.ModelInfo>,
    selectedModel: String,
    onSelectModel: (app.codexmobile.data.ModelInfo) -> Unit,
    selectedEffort: String,
    onSelectEffort: (String) -> Unit,
    selectedApproval: String,
    onSelectApproval: (String) -> Unit,
    localServer: Boolean,
    selectedSandbox: String,
    onSelectSandbox: (String) -> Unit,
    sending: Boolean,
    onSend: () -> Unit,
) {
    var modelMenu by remember { mutableStateOf(false) }
    var effortMenu by remember { mutableStateOf(false) }
    var approvalMenu by remember { mutableStateOf(false) }
    var skillMenu by remember { mutableStateOf(false) }

    val currentModelInfo = availableModels.firstOrNull { it.model == selectedModel || it.id == selectedModel }
    val effortOptions = remember(currentModelInfo) {
        currentModelInfo?.supportedReasoningEfforts?.map { it.effort }?.takeIf { it.isNotEmpty() }
            ?: FALLBACK_EFFORTS
    }

    val canSend = connected && !sending &&
        (prompt.isNotBlank() || attachments.isNotEmpty() || selectedSkills.isNotEmpty())

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
            .background(C.Card)
            .border(1.dp, C.Border, RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Attached files & selected skills strip
        if (attachments.isNotEmpty() || selectedSkills.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (att in attachments) {
                    Chip(
                        text = "${att.name} ×",
                        onClick = { onRemoveAttachment(att.id) },
                        icon = if (att.isImage) R.drawable.ic_image else R.drawable.ic_file,
                        on = true,
                    )
                }
                for (sk in selectedSkills) {
                    Chip(
                        text = "$${sk.name} ×",
                        onClick = { onToggleSkill(sk) },
                        on = true,
                    )
                }
            }
        }

        SandboxWarning(localServer, selectedApproval, selectedSandbox)

        // Model / effort / approval / sandbox / skill chips
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box {
                Chip(
                    text = currentModelInfo?.displayName ?: selectedModel.ifBlank { "Model" },
                    onClick = { if (availableModels.isNotEmpty()) modelMenu = true },
                    icon = R.drawable.ic_chevron_down,
                )
                DropdownMenu(
                    expanded = modelMenu,
                    onDismissRequest = { modelMenu = false },
                    containerColor = C.Surface,
                ) {
                    for (m in availableModels) {
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(
                                        m.displayName,
                                        color = if (m.model == selectedModel) C.AccentText else C.Text,
                                        fontWeight = if (m.model == selectedModel) FontWeight.SemiBold else FontWeight.Normal,
                                    )
                                    if (m.description.isNotBlank()) {
                                        Text(m.description, color = C.Muted, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            },
                            onClick = {
                                onSelectModel(m)
                                modelMenu = false
                            },
                        )
                    }
                }
            }

            Box {
                Chip(
                    text = "Effort: ${selectedEffort.ifBlank { "medium" }}",
                    onClick = { effortMenu = true },
                )
                DropdownMenu(
                    expanded = effortMenu,
                    onDismissRequest = { effortMenu = false },
                    containerColor = C.Surface,
                ) {
                    for (eff in effortOptions) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    eff,
                                    color = if (eff == selectedEffort) C.AccentText else C.Text,
                                    fontWeight = if (eff == selectedEffort) FontWeight.SemiBold else FontWeight.Normal,
                                )
                            },
                            onClick = {
                                onSelectEffort(eff)
                                effortMenu = false
                            },
                        )
                    }
                }
            }

            Box {
                Chip(
                    text = "Approval: $selectedApproval",
                    onClick = { approvalMenu = true },
                    icon = R.drawable.ic_shield,
                )
                DropdownMenu(
                    expanded = approvalMenu,
                    onDismissRequest = { approvalMenu = false },
                    containerColor = C.Surface,
                ) {
                    for (pol in APPROVAL_POLICIES) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    pol,
                                    color = if (pol == selectedApproval) C.AccentText else C.Text,
                                    fontWeight = if (pol == selectedApproval) FontWeight.SemiBold else FontWeight.Normal,
                                )
                            },
                            onClick = {
                                onSelectApproval(pol)
                                approvalMenu = false
                            },
                        )
                    }
                }
            }

            SandboxPicker(selectedSandbox, onSelectSandbox)

            if (availableSkills.isNotEmpty()) {
                Box {
                    Chip(
                        text = if (selectedSkills.isEmpty()) "Skills" else "Skills (${selectedSkills.size})",
                        onClick = { skillMenu = true },
                        on = selectedSkills.isNotEmpty(),
                    )
                    DropdownMenu(
                        expanded = skillMenu,
                        onDismissRequest = { skillMenu = false },
                        containerColor = C.Surface,
                    ) {
                        for (sk in availableSkills) {
                            val active = selectedSkills.any { it.name == sk.name }
                            DropdownMenuItem(
                                text = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        if (active) CodexIcon(R.drawable.ic_check, tint = C.Accent, size = 14.dp)
                                        Column {
                                            Text(
                                                "$${sk.name}",
                                                color = if (active) C.AccentText else C.Text,
                                                fontWeight = FontWeight.Medium,
                                            )
                                            if (sk.description.isNotBlank()) {
                                                Text(
                                                    sk.description,
                                                    color = C.Muted,
                                                    fontSize = 11.5.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                    }
                                },
                                onClick = {
                                    onToggleSkill(sk)
                                    skillMenu = false
                                },
                            )
                        }
                    }
                }
            }
        }

        HorizontalDivider(color = C.Divider)

        // Prompt input + attach + send
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            IconBtn(
                res = R.drawable.ic_attach,
                label = "Attach files",
                onClick = onAddAttachment,
                tint = C.Muted,
                enabled = attachments.size < Attachments.MAX_ATTACHMENTS,
            )

            OutlinedTextField(
                value = prompt,
                onValueChange = onPromptChange,
                placeholder = {
                    Text(
                        text = if (connected) "New task for Codex…" else "Connect to start a new task…",
                        color = C.Faint,
                        fontSize = 14.sp,
                    )
                },
                maxLines = 5,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = C.Surface,
                    unfocusedContainerColor = C.Surface,
                    focusedBorderColor = C.Accent,
                    unfocusedBorderColor = C.Border,
                    focusedTextColor = C.Text,
                    unfocusedTextColor = C.Text,
                ),
            )

            Box(
                Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (canSend) C.Accent else C.Surface2)
                    .clickable(enabled = canSend, onClick = onSend),
                contentAlignment = Alignment.Center,
            ) {
                if (sending) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = C.OnAccent,
                        strokeWidth = 2.dp,
                    )
                } else {
                    CodexIcon(
                        res = R.drawable.ic_send,
                        tint = if (canSend) C.OnAccent else C.Faint,
                        size = 20.dp,
                        contentDescription = "Start new task",
                    )
                }
            }
        }
    }
}

private fun shortenWorkspacePath(path: String): String {
    val clean = path.trimEnd('/')
    if (clean.isBlank()) return "~"
    val termuxHome = "/data/data/com.termux/files/home"
    return when {
        clean == termuxHome -> "~"
        clean.startsWith("$termuxHome/") -> "~/${clean.removePrefix("$termuxHome/")}"
        else -> clean.substringAfterLast('/').ifBlank { clean }
    }
}

@Composable
private fun DirectHomeContent(
    directRepo: DirectChatRepository,
    directState: app.codexmobile.data.DirectChatUiState,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    prompt: String,
    onPromptChange: (String) -> Unit,
    attachments: List<PendingAttachment>,
    onAddImage: () -> Unit,
    onRemoveAttachment: (String) -> Unit,
    selectedModel: String,
    onSelectModel: (String) -> Unit,
    selectedEffort: String,
    onSelectEffort: (String) -> Unit,
    sending: Boolean,
    onOpenChat: (String) -> Unit,
    onDeleteChat: (DirectChatSummary) -> Unit,
    onOpenSettings: () -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val configured = directRepo.settings.isDirectConfigured(directState.provider)
    val caps = remember(selectedModel) { DirectModelCatalog.capabilitiesFor(selectedModel) }
    var modelMenuExpanded by remember { mutableStateOf(false) }
    var effortMenuExpanded by remember { mutableStateOf(false) }

    val filtered = remember(directState.conversations, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) directState.conversations
        else directState.conversations.filter { c ->
            c.title.lowercase().contains(q) ||
                c.preview.lowercase().contains(q) ||
                c.model.lowercase().contains(q)
        }
    }

    Column(modifier.fillMaxWidth()) {
        if (!configured) {
            StatusBanner(
                text = "Set your ${directState.provider.label} API key to chat directly (no Termux server needed).",
                tone = BannerTone.Warning,
                trailingLabel = "Setup",
                onClick = onOpenSettings,
            )
        } else if (!directState.lastError.isNullOrBlank()) {
            StatusBanner(
                text = directState.lastError.orEmpty(),
                tone = BannerTone.Error,
                trailingLabel = "Dismiss",
                onClick = { directRepo.clearError() },
            )
        }

        // Search bar
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchChange,
                placeholder = { Text("Search direct chats…", color = C.Faint, fontSize = 13.5.sp) },
                leadingIcon = { CodexIcon(R.drawable.ic_search, tint = C.Muted, size = 17.dp) },
                trailingIcon = if (searchQuery.isNotEmpty()) {
                    {
                        IconButton(onClick = { onSearchChange("") }, modifier = Modifier.size(32.dp)) {
                            CodexIcon(R.drawable.ic_x, tint = C.Muted, size = 15.dp, contentDescription = "Clear search")
                        }
                    }
                } else null,
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = C.Surface,
                    unfocusedContainerColor = C.Surface,
                    focusedBorderColor = C.Accent,
                    unfocusedBorderColor = C.Border,
                    focusedTextColor = C.Text,
                    unfocusedTextColor = C.Text,
                ),
            )
        }

        // Local Direct Chat list
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (filtered.isEmpty()) {
                item(key = "direct_empty") {
                    EmptyState(
                        title = if (searchQuery.isNotBlank()) "No matching chats" else "Direct Chat",
                        subtitle = if (searchQuery.isNotBlank()) {
                            "Try a different search query."
                        } else {
                            "Fast, low-token chat via OpenAI Responses API — no Termux server required. Supports LaTeX, inline SVG/HTML preview, and images."
                        },
                        icon = R.drawable.ic_send,
                    )
                }
            } else {
                items(filtered, key = { it.id }) { chat ->
                    DirectChatCard(
                        chat = chat,
                        isStreaming = directState.isStreamingChat(chat.id),
                        onClick = { onOpenChat(chat.id) },
                        onDelete = { onDeleteChat(chat) },
                    )
                }
            }
        }

        // Bottom Direct Chat composer
        Column(
            Modifier
                .fillMaxWidth()
                .background(C.Card)
                .border(1.dp, C.Border, RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (attachments.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (att in attachments) {
                        Chip(
                            text = att.name,
                            onClick = { onRemoveAttachment(att.id) },
                            icon = R.drawable.ic_image,
                            on = true,
                        )
                    }
                }
            }

            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Chip(
                    text = "API: ${directState.provider.label}",
                    onClick = {
                        val next = directRepo.toggleProvider()
                        onSelectModel(directRepo.settings.defaultModelFor(next))
                    },
                    icon = R.drawable.ic_refresh,
                    on = true,
                )

                Box {
                    Chip(
                        text = selectedModel.ifBlank { "Model" },
                        onClick = { modelMenuExpanded = true },
                        icon = R.drawable.ic_chevron_down,
                        on = true,
                    )
                    DropdownMenu(
                        expanded = modelMenuExpanded,
                        onDismissRequest = { modelMenuExpanded = false },
                        containerColor = C.Surface,
                    ) {
                        for (m in directState.models) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        m,
                                        color = if (m == selectedModel) C.AccentText else C.Text,
                                        fontWeight = if (m == selectedModel) FontWeight.SemiBold else FontWeight.Normal,
                                    )
                                },
                                onClick = {
                                    modelMenuExpanded = false
                                    onSelectModel(m)
                                },
                            )
                        }
                    }
                }

                if (caps.supportsReasoning && caps.supportedEfforts.isNotEmpty()) {
                    Box {
                        Chip(
                            text = "Effort: $selectedEffort",
                            onClick = { effortMenuExpanded = true },
                        )
                        DropdownMenu(
                            expanded = effortMenuExpanded,
                            onDismissRequest = { effortMenuExpanded = false },
                            containerColor = C.Surface,
                        ) {
                            for (e in caps.supportedEfforts) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            e,
                                            color = if (e == selectedEffort) C.AccentText else C.Text,
                                            fontWeight = if (e == selectedEffort) FontWeight.SemiBold else FontWeight.Normal,
                                        )
                                    },
                                    onClick = {
                                        effortMenuExpanded = false
                                        onSelectEffort(e)
                                    },
                                )
                            }
                        }
                    }
                }
            }

            val canSend = configured && !sending && (prompt.isNotBlank() || attachments.isNotEmpty())
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IconBtn(
                    res = R.drawable.ic_image,
                    label = "Attach image",
                    onClick = onAddImage,
                    tint = if (caps.supportsVision) C.Muted else C.Faint,
                    enabled = caps.supportsVision && attachments.size < Attachments.MAX_ATTACHMENTS,
                )

                OutlinedTextField(
                    value = prompt,
                    onValueChange = onPromptChange,
                    placeholder = {
                        Text(
                            text = if (configured) "Direct message…" else "Set API key in Settings…",
                            color = C.Faint,
                            fontSize = 14.sp,
                        )
                    },
                    maxLines = 5,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = C.Surface,
                        unfocusedContainerColor = C.Surface,
                        focusedBorderColor = C.Accent,
                        unfocusedBorderColor = C.Border,
                        focusedTextColor = C.Text,
                        unfocusedTextColor = C.Text,
                    ),
                )

                Box(
                    Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (canSend) C.Accent else C.Surface2)
                        .clickable(enabled = canSend, onClick = onSend),
                    contentAlignment = Alignment.Center,
                ) {
                    if (sending) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = C.OnAccent,
                            strokeWidth = 2.dp,
                        )
                    } else {
                        CodexIcon(
                            res = R.drawable.ic_send,
                            tint = if (canSend) C.OnAccent else C.Faint,
                            size = 20.dp,
                            contentDescription = "Start direct chat",
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DirectChatCard(
    chat: DirectChatSummary,
    isStreaming: Boolean,
    onClick: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(C.Card)
            .border(1.dp, C.Border, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (isStreaming) {
                    StatusDot(C.Accent, size = 7.dp)
                }
                Text(
                    text = chat.title.ifBlank { "New chat" },
                    color = C.Text,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (chat.preview.isNotBlank()) {
                Text(
                    text = chat.preview,
                    color = C.Muted,
                    fontSize = 12.5.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(chat.model, color = C.AccentText, fontSize = 11.sp, fontFamily = Mono)
                if (!chat.effort.isNullOrBlank()) {
                    Text("· ${chat.effort}", color = C.Faint, fontSize = 11.sp)
                }
                Text("· ${chat.messageCount} msgs", color = C.Faint, fontSize = 11.sp)
                if (chat.updatedAtMs > 0L) {
                    Text("· ${relativeTime(chat.updatedAtMs)}", color = C.Faint, fontSize = 11.sp)
                }
            }
        }
        IconBtn(
            res = R.drawable.ic_x,
            label = "Delete chat",
            onClick = onDelete,
            tint = C.Faint,
        )
    }
}

@Composable
internal fun SandboxPicker(selectedSandbox: String?, onSelectSandbox: (String) -> Unit) {
    var sandboxMenu by remember { mutableStateOf(false) }
    Box {
        Chip(
            text = selectedSandbox?.let { permissionPresetLabel(it) } ?: "Server sandbox",
            onClick = { sandboxMenu = true },
            warn = selectedSandbox == "danger-full-access",
        )
        DropdownMenu(
            expanded = sandboxMenu,
            onDismissRequest = { sandboxMenu = false },
            containerColor = C.Surface,
        ) {
            for (sb in SANDBOX_MODES) {
                DropdownMenuItem(
                    text = {
                        Text(
                            permissionPresetLabel(sb),
                            color = if (sb == selectedSandbox) C.AccentText else C.Text,
                            fontWeight = if (sb == selectedSandbox) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    },
                    onClick = {
                        onSelectSandbox(sb)
                        sandboxMenu = false
                    },
                )
            }
        }
    }
}

@Composable
internal fun SandboxWarning(localServer: Boolean, approval: String, sandbox: String?) {
    if (localServer && approval == "never" && sandbox in listOf("workspace-write", "read-only")) {
        Text(
            "Never blocks approval prompts. If Termux cannot start the sandbox, use On request to approve commands.",
            color = C.Amber,
            fontSize = 12.sp,
        )
    }
}
