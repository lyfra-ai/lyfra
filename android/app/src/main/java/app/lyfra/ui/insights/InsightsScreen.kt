package app.lyfra.ui.insights

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import app.lyfra.ui.components.toTile
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.data.entity.InsightEntity
import app.lyfra.core.data.entity.RuleStateEntity
import app.lyfra.core.model.LyfraTime
import app.lyfra.nudge.PatternRunner
import app.lyfra.rules.Rule
import app.lyfra.rules.RulesEngine
import app.lyfra.ui.components.Muted
import app.lyfra.ui.components.SectionCard
import app.lyfra.ui.theme.StatusColors
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import javax.inject.Inject

@HiltViewModel
class InsightsViewModel @Inject constructor(
    @ApplicationContext private val ctx: Context,
    db: LyfraDatabase,
    val engine: RulesEngine,
    private val patterns: PatternRunner,
    private val data: app.lyfra.insights.LifeData,
) : ViewModel() {
    /** Last complete month vs the one before. */
    val month = MutableStateFlow<app.lyfra.insights.MonthReport?>(null)
    init {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { app.lyfra.insights.MonthReports.build(data, java.time.YearMonth.now(LyfraTime.ZONE).minusMonths(1)) }
                .onSuccess { month.value = it }
        }
    }
    val findings = db.insights().observePatterns()
    val nudges = db.insights().observeNudges(40)
    val states = db.insights().observeStates()
    val refreshing = MutableStateFlow(false)
    val officeDays = MutableStateFlow(engine.officeDays)

    init { if (patterns.due()) refresh() }

    /** Weekly report card: 0 = this week, 1 = last week… */
    val weekOffset = MutableStateFlow(0L)
    val week = MutableStateFlow<app.lyfra.insights.WeeklyReport?>(null)
    fun loadWeek(off: Long) {
        weekOffset.value = off
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val w = app.lyfra.insights.WeeklyReports.weekOf(java.time.LocalDate.now(LyfraTime.ZONE)).minusWeeks(off)
            runCatching { app.lyfra.insights.WeeklyReports.build(data, w) }.onSuccess { week.value = it }
        }
    }
    init { loadWeek(0) }

    fun refresh() {
        if (refreshing.value) return
        refreshing.value = true
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { try { patterns.run() } finally { refreshing.value = false } }
    }

    fun toggle(rule: Rule, on: Boolean) = viewModelScope.launch { engine.setEnabled(rule, on) }
    fun setThreshold(rule: Rule, v: Double) = viewModelScope.launch { engine.setThreshold(rule, v) }
    fun toggleOffice(day: Int) {
        val now = engine.officeDays.let { if (day in it) it - day else it + day }
        engine.officeDays = now; officeDays.value = now
    }
}

private fun group(i: InsightEntity) = Regex("\"group\":\"([^\"]+)\"").find(i.dataJson.orEmpty())?.groupValues?.get(1) ?: "Other"

