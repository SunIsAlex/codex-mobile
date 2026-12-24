package app.codexmobile.data

import app.codexmobile.data.CodexParser.arr
import app.codexmobile.data.CodexParser.obj
import app.codexmobile.data.CodexParser.str
import kotlinx.serialization.json.JsonObject

data class DiffLine(
    val type: Type,
    val oldLine: Int?,
    val newLine: Int?,
    val text: String,
) {
    enum class Type { Context, Add, Remove, Hunk }
}

data class DiffFile(
    val path: String,
    val additions: Int,
    val deletions: Int,
    val lines: List<DiffLine>,
)

object DiffParser {
    private val hunkRegex = Regex("""^@@ -(\d+)(?:,\d+)? \+(\d+)(?:,\d+)? @@(.*)$""")

    fun parseUnifiedDiff(rawDiff: String): List<DiffFile> {
        if (rawDiff.isBlank()) return emptyList()
        val files = mutableListOf<DiffFile>()
        var currentPath: String? = null
        var lines = mutableListOf<DiffLine>()
        var adds = 0
        var dels = 0
        var oldNum = 0
        var newNum = 0

        fun flush() {
            val p = currentPath ?: return
            files += DiffFile(p, adds, dels, lines)
            currentPath = null
            lines = mutableListOf()
            adds = 0
            dels = 0
        }

        for (line in rawDiff.lineSequence()) {
            when {
                line.startsWith("diff --git ") -> {
                    flush()
                    val parts = line.removePrefix("diff --git ").split(" ")
                    currentPath = parts.lastOrNull()?.removePrefix("b/") ?: "changes"
                }
                line.startsWith("+++ ") -> {
                    val p = line.removePrefix("+++ ").trim().removePrefix("b/")
                    if (p != "/dev/null" && p.isNotBlank()) {
                        if (currentPath == null) currentPath = p else currentPath = p
                    }
                }
                line.startsWith("--- ") || line.startsWith("index ") || line.startsWith("new file") || line.startsWith("deleted file") -> {
                    // Header metadata; skip
                }
                line.startsWith("@@ ") -> {
                    if (currentPath == null) currentPath = "diff"
                    val m = hunkRegex.find(line)
                    if (m != null) {
                        oldNum = m.groupValues[1].toIntOrNull() ?: 1
                        newNum = m.groupValues[2].toIntOrNull() ?: 1
                    }
                    lines += DiffLine(DiffLine.Type.Hunk, null, null, line)
                }
                line.startsWith("+") && !line.startsWith("+++") -> {
                    if (currentPath == null) currentPath = "diff"
                    adds++
                    lines += DiffLine(DiffLine.Type.Add, null, newNum++, line.drop(1))
                }
                line.startsWith("-") && !line.startsWith("---") -> {
                    if (currentPath == null) currentPath = "diff"
                    dels++
                    lines += DiffLine(DiffLine.Type.Remove, oldNum++, null, line.drop(1))
                }
                line.startsWith(" ") -> {
                    if (currentPath == null) currentPath = "diff"
                    lines += DiffLine(DiffLine.Type.Context, oldNum++, newNum++, line.drop(1))
                }
                line.startsWith("\\ No newline") -> {
                    lines += DiffLine(DiffLine.Type.Hunk, null, null, line)
                }
            }
        }
        flush()
        return files
    }
}

/**
 * Pure, immutable state reducer for Codex `app-server` thread & item streaming notifications.
 */
object CodexReducer {
    private const val MAX_OUTPUT_CHARS = 250_000

