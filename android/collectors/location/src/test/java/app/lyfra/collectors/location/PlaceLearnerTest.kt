package app.lyfra.collectors.location

import app.lyfra.core.data.entity.LocationSampleEntity
import app.lyfra.core.model.LyfraTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaceLearnerTest {
    private val H = 3_600_000L
    private val home = 15.4909 to 77.8278   // sample coordinates
    private val office = 15.5150 to 77.8500 // ~3.5 km away

    private fun fix(ts: Long, p: Pair<Double, Double>) = LocationSampleEntity(ts, p.first, p.second, 50f, null)

    @Test fun learnsHomeAndOfficeAndSplitsTheDay() {
        val days = (1..10).map { LyfraTime.dayStartOf("2026-11-%02d".format(15 + it)) }  // 16–25 Nov
        val samples = days.flatMap { d ->
            val wd = java.time.LocalDate.parse(LyfraTime.localDate(d)).dayOfWeek.value <= 5
            (0 until 48).map { i ->
                val t = d + i * 30 * 60_000L
                val h = i / 2
                fix(t, if (wd && h in 10..17) office else home)
            }
        }
        val p = PlaceLearner.learn(samples)
        assertEquals("home", PlaceLearner.labelOf(p, home.first, home.second))
        assertEquals("office", PlaceLearner.labelOf(p, office.first, office.second))
        val mon = "2026-11-23"
        val d = PlaceLearner.daily(p, samples, listOf(mon), LyfraTime.dayStartOf("2026-11-26"))[0]
        assertEquals(8 * 60, d.officeMin)
        assertTrue(d.officeDay)
        assertTrue("two trips of ~3.5 km", d.km in 6.0..8.0)
    }

    @Test fun quietNightAtHomeCountsAsHome_andNamedPlacesWin() {
        // Evenings only: fixes at 21:30 and 07:30 on 5 nights, nothing in between (Doze). Daytime at the office.
        val days = (1..5).map { LyfraTime.dayStartOf("2026-11-%02d".format(23 + it)) }  // 24–28 Nov (Tue–Sat)
        val samples = days.flatMap { d -> listOf(fix(d + 7 * H + 30 * 60_000L, home), fix(d + 12 * H, office), fix(d + 21 * H + 30 * 60_000L, home)) }
        val p = PlaceLearner.learn(samples)
        assertEquals("home", PlaceLearner.labelOf(p, home.first, home.second))
        val day = "2026-11-26"
        val d = PlaceLearner.daily(p, samples, listOf(day), LyfraTime.dayStartOf("2026-11-29"))[0]
        // 00:00–07:30 (stayed since last night's 21:30 fix), 07:30–09:30 (a fix holds 2 h before the office fix)
        // and 21:30–24:00: 12 h at home, where it used to be 2 h + "no fix".
        assertEquals(12 * 60, d.homeMin)
        // A drive between two home fixes breaks the stay.
        val drive = listOf(LyfraTime.dayStartOf(day) + 2 * H to LyfraTime.dayStartOf(day) + 3 * H)
        val d2 = PlaceLearner.daily(p, samples, listOf(day), LyfraTime.dayStartOf("2026-11-29"), drive)[0]
        assertTrue(d2.homeMin < 12 * 60)
        // A named place wins over a learned one.
        val named = PlaceLearner.learn(samples, named = listOf(NamedPlaces.Place("gym", office.first, office.second, 40f, 0)))
        assertEquals("gym", PlaceLearner.labelOf(named, office.first, office.second))
    }

    @Test fun distance() {
        assertEquals(3_500.0, PlaceLearner.distanceM(home.first, home.second, office.first, office.second), 300.0)
    }

    @Test fun areaIsDistanceAndDirectionFromHome() {
        val h = PlaceLearner.Cluster(home.first, home.second, 10, 10, 0)
        val p = PlaceLearner.Places(h, null, listOf(h))
        assertEquals("within 1 km of home", PlaceLearner.area(p, home.first + 0.003, home.second))
        // ~12 km due north → rounds to 10 km (nearest 5 above 10 km)
        assertEquals("about 10 km N of home", PlaceLearner.area(p, home.first + 0.108, home.second))
        assertEquals("about 5 km NE of home", PlaceLearner.area(p, office.first + 0.006, office.second + 0.006))
        assertEquals(null, PlaceLearner.area(PlaceLearner.Places(null, null, emptyList()), 1.0, 1.0))
    }

    @Test fun staysMergeConsecutiveFixesAtTheSameSpot() {
        val h = PlaceLearner.Cluster(home.first, home.second, 10, 10, 0)
        val p = PlaceLearner.Places(h, null, listOf(h))
        val t = LyfraTime.dayStartOf("2026-12-01")
        val st = PlaceLearner.stays(p, listOf(fix(t, home), fix(t + H / 2, home), fix(t + H, office), fix(t + 2 * H, home)))
        assertEquals(3, st.size)
        assertEquals("home", st[0].spot.label); assertEquals(t + H / 2, st[0].end)
        assertEquals("elsewhere", st[1].spot.label); assertEquals("about 4 km NE of home", st[1].spot.area)
    }

    @Test fun swappedLabelsStaySwapped_andDriftCountsAsSamePlace() {
        // Learned office is really the gym: the user saves "gym" there and "office" somewhere else.
        val days = (1..10).map { LyfraTime.dayStartOf("2026-11-%02d".format(15 + it)) }
        val samples = days.flatMap { d ->
            val wd = java.time.LocalDate.parse(LyfraTime.localDate(d)).dayOfWeek.value <= 5
            (0 until 48).map { i -> fix(d + i * 30 * 60_000L, if (wd && i / 2 in 10..17) office else home) }
        }
        val elsewhere = 15.5300 to 77.8700
        val named = listOf(NamedPlaces.Place("gym", office.first, office.second, 40f, 0), NamedPlaces.Place("office", elsewhere.first, elsewhere.second, 40f, 0))
        val p = PlaceLearner.learn(samples, named = named)
        assertEquals("gym", PlaceLearner.labelOf(p, office.first, office.second))
        // ~50 m of drift from the saved gym is still the gym.
        assertEquals("gym", PlaceLearner.labelOf(p, office.first + 0.00045, office.second))
        assertEquals("office", PlaceLearner.labelOf(p, elsewhere.first, elsewhere.second))
        assertEquals(office, PlaceLearner.spotOf(p, "gym"))
    }

    @Test fun spotAtTakesTheMedianFixAroundThatTime() {
        val t = LyfraTime.dayStartOf("2026-12-11") + 18 * H
        val s = listOf(fix(t - 20 * 60_000L, office), fix(t, office), fix(t + 10 * 60_000L, office.first + 0.0002 to office.second), fix(t + 3 * H, home))
        val (lat, lon, _) = PlaceLearner.spotAt(s, t)!!
        assertTrue(PlaceLearner.distanceM(lat, lon, office.first, office.second) < 30)
        assertEquals(null, PlaceLearner.spotAt(s, t + 10 * H))
    }

    @Test fun gymNeedsTwoDaysNearHome_notOneWorkoutOnATrip() {
        val gymSpot = 15.4990 to 77.8350      // ~1.2 km from home
        val trip = 15.8000 to 77.6000         // ~40 km away
        val days = (1..6).map { LyfraTime.dayStartOf("2026-12-%02d".format(it)) }
        val samples = days.flatMap { d -> (0 until 8).map { fix(d + 22 * H + it * 10 * 60_000L, home) } } +
            // Trained at the real gym on two days, one fix each.
            listOf(fix(days[0] + 7 * H, gymSpot), fix(days[2] + 7 * H, gymSpot)) +
            // One long session on a trip, many fixes on one day.
            (0 until 6).map { fix(days[4] + 16 * H + it * 10 * 60_000L, trip) }
        val workouts = listOf(days[0] + 7 * H - 600_000L to days[0] + 8 * H, days[2] + 7 * H - 600_000L to days[2] + 8 * H,
            days[4] + 16 * H to days[4] + 17 * H)
        val p = PlaceLearner.learn(samples, workouts)
        assertEquals("gym", PlaceLearner.labelOf(p, gymSpot.first, gymSpot.second))
        assertEquals("elsewhere", PlaceLearner.labelOf(p, trip.first, trip.second))
    }
}
