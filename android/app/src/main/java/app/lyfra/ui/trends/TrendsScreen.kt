package app.lyfra.ui.trends

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.model.LyfraTime
import app.lyfra.ui.components.Muted
import app.lyfra.ui.components.SectionCard
import app.lyfra.ui.theme.StatusColors
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import java.time.DayOfWeek
import java.time.LocalDate
import javax.inject.Inject
import kotlin.math.roundToInt

/** One metric over a range: a value per day (null = nothing recorded that day) and the user's target. */
data class Series(
    val labels: List<String>, val values: List<Float?>, val target: Float?, val atMost: Boolean,
    val unit: String, val color: Color, val note: String, val points: List<String> = emptyList(),
)

enum class Metric(val label: String, val color: Color) {
    KCAL_IN("Calories eaten", Color(0xFF84CC16)), KCAL_OUT("Calories burned", Color(0xFFF97316)),
    PROTEIN("Protein", Color(0xFF8B5CF6)), FAT("Fat", Color(0xFFF43F5E)), FIBER("Fibre", Color(0xFF10B981)),
    SUGAR("Sugar", Color(0xFFEC4899)), WATER("Water", Color(0xFF3B82F6)), STEPS("Steps", Color(0xFF14B8A6)),
    SLEEP("Sleep", Color(0xFF6366F1)), WEIGHT("Weight", Color(0xFF64748B)), BODY_FAT("Body fat", Color(0xFFB45309)), TAGS("Food tags", Color(0xFFDC2626)),
}

