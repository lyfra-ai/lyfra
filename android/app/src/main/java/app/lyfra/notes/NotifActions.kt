package app.lyfra.notes

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import app.lyfra.R
import app.lyfra.collectors.notifications.Kind
import app.lyfra.collectors.notifications.NotificationParsers
import app.lyfra.collectors.notifications.NotificationRegistry
import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.data.entity.TodoEntity
import app.lyfra.core.model.LyfraTime
import app.lyfra.reminders.Reminders
import app.lyfra.util.BillDue
import app.lyfra.util.BillMatch
import app.lyfra.util.Inbox
import app.lyfra.widget.MessageWidget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/**
 * What Lyfra does with other apps' notifications, beyond storing them. All on the phone:
 *  - a bill reminder ("₹12,450 due on 5 Dec") becomes a task due the day before, nagging until paid; a payment from the same app closes it
 *  - a food delivery asks "what did you eat?"; the answer goes to the Chat inbox for Claude to log
 *  - "out for delivery today" and flight/train updates show on the widget for the day
 *  - a chat message from someone on the keep-in-touch list is remembered; if it's still unopened a day later, a nudge
 *  - "a notification from app X" can trigger an automation
 * Each can be turned off in Settings → Notifications.
 */
object NotifActions {
    private const val TAG = "Lyfra/NotifActions"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("lyfra_notif_actions", Context.MODE_PRIVATE)

    enum class Feature(val key: String, val label: String) {
        BILLS("bills", "Bills become tasks"),
        FOOD("food", "Ask what I ate after a food delivery"),
        WIDGET("widget", "Deliveries and trips on the widget"),
        KEEP_IN_TOUCH("kit", "Nudge when someone I keep in touch with messages and I haven't opened it"),
    }
    fun on(ctx: Context, f: Feature) = prefs(ctx).getBoolean(f.key, true)
    fun set(ctx: Context, f: Feature, v: Boolean) = prefs(ctx).edit().putBoolean(f.key, v).apply()

    /** Called by the notification listener for every notification it stores (and for those it doesn't, for automations). */
    suspend fun onPosted(ctx: Context, db: LyfraDatabase, sync: app.lyfra.sync.RelaySync?, pkg: String, label: String?, title: String?, text: String?, ts: Long, key: String) {
        val kind = NotificationRegistry.kindOf(pkg)
        val appName = NotificationRegistry.known[pkg]?.name ?: label ?: pkg
        val p = NotificationParsers.parse(kind, appName, title, text) ?: return
        runCatching {
            when (p.type) {
                "BillReminder" -> if (on(ctx, Feature.BILLS)) billTask(ctx, db, sync, appName, p.fields["amount"], p.fields["due"], ts, p.fields["card"])
                "Payment" -> { closeBills(ctx, db, sync, appName, ts, p.fields["amount_paise"]?.toLongOrNull()); reconcileBills(ctx, db, sync, ts) }
                "OrderDelivered" -> {
                    clearLine(ctx, "deliv-$appName")
                    if (kind == Kind.FOOD && on(ctx, Feature.FOOD)) askFood(ctx, appName, p.fields["restaurant"], ts)
                }
                "OrderUpdate" -> if (p.fields["today"] == "1" && kind != Kind.FOOD && on(ctx, Feature.WIDGET))
                    putLine(ctx, "deliv-$appName", "delivery", "$appName: arriving today", LyfraTime.dayStart(ts) + 86_400_000L)
                "Travel" -> if (on(ctx, Feature.WIDGET)) {
                    val what = listOfNotNull(p.fields["number"]?.let { if (p.fields["mode"] == "train") "Train $it" else it } ?: appName,
                        p.fields["time"], title?.take(40)?.takeIf { p.fields["number"] == null }).joinToString(" · ")
                    putLine(ctx, "trip-${p.fields["number"] ?: appName}", if (p.fields["mode"] == "train") "train" else "travel", what, ts + 12 * 3_600_000L)
                }
                "MessageReceived" -> if (kind == Kind.CHAT && on(ctx, Feature.KEEP_IN_TOUCH)) rememberKit(ctx, db, appName, p.fields["sender"], ts, key)
            }
        }.onFailure { Log.w(TAG, "${p.type} from $appName failed", it) }
    }

    // ---------- bills ----------

    private fun slug(s: String) = s.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')

