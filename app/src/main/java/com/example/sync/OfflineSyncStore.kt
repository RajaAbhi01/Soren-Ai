package com.example.sync

import android.content.Context
import android.content.SharedPreferences
import com.example.data.remote.AppConfigMapper
import org.json.JSONObject
import kotlin.math.max

data class PendingUserSyncSnapshot(
    val uid: String,
    val pendingChatCount: Long,
    val fcmToken: String?,
    val activeRbtModel: String?,
    val deviceRamGb: Double?
) {
    val hasWork: Boolean
        get() = pendingChatCount > 0L ||
            !fcmToken.isNullOrBlank() ||
            !activeRbtModel.isNullOrBlank() ||
            (deviceRamGb != null && deviceRamGb > 0.0)
}

data class PendingAdMetricsSnapshot(
    val admobImpressions: Long,
    val admobClicks: Long,
    val customGlobalImpressions: Long,
    val customGlobalClicks: Long,
    val perAdImpressions: Map<String, Long>,
    val perAdClicks: Map<String, Long>
) {
    val hasWork: Boolean
        get() = admobImpressions > 0L ||
            admobClicks > 0L ||
            customGlobalImpressions > 0L ||
            customGlobalClicks > 0L ||
            perAdImpressions.values.any { it > 0L } ||
            perAdClicks.values.any { it > 0L }
}

/**
 * Thread-safe, crash-safe persistent local queue (`SharedPreferences`) for offline-first syncing of:
 * - `pendingChatCount` (per-UID, privacy-safe count only; zero chat text or memories)
 * - Device/FCM metadata (`fcmToken`, `activeRbtModel`, `deviceRamGb`)
 * - Custom Ad & AdMob Native Ad impressions and clicks (global totals + per-ad ID counters)
 */
