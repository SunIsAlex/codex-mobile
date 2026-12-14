package app.codexmobile.ui

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.codexmobile.R
import app.codexmobile.data.CodexRepository
import app.codexmobile.data.CodexSettings
import kotlinx.coroutines.delay
import java.io.File
import java.net.URLDecoder

enum class ArtifactKind {
    Svg,
    Html,
    Image,
    Text,
}

data class ArtifactTarget(
    val title: String,
    val kind: ArtifactKind,
    val path: String? = null,
    val inlineContent: String? = null,
    val imageBytes: ByteArray? = null,
)

fun isLocalAttachmentTarget(rawUrl: String): Boolean {
    val u = rawUrl.trim()
    if (u.isEmpty()) return false
    if (u.startsWith("http://", true) || u.startsWith("https://", true) || u.startsWith("mailto:", true) || u.startsWith("#")) {
        return false
    }
    if (u.startsWith("file://", true) || u.startsWith("sandbox:", true) || u.startsWith("/") || u.startsWith("./") || u.startsWith("../")) {
        return true
    }
    val lower = u.substringBefore('?').substringBefore('#').lowercase()
    return lower.endsWith(".svg") ||
        lower.endsWith(".html") ||
        lower.endsWith(".htm") ||
        lower.endsWith(".png") ||
        lower.endsWith(".jpg") ||
        lower.endsWith(".jpeg") ||
        lower.endsWith(".webp") ||
        lower.endsWith(".gif") ||
        lower.endsWith(".md") ||
        lower.endsWith(".json") ||
        lower.endsWith(".txt") ||
        lower.endsWith(".csv") ||
        lower.endsWith(".xml") ||
        lower.endsWith(".js") ||
        lower.endsWith(".ts") ||
        lower.endsWith(".py") ||
        lower.endsWith(".kt") ||
        lower.endsWith(".css") ||
        lower.endsWith(".sh")
}

fun resolveAttachmentPath(rawUrl: String, baseCwd: String): String {
    var cleaned = rawUrl.trim().substringBefore('#').substringBefore('?')
    cleaned = runCatching { URLDecoder.decode(cleaned, "UTF-8") }.getOrDefault(cleaned)
    when {
        cleaned.startsWith("file://", ignoreCase = true) -> {
            cleaned = cleaned.removePrefix("file://").removePrefix("FILE://")
            if (!cleaned.startsWith("/")) cleaned = "/$cleaned"
        }
        cleaned.startsWith("sandbox:", ignoreCase = true) -> {
            cleaned = cleaned.substringAfter(':')
            if (!cleaned.startsWith("/")) cleaned = "/$cleaned"
        }
        cleaned.startsWith("~/") -> {
            cleaned = CodexSettings.DEFAULT_WORKDIR + cleaned.removePrefix("~")
        }
    }
    val root = baseCwd.ifBlank { CodexSettings.DEFAULT_WORKDIR }
    val resolvedFile = if (cleaned.startsWith("/")) File(cleaned) else File(root, cleaned)
    return normalizePosixPath(resolvedFile.path)
}

private fun normalizePosixPath(path: String): String {
    val parts = ArrayDeque<String>()
    for (seg in path.split('/')) {
        when (seg) {
            "", "." -> Unit
            ".." -> if (parts.isNotEmpty()) parts.removeLast()
            else -> parts.addLast(seg)
        }
    }
    return "/" + parts.joinToString("/")
}

fun classifyArtifactKind(pathOrName: String, contentHint: String? = null): ArtifactKind {
    val lower = pathOrName.substringBefore('?').substringBefore('#').lowercase()
    return when {
        lower.endsWith(".svg") -> ArtifactKind.Svg
        lower.endsWith(".html") || lower.endsWith(".htm") -> ArtifactKind.Html
        lower.endsWith(".png") ||
            lower.endsWith(".jpg") ||
            lower.endsWith(".jpeg") ||
            lower.endsWith(".webp") ||
            lower.endsWith(".gif") ||
            lower.endsWith(".bmp") -> ArtifactKind.Image
        else -> {
            val hint = contentHint?.trimStart()?.lowercase().orEmpty()
            when {
                hint.startsWith("<svg") || (hint.startsWith("<?xml") && "<svg" in hint) -> ArtifactKind.Svg
                hint.startsWith("<!doctype html") || hint.startsWith("<html") -> ArtifactKind.Html
                else -> ArtifactKind.Text
            }
        }
    }
}

