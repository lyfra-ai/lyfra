package app.lyfra.insights

import app.lyfra.core.data.entity.TxnEntity
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class MoneyRhythmTest {
    private fun t(date: String, rupees: Long, dir: String = "DEBIT", merchant: String = "Shop") =
        TxnEntity(0, 0, date, rupees * 100, dir, merchant, merchant, null, "Shopping", null, "UPI", null, null, "sms", "$date$rupees$dir", "h", null, null)

    @Test fun oneBigSaturdayDoesNotBecomeTheDailyAverage() {
        val dates = (60 downTo 1).map { LocalDate.of(2026, 11, 30).minusDays(it.toLong()).toString() }
        val txns = dates.filterIndexed { i, _ -> i % 2 == 0 }.map { t(it, 1500) } +
            t("2026-10-03", 77_800, merchant = "Sunrise Traders") + t("2026-10-03", 54_000, merchant = "Sunrise Traders") +
            t("2026-10-07", 70_589, merchant = "Flipkart") + t("2026-10-07", 70_589, dir = "REFUND", merchant = "Flipkart")
        val f = PatternEngine(FakeEmpty).moneyRhythm(dates, txns)!!
        assertTrue(f.body, f.body.startsWith("On a typical day you spend about ₹1,500"))
        assertTrue(f.body, f.body.contains("2 big purchases over ₹10,000")) // the refunded Flipkart order isn't one
        assertTrue(f.body, f.body.contains("largest: Sunrise Traders ₹1,31,800") || f.body.contains("largest: Sunrise Traders ₹131,800"))
    }

    @Test fun meetingHoursMergeOverlapsAndSkipDayLongBlocks() {
        fun ev(s: Long, e: Long) = app.lyfra.core.data.entity.CalendarEventEntity("$s$e", 1, s, e, "2026-11-20", "x", false, 3, null, true, "work", "accepted")
        val h = 3_600_000L
        val l = listOf(ev(10 * h, 11 * h), ev(10 * h + h / 2, 12 * h), ev(0, 24 * h))
        org.junit.Assert.assertEquals(2.0, Meetings.hours(l), 1e-9)
    }
}

private object FakeEmpty : LifeData {
    override suspend fun sleep(fromDate: String) = emptyList<app.lyfra.core.data.entity.SleepSessionEntity>()
    override suspend fun daily(fromDate: String) = emptyList<app.lyfra.core.data.entity.HealthDailyEntity>()
    override suspend fun exercise(fromDate: String) = emptyList<app.lyfra.core.data.entity.ExerciseSessionEntity>()
    override suspend fun txns(from: Long, to: Long) = emptyList<TxnEntity>()
    override suspend fun calendar(from: Long, to: Long) = emptyList<app.lyfra.core.data.entity.CalendarEventEntity>()
    override suspend fun usage(from: Long, to: Long) = emptyList<app.lyfra.core.data.entity.AppUsageHourlyEntity>()
    override suspend fun screenSessions(from: Long, to: Long) = emptyList<app.lyfra.core.data.entity.ScreenSessionEntity>()
    override suspend fun battery(from: Long) = emptyList<app.lyfra.core.data.entity.BatterySampleEntity>()
    override suspend fun notifications(from: Long, to: Long) = emptyList<app.lyfra.core.data.entity.NotificationEventEntity>()
    override suspend fun places() = emptyList<app.lyfra.core.data.entity.PlaceEntity>()
    override suspend fun calls(fromDate: String) = emptyList<app.lyfra.core.data.entity.CallDailyEntity>()
    override suspend fun stepsBetween(from: Long, to: Long): Long? = null
    override fun foregroundApp(): String? = null
}
