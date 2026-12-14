package app.codexmobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.codexmobile.R
import app.codexmobile.data.DiffFile
import app.codexmobile.data.DiffLine
import app.codexmobile.data.DiffParser

@Composable
fun DiffScreen(title: String, rawDiff: String, onBack: () -> Unit) {
    val files = remember(rawDiff) { DiffParser.parseUnifiedDiff(rawDiff) }
    val collapsed = remember(rawDiff) { mutableStateMapOf<Int, Boolean>() }
    val totalAdditions = remember(files) { files.sumOf { it.additions } }
    val totalDeletions = remember(files) { files.sumOf { it.deletions } }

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
                    title.ifBlank { "Diff" },
                    color = C.Text,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        },
    ) { innerPadding ->
        if (rawDiff.isBlank() || files.isEmpty()) {
            EmptyState(
                title = "No changes",
                subtitle = "There are no unified diff hunks to display.",
                icon = R.drawable.ic_diff,
                modifier = Modifier
                    .padding(innerPadding)
                    .navigationBarsPadding(),
            )
        } else {
            LazyColumn(
                Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .navigationBarsPadding(),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "summary") {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(C.Card)
                            .border(1.dp, C.Border, RoundedCornerShape(14.dp))
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        val fileCountText = "${files.size} file${if (files.size == 1) "" else "s"} changed"
                        Text(
                            fileCountText,
                            color = C.Text,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        DeltaText(added = totalAdditions, removed = totalDeletions)
                    }
                }

                itemsIndexed(files, key = { idx, file -> "$idx:${file.path}" }) { idx, file ->
                    val isExpanded = collapsed[idx] != true
                    DiffFileCard(
                        file = file,
                        expanded = isExpanded,
                        onToggle = { collapsed[idx] = isExpanded },
                    )
                }
            }
        }
    }
}

@Composable
private fun DiffFileCard(
    file: DiffFile,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(C.Card)
            .border(1.dp, C.Border, RoundedCornerShape(14.dp)),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle)
                .padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CodexIcon(
                if (expanded) R.drawable.ic_chevron_down else R.drawable.ic_chevron_right,
                tint = C.Muted,
                size = 16.dp,
            )
            Text(
                file.path,
                color = C.Text,
                fontFamily = Mono,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            DeltaText(added = file.additions, removed = file.deletions)
        }

        if (expanded && file.lines.isNotEmpty()) {
            BoxWithConstraints(
                Modifier
                    .fillMaxWidth()
                    .background(C.Code)
                    .border(0.5.dp, C.Divider),
            ) {
                val minWidth = maxWidth
                val hScroll = rememberScrollState()
                Column(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(hScroll)
                        .widthIn(min = minWidth)
                        .width(IntrinsicSize.Max)
                        .padding(vertical = 4.dp),
                ) {
                    file.lines.forEach { line ->
                        DiffLineRow(line)
                    }
                }
            }
        }
    }
}

@Composable
private fun DiffLineRow(line: DiffLine) {
    val bg: Color
    val textColor: Color
    val marker: String
    val markerColor: Color

    when (line.type) {
        DiffLine.Type.Add -> {
            bg = C.AddBg
            textColor = C.AddText
            marker = "+"
            markerColor = C.AddMark
        }
        DiffLine.Type.Remove -> {
            bg = C.DelBg
            textColor = C.DelText
            marker = "-"
            markerColor = C.DelMark
        }
        DiffLine.Type.Hunk -> {
            bg = C.HunkBg
            textColor = C.Muted
            marker = "@"
            markerColor = C.ContextMark
        }
        DiffLine.Type.Context -> {
            bg = Color.Transparent
            textColor = C.TextSoft
            marker = " "
            markerColor = C.ContextMark
        }
    }

    Row(
        Modifier
            .fillMaxWidth()
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 1.5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            line.oldLine?.toString().orEmpty(),
            color = C.Faint,
            fontFamily = Mono,
            fontSize = 11.sp,
            textAlign = TextAlign.End,
            modifier = Modifier.width(34.dp),
        )
        Text(
            line.newLine?.toString().orEmpty(),
            color = C.Faint,
            fontFamily = Mono,
            fontSize = 11.sp,
            textAlign = TextAlign.End,
            modifier = Modifier
                .padding(start = 4.dp, end = 8.dp)
                .width(34.dp),
        )
        Text(
            if (line.type == DiffLine.Type.Hunk) "" else marker,
            color = markerColor,
            fontFamily = Mono,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.width(12.dp),
        )
        Text(
            line.text,
            color = textColor,
            fontFamily = Mono,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            softWrap = false,
        )
    }
}
