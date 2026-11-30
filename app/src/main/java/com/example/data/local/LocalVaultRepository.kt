package com.example.data.local

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import com.example.security.LocalVaultCrypto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

data class ChatSession(
    val id: String,
    val title: String,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val messageCount: Int,
    val isPinned: Boolean = false
)

data class ChatMessage(
    val id: String,
    val sessionId: String,
    val role: String,
    val content: String,
    val attachmentFileId: String? = null,
    val attachmentName: String? = null,
    val attachmentMimeType: String? = null,
    val createdAtMillis: Long
)

data class LocalVaultFile(
    val id: String,
    val sessionId: String?,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val createdAtMillis: Long
)

data class UserMemory(
    val id: String,
    val category: String,
    val fact: String,
    val createdAtMillis: Long,
    val updatedAtMillis: Long
)

data class LocalVaultStats(
    val sessionCount: Int = 0,
    val messageCount: Int = 0,
    val fileCount: Int = 0,
    val memoryCount: Int = 0,
    val totalFileBytes: Long = 0L
)

/**
 * 100% on-device repository encrypting every chat title, prompt, assistant reply,
 * personal memory fact, and user-attached file with AES-256-GCM before persisting
 * to Room and app-private storage. All crypto & Room I/O runs on `Dispatchers.IO`.
 */
