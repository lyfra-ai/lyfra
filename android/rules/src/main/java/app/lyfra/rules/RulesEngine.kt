package app.lyfra.rules

import android.content.SharedPreferences
import android.util.Log
import androidx.core.content.edit
import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.data.entity.InsightEntity
import app.lyfra.core.data.entity.RuleStateEntity
import app.lyfra.core.data.entity.TxnEntity
import app.lyfra.core.model.LyfraTime
import app.lyfra.insights.LifeData
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Posts a nudge as a notification. Implemented in the app module. */
fun interface Notifier { fun post(insightId: Long, ruleId: String, nudge: Nudge) }

/**
 * Evaluates rules when their trigger fires and applies the global guards (spec 6):
 * quiet hours, max nudges per day, per-rule cooldown, snooze/never, auto-mute after
 * being ignored 5 times in a row. Every fired nudge is logged as an Insight row.
 */
class RulesEngine(
    private val db: LyfraDatabase,
    private val data: LifeData,
    private val notifier: Notifier,
    private val prefs: SharedPreferences,
    val rules: List<Rule> = MvpRules.all,
) {
    private val lock = Mutex()
    private val dao = db.insights()

    var quietStart: Int  // minutes after midnight
        get() = prefs.getInt("quiet_start", 22 * 60 + 30)
        set(v) = prefs.edit { putInt("quiet_start", v) }
    var quietEnd: Int
        get() = prefs.getInt("quiet_end", 7 * 60)
        set(v) = prefs.edit { putInt("quiet_end", v) }
    var maxPerDay: Int
        get() = prefs.getInt("max_nudges", 6)
        set(v) = prefs.edit { putInt("max_nudges", v) }
    /** ISO day numbers (1 = Monday) that are office days; others are WFH. */
    var officeDays: Set<Int>
        get() = prefs.getStringSet("office_days", emptySet())!!.mapNotNull { it.toIntOrNull() }.toSet()
        set(v) = prefs.edit { putStringSet("office_days", v.map { it.toString() }.toSet()) }

    suspend fun stateOf(rule: Rule): RuleStateEntity =
        dao.state(rule.id) ?: RuleStateEntity(rule.id, rule.defaultEnabled, null, null, 0, rule.defaultThreshold, false)

    suspend fun setEnabled(rule: Rule, on: Boolean) = dao.upsertState(stateOf(rule).copy(enabled = on, autoMuted = false, ignoreStreak = 0))
    suspend fun setThreshold(rule: Rule, v: Double) = dao.upsertState(stateOf(rule).copy(threshold = v))

    fun inQuietHours(now: Long): Boolean {
        val m = LyfraTime.hourOfDay(now) * 60 + ((now - LyfraTime.hourStart(now)) / 60_000).toInt()
        return if (quietStart > quietEnd) m >= quietStart || m < quietEnd else m in quietStart until quietEnd
    }

    /** @return the nudges that fired (for logging/tests). */
    suspend fun run(trigger: Trigger, txn: TxnEntity? = null, now: Long = System.currentTimeMillis()): List<Pair<Rule, Nudge>> = lock.withLock {
        val fired = mutableListOf<Pair<Rule, Nudge>>()
        val date = LyfraTime.localDate(now)
        for (rule in rules.filter { trigger in it.triggers }) {
            val st = stateOf(rule)
            if (!st.enabled || st.autoMuted) continue
            val until = st.cooldownUntil
            if (until != null && now < until) continue
            val last = st.lastFired
            if (last != null && now - last < rule.cooldownMs) continue
            if (!rule.quietExempt && inQuietHours(now)) continue
            if (dao.notifiedOn(date) >= maxPerDay) break
            val nudge = try {
                rule.evaluate(RuleContext(now, trigger, data, st.threshold ?: rule.defaultThreshold, txn, officeDays))
            } catch (e: Exception) {
                Log.w(TAG, "Rule ${rule.id} failed", e); null
            } ?: continue
            val id = dao.insert(
                InsightEntity(
                    ts = now, localDate = date, ruleId = rule.id, title = nudge.title, body = nudge.body,
                    dataJson = nudge.data.entries.joinToString(",", "{", "}") { "\"${it.key}\":\"${it.value.replace("\"", "'")}\"" },
                    userAction = null,
                ),
            )
            dao.upsertState(st.copy(lastFired = now))
            notifier.post(id, rule.id, nudge)
            fired += rule to nudge
            Log.i(TAG, "Fired ${rule.id}") // not the text: logs are readable over adb / bug reports
        }
        fired
    }

    /** Feedback from the notification (tap / swipe away / snooze / never). */
    suspend fun feedback(insightId: Long, action: String) = lock.withLock {
        val insight = dao.get(insightId) ?: return@withLock
        dao.setAction(insightId, action)
        val rule = rules.firstOrNull { it.id == insight.ruleId } ?: return@withLock
        val st = stateOf(rule)
        val now = System.currentTimeMillis()
        dao.upsertState(
            when (action) {
                "tapped" -> st.copy(ignoreStreak = 0)
                "dismissed" -> (st.ignoreStreak + 1).let { s -> st.copy(ignoreStreak = s, autoMuted = s >= AUTO_MUTE_AFTER) }
                "snoozed" -> st.copy(cooldownUntil = now + 7 * 24 * 3_600_000L, ignoreStreak = 0)
                "never" -> st.copy(enabled = false)
                else -> st
            },
        )
    }

    companion object {
        const val TAG = "Lyfra/Rules"
        const val AUTO_MUTE_AFTER = 5
    }
}
