package app.lyfra.insights

import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.data.entity.AppUsageHourlyEntity
import app.lyfra.core.data.entity.BatterySampleEntity
import app.lyfra.core.data.entity.CalendarEventEntity
import app.lyfra.core.data.entity.CallDailyEntity
import app.lyfra.core.data.entity.ExerciseSessionEntity
import app.lyfra.core.data.entity.HealthDailyEntity
import app.lyfra.core.data.entity.NotificationEventEntity
import app.lyfra.core.data.entity.PlaceEntity
import app.lyfra.core.data.entity.ScreenSessionEntity
import app.lyfra.core.data.entity.SleepSessionEntity
import app.lyfra.core.data.entity.TxnEntity

/** Read-only view of the user's data for rules and pattern insights. Faked in unit tests. */
interface LifeData {
    suspend fun sleep(fromDate: String): List<SleepSessionEntity>
    suspend fun daily(fromDate: String): List<HealthDailyEntity>
    suspend fun exercise(fromDate: String): List<ExerciseSessionEntity>
    suspend fun txns(from: Long, to: Long): List<TxnEntity>
    suspend fun calendar(from: Long, to: Long): List<CalendarEventEntity>
    suspend fun usage(from: Long, to: Long): List<AppUsageHourlyEntity>
    suspend fun screenSessions(from: Long, to: Long): List<ScreenSessionEntity>
    suspend fun battery(from: Long): List<BatterySampleEntity>
    suspend fun notifications(from: Long, to: Long): List<NotificationEventEntity>
    suspend fun places(): List<PlaceEntity>
    suspend fun calls(fromDate: String): List<CallDailyEntity>
    /** Live steps between two instants (Health Connect), or null if unavailable. */
    suspend fun stepsBetween(from: Long, to: Long): Long?
    /** App in the foreground right now, if usage access is granted. */
    fun foregroundApp(): String?
    /** End-of-day mood check-ins (1-5). */
    suspend fun mood(fromDate: String): List<app.lyfra.core.data.entity.MoodDailyEntity> = emptyList()
    suspend fun weather(fromDate: String): List<app.lyfra.core.data.entity.WeatherDailyEntity> = emptyList()
    /** Drives between home and office, learned from car Bluetooth trips and location fixes. */
    suspend fun commutes(): List<Commute> = emptyList()
    /** "home" / "office" / "elsewhere" from a location fix in the last 45 min, else null. */
    suspend fun whereNow(): String? = null
    suspend fun goals(): List<app.lyfra.core.data.entity.GoalEntity> = emptyList()
    suspend fun subscriptions(): List<app.lyfra.core.data.entity.SubscriptionEntity> = emptyList()
    suspend fun workouts(fromDate: String): List<app.lyfra.core.data.entity.WorkoutLogEntity> = emptyList()
    suspend fun intake(fromDate: String): List<app.lyfra.core.data.entity.IntakeEntity> = emptyList()
    suspend fun recovery(fromDate: String): List<app.lyfra.core.data.entity.RecoveryDailyEntity> = emptyList()
    suspend fun body(fromDate: String): List<app.lyfra.core.data.entity.BodyLogEntity> = emptyList()
}

data class Commute(val start: Long, val end: Long, val toOffice: Boolean) {
    val minutes: Long get() = (end - start) / 60_000
}

class DbLifeData(
    private val db: LyfraDatabase,
    private val steps: suspend (Long, Long) -> Long? = { _, _ -> null },
    private val fg: () -> String? = { null },
    private val commutesFn: suspend () -> List<Commute> = { emptyList() },
    private val whereNowFn: suspend () -> String? = { null },
) : LifeData {
    override suspend fun mood(fromDate: String) = db.signals().moodFrom(fromDate)
    override suspend fun weather(fromDate: String) = db.signals().weatherFrom(fromDate)
    override suspend fun commutes() = commutesFn()
    override suspend fun whereNow() = whereNowFn()
    override suspend fun goals() = db.plans().activeGoals()
    override suspend fun subscriptions() = db.plans().subscriptions()
    override suspend fun workouts(fromDate: String) = db.plans().workoutsFrom(fromDate)
    override suspend fun intake(fromDate: String) = db.intake().fromDate(fromDate)
    override suspend fun recovery(fromDate: String) = db.plans().recoveryFrom(fromDate)
    override suspend fun body(fromDate: String) = db.plans().bodyFrom(fromDate)
    override suspend fun sleep(fromDate: String) = db.health().sleepFrom(fromDate)
    override suspend fun daily(fromDate: String) = db.health().dailyFrom(fromDate)
    override suspend fun exercise(fromDate: String) = db.health().exerciseFrom(fromDate)
    override suspend fun txns(from: Long, to: Long) = db.txns().between(from, to)
    override suspend fun calendar(from: Long, to: Long) = db.calendar().between(from, to)
    override suspend fun usage(from: Long, to: Long) = db.usage().hourlyBetween(from, to)
    override suspend fun screenSessions(from: Long, to: Long) = db.usage().sessionsBetween(from, to)
    override suspend fun battery(from: Long) = db.batterySamples().since(from)
    override suspend fun notifications(from: Long, to: Long) = db.notifications().between(from, to)
    override suspend fun places() = db.misc().allPlaces()
    override suspend fun calls(fromDate: String) = db.misc().callsFrom(fromDate)
    override suspend fun stepsBetween(from: Long, to: Long) = steps(from, to)
    override fun foregroundApp() = fg()
}

