package com.example.ads

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.remote.AdMode
import com.example.data.remote.AppConfigRepository
import com.example.data.remote.CustomHouseAd
import com.example.sync.AdminSyncScheduler
import com.example.ui.components.SorenAvatarBadge
import com.example.util.SafeUrlLauncher
import com.google.ads.mediation.admob.AdMobAdapter
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdLoader
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.RequestConfiguration
import com.google.android.gms.ads.nativead.AdChoicesView
import com.google.android.gms.ads.nativead.NativeAd
import com.google.android.gms.ads.nativead.NativeAdOptions
import com.google.android.gms.ads.nativead.NativeAdView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class ResolvedAdSlotKind {
    ADMOB,
    CUSTOM
}

/**
 * Privacy-isolated AdMob Lite manager + Admin Panel 3:2 rotation engine + persistent per-message
 * LRU NativeAd cache + offline-safe impression/click tracking.
 *
 * - Strictly non-personalized (`npa = 1`), zero chat history or user profile access.
 * - Never initializes or requests AdMob test/native ads when `adMode == AdMode.CUSTOM_ONLY`.
 * - Tracks `AdListener.onAdImpression()` and `onAdClicked()` as well as deduplicated Custom Ad
 *   impressions/clicks via `AdminSyncScheduler` (`WorkManager` offline-safe queue).
 * - Strictly rotates 3 AdMob Native Ads followed by 2 Custom House Ads in `AdMode.HYBRID_3_2`.
 */
object IsolatedAdManager {

    const val NATIVE_AD_UNIT_ID = "ca-app-pub-3940256099942544/2247696110"
    private const val MAX_CACHED_ADS = 6
    private const val MAX_TRACKED_SLOTS = 500

    @Volatile
    private var initialized = false

    private val lock = Any()
    private val cachedAds = LinkedHashMap<String, NativeAd>(16, 0.75f, true)
    private val inFlightKeys = HashSet<String>()
    private val slotIndices = LinkedHashMap<String, Int>(64)
    private val recordedCustomImpressions = LinkedHashSet<String>(64)
    private var nextSlotSequence = 0
    private var activeUnitId: String = NATIVE_AD_UNIT_ID

    fun getOrAssignSlotIndex(slotKey: String): Int = synchronized(lock) {
        slotIndices[slotKey]?.let { return it }
        val assigned = nextSlotSequence++
        if (slotIndices.size >= MAX_TRACKED_SLOTS) {
            val eldest = slotIndices.keys.firstOrNull()
            if (eldest != null) slotIndices.remove(eldest)
        }
        slotIndices[slotKey] = assigned
        assigned
    }

    /**
     * Resolves whether a given monotonic slot index renders an AdMob Native Ad or a Custom House Ad:
     * - `CUSTOM_ONLY`: always `CUSTOM` (zero AdMob requests).
     * - `ADMOB_ONLY`: always `ADMOB`.
     * - `HYBRID_3_2`: strictly 3 AdMob (`0, 1, 2`) followed by 2 Custom (`3, 4`) repeating.
     */
    fun resolveSlotKind(adMode: AdMode, slotIndex: Int): ResolvedAdSlotKind {
        return when (adMode) {
            AdMode.CUSTOM_ONLY -> ResolvedAdSlotKind.CUSTOM
            AdMode.ADMOB_ONLY -> ResolvedAdSlotKind.ADMOB
            AdMode.HYBRID_3_2 -> {
                val posInCycle = Math.floorMod(slotIndex, 5)
                if (posInCycle < 3) ResolvedAdSlotKind.ADMOB else ResolvedAdSlotKind.CUSTOM
            }
        }
    }

    /**
     * Picks the deterministic active Custom House Ad for a slot so Custom slots rotate evenly
     * across all active Admin Panel ads (and immediately adapt when ads are added/edited/deleted).
     */
    fun selectCustomAdForSlot(
        adMode: AdMode,
        slotIndex: Int,
        activeCustomAds: List<CustomHouseAd>
    ): CustomHouseAd? {
        if (activeCustomAds.isEmpty()) return null
        val customOrdinal = when (adMode) {
            AdMode.HYBRID_3_2 -> {
                val cycle = slotIndex / 5
                val posInCycle = Math.floorMod(slotIndex, 5)
                val offsetInPair = (posInCycle - 3).coerceAtLeast(0)
                cycle * 2 + offsetInPair
            }
            AdMode.CUSTOM_ONLY,
            AdMode.ADMOB_ONLY -> slotIndex
        }
        return activeCustomAds[Math.floorMod(customOrdinal, activeCustomAds.size)]
    }

