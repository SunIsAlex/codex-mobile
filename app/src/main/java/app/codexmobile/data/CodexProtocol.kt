package app.codexmobile.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

val codexJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
    explicitNulls = false
}

enum class ConnectionStatus {
    Disconnected,
    Connecting,
    Initializing,
    Ready,
    Reconnecting,
}

data class AccountInfo(
    val type: String = "unknown",
    val email: String? = null,
    val planType: String? = null,
    val requiresOpenaiAuth: Boolean = false,
)

data class RateLimitWindow(
    val usedPercent: Int = 0,
    val windowDurationMins: Int = 0,
    val resetsAtEpochSec: Long? = null,
)

data class RateLimitInfo(
    val limitId: String = "codex",
    val limitName: String? = null,
    val planType: String? = null,
    val primary: RateLimitWindow? = null,
    val secondary: RateLimitWindow? = null,
    val hasCredits: Boolean = false,
    val unlimitedCredits: Boolean = false,
    val creditBalance: String? = null,
    val ordinaryUsageAllowed: Boolean = true,
    val rateLimitReachedType: String? = null,
)

data class ReasoningEffortOption(
    val effort: String,
    val description: String = "",
)

data class ModelInfo(
    val id: String,
    val model: String,
    val displayName: String,
    val description: String = "",
    val hidden: Boolean = false,
    val isDefault: Boolean = false,
    val defaultReasoningEffort: String = "medium",
    val supportedReasoningEfforts: List<ReasoningEffortOption> = emptyList(),
    val supportsImages: Boolean = true,
)

data class SkillInfo(
    val name: String,
    val description: String = "",
    val path: String = "",
    val scope: String = "user",
    val enabled: Boolean = true,
)

data class TokenUsageSummary(
    val totalTokens: Long = 0,
    val inputTokens: Long = 0,
    val cachedInputTokens: Long = 0,
    val outputTokens: Long = 0,
    val reasoningTokens: Long = 0,
    val contextWindow: Long? = null,
)

data class ThreadSummary(
    val id: String,
    val title: String,
    val preview: String,
    val cwd: String,
    val model: String? = null,
    val reasoningEffort: String? = null,
    val statusType: String = "notLoaded",
    val createdAtSec: Long = 0L,
    val updatedAtSec: Long = 0L,
    val archived: Boolean = false,
    val forkedFromId: String? = null,
    val parentThreadId: String? = null,
    val gitBranch: String? = null,
) {
    val isRunning: Boolean
        get() = statusType == "active" || statusType == "running" || statusType == "inProgress"

    val displayTitle: String
        get() = title.ifBlank { preview.lineSequence().firstOrNull()?.take(80).orEmpty() }.ifBlank { "New thread" }
}

data class FileChangeEntry(
    val path: String,
    val kind: String = "modify",
    val diff: String = "",
)

data class PlanStep(
    val step: String,
    val status: String = "pending",
)

data class ThreadItemData(
    val id: String,
    val turnId: String = "",
    val type: String,
    val text: String = "",
    val phase: String? = null,
    val reasoningSummary: String = "",
    val reasoningText: String = "",
    val command: String = "",
    val cwd: String = "",
    val commandOutput: String = "",
    val exitCode: Int? = null,
    val durationMs: Long? = null,
    val status: String = "",
    val fileChanges: List<FileChangeEntry> = emptyList(),
    val serverName: String = "",
    val toolName: String = "",
    val toolArgs: String = "",
    val toolResult: String = "",
    val toolError: String? = null,
    val searchQuery: String = "",
    val imagePaths: List<String> = emptyList(),
    val rawJson: String = "",
)

data class TurnData(
    val id: String,
    val status: String = "inProgress",
    val error: String? = null,
    val startedAt: Long? = null,
    val completedAt: Long? = null,
    val durationMs: Long? = null,
)

