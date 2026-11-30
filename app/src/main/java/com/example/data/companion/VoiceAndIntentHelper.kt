package com.example.data.companion

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.MediaStore
import android.provider.Settings
import android.speech.tts.TextToSpeech
import java.util.Locale

enum class DeviceActionType {
    ALARM,
    CALENDAR,
    DIALER,
    APP_LAUNCH
}

data class DeviceIntentResult(
    val handled: Boolean,
    val confirmationMessage: String,
    val actionType: DeviceActionType? = null
)

/**
 * Clean, extensible Device Action Router interface for native Android OS control.
 * Supports Alarms, Calendar Events, Phone Dialer, and App Launching today, and provides
 * a modular contract for future system-level actions.
 */
interface DeviceActionRouter {
    fun route(context: Context, rawPrompt: String): DeviceIntentResult?
}

/**
 * Production Android implementation of [DeviceActionRouter]:
 * - **Alarms**: `AlarmClock.ACTION_SET_ALARM` (English + Hindi/Hinglish)
 * - **Calendar**: `Intent.ACTION_INSERT` on `CalendarContract.Events.CONTENT_URI`
 * - **Dialer**: Zero-permission `Intent.ACTION_DIAL` prefill
 * - **App Launch**: Dynamic `PackageManager` lookup + Settings + Camera
 */
object AndroidDeviceActionRouter : DeviceActionRouter {

    private val alarmPattern = Regex(
        "\\b(?:set\\s+(?:an?\\s+)?alarm|wake\\s+me\\s+up|alarm\\s+(?:for|at|laga\\s*do|set\\s*karo))\\b",
        RegexOption.IGNORE_CASE
    )

    private val timePattern = Regex(
        "\\b(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm|a\\.m\\.|p\\.m\\.|baje)?\\b",
        RegexOption.IGNORE_CASE
    )

    private val calendarPattern = Regex(
        "\\b(?:add\\s+(?:an?\\s+)?(?:event|meeting|reminder)|schedule\\s+(?:an?\\s+)?(?:event|meeting|call)|create\\s+(?:an?\\s+)?calendar\\s+event)\\b",
        RegexOption.IGNORE_CASE
    )

    private val dialerPattern = Regex(
        "^(?:please\\s+)?(?:call|dial|phone)\\s+([+0-9][0-9\\s-]{4,18})[?.!\\s]*$",
        RegexOption.IGNORE_CASE
    )

    private val openAppPattern = Regex(
        "^(?:please\\s+)?(?:open|launch|start|kholo)\\s+([A-Za-z0-9 ._+-]{2,32})\\s*(?:app|kholo)?[?.!\\s]*$",
        RegexOption.IGNORE_CASE
    )

    private val knownPackages = mapOf(
        "youtube" to "com.google.android.youtube",
        "whatsapp" to "com.whatsapp",
        "instagram" to "com.instagram.android",
        "chrome" to "com.android.chrome",
        "maps" to "com.google.android.apps.maps",
        "google maps" to "com.google.android.apps.maps",
        "gmail" to "com.google.android.gm",
        "spotify" to "com.spotify.music",
        "telegram" to "org.telegram.messenger",
        "calculator" to "com.google.android.calculator",
        "calendar" to "com.google.android.calendar",
        "clock" to "com.google.android.deskclock",
        "play store" to "com.android.vending"
    )

    override fun route(context: Context, rawPrompt: String): DeviceIntentResult? {
        val text = rawPrompt.trim()
        if (text.length < 5) return null

        trySetAlarm(context, text)?.let { return it }
        tryCreateCalendarEvent(context, text)?.let { return it }
        tryOpenDialer(context, text)?.let { return it }
        tryOpenApp(context, text)?.let { return it }

        return null
    }

