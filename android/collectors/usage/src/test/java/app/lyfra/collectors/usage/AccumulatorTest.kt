package app.lyfra.collectors.usage

import app.lyfra.core.model.LyfraTime
import org.junit.Assert.assertEquals
import org.junit.Test

class AccumulatorTest {
    private val day = LyfraTime.dayStartOf("2026-11-30")
    private val h = 3_600_000L
    private val m = 60_000L
    private val IG = "com.instagram.android"
    private val MAIN = "com.instagram.mainactivity.InstagramMainActivity"

    @Test fun splitsAcrossHoursAndCountsLaunches() {
        val a = UsageCollector.Accumulator(day)
        a.screenOn(day + 9 * h + 29 * m); a.unlocked(day + 9 * h + 29 * m)
        a.resumed(IG, MAIN, day + 10 * h - 30 * m)
        a.resumed("yt", "Watch", day + 10 * h + 20 * m) // new app on top
        a.paused(IG, MAIN, day + 10 * h + 20 * m)
        a.screenOff(day + 10 * h + 30 * m)
        a.finish(day + 12 * h)
        assertEquals(30 * 60L, a.seconds[day + 9 * h to IG])
        assertEquals(20 * 60L, a.seconds[day + 10 * h to IG])
        assertEquals(10 * 60L, a.seconds[day + 10 * h to "yt"])
        assertEquals(1, a.launches[day + 9 * h to IG])
        assertEquals(1, a.sessions.size)
        assertEquals(1, a.sessions[0].unlocks)
    }

    /** The bug Digital Wellbeing exposed: the new instance resumes before the old one pauses. */
    @Test fun stackedInstancesOfSameActivityKeepCounting() {
        val a = UsageCollector.Accumulator(day)
        a.screenOn(day + 10 * h)
        a.resumed(IG, MAIN, day + 10 * h)
        a.resumed(IG, MAIN, day + 10 * h + 5 * m)  // reel opens a second instance
        a.paused(IG, MAIN, day + 10 * h + 5 * m)    // first instance pauses afterwards
        a.screenOff(day + 10 * h + 40 * m)
        assertEquals(40 * 60L, a.seconds[day + 10 * h to IG])
        assertEquals(1, a.launches[day + 10 * h to IG]) // still one launch
    }

    @Test fun quickHopsAreNotNewLaunches() {
        val a = UsageCollector.Accumulator(day)
        a.screenOn(day + 10 * h)
        a.resumed(IG, MAIN, day + 10 * h)
        a.resumed("shade", "Shade", day + 10 * h + m); a.paused(IG, MAIN, day + 10 * h + m)       // pull down the shade
        a.resumed(IG, MAIN, day + 10 * h + m + 10_000); a.paused("shade", "Shade", day + 10 * h + m + 10_000) // back 10 s later
        a.resumed("wa", "Chat", day + 10 * h + 5 * m); a.paused(IG, MAIN, day + 10 * h + 5 * m)
        a.resumed(IG, MAIN, day + 10 * h + 15 * m); a.paused("wa", "Chat", day + 10 * h + 15 * m) // back after 10 min
        a.screenOff(day + 10 * h + 20 * m)
        assertEquals(2, a.launches[day + 10 * h to IG])
    }

    @Test fun screenOffStopsTheClockEvenIfAppStaysResumed() {
        val a = UsageCollector.Accumulator(day)
        a.screenOn(day + 8 * h)
        a.resumed(IG, MAIN, day + 8 * h)
        a.screenOff(day + 8 * h + 10 * m)
        a.screenOn(day + 9 * h)               // unlock straight back into Instagram, no new RESUMED
        a.screenOff(day + 9 * h + 5 * m)
        assertEquals(15 * 60L, (a.seconds[day + 8 * h to IG] ?: 0) + (a.seconds[day + 9 * h to IG] ?: 0))
    }

    @Test fun clipsToWindowStart() {
        val a = UsageCollector.Accumulator(day + 10 * h)
        a.screenOn(day + 9 * h + 30 * m)
        a.resumed("maps", "Main", day + 9 * h + 30 * m)
        a.screenOff(day + 10 * h + 10 * m)
        assertEquals(10 * 60L, a.seconds[day + 10 * h to "maps"])
        assertEquals(null, a.seconds[day + 9 * h to "maps"])
    }
}
