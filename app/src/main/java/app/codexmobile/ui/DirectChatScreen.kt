package app.codexmobile.ui

import android.content.ClipData
import android.content.ClipboardManager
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.codexmobile.R
import app.codexmobile.data.Attachments
import app.codexmobile.data.CodexRepository
import app.codexmobile.data.DirectAttachment
import app.codexmobile.data.DirectChatRepository
import app.codexmobile.data.DirectMessage
import app.codexmobile.data.DirectMessageStatus
import app.codexmobile.data.DirectModelCatalog
import app.codexmobile.data.PendingAttachment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun DirectChatScreen(
    repo: CodexRepository,
    directRepo: DirectChatRepository,
    chatId: String,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by directRepo.state.collectAsStateWithLifecycle()

    LaunchedEffect(chatId) {
        directRepo.openChat(chatId)
    }

    val chat = state.activeChat?.takeIf { it.id == chatId }
    val summary = state.conversations.firstOrNull { it.id == chatId }
    val title = chat?.title ?: summary?.title ?: "Direct Chat"
    val messages = chat?.messages.orEmpty()
    val currentModel = (chat?.model ?: summary?.model ?: directRepo.settings.directDefaultModel)
        .ifBlank { directRepo.settings.directDefaultModel }
    val caps = remember(currentModel) { DirectModelCatalog.capabilitiesFor(currentModel) }
    val rawEffort = chat?.effort ?: summary?.effort ?: directRepo.settings.directReasoningEffort.ifBlank { null }
    val currentEffort = remember(rawEffort, caps) {
        if (!caps.supportsReasoning) null
        else rawEffort?.takeIf { it in caps.supportedEfforts } ?: caps.supportedEfforts.firstOrNull()
    }
    val isStreaming = state.isStreamingChat(chatId)
    val isConfigured = directRepo.settings.isDirectConfigured(state.provider)

    var overflowExpanded by remember { mutableStateOf(false) }
    var modelMenuExpanded by remember { mutableStateOf(false) }
    var effortMenuExpanded by remember { mutableStateOf(false) }

    var showRenameDialog by remember { mutableStateOf(false) }
    var renameInput by remember { mutableStateOf("") }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var showCustomModelDialog by remember { mutableStateOf(false) }
    var customModelInput by remember { mutableStateOf("") }

    var viewingImage by remember { mutableStateOf<Pair<ByteArray, String>?>(null) }
    var viewingArtifact by remember { mutableStateOf<ArtifactTarget?>(null) }

    var prompt by remember(chatId) { mutableStateOf("") }
    var attachments by remember(chatId) { mutableStateOf<List<PendingAttachment>>(emptyList()) }
    var localError by remember { mutableStateOf<String?>(null) }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetMultipleContents(),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val remaining = (Attachments.MAX_ATTACHMENTS - attachments.size).coerceAtLeast(0)
            val added = mutableListOf<PendingAttachment>()
            for (uri in uris.take(remaining)) {
                val res = withContext(Dispatchers.IO) { Attachments.readFromUri(context, uri) }
                res.onSuccess { att ->
                    if (att.isImage) added += att
                    else localError = "Direct Chat only supports image attachments"
                }.onFailure { err ->
                    localError = err.message ?: "Failed to attach image"
                }
            }
            if (added.isNotEmpty()) {
                attachments = (attachments + added).take(Attachments.MAX_ATTACHMENTS)
            }
        }
    }

    val listState = rememberLazyListState()
    var autoFollow by remember(chatId) { mutableStateOf(true) }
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

    val lastMsgSignature = messages.lastOrNull()?.let {
        "${it.id}:${it.text.length}:${it.reasoningSummary.length}:${it.status}"
    }.orEmpty()

    LaunchedEffect(messages.size, lastMsgSignature, autoFollow) {
        if (!autoFollow || messages.isEmpty() || listState.isScrollInProgress) return@LaunchedEffect
        val total = listState.layoutInfo.totalItemsCount
        if (total > 0) {
            listState.scrollToItem(total - 1, Int.MAX_VALUE / 2)
        }
    }

    fun selectModel(newModel: String) {
        val clean = newModel.trim()
        if (clean.isEmpty()) return
        val newCaps = DirectModelCatalog.capabilitiesFor(clean)
        val nextEffort = if (!newCaps.supportsReasoning) {
            null
        } else {
            currentEffort?.takeIf { it in newCaps.supportedEfforts } ?: newCaps.supportedEfforts.firstOrNull()
        }
        directRepo.updateChatModel(chatId, clean, nextEffort)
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
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconBtn(R.drawable.ic_back, "Back", onClick = onBack)

                Row(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            renameInput = title
                            showRenameDialog = true
                        }
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = title.ifBlank { "New chat" },
                        color = C.Text,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (isStreaming) {
                        StatusDot(C.Accent, size = 7.dp)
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
                            text = { Text("Rename", color = C.Text) },
                            onClick = {
                                overflowExpanded = false
                                renameInput = title
                                showRenameDialog = true
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Settings", color = C.Text) },
                            onClick = {
                                overflowExpanded = false
                                onOpenSettings()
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

            // Model & reasoning effort chips in top bar
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(start = 12.dp, end = 12.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip(
                        text = "API: ${state.provider.label}",
                        onClick = {
                            val next = directRepo.toggleProvider()
                            selectModel(directRepo.settings.defaultModelFor(next))
                        },
                        icon = R.drawable.ic_refresh,
                        on = true,
                    )
                }

                Box {
                    Chip(
                        text = currentModel,
                        onClick = { modelMenuExpanded = true },
                        icon = R.drawable.ic_chevron_down,
                        on = true,
                    )
                    DropdownMenu(
                        expanded = modelMenuExpanded,
                        onDismissRequest = { modelMenuExpanded = false },
                        containerColor = C.Surface,
                    ) {
                        for (m in state.models) {
                            val selected = m == currentModel
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = m,
                                        color = if (selected) C.AccentText else C.Text,
                                        fontFamily = Mono,
                                        fontSize = 13.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    )
                                },
                                onClick = {
                                    modelMenuExpanded = false
                                    selectModel(m)
                                },
                            )
                        }
                        HorizontalDivider(color = C.Divider)
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = "Custom model…",
                                    color = C.AccentText,
                                    fontWeight = FontWeight.Medium,
                                )
                            },
                            onClick = {
                                modelMenuExpanded = false
                                customModelInput = currentModel
                                showCustomModelDialog = true
                            },
                        )
                    }
                }

                if (caps.supportsReasoning && caps.supportedEfforts.isNotEmpty()) {
                    Box {
                        Chip(
                            text = "Effort: ${currentEffort ?: caps.supportedEfforts.first()}",
                            onClick = { effortMenuExpanded = true },
                            icon = R.drawable.ic_chevron_down,
                        )
                        DropdownMenu(
                            expanded = effortMenuExpanded,
                            onDismissRequest = { effortMenuExpanded = false },
                            containerColor = C.Surface,
                        ) {
                            for (eff in caps.supportedEfforts) {
                                val selected = eff == currentEffort
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = eff,
                                            color = if (selected) C.AccentText else C.Text,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        )
                                    },
                                    onClick = {
                                        effortMenuExpanded = false
                                        directRepo.updateChatModel(chatId, currentModel, eff)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }

        HorizontalDivider(color = C.Divider)

        if (!isConfigured) {
            StatusBanner(
                text = "${state.provider.label} API key is not configured for Direct Chat.",
                tone = BannerTone.Warning,
                actionLabel = "Open Settings",
                onClick = onOpenSettings,
                onAction = onOpenSettings,
            )
        }

        if (!state.lastError.isNullOrBlank()) {
            StatusBanner(
                text = state.lastError.orEmpty(),
                tone = BannerTone.Error,
                trailingLabel = "Dismiss",
                onClick = { directRepo.clearError() },
            )
        }

        if (!localError.isNullOrBlank()) {
            StatusBanner(
                text = localError.orEmpty(),
                tone = BannerTone.Error,
                trailingLabel = "Dismiss",
                onClick = { localError = null },
            )
        }

        // Message list
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            if (messages.isEmpty()) {
                EmptyState(
                    title = "Direct Chat",
                    subtitle = "Low-token conversation using $currentModel without agent tool overhead.",
                    icon = R.drawable.ic_send,
                    modifier = Modifier.align(Alignment.Center),
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .nestedScroll(scrollBreakConnection),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    items(messages, key = { it.id }) { msg ->
                        if (msg.role == "user") {
                            DirectUserBubble(
                                msg = msg,
                                directRepo = directRepo,
                                onViewImage = { bytes, name -> viewingImage = bytes to name },
                            )
                        } else {
                            DirectAssistantBlock(
                                msg = msg,
                                isAnyStreaming = state.isStreaming,
                                canRegenerate = msg.id == messages.lastOrNull()?.id,
                                onOpenArtifact = { viewingArtifact = it },
                                onRegenerate = {
                                    autoFollow = true
                                    directRepo.regenerate(chatId, msg.id)
                                },
                            )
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
        }

        // Bottom composer
        DirectComposerBar(
            prompt = prompt,
            onPromptChange = { prompt = it },
            attachments = attachments,
            supportsVision = caps.supportsVision,
            isStreaming = isStreaming,
            onAddImages = { imagePicker.launch("image/*") },
            onRemoveAttachment = { id -> attachments = attachments.filterNot { it.id == id } },
            onStop = { directRepo.stop() },
            onSend = {
                val textToSend = prompt.trim()
                val attsToSend = attachments
                if (textToSend.isBlank() && attsToSend.isEmpty()) return@DirectComposerBar
                autoFollow = true
                directRepo.send(
                    chatId = chatId,
                    text = textToSend,
                    attachments = attsToSend,
                    model = currentModel,
                    effort = currentEffort,
                )
                if (isConfigured) {
                    prompt = ""
                    attachments = emptyList()
                }
            },
        )
    }

    viewingImage?.let { (bytes, name) ->
        ByteArrayImageViewer(
            bytes = bytes,
            name = name,
            onClose = { viewingImage = null },
        )
    }

    viewingArtifact?.let { target ->
        ArtifactPreviewDialog(
            target = target,
            repo = repo,
            onDismiss = { viewingArtifact = null },
        )
    }

    if (showRenameDialog) {
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            containerColor = C.Card,
            title = { Text("Rename chat", color = C.Text, fontWeight = FontWeight.SemiBold) },
            text = {
                Field(
                    label = "Title",
                    value = renameInput,
                    onValueChange = { renameInput = it },
                    placeholder = "Enter conversation title",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (renameInput.isNotBlank()) {
                            directRepo.renameChat(chatId, renameInput.trim())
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

    if (showCustomModelDialog) {
        AlertDialog(
            onDismissRequest = { showCustomModelDialog = false },
            containerColor = C.Card,
            title = { Text("Custom model", color = C.Text, fontWeight = FontWeight.SemiBold) },
            text = {
                Field(
                    label = "Model ID",
                    value = customModelInput,
                    onValueChange = { customModelInput = it },
                    placeholder = "e.g. gpt-6.3-astra",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (customModelInput.isNotBlank()) {
                            selectModel(customModelInput)
                        }
                        showCustomModelDialog = false
                    },
                ) {
                    Text("Apply", color = C.AccentText, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showCustomModelDialog = false }) {
                    Text("Cancel", color = C.Muted)
                }
            },
        )
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            containerColor = C.Card,
            title = { Text("Delete chat?", color = C.Text, fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    "Permanently delete this Direct Chat conversation and its local images?",
                    color = C.TextSoft,
                    fontSize = 14.sp,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteDialog = false
                        directRepo.deleteChat(chatId)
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
}

@Composable
private fun DirectUserBubble(
    msg: DirectMessage,
    directRepo: DirectChatRepository,
    onViewImage: (ByteArray, String) -> Unit,
) {
    val imageAttachments = remember(msg.attachments) { msg.attachments.filter { it.isImage } }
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
            if (msg.text.isNotBlank()) {
                SelectionContainer {
                    Text(
                        text = msg.text,
                        color = C.Text,
                        fontSize = 14.5.sp,
                        lineHeight = 20.sp,
                    )
                }
            }
            if (imageAttachments.isNotEmpty()) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (att in imageAttachments) {
                        DirectLocalImageThumbnail(
                            att = att,
                            directRepo = directRepo,
                            onOpen = onViewImage,
                        )
                    }
                }
            }
        }
    }
}

private sealed interface LocalImageState {
    data object Loading : LocalImageState
    data object Failed : LocalImageState
    data class Ready(val bytes: ByteArray, val bitmap: ImageBitmap) : LocalImageState
}

@Composable
private fun DirectLocalImageThumbnail(
    att: DirectAttachment,
    directRepo: DirectChatRepository,
    onOpen: (ByteArray, String) -> Unit,
) {
    val imageState by produceState<LocalImageState>(LocalImageState.Loading, att.localPath) {
        val bytes = directRepo.loadAttachmentBytes(att.localPath)
        if (bytes == null || bytes.isEmpty()) {
            value = LocalImageState.Failed
            return@produceState
        }
        val bmp = withContext(Dispatchers.Default) {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        }
        value = if (bmp != null) LocalImageState.Ready(bytes, bmp) else LocalImageState.Failed
    }

    Box(
        Modifier
            .size(96.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(C.Code)
            .border(1.dp, C.Border, RoundedCornerShape(10.dp))
            .clickable(enabled = imageState is LocalImageState.Ready) {
                val ready = imageState as? LocalImageState.Ready ?: return@clickable
                onOpen(ready.bytes, att.name)
            },
        contentAlignment = Alignment.Center,
    ) {
        when (val s = imageState) {
            LocalImageState.Loading -> CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                color = C.Muted,
                strokeWidth = 2.dp,
            )
            LocalImageState.Failed -> CodexIcon(R.drawable.ic_image, tint = C.Faint, size = 20.dp)
            is LocalImageState.Ready -> Image(
                bitmap = s.bitmap,
                contentDescription = att.name,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
    }
}

@Composable
private fun DirectAssistantBlock(
    msg: DirectMessage,
    isAnyStreaming: Boolean,
    onOpenArtifact: (ArtifactTarget) -> Unit,
    canRegenerate: Boolean,
    onRegenerate: () -> Unit,
) {
    val context = LocalContext.current
    var copied by remember(msg.id) { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (msg.reasoningSummary.isNotBlank()) {
            DirectReasoningSummaryCard(summary = msg.reasoningSummary)
        }

        if (msg.text.isNotBlank()) {
            RichText(
                text = msg.text,
                color = C.Text,
                onOpenArtifact = onOpenArtifact,
            )
        }

        when (msg.status) {
            DirectMessageStatus.STREAMING -> {
                DirectStatusPill(
                    label = if (msg.text.isBlank()) "Thinking…" else "Streaming…",
                    fg = C.AccentText,
                    bg = C.AccentBg,
                    showSpinner = true,
                )
            }
            DirectMessageStatus.CANCELLED -> {
                DirectStatusPill(
                    label = "Cancelled",
                    fg = C.Muted,
                    bg = C.Surface2,
                )
            }
            DirectMessageStatus.INTERRUPTED -> {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    DirectStatusPill(
                        label = "Interrupted",
                        fg = C.Amber,
                        bg = C.AmberBg,
                    )
                    if (!msg.error.isNullOrBlank()) {
                        Text(
                            text = msg.error,
                            color = C.Amber,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                        )
                    }
                }
            }
            DirectMessageStatus.FAILED -> {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    DirectStatusPill(
                        label = "Failed",
                        fg = C.Red,
                        bg = C.DelBg,
                    )
                    if (!msg.error.isNullOrBlank()) {
                        Text(
                            text = msg.error,
                            color = C.Red,
                            fontSize = 12.5.sp,
                            lineHeight = 17.sp,
                        )
                    }
                }
            }
            DirectMessageStatus.COMPLETE -> Unit
        }

        // Token usage footer row
        val usageText = msg.usage?.takeIf { it.hasData }?.let { u ->
            buildString {
                append("↑ ${u.input}")
                if (u.cached > 0L) append(" · Cached ${u.cached}")
                append(" · ↓ ${u.output}")
                if (u.reasoning > 0L) append(" · Reason ${u.reasoning}")
            }
        } ?: "—"

        Text(
            text = usageText,
            color = C.Faint,
            fontFamily = Mono,
            fontSize = 11.sp,
        )

        if (msg.status != DirectMessageStatus.STREAMING) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(C.Surface)
                        .border(1.dp, C.Border, RoundedCornerShape(8.dp))
                        .clickable(enabled = msg.text.isNotBlank()) {
                            val cb = context.getSystemService(ClipboardManager::class.java)
                            cb?.setPrimaryClip(ClipData.newPlainText("message", msg.text))
                            copied = true
                        }
                        .padding(horizontal = 9.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    CodexIcon(
                        res = if (copied) R.drawable.ic_check else R.drawable.ic_copy,
                        tint = if (copied) C.Green else C.Muted,
                        size = 13.dp,
                    )
                    Text(
                        text = if (copied) "Copied" else "Copy",
                        color = if (copied) C.Green else C.TextSoft,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }

                if (canRegenerate) Row(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(C.Surface)
                        .border(1.dp, C.Border, RoundedCornerShape(8.dp))
                        .clickable(enabled = !isAnyStreaming, onClick = onRegenerate)
                        .padding(horizontal = 9.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    CodexIcon(
                        res = R.drawable.ic_refresh,
                        tint = if (isAnyStreaming) C.Faint else C.Muted,
                        size = 13.dp,
                    )
                    Text(
                        text = "Regenerate",
                        color = if (isAnyStreaming) C.Faint else C.TextSoft,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}

@Composable
private fun DirectReasoningSummaryCard(summary: String) {
    var expanded by remember { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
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
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            StatusDot(C.Muted, size = 6.dp)
            Text(
                text = "Reasoning summary",
                color = C.Muted,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            CodexIcon(
                res = if (expanded) R.drawable.ic_chevron_down else R.drawable.ic_chevron_right,
                tint = C.Faint,
                size = 15.dp,
            )
        }
        if (expanded) {
            SelectionContainer {
                Text(
                    text = summary,
                    color = C.TextSoft,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                )
            }
        } else {
            Text(
                text = summary,
                color = C.TextSoft,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun DirectStatusPill(
    label: String,
    fg: Color,
    bg: Color,
    showSpinner: Boolean = false,
) {
    Row(
        Modifier
            .clip(CircleShape)
            .background(bg)
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (showSpinner) {
            CircularProgressIndicator(
                modifier = Modifier.size(11.dp),
                color = fg,
                strokeWidth = 1.75.dp,
            )
        } else {
            StatusDot(fg, size = 6.dp)
        }
        Text(
            text = label,
            color = fg,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun DirectComposerBar(
    prompt: String,
    onPromptChange: (String) -> Unit,
    attachments: List<PendingAttachment>,
    supportsVision: Boolean,
    isStreaming: Boolean,
    onAddImages: () -> Unit,
    onRemoveAttachment: (String) -> Unit,
    onStop: () -> Unit,
    onSend: () -> Unit,
) {
    val canSend = !isStreaming && (prompt.isNotBlank() || attachments.isNotEmpty())
    val canAttach = supportsVision && attachments.size < Attachments.MAX_ATTACHMENTS

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
            .background(C.Card)
            .border(1.dp, C.Border, RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (attachments.isNotEmpty()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (att in attachments) {
                    Chip(
                        text = "${att.name} ×",
                        onClick = { onRemoveAttachment(att.id) },
                        icon = R.drawable.ic_image,
                        on = true,
                    )
                }
            }
        }

        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            IconBtn(
                res = R.drawable.ic_image,
                label = if (supportsVision) "Attach images" else "Vision not supported",
                onClick = onAddImages,
                tint = C.Muted,
                enabled = canAttach,
            )

            OutlinedTextField(
                value = prompt,
                onValueChange = onPromptChange,
                placeholder = {
                    Text(
                        text = "Message…",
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

            if (isStreaming) {
                Box(
                    Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(C.DelBg)
                        .border(1.dp, C.Red.copy(alpha = 0.4f), RoundedCornerShape(14.dp))
                        .clickable(onClick = onStop),
                    contentAlignment = Alignment.Center,
                ) {
                    CodexIcon(
                        res = R.drawable.ic_stop,
                        tint = C.Red,
                        size = 20.dp,
                        contentDescription = "Stop streaming",
                    )
                }
            } else {
                Box(
                    Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (canSend) C.Accent else C.Surface2)
                        .clickable(enabled = canSend, onClick = onSend),
                    contentAlignment = Alignment.Center,
                ) {
                    CodexIcon(
                        res = R.drawable.ic_send,
                        tint = if (canSend) C.OnAccent else C.Faint,
                        size = 20.dp,
                        contentDescription = "Send message",
                    )
                }
            }
        }
    }
}