    private fun trySetAlarm(context: Context, text: String): DeviceIntentResult? {
        if (!alarmPattern.containsMatchIn(text)) return null
        val timeMatch = timePattern.find(text) ?: return null
        val rawHour = timeMatch.groupValues[1].toIntOrNull() ?: return null
        val minute = timeMatch.groupValues[2].toIntOrNull() ?: 0
        val meridiem = timeMatch.groupValues[3].lowercase()

        val isEveningHint = text.contains("evening", ignoreCase = true) ||
            text.contains("night", ignoreCase = true) ||
            text.contains("shaam", ignoreCase = true) ||
            text.contains("raat", ignoreCase = true)

        val hour24 = when {
            meridiem.startsWith("p") && rawHour in 1..11 -> rawHour + 12
            meridiem.startsWith("a") && rawHour == 12 -> 0
            meridiem.isEmpty() && isEveningHint && rawHour in 1..11 -> rawHour + 12
            rawHour in 0..23 -> rawHour
            else -> return null
        }
        if (minute !in 0..59) return null

        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour24)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            putExtra(AlarmClock.EXTRA_MESSAGE, "Soren Ai Alarm")
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            val formatted = String.format(Locale.US, "%02d:%02d", hour24, minute)
            DeviceIntentResult(
                handled = true,
                confirmationMessage = "Opened your **Clock** to set an alarm for `$formatted`.",
                actionType = DeviceActionType.ALARM
            )
        }.getOrElse {
            DeviceIntentResult(
                handled = true,
                confirmationMessage = "Couldn't open the Clock app on this device to set that alarm.",
                actionType = DeviceActionType.ALARM
            )
        }
    }

    private fun tryCreateCalendarEvent(context: Context, text: String): DeviceIntentResult? {
        if (!calendarPattern.containsMatchIn(text)) return null
        val title = text
            .replace(calendarPattern, "")
            .replace(Regex("^\\s*(?:for|to|called|titled|named|on|in\\s+(?:my\\s+)?calendar)\\s*", RegexOption.IGNORE_CASE), "")
            .trim()
            .ifBlank { "Soren Ai Event" }
            .take(80)

        val intent = Intent(Intent.ACTION_INSERT).apply {
            data = CalendarContract.Events.CONTENT_URI
            putExtra(CalendarContract.Events.TITLE, title)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            DeviceIntentResult(
                handled = true,
                confirmationMessage = "Opened your **Calendar** to schedule **$title**.",
                actionType = DeviceActionType.CALENDAR
            )
        }.getOrElse {
            DeviceIntentResult(
                handled = true,
                confirmationMessage = "Couldn't find a Calendar app installed on this device.",
                actionType = DeviceActionType.CALENDAR
            )
        }
    }

    private fun tryOpenDialer(context: Context, text: String): DeviceIntentResult? {
        val dialMatch = dialerPattern.find(text) ?: return null
        val rawNumber = dialMatch.groupValues[1].trim()
        val cleanedNumber = rawNumber.replace(Regex("[^+0-9]"), "")
        if (cleanedNumber.length < 5) return null

        val intent = Intent(Intent.ACTION_DIAL).apply {
            data = Uri.parse("tel:$cleanedNumber")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            DeviceIntentResult(
                handled = true,
                confirmationMessage = "Opened the **Phone Dialer** with `$cleanedNumber` ready to call.",
                actionType = DeviceActionType.DIALER
            )
        }.getOrElse {
            DeviceIntentResult(
                handled = true,
                confirmationMessage = "Couldn't open the Phone Dialer on this device.",
                actionType = DeviceActionType.DIALER
            )
        }
    }

    private fun tryOpenApp(context: Context, text: String): DeviceIntentResult? {
        val openMatch = openAppPattern.find(text) ?: return null
        val targetName = openMatch.groupValues[1].trim()
        if (targetName.equals("soren", ignoreCase = true) ||
            targetName.equals("soren ai", ignoreCase = true)
        ) {
            return null
        }

        val lowerTarget = targetName.lowercase()
        if (lowerTarget == "settings" || lowerTarget == "phone settings") {
            return launchIntentSafe(
                context = context,
                intent = Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                appLabel = "Settings"
            )
        }
        if (lowerTarget == "camera") {
            return launchIntentSafe(
                context = context,
                intent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                appLabel = "Camera"
            )
        }

        val pm = context.packageManager
        val knownPkg = knownPackages[lowerTarget]
        if (knownPkg != null) {
            val launch = pm.getLaunchIntentForPackage(knownPkg)
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                return launchIntentSafe(context, launch, targetName)
            }
        }

        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolvedApps = runCatching {
            pm.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)
        }.getOrDefault(emptyList())

        val matched = resolvedApps.firstOrNull { info ->
            val label = info.loadLabel(pm).toString()
            label.equals(targetName, ignoreCase = true) ||
                label.contains(targetName, ignoreCase = true)
        }
        if (matched != null) {
            val pkg = matched.activityInfo.packageName
            val launch = pm.getLaunchIntentForPackage(pkg)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (launch != null) {
                return launchIntentSafe(context, launch, matched.loadLabel(pm).toString())
            }
        }

        return DeviceIntentResult(
            handled = true,
            confirmationMessage = "I couldn't find **$targetName** installed on this phone.",
            actionType = DeviceActionType.APP_LAUNCH
        )
    }

    private fun launchIntentSafe(context: Context, intent: Intent, appLabel: String): DeviceIntentResult {
        return runCatching {
            context.startActivity(intent)
            DeviceIntentResult(
                handled = true,
                confirmationMessage = "Opening **$appLabel** for you now.",
                actionType = DeviceActionType.APP_LAUNCH
            )
        }.getOrElse {
            DeviceIntentResult(
                handled = true,
                confirmationMessage = "I couldn't launch **$appLabel** right now.",
                actionType = DeviceActionType.APP_LAUNCH
            )
        }
    }
}

