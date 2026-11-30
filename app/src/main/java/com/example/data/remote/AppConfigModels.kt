package com.example.data.remote

import androidx.annotation.Keep
import com.example.util.SafeUrlLauncher
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.IgnoreExtraProperties

enum class AdMode {
    CUSTOM_ONLY,
    HYBRID_3_2,
    ADMOB_ONLY;

    companion object {
        fun fromRaw(raw: String?): AdMode {
            val normalized = raw?.trim()?.uppercase()?.replace('-', '_')?.replace(' ', '_').orEmpty()
            return when (normalized) {
                "CUSTOM_ONLY", "CUSTOM", "HOUSE_ONLY" -> CUSTOM_ONLY
                "ADMOB_ONLY", "ADMOB" -> ADMOB_ONLY
                "HYBRID_3_2", "HYBRID", "3_2", "MIXED" -> HYBRID_3_2
                else -> entries.firstOrNull { it.name == normalized } ?: HYBRID_3_2
            }
        }
    }
}

@Keep
@IgnoreExtraProperties
data class CustomHouseAd(
    val id: String = "",
    val title: String = "",
    val subtitle: String = "",
    val ctaLabel: String = "Open",
    val badgeLabel: String = "Ad",
    val targetUrl: String = "",
    val iconUrl: String? = null,
    val active: Boolean = true,
    val priority: Int = 0
)

@Keep
@IgnoreExtraProperties
data class RemoteAdsConfig(
    val adMode: AdMode = AdMode.HYBRID_3_2,
    val admobNativeUnitId: String? = null,
    val customAds: List<CustomHouseAd> = emptyList(),
    val documentExists: Boolean = false
) {
    val activeCustomAds: List<CustomHouseAd>
        get() = customAds.filter { it.active && it.title.isNotBlank() }
}

@Keep
@IgnoreExtraProperties
data class RemoteDistributionConfig(
    val latestVersionCode: Int = 0,
    val latestVersionName: String = "",
    val minSupportedVersionCode: Int = 0,
    val apkDownloadUrl: String = "",
    val releaseNotes: String = "",
    val forceUpdate: Boolean = false
) {
    fun hasAvailableUpdate(currentVersionCode: Int): Boolean {
        return latestVersionCode > currentVersionCode &&
            SafeUrlLauncher.isSafeWebUrl(apkDownloadUrl)
    }

    fun isUpdateMandatory(currentVersionCode: Int): Boolean {
        return hasAvailableUpdate(currentVersionCode) &&
            (forceUpdate || (minSupportedVersionCode > 0 && currentVersionCode < minSupportedVersionCode))
    }
}

object AppConfigMapper {

    private val SAFE_AD_ID_REGEX = Regex("[^a-zA-Z0-9_\\-]")

    fun sanitizeAdId(raw: String?, fallbackIndex: Int): String {
        val cleaned = raw?.trim()
            ?.replace(SAFE_AD_ID_REGEX, "_")
            ?.take(64)
            ?.trim('_')
            .orEmpty()
        return cleaned.ifBlank { "custom_ad_$fallbackIndex" }
    }

