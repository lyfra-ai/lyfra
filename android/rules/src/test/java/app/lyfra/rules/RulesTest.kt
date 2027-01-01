package app.lyfra.rules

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
import app.lyfra.core.model.LyfraTime
import app.lyfra.insights.LifeData
import app.lyfra.insights.Stats
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class FakeData : LifeData {
    var sleepRows = listOf<SleepSessionEntity>()
    var dailyRows = listOf<HealthDailyEntity>()
    var txnRows = listOf<TxnEntity>()
    var calRows = listOf<CalendarEventEntity>()
    var usageRows = listOf<AppUsageHourlyEntity>()
    var notifRows = listOf<NotificationEventEntity>()
    var placeRows = listOf<PlaceEntity>()
    var steps: Long? = null
    var fg: String? = null
    override suspend fun sleep(fromDate: String) = sleepRows.filter { it.localDate >= fromDate }
    override suspend fun daily(fromDate: String) = dailyRows.filter { it.localDate >= fromDate }
    override suspend fun exercise(fromDate: String) = emptyList<ExerciseSessionEntity>()
    override suspend fun txns(from: Long, to: Long) = txnRows.filter { it.ts in from until to }
    override suspend fun calendar(from: Long, to: Long) = calRows.filter { it.end > from && it.start < to }
    override suspend fun usage(from: Long, to: Long) = usageRows.filter { it.hourStart in from until to }
    override suspend fun screenSessions(from: Long, to: Long) = emptyList<ScreenSessionEntity>()
    override suspend fun battery(from: Long) = emptyList<BatterySampleEntity>()
    override suspend fun notifications(from: Long, to: Long) = notifRows.filter { it.ts in from until to }
    override suspend fun places() = placeRows
    override suspend fun calls(fromDate: String) = emptyList<CallDailyEntity>()
    override suspend fun stepsBetween(from: Long, to: Long) = steps
    override fun foregroundApp() = fg
}

class RulesTest {
    private val H = 3_600_000L
    // Monday 30/11/2026
    private fun at(h: Int, m: Int = 0, date: String = "2026-11-30") =
        LocalDateTime.parse("${date}T%02d:%02d".format(h, m)).atZone(LyfraTime.ZONE).toInstant().toEpochMilli()
    private fun ctx(now: Long, d: LifeData, trigger: Trigger = Trigger.HOURLY, txn: TxnEntity? = null, thr: Double? = null) =
        RuleContext(now, trigger, d, thr, txn)
    private fun sleep(date: String, min: Int) = SleepSessionEntity("s$date", 0, 0, date, min, 60, 200, 80, 20, 0.9, "fitbit")
    private fun txn(ts: Long, paise: Long, cat: String, dir: String = "DEBIT", merchant: String = "Swiggy") = TxnEntity(
        0, ts, LyfraTime.localDate(ts), paise, dir, merchant, merchant, null, cat, "5678", "CARD", null, null, "sms", "k$ts$paise", "h", null, null)
    private fun meeting(s: Long, e: Long, title: String = "Sync", people: Int = 4) = CalendarEventEntity("m$s$title", 1, s, e, LyfraTime.localDate(s), title, false, people, null, true, "Work", "accepted")

    @Test fun morningBriefingSummarises() = runBlocking {
        val d = FakeData().apply {
            sleepRows = listOf(sleep("2026-11-30", 370)) + (1..6).map { sleep("2026-11-%02d".format(30 - it), 430) }
            calRows = listOf(meeting(at(10), at(11)), meeting(at(15), at(16)))
            txnRows = listOf(txn(at(13, 0, "2026-11-29"), 124000, "Food delivery"))
        }
        val n = MorningBriefing.evaluate(ctx(at(7, 10), d, Trigger.SCREEN_ON))!!
        assertTrue(n.body, n.body.contains("Slept 6h 10m (1h 00m below avg)"))
        assertTrue(n.body, n.body.contains("2 meetings, first at 10:00"))
        assertTrue(n.body, n.body.contains("Spent ₹1,240 yesterday"))
    }

    @Test fun briefingMentionsFlightsAndClashesButNotReminders() = runBlocking {
        val d = FakeData().apply {
            calRows = listOf(
                meeting(at(11), at(11, 5), "Daily reminder"),
                meeting(at(12), at(15), "Flight to New Delhi (6E 809)", people = 1),
                meeting(at(15), at(16), "Budget"), meeting(at(15, 30), at(16), "Team stand-up"),
            )
        }
        val n = MorningBriefing.evaluate(ctx(at(7, 10), d, Trigger.SCREEN_ON))!!
        assertTrue(n.body, n.body.contains("2 meetings, first at 15:00"))
        assertTrue(n.body, n.body.contains("✈ Flight to New Delhi (6E 809) at 12:00"))
        assertTrue(n.body, n.body.contains("Clash:"))
    }

    @Test fun morningBriefingNotBefore0630() = runBlocking {
        assertNull(MorningBriefing.evaluate(ctx(at(6, 10), FakeData(), Trigger.SCREEN_ON)))
    }

    @Test fun lunchGuardFiresOnPackedLunch() = runBlocking {
        val d = FakeData().apply { calRows = listOf(meeting(at(11, 30), at(13)), meeting(at(13), at(14))) }
        assertNotNull(LunchGuard.evaluate(ctx(at(12, 5), d)))
        d.txnRows = listOf(txn(at(11, 40), 30000, "Food delivery"))
        assertNull(LunchGuard.evaluate(ctx(at(12, 5), d)))
    }

