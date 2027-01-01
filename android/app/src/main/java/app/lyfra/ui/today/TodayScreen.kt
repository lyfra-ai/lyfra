package app.lyfra.ui.today

import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import app.lyfra.ui.theme.Grad
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import app.lyfra.ui.components.toTile
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lyfra.core.model.LyfraTime
import app.lyfra.ui.components.Bars
import app.lyfra.ui.components.DayTimeline
import app.lyfra.ui.components.Donut
import app.lyfra.ui.components.HBar
import app.lyfra.ui.components.HeatStrip
import app.lyfra.ui.components.KeyValue
import app.lyfra.ui.components.Legend
import app.lyfra.ui.components.LineTrend
import app.lyfra.ui.components.Muted
import app.lyfra.ui.components.Palette
import app.lyfra.ui.components.Ring
import app.lyfra.ui.components.SectionCard
import app.lyfra.ui.components.StackedBars
import app.lyfra.ui.components.Stat
import app.lyfra.ui.theme.StatusColors
import app.lyfra.util.Money
import app.lyfra.util.rememberHealthConnectRequest
import java.time.LocalDate
import app.lyfra.ui.components.chartValue
import app.lyfra.ui.components.hmMin
import app.lyfra.ui.components.dayPoint
import kotlin.math.roundToInt

private const val STEP_GOAL = 8000f
private const val SLEEP_GOAL_MIN = 480f
private const val SCREEN_BUDGET_SEC = 4 * 3600f
private const val WATER_GOAL_ML = 2500.0

