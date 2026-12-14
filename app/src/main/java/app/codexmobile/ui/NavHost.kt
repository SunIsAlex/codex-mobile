package app.codexmobile.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.codexmobile.R
import app.codexmobile.data.CodexRepository
import app.codexmobile.data.DirectChatRepository
import app.codexmobile.data.PairInput
import app.codexmobile.notify.CodexService

private sealed interface CodexRoute {
    data object Home : CodexRoute
    data class Session(val threadId: String) : CodexRoute
    data class Direct(val chatId: String) : CodexRoute
    data class Diff(val threadId: String) : CodexRoute
    data class Files(val rootPath: String) : CodexRoute
    data class Terminal(val cwd: String) : CodexRoute
    data object Usage : CodexRoute
    data object Settings : CodexRoute
}

@Composable
fun CodexNavHost(
    repo: CodexRepository,
    directRepo: DirectChatRepository,
    initialRoute: String?,
    onRouteConsumed: () -> Unit,
) {
    val context = LocalContext.current
    val state by repo.state.collectAsStateWithLifecycle()
    val backStack = remember { mutableStateListOf<CodexRoute>(CodexRoute.Home) }

    fun push(route: CodexRoute) {
        if (backStack.lastOrNull() != route) {
            backStack.add(route)
        }
    }

    fun pop() {
        if (backStack.size > 1) {
            backStack.removeAt(backStack.lastIndex)
        }
    }

    LaunchedEffect(initialRoute) {
        val raw = initialRoute ?: return@LaunchedEffect
        when {
            raw == "terminal" -> {
                push(CodexRoute.Terminal(state.selectedWorkspaceCwd))
            }
            raw.startsWith("session/") -> {
                val id = raw.removePrefix("session/").trim()
                if (id.isNotBlank()) {
                    backStack.clear()
                    backStack.add(CodexRoute.Home)
                    backStack.add(CodexRoute.Session(id))
                }
            }
            raw.startsWith("direct/") -> {
                val id = raw.removePrefix("direct/").trim()
                if (id.isNotBlank()) {
                    backStack.clear()
                    backStack.add(CodexRoute.Home)
                    backStack.add(CodexRoute.Direct(id))
                }
            }
            raw == "usage" -> push(CodexRoute.Usage)
            raw == "settings" -> push(CodexRoute.Settings)
        }
        onRouteConsumed()
    }

    BackHandler(enabled = backStack.size > 1) {
        pop()
    }

    val current = backStack.lastOrNull() ?: CodexRoute.Home

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = C.Bg,
    ) {
        when (current) {
            CodexRoute.Home -> HomeScreen(
                repo = repo,
                directRepo = directRepo,
                onOpenThread = { push(CodexRoute.Session(it)) },
                onOpenDirectChat = { push(CodexRoute.Direct(it)) },
                onOpenFiles = { push(CodexRoute.Files(it)) },
                onOpenTerminal = { push(CodexRoute.Terminal(it)) },
                onOpenUsage = { push(CodexRoute.Usage) },
                onOpenSettings = { push(CodexRoute.Settings) },
            )
            is CodexRoute.Session -> SessionScreen(
                repo = repo,
                threadId = current.threadId,
                onBack = { pop() },
                onOpenDiff = { push(CodexRoute.Diff(it)) },
                onOpenFiles = { push(CodexRoute.Files(it)) },
                onOpenTerminal = { push(CodexRoute.Terminal(it)) },
            )
            is CodexRoute.Direct -> DirectChatScreen(
                repo = repo,
                directRepo = directRepo,
                chatId = current.chatId,
                onBack = { pop() },
                onOpenSettings = { push(CodexRoute.Settings) },
            )
            is CodexRoute.Diff -> {
                val thread = state.threadDetails[current.threadId]
                val title = thread?.summary?.displayTitle ?: "Diff"
                val rawDiff = thread?.latestDiff.orEmpty()
                DiffScreen(
                    title = title,
                    rawDiff = rawDiff,
                    onBack = { pop() },
                )
            }
            is CodexRoute.Files -> FilesScreen(
                repo = repo,
                initialPath = current.rootPath,
                onBack = { pop() },
            )
            is CodexRoute.Terminal -> TerminalScreen(
                repo = repo,
                initialCwd = current.cwd,
                onBack = { pop() },
            )
            CodexRoute.Usage -> UsageScreen(
                repo = repo,
                onBack = { pop() },
            )
            CodexRoute.Settings -> SettingsScreen(
                repo = repo,
                directRepo = directRepo,
                onBack = { pop() },
            )
        }
    }

    val pendingPair = state.pendingPairConfirm
    if (pendingPair != null) {
        PairingConfirmDialog(
            input = pendingPair,
            onConfirm = {
                repo.confirmPair(pendingPair)
                CodexService.start(context)
            },
            onDismiss = { repo.dismissPairConfirm() },
        )
    }
}

@Composable
private fun PairingConfirmDialog(
    input: PairInput,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = C.Card,
        titleContentColor = C.Text,
        textContentColor = C.TextSoft,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CodexIcon(
                    res = if (input.isLoopback) R.drawable.ic_shield else R.drawable.ic_alert,
                    tint = if (input.isLoopback) C.Accent else C.Amber,
                    size = 20.dp,
                )
                Text(
                    text = "Confirm server pairing",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = C.Text,
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Pair Codex Mobile with the following app-server endpoint?",
                    fontSize = 13.5.sp,
                    color = C.TextSoft,
                )
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(C.Code)
                        .border(1.dp, C.Border, RoundedCornerShape(10.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = input.wsUrl,
                        fontFamily = Mono,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = C.Text,
                    )
                    Text(
                        text = if (!input.token.isNullOrBlank()) {
                            "Bearer token: included (hidden, stored encrypted)"
                        } else {
                            "Bearer token: not included"
                        },
                        fontSize = 12.sp,
                        color = if (!input.token.isNullOrBlank()) C.AccentText else C.Muted,
                    )
                }

                if (!input.isLoopback) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(C.AmberBg)
                            .border(1.dp, C.Amber.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        CodexIcon(R.drawable.ic_alert, tint = C.Amber, size = 16.dp)
                        Text(
                            text = "Non-loopback remote host (${input.host}). Only confirm if you trust this host and transport (prefer wss:// or a private tunnel).",
                            fontSize = 12.5.sp,
                            lineHeight = 17.sp,
                            color = C.Amber,
                        )
                    }
                }
            }
        },
        confirmButton = {
            PrimaryButton(
                text = "Confirm & connect",
                onClick = onConfirm,
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = C.Muted)
            }
        },
    )
}