    fun recordCustomImpressionOnce(context: Context, slotKey: String, adId: String) {
        val dedupKey = "$slotKey::$adId"
        val shouldRecord = synchronized(lock) {
            if (recordedCustomImpressions.size >= MAX_TRACKED_SLOTS) {
                val eldest = recordedCustomImpressions.firstOrNull()
                if (eldest != null) recordedCustomImpressions.remove(eldest)
            }
            recordedCustomImpressions.add(dedupKey)
        }
        if (shouldRecord) {
            AdminSyncScheduler.recordCustomAdImpression(context, adId)
        }
    }

    suspend fun initializeInBackground(appContext: Context) = withContext(Dispatchers.IO) {
        if (initialized) return@withContext
        runCatching {
            val requestConfig = RequestConfiguration.Builder()
                .setMaxAdContentRating(RequestConfiguration.MAX_AD_CONTENT_RATING_G)
                .build()
            MobileAds.setRequestConfiguration(requestConfig)
            MobileAds.initialize(appContext)
            initialized = true
        }
    }

    fun buildNonPersonalizedRequest(): AdRequest {
        val extras = Bundle().apply {
            putString("npa", "1")
        }
        return AdRequest.Builder()
            .addNetworkExtrasBundle(AdMobAdapter::class.java, extras)
            .build()
    }

    fun isNetworkAvailable(context: Context): Boolean {
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }.getOrDefault(false)
    }

    fun getCachedAd(slotKey: String): NativeAd? = synchronized(lock) {
        cachedAds[slotKey]
    }

    fun loadOrReuseAd(
        context: Context,
        slotKey: String,
        adUnitId: String = NATIVE_AD_UNIT_ID,
        onAdReady: (NativeAd) -> Unit
    ) {
        val resolvedUnitId = adUnitId.trim().ifBlank { NATIVE_AD_UNIT_ID }
        var evictedOnUnitChange: List<NativeAd> = emptyList()

        synchronized(lock) {
            if (resolvedUnitId != activeUnitId) {
                evictedOnUnitChange = cachedAds.values.toList()
                cachedAds.clear()
                inFlightKeys.clear()
                activeUnitId = resolvedUnitId
            }
            cachedAds[slotKey]?.let { existing ->
                onAdReady(existing)
                return
            }
            if (!inFlightKeys.add(slotKey)) return
        }
        evictedOnUnitChange.forEach { runCatching { it.destroy() } }

        if (!isNetworkAvailable(context)) {
            synchronized(lock) { inFlightKeys.remove(slotKey) }
            return
        }

        runCatching {
            val appCtx = context.applicationContext
            if (!initialized) {
                val requestConfig = RequestConfiguration.Builder()
                    .setMaxAdContentRating(RequestConfiguration.MAX_AD_CONTENT_RATING_G)
                    .build()
                MobileAds.setRequestConfiguration(requestConfig)
                MobileAds.initialize(appCtx)
                initialized = true
            }
            val adLoader = AdLoader.Builder(appCtx, resolvedUnitId)
                .forNativeAd { nativeAd ->
                    var evicted: NativeAd? = null
                    synchronized(lock) {
                        inFlightKeys.remove(slotKey)
                        cachedAds[slotKey]?.destroy()
                        cachedAds[slotKey] = nativeAd
                        if (cachedAds.size > MAX_CACHED_ADS) {
                            val eldestKey = cachedAds.entries.firstOrNull()?.key
                            if (eldestKey != null && eldestKey != slotKey) {
                                evicted = cachedAds.remove(eldestKey)
                            }
                        }
                    }
                    evicted?.destroy()
                    onAdReady(nativeAd)
                }
                .withAdListener(object : AdListener() {
                    override fun onAdImpression() {
                        AdminSyncScheduler.recordAdMobImpression(appCtx)
                    }

                    override fun onAdClicked() {
                        AdminSyncScheduler.recordAdMobClick(appCtx)
                    }

                    override fun onAdFailedToLoad(error: LoadAdError) {
                        synchronized(lock) { inFlightKeys.remove(slotKey) }
                    }
                })
                .withNativeAdOptions(
                    NativeAdOptions.Builder()
                        .setRequestCustomMuteThisAd(false)
                        .setAdChoicesPlacement(NativeAdOptions.ADCHOICES_TOP_RIGHT)
                        .build()
                )
                .build()

            adLoader.loadAd(buildNonPersonalizedRequest())
        }.onFailure {
            synchronized(lock) { inFlightKeys.remove(slotKey) }
        }
    }

    fun clearAllCachedAds() {
        val toDestroy = synchronized(lock) {
            val list = cachedAds.values.toList()
            cachedAds.clear()
            inFlightKeys.clear()
            recordedCustomImpressions.clear()
            list
        }
        toDestroy.forEach { runCatching { it.destroy() } }
    }
}

