package app.lyfra.util

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat

object Permissions {
    fun notificationsGranted(c: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun batteryOptimizationIgnored(c: Context): Boolean =
        c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName)

    /** System dialog: "Let app always run in background?" */
    fun requestIgnoreBatteryOptimizations(c: Context) {
        val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${c.packageName}"))
        if (!launch(c, i)) launch(c, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    }

    fun openUsageAccess(c: Context) {
        if (!launch(c, Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:${c.packageName}")))) {
            launch(c, Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }
    }

    fun openAppDetails(c: Context) {
        launch(c, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${c.packageName}")))
    }

    fun openNotificationSettings(c: Context) {
        launch(c, Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, c.packageName))
    }

    fun granted(c: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(c, permission) == PackageManager.PERMISSION_GRANTED

    fun notificationListenerEnabled(c: Context): Boolean =
        androidx.core.app.NotificationManagerCompat.getEnabledListenerPackages(c).contains(c.packageName)

    fun openNotificationListenerSettings(c: Context) {
        if (Build.VERSION.SDK_INT >= 30) {
            val cn = ComponentName(c, "app.lyfra.service.LyfraNotificationListener")
            val i = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, cn.flattenToString())
            if (launch(c, i)) return
        }
        launch(c, Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    }

    fun launch(c: Context, i: Intent): Boolean = try {
        c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}

/** Known OEM "autostart"/background-launch screens. Tried in order; falls back to App info. */
object OemAutostart {
    private val candidates = mapOf(
        "xiaomi" to listOf(
            "com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity",
        ),
        "redmi" to listOf(
            "com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity",
        ),
        "poco" to listOf(
            "com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity",
        ),
        "oppo" to listOf(
            "com.coloros.safecenter" to "com.coloros.safecenter.permission.startup.StartupAppListActivity",
            "com.coloros.safecenter" to "com.coloros.safecenter.startupapp.StartupAppListActivity",
            "com.oppo.safe" to "com.oppo.safe.permission.startup.StartupAppListActivity",
        ),
        "realme" to listOf(
            "com.coloros.safecenter" to "com.coloros.safecenter.permission.startup.StartupAppListActivity",
        ),
        "vivo" to listOf(
            "com.vivo.permissionmanager" to "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
            "com.iqoo.secure" to "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity",
        ),
        "oneplus" to listOf(
            "com.oneplus.security" to "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity",
        ),
        "samsung" to listOf(
            "com.samsung.android.lool" to "com.samsung.android.sm.battery.ui.BatteryActivity",
            "com.samsung.android.lool" to "com.samsung.android.sm.ui.battery.BatteryActivity",
        ),
        "huawei" to listOf(
            "com.huawei.systemmanager" to "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
        ),
    )

    val manufacturer: String get() = Build.MANUFACTURER.lowercase()
    val isKnownOem: Boolean get() = candidates.containsKey(manufacturer)

    /** @return true if an OEM screen opened, false if we fell back to App info. */
    fun open(c: Context): Boolean {
        for ((pkg, cls) in candidates[manufacturer].orEmpty()) {
            if (Permissions.launch(c, Intent().setComponent(ComponentName(pkg, cls)))) return true
        }
        Permissions.openAppDetails(c)
        return false
    }
}
