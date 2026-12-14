package app.codexmobile.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.codexmobile.R
import kotlinx.coroutines.delay

@Composable
fun CodexIcon(
    @DrawableRes res: Int,
    tint: Color = C.Text,
    size: Dp = 20.dp,
    contentDescription: String? = null,
) {
    Icon(painterResource(res), contentDescription, tint = tint, modifier = Modifier.size(size))
}

@Composable
fun IconBtn(
    @DrawableRes res: Int,
    label: String,
    onClick: () -> Unit,
    tint: Color = C.Text,
    enabled: Boolean = true,
) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(46.dp)) {
        CodexIcon(res, if (enabled) tint else C.Faint, contentDescription = label)
    }
}

@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(48.dp),
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = C.Accent,
            contentColor = C.OnAccent,
            disabledContainerColor = C.Surface2,
            disabledContentColor = C.Faint,
        ),
    ) {
        Text(text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(48.dp),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, C.BorderStrong),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = C.Text),
    ) {
        Text(text, fontWeight = FontWeight.Medium, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun Chip(
    text: String,
    onClick: () -> Unit,
    @DrawableRes icon: Int? = null,
    warn: Boolean = false,
    on: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val fg = if (warn) C.Red else if (on) C.AccentText else C.TextSoft
    Row(
        modifier
            .height(34.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (warn) C.DelBg else if (on) C.AccentBg else C.Surface2)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        icon?.let { CodexIcon(it, fg, 14.dp) }
        Text(text, color = fg, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun <T> Segmented(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    val rows = if (options.size > 4) options.chunked(4) else listOf(options)
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(C.Surface)
            .padding(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        rows.forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                row.forEach { (value, label) ->
                    val on = value == selected
                    Box(
                        Modifier
                            .weight(1f)
                            .height(38.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (on) C.Surface3 else Color.Transparent)
                            .padding(horizontal = 4.dp)
                            .semantics { this.selected = on }
                            .clickable(role = Role.Tab) { onSelect(value) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            label,
                            color = if (on) C.Text else C.Muted,
                            fontSize = 13.sp,
                            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

data class StatusStyle(val label: String, val fg: Color, val bg: Color, val dot: Color)

fun statusStyle(running: Boolean, needsApproval: Boolean = false, blank: Boolean = false): StatusStyle = when {
    needsApproval -> StatusStyle("Needs approval", C.AccentPill, C.AccentBg, C.Accent)
    running -> StatusStyle("Running", C.TextSoft, C.Surface2, C.Accent)
    blank -> StatusStyle("New", C.Muted, C.Surface2, C.Faint)
    else -> StatusStyle("Ready", C.GreenPill, C.GreenBg, C.Green)
}

@Composable
fun StatusDot(color: Color, size: Dp = 7.dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size).clip(CircleShape).background(color))
}

@Composable
fun StatusPill(running: Boolean, needsApproval: Boolean = false, blank: Boolean = false) {
    val s = statusStyle(running, needsApproval, blank)
    Row(
        Modifier
            .height(22.dp)
            .clip(CircleShape)
            .background(s.bg)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        StatusDot(s.dot)
        Text(s.label, color = s.fg, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun DeltaText(added: Int, removed: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("+$added", color = C.Green, fontFamily = Mono, fontSize = 12.sp)
        Text("−$removed", color = C.Red, fontFamily = Mono, fontSize = 12.sp)
    }
}

enum class BannerTone { Neutral, Warning, Error }

@Composable
fun StatusBanner(
    text: String,
    tone: BannerTone = BannerTone.Neutral,
    actionLabel: String? = null,
    trailingLabel: String? = null,
    onClick: () -> Unit,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val (toneBg, toneFg) = when (tone) {
        BannerTone.Neutral -> C.Surface2 to C.TextSoft
        BannerTone.Warning -> C.AmberBg to C.Amber
        BannerTone.Error -> C.DelBg to C.Red
    }
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(toneBg)
            .border(1.dp, C.Border, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CodexIcon(R.drawable.ic_alert, toneFg, 16.dp)
        Text(text, color = toneFg, fontSize = 13.sp, modifier = Modifier.weight(1f))
        if (actionLabel != null && onAction != null) {
            Chip(actionLabel, onClick = onAction, on = true)
        } else if (trailingLabel != null) {
            Text(trailingLabel, color = C.AccentText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
fun EmptyState(
    title: String,
    subtitle: String? = null,
    @DrawableRes icon: Int? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        icon?.let {
            Box(
                Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(C.Surface)
                    .border(1.dp, C.Border, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                CodexIcon(it, tint = C.Muted, size = 22.dp)
            }
        }
        Text(title, color = C.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        if (!subtitle.isNullOrBlank()) {
            Text(subtitle, color = C.Muted, fontSize = 13.5.sp, lineHeight = 19.sp, textAlign = TextAlign.Center)
        }
        if (actionLabel != null && onAction != null) {
            PrimaryButton(actionLabel, onClick = onAction, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

@Composable
fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(C.Card)
            .border(1.dp, C.Border, RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(title, color = C.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        content()
    }
}

@Composable
fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(C.Card)
            .border(1.dp, C.Border, RoundedCornerShape(14.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = C.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = C.Muted, fontSize = 12.sp, lineHeight = 16.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = C.OnAccent,
                checkedTrackColor = C.Accent,
                uncheckedThumbColor = C.Muted,
                uncheckedTrackColor = C.Surface2,
            ),
        )
    }
}

@Composable
fun Field(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String = "",
    secret: Boolean = false,
    singleLine: Boolean = true,
    keyboard: KeyboardType = KeyboardType.Text,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        placeholder = if (placeholder.isNotBlank()) ({ Text(placeholder, color = C.Faint) }) else null,
        singleLine = singleLine,
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, autoCorrectEnabled = false),
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = C.Accent,
            unfocusedBorderColor = C.BorderStrong,
            focusedTextColor = C.Text,
            unfocusedTextColor = C.Text,
            focusedLabelColor = C.AccentText,
            unfocusedLabelColor = C.Muted,
        ),
    )
}

fun relativeTime(epochMs: Long): String {
    if (epochMs <= 0L) return ""
    val diff = System.currentTimeMillis() - epochMs
    val sec = diff / 1000
    return when {
        sec < 60 -> "just now"
        sec < 3600 -> "${sec / 60}m"
        sec < 86_400 -> "${sec / 3600}h"
        else -> "${sec / 86_400}d"
    }
}

fun compactCount(n: Long): String = when {
    n >= 1_000_000 -> String.format(java.util.Locale.US, "%.1fM", n / 1_000_000.0)
    n >= 1_000 -> String.format(java.util.Locale.US, "%.1fk", n / 1_000.0)
    else -> n.toString()
}

fun permissionPresetLabel(value: String, fallbackName: String? = null): String = when (value) {
    "danger-full-access", "full-access" -> "Full access"
    "workspace-write" -> "Workspace"
    "read-only" -> "Read only"
    else -> fallbackName?.takeIf { it.isNotBlank() } ?: value
}

@Composable
fun CodeBlock(
    text: String,
    modifier: Modifier = Modifier,
    language: String = "",
    color: Color = C.TextSoft,
    padding: PaddingValues = PaddingValues(12.dp),
) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(C.Code)
            .border(1.dp, C.Border, RoundedCornerShape(10.dp)),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                language.ifBlank { "code" },
                color = C.Faint,
                fontFamily = Mono,
                fontSize = 11.sp,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = {
                    val cb = context.getSystemService(ClipboardManager::class.java)
                    cb?.setPrimaryClip(ClipData.newPlainText("code", text))
                    copied = true
                },
                modifier = Modifier.size(30.dp),
            ) {
                CodexIcon(
                    if (copied) R.drawable.ic_check else R.drawable.ic_copy,
                    tint = if (copied) C.Green else C.Faint,
                    size = 14.dp,
                    contentDescription = if (copied) "Copied" else "Copy code",
                )
            }
        }
        Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(padding)) {
            Text(text, color = color, fontFamily = Mono, fontSize = 12.5.sp, lineHeight = 18.sp, softWrap = false)
        }
    }
}
