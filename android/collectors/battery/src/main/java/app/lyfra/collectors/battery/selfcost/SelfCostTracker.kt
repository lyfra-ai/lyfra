package app.lyfra.collectors.battery.selfcost

import android.content.Context
import android.net.TrafficStats
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.edit
import app.lyfra.core.data.AppPrefs
import app.lyfra.core.data.SelfCostRepository
import app.lyfra.core.data.entity.AppSelfCostEntity
import app.lyfra.core.data.entity.JobRunEntity
import app.lyfra.core.model.LyfraTime
import java.util.concurrent.atomic.AtomicInteger

/**
 * Rough energy model for Lyfra's own work (spec 5.5). Deliberately conservative
 * (over- rather than under-estimates) and always labelled as an estimate.
 */
object EnergyModel {
    /** ~300 mW for one busy core. */
    const val MJ_PER_CPU_MS = 0.3
    /** CPU + radio tail for a scheduled wake-up from deep sleep. */
    const val MJ_PER_WAKEUP = 400.0
    /** ~2 J per MB, a blend of Wi-Fi and 4G. */
    const val MJ_PER_BYTE = 0.002
    /** A broadcast handled while the phone is already awake. */
    const val MJ_PER_EVENT = 2.0
    const val NOMINAL_VOLTS = 3.85
    const val DEFAULT_CAPACITY_MAH = 4500

    fun milliJoules(cpuMs: Long, wakeups: Int, netBytes: Long, events: Int): Double =
        cpuMs * MJ_PER_CPU_MS + wakeups * MJ_PER_WAKEUP + netBytes * MJ_PER_BYTE + events * MJ_PER_EVENT

    fun batteryPct(mj: Double, capacityMah: Int): Double {
        val cap = if (capacityMah > 0) capacityMah else DEFAULT_CAPACITY_MAH
        val batteryJ = cap * NOMINAL_VOLTS * 3.6 // mAh × V × 3.6 = J
        return mj / 1000.0 / batteryJ * 100.0
    }
}

class SelfCostTracker(
    private val context: Context,
    private val repo: SelfCostRepository,
    private val prefs: AppPrefs,
) {
    private val events = AtomicInteger(0)
    private val rows = AtomicInteger(0)
    private val wakeups = AtomicInteger(0)

    fun countEvent() { events.incrementAndGet() }
    fun countRow() { rows.incrementAndGet() }
    fun countWakeup() { wakeups.incrementAndGet() }

    /** Wraps a background job: records duration, process CPU and network deltas as a job_run row. */
    suspend fun <T> trackJob(name: String, block: suspend () -> T): T {
        countWakeup()
        val t0 = SystemClock.elapsedRealtime()
        val cpu0 = Process.getElapsedCpuTime()
        val net0 = uidBytes()
        var ok = false
        var note: String? = null
        try {
            return block().also { ok = true }
        } catch (e: Exception) {
            note = e.javaClass.simpleName + ": " + (e.message ?: "")
            throw e
        } finally {
            val net1 = uidBytes()
            repo.recordJobRun(
                JobRunEntity(
                    job = name,
                    startTs = System.currentTimeMillis() - (SystemClock.elapsedRealtime() - t0),
                    durationMs = SystemClock.elapsedRealtime() - t0,
                    cpuMs = Process.getElapsedCpuTime() - cpu0,
                    netBytes = if (net0 >= 0 && net1 >= net0) net1 - net0 else 0,
                    ok = ok,
                    note = note?.take(200),
                ),
            )
        }
    }

    /**
     * Folds CPU/network deltas since the last flush plus in-memory counters into today's row.
     * Called hourly by the worker and when the service stops.
     */
    suspend fun flush(now: Long = System.currentTimeMillis()) {
        val sp = prefs.raw
        val boot = bootCount()
        val procKey = "$boot:${Process.getStartUptimeMillis()}"

        val cpuNow = Process.getElapsedCpuTime()
        val cpuDelta = if (sp.getString(K_PROC, null) == procKey) {
            (cpuNow - sp.getLong(K_CPU, 0L)).coerceAtLeast(0)
        } else cpuNow // new process: all of its CPU so far is uncounted

        val netNow = uidBytes()
        val netDelta = when {
            netNow < 0 -> 0L
            sp.getInt(K_BOOT, -1) == boot -> (netNow - sp.getLong(K_NET, 0L)).coerceAtLeast(0)
            else -> netNow
        }
        sp.edit {
            putString(K_PROC, procKey); putLong(K_CPU, cpuNow)
            putInt(K_BOOT, boot); putLong(K_NET, netNow.coerceAtLeast(0))
        }

        val ev = events.getAndSet(0)
        val rw = rows.getAndSet(0)
        val wk = wakeups.getAndSet(0)
        val date = LyfraTime.localDate(now)
        val prev = repo.forDate(date)
        val cpu = (prev?.cpuMs ?: 0) + cpuDelta
        val wakes = (prev?.wakeups ?: 0) + wk
        val evts = (prev?.events ?: 0) + ev
        val net = (prev?.netBytes ?: 0) + netDelta
        val mj = EnergyModel.milliJoules(cpu, wakes, net, evts)
        repo.upsert(
            AppSelfCostEntity(
                date = date,
                cpuMs = cpu,
                wakeups = wakes,
                events = evts,
                netBytes = net,
                rowsWritten = (prev?.rowsWritten ?: 0) + rw,
                estMilliJoules = mj,
                estBatteryPct = EnergyModel.batteryPct(mj, prefs.capacityMahEstimate),
            ),
        )
    }

    private fun uidBytes(): Long {
        val rx = TrafficStats.getUidRxBytes(Process.myUid())
        val tx = TrafficStats.getUidTxBytes(Process.myUid())
        return if (rx < 0 || tx < 0) -1 else rx + tx
    }

    private fun bootCount(): Int = try {
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT)
    } catch (_: Exception) {
        -1
    }

    private companion object {
        const val K_PROC = "selfcost_proc_key"
        const val K_CPU = "selfcost_cpu_ms"
        const val K_BOOT = "selfcost_boot"
        const val K_NET = "selfcost_net_bytes"
    }
}
