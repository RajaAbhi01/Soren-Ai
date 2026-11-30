package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface LocalVaultDao {

    @Query("SELECT * FROM chat_sessions WHERE ownerUid = :ownerUid ORDER BY isPinned DESC, updatedAtMillis DESC")
    fun observeSessions(ownerUid: String): Flow<List<ChatSessionEntity>>

    @Query("SELECT * FROM chat_sessions WHERE id = :sessionId AND ownerUid = :ownerUid LIMIT 1")
    suspend fun getSessionById(sessionId: String, ownerUid: String): ChatSessionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSession(session: ChatSessionEntity)

    @Query("UPDATE chat_sessions SET encryptedTitle = :encryptedTitle, updatedAtMillis = :updatedAtMillis WHERE id = :sessionId AND ownerUid = :ownerUid")
    suspend fun updateSessionTitle(sessionId: String, ownerUid: String, encryptedTitle: String, updatedAtMillis: Long)

    @Query("UPDATE chat_sessions SET isPinned = :isPinned WHERE id = :sessionId AND ownerUid = :ownerUid")
    suspend fun updateSessionPinned(sessionId: String, ownerUid: String, isPinned: Boolean)

    @Query("UPDATE chat_sessions SET updatedAtMillis = :updatedAtMillis, messageCount = messageCount + 1 WHERE id = :sessionId AND ownerUid = :ownerUid")
    suspend fun bumpSessionActivity(sessionId: String, ownerUid: String, updatedAtMillis: Long)

    @Query("DELETE FROM chat_sessions WHERE id = :sessionId AND ownerUid = :ownerUid")
    suspend fun deleteSession(sessionId: String, ownerUid: String)

    @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId AND ownerUid = :ownerUid ORDER BY createdAtMillis ASC")
    fun observeMessages(sessionId: String, ownerUid: String): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId AND ownerUid = :ownerUid ORDER BY createdAtMillis ASC")
    suspend fun getMessagesSnapshot(sessionId: String, ownerUid: String): List<ChatMessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: ChatMessageEntity)

    @Query("SELECT COUNT(*) FROM chat_messages WHERE ownerUid = :ownerUid")
    fun observeMessageCount(ownerUid: String): Flow<Int>

    @Query("SELECT * FROM local_files WHERE ownerUid = :ownerUid ORDER BY createdAtMillis DESC")
    fun observeLocalFiles(ownerUid: String): Flow<List<LocalFileEntity>>

    @Query("SELECT * FROM local_files WHERE id = :fileId AND ownerUid = :ownerUid LIMIT 1")
    suspend fun getLocalFileById(fileId: String, ownerUid: String): LocalFileEntity?

    @Query("SELECT * FROM local_files WHERE ownerUid = :ownerUid")
    suspend fun getAllLocalFilesSnapshot(ownerUid: String): List<LocalFileEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLocalFile(file: LocalFileEntity)

    @Query("DELETE FROM local_files WHERE id = :fileId AND ownerUid = :ownerUid")
    suspend fun deleteLocalFile(fileId: String, ownerUid: String)

    // --- On-Device Personal Memory ---
    @Query("SELECT * FROM user_memories WHERE ownerUid = :ownerUid ORDER BY updatedAtMillis DESC")
    fun observeUserMemories(ownerUid: String): Flow<List<UserMemoryEntity>>

    @Query("SELECT * FROM user_memories WHERE ownerUid = :ownerUid ORDER BY updatedAtMillis DESC")
    suspend fun getUserMemoriesSnapshot(ownerUid: String): List<UserMemoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertUserMemory(memory: UserMemoryEntity)

    @Query("DELETE FROM user_memories WHERE id = :memoryId AND ownerUid = :ownerUid")
    suspend fun deleteUserMemory(memoryId: String, ownerUid: String)

    @Query("DELETE FROM user_memories WHERE ownerUid = :ownerUid")
    suspend fun deleteAllMemoriesForUser(ownerUid: String)

    @Query("DELETE FROM chat_messages WHERE ownerUid = :ownerUid")
    suspend fun deleteAllMessagesForUser(ownerUid: String)

    @Query("DELETE FROM chat_sessions WHERE ownerUid = :ownerUid")
    suspend fun deleteAllSessionsForUser(ownerUid: String)

    @Query("DELETE FROM local_files WHERE ownerUid = :ownerUid")
    suspend fun deleteAllFilesForUser(ownerUid: String)
}