data class ThreadState(
    val summary: ThreadSummary,
    val turns: List<TurnData> = emptyList(),
    val itemsById: Map<String, ThreadItemData> = emptyMap(),
    val itemOrder: List<String> = emptyList(),
    val latestDiff: String = "",
    val planSteps: List<PlanStep> = emptyList(),
    val planExplanation: String? = null,
    val tokenUsage: TokenUsageSummary? = null,
    val activeTurnId: String? = null,
    val loaded: Boolean = false,
    val sandboxMode: String? = null,
    val approvalPolicy: String? = null,
) {
    val orderedItems: List<ThreadItemData>
        get() = itemOrder.mapNotNull { itemsById[it] }

    val isRunning: Boolean
        get() = activeTurnId != null || summary.isRunning
}

enum class InteractionKind {
    CommandApproval,
    FileChangeApproval,
    PermissionsApproval,
    UserInput,
    McpElicitation,
}

data class UserInputQuestionOption(
    val label: String,
    val description: String = "",
)

data class UserInputQuestion(
    val id: String,
    val header: String = "",
    val question: String,
    val isOther: Boolean = false,
    val isSecret: Boolean = false,
    val options: List<UserInputQuestionOption> = emptyList(),
)

data class PendingInteraction(
    val requestId: String,
    val rpcIdRaw: JsonElement,
    val method: String,
    val kind: InteractionKind,
    val threadId: String,
    val turnId: String = "",
    val itemId: String = "",
    val title: String,
    val subtitle: String = "",
    val command: String? = null,
    val cwd: String? = null,
    val reason: String? = null,
    val grantRoot: String? = null,
    val questions: List<UserInputQuestion> = emptyList(),
    val rawParams: JsonObject = JsonObject(emptyMap()),
    val createdAtMs: Long = System.currentTimeMillis(),
)

data class FsEntry(
    val name: String,
    val fullPath: String,
    val isDirectory: Boolean,
    val isFile: Boolean,
)

data class FuzzySearchMatch(
    val root: String,
    val path: String,
    val fileName: String,
    val score: Int = 0,
)

data class TerminalTabState(
    val processId: String,
    val title: String,
    val cwd: String,
    val running: Boolean = true,
    val exitCode: Int? = null,
    val outputChunks: List<String> = emptyList(),
)

object CodexParser {
    fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
    fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
    fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
    fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
    fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray

    fun parseAccount(result: JsonObject): AccountInfo {
        val acc = result.obj("account")
        return AccountInfo(
            type = acc?.str("type") ?: "none",
            email = acc?.str("email"),
            planType = acc?.str("planType"),
            requiresOpenaiAuth = result.bool("requiresOpenaiAuth") ?: false,
        )
    }

    fun parseRateLimits(result: JsonObject): List<RateLimitInfo> {
        val ordinary = result.bool("ordinaryUsageAllowed") ?: true
        val out = mutableListOf<RateLimitInfo>()
        val byId = result.obj("rateLimitsByLimitId")
        if (byId != null && byId.isNotEmpty()) {
            for ((_, el) in byId) {
                val snap = el as? JsonObject ?: continue
                out += parseRateLimitSnapshot(snap, ordinary)
            }
        } else {
            result.obj("rateLimits")?.let { out += parseRateLimitSnapshot(it, ordinary) }
        }
        return out
    }

    fun parseRateLimitSnapshot(snap: JsonObject, ordinary: Boolean = true): RateLimitInfo {
        fun parseWindow(o: JsonObject?): RateLimitWindow? {
            if (o == null) return null
            return RateLimitWindow(
                usedPercent = o.int("usedPercent") ?: 0,
                windowDurationMins = o.int("windowDurationMins") ?: 0,
                resetsAtEpochSec = o.long("resetsAt"),
            )
        }
        val credits = snap.obj("credits")
        return RateLimitInfo(
            limitId = snap.str("limitId") ?: "codex",
            limitName = snap.str("limitName"),
            planType = snap.str("planType"),
            primary = parseWindow(snap.obj("primary")),
            secondary = parseWindow(snap.obj("secondary")),
            hasCredits = credits?.bool("hasCredits") ?: false,
            unlimitedCredits = credits?.bool("unlimited") ?: false,
            creditBalance = credits?.str("balance"),
            ordinaryUsageAllowed = ordinary,
            rateLimitReachedType = snap.str("rateLimitReachedType"),
        )
    }

