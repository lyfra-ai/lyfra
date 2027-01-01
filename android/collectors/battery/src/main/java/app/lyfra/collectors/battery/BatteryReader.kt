package app.lyfra.collectors.battery

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import app.lyfra.core.model.PlugType

data class BatterySnapshot(
    val level: Int,
    val plug: PlugType,
    val status: String,
    val tempC: Float?,
    val voltageMv: Int?,
    /** Raw BATTERY_PROPERTY_CURRENT_NOW (units/sign depend on OEM), null if unsupported. */
    val currentRaw: Long?,
    val chargeCounterUah: Long?,
    val health: String,
    val cycleCount: Int?,
    val technology: String?,
)

/** Reads ACTION_BATTERY_CHANGED + BatteryManager properties. No permissions required. */
class BatteryReader(private val context: Context) {
    private val bm = context.getSystemService(BatteryManager::class.java)

    fun stickyIntent(): Intent? =
        context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))

    fun read(intent: Intent? = stickyIntent()): BatterySnapshot? {
        intent ?: return null
        val rawLevel = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).takeIf { it > 0 } ?: 100
        if (rawLevel < 0) return null
        val level = (rawLevel * 100f / scale).toInt().coerceIn(0, 100)

        val plug = when (intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)) {
            0 -> PlugType.NONE
            BatteryManager.BATTERY_PLUGGED_AC -> PlugType.AC
            BatteryManager.BATTERY_PLUGGED_USB -> PlugType.USB
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> PlugType.WIRELESS
            8 /* BATTERY_PLUGGED_DOCK, API 33 */ -> PlugType.DOCK
            else -> PlugType.UNKNOWN
        }
        val status = when (intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)) {
            BatteryManager.BATTERY_STATUS_CHARGING -> "charging"
            BatteryManager.BATTERY_STATUS_DISCHARGING -> "discharging"
            BatteryManager.BATTERY_STATUS_FULL -> "full"
            BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "not_charging"
            else -> "unknown"
        }
        val tempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        val tempC = if (tempTenths == Int.MIN_VALUE) null else tempTenths / 10f
        // Some OEMs report volts instead of millivolts.
        val voltage = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1)
            .takeIf { it > 0 }?.let { if (it < 100) it * 1000 else it }

        val health = when (intent.getIntExtra(BatteryManager.EXTRA_HEALTH, -1)) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "good"
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> "overheat"
            BatteryManager.BATTERY_HEALTH_DEAD -> "dead"
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "over_voltage"
            BatteryManager.BATTERY_HEALTH_COLD -> "cold"
            BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "failure"
            else -> "unknown"
        }
        val cycles = if (Build.VERSION.SDK_INT >= 34) {
            intent.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1).takeIf { it >= 0 }
        } else null

        return BatterySnapshot(
            level = level,
            plug = plug,
            status = status,
            tempC = tempC,
            voltageMv = voltage,
            currentRaw = intProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW),
            chargeCounterUah = intProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)?.takeIf { it > 0 },
            health = health,
            cycleCount = cycles,
            technology = intent.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY),
        )
    }

    /** Returns null when the property is unsupported (MIN_VALUE) or reads as 0. */
    private fun intProperty(id: Int): Long? = try {
        val v = bm?.getIntProperty(id) ?: Int.MIN_VALUE
        if (v == Int.MIN_VALUE || v == 0) null else v.toLong()
    } catch (_: Exception) {
        null
    }

    /** System estimate while charging, or null. */
    fun chargeTimeRemainingMs(): Long? = try {
        bm?.computeChargeTimeRemaining()?.takeIf { it > 0 }
    } catch (_: Exception) {
        null
    }
}
