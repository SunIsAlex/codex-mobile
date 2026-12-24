package app.codexmobile.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.codexmobile.R
import app.codexmobile.data.CodexRepository
import app.codexmobile.data.CodexSettings
import app.codexmobile.data.ConnectionStatus
import app.codexmobile.data.DirectChatRepository
import app.codexmobile.data.DirectProvider
import app.codexmobile.data.ModelInfo
import app.codexmobile.data.ServerLauncher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.net.URI
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    repo: CodexRepository,
    directRepo: DirectChatRepository,
    onBack: () -> Unit,
) {
    val state by repo.state.collectAsStateWithLifecycle()
    val directState by directRepo.state.collectAsStateWithLifecycle()
    val settings = repo.settings
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var directProvider by remember { mutableStateOf(settings.directProvider) }
    var directApiKey by remember { mutableStateOf(settings.apiKeyFor(directProvider)) }
    var showDirectKey by remember { mutableStateOf(false) }
    var directBaseUrl by remember { mutableStateOf(settings.baseUrlFor(directProvider)) }
    var directDefaultModel by remember { mutableStateOf(settings.defaultModelFor(directProvider)) }
    var directReasoningEffort by remember { mutableStateOf(settings.directReasoningEffort.ifBlank { "low" }) }
    var directReasoningSummary by remember { mutableStateOf(settings.directReasoningSummary) }
    var directSystemPrompt by remember { mutableStateOf(settings.directSystemPrompt) }
    var directSavedFeedback by remember { mutableStateOf(false) }
    var directTestFeedback by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var showDirectModelPicker by remember { mutableStateOf(false) }
    var showClearDirectChatsDialog by remember { mutableStateOf(false) }
    var pendingHostChange by remember { mutableStateOf<Triple<String, String, Boolean>?>(null) }

    fun switchDirectProvider(next: DirectProvider) {
        if (next == directProvider) return
        directProvider = next
        directRepo.setProvider(next)
        directApiKey = settings.apiKeyFor(next)
        directBaseUrl = settings.baseUrlFor(next)
        directDefaultModel = settings.defaultModelFor(next)
        directTestFeedback = null
        directSavedFeedback = false
        showDirectKey = false
    }

    LaunchedEffect(directSavedFeedback) {
        if (directSavedFeedback) {
            delay(1800)
            directSavedFeedback = false
        }
    }

    fun cleanDirectBaseUrl(): String =
        directBaseUrl.trim().trimEnd('/').ifBlank { directProvider.defaultBaseUrl }

    fun extractHost(url: String): String =
        runCatching { URI(url).host?.lowercase().orEmpty() }.getOrDefault("")

    fun runFetchModels(baseUrl: String, apiKey: String) {
        directTestFeedback = null
        scope.launch {
            directRepo.fetchModels(baseUrl, apiKey, directProvider)
                .onSuccess { loaded ->
                    directTestFeedback = true to "Loaded ${loaded.size} ${directProvider.label} models"
                }
                .onFailure { err ->
                    directTestFeedback = false to (err.message ?: "Failed to fetch models")
                }
        }
    }

    fun applyDirectCredentials(clearKey: Boolean, fetchAfter: Boolean) {
        val cleanUrl = cleanDirectBaseUrl()
        directBaseUrl = cleanUrl
        settings.setBaseUrlFor(directProvider, cleanUrl)
        if (clearKey) {
            directApiKey = ""
            settings.setApiKeyFor(directProvider, "")
            directTestFeedback = null
        } else {
            val cleanKey = directApiKey.trim()
            directApiKey = cleanKey
            settings.setApiKeyFor(directProvider, cleanKey)
        }
        directSavedFeedback = true
        if (fetchAfter && settings.apiKeyFor(directProvider).isNotBlank()) {
            runFetchModels(cleanUrl, settings.apiKeyFor(directProvider))
        }
    }

    fun saveOrConfirmHostChange(fetchAfter: Boolean) {
        val cleanUrl = cleanDirectBaseUrl()
        val oldHost = settings.directHost(directProvider)
        val newHost = extractHost(cleanUrl)
        val hasSavedKey = settings.apiKeyFor(directProvider).isNotBlank()
        if (oldHost.isNotBlank() && newHost.isNotBlank() && newHost != oldHost && hasSavedKey) {
            pendingHostChange = Triple(cleanUrl, newHost, fetchAfter)
        } else {
            applyDirectCredentials(clearKey = false, fetchAfter = fetchAfter)
        }
    }

    var pairInput by remember { mutableStateOf("") }
    var pairError by remember { mutableStateOf<String?>(null) }

    var host by remember { mutableStateOf(settings.host) }
    var portStr by remember { mutableStateOf(settings.port.toString()) }
    var authToken by remember { mutableStateOf(settings.authToken) }
    var showToken by remember { mutableStateOf(false) }
    var fieldError by remember { mutableStateOf<String?>(null) }

    var termuxInstalled by remember { mutableStateOf(ServerLauncher.termuxInstalled(context)) }
    var hasTermuxPerm by remember { mutableStateOf(ServerLauncher.permitted(context)) }

    var defaultModel by remember { mutableStateOf(settings.defaultModel) }
    var reasoningEffort by remember { mutableStateOf(settings.defaultReasoningEffort) }
    var approvalPolicy by remember { mutableStateOf(settings.defaultApprovalPolicy) }
    var sandbox by remember { mutableStateOf(settings.defaultSandbox) }
    var showModelPicker by remember { mutableStateOf(false) }

    var theme by remember { mutableStateOf(settings.theme) }
    var notify by remember { mutableStateOf(settings.notify) }
    var reviveServer by remember { mutableStateOf(settings.reviveServer) }
    var keepAwake by remember { mutableStateOf(settings.keepAwake) }
    var terminalFont by remember { mutableIntStateOf(settings.terminalFont) }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        hasTermuxPerm = ServerLauncher.permitted(context)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                termuxInstalled = ServerLauncher.termuxInstalled(context)
                hasTermuxPerm = ServerLauncher.permitted(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val currentPort = portStr.trim().toIntOrNull()?.takeIf { it in 1..65535 } ?: settings.port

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
                Text(
                    "Settings",
                    color = C.Text,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
            }
        },
    ) { innerPadding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            ConnectionStatusBanner(
                status = state.connection,
                host = settings.host,
                port = settings.port,
                serverUserAgent = state.serverUserAgent,
                statusDetail = state.statusDetail,
                lastError = state.lastError,
                isConfigured = settings.isConfigured(),
                onConnect = { repo.connectAsync(forceReconnect = true) },
                onDisconnect = { repo.disconnect() },
            )

            Section("Direct Chat (Low-Token API)") {
                Segmented(
                    options = listOf(
                        DirectProvider.OPENAI to "OpenAI API",
                        DirectProvider.OPENROUTER to "OpenRouter API",
                    ),
                    selected = directProvider,
                    onSelect = { switchDirectProvider(it) },
                )

                Text(
                    text = if (directProvider == DirectProvider.OPENROUTER) {
                        "Uses OpenRouter Chat Completions SSE (supports Claude, Gemini, DeepSeek, GPT, Grok, etc.)."
                    } else {
                        "Uses OpenAI Responses SSE API directly with minimal token overhead."
                    },
                    color = C.Muted,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                )

                Field(
                    label = "${directProvider.label} API key",
                    value = directApiKey,
                    onValueChange = {
                        directApiKey = it
                        directTestFeedback = null
                    },
                    placeholder = if (directProvider == DirectProvider.OPENROUTER) "sk-or-v1-..." else "sk-...",
                    secret = !showDirectKey,
                )

                Field(
                    label = "Base URL",
                    value = directBaseUrl,
                    onValueChange = {
                        directBaseUrl = it
                        directTestFeedback = null
                    },
                    placeholder = directProvider.defaultBaseUrl,
                    keyboard = KeyboardType.Uri,
                )

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Chip(
                        text = if (showDirectKey) "Hide key" else "Show key",
                        onClick = { showDirectKey = !showDirectKey },
                        on = showDirectKey,
                    )
                    if (directSavedFeedback) {
                        Text(
                            text = "Saved encrypted",
                            color = C.Green,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SecondaryButton(
                        text = "Save",
                        onClick = { saveOrConfirmHostChange(fetchAfter = false) },
                        modifier = Modifier.weight(1f),
                    )
                    PrimaryButton(
                        text = if (directState.fetchingModels) "Testing…" else "Test & Fetch Models",
                        enabled = !directState.fetchingModels && directApiKey.isNotBlank(),
                        onClick = { saveOrConfirmHostChange(fetchAfter = true) },
                        modifier = Modifier.weight(1.4f),
                    )
                }

                if (directState.fetchingModels) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(Modifier.size(14.dp), color = C.Accent, strokeWidth = 2.dp)
                        Text("Contacting ${cleanDirectBaseUrl()}/models…", color = C.Muted, fontSize = 12.sp)
                    }
                } else if (directTestFeedback != null) {
                    val (ok, msg) = directTestFeedback!!
                    Text(
                        text = msg,
                        color = if (ok) C.Green else C.Red,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                    )
                }

                HorizontalDivider(color = C.Divider)

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Default Direct model", color = C.Muted, fontSize = 12.5.sp)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(C.Surface)
                            .border(1.dp, C.BorderStrong, RoundedCornerShape(12.dp))
                            .clickable { showDirectModelPicker = true }
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = directDefaultModel.ifBlank { CodexSettings.DEFAULT_DIRECT_MODEL },
                            color = C.Text,
                            fontFamily = Mono,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        CodexIcon(R.drawable.ic_chevron_down, tint = C.Muted, size = 18.dp)
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Default reasoning effort", color = C.Muted, fontSize = 12.5.sp)
                    Segmented(
                        options = listOf(
                            "low" to "Low",
                            "medium" to "Medium",
                            "high" to "High",
                            "xhigh" to "XHigh",
                            "max" to "Max",
                        ),
                        selected = directReasoningEffort,
                        onSelect = {
                            directReasoningEffort = it
                            settings.directReasoningEffort = it
                        },
                    )
                }

                SwitchRow(
                    title = "Show reasoning summaries",
                    subtitle = "Request reasoning summary stream for reasoning models",
                    checked = directReasoningSummary,
                    onCheckedChange = {
                        directReasoningSummary = it
                        settings.directReasoningSummary = it
                    },
                )

                Field(
                    label = "System prompt (optional)",
                    value = directSystemPrompt,
                    onValueChange = {
                        directSystemPrompt = it
                        settings.directSystemPrompt = it
                    },
                    placeholder = "Empty = zero extra token overhead",
                    singleLine = false,
                )

                SecondaryButton(
                    text = if (directState.conversations.isEmpty()) {
                        "Clear local Direct Chat history"
                    } else {
                        "Clear local Direct Chat history (${directState.conversations.size})"
                    },
                    enabled = directState.conversations.isNotEmpty(),
                    onClick = { showClearDirectChatsDialog = true },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Section("Pairing & Server Address") {
                Field(
                    label = "Pairing link or address",
                    value = pairInput,
                    onValueChange = {
                        pairInput = it
                        pairError = null
                    },
                    placeholder = "codexmobile://pair?... or ws://host:port",
                )
                if (pairError != null) {
                    Text(pairError!!, color = C.Red, fontSize = 12.sp)
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SecondaryButton(
                        text = "Fill from link",
                        enabled = pairInput.isNotBlank(),
                        onClick = {
                            val parsed = CodexSettings.parsePairingInput(pairInput)
                            if (parsed == null) {
                                pairError = "Invalid pairing URI or host:port"
                            } else {
                                host = parsed.host
                                portStr = parsed.port.toString()
                                if (parsed.token != null) authToken = parsed.token
                                settings.scheme = parsed.scheme
                                pairError = null
                                fieldError = null
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                    PrimaryButton(
                        text = "Pair & Connect",
                        enabled = pairInput.isNotBlank(),
                        onClick = {
                            val parsed = CodexSettings.parsePairingInput(pairInput)
                            if (parsed == null) {
                                pairError = "Invalid pairing URI or host:port"
                            } else {
                                host = parsed.host
                                portStr = parsed.port.toString()
                                if (parsed.token != null) authToken = parsed.token
                                settings.applyPair(parsed)
                                pairInput = ""
                                pairError = null
                                fieldError = null
                                repo.connectAsync(forceReconnect = true)
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                }

                HorizontalDivider(color = C.Divider)

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(Modifier.weight(1.7f)) {
                        Field(
                            label = "Host",
                            value = host,
                            onValueChange = {
                                host = it
                                fieldError = null
                            },
                            placeholder = "127.0.0.1",
                        )
                    }
                    Box(Modifier.weight(1f)) {
                        Field(
                            label = "Port",
                            value = portStr,
                            onValueChange = {
                                portStr = it.filter { ch -> ch.isDigit() }.take(5)
                                fieldError = null
                            },
                            placeholder = CodexSettings.DEFAULT_PORT.toString(),
                            keyboard = KeyboardType.Number,
                        )
                    }
                }

                Field(
                    label = "Auth token",
                    value = authToken,
                    onValueChange = { authToken = it },
                    placeholder = "Bearer token (optional for local)",
                    secret = !showToken,
                )

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Chip(
                        text = if (showToken) "Hide token" else "Show token",
                        onClick = { showToken = !showToken },
                        on = showToken,
                    )
                    if (fieldError != null) {
                        Text(fieldError!!, color = C.Red, fontSize = 12.sp)
                    }
                }

                PrimaryButton(
                    text = "Save & Connect",
                    onClick = {
                        val cleanHost = host.trim()
                        val cleanPort = portStr.trim().toIntOrNull()
                        when {
                            cleanHost.isEmpty() -> fieldError = "Host is required"
                            cleanPort == null || cleanPort !in 1..65535 -> fieldError = "Port must be 1–65535"
                            else -> {
                                settings.host = cleanHost
                                settings.port = cleanPort
                                settings.authToken = authToken.trim()
                                settings.paired = true
                                if (!CodexSettings.isLoopbackHost(cleanHost)) {
                                    settings.allowRemoteHost = true
                                }
                                fieldError = null
                                repo.connectAsync(forceReconnect = true)
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Section("Local Termux Server") {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(C.Surface)
                        .border(1.dp, C.Border, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val permColor = when {
                        !termuxInstalled -> C.Red
                        hasTermuxPerm -> C.Green
                        else -> C.Amber
                    }
                    StatusDot(permColor, size = 8.dp)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            when {
                                !termuxInstalled -> "Termux not installed"
                                hasTermuxPerm -> "Termux RUN_COMMAND granted"
                                else -> "Termux RUN_COMMAND permission needed"
                            },
                            color = C.Text,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            if (termuxInstalled) {
                                "Script: ${ServerLauncher.SERVER_SCRIPT}"
                            } else {
                                "Install Termux or run codex-server.sh on your host."
                            },
                            color = C.Muted,
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (termuxInstalled && !hasTermuxPerm) {
                        Chip(
                            text = "Grant",
                            onClick = { permLauncher.launch(ServerLauncher.PERMISSION) },
                            icon = R.drawable.ic_shield,
                            on = true,
                        )
                    }
                }

                PrimaryButton(
                    text = "Start local Codex server & pair",
                    onClick = {
                        settings.port = currentPort
                        repo.startLocalServerAndPair(replace = false)
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                SecondaryButton(
                    text = "Restart (--replace)",
                    onClick = {
                        settings.port = currentPort
                        repo.startLocalServerAndPair(replace = true)
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                Text("Manual Termux command", color = C.Muted, fontSize = 12.sp)
                CodeBlock(
                    text = ServerLauncher.manualCommand(currentPort),
                    language = "bash",
                )
            }

            Section("Defaults") {
                val activeModel = state.models.firstOrNull { it.model == defaultModel || it.id == defaultModel }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Default model", color = C.Muted, fontSize = 12.5.sp)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(C.Surface)
                            .border(1.dp, C.BorderStrong, RoundedCornerShape(12.dp))
                            .clickable { showModelPicker = true }
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                activeModel?.displayName ?: defaultModel.ifBlank { "Server default" },
                                color = C.Text,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (activeModel != null && activeModel.displayName != activeModel.model) {
                                Text(
                                    activeModel.model,
                                    color = C.Muted,
                                    fontFamily = Mono,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            } else if (state.models.isEmpty()) {
                                Text(
                                    "Connect to fetch available models",
                                    color = C.Faint,
                                    fontSize = 11.5.sp,
                                )
                            }
                        }
                        CodexIcon(R.drawable.ic_chevron_down, tint = C.Muted, size = 18.dp)
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Reasoning effort", color = C.Muted, fontSize = 12.5.sp)
                    Segmented(
                        options = listOf(
                            "low" to "Low",
                            "medium" to "Medium",
                            "high" to "High",
                            "xhigh" to "XHigh",
                            "max" to "Max",
                        ),
                        selected = reasoningEffort,
                        onSelect = {
                            reasoningEffort = it
                            settings.defaultReasoningEffort = it
                        },
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Approval policy", color = C.Muted, fontSize = 12.5.sp)
                    Segmented(
                        options = listOf(
                            "on-request" to "On request",
                            "untrusted" to "Untrusted",
                            "on-failure" to "On failure",
                            "never" to "Never",
                        ),
                        selected = approvalPolicy,
                        onSelect = {
                            approvalPolicy = it
                            settings.defaultApprovalPolicy = it
                        },
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Sandbox for new threads", color = C.Muted, fontSize = 12.5.sp)
                    Segmented(
                        options = listOf(
                            "read-only" to "Read only",
                            "workspace-write" to "Workspace",
                            "danger-full-access" to "Full access",
                        ),
                        selected = sandbox,
                        onSelect = {
                            sandbox = it
                            settings.defaultSandbox = it
                        },
                    )
                }
            }

            Section("Appearance & Behavior") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Theme", color = C.Muted, fontSize = 12.5.sp)
                    Segmented(
                        options = themeLabels,
                        selected = theme,
                        onSelect = { v ->
                            theme = v
                            settings.theme = v
                            applyTheme(v, configuration)
                        },
                    )
                }

                SwitchRow(
                    title = "Notifications",
                    subtitle = "Alert when approvals are needed or turns finish",
                    checked = notify,
                    onCheckedChange = {
                        notify = it
                        settings.notify = it
                    },
                )

                SwitchRow(
                    title = "Auto-revive local server",
                    subtitle = "Automatically launch Termux server on loopback disconnect",
                    checked = reviveServer,
                    onCheckedChange = {
                        reviveServer = it
                        settings.reviveServer = it
                    },
                )

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Keep screen awake", color = C.Muted, fontSize = 12.5.sp)
                    Segmented(
                        options = listOf(
                            "off" to "Off",
                            "charging" to "Charging",
                            "always" to "Always",
                        ),
                        selected = keepAwake,
                        onSelect = {
                            keepAwake = it
                            settings.keepAwake = it
                        },
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Terminal font size", color = C.Muted, fontSize = 12.5.sp)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Chip(
                                text = "−",
                                onClick = {
                                    val next = (terminalFont - 1).coerceIn(9, 22)
                                    terminalFont = next
                                    settings.terminalFont = next
                                },
                            )
                            Text(
                                "${terminalFont} sp",
                                color = C.Text,
                                fontFamily = Mono,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Chip(
                                text = "+",
                                onClick = {
                                    val next = (terminalFont + 1).coerceIn(9, 22)
                                    terminalFont = next
                                    settings.terminalFont = next
                                },
                            )
                        }
                    }
                    Slider(
                        value = terminalFont.toFloat(),
                        onValueChange = { v ->
                            val clamped = v.roundToInt().coerceIn(9, 22)
                            terminalFont = clamped
                            settings.terminalFont = clamped
                        },
                        valueRange = 9f..22f,
                        steps = 12,
                        colors = SliderDefaults.colors(
                            thumbColor = C.Accent,
                            activeTrackColor = C.Accent,
                            inactiveTrackColor = C.Surface2,
                        ),
                    )
                }
            }
        }
    }

    if (showModelPicker) {
        ModelPickerDialog(
            models = state.models,
            selectedModel = defaultModel,
            onSelect = { model ->
                defaultModel = model.model
                settings.defaultModel = model.model
                showModelPicker = false
            },
            onDismiss = { showModelPicker = false },
        )
    }

    if (showDirectModelPicker) {
        DirectModelPickerDialog(
            models = directState.models,
            selectedModel = directDefaultModel,
            onSelect = { chosen ->
                val clean = chosen.trim()
                if (clean.isNotEmpty()) {
                    directDefaultModel = clean
                    settings.directDefaultModel = clean
                }
                showDirectModelPicker = false
            },
            onDismiss = { showDirectModelPicker = false },
        )
    }

    pendingHostChange?.let { (_, newHost, fetchAfter) ->
        val oldHost = settings.directHost()
        AlertDialog(
            onDismissRequest = { pendingHostChange = null },
            containerColor = C.Card,
            title = { Text("Base URL host changed", color = C.Text, fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    "You changed the Direct Chat host from $oldHost to $newHost. Keep the saved API key for this new host, or clear it?",
                    color = C.TextSoft,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingHostChange = null
                        applyDirectCredentials(clearKey = false, fetchAfter = fetchAfter)
                    },
                ) {
                    Text("Keep key", color = C.AccentText, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { pendingHostChange = null }) {
                        Text("Cancel", color = C.Muted)
                    }
                    TextButton(
                        onClick = {
                            pendingHostChange = null
                            applyDirectCredentials(clearKey = true, fetchAfter = false)
                        },
                    ) {
                        Text("Clear key", color = C.Red, fontWeight = FontWeight.SemiBold)
                    }
                }
            },
        )
    }

    if (showClearDirectChatsDialog) {
        AlertDialog(
            onDismissRequest = { showClearDirectChatsDialog = false },
            containerColor = C.Card,
            title = { Text("Clear Direct Chat history?", color = C.Text, fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    "Permanently delete all local Direct Chat conversations and cached image attachments?",
                    color = C.TextSoft,
                    fontSize = 14.sp,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearDirectChatsDialog = false
                        directRepo.clearAllChats()
                    },
                ) {
                    Text("Clear all", color = C.Red, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDirectChatsDialog = false }) {
                    Text("Cancel", color = C.Muted)
                }
            },
        )
    }
}

@Composable
private fun ConnectionStatusBanner(
    status: ConnectionStatus,
    host: String,
    port: Int,
    serverUserAgent: String,
    statusDetail: String,
    lastError: String?,
    isConfigured: Boolean,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val (label, dotColor, bgColor) = when (status) {
        ConnectionStatus.Ready -> Triple("Connected", C.Green, C.GreenBg)
        ConnectionStatus.Connecting -> Triple("Connecting…", C.Amber, C.AmberBg)
        ConnectionStatus.Initializing -> Triple("Initializing…", C.Amber, C.AmberBg)
        ConnectionStatus.Reconnecting -> Triple("Reconnecting…", C.Amber, C.AmberBg)
        ConnectionStatus.Disconnected -> Triple("Disconnected", C.Faint, C.Surface)
    }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(C.Card)
            .border(1.dp, C.Border, RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(bgColor)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                StatusDot(dotColor, size = 8.dp)
                Text(label, color = C.Text, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
            }
            Text(
                "$host:$port",
                color = C.TextSoft,
                fontFamily = Mono,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (status == ConnectionStatus.Disconnected) {
                Chip(
                    text = "Connect",
                    onClick = onConnect,
                    on = isConfigured,
                )
            } else {
                Chip(
                    text = "Disconnect",
                    onClick = onDisconnect,
                    warn = true,
                )
            }
        }

        if (serverUserAgent.isNotBlank()) {
            Text(
                "Server: $serverUserAgent",
                color = C.Muted,
                fontFamily = Mono,
                fontSize = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        } else if (statusDetail.isNotBlank() && status != ConnectionStatus.Ready) {
            Text(
                statusDetail,
                color = C.Muted,
                fontSize = 12.5.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (!lastError.isNullOrBlank()) {
            Text(
                lastError,
                color = C.Red,
                fontSize = 12.sp,
                lineHeight = 16.sp,
            )
        }
    }
}

@Composable
private fun ModelPickerDialog(
    models: List<ModelInfo>,
    selectedModel: String,
    onSelect: (ModelInfo) -> Unit,
    onDismiss: () -> Unit,
) {
    val visibleModels = remember(models) {
        val nonHidden = models.filterNot { it.hidden }
        nonHidden.ifEmpty { models }
    }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(C.Card)
                .border(1.dp, C.BorderStrong, RoundedCornerShape(20.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Default Model",
                    color = C.Text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                IconBtn(R.drawable.ic_x, "Close", onDismiss)
            }

            if (visibleModels.isEmpty()) {
                EmptyState(
                    title = "No models loaded",
                    subtitle = "Connect to the Codex server to retrieve available models.",
                    icon = R.drawable.ic_alert,
                )
            } else {
                LazyColumn(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(visibleModels, key = { it.id }) { m ->
                        val selected = m.model == selectedModel || m.id == selectedModel
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) C.AccentBg else C.Surface)
                                .border(
                                    1.dp,
                                    if (selected) C.Accent else C.Border,
                                    RoundedCornerShape(12.dp),
                                )
                                .clickable { onSelect(m) }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        m.displayName,
                                        color = C.Text,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (m.isDefault) {
                                        Text(
                                            "default",
                                            color = C.AccentText,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                        )
                                    }
                                }
                                Text(
                                    m.model,
                                    color = C.Muted,
                                    fontFamily = Mono,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (m.description.isNotBlank()) {
                                    Text(
                                        m.description,
                                        color = C.Faint,
                                        fontSize = 11.5.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            if (selected) {
                                CodexIcon(R.drawable.ic_check, tint = C.Accent, size = 18.dp)
                            } else {
                                Spacer(Modifier.width(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DirectModelPickerDialog(
    models: List<String>,
    selectedModel: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var customModel by remember(selectedModel) { mutableStateOf(selectedModel) }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(C.Card)
                .border(1.dp, C.BorderStrong, RoundedCornerShape(20.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Default Direct Model",
                    color = C.Text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                IconBtn(R.drawable.ic_x, "Close", onDismiss)
            }

            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.weight(1f)) {
                    Field(
                        label = "Custom model ID",
                        value = customModel,
                        onValueChange = { customModel = it },
                        placeholder = CodexSettings.DEFAULT_DIRECT_MODEL,
                    )
                }
                Chip(
                    text = "Use",
                    onClick = { if (customModel.isNotBlank()) onSelect(customModel.trim()) },
                    on = customModel.isNotBlank(),
                )
            }

            LazyColumn(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(models, key = { it }) { m ->
                    val selected = m == selectedModel
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (selected) C.AccentBg else C.Surface)
                            .border(
                                1.dp,
                                if (selected) C.Accent else C.Border,
                                RoundedCornerShape(12.dp),
                            )
                            .clickable { onSelect(m) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = m,
                            color = if (selected) C.AccentText else C.Text,
                            fontFamily = Mono,
                            fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (selected) {
                            CodexIcon(R.drawable.ic_check, tint = C.Accent, size = 18.dp)
                        } else {
                            Spacer(Modifier.width(18.dp))
                        }
                    }
                }
            }
        }
    }
}
