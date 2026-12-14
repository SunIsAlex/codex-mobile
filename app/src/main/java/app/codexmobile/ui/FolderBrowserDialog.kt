package app.codexmobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.codexmobile.R
import app.codexmobile.data.CodexRepository
import app.codexmobile.data.CodexSettings
import app.codexmobile.data.FsEntry

@Composable
fun FolderBrowserDialog(
    repo: CodexRepository,
    initialPath: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var currentPath by remember(initialPath) {
        mutableStateOf(normalizeDirPath(initialPath.ifBlank { CodexSettings.DEFAULT_WORKDIR }))
    }
    var entries by remember { mutableStateOf<List<FsEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var reloadTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(currentPath, reloadTick) {
        loading = true
        error = null
        repo.listDirectory(currentPath)
            .onSuccess { list ->
                entries = list.filter { it.isDirectory }
                loading = false
            }
            .onFailure { err ->
                error = err.message ?: "Failed to list directory"
                loading = false
            }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 24.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(C.Card)
                .border(1.dp, C.BorderStrong, RoundedCornerShape(20.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CodexIcon(R.drawable.ic_folder, tint = C.Accent, size = 20.dp)
                Text(
                    "Choose Folder",
                    color = C.Text,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                IconBtn(R.drawable.ic_x, "Close", onDismiss)
            }

            BreadcrumbBar(
                path = currentPath,
                onNavigate = { currentPath = normalizeDirPath(it) },
            )

            Box(
                Modifier
                    .fillMaxWidth()
                    .height(320.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(C.Surface)
                    .border(1.dp, C.Border, RoundedCornerShape(14.dp)),
            ) {
                when {
                    loading -> {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .size(28.dp)
                                .align(Alignment.Center),
                            color = C.Accent,
                            strokeWidth = 2.5.dp,
                        )
                    }
                    error != null -> {
                        EmptyState(
                            title = "Couldn't open folder",
                            subtitle = error,
                            icon = R.drawable.ic_alert,
                            actionLabel = "Retry",
                            onAction = { reloadTick++ },
                            modifier = Modifier.align(Alignment.Center),
                        )
                    }
                    else -> {
                        val parent = parentDirPath(currentPath)
                        if (parent == null && entries.isEmpty()) {
                            EmptyState(
                                title = "No subfolders",
                                subtitle = "This directory has no subdirectories.",
                                icon = R.drawable.ic_folder,
                                modifier = Modifier.align(Alignment.Center),
                            )
                        } else {
                            LazyColumn(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (parent != null) {
                                    item(key = "..") {
                                        DirectoryRow(
                                            name = "..",
                                            subtitle = "Parent folder",
                                            onClick = { currentPath = parent },
                                        )
                                    }
                                }
                                items(entries, key = { it.fullPath }) { entry ->
                                    DirectoryRow(
                                        name = entry.name,
                                        onClick = { currentPath = normalizeDirPath(entry.fullPath) },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SecondaryButton(
                    text = "Cancel",
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                )
                PrimaryButton(
                    text = "Use this folder",
                    onClick = { onSelect(currentPath) },
                    modifier = Modifier.weight(1.4f),
                )
            }
        }
    }
}

@Composable
private fun DirectoryRow(
    name: String,
    subtitle: String? = null,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(C.Card)
            .border(1.dp, C.Border, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CodexIcon(R.drawable.ic_folder, tint = C.AccentText, size = 18.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                name,
                color = C.Text,
                fontFamily = Mono,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, color = C.Muted, fontSize = 11.5.sp)
            }
        }
        CodexIcon(R.drawable.ic_chevron_right, tint = C.Faint, size = 16.dp)
    }
}

@Composable
internal fun BreadcrumbBar(
    path: String,
    onNavigate: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val crumbs = remember(path) { buildBreadcrumbs(path) }
    val scrollState = rememberScrollState()
    LaunchedEffect(path) {
        scrollState.animateScrollTo(scrollState.maxValue)
    }
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(C.Surface)
            .border(1.dp, C.Border, RoundedCornerShape(10.dp))
            .horizontalScroll(scrollState)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        crumbs.forEachIndexed { idx, (label, targetPath) ->
            val isLast = idx == crumbs.lastIndex
            if (idx > 0) {
                Text("/", color = C.Faint, fontFamily = Mono, fontSize = 12.sp)
            }
            Text(
                label,
                color = if (isLast) C.Text else C.AccentText,
                fontFamily = Mono,
                fontSize = 12.5.sp,
                fontWeight = if (isLast) FontWeight.SemiBold else FontWeight.Normal,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(enabled = !isLast) { onNavigate(targetPath) }
                    .padding(horizontal = 4.dp, vertical = 2.dp),
            )
        }
    }
}

internal fun normalizeDirPath(path: String): String {
    val trimmed = path.trim()
    if (trimmed.isEmpty() || trimmed == "/") return "/"
    return trimmed.trimEnd('/').ifEmpty { "/" }
}

internal fun parentDirPath(path: String): String? {
    val clean = normalizeDirPath(path)
    if (clean == "/") return null
    val idx = clean.lastIndexOf('/')
    return if (idx <= 0) "/" else clean.substring(0, idx)
}

private fun buildBreadcrumbs(path: String): List<Pair<String, String>> {
    val clean = normalizeDirPath(path)
    if (clean == "/") return listOf("/" to "/")
    val segments = clean.trimStart('/').split('/').filter { it.isNotEmpty() }
    val out = mutableListOf("/" to "/")
    val sb = StringBuilder()
    for (seg in segments) {
        sb.append('/').append(seg)
        out += seg to sb.toString()
    }
    return out
}