    @Test fun spendPaceComparesSamePoint() = runBlocking {
        val now = at(12)
        val d = FakeData().apply {
            txnRows = listOf(
                txn(at(12, 0, "2026-10-10"), 150000, "Food delivery"), // last month, before same point
                txn(at(12, 0, "2026-11-05"), 200000, "Food delivery"),
                txn(at(11, 0, "2026-11-30"), 200000, "Food delivery"),
            )
        }
        val n = SpendPace.evaluate(ctx(now, d, Trigger.TXN, txn = d.txnRows.last(), thr = 1.3))!!
        assertTrue(n.body, n.body.contains("₹4,000") && n.body.contains("2.7×"))
    }

    @Test fun bigTxnThreshold() = runBlocking {
        val t = txn(at(12), 1250000, "Shopping", merchant = "Amazon")
        val n = BigTransaction.evaluate(ctx(at(12), FakeData(), Trigger.TXN, t, 5000.0))!!
        assertEquals("₹12,500 spent on card ··5678 at Amazon. Not you? Check with your bank.", n.body)
        assertNull(BigTransaction.evaluate(ctx(at(12), FakeData(), Trigger.TXN, txn(at(12), 400000, "Shopping"), 5000.0)))
        assertNull(BigTransaction.evaluate(ctx(at(12), FakeData(), Trigger.TXN, txn(at(12), 9000000, "Card bill payment", dir = "SELF"), 5000.0)))
    }

    @Test fun moveNudgeOnlyOnWfh() = runBlocking {
        val d = FakeData().apply { steps = 120 }
        assertNotNull(MoveNudge.evaluate(ctx(at(13), d, thr = 250.0)))
        assertNull(MoveNudge.evaluate(RuleContext(at(13), Trigger.HOURLY, d, 250.0, null, officeDays = setOf(1)))) // Monday = office
        assertNull(MoveNudge.evaluate(ctx(at(13, 0, "2026-11-29"), d, thr = 250.0))) // Sunday
    }

    @Test fun windDownAfterShortNight() = runBlocking {
        val d = FakeData().apply { fg = "com.instagram.android"; sleepRows = listOf(sleep("2026-11-30", 330)) }
        assertNotNull(SleepWindDown.evaluate(ctx(at(22, 50), d, Trigger.SCREEN_ON, thr = 6.5)))
        d.sleepRows = listOf(sleep("2026-11-30", 450))
        assertNull(SleepWindDown.evaluate(ctx(at(22, 50), d, Trigger.SCREEN_ON, thr = 6.5)))
    }

    @Test fun doomScroll() = runBlocking {
        val d = FakeData().apply { usageRows = listOf(AppUsageHourlyEntity(at(14), "com.instagram.android", "2026-11-30", 50 * 60, 3)) }
        val n = DoomScroll.evaluate(ctx(at(15, 5), d, thr = 45.0))!!
        assertTrue(n.body, n.body.startsWith("50 min on Instagram"))
    }

    @Test fun dateIdeaOnFriday() = runBlocking {
        val fri = at(17, 30, "2026-11-27")
        val d = FakeData().apply {
            placeRows = listOf(
                PlaceEntity(1, "Sunset Grill", "restaurant", 0, fri - 45L * 24 * H, 3, "notif"),
                PlaceEntity(2, "Recent Cafe", "restaurant", 0, fri - 5L * 24 * H, 9, "notif"),
            )
        }
        val n = DateIdea.evaluate(ctx(fri, d, thr = 30.0))!!
        assertTrue(n.body, n.body.contains("6 weeks since Sunset Grill"))
        assertNull(DateIdea.evaluate(ctx(at(17, 30), d, thr = 30.0))) // Monday
    }

    @Test fun travelDayEveningBefore() = runBlocking {
        val tmr = "2026-12-01"
        val d = FakeData().apply {
            calRows = listOf(
                meeting(at(12, 0, tmr), at(15, 0, tmr), "Flight to New Delhi (6E 809)", people = 1),
                meeting(at(14, 0, tmr), at(16, 25, tmr), "Flight to New Delhi (6E 2091)", people = 1),
                meeting(at(15, 0, tmr), at(16, 0, tmr), "Budget review"),
            )
        }
        val n = TravelDay.evaluate(ctx(at(20), d))!!
        assertTrue(n.body, n.body.contains("6E 2091) 14:00–16:25 (clashes with Budget review 15:00)"))
        assertTrue(n.body, n.body.contains("Two bookings overlap"))
    }

    @Test fun clashAlertAhead() = runBlocking {
        val d = FakeData().apply { calRows = listOf(meeting(at(15), at(16), "Budget"), meeting(at(15, 30), at(16), "Stand-up")) }
        assertNotNull(CalendarClash.evaluate(ctx(at(13), d)))
        assertNull(CalendarClash.evaluate(ctx(at(10), d))) // too early
    }

    @Test fun spearman() {
        assertEquals(1.0, Stats.spearman(listOf(1.0, 2.0, 3.0, 4.0), listOf(10.0, 20.0, 30.0, 40.0))!!, 1e-9)
        assertEquals(-1.0, Stats.spearman(listOf(1.0, 2.0, 3.0, 4.0), listOf(4.0, 3.0, 2.0, 1.0))!!, 1e-9)
        assertNull(Stats.spearman(listOf(1.0, 1.0, 1.0), listOf(1.0, 2.0, 3.0)))
    }
}