class OfflineSyncStore private constructor(context: Context) {

    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )
    private val lock = Any()

    fun incrementPendingChatCount(uid: String, delta: Long = 1L) {
        if (uid.isBlank() || delta <= 0L) return
        synchronized(lock) {
            val key = chatCountKey(uid)
            val updated = prefs.getLong(key, 0L) + delta
            prefs.edit().putLong(key, updated).apply()
        }
    }

    fun getPendingChatCount(uid: String): Long {
        if (uid.isBlank()) return 0L
        synchronized(lock) {
            return prefs.getLong(chatCountKey(uid), 0L)
        }
    }

    fun queueDeviceMetadata(
        activeRbtModel: String? = null,
        deviceRamGb: Double? = null,
        fcmToken: String? = null
    ) {
        synchronized(lock) {
            val editor = prefs.edit()
            activeRbtModel?.trim()?.takeIf { it.isNotEmpty() }?.let {
                editor.putString(KEY_PENDING_MODEL, it)
            }
            if (deviceRamGb != null && deviceRamGb > 0.0) {
                editor.putFloat(KEY_PENDING_RAM_GB, deviceRamGb.toFloat())
            }
            fcmToken?.trim()?.takeIf { it.isNotEmpty() }?.let {
                editor.putString(KEY_PENDING_FCM_TOKEN, it)
            }
            editor.apply()
        }
    }

    fun incrementAdMobImpression() {
        synchronized(lock) {
            val next = prefs.getLong(KEY_ADMOB_IMPRESSIONS, 0L) + 1L
            prefs.edit().putLong(KEY_ADMOB_IMPRESSIONS, next).apply()
        }
    }

    fun incrementAdMobClick() {
        synchronized(lock) {
            val next = prefs.getLong(KEY_ADMOB_CLICKS, 0L) + 1L
            prefs.edit().putLong(KEY_ADMOB_CLICKS, next).apply()
        }
    }

    fun incrementCustomAdImpression(rawAdId: String) {
        val adId = AppConfigMapper.sanitizeAdId(rawAdId, 0)
        synchronized(lock) {
            val nextGlobal = prefs.getLong(KEY_CUSTOM_GLOBAL_IMPRESSIONS, 0L) + 1L
            val map = readCounterMap(KEY_CUSTOM_PER_AD_IMPRESSIONS).toMutableMap()
            map[adId] = (map[adId] ?: 0L) + 1L
            prefs.edit()
                .putLong(KEY_CUSTOM_GLOBAL_IMPRESSIONS, nextGlobal)
                .putString(KEY_CUSTOM_PER_AD_IMPRESSIONS, encodeCounterMap(map))
                .apply()
        }
    }

    fun incrementCustomAdClick(rawAdId: String) {
        val adId = AppConfigMapper.sanitizeAdId(rawAdId, 0)
        synchronized(lock) {
            val nextGlobal = prefs.getLong(KEY_CUSTOM_GLOBAL_CLICKS, 0L) + 1L
            val map = readCounterMap(KEY_CUSTOM_PER_AD_CLICKS).toMutableMap()
            map[adId] = (map[adId] ?: 0L) + 1L
            prefs.edit()
                .putLong(KEY_CUSTOM_GLOBAL_CLICKS, nextGlobal)
                .putString(KEY_CUSTOM_PER_AD_CLICKS, encodeCounterMap(map))
                .apply()
        }
    }

    fun snapshotUserSync(uid: String): PendingUserSyncSnapshot {
        synchronized(lock) {
            val ramFloat = prefs.getFloat(KEY_PENDING_RAM_GB, -1f)
            return PendingUserSyncSnapshot(
                uid = uid,
                pendingChatCount = prefs.getLong(chatCountKey(uid), 0L),
                fcmToken = prefs.getString(KEY_PENDING_FCM_TOKEN, null),
                activeRbtModel = prefs.getString(KEY_PENDING_MODEL, null),
                deviceRamGb = if (ramFloat > 0f) ramFloat.toDouble() else null
            )
        }
    }

    fun confirmUserSyncFlushed(snapshot: PendingUserSyncSnapshot) {
        synchronized(lock) {
            val editor = prefs.edit()
            if (snapshot.pendingChatCount > 0L) {
                val key = chatCountKey(snapshot.uid)
                val remaining = max(0L, prefs.getLong(key, 0L) - snapshot.pendingChatCount)
                editor.putLong(key, remaining)
            }
            if (snapshot.fcmToken != null &&
                prefs.getString(KEY_PENDING_FCM_TOKEN, null) == snapshot.fcmToken
            ) {
                editor.remove(KEY_PENDING_FCM_TOKEN)
            }
            if (snapshot.activeRbtModel != null &&
                prefs.getString(KEY_PENDING_MODEL, null) == snapshot.activeRbtModel
            ) {
                editor.remove(KEY_PENDING_MODEL)
            }
            if (snapshot.deviceRamGb != null &&
                prefs.getFloat(KEY_PENDING_RAM_GB, -1f) == snapshot.deviceRamGb.toFloat()
            ) {
                editor.remove(KEY_PENDING_RAM_GB)
            }
            editor.apply()
        }
    }

    fun snapshotAdMetrics(): PendingAdMetricsSnapshot {
        synchronized(lock) {
            return PendingAdMetricsSnapshot(
                admobImpressions = prefs.getLong(KEY_ADMOB_IMPRESSIONS, 0L),
                admobClicks = prefs.getLong(KEY_ADMOB_CLICKS, 0L),
                customGlobalImpressions = prefs.getLong(KEY_CUSTOM_GLOBAL_IMPRESSIONS, 0L),
                customGlobalClicks = prefs.getLong(KEY_CUSTOM_GLOBAL_CLICKS, 0L),
                perAdImpressions = readCounterMap(KEY_CUSTOM_PER_AD_IMPRESSIONS),
                perAdClicks = readCounterMap(KEY_CUSTOM_PER_AD_CLICKS)
            )
        }
    }

    fun confirmAdMetricsFlushed(snapshot: PendingAdMetricsSnapshot) {
        synchronized(lock) {
            val nextAdMobImp = max(0L, prefs.getLong(KEY_ADMOB_IMPRESSIONS, 0L) - snapshot.admobImpressions)
            val nextAdMobClk = max(0L, prefs.getLong(KEY_ADMOB_CLICKS, 0L) - snapshot.admobClicks)
            val nextCustomImp = max(0L, prefs.getLong(KEY_CUSTOM_GLOBAL_IMPRESSIONS, 0L) - snapshot.customGlobalImpressions)
            val nextCustomClk = max(0L, prefs.getLong(KEY_CUSTOM_GLOBAL_CLICKS, 0L) - snapshot.customGlobalClicks)

            val updatedPerAdImp = subtractCounterMap(
                current = readCounterMap(KEY_CUSTOM_PER_AD_IMPRESSIONS),
                flushed = snapshot.perAdImpressions
            )
            val updatedPerAdClk = subtractCounterMap(
                current = readCounterMap(KEY_CUSTOM_PER_AD_CLICKS),
                flushed = snapshot.perAdClicks
            )

            prefs.edit()
                .putLong(KEY_ADMOB_IMPRESSIONS, nextAdMobImp)
                .putLong(KEY_ADMOB_CLICKS, nextAdMobClk)
                .putLong(KEY_CUSTOM_GLOBAL_IMPRESSIONS, nextCustomImp)
                .putLong(KEY_CUSTOM_GLOBAL_CLICKS, nextCustomClk)
                .putString(KEY_CUSTOM_PER_AD_IMPRESSIONS, encodeCounterMap(updatedPerAdImp))
                .putString(KEY_CUSTOM_PER_AD_CLICKS, encodeCounterMap(updatedPerAdClk))
                .apply()
        }
    }

    private fun readCounterMap(key: String): Map<String, Long> {
        val raw = prefs.getString(key, null) ?: return emptyMap()
        return runCatching {
            val json = JSONObject(raw)
            val result = LinkedHashMap<String, Long>()
            val keys = json.keys()
            while (keys.hasNext()) {
                val adId = keys.next()
                val value = json.optLong(adId, 0L)
                if (adId.isNotBlank() && value > 0L) {
                    result[adId] = value
                }
            }
            result
        }.getOrDefault(emptyMap())
    }

    private fun encodeCounterMap(map: Map<String, Long>): String {
        val json = JSONObject()
        map.forEach { (k, v) ->
            if (k.isNotBlank() && v > 0L) {
                json.put(k, v)
            }
        }
        return json.toString()
    }

    private fun subtractCounterMap(
        current: Map<String, Long>,
        flushed: Map<String, Long>
    ): Map<String, Long> {
        val next = LinkedHashMap<String, Long>()
        current.forEach { (k, v) ->
            val remaining = max(0L, v - (flushed[k] ?: 0L))
            if (remaining > 0L) {
                next[k] = remaining
            }
        }
        return next
    }

    private fun chatCountKey(uid: String): String = "pending_chats_$uid"

    companion object {
        private const val PREFS_NAME = "soren_admin_offline_sync"
        private const val KEY_PENDING_FCM_TOKEN = "pending_fcm_token"
        private const val KEY_PENDING_MODEL = "pending_active_rbt_model"
        private const val KEY_PENDING_RAM_GB = "pending_device_ram_gb"
        private const val KEY_ADMOB_IMPRESSIONS = "pending_admob_impressions"
        private const val KEY_ADMOB_CLICKS = "pending_admob_clicks"
        private const val KEY_CUSTOM_GLOBAL_IMPRESSIONS = "pending_custom_global_impressions"
        private const val KEY_CUSTOM_GLOBAL_CLICKS = "pending_custom_global_clicks"
        private const val KEY_CUSTOM_PER_AD_IMPRESSIONS = "pending_custom_per_ad_impressions"
        private const val KEY_CUSTOM_PER_AD_CLICKS = "pending_custom_per_ad_clicks"

        @Volatile
        private var instance: OfflineSyncStore? = null

        fun getInstance(context: Context): OfflineSyncStore {
            return instance ?: synchronized(this) {
                instance ?: OfflineSyncStore(context.applicationContext).also { instance = it }
            }
        }
    }
}
