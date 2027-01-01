package app.lyfra.ui.battery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lyfra.collectors.battery.forecast.ForecastText
import app.lyfra.core.data.entity.AppSelfCostEntity
import app.lyfra.core.model.LyfraTime
import app.lyfra.core.model.PlugType
import app.lyfra.ui.components.KeyValue
import app.lyfra.ui.components.LevelChart
import app.lyfra.ui.components.Muted
import app.lyfra.ui.components.SectionCard
import app.lyfra.ui.theme.StatusColors

@Composable
fun BatteryScreen(padding: PaddingValues, vm: BatteryViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    Column(
        Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        NowCard(s)
        SectionCard("Level") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ChartRange.entries.forEach { r ->
                    FilterChip(selected = s.range == r, onClick = { vm.setRange(r) }, label = { Text(r.label) })
                }
            }
            if (s.chartSamples.isEmpty()) Muted("No samples yet. They appear each time the level moves by 1%.")
            else LevelChart(s.chartSamples, s.chartFrom, s.chartTo)
            Muted("Shaded = charging. Dashed line = 15%.")
        }
        DrainCard(s)
        SectionCard("What's draining it") {
            Muted("Per-app estimates arrive in M6. They need Usage access and a few days of samples.")
        }
        SelfCostCard(s.selfCost)
        HealthCard(s)
    }
}

@Composable
private fun NowCard(s: BatteryUiState) {
    SectionCard("Right now") {
        val l = s.latest
        if (l == null) {
            Muted("Waiting for the first sample…")
            return@SectionCard
        }
        val plugged = l.plugged != PlugType.NONE.name
        Text(
            "${l.level}%" + if (plugged) " · charging (${l.plugged.lowercase()})" else "",
            style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold,
        )
        if (plugged) {
            val c = s.charge
            if (c?.fullAt != null) {
                Text("Full around ${LyfraTime.clockRelative(c.fullAt!!, System.currentTimeMillis())}")
                Muted(if (c.source == "system") "Android's own estimate." else "From your learned charge rate.")
            } else Muted("No charge-time estimate yet.")
        } else s.forecast?.let { f ->
            Text(ForecastText.headline(f))
            ForecastText.range(f)?.let { Muted(it) }
            ForecastText.idle(f)?.let { Muted(it) }
            ForecastText.confidence(f)?.let { Muted(it) }
        }
        Muted("Last sample ${LyfraTime.clockRelative(l.ts, System.currentTimeMillis())} · ${l.tempC ?: "?"}°C")
    }
}

@Composable
private fun DrainCard(s: BatteryUiState) {
    val m = s.model ?: return
    SectionCard("Drain rates (learned)") {
        KeyValue("Screen on", "%.1f %%/h".format(m.globalOnRate))
        KeyValue("Screen off", "%.1f %%/h".format(m.globalOffRate))
        val night = (0..6).map { m.offRate[it] }.average()
        KeyValue("Overnight screen-off (00–07)", "%.1f %%/h".format(night))
        m.chargeRatePerHour?.let { KeyValue("Charging", "%.0f %%/h".format(it)) }
        Muted("History: ${"%.1f".format(m.hoursOfHistory)} h unplugged, ${m.sessionCount} full sessions. Exponentially weighted, last 7 days.")
    }
}

@Composable
private fun SelfCostCard(rows: List<AppSelfCostEntity>) {
    SectionCard("Lyfra's own cost (estimate)") {
        val today = rows.firstOrNull { it.date == LyfraTime.localDate(System.currentTimeMillis()) }
        if (today == null) {
            Muted("First totals appear after the hourly job runs.")
            return@SectionCard
        }
        val pct = today.estBatteryPct
        val color = when { pct > 3 -> StatusColors.bad; pct > 2 -> StatusColors.warn; else -> StatusColors.good }
        KeyValue("Today", "%.2f%% of battery".format(pct), color)
        if (pct > 3) Text("Over the 3% hard limit. Check the Debug screen for the job causing it.", color = StatusColors.bad)
        KeyValue("CPU time", "%.1f s".format(today.cpuMs / 1000.0))
        KeyValue("Wake-ups / events", "${today.wakeups} / ${today.events}")
        KeyValue("Network", "%.1f KB".format(today.netBytes / 1024.0))
        KeyValue("Rows written", "${today.rowsWritten}")
        Muted("Budget: under 2%/day. Estimated from CPU time, wake-ups and network bytes.")
    }
}

@Composable
private fun HealthCard(s: BatteryUiState) {
    SectionCard("Battery health") {
        val h = s.health
        if (h == null) { Muted("Reading…"); return@SectionCard }
        KeyValue("Health", h.health)
        KeyValue("Cycle count", h.cycleCount?.toString() ?: "not available on this phone")
        KeyValue("State of health", h.stateOfHealthPct?.let { "$it%" } ?: "not available on this phone")
        KeyValue("Est. full capacity", h.estimatedCapacityMah?.let { "$it mAh" } ?: "not available on this phone")
        h.technology?.let { KeyValue("Chemistry", it) }
    }
}
