package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "chat_sessions",
    indices = [Index(value = ["ownerUid", "updatedAtMillis"])]
)
data class ChatSessionEntity(
    @PrimaryKey val id: String,
    val ownerUid: String,
    val encryptedTitle: String,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val messageCount: Int = 0,
    val isPinned: Boolean = false
)

@Entity(
    tableName = "chat_messages",
    foreignKeys = [
        ForeignKey(
            entity = ChatSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["sessionId", "createdAtMillis"]),
        Index(value = ["ownerUid"])
    ]
)
data class ChatMessageEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    val ownerUid: String,
    val role: String, // "user" or "model"
    val encryptedContent: String,
    val attachmentFileId: String? = null,
    val encryptedAttachmentName: String? = null,
    val attachmentMimeType: String? = null,
    val createdAtMillis: Long
)

@Entity(
    tableName = "local_files",
    indices = [
        Index(value = ["ownerUid", "createdAtMillis"]),
        Index(value = ["sessionId"])
    ]
)
data class LocalFileEntity(
    @PrimaryKey val id: String,
    val ownerUid: String,
    val sessionId: String?,
    val encryptedDisplayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val encryptedVaultFileName: String,
    val createdAtMillis: Long
)

/**
 * AES-256-GCM encrypted on-device personal memory facts remembered across chats.
 * 100% local to the user's phone — never transmitted to any server.
 */
@Entity(
    tableName = "user_memories",
    indices = [Index(value = ["ownerUid", "updatedAtMillis"])]
)
data class UserMemoryEntity(
    @PrimaryKey val id: String,
    val ownerUid: String,
    val encryptedCategory: String,
    val encryptedFact: String,
    val createdAtMillis: Long,
    val updatedAtMillis: Long
)

@Entity(tableName = "local_models")
data class LocalModelEntity(
    @PrimaryKey val modelId: String,
    val displayName: String,
    val family: String,
    val parameterCount: String,
    val quantization: String,
    val description: String,
    val huggingFaceRepo: String,
    val fileName: String,
    val downloadUrl: String,
    val estimatedSizeBytes: Long,
    val totalBytes: Long = 0L,
    val downloadedBytes: Long = 0L,
    val status: String = ModelDownloadStatus.NOT_DOWNLOADED,
    val localFilePath: String? = null,
    val expectedSha256: String? = null,
    val verifiedSha256: String? = null,
    val isActive: Boolean = false,
    val requiresHfToken: Boolean = false,
    val minRamGb: Int = 4,
    val errorMessage: String? = null,
    val updatedAtMillis: Long = 0L
)

object ModelDownloadStatus {
    const val NOT_DOWNLOADED = "NOT_DOWNLOADED"
    const val QUEUED = "QUEUED"
    const val DOWNLOADING = "DOWNLOADING"
    const val PAUSED = "PAUSED"
    const val VERIFYING = "VERIFYING"
    const val READY = "READY"
    const val FAILED = "FAILED"
}
