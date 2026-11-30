package com.example.data.llm

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.example.data.local.LocalModelDao
import com.example.data.local.LocalModelEntity
import com.example.data.local.ModelDownloadStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID

/**
 * Coordinates Soren AI's proprietary 4-tier RBT model registry, automatic post-login
 * hardware-matched downloads via WorkManager, HTTP Range pause/resume, and SHA-256 verification.
 */
class ModelManagerRepository(
    context: Context,
    private val dao: LocalModelDao
) {
    private val appContext = context.applicationContext
    private val workManager = WorkManager.getInstance(appContext)
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val modelsDir: File
        get() = File(appContext.filesDir, ModelDownloadWorker.MODELS_DIR_NAME).apply {
            if (!exists()) mkdirs()
        }

    val models: Flow<List<LocalModelEntity>> = dao.observeAllModels()
    val activeModel: Flow<LocalModelEntity?> = dao.observeActiveModel()

    /**
     * Seeds the 4 proprietary RBT tiers (`rbt_lite`, `rbt_core`, `rbt_pro`, `rbt_infinity`),
     * seamlessly migrating any previously downloaded weights from legacy IDs so user downloads
     * are preserved while removing legacy non-RBT entries from the UI.
     */
    suspend fun ensureCatalogSeeded() = withContext(Dispatchers.IO) {
        dao.insertMissingModels(ModelCatalog.defaultModels)

        // Seamlessly migrate any already-downloaded legacy weight files to their RBT tier
        for ((legacyId, targetRbtId) in ModelCatalog.legacyToRbtMigrationMap) {
            val legacyRow = dao.getModelById(legacyId) ?: continue
            val targetRow = dao.getModelById(targetRbtId)
            val legacyPath = legacyRow.localFilePath
            if (legacyRow.status == ModelDownloadStatus.READY &&
                !legacyPath.isNullOrBlank() &&
                File(legacyPath).exists() &&
                targetRow != null &&
                targetRow.status != ModelDownloadStatus.READY
            ) {
                val targetFile = File(modelsDir, "$targetRbtId.litertlm")
                val sourceFile = File(legacyPath)
                val migratedFile = if (sourceFile.renameTo(targetFile)) targetFile else sourceFile
                dao.markReady(
                    modelId = targetRbtId,
                    localFilePath = migratedFile.absolutePath,
                    fileSizeBytes = migratedFile.length(),
                    verifiedSha256 = legacyRow.verifiedSha256.orEmpty()
                )
                if (legacyRow.isActive || dao.getActiveModelSnapshot() == null) {
                    dao.setActiveModel(targetRbtId)
                }
            }
        }

        // Remove legacy non-RBT catalog entries so only proprietary RBT tiers appear
        for (legacyId in ModelCatalog.legacyModelIds) {
            workManager.cancelUniqueWork("rebitto_model_dl_$legacyId")
            dao.deleteModelEntry(legacyId)
        }

        // Reconcile any stale READY state if the local file was externally removed
        for (defaultModel in ModelCatalog.defaultModels) {
            val existing = dao.getModelById(defaultModel.modelId) ?: continue
            if (existing.status == ModelDownloadStatus.READY) {
                val path = existing.localFilePath
                if (path.isNullOrBlank() || !File(path).exists()) {
                    dao.resetModel(existing.modelId)
                }
            }
        }
    }

    /**
     * Automatically triggers a background WorkManager download for the device's hardware-matched
     * RBT model immediately after login if no RBT model is ready or currently downloading.
     * Respects manual user pause/delete choices.
     */
    suspend fun ensureAutoDownloadRecommendedModel(
        profile: DeviceHardwareProfile
    ): String? = withContext(Dispatchers.IO) {
        ensureCatalogSeeded()
        val allModels = dao.getAllModelsSnapshot()

        // Do not auto-start if any model is already ready, queued, downloading, verifying, or paused
        val hasReadyOrActive = allModels.any {
            it.status == ModelDownloadStatus.READY ||
                it.status == ModelDownloadStatus.QUEUED ||
                it.status == ModelDownloadStatus.DOWNLOADING ||
                it.status == ModelDownloadStatus.VERIFYING ||
                it.status == ModelDownloadStatus.PAUSED
        }
        if (hasReadyOrActive) return@withContext null

        // Respect explicit manual cancellation by the user
        if (prefs.getBoolean(KEY_AUTO_DOWNLOAD_DISMISSED, false)) {
            return@withContext null
        }

        val targetModelId = profile.bestFittingRbtModelId()
        startOrResumeDownload(targetModelId)
        targetModelId
    }

    suspend fun startOrResumeDownload(modelId: String) = withContext(Dispatchers.IO) {
        prefs.edit().putBoolean(KEY_AUTO_DOWNLOAD_DISMISSED, false).apply()
        dao.updateStatus(modelId, ModelDownloadStatus.QUEUED, null)

        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .setRequiresStorageNotLow(true)
            .build()

        val request = OneTimeWorkRequestBuilder<ModelDownloadWorker>()
            .setConstraints(constraints)
            .setInputData(
                workDataOf(ModelDownloadWorker.KEY_MODEL_ID to modelId)
            )
            .addTag(ModelDownloadWorker.uniqueWorkName(modelId))
            .build()

        workManager.enqueueUniqueWork(
            ModelDownloadWorker.uniqueWorkName(modelId),
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    suspend fun pauseDownload(modelId: String) = withContext(Dispatchers.IO) {
        prefs.edit().putBoolean(KEY_AUTO_DOWNLOAD_DISMISSED, true).apply()
        workManager.cancelUniqueWork(ModelDownloadWorker.uniqueWorkName(modelId))
        val partFile = File(modelsDir, "$modelId.part")
        val existing = dao.getModelById(modelId)
        val downloaded = if (partFile.exists()) partFile.length() else (existing?.downloadedBytes ?: 0L)
        val total = (existing?.totalBytes ?: 0L).coerceAtLeast(existing?.estimatedSizeBytes ?: 0L)
        dao.markPaused(modelId, downloaded, total)
    }

    suspend fun selectActiveModel(modelId: String) = withContext(Dispatchers.IO) {
        dao.setActiveModel(modelId)
    }

    suspend fun deleteModelFiles(modelId: String) = withContext(Dispatchers.IO) {
        prefs.edit().putBoolean(KEY_AUTO_DOWNLOAD_DISMISSED, true).apply()
        workManager.cancelUniqueWork(ModelDownloadWorker.uniqueWorkName(modelId))
        File(modelsDir, "$modelId.litertlm").delete()
        File(modelsDir, "$modelId.part").delete()
        val isCustom = modelId.startsWith("custom_")
        if (isCustom) {
            dao.deleteModelEntry(modelId)
        } else {
            dao.resetModel(modelId)
        }
    }

    /**
     * Imports a user-provided local RBT weight file via Storage Access Framework into
     * app-private storage, computes its SHA-256 digest, and activates it.
     */
    suspend fun importLocalModelFile(uri: Uri): Result<LocalModelEntity> = withContext(Dispatchers.IO) {
        try {
            val resolver = appContext.contentResolver
            val rawName = resolveFileName(uri) ?: "Custom RBT.litertlm"
            if (!rawName.endsWith(".litertlm", ignoreCase = true) &&
                !rawName.endsWith(".task", ignoreCase = true)
            ) {
                return@withContext Result.failure(
                    IllegalArgumentException("Select a valid on-device RBT weight file (.litertlm).")
                )
            }

            val modelId = "custom_${UUID.randomUUID().toString().take(8)}"
            val destFile = File(modelsDir, "$modelId.litertlm")
            val digest = MessageDigest.getInstance("SHA-256")
            var totalBytes = 0L

            resolver.openInputStream(uri)?.use { input ->
                FileOutputStream(destFile).use { output ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        totalBytes += read
                        if (totalBytes > ModelCatalog.MAX_MODEL_SIZE_BYTES) {
                            destFile.delete()
                            return@withContext Result.failure(
                                IllegalArgumentException("Model file exceeds the on-device storage safety limit.")
                            )
                        }
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                    }
                }
            } ?: return@withContext Result.failure(IllegalStateException("Could not open selected file."))

            val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
            val cleanDisplayName = SorenOutputSanitizer.sanitizeComplete(
                rawName.removeSuffix(".litertlm").removeSuffix(".task")
            ).ifBlank { "RBT Custom" }

            val entity = LocalModelEntity(
                modelId = modelId,
                displayName = cleanDisplayName,
                family = "RBT",
                parameterCount = "Custom",
                quantization = "INT4",
                description = "Imported directly from local device storage.",
                huggingFaceRepo = "",
                fileName = "$modelId.litertlm",
                downloadUrl = "",
                estimatedSizeBytes = totalBytes,
                totalBytes = totalBytes,
                downloadedBytes = totalBytes,
                status = ModelDownloadStatus.READY,
                localFilePath = destFile.absolutePath,
                expectedSha256 = sha256,
                verifiedSha256 = sha256,
                isActive = false,
                requiresHfToken = false,
                minRamGb = 4,
                updatedAtMillis = System.currentTimeMillis()
            )
            dao.upsertModel(entity)
            dao.setActiveModel(modelId)
            Result.success(entity.copy(isActive = true))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun resolveFileName(uri: Uri): String? {
        return appContext.contentResolver
            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
            } ?: uri.lastPathSegment?.substringAfterLast('/')
    }

    companion object {
        private const val PREFS_NAME = "soren_rbt_manager_prefs"
        private const val KEY_AUTO_DOWNLOAD_DISMISSED = "auto_download_dismissed"
    }
}
