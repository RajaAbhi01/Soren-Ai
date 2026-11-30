package com.example.util

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.browser.customtabs.CustomTabsIntent
import java.net.URI

/**
 * Validates external web URLs strictly to `https://` or `http://` schemes before opening them
 * in a Chrome Custom Tab (with graceful fallback to the default Android browser).
 */
object SafeUrlLauncher {

    private const val TAG = "SafeUrlLauncher"
    private const val MAX_URL_LENGTH = 2048

    fun isSafeWebUrl(rawUrl: String?): Boolean {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed.length > MAX_URL_LENGTH) return false
        val parsed = runCatching { URI(trimmed) }.getOrNull() ?: return false
        val scheme = parsed.scheme?.lowercase() ?: return false
        if (scheme != "https" && scheme != "http") return false
        val host = parsed.host?.trim().orEmpty()
        return host.isNotEmpty()
    }

    fun parseSafeWebUri(rawUrl: String?): Uri? {
        if (!isSafeWebUrl(rawUrl)) return null
        val trimmed = rawUrl!!.trim()
        return runCatching { Uri.parse(trimmed) }.getOrNull()
    }

    fun openInCustomTabOrBrowser(context: Context, rawUrl: String?): Boolean {
        val uri = parseSafeWebUri(rawUrl) ?: return false
        return runCatching {
            val customTabsIntent = CustomTabsIntent.Builder()
                .setShowTitle(true)
                .setUrlBarHidingEnabled(true)
                .build()
            if (context !is Activity) {
                customTabsIntent.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            customTabsIntent.launchUrl(context, uri)
            true
        }.getOrElse { customTabError ->
            Log.w(TAG, "Custom Tab unavailable, falling back to browser: ${customTabError.message}")
            runCatching {
                val browserIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                    addCategory(Intent.CATEGORY_BROWSABLE)
                    if (context !is Activity) {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                }
                context.startActivity(browserIntent)
                true
            }.getOrElse { browserError ->
                Log.w(TAG, "Failed to open external URL: ${browserError.message}")
                false
            }
        }
    }
}
