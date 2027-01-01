package app.lyfra.collectors.battery

import android.content.Intent
import android.util.Log
import app.lyfra.collectors.battery.selfcost.SelfCostTracker
import app.lyfra.core.data.AppPrefs
import app.lyfra.core.data.BatteryRepository
import app.lyfra.core.data.entity.BatterySampleEntity
import app.lyfra.core.model.LyfraTime
import app.lyfra.core.model.PlugType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Turns battery/device broadcasts into battery_sample rows (spec 5.1).
 *
 * Must be driven from a single background thread (the service's HandlerThread): state below is
 * not synchronised, and reads here are synchronous but cheap. DB writes go to [scope].
 */
class BatterySampler(
    private val reader: BatteryReader,
    private val device: DeviceStateReader,
    private val repo: BatteryRepository,
    private val selfCost: SelfCostTracker,
    private val healthReader: BatteryHealthReader,
    private val prefs: AppPrefs,
    private val scope: CoroutineScope,
    private val onSample: suspend (BatterySampleEntity) -> Unit = {},
) {
    private var lastLevel = -1
    private var lastPlug: PlugType? = null
    private var calibration = CurrentNormalizer.DEFAULT
    private var samplesSinceCalibration = Int.MAX_VALUE

    val currentCalibration: CurrentNormalizer.Calibration get() = calibration

    /** ACTION_BATTERY_CHANGED fires often (temperature, voltage); only level/plug changes are recorded. */
    fun onBatteryChanged(intent: Intent) {
        selfCost.countEvent()
        val snap = reader.read(intent) ?: return
        if (snap.level == lastLevel && snap.plug == lastPlug) return
        val reason = when {
            lastPlug == null -> "start"
            snap.plug != lastPlug -> "plug"
            else -> "level"
        }
        record(snap, reason)
    }

    /** Screen on/off, power-save and doze changes: record state even if level didn't move. */
    fun onDeviceEvent(reason: String) {
        selfCost.countEvent()
        val snap = reader.read() ?: return
        record(snap, reason)
    }

    private fun record(snap: BatterySnapshot, reason: String) {
        val prevLevel = lastLevel
        val prevPlug = lastPlug
        lastLevel = snap.level
        lastPlug = snap.plug

        val now = System.currentTimeMillis()
        val screenOn = device.isScreenOn()
        val sample = BatterySampleEntity(
            ts = now,
            localDate = LyfraTime.localDate(now),
            level = snap.level,
            plugged = snap.plug.name,
            status = snap.status,
            tempC = snap.tempC,
            voltageMv = snap.voltageMv,
            currentUa = CurrentNormalizer.normalize(snap.currentRaw, calibration),
            currentRaw = snap.currentRaw,
            chargeCounterUah = snap.chargeCounterUah,
            screenOn = screenOn,
            powerSave = device.isPowerSave(),
            deviceIdle = device.isDeviceIdle(),
            network = device.networkType().name,
            brightness = if (screenOn) device.brightness() else null,
            brightnessAuto = if (screenOn) device.brightnessAuto() else null,
            fgPackage = if (screenOn) device.foregroundPackage(now) else null,
            reason = reason,
        )
        healthReader.estimateCapacityMah(snap)?.let { if (it != prefs.capacityMahEstimate) prefs.capacityMahEstimate = it }

        scope.launch {
            try {
                repo.insertSample(sample)
                selfCost.countRow()
                val wasUnplugged = prevPlug == PlugType.NONE
                if (wasUnplugged && snap.plug.isPlugged) repo.markForecastsPlugged()
                if (snap.plug == PlugType.NONE && prevLevel > 15 && snap.level <= 15) {
                    repo.resolveForecastsAt15(now)
                }
                if (++samplesSinceCalibration >= 50) {
                    samplesSinceCalibration = 0
                    calibration = CurrentNormalizer.detect(repo.recentDischargeRawCurrents())
                    Log.i(TAG, "Current calibration: ${calibration.note}")
                }
                onSample(sample)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to store battery sample", e)
            }
        }
    }

    private companion object { const val TAG = "Lyfra/Battery" }
}