    fun parseModels(result: JsonObject): List<ModelInfo> {
        val data = result.arr("data") ?: return emptyList()
        return data.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val id = o.str("id") ?: o.str("model") ?: return@mapNotNull null
            val efforts = o.arr("supportedReasoningEfforts")?.mapNotNull { e ->
                val eo = e as? JsonObject ?: return@mapNotNull null
                val eff = eo.str("reasoningEffort") ?: return@mapNotNull null
                ReasoningEffortOption(eff, eo.str("description").orEmpty())
            }.orEmpty()
            val mods = o.arr("inputModalities")?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
            ModelInfo(
                id = id,
                model = o.str("model") ?: id,
                displayName = o.str("displayName") ?: id,
                description = o.str("description").orEmpty(),
                hidden = o.bool("hidden") ?: false,
                isDefault = o.bool("isDefault") ?: false,
                defaultReasoningEffort = o.str("defaultReasoningEffort") ?: "medium",
                supportedReasoningEfforts = efforts,
                supportsImages = mods.isEmpty() || mods.contains("image"),
            )
        }
    }

    fun parseSkills(result: JsonObject): List<SkillInfo> {
        val groups = result.arr("data") ?: return emptyList()
        val seen = LinkedHashMap<String, SkillInfo>()
        for (g in groups) {
            val go = g as? JsonObject ?: continue
            val skills = go.arr("skills") ?: continue
            for (s in skills) {
                val so = s as? JsonObject ?: continue
                val name = so.str("name") ?: continue
                if (so.bool("enabled") == false) continue
                seen.putIfAbsent(
                    name,
                    SkillInfo(
                        name = name,
                        description = so.str("description").orEmpty(),
                        path = so.str("path").orEmpty(),
                        scope = so.str("scope") ?: "user",
                        enabled = true,
                    ),
                )
            }
        }
        return seen.values.toList()
    }

    fun parseThreadSummary(o: JsonObject, archived: Boolean = false): ThreadSummary? {
        val id = o.str("id") ?: return null
        val statusObj = o.obj("status")
        val statusType = statusObj?.str("type") ?: o.str("status") ?: "notLoaded"
        val gitBranch = o.obj("gitInfo")?.str("branch")
        return ThreadSummary(
            id = id,
            title = o.str("name").orEmpty(),
            preview = o.str("preview").orEmpty(),
            cwd = o.str("cwd").orEmpty(),
            model = o.str("model"),
            reasoningEffort = o.str("reasoningEffort"),
            statusType = statusType,
            createdAtSec = o.long("createdAt") ?: 0L,
            updatedAtSec = o.long("recencyAt") ?: o.long("updatedAt") ?: o.long("createdAt") ?: 0L,
            archived = archived,
            forkedFromId = o.str("forkedFromId"),
            parentThreadId = o.str("parentThreadId"),
            gitBranch = gitBranch,
        )
    }

    fun parseTurn(o: JsonObject): TurnData {
        val errEl = o["error"]
        val errText = when (errEl) {
            is JsonPrimitive -> errEl.contentOrNull
            is JsonObject -> errEl.str("message") ?: errEl.toString()
            else -> null
        }
        return TurnData(
            id = o.str("id").orEmpty(),
            status = o.str("status") ?: "completed",
            error = errText,
            startedAt = o.long("startedAt"),
            completedAt = o.long("completedAt"),
            durationMs = o.long("durationMs"),
        )
    }

    fun parseItem(o: JsonObject, turnId: String = ""): ThreadItemData {
        val id = o.str("id") ?: "item-${System.nanoTime()}"
        val type = o.str("type") ?: "unknown"
        return when (type) {
            "userMessage" -> {
                val parts = o.arr("content").orEmpty()
                val sb = StringBuilder()
                val imgs = mutableListOf<String>()
                for (p in parts) {
                    val po = p as? JsonObject ?: continue
                    when (po.str("type")) {
                        "text" -> {
                            val t = po.str("text").orEmpty()
                            if (t.isNotEmpty()) {
                                if (sb.isNotEmpty()) sb.append("\n")
                                sb.append(t)
                            }
                        }
                        "localImage" -> po.str("path")?.let { imgs += it }
                        "skill" -> po.str("name")?.let {
                            if (sb.isNotEmpty()) sb.append(" ")
                            sb.append("$$it")
                        }
                        "mention" -> po.str("name")?.let {
                            if (sb.isNotEmpty()) sb.append(" ")
                            sb.append("@$it")
                        }
                    }
                }
                ThreadItemData(id = id, turnId = turnId, type = type, text = sb.toString(), imagePaths = imgs)
            }
            "agentMessage" -> ThreadItemData(
                id = id,
                turnId = turnId,
                type = type,
                text = o.str("text").orEmpty(),
                phase = o.str("phase"),
            )
            "plan" -> ThreadItemData(
                id = id,
                turnId = turnId,
                type = type,
                text = o.str("text").orEmpty(),
            )
            "reasoning" -> {
                val sum = o.arr("summary")?.mapNotNull { it.jsonPrimitive.contentOrNull }?.joinToString("\n").orEmpty()
                val content = o.arr("content")?.mapNotNull { it.jsonPrimitive.contentOrNull }?.joinToString("\n").orEmpty()
                ThreadItemData(
                    id = id,
                    turnId = turnId,
                    type = type,
                    reasoningSummary = sum,
                    reasoningText = content,
                )
            }
            "commandExecution" -> ThreadItemData(
                id = id,
                turnId = turnId,
                type = type,
                command = o.str("command").orEmpty(),
                cwd = o.str("cwd").orEmpty(),
                commandOutput = o.str("aggregatedOutput").orEmpty(),
                exitCode = o.int("exitCode"),
                durationMs = o.long("durationMs"),
                status = o.str("status").orEmpty(),
            )
            "fileChange" -> {
                val changes = o.arr("changes")?.mapNotNull { c ->
                    val co = c as? JsonObject ?: return@mapNotNull null
                    val path = co.str("path") ?: return@mapNotNull null
                    val kindEl = co["kind"]
                    val kind = when (kindEl) {
                        is JsonPrimitive -> kindEl.contentOrNull ?: "modify"
                        is JsonObject -> kindEl.str("type") ?: "modify"
                        else -> "modify"
                    }
                    FileChangeEntry(path = path, kind = kind, diff = co.str("diff").orEmpty())
                }.orEmpty()
                ThreadItemData(
                    id = id,
                    turnId = turnId,
                    type = type,
                    status = o.str("status").orEmpty(),
                    fileChanges = changes,
                )
            }
            "mcpToolCall" -> {
                val errEl = o["error"]
                val errStr = when (errEl) {
                    is JsonPrimitive -> errEl.contentOrNull
                    is JsonObject -> errEl.str("message") ?: errEl.toString()
                    else -> null
                }
                ThreadItemData(
                    id = id,
                    turnId = turnId,
                    type = type,
                    serverName = o.str("server").orEmpty(),
                    toolName = o.str("tool").orEmpty(),
                    toolArgs = o["arguments"]?.takeUnless { it is JsonNull }?.toString().orEmpty(),
                    toolResult = o["result"]?.takeUnless { it is JsonNull }?.toString().orEmpty(),
                    toolError = errStr,
                    status = o.str("status").orEmpty(),
                    durationMs = o.long("durationMs"),
                )
            }
            "dynamicToolCall" -> ThreadItemData(
                id = id,
                turnId = turnId,
                type = type,
                serverName = o.str("namespace").orEmpty(),
                toolName = o.str("tool").orEmpty(),
                toolArgs = o["arguments"]?.takeUnless { it is JsonNull }?.toString().orEmpty(),
                toolResult = o["contentItems"]?.takeUnless { it is JsonNull }?.toString().orEmpty(),
                status = o.str("status").orEmpty(),
                durationMs = o.long("durationMs"),
            )
            "webSearch" -> ThreadItemData(
                id = id,
                turnId = turnId,
                type = type,
                searchQuery = o.str("query").orEmpty(),
                text = o.str("query").orEmpty(),
            )
            "imageView" -> ThreadItemData(
                id = id,
                turnId = turnId,
                type = type,
                imagePaths = listOfNotNull(o.str("path")),
            )
            "imageGeneration" -> ThreadItemData(
                id = id,
                turnId = turnId,
                type = type,
                text = o.str("revisedPrompt").orEmpty(),
                status = o.str("status").orEmpty(),
                imagePaths = listOfNotNull(o.str("savedPath")),
            )
            "collabAgentToolCall" -> ThreadItemData(
                id = id,
                turnId = turnId,
                type = type,
                toolName = o.str("tool").orEmpty(),
                text = o.str("prompt").orEmpty(),
                status = o.str("status").orEmpty(),
            )
            "contextCompaction" -> ThreadItemData(
                id = id,
                turnId = turnId,
                type = type,
                text = "Context compacted",
            )
            else -> ThreadItemData(
                id = id,
                turnId = turnId,
                type = type,
                text = o.str("text") ?: o.str("review") ?: o.str("output") ?: "",
                rawJson = o.toString().take(2000),
            )
        }
    }

    fun parseTokenUsage(obj: JsonObject): TokenUsageSummary {
        val total = obj.obj("total") ?: obj.obj("last") ?: obj
        return TokenUsageSummary(
            totalTokens = total.long("totalTokens") ?: total.long("total_tokens") ?: 0L,
            inputTokens = total.long("inputTokens") ?: total.long("input_tokens") ?: 0L,
            cachedInputTokens = total.long("cachedInputTokens") ?: total.long("cached_input_tokens") ?: 0L,
            outputTokens = total.long("outputTokens") ?: total.long("output_tokens") ?: 0L,
            reasoningTokens = total.long("reasoningOutputTokens") ?: total.long("reasoning_output_tokens") ?: 0L,
            contextWindow = obj.long("modelContextWindow") ?: obj.long("model_context_window"),
        )
    }

    fun parseServerRequest(idEl: JsonElement, method: String, params: JsonObject): PendingInteraction {
        val reqIdStr = when (idEl) {
            is JsonPrimitive -> idEl.content
            else -> idEl.toString()
        }
        val threadId = params.str("threadId") ?: params.str("conversationId").orEmpty()
        val turnId = params.str("turnId").orEmpty()
        val itemId = params.str("itemId") ?: params.str("callId").orEmpty()
        return when (method) {
            "item/commandExecution/requestApproval", "execCommandApproval" -> {
                val cmd = params.str("command") ?: params.arr("command")?.joinToString(" ") {
                    it.jsonPrimitive.contentOrNull.orEmpty()
                }
                PendingInteraction(
                    requestId = reqIdStr,
                    rpcIdRaw = idEl,
                    method = method,
                    kind = InteractionKind.CommandApproval,
                    threadId = threadId,
                    turnId = turnId,
                    itemId = itemId,
                    title = "Approve command",
                    subtitle = cmd.orEmpty().ifBlank { "Run shell command" },
                    command = cmd,
                    cwd = params.str("cwd"),
                    reason = params.str("reason"),
                    rawParams = params,
                )
            }
            "item/fileChange/requestApproval", "applyPatchApproval" -> {
                PendingInteraction(
                    requestId = reqIdStr,
                    rpcIdRaw = idEl,
                    method = method,
                    kind = InteractionKind.FileChangeApproval,
                    threadId = threadId,
                    turnId = turnId,
                    itemId = itemId,
                    title = "Approve file changes",
                    subtitle = params.str("reason") ?: params.str("grantRoot") ?: "Modify workspace files",
                    reason = params.str("reason"),
                    grantRoot = params.str("grantRoot"),
                    rawParams = params,
                )
            }
            "item/permissions/requestApproval" -> {
                PendingInteraction(
                    requestId = reqIdStr,
                    rpcIdRaw = idEl,
                    method = method,
                    kind = InteractionKind.PermissionsApproval,
                    threadId = threadId,
                    turnId = turnId,
                    itemId = itemId,
                    title = "Approve extra permissions",
                    subtitle = params.str("reason") ?: "Additional workspace/network permissions requested",
                    reason = params.str("reason"),
                    rawParams = params,
                )
            }
            "item/tool/requestUserInput" -> {
                val questions = params.arr("questions")?.mapNotNull { q ->
                    val qo = q as? JsonObject ?: return@mapNotNull null
                    val qid = qo.str("id") ?: return@mapNotNull null
                    val opts = qo.arr("options")?.mapNotNull { op ->
                        val oo = op as? JsonObject ?: return@mapNotNull null
                        val lbl = oo.str("label") ?: return@mapNotNull null
                        UserInputQuestionOption(lbl, oo.str("description").orEmpty())
                    }.orEmpty()
                    UserInputQuestion(
                        id = qid,
                        header = qo.str("header").orEmpty(),
                        question = qo.str("question").orEmpty(),
                        isOther = qo.bool("isOther") ?: false,
                        isSecret = qo.bool("isSecret") ?: false,
                        options = opts,
                    )
                }.orEmpty()
                PendingInteraction(
                    requestId = reqIdStr,
                    rpcIdRaw = idEl,
                    method = method,
                    kind = InteractionKind.UserInput,
                    threadId = threadId,
                    turnId = turnId,
                    itemId = itemId,
                    title = questions.firstOrNull()?.header?.ifBlank { "Question from Codex" } ?: "Question from Codex",
                    subtitle = questions.firstOrNull()?.question.orEmpty(),
                    questions = questions,
                    rawParams = params,
                )
            }
            else -> PendingInteraction(
                requestId = reqIdStr,
                rpcIdRaw = idEl,
                method = method,
                kind = InteractionKind.McpElicitation,
                threadId = threadId,
                turnId = turnId,
                itemId = itemId,
                title = method.substringAfterLast('/'),
                subtitle = params.str("message") ?: params.str("reason") ?: "Action requested",
                rawParams = params,
            )
        }
    }
}

