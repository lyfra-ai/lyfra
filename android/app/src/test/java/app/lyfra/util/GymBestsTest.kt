package app.lyfra.util

import org.junit.Assert.assertEquals
import org.junit.Test

class GymBestsTest {
    private fun w(d: String, ts: Long, j: String) = GymBests.Workout(d, ts, j)

    @Test fun newBestOnlyAfterFirstSession() {
        val ws = listOf(
            w("2026-12-01", 1, """[{"name":"Bench press","reps":[10,8],"weight_kg":[50,55]},{"name":"Pull-up","reps":[8,6]}]"""),
            w("2026-12-05", 2, """[{"name":"bench press","reps":[8,8],"weight_kg":55},{"name":"Pull-up","reps":[10]}]"""),
            w("2026-12-09", 3, """[{"name":"Bench Press","reps":[6],"weight_kg":60}]"""),
        )
        assertEquals(listOf("Pull-up: 10 reps"), GymBests.onDay(ws, "2026-12-05").map { "${it.exercise}: ${it.what}" })
        assertEquals(listOf("60 kg × 6"), GymBests.onDay(ws, "2026-12-09").map { it.what })
        assertEquals(emptyList<GymBests.Record>(), GymBests.onDay(ws, "2026-12-01"))
    }

    @Test fun setsFromStringRepsAndScalarWeight() {
        val s = GymBests.sets(org.json.JSONObject("""{"name":"x","sets":3,"reps":8,"weight_kg":40}"""))
        assertEquals(3, s.size); assertEquals(40.0, s[0].kg, 0.0)
    }

    @Test fun volumeBestIsSaidAsSetsAndWeightNotSummedKilos() {
        val ws = listOf(
            w("2026-12-01", 1, """[{"name":"Hip thrust","sets":3,"reps":12,"weight_kg":40}]"""),
            w("2026-12-08", 2, """[{"name":"Hip thrust","sets":3,"reps":15,"weight_kg":40}]"""),
        )
        // Same weight, more reps: the heaviest-set line comes first and names the real weight.
        assertEquals(listOf("40 kg × 15"), GymBests.onDay(ws, "2026-12-08").map { it.what })
        val all = GymBests.records(ws).map { it.what }
        assert(all.none { it.contains("1800") }) { all.toString() }
        assert("3 × 15 at 40 kg, your most work in one session" in all) { all.toString() }
    }
}