@Composable
fun InsightsScreen(padding: PaddingValues, vm: InsightsViewModel = hiltViewModel()) {
    val findings by vm.findings.collectAsStateWithLifecycle(emptyList())
    val nudges by vm.nudges.collectAsStateWithLifecycle(emptyList())
    val states by vm.states.collectAsStateWithLifecycle(emptyList())
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val office by vm.officeDays.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<Rule?>(null) }
    val byId = states.associateBy { it.ruleId }

    LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            SectionCard("What I've learned about you", accent = app.lyfra.ui.theme.Grad.insight) {
                if (findings.isEmpty()) Muted(if (refreshing) "Looking for patterns…" else "Nothing yet. Patterns need about a week of data; correlations need 20+ days.")
                val order = listOf("Rhythm", "Health", "Mood", "Phone", "Money", "Work", "Places", "Connections")
                if (findings.isNotEmpty()) Muted("Tap a tile for the details.")
                app.lyfra.ui.components.TileGrid(
                    findings.sortedBy { order.indexOf(group(it)).let { i -> if (i < 0) 99 else i } }.map { it.toTile() },
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = vm::refresh, enabled = !refreshing) { Text(if (refreshing) "Working…" else "Refresh now") }
                    Muted("  Also runs nightly while charging.")
                }
            }
        }
        item {
            val w by vm.week.collectAsStateWithLifecycle()
            val off by vm.weekOffset.collectAsStateWithLifecycle()
            w?.let { WeeklyCard(it, onPrev = { vm.loadWeek(off + 1) }, onNext = if (off > 0) ({ vm.loadWeek(off - 1) }) else null) }
        }
        item {
            val m by vm.month.collectAsStateWithLifecycle()
            m?.takeIf { it.rows.size >= 2 }?.let { r ->
                SectionCard("${r.title} in review", accent = app.lyfra.ui.theme.Grad.day) {
                    r.rows.forEach { row ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(row.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            Text(row.now, fontWeight = FontWeight.SemiBold)
                            val c = row.changePct
                            Text(
                                if (c == null || kotlin.math.abs(c) < 3) "   ·" else if (c > 0) "  ↑$c%" else "  ↓${-c}%",
                                Modifier.width(64.dp), style = MaterialTheme.typography.labelMedium,
                                color = when {
                                    c == null || kotlin.math.abs(c) < 3 || row.better == null -> MaterialTheme.colorScheme.onSurfaceVariant
                                    (c > 0) == row.better -> StatusColors.good
                                    else -> StatusColors.warn
                                },
                            )
                        }
                    }
                    if (r.topCategories.isNotEmpty()) Muted("Most spent on: " + r.topCategories.joinToString(", ") { "${it.first} ${app.lyfra.util.Money.short(it.second)}" })
                    Muted("Change vs the month before.")
                }
            }
        }
        item {
            SectionCard("Recent nudges", accent = app.lyfra.ui.theme.Grad.insight) {
                if (nudges.isEmpty()) Muted("None yet. They arrive as notifications.")
                nudges.take(15).forEach { n ->
                    Row {
                        Column(Modifier.weight(1f)) {
                            Text(n.title, fontWeight = FontWeight.SemiBold)
                            Text(n.body, style = MaterialTheme.typography.bodySmall)
                        }
                        Text(LyfraTime.clockRelative(n.ts, System.currentTimeMillis()) + (n.userAction?.let { "\n$it" } ?: ""),
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                }
            }
        }
        item {
            SectionCard("Your week", accent = app.lyfra.ui.theme.Grad.day) {
                Muted("Tap the days you go to the office. Other weekdays count as WFH (used by the move nudge and briefing).")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DayOfWeek.entries.take(5).forEach { d ->
                        app.lyfra.ui.components.ChoicePill(d.name.take(3).lowercase().replaceFirstChar { it.uppercase() }, d.value in office) { vm.toggleOffice(d.value) }
                    }
                }
                Muted("Quiet hours %02d:%02d–%02d:%02d · max %d nudges a day".format(vm.engine.quietStart / 60, vm.engine.quietStart % 60, vm.engine.quietEnd / 60, vm.engine.quietEnd % 60, vm.engine.maxPerDay))
            }
        }
        item { Text("Nudge rules", style = MaterialTheme.typography.titleMedium) }
        items(vm.engine.rules, key = { it.id }) { rule ->
            val st: RuleStateEntity? = byId[rule.id]
            val enabled = st?.enabled ?: rule.defaultEnabled
            Column(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(rule.name, fontWeight = FontWeight.SemiBold)
                        Text(rule.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (st?.autoMuted == true) Text("Muted: ignored ${st.ignoreStreak}× in a row. Switch on to resume.", color = StatusColors.warn, style = MaterialTheme.typography.bodySmall)
                        st?.lastFired?.let { Muted("Last sent ${LyfraTime.clockRelative(it, System.currentTimeMillis())}") }
                        if (rule.thresholdLabel != null) TextButton(onClick = { editing = rule }) {
                            Text("Setting: ${fmt(st?.threshold ?: rule.defaultThreshold)} ${rule.thresholdLabel}")
                        }
                    }
                    Switch(checked = enabled && st?.autoMuted != true, onCheckedChange = { vm.toggle(rule, it) })
                }
                HorizontalDivider()
            }
        }
    }

    editing?.let { rule ->
        var text by remember(rule.id) { mutableStateOf(fmt(byId[rule.id]?.threshold ?: rule.defaultThreshold)) }
        app.lyfra.ui.components.EditSheet(rule.name, { editing = null }, actions = {
            androidx.compose.material3.Button(enabled = text.toDoubleOrNull() != null, onClick = { text.toDoubleOrNull()?.let { vm.setThreshold(rule, it) }; editing = null },
                shape = androidx.compose.foundation.shape.CircleShape) { Text("Save") }
        }) {
            OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text(rule.thresholdLabel ?: "") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                textStyle = MaterialTheme.typography.headlineSmall)
        }
    }
}

private fun fmt(d: Double?) = d?.let { if (it % 1.0 == 0.0) "%,d".format(it.toLong()) else "%.1f".format(it) } ?: ""