fun isRenderableCodeFence(language: String, code: String): ArtifactKind? {
    val lang = language.trim().lowercase()
    val trimmed = code.trimStart().lowercase()
    return when {
        lang == "svg" || (lang == "xml" && "<svg" in trimmed) -> ArtifactKind.Svg
        lang == "html" || lang == "htm" -> ArtifactKind.Html
        lang.isEmpty() && trimmed.startsWith("<svg") && trimmed.contains("</svg>") -> ArtifactKind.Svg
        lang.isEmpty() && (trimmed.startsWith("<!doctype html") || trimmed.startsWith("<html")) -> ArtifactKind.Html
        else -> null
    }
}

internal fun buildArtifactHtmlDocument(content: String, kind: ArtifactKind, isDark: Boolean, fullscreen: Boolean): String {
    val bgHex = if (isDark) "#0B0F13" else "#FFFFFF"
    val fgHex = if (isDark) "#F3F6F9" else "#0F172A"
    val measureScript = """
        <script>
        (function() {
          function report() {
            try {
              var svg = document.querySelector('svg');
              var h = 0;
              if (svg) {
                var r = svg.getBoundingClientRect();
                h = Math.ceil(r.height);
              }
              var dh = Math.ceil(Math.max(
                document.body ? document.body.scrollHeight : 0,
                document.documentElement ? document.documentElement.scrollHeight : 0
              ));
              var finalH = Math.max(h, dh);
              if (window.CodexArtifact && finalH > 0) {
                window.CodexArtifact.onHeight(finalH);
              }
            } catch (e) {}
          }
          window.addEventListener('load', function() { report(); setTimeout(report, 120); setTimeout(report, 400); });
          if (typeof ResizeObserver !== 'undefined') {
            try { new ResizeObserver(report).observe(document.documentElement); } catch (e) {}
          }
          setTimeout(report, 80);
        })();
        </script>
    """.trimIndent()

    return when (kind) {
        ArtifactKind.Svg -> {
            val scaleMeta = if (fullscreen) {
                "width=device-width, initial-scale=1.0, maximum-scale=6.0, user-scalable=yes"
            } else {
                "width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no"
            }
            """
            <!DOCTYPE html>
            <html>
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="$scaleMeta" />
              <style>
                html, body {
                  margin: 0;
                  padding: ${if (fullscreen) "8px" else "4px"};
                  background: $bgHex;
                  color: $fgHex;
                  min-height: ${if (fullscreen) "100vh" else "0"};
                  box-sizing: border-box;
                  display: flex;
                  align-items: ${if (fullscreen) "center" else "flex-start"};
                  justify-content: center;
                  overflow-x: hidden;
                }
                svg {
                  max-width: 100% !important;
                  width: 100%;
                  height: auto !important;
                  display: block;
                }
              </style>
            </head>
            <body>
              $content
              $measureScript
            </body>
            </html>
            """.trimIndent()
        }
        ArtifactKind.Html -> {
            val trimmed = content.trim()
            val hasHtmlTag = trimmed.contains("<html", ignoreCase = true) || trimmed.contains("<!doctype", ignoreCase = true)
            if (hasHtmlTag) {
                if (trimmed.contains("</body>", ignoreCase = true)) {
                    trimmed.replace(Regex("</body>", RegexOption.IGNORE_CASE), "$measureScript</body>")
                } else {
                    "$trimmed\n$measureScript"
                }
            } else {
                """
                <!DOCTYPE html>
                <html>
                <head>
                  <meta charset="utf-8" />
                  <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=5.0, user-scalable=yes" />
                  <style>
                    html, body {
                      margin: 0;
                      padding: 10px;
                      background: $bgHex;
                      color: $fgHex;
                      font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
                      box-sizing: border-box;
                    }
                    img, svg, canvas, video { max-width: 100%; height: auto; }
                  </style>
                </head>
                <body>
                  $trimmed
                  $measureScript
                </body>
                </html>
                """.trimIndent()
            }
        }
        else -> content
    }
}