    suspend fun billTask(ctx: Context, db: LyfraDatabase, sync: app.lyfra.sync.RelaySync?, appName: String, amount: String?, dueText: String?, ts: Long, card: String? = null) {
        val today = LocalDate.parse(LyfraTime.localDate(ts))
        val due = BillDue.parse(dueText, today) ?: return // no date, no task: Claude still sees it in search_notifications
        if (due < today.minusDays(3)) return
        val id = "bill-${slug(appName)}-$due"
        if (db.plans().todo(id) != null) return // once per bill, even if the user deleted or finished it
        // An open task for the same app and amount (a reminder that repeats with a new wording) isn't duplicated.
        if (db.plans().allTodos().any { it.linkKind == "bill" && it.linkId == appName && it.status != "done" && !it.deleted && it.title.contains(amount ?: "\u0000") }) return
        // The same bill announced by another app (CRED, PhonePe, Paytm all remind about one card bill) isn't a second task,
        // also when the first one is already done or was deleted.
        val paise = BillMatch.paise(amount)
        if (db.plans().allTodos().any { it.linkKind == "bill" && BillMatch.sameBill(paise, card, due, BillMatch.paise(it.title), BillMatch.card(it.title), BillMatch.due(it.id)) }) return
        // Remind the day before at 10:00; if that's already past, in half an hour (or 09:00 tomorrow if it's late at night).
        var dueOn = maxOf(today, due.minusDays(1))
        var remind = "10:00"
        if (dueOn == today) {
            val t = java.time.Instant.ofEpochMilli(ts).atZone(LyfraTime.ZONE).toLocalTime().plusMinutes(30)
            when {
                t.hour >= 22 -> { dueOn = today.plusDays(1); remind = "09:00" }
                t.hour < 8 -> remind = "09:00"
                else -> remind = "%02d:%02d".format(java.util.Locale.ROOT, t.hour, t.minute - t.minute % 5)
            }
        }
        val dueLabel = if (dueText == "overdue") "overdue" else "due ${due.dayOfMonth} ${due.month.name.take(3).lowercase().replaceFirstChar(Char::uppercase)}"
        val now = System.currentTimeMillis()
        val t = TodoEntity(
            id = id, title = "Pay $appName bill" + (amount?.let { " ₹$it" } ?: "") + (card?.let { " · card $it" } ?: "") + " ($dueLabel)",
            description = "From a $appName notification at ${LyfraTime.clock(ts)}. Closes by itself when a payment from $appName, a payment of the same amount, or a payment to that card shows up.",
            status = "todo", dueDate = dueOn.toString(), priority = 1, remindAt = remind, tags = "bill", repeat = null, checklistJson = null,
            linkKind = "bill", linkId = appName, createdAt = now, completedAt = null, deleted = false, updatedAt = now,
            nagEveryMin = 60, maxSnoozes = 2,
        )
        if (sync != null) Todos.save(ctx, db, sync, t) else { db.plans().upsertTodos(listOf(t)); Todos.scheduleReminder(ctx, db, t) }
        Log.i(TAG, "Bill task $id")
    }

    private suspend fun closeBills(ctx: Context, db: LyfraDatabase, sync: app.lyfra.sync.RelaySync?, appName: String, ts: Long, paidPaise: Long? = null) {
        db.plans().allTodos().filter {
            it.linkKind == "bill" && it.status != "done" && !it.deleted && it.createdAt < ts &&
                (it.linkId == appName || (paidPaise != null && BillMatch.paise(it.title) == paidPaise))
        }.forEach { t ->
            val done = t.copy(status = "done", completedAt = ts, description = (t.description ?: "") + " Paid: $appName payment at ${LyfraTime.clock(ts)}.")
            if (sync != null) Todos.save(ctx, db, sync, done) else db.plans().upsertTodos(listOf(done))
            Nag.stop(ctx, t.id)
        }
    }

