package app.codexmobile.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.codexmobile.R
import app.codexmobile.data.CodexRepository
import com.hrm.latex.renderer.Latex
import com.hrm.latex.renderer.measure.LatexMeasurerState
import com.hrm.latex.renderer.measure.rememberLatexMeasurer
import com.hrm.latex.renderer.model.LatexConfig
import com.hrm.latex.renderer.model.LatexTheme
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownColor
import com.mikepenz.markdown.m3.markdownTypography
import com.mikepenz.markdown.model.markdownAnimations
import com.mikepenz.markdown.model.rememberMarkdownState
import kotlinx.coroutines.delay

internal sealed interface Block
internal data class MarkdownSegment(val markdown: String) : Block
internal data class RenderableFence(val code: String, val kind: ArtifactKind) : Block
internal data class LatexBlock(val formula: String) : Block
internal data class MediaEmbed(val alt: String, val target: String) : Block

private val STANDALONE_IMAGE_REGEX = Regex("""^!\[([^\]\n]*)]\(([^)\s]+)\)$""")
private val INLINE_MATH_DETECT_REGEX = Regex("""(?<!\\)\\\((.+?)\\\)|(?<![\$])\$(?!\s)([^$\n]+?)(?<![\s\\])\$(?!\d)""")
private val TABLE_DETECT_REGEX = Regex("""(?m)^\|?\s*:?-{2,}:?\s*(\|\s*:?-{2,}:?\s*)*\|?$""")

