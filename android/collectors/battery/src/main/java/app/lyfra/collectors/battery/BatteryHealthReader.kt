package app.lyfra.collectors.battery

import android.content.Context
import android.os.BatteryManager

data class BatteryHealthInfo(
    val health: String,
    val cycleCount: Int?,
    /** 0–100 if the phone exposes it to normal apps; usually null. */
    val stateOfHealthPct: Int?,
    val estimatedCapacityMah: Int?,
    val technology: String?,
    val tempC: Float?,
)

/** Reads whatever battery-health data this phone exposes; anything missing stays null (spec 5.1). */
class BatteryHealthReader(private val context: Context, private val reader: BatteryReader) {

    fun read(): BatteryHealthInfo? {
        val snap = reader.read() ?: return null
        return BatteryHealthInfo(
            health = snap.health,
            cycleCount = snap.cycleCount,
            stateOfHealthPct = stateOfHealth(),
            estimatedCapacityMah = estimateCapacityMah(snap),
            technology = snap.technology,
            tempC = snap.tempC,
        )
    }

    /** CHARGE_COUNTER (µAh) ÷ level gives the current full-charge capacity. Needs level ≥ 20 to be meaningful. */
    fun estimateCapacityMah(snap: BatterySnapshot): Int? {
        val cc = snap.chargeCounterUah ?: return null
        if (snap.level < 20) return null
        val mah = (cc / 1000.0) / (snap.level / 100.0)
        return mah.toInt().takeIf { it in 1000..15000 }
    }

    /**
     * BATTERY_PROPERTY_STATE_OF_HEALTH exists on newer Android but is often restricted to
     * system apps. Look it up reflectively and accept only sane values.
     */
    private fun stateOfHealth(): Int? = try {
        val id = BatteryManager::class.java.getField("BATTERY_PROPERTY_STATE_OF_HEALTH").getInt(null)
        val v = context.getSystemService(BatteryManager::class.java)?.getIntProperty(id) ?: Int.MIN_VALUE
        v.takeIf { it in 1..100 }
    } catch (_: Throwable) {
        null
    }
}
