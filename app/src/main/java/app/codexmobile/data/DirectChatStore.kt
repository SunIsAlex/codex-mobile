package app.codexmobile.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import java.io.File
import java.io.FileOutputStream

/**
 * Atomic, mutex-guarded local JSON persistence for Direct Chat conversations.
 *
 * Layout under `rootDir` (typically `context.filesDir/direct_chats`):
 * - `index.json`
 * - `<conversationId>.json`
 * - `attachments/<conversationId>/<imageId>.<ext>`
 */
class DirectChatStore(private val rootDir: File) {
    private val mutex = Mutex()
    private val indexFile = File(rootDir, "index.json")
    private val attachmentsRoot = File(rootDir, "attachments")

    suspend fun list(): List<DirectChatSummary> = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureDirs()
            val idx = runCatching {
                if (indexFile.exists()) {
                    codexJson.decodeFromString<DirectChatIndex>(indexFile.readText())
                } else null
            }.getOrNull()

            if (idx != null) {
                // Verify conversation files exist; if index is out of sync, rebuild
                val valid = idx.conversations.filter { convFile(it.id).exists() }
                val jsonCount = rootDir.listFiles { f -> f.isFile && f.name.endsWith(".json") && f.name != "index.json" }?.size ?: 0
                if (valid.size == idx.conversations.size && valid.size == jsonCount) {
                    return@withLock valid.sortedByDescending { it.updatedAtMs }
                }
            }
            rebuildIndexLocked()
        }
    }

    suspend fun load(conversationId: String, recoverInterrupted: Boolean = true): DirectConversation? = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureDirs()
            val f = convFile(conversationId)
            if (!f.exists()) return@withLock null
            val raw = runCatching {
                codexJson.decodeFromString<DirectConversation>(f.readText())
            }.getOrNull() ?: return@withLock null

            if (!recoverInterrupted) return@withLock raw

            // Recover stale STREAMING messages after process death as INTERRUPTED
            var recovered = false
            val fixedMsgs = raw.messages.map { m ->
                if (m.status == DirectMessageStatus.STREAMING) {
                    recovered = true
                    m.copy(status = DirectMessageStatus.INTERRUPTED)
                } else m
            }
            val result = if (recovered) raw.copy(messages = fixedMsgs) else raw
            if (recovered) {
                writeAtomic(f, codexJson.encodeToString(result))
            }
            result
        }
    }

    suspend fun save(conversation: DirectConversation) = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureDirs()
            val f = convFile(conversation.id)
            writeAtomic(f, codexJson.encodeToString(conversation))
            updateIndexEntryLocked(conversation.toSummary())
        }
    }

    suspend fun saveAttachment(
        conversationId: String,
        attachmentId: String,
        name: String,
        mimeType: String,
        bytes: ByteArray,
    ): DirectAttachment = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureDirs()
            val dir = File(attachmentsRoot, conversationId).apply { mkdirs() }
            val ext = when {
                mimeType.contains("png", true) -> "png"
                mimeType.contains("webp", true) -> "webp"
                mimeType.contains("gif", true) -> "gif"
                else -> "jpg"
            }
            val file = File(dir, "${attachmentId.take(12)}.$ext")
            writeBytesAtomic(file, bytes)
            DirectAttachment(
                id = attachmentId,
                name = name,
                mimeType = mimeType,
                localPath = file.absolutePath,
                isImage = mimeType.startsWith("image/", ignoreCase = true),
            )
        }
    }

    suspend fun readAttachmentBytes(path: String): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            val f = File(path)
            if (f.exists() && f.isFile) f.readBytes() else null
        }.getOrNull()
    }

    suspend fun rename(conversationId: String, newTitle: String): DirectConversation? = withContext(Dispatchers.IO) {
        mutex.withLock {
            val f = convFile(conversationId)
            if (!f.exists()) return@withLock null
            val conv = runCatching { codexJson.decodeFromString<DirectConversation>(f.readText()) }.getOrNull()
                ?: return@withLock null
            val updated = conv.copy(
                title = newTitle.trim().ifBlank { "New chat" },
                updatedAtMs = System.currentTimeMillis(),
            )
            writeAtomic(f, codexJson.encodeToString(updated))
            updateIndexEntryLocked(updated.toSummary())
            updated
        }
    }

    suspend fun delete(conversationId: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            convFile(conversationId).delete()
            File(attachmentsRoot, conversationId).deleteRecursively()
            val current = readIndexOrEmptyLocked()
            val next = current.filterNot { it.id == conversationId }
            writeAtomic(indexFile, codexJson.encodeToString(DirectChatIndex(conversations = next)))
        }
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        mutex.withLock {
            rootDir.deleteRecursively()
            ensureDirs()
            writeAtomic(indexFile, codexJson.encodeToString(DirectChatIndex()))
        }
    }

    private fun ensureDirs() {
        if (!rootDir.exists()) rootDir.mkdirs()
        if (!attachmentsRoot.exists()) attachmentsRoot.mkdirs()
    }

    private fun convFile(id: String): File = File(rootDir, "$id.json")

    private fun readIndexOrEmptyLocked(): List<DirectChatSummary> = runCatching {
        if (indexFile.exists()) {
            codexJson.decodeFromString<DirectChatIndex>(indexFile.readText()).conversations
        } else emptyList()
    }.getOrDefault(emptyList())

    private fun updateIndexEntryLocked(summary: DirectChatSummary) {
        val current = readIndexOrEmptyLocked().filterNot { it.id == summary.id }
        val next = (listOf(summary) + current).sortedByDescending { it.updatedAtMs }
        writeAtomic(indexFile, codexJson.encodeToString(DirectChatIndex(conversations = next)))
    }

    private fun rebuildIndexLocked(): List<DirectChatSummary> {
        val summaries = mutableListOf<DirectChatSummary>()
        val files = rootDir.listFiles { f -> f.isFile && f.name.endsWith(".json") && f.name != "index.json" }.orEmpty()
        for (f in files) {
            val conv = runCatching { codexJson.decodeFromString<DirectConversation>(f.readText()) }.getOrNull()
                ?: continue
            summaries += conv.toSummary()
        }
        val sorted = summaries.sortedByDescending { it.updatedAtMs }
        writeAtomic(indexFile, codexJson.encodeToString(DirectChatIndex(conversations = sorted)))
        return sorted
    }

    private fun writeAtomic(target: File, content: String) {
        writeBytesAtomic(target, content.toByteArray(Charsets.UTF_8))
    }

    private fun writeBytesAtomic(target: File, bytes: ByteArray) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp")
        FileOutputStream(tmp).use { fos ->
            fos.write(bytes)
            fos.fd.sync()
        }
        if (!tmp.renameTo(target)) {
            target.writeBytes(bytes)
            tmp.delete()
        }
    }
}
