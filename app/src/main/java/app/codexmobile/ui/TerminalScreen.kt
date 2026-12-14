package app.codexmobile.ui

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.graphics.Color as AndroidColor
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.codexmobile.R
import app.codexmobile.data.CodexRepository
import app.codexmobile.data.ConnectionStatus
import app.codexmobile.data.TerminalStreamChunk
import kotlinx.serialization.json.JsonPrimitive
import java.nio.charset.StandardCharsets

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun TerminalScreen(
    repo: CodexRepository,
    initialCwd: String,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val state by repo.state.collectAsStateWithLifecycle()
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    val resolvedCwd = remember(initialCwd, state.selectedWorkspaceCwd) {
        initialCwd.ifBlank { state.selectedWorkspaceCwd }
    }

    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var webViewReady by remember { mutableStateOf(false) }
    var termCols by remember { mutableIntStateOf(80) }
    var termRows by remember { mutableIntStateOf(24) }
    var fontSize by remember { mutableIntStateOf(repo.settings.terminalFont) }
    var ctrlSticky by remember { mutableStateOf(false) }
    var altSticky by remember { mutableStateOf(false) }
    var autoOpened by remember { mutableStateOf(false) }

    val activeTab = remember(state.terminals, state.activeTerminalId) {
        state.terminals.firstOrNull { it.processId == state.activeTerminalId }
            ?: state.terminals.lastOrNull()
    }
    val currentActivePid by rememberUpdatedState(activeTab?.processId)
    val currentDark by rememberUpdatedState(C.palette.dark)

    fun evalJs(js: String) {
        val wv = webViewRef ?: return
        if (Looper.myLooper() == Looper.getMainLooper()) {
            wv.evaluateJavascript(js, null)
        } else {
            mainHandler.post { wv.evaluateJavascript(js, null) }
        }
    }

    fun writeToXterm(text: String) {
        if (!webViewReady || text.isEmpty()) return
        val b64 = Base64.encodeToString(text.toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)
        evalJs("window.ccm && window.ccm.write('$b64')")
    }

    fun applyThemeToXterm(dark: Boolean) {
        if (!webViewReady) return
        val themeObj = if (dark) {
            "{background:'#080B0E',foreground:'#F3F6F9',cursor:'#34D399',selectionBackground:'#1F5C4A'}"
        } else {
            "{background:'#F8FAFC',foreground:'#0F172A',cursor:'#10A37F',selectionBackground:'#A7F3D0'}"
        }
        evalJs("window.ccm && window.ccm.theme($themeObj)")
    }

    fun pushModifiers(ctrl: Boolean, alt: Boolean) {
        ctrlSticky = ctrl
        altSticky = alt
        if (webViewReady) {
            evalJs("window.ccm && window.ccm.modifiers($ctrl,$alt)")
        }
    }

    fun sendExtraSequence(seq: String) {
        val pid = currentActivePid ?: return
        val payload = if (altSticky) "\u001b$seq" else seq
        if (ctrlSticky || altSticky) {
            pushModifiers(false, false)
        }
        repo.writeTerminalInput(pid, payload)
        evalJs("window.ccm && window.ccm.focus()")
    }

    // Auto-open first tab when connected and no tabs exist yet
    LaunchedEffect(state.connection, state.terminals.isEmpty()) {
        if (!autoOpened && state.terminals.isEmpty() && state.connection == ConnectionStatus.Ready) {
            autoOpened = true
            repo.openTerminalTab(resolvedCwd, termCols, termRows)
        }
    }

    // Sync theme and font size into xterm
    LaunchedEffect(webViewReady, C.palette.dark) {
        if (webViewReady) {
            applyThemeToXterm(C.palette.dark)
        }
    }
    LaunchedEffect(webViewReady, fontSize) {
        if (webViewReady) {
            evalJs("window.ccm && window.ccm.font($fontSize)")
        }
    }

    // Replay tab buffer whenever active tab changes or WebView becomes ready
    LaunchedEffect(activeTab?.processId, webViewReady) {
        val tab = activeTab ?: return@LaunchedEffect
        if (!webViewReady) return@LaunchedEffect
        evalJs("window.ccm && window.ccm.reset()")
        applyThemeToXterm(currentDark)
        evalJs("window.ccm && window.ccm.font($fontSize)")
        if (tab.outputChunks.isNotEmpty()) {
            val combined = tab.outputChunks.joinToString("")
            writeToXterm(combined)
        }
        if (!tab.running) {
            writeToXterm("\r\n[Process exited (${tab.exitCode ?: 0})]\r\n")
        }
        if (termCols > 0 && termRows > 0) {
            repo.resizeTerminal(tab.processId, termCols, termRows)
        }
        evalJs("window.ccm && window.ccm.focus()")
    }

    // Stream live output chunks into xterm
    LaunchedEffect(webViewReady) {
        if (!webViewReady) return@LaunchedEffect
        repo.terminalOutput.collect { chunk ->
            when (chunk) {
                is TerminalStreamChunk.Output -> {
                    if (chunk.processId == currentActivePid) {
                        writeToXterm(chunk.text)
                    }
                }
                is TerminalStreamChunk.Exited -> {
                    if (chunk.processId == currentActivePid) {
                        writeToXterm("\r\n[Process exited (${chunk.exitCode ?: 0})]\r\n")
                    }
                }
            }
        }
    }

    val bridge = remember {
        object {
            @JavascriptInterface
            fun input(b64: String) {
                val pid = currentActivePid ?: return
                val bytes = runCatching { Base64.decode(b64, Base64.DEFAULT) }.getOrNull() ?: return
                val text = String(bytes, StandardCharsets.UTF_8)
                if (text.isNotEmpty()) {
                    repo.writeTerminalInput(pid, text)
                }
            }

            @JavascriptInterface
            fun resize(cols: Int, rows: Int) {
                if (cols <= 0 || rows <= 0) return
                mainHandler.post {
                    termCols = cols
                    termRows = rows
                    currentActivePid?.let { pid -> repo.resizeTerminal(pid, cols, rows) }
                }
            }

            @JavascriptInterface
            fun ready(cols: Int, rows: Int) {
                mainHandler.post {
                    if (cols > 0) termCols = cols
                    if (rows > 0) termRows = rows
                    webViewReady = true
                }
            }

            @JavascriptInterface
            fun modifiersUsed() {
                mainHandler.post {
                    ctrlSticky = false
                    altSticky = false
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.let { wv ->
                wv.removeJavascriptInterface("Android")
                wv.destroy()
            }
            webViewRef = null
            webViewReady = false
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
        // Top multi-tab bar
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            IconBtn(R.drawable.ic_back, "Back", onClick = onBack)

            Row(
                Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (tab in state.terminals) {
                    val selected = tab.processId == activeTab?.processId
                    Row(
                        Modifier
                            .height(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) C.AccentBg else C.Surface)
                            .border(
                                1.dp,
                                if (selected) C.PermBorder else C.Border,
                                RoundedCornerShape(10.dp),
                            )
                            .clickable { repo.selectTerminalTab(tab.processId) }
                            .padding(start = 10.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        StatusDot(
                            color = if (tab.running) C.Green else C.Red,
                            size = 6.dp,
                        )
                        Text(
                            text = tab.title,
                            color = if (selected) C.AccentText else C.TextSoft,
                            fontSize = 12.5.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Box(
                            Modifier
                                .size(24.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { repo.closeTerminalTab(tab.processId) },
                            contentAlignment = Alignment.Center,
                        ) {
                            CodexIcon(R.drawable.ic_x, tint = C.Muted, size = 12.dp, contentDescription = "Close tab")
                        }
                    }
                }
            }

            Box(
                Modifier
                    .padding(end = 6.dp)
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(C.Surface2)
                    .clickable(enabled = state.connection == ConnectionStatus.Ready) {
                        repo.openTerminalTab(resolvedCwd, termCols, termRows)
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "+",
                    color = if (state.connection == ConnectionStatus.Ready) C.AccentText else C.Faint,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        HorizontalDivider(color = C.Divider)

        // Terminal WebView area (or empty state when no tabs)
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(if (C.palette.dark) C.Code else C.Bg),
        ) {
            if (state.terminals.isEmpty()) {
                EmptyState(
                    title = if (state.connection == ConnectionStatus.Ready) "No open shells" else "Server disconnected",
                    subtitle = if (state.connection == ConnectionStatus.Ready) {
                        "Open an interactive Termux PTY shell in $resolvedCwd."
                    } else {
                        "Connect to Codex app-server to launch an interactive terminal."
                    },
                    icon = R.drawable.ic_terminal,
                    actionLabel = if (state.connection == ConnectionStatus.Ready) "New shell" else null,
                    onAction = if (state.connection == ConnectionStatus.Ready) {
                        { repo.openTerminalTab(resolvedCwd, termCols, termRows) }
                    } else null,
                    modifier = Modifier.align(Alignment.Center),
                )
            } else {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        webViewReady = false
                        WebView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                            setBackgroundColor(if (C.palette.dark) AndroidColor.parseColor("#080B0E") else AndroidColor.parseColor("#F8FAFC"))
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.cacheMode = WebSettings.LOAD_NO_CACHE
                            settings.allowFileAccess = true
                            settings.setSupportZoom(false)
                            isFocusable = true
                            isFocusableInTouchMode = true
                            addJavascriptInterface(bridge, "Android")
                            webViewRef = this
                            loadUrl("file:///android_asset/terminal/index.html")
                        }
                    },
                    update = { wv ->
                        wv.setBackgroundColor(
                            if (C.palette.dark) AndroidColor.parseColor("#080B0E")
                            else AndroidColor.parseColor("#F8FAFC"),
                        )
                    },
                    onRelease = { wv ->
                        wv.removeJavascriptInterface("Android")
                        wv.destroy()
                        if (webViewRef === wv) {
                            webViewRef = null
                            webViewReady = false
                        }
                    },
                )
            }
        }

        // 2-row Termux extra-keys bar
        Column(
            Modifier
                .fillMaxWidth()
                .background(C.Surface)
                .border(1.dp, C.Border)
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            // Row 1: ESC, TAB, CTRL, ALT, ^C, ^D, Paste, Font -, Font +
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ExtraKeyButton("ESC", Modifier.weight(1f)) { sendExtraSequence("\u001b") }
                ExtraKeyButton("TAB", Modifier.weight(1f)) { sendExtraSequence("\t") }
                ExtraKeyButton("CTRL", Modifier.weight(1.1f), active = ctrlSticky) {
                    pushModifiers(!ctrlSticky, altSticky)
                }
                ExtraKeyButton("ALT", Modifier.weight(1f), active = altSticky) {
                    pushModifiers(ctrlSticky, !altSticky)
                }
                ExtraKeyButton("^C", Modifier.weight(0.9f)) { sendExtraSequence("\u0003") }
                ExtraKeyButton("^D", Modifier.weight(0.9f)) { sendExtraSequence("\u0004") }
                ExtraKeyButton("Paste", Modifier.weight(1.2f)) {
                    val cb = context.getSystemService(ClipboardManager::class.java)
                    val clip = cb?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                    if (clip.isNotEmpty()) {
                        val jsonLiteral = JsonPrimitive(clip).toString()
                        evalJs("window.ccm && window.ccm.paste($jsonLiteral)")
                        evalJs("window.ccm && window.ccm.focus()")
                    }
                }
                ExtraKeyButton("A-", Modifier.weight(0.85f)) {
                    val next = (fontSize - 1).coerceIn(9, 22)
                    fontSize = next
                    repo.settings.terminalFont = next
                }
                ExtraKeyButton("A+", Modifier.weight(0.85f)) {
                    val next = (fontSize + 1).coerceIn(9, 22)
                    fontSize = next
                    repo.settings.terminalFont = next
                }
            }

            // Row 2: Arrows + HOME, END, PGUP, PGDN
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ExtraKeyButton("←", Modifier.weight(1f)) { sendExtraSequence("\u001b[D") }
                ExtraKeyButton("↑", Modifier.weight(1f)) { sendExtraSequence("\u001b[A") }
                ExtraKeyButton("↓", Modifier.weight(1f)) { sendExtraSequence("\u001b[B") }
                ExtraKeyButton("→", Modifier.weight(1f)) { sendExtraSequence("\u001b[C") }
                ExtraKeyButton("HOME", Modifier.weight(1.15f)) { sendExtraSequence("\u001b[H") }
                ExtraKeyButton("END", Modifier.weight(1.05f)) { sendExtraSequence("\u001b[F") }
                ExtraKeyButton("PGUP", Modifier.weight(1.15f)) { sendExtraSequence("\u001b[5~") }
                ExtraKeyButton("PGDN", Modifier.weight(1.15f)) { sendExtraSequence("\u001b[6~") }
            }
        }
    }
}

@Composable
private fun ExtraKeyButton(
    label: String,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .height(34.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (active) C.Accent else C.Surface2)
            .border(
                1.dp,
                if (active) C.Accent else C.Border,
                RoundedCornerShape(8.dp),
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (active) C.OnAccent else C.Text,
            fontFamily = Mono,
            fontSize = 11.5.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}
