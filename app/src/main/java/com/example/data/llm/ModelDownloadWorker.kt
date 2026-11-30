package com.example.data.llm

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.R
import com.example.data.local.LocalModelEntity
import com.example.data.local.ModelDownloadStatus
import com.example.data.local.RebittoLocalDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

private data class ResolvedModelAsset(
    val downloadUrl: String,
    val expectedSizeBytes: Long,
    val expectedSha256: String?
)

/**
 * WorkManager background worker downloading Soren AI RBT INT4 on-device weights
 * with HTTP Range pause/resume, foreground progress notifications, and full SHA-256 verification.
 * Never logs or exposes raw upstream repo names or open-source filenames.
 */
class ModelDownloadWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    private val dao = RebittoLocalDatabase.getInstance(appContext).localModelDao()
    private val modelsDir: File
        get() = File(applicationContext.filesDir, MODELS_DIR_NAME).apply {
            if (!exists()) mkdirs()
        }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val modelId = inputData.getString(KEY_MODEL_ID) ?: return@withContext Result.failure()
        val model = dao.getModelById(modelId) ?: return@withContext Result.failure()
        val rbtDisplayName = model.displayName
        val localStoredName = "$modelId.litertlm"

        val partFile = File(modelsDir, "$modelId.part")
        val finalFile = File(modelsDir, localStoredName)

        promoteToForegroundSafe(rbtDisplayName, progressPercent = 0, indeterminate = true)

        try {
            // 1. Resolve authoritative remote weight package & SHA-256 digest
            val resolved = resolveRemoteWeightAsset(model)
            val targetUrl = resolved.downloadUrl
            var expectedSha256 = resolved.expectedSha256 ?: model.expectedSha256
            var expectedTotalBytes = resolved.expectedSizeBytes.takeIf { it > 0L }
                ?: model.totalBytes.takeIf { it > 0L }
                ?: model.estimatedSizeBytes

            if (expectedTotalBytes > ModelCatalog.MAX_MODEL_SIZE_BYTES) {
                val msg = "$rbtDisplayName exceeds the on-device download safety limit."
                dao.updateStatus(modelId, ModelDownloadStatus.FAILED, msg)
                return@withContext Result.failure(workDataOf(KEY_ERROR to msg))
            }

            var existingBytes = if (partFile.exists()) partFile.length() else 0L
            if (expectedTotalBytes > 0L && existingBytes > expectedTotalBytes) {
                partFile.delete()
                existingBytes = 0L
            }

            dao.updateDownloadProgress(
                modelId = modelId,
                fileName = localStoredName,
                downloadUrl = targetUrl,
                downloadedBytes = existingBytes,
                totalBytes = expectedTotalBytes,
                expectedSha256 = expectedSha256
            )

            // 2. Execute resumable HTTP Range download unless already fully downloaded
            val alreadyComplete = expectedTotalBytes > 0L && existingBytes == expectedTotalBytes
            if (!alreadyComplete) {
                val connection = openDownloadConnection(targetUrl, existingBytes)
                try {
                    val responseCode = connection.responseCode
                    if (responseCode == HttpURLConnection.HTTP_UNAUTHORIZED ||
                        responseCode == HttpURLConnection.HTTP_FORBIDDEN
                    ) {
                        val message = "Unable to reach $rbtDisplayName weight package right now (HTTP $responseCode). Please retry shortly."
                        dao.updateStatus(modelId, ModelDownloadStatus.FAILED, message)
                        return@withContext Result.failure(workDataOf(KEY_ERROR to message))
                    }

                    val headerSha = extractSha256FromHeader(connection.getHeaderField("X-Linked-ETag"))
                        ?: extractSha256FromHeader(connection.getHeaderField("ETag"))
                    if (expectedSha256.isNullOrBlank() && headerSha != null) {
                        expectedSha256 = headerSha
                    }

                    val appendMode = when (responseCode) {
                        HttpURLConnection.HTTP_PARTIAL -> true
                        HttpURLConnection.HTTP_OK -> {
                            existingBytes = 0L
                            false
                        }
                        416 -> true
                        else -> {
                            val msg = "Download failed for $rbtDisplayName (HTTP $responseCode). Check your connection and retry."
                            dao.updateStatus(modelId, ModelDownloadStatus.FAILED, msg)
                            return@withContext Result.failure(workDataOf(KEY_ERROR to msg))
                        }
                    }

                    if (responseCode != 416) {
                        val contentLength = connection.contentLengthLong
                        if (contentLength > 0L) {
                            expectedTotalBytes = if (appendMode) existingBytes + contentLength else contentLength
                        }

                        var downloaded = existingBytes
                        var lastUiUpdateMs = 0L
                        var lastNotificationPercent = -1

                        BufferedInputStream(connection.inputStream, BUFFER_SIZE).use { input ->
                            FileOutputStream(partFile, appendMode).use { output ->
                                val buffer = ByteArray(BUFFER_SIZE)
                                while (true) {
                                    if (isStopped) {
                                        output.flush()
                                        dao.markPaused(modelId, downloaded, expectedTotalBytes)
                                        return@withContext Result.success()
                                    }
                                    val bytesRead = input.read(buffer)
                                    if (bytesRead == -1) break
                                    output.write(buffer, 0, bytesRead)
                                    downloaded += bytesRead

                                    val now = System.currentTimeMillis()
                                    if (now - lastUiUpdateMs >= PROGRESS_THROTTLE_MS) {
                                        lastUiUpdateMs = now
                                        val percent = if (expectedTotalBytes > 0L) {
                                            ((downloaded * 100L) / expectedTotalBytes).toInt().coerceIn(0, 100)
                                        } else 0

                                        dao.updateDownloadProgress(
                                            modelId = modelId,
                                            fileName = localStoredName,
                                            downloadUrl = targetUrl,
                                            downloadedBytes = downloaded,
                                            totalBytes = expectedTotalBytes,
                                            expectedSha256 = expectedSha256
                                        )
                                        setProgress(
                                            workDataOf(
                                                KEY_MODEL_ID to modelId,
                                                KEY_PROGRESS to percent,
                                                KEY_DOWNLOADED_BYTES to downloaded,
                                                KEY_TOTAL_BYTES to expectedTotalBytes
                                            )
                                        )
                                        if (percent != lastNotificationPercent) {
                                            lastNotificationPercent = percent
                                            promoteToForegroundSafe(
                                                rbtDisplayName,
                                                progressPercent = percent,
                                                indeterminate = expectedTotalBytes <= 0L
                                            )
                                        }
                                    }
                                }
                                output.flush()
                            }
                        }
                        existingBytes = downloaded
                    }
                } finally {
                    connection.disconnect()
                }
            }

            if (isStopped) {
                dao.markPaused(modelId, partFile.length(), expectedTotalBytes)
                return@withContext Result.success()
            }

            // 3. Cryptographic SHA-256 Verification before activating the downloaded RBT model
            dao.updateStatus(modelId, ModelDownloadStatus.VERIFYING, null)
            promoteToForegroundSafe(
                "$rbtDisplayName (Verifying integrity)",
                progressPercent = 100,
                indeterminate = true
            )

            val actualSize = partFile.length()
            if (actualSize < MIN_VALID_MODEL_BYTES) {
                partFile.delete()
                val msg = "Downloaded $rbtDisplayName package was incomplete. Tap Retry to download again."
                dao.updateStatus(modelId, ModelDownloadStatus.FAILED, msg)
                return@withContext Result.failure(workDataOf(KEY_ERROR to msg))
            }

            val actualSha256 = computeSha256(partFile)
            if (!expectedSha256.isNullOrBlank() &&
                !actualSha256.equals(expectedSha256, ignoreCase = true)
            ) {
                partFile.delete()
                val msg = "SHA-256 integrity check failed for $rbtDisplayName. Corrupted file was removed — tap Retry."
                Log.e(TAG, "SHA-256 mismatch for $rbtDisplayName")
                dao.updateStatus(modelId, ModelDownloadStatus.FAILED, msg)
                return@withContext Result.failure(workDataOf(KEY_ERROR to msg))
            }

            if (finalFile.exists()) finalFile.delete()
            if (!partFile.renameTo(finalFile)) {
                partFile.copyTo(finalFile, overwrite = true)
                partFile.delete()
            }

            dao.markReady(
                modelId = modelId,
                localFilePath = finalFile.absolutePath,
                fileSizeBytes = finalFile.length(),
                verifiedSha256 = actualSha256
            )

            // Automatically activate if no active RBT model is chosen yet
            if (dao.getActiveModelSnapshot() == null) {
                dao.setActiveModel(modelId)
            }

            Log.i(TAG, "$rbtDisplayName downloaded & SHA-256 verified")
            Result.success(workDataOf(KEY_MODEL_ID to modelId, KEY_SHA256 to actualSha256))
        } catch (e: CancellationException) {
            val savedBytes = if (partFile.exists()) partFile.length() else 0L
            dao.markPaused(modelId, savedBytes, model.totalBytes.coerceAtLeast(model.estimatedSizeBytes))
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Soren AI RBT download interrupted for $rbtDisplayName")
            val savedBytes = if (partFile.exists()) partFile.length() else 0L
            if (savedBytes > 0L) {
                dao.markPaused(modelId, savedBytes, model.totalBytes.coerceAtLeast(model.estimatedSizeBytes))
                dao.updateStatus(
                    modelId = modelId,
                    status = ModelDownloadStatus.PAUSED,
                    errorMessage = "Connection interrupted — tap Resume to continue $rbtDisplayName."
                )
            } else {
                dao.updateStatus(
                    modelId = modelId,
                    status = ModelDownloadStatus.FAILED,
                    errorMessage = "Could not download $rbtDisplayName. Check your internet connection and tap Retry."
                )
            }
            Result.failure(workDataOf(KEY_ERROR to "Download failed"))
        }
    }

    /**
     * Queries the remote weight manifest to resolve the verified INT4 package URL,
     * exact byte size, and SHA-256 checksum. Automatically falls back if a flagship
     * tier manifest isn't reachable.
     */
    private fun resolveRemoteWeightAsset(model: LocalModelEntity): ResolvedModelAsset {
        if (model.huggingFaceRepo.isBlank()) {
            return ResolvedModelAsset(
                downloadUrl = model.downloadUrl,
                expectedSizeBytes = model.estimatedSizeBytes,
                expectedSha256 = model.expectedSha256
            )
        }

        val primary = queryRepoManifest(model.huggingFaceRepo, model.downloadUrl.substringAfterLast('/'))
        if (primary != null) return primary

        // Resilient fallback for flagship tier if primary manifest is unavailable
        if (model.modelId == ModelCatalog.MODEL_ID_INFINITY) {
            val fallback = queryRepoManifest(
                ModelCatalog.FALLBACK_HIGH_TIER_REPO,
                ModelCatalog.FALLBACK_HIGH_TIER_FILE
            )
            if (fallback != null) return fallback
        }

        return ResolvedModelAsset(
            downloadUrl = model.downloadUrl,
            expectedSizeBytes = model.estimatedSizeBytes,
            expectedSha256 = model.expectedSha256
        )
    }

    private fun queryRepoManifest(repoPath: String, preferredFile: String): ResolvedModelAsset? {
        return try {
            val apiUrl = "https://huggingface.co/api/models/$repoPath/tree/main"
            val conn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 15_000
                requestMethod = "GET"
            }
            try {
                if (conn.responseCode != HttpURLConnection.HTTP_OK) return null
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val entries = JSONArray(body)

                var exactMatch: ResolvedModelAsset? = null
                var bestFallback: ResolvedModelAsset? = null
                var bestFallbackPath: String? = null

                for (i in 0 until entries.length()) {
                    val obj = entries.getJSONObject(i)
                    val path = obj.optString("path")
                    if (!path.endsWith(".litertlm", ignoreCase = true)) continue
                    if (path.contains("-web", ignoreCase = true) ||
                        path.contains("Tensor_G", ignoreCase = true) ||
                        path.contains("mediatek", ignoreCase = true) ||
                        path.contains("qualcomm", ignoreCase = true)
                    ) continue

                    val lfs = obj.optJSONObject("lfs")
                    val oid = lfs?.optString("oid")?.takeIf { isSha256Hex(it) }
                    val size = lfs?.optLong("size", 0L)?.takeIf { it > 0L }
                        ?: obj.optLong("size", 0L)
                    if (size > ModelCatalog.MAX_MODEL_SIZE_BYTES) continue

                    val asset = ResolvedModelAsset(
                        downloadUrl = "https://huggingface.co/$repoPath/resolve/main/$path",
                        expectedSizeBytes = size,
                        expectedSha256 = oid
                    )
                    if (path.equals(preferredFile, ignoreCase = true)) {
                        exactMatch = asset
                        break
                    }
                    val isInt4 = path.contains("q4", ignoreCase = true) || path.contains("int4", ignoreCase = true)
                    val prevIsInt4 = bestFallbackPath?.let {
                        it.contains("q4", ignoreCase = true) || it.contains("int4", ignoreCase = true)
                    } == true
                    if (bestFallback == null || (isInt4 && !prevIsInt4)) {
                        bestFallback = asset
                        bestFallbackPath = path
                    }
                }

                exactMatch ?: bestFallback
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Remote manifest lookup skipped; using default weight route")
            null
        }
    }

    private fun openDownloadConnection(
        urlStr: String,
        rangeStartByte: Long
    ): HttpURLConnection {
        var currentUrl = urlStr
        repeat(6) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 25_000
                readTimeout = 45_000
                requestMethod = "GET"
                if (rangeStartByte > 0L) {
                    setRequestProperty("Range", "bytes=$rangeStartByte-")
                }
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) return conn
                currentUrl = URL(URL(currentUrl), location).toString()
            } else {
                return conn
            }
        }
        error("Too many redirects while downloading RBT weights.")
    }

    private fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(HASH_BUFFER_SIZE)
        FileInputStream(file).use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun extractSha256FromHeader(rawHeader: String?): String? {
        if (rawHeader.isNullOrBlank()) return null
        val cleaned = rawHeader.trim().removePrefix("W/").trim('"')
        return cleaned.takeIf { isSha256Hex(it) }
    }

    private fun isSha256Hex(value: String): Boolean =
        value.length == 64 && value.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }

    private suspend fun promoteToForegroundSafe(
        modelDisplayName: String,
        progressPercent: Int,
        indeterminate: Boolean
    ) {
        try {
            ensureNotificationChannel()
            val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("Setting up $modelDisplayName")
                .setContentText(
                    if (indeterminate) "Preparing Soren AI on-device weights…"
                    else "$progressPercent% • Stored 100% privately on your phone"
                )
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setProgress(100, progressPercent, indeterminate)
                .build()

            val foregroundInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ForegroundInfo(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                ForegroundInfo(NOTIFICATION_ID, notification)
            }
            setForeground(foregroundInfo)
        } catch (e: Exception) {
            Log.w(TAG, "Running RBT model download without foreground notification")
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        "Soren AI — RBT Model Setup",
                        NotificationManager.IMPORTANCE_LOW
                    ).apply {
                        description = "Background progress for setting up Soren AI RBT on-device models."
                    }
                )
            }
        }
    }

    companion object {
        private const val TAG = "SorenModelWorker"
        const val MODELS_DIR_NAME = "litert_models"
        const val KEY_MODEL_ID = "model_id"
        const val KEY_PROGRESS = "progress"
        const val KEY_DOWNLOADED_BYTES = "downloaded_bytes"
        const val KEY_TOTAL_BYTES = "total_bytes"
        const val KEY_SHA256 = "sha256"
        const val KEY_ERROR = "error"

        private const val CHANNEL_ID = "soren_ai_rbt_downloads"
        private const val NOTIFICATION_ID = 4207
        private const val BUFFER_SIZE = 64 * 1024
        private const val HASH_BUFFER_SIZE = 128 * 1024
        private const val PROGRESS_THROTTLE_MS = 350L
        private const val MIN_VALID_MODEL_BYTES = 1_048_576L // 1 MB sanity floor

        fun uniqueWorkName(modelId: String): String = "soren_rbt_dl_$modelId"
    }
}
