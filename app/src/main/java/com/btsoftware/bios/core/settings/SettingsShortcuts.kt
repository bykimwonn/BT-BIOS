package com.btsoftware.bios.core.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings

/** Resolve-then-launch shortcuts; every action has an app-details fallback. */
class SettingsShortcuts(private val context: Context) {
    sealed interface LaunchResult {
        data class Launched(val screen: String) : LaunchResult
        data class Unavailable(val screen: String, val fallback: String) : LaunchResult
    }

    fun notificationListener(): LaunchResult = launch("Notification access", Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
    fun wifi(): LaunchResult = launch("Wi-Fi settings", Settings.ACTION_WIFI_SETTINGS)
    fun usageAccess(): LaunchResult = launch("Usage access", Settings.ACTION_USAGE_ACCESS_SETTINGS)
    fun battery(): LaunchResult = launch("Battery settings", Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
    fun exactAlarms(): LaunchResult = launchIntent(
        "Exact alarms",
        Intent(
            Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
            Uri.fromParts("package", context.packageName, null),
        ),
    )
    fun appNotifications(): LaunchResult = launch(
        "App notifications",
        Settings.ACTION_APP_NOTIFICATION_SETTINGS,
        Settings.EXTRA_APP_PACKAGE to context.packageName,
    )
    fun appDetails(): LaunchResult = launchIntent(
        "BT BIOS app details",
        Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null),
        ),
    )

    /** Xiaomi/HyperOS names vary; probe each candidate and fall back safely. */
    fun hyperOsAutostart(): LaunchResult {
        val candidates = listOf(
            "com.miui.securitycenter/com.miui.permcenter.autostart.AutoStartManagementActivity",
            "com.miui.powerkeeper/com.miui.powerkeeper.ui.HiddenAppsConfigActivity",
            "com.miui.powerkeeper/com.miui.powerkeeper.ui.HiddenAppsContainerManagementActivity",
        )
        val manager = context.packageManager
        candidates.forEach { candidate ->
            val parts = candidate.split('/', limit = 2)
            if (parts.size != 2) return@forEach
            val intent = Intent().setClassName(parts[0], parts[1])
            intent.putExtra("package", context.packageName)
            if (manager.resolveActivity(intent, 0) != null) return launchIntent("HyperOS autostart", intent)
        }
        return appDetails()
    }

    private fun launch(screen: String, action: String, vararg extras: Pair<String, Any>): LaunchResult {
        val intent = Intent(action)
        extras.forEach { (key, value) ->
            when (value) {
                is String -> intent.putExtra(key, value)
                is Uri -> intent.data = value
            }
        }
        return launchIntent(screen, intent)
    }

    private fun launchIntent(screen: String, intent: Intent): LaunchResult = try {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        LaunchResult.Launched(screen)
    } catch (_: ActivityNotFoundException) {
        LaunchResult.Unavailable(screen, "Open BT BIOS app details and use the settings search")
    } catch (_: SecurityException) {
        LaunchResult.Unavailable(screen, "This ROM does not expose that screen to third-party apps")
    }
}
