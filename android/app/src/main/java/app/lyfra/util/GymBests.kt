package app.lyfra.util

import org.json.JSONArray
import org.json.JSONObject

/**
 * Gym personal bests from logged workouts (same rules as the relay's get_personal_bests):
 * heaviest set (same weight → more reps wins), most reps in a set for bodyweight work, best session volume.
 * Only real logged sets; no 1RM estimates.
 */
object GymBests {
    data class Workout(val date: String, val ts: Long, val exercisesJson: String)
    data class SetDone(val kg: Double, val reps: Int)
    data class Record(val exercise: String, val date: String, val what: String)

    private fun nums(o: JSONObject, k: String): List<Double> = when (val v = o.opt(k)) {
        is JSONArray -> (0 until v.length()).mapNotNull { v.optString(it).toDoubleOrNull() }
        is Number -> listOf(v.toDouble())
        is String -> listOfNotNull(v.toDoubleOrNull())
        else -> emptyList()
    }

    /** Each set as kg × reps: arrays line up by set; a single value applies to every set. */
    fun sets(e: JSONObject): List<SetDone> {
        val r = nums(e, "reps"); val w = if (isPlate(e)) nums(e, "plate") else nums(e, "weight_kg")
        if (r.isEmpty()) return emptyList()
        val n = (if (e.has("sets") && !e.isNull("sets")) e.optInt("sets") else maxOf(r.size, w.size, 1)).coerceIn(1, 50)
        return (0 until n).map { i -> SetDone(w.getOrNull(i) ?: w.lastOrNull() ?: 0.0, (r.getOrNull(i) ?: r.last()).toInt()) }.filter { it.reps > 0 }
    }

    /** Stack machines logged by plate number: the plate is the load, compared only with other plate sets. */
    fun isPlate(e: JSONObject) = nums(e, "weight_kg").none { it > 0 } && nums(e, "plate").isNotEmpty()

    private fun kg(x: Double) = if (x % 1.0 == 0.0) x.toInt().toString() else "%.1f".format(x)

    /** A session-volume best, said as what was lifted ("3 × 15 at 40 kg"), never as the summed kilos, which read like a weight. */
    private fun volumeText(s: List<SetDone>): String {
        val same = s.all { it.kg == s[0].kg && it.reps == s[0].reps }
        val top = s.maxBy { it.kg }
        return (if (same) "${s.size} × ${s[0].reps} at ${kg(s[0].kg)} kg" else "${s.size} sets up to ${kg(top.kg)} kg × ${top.reps}") + ", your most work in one session"
    }

    /** Every time a best was beaten (not counting an exercise's first session), oldest first. */
    fun records(workouts: List<Workout>): List<Record> {
        data class B(var heavy: SetDone? = null, var reps: Int = 0, var vol: Double = 0.0, var sessions: Int = 0, var plate: Boolean? = null)
        val by = HashMap<String, B>()
        val out = mutableListOf<Record>()
        for (w in workouts.sortedBy { it.ts }) {
            val list = runCatching { JSONArray(w.exercisesJson) }.getOrNull() ?: continue
            for (i in 0 until list.length()) {
                val e = list.optJSONObject(i) ?: continue
                val name = e.optString("name").trim().ifEmpty { continue }
                val s = sets(e).ifEmpty { continue }
                val b = by.getOrPut(name.lowercase()) { B() }
                val plate = isPlate(e)
                if (b.plate != null && b.plate != plate) continue // switched between kg and plates: don't compare
                b.plate = plate
                val first = b.sessions == 0
                b.sessions++
                val top = s.reduce { a, x -> if (x.kg > a.kg || (x.kg == a.kg && x.reps > a.reps)) x else a }
                val vol = if (plate) 0.0 else s.sumOf { it.kg * it.reps }
                val h = b.heavy
                if (top.kg > 0 && (h == null || top.kg > h.kg || (top.kg == h.kg && top.reps > h.reps))) {
                    if (!first) out += Record(name, w.date, (if (plate) "plate ${kg(top.kg)}" else "${kg(top.kg)} kg") + " × ${top.reps}")
                    b.heavy = top
                }
                if (top.kg == 0.0) {
                    val mr = s.maxOf { it.reps }
                    if (mr > b.reps) { if (!first && b.reps > 0) out += Record(name, w.date, "$mr reps"); b.reps = mr }
                }
                if (vol > b.vol) { if (!first) out += Record(name, w.date, volumeText(s)); b.vol = vol }
            }
        }
        return out
    }

    /** Bests beaten on [date], one line per exercise (heaviest set first). */
    fun onDay(workouts: List<Workout>, date: String): List<Record> =
        records(workouts).filter { it.date == date }.groupBy { it.exercise.lowercase() }.map { (_, l) -> l.first() }
}
