package app.codexmobile.data

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class PairInput(
    val host: String,
    val port: Int,
    val scheme: String = "ws",
    val token: String? = null,
) {
    val wsUrl: String
        get() {
            val h = if (host.contains(':') && !host.startsWith("[")) "[$host]" else host
            return "$scheme://$h:$port"
        }

    val httpBaseUrl: String
        get() {
            val httpScheme = if (scheme.equals("wss", ignoreCase = true)) "https" else "http"
            val h = if (host.contains(':') && !host.startsWith("[")) "[$host]" else host
            return "$httpScheme://$h:$port"
        }

    val isLoopback: Boolean
        get() = CodexSettings.isLoopbackHost(host)
}

class CodexSettings(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("codex_mobile", Context.MODE_PRIVATE)

    var host: String
        get() = prefs.getString("host", "127.0.0.1")?.trim().orEmpty().ifBlank { "127.0.0.1" }
        set(value) = prefs.edit().putString("host", value.trim()).apply()

    var port: Int
        get() = prefs.getInt("port", DEFAULT_PORT)
        set(value) = prefs.edit().putInt("port", value.coerceIn(1, 65535)).apply()

    var scheme: String
        get() = prefs.getString("scheme", "ws")?.trim().orEmpty().ifBlank { "ws" }
        set(value) = prefs.edit().putString("scheme", value.trim().lowercase()).apply()

    /** Capability bearer token, protected at rest with Android Keystore AES-GCM when available. */
    var authToken: String
        get() {
            val enc = prefs.getString("auth_token_enc", null)
            if (!enc.isNullOrBlank()) {
                val decrypted = decryptToken(enc)
                if (decrypted != null) return decrypted
            }
            return prefs.getString("auth_token_plain", "").orEmpty()
        }
        set(value) {
            val trimmed = value.trim()
            val editor = prefs.edit()
            if (trimmed.isEmpty()) {
                editor.remove("auth_token_enc").remove("auth_token_plain").apply()
                return
            }
            val encrypted = encryptToken(trimmed)
            if (encrypted != null) {
                editor.putString("auth_token_enc", encrypted).remove("auth_token_plain").apply()
            } else {
                editor.putString("auth_token_plain", trimmed).remove("auth_token_enc").apply()
            }
        }

    var paired: Boolean
        get() = prefs.getBoolean("paired", false)
        set(value) = prefs.edit().putBoolean("paired", value).apply()

    var allowRemoteHost: Boolean
        get() = prefs.getBoolean("allow_remote_host", false)
        set(value) = prefs.edit().putBoolean("allow_remote_host", value).apply()

    var lastWorkspaceCwd: String
        get() = prefs.getString("last_workspace_cwd", DEFAULT_WORKDIR).orEmpty().ifBlank { DEFAULT_WORKDIR }
        set(value) = prefs.edit().putString("last_workspace_cwd", value.trim()).apply()

    var defaultModel: String
        get() = prefs.getString("default_model", "").orEmpty()
        set(value) = prefs.edit().putString("default_model", value).apply()

    var defaultReasoningEffort: String
        get() = prefs.getString("default_reasoning_effort", "medium").orEmpty()
        set(value) = prefs.edit().putString("default_reasoning_effort", value).apply()

    var defaultApprovalPolicy: String
        get() = prefs.getString("default_approval_policy", "on-request").orEmpty()
        set(value) = prefs.edit().putString("default_approval_policy", value).apply()

    var defaultSandbox: String
        get() = prefs.getString("default_sandbox", "workspace-write").orEmpty()
        set(value) = prefs.edit().putString("default_sandbox", value).apply()

    var theme: String
        get() = prefs.getString("theme", "system") ?: "system"
        set(value) = prefs.edit().putString("theme", value).apply()

    var notify: Boolean
        get() = prefs.getBoolean("notify", true)
        set(value) = prefs.edit().putBoolean("notify", value).apply()

    var reviveServer: Boolean
        get() = prefs.getBoolean("revive_server", true)
        set(value) = prefs.edit().putBoolean("revive_server", value).apply()

    var keepAwake: String
        get() = prefs.getString("keep_awake", "charging") ?: "charging"
        set(value) = prefs.edit().putString("keep_awake", value).apply()

    var terminalFont: Int
        get() = prefs.getInt("terminal_font", 13)
        set(value) = prefs.edit().putInt("terminal_font", value.coerceIn(9, 22)).apply()

    // --- Direct Chat (OpenAI / OpenRouter) independent settings ---

    var directProvider: DirectProvider
        get() = DirectProvider.fromKey(prefs.getString("direct_provider", DirectProvider.OPENAI.key))
        set(value) = prefs.edit().putString("direct_provider", value.key).apply()

    fun apiKeyFor(provider: DirectProvider): String {
        val (encKey, plainKey) = if (provider == DirectProvider.OPENROUTER) {
            "openrouter_api_key_enc" to "openrouter_api_key_plain"
        } else {
            "direct_api_key_enc" to "direct_api_key_plain"
        }
        val enc = prefs.getString(encKey, null)
        if (!enc.isNullOrBlank()) {
            val decrypted = decryptToken(enc)
            if (decrypted != null) return decrypted
        }
        return prefs.getString(plainKey, "").orEmpty()
    }

    fun setApiKeyFor(provider: DirectProvider, value: String) {
        val (encKey, plainKey) = if (provider == DirectProvider.OPENROUTER) {
            "openrouter_api_key_enc" to "openrouter_api_key_plain"
        } else {
            "direct_api_key_enc" to "direct_api_key_plain"
        }
        val trimmed = value.trim()
        val editor = prefs.edit()
        if (trimmed.isEmpty()) {
            editor.remove(encKey).remove(plainKey).apply()
            return
        }
        val encrypted = encryptToken(trimmed)
        if (encrypted != null) {
            editor.putString(encKey, encrypted).remove(plainKey).apply()
        } else {
            editor.putString(plainKey, trimmed).remove(encKey).apply()
        }
    }

    fun baseUrlFor(provider: DirectProvider): String {
        val prefKey = if (provider == DirectProvider.OPENROUTER) "openrouter_base_url" else "direct_base_url"
        return prefs.getString(prefKey, provider.defaultBaseUrl)?.trim().orEmpty()
            .ifBlank { provider.defaultBaseUrl }
    }

    fun setBaseUrlFor(provider: DirectProvider, value: String) {
        val prefKey = if (provider == DirectProvider.OPENROUTER) "openrouter_base_url" else "direct_base_url"
        val clean = value.trim().trimEnd('/').ifBlank { provider.defaultBaseUrl }
        prefs.edit().putString(prefKey, clean).apply()
    }

    fun defaultModelFor(provider: DirectProvider): String {
        val prefKey = if (provider == DirectProvider.OPENROUTER) "openrouter_default_model" else "direct_default_model"
        return prefs.getString(prefKey, provider.defaultModel)?.trim().orEmpty()
            .ifBlank { provider.defaultModel }
    }

    fun setDefaultModelFor(provider: DirectProvider, value: String) {
        val prefKey = if (provider == DirectProvider.OPENROUTER) "openrouter_default_model" else "direct_default_model"
        prefs.edit().putString(prefKey, value.trim()).apply()
    }

    fun cachedModelsFor(provider: DirectProvider): List<String> {
        val prefKey = if (provider == DirectProvider.OPENROUTER) "openrouter_cached_models" else "direct_cached_models"
        val raw = prefs.getString(prefKey, "").orEmpty()
        if (raw.isBlank()) return emptyList()
        return raw.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
    }

    fun setCachedModelsFor(provider: DirectProvider, value: List<String>) {
        val prefKey = if (provider == DirectProvider.OPENROUTER) "openrouter_cached_models" else "direct_cached_models"
        prefs.edit().putString(prefKey, value.joinToString("\n")).apply()
    }

    /** Active Direct Chat API key (delegates to the currently selected provider). */
    var directApiKey: String
        get() = apiKeyFor(directProvider)
        set(value) = setApiKeyFor(directProvider, value)

    var directBaseUrl: String
        get() = baseUrlFor(directProvider)
        set(value) = setBaseUrlFor(directProvider, value)

    var directDefaultModel: String
        get() = defaultModelFor(directProvider)
        set(value) = setDefaultModelFor(directProvider, value)

    var directReasoningEffort: String
        get() = prefs.getString("direct_reasoning_effort", "low")?.trim().orEmpty()
        set(value) = prefs.edit().putString("direct_reasoning_effort", value.trim()).apply()

    var directReasoningSummary: Boolean
        get() = prefs.getBoolean("direct_reasoning_summary", false)
        set(value) = prefs.edit().putBoolean("direct_reasoning_summary", value).apply()

    var directSystemPrompt: String
        get() = prefs.getString("direct_system_prompt", "").orEmpty()
        set(value) = prefs.edit().putString("direct_system_prompt", value).apply()

    var directCachedModels: List<String>
        get() = cachedModelsFor(directProvider)
        set(value) = setCachedModelsFor(directProvider, value)

    var lastChatMode: String
        get() = prefs.getString("last_chat_mode", "agent") ?: "agent"
        set(value) = prefs.edit().putString("last_chat_mode", value).apply()

    fun isDirectConfigured(provider: DirectProvider = directProvider): Boolean =
        apiKeyFor(provider).isNotBlank() && baseUrlFor(provider).isNotBlank()

    fun directHost(provider: DirectProvider = directProvider): String =
        runCatching { URI(baseUrlFor(provider)).host?.lowercase().orEmpty() }.getOrDefault("")

    val wsUrl: String
        get() = PairInput(host, port, scheme, authToken.ifBlank { null }).wsUrl

    val httpBaseUrl: String
        get() = PairInput(host, port, scheme, authToken.ifBlank { null }).httpBaseUrl

    fun isConfigured(): Boolean = paired && host.isNotBlank() && port in 1..65535

    fun isLocalLoopback(): Boolean = isLoopbackHost(host)

    fun draft(threadId: String): String = prefs.getString("draft:$threadId", "").orEmpty()

    fun setDraft(threadId: String, text: String) {
        val editor = prefs.edit()
        if (text.isBlank()) editor.remove("draft:$threadId")
        else editor.putString("draft:$threadId", text)
        editor.apply()
    }

    fun applyPair(input: PairInput) {
        host = input.host
        port = input.port
        scheme = input.scheme
        if (input.token != null) {
            authToken = input.token
        }
        if (!input.isLoopback) {
            allowRemoteHost = true
        }
        paired = true
    }

    fun clearPairing() {
        paired = false
        authToken = ""
    }

    private fun getOrCreateKey(): SecretKey? = runCatching {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey) ?: run {
            val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
            kg.init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
            kg.generateKey()
        }
    }.getOrNull()

    private fun encryptToken(plain: String): String? = runCatching {
        val key = getOrCreateKey() ?: return null
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val ct = cipher.doFinal(plain.toByteArray(StandardCharsets.UTF_8))
        val out = ByteArray(1 + iv.size + ct.size)
        out[0] = iv.size.toByte()
        System.arraycopy(iv, 0, out, 1, iv.size)
        System.arraycopy(ct, 0, out, 1 + iv.size, ct.size)
        Base64.encodeToString(out, Base64.NO_WRAP)
    }.getOrNull()

    private fun decryptToken(encoded: String): String? = runCatching {
        val key = getOrCreateKey() ?: return null
        val raw = Base64.decode(encoded, Base64.NO_WRAP)
        if (raw.size < 14) return null
        val ivLen = raw[0].toInt() and 0xFF
        if (raw.size <= 1 + ivLen) return null
        val iv = raw.copyOfRange(1, 1 + ivLen)
        val ct = raw.copyOfRange(1 + ivLen, raw.size)
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        String(cipher.doFinal(ct), StandardCharsets.UTF_8)
    }.getOrNull()

    companion object {
        const val DEFAULT_PORT = 8780
        const val DEFAULT_WORKDIR = "/data/data/com.termux/files/home"
        const val DEFAULT_DIRECT_BASE_URL = "https://api.openai.com/v1"
        const val DEFAULT_DIRECT_MODEL = "gpt-6-luna"
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "codex_mobile_ws_token_key"
        private const val AES_GCM = "AES/GCM/NoPadding"

        fun isLoopbackHost(host: String): Boolean {
            val h = host.trim().lowercase().trim('[', ']')
            return h == "localhost" || h == "::1" || h.startsWith("127.")
        }

        /**
         * Parses:
         * - `codexmobile://pair?host=127.0.0.1&port=8780&token=...`
         * - `codexmobile://pair?url=ws://127.0.0.1:8780&token=...`
         * - `ws://127.0.0.1:8780` or `http://127.0.0.1:8780` or `127.0.0.1:8780`
         */
        fun parsePairingInput(raw: String): PairInput? {
            val trimmed = raw.trim()
            if (trimmed.isBlank()) return null

            if (trimmed.startsWith("codexmobile://", ignoreCase = true)) {
                return runCatching {
                    val uri = URI(trimmed)
                    val query = parseQuery(uri.rawQuery)
                    val nestedUrl = query["url"]
                    val explicitToken = query["token"]?.takeIf { it.isNotBlank() }
                    if (!nestedUrl.isNullOrBlank()) {
                        val parsed = parsePairingInput(nestedUrl) ?: return null
                        return parsed.copy(token = explicitToken ?: parsed.token)
                    }
                    val host = query["host"]?.takeIf { it.isNotBlank() } ?: return null
                    val port = query["port"]?.toIntOrNull()?.takeIf { it in 1..65535 } ?: DEFAULT_PORT
                    val scheme = when (query["scheme"]?.lowercase()) {
                        "wss", "https" -> "wss"
                        else -> "ws"
                    }
                    PairInput(host = host, port = port, scheme = scheme, token = explicitToken)
                }.getOrNull()
            }

            val withScheme = if ("://" in trimmed) trimmed else "ws://$trimmed"
            return runCatching {
                val uri = URI(withScheme)
                val host = uri.host?.takeIf { it.isNotBlank() } ?: return null
                val scheme = when (uri.scheme?.lowercase()) {
                    "wss", "https" -> "wss"
                    else -> "ws"
                }
                val port = when {
                    uri.port in 1..65535 -> uri.port
                    scheme == "wss" -> 443
                    else -> DEFAULT_PORT
                }
                val query = parseQuery(uri.rawQuery)
                val token = query["token"]?.takeIf { it.isNotBlank() }
                PairInput(host = host, port = port, scheme = scheme, token = token)
            }.getOrNull()
        }

        private fun parseQuery(rawQuery: String?): Map<String, String> {
            if (rawQuery.isNullOrBlank()) return emptyMap()
            val out = LinkedHashMap<String, String>()
            for (part in rawQuery.split('&')) {
                val idx = part.indexOf('=')
                if (idx <= 0) continue
                val k = URLDecoder.decode(part.substring(0, idx), "UTF-8")
                val v = URLDecoder.decode(part.substring(idx + 1), "UTF-8")
                out[k] = v
            }
            return out
        }
    }
}