    fun hydrateThread(existing: ThreadState?, threadObj: JsonObject, archived: Boolean = false): ThreadState {
        val parsedSummary = CodexParser.parseThreadSummary(threadObj, archived)
            ?: existing?.summary
            ?: ThreadSummary(id = threadObj.str("id").orEmpty(), title = "", preview = "", cwd = "")
        val turnsJson = threadObj.arr("turns")
        if (turnsJson == null) {
            return (existing ?: ThreadState(parsedSummary)).copy(summary = parsedSummary)
        }
        val turns = mutableListOf<TurnData>()
        val itemsById = LinkedHashMap<String, ThreadItemData>()
        val itemOrder = mutableListOf<String>()
        var activeTurn: String? = null
        var lastDiff = existing?.latestDiff.orEmpty()

        for (tEl in turnsJson) {
            val to = tEl as? JsonObject ?: continue
            val turn = CodexParser.parseTurn(to)
            turns += turn
            if (turn.status == "inProgress" || turn.status == "running") {
                activeTurn = turn.id
            }
            val items = to.arr("items").orEmpty()
            for (iEl in items) {
                val io = iEl as? JsonObject ?: continue
                val item = CodexParser.parseItem(io, turn.id)
                if (!itemsById.containsKey(item.id)) {
                    itemOrder += item.id
                }
                itemsById[item.id] = item
                if (item.type == "fileChange" && item.fileChanges.isNotEmpty()) {
                    val combined = item.fileChanges.mapNotNull { fc ->
                        fc.diff.takeIf { it.isNotBlank() }?.let { d ->
                            if (d.startsWith("diff --git") || d.startsWith("--- ")) d
                            else "--- a/${fc.path}\n+++ b/${fc.path}\n$d"
                        }
                    }.joinToString("\n")
                    if (combined.isNotBlank()) lastDiff = combined
                }
            }
        }

        return (existing ?: ThreadState(parsedSummary)).copy(
            summary = parsedSummary,
            turns = turns,
            itemsById = itemsById,
            itemOrder = itemOrder,
            latestDiff = lastDiff,
            activeTurnId = activeTurn,
            loaded = true,
        )
    }

