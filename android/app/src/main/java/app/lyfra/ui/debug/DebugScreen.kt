package app.lyfra.ui.debug

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import app.lyfra.collectors.battery.CurrentNormalizer
import app.lyfra.collectors.battery.selfcost.EnergyModel
import app.lyfra.core.data.AppPrefs
import app.lyfra.core.data.BatteryRepository
import app.lyfra.core.data.SelfCostRepository
import app.lyfra.core.data.entity.AppSelfCostEntity
import app.lyfra.core.data.entity.BatteryForecastEntity
import app.lyfra.core.data.entity.BatterySampleEntity
import app.lyfra.core.data.entity.JobRunEntity
import app.lyfra.core.model.LyfraTime
import app.lyfra.ui.components.KeyValue
import app.lyfra.ui.components.Muted
import app.lyfra.ui.components.SectionCard
import app.lyfra.work.HourlyWorker
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.abs

data class DebugState(
    val jobs: List<JobRunEntity> = emptyList(),
    val resolved: List<BatteryForecastEntity> = emptyList(),
    val forecastCount: Int = 0,
    val samples: List<BatterySampleEntity> = emptyList(),
    val selfCost: List<AppSelfCostEntity> = emptyList(),
    val calibration: CurrentNormalizer.Calibration? = null,
)

@HiltViewModel
class DebugViewModel @Inject constructor(
    @ApplicationContext private val ctx: android.content.Context,
    private val batteryRepo: BatteryRepository,
    selfCostRepo: SelfCostRepository,
    val prefs: AppPrefs,
    private val db: app.lyfra.core.data.LyfraDatabase,
) : ViewModel() {
    private val calibration = MutableStateFlow<CurrentNormalizer.Calibration?>(null)

    val state: StateFlow<DebugState> = combine(
        selfCostRepo.observeJobRunsSince(System.currentTimeMillis() - 24 * 3_600_000L),
        batteryRepo.observeResolvedForecasts(100),
        batteryRepo.observeForecastCount(),
        batteryRepo.observeRecent(40),
        combine(selfCostRepo.observeRecent(7), calibration) { a, b -> a to b },
    ) { jobs, resolved, fc, samples, (sc, cal) ->
        DebugState(jobs, resolved, fc, samples, sc, cal)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DebugState())

    init {
        viewModelScope.launch {
            calibration.value = CurrentNormalizer.detect(batteryRepo.recentDischargeRawCurrents())
        }
    }

    val checks = MutableStateFlow<List<app.lyfra.verify.Check>?>(null)
    val checking = MutableStateFlow(false)

    fun runDataCheck() {
        if (checking.value) return
        checking.value = true
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try { checks.value = app.lyfra.verify.DataVerifier(ctx, db).run() } finally { checking.value = false }
        }
    }

    // Declared after `checks`/`checking` so they're initialised before the first run.
    init { runDataCheck() }

    fun runHourlyNow() {
        WorkManager.getInstance(ctx).enqueue(OneTimeWorkRequestBuilder<HourlyWorker>().build())
    }
}