@HiltViewModel
class TrendsViewModel @Inject constructor(private val db: LyfraDatabase) : ViewModel() {
    val metric = MutableStateFlow(Metric.KCAL_IN)
    val days = MutableStateFlow(30)
    val tag = MutableStateFlow<String?>(null)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val series = combine(metric, days, tag) { m, d, t -> Triple(m, d, t) }.mapLatest { (m, d, t) -> build(m, d, t) }
        .flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Tags seen in the food log plus those with a weekly limit. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val tags = days.mapLatest { d ->
        val from = LocalDate.now(LyfraTime.ZONE).minusDays(d.toLong()).toString()
        (db.intake().fromDate(from).flatMap { it.tags?.split(",") ?: emptyList() } +
            db.plans().activeGoals().filter { it.metric == "tag" }.mapNotNull { it.category }).filter { it.isNotBlank() }
            .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private suspend fun build(m: Metric, n: Int, tag: String?): Series = build0(m, n, tag).let { s ->
        // Daily series get full day names for the tap readout; tag weeks keep their own labels.
        if (m == Metric.TAGS) s.copy(points = s.labels.map { "Week of $it" })
        else s.copy(points = (n - 1 downTo 0).map { app.lyfra.ui.components.dayPoint(LocalDate.now(LyfraTime.ZONE).minusDays(it.toLong()).toString()) })
    }

    private suspend fun build0(m: Metric, n: Int, tag: String?): Series {
        val today = LocalDate.now(LyfraTime.ZONE)
        val dates = (n - 1 downTo 0).map { today.minusDays(it.toLong()) }
        val ds = dates.map { it.toString() }
        val from = ds.first()
        val goals = db.plans().activeGoals()
        fun goal(metric: String, cat: String? = null) = goals.firstOrNull { it.metric == metric && it.category == cat }
        fun limit(metric: String, cat: String? = null) = goal(metric, cat)?.let { g -> g.direction?.let { it == "at_most" } ?: (metric in setOf("kcal", "fat", "sugar", "sodium", "screen", "tag")) } ?: false
        val labels = dates.mapIndexed { i, d ->
            when {
                n <= 7 -> d.dayOfWeek.name.take(1)
                n <= 31 -> if (i % 5 == 0 || i == n - 1) "${d.dayOfMonth}" else ""
                else -> if (d.dayOfMonth == 1 || i == 0) d.month.name.take(3).lowercase().replaceFirstChar(Char::uppercase) else ""
            }
        }
        val intake = if (m in setOf(Metric.KCAL_IN, Metric.PROTEIN, Metric.FAT, Metric.FIBER, Metric.SUGAR, Metric.WATER, Metric.TAGS))
            db.intake().fromDate(from).filter { !it.deleted } else emptyList()
        val food = intake.filter { it.kind != "water" }.groupBy { it.localDate }
        val drink = intake.groupBy { it.localDate }
        // Days with no meal logged stay empty: a gap, not zero.
        fun perFood(f: (app.lyfra.core.data.entity.IntakeEntity) -> Double?) = ds.map { d -> food[d]?.sumOf { f(it) ?: 0.0 }?.toFloat() }
        fun logged(v: List<Float?>) = "${v.count { it != null }} of $n days recorded"
        return when (m) {
            Metric.KCAL_IN -> perFood { it.kcal }.let { Series(labels, it, goal("kcal")?.target?.toFloat(), limit("kcal"), "kcal", m.color, logged(it)) }
            Metric.PROTEIN -> perFood { it.proteinG }.let { Series(labels, it, goal("protein")?.target?.toFloat(), limit("protein"), "g", m.color, logged(it)) }
            Metric.FAT -> perFood { it.fatG }.let { Series(labels, it, goal("fat")?.target?.toFloat(), limit("fat"), "g", m.color, logged(it)) }
            Metric.FIBER -> perFood { it.fiberG }.let { Series(labels, it, goal("fiber")?.target?.toFloat(), limit("fiber"), "g", m.color, logged(it)) }
            Metric.SUGAR -> perFood { it.sugarG }.let { Series(labels, it, goal("sugar")?.target?.toFloat(), limit("sugar"), "g", m.color, logged(it)) }
            Metric.WATER -> ds.map { d -> drink[d]?.sumOf { it.waterMl ?: 0.0 }?.takeIf { it > 0 }?.div(1000)?.toFloat() }
                .let { Series(labels, it, (goal("water")?.target ?: 2500.0).div(1000).toFloat(), false, "L", m.color, logged(it)) }
            Metric.KCAL_OUT, Metric.STEPS -> {
                val h = db.health().dailyFrom(from).associateBy { it.localDate }
                if (m == Metric.STEPS) ds.map { d -> h[d]?.steps?.takeIf { it > 0 }?.toFloat() }.let { Series(labels, it, goal("steps")?.target?.toFloat(), false, "steps", m.color, logged(it)) }
                else ds.map { d -> h[d]?.calories?.takeIf { it > 0 }?.toFloat() }.let { Series(labels, it, null, false, "kcal", m.color, logged(it)) }
            }
            Metric.SLEEP -> {
                val s = db.health().sleepFrom(from).groupBy { it.localDate }.mapValues { (_, l) -> l.sumOf { it.durationMin } / 60f }
                ds.map { s[it] }.let { Series(labels, it, goal("sleep")?.target?.div(60)?.toFloat(), false, "h", m.color, logged(it)) }
            }
            Metric.WEIGHT, Metric.BODY_FAT -> {
                val b = db.plans().bodyFrom(from).groupBy { it.localDate }.mapValues { (_, l) -> l.last() }
                val hc = db.health().dailyFrom(from).associate { it.localDate to it.weightKg }
                if (m == Metric.WEIGHT) ds.map { d -> (b[d]?.weightKg ?: hc[d])?.toFloat() }.let { Series(labels, it, null, false, "kg", m.color, logged(it)) }
                else ds.map { d -> b[d]?.bodyFatPct?.toFloat() }.let { Series(labels, it, null, false, "%", m.color, logged(it)) }
            }
            Metric.TAGS -> {
                // Weekly counts (Monday weeks), against the weekly limit.
                val t = tag ?: return Series(emptyList(), emptyList(), null, true, "", m.color, "Pick a tag.")
                val weeks = dates.map { it.with(DayOfWeek.MONDAY) }.distinct()
                val counts = weeks.map { w -> intake.count { e -> e.localDate >= w.toString() && e.localDate < w.plusDays(7).toString() && e.tags?.split(",")?.contains(t) == true }.toFloat() }
                Series(weeks.map { "${it.dayOfMonth}/${it.monthValue}" }, counts, goal("tag", t)?.target?.toFloat(), true, "× a week", m.color, "${weeks.size} weeks (Monday to Sunday)")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun TrendsScreen(padding: PaddingValues, vm: TrendsViewModel = hiltViewModel()) {
    val metric by vm.metric.collectAsStateWithLifecycle()
    val days by vm.days.collectAsStateWithLifecycle()
    val tag by vm.tag.collectAsStateWithLifecycle()
    val tags by vm.tags.collectAsStateWithLifecycle()
    val s by vm.series.collectAsStateWithLifecycle()
    LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Metric.entries.forEach { m -> app.lyfra.ui.components.ChoicePill(m.label, metric == m) { vm.metric.value = m; if (m == Metric.TAGS && tag == null) vm.tag.value = tags.firstOrNull() } }
            }
        }
        item {
            app.lyfra.ui.components.Segmented(listOf("7" to "Week", "30" to "Month", "90" to "3 months"), "$days", { vm.days.value = it.toInt() })
        }
        if (metric == Metric.TAGS) item {
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                tags.forEach { t -> app.lyfra.ui.components.ChoicePill(t.replace('_', ' '), tag == t, androidx.compose.ui.graphics.Color(0xFF7C3AED)) { vm.tag.value = t } }
                if (tags.isEmpty()) Muted("No tagged meals yet.")
            }
        }
        item {
            val v = s
            SectionCard(metric.label + if (metric == Metric.TAGS && tag != null) ": ${tag!!.replace('_', ' ')}" else "", accent = app.lyfra.ui.theme.Grad.food) {
                if (v == null) Muted("Loading…")
                else if (v.values.none { it != null }) Muted("Nothing recorded in this range.")
                else {
                    val shown = v.values.filterNotNull()
                    val avg = shown.average().toFloat()
                    fun fmt(x: Float) = when { v.unit == "L" || v.unit == "h" || v.unit == "kg" || v.unit == "%" -> "%.1f".format(x); else -> "%,d".format(x.roundToInt()) }
                    Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        app.lyfra.ui.components.Stat("${fmt(avg)} ${v.unit}", if (metric == Metric.TAGS) "average" else "average a day")
                        v.target?.let { t ->
                            val hit = shown.count { if (v.atMost) it <= t else it >= t }
                            app.lyfra.ui.components.Stat("$hit/${shown.size}", if (v.atMost) "within ${fmt(t)}" else "reached ${fmt(t)}",
                                color = if (hit * 2 >= shown.size) StatusColors.good else StatusColors.warn)
                        }
                    }
                    TrendBars(v.values, v.labels, v.color, v.target, v.atMost, v.points, v.unit)
                    Muted(v.note + (v.target?.let { " · dashed line: your ${if (v.atMost) "limit" else "target"}" } ?: ""))
                }
            }
        }
    }
}