@Composable
fun RichText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color_Body,
    repo: CodexRepository? = null,
    baseCwd: String = "",
    onOpenArtifact: ((ArtifactTarget) -> Unit)? = null,
) {
    val blocks = remember(text) { parseBlocks(text) }
    val isDark = C.palette.dark
    val latexConfig = remember(isDark, color) {
        LatexConfig(
            fontSize = 15.sp,
            theme = if (isDark) LatexTheme.dark(color, Color.Transparent) else LatexTheme.light(color, Color.Transparent),
        )
    }
    val measurer = rememberLatexMeasurer(latexConfig)
    val defaultUriHandler = LocalUriHandler.current

    val uriHandler = remember(defaultUriHandler, baseCwd, onOpenArtifact) {
        object : UriHandler {
            override fun openUri(uri: String) {
                if (onOpenArtifact != null && isLocalAttachmentTarget(uri)) {
                    val resolved = resolveAttachmentPath(uri, baseCwd)
                    val kind = classifyArtifactKind(resolved)
                    val title = resolved.substringAfterLast('/').ifBlank { uri }
                    onOpenArtifact(ArtifactTarget(title = title, kind = kind, path = resolved))
                } else {
                    runCatching { defaultUriHandler.openUri(uri) }
                }
            }
        }
    }

    val handleLocalLink: ((String, String) -> Unit)? = remember(baseCwd, onOpenArtifact) {
        if (onOpenArtifact == null) null
        else { label, url ->
            val resolved = resolveAttachmentPath(url, baseCwd)
            val kind = classifyArtifactKind(resolved)
            val title = label.ifBlank { resolved.substringAfterLast('/') }
            onOpenArtifact(ArtifactTarget(title = title, kind = kind, path = resolved))
        }
    }

    val mdColors = markdownColor(
        text = color,
        codeBackground = C.Code,
        inlineCodeBackground = Color_InlineCodeBg,
        dividerColor = C.Divider,
        tableBackground = C.Surface,
        darkTheme = isDark,
    )
    val mdTypography = markdownTypography(
        h1 = TextStyle(fontSize = 20.sp, lineHeight = 27.sp, fontWeight = FontWeight.Bold, color = C.Text),
        h2 = TextStyle(fontSize = 18.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold, color = C.Text),
        h3 = TextStyle(fontSize = 16.sp, lineHeight = 23.sp, fontWeight = FontWeight.SemiBold, color = C.Text),
        h4 = TextStyle(fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, color = C.Text),
        h5 = TextStyle(fontSize = 14.5.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold, color = C.Text),
        h6 = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = C.Muted),
        text = TextStyle(fontSize = 15.sp, lineHeight = 22.sp, color = color),
        paragraph = TextStyle(fontSize = 15.sp, lineHeight = 22.sp, color = color),
        ordered = TextStyle(fontSize = 15.sp, lineHeight = 22.sp, color = color),
        bullet = TextStyle(fontSize = 15.sp, lineHeight = 22.sp, color = color),
        list = TextStyle(fontSize = 15.sp, lineHeight = 22.sp, color = color),
        quote = TextStyle(fontSize = 14.5.sp, lineHeight = 21.sp, fontStyle = FontStyle.Italic, color = C.TextSoft),
        code = TextStyle(fontFamily = Mono, fontSize = 13.sp, lineHeight = 19.sp, color = C.TextSoft),
        inlineCode = TextStyle(fontFamily = Mono, fontSize = 13.5.sp, color = C.AccentPill),
        textLink = TextLinkStyles(
            style = SpanStyle(
                color = C.AccentText,
                textDecoration = TextDecoration.Underline,
            ),
        ),
        table = TextStyle(fontSize = 13.5.sp, lineHeight = 19.sp, color = color),
    )

    CompositionLocalProvider(LocalUriHandler provides uriHandler) {
        SelectionContainer(modifier) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (block in blocks) when (block) {
                    is MediaEmbed -> {
                        if (repo != null && onOpenArtifact != null && isLocalAttachmentTarget(block.target)) {
                            InlinePathAttachmentCard(
                                alt = block.alt,
                                rawTarget = block.target,
                                baseCwd = baseCwd,
                                repo = repo,
                                onOpenArtifact = onOpenArtifact,
                            )
                        } else {
                            Text(
                                text = block.alt.ifBlank { block.target },
                                color = C.AccentText,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                    is RenderableFence -> {
                        if (onOpenArtifact != null) {
                            InlineArtifactCard(
                                title = if (block.kind == ArtifactKind.Svg) "SVG Preview" else "HTML Preview",
                                kind = block.kind,
                                content = block.code,
                                onOpenFullscreen = onOpenArtifact,
                            )
                        } else {
                            CodeBlock(block.code, language = if (block.kind == ArtifactKind.Svg) "svg" else "html")
                        }
                    }
                    is LatexBlock -> LatexMathBlock(block.formula)
                    is MarkdownSegment -> {
                        val hasInlineMath = remember(block.markdown) {
                            !TABLE_DETECT_REGEX.containsMatchIn(block.markdown) &&
                                !block.markdown.contains("```") &&
                                INLINE_MATH_DETECT_REGEX.containsMatchIn(block.markdown)
                        }
                        if (hasInlineMath) {
                            val (annotated, inlineMap) = remember(block.markdown, latexConfig, handleLocalLink) {
                                val map = mutableMapOf<String, InlineTextContent>()
                                val str = inlineText(block.markdown, measurer, latexConfig, map, handleLocalLink)
                                str to map
                            }
                            Text(
                                text = annotated,
                                inlineContent = inlineMap,
                                color = color,
                                fontSize = 15.sp,
                                lineHeight = 22.sp,
                            )
                        } else {
                            // Keep the last parsed frame visible while the next chunk parses.
                            // Animating each line wrap also fights the chat's follow-scroll.
                            val markdownState = rememberMarkdownState(
                                content = block.markdown,
                                retainState = true,
                            )
                            Markdown(
                                markdownState = markdownState,
                                animations = markdownAnimations(animateTextSize = { this }),
                                colors = mdColors,
                                typography = mdTypography,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun LatexMathBlock(formula: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }
    val config = remember(C.palette.dark) {
        LatexConfig(
            fontSize = 16.5.sp,
            theme = if (C.palette.dark) LatexTheme.dark(C.Text, Color.Transparent) else LatexTheme.light(C.Text, Color.Transparent),
        )
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(C.Code)
            .border(1.dp, C.Border, RoundedCornerShape(10.dp))
            .padding(12.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(end = 36.dp),
            contentAlignment = Alignment.Center,
        ) {
            Latex(
                latex = formula,
                config = config,
                isDarkTheme = C.palette.dark,
            )
        }
        IconButton(
            onClick = {
                val clipboard = context.getSystemService(ClipboardManager::class.java)
                clipboard?.setPrimaryClip(ClipData.newPlainText("latex", formula))
                copied = true
            },
            modifier = Modifier.size(32.dp).align(Alignment.TopEnd),
        ) {
            CodexIcon(
                if (copied) R.drawable.ic_check else R.drawable.ic_copy,
                tint = if (copied) C.Green else C.Faint,
                size = 16.dp,
                contentDescription = if (copied) "Copied" else "Copy LaTeX",
            )
        }
    }
}

private val Color_Body get() = C.Text.copy(alpha = 0.92f)
private val Color_InlineCodeBg get() = C.Text.copy(alpha = if (C.palette.dark) 0.11f else 0.08f)

/**
 * Splits raw Markdown into standard GFM segments (delegated to `multiplatform-markdown-renderer-m3`)
 * and specialized blocks (KaTeX display math, local SVG/HTML/image embeds, and live SVG/HTML fences).
 */
internal fun parseBlocks(text: String): List<Block> {
    val blocks = mutableListOf<Block>()
    val mdBuf = StringBuilder()

    fun flushMd() {
        val raw = mdBuf.toString().trim('\n')
        mdBuf.clear()
        if (raw.isBlank()) return

        // Extract inline display math `$$...$$` or `\[...\]` outside code spans/fences
        if (!raw.contains("```") && (raw.contains("$$") || raw.contains("\\["))) {
            val codeRanges = mutableListOf<IntRange>()
            val codeRegex = Regex("""(?<!`)``+([^\n]+?)``+(?!`)|(?<!`)`([^`\n]+)`(?!`)""")
            for (m in codeRegex.findAll(raw)) codeRanges.add(m.range)

            val displayMathRegex = Regex("""(?s)(?<!\\)\$\$(.+?)(?<!\\)\$\$|(?<!\\)\\\[(.+?)(?<!\\)\\\]""")
            var last = 0
            for (m in displayMathRegex.findAll(raw)) {
                if (codeRanges.any { it.first <= m.range.first && m.range.last <= it.last }) continue
                val before = raw.substring(last, m.range.first).trim()
                if (before.isNotBlank()) blocks.add(MarkdownSegment(before))
                val formula = (m.groupValues[1].ifEmpty { m.groupValues[2] }).trim()
                if (formula.isNotEmpty()) blocks.add(LatexBlock(formula))
                last = m.range.last + 1
            }
            val after = raw.substring(last).trim()
            if (after.isNotBlank()) blocks.add(MarkdownSegment(after))
        } else {
            blocks.add(MarkdownSegment(raw))
        }
    }

    val lines = text.lines()
    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trim()
        val imgMatch = STANDALONE_IMAGE_REGEX.matchEntire(trimmed)
        when {
            imgMatch != null && isLocalAttachmentTarget(imgMatch.groupValues[2].trim()) -> {
                flushMd()
                blocks.add(MediaEmbed(alt = imgMatch.groupValues[1].trim(), target = imgMatch.groupValues[2].trim()))
            }
            line.trimStart().startsWith("```") -> {
                val lang = line.trimStart().removePrefix("```").trim()
                val lowerLang = lang.lowercase()
                val isLatex = lowerLang == "latex" || lowerLang == "math" || lowerLang == "tex"
                val code = StringBuilder()
                val fenceStart = i
                i++
                while (i < lines.size && !lines[i].trimStart().startsWith("```")) {
                    code.appendLine(lines[i++])
                }
                // Incomplete previews reload their WebView or math layout on every token.
                // Stream the source as Markdown until the closing fence arrives.
                if (i == lines.size) {
                    for (k in fenceStart until i) mdBuf.appendLine(lines[k])
                    break
                }
                val content = code.toString().trimEnd()
                val renderableKind = isRenderableCodeFence(lang, content)
                when {
                    isLatex -> {
                        flushMd()
                        blocks.add(LatexBlock(content.trim()))
                    }
                    renderableKind != null -> {
                        flushMd()
                        blocks.add(RenderableFence(content, renderableKind))
                    }
                    else -> {
                        // Keep standard code fences inside MarkdownSegment for multiplatform-markdown-renderer
                        for (k in fenceStart..i) {
                            mdBuf.appendLine(lines[k])
                        }
                    }
                }
            }
            trimmed.startsWith("$$") -> {
                flushMd()
                if (trimmed.length > 4 && trimmed.endsWith("$$")) {
                    val formula = trimmed.removePrefix("$$").removeSuffix("$$").trim()
                    if (formula.isNotEmpty()) blocks.add(LatexBlock(formula))
                } else {
                    val math = StringBuilder()
                    val rest = trimmed.removePrefix("$$").trim()
                    if (rest.isNotEmpty()) math.appendLine(rest)
                    i++
                    while (i < lines.size && !lines[i].trim().contains("$$")) {
                        math.appendLine(lines[i++])
                    }
                    if (i < lines.size) {
                        val beforeEnd = lines[i].substringBefore("$$").trim()
                        if (beforeEnd.isNotEmpty()) math.appendLine(beforeEnd)
                    }
                    val formula = math.toString().trim()
                    if (formula.isNotEmpty()) blocks.add(LatexBlock(formula))
                }
            }
            trimmed.startsWith("\\[") -> {
                flushMd()
                if (trimmed.length > 4 && trimmed.endsWith("\\]")) {
                    val formula = trimmed.removePrefix("\\[").removeSuffix("\\]").trim()
                    if (formula.isNotEmpty()) blocks.add(LatexBlock(formula))
                } else {
                    val math = StringBuilder()
                    val rest = trimmed.removePrefix("\\[").trim()
                    if (rest.isNotEmpty()) math.appendLine(rest)
                    i++
                    while (i < lines.size && !lines[i].trim().contains("\\]")) {
                        math.appendLine(lines[i++])
                    }
                    if (i < lines.size) {
                        val beforeEnd = lines[i].substringBefore("\\]").trim()
                        if (beforeEnd.isNotEmpty()) math.appendLine(beforeEnd)
                    }
                    val formula = math.toString().trim()
                    if (formula.isNotEmpty()) blocks.add(LatexBlock(formula))
                }
            }
            else -> mdBuf.appendLine(line)
        }
        i++
    }
    flushMd()
    return blocks
}

internal fun inlineText(
    text: String,
    measurer: LatexMeasurerState? = null,
    config: LatexConfig? = null,
    inlineMap: MutableMap<String, InlineTextContent>? = null,
    onLocalLinkClick: ((label: String, target: String) -> Unit)? = null,
): AnnotatedString = buildAnnotatedString {
    val codeStyle = SpanStyle(fontFamily = Mono, background = Color_InlineCodeBg, color = C.AccentPill, fontSize = 13.5.sp)
    val mathStyle = SpanStyle(fontStyle = FontStyle.Italic)
    val pattern = Regex(
        "(!?)\\[([^\\[\\]\\n]+)]\\(([^)\\s]+)\\)" +
            "|(?<!`)``+([^\\n]+?)``+(?!`)" +
            "|(?<!`)`([^`\\n]+)`(?!`)" +
            "|\\*\\*([^\\n]+?)\\*\\*" +
            "|(?<!\\\\)\\\\\\((.+?)\\\\\\)" +
            "|(?<![\\\$])\\$(?!\\s)([^$\\n]+?)(?<![\\s\\\\])\\$(?!\\d)" +
            "|(?<!\\*)\\*([^\\s*](?:[^\\n*]*?[^\\s*])?)\\*(?!\\*)",
    )
    var last = 0
    var inlineIndex = 0
    for (m in pattern.findAll(text)) {
        append(text.substring(last, m.range.first))
        val isBang = m.groupValues[1] == "!"
        val linkLabel = m.groupValues[2]
        val linkUrl = m.groupValues[3]
        val multiCode = m.groupValues[4]
        val singleCode = m.groupValues[5]
        val bold = m.groupValues[6]
        val latexParens = m.groupValues[7]
        val latexDollar = m.groupValues[8]
        val italic = m.groupValues[9]
        when {
            linkLabel.isNotEmpty() -> {
                val trimmedLabel = linkLabel.trim()
                val isBackticked = trimmedLabel.startsWith("`") && trimmedLabel.endsWith("`") && trimmedLabel.length >= 2
                val cleanLabel = if (isBackticked) trimmedLabel.trim('`').trim() else linkLabel
                when {
                    linkUrl.startsWith("http://") || linkUrl.startsWith("https://") || linkUrl.startsWith("mailto:") -> {
                        pushLink(LinkAnnotation.Url(linkUrl))
                        pushStyle(
                            SpanStyle(
                                color = if (isBackticked) C.AccentPill else C.AccentText,
                                background = if (isBackticked) Color_InlineCodeBg else Color.Unspecified,
                                fontFamily = if (isBackticked) Mono else null,
                                fontSize = if (isBackticked) 13.5.sp else TextUnit.Unspecified,
                                textDecoration = TextDecoration.Underline,
                            ),
                        )
                        append(cleanLabel)
                        pop()
                        pop()
                    }
                    onLocalLinkClick != null && isLocalAttachmentTarget(linkUrl) -> {
                        pushLink(
                            LinkAnnotation.Clickable(
                                tag = "local:$linkUrl",
                                linkInteractionListener = { onLocalLinkClick(cleanLabel, linkUrl) },
                            ),
                        )
                        pushStyle(
                            SpanStyle(
                                color = C.AccentText,
                                background = if (isBackticked) Color_InlineCodeBg else C.AccentBg,
                                fontFamily = if (isBackticked) Mono else null,
                                fontWeight = FontWeight.Medium,
                                textDecoration = TextDecoration.Underline,
                            ),
                        )
                        append(if (isBang) "[$cleanLabel]" else cleanLabel)
                        pop()
                        pop()
                    }
                    isBackticked || linkUrl.startsWith("file:") || linkUrl.startsWith("/") || linkUrl.startsWith("#") -> {
                        pushStyle(codeStyle)
                        append(cleanLabel)
                        pop()
                    }
                    else -> {
                        pushStyle(SpanStyle(color = C.AccentText, fontWeight = FontWeight.Medium))
                        append(inlineText(cleanLabel, measurer, config, inlineMap, onLocalLinkClick))
                        pop()
                    }
                }
            }
            multiCode.isNotEmpty() -> {
                val cleaned = if (multiCode.length >= 2 && multiCode.startsWith(" ") && multiCode.endsWith(" ")) {
                    multiCode.substring(1, multiCode.length - 1)
                } else {
                    multiCode
                }
                pushStyle(codeStyle)
                append(cleaned)
                pop()
            }
            singleCode.isNotEmpty() -> {
                pushStyle(codeStyle)
                append(singleCode)
                pop()
            }
            bold.isNotEmpty() -> {
                pushStyle(SpanStyle(fontWeight = FontWeight.SemiBold))
                append(inlineText(bold, measurer, config, inlineMap, onLocalLinkClick))
                pop()
            }
            latexParens.isNotEmpty() || latexDollar.isNotEmpty() -> {
                val formula = latexParens.ifEmpty { latexDollar }.trim()
                if (formula.isNotEmpty()) {
                    var rendered = false
                    if (measurer != null && config != null && inlineMap != null) {
                        try {
                            val inline = measurer.inlineContent(formula, config)
                            if (inline != null) {
                                val id = "math_${inlineIndex++}_${formula.hashCode()}"
                                inlineMap[id] = inline
                                appendInlineContent(id, formula)
                                rendered = true
                            }
                        } catch (_: Throwable) {
                        }
                    }
                    if (!rendered) {
                        pushStyle(mathStyle)
                        append(formula)
                        pop()
                    }
                }
            }
            italic.isNotEmpty() -> {
                pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                append(inlineText(italic, measurer, config, inlineMap, onLocalLinkClick))
                pop()
            }
        }
        last = m.range.last + 1
    }
    append(text.substring(last))
}

internal fun inline(text: String): AnnotatedString = inlineText(text, null, null, null, null)
