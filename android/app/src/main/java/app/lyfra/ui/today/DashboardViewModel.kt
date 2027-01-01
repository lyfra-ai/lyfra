package app.lyfra.ui.today

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lyfra.collectors.battery.forecast.ForecastEngine
import app.lyfra.collectors.battery.forecast.ForecastText
import app.lyfra.collectors.health.HealthCollector
import app.lyfra.core.data.BatteryRepository
import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.data.SelfCostRepository
import app.lyfra.core.data.dao.AppCount
import app.lyfra.core.data.dao.CategoryTotal
import app.lyfra.core.data.entity.BatterySampleEntity
import app.lyfra.core.data.entity.CalendarEventEntity
import app.lyfra.core.data.entity.CallDailyEntity
import app.lyfra.core.data.entity.CollectorStateEntity
import app.lyfra.core.data.entity.ExerciseSessionEntity
import app.lyfra.core.data.entity.HealthDailyEntity
import app.lyfra.core.data.entity.HeartHourlyEntity
import app.lyfra.core.data.entity.NotificationEventEntity
import app.lyfra.core.data.entity.PlaceEntity
import app.lyfra.core.data.entity.SleepSessionEntity
import app.lyfra.core.data.entity.TxnEntity
import app.lyfra.core.model.LyfraTime
import app.lyfra.core.model.PlugType
import app.lyfra.util.AppLabels
import app.lyfra.work.WorkScheduler
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate

/** Purchase = +amount, refund = −amount, everything else (transfers, investments, card bills) = 0. */
fun netSpend(t: TxnEntity): Long = when (t.direction) { "DEBIT" -> t.amountPaise; "REFUND" -> -t.amountPaise; else -> 0 }

data class BatteryCard(val latest: BatterySampleEntity?, val headline: String?, val samples: List<BatterySampleEntity>, val selfCostPct: Double?)
data class MoneyCard(
    val today: Long = 0, val yesterday: Long = 0, val mtd: Long = 0, val lastMonthSamePoint: Long = 0,
    val categories: List<CategoryTotal> = emptyList(), val recent: List<TxnEntity> = emptyList(),
    val daily: List<Long> = emptyList(), val dailyLabels: List<String> = emptyList(),
)
data class PhoneCard(
    val todaySec: Long = 0, val unlocks: Int = 0, val top: List<Pair<String, Long>> = emptyList(),
    val hourly: List<Float> = List(24) { 0f }, val week: List<Long> = emptyList(), val weekLabels: List<String> = emptyList(),
    val lateNightSec: Long = 0,
)
data class NotifCard(val todayCount: Int = 0, val byApp: List<AppCount> = emptyList(), val events: List<NotificationEventEntity> = emptyList())

/**
 * Everything on the Today page for one [date] (IST, YYYY-MM-DD). Today's instance is live; an earlier date shows that
 * day as it was recorded (one instance per date, keyed by it, so stepping back and forth is instant).
 */