/** Bars per day; null days are left empty. Bars over a limit (or under a target) are drawn in the warning colour. */
@Composable
private fun TrendBars(values: List<Float?>, labels: List<String>, color: Color, target: Float?, atMost: Boolean, points: List<String>, unit: String) {
    val grid = MaterialTheme.colorScheme.onSurfaceVariant
    val warn = StatusColors.warn
    var sel by androidx.compose.runtime.remember(values.size) { androidx.compose.runtime.mutableStateOf<Int?>(null) }
    Column(Modifier.fillMaxWidth()) {
        val i = sel
        Text(if (i == null) "Tap a bar for its exact value" else "${points.getOrNull(i) ?: labels.getOrNull(i) ?: ""}: " +
            (values[i]?.let { app.lyfra.ui.components.chartValue(it) + " $unit" } ?: "nothing recorded"),
            style = MaterialTheme.typography.labelMedium, fontWeight = if (i == null) FontWeight.Normal else FontWeight.SemiBold,
            color = if (i == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
        Canvas(Modifier.fillMaxWidth().height(150.dp).pointerInput(values.size) {
            detectTapGestures { o -> if (values.isNotEmpty()) { val n = (o.x / (size.width.toFloat() / values.size)).toInt().coerceIn(0, values.lastIndex); sel = if (sel == n) null else n } }
        }) {
            val max = maxOf(values.maxOf { it ?: 0f }, target ?: 0f, 1e-6f) * 1.1f
            val slot = size.width / values.size
            val bw = (slot * 0.7f).coerceAtLeast(1.5f)
            values.forEachIndexed { i, v ->
                if (v == null) return@forEachIndexed
                val h = size.height * (v / max)
                val bad = target != null && atMost && v > target
                val c = if (bad) warn else color
                drawRoundRect(if (sel == null || sel == i) c else c.copy(alpha = 0.35f), Offset(i * slot + (slot - bw) / 2, size.height - h), Size(bw, h), CornerRadius((bw / 3).coerceAtMost(6.dp.toPx())))
            }
            target?.let {
                val y = size.height - size.height * (it / max)
                drawLine(grid, Offset(0f, y), Offset(size.width, y), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
            }
        }
        if (labels.size > 31) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            labels.filter { it.isNotEmpty() }.forEach { Text(it, fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        } else Row(Modifier.fillMaxWidth()) {
            labels.forEach { Text(it, Modifier.weight(1f), fontSize = 9.sp, textAlign = TextAlign.Center, maxLines = 1, softWrap = false, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}