@Composable
fun DebugScreen(padding: PaddingValues, vm: DebugViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val checks by vm.checks.collectAsStateWithLifecycle()
    val checking by vm.checking.collectAsStateWithLifecycle()
    LazyColumn(
        Modifier.fillMaxSize().padding(padding),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            SectionCard("Data check: Lyfra vs original sources") {
                if (checking) Muted("Checking…")
                checks?.groupBy { it.area }?.forEach { (area, list) ->
                    Text(area, style = MaterialTheme.typography.titleSmall)
                    list.forEach { c ->
                        val color = when (c.status) {
                            app.lyfra.verify.Check.Status.OK -> app.lyfra.ui.theme.StatusColors.good
                            app.lyfra.verify.Check.Status.WARN -> app.lyfra.ui.theme.StatusColors.warn
                            app.lyfra.verify.Check.Status.FAIL -> app.lyfra.ui.theme.StatusColors.bad
                            app.lyfra.verify.Check.Status.SKIP -> androidx.compose.ui.graphics.Color.Gray
                        }
                        KeyValue("${c.status} · ${c.what}", "${c.lyfra}  vs  ${c.source}", color)
                        c.note?.let { Muted(it) }
                    }
                }
                OutlinedButton(onClick = vm::runDataCheck, enabled = !checking) { Text("Run data check") }
            }
        }
        item {
            SectionCard("Jobs, last 24h") {
                if (s.jobs.isEmpty()) Muted("No job runs yet.")
                s.jobs.groupBy { it.job }.forEach { (job, runs) ->
                    val cpu = runs.sumOf { it.cpuMs }
                    val net = runs.sumOf { it.netBytes }
                    val mj = EnergyModel.milliJoules(cpu, runs.size, net, 0)
                    val pct = EnergyModel.batteryPct(mj, vm.prefs.capacityMahEstimate)
                    Text(job, style = MaterialTheme.typography.titleSmall)
                    KeyValue("Runs / failed", "${runs.size} / ${runs.count { !it.ok }}")
                    KeyValue("Avg duration", "${runs.map { it.durationMs }.average().toLong()} ms")
                    KeyValue("CPU total", "$cpu ms")
                    KeyValue("Est. cost", "%.3f%% battery".format(pct))
                    runs.firstOrNull { !it.ok }?.note?.let { Muted("Last error: $it") }
                }
                Muted("Budget: ≤ 1 scheduled wake-up per hour.")
                OutlinedButton(onClick = vm::runHourlyNow) { Text("Run hourly job now") }
            }
        }
        item {
            SectionCard("Forecast accuracy (time to 15%)") {
                KeyValue("Forecasts logged", "${s.forecastCount}")
                KeyValue("Scored (reached 15% unplugged)", "${s.resolved.size}")
                if (s.resolved.isNotEmpty()) {
                    val errs = s.resolved.mapNotNull { it.errorMin }
                    KeyValue("Mean |error|", "${errs.map { abs(it) }.average().toInt()} min")
                    KeyValue("Mean bias", "${errs.average().toInt()} min (+ = too optimistic)")
                    KeyValue("Within ±30 min", "${errs.count { abs(it) <= 30 } * 100 / errs.size}%")
                } else Muted("Scored once the phone drains to 15% without charging in between.")
            }
        }
        item {
            SectionCard("Current sensor calibration") {
                Muted(s.calibration?.note ?: "…")
                KeyValue("Battery capacity used for estimates", vm.prefs.capacityMahEstimate.takeIf { it > 0 }?.let { "$it mAh" } ?: "default ${EnergyModel.DEFAULT_CAPACITY_MAH} mAh")
            }
        }
        item {
            SectionCard("Self-cost, last 7 days") {
                if (s.selfCost.isEmpty()) Muted("—")
                s.selfCost.forEach {
                    KeyValue(it.date, "%.2f%% · cpu %ds · %d wakeups · %d events".format(it.estBatteryPct, it.cpuMs / 1000, it.wakeups, it.events))
                }
            }
        }
        item { Text("Raw samples (latest 40)", style = MaterialTheme.typography.titleMedium) }
        items(s.samples, key = { it.id }) { r ->
            Text(
                "${LyfraTime.full(r.ts)}  ${r.level}%  ${r.plugged}  ${r.reason}\n" +
                    "  scr=${if (r.screenOn) "on" else "off"} ps=${r.powerSave} idle=${r.deviceIdle} net=${r.network} " +
                    "T=${r.tempC} V=${r.voltageMv} I=${r.currentUa}µA(raw ${r.currentRaw}) Q=${r.chargeCounterUah} " +
                    "br=${r.brightness} fg=${r.fgPackage ?: "-"}",
                fontFamily = FontFamily.Monospace, fontSize = 11.sp,
            )
            HorizontalDivider()
        }
    }
}