@Composable
fun InlineArtifactCard(
    title: String,
    kind: ArtifactKind,
    content: String,
    path: String? = null,
    onOpenFullscreen: (ArtifactTarget) -> Unit,
    modifier: Modifier = Modifier,
) {
    var showCode by remember { mutableStateOf(false) }
    var measuredHeightDp by remember(content) {
        mutableIntStateOf(if (kind == ArtifactKind.Svg) 320 else 300)
    }
    val badge = if (kind == ArtifactKind.Svg) "SVG" else "HTML"
    val target = remember(title, kind, content, path) {
        ArtifactTarget(title = title, kind = kind, path = path, inlineContent = content)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(C.Card)
            .border(1.dp, C.Border, RoundedCornerShape(12.dp)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(C.Surface)
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(C.AccentBg)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text(badge, color = C.AccentText, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
            }
            Text(
                text = title.ifBlank { badge },
                color = C.Text,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = if (showCode) "Preview" else "Code",
                color = C.AccentText,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { showCode = !showCode }
                    .padding(horizontal = 6.dp, vertical = 3.dp),
            )
            Text(
                text = "Expand",
                color = C.TextSoft,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(C.Surface2)
                    .clickable { onOpenFullscreen(target) }
                    .padding(horizontal = 7.dp, vertical = 3.dp),
            )
        }
        HorizontalDivider(color = C.Border)

        if (showCode) {
            Box(Modifier.padding(8.dp)) {
                CodeBlock(content, language = badge.lowercase())
            }
        } else {
            ArtifactWebView(
                content = content,
                kind = kind,
                fullscreen = false,
                onMeasuredHeightDp = { h ->
                    val clamped = h.coerceIn(140, 480)
                    if (kotlin.math.abs(clamped - measuredHeightDp) > 8) {
                        measuredHeightDp = clamped
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(measuredHeightDp.dp),
            )
        }
    }
}

@Composable
fun InlinePathAttachmentCard(
    alt: String,
    rawTarget: String,
    baseCwd: String,
    repo: CodexRepository,
    onOpenArtifact: (ArtifactTarget) -> Unit,
    modifier: Modifier = Modifier,
) {
    val resolvedPath = remember(rawTarget, baseCwd) { resolveAttachmentPath(rawTarget, baseCwd) }
    val fileName = remember(resolvedPath) { resolvedPath.substringAfterLast('/').ifBlank { rawTarget } }
    val displayTitle = alt.ifBlank { fileName }
    val kind = remember(resolvedPath) { classifyArtifactKind(resolvedPath) }

    var loading by remember(resolvedPath) { mutableStateOf(true) }
    var error by remember(resolvedPath) { mutableStateOf<String?>(null) }
    var textData by remember(resolvedPath) { mutableStateOf<String?>(null) }
    var imageBytes by remember(resolvedPath) { mutableStateOf<ByteArray?>(null) }

    LaunchedEffect(resolvedPath, kind) {
        loading = true
        error = null
        when (kind) {
            ArtifactKind.Image -> {
                repo.readFileBytes(resolvedPath)
                    .onSuccess { imageBytes = it; loading = false }
                    .onFailure { error = it.message ?: "Failed to load image"; loading = false }
            }
            ArtifactKind.Svg, ArtifactKind.Html -> {
                repo.readFileText(resolvedPath)
                    .onSuccess { textData = it; loading = false }
                    .onFailure { error = it.message ?: "Failed to load attachment"; loading = false }
            }
            ArtifactKind.Text -> {
                loading = false
            }
        }
    }

    when {
        loading -> {
            Row(
                modifier = modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(C.Surface)
                    .border(1.dp, C.Border, RoundedCornerShape(12.dp))
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CircularProgressIndicator(Modifier.size(16.dp), color = C.Accent, strokeWidth = 2.dp)
                Text("Loading $displayTitle…", color = C.Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        error != null -> {
            Row(
                modifier = modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(C.Surface)
                    .border(1.dp, C.Border, RoundedCornerShape(12.dp))
                    .clickable {
                        onOpenArtifact(ArtifactTarget(displayTitle, kind, path = resolvedPath))
                    }
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CodexIcon(R.drawable.ic_file, tint = C.Amber, size = 18.dp)
                Column(Modifier.weight(1f)) {
                    Text(displayTitle, color = C.Text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Text(error.orEmpty(), color = C.Muted, fontSize = 11.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        (kind == ArtifactKind.Svg || kind == ArtifactKind.Html) && !textData.isNullOrBlank() -> {
            InlineArtifactCard(
                title = displayTitle,
                kind = kind,
                content = textData.orEmpty(),
                path = resolvedPath,
                onOpenFullscreen = onOpenArtifact,
                modifier = modifier,
            )
        }
        kind == ArtifactKind.Image && imageBytes != null -> {
            val bitmap = remember(imageBytes) {
                runCatching { BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes!!.size)?.asImageBitmap() }.getOrNull()
            }
            if (bitmap != null) {
                Column(
                    modifier = modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(C.Card)
                        .border(1.dp, C.Border, RoundedCornerShape(12.dp))
                        .clickable {
                            onOpenArtifact(
                                ArtifactTarget(
                                    title = displayTitle,
                                    kind = ArtifactKind.Image,
                                    path = resolvedPath,
                                    imageBytes = imageBytes,
                                ),
                            )
                        },
                ) {
                    Image(
                        bitmap = bitmap,
                        contentDescription = displayTitle,
                        contentScale = ContentScale.FillWidth,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp),
                    )
                    Text(
                        text = displayTitle,
                        color = C.Muted,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }
        }
        else -> {
            Row(
                modifier = modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(C.Surface)
                    .border(1.dp, C.Border, RoundedCornerShape(12.dp))
                    .clickable {
                        onOpenArtifact(ArtifactTarget(displayTitle, kind, path = resolvedPath))
                    }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CodexIcon(R.drawable.ic_file, tint = C.AccentText, size = 18.dp)
                Column(Modifier.weight(1f)) {
                    Text(displayTitle, color = C.Text, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(resolvedPath, color = C.Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text("Open", color = C.AccentText, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ArtifactWebView(
    content: String,
    kind: ArtifactKind,
    fullscreen: Boolean,
    onMeasuredHeightDp: ((Int) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val isDark = C.palette.dark
    val htmlDoc = remember(content, kind, isDark, fullscreen) {
        buildArtifactHtmlDocument(content, kind, isDark, fullscreen)
    }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.apply {
                stopLoading()
                removeJavascriptInterface("CodexArtifact")
                destroy()
            }
            webViewRef = null
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            WebView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                setBackgroundColor(if (isDark) AndroidColor.parseColor("#0B0F13") else AndroidColor.WHITE)
                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    allowFileAccess = false
                    allowContentAccess = false
                    loadWithOverviewMode = true
                    useWideViewPort = true
                    builtInZoomControls = fullscreen
                    displayZoomControls = false
                    setSupportZoom(fullscreen)
                    cacheMode = WebSettings.LOAD_NO_CACHE
                    mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                }
                webChromeClient = WebChromeClient()
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                        // Keep external navigation inside preview safe unless user explicitly copies/opens
                        val url = request?.url?.toString().orEmpty()
                        return url.startsWith("file://")
                    }
                }
                if (onMeasuredHeightDp != null) {
                    addJavascriptInterface(
                        object {
                            @JavascriptInterface
                            fun onHeight(cssPx: Int) {
                                if (cssPx > 0) {
                                    post { onMeasuredHeightDp(cssPx) }
                                }
                            }
                        },
                        "CodexArtifact",
                    )
                }
                webViewRef = this
                loadDataWithBaseURL("https://codex-mobile.local/", htmlDoc, "text/html", "UTF-8", null)
            }
        },
        update = { wv ->
            val tag = htmlDoc.hashCode()
            if (wv.tag != tag) {
                wv.tag = tag
                wv.loadDataWithBaseURL("https://codex-mobile.local/", htmlDoc, "text/html", "UTF-8", null)
            }
        },
    )
}

@Composable
fun ArtifactPreviewDialog(
    target: ArtifactTarget,
    repo: CodexRepository,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var loading by remember(target) { mutableStateOf(target.inlineContent == null && target.imageBytes == null) }
    var error by remember(target) { mutableStateOf<String?>(null) }
    var loadedText by remember(target) { mutableStateOf(target.inlineContent) }
    var loadedBytes by remember(target) { mutableStateOf(target.imageBytes) }
    var resolvedKind by remember(target) { mutableStateOf(target.kind) }
    var showSource by remember(target) { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }

    LaunchedEffect(target) {
        if (target.inlineContent != null) {
            loadedText = target.inlineContent
            resolvedKind = classifyArtifactKind(target.title, target.inlineContent)
            loading = false
            return@LaunchedEffect
        }
        if (target.imageBytes != null) {
            loadedBytes = target.imageBytes
            loading = false
            return@LaunchedEffect
        }
        val path = target.path ?: run {
            error = "No file path provided"
            loading = false
            return@LaunchedEffect
        }
        loading = true
        error = null
        if (target.kind == ArtifactKind.Image) {
            repo.readFileBytes(path)
                .onSuccess { loadedBytes = it; loading = false }
                .onFailure { error = it.message ?: "Failed to load image"; loading = false }
        } else {
            repo.readFileText(path)
                .onSuccess { txt ->
                    loadedText = txt
                    resolvedKind = classifyArtifactKind(path, txt)
                    loading = false
                }
                .onFailure { error = it.message ?: "Failed to read file"; loading = false }
        }
    }

    if (!loading && error == null && resolvedKind == ArtifactKind.Image && loadedBytes != null) {
        ByteArrayImageViewer(
            bytes = loadedBytes!!,
            name = target.title,
            onClose = onDismiss,
        )
        return
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(C.Bg)
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                IconBtn(res = R.drawable.ic_x, label = "Close", onClick = onDismiss)
                Column(Modifier.weight(1f)) {
                    Text(
                        text = target.title.ifBlank { target.path?.substringAfterLast('/') ?: "Preview" },
                        color = C.Text,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!target.path.isNullOrBlank()) {
                        Text(
                            text = target.path,
                            color = C.Muted,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (resolvedKind == ArtifactKind.Svg || resolvedKind == ArtifactKind.Html) {
                    Chip(
                        text = if (showSource) "Preview" else "Source",
                        onClick = { showSource = !showSource },
                        on = showSource,
                    )
                }
                if (!loadedText.isNullOrEmpty()) {
                    IconBtn(
                        res = if (copied) R.drawable.ic_check else R.drawable.ic_copy,
                        label = "Copy",
                        tint = if (copied) C.Green else C.Text,
                        onClick = {
                            val cb = context.getSystemService(ClipboardManager::class.java)
                            cb?.setPrimaryClip(ClipData.newPlainText(target.title, loadedText))
                            copied = true
                        },
                    )
                }
            }
            HorizontalDivider(color = C.Divider)

            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    loading -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = C.Accent)
                        }
                    }
                    error != null -> {
                        EmptyState(
                            title = "Could not load attachment",
                            subtitle = error.orEmpty(),
                            icon = R.drawable.ic_alert,
                            modifier = Modifier.align(Alignment.Center),
                        )
                    }
                    (resolvedKind == ArtifactKind.Svg || resolvedKind == ArtifactKind.Html) && !showSource -> {
                        ArtifactWebView(
                            content = loadedText.orEmpty(),
                            kind = resolvedKind,
                            fullscreen = true,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    else -> {
                        val content = loadedText.orEmpty()
                        val isMarkdown = target.title.endsWith(".md", true) || (target.path?.endsWith(".md", true) == true)
                        if (isMarkdown && !showSource) {
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(14.dp),
                            ) {
                                RichText(content)
                            }
                        } else {
                            SelectionContainer {
                                Box(
                                    Modifier
                                        .fillMaxSize()
                                        .verticalScroll(rememberScrollState())
                                        .horizontalScroll(rememberScrollState())
                                        .padding(14.dp),
                                ) {
                                    Text(
                                        text = content,
                                        color = C.TextSoft,
                                        fontFamily = Mono,
                                        fontSize = 12.5.sp,
                                        lineHeight = 18.sp,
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