/** Backwards-compatible facade delegating to [AndroidDeviceActionRouter]. */
object DeviceIntentExecutor {
    var router: DeviceActionRouter = AndroidDeviceActionRouter
    fun tryExecute(context: Context, rawPrompt: String): DeviceIntentResult? =
        router.route(context, rawPrompt)
}

/**
 * Lightweight on-device Text-to-Speech controller supporting Hindi (hi-IN) & English (en-IN / en-US).
 */
class SorenVoiceSpeaker(context: Context) {
    private var tts: TextToSpeech? = null
    @Volatile
    private var ready = false

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            ready = (status == TextToSpeech.SUCCESS)
        }
    }

    fun speak(rawText: String) {
        val engine = tts ?: return
        if (!ready) return
        val cleaned = stripMarkdownForSpeech(rawText)
        if (cleaned.isBlank()) return

        val locale = detectSpeechLocale(cleaned)
        val langResult = engine.setLanguage(locale)
        if (langResult == TextToSpeech.LANG_MISSING_DATA || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
            engine.setLanguage(Locale.US)
        }
        engine.setSpeechRate(1.02f)
        engine.speak(cleaned.take(1_200), TextToSpeech.QUEUE_FLUSH, null, "soren_tts_${System.currentTimeMillis()}")
    }

    fun stop() {
        runCatching { tts?.stop() }
    }

    fun shutdown() {
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
        ready = false
    }

    private fun detectSpeechLocale(text: String): Locale {
        if (text.any { it in '\u0900'..'\u097F' }) {
            return Locale("hi", "IN")
        }
        val hinglishCue = Regex("\\b(namaste|kaise|kya|haan|nahi|theek|acha|bhaiya|dost|shukriya|dhanyavaad|mera|tumhara)\\b", RegexOption.IGNORE_CASE)
        return if (hinglishCue.containsMatchIn(text)) {
            Locale("en", "IN")
        } else {
            Locale.US
        }
    }

    private fun stripMarkdownForSpeech(raw: String): String {
        return raw
            .replace(Regex("\\[([^\\]]+)]\\([^)]+\\)"), "$1")
            .replace(Regex("https?://\\S+"), "")
            .replace(Regex("[#*_`~>]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