/**
 * What counts as a meeting: busy, not declined, not all-day, and under 8 h (so a 24 h "busy" block
 * isn't counted as a day of meetings). Overlapping events are merged so double-booked
 * time counts once.
 */
object Meetings {
    private const val MAX_MS = 8 * 3_600_000L

    private val TRAVEL = Regex("^(flight|train|bus|stay at|hotel|check-?in|check-?out)\\b|\\bflight to\\b", RegexOption.IGNORE_CASE)

    /** Meetings have other people, last 10 min – 8 h, and aren't travel or "stay at" bookings. */
    fun of(events: List<app.lyfra.core.data.entity.CalendarEventEntity>) =
        events.filter {
            !it.allDay && it.busy && it.selfStatus != "declined" && it.attendeeCount >= 2 &&
                it.end - it.start in 10 * 60_000L until MAX_MS && !isTravel(it)
        }

    fun isTravel(e: app.lyfra.core.data.entity.CalendarEventEntity) = TRAVEL.containsMatchIn(e.title.orEmpty())

    fun travel(events: List<app.lyfra.core.data.entity.CalendarEventEntity>) =
        events.filter { !it.allDay && isTravel(it) && it.title.orEmpty().contains(Regex("flight|train|bus", RegexOption.IGNORE_CASE)) }

    /** Pairs of meetings that overlap in time (a clash, not back-to-back). */
    fun clashes(events: List<app.lyfra.core.data.entity.CalendarEventEntity>): List<Pair<app.lyfra.core.data.entity.CalendarEventEntity, app.lyfra.core.data.entity.CalendarEventEntity>> {
        val m = (of(events) + travel(events)).sortedBy { it.start }
        return m.flatMapIndexed { i, a -> m.drop(i + 1).filter { b -> b.start < a.end }.map { a to it } }
    }

    /** Hours actually covered by meetings (overlaps merged), optionally clipped to [from, to). */
    fun hours(events: List<app.lyfra.core.data.entity.CalendarEventEntity>, from: Long = Long.MIN_VALUE, to: Long = Long.MAX_VALUE): Double {
        var covered = 0L; var curS = -1L; var curE = -1L
        for (e in of(events).sortedBy { it.start }) {
            val s = maxOf(e.start, from); val t = minOf(e.end, to)
            if (t <= s) continue
            if (s > curE) { if (curE > curS) covered += curE - curS; curS = s; curE = t } else if (t > curE) curE = t
        }
        if (curE > curS) covered += curE - curS
        return covered / 3_600_000.0
    }
}

/** Launchers, system UI and keyboards: not "screen time" (Digital Wellbeing excludes them too). */
val HIDDEN_APPS: Set<String> get() = setOf(
    "com.sec.android.app.launcher", "com.google.android.apps.nexuslauncher", "com.android.launcher3",
    "com.android.systemui", "com.samsung.android.app.aodservice", "com.android.settings",
    "com.samsung.android.honeyboard", "com.google.android.inputmethod.latin",
    "com.android.permissioncontroller", "com.google.android.permissioncontroller",
            // Calls and Android Auto (car display) aren't time spent using the phone.
            "com.samsung.android.incallui", "com.android.incallui", "com.google.android.dialer.incallui", "com.google.android.projection.gearhead", "android",
) + app.lyfra.core.model.OwnApp.ids

/** Apps whose time counts as "social / video" for doom-scroll and wind-down. */
object AppGroups {
    val SOCIAL_VIDEO = setOf(
        "com.instagram.android", "com.google.android.youtube", "com.facebook.katana", "com.twitter.android",
        "com.snapchat.android", "in.mohalla.sharechat", "com.reddit.frontpage", "com.linkedin.android",
        "com.netflix.mediaclient", "in.startv.hotstar", "com.amazon.avod.thirdpartyclient", "app.revanced.android.youtube",
        "com.zhiliaoapp.musically", "com.whatsapp", "org.telegram.messenger", "com.google.android.apps.youtube.music",
        "com.jio.media.jiobeats", "com.spotify.music", "tv.twitch.android.app", "com.threads.android",
    )
    val FOOD_APPS = setOf("in.swiggy.android", "com.application.zomato", "com.done.faasos")
}
