package app.codexmobile.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.codexmobile.R
import app.codexmobile.data.CodexRepository
import app.codexmobile.data.CodexSettings
import app.codexmobile.data.FsEntry
import app.codexmobile.data.FuzzySearchMatch
import kotlinx.coroutines.delay

private sealed interface FilePreviewState {
    data object Closed : FilePreviewState
    data class Loading(val path: String, val name: String, val isImage: Boolean) : FilePreviewState
    data class ImageReady(val path: String, val name: String, val bytes: ByteArray) : FilePreviewState
    data class TextReady(val path: String, val name: String, val text: String) : FilePreviewState
    data class Error(val path: String, val name: String, val message: String) : FilePreviewState
}

@Composable
fun FilesScreen(repo: CodexRepository, initialPath: String, onBack: () -> Unit) {
    val rootPath = remember(initialPath) {
        normalizeDirPath(initialPath.ifBlank { CodexSettings.DEFAULT_WORKDIR })
    }
    var currentPath by remember(rootPath) { mutableStateOf(rootPath) }
    var entries by remember { mutableStateOf<List<FsEntry>>(emptyList()) }
    var dirLoading by remember { mutableStateOf(true) }
    var dirError by remember { mutableStateOf<String?>(null) }
    var reloadTick by remember { mutableIntStateOf(0) }

    var searchQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<FuzzySearchMatch>>(emptyList()) }
    var searchLoading by remember { mutableStateOf(false) }
    var searchError by remember { mutableStateOf<String?>(null) }

    var preview by remember { mutableStateOf<FilePreviewState>(FilePreviewState.Closed) }
    var openTarget by remember { mutableStateOf<Pair<String, String>?>(null) }

    LaunchedEffect(currentPath, reloadTick) {
        dirLoading = true
        dirError = null
        repo.listDirectory(currentPath)
            .onSuccess {
                entries = it
                dirLoading = false
            }
            .onFailure { err ->
                dirError = err.message ?: "Failed to read directory"
                dirLoading = false
            }
    }

    LaunchedEffect(searchQuery, rootPath) {
        val trimmed = searchQuery.trim()
        if (trimmed.isEmpty()) {
            searchResults = emptyList()
            searchLoading = false
            searchError = null
            return@LaunchedEffect
        }
        searchLoading = true
        searchError = null
        delay(250L)
        repo.fuzzySearchFiles(rootPath, trimmed)
            .onSuccess { matches ->
                searchResults = matches
                searchLoading = false
            }
            .onFailure { err ->
                searchError = err.message ?: "Search failed"
                searchLoading = false
            }
    }

    LaunchedEffect(openTarget) {
        val (path, name) = openTarget ?: return@LaunchedEffect
        val isImage = isImageFileName(name)
        preview = FilePreviewState.Loading(path, name, isImage)
        if (isImage) {
            repo.readFileBytes(path)
                .onSuccess { bytes ->
                    preview = FilePreviewState.ImageReady(path, name, bytes)
                }
                .onFailure { err ->
                    preview = FilePreviewState.Error(path, name, err.message ?: "Failed to load image")
                }
        } else {
            repo.readFileText(path)
                .onSuccess { text ->
                    preview = FilePreviewState.TextReady(path, name, text)
                }
                .onFailure { err ->
                    preview = FilePreviewState.Error(path, name, err.message ?: "Failed to read file")
                }
        }
    }

    fun openFile(path: String, name: String) {
        openTarget = path to name
    }

    fun closePreview() {
        openTarget = null
        preview = FilePreviewState.Closed
    }

    Scaffold(
        containerColor = C.Bg,
        topBar = {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(C.Bg)
                    .statusBarsPadding()
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                IconBtn(R.drawable.ic_back, "Back", onBack)
                Column(Modifier.weight(1f)) {
                    Text(
                        "Files",
                        color = C.Text,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        currentPath,
                        color = C.Muted,
                        fontFamily = Mono,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconBtn(R.drawable.ic_refresh, "Refresh", { reloadTick++ })
            }
        },
    ) { innerPadding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Search files in workspace…", color = C.Faint) },
                singleLine = true,
                leadingIcon = { CodexIcon(R.drawable.ic_search, tint = C.Muted, size = 18.dp) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            CodexIcon(R.drawable.ic_x, tint = C.Muted, size = 18.dp, contentDescription = "Clear")
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = C.Accent,
                    unfocusedBorderColor = C.BorderStrong,
                    focusedTextColor = C.Text,
                    unfocusedTextColor = C.Text,
                ),
            )

            if (searchQuery.isNotBlank()) {
                when {
                    searchLoading -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(28.dp), color = C.Accent, strokeWidth = 2.5.dp)
                        }
                    }
                    searchError != null -> {
                        EmptyState(
                            title = "Search error",
                            subtitle = searchError,
                            icon = R.drawable.ic_alert,
                        )
                    }
                    searchResults.isEmpty() -> {
                        EmptyState(
                            title = "No matching files",
                            subtitle = "Try a different filename or path fragment.",
                            icon = R.drawable.ic_search,
                        )
                    }
                    else -> {
                        LazyColumn(
                            Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            items(searchResults, key = { "${it.root}:${it.path}" }) { match ->
                                val fullPath = resolveMatchPath(match)
                                FileItemRow(
                                    name = match.fileName,
                                    subtitle = match.path,
                                    isDirectory = false,
                                    onClick = { openFile(fullPath, match.fileName) },
                                )
                            }
                        }
                    }
                }
            } else {
                BreadcrumbBar(
                    path = currentPath,
                    onNavigate = { currentPath = normalizeDirPath(it) },
                )

                when {
                    dirLoading -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(28.dp), color = C.Accent, strokeWidth = 2.5.dp)
                        }
                    }
                    dirError != null -> {
                        EmptyState(
                            title = "Couldn't open folder",
                            subtitle = dirError,
                            icon = R.drawable.ic_alert,
                            actionLabel = "Retry",
                            onAction = { reloadTick++ },
                        )
                    }
                    else -> {
                        val parent = parentDirPath(currentPath)
                        if (parent == null && entries.isEmpty()) {
                            EmptyState(
                                title = "Empty folder",
                                subtitle = "No files or subdirectories here.",
                                icon = R.drawable.ic_folder,
                            )
                        } else {
                            LazyColumn(
                                Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(bottom = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (parent != null) {
                                    item(key = "..") {
                                        FileItemRow(
                                            name = "..",
                                            subtitle = "Parent folder",
                                            isDirectory = true,
                                            onClick = { currentPath = parent },
                                        )
                                    }
                                }
                                items(entries, key = { it.fullPath }) { entry ->
                                    FileItemRow(
                                        name = entry.name,
                                        subtitle = null,
                                        isDirectory = entry.isDirectory,
                                        onClick = {
                                            if (entry.isDirectory) {
                                                currentPath = normalizeDirPath(entry.fullPath)
                                            } else {
                                                openFile(entry.fullPath, entry.name)
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    when (val p = preview) {
        FilePreviewState.Closed -> Unit
        is FilePreviewState.Loading -> {
            Dialog(onDismissRequest = ::closePreview) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(C.Card)
                        .border(1.dp, C.BorderStrong, RoundedCornerShape(16.dp))
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(Modifier.size(28.dp), color = C.Accent, strokeWidth = 2.5.dp)
                    Text(
                        "Loading ${p.name}…",
                        color = C.Text,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        is FilePreviewState.ImageReady -> {
            ByteArrayImageViewer(
                bytes = p.bytes,
                name = p.name,
                onClose = ::closePreview,
            )
        }
        is FilePreviewState.TextReady -> {
            val kind = classifyArtifactKind(p.name, p.text)
            if (kind == ArtifactKind.Svg || kind == ArtifactKind.Html) {
                ArtifactPreviewDialog(
                    target = ArtifactTarget(
                        title = p.name,
                        kind = kind,
                        path = p.path,
                        inlineContent = p.text,
                    ),
                    repo = repo,
                    onDismiss = ::closePreview,
                )
            } else {
                TextFileViewerDialog(
                    name = p.name,
                    path = p.path,
                    text = p.text,
                    onClose = ::closePreview,
                )
            }
        }
        is FilePreviewState.Error -> {
            Dialog(onDismissRequest = ::closePreview) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(C.Card)
                        .border(1.dp, C.BorderStrong, RoundedCornerShape(16.dp))
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        "Couldn't open ${p.name}",
                        color = C.Text,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(p.message, color = C.Red, fontSize = 13.sp)
                    PrimaryButton(
                        text = "Close",
                        onClick = ::closePreview,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun FileItemRow(
    name: String,
    subtitle: String?,
    isDirectory: Boolean,
    onClick: () -> Unit,
) {
    val iconRes = when {
        isDirectory -> R.drawable.ic_folder
        isImageFileName(name) -> R.drawable.ic_image
        else -> R.drawable.ic_file
    }
    val iconTint = if (isDirectory) C.AccentText else C.Muted

    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(C.Card)
            .border(1.dp, C.Border, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CodexIcon(iconRes, tint = iconTint, size = 18.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                name,
                color = C.Text,
                fontFamily = Mono,
                fontSize = 13.5.sp,
                fontWeight = if (isDirectory) FontWeight.Medium else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle,
                    color = C.Muted,
                    fontFamily = Mono,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (isDirectory) {
            CodexIcon(R.drawable.ic_chevron_right, tint = C.Faint, size = 16.dp)
        }
    }
}

@Composable
private fun TextFileViewerDialog(
    name: String,
    path: String,
    text: String,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val lines = remember(text) { text.lines() }
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1500L)
            copied = false
        }
    }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .background(C.Bg)
                .safeDrawingPadding(),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(C.Card)
                    .border(0.5.dp, C.Border)
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                IconBtn(R.drawable.ic_x, "Close", onClose)
                Column(Modifier.weight(1f)) {
                    Text(
                        name,
                        color = C.Text,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        path,
                        color = C.Muted,
                        fontFamily = Mono,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconBtn(
                    res = if (copied) R.drawable.ic_check else R.drawable.ic_copy,
                    label = if (copied) "Copied" else "Copy file",
                    tint = if (copied) C.Green else C.Text,
                    onClick = {
                        val cb = context.getSystemService(ClipboardManager::class.java)
                        cb?.setPrimaryClip(ClipData.newPlainText(name, text))
                        copied = true
                    },
                )
            }

            if (text.isEmpty()) {
                EmptyState(
                    title = "Empty file",
                    subtitle = "This file has no text content.",
                    icon = R.drawable.ic_file,
                )
            } else {
                val gutterWidth = remember(lines.size) {
                    val digits = lines.size.toString().length.coerceAtLeast(3)
                    (digits * 8 + 14).dp
                }
                val textMeasurer = rememberTextMeasurer()
                val density = LocalDensity.current
                val longestLine = remember(lines) {
                    lines.maxByOrNull { line ->
                        line.sumOf { ch -> if (ch == '\t') 4 else if (ch.code > 127) 2 else 1 }
                    }.orEmpty()
                }
                val longestTextDp = remember(longestLine, density) {
                    val px = textMeasurer.measure(
                        text = longestLine,
                        style = TextStyle(fontFamily = Mono, fontSize = 12.sp, lineHeight = 18.sp),
                        softWrap = false,
                    ).size.width
                    with(density) { px.toDp() }
                }
                val hScroll = rememberScrollState()
                BoxWithConstraints(
                    Modifier
                        .fillMaxSize()
                        .background(C.Code),
                ) {
                    val contentWidth = maxOf(maxWidth, gutterWidth + longestTextDp + 32.dp)
                    Box(
                        Modifier
                            .fillMaxSize()
                            .horizontalScroll(hScroll),
                    ) {
                        LazyColumn(
                            Modifier
                                .fillMaxHeight()
                                .width(contentWidth),
                            contentPadding = PaddingValues(vertical = 8.dp),
                        ) {
                            itemsIndexed(lines) { idx, lineText ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 8.dp, vertical = 1.dp),
                                    verticalAlignment = Alignment.Top,
                                ) {
                                    Text(
                                        (idx + 1).toString(),
                                        color = C.Faint,
                                        fontFamily = Mono,
                                        fontSize = 11.5.sp,
                                        lineHeight = 18.sp,
                                        textAlign = TextAlign.End,
                                        modifier = Modifier
                                            .padding(end = 10.dp)
                                            .width(gutterWidth),
                                    )
                                    Text(
                                        lineText,
                                        color = C.TextSoft,
                                        fontFamily = Mono,
                                        fontSize = 12.sp,
                                        lineHeight = 18.sp,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun isImageFileName(name: String): Boolean {
    val ext = name.substringAfterLast('.', "").lowercase()
    return ext == "png" || ext == "jpg" || ext == "jpeg" || ext == "webp" || ext == "gif"
}

private fun resolveMatchPath(match: FuzzySearchMatch): String {
    if (match.path.startsWith("/")) return match.path
    val base = match.root.trimEnd('/')
    return if (base.isEmpty()) "/${match.path}" else "$base/${match.path}"
}