/**
 * Real-time Admin-Panel-driven, ultra-compact ChatGPT-style single-row sponsored strip (`maxHeight = 56.dp`)
 * rendered beneath completed assistant messages.
 *
 * - Reacts live to Firestore `/app_config/ads` via `addSnapshotListener` (with local offline cache).
 * - Supports `"CUSTOM_ONLY"` (zero AdMob test ads), `"HYBRID_3_2"` (3 AdMob : 2 Custom), and `"ADMOB_ONLY"`.
 * - Tracks Custom Ad views/clicks (per-ad ID + global) and AdMob impressions/clicks offline-safely.
 */
@Composable
fun IsolatedNativeAdSlot(
    slotKey: String,
    onExploreLocalModels: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val appConfigRepo = remember(context) { AppConfigRepository.getInstance(context) }
    val adsConfig by appConfigRepo.adsConfig.collectAsStateWithLifecycle()

    val slotIndex = remember(slotKey) { IsolatedAdManager.getOrAssignSlotIndex(slotKey) }
    val slotKind = remember(adsConfig.adMode, slotIndex) {
        IsolatedAdManager.resolveSlotKind(adsConfig.adMode, slotIndex)
    }
    val activeCustomAds = adsConfig.activeCustomAds
    val resolvedCustomAd = remember(adsConfig.adMode, slotIndex, activeCustomAds) {
        IsolatedAdManager.selectCustomAdForSlot(adsConfig.adMode, slotIndex, activeCustomAds)
    }

    var loadedNativeAd by remember(slotKey, adsConfig.admobNativeUnitId) {
        mutableStateOf(
            if (slotKind == ResolvedAdSlotKind.ADMOB) IsolatedAdManager.getCachedAd(slotKey) else null
        )
    }

    LaunchedEffect(slotKey, slotKind, adsConfig.admobNativeUnitId) {
        if (slotKind == ResolvedAdSlotKind.ADMOB && loadedNativeAd == null) {
            IsolatedAdManager.loadOrReuseAd(
                context = context,
                slotKey = slotKey,
                adUnitId = adsConfig.admobNativeUnitId ?: IsolatedAdManager.NATIVE_AD_UNIT_ID,
                onAdReady = { ad -> loadedNativeAd = ad }
            )
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("isolated_native_ad_slot_$slotKey")
    ) {
        // Policy-safe 14.dp spacing below response Copy / Speak action buttons
        Spacer(modifier = Modifier.height(14.dp))

        when (slotKind) {
            ResolvedAdSlotKind.CUSTOM -> {
                if (resolvedCustomAd != null) {
                    CompactCustomAdStrip(
                        slotKey = slotKey,
                        customAd = resolvedCustomAd,
                        onFallbackClick = onExploreLocalModels
                    )
                } else {
                    CompactRebittoHouseStrip(onExploreLocalModels = onExploreLocalModels)
                }
            }

            ResolvedAdSlotKind.ADMOB -> {
                val ad = loadedNativeAd
                if (ad != null) {
                    CompactNativeAdStrip(nativeAd = ad)
                } else if (adsConfig.adMode == AdMode.HYBRID_3_2 && resolvedCustomAd != null) {
                    // Graceful offline / pre-fill fallback in HYBRID_3_2 using live custom ad
                    CompactCustomAdStrip(
                        slotKey = slotKey,
                        customAd = resolvedCustomAd,
                        onFallbackClick = onExploreLocalModels
                    )
                } else {
                    CompactRebittoHouseStrip(onExploreLocalModels = onExploreLocalModels)
                }
            }
        }
    }
}

@Composable
private fun CompactCustomAdStrip(
    slotKey: String,
    customAd: CustomHouseAd,
    onFallbackClick: () -> Unit
) {
    val context = LocalContext.current

    // Record deduplicated per-slot impression once when displayed
    LaunchedEffect(slotKey, customAd.id) {
        IsolatedAdManager.recordCustomImpressionOnce(context, slotKey, customAd.id)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp, max = 56.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
            .clickable {
                AdminSyncScheduler.recordCustomAdClick(context, customAd.id)
                val opened = SafeUrlLauncher.openInCustomTabOrBrowser(context, customAd.targetUrl)
                if (!opened) {
                    onFallbackClick()
                }
            }
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .testTag("custom_house_ad_strip_${customAd.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        SorenAvatarBadge(size = 30.dp)

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(1.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = customAd.badgeLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                )
                Text(
                    text = customAd.title,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (customAd.subtitle.isNotBlank()) {
                Text(
                    text = customAd.subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Box(
            modifier = Modifier
                .widthIn(min = 48.dp)
                .clip(RoundedCornerShape(50))
                .background(MaterialTheme.colorScheme.primaryContainer)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = customAd.ctaLabel,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun CompactNativeAdStrip(nativeAd: NativeAd) {
    val surfaceColor = MaterialTheme.colorScheme.surface.toArgb()
    val borderColor = MaterialTheme.colorScheme.outlineVariant.toArgb()
    val badgeBgColor = MaterialTheme.colorScheme.surfaceVariant.toArgb()
    val badgeTextColor = MaterialTheme.colorScheme.onSurfaceVariant.toArgb()
    val headlineColor = MaterialTheme.colorScheme.onSurface.toArgb()
    val captionColor = MaterialTheme.colorScheme.onSurfaceVariant.toArgb()
    val pillBgColor = MaterialTheme.colorScheme.primaryContainer.toArgb()
    val pillTextColor = MaterialTheme.colorScheme.onPrimaryContainer.toArgb()

    AndroidView(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 56.dp)
            .testTag("admob_compact_native_strip"),
        factory = { ctx ->
            val density = ctx.resources.displayMetrics.density
            fun dp(v: Int): Int = (v * density).toInt()

            val adView = NativeAdView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(56)
                )
                background = GradientDrawable().apply {
                    setColor(surfaceColor)
                    cornerRadius = dp(12).toFloat()
                    setStroke(dp(1), borderColor)
                }
                setPadding(dp(10), dp(6), dp(10), dp(6))
            }

            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }

            val iconView = ImageView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(dp(30), dp(30)).apply {
                    marginEnd = dp(10)
                }
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = GradientDrawable().apply {
                    setColor(badgeBgColor)
                    cornerRadius = dp(8).toFloat()
                }
                clipToOutline = true
            }

            val textColumn = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8)
                }
            }

            val topLine = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }

            val adTag = TextView(ctx).apply {
                text = "Ad"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(badgeTextColor)
                background = GradientDrawable().apply {
                    setColor(badgeBgColor)
                    cornerRadius = dp(4).toFloat()
                }
                setPadding(dp(5), dp(1), dp(5), dp(1))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = dp(6)
                }
            }

            val headlineView = TextView(ctx).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(headlineColor)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }

            topLine.addView(adTag)
            topLine.addView(headlineView)

            val captionView = TextView(ctx).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(captionColor)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }

            textColumn.addView(topLine)
            textColumn.addView(captionView)

            val ctaPill = TextView(ctx).apply {
                text = "Open"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(pillTextColor)
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    setColor(pillBgColor)
                    cornerRadius = dp(50).toFloat()
                }
                setPadding(dp(12), dp(6), dp(12), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }

            val adChoices = AdChoicesView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginStart = dp(4)
                }
            }

            row.addView(iconView)
            row.addView(textColumn)
            row.addView(ctaPill)
            row.addView(adChoices)
            adView.addView(row)

            adView.iconView = iconView
            adView.headlineView = headlineView
            adView.bodyView = captionView
            adView.callToActionView = ctaPill
            adView.adChoicesView = adChoices
            adView
        },
        update = { adView ->
            (adView.headlineView as? TextView)?.text = nativeAd.headline.orEmpty()
            val caption = nativeAd.body?.takeIf { it.isNotBlank() }
                ?: nativeAd.advertiser
                ?: "Sponsored"
            (adView.bodyView as? TextView)?.text = caption

            val iconImg = adView.iconView as? ImageView
            val drawable = nativeAd.icon?.drawable
            if (drawable != null) {
                iconImg?.setImageDrawable(drawable)
                iconImg?.visibility = View.VISIBLE
            } else {
                iconImg?.visibility = View.GONE
            }

            val ctaText = nativeAd.callToAction?.takeIf { it.length <= 10 } ?: "Open"
            (adView.callToActionView as? TextView)?.text = ctaText
            adView.setNativeAd(nativeAd)
        }
    )
}

@Composable
private fun CompactRebittoHouseStrip(
    onExploreLocalModels: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp, max = 56.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
            .clickable(onClick = onExploreLocalModels)
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .testTag("rebitto_compact_house_strip"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        SorenAvatarBadge(size = 30.dp)

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(1.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "Ad",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                )
                Text(
                    text = "Soren Ai • RBT On-Device Models",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = "100% private local AI by Rebitto — switch tiers anytime",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(MaterialTheme.colorScheme.primaryContainer)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "Open",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
    }
}
