package app.codexmobile.ui

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.codexmobile.R
import app.codexmobile.data.Attachments
import app.codexmobile.data.CodexRepository
import app.codexmobile.data.ConnectionStatus
import app.codexmobile.data.InteractionKind
import app.codexmobile.data.PendingAttachment
import app.codexmobile.data.PendingInteraction
import app.codexmobile.data.PlanStep
import app.codexmobile.data.SkillInfo
import app.codexmobile.data.ThreadItemData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val SESSION_APPROVAL_POLICIES = listOf("on-request", "untrusted", "on-failure", "never")
private val SESSION_FALLBACK_EFFORTS = listOf("low", "medium", "high")

@Composable
fun SessionScreen(
    repo: CodexRepository,
    threadId: String,
    onBack: () -> Unit,
    onOpenDiff: (String) -> Unit,
    onOpenFiles: (String) -> Unit,
    onOpenTerminal: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by repo.state.collectAsStateWithLifecycle()

    LaunchedEffect(threadId) {
        repo.openThread(threadId)
    }

    val thread = state.threadDetails[threadId]
    val summary = thread?.summary
        ?: state.threads.firstOrNull { it.id == threadId }
        ?: state.archivedThreads.firstOrNull { it.id == threadId }
    val threadCwd = summary?.cwd?.ifBlank { state.selectedWorkspaceCwd } ?: state.selectedWorkspaceCwd
    val orderedItems = thread?.orderedItems.orEmpty()
    val isRunning = thread?.isRunning == true
    val hasDiff = thread?.latestDiff?.isNotBlank() == true

    val threadInteractions = remember(state.pendingInteractions, threadId) {
        state.pendingInteractions.filter { it.threadId == threadId || it.threadId.isBlank() }
    }

    // UI dialogs & overflow menu state
    var overflowExpanded by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var renameInput by remember { mutableStateOf("") }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var infoBanner by remember { mutableStateOf<String?>(null) }
    var viewingImage by remember { mutableStateOf<Pair<ByteArray, String>?>(null) }
    var viewingArtifact by remember { mutableStateOf<ArtifactTarget?>(null) }

    // Composer state with draft persistence
    var prompt by remember(threadId) { mutableStateOf(repo.settings.draft(threadId)) }
    var attachments by remember(threadId) { mutableStateOf<List<PendingAttachment>>(emptyList()) }
    var selectedSkills by remember(threadId) { mutableStateOf<List<SkillInfo>>(emptyList()) }
    var selectedModel by remember(threadId) {
        mutableStateOf(summary?.model?.ifBlank { null } ?: repo.settings.defaultModel)
    }
    var selectedEffort by remember(threadId) {
        mutableStateOf(summary?.reasoningEffort?.ifBlank { null } ?: repo.settings.defaultReasoningEffort)
    }
    var approvalOverride by remember(threadId) { mutableStateOf<String?>(null) }
    val selectedApproval = approvalOverride ?: thread?.approvalPolicy ?: repo.settings.defaultApprovalPolicy
    var sandboxOverride by remember(threadId) { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }

    LaunchedEffect(summary?.model, summary?.reasoningEffort) {
        val m = summary?.model
        if (selectedModel.isBlank() && !m.isNullOrBlank()) {
            selectedModel = m
        }
        val eff = summary?.reasoningEffort
        if (selectedEffort.isBlank() && !eff.isNullOrBlank()) {
            selectedEffort = eff
        }
    }

    val attachmentPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetMultipleContents(),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val remaining = (Attachments.MAX_ATTACHMENTS - attachments.size).coerceAtLeast(0)
            val added = mutableListOf<PendingAttachment>()
            for (uri in uris.take(remaining)) {
                val res = withContext(Dispatchers.IO) { Attachments.readFromUri(context, uri) }
                res.onSuccess { added += it }
                    .onFailure { repo.reportError(it.message ?: "Failed to attach file") }
            }
            if (added.isNotEmpty()) {
                attachments = (attachments + added).take(Attachments.MAX_ATTACHMENTS)
            }
        }
    }

    val listState = rememberLazyListState()
    var autoFollow by remember(threadId) { mutableStateOf(true) }
    val scrollBreakConnection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                // User dragging downward (scrolling content UP toward older messages) disables auto-follow immediately.
                if (source == NestedScrollSource.UserInput && available.y > 0.5f) {
                    autoFollow = false
                }
                return Offset.Zero
            }
        }
    }
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress to listState.canScrollForward }
            .collect { (inProgress, canScrollDown) ->
                if (!inProgress && !canScrollDown) {
                    autoFollow = true
                }
            }
    }

    val lastItemSignature = orderedItems.lastOrNull()?.let {
        "${it.id}:${it.text.length}:${it.commandOutput.length}:${it.reasoningSummary.length}"
    }.orEmpty()

    LaunchedEffect(orderedItems.size, lastItemSignature, autoFollow) {
        if (!autoFollow || orderedItems.isEmpty() || listState.isScrollInProgress) return@LaunchedEffect
        val total = listState.layoutInfo.totalItemsCount
        if (total > 0) {
            listState.scrollToItem(total - 1, Int.MAX_VALUE / 2)
        }
    }

    val subtitle = remember(summary, selectedModel, selectedEffort, thread?.tokenUsage) {
        buildList {
            val m = summary?.model?.ifBlank { null } ?: selectedModel.ifBlank { null }
            if (m != null) add(m)
            val eff = summary?.reasoningEffort?.ifBlank { null } ?: selectedEffort.ifBlank { null }
            if (eff != null) add(eff)
            val cwdBase = threadCwd.trimEnd('/').substringAfterLast('/').ifBlank { threadCwd }
            if (cwdBase.isNotBlank()) add(cwdBase)
            thread?.tokenUsage?.takeIf { it.totalTokens > 0L }?.let {
                add("${compactCount(it.totalTokens)} tok")
            }
        }.joinToString(" · ")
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
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconBtn(R.drawable.ic_back, "Back", onClick = onBack)
            Column(
                Modifier.weight(1f).padding(horizontal = 4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = summary?.displayTitle ?: "Session",
                        color = C.Text,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (isRunning) {
                        StatusDot(C.Accent, size = 7.dp)
                    }
                }
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        color = C.Muted,
                        fontSize = 11.5.sp,
                        fontFamily = Mono,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Box {
                IconBtn(
                    res = R.drawable.ic_diff,
                    label = "View diff",
                    onClick = { onOpenDiff(threadId) },
                    tint = if (hasDiff) C.Accent else C.Muted,
                )
                if (hasDiff) {
                    Box(
                        Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 9.dp, end = 9.dp)
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(C.Accent),
                    )
                }
            }

            Box {
                IconBtn(
                    res = R.drawable.ic_more,
                    label = "More actions",
                    onClick = { overflowExpanded = true },
                )
                DropdownMenu(
                    expanded = overflowExpanded,
                    onDismissRequest = { overflowExpanded = false },
                    containerColor = C.Surface,
                ) {
                    DropdownMenuItem(
                        text = { Text("Files", color = C.Text) },
                        onClick = {
                            overflowExpanded = false
                            onOpenFiles(threadCwd)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Terminal", color = C.Text) },
                        onClick = {
                            overflowExpanded = false
                            onOpenTerminal(threadCwd)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Rename", color = C.Text) },
                        onClick = {
                            overflowExpanded = false
                            renameInput = summary?.title?.ifBlank { summary.displayTitle } ?: ""
                            showRenameDialog = true
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Fork", color = C.Text) },
                        onClick = {
                            overflowExpanded = false
                            scope.launch {
                                repo.forkThread(threadId).onSuccess { forkedId ->
                                    infoBanner = "Forked thread created (${forkedId.take(8)}). Open it from Home."
                                }
                            }
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Compact", color = C.Text) },
                        onClick = {
                            overflowExpanded = false
                            repo.compactThread(threadId)
                            infoBanner = "Requested context compaction…"
                        },
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                if (summary?.archived == true) "Unarchive" else "Archive",
                                color = C.Text,
                            )
                        },
                        onClick = {
                            overflowExpanded = false
                            repo.archiveThread(threadId, !(summary?.archived ?: false))
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Delete", color = C.Red) },
                        onClick = {
                            overflowExpanded = false
                            showDeleteDialog = true
                        },
                    )
                }
            }
        }

        HorizontalDivider(color = C.Divider)

        // Error or info banners
        if (!state.lastError.isNullOrBlank()) {
            StatusBanner(
                text = state.lastError.orEmpty(),
                tone = BannerTone.Error,
                trailingLabel = "Dismiss",
                onClick = { repo.clearError() },
            )
        }
        if (!infoBanner.isNullOrBlank()) {
            StatusBanner(
                text = infoBanner.orEmpty(),
                tone = BannerTone.Neutral,
                trailingLabel = "Dismiss",
                onClick = { infoBanner = null },
            )
        }

        // Turn plan banner
        if (thread != null && thread.planSteps.isNotEmpty()) {
            TurnPlanBanner(
                steps = thread.planSteps,
                explanation = thread.planExplanation,
            )
        }

        // Transcript list
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .nestedScroll(scrollBreakConnection),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
            if (orderedItems.isEmpty()) {
                item(key = "session_empty") {
                    if (thread == null || !thread.loaded) {
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 32.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(Modifier.size(18.dp), color = C.Accent, strokeWidth = 2.dp)
                            Text(
                                "  Loading transcript…",
                                color = C.Muted,
                                fontSize = 13.5.sp,
                            )
                        }
                    } else {
                        EmptyState(
                            title = "Ready for your message",
                            subtitle = "Send a prompt below to start working in this thread.",
                            icon = R.drawable.ic_terminal,
                        )
                    }
                }
            } else {
                items(orderedItems, key = { it.id }) { item ->
                    TranscriptItemView(
                        item = item,
                        repo = repo,
                        threadCwd = threadCwd,
                        onOpenDiff = { onOpenDiff(threadId) },
                        onViewImage = { bytes, name -> viewingImage = bytes to name },
                        onOpenArtifact = { viewingArtifact = it },
                    )
                }
            }

            if (isRunning) {
                item(key = "running_footer") {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            color = C.Accent,
                            strokeWidth = 2.dp,
                        )
                        Text(
                            text = "Codex is working…",
                            color = C.Muted,
                            fontSize = 12.5.sp,
                        )
                    }
                }
            }
            }

            if (!autoFollow && listState.canScrollForward) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 14.dp, bottom = 12.dp)
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(C.Surface2)
                        .border(1.dp, C.BorderStrong, CircleShape)
                        .clickable {
                            autoFollow = true
                            scope.launch {
                                val total = listState.layoutInfo.totalItemsCount
                                if (total > 0) listState.scrollToItem(total - 1, Int.MAX_VALUE / 2)
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    CodexIcon(R.drawable.ic_chevron_down, tint = C.Text, size = 18.dp, contentDescription = "Scroll to bottom")
                }
            }
        }

        // Interactive approval & user-input cards pinned above composer
        if (threadInteractions.isNotEmpty()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (interaction in threadInteractions) {
                    if (interaction.kind == InteractionKind.UserInput) {
                        UserInputCard(
                            interaction = interaction,
                            onSubmit = { answers -> repo.respondUserInput(interaction.requestId, answers) },
                        )
                    } else {
                        ApprovalCard(
                            interaction = interaction,
                            onDecision = { decision -> repo.respondApproval(interaction.requestId, decision) },
                        )
                    }
                }
            }
        }

        // Bottom composer
        SessionComposerBar(
            connected = state.connection == ConnectionStatus.Ready,
            isRunning = isRunning,
            prompt = prompt,
            onPromptChange = { next ->
                prompt = next
                repo.settings.setDraft(threadId, next)
            },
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
                if (m.supportedReasoningEfforts.isNotEmpty() &&
                    m.supportedReasoningEfforts.none { it.effort == selectedEffort }
                ) {
                    selectedEffort = m.defaultReasoningEffort
                }
            },
            selectedEffort = selectedEffort,
            onSelectEffort = { selectedEffort = it },
            selectedApproval = selectedApproval,
            onSelectApproval = {
                approvalOverride = it
                if (isRunning) infoBanner = "Permission changes apply to the next turn."
            },
            localServer = repo.settings.isLocalLoopback(),
            selectedSandbox = sandboxOverride ?: thread?.sandboxMode,
            onSelectSandbox = {
                sandboxOverride = it
                if (isRunning) infoBanner = "Permission changes apply to the next turn."
            },
            sending = sending,
            onInterrupt = { repo.interruptTurn(threadId) },
            onSend = {
                if (sending) return@SessionComposerBar
                sending = true
                autoFollow = true
                val promptToSend = prompt.trim()
                val attsToSend = attachments
                val skillsToSend = selectedSkills
                val shouldSteer = isRunning
                val requestedSandbox = sandboxOverride
                val requestedApproval = selectedApproval
                scope.launch {
                    val res = repo.sendTurn(
                        threadId = threadId,
                        prompt = promptToSend,
                        model = selectedModel,
                        effort = selectedEffort,
                        approvalPolicy = requestedApproval,
                        sandboxOverride = requestedSandbox,
                        attachments = attsToSend,
                        selectedSkills = skillsToSend,
                        steer = shouldSteer,
                    )
                    sending = false
                    res.onSuccess {
                        if (!shouldSteer) {
                            if (sandboxOverride == requestedSandbox) sandboxOverride = null
                            if (approvalOverride == requestedApproval) approvalOverride = null
                        }
                        prompt = ""
                        attachments = emptyList()
                        selectedSkills = emptyList()
                    }
                }
            },
        )
    }

    // Full-screen image viewer
    viewingImage?.let { (bytes, name) ->
        ByteArrayImageViewer(
            bytes = bytes,
            name = name,
            onClose = { viewingImage = null },
        )
    }

    // Rename dialog
    if (showRenameDialog) {
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            containerColor = C.Card,
            title = { Text("Rename thread", color = C.Text, fontWeight = FontWeight.SemiBold) },
            text = {
                Field(
                    label = "Title",
                    value = renameInput,
                    onValueChange = { renameInput = it },
                    placeholder = "Enter thread title",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (renameInput.isNotBlank()) {
                            repo.renameThread(threadId, renameInput)
                        }
                        showRenameDialog = false
                    },
                ) {
                    Text("Save", color = C.AccentText, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) {
                    Text("Cancel", color = C.Muted)
                }
            },
        )
    }

    // Delete confirmation dialog
    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            containerColor = C.Card,
            title = { Text("Delete thread?", color = C.Text, fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    "Permanently delete this thread and return to Home?",
                    color = C.TextSoft,
                    fontSize = 14.sp,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteDialog = false
                        repo.deleteThread(threadId)
                        onBack()
                    },
                ) {
                    Text("Delete", color = C.Red, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text("Cancel", color = C.Muted)
                }
            },
        )
    }

    viewingArtifact?.let { target ->
        ArtifactPreviewDialog(
            target = target,
            repo = repo,
            onDismiss = { viewingArtifact = null },
        )
    }
}

