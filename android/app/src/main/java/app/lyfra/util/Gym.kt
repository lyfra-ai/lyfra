package app.lyfra.util

import android.content.Context
import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.data.entity.WorkoutLogEntity
import app.lyfra.core.model.LyfraTime
import app.lyfra.insights.GymPlanner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/**
 * Today's gym session. Claude sets it (set_today_session) from the user's real week; the app never picks one on
 * its own unless the user turns the automatic suggestion on. Ticking exercises off logs them as a workout.
 */
object Gym {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("lyfra_gym", Context.MODE_PRIVATE)
    fun split(ctx: Context): List<GymPlanner.SplitDay> = GymPlanner.splitFromJson(prefs(ctx).getString("split", null))
    fun setSplit(ctx: Context, days: List<GymPlanner.SplitDay>) = prefs(ctx).edit().putString("split", GymPlanner.splitToJson(days)).apply()

    /** Off by default: no automatic pick (longest-rested / rotation) unless the user asks for one. */
    fun autoSuggest(ctx: Context) = prefs(ctx).getBoolean("auto_suggest", false)
    fun setAutoSuggest(ctx: Context, on: Boolean) { prefs(ctx).edit().putBoolean("auto_suggest", on).apply(); bump() }

    /** Bumps whenever today's session changes, so screens and the widget redraw. */
    private val _changes = MutableStateFlow(0)
    val changes: StateFlow<Int> = _changes
    private fun bump() { _changes.value++ }

    data class Exercise(
        val name: String, val muscle: String?, val sets: Int?, val reps: String?, val weightKg: Double?, val note: String?,
        val done: Boolean = false, val doneWeightKg: Double? = null, val doneReps: String? = null,
        /** Per-set weights when they changed (drop sets count as their own sets), and what the user said (plate numbers, cues). */
        val doneWeights: List<Double>? = null, val doneNote: String? = null,
    ) {
        /** "4×8 · 60 kg · knees ≤90°" */
        val detail: String get() = listOfNotNull(
            if (sets != null && reps != null) "$sets×$reps" else sets?.let { "$it sets" } ?: reps?.let { "$it reps" },
            (doneWeightKg ?: weightKg)?.let { if (it == 0.0) "bodyweight" else "${fmt(it)} kg" },
            note,
        ).joinToString(" · ")
        fun toJson(): JSONObject = JSONObject().put("name", name).put("muscle", muscle ?: JSONObject.NULL).put("sets", sets ?: JSONObject.NULL)
            .put("reps", reps ?: JSONObject.NULL).put("weight_kg", weightKg ?: JSONObject.NULL).put("note", note ?: JSONObject.NULL)
            .put("done", done).put("done_weight_kg", doneWeightKg ?: JSONObject.NULL).put("done_reps", doneReps ?: JSONObject.NULL)
            .put("done_weights", doneWeights?.let { JSONArray(it) } ?: JSONObject.NULL).put("done_note", doneNote ?: JSONObject.NULL)
    }

    data class Session(
        val date: String, val name: String, val muscles: List<String>, val intensity: String?, val note: String?,
        val exercises: List<Exercise>, val setAt: Long,
        /** Claude (or the user) closed the session: it leaves the widget even if some exercises were skipped. */
        val finished: Boolean = false, val doneNote: String? = null,
    ) {
        val doneCount get() = exercises.count { it.done }
        val allDone get() = exercises.isNotEmpty() && exercises.all { it.done }
        /** Done for the day: closed, or every exercise ticked. */
        val over get() = finished || allDone
        val headline: String get() = name + (intensity?.let { " · $it" } ?: "") +
            (if (exercises.isNotEmpty()) " · $doneCount/${exercises.size} done" else "")
        val workoutId get() = "w-session-$date"
        fun toJson(): JSONObject = JSONObject().put("date", date).put("name", name).put("muscles", JSONArray(muscles))
            .put("intensity", intensity ?: JSONObject.NULL).put("note", note ?: JSONObject.NULL).put("set_at", setAt)
            .put("exercises", JSONArray().apply { exercises.forEach { put(it.toJson()) } })
            .put("finished", finished).put("done_note", doneNote ?: JSONObject.NULL)
            .put("done", doneCount).put("logged_as", if (doneCount > 0) workoutId else JSONObject.NULL)
    }

