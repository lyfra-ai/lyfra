package app.lyfra.ui.health

import app.lyfra.ui.components.chartValue
import app.lyfra.ui.components.hmMin
import app.lyfra.ui.components.dayPoint
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.data.entity.ExerciseSessionEntity
import app.lyfra.core.data.entity.HealthDailyEntity
import app.lyfra.core.data.entity.SleepSessionEntity
import app.lyfra.core.model.LyfraTime
import app.lyfra.ui.components.Bars
import app.lyfra.ui.components.KeyValue
import app.lyfra.ui.components.Legend
import app.lyfra.ui.components.LineTrend
import app.lyfra.ui.components.Muted
import app.lyfra.ui.components.Palette
import app.lyfra.ui.components.RangeBars
import app.lyfra.ui.components.SectionCard
import app.lyfra.ui.components.StackedBars
import app.lyfra.ui.components.Stat
import app.lyfra.util.openHealthConnect
import app.lyfra.util.rememberHealthConnectRequest
import app.lyfra.work.WorkScheduler
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.map
import java.time.LocalDate
import javax.inject.Inject
import kotlin.math.roundToInt

data class HealthState(
    val heartToday: List<app.lyfra.core.data.entity.HeartHourlyEntity> = emptyList(),
    val days: List<String> = emptyList(),
    val daily: Map<String, HealthDailyEntity> = emptyMap(),
    val sleep: List<SleepSessionEntity> = emptyList(),
    val exercise: List<ExerciseSessionEntity> = emptyList(),
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class HealthViewModel @Inject constructor(db: LyfraDatabase) : ViewModel() {
    val range = MutableStateFlow(7)
    val body = db.plans().observeBody()
    val recovery30 = db.plans().observeRecoveryFrom(LocalDate.now(LyfraTime.ZONE).minusDays(29).toString())
    val daily56 = db.health().observeDailyFrom(LocalDate.now(LyfraTime.ZONE).minusDays(55).toString())
    val workouts = db.plans().observeWorkoutsFrom(LocalDate.now(LyfraTime.ZONE).minusDays(60).toString())
    /** Sleep regularity over the last 30 nights (needs 7+ consecutive pairs). */
    val regularity: StateFlow<app.lyfra.insights.SleepRegularity.Result?> = run {
        val today = LocalDate.now(LyfraTime.ZONE)
        val dates = (30 downTo 0).map { today.minusDays(it.toLong()).toString() }
        db.health().observeSleepFrom(today.minusDays(31).toString()).map { app.lyfra.insights.SleepRegularity.of(it, dates) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val state: StateFlow<HealthState> = range.flatMapLatest { n ->
        val today = LocalDate.now(LyfraTime.ZONE)
        val from = today.minusDays(n - 1L).toString()
        combine(
            db.health().observeDailyFrom(from), db.health().observeSleepFrom(from), db.health().observeExerciseFrom(from),
            db.health().observeHeartFrom(LyfraTime.dayStart(System.currentTimeMillis())),
        ) { d, s, e, h ->
            HealthState(h, (n - 1 downTo 0).map { today.minusDays(it.toLong()).toString() }, d.associateBy { it.localDate }, s, e)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HealthState())
}

@Composable
fun HealthScreen(padding: PaddingValues, openTrends: () -> Unit = {}, openHealthFile: () -> Unit = {}, vm: HealthViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val n by vm.range.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    var scaleMissing by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(emptyList<String>()) }
    var permTick by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val connect = rememberHealthConnectRequest { permTick++ }
    androidx.compose.runtime.LaunchedEffect(permTick) {
        scaleMissing = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val db = dagger.hilt.android.EntryPointAccessors.fromApplication(ctx, app.lyfra.widget.WidgetEntryPoint::class.java).db()
                app.lyfra.util.ScaleImport.missingPermissions(ctx, db)
            }.getOrDefault(emptyList())
        }
    }
    fun lbl(d: String) = if (n <= 7) LocalDate.parse(d).dayOfWeek.name.take(2) else LocalDate.parse(d).dayOfMonth.let { if (it % 5 == 0 || it == 1) "$it" else "" }

    Column(
        Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            app.lyfra.ui.components.Segmented(listOf("7" to "7 days", "30" to "30 days", "90" to "90 days"), "$n", { vm.range.value = it.toInt() }, Modifier.weight(1f))
            app.lyfra.ui.components.ChoicePill("📈 Trends", false, onClick = openTrends)
        }
        androidx.compose.material3.Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp), color = androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerLow) {
            app.lyfra.ui.components.ListItemRow("🩺", androidx.compose.material3.MaterialTheme.colorScheme.primary, "My health file", "Conditions, medicines, targets and your reports", "›", onClick = openHealthFile)
        }
        val scaleTypes = setOf("Weight", "BodyFat", "BoneMass", "BodyWaterMass", "BasalMetabolicRate", "LeanBodyMass", "Height")
        if (scaleMissing.any { it in scaleTypes } && (s.daily.isNotEmpty() || s.sleep.isNotEmpty())) SectionCard("Smart scale", accent = app.lyfra.ui.theme.Grad.heart) {
            Muted("Allow Lyfra to read weight and body composition from Health Connect, and every weigh-in your scale app (Zepp Life, Mi Fitness…) syncs there lands in your Body log by itself. No screenshots needed.")
            Button(onClick = connect) { Text("Allow body data") }
        }
        if (s.daily.isEmpty() && s.sleep.isEmpty()) SectionCard("No health data yet", accent = app.lyfra.ui.theme.Grad.heart) {
            Muted("1. In your watch or fitness app (Fitbit, Samsung Health, Google Fit and others), turn on sync to Health Connect. In Fitbit: You → Settings (gear) → Health Connect.\n2. Tap Connect below and allow all.\n3. Tap Sync now. First sync reads 90 days of history.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = connect) { Text("Connect") }
                OutlinedButton(onClick = { openHealthConnect(ctx) }) { Text("Health Connect") }
                OutlinedButton(onClick = { WorkScheduler.syncNow(ctx) }) { Text("Sync now") }
            }
        }

        // Sleep
        val nights = s.days.map { d -> d to s.sleep.filter { it.localDate == d } }
        val withSleep = nights.filter { it.second.isNotEmpty() }
        SectionCard("Sleep", accent = app.lyfra.ui.theme.Grad.sleep) {
            if (withSleep.isEmpty()) { Muted("No sleep sessions in this range."); return@SectionCard }
            val avg = withSleep.map { p -> p.second.sumOf { it.durationMin } }.average()
            val deepAvg = withSleep.map { p -> p.second.sumOf { it.deepMin } }.average()
            val eff = s.sleep.mapNotNull { it.efficiency }.average()
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Stat(LyfraTime.hm(avg.toLong() * 60), "avg sleep")
                Stat(LyfraTime.hm(deepAvg.toLong() * 60), "avg deep")
                if (!eff.isNaN()) Stat("${(eff * 100).roundToInt()}%", "efficiency")
            }
            StackedBars(
                stacks = nights.map { (_, l) ->
                    val staged = l.sumOf { it.deepMin + it.lightMin + it.remMin }
                    if (staged == 0) listOf(0f, l.sumOf { it.durationMin }.toFloat(), 0f, 0f)
                    else listOf(l.sumOf { it.deepMin }.toFloat(), l.sumOf { it.lightMin }.toFloat(), l.sumOf { it.remMin }.toFloat(), l.sumOf { it.awakeMin }.toFloat())
                },
                colors = listOf(Palette.deep, Palette.light, Palette.rem, Palette.awake),
                points = nights.map { dayPoint(it.first) },
                readout = { n -> nights[n].let { (d, l) -> if (l.isEmpty()) "${dayPoint(d)}: no sleep recorded" else "${dayPoint(d)}: ${hmMin(l.sumOf { it.durationMin }.toFloat())} asleep" +
                    l.sumOf { it.deepMin }.let { deep -> if (deep > 0) " (deep ${hmMin(deep.toFloat())}, light ${hmMin(l.sumOf { it.lightMin }.toFloat())}, REM ${hmMin(l.sumOf { it.remMin }.toFloat())}, awake ${hmMin(l.sumOf { it.awakeMin }.toFloat())})" else "" } } },
                labels = s.days.map(::lbl), goal = 480f, height = 140.dp,
            )
            Legend(listOf(Palette.deep to "Deep", Palette.light to "Light", Palette.rem to "REM", Palette.awake to "Awake"))
            vm.regularity.collectAsStateWithLifecycle().value?.let { r ->
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    Stat("${r.index}/100", "regularity", color = if (r.index >= 80) app.lyfra.ui.theme.StatusColors.good else if (r.index < 60) app.lyfra.ui.theme.StatusColors.warn else androidx.compose.ui.graphics.Color.Unspecified)
                    r.weekendShiftMin?.let { Stat((if (it >= 0) "+" else "−") + LyfraTime.hm(kotlin.math.abs(it) * 60L), "weekend shift") }
                }
                Muted("Regularity: how alike your sleep timing is day to day (30 nights; 80+ is very regular).")
            }
            Muted("Bedtime")
            LineTrend(nights.map { (_, l) -> l.maxByOrNull { it.durationMin }?.let { bedtimeHours(it.start) } }, Palette.purple, height = 70.dp,
                points = nights.map { dayPoint(it.first) }, format = { h -> val t = (h + 18) % 24; "asleep at %02d:%02d".format(t.toInt(), ((t % 1) * 60).toInt()) },
                startLabel = "earlier ↓", endLabel = "later ↑")
        }

        // Steps
        SectionCard("Steps", accent = app.lyfra.ui.theme.Grad.activity) {
            val steps = s.days.map { (s.daily[it]?.steps ?: 0).toFloat() }
            val nonZero = steps.filter { it > 0 }
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Stat("%,d".format(if (nonZero.isEmpty()) 0 else nonZero.average().roundToInt()), "avg / day")
                Stat("%,d".format(steps.sum().roundToInt()), "total")
                Stat("${steps.count { it >= 8000 }}/${s.days.size}", "days ≥ 8k")
            }
            Bars(steps, s.days.map(::lbl), Palette.teal, goal = 8000f, height = 120.dp, unit = "steps", points = s.days.map(::dayPoint))
        }

        SectionCard("Calories & active minutes", accent = app.lyfra.ui.theme.Grad.activity) {
            Bars(s.days.map { (s.daily[it]?.calories ?: 0.0).toFloat() }, s.days.map(::lbl), Palette.orange, height = 80.dp, unit = "kcal", points = s.days.map(::dayPoint))
            Muted("Active minutes (from workouts)")
            Bars(s.days.map { (s.daily[it]?.activeMin ?: 0).toFloat() }, s.days.map(::lbl), Palette.green, height = 60.dp, unit = "active min", points = s.days.map(::dayPoint))
        }

        SectionCard("Heart", accent = app.lyfra.ui.theme.Grad.heart) {
            val rhr = s.days.map { s.daily[it]?.restingHr?.toFloat() }
            val hrv = s.days.map { s.daily[it]?.hrvMs?.toFloat() }
            val spo2 = s.days.map { s.daily[it]?.spo2Avg?.toFloat() }
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                s.days.lastOrNull { s.daily[it]?.restingHr != null }?.let { d -> val e = s.daily[d]!!
                    Stat("${e.restingHr!!.roundToInt()}", if (d < s.days.last().let { LocalDate.parse(it).minusDays(1).toString() }) "resting bpm · ${d.substring(8)}/${d.substring(5, 7)}" else "resting bpm") }
                hrv.filterNotNull().lastOrNull()?.let { Stat("${it.roundToInt()} ms", "HRV") }
                spo2.filterNotNull().lastOrNull()?.let { Stat("%.0f%%".format(it), "SpO₂") }
            }
            // Heart rate itself (Fitbit): daily low–high, and today hour by hour.
            val lows = s.days.map { s.daily[it]?.hrMin?.toFloat() }
            val highs = s.days.map { s.daily[it]?.hrMax?.toFloat() }
            if (lows.any { it != null }) {
                Muted("Heart rate range per day (lowest – highest)")
                RangeBars(lows, highs, s.days.map(::lbl), listOf(Palette.red, Palette.pink), unit = "bpm", points = s.days.map(::dayPoint))
            }
            if (s.heartToday.isNotEmpty()) {
                val hrs = s.heartToday
                Muted("Today, hour by hour: ${hrs.minOf { it.min }}–${hrs.maxOf { it.max }} bpm, avg now ${hrs.last().avg} bpm")
                val avg = MutableList<Float?>(24) { null }
                hrs.forEach { avg[LyfraTime.hourOfDay(it.hourStart)] = it.avg.toFloat() }
                LineTrend(avg.take(maxOf(LyfraTime.hourOfDay(System.currentTimeMillis()) + 1, 2)), Palette.red, height = 80.dp, startLabel = "00:00", endLabel = "now", unit = "bpm avg", points = (0..23).map { "%02d:00".format(it) })
            }
            if (rhr.all { it == null }) Muted("Resting heart rate: none received since 24/11 (it came from Google Fit, which stopped sending it). Fitbit doesn't share resting HR with Health Connect.")
            if (rhr.any { it != null }) {
                Muted("Resting heart rate (from Google Fit via Health Connect; gaps = no value sent)")
                LineTrend(rhr, Palette.red, unit = "bpm resting", points = s.days.map(::dayPoint))
            }
            if (hrv.any { it != null }) { Muted("Heart rate variability (RMSSD)"); LineTrend(hrv, Palette.purple, unit = "ms", points = s.days.map(::dayPoint)) }
            if (spo2.any { it != null }) { Muted("Blood oxygen"); LineTrend(spo2, Palette.blue, height = 60.dp, unit = "%", points = s.days.map(::dayPoint)) }
            if (rhr.all { it == null } && hrv.all { it == null } && lows.all { it == null }) Muted("No heart data in this range.")
            if (spo2.all { it == null }) Muted("Blood oxygen (SpO₂): no app sends it to Health Connect on this phone.")
        }

        // Body: weight / HRV / resting HR trends from Fitbit, plus measurements told to Claude.
        val weights = s.days.map { s.daily[it]?.weightKg?.toFloat() }
        val hrv = s.days.map { s.daily[it]?.hrvMs?.toFloat() }
        val rhr = s.days.map { s.daily[it]?.restingHr?.toFloat() }
        val body by vm.body.collectAsStateWithLifecycle(emptyList())
        if (weights.any { it != null } || hrv.any { it != null } || body.isNotEmpty()) SectionCard("Body", accent = app.lyfra.ui.theme.Grad.heart) {
            fun delta(l: List<Float?>) = l.filterNotNull().let { if (it.size >= 2) it.last() - it.first() else null }
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                (weights.filterNotNull().lastOrNull() ?: body.lastOrNull { it.weightKg != null }?.weightKg?.toFloat())?.let { w ->
                    Stat("%.1f kg".format(w), delta(weights)?.let { "weight (%+.1f)".format(it) } ?: "weight")
                }
                hrv.filterNotNull().takeIf { it.isNotEmpty() }?.let { Stat("${it.takeLast(7).average().roundToInt()} ms", "HRV, 7-day") }
                rhr.filterNotNull().takeIf { it.isNotEmpty() }?.let { Stat("${it.takeLast(7).average().roundToInt()}", "resting HR") }
            }
            if (weights.count { it != null } >= 2) { Muted("Weight"); LineTrend(weights, Palette.brown, height = 60.dp, unit = "kg", points = s.days.map(::dayPoint)) }
            if (hrv.count { it != null } >= 3) { Muted("HRV (higher is usually better recovered)"); LineTrend(hrv, Palette.teal, height = 60.dp, unit = "ms", points = s.days.map(::dayPoint)) }
            body.lastOrNull()?.let { b ->
                val parts = listOfNotNull(b.bodyFatPct?.let { "body fat %.1f%%".format(it) }, b.waistCm?.let { "waist %.0f cm".format(it) },
                    b.chestCm?.let { "chest %.0f cm".format(it) }, b.armCm?.let { "arm %.0f cm".format(it) }, b.hipCm?.let { "hip %.0f cm".format(it) }, b.thighCm?.let { "thigh %.0f cm".format(it) })
                if (parts.isNotEmpty()) Muted("Measured ${LyfraTime.displayDate(b.ts).take(5)}: " + parts.joinToString(" · "))
            }
        }

        // Body composition from the smart scale (every reading logged with log_body).
        val readings = body.filter { !it.deleted }
        data class BM(val label: String, val unit: String, val get: (app.lyfra.core.data.entity.BodyLogEntity) -> Double?, val range: String? = null, val color: androidx.compose.ui.graphics.Color = Palette.teal)
        val metrics = listOf(
            BM("Weight", "kg", { it.weightKg }, color = Palette.brown),
            BM("BMI", "", { it.bmi }, "18.5–24.9 normal (WHO)", Palette.slate),
            BM("Body fat", "%", { it.bodyFatPct }, "healthy range depends on age and sex", Palette.orange),
            BM("Visceral fat", "level", { it.visceralFat }, "1–9 normal, 10–14 high, 15+ very high (scale levels)", Palette.red),
            BM("Muscle mass", "kg", { it.muscleKg }, color = Palette.purple),
            BM("Body water", "%", { it.waterPct }, "healthy range depends on age and sex", Palette.blue),
            BM("Bone mass", "kg", { it.boneKg }, color = Palette.slate),
            BM("Protein", "%", { it.proteinPct }, "16–20% normal (scale standard)", Palette.green),
            BM("Basal metabolism", "kcal", { it.bmrKcal }, color = Palette.yellow),
            BM("Body age", "years", { it.bodyAge }, color = Palette.pink),
            BM("Body score", "/ 100", { it.bodyScore }, color = Palette.cyan),
            BM("Ideal weight", "kg", { it.idealWeightKg }, color = Palette.brown),
        ).filter { m -> readings.any { m.get(it) != null } }
        if (metrics.size > 1) SectionCard("Body composition", accent = app.lyfra.ui.theme.Grad.activity) {
            val last = readings.last()
            Muted("Latest reading ${dayPoint(last.localDate)} · ${readings.size} reading${if (readings.size == 1) "" else "s"}. Tap a line for exact values.")
            metrics.forEach { m ->
                val vals = readings.mapNotNull { r -> m.get(r)?.let { r to it } }
                val now = vals.last().second
                val change = if (vals.size >= 2) now - vals.first().second else null
                Row(verticalAlignment = androidx.compose.ui.Alignment.Bottom) {
                    Text(m.label, Modifier.weight(1f), style = androidx.compose.material3.MaterialTheme.typography.bodyMedium)
                    Text(chartValue(now.toFloat()) + (if (m.unit.isNotEmpty()) " ${m.unit}" else ""), fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                    change?.let { Text("  " + (if (it >= 0) "+" else "") + "%.1f".format(it), style = androidx.compose.material3.MaterialTheme.typography.labelMedium, color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                m.range?.let { Muted(it) }
                if (vals.size >= 2) LineTrend(vals.map { it.second.toFloat() }, m.color, height = 48.dp, unit = m.unit, points = vals.map { dayPoint(it.first.localDate) })
            }
        }

        // Recovery trend.
        val rec by vm.recovery30.collectAsStateWithLifecycle(emptyList())
        if (rec.count { it.score != null } >= 3) SectionCard("Recovery, 30 days", accent = app.lyfra.ui.theme.Grad.sleep) {
            val sc = rec.mapNotNull { it.score }
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Stat("${sc.average().roundToInt()}", "average")
                Stat("${sc.count { it < 50 }}", "low days")
                rec.lastOrNull()?.debt7dMin?.takeIf { it > 0 }?.let { Stat(LyfraTime.hm(it * 60L), "sleep debt, 7 days") }
            }
            LineTrend(rec.map { it.score?.toFloat() }, Palette.purple, height = 70.dp, unit = "/ 100", points = rec.map { dayPoint(it.localDate) })
            Muted("Mean of HRV, resting HR and sleep, each vs your 30-day normal (50 = normal).")
        }

        // Training: weekly active minutes, load vs your 4-week average, muscle groups from the gym log.
        val d56 by vm.daily56.collectAsStateWithLifecycle(emptyList())
        val logged0 by vm.workouts.collectAsStateWithLifecycle(emptyList())
        if (d56.any { (it.activeMin ?: 0) > 0 } || logged0.isNotEmpty()) SectionCard("Training", accent = app.lyfra.ui.theme.Grad.activity) {
            val today = LocalDate.now(LyfraTime.ZONE)
            val byDate = d56.associate { it.localDate to (it.activeMin ?: 0) }
            val weeks = (7 downTo 0).map { w -> (0..6).sumOf { i -> byDate[today.minusDays((w * 7 + i).toLong()).toString()] ?: 0 } }
            val acute = weeks.last(); val chronic = weeks.dropLast(1).takeLast(4).average()
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Stat("${acute} min", "active, last 7 days")
                if (chronic > 0) {
                    val ratio = acute / chronic
                    Stat("%.1f×".format(ratio), when { ratio > 1.5 -> "load: ramping fast"; ratio < 0.8 -> "load: easing off"; else -> "load: steady" },
                        color = if (ratio > 1.5) app.lyfra.ui.theme.StatusColors.warn else androidx.compose.ui.graphics.Color.Unspecified)
                }
            }
            Bars(weeks.map { it.toFloat() }, (7 downTo 0).map { if (it == 0) "now" else "-${it}w" }, Palette.teal, height = 70.dp, unit = "training min",
                points = (7 downTo 0).map { if (it == 0) "Last 7 days" else "$it week${if (it > 1) "s" else ""} before" })
            // Sets per muscle group, last 14 days.
            val since = today.minusDays(13).toString()
            val sets = HashMap<String, Int>(); val last = HashMap<String, String>()
            logged0.forEach { w ->
                runCatching { org.json.JSONArray(w.exercisesJson) }.getOrNull()?.let { a ->
                    (0 until a.length()).map { a.getJSONObject(it) }.forEach { e ->
                        val m = e.optString("muscle").lowercase().ifEmpty { return@forEach }
                        if (w.localDate >= since) sets[m] = (sets[m] ?: 0) + e.optInt("sets", 1)
                        if ((last[m] ?: "") < w.localDate) last[m] = w.localDate
                    }
                }
            }
            if (last.isNotEmpty()) {
                Muted("Muscle groups, last 14 days (sets)")
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("chest", "back", "legs", "shoulders", "arms", "core").plus(last.keys).distinct().forEach { m ->
                        val n = sets[m] ?: 0
                        val ago = last[m]?.let { java.time.temporal.ChronoUnit.DAYS.between(LocalDate.parse(it), today) }
                        Text("$m ${if (n > 0) "$n" else ago?.let { "${it}d ago" } ?: "–"}", style = androidx.compose.material3.MaterialTheme.typography.labelMedium,
                            modifier = androidx.compose.ui.Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
                                .background(if (n > 0) Palette.teal.copy(alpha = 0.18f) else app.lyfra.ui.theme.StatusColors.warn.copy(alpha = 0.12f))
                                .padding(horizontal = 8.dp, vertical = 3.dp))
                    }
                }
            }
        }

        // Workouts you described to Claude: exercises, sets × reps @ kg, how it felt.
        val logged by vm.workouts.collectAsStateWithLifecycle(emptyList())
        if (logged.isNotEmpty()) SectionCard("Gym log", accent = app.lyfra.ui.theme.Grad.activity) {
            val felt = listOf("", "😫", "😕", "😐", "🙂", "💪")
            val today = LocalDate.now(LyfraTime.ZONE)
            val green = app.lyfra.ui.components.Palette.series[0]
            var expanded by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(setOf<String>()) }
            logged.takeLast(6).reversed().forEachIndexed { idx, w ->
                val key = w.ts.toString()
                val open = idx < 2 || key in expanded
                val ex = runCatching { org.json.JSONArray(w.exercisesJson) }.getOrNull()?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } } ?: emptyList()
                app.lyfra.ui.components.ListItemRow(
                    if (ex.any { it.optString("muscle") == "cardio" } && ex.size == 1) "🚶" else "🏋️", green, w.title,
                    app.lyfra.ui.components.friendlyDate(LyfraTime.localDate(w.ts), today) + " · ${ex.size} exercise${if (ex.size == 1) "" else "s"}",
                    w.felt?.let { felt.getOrNull(it) }?.takeIf { it.isNotEmpty() }, trailingSub = if (idx >= 2) (if (open) "hide" else "show") else null,
                    onClick = if (idx >= 2) ({ expanded = if (key in expanded) expanded - key else expanded + key }) else null,
                )
                if (open && ex.isNotEmpty()) app.lyfra.ui.components.Panel(green) {
                    ex.forEach { e ->
                        fun list(k: String) = e.opt(k)?.let { v -> if (v is org.json.JSONArray) (0 until v.length()).map { v.get(it).toString().removeSuffix(".0") } else listOf(v.toString().removeSuffix(".0")) } ?: emptyList()
                        val sets = e.optInt("sets", 0)
                        val reps = list("reps"); val kg = list("weight_kg")
                        val detail = buildString {
                            if (sets > 0 && reps.size <= 1) append("$sets × ${reps.firstOrNull() ?: "?"}") else if (reps.isNotEmpty()) append(reps.joinToString("/"))
                            if (kg.isNotEmpty() && kg.any { it != "0" }) append(" @ ${kg.distinct().joinToString("/")} kg")
                            else list("plate").takeIf { it.isNotEmpty() }?.let { append(" @ plate ${it.distinct().joinToString("/")}") }
                            if (e.has("distance_km")) append(" ${e.optDouble("distance_km")} km")
                            if (e.has("duration_min")) append(" ${e.optInt("duration_min")} min")
                        }.trim()
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(e.optString("name"), style = androidx.compose.material3.MaterialTheme.typography.bodyMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium)
                                e.optString("muscle").takeIf { it.isNotEmpty() }?.let {
                                    Text(it, style = androidx.compose.material3.MaterialTheme.typography.labelSmall, color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            if (detail.isNotEmpty()) Text(detail, style = androidx.compose.material3.MaterialTheme.typography.bodyMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                        }
                    }
                    w.feltText?.let {
                        Text("💬 $it", style = androidx.compose.material3.MaterialTheme.typography.bodySmall, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                            color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
            Muted("Tell your AI what you did at the gym and it shows up here.")
        }

        SectionCard("Workouts", accent = app.lyfra.ui.theme.Grad.activity) {
            if (s.exercise.isEmpty()) Muted("No workouts logged in this range.")
            val today = LocalDate.now(LyfraTime.ZONE)
            fun name(e: ExerciseSessionEntity) = e.title?.takeIf { it.isNotBlank() } ?: e.type
            fun icon(n: String) = n.lowercase().let { k ->
                when { "strength" in k || "weight" in k -> "🏋️"; "run" in k -> "🏃"; "cycl" in k || "bike" in k -> "🚴"; "swim" in k -> "🏊"
                    "yoga" in k -> "🧘"; "walk" in k || "treadmill" in k -> "🚶"; else -> "⚡" }
            }
            s.exercise.groupBy { it.localDate }.entries.sortedByDescending { it.key }.take(10).forEach { (date, day) ->
                val mins = day.sumOf { (it.end - it.start) / 60_000 }
                val main = day.maxBy { it.end - it.start }
                app.lyfra.ui.components.ListItemRow(
                    icon(name(main)), app.lyfra.ui.components.Palette.series[0], app.lyfra.ui.components.friendlyDate(date, today),
                    day.sortedBy { it.start }.joinToString(" · ") { "${name(it)} ${(it.end - it.start) / 60_000}m" },
                    "$mins min",
                )
            }
        }
    }
}

/** Bedtime as hours after 18:00, so 23:30 → 5.5 and 01:00 → 7.0 plot on one continuous axis. */
private fun bedtimeHours(ts: Long): Float {
    val h = LyfraTime.hourOfDay(ts) + ((ts - LyfraTime.hourStart(ts)) / 60_000f) / 60f
    return ((h - 18 + 24) % 24)
}