    /**
     * Bills against what was actually paid, whichever app or bank reported it: an open bill task closes when a
     * payment of exactly its amount, or a card-bill payment to its card, was recorded after the reminder.
     * Open tasks that are the same bill from two apps are merged into the older one.
     */
    suspend fun reconcileBills(ctx: Context, db: LyfraDatabase, sync: app.lyfra.sync.RelaySync?, now: Long) {
        val open = db.plans().allTodos().filter { it.linkKind == "bill" && it.status != "done" && !it.deleted }.sortedBy { it.createdAt }
        if (open.isEmpty()) return
        suspend fun put(t: TodoEntity) { if (sync != null) Todos.save(ctx, db, sync, t) else db.plans().upsertTodos(listOf(t)); Nag.stop(ctx, t.id) }
        val kept = mutableListOf<TodoEntity>()
        for (t in open) {
            val twin = kept.firstOrNull { BillMatch.sameBill(BillMatch.paise(t.title), BillMatch.card(t.title), BillMatch.due(t.id), BillMatch.paise(it.title), BillMatch.card(it.title), BillMatch.due(it.id)) }
            if (twin != null) put(t.copy(deleted = true, updatedAt = now, description = (t.description ?: "") + " Same bill as \"${twin.title}\".")) else kept += t
        }
        val txns = db.txns().between(kept.minOf { it.createdAt }, now + 1)
        for (t in kept) {
            val paid = txns.firstOrNull { it.ts > t.createdAt && BillMatch.paidBy(BillMatch.paise(t.title), BillMatch.card(t.title), it.amountPaise, it.direction, it.accountLast4) } ?: continue
            put(t.copy(status = "done", completedAt = paid.ts, updatedAt = now, description = (t.description ?: "") + " Paid: ₹${"%.2f".format(java.util.Locale.ROOT, paid.amountPaise / 100.0)} on ${paid.localDate}" + (paid.bank?.let { " ($it)" } ?: "") + "."))
        }
    }

    // ---------- food ----------

    const val KEY_REPLY = "food_reply"
    private const val FOOD_ID = 7700

    private fun askFood(ctx: Context, appName: String, restaurant: String?, ts: Long) {
        val p = prefs(ctx)
        if (ts - p.getLong("food_last_$appName", 0) < 30 * 60_000L) return // one per order (apps send several "delivered" updates)
        p.edit().putLong("food_last_$appName", ts).putString("food_ctx", "${restaurant ?: appName}|$appName|$ts").apply()
        val from = restaurant?.let { "from $it" } ?: "on $appName"
        val reply = NotificationCompat.Action.Builder(0, "Tell your AI",
            PendingIntent.getBroadcast(ctx, FOOD_ID, Intent(ctx, NotifActionReceiver::class.java).setAction(KEY_REPLY),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE))
            .addRemoteInput(RemoteInput.Builder(KEY_REPLY).setLabel("e.g. paneer roll, half the fries").build()).build()
        val skip = NotificationCompat.Action.Builder(0, "Skip", PendingIntent.getBroadcast(ctx, FOOD_ID + 1,
            Intent(ctx, NotifActionReceiver::class.java).setAction("food_skip"), PendingIntent.FLAG_IMMUTABLE)).build()
        Reminders.channels(ctx)
        ctx.getSystemService(NotificationManager::class.java).notify(FOOD_ID, NotificationCompat.Builder(ctx, Reminders.CH_REMINDERS)
            .setSmallIcon(R.drawable.ic_stat_lens).setContentTitle("🍽 Your order $from arrived")
            .setContentText("What did you eat? Your AI logs it for you.").addAction(reply).addAction(skip).setAutoCancel(true).build())
    }

    /** The reply becomes a Chat message from the user, with when and where the food came from. */
    suspend fun foodReply(ctx: Context, db: LyfraDatabase, answer: String) {
        val (from, appName, ts) = (prefs(ctx).getString("food_ctx", null) ?: "food order|?|${System.currentTimeMillis()}").split("|").let { Triple(it[0], it[1], it[2].toLong()) }
        Inbox.send(ctx, db, "🍽 Delivered $from ($appName) at ${LyfraTime.localDate(ts)} ${LyfraTime.clock(ts)}. I ate: ${answer.trim()}", null)
    }

    // ---------- widget lines ----------

    data class Line(val id: String, val kind: String, val text: String, val until: Long)

    private suspend fun putLine(ctx: Context, id: String, kind: String, text: String, until: Long) {
        val keep = lines(ctx).filter { it.id != id } + Line(id, kind, text.take(80), until)
        saveLines(ctx, keep)
    }
    private suspend fun clearLine(ctx: Context, id: String) { if (lines(ctx).any { it.id == id }) saveLines(ctx, lines(ctx).filter { it.id != id }) }
    private suspend fun saveLines(ctx: Context, l: List<Line>) {
        prefs(ctx).edit().putString("lines", JSONArray().apply { l.forEach { put(JSONObject().put("id", it.id).put("kind", it.kind).put("text", it.text).put("until", it.until)) } }.toString()).apply()
        MessageWidget.refresh(ctx)
    }