@Composable
private fun TurnPlanBanner(
    steps: List<PlanStep>,
    explanation: String?,
) {
    var expanded by remember { mutableStateOf(false) }
    val doneCount = steps.count { it.status.equals("completed", ignoreCase = true) }

    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(C.Surface)
            .border(1.dp, C.Border, RoundedCornerShape(12.dp))
            .clickable { expanded = !expanded }
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CodexIcon(R.drawable.ic_list, tint = C.Accent, size = 15.dp)
            Text(
                text = "Plan · $doneCount/${steps.size} completed",
                color = C.Text,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            CodexIcon(
                if (expanded) R.drawable.ic_chevron_down else R.drawable.ic_chevron_right,
                tint = C.Muted,
                size = 15.dp,
            )
        }
        if (expanded) {
            if (!explanation.isNullOrBlank()) {
                Text(explanation, color = C.Muted, fontSize = 12.sp, lineHeight = 17.sp)
            }
            for (s in steps) {
                val (dotColor, textColor) = when (s.status.lowercase()) {
                    "completed" -> C.Green to C.Muted
                    "in_progress", "inprogress" -> C.Accent to C.Text
                    else -> C.Faint to C.TextSoft
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    StatusDot(dotColor, size = 6.dp)
                    Text(
                        text = s.step,
                        color = textColor,
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun TranscriptItemView(
    item: ThreadItemData,
    repo: CodexRepository,
    threadCwd: String,
    onOpenDiff: () -> Unit,
    onViewImage: (ByteArray, String) -> Unit,
    onOpenArtifact: (ArtifactTarget) -> Unit,
) {
    when (item.type) {
        "userMessage" -> UserMessageBubble(item, repo, onViewImage)
        "agentMessage" -> AgentMessageBlock(item, repo, threadCwd, onOpenArtifact)
        "reasoning" -> ReasoningCard(item)
        "commandExecution" -> CommandExecutionCard(item)
        "fileChange" -> FileChangeCard(item, onOpenDiff)
        "plan" -> PlanItemCard(item)
        "mcpToolCall", "dynamicToolCall" -> ToolCallCard(item)
        "webSearch" -> WebSearchPill(item)
        "imageView", "imageGeneration" -> ImageItemCard(item, repo, onViewImage)
        "collabAgentToolCall" -> CollabAgentCard(item)
        "contextCompaction" -> ContextCompactionDivider(item)
        else -> FallbackItemCard(item)
    }
}

@Composable
private fun UserMessageBubble(
    item: ThreadItemData,
    repo: CodexRepository,
    onViewImage: (ByteArray, String) -> Unit,
) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        Column(
            Modifier
                .widthIn(max = 320.dp)
                .clip(RoundedCornerShape(16.dp, 16.dp, 4.dp, 16.dp))
                .background(C.AccentBg)
                .border(1.dp, C.PermBorder, RoundedCornerShape(16.dp, 16.dp, 4.dp, 16.dp))
                .padding(horizontal = 13.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (item.text.isNotBlank()) {
                SelectionContainer {
                    Text(
                        text = item.text,
                        color = C.Text,
                        fontSize = 14.5.sp,
                        lineHeight = 20.sp,
                    )
                }
            }
            if (item.imagePaths.isNotEmpty()) {
                RepoImageThumbnailRow(
                    paths = item.imagePaths,
                    repo = repo,
                    onOpen = onViewImage,
                )
            }
        }
    }
}

@Composable
private fun AgentMessageBlock(
    item: ThreadItemData,
    repo: CodexRepository,
    threadCwd: String,
    onOpenArtifact: (ArtifactTarget) -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (item.phase.equals("commentary", ignoreCase = true)) {
            Text(
                text = "Commentary",
                color = C.Faint,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
            )
        }
        if (item.text.isNotBlank()) {
            RichText(
                text = item.text,
                color = if (item.phase.equals("commentary", ignoreCase = true)) C.TextSoft else C.Text,
                repo = repo,
                baseCwd = threadCwd,
                onOpenArtifact = onOpenArtifact,
            )
        }
    }
}

@Composable
private fun ReasoningCard(item: ThreadItemData) {
    var expanded by remember { mutableStateOf(false) }
    val hasDetails = item.reasoningText.isNotBlank() || item.reasoningSummary.isNotBlank()
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(C.Surface)
            .border(1.dp, C.Border, RoundedCornerShape(12.dp))
            .clickable(enabled = hasDetails) { expanded = !expanded }
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            StatusDot(C.Muted, size = 6.dp)
            Text(
                text = "Reasoning",
                color = C.Muted,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            if (hasDetails) {
                CodexIcon(
                    if (expanded) R.drawable.ic_chevron_down else R.drawable.ic_chevron_right,
                    tint = C.Faint,
                    size = 15.dp,
                )
            }
        }
        if (item.reasoningSummary.isNotBlank()) {
            Text(
                text = item.reasoningSummary,
                color = C.TextSoft,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                maxLines = if (expanded) Int.MAX_VALUE else 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (expanded && item.reasoningText.isNotBlank()) {
            HorizontalDivider(color = C.Divider)
            SelectionContainer {
                Text(
                    text = item.reasoningText,
                    color = C.Muted,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                )
            }
        }
    }
}

@Composable
private fun CommandExecutionCard(item: ThreadItemData) {
    var expanded by remember { mutableStateOf(false) }
    val isRunning = item.exitCode == null &&
        (item.status.equals("inProgress", true) || item.status.equals("running", true))
    val exitColor = when {
        isRunning -> C.Amber
        item.exitCode == 0 -> C.Green
        item.exitCode != null -> C.Red
        else -> C.Muted
    }
    val exitBg = when {
        isRunning -> C.AmberBg
        item.exitCode == 0 -> C.GreenBg
        item.exitCode != null -> C.DelBg
        else -> C.Surface2
    }
    val exitLabel = when {
        isRunning -> "running"
        item.exitCode != null -> "exit ${item.exitCode}"
        item.status.isNotBlank() -> item.status
        else -> ""
    }
    val durationLabel = item.durationMs?.let { ms ->
        if (ms >= 1000L) String.format(java.util.Locale.US, "%.1fs", ms / 1000.0) else "${ms}ms"
    }.orEmpty()

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(C.Card)
            .border(1.dp, C.Border, RoundedCornerShape(12.dp))
            .clickable { expanded = !expanded }
            .padding(11.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            CodexIcon(R.drawable.ic_terminal, tint = C.AccentText, size = 15.dp)
            Text(
                text = "$ ${item.command.ifBlank { "command" }}",
                color = C.Text,
                fontFamily = Mono,
                fontSize = 12.5.sp,
                maxLines = if (expanded) 4 else 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (exitLabel.isNotBlank()) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(exitBg)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(exitLabel, color = exitColor, fontSize = 11.sp, fontFamily = Mono)
                }
            }
            CodexIcon(
                if (expanded) R.drawable.ic_chevron_down else R.drawable.ic_chevron_right,
                tint = C.Faint,
                size = 15.dp,
            )
        }

        if (item.cwd.isNotBlank() || durationLabel.isNotBlank()) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (item.cwd.isNotBlank()) {
                    Text(
                        text = item.cwd.trimEnd('/').substringAfterLast('/').ifBlank { item.cwd },
                        color = C.Faint,
                        fontFamily = Mono,
                        fontSize = 11.sp,
                    )
                }
                if (durationLabel.isNotBlank()) {
                    Text(durationLabel, color = C.Faint, fontFamily = Mono, fontSize = 11.sp)
                }
            }
        }

        if (expanded && item.commandOutput.isNotBlank()) {
            CodeBlock(
                text = item.commandOutput.trimEnd(),
                language = "output",
            )
        }
    }
}

