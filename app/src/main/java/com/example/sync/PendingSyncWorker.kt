package com.example.sync

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.data.remote.AppConfigRepository
import com.example.data.remote.UserAccountRepository
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

/**
 * Offline-first `WorkManager` worker constrained to `NetworkType.CONNECTED`.
 *
 * Whenever internet connectivity is available, atomically drains:
 * 1. Local `pendingChatCount` + device/FCM metadata into `/users/{uid}` (`totalChats` via `FieldValue.increment`).
 * 2. Local Custom Ad (per-ad ID + global totals) and AdMob Native Ad impressions/clicks into `/app_config/ads`.
 *
 * Strictly privacy-safe: zero chat text, prompts, attachments, or memories are ever uploaded.
 */
class PendingSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val uid = Firebase.auth.currentUser?.uid
        if (uid.isNullOrBlank()) {
            // Wait quietly until user signs in; MainActivity re-enqueues sync after sign-in.
            return Result.success()
        }

        val store = OfflineSyncStore.getInstance(applicationContext)
        val userRepo = UserAccountRepository(applicationContext)
        val configRepo = AppConfigRepository.getInstance(applicationContext)

        var shouldRetry = false

        // 1. Flush pendingChatCount + device/model/FCM telemetry to users/{uid}
        val userSnapshot = store.snapshotUserSync(uid)
        if (userSnapshot.hasWork) {
            val userResult = userRepo.syncTelemetryBatch(
                chatDelta = userSnapshot.pendingChatCount,
                activeRbtModel = userSnapshot.activeRbtModel,
                deviceRamGb = userSnapshot.deviceRamGb,
                fcmToken = userSnapshot.fcmToken
            )
            userResult.fold(
                onSuccess = {
                    store.confirmUserSyncFlushed(userSnapshot)
                    Log.d(TAG, "Flushed user telemetry: +${userSnapshot.pendingChatCount} chats")
                },
                onFailure = { error ->
                    if (error is CancellationException) throw error
                    if (isTransientError(error)) {
                        shouldRetry = true
                    } else {
                        Log.w(TAG, "Deferred user telemetry sync: ${error.message}")
                    }
                }
            )
        }

        // 2. Flush Custom Ad & AdMob Native Ad impressions/clicks to app_config/ads
        val adSnapshot = store.snapshotAdMetrics()
        if (adSnapshot.hasWork) {
            val adResult = configRepo.flushAdMetrics(
                admobImpressions = adSnapshot.admobImpressions,
                admobClicks = adSnapshot.admobClicks,
                customGlobalImpressions = adSnapshot.customGlobalImpressions,
                customGlobalClicks = adSnapshot.customGlobalClicks,
                perAdImpressions = adSnapshot.perAdImpressions,
                perAdClicks = adSnapshot.perAdClicks
            )
            adResult.fold(
                onSuccess = { flushed ->
                    if (flushed) {
                        store.confirmAdMetricsFlushed(adSnapshot)
                        Log.d(
                            TAG,
                            "Flushed ad metrics: admob(${adSnapshot.admobImpressions}v/${adSnapshot.admobClicks}c), " +
                                "custom(${adSnapshot.customGlobalImpressions}v/${adSnapshot.customGlobalClicks}c)"
                        )
                    }
                },
                onFailure = { error ->
                    if (error is CancellationException) throw error
                    if (isTransientError(error)) {
                        shouldRetry = true
                    } else {
                        Log.w(TAG, "Deferred ad metrics sync: ${error.message}")
                    }
                }
            )
        }

        return if (shouldRetry && runAttemptCount < MAX_RETRY_ATTEMPTS) {
            Result.retry()
        } else {
            Result.success()
        }
    }

    private fun isTransientError(error: Throwable): Boolean {
        val fsCode = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
            ?.code
        return when (fsCode) {
            FirebaseFirestoreException.Code.UNAVAILABLE,
            FirebaseFirestoreException.Code.DEADLINE_EXCEEDED,
            FirebaseFirestoreException.Code.ABORTED,
            FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED,
            null -> true
            else -> false
        }
    }

    companion object {
        private const val TAG = "PendingSyncWorker"
        private const val MAX_RETRY_ATTEMPTS = 5
    }
}

/**
 * Public entry point for recording offline-safe usage counts, ad telemetry, and device metadata,
 * and scheduling the connected `PendingSyncWorker`.
 */
object AdminSyncScheduler {

    private const val UNIQUE_WORK_NAME = "soren_admin_pending_sync"

    fun recordChatCompleted(context: Context, uid: String) {
        if (uid.isBlank()) return
        OfflineSyncStore.getInstance(context).incrementPendingChatCount(uid, 1L)
        enqueueFlush(context)
    }

    fun queueDeviceMetadata(
        context: Context,
        activeRbtModel: String? = null,
        deviceRamGb: Double? = null,
        fcmToken: String? = null
    ) {
        OfflineSyncStore.getInstance(context).queueDeviceMetadata(
            activeRbtModel = activeRbtModel,
            deviceRamGb = deviceRamGb,
            fcmToken = fcmToken
        )
        enqueueFlush(context)
    }

    fun recordCustomAdImpression(context: Context, adId: String) {
        OfflineSyncStore.getInstance(context).incrementCustomAdImpression(adId)
        enqueueFlush(context)
    }

    fun recordCustomAdClick(context: Context, adId: String) {
        OfflineSyncStore.getInstance(context).incrementCustomAdClick(adId)
        enqueueFlush(context)
    }

    fun recordAdMobImpression(context: Context) {
        OfflineSyncStore.getInstance(context).incrementAdMobImpression()
        enqueueFlush(context)
    }

    fun recordAdMobClick(context: Context) {
        OfflineSyncStore.getInstance(context).incrementAdMobClick()
        enqueueFlush(context)
    }

    fun enqueueFlush(context: Context) {
        runCatching {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = OneTimeWorkRequestBuilder<PendingSyncWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15L, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                UNIQUE_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request
            )
        }
    }
}