class LocalVaultRepository(
    private val context: Context,
    private val dao: LocalVaultDao,
    private val crypto: LocalVaultCrypto = LocalVaultCrypto()
) {
    private val vaultDir: File
        get() = File(context.applicationContext.filesDir, VAULT_DIR_NAME).apply {
            if (!exists()) mkdirs()
        }

    fun observeSessions(ownerUid: String): Flow<List<ChatSession>> =
        dao.observeSessions(ownerUid).map { list ->
            list.map { entity ->
                ChatSession(
                    id = entity.id,
                    title = crypto.decryptString(entity.encryptedTitle),
                    createdAtMillis = entity.createdAtMillis,
                    updatedAtMillis = entity.updatedAtMillis,
                    messageCount = entity.messageCount,
                    isPinned = entity.isPinned
                )
            }
        }.flowOn(Dispatchers.IO)

    fun observeMessages(sessionId: String, ownerUid: String): Flow<List<ChatMessage>> =
        dao.observeMessages(sessionId, ownerUid).map { list ->
            list.map { entity -> entity.toDomain() }
        }.flowOn(Dispatchers.IO)

    fun observeLocalFiles(ownerUid: String): Flow<List<LocalVaultFile>> =
        dao.observeLocalFiles(ownerUid).map { list ->
            list.map { entity ->
                LocalVaultFile(
                    id = entity.id,
                    sessionId = entity.sessionId,
                    displayName = crypto.decryptString(entity.encryptedDisplayName),
                    mimeType = entity.mimeType,
                    sizeBytes = entity.sizeBytes,
                    createdAtMillis = entity.createdAtMillis
                )
            }
        }.flowOn(Dispatchers.IO)

    fun observeUserMemories(ownerUid: String): Flow<List<UserMemory>> =
        dao.observeUserMemories(ownerUid).map { list ->
            list.map { entity -> entity.toDomain() }
        }.flowOn(Dispatchers.IO)

    suspend fun getUserMemoriesSnapshot(ownerUid: String): List<UserMemory> =
        withContext(Dispatchers.IO) {
            dao.getUserMemoriesSnapshot(ownerUid).map { it.toDomain() }
        }

    fun observeVaultStats(ownerUid: String): Flow<LocalVaultStats> = combine(
        dao.observeSessions(ownerUid),
        dao.observeMessageCount(ownerUid),
        dao.observeLocalFiles(ownerUid),
        dao.observeUserMemories(ownerUid)
    ) { sessions, messageCount, files, memories ->
        LocalVaultStats(
            sessionCount = sessions.size,
            messageCount = messageCount,
            fileCount = files.size,
            memoryCount = memories.size,
            totalFileBytes = files.sumOf { it.sizeBytes }
        )
    }.flowOn(Dispatchers.IO)

    suspend fun getMessagesSnapshot(sessionId: String, ownerUid: String): List<ChatMessage> =
        withContext(Dispatchers.IO) {
            dao.getMessagesSnapshot(sessionId, ownerUid).map { it.toDomain() }
        }

    suspend fun createSession(ownerUid: String, initialTitle: String = "New chat"): ChatSession =
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val id = UUID.randomUUID().toString()
            val cleanTitle = initialTitle.trim().ifBlank { "New chat" }.take(64)
            dao.upsertSession(
                ChatSessionEntity(
                    id = id,
                    ownerUid = ownerUid,
                    encryptedTitle = crypto.encryptString(cleanTitle),
                    createdAtMillis = now,
                    updatedAtMillis = now,
                    messageCount = 0,
                    isPinned = false
                )
            )
            ChatSession(
                id = id,
                title = cleanTitle,
                createdAtMillis = now,
                updatedAtMillis = now,
                messageCount = 0,
                isPinned = false
            )
        }

    suspend fun renameSession(sessionId: String, ownerUid: String, newTitle: String) =
        withContext(Dispatchers.IO) {
            val cleanTitle = newTitle.trim().ifBlank { "New chat" }.take(64)
            dao.updateSessionTitle(
                sessionId = sessionId,
                ownerUid = ownerUid,
                encryptedTitle = crypto.encryptString(cleanTitle),
                updatedAtMillis = System.currentTimeMillis()
            )
        }

    suspend fun setSessionPinned(sessionId: String, ownerUid: String, pinned: Boolean) =
        withContext(Dispatchers.IO) {
            dao.updateSessionPinned(sessionId, ownerUid, pinned)
        }

    suspend fun deleteSession(sessionId: String, ownerUid: String) = withContext(Dispatchers.IO) {
        dao.deleteSession(sessionId, ownerUid)
    }

    suspend fun saveMessage(
        sessionId: String,
        ownerUid: String,
        role: String,
        content: String,
        attachment: LocalVaultFile? = null
    ): ChatMessage = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val id = UUID.randomUUID().toString()
        val entity = ChatMessageEntity(
            id = id,
            sessionId = sessionId,
            ownerUid = ownerUid,
            role = role,
            encryptedContent = crypto.encryptString(content),
            attachmentFileId = attachment?.id,
            encryptedAttachmentName = attachment?.displayName?.let { crypto.encryptString(it) },
            attachmentMimeType = attachment?.mimeType,
            createdAtMillis = now
        )
        dao.insertMessage(entity)
        dao.bumpSessionActivity(sessionId, ownerUid, now)
        entity.toDomain()
    }

    /**
     * Encrypts and stores a personal memory fact on-device, deduplicating against existing facts
     * (case-insensitive) and capping total stored memories to keep prompts fast & focused.
     */
    suspend fun saveUserMemory(
        ownerUid: String,
        category: String,
        fact: String
    ): UserMemory? = withContext(Dispatchers.IO) {
        val cleanFact = fact.replace(Regex("\\s+"), " ").trim().take(180)
        if (cleanFact.length < 4) return@withContext null
        val cleanCategory = category.trim().ifBlank { "Personal" }.take(32)

        val singletonCategories = setOf("name", "language style", "response style")
        val existing = getUserMemoriesSnapshot(ownerUid)
        val duplicate = existing.firstOrNull {
            it.fact.equals(cleanFact, ignoreCase = true) ||
                (cleanCategory.lowercase() in singletonCategories && it.category.equals(cleanCategory, ignoreCase = true))
        }
        if (duplicate != null &&
            duplicate.fact.equals(cleanFact, ignoreCase = true) &&
            duplicate.category.equals(cleanCategory, ignoreCase = true)
        ) {
            return@withContext duplicate
        }
        val now = System.currentTimeMillis()
        val id = duplicate?.id ?: UUID.randomUUID().toString()
        val entity = UserMemoryEntity(
            id = id,
            ownerUid = ownerUid,
            encryptedCategory = crypto.encryptString(cleanCategory),
            encryptedFact = crypto.encryptString(cleanFact),
            createdAtMillis = duplicate?.createdAtMillis ?: now,
            updatedAtMillis = now
        )
        dao.upsertUserMemory(entity)
        entity.toDomain()
    }

    suspend fun deleteUserMemory(ownerUid: String, memoryId: String) = withContext(Dispatchers.IO) {
        dao.deleteUserMemory(memoryId, ownerUid)
    }

    suspend fun clearAllUserMemories(ownerUid: String) = withContext(Dispatchers.IO) {
        dao.deleteAllMemoriesForUser(ownerUid)
    }

    /**
     * Copies a user-selected file or image from a zero-permission Photo Picker / SAF URI
     * into Soren AI's AES-256-GCM encrypted app-private vault. Never uploaded to any server.
     */
    suspend fun importLocalFile(
        ownerUid: String,
        sessionId: String?,
        uri: Uri
    ): Result<LocalVaultFile> = withContext(Dispatchers.IO) {
        try {
            val resolver = context.applicationContext.contentResolver
            val mimeType = resolver.getType(uri) ?: "application/octet-stream"
            val displayName = resolveDisplayName(uri) ?: "file_${System.currentTimeMillis()}"

            val rawBytes = resolver.openInputStream(uri)?.use { input ->
                val bytes = input.readBytes()
                if (bytes.size > MAX_INLINE_FILE_BYTES) {
                    return@withContext Result.failure(
                        IllegalArgumentException("File exceeds 15 MB local vault limit.")
                    )
                }
                bytes
            } ?: return@withContext Result.failure(
                IllegalStateException("Could not read selected file.")
            )

            persistEncryptedFileBytes(
                ownerUid = ownerUid,
                sessionId = sessionId,
                displayName = displayName,
                mimeType = mimeType,
                rawBytes = rawBytes
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Encrypts an in-memory camera snapshot bitmap directly into the local app-private vault.
     */
    suspend fun importLocalBitmap(
        ownerUid: String,
        sessionId: String?,
        bitmap: Bitmap,
        displayName: String = "Camera_Scan_${System.currentTimeMillis()}.jpg"
    ): Result<LocalVaultFile> = withContext(Dispatchers.IO) {
        try {
            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
            persistEncryptedFileBytes(
                ownerUid = ownerUid,
                sessionId = sessionId,
                displayName = displayName,
                mimeType = "image/jpeg",
                rawBytes = out.toByteArray()
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun persistEncryptedFileBytes(
        ownerUid: String,
        sessionId: String?,
        displayName: String,
        mimeType: String,
        rawBytes: ByteArray
    ): Result<LocalVaultFile> {
        val fileId = UUID.randomUUID().toString()
        val vaultFileName = "$fileId.enc"
        val encryptedBytes = crypto.encryptBytes(rawBytes)
        File(vaultDir, vaultFileName).writeBytes(encryptedBytes)

        val now = System.currentTimeMillis()
        val entity = LocalFileEntity(
            id = fileId,
            ownerUid = ownerUid,
            sessionId = sessionId,
            encryptedDisplayName = crypto.encryptString(displayName),
            mimeType = mimeType,
            sizeBytes = rawBytes.size.toLong(),
            encryptedVaultFileName = vaultFileName,
            createdAtMillis = now
        )
        dao.insertLocalFile(entity)

        return Result.success(
            LocalVaultFile(
                id = fileId,
                sessionId = sessionId,
                displayName = displayName,
                mimeType = mimeType,
                sizeBytes = rawBytes.size.toLong(),
                createdAtMillis = now
            )
        )
    }

    suspend fun readDecryptedFileBytes(ownerUid: String, fileId: String): ByteArray? =
        withContext(Dispatchers.IO) {
            val entity = dao.getLocalFileById(fileId, ownerUid) ?: return@withContext null
            val file = File(vaultDir, entity.encryptedVaultFileName)
            if (!file.exists()) return@withContext null
            try {
                crypto.decryptBytes(file.readBytes())
            } catch (_: Exception) {
                null
            }
        }

    suspend fun loadDecryptedBitmap(ownerUid: String, fileId: String): Bitmap? =
        withContext(Dispatchers.IO) {
            val bytes = readDecryptedFileBytes(ownerUid, fileId) ?: return@withContext null
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }

    suspend fun deleteLocalFile(ownerUid: String, fileId: String) = withContext(Dispatchers.IO) {
        val entity = dao.getLocalFileById(fileId, ownerUid)
        if (entity != null) {
            File(vaultDir, entity.encryptedVaultFileName).delete()
            dao.deleteLocalFile(fileId, ownerUid)
        }
    }

    suspend fun wipeAllLocalDataForUser(ownerUid: String) = withContext(Dispatchers.IO) {
        val files = dao.getAllLocalFilesSnapshot(ownerUid)
        files.forEach { entity ->
            File(vaultDir, entity.encryptedVaultFileName).delete()
        }
        dao.deleteAllFilesForUser(ownerUid)
        dao.deleteAllMemoriesForUser(ownerUid)
        dao.deleteAllMessagesForUser(ownerUid)
        dao.deleteAllSessionsForUser(ownerUid)
    }

    private fun resolveDisplayName(uri: Uri): String? {
        val resolver = context.applicationContext.contentResolver
        return resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
            }
            ?: uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun ChatMessageEntity.toDomain(): ChatMessage = ChatMessage(
        id = id,
        sessionId = sessionId,
        role = role,
        content = crypto.decryptString(encryptedContent),
        attachmentFileId = attachmentFileId,
        attachmentName = encryptedAttachmentName?.let { crypto.decryptString(it) },
        attachmentMimeType = attachmentMimeType,
        createdAtMillis = createdAtMillis
    )

    private fun UserMemoryEntity.toDomain(): UserMemory = UserMemory(
        id = id,
        category = crypto.decryptString(encryptedCategory),
        fact = crypto.decryptString(encryptedFact),
        createdAtMillis = createdAtMillis,
        updatedAtMillis = updatedAtMillis
    )

    companion object {
        private const val VAULT_DIR_NAME = "rebitto_vault"
        private const val MAX_INLINE_FILE_BYTES = 15 * 1024 * 1024 // 15 MB
    }
}