    private fun fmt(d: Double) = if (d % 1.0 == 0.0) d.toLong().toString() else "%.1f".format(d)
    private fun JSONObject.s(k: String) = if (!has(k) || isNull(k)) null else optString(k).trim().ifEmpty { null }
    private fun JSONObject.d(k: String) = if (!has(k) || isNull(k)) null else optDouble(k).takeIf { !it.isNaN() }
    private fun JSONObject.i(k: String) = if (!has(k) || isNull(k)) null else optInt(k)

    fun parse(o: JSONObject): Session {
        val ms = o.optJSONArray("muscles")
        val ex = o.optJSONArray("exercises")
        return Session(
            date = o.s("date") ?: today(), name = (o.s("name") ?: "Workout").take(60),
            muscles = ms?.let { a -> (0 until a.length()).map { a.getString(it).trim().lowercase() } } ?: emptyList(),
            intensity = o.s("intensity")?.take(20), note = o.s("note")?.take(300), setAt = o.optLong("set_at", System.currentTimeMillis()),
            finished = o.optBoolean("finished"), doneNote = o.s("done_note")?.take(300),
            exercises = ex?.let { a -> (0 until a.length()).map { a.getJSONObject(it) }.map { e ->
                Exercise(e.s("name")?.take(60) ?: "Exercise", e.s("muscle")?.lowercase(), e.i("sets"), e.s("reps")?.take(20), e.d("weight_kg"),
                    e.s("note")?.take(120), e.optBoolean("done"), e.d("done_weight_kg"), e.s("done_reps")?.take(60),
                    e.optJSONArray("done_weights")?.let { w -> (0 until w.length()).map { w.getDouble(it) } }, e.s("done_note")?.take(200))
            } } ?: emptyList(),
        )
    }

    private fun today() = LocalDate.now(LyfraTime.ZONE).toString()

    /** The session Claude set for today, or null. */
    fun session(ctx: Context): Session? = runCatching {
        parse(JSONObject(prefs(ctx).getString("session", null) ?: return null)).takeIf { it.date == today() }
    }.getOrNull()

    private fun save(ctx: Context, s: Session?) {
        prefs(ctx).edit().apply { if (s == null) remove("session") else putString("session", s.toJson().toString()) }.apply()
        bump()
    }

    /** Claude sets (or replaces) a day's session. Ticks carry over for exercises with the same name. */
    fun setSession(ctx: Context, s: Session): Session {
        val old = session(ctx)?.takeIf { it.date == s.date }
        val merged = s.copy(exercises = s.exercises.map { e -> old?.exercises?.firstOrNull { it.name.equals(e.name, true) && it.done }
            ?.let { e.copy(done = true, doneWeightKg = it.doneWeightKg, doneReps = it.doneReps, doneWeights = it.doneWeights, doneNote = it.doneNote) } ?: e })
        save(ctx, merged)
        return merged
    }

    fun clearSession(ctx: Context) = save(ctx, null)

    /** Tick an exercise on or off (optionally with what was actually lifted) and keep the workout log in step. */
    suspend fun tick(ctx: Context, db: LyfraDatabase, sync: app.lyfra.sync.RelaySync?, index: Int, done: Boolean, weightKg: Double? = null, reps: String? = null) {
        val s = session(ctx) ?: return
        val e = s.exercises.getOrNull(index) ?: return
        val upd = s.copy(exercises = s.exercises.toMutableList().also {
            it[index] = e.copy(done = done, doneWeightKg = if (done) weightKg ?: e.doneWeightKg else null, doneReps = if (done) reps ?: e.doneReps else null)
        })
        save(ctx, upd)
        logWorkout(db, sync, upd)
        app.lyfra.widget.MessageWidget.refresh(ctx)
    }

