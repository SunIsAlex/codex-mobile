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

enum class DirectProvider(
    val key: String,
    val label: String,
    val defaultBaseUrl: String,
    val defaultModel: String,
) {
    OPENAI(
        key = "openai",
        label = "OpenAI",
        defaultBaseUrl = "https://api.openai.com/v1",
        defaultModel = "gpt-6-luna",
    ),
    OPENROUTER(
        key = "openrouter",
        label = "OpenRouter",
        defaultBaseUrl = "https://openrouter.ai/api/v1",
        defaultModel = "openai/gpt-5.4-mini",
    );

    fun toggled(): DirectProvider = if (this == OPENAI) OPENROUTER else OPENAI

    companion object {
        fun fromKey(raw: String?): DirectProvider =
            if (raw.equals("openrouter", ignoreCase = true)) OPENROUTER else OPENAI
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

    val OPENROUTER_FALLBACK_MODELS = listOf(
        "openai/gpt-5.4-mini",
        "openai/gpt-4o-mini",
        "anthropic/claude-sonnet-4.5",
        "anthropic/claude-opus-4.5",
        "google/gemini-2.5-pro",
        "google/gemini-2.5-flash",
        "deepseek/deepseek-r1",
        "deepseek/deepseek-chat-v3-0324",
        "x-ai/grok-4",
    )

    fun fallbackModelsFor(provider: DirectProvider): List<String> =
        if (provider == DirectProvider.OPENROUTER) OPENROUTER_FALLBACK_MODELS else FALLBACK_MODELS

    fun capabilitiesFor(modelId: String): DirectModelCapabilities {
        val raw = modelId.trim().lowercase()
        val m = raw.substringAfter('/')
        val isReasoning = m.startsWith("gpt-6") ||
            m.startsWith("gpt-5") ||
            m.startsWith("o1") ||
            m.startsWith("o3") ||
            m.startsWith("o4") ||
            m.contains("deepseek-r1") ||
            m.contains("thinking") ||
            m.contains("claude-sonnet-4") ||
            m.contains("claude-opus-4") ||
            m.contains("gemini-2.5") ||
            m.contains("gemini-3") ||
            m.contains("grok-4")
        val efforts = when {
            m.startsWith("gpt-6") -> listOf("low", "medium", "high", "xhigh", "max")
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

    /** Filters out non-chat models (embeddings, whisper, tts, image-only, moderation, realtime) from /models. */
    fun filterChatModels(rawIds: List<String>, provider: DirectProvider = DirectProvider.OPENAI): List<String> {
        val skipTokens = listOf(
            "embedding", "whisper", "tts", "transcribe", "moderation",
            "realtime", "gpt-live", "gpt-audio", "gpt-image", "dall-e", "sora",
        )
        val filtered = rawIds
            .map { it.trim() }
            .filter { id -> id.isNotEmpty() && skipTokens.none { id.lowercase().contains(it) } }
            .distinct()
        return if (provider == DirectProvider.OPENROUTER) {
            filtered.sortedWith(
                compareByDescending<String> {
                    it.startsWith("openai/") || it.startsWith("anthropic/") || it.startsWith("google/") || it.startsWith("deepseek/")
                }.thenBy { it },
            )
        } else {
            filtered.sortedWith(
                compareByDescending<String> { it.startsWith("gpt-6.3") }
                    .thenByDescending { it.startsWith("gpt-6.2") }
                    .thenByDescending { it.startsWith("gpt-6") }
                    .thenByDescending { it.startsWith("gpt-5") }
                    .thenBy { it },
            )
        }
    }
}