@Composable
private fun FileChangeCard(
    item: ThreadItemData,
    onOpenDiff: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(C.Card)
            .border(1.dp, C.Border, RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CodexIcon(R.drawable.ic_diff, tint = C.Accent, size = 16.dp)
            Text(
                text = "File changes (${item.fileChanges.size})",
                color = C.Text,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Chip("View diff", onClick = onOpenDiff, icon = R.drawable.ic_diff, on = true)
        }

        for (fc in item.fileChanges) {
            val (badgeColor, badgeBg) = when (fc.kind.lowercase()) {
                "add", "create" -> C.Green to C.GreenBg
                "delete", "remove" -> C.Red to C.DelBg
                else -> C.Amber to C.AmberBg
            }
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .background(badgeBg)
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                ) {
                    Text(fc.kind.uppercase().take(3), color = badgeColor, fontFamily = Mono, fontSize = 10.sp)
                }
                Text(
                    text = fc.path,
                    color = C.TextSoft,
                    fontFamily = Mono,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun PlanItemCard(item: ThreadItemData) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(C.Surface)
            .border(1.dp, C.PermBorder, RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            CodexIcon(R.drawable.ic_list, tint = C.Accent, size = 15.dp)
            Text("Plan", color = C.AccentText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        if (item.text.isNotBlank()) {
            RichText(item.text)
        }
    }
}

@Composable
private fun ToolCallCard(item: ThreadItemData) {
    var expanded by remember { mutableStateOf(false) }
    val label = listOf(item.serverName, item.toolName).filter { it.isNotBlank() }.joinToString(" / ")
        .ifBlank { item.type }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(C.Card)
            .border(1.dp, if (item.toolError != null) C.Red.copy(alpha = 0.5f) else C.Border, RoundedCornerShape(12.dp))
            .clickable { expanded = !expanded }
            .padding(11.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CodexIcon(R.drawable.ic_jobs, tint = C.AccentText, size = 15.dp)
            Text(
                text = label,
                color = C.Text,
                fontFamily = Mono,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (item.status.isNotBlank()) {
                Text(
                    text = item.status,
                    color = if (item.toolError != null) C.Red else C.Muted,
                    fontSize = 11.sp,
                    fontFamily = Mono,
                )
            }
            CodexIcon(
                if (expanded) R.drawable.ic_chevron_down else R.drawable.ic_chevron_right,
                tint = C.Faint,
                size = 15.dp,
            )
        }

        if (!item.toolError.isNullOrBlank()) {
            Text(
                text = item.toolError,
                color = C.Red,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
        }

        if (expanded) {
            if (item.toolArgs.isNotBlank()) {
                CodeBlock(item.toolArgs, language = "args")
            }
            if (item.toolResult.isNotBlank()) {
                CodeBlock(item.toolResult, language = "result")
            }
        }
    }
}

@Composable
private fun WebSearchPill(item: ThreadItemData) {
    Row(
        Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(C.Surface)
            .border(1.dp, C.Border, RoundedCornerShape(20.dp))
            .padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        CodexIcon(R.drawable.ic_search, tint = C.AccentText, size = 14.dp)
        Text(
            text = item.searchQuery.ifBlank { item.text }.ifBlank { "Web search" },
            color = C.TextSoft,
            fontSize = 12.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ImageItemCard(
    item: ThreadItemData,
    repo: CodexRepository,
    onViewImage: (ByteArray, String) -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(C.Card)
            .border(1.dp, C.Border, RoundedCornerShape(12.dp))
            .padding(11.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            CodexIcon(R.drawable.ic_image, tint = C.AccentText, size = 15.dp)
            Text(
                text = if (item.type == "imageGeneration") "Generated image" else "Image view",
                color = C.Text,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
            )
            if (item.status.isNotBlank()) {
                Text("· ${item.status}", color = C.Muted, fontSize = 11.5.sp)
            }
        }
        if (item.text.isNotBlank()) {
            Text(item.text, color = C.Muted, fontSize = 12.5.sp, lineHeight = 17.sp)
        }
        if (item.imagePaths.isNotEmpty()) {
            RepoImageThumbnailRow(
                paths = item.imagePaths,
                repo = repo,
                onOpen = onViewImage,
            )
        }
    }
}

@Composable
private fun RepoImageThumbnailRow(
    paths: List<String>,
    repo: CodexRepository,
    onOpen: (ByteArray, String) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (path in paths) {
            RepoImageThumbnail(path = path, repo = repo, onOpen = onOpen)
        }
    }
}

private sealed interface RepoImageState {
    data object Loading : RepoImageState
    data object Failed : RepoImageState
    data class Ready(val bytes: ByteArray, val bitmap: ImageBitmap) : RepoImageState
}

@Composable
private fun RepoImageThumbnail(
    path: String,
    repo: CodexRepository,
    onOpen: (ByteArray, String) -> Unit,
) {
    val fileName = remember(path) { path.substringAfterLast('/').ifBlank { path } }
    val state by produceState<RepoImageState>(RepoImageState.Loading, path) {
        val bytes = repo.readFileBytes(path).getOrNull()
        if (bytes == null || bytes.isEmpty()) {
            value = RepoImageState.Failed
            return@produceState
        }
        val bmp = withContext(Dispatchers.Default) {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        }
        value = if (bmp != null) RepoImageState.Ready(bytes, bmp) else RepoImageState.Failed
    }

    Box(
        Modifier
            .size(104.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(C.Code)
            .border(1.dp, C.Border, RoundedCornerShape(10.dp))
            .clickable(enabled = state is RepoImageState.Ready) {
                val ready = state as? RepoImageState.Ready ?: return@clickable
                onOpen(ready.bytes, fileName)
            },
        contentAlignment = Alignment.Center,
    ) {
        when (val s = state) {
            RepoImageState.Loading -> CircularProgressIndicator(Modifier.size(16.dp), color = C.Muted, strokeWidth = 2.dp)
            RepoImageState.Failed -> CodexIcon(R.drawable.ic_image, tint = C.Faint, size = 20.dp)
            is RepoImageState.Ready -> Image(
                bitmap = s.bitmap,
                contentDescription = fileName,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
    }
}

@Composable
private fun CollabAgentCard(item: ThreadItemData) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(C.Surface)
            .border(1.dp, C.Border, RoundedCornerShape(12.dp))
            .padding(11.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            CodexIcon(R.drawable.ic_subagent, tint = C.AccentText, size = 15.dp)
            Text(
                text = item.toolName.ifBlank { "Subagent" },
                color = C.Text,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            if (item.status.isNotBlank()) {
                Text(item.status, color = C.Muted, fontSize = 11.5.sp, fontFamily = Mono)
            }
        }
        if (item.text.isNotBlank()) {
            Text(item.text, color = C.TextSoft, fontSize = 12.5.sp, lineHeight = 18.sp)
        }
    }
}

@Composable
private fun ContextCompactionDivider(item: ThreadItemData) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        HorizontalDivider(Modifier.weight(1f), color = C.Divider)
        Text(
            text = item.text.ifBlank { "Context compacted" },
            color = C.Faint,
            fontSize = 11.5.sp,
        )
        HorizontalDivider(Modifier.weight(1f), color = C.Divider)
    }
}

@Composable
private fun FallbackItemCard(item: ThreadItemData) {
    var expanded by remember { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(C.Surface)
            .border(1.dp, C.Border, RoundedCornerShape(12.dp))
            .clickable(enabled = item.rawJson.isNotBlank()) { expanded = !expanded }
            .padding(11.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = item.type,
                color = C.Muted,
                fontFamily = Mono,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            if (item.rawJson.isNotBlank()) {
                CodexIcon(
                    if (expanded) R.drawable.ic_chevron_down else R.drawable.ic_chevron_right,
                    tint = C.Faint,
                    size = 15.dp,
                )
            }
        }
        if (item.text.isNotBlank()) {
            Text(item.text, color = C.TextSoft, fontSize = 13.sp, lineHeight = 18.sp)
        }
        if (expanded && item.rawJson.isNotBlank()) {
            CodeBlock(item.rawJson, language = "json")
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ApprovalCard(
    interaction: PendingInteraction,
    onDecision: (String) -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(C.PermBg)
            .border(1.dp, C.PermBorder, RoundedCornerShape(14.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CodexIcon(R.drawable.ic_shield, tint = C.Accent, size = 18.dp)
            Text(
                text = interaction.title,
                color = C.Text,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
        }

        if (!interaction.command.isNullOrBlank()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(C.Code)
                    .border(1.dp, C.Border, RoundedCornerShape(8.dp))
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Text(
                    text = "$ ${interaction.command}",
                    color = C.Text,
                    fontFamily = Mono,
                    fontSize = 12.5.sp,
                )
            }
        }

        if (!interaction.cwd.isNullOrBlank()) {
            Text(
                text = "cwd: ${interaction.cwd}",
                color = C.Muted,
                fontFamily = Mono,
                fontSize = 11.5.sp,
            )
        }

        if (!interaction.grantRoot.isNullOrBlank()) {
            Text(
                text = "root: ${interaction.grantRoot}",
                color = C.Muted,
                fontFamily = Mono,
                fontSize = 11.5.sp,
            )
        }

        val detail = interaction.reason?.ifBlank { null }
            ?: interaction.subtitle.takeIf { it.isNotBlank() && it != interaction.command }
        if (!detail.isNullOrBlank()) {
            Text(
                text = detail,
                color = C.TextSoft,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
            )
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Chip("Allow once", onClick = { onDecision("accept") }, icon = R.drawable.ic_check, on = true)
            Chip("Allow session", onClick = { onDecision("acceptForSession") }, on = true)
            Chip("Decline", onClick = { onDecision("decline") }, warn = true)
            Chip("Cancel turn", onClick = { onDecision("cancel") }, warn = true)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UserInputCard(
    interaction: PendingInteraction,
    onSubmit: (Map<String, List<String>>) -> Unit,
) {
    val selectedOptions = remember(interaction.requestId) { mutableStateMapOf<String, List<String>>() }
    val freeText = remember(interaction.requestId) { mutableStateMapOf<String, String>() }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(C.PermBg)
            .border(1.dp, C.PermBorder, RoundedCornerShape(14.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CodexIcon(R.drawable.ic_alert, tint = C.Accent, size = 18.dp)
            Text(
                text = interaction.title,
                color = C.Text,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }

        for (q in interaction.questions) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (q.header.isNotBlank() && q.header != interaction.title) {
                    Text(q.header, color = C.AccentText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                if (q.question.isNotBlank()) {
                    Text(q.question, color = C.Text, fontSize = 13.5.sp, lineHeight = 19.sp)
                }

                if (q.options.isNotEmpty()) {
                    val chosen = selectedOptions[q.id].orEmpty()
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        for (opt in q.options) {
                            val isSelected = chosen.contains(opt.label)
                            Column(
                                Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (isSelected) C.AccentBg else C.Surface)
                                    .border(
                                        1.dp,
                                        if (isSelected) C.Accent else C.Border,
                                        RoundedCornerShape(10.dp),
                                    )
                                    .clickable {
                                        val next = if (isSelected) chosen - opt.label else chosen + opt.label
                                        selectedOptions[q.id] = next
                                    }
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                            ) {
                                Text(
                                    text = opt.label,
                                    color = if (isSelected) C.AccentText else C.Text,
                                    fontSize = 13.sp,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                )
                                if (opt.description.isNotBlank()) {
                                    Text(
                                        text = opt.description,
                                        color = C.Muted,
                                        fontSize = 11.sp,
                                    )
                                }
                            }
                        }
                    }
                }

                if (q.isOther || q.options.isEmpty()) {
                    val txt = freeText[q.id].orEmpty()
                    OutlinedTextField(
                        value = txt,
                        onValueChange = { freeText[q.id] = it },
                        placeholder = {
                            Text(
                                if (q.options.isEmpty()) "Type your answer…" else "Or type a custom answer…",
                                color = C.Faint,
                                fontSize = 13.sp,
                            )
                        },
                        singleLine = q.isSecret,
                        visualTransformation = if (q.isSecret) PasswordVisualTransformation() else VisualTransformation.None,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = C.Surface,
                            unfocusedContainerColor = C.Surface,
                            focusedBorderColor = C.Accent,
                            unfocusedBorderColor = C.BorderStrong,
                            focusedTextColor = C.Text,
                            unfocusedTextColor = C.Text,
                        ),
                    )
                }
            }
        }

        val canSubmit = interaction.questions.all { q ->
            val opts = selectedOptions[q.id].orEmpty()
            val txt = freeText[q.id].orEmpty().trim()
            opts.isNotEmpty() || txt.isNotEmpty()
        }

        PrimaryButton(
            text = "Submit answer",
            enabled = canSubmit,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                val payload = LinkedHashMap<String, List<String>>()
                for (q in interaction.questions) {
                    val vals = buildList {
                        addAll(selectedOptions[q.id].orEmpty())
                        val custom = freeText[q.id].orEmpty().trim()
                        if (custom.isNotEmpty()) add(custom)
                    }
                    payload[q.id] = vals
                }
                onSubmit(payload)
            },
        )
    }
}

@Composable
private fun SessionComposerBar(
    connected: Boolean,
    isRunning: Boolean,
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
    selectedSandbox: String?,
    onSelectSandbox: (String) -> Unit,
    sending: Boolean,
    onInterrupt: () -> Unit,
    onSend: () -> Unit,
) {
    var modelMenu by remember { mutableStateOf(false) }
    var effortMenu by remember { mutableStateOf(false) }
    var approvalMenu by remember { mutableStateOf(false) }
    var skillMenu by remember { mutableStateOf(false) }

    val currentModelInfo = availableModels.firstOrNull { it.model == selectedModel || it.id == selectedModel }
    val effortOptions = remember(currentModelInfo) {
        currentModelInfo?.supportedReasoningEfforts?.map { it.effort }?.takeIf { it.isNotEmpty() }
            ?: SESSION_FALLBACK_EFFORTS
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
        SandboxWarning(localServer, selectedApproval, selectedSandbox)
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
                                Text(
                                    m.displayName,
                                    color = if (m.model == selectedModel) C.AccentText else C.Text,
                                    fontWeight = if (m.model == selectedModel) FontWeight.SemiBold else FontWeight.Normal,
                                )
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
                    text = selectedApproval,
                    onClick = { approvalMenu = true },
                    icon = R.drawable.ic_shield,
                )
                DropdownMenu(
                    expanded = approvalMenu,
                    onDismissRequest = { approvalMenu = false },
                    containerColor = C.Surface,
                ) {
                    for (pol in SESSION_APPROVAL_POLICIES) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    pol,
                                    color = if (pol == selectedApproval) C.AccentText else C.Text,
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
                                    Text(
                                        "$${sk.name}",
                                        color = if (active) C.AccentText else C.Text,
                                    )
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
                        text = if (isRunning) "Steer running turn…" else "Message Codex…",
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

            if (isRunning) {
                Box(
                    Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(C.DelBg)
                        .border(1.dp, C.Red.copy(alpha = 0.4f), RoundedCornerShape(14.dp))
                        .clickable(onClick = onInterrupt),
                    contentAlignment = Alignment.Center,
                ) {
                    CodexIcon(
                        res = R.drawable.ic_stop,
                        tint = C.Red,
                        size = 20.dp,
                        contentDescription = "Interrupt turn",
                    )
                }
            }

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
                        contentDescription = if (isRunning) "Steer turn" else "Send message",
                    )
                }
            }
        }
    }
}