@HiltViewModel(assistedFactory = DashboardViewModel.Factory::class)
class DashboardViewModel @dagger.assisted.AssistedInject constructor(
    @dagger.assisted.Assisted val date: String,
    @ApplicationContext private val ctx: Context,
    private val db: LyfraDatabase,
    batteryRepo: BatteryRepository,
    selfCostRepo: SelfCostRepository,
    private val engine: ForecastEngine,
    private val relaySync: app.lyfra.sync.RelaySync,
) : ViewModel() {
    @dagger.assisted.AssistedFactory interface Factory { fun create(date: String): DashboardViewModel }

    private val day = 24 * 3_600_000L
    val isToday = date >= LyfraTime.localDate(System.currentTimeMillis())
    /** "Now" for this page: the real time today, or the last moment of an earlier day. */
    val now = if (isToday) System.currentTimeMillis() else LyfraTime.dayStartOf(date) + day - 1
    val todayStart = LyfraTime.dayStart(now)
    private val today = LocalDate.parse(LyfraTime.localDate(now))
    private val anchor = today.toString()
    /** Lists read "from N days back" also hold later days when looking at the past: keep only up to this page's day. */
    private fun <T> Flow<List<T>>.upTo(d: (T) -> String): Flow<List<T>> = map { l -> l.filter { d(it) <= anchor } }
    private val labels = AppLabels(ctx)

    private fun <T> Flow<T>.state(init: T): StateFlow<T> =
        flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), init)

    private fun dateMinus(days: Long) = today.minusDays(days).toString()

    val healthAvailable = HealthCollector.isAvailable(ctx)
    val ownerFirstName: String? = app.lyfra.core.data.AppPrefs(ctx).ownerName?.split(" ")?.firstOrNull()
    val healthGranted = MutableStateFlow<Boolean?>(null)

    val battery: StateFlow<BatteryCard> = combine(
        batteryRepo.observeLatest(), batteryRepo.observeSince(now - day), selfCostRepo.observeRecent(1),
    ) { l, s, sc ->
        val headline = l?.let {
            if (it.plugged != PlugType.NONE.name) "Charging" else ForecastText.headline(engine.forecast(it.level))
        }
        BatteryCard(l, headline, s, sc.firstOrNull { it.date == LyfraTime.localDate(now) }?.estBatteryPct)
    }.state(BatteryCard(null, null, emptyList(), null))

    val daily: StateFlow<List<HealthDailyEntity>> = db.health().observeDailyFrom(dateMinus(29)).upTo { it.localDate }.state(emptyList())
    val sleep: StateFlow<List<SleepSessionEntity>> = db.health().observeSleepFrom(dateMinus(13)).upTo { it.localDate }.state(emptyList())
    val heartToday: StateFlow<List<HeartHourlyEntity>> = db.health().observeHeartFrom(todayStart).map { l -> l.filter { it.hourStart < todayStart + day } }.state(emptyList())
    val exercise: StateFlow<List<ExerciseSessionEntity>> = db.health().observeExerciseFrom(dateMinus(6)).upTo { it.localDate }.state(emptyList())

    val money: StateFlow<MoneyCard> = run {
        val t = db.txns()
        val monthStart = today.withDayOfMonth(1).atStartOfDay(LyfraTime.ZONE).toInstant().toEpochMilli()
        val lastMonthStart = today.minusMonths(1).withDayOfMonth(1).atStartOfDay(LyfraTime.ZONE).toInstant().toEpochMilli()
        val end = todayStart + day
        val totals = combine(
            t.observeSpent(todayStart, end),
            t.observeSpent(todayStart - day, todayStart),
            t.observeSpent(monthStart, end),
            t.observeSpent(lastMonthStart, lastMonthStart + (now - monthStart)),
        ) { a, b, c, d -> listOf(a, b, c, d) }
        combine(totals, t.observeSpendByCategory(monthStart, end), t.observeRecent(6), t.observeSince(todayStart - 13 * day)) { tot, cats, recent, since ->
            val days = (13 downTo 0).map { todayStart - it * day }
            val daily = days.map { ds -> since.filter { it.ts >= ds && it.ts < ds + day }.sumOf { netSpend(it) } }
            // An earlier day lists that day's own transactions.
            val shown = if (isToday) recent else since.filter { it.ts >= todayStart && it.ts < todayStart + day && it.duplicateOf == null }.sortedByDescending { it.ts }.take(12)
            MoneyCard(tot[0], tot[1], tot[2], tot[3], cats, shown, daily, days.map { LyfraTime.displayDate(it).take(2) })
        }
    }.state(MoneyCard())

    val calendar: StateFlow<List<CalendarEventEntity>> = db.calendar().observeBetween(todayStart, todayStart + 2 * day).state(emptyList())

    val phone: StateFlow<PhoneCard> = run {
        val u = db.usage()
        val weekStart = todayStart - 6 * day
        combine(
            u.observeTopApps(todayStart, todayStart + day, 25),
            u.observeUnlocks(todayStart, todayStart + day),
            u.observeHourly(todayStart, todayStart + day),
            u.observeDailyTotals(weekStart),
            u.observeHourly(todayStart - day, todayStart + day),
        ) { top, unlocks, hourly, week, twoDays ->
            val visible = top.filter { it.pkg !in AppLabels.HIDDEN }
            val hours = MutableList(24) { 0f }
            hourly.forEach { hours[LyfraTime.hourOfDay(it.hourStart)] = it.value / 60f }
            val weekDays = (6 downTo 0).map { today.minusDays(it.toLong()).toString() }
            val weekMap = week.associate { it.localDate to it.value }
            // Late night = 23:00–05:00 that ended this morning.
            val late = twoDays.filter {
                val h = LyfraTime.hourOfDay(it.hourStart)
                (h >= 23 && it.hourStart < todayStart) || (h < 5 && it.hourStart >= todayStart)
            }.sumOf { it.value }
            PhoneCard(
                todaySec = visible.sumOf { it.seconds },
                unlocks = unlocks,
                top = visible.take(6).map { labels.label(it.pkg) to it.seconds },
                hourly = hours,
                week = weekDays.map { weekMap[it] ?: 0L },
                weekLabels = weekDays.map { LocalDate.parse(it).dayOfWeek.name.take(1) },
                lateNightSec = late,
            )
        }
    }.state(PhoneCard())

    val notifs: StateFlow<NotifCard> = combine(
        db.notifications().observeCountsForDate(LyfraTime.localDate(now)),
        db.notifications().observeOnDate(anchor, 60),
    ) { counts, events -> NotifCard(counts.sumOf { it.count }, counts.take(6), events) }.state(NotifCard())

    val intakeToday = db.intake().observeDay(LyfraTime.localDate(now)).state(emptyList())

    /** The day the Food & water card shows: today, or an earlier day the user stepped back to. */
    val foodDay = MutableStateFlow(anchor)
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val foodIntake = foodDay.flatMapLatest { db.intake().observeDay(it) }.state(emptyList())
    /** The 7 days ending on that day, for the weekly tag limits. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val foodWeek = foodDay.flatMapLatest { d -> db.intake().observeFrom(java.time.LocalDate.parse(d).minusDays(6).toString()).map { l -> l.filter { it.localDate <= d } } }.state(emptyList())
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val foodHealth = foodDay.flatMapLatest { d -> db.health().observeDailyFrom(d).map { l -> l.firstOrNull { it.localDate == d } } }
        .state(null as app.lyfra.core.data.entity.HealthDailyEntity?)
    /** For an earlier day: its steps, sleep, screen time and spend (only what was recorded). */
    data class DaySummary(val steps: Long?, val sleepMin: Int?, val screenSec: Long?, val spentPaise: Long)
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val foodDaySummary = foodDay.mapLatest { d ->
        if (d == LyfraTime.localDate(System.currentTimeMillis())) return@mapLatest null
        val start = LyfraTime.dayStartOf(d); val end = start + day
        DaySummary(
            steps = db.health().dailyFrom(d).firstOrNull { it.localDate == d }?.steps,
            sleepMin = db.health().sleepFrom(d).filter { it.localDate == d }.sumOf { it.durationMin }.takeIf { it > 0 },
            screenSec = db.usage().hourlyBetween(start, end).filter { it.pkg !in AppLabels.HIDDEN }.sumOf { it.fgSeconds }.takeIf { it > 0 },
            spentPaise = db.txns().between(start, end).filter { it.duplicateOf == null }.sumOf { netSpend(it) }.coerceAtLeast(0),
        )
    }.flowOn(Dispatchers.IO).state(null as DaySummary?)

    fun setFoodDay(d: java.time.LocalDate) {
        val today = java.time.LocalDate.now(LyfraTime.ZONE)
        foodDay.value = (if (d.isAfter(today)) today else d).toString()
    }
    fun shiftFoodDay(days: Long) = setFoodDay(java.time.LocalDate.parse(foodDay.value).plusDays(days))
    val locationDays = db.location().observeDailyFrom(dateMinus(6)).upTo { it.localDate }.state(emptyList())
    val trips = db.location().observeTripsFrom(todayStart - 2 * day).map { l -> l.filter { it.start < todayStart + day } }.state(emptyList())
    val signalDays = db.signals().observeDaysFrom(dateMinus(6)).upTo { it.localDate }.state(emptyList())
    val weather = db.signals().observeWeatherFrom(dateMinus(0)).upTo { it.localDate }.state(emptyList())
    val goals = db.plans().observeGoals().state(emptyList())
    val recovery = db.plans().observeRecoveryFrom(dateMinus(6)).upTo { it.localDate }.state(emptyList())
    val notes = db.plans().observeNotesFrom(dateMinus(2)).upTo { it.localDate }.state(emptyList())
    /** On Sundays the week's report card leads the Today screen. */
    val weekly = kotlinx.coroutines.flow.MutableStateFlow<app.lyfra.insights.WeeklyReport?>(null)
    init {
        if (today.dayOfWeek == java.time.DayOfWeek.SUNDAY) viewModelScope.launch(Dispatchers.IO) {
            runCatching { app.lyfra.insights.WeeklyReports.build(app.lyfra.insights.DbLifeData(db), app.lyfra.insights.WeeklyReports.weekOf(today)) }
                .onSuccess { weekly.value = it }
        }
    }
    /** The day's logged workouts (for an earlier day's Training card). */
    val workoutsOnDay = db.plans().observeWorkoutsFrom(anchor).upTo { it.localDate }.state(emptyList())
    /** Today's gym suggestion (recomputed when workouts or recovery change). */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val gym = combine(db.plans().observeRecoveryFrom(dateMinus(0)), db.plans().observeWorkoutsFrom(dateMinus(1)), app.lyfra.util.Gym.changes) { a, _, _ -> a }
        .mapLatest { runCatching { app.lyfra.util.Gym.plan(ctx, db) }.getOrNull() }.flowOn(Dispatchers.IO).state(null as app.lyfra.insights.GymPlanner.Plan?)
    /** Today's session as Claude set it (exercise list with ticks). */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val gymSession = app.lyfra.util.Gym.changes.mapLatest { app.lyfra.util.Gym.session(ctx) }.flowOn(Dispatchers.IO).state(null as app.lyfra.util.Gym.Session?)
    /** Gym bests beaten today (all-time, from logged workouts). */
    val gymBestsToday = db.plans().observeWorkoutsFrom("2000-01-01")
        .map { l -> app.lyfra.util.GymBests.onDay(l.map { app.lyfra.util.GymBests.Workout(it.localDate, it.ts, it.exercisesJson) }, anchor) }
        .state(emptyList())
    val gymAuto = app.lyfra.util.Gym.changes.mapLatest { app.lyfra.util.Gym.autoSuggest(ctx) }.state(false)
    fun tickExercise(i: Int, done: Boolean, weightKg: Double? = null, reps: String? = null) = viewModelScope.launch(Dispatchers.IO) {
        app.lyfra.util.Gym.tick(ctx, db, relaySync, i, done, weightKg, reps)
    }
    fun finishGym(on: Boolean) = viewModelScope.launch(Dispatchers.IO) {
        app.lyfra.util.Gym.tickMany(ctx, db, relaySync, emptyList(), finish = on)
    }
    /** pending / failed update shown at the top of Today until it installs. */
    val update = app.lyfra.update.Updater.banner
    fun refreshUpdate() = viewModelScope.launch(Dispatchers.IO) { runCatching { app.lyfra.update.Updater.refreshBanner(ctx) } }
    fun updateNow(activity: android.content.Context) = viewModelScope.launch(Dispatchers.IO) {
        val U = app.lyfra.update.Updater
        U.confirm?.let { c -> runCatching { activity.startActivity(c.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }.onSuccess { return@launch } }
        U.banner.value = U.banner.value?.copy(busy = true, failed = null)
        val r = runCatching { U.check(ctx, relaySync, manual = true) }.getOrElse { "Couldn't check: ${it.message}" }
        U.refreshBanner(ctx)
        // Still downloading/installing: keep the spinner until the install result arrives.
        if (r.startsWith("Installing")) U.banner.value = U.banner.value?.copy(busy = true)
        else if (r.startsWith("Couldn't") || r.startsWith("Download") || r.startsWith("Allow")) U.banner.value = U.banner.value?.copy(failed = r)
    }
    fun setGymAuto(on: Boolean) = viewModelScope.launch(Dispatchers.IO) { app.lyfra.util.Gym.setAutoSuggest(ctx, on); app.lyfra.widget.MessageWidget.refresh(ctx) }
    val moodWeek = db.signals().observeMoodFrom(dateMinus(6)).upTo { it.localDate }.state(emptyList())
    val moodToday = db.signals().observeMoodLogOn(anchor).state(emptyList())
    fun setMood(v: Int) = viewModelScope.launch(Dispatchers.IO) {
        app.lyfra.util.MoodLog.record(db, v)
        app.lyfra.sync.RelaySync.syncNow(ctx) // Claude sees the new mood soon
    }
    val intakeWeek = db.intake().observeFrom(dateMinus(6)).upTo { it.localDate }.state(emptyList())

    val calls: StateFlow<List<CallDailyEntity>> = db.misc().observeCallsFrom(dateMinus(6)).upTo { it.localDate }.state(emptyList())
    val places: StateFlow<List<PlaceEntity>> = db.misc().observePlaces(40).map { p -> p.filter { it.type == "restaurant" }.take(6) }.state(emptyList())
    val states: StateFlow<List<CollectorStateEntity>> = db.misc().observeStates().state(emptyList())
    val findings = db.insights().observePatterns().map { l ->
        val order = listOf("rhythm.sleep_window", "sleep.average", "money.weekend", "phone.peak", "activity.weekday")
        l.sortedBy { f -> order.indexOf(f.ruleId.removePrefix("pattern:")).let { if (it < 0) 99 else it } }
    }.state(emptyList())

    init { refreshHealthGrant() }

    fun refreshHealthGrant() {
        if (!healthAvailable) { healthGranted.value = false; return }
        viewModelScope.launch {
            healthGranted.value = runCatching {
                androidx.health.connect.client.HealthConnectClient.getOrCreate(ctx).permissionController.getGrantedPermissions().isNotEmpty()
            }.getOrDefault(false)
        }
    }

    fun syncNow() = WorkScheduler.syncNow(ctx)
}