    fun applyNotification(state: ThreadState, method: String, params: JsonObject): ThreadState {
        return when (method) {
            "thread/settings/updated" -> params.obj("threadSettings")?.let { state.withPermissions(it) } ?: state
            "turn/started" -> {
                val turnObj = params.obj("turn")
                val turn = turnObj?.let { CodexParser.parseTurn(it) }
                    ?: TurnData(id = params.str("turnId").orEmpty(), status = "inProgress")
                val updatedTurns = state.turns.filterNot { it.id == turn.id } + turn
                state.copy(
                    summary = state.summary.copy(statusType = "active"),
                    turns = updatedTurns,
                    activeTurnId = turn.id.ifBlank { state.activeTurnId },
                )
            }
            "turn/completed" -> {
                val turnObj = params.obj("turn")
                val turn = turnObj?.let { CodexParser.parseTurn(it) }
                    ?: TurnData(id = params.str("turnId").orEmpty(), status = "completed")
                val updatedTurns = if (turn.id.isNotBlank()) {
                    state.turns.filterNot { it.id == turn.id } + turn
                } else state.turns
                state.copy(
                    summary = state.summary.copy(
                        statusType = "idle",
                        updatedAtSec = System.currentTimeMillis() / 1000L,
                    ),
                    turns = updatedTurns,
                    activeTurnId = if (state.activeTurnId == turn.id || turn.id.isBlank()) null else state.activeTurnId,
                )
            }
            "turn/diff/updated" -> {
                val diff = params.str("diff").orEmpty()
                state.copy(latestDiff = diff)
            }
            "turn/plan/updated" -> {
                val explanation = params.str("explanation")
                val steps = params.arr("plan")?.mapNotNull { el ->
                    val o = el as? JsonObject ?: return@mapNotNull null
                    val s = o.str("step") ?: return@mapNotNull null
                    PlanStep(s, o.str("status") ?: "pending")
                }.orEmpty()
                state.copy(planSteps = steps, planExplanation = explanation)
            }
            "thread/status/changed" -> {
                val st = params.obj("status")?.str("type") ?: params.str("status") ?: state.summary.statusType
                state.copy(
                    summary = state.summary.copy(statusType = st),
                    activeTurnId = if (st == "idle" || st == "notLoaded") null else state.activeTurnId,
                )
            }
            "thread/name/updated" -> {
                val name = params.str("threadName") ?: params.str("name").orEmpty()
                state.copy(summary = state.summary.copy(title = name))
            }
            "thread/tokenUsage/updated" -> {
                val usageObj = params.obj("tokenUsage") ?: return state
                state.copy(tokenUsage = CodexParser.parseTokenUsage(usageObj))
            }
            "item/started", "item/completed" -> {
                val itemObj = params.obj("item") ?: return state
                val turnId = params.str("turnId").orEmpty()
                val parsed = CodexParser.parseItem(itemObj, turnId)
                val existing = state.itemsById[parsed.id]
                // Merge carefully so completed snapshot wins while preserving streamed output if omitted
                val merged = if (existing != null && method == "item/completed") {
                    parsed.copy(
                        text = parsed.text.ifEmpty { existing.text },
                        reasoningSummary = parsed.reasoningSummary.ifEmpty { existing.reasoningSummary },
                        reasoningText = parsed.reasoningText.ifEmpty { existing.reasoningText },
                        commandOutput = parsed.commandOutput.ifEmpty { existing.commandOutput },
                    )
                } else if (existing != null) {
                    parsed.copy(
                        text = parsed.text.ifEmpty { existing.text },
                        commandOutput = parsed.commandOutput.ifEmpty { existing.commandOutput },
                    )
                } else {
                    parsed
                }
                val newOrder = if (state.itemsById.containsKey(merged.id)) state.itemOrder else state.itemOrder + merged.id
                val nextSummary = if (merged.type == "userMessage" && state.summary.preview.isBlank() && merged.text.isNotBlank()) {
                    state.summary.copy(preview = merged.text.take(120))
                } else {
                    state.summary
                }
                val nextDiff = if (merged.type == "fileChange" && merged.fileChanges.isNotEmpty() && state.latestDiff.isBlank()) {
                    merged.fileChanges.mapNotNull { fc ->
                        fc.diff.takeIf { it.isNotBlank() }?.let { d ->
                            if (d.startsWith("diff --git") || d.startsWith("--- ")) d
                            else "--- a/${fc.path}\n+++ b/${fc.path}\n$d"
                        }
                    }.joinToString("\n").ifBlank { state.latestDiff }
                } else {
                    state.latestDiff
                }
                state.copy(
                    summary = nextSummary,
                    itemsById = state.itemsById + (merged.id to merged),
                    itemOrder = newOrder,
                    latestDiff = nextDiff,
                )
            }
            "item/agentMessage/delta" -> {
                val itemId = params.str("itemId") ?: return state
                val delta = params.str("delta").orEmpty()
                val turnId = params.str("turnId").orEmpty()
                upsertItem(state, itemId, "agentMessage", turnId) { cur ->
                    cur.copy(text = cur.text + delta)
                }
            }
            "item/plan/delta" -> {
                val itemId = params.str("itemId") ?: return state
                val delta = params.str("delta").orEmpty()
                val turnId = params.str("turnId").orEmpty()
                upsertItem(state, itemId, "plan", turnId) { cur ->
                    cur.copy(text = cur.text + delta)
                }
            }
            "item/reasoning/summaryTextDelta" -> {
                val itemId = params.str("itemId") ?: return state
                val delta = params.str("delta").orEmpty()
                val turnId = params.str("turnId").orEmpty()
                upsertItem(state, itemId, "reasoning", turnId) { cur ->
                    cur.copy(reasoningSummary = cur.reasoningSummary + delta)
                }
            }
            "item/reasoning/summaryPartAdded" -> {
                val itemId = params.str("itemId") ?: return state
                val turnId = params.str("turnId").orEmpty()
                upsertItem(state, itemId, "reasoning", turnId) { cur ->
                    if (cur.reasoningSummary.isNotEmpty() && !cur.reasoningSummary.endsWith("\n")) {
                        cur.copy(reasoningSummary = cur.reasoningSummary + "\n")
                    } else cur
                }
            }
            "item/reasoning/textDelta" -> {
                val itemId = params.str("itemId") ?: return state
                val delta = params.str("delta").orEmpty()
                val turnId = params.str("turnId").orEmpty()
                upsertItem(state, itemId, "reasoning", turnId) { cur ->
                    cur.copy(reasoningText = cur.reasoningText + delta)
                }
            }
            "item/commandExecution/outputDelta" -> {
                val itemId = params.str("itemId") ?: return state
                val delta = params.str("delta").orEmpty()
                val turnId = params.str("turnId").orEmpty()
                upsertItem(state, itemId, "commandExecution", turnId) { cur ->
                    val next = (cur.commandOutput + delta).let {
                        if (it.length > MAX_OUTPUT_CHARS) it.takeLast(MAX_OUTPUT_CHARS) else it
                    }
                    cur.copy(commandOutput = next)
                }
            }
            "item/fileChange/outputDelta" -> {
                val itemId = params.str("itemId") ?: return state
                val delta = params.str("delta").orEmpty()
                val turnId = params.str("turnId").orEmpty()
                upsertItem(state, itemId, "fileChange", turnId) { cur ->
                    cur.copy(text = cur.text + delta)
                }
            }
            else -> state
        }
    }

    private fun upsertItem(
        state: ThreadState,
        itemId: String,
        defaultType: String,
        turnId: String,
        transform: (ThreadItemData) -> ThreadItemData,
    ): ThreadState {
        val existing = state.itemsById[itemId]
        val base = existing ?: ThreadItemData(id = itemId, turnId = turnId, type = defaultType)
        val updated = transform(base)
        val order = if (existing != null) state.itemOrder else state.itemOrder + itemId
        return state.copy(
            itemsById = state.itemsById + (itemId to updated),
            itemOrder = order,
        )
    }
}
