package app.lyfra.collectors.battery

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import app.lyfra.core.model.NetType

/** Cheap, synchronous reads of device state. Safe to call from a background thread. */
class DeviceStateReader(private val context: Context) {
    private val pm = context.getSystemService(PowerManager::class.java)
    private val cm = context.getSystemService(ConnectivityManager::class.java)

    fun isScreenOn(): Boolean = pm?.isInteractive ?: false
    fun isPowerSave(): Boolean = pm?.isPowerSaveMode ?: false
    fun isDeviceIdle(): Boolean = pm?.isDeviceIdleMode ?: false
    fun isIgnoringBatteryOptimizations(): Boolean =
        pm?.isIgnoringBatteryOptimizations(context.packageName) ?: false

    fun networkType(): NetType = try {
        val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
        when {
            caps == null -> NetType.NONE
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetType.WIFI
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetType.CELLULAR
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NetType.ETHERNET
            else -> NetType.OTHER
        }
    } catch (_: Exception) {
        NetType.NONE
    }

    fun brightness(): Int? = try {
        Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
    } catch (_: Exception) {
        null
    }

    fun brightnessAuto(): Boolean? = try {
        Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE) ==
            Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
    } catch (_: Exception) {
        null
    }

    fun hasUsageAccess(): Boolean {
        val ops = context.getSystemService(AppOpsManager::class.java) ?: return false
        val mode = ops.unsafeCheckOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName,
        )
        return mode == AppOpsManager.MODE_ALLOWED
    }

    /** Most recently resumed app in the last 10 minutes, if usage access is granted. */
    fun foregroundPackage(now: Long = System.currentTimeMillis()): String? {
        if (!hasUsageAccess()) return null
        return try {
            val usm = context.getSystemService(UsageStatsManager::class.java) ?: return null
            val events = usm.queryEvents(now - 10 * 60_000L, now)
            val e = UsageEvents.Event()
            var last: String? = null
            while (events.hasNextEvent()) {
                events.getNextEvent(e)
                if (e.eventType == UsageEvents.Event.ACTIVITY_RESUMED) last = e.packageName
            }
            last
        } catch (_: Exception) {
            null
        }
    }
}
