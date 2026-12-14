package app.codexmobile.data

import kotlinx.serialization.Serializable

enum class ChatMode(val key: String) {
    AGENT("agent"),
    DIRECT("direct");

    companion object {
        fun fromKey(raw: String?): ChatMode =
            if (raw.equals("direct", ignoreCase = true)) DIRECT else AGENT
    }
}

@Serializable
data class DirectUsage(
    val input: Long = 0L,
    val cached: Long = 0L,
    val output: Long = 0L,
    val reasoning: Long = 0L,
) {
    /** Cached is a subset of input; reasoning is a subset of output. */
    val total: Long get() = input + output
    val hasData: Boolean get() = input > 0L || output > 0L
}

@Serializable
enum class DirectMessageStatus {
    STREAMING,
    COMPLETE,
    CANCELLED,
    INTERRUPTED,
    FAILED,
}

@Serializable
data class DirectAttachment(
    val id: String,
    val name: String,
    val mimeType: String,
    val localPath: String,
    val isImage: Boolean = true,
)

@Serializable
data class DirectMessage(
    val id: String,
    val role: String, // "user" | "assistant"
    val text: String = "",
    val reasoningSummary: String = "",
    val attachments: List<DirectAttachment> = emptyList(),
    val model: String? = null,
    val effort: String? = null,
    val status: DirectMessageStatus = DirectMessageStatus.COMPLETE,
    val error: String? = null,
    val usage: DirectUsage? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
)

@Serializable
data class DirectConversation(
    val version: Int = 1,
    val id: String,
    val title: String = "New chat",
    val model: String = CodexSettings.DEFAULT_DIRECT_MODEL,
    val effort: String? = "low",
    val messages: List<DirectMessage> = emptyList(),
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis(),
) {
    fun toSummary(): DirectChatSummary {
        val lastText = messages.lastOrNull { it.text.isNotBlank() }?.text
            ?.replace('\n', ' ')
            ?.take(120)
            .orEmpty()
        return DirectChatSummary(
            id = id,
            title = title.ifBlank { "New chat" },
            preview = lastText,
            model = model,
            effort = effort,
            messageCount = messages.size,
            createdAtMs = createdAtMs,
            updatedAtMs = updatedAtMs,
        )
    }
}

@Serializable
data class DirectChatSummary(
    val id: String,
    val title: String,
    val preview: String = "",
    val model: String = CodexSettings.DEFAULT_DIRECT_MODEL,
    val effort: String? = null,
    val messageCount: Int = 0,
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
)

@Serializable
data class DirectChatIndex(
    val version: Int = 1,
    val conversations: List<DirectChatSummary> = emptyList(),
)

data class DirectModelCapabilities(
    val supportsReasoning: Boolean,
    val supportedEfforts: List<String>,
    val supportsVision: Boolean,
    val supportsSummary: Boolean,
)

object DirectModelCatalog {
    val FALLBACK_MODELS = listOf(
        "gpt-6.3-astra",
        "gpt-6.2-sol",
        "gpt-6.2-astra",
        "gpt-6.1-sol",
        "gpt-6.1-terra",
        "gpt-6-luna",
        "gpt-5.5",
        "gpt-5.4-mini",
        "gpt-5.4-nano",
        "gpt-4.1-mini",
        "gpt-4o-mini",
    )

    fun capabilitiesFor(modelId: String): DirectModelCapabilities {
        val m = modelId.trim().lowercase()
        val isReasoning = m.startsWith("gpt-6") ||
            m.startsWith("gpt-5") ||
            m.startsWith("o1") ||
            m.startsWith("o3") ||
            m.startsWith("o4")
        val efforts = when {
            m.startsWith("gpt-6") -> listOf("low", "medium", "high", "xhigh", "max")
            m.startsWith("gpt-5") -> listOf("low", "medium", "high")
            isReasoning -> listOf("low", "medium", "high")
            else -> emptyList()
        }
        val supportsVision = !m.contains("audio") && !m.contains("transcribe") && !m.contains("embedding")
        return DirectModelCapabilities(
            supportsReasoning = isReasoning,
            supportedEfforts = efforts,
            supportsVision = supportsVision,
            supportsSummary = isReasoning,
        )
    }

    /** Filters out non-chat models (embeddings, whisper, tts, image-only, moderation, realtime) from /v1/models. */
    fun filterChatModels(rawIds: List<String>): List<String> {
        val skipTokens = listOf(
            "embedding", "whisper", "tts", "transcribe", "moderation",
            "realtime", "gpt-live", "gpt-audio", "gpt-image", "dall-e", "sora",
        )
        return rawIds
            .map { it.trim() }
            .filter { id -> id.isNotEmpty() && skipTokens.none { id.lowercase().contains(it) } }
            .distinct()
            .sortedWith(
                compareByDescending<String> { it.startsWith("gpt-6.3") }
                    .thenByDescending { it.startsWith("gpt-6.2") }
                    .thenByDescending { it.startsWith("gpt-6") }
                    .thenByDescending { it.startsWith("gpt-5") }
                    .thenBy { it },
            )
    }
}
