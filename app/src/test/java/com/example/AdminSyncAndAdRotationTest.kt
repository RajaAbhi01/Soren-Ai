package com.example

import com.example.ads.IsolatedAdManager
import com.example.ads.ResolvedAdSlotKind
import com.example.data.remote.AdMode
import com.example.data.remote.AppConfigMapper
import com.example.data.remote.CustomHouseAd
import com.example.data.remote.RemoteDistributionConfig
import com.example.util.SafeUrlLauncher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdminSyncAndAdRotationTest {

    @Test
    fun hybrid32_rotatesStrictlyThreeAdMobFollowedByTwoCustom() {
        val expected = listOf(
            ResolvedAdSlotKind.ADMOB,
            ResolvedAdSlotKind.ADMOB,
            ResolvedAdSlotKind.ADMOB,
            ResolvedAdSlotKind.CUSTOM,
            ResolvedAdSlotKind.CUSTOM,
            ResolvedAdSlotKind.ADMOB,
            ResolvedAdSlotKind.ADMOB,
            ResolvedAdSlotKind.ADMOB,
            ResolvedAdSlotKind.CUSTOM,
            ResolvedAdSlotKind.CUSTOM
        )
        val actual = (0 until 10).map { index ->
            IsolatedAdManager.resolveSlotKind(AdMode.HYBRID_3_2, index)
        }
        assertEquals(expected, actual)
    }

    @Test
    fun customOnly_neverSchedulesAdMobAndRotatesCustomAds() {
        val customAds = listOf(
            CustomHouseAd(id = "ad_a", title = "Ad A", targetUrl = "https://rebitto.in/a"),
            CustomHouseAd(id = "ad_b", title = "Ad B", targetUrl = "https://rebitto.in/b")
        )
        for (i in 0 until 6) {
            assertEquals(ResolvedAdSlotKind.CUSTOM, IsolatedAdManager.resolveSlotKind(AdMode.CUSTOM_ONLY, i))
        }
        assertEquals("ad_a", IsolatedAdManager.selectCustomAdForSlot(AdMode.CUSTOM_ONLY, 0, customAds)?.id)
        assertEquals("ad_b", IsolatedAdManager.selectCustomAdForSlot(AdMode.CUSTOM_ONLY, 1, customAds)?.id)
        assertEquals("ad_a", IsolatedAdManager.selectCustomAdForSlot(AdMode.HYBRID_3_2, 3, customAds)?.id)
        assertEquals("ad_b", IsolatedAdManager.selectCustomAdForSlot(AdMode.HYBRID_3_2, 4, customAds)?.id)
    }

    @Test
    fun admobOnly_alwaysSchedulesAdMob() {
        for (i in 0 until 6) {
            assertEquals(ResolvedAdSlotKind.ADMOB, IsolatedAdManager.resolveSlotKind(AdMode.ADMOB_ONLY, i))
        }
    }

    @Test
    fun safeUrlLauncher_blocksUnsafeSchemesAndAllowsHttpHttps() {
        assertTrue(SafeUrlLauncher.isSafeWebUrl("https://rebitto.in/download"))
        assertTrue(SafeUrlLauncher.isSafeWebUrl("http://example.com/promo"))
        assertFalse(SafeUrlLauncher.isSafeWebUrl("javascript:alert(1)"))
        assertFalse(SafeUrlLauncher.isSafeWebUrl("file:///etc/passwd"))
        assertFalse(SafeUrlLauncher.isSafeWebUrl("intent://scan/#Intent;end"))
        assertFalse(SafeUrlLauncher.isSafeWebUrl(""))
    }

    @Test
    fun adIdSanitization_andDistributionUpdateChecksWorkCleanly() {
        assertEquals("promo_1_test", AppConfigMapper.sanitizeAdId("promo.1/test", 0))
        assertEquals("custom_ad_2", AppConfigMapper.sanitizeAdId("   ", 2))
        assertEquals(AdMode.CUSTOM_ONLY, AdMode.fromRaw("custom_only"))
        assertEquals(AdMode.HYBRID_3_2, AdMode.fromRaw("HYBRID_3_2"))
        assertEquals(AdMode.ADMOB_ONLY, AdMode.fromRaw("ADMOB_ONLY"))

        val config = RemoteDistributionConfig(
            latestVersionCode = 5,
            latestVersionName = "2.2",
            minSupportedVersionCode = 4,
            apkDownloadUrl = "https://rebitto.in/soren-2.2.apk",
            forceUpdate = false
        )
        assertTrue(SafeUrlLauncher.isSafeWebUrl(config.apkDownloadUrl))
        assertTrue(config.latestVersionCode > 3)
        assertTrue(3 < config.minSupportedVersionCode)
    }
}