    /**
     * Claude records what the user did (from chat): tick exercises by name with the actual sets, reps and kg.
     * A name not in the plan is a substitution: it replaces [swapFor] (or is added) and counts as done.
     */
    data class Tick(val name: String, val done: Boolean = true, val sets: Int? = null, val reps: String? = null, val weightKg: Double? = null, val swapFor: String? = null, val muscle: String? = null,
                    val weights: List<Double>? = null, val note: String? = null)

    suspend fun tickMany(ctx: Context, db: LyfraDatabase, sync: app.lyfra.sync.RelaySync?, ticks: List<Tick>, allDone: Boolean = false,
                         finish: Boolean? = null, doneNote: String? = null): Session? {
        var s = session(ctx) ?: return null
        val ex = s.exercises.toMutableList()
        fun find(n: String) = ex.indexOfFirst { it.name.equals(n, true) }.takeIf { it >= 0 }
            ?: ex.indexOfFirst { it.name.contains(n, true) || n.contains(it.name, true) }.takeIf { it >= 0 }
        for (t in ticks) {
            val i = find(t.name)
            if (i != null) {
                val e = ex[i]
                ex[i] = e.copy(done = t.done, sets = t.sets ?: e.sets, doneWeightKg = if (t.done) t.weightKg ?: t.weights?.lastOrNull() ?: e.doneWeightKg else null,
                    doneReps = if (t.done) t.reps ?: e.doneReps else null, doneWeights = if (t.done) t.weights ?: e.doneWeights else null,
                    doneNote = if (t.done) t.note ?: e.doneNote else null)
            } else {
                val new = Exercise(t.name.take(60), t.muscle?.lowercase(), t.sets, t.reps, t.weightKg, t.swapFor?.let { "instead of $it" }, done = t.done,
                    doneWeightKg = t.weightKg ?: t.weights?.lastOrNull(), doneReps = t.reps, doneWeights = t.weights, doneNote = t.note)
                val j = t.swapFor?.let { find(it) }
                if (j != null) ex[j] = new.copy(muscle = new.muscle ?: ex[j].muscle) else ex += new
            }
        }
        if (allDone) ex.indices.forEach { if (!ex[it].done) ex[it] = ex[it].copy(done = true) }
        s = s.copy(exercises = ex, finished = finish ?: s.finished, doneNote = doneNote ?: s.doneNote)
        save(ctx, s)
        logWorkout(db, sync, s)
        app.lyfra.widget.MessageWidget.refresh(ctx)
        return s
    }

    /** The ticked exercises as one workout (stable id per day, so Claude's get_workouts sees it once). */
    private suspend fun logWorkout(db: LyfraDatabase, sync: app.lyfra.sync.RelaySync?, s: Session) {
        val done = s.exercises.filter { it.done }
        val now = System.currentTimeMillis()
        val ex = JSONArray().apply {
            done.forEach { e ->
                val told = e.doneReps ?: e.reps
                val reps = told?.let { repsPerSet(it) }.orEmpty()
                val w = e.doneWeights?.takeIf { it.isNotEmpty() }
                val sets = maxOf(reps.size, w?.size ?: 0).takeIf { reps.size > 1 || (w?.size ?: 0) > 1 } ?: e.sets
                put(JSONObject().put("name", e.name).put("muscle", e.muscle ?: s.muscles.firstOrNull() ?: JSONObject.NULL)
                    .apply {
                        sets?.let { put("sets", it) }
                        when { reps.size > 1 -> put("reps", JSONArray(reps)); reps.size == 1 -> put("reps", reps[0]) }
                        if (w != null && w.size > 1) put("weight_kg", JSONArray(w)) else (w?.firstOrNull() ?: e.doneWeightKg ?: e.weightKg)?.let { put("weight_kg", it) }
                        val note = listOfNotNull(e.doneNote, told?.takeIf { it.contains('+') }?.let { "reps as told: $it" }).joinToString("; ")
                        if (note.isNotEmpty()) put("notes", note.take(200))
                    })
            }
        }
        val existing = db.plans().workoutsFrom(s.date).firstOrNull { it.id == s.workoutId }
        val row = WorkoutLogEntity(
            id = s.workoutId, ts = existing?.ts ?: now, localDate = s.date, title = s.name, exercisesJson = ex.toString(),
            felt = existing?.felt, feltText = existing?.feltText, durationMin = existing?.durationMin,
            notes = listOfNotNull("Ticked off (${done.size}/${s.exercises.size})" + if (s.finished) ", finished" else "", s.doneNote).joinToString(" · "), deleted = done.isEmpty(), updatedAt = now,
        )
        db.plans().upsertWorkouts(listOf(row))
        sync?.pushToMirror("workout_log", listOf(JSONObject().put("id", row.id).put("ts", row.ts).put("local_date", row.localDate).put("title", row.title)
            .put("exercises_json", row.exercisesJson).put("felt", row.felt ?: JSONObject.NULL).put("felt_text", row.feltText ?: JSONObject.NULL)
            .put("duration_min", row.durationMin ?: JSONObject.NULL).put("notes", row.notes).put("deleted", if (row.deleted) 1 else 0).put("updated_at", now)))
    }