// Thread creation accepts a kebab-case preset. Turn overrides use a tagged object.
private val sandboxTypes = mapOf(
    "workspace-write" to "workspaceWrite",
    "read-only" to "readOnly",
    "danger-full-access" to "dangerFullAccess",
)

internal fun ThreadState.withPermissions(response: JsonObject): ThreadState {
    val policy = (response["sandboxPolicy"] ?: response["sandbox"]) as? JsonObject
    val type = (policy?.get("type") as? JsonPrimitive)?.contentOrNull
    return copy(
        sandboxMode = sandboxTypes.entries.firstOrNull { it.value == type }?.key,
        approvalPolicy = (response["approvalPolicy"] as? JsonPrimitive)?.contentOrNull,
    )
}

internal fun turnStartParams(
    threadId: String,
    input: JsonArray,
    model: String,
    effort: String,
    approvalPolicy: String,
    sandboxOverride: String?,
) = buildJsonObject {
    put("threadId", threadId)
    put("input", input)
    if (model.isNotBlank()) put("model", model)
    if (effort.isNotBlank()) put("effort", effort)
    if (approvalPolicy.isNotBlank()) put("approvalPolicy", approvalPolicy)
    // Omit unchanged policies so custom roots and network restrictions survive.
    if (sandboxOverride != null) {
        val type = sandboxTypes.getValue(sandboxOverride)
        put("sandboxPolicy", buildJsonObject { put("type", type) })
    }
}