    /** Current delivery / trip lines for the widget (expired ones dropped). */
    fun lines(ctx: Context, now: Long = System.currentTimeMillis()): List<Line> = runCatching {
        val a = JSONArray(prefs(ctx).getString("lines", "[]"))
        (0 until a.length()).map { a.getJSONObject(it) }.map { Line(it.getString("id"), it.getString("kind"), it.getString("text"), it.getLong("until")) }.filter { it.until > now }
    }.getOrDefault(emptyList())

    // ---------- keep in touch ----------

    private suspend fun rememberKit(ctx: Context, db: LyfraDatabase, appName: String, sender: String?, ts: Long, key: String) {
        val s = sender?.trim()?.takeIf { it.length >= 2 } ?: return
        val people = db.plans().keepInTouch()
        val match = people.firstOrNull { it.name.equals(s, true) }
            ?: people.filter { it.name.substringBefore(" ").equals(s.substringBefore(" "), true) }.singleOrNull()?.takeIf { !s.contains(" ") || s.equals(it.name, true) }
            ?: return
        val p = prefs(ctx)
        if (p.contains("kit_${match.number}")) return // keep the first unanswered one
        p.edit().putString("kit_${match.number}", "$ts|$appName|$key").apply()
    }

    /** The user opened (tapped) that chat notification: treated as seen. */
    fun onRemoved(ctx: Context, key: String, clicked: Boolean) {
        if (!clicked) return
        val p = prefs(ctx)
        p.all.filter { it.key.startsWith("kit_") && (it.value as? String)?.endsWith("|$key") == true }.keys.forEach { p.edit().remove(it).apply() }
    }

    /** Hourly from KeepInTouch: a message from someone on the list, not opened and no call since, over 20 hours old → one nudge. */
    suspend fun kitNudge(ctx: Context, db: LyfraDatabase, lastCalls: Map<String, Long>, now: Long = System.currentTimeMillis()): Boolean {
        if (!on(ctx, Feature.KEEP_IN_TOUCH)) return false
        val p = prefs(ctx)
        val people = db.plans().keepInTouch().associateBy { it.number }
        for ((k, v) in p.all.filterKeys { it.startsWith("kit_") }) {
            val number = k.removePrefix("kit_")
            val (ts, appName) = (v as? String)?.split("|")?.let { it[0].toLong() to it[1] } ?: continue
            val person = people[number]
            if (person == null || (lastCalls[number] ?: 0) > ts || now - ts > 4 * 86_400_000L) { p.edit().remove(k).apply(); continue }
            if (now - ts < 20 * 3_600_000L) continue
            val first = person.name.substringBefore(" ")
            val day = if (LyfraTime.localDate(ts) == LyfraTime.localDate(now - 86_400_000L)) "yesterday" else LyfraTime.localDate(ts)
            Reminders.post(ctx, Reminders.CH_REMINDERS, 7450 + (number.hashCode() and 0xff),
                "Reply to $first?", "$first messaged you on $appName $day at ${LyfraTime.clock(ts)}. Ignore this if you've already replied.")
            p.edit().remove(k).apply()
            return true
        }
        return false
    }

    fun launch(block: suspend () -> Unit) { scope.launch { runCatching { block() }.onFailure { Log.w(TAG, "failed", it) } } }
}

/** Buttons on Lyfra's own notifications about other apps' notifications. */
class NotifActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val ctx = context.applicationContext
        val nm = ctx.getSystemService(NotificationManager::class.java)
        when (intent.action) {
            NotifActions.KEY_REPLY -> {
                val answer = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(NotifActions.KEY_REPLY)?.toString()?.takeIf { it.isNotBlank() }
                val pending = goAsync()
                NotifActions.launch {
                    try {
                        if (answer != null) {
                            val db = dagger.hilt.android.EntryPointAccessors.fromApplication(ctx, app.lyfra.widget.WidgetEntryPoint::class.java).db()
                            NotifActions.foodReply(ctx, db, answer)
                            nm.notify(7700, NotificationCompat.Builder(ctx, Reminders.CH_REMINDERS).setSmallIcon(R.drawable.ic_stat_lens)
                                .setContentTitle("🍽 Sent to your AI").setContentText(answer).setTimeoutAfter(4000).build())
                        }
                    } finally { pending.finish() }
                }
            }
            "food_skip" -> nm.cancel(7700)
        }
    }
}
