package app.lyfra.util

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import app.lyfra.R
import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.data.entity.SubscriptionEntity
import app.lyfra.core.model.LyfraTime
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Subscriptions: a reminder two days before each detected renewal, and whether the matching app on the phone
 * has been opened lately (from screen-time data). Says nothing about use when no installed app matches the merchant.
 */
object SubRenewals {
    private const val PREFS = "lyfra_sub_renewals"
    private val GENERIC = setOf("india", "payments", "payment", "bill", "bills", "services", "service", "digital", "online", "private", "limited",
        "technologies", "tech", "media", "entertainment", "subscription", "store", "google", "apple", "play", "autopay", "mandate", "recurring")

    /** Words in a merchant name that could name its app ("NETFLIX COM" → netflix). */
    fun tokens(merchant: String): List<String> =
        merchant.lowercase().split(Regex("[^a-z]+")).filter { it.length >= 4 && it !in GENERIC }.distinct()

    /** Installed launcher app whose package or label contains a merchant word. */
    fun appFor(ctx: Context, merchant: String): Pair<String, String>? {
        val t = tokens(merchant).ifEmpty { return null }
        val pm = ctx.packageManager
        val apps = runCatching {
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }.distinctBy { it.first }
        }.getOrDefault(emptyList())
        return apps.firstOrNull { (p, l) -> t.any { w -> p.lowercase().contains(w) || l.lowercase().replace(" ", "").contains(w) } }
    }

    data class Use(val app: String, val daysSinceUsed: Int?, val trackedDays: Int)

    /** How long since the matching app was opened; null when no installed app matches. */
    suspend fun use(ctx: Context, db: LyfraDatabase, merchant: String): Use? {
        val (pkg, label) = appFor(ctx, merchant) ?: return null
        val now = System.currentTimeMillis()
        val first = db.usage().firstHour() ?: return null
        val tracked = ((now - first) / 86_400_000L).toInt()
        val last = db.usage().lastUsed(pkg)
        return Use(label, last?.let { ((now - it) / 86_400_000L).toInt() }, tracked)
    }

    /** "not opened in 34 days" / "not opened since tracking began (52 days)"; null when used in the last 30 days or too little history. */
    fun unusedText(u: Use?): String? = when {
        u == null || u.trackedDays < 30 -> null
        u.daysSinceUsed == null -> "${u.app} not opened in the ${u.trackedDays} days Lyfra has tracked"
        u.daysSinceUsed >= 30 -> "${u.app} not opened in ${u.daysSinceUsed} days"
        else -> null
    }

    /** Hourly: one reminder per renewal, two days before (or as soon as seen if it's sooner), 09:00–21:00. */
    suspend fun maybeRemind(ctx: Context, db: LyfraDatabase) {
        val now = System.currentTimeMillis()
        if (LyfraTime.hourOfDay(now) !in 9..20) return
        val today = LocalDate.now(LyfraTime.ZONE)
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        for (s in db.plans().subscriptions()) {
            val days = runCatching { ChronoUnit.DAYS.between(today, LocalDate.parse(s.nextDue)) }.getOrNull() ?: continue
            if (days !in 0..2) continue
            val key = "${s.merchant}|${s.nextDue}"
            if (prefs.getBoolean(key, false)) continue
            prefs.edit().putBoolean(key, true).apply()
            post(ctx, s, days, unusedText(use(ctx, db, s.merchant)))
        }
    }

    fun text(s: SubscriptionEntity, days: Long, unused: String?): Pair<String, String> {
        val title = "${s.merchant} renews " + when (days) { 0L -> "today"; 1L -> "tomorrow"; else -> "in $days days" } + ": ${Money.rupees(s.amountPaise)}"
        val body = "Last paid ${s.lastPaid}; seen ${s.months} months in a row." + (unused?.let { " $it. Cancel before it renews if you don't need it." } ?: "")
        return title to body
    }

    private fun post(ctx: Context, s: SubscriptionEntity, days: Long, unused: String?) {
        app.lyfra.reminders.Reminders.channels(ctx)
        val (title, body) = text(s, days, unused)
        val open = android.app.PendingIntent.getActivity(ctx, 9400, Intent(ctx, app.lyfra.ui.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
        ctx.getSystemService(NotificationManager::class.java).notify("sub:${s.merchant}".hashCode(),
            NotificationCompat.Builder(ctx, app.lyfra.reminders.Reminders.CH_REMINDERS).setSmallIcon(R.drawable.ic_stat_lens)
                .setContentTitle(title).setContentText(body).setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setContentIntent(open).setAutoCancel(true).build())
    }
}
