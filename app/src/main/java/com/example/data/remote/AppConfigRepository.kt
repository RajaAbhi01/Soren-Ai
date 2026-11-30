package com.example.data.remote

import android.content.Context
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await

/**
 * Real-time Firestore listener repository for `/app_config/ads` and `/app_config/distribution`.
 *
 * - Uses `addSnapshotListener` backed by Firestore's local offline disk cache so any Admin Panel
 *   add/edit/delete of custom ads or adMode updates inside Soren AI immediately without an app update.
 * - Strictly gated behind authenticated Firebase sessions (`startListening` / `stopListening`).
 * - Atomically syncs offline-queued AdMob + Custom Ad impression & click deltas back to `/app_config/ads`.
 */
class AppConfigRepository private constructor(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    private val _adsConfig = MutableStateFlow(RemoteAdsConfig())
    val adsConfig: StateFlow<RemoteAdsConfig> = _adsConfig.asStateFlow()

    private val _distributionConfig = MutableStateFlow(RemoteDistributionConfig())
    val distributionConfig: StateFlow<RemoteDistributionConfig> = _distributionConfig.asStateFlow()

    private val listenerLock = Any()
    private var adsRegistration: ListenerRegistration? = null
    private var distributionRegistration: ListenerRegistration? = null
    private var activeListenerUid: String? = null

    fun startListening() {
        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank()) return

        synchronized(listenerLock) {
            if (activeListenerUid == uid && adsRegistration != null && distributionRegistration != null) {
                return
            }
            stopListeningLocked()
            activeListenerUid = uid

            adsRegistration = db.collection(COLLECTION_APP_CONFIG)
                .document(DOC_ADS)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        if (auth.currentUser?.uid == uid) {
                            handleFirestoreError(error, OperationType.GET, PATH_ADS)
                        }
                        return@addSnapshotListener
                    }
                    if (snapshot != null) {
                        _adsConfig.value = AppConfigMapper.mapAdsConfig(snapshot)
                        Log.d(
                            TAG,
                            "Synced app_config/ads (fromCache=${snapshot.metadata.isFromCache}, " +
                                "mode=${_adsConfig.value.adMode}, activeCustomAds=${_adsConfig.value.activeCustomAds.size})"
                        )
                    }
                }

            distributionRegistration = db.collection(COLLECTION_APP_CONFIG)
                .document(DOC_DISTRIBUTION)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        if (auth.currentUser?.uid == uid) {
                            handleFirestoreError(error, OperationType.GET, PATH_DISTRIBUTION)
                        }
                        return@addSnapshotListener
                    }
                    if (snapshot != null) {
                        _distributionConfig.value = AppConfigMapper.mapDistributionConfig(snapshot)
                    }
                }
        }
    }

    fun stopListening() {
        synchronized(listenerLock) {
            stopListeningLocked()
        }
    }

    private fun stopListeningLocked() {
        adsRegistration?.remove()
        adsRegistration = null
        distributionRegistration?.remove()
        distributionRegistration = null
        activeListenerUid = null
    }

    /**
     * Atomically increments global AdMob + Custom Ad impressions/clicks and per-ad ID counters
     * inside `/app_config/ads` using `SetOptions.merge()`.
     */
    suspend fun flushAdMetrics(
        admobImpressions: Long,
        admobClicks: Long,
        customGlobalImpressions: Long,
        customGlobalClicks: Long,
        perAdImpressions: Map<String, Long>,
        perAdClicks: Map<String, Long>
    ): Result<Boolean> {
        val hasMetrics = admobImpressions > 0L ||
            admobClicks > 0L ||
            customGlobalImpressions > 0L ||
            customGlobalClicks > 0L ||
            perAdImpressions.values.any { it > 0L } ||
            perAdClicks.values.any { it > 0L }
        if (!hasMetrics) return Result.success(true)

        return try {
            val uid = auth.currentUser?.uid
            check(!uid.isNullOrBlank()) { "User must be signed in before syncing ad metrics." }

            val docRef = db.collection(COLLECTION_APP_CONFIG).document(DOC_ADS)

            // Verify the Admin Panel has initialized app_config/ads before updating metric counters
            // so non-admin clients never trigger an unauthorized document create.
            val currentDoc = docRef.get().await()
            if (!currentDoc.exists()) {
                Log.d(TAG, "Skipping ad metric flush until Admin Panel creates app_config/ads.")
                return Result.success(false)
            }

            val payload = LinkedHashMap<String, Any>()
            val totalImp = admobImpressions + customGlobalImpressions
            val totalClk = admobClicks + customGlobalClicks

            if (admobImpressions > 0L) payload["admobImpressions"] = FieldValue.increment(admobImpressions)
            if (admobClicks > 0L) payload["admobClicks"] = FieldValue.increment(admobClicks)
            if (customGlobalImpressions > 0L) payload["customAdImpressions"] = FieldValue.increment(customGlobalImpressions)
            if (customGlobalClicks > 0L) payload["customAdClicks"] = FieldValue.increment(customGlobalClicks)
            if (totalImp > 0L) payload["totalImpressions"] = FieldValue.increment(totalImp)
            if (totalClk > 0L) payload["totalClicks"] = FieldValue.increment(totalClk)

            val allAdIds = (perAdImpressions.keys + perAdClicks.keys)
                .map { AppConfigMapper.sanitizeAdId(it, 0) }
                .filter { it.isNotBlank() }
                .distinct()

            if (allAdIds.isNotEmpty()) {
                val perAdStatsMap = LinkedHashMap<String, Any>()
                for (adId in allAdIds) {
                    val impDelta = perAdImpressions[adId] ?: 0L
                    val clkDelta = perAdClicks[adId] ?: 0L
                    if (impDelta <= 0L && clkDelta <= 0L) continue
                    val adEntry = LinkedHashMap<String, Any>()
                    if (impDelta > 0L) adEntry["impressions"] = FieldValue.increment(impDelta)
                    if (clkDelta > 0L) adEntry["clicks"] = FieldValue.increment(clkDelta)
                    perAdStatsMap[adId] = adEntry
                }
                if (perAdStatsMap.isNotEmpty()) {
                    payload["customAdStats"] = perAdStatsMap
                }
            }

            payload["lastMetricSyncAt"] = FieldValue.serverTimestamp()
            docRef.set(payload, SetOptions.merge()).await()
            Result.success(true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, PATH_ADS)
            Result.failure(e)
        }
    }

    companion object {
        private const val TAG = "AppConfigRepository"
        const val COLLECTION_APP_CONFIG = "app_config"
        const val DOC_ADS = "ads"
        const val DOC_DISTRIBUTION = "distribution"
        private const val PATH_ADS = "app_config/ads"
        private const val PATH_DISTRIBUTION = "app_config/distribution"

        @Volatile
        private var instance: AppConfigRepository? = null

        fun getInstance(context: Context): AppConfigRepository {
            return instance ?: synchronized(this) {
                instance ?: AppConfigRepository(
                    db = FirestoreProvider.getInstance(context.applicationContext)
                ).also { instance = it }
            }
        }
    }
}