/** "Everything about me": one scrolling page of visual cards, useful without Claude/MCP. */
@Composable
fun TodayScreen(
    padding: PaddingValues,
    openMoney: () -> Unit,
    openHealth: () -> Unit,
    openInsights: () -> Unit = {},
    openTrends: () -> Unit = {},
    vm: DashboardViewModel,
    /** Show another day (YYYY-MM-DD); today when it's today's date. */
    onDay: (String) -> Unit = {},
    openHelp: () -> Unit = {},
) {
    LifecycleResumeEffect(Unit) { vm.refreshHealthGrant(); onPauseOrDispose { } }
    val daily by vm.daily.collectAsStateWithLifecycle()
    val sleep by vm.sleep.collectAsStateWithLifecycle()
    val heart by vm.heartToday.collectAsStateWithLifecycle()
    val exercise by vm.exercise.collectAsStateWithLifecycle()
    val money by vm.money.collectAsStateWithLifecycle()
    val cal by vm.calendar.collectAsStateWithLifecycle()
    val phone by vm.phone.collectAsStateWithLifecycle()
    val notifs by vm.notifs.collectAsStateWithLifecycle()
    val calls by vm.calls.collectAsStateWithLifecycle()
    val places by vm.places.collectAsStateWithLifecycle()
    val states by vm.states.collectAsStateWithLifecycle()
    val healthGranted by vm.healthGranted.collectAsStateWithLifecycle()
    val findings by vm.findings.collectAsStateWithLifecycle()
    val intake by vm.intakeToday.collectAsStateWithLifecycle()
    val intakeWeek by vm.intakeWeek.collectAsStateWithLifecycle()
    val locDays by vm.locationDays.collectAsStateWithLifecycle()
    val trips by vm.trips.collectAsStateWithLifecycle()
    val sigDays by vm.signalDays.collectAsStateWithLifecycle()
    val weather by vm.weather.collectAsStateWithLifecycle()
    val moodWeek by vm.moodWeek.collectAsStateWithLifecycle()
    val goals by vm.goals.collectAsStateWithLifecycle()
    val recovery by vm.recovery.collectAsStateWithLifecycle()
    val notes by vm.notes.collectAsStateWithLifecycle()
    val connectHealth = rememberHealthConnectRequest { vm.refreshHealthGrant() }
    val update by vm.update.collectAsStateWithLifecycle()
    val ctxForUpdate = androidx.compose.ui.platform.LocalContext.current
    LifecycleResumeEffect(Unit) { vm.refreshUpdate(); onPauseOrDispose { } }

    val now = vm.now
    val todayDate = LyfraTime.localDate(now)
    val lastSleep = app.lyfra.util.SleepNight.of(sleep, todayDate)
    val todayHealth = daily.lastOrNull { it.localDate == todayDate }
    val hasHealth = daily.isNotEmpty() || sleep.isNotEmpty()

    Column(
        Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        update?.let { u -> UpdateBanner(u) { vm.updateNow(ctxForUpdate) } }
        val past = !vm.isToday
        if (!past) app.lyfra.ui.help.WhatsNewCard(openHelp)
        // ---------- Day bar: step back through earlier days; every card below shows the chosen day ----------
        DayBar(vm.date, onDay)
        // ---------- Hero ----------
        val hour = LyfraTime.hourOfDay(now)
        val greet = when (hour) { in 5..11 -> "Good morning"; in 12..16 -> "Good afternoon"; in 17..21 -> "Good evening"; else -> "Hi" }
        val ringTrack = Color.White.copy(alpha = 0.18f)
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp))
                .background(Brush.linearGradient(Grad.hero))
                .background(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.18f), Color.Transparent), radius = 700f))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (past) dayTitle(vm.date) else "$greet, ${vm.ownerFirstName ?: "there"}", style = MaterialTheme.typography.headlineMedium, color = Color.White)
                    Text(
                        LocalDate.parse(todayDate).let { "${it.dayOfWeek.name.lowercase().replaceFirstChar(Char::uppercase)}, ${LyfraTime.displayDate(now)}" } +
                            (weather.lastOrNull { it.localDate == todayDate }?.let { w -> "  ·  ${app.lyfra.util.Weather.icon(w.code)} ${w.tMax?.roundToInt() ?: "–"}°/${w.tMin?.roundToInt() ?: "–"}°" + (w.precipMm?.takeIf { it >= 1 }?.let { " · ${it.roundToInt()} mm" } ?: "") } ?: ""),
                        color = Color.White.copy(alpha = 0.8f),
                    )
                }
                if (!past) androidx.compose.material3.FilledTonalButton(
                    onClick = vm::syncNow,
                    colors = androidx.compose.material3.ButtonDefaults.filledTonalButtonColors(containerColor = Color.White.copy(alpha = 0.2f), contentColor = Color.White),
                ) { Text("Sync") }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Ring(
                    (lastSleep?.durationMin ?: 0) / SLEEP_GOAL_MIN,
                    lastSleep?.let { LyfraTime.hm(it.durationMin * 60L) } ?: "—", "Sleep", Palette.purple, size = 74.dp,
                    colors = listOf(Color(0xFFC4B5FD), Color(0xFF818CF8)), onColor = Color.White, track = ringTrack,
                )
                Ring(
                    (todayHealth?.steps ?: 0) / STEP_GOAL,
                    todayHealth?.steps?.let { if (it >= 1000) "%.1fk".format(it / 1000f) else "$it" } ?: "—", "Steps", Palette.teal, size = 74.dp,
                    colors = listOf(Color(0xFF5EEAD4), Color(0xFF4ADE80)), onColor = Color.White, track = ringTrack,
                )
                Ring(phone.todaySec / SCREEN_BUDGET_SEC, LyfraTime.hm(phone.todaySec), "Screen", Palette.orange, size = 74.dp,
                    colors = listOf(Color(0xFFFDBA74), Color(0xFFFDE047)), onColor = Color.White, track = ringTrack)
                Ring(
                    if (money.mtd > 0) money.today.toFloat() / (money.mtd / LocalDate.parse(todayDate).dayOfMonth).coerceAtLeast(1) / 2f else 0f,
                    Money.short(money.today), "Spent", Palette.pink, size = 74.dp,
                    colors = listOf(Color(0xFFFDA4AF), Color(0xFFFBBF24)), onColor = Color.White, track = ringTrack,
                )
            }
        }

        // Each card is kept by name so the page can draw them in the person's own order and leave out the hidden ones.
        val cards = LinkedHashMap<String, @Composable () -> Unit>()

        // ---------- Recovery (HRV, resting HR, sleep vs your own normal) ----------
        cards["recovery"] = {
        recovery.lastOrNull { it.localDate == todayDate }?.let { r ->
            SectionCard("Recovery", accent = Grad.sleep, onClick = openHealth) {
                val sc = r.score
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Ring((sc ?: 0) / 100f, sc?.toString() ?: "—", when { sc == null -> "need data"; sc >= 75 -> "ready"; sc >= 50 -> "moderate"; else -> "go easy" },
                        Palette.purple, size = 92.dp,
                        colors = when { sc == null -> Grad.sleep; sc >= 75 -> Grad.activity; sc >= 50 -> listOf(Color(0xFFFDE047), Color(0xFFF59E0B)); else -> listOf(Color(0xFFFDA4AF), Color(0xFFE11D48)) })
                    Spacer(Modifier.width(16.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val hrv = r.hrvMs; val hrvB = r.hrvBase; val rhr = r.restingHr; val rhrB = r.rhrBase; val slept = r.sleepMin
                        val chips = listOfNotNull(
                            hrv?.let { "HRV ${it.roundToInt()} ms" + (hrvB?.let { b -> " · ${app.lyfra.util.VsUsual.percent(it, b)}" } ?: "") to hrvB?.let { b -> it >= b * 0.95 } },
                            rhr?.let { "Resting HR ${it.roundToInt()}" + (rhrB?.let { b -> " · ${app.lyfra.util.VsUsual.amount(it, b, "bpm")}" } ?: "") to rhrB?.let { b -> it <= b + 1 } },
                            slept?.let { "Slept ${LyfraTime.hm(it * 60L)} of ${LyfraTime.hm(r.needMin * 60L)}" to (it >= r.needMin - 30) },
                        )
                        chips.forEach { (text, good) ->
                            Text(text, style = MaterialTheme.typography.labelMedium,
                                color = when (good) { true -> StatusColors.good; false -> StatusColors.warn; null -> MaterialTheme.colorScheme.onSurface })
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    if (r.debt7dMin > 0) Stat(LyfraTime.hm(r.debt7dMin * 60L), "sleep debt, 7 days", color = if (r.debt7dMin > 240) StatusColors.warn else Color.Unspecified)
                    r.bedtimeTarget?.let { Stat(it, "asleep by, tonight") }
                }
                if (recovery.count { it.score != null } >= 3) Bars(recovery.map { (it.score ?: 0).toFloat() },
                    recovery.map { LocalDate.parse(it.localDate).dayOfWeek.name.take(2) }, Palette.purple, height = 56.dp,
                    unit = "/ 100 recovery", points = recovery.map { dayPoint(it.localDate) })
            }
        }
        }

        // ---------- Goals & budgets ----------
        cards["goals"] = {
        if (goals.any { it.metric in setOf("sleep", "steps", "screen", "water", "spend") }) SectionCard("Goals", accent = Grad.activity) {
            val water = intake.sumOf { it.waterMl ?: 0.0 }
            data class G(val label: String, val now: Double, val target: Double, val text: String, val atMost: Boolean, val colors: List<Color>)
            val items = goals.mapNotNull { g ->
                when (g.metric) {
                    "sleep" -> G("sleep", (lastSleep?.durationMin ?: 0).toDouble(), g.target, LyfraTime.hm((lastSleep?.durationMin ?: 0) * 60L), false, Grad.sleep)
                    "steps" -> G("steps", (todayHealth?.steps ?: 0).toDouble(), g.target, "%,d".format(todayHealth?.steps ?: 0), false, Grad.activity)
                    "screen" -> G("screen", phone.todaySec / 60.0, g.target, LyfraTime.hm(phone.todaySec), true, Grad.phone)
                    "water" -> G("water", water, g.target, "%.1f L".format(water / 1000), false, Grad.water)
                    "spend" -> {
                        val spent = (if (g.category == null) money.mtd else money.categories.firstOrNull { it.category == g.category }?.totalPaise ?: 0L) / 100.0
                        G((g.category ?: "spend") + " /mo", spent, g.target, Money.short((spent * 100).toLong()), true, Grad.money)
                    }
                    else -> null
                }
            }
            items.chunked(4).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    row.forEach { it ->
                        val over = it.atMost && it.now > it.target
                        Ring((it.now / it.target).toFloat(), it.text, it.label, Palette.teal, size = 70.dp,
                            colors = if (over) listOf(Color(0xFFF87171), Color(0xFFDC2626)) else it.colors)
                    }
                }
            }
            Muted("Set or change goals in Settings, or just tell your AI.")
        }
        }

        // ---------- Journal (notes you told Claude) ----------
        cards["journal"] = {
        if (notes.isNotEmpty()) SectionCard("Journal", accent = Grad.insight) {
            notes.takeLast(3).reversed().forEach { n ->
                Row {
                    Text(if (n.localDate == todayDate) LyfraTime.clock(n.ts) else LocalDate.parse(n.localDate).dayOfWeek.name.take(3).lowercase().replaceFirstChar(Char::uppercase),
                        Modifier.width(52.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(n.text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        }

        // ---------- Sunday: the week's report card ----------
        cards["weekly"] = {
        val weekly by vm.weekly.collectAsStateWithLifecycle()
        weekly?.let { app.lyfra.ui.insights.WeeklyCard(it) }
        }

        // ---------- Training today ----------
        cards["training"] = {
        PerDay(vm) { v, nav ->
            val now = v.now; val past = !v.isToday
            val gym by v.gym.collectAsStateWithLifecycle()
            val session by v.gymSession.collectAsStateWithLifecycle()
            val gymAuto by v.gymAuto.collectAsStateWithLifecycle()
            val sess = session
            val bests by v.gymBestsToday.collectAsStateWithLifecycle()
            if (bests.isNotEmpty()) Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color(0xFFFFF7E6)).padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text("🏆 New personal best" + (if (bests.size > 1) "s" else "") + (if (past) " that day" else " today"), style = MaterialTheme.typography.titleSmall, color = Color(0xFF8A5300))
                bests.forEach { Text("${it.exercise}: ${it.what}", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF444444)) }
            }
            val dayWorkouts by v.workoutsOnDay.collectAsStateWithLifecycle()
            if (past) { if (dayWorkouts.isNotEmpty() || v !== vm) SectionCard("Training", accent = Grad.activity, trailing = nav) {
                if (dayWorkouts.isEmpty()) Muted("No workout logged that day.")
                dayWorkouts.forEach { w ->
                    Text("🏋️ ${w.title}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    runCatching { org.json.JSONArray(w.exercisesJson) }.getOrNull()?.let { a ->
                        (0 until a.length()).mapNotNull { a.optJSONObject(it) }.forEach { e ->
                            val sets = app.lyfra.util.GymBests.sets(e)
                            Muted("${e.optString("name")}" + if (sets.isEmpty()) "" else ": " + sets.joinToString(", ") { st -> if (st.kg > 0) "${st.kg.let { k -> if (k % 1.0 == 0.0) k.toInt().toString() else k.toString() }}×${st.reps}" else "${st.reps}" })
                        }
                    }
                    w.feltText?.let { Muted("Felt: $it") }
                }
            } }
            else if (sess != null) TodaySessionCard(sess, nav, onTick = { i, done, w, r -> v.tickExercise(i, done, w, r) }, onFinish = { v.finishGym(it) })
            else if (gymAuto) gym?.takeIf { it.muscles.isNotEmpty() || it.doneToday }?.let { g ->
                SectionCard("Training today", accent = Grad.activity, trailing = nav) {
                    Text("🏋️ " + g.headline, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    if (!g.doneToday && g.muscles.isNotEmpty()) Muted(g.muscles.joinToString(", ").replaceFirstChar(Char::uppercase))
                    g.reasons.forEach { Muted(it) }
                    Muted("Automatic pick. Ask your AI to set today's session instead, or turn this off below.")
                    TextButton(onClick = { v.setGymAuto(false) }) { Text("Turn off automatic pick") }
                }
            }
            else if (gym != null) SectionCard("Training today", accent = Grad.activity, trailing = nav) {
                Muted(if (gym?.doneToday == true) "🏋️ " + gym!!.headline else "No session set for today. Ask your AI what to train; it plans from your week and the exercises show up here to tick off.")
            }
            else if (v !== vm) SectionCard("Training today", accent = Grad.activity, trailing = nav) { Muted("No session set for today.") }
        }
        }

        // ---------- Mood (any time of day; every change is kept) ----------
        cards["mood"] = {
        PerDay(vm) { v, nav ->
            val now = v.now; val past = !v.isToday
            val moodLog by v.moodToday.collectAsStateWithLifecycle()
            val moodToday = moodLog.lastOrNull()
            if (past) { if (moodLog.isNotEmpty() || v !== vm) SectionCard("Mood", accent = Grad.food, trailing = nav) {
                if (moodLog.isEmpty()) Muted("No mood logged that day.")
                Text(moodLog.joinToString("  →  ") { "${LyfraTime.clock(it.ts)} ${app.lyfra.util.MoodScale.faces[it.mood - 1]}" }, style = MaterialTheme.typography.titleMedium)
            } }
            else SectionCard(if (moodToday == null) "How are you feeling?" else "Mood", accent = Grad.food, trailing = nav) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    app.lyfra.util.MoodScale.faces.forEachIndexed { i, face ->
                        val mv = i + 1
                        val sel = moodToday?.mood == mv
                        Text(face, style = MaterialTheme.typography.headlineMedium,
                            modifier = Modifier.clip(RoundedCornerShape(14.dp))
                                .background(if (sel) Palette.lime.copy(alpha = 0.25f) else Color.Transparent)
                                .clickable { v.setMood(mv) }.padding(horizontal = 10.dp, vertical = 4.dp))
                    }
                }
                // Today's timeline: how mood moved through the day.
                if (moodLog.isNotEmpty()) Muted("Today: " + moodLog.joinToString("  →  ") { "${LyfraTime.clock(it.ts)} ${app.lyfra.util.MoodScale.faces[it.mood - 1]}" })
                else Muted("Tap how you feel now. Change it any time; each change is kept.")
                if (moodWeek.size >= 2) Muted("Last 7 days: " + moodWeek.joinToString(" ") { app.lyfra.util.MoodScale.faces[it.mood - 1] })
            }
        }
        }

        // ---------- Food & water (logged from Claude chats) ----------
        cards["food"] = {
        val foodDay by vm.foodDay.collectAsStateWithLifecycle()
        val intake by vm.foodIntake.collectAsStateWithLifecycle()
        val intakeWeek by vm.foodWeek.collectAsStateWithLifecycle()
        val dayHealth by vm.foodHealth.collectAsStateWithLifecycle()
        var pickDate by remember { mutableStateOf(false) }
        var drag by remember { mutableStateOf(0f) }
        // Against the real today, not the page's day: on yesterday's page this card must say "Yesterday".
        val isToday = foodDay == LocalDate.now(LyfraTime.ZONE).toString()
        SectionCard("Food & water", accent = Grad.food, modifier = Modifier.pointerInput(Unit) {
            // Swipe right for the day before, left for the day after.
            detectHorizontalDragGestures(onDragStart = { drag = 0f }, onDragEnd = {
                if (drag > 120f) vm.shiftFoodDay(-1) else if (drag < -120f) vm.shiftFoodDay(1)
            }) { _, d -> drag += d }
        }) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.IconButton(onClick = { vm.shiftFoodDay(-1) }) { Text("‹", style = MaterialTheme.typography.headlineSmall) }
                Text(
                    dayTitle(foodDay),
                    Modifier.weight(1f).clickable { pickDate = true }, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                )
                androidx.compose.material3.IconButton(onClick = { vm.shiftFoodDay(1) }, enabled = !isToday) { Text("›", style = MaterialTheme.typography.headlineSmall) }
            }
            val sum by vm.foodDaySummary.collectAsStateWithLifecycle()
            sum?.let { x ->
                Muted(listOfNotNull(
                    x.steps?.let { "👟 %,d steps".format(it) }, x.sleepMin?.let { "🌙 ${LyfraTime.hm(it * 60L)} sleep" },
                    x.screenSec?.let { "📱 ${LyfraTime.hm(it)} screen" }, "💸 ${app.lyfra.util.Money.rupees(x.spentPaise)} spent",
                ).joinToString("  ·  "))
            }
            if (pickDate) FoodDatePicker(foodDay, onPick = { vm.setFoodDay(it); pickDate = false }, onDismiss = { pickDate = false })
            val kcal = intake.sumOf { it.kcal ?: 0.0 }
            val water = intake.sumOf { it.waterMl ?: 0.0 }
            val burned = dayHealth?.calories
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                val kcalTarget = goals.firstOrNull { it.metric == "kcal" }?.target
                val waterTarget = goals.firstOrNull { it.metric == "water" }?.target ?: WATER_GOAL_ML
                Ring(((kcal / (kcalTarget ?: burned?.takeIf { it > 1200 } ?: 2200.0)).toFloat()), "%,d".format(kcal.roundToInt()),
                    kcalTarget?.let { "of %,d kcal".format(it.roundToInt()) } ?: "kcal in", Palette.lime, size = 84.dp, colors = Grad.food)
                Ring((water / waterTarget).toFloat(), "%.1f L".format(water / 1000), "of %.1f L".format(waterTarget / 1000), Palette.blue, size = 84.dp, colors = Grad.water)
                Ring(((burned ?: 0.0) / 2500.0).toFloat(), "%,d".format((burned ?: 0.0).roundToInt()), "kcal out", Palette.orange, size = 84.dp, colors = Grad.phone)
            }
            // Nutrients vs standard daily values (FDA %DV); only what's been logged today.
            run {
                fun sum(f: (app.lyfra.core.data.entity.IntakeEntity) -> Double?) = intake.sumOf { f(it) ?: 0.0 }
                val micro = HashMap<String, Double>()
                intake.forEach { e -> e.microsJson?.let { runCatching { org.json.JSONObject(it) }.getOrNull() }?.let { o -> o.keys().forEach { k -> micro[k] = (micro[k] ?: 0.0) + o.optDouble(k, 0.0) } } }
                // label, amount, unit, daily value, colour, true = a limit (stay under)
                data class N(val label: String, val v: Double, val unit: String, val dv: Double, val color: Color, val limit: Boolean = false, val mine: Boolean = false)
                // Your own targets (set in Settings or by Claude) replace the standard daily values.
                val byMetric = goals.filter { it.category == null }.associateBy { it.metric }
                val limitsByDefault = setOf("kcal", "fat", "sugar", "sodium")
                fun N.withGoal(metric: String) = byMetric[metric]?.let { g ->
                    copy(dv = g.target, mine = true, limit = g.direction?.let { it == "at_most" } ?: (metric in limitsByDefault))
                } ?: this
                val rows0 = listOf(
                    N("Protein", sum { it.proteinG }, "g", 50.0, Color(0xFF8B5CF6)), N("Carbs", sum { it.carbsG }, "g", 275.0, Color(0xFFF59E0B)),
                    N("Fat", sum { it.fatG }, "g", 78.0, Color(0xFFF43F5E)), N("Fiber", sum { it.fiberG }, "g", 28.0, Color(0xFF10B981)),
                    N("Sugar", sum { it.sugarG }, "g", 50.0, Color(0xFFEC4899), true), N("Sodium", sum { it.sodiumMg }, "mg", 2300.0, Color(0xFF64748B), true),
                    N("Vit A", micro["vitamin_a_mcg"] ?: 0.0, "µg", 900.0, Color(0xFFF97316)), N("Vit C", micro["vitamin_c_mg"] ?: 0.0, "mg", 90.0, Color(0xFFFACC15)),
                    N("Vit D", micro["vitamin_d_mcg"] ?: 0.0, "µg", 20.0, Color(0xFFFBBF24)), N("B12", micro["vitamin_b12_mcg"] ?: 0.0, "µg", 2.4, Color(0xFFE11D48)),
                    N("Iron", micro["iron_mg"] ?: 0.0, "mg", 18.0, Color(0xFF9A3412)), N("Calcium", micro["calcium_mg"] ?: 0.0, "mg", 1300.0, Color(0xFF0EA5E9)),
                    N("Potassium", micro["potassium_mg"] ?: 0.0, "mg", 4700.0, Color(0xFF22C55E)), N("Magnesium", micro["magnesium_mg"] ?: 0.0, "mg", 420.0, Color(0xFF14B8A6)),
                    N("Zinc", micro["zinc_mg"] ?: 0.0, "mg", 11.0, Color(0xFF6366F1)),
                )
                val rows = rows0.map { n ->
                    when (n.label) { "Protein" -> n.withGoal("protein"); "Carbs" -> n.withGoal("carbs"); "Fat" -> n.withGoal("fat"); "Fiber" -> n.withGoal("fiber")
                        "Sugar" -> n.withGoal("sugar"); "Sodium" -> n.withGoal("sodium"); else -> n }
                }.filter { it.v > 0 || it.mine }
                if (rows.isNotEmpty()) {
                    rows.chunked(2).forEach { pair ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            pair.forEach { n ->
                                val frac = (n.v / n.dv).toFloat()
                                Column(Modifier.weight(1f)) {
                                    Row {
                                        Text(n.label, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                                        Text((if (n.v >= 10) "%.0f" else "%.1f").format(n.v) + " / " + (if (n.dv >= 10) "%.0f" else "%.1f").format(n.dv) + " ${n.unit}",
                                            style = MaterialTheme.typography.labelMedium, fontWeight = if (n.mine) FontWeight.SemiBold else FontWeight.Normal,
                                            color = if (n.limit && frac > 1f) StatusColors.warn else MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(n.color.copy(alpha = 0.15f))) {
                                        Box(Modifier.fillMaxWidth(frac.coerceIn(0.02f, 1f)).fillMaxHeight().clip(RoundedCornerShape(3.dp))
                                            .background(if (n.limit && frac > 1f) StatusColors.warn else n.color))
                                    }
                                }
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                    Text(if (rows.any { it.mine }) "Bold: your targets. Others: standard daily values. Photo estimates." else "Against standard daily values; ask your AI to set your own targets. Photo estimates.",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            // Every item of the day as chips, oldest first, so the list matches the totals above.
            if (intake.isNotEmpty()) androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                intake.sortedBy { it.ts }.forEach { e ->
                    val isWater = e.kind == "water"
                    Text(
                        (if (isWater) "💧 " else "🍽 ") + e.name.take(22) + (e.kcal?.let { "  ${it.roundToInt()}" } ?: e.waterMl?.let { "  ${it.roundToInt()} ml" } ?: ""),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.clip(RoundedCornerShape(12.dp))
                            .background((if (isWater) Palette.blue else Palette.lime).copy(alpha = 0.14f)).padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            } else Muted(if (isToday) "📸 Send your AI a photo of a meal or drink." else "Nothing was logged this day.")
            if (!isToday) Muted("Targets shown are your current ones. Swipe or use the arrows to change day.")
            androidx.compose.material3.TextButton(onClick = openTrends) { Text("📈 Trends over weeks and months") }
            // This week's tags; the ones worth watching in red.
            val tagCounts = intakeWeek.flatMap { it.tags?.split(",") ?: emptyList() }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }
            // Weekly limits (set with Claude) always show, even before anything with that tag is logged.
            val tagLimits = goals.filter { it.metric == "tag" && it.category != null }.associate { it.category!! to it.target.toInt() }
            if (tagCounts.isNotEmpty() || tagLimits.isNotEmpty()) androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val watch = setOf("coconut", "fried", "sugar", "sweet", "red_meat", "processed", "alcohol")
                (tagCounts.map { it.key to it.value } + tagLimits.keys.filter { k -> tagCounts.none { it.key == k } }.map { it to 0 })
                    .sortedByDescending { (t, n) -> if (t in tagLimits) 1000 + n else n }.take(10).forEach { (t, n) ->
                    val limit = tagLimits[t]
                    // Red once the limit is used up (or passed); a limit of 0 only turns red when broken.
                    val warn = if (limit != null) n > limit || (limit > 0 && n >= limit) else t in watch
                    val name = when (t) { "outside_food" -> "eating out"; "sweet" -> "sweet treats"; else -> t.replace('_', ' ') }
                    Text("$name " + (limit?.let { "$n/$it" } ?: "×$n"), style = MaterialTheme.typography.labelSmall,
                        color = if (warn) Color(0xFFB91C1C) else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(if (warn) Color(0xFFFEE2E2) else MaterialTheme.colorScheme.surfaceVariant)
                            .padding(horizontal = 8.dp, vertical = 3.dp))
                }
            }
        }
        }

        // ---------- About you ----------
        cards["about"] = {
        if (findings.isNotEmpty()) SectionCard("About you", accent = Grad.insight, onClick = openInsights) {
                app.lyfra.ui.components.TileGrid(findings.take(6).map { it.toTile() }, expandable = false)
                Muted("${findings.size} things learned · tap for all")
        }
        }

        // ---------- Health connect prompt ----------
        cards["connect"] = {
        if (!hasHealth && !past) SectionCard("Sleep, steps & heart", accent = Grad.heart) {
            if (!vm.healthAvailable) Muted("Health Connect isn't available on this phone.")
            else if (healthGranted == true) {
                Muted("Connected. Waiting for data. In your watch or fitness app (Fitbit, Samsung Health, Google Fit and others), turn on sync to Health Connect for steps, sleep, heart rate, SpO2, HRV, weight and exercise. Then tap Sync now.")
                val ctx = androidx.compose.ui.platform.LocalContext.current
                OutlinedButton(onClick = { app.lyfra.util.openHealthConnect(ctx) }) { Text("Open Health Connect") }
            } else {
                Muted("Connect Health Connect to see your sleep, steps, heart rate and more here.")
                Button(onClick = connectHealth) { Text("Connect Health Connect") }
            }
        }
        }

        // ---------- Sleep ----------
        cards["sleep"] = {
        PerDay(vm) { v, nav ->
            val sleep by v.sleep.collectAsStateWithLifecycle()
            val sigDays by v.signalDays.collectAsStateWithLifecycle()
            val now = v.now; val past = !v.isToday; val todayDate = LyfraTime.localDate(v.now)
            val lastSleep = app.lyfra.util.SleepNight.of(sleep, todayDate)
            if ((sleep.isNotEmpty()) || v !== vm) SectionCard("Sleep", accent = Grad.sleep, onClick = openHealth, trailing = nav) {
                    val nights = sleep.groupBy { it.localDate }.toSortedMap().entries.toList().takeLast(7)
                    val avg = nights.map { e -> e.value.sumOf { it.durationMin } }.average()
                    lastSleep?.let { s ->
                        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                            Stat(LyfraTime.hm(s.durationMin * 60L), "last night")
                            Stat("${LyfraTime.clock(s.start)}–${LyfraTime.clock(s.end)}", "bed → wake")
                            s.efficiency?.let { Stat("${(it * 100).roundToInt()}%", "efficiency") }
                        }
                        val diff = s.durationMin - avg
                        if (!avg.isNaN()) Muted("${LyfraTime.hm(kotlin.math.abs(diff).toLong() * 60)} ${if (diff >= 0) "above" else "below"} your 7-night average (${LyfraTime.hm(avg.toLong() * 60)})")
                        sigDays.lastOrNull { it.localDate == s.localDate }?.let { d ->
                            d.alarmAt?.let { a ->
                                val late = (s.end - a) / 60_000
                                Muted("⏰ Alarm ${LyfraTime.clock(a)} · woke ${LyfraTime.clock(s.end)}" +
                                    if (late > 5) " (${late} min after the alarm)" else if (late < -5) " (before the alarm)" else " (on time)")
                            }
                            d.bedtimeModeAt?.let { Muted("🌙 Bedtime mode on at ${LyfraTime.clock(it)}") }
                        }
                    }
                    StackedBars(
                        stacks = nights.map { e ->
                            val l = e.value
                            val staged = l.sumOf { it.deepMin + it.lightMin + it.remMin }
                            if (staged == 0) listOf(0f, l.sumOf { it.durationMin }.toFloat(), 0f, 0f)
                            else listOf(l.sumOf { it.deepMin }.toFloat(), l.sumOf { it.lightMin }.toFloat(), l.sumOf { it.remMin }.toFloat(), l.sumOf { it.awakeMin }.toFloat())
                        },
                        colors = listOf(Palette.deep, Palette.light, Palette.rem, Palette.awake),
                        labels = nights.map { LocalDate.parse(it.key).dayOfWeek.name.take(2) },
                        readout = { n -> nights[n].let { e -> "${dayPoint(e.key)}: ${hmMin(e.value.sumOf { it.durationMin }.toFloat())} asleep" +
                            e.value.sumOf { it.deepMin }.let { deep -> if (deep > 0) " (deep ${hmMin(deep.toFloat())}, REM ${hmMin(e.value.sumOf { it.remMin }.toFloat())})" else "" } } },
                        goal = SLEEP_GOAL_MIN,
                    )
                    Legend(listOf(Palette.deep to "Deep", Palette.light to "Light", Palette.rem to "REM", Palette.awake to "Awake"))
            }
        }
        }

        // ---------- Activity ----------
        cards["activity"] = {
        PerDay(vm) { v, nav ->
            val daily by v.daily.collectAsStateWithLifecycle()
            val exercise by v.exercise.collectAsStateWithLifecycle()
            val now = v.now; val past = !v.isToday; val todayDate = LyfraTime.localDate(v.now)
            val todayHealth = daily.lastOrNull { it.localDate == todayDate }
            if ((daily.isNotEmpty()) || v !== vm) SectionCard("Activity", accent = Grad.activity, onClick = openHealth, trailing = nav) {
                    Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        Stat("%,d".format(todayHealth?.steps ?: 0), if (past) "steps" else "steps today")
                        todayHealth?.calories?.let { Stat("%,d".format(it.roundToInt()), "kcal") }
                        Stat("${todayHealth?.activeMin ?: 0}m", "active")
                    }
                    val week = (6 downTo 0).map { LocalDate.parse(todayDate).minusDays(it.toLong()).toString() }
                    val byDate = daily.associateBy { it.localDate }
                    Bars(
                        values = week.map { (byDate[it]?.steps ?: 0).toFloat() },
                        labels = week.map { LocalDate.parse(it).dayOfWeek.name.take(2) },
                        color = Palette.teal, goal = STEP_GOAL, unit = "steps", points = week.map(::dayPoint),
                        topLabels = week.map { d -> byDate[d]?.steps?.let { if (it >= 1000) "%.1fk".format(it / 1000f) else "$it" } ?: "" },
                    )
                    exercise.take(3).forEach { e ->
                        KeyValue("${e.type}${e.title?.let { " · $it" } ?: ""}", "${LyfraTime.clockRelative(e.start, now)} · ${(e.end - e.start) / 60_000} min")
                    }
            }
        }
        }

        // ---------- Heart ----------
        cards["heart"] = {
        PerDay(vm) { v, nav ->
            val daily by v.daily.collectAsStateWithLifecycle()
            val heart by v.heartToday.collectAsStateWithLifecycle()
            val now = v.now; val past = !v.isToday; val todayDate = LyfraTime.localDate(v.now)
            if ((daily.any { it.restingHr != null || it.hrvMs != null } || heart.isNotEmpty()) || v !== vm) SectionCard("Heart", accent = Grad.heart, onClick = openHealth, trailing = nav) {
                    val latestRhr = daily.lastOrNull { it.restingHr != null }
                    Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        latestRhr?.restingHr?.let {
                            // Resting HR often stops arriving (Google Fit): say how old the value is.
                            val stale = latestRhr.localDate < LocalDate.parse(todayDate).minusDays(1).toString()
                            Stat("${it.roundToInt()}", if (stale) "resting bpm · ${LyfraTime.displayDate(LyfraTime.dayStartOf(latestRhr.localDate)).take(5)}" else "resting bpm",
                                color = if (stale) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified)
                        }
                        daily.lastOrNull { it.hrvMs != null }?.hrvMs?.let { Stat("${it.roundToInt()} ms", "HRV") }
                        daily.lastOrNull { it.spo2Avg != null }?.spo2Avg?.let { Stat("%.0f%%".format(it), "SpO₂") }
                    }
                    val rhr = daily.map { it.restingHr?.toFloat() }
                    if (rhr.count { it != null } >= 2) {
                        Muted("Resting heart rate, 30 days")
                        LineTrend(rhr, Palette.red, unit = "bpm resting", points = daily.map { dayPoint(it.localDate) }, startLabel = daily.firstOrNull()?.localDate?.let { LyfraTime.displayDate(LyfraTime.dayStartOf(it)).take(5) }, endLabel = "today")
                    }
                    if (heart.isNotEmpty()) {
                        Muted(if (past) "Heart rate by hour" else "Today's heart rate by hour")
                        val hrs = MutableList(24) { 0f }
                        heart.forEach { hrs[LyfraTime.hourOfDay(it.hourStart)] = it.avg.toFloat() }
                        HeatStrip(hrs, Palette.red)
                    }
            }
        }
        }

        // ---------- Money ----------
        cards["money"] = {
        PerDay(vm) { v, nav ->
            val money by v.money.collectAsStateWithLifecycle()
            val now = v.now; val past = !v.isToday; val todayDate = LyfraTime.localDate(v.now)
            SectionCard("Money", accent = Grad.money, onClick = openMoney, trailing = nav) {
                    Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        Stat(Money.rupees(money.today), if (past) "that day" else "today")
                        Stat(Money.rupees(money.yesterday), if (past) "day before" else "yesterday")
                        Stat(Money.rupees(money.mtd), if (past) "month to then" else "this month")
                    }
                    if (money.lastMonthSamePoint > 0) {
                        val pct = ((money.mtd - money.lastMonthSamePoint) * 100 / money.lastMonthSamePoint).toInt()
                        Text(
                            "${if (pct >= 0) "▲" else "▼"} ${kotlin.math.abs(pct)}% vs same point last month (${Money.rupees(money.lastMonthSamePoint)})",
                            color = if (pct > 30) StatusColors.warn else if (pct < 0) StatusColors.good else Color.Unspecified,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (money.categories.isNotEmpty()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val cats = money.categories.take(6)
                            Donut(cats.map { it.totalPaise.toFloat() }, Palette.series, Money.short(money.mtd), "month", size = 120.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                cats.forEachIndexed { i, c ->
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Legend(listOf(Palette.series[i % Palette.series.size] to c.category), Modifier.weight(1f))
                                        Text(Money.short(c.totalPaise), style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                            }
                        }
                        Muted("Last 14 days")
                        Bars(money.daily.map { it / 100f }, money.dailyLabels, Palette.pink, height = 80.dp, format = { "₹" + chartValue(it) + " spent" })
                    } else Muted(if (money.recent.isEmpty()) "No transactions yet. Grant SMS access so bank and UPI alerts can be read." else "Nothing spent yet this month.")
                    money.recent.take(if (past) 12 else 4).forEach { t ->
                        KeyValue(
                            "${t.merchantNorm ?: t.vpa ?: "Unknown"} · ${LyfraTime.clockRelative(t.ts, now)}",
                            (when (t.direction) { "CREDIT" -> "+"; "REFUND" -> "+"; "SELF" -> "↔ "; "XFER" -> "→ "; "INVEST" -> "📈 "; else -> "−" }) + Money.rupees(t.amountPaise),
                            when (t.direction) { "CREDIT", "REFUND" -> StatusColors.good; "SELF" -> Color.Gray; else -> Color.Unspecified },
                        )
                    }
            }
        }
        }

        // ---------- Places & drives ----------
        cards["places"] = {
        PerDay(vm) { v, nav ->
            val locDays by v.locationDays.collectAsStateWithLifecycle()
            val trips by v.trips.collectAsStateWithLifecycle()
            val now = v.now; val past = !v.isToday; val todayDate = LyfraTime.localDate(v.now)
            SectionCard("Places & drives", accent = Grad.day, trailing = nav) {
                val today = locDays.lastOrNull { it.localDate == todayDate }
                val ctx = androidx.compose.ui.platform.LocalContext.current
                val precise = androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.ACCESS_FINE_LOCATION) ==
                    android.content.pm.PackageManager.PERMISSION_GRANTED
                if (!precise) {
                    Text("Precise location is off, so home, office and gym can't be learned (approximate is only ~2 km).",
                        style = MaterialTheme.typography.bodySmall, color = StatusColors.warn)
                    OutlinedButton(onClick = {
                        ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${ctx.packageName}")))
                    }) { Text("Open settings → Permissions → Location") }
                } else if (today == null && trips.isEmpty()) {
                    Muted("Learning your places: give it a day or two of normal movement. Car Bluetooth logs drives.")
                }
                today?.let { d ->
                    Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        Stat(LyfraTime.hm(d.homeMin * 60L), "home")
                        Stat(LyfraTime.hm(d.officeMin * 60L), "office")
                        d.gymMin?.takeIf { it > 0 }?.let { Stat(LyfraTime.hm(it * 60L), "gym") }
                        Stat(LyfraTime.hm(d.elsewhereMin * 60L), "out")
                        Stat("%.1f".format(d.km), "km")
                    }
                    val total = (d.homeMin + d.officeMin + d.elsewhereMin).coerceAtLeast(1).toFloat()
                    HBar("Home", d.homeMin / total, "${(d.homeMin * 100 / total).roundToInt()}%", Palette.teal)
                    HBar("Office", d.officeMin / total, "${(d.officeMin * 100 / total).roundToInt()}%", Palette.blue)
                    HBar("Out", d.elsewhereMin / total, "${(d.elsewhereMin * 100 / total).roundToInt()}%", Palette.orange)
                }
                val week = locDays.filter { it.localDate < todayDate }
                if (week.isNotEmpty()) Muted("This week: ${week.count { it.officeDay }} office day${if (week.count { it.officeDay } == 1) "" else "s"}, ${"%.0f".format(week.sumOf { it.km })} km travelled.")
                trips.filter { it.end != null && it.end!! > it.start }.takeLast(4).reversed().forEach { t ->
                    KeyValue("🚗 ${LyfraTime.clockRelative(t.start, now)}–${LyfraTime.clock(t.end!!)}" + if (t.source == "android_auto") " · Android Auto" else " · car Bluetooth",
                        "${(t.end!! - t.start) / 60_000} min" + (t.km?.let { " · %.1f km".format(it) } ?: ""))
                }
                trips.firstOrNull { it.end == null }?.let { Text("🚗 Driving since ${LyfraTime.clock(it.start)}", color = Palette.blue, fontWeight = FontWeight.SemiBold) }
                findings.firstOrNull { it.ruleId == "pattern:work.commute" }?.let { f -> Muted("🚗 ${f.body}") }
            }
        }
        }

        // ---------- Day / calendar ----------
        cards["day"] = {
        PerDay(vm) { v, nav ->
            val cal by v.calendar.collectAsStateWithLifecycle()
            val now = v.now; val past = !v.isToday; val todayDate = LyfraTime.localDate(v.now)
            SectionCard("Your day", accent = Grad.day, trailing = nav) {
                val todays = cal.filter { it.start < v.todayStart + 24 * 3_600_000L && !it.allDay }
                val meetings = app.lyfra.insights.Meetings.of(todays)
                val hrs = app.lyfra.insights.Meetings.hours(todays, v.todayStart, v.todayStart + 24 * 3_600_000L)
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    Stat("${meetings.size}", "meetings")
                    Stat("%.1fh".format(hrs), "in meetings")
                    meetings.firstOrNull { it.end > now }?.let { Stat(LyfraTime.clock(it.start), "next") }
                }
                DayTimeline(meetings.map { it.start to it.end }, v.todayStart, now, Palette.blue)
                cal.filter { it.allDay && it.start < v.todayStart + 24 * 3_600_000L }.forEach { Muted("All day: ${it.title ?: "event"}") }
                // Today: what's coming up. An earlier day: everything that happened that day.
                val upcoming = if (past) meetings.let { m -> todays.filter { e -> m.any { it.start == e.start } }.ifEmpty { todays } } else cal.filter { it.end > now && !it.allDay }.take(5)
                if (upcoming.isEmpty()) Muted(when { past -> "No meetings that day."; cal.isEmpty() -> "No calendar events (or calendar access not granted)."; else -> "Nothing else coming up today or tomorrow." })
                upcoming.forEach { e ->
                    Row {
                        Text(if (past) LyfraTime.clock(e.start) else LyfraTime.clockRelative(e.start, now), Modifier.width(76.dp), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                        Text(e.title ?: "(no title)", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (e.attendeeCount > 1) Text("👥${e.attendeeCount}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        }

        // ---------- Phone ----------
        cards["phone"] = {
        PerDay(vm) { v, nav ->
            val phone by v.phone.collectAsStateWithLifecycle()
            val sigDays by v.signalDays.collectAsStateWithLifecycle()
            val now = v.now; val past = !v.isToday; val todayDate = LyfraTime.localDate(v.now)
            SectionCard("Phone use", accent = Grad.phone, trailing = nav) {
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    Stat(LyfraTime.hm(phone.todaySec), "screen time")
                    Stat("${phone.unlocks}", "unlocks")
                    Stat(LyfraTime.hm(phone.lateNightSec), "after 23:00", color = if (phone.lateNightSec > 1800) StatusColors.warn else Color.Unspecified)
                }
                Muted(if (past) "By hour" else "Today by hour")
                HeatStrip(phone.hourly, Palette.orange)
                val max = phone.top.maxOfOrNull { it.second }?.toFloat() ?: 1f
                phone.top.forEachIndexed { i, (name, sec) -> HBar(name, sec / max, LyfraTime.hm(sec), Palette.series[(i + 1) % Palette.series.size]) }
                if (phone.week.any { it > 0 }) {
                    Muted("Last 7 days")
                    Bars(phone.week.map { it / 3600f }, phone.weekLabels, Palette.orange, height = 80.dp, format = { hmMin(it * 60) + " screen time" },
                        topLabels = phone.week.map { if (it > 0) "%.1fh".format(it / 3600f) else "" })
                }
                if (phone.todaySec == 0L && phone.week.all { it == 0L }) Muted("Grant Usage access to see screen time.")
                sigDays.lastOrNull { it.localDate == todayDate }?.let { d ->
                    Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                        d.mobileMb?.let { Stat(if (it >= 1024) "%.1f GB".format(it / 1024) else "%.0f MB".format(it), "mobile data") }
                        d.photos?.let { Stat("$it", "photos") }
                        d.mediaMin?.takeIf { it > 0 }?.let { Stat(LyfraTime.hm(it * 60L), "listening") }
                        d.headphoneMin?.takeIf { it > 0 }?.let { Stat(LyfraTime.hm(it * 60L), "earbuds") }
                    }
                }
            }
        }
        }

        // ---------- Notifications ----------
        cards["notifications"] = {
        PerDay(vm) { v, nav ->
            val notifs by v.notifs.collectAsStateWithLifecycle()
            val now = v.now; val past = !v.isToday; val todayDate = LyfraTime.localDate(v.now)
            SectionCard("Notifications", accent = Grad.insight, trailing = nav) {
                Stat("${notifs.todayCount}", if (past) "that day" else "today")
                val max = notifs.byApp.maxOfOrNull { it.count }?.toFloat() ?: 1f
                notifs.byApp.forEachIndexed { i, a -> HBar(a.label ?: a.pkg, a.count / max, "${a.count}", Palette.series[(i + 4) % Palette.series.size]) }
                var allNotifs by remember(v.date) { mutableStateOf(false) }
                if (notifs.events.isNotEmpty()) {
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    Muted(if (past) "What came in that day" else "Latest today")
                    (if (allNotifs) notifs.events else notifs.events.take(8)).forEach { e ->
                        val icon = when (e.parsedType) {
                            "OrderPlaced", "OrderUpdate" -> "🛍️"; "OrderDelivered" -> "📦"; "RideBooked", "RideCompleted" -> "🚕"
                            "Payment" -> "💳"; "MeetingReminder" -> "📅"; "MessageReceived" -> "💬"; else -> "•"
                        }
                        Row {
                            Text("$icon ", style = MaterialTheme.typography.bodySmall)
                            Text("${e.appLabel ?: e.pkg}: ${e.title ?: e.parsedType ?: ""}" + (e.text?.takeIf { allNotifs }?.let { " · $it" } ?: ""), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                                maxLines = if (allNotifs) 2 else 1, overflow = TextOverflow.Ellipsis)
                            Text(if (past) LyfraTime.clock(e.ts) else LyfraTime.clockRelative(e.ts, now), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if (notifs.events.size > 8) TextButton(onClick = { allNotifs = !allNotifs }) { Text(if (allNotifs) "Show fewer" else "Show all ${notifs.events.size}" + if (notifs.todayCount > notifs.events.size) " of ${notifs.todayCount}" else "") }
                if (notifs.todayCount == 0 && notifs.events.isEmpty()) Muted(if (past) "No notifications recorded that day." else "Turn on Notification access in Settings to collect these.")
            }
        }
        }

        // ---------- Calls ----------
        cards["calls"] = {
        PerDay(vm) { v, nav ->
            val calls by v.calls.collectAsStateWithLifecycle()
            val now = v.now; val past = !v.isToday; val todayDate = LyfraTime.localDate(v.now)
            if ((calls.isNotEmpty()) || v !== vm) SectionCard("Calls", accent = Grad.calls, trailing = nav) {
                val d = calls.firstOrNull { it.localDate == todayDate }
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    Stat("${d?.let { it.incoming + it.outgoing } ?: 0}", if (past) "calls that day" else "calls today")
                    Stat("${d?.totalMin ?: 0}m", "talk time")
                    Stat("${d?.missed ?: 0}", "missed", color = if ((d?.missed ?: 0) > 0) StatusColors.warn else Color.Unspecified)
                }
                if (calls.isNotEmpty()) {
                    Muted("7 days: ${calls.sumOf { it.incoming + it.outgoing }} calls · ${calls.sumOf { it.totalMin }}m talk · ${calls.sumOf { it.missed }} missed")
                    Bars(calls.map { (it.incoming + it.outgoing).toFloat() }, calls.map { LocalDate.parse(it.localDate).dayOfWeek.name.take(2) }, Palette.cyan, height = 70.dp,
                        unit = "calls", points = calls.map { dayPoint(it.localDate) })
                } else Muted("No calls recorded that week.")
            }
        }
        }

        // ---------- Places ----------
        cards["restaurants"] = {
        if (places.isNotEmpty() && !past) SectionCard("Restaurants you've ordered from", accent = Grad.money) {
            places.forEach { p ->
                val days = ((now - p.lastSeen) / (24 * 3_600_000L)).toInt()
                KeyValue(p.nameNorm, if (days == 0) "today" else "$days d ago · ${p.visitCount}×")
            }
        }
        }

        val layoutPrefs = remember { ctxForUpdate.getSharedPreferences("lyfra_prefs", android.content.Context.MODE_PRIVATE) }
        var cardOrder by remember { mutableStateOf(app.lyfra.util.TodayCards.order(layoutPrefs.getString(app.lyfra.util.TodayCards.ORDER_KEY, null))) }
        var cardHidden by remember { mutableStateOf(app.lyfra.util.TodayCards.hidden(layoutPrefs.getString(app.lyfra.util.TodayCards.HIDDEN_KEY, null))) }
        app.lyfra.util.TodayCards.visible(cardOrder, cardHidden).forEach { id -> androidx.compose.runtime.key(id) { cards[id]?.invoke() } }

        // ---------- Arrange: your own order, and cards you don't use switched off ----------
        var arranging by remember { mutableStateOf(false) }
        if (!past) TextButton(onClick = { arranging = true }, modifier = Modifier.fillMaxWidth()) { Text("Arrange this page") }
        if (arranging) ArrangeCards(cardOrder, cardHidden, onDone = { arranging = false }) { o, h ->
            cardOrder = o; cardHidden = h
            layoutPrefs.edit().putString(app.lyfra.util.TodayCards.ORDER_KEY, app.lyfra.util.TodayCards.save(o)).putString(app.lyfra.util.TodayCards.HIDDEN_KEY, app.lyfra.util.TodayCards.save(h)).apply()
        }

        // ---------- Data status: one line unless something needs attention ----------
        val failing = states.filter { it.lastError != null || (it.lastSuccess ?: 0) < now - 6 * 3_600_000L }
        if (!past) SectionCard("Data", accent = Grad.day) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (states.isEmpty()) "Not collected yet" else if (failing.isEmpty()) "✓ All ${states.size} sources up to date" else "⚠ ${failing.size} source${if (failing.size > 1) "s" else ""} need a look",
                    Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                    color = if (failing.isEmpty()) StatusColors.good else StatusColors.warn,
                )
                TextButton(onClick = vm::syncNow) { Text("Sync") }
            }
            failing.forEach { st ->
                KeyValue(st.collector, st.lastError?.take(60) ?: (st.lastSuccess?.let { "last ok ${LyfraTime.clockRelative(it, now)}" } ?: "never"), StatusColors.warn)
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

/** Move cards up or down and switch off the ones you don't use. Changes apply at once. */
@Composable
private fun ArrangeCards(order: List<String>, hidden: Set<String>, onDone: () -> Unit, onChange: (List<String>, Set<String>) -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDone,
        title = { Text("Arrange this page") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Muted("Use the arrows to move a card. Switch off what you don't use. A card with nothing to show stays out of the way by itself.")
                order.forEachIndexed { i, id ->
                    val c = app.lyfra.util.TodayCards.label(id)
                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(c.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                                color = if (id in hidden) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                            Text(c.from, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        androidx.compose.material3.IconButton(enabled = i > 0, onClick = { onChange(app.lyfra.util.TodayCards.move(order, id, -1), hidden) }) { Text("▲") }
                        androidx.compose.material3.IconButton(enabled = i < order.lastIndex, onClick = { onChange(app.lyfra.util.TodayCards.move(order, id, 1), hidden) }) { Text("▼") }
                        androidx.compose.material3.Switch(checked = id !in hidden, onCheckedChange = { on -> onChange(order, if (on) hidden - id else hidden + id) })
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDone) { Text("Done") } },
        dismissButton = { TextButton(onClick = { onChange(app.lyfra.util.TodayCards.order(null), emptySet()) }) { Text("Reset") } },
    )
}

/** Pick a day for the Food & water card (no future days). */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun FoodDatePicker(current: String, onPick: (LocalDate) -> Unit, onDismiss: () -> Unit) {
    val utc = java.time.ZoneOffset.UTC
    val state = androidx.compose.material3.rememberDatePickerState(
        initialSelectedDateMillis = LocalDate.parse(current).atStartOfDay(utc).toInstant().toEpochMilli(),
        selectableDates = object : androidx.compose.material3.SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= LocalDate.now(LyfraTime.ZONE).atStartOfDay(utc).toInstant().toEpochMilli()
        },
    )
    androidx.compose.material3.DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = { androidx.compose.material3.TextButton(onClick = {
            state.selectedDateMillis?.let { onPick(java.time.Instant.ofEpochMilli(it).atZone(utc).toLocalDate()) } ?: onDismiss()
        }) { Text("Show") } },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Cancel") } },
    ) { androidx.compose.material3.DatePicker(state) }
}


/** Today's gym session from Claude: tick each exercise off; tap its name to note what you actually lifted. */
@Composable
private fun TodaySessionCard(s: app.lyfra.util.Gym.Session, nav: @Composable () -> Unit, onTick: (Int, Boolean, Double?, String?) -> Unit, onFinish: (Boolean) -> Unit) {
    var editing by remember { mutableStateOf<Int?>(null) }
    SectionCard("Training today", accent = Grad.activity, trailing = nav) {
        Text("🏋️ " + s.name + (s.intensity?.let { " · $it" } ?: ""), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        if (s.muscles.isNotEmpty()) Muted(s.muscles.joinToString(", ").replaceFirstChar(Char::uppercase))
        s.note?.let { Muted(it) }
        s.exercises.forEachIndexed { i, e ->
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.Checkbox(checked = e.done, onCheckedChange = { onTick(i, it, null, null) })
                Column(Modifier.weight(1f).clickable { editing = i }) {
                    Text(e.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
                        textDecoration = if (e.done) androidx.compose.ui.text.style.TextDecoration.LineThrough else null)
                    if (e.detail.isNotEmpty() || e.doneReps != null) Muted(e.detail + (e.doneReps?.let { " · did $it reps" } ?: ""))
                    e.doneNote?.let { Muted(it) }
                }
            }
        }
        if (s.exercises.isNotEmpty()) Muted(if (s.doneCount == 0) "Tick exercises off as you go; they're logged as today's workout."
            else "${s.doneCount} of ${s.exercises.size} done · logged as today's workout.")
        else Muted("Ask your AI for the exercise list and it shows up here to tick off.")
        s.doneNote?.let { Muted(it) }
        if (s.doneCount > 0 && !s.allDone) TextButton(onClick = { onFinish(!s.finished) }) {
            Text(if (s.finished) "Reopen session" else "Finish session (skip the rest)")
        }
    }
    editing?.let { i ->
        val e = s.exercises[i]
        var w by remember(i) { mutableStateOf((e.doneWeightKg ?: e.weightKg)?.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() } ?: "") }
        var r by remember(i) { mutableStateOf(e.doneReps ?: e.reps ?: "") }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(e.name) },
            text = {
                Column {
                    androidx.compose.material3.OutlinedTextField(w, { w = it.filter { c -> c.isDigit() || c == '.' }.take(6) }, label = { Text("Weight (kg)") }, singleLine = true,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal))
                    androidx.compose.material3.OutlinedTextField(r, { r = it.take(20) }, label = { Text("Reps") }, singleLine = true)
                }
            },
            confirmButton = { TextButton(onClick = { onTick(i, true, w.toDoubleOrNull(), r.trim().ifEmpty { null }); editing = null }) { Text("Done") } },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancel") } },
        )
    }
}


/** a newer build is waiting (or its install failed). Stays until the update installs. */
@Composable
private fun UpdateBanner(u: app.lyfra.update.Updater.Banner, onUpdate: () -> Unit) {
    val failed = u.failed != null
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(if (failed) Color(0xFFFDECEA) else Color(0xFFE8F0FE)).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                if (failed) "Update ${u.versionName} didn't install" else "Update available: ${u.versionName}",
                style = MaterialTheme.typography.titleSmall, color = if (failed) Color(0xFF8C1D18) else Color(0xFF0B3D91),
            )
            Text(
                when {
                    u.busy -> "Downloading and installing…"
                    failed -> u.failed!!.take(120)
                    u.waitingForTap -> "Android needs one tap to install it."
                    else -> "Install it now to get the latest fixes."
                },
                style = MaterialTheme.typography.bodySmall, color = Color(0xFF444444),
            )
        }
        if (u.busy) androidx.compose.material3.CircularProgressIndicator(androidx.compose.ui.Modifier.size(22.dp), strokeWidth = 2.dp)
        else androidx.compose.material3.Button(onClick = onUpdate) { Text(if (failed) "Retry" else "Update now") }
    }
}


private fun dayTitle(d: String): String {
    val t = LocalDate.now(LyfraTime.ZONE); val x = LocalDate.parse(d)
    return when (x) {
        t -> "Today"
        t.minusDays(1) -> "Yesterday"
        else -> x.dayOfWeek.name.lowercase().replaceFirstChar(Char::uppercase).take(3) + " " + x.dayOfMonth + " " + x.month.name.lowercase().replaceFirstChar(Char::uppercase).take(3) +
            (if (x.year != t.year) " ${x.year}" else "")
    }
}

/** ‹ Yesterday › with a calendar: every card on the page follows the chosen day. */
@Composable
private fun DayBar(date: String, onDay: (String) -> Unit) {
    val today = LocalDate.now(LyfraTime.ZONE)
    val d = LocalDate.parse(date)
    var pick by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material3.IconButton(onClick = { onDay(d.minusDays(1).toString()) }) {
            androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous day")
        }
        Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable { pick = true }.padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("📅 " + dayTitle(date), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(if (d < today) "Tap to pick a day · showing that day's data" else "Tap to look at an earlier day", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (d < today) {
            androidx.compose.material3.FilledTonalButton(onClick = { onDay(today.toString()) },
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp), modifier = Modifier.height(34.dp)) { Text("Today") }
            Spacer(Modifier.width(12.dp))
        }
        androidx.compose.material3.IconButton(onClick = { onDay(d.plusDays(1).toString()) }, enabled = d < today) {
            androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next day")
        }
    }
    if (pick) FoodDatePicker(date, onPick = { onDay((if (it.isAfter(today)) today else it).toString()); pick = false }, onDismiss = { pick = false })
}

/** A card that can look at a different day from the rest of the page: ‹ › in its title row. Days already opened share one view model. */
@Composable
private fun PerDay(main: DashboardViewModel, content: @Composable (v: DashboardViewModel, nav: @Composable () -> Unit) -> Unit) {
    var d by remember(main.date) { mutableStateOf(main.date) }
    val v = if (d == main.date) main
        else androidx.hilt.navigation.compose.hiltViewModel<DashboardViewModel, DashboardViewModel.Factory>(key = "today-$d@${LocalDate.now(LyfraTime.ZONE)}") { it.create(d) }
    content(v) { CardDayNav(d, main.date) { d = it } }
}

/** Compact ‹ Yesterday › for one card; tapping the label goes back to the page's day. */
@Composable
private fun CardDayNav(date: String, pageDate: String, onDay: (String) -> Unit) {
    val today = LocalDate.now(LyfraTime.ZONE)
    val d = LocalDate.parse(date)
    val own = date != pageDate
    Row(
        Modifier.clip(RoundedCornerShape(50))
            .background(if (own) Palette.blue.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("‹", Modifier.clickable { onDay(d.minusDays(1).toString()) }.padding(horizontal = 10.dp, vertical = 2.dp),
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(dayTitle(date), Modifier.clickable(enabled = own) { onDay(pageDate) }.padding(vertical = 4.dp),
            style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
            color = if (own) Palette.blue else MaterialTheme.colorScheme.onSurfaceVariant)
        Text("›", Modifier.clickable(enabled = d < today) { onDay(d.plusDays(1).toString()) }.padding(horizontal = 10.dp, vertical = 2.dp),
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
            color = if (d < today) Color.Unspecified else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
    }
}
