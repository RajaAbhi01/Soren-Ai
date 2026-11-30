package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface LocalModelDao {

    @Query("SELECT * FROM local_models ORDER BY minRamGb ASC, estimatedSizeBytes ASC")
    fun observeAllModels(): Flow<List<LocalModelEntity>>

    @Query("SELECT * FROM local_models WHERE isActive = 1 AND status = 'READY' LIMIT 1")
    fun observeActiveModel(): Flow<LocalModelEntity?>

    @Query("SELECT * FROM local_models WHERE isActive = 1 AND status = 'READY' LIMIT 1")
    suspend fun getActiveModelSnapshot(): LocalModelEntity?

    @Query("SELECT * FROM local_models ORDER BY minRamGb ASC, estimatedSizeBytes ASC")
    suspend fun getAllModelsSnapshot(): List<LocalModelEntity>

    @Query("SELECT * FROM local_models WHERE modelId = :modelId LIMIT 1")
    suspend fun getModelById(modelId: String): LocalModelEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMissingModels(models: List<LocalModelEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertModel(model: LocalModelEntity)

    @Query(
        """
        UPDATE local_models
        SET status = :status,
            errorMessage = :errorMessage,
            updatedAtMillis = :updatedAtMillis
        WHERE modelId = :modelId
        """
    )
    suspend fun updateStatus(
        modelId: String,
        status: String,
        errorMessage: String? = null,
        updatedAtMillis: Long = System.currentTimeMillis()
    )

    @Query(
        """
        UPDATE local_models
        SET status = 'DOWNLOADING',
            fileName = :fileName,
            downloadUrl = :downloadUrl,
            downloadedBytes = :downloadedBytes,
            totalBytes = :totalBytes,
            expectedSha256 = COALESCE(:expectedSha256, expectedSha256),
            errorMessage = NULL,
            updatedAtMillis = :updatedAtMillis
        WHERE modelId = :modelId
        """
    )
    suspend fun updateDownloadProgress(
        modelId: String,
        fileName: String,
        downloadUrl: String,
        downloadedBytes: Long,
        totalBytes: Long,
        expectedSha256: String?,
        updatedAtMillis: Long = System.currentTimeMillis()
    )

    @Query(
        """
        UPDATE local_models
        SET status = 'PAUSED',
            downloadedBytes = :downloadedBytes,
            totalBytes = :totalBytes,
            errorMessage = NULL,
            updatedAtMillis = :updatedAtMillis
        WHERE modelId = :modelId
        """
    )
    suspend fun markPaused(
        modelId: String,
        downloadedBytes: Long,
        totalBytes: Long,
        updatedAtMillis: Long = System.currentTimeMillis()
    )

    @Query(
        """
        UPDATE local_models
        SET status = 'READY',
            localFilePath = :localFilePath,
            downloadedBytes = :fileSizeBytes,
            totalBytes = :fileSizeBytes,
            verifiedSha256 = :verifiedSha256,
            expectedSha256 = COALESCE(expectedSha256, :verifiedSha256),
            errorMessage = NULL,
            updatedAtMillis = :updatedAtMillis
        WHERE modelId = :modelId
        """
    )
    suspend fun markReady(
        modelId: String,
        localFilePath: String,
        fileSizeBytes: Long,
        verifiedSha256: String,
        updatedAtMillis: Long = System.currentTimeMillis()
    )

    @Query("UPDATE local_models SET isActive = 0")
    suspend fun clearAllActiveFlags()

    @Query("UPDATE local_models SET isActive = 1 WHERE modelId = :modelId AND status = 'READY'")
    suspend fun markActiveFlag(modelId: String)

    @Transaction
    suspend fun setActiveModel(modelId: String) {
        clearAllActiveFlags()
        markActiveFlag(modelId)
    }

    @Query(
        """
        UPDATE local_models
        SET status = 'NOT_DOWNLOADED',
            downloadedBytes = 0,
            totalBytes = 0,
            localFilePath = NULL,
            verifiedSha256 = NULL,
            isActive = 0,
            errorMessage = NULL,
            updatedAtMillis = :updatedAtMillis
        WHERE modelId = :modelId
        """
    )
    suspend fun resetModel(
        modelId: String,
        updatedAtMillis: Long = System.currentTimeMillis()
    )

    @Query("DELETE FROM local_models WHERE modelId = :modelId")
    suspend fun deleteModelEntry(modelId: String)
}
