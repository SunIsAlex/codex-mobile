package app.codexmobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.codexmobile.R
import app.codexmobile.data.AccountInfo
import app.codexmobile.data.CodexRepository
import app.codexmobile.data.RateLimitInfo
import app.codexmobile.data.RateLimitWindow
import kotlinx.coroutines.delay

@Composable
fun UsageScreen(repo: CodexRepository, onBack: () -> Unit) {
    val state by repo.state.collectAsStateWithLifecycle()
    var nowSec by remember { mutableLongStateOf(System.currentTimeMillis() / 1000L) }

    LaunchedEffect(Unit) {
        while (true) {
            nowSec = System.currentTimeMillis() / 1000L
            delay(30_000L)
        }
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
                Text(
                    "Usage & Limits",
                    color = C.Text,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                IconBtn(R.drawable.ic_refresh, "Refresh", { repo.refreshAll() })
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
            if (state.account == null && state.rateLimits.isEmpty()) {
                EmptyState(
                    title = "No usage data yet",
                    subtitle = "Connect to your Codex server and tap refresh to load account and rate limit details.",
                    icon = R.drawable.ic_gauge,
                    actionLabel = "Refresh",
                    onAction = { repo.refreshAll() },
                )
            } else {
                state.account?.let { account ->
                    AccountCard(account)
                }

                if (state.rateLimits.isEmpty()) {
                    EmptyState(
                        title = "No rate limits reported",
                        subtitle = "Rate limit buckets will appear here once returned by the server.",
                        icon = R.drawable.ic_gauge,
                    )
                } else {
                    state.rateLimits.forEach { limit ->
                        RateLimitCard(limit = limit, nowSec = nowSec)
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountCard(account: AccountInfo) {
    Section("Account") {
        AccountRow("Email", account.email?.takeIf { it.isNotBlank() } ?: "Not signed in")
        HorizontalDivider(color = C.Divider)
        AccountRow("Auth type", account.type)
        if (!account.planType.isNullOrBlank()) {
            HorizontalDivider(color = C.Divider)
            AccountRow("Plan", account.planType)
        }
    }
}

@Composable
private fun AccountRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, color = C.Muted, fontSize = 13.sp)
        Text(
            value,
            color = C.Text,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun RateLimitCard(limit: RateLimitInfo, nowSec: Long) {
    val title = limit.limitName?.takeIf { it.isNotBlank() } ?: limit.limitId
    Section(title) {
        if (!limit.planType.isNullOrBlank() || !limit.ordinaryUsageAllowed || !limit.rateLimitReachedType.isNullOrBlank()) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                limit.planType?.takeIf { it.isNotBlank() }?.let { plan ->
                    Box(
                        Modifier
                            .clip(CircleShape)
                            .background(C.Surface2)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(plan, color = C.TextSoft, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                    }
                }
                if (!limit.ordinaryUsageAllowed || !limit.rateLimitReachedType.isNullOrBlank()) {
                    val warnLabel = limit.rateLimitReachedType?.takeIf { it.isNotBlank() } ?: "Limit reached"
                    Box(
                        Modifier
                            .clip(CircleShape)
                            .background(C.DelBg)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(warnLabel, color = C.Red, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }

        limit.primary?.let { win ->
            RateLimitWindowBlock(label = "Primary", window = win, nowSec = nowSec)
        }

        if (limit.primary != null && limit.secondary != null) {
            HorizontalDivider(color = C.Divider)
        }

        limit.secondary?.let { win ->
            RateLimitWindowBlock(label = "Secondary", window = win, nowSec = nowSec)
        }

        if (limit.hasCredits || limit.unlimitedCredits || !limit.creditBalance.isNullOrBlank()) {
            HorizontalDivider(color = C.Divider)
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(C.Surface)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Credits", color = C.Muted, fontSize = 13.sp)
                val creditText = when {
                    limit.unlimitedCredits -> "Unlimited"
                    !limit.creditBalance.isNullOrBlank() -> limit.creditBalance
                    else -> "Active"
                }
                Text(
                    creditText,
                    color = if (limit.unlimitedCredits) C.Green else C.Text,
                    fontFamily = Mono,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun RateLimitWindowBlock(label: String, window: RateLimitWindow, nowSec: Long) {
    val pct = window.usedPercent.coerceIn(0, 100)
    val barColor = when {
        pct >= 95 -> C.Red
        pct >= 75 -> C.Amber
        else -> C.Green
    }
    val durationLabel = formatWindowDuration(window.windowDurationMins)
    val titleText = if (durationLabel.isNotBlank()) "$label ($durationLabel)" else label

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(titleText, color = C.TextSoft, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
            Text(
                "$pct% used",
                color = barColor,
                fontFamily = Mono,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }

        Box(
            Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(CircleShape)
                .background(C.Surface2)
                .border(0.5.dp, C.Border, CircleShape),
        ) {
            if (pct > 0) {
                Box(
                    Modifier
                        .fillMaxWidth(pct / 100f)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(barColor),
                )
            }
        }

        window.resetsAtEpochSec?.let { resetsAt ->
            Text(
                formatResetCountdown(resetsAt, nowSec),
                color = C.Muted,
                fontSize = 12.sp,
            )
        }
    }
}

private fun formatWindowDuration(mins: Int): String {
    if (mins <= 0) return ""
    val days = mins / (24 * 60)
    val remAfterDays = mins % (24 * 60)
    val hours = remAfterDays / 60
    val remMins = remAfterDays % 60
    return when {
        days > 0 && hours == 0 && remMins == 0 -> "${days}d"
        days > 0 && hours > 0 -> "${days}d ${hours}h"
        days > 0 -> "${days}d"
        mins >= 60 && remMins == 0 -> "${mins / 60}h"
        mins >= 60 -> "${mins / 60}h ${remMins}m"
        else -> "${mins}m"
    }
}

private fun formatResetCountdown(resetsAtEpochSec: Long, nowSec: Long): String {
    val rem = resetsAtEpochSec - nowSec
    if (rem <= 0L) return "Resets soon"
    val days = rem / 86_400L
    val hours = (rem % 86_400L) / 3600L
    val mins = (rem % 3600L) / 60L
    return when {
        days > 0 -> "Resets in ${days}d ${hours}h"
        hours > 0 -> "Resets in ${hours}h ${mins}m"
        mins > 0 -> "Resets in ${mins}m"
        else -> "Resets in <1m"
    }
}