    fun mapAdsConfig(snapshot: DocumentSnapshot): RemoteAdsConfig {
        if (!snapshot.exists()) {
            return RemoteAdsConfig(documentExists = false)
        }
        val data = snapshot.data.orEmpty()
        val adMode = AdMode.fromRaw(data["adMode"] as? String)
        val unitId = (data["admobNativeUnitId"] as? String)
            ?.takeIf { it.isNotBlank() }
            ?: (data["admobUnitId"] as? String)?.takeIf { it.isNotBlank() }
            ?: (data["nativeAdUnitId"] as? String)?.takeIf { it.isNotBlank() }

        val rawCustomAds = data["customAds"] as? List<*> ?: emptyList<Any?>()
        val parsedAds = rawCustomAds.mapIndexedNotNull { index, entry ->
            val map = entry as? Map<*, *> ?: return@mapIndexedNotNull null
            val title = (map["title"] as? String)
                ?.takeIf { it.isNotBlank() }
                ?: (map["headline"] as? String)?.takeIf { it.isNotBlank() }
                ?: (map["name"] as? String)?.takeIf { it.isNotBlank() }
                ?: return@mapIndexedNotNull null

            val subtitle = (map["subtitle"] as? String)
                ?: (map["body"] as? String)
                ?: (map["description"] as? String)
                ?: (map["caption"] as? String)
                ?: ""

            val ctaLabel = ((map["ctaLabel"] as? String)
                ?: (map["cta"] as? String)
                ?: (map["buttonText"] as? String)
                ?: "Open").trim().take(16).ifBlank { "Open" }

            val badgeLabel = ((map["badgeLabel"] as? String)
                ?: (map["badge"] as? String)
                ?: "Ad").trim().take(12).ifBlank { "Ad" }

            val targetUrl = ((map["targetUrl"] as? String)
                ?: (map["url"] as? String)
                ?: (map["link"] as? String)
                ?: (map["clickUrl"] as? String)
                ?: "").trim()

            val iconUrl = ((map["iconUrl"] as? String)
                ?: (map["imageUrl"] as? String)
                ?: (map["logoUrl"] as? String))?.trim()?.takeIf { it.isNotBlank() }

            val active = when {
                map["active"] is Boolean -> map["active"] as Boolean
                map["isActive"] is Boolean -> map["isActive"] as Boolean
                map["enabled"] is Boolean -> map["enabled"] as Boolean
                else -> true
            }

            val priority = (map["priority"] as? Number)?.toInt()
                ?: (map["order"] as? Number)?.toInt()
                ?: index

            val id = sanitizeAdId(map["id"] as? String ?: map["adId"] as? String, index)

            CustomHouseAd(
                id = id,
                title = title.trim(),
                subtitle = subtitle.trim(),
                ctaLabel = ctaLabel,
                badgeLabel = badgeLabel,
                targetUrl = targetUrl,
                iconUrl = iconUrl,
                active = active,
                priority = priority
            )
        }.sortedBy { it.priority }

        return RemoteAdsConfig(
            adMode = adMode,
            admobNativeUnitId = unitId,
            customAds = parsedAds,
            documentExists = true
        )
    }

    private fun parseIntField(value: Any?): Int? {
        return when (value) {
            is Number -> value.toInt()
            is String -> value.trim().toIntOrNull()
            else -> null
        }
    }

    fun mapDistributionConfig(snapshot: DocumentSnapshot): RemoteDistributionConfig {
        if (!snapshot.exists()) return RemoteDistributionConfig()
        val data = snapshot.data.orEmpty()
        val latestCode = parseIntField(data["latestVersionCode"])
            ?: parseIntField(data["versionCode"])
            ?: parseIntField(data["currentVersionCode"])
            ?: 0
        val minSupportedCode = parseIntField(data["minSupportedVersionCode"])
            ?: parseIntField(data["minVersionCode"])
            ?: 0
        val latestName = ((data["latestVersionName"] as? String)
            ?: (data["versionName"] as? String)
            ?: (data["version"] as? String)
            ?: (data["currentVersion"] as? String)
            ?: "").trim()
        val downloadUrl = ((data["apkDownloadUrl"] as? String)
            ?: (data["apkUrl"] as? String)
            ?: (data["downloadUrl"] as? String)
            ?: (data["updateUrl"] as? String)
            ?: (data["playStoreUrl"] as? String)
            ?: (data["url"] as? String)
            ?: "").trim()
        val releaseNotes = ((data["releaseNotes"] as? String)
            ?: (data["changelog"] as? String)
            ?: (data["notes"] as? String)
            ?: (data["message"] as? String)
            ?: "").trim()
        val forceUpdate = (data["forceUpdate"] as? Boolean)
            ?: (data["isForceUpdate"] as? Boolean)
            ?: (data["mandatory"] as? Boolean)
            ?: false
        return RemoteDistributionConfig(
            latestVersionCode = latestCode,
            latestVersionName = latestName,
            minSupportedVersionCode = minSupportedCode,
            apkDownloadUrl = downloadUrl,
            releaseNotes = releaseNotes,
            forceUpdate = forceUpdate
        )
    }
}