    /** "14,14,12" → [14,14,12]; a drop set "7+12" counts as two sets → [7,12]. A range "8-10" keeps the first number. */
    fun repsPerSet(told: String): List<Int> = told.split(',', '/', ';').flatMap { part ->
        if (part.contains('+')) part.split('+').mapNotNull { Regex("\\d+").find(it)?.value?.toIntOrNull() }
        else listOfNotNull(Regex("\\d+").find(part)?.value?.toIntOrNull())
    }.filter { it in 1..500 }

    private suspend fun sessions(db: LyfraDatabase, from: LocalDate) = db.plans().workoutsFrom(from.toString()).filter { !it.deleted }.map { w ->
        val muscles = runCatching {
            val a = JSONArray(w.exercisesJson)
            (0 until a.length()).mapNotNull { a.getJSONObject(it).optString("muscle").ifBlank { null } }.toSet()
        }.getOrDefault(emptySet())
        GymPlanner.Session(w.localDate, w.title, muscles)
    }

    /** The app's own pick (rotation / longest rested). Only shown when the user turned the automatic suggestion on. */
    suspend fun plan(ctx: Context, db: LyfraDatabase): GymPlanner.Plan? {
        val today = LocalDate.now(LyfraTime.ZONE)
        val sessions = sessions(db, today.minusDays(42))
        val split = split(ctx)
        if (sessions.isEmpty() && split.isEmpty()) return null
        val rec = db.plans().recoveryFrom(today.toString()).firstOrNull { it.localDate == today.toString() }
        return GymPlanner.plan(today, split, sessions, rec?.score, rec?.debt7dMin)
    }

    /** What Claude sees: the session it set, the last two weeks, recovery and long-untrained groups; the app's pick only if turned on. */
    suspend fun planJson(ctx: Context, db: LyfraDatabase): JSONObject {
        val today = LocalDate.now(LyfraTime.ZONE)
        val p = plan(ctx, db)
        val rec = db.plans().recoveryFrom(today.toString()).firstOrNull { it.localDate == today.toString() }
        return JSONObject()
            .put("today_session", session(ctx)?.toJson() ?: JSONObject.NULL)
            .put("auto_suggest", autoSuggest(ctx))
            .put("suggestion", if (autoSuggest(ctx)) p?.toJson() ?: JSONObject.NULL else JSONObject.NULL)
            .put("trained_today", p?.doneToday == true)
            .put("recovery_score", rec?.score ?: JSONObject.NULL)
            .put("overdue", JSONArray().apply { p?.overdue?.forEach { (m, d) -> put(JSONObject().put("muscle", m).put("days_since", d)) } })
            .put("split", JSONArray(split(ctx).map { it.name }))
            .put("last_14_days", JSONArray().apply {
                sessions(db, today.minusDays(14)).sortedBy { it.date }.forEach { put(JSONObject().put("date", it.date).put("title", it.title).put("muscles", JSONArray(it.muscles.toList()))) }
            })
    }
}
