package app.lyfra.widget

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import app.lyfra.core.model.LyfraTime
import app.lyfra.ui.MainActivity

/**
 * Home-screen widget #2: your four numbers as rings, and a note Claude (or any assistant on a schedule)
 * writes with the set_widget_message tool: the first thing you see when you unlock.
 */
class MessageWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        // 4 rings, each ~90% of a quarter of the width: they span the whole widget.
        val rings = TodayWidget().render(TodayWidget().load(context), w = 1200, h = 360, background = false)
        // Overdue and due-today tasks from the Tasks tab sit above Claude's messages.
        val todo = runCatching {
            val db = dagger.hilt.android.EntryPointAccessors.fromApplication(context, WidgetEntryPoint::class.java).db()
            db.plans().allTodos().filter { !it.deleted && (app.lyfra.notes.Todos.overdue(it) || app.lyfra.notes.Todos.dueToday(it)) }
                .sortedWith(compareBy({ it.dueDate }, { it.priority ?: 9 }))
                .map { val od = app.lyfra.notes.Todos.overdue(it)
                    // A title that already says "Today:" isn't prefixed twice.
                    val title = it.title.replace(Regex("^\\s*(today|overdue)\\s*[:\\-–]\\s*", RegexOption.IGNORE_CASE), "")
                    val streak = app.lyfra.notes.Todos.liveStreak(it).takeIf { n -> n >= 2 }?.let { n -> " · 🔥$n" } ?: ""
                    Msg((if (od) "Overdue: " else "Today: ") + title + streak, it.updatedAt, if (od) "todo_overdue" else if (it.tags?.contains("gym", true) == true) "todo_gym" else "todo") }
        }.getOrDefault(emptyList())
        // Today's gym session as Claude set it (until it's finished or every exercise is ticked). The app's own pick only if the user turned it on, mornings.
        val gym = runCatching {
            val s = app.lyfra.util.Gym.session(context)
            when {
                s != null && s.over -> null   // finished or all ticked: off the widget
                s != null -> Msg("Gym: " + s.headline + s.exercises.firstOrNull { !it.done }?.let { "\nNext: ${it.name}" + (it.detail.takeIf { d -> d.isNotEmpty() }?.let { d -> " ($d)" } ?: "") }.orEmpty(),
                    s.setAt, "todo_gym")
                !app.lyfra.util.Gym.autoSuggest(context) || LyfraTime.hourOfDay(System.currentTimeMillis()) !in 5..11 -> null
                else -> app.lyfra.util.Gym.plan(context, dagger.hilt.android.EntryPointAccessors.fromApplication(context, WidgetEntryPoint::class.java).db())
                    ?.takeIf { !it.doneToday && it.muscles.isNotEmpty() }?.let { Msg("Gym (auto): " + it.headline, System.currentTimeMillis(), "todo_gym") }
            }
        }.getOrNull()
        // Tasks nagging right now go first: they stay until done, snoozed or moved.
        val nagging = runCatching {
            app.lyfra.notes.Nag.active(context, dagger.hilt.android.EntryPointAccessors.fromApplication(context, WidgetEntryPoint::class.java).db())
                .map { Msg("Now: " + it.title, it.updatedAt, "todo_overdue") }
        }.getOrDefault(emptyList())
        // Deliveries arriving today and flights/trains from other apps' notifications.
        val trips = runCatching { app.lyfra.notes.NotifActions.lines(context).map { Msg(it.text, it.until, it.kind) } }.getOrDefault(emptyList())
        // Only ONE task on the widget (a nagging one first, else the most overdue): long task lists used to fill it and push
        // your AI's notes out of sight. The rest are counted; the space goes to the notes, newest first.
        val tasks = nagging + todo.filter { t -> nagging.none { n -> t.text.substringAfter(": ").substringBefore(" · 🔥") == n.text.removePrefix("Now: ") } }
        val topTask = tasks.firstOrNull()?.let { t -> if (tasks.size > 1) t.copy(text = t.text + "  (+${tasks.size - 1} more in Tasks)") else t }
        val msgs = listOfNotNull(topTask) + trips + listOfNotNull(gym) + messages(context)
        val bg = background(); val logo = logo()
        provideContent { Content(bg, logo, rings, msgs) }
    }

    data class Msg(val text: String, val at: Long, val kind: String, val id: String? = null)

    @Composable
    private fun Content(bg: Bitmap, logo: Bitmap, rings: Bitmap, msgs: List<Msg>) {
        val white = ColorProvider(Color.White)
        val grey = ColorProvider(Color(0xFF9CA3AF))
        // Only the rings open the app; the notes below are for reading and scrolling.
        val open = actionStartActivity<MainActivity>()
        androidx.glance.layout.Box(GlanceModifier.fillMaxSize().cornerRadius(28.dp).clickable(open)) {
            // Black, with one soft indigo glow: contrast first, colour on the rings and the logo.
            Image(ImageProvider(bg), contentDescription = null, modifier = GlanceModifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
            Column(GlanceModifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 10.dp)) {
                Image(ImageProvider(rings), contentDescription = "Sleep, steps, spent, screen time",
                    modifier = GlanceModifier.fillMaxWidth().height(100.dp).clickable(open), contentScale = ContentScale.Fit)
                Spacer(GlanceModifier.height(8.dp))
                Column(GlanceModifier.fillMaxWidth().defaultWeight().cornerRadius(20.dp).background(Color(0xE6121218)).padding(horizontal = 12.dp, vertical = 10.dp)) {
                    // Newest note big at the top; today's earlier ones below, scrollable.
                    androidx.glance.appwidget.lazy.LazyColumn(GlanceModifier.fillMaxWidth().defaultWeight()) {
                        if (msgs.isEmpty()) item {
                            Text("Notes about your day from your assistant will show here.", style = TextStyle(color = grey, fontSize = 14.sp))
                        }
                        msgs.forEachIndexed { i, m ->
                            item {
                                Column(GlanceModifier.fillMaxWidth().padding(bottom = 10.dp)) {
                                    Row(GlanceModifier.fillMaxWidth()) {
                                        Text(icon(m.kind), style = TextStyle(fontSize = if (i == 0) 20.sp else 14.sp))
                                        Spacer(GlanceModifier.width(8.dp))
                                        // Bottom padding: Android measures lines with emoji a little short and clips the last one.
                                        Text(m.text, modifier = GlanceModifier.defaultWeight().padding(bottom = 4.dp),
                                            style = if (i == 0) TextStyle(color = white, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                            else TextStyle(color = ColorProvider(Color(0xFFD1D5DB)), fontSize = 13.sp))
                                    }
                                    if (i > 0 && !m.kind.startsWith("todo")) Text(LyfraTime.clock(m.at), style = TextStyle(color = grey, fontSize = 10.sp), modifier = GlanceModifier.padding(start = 22.dp))
                                }
                            }
                        }
                    }
                    Row(GlanceModifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Image(ImageProvider(logo), contentDescription = "Lyfra", modifier = GlanceModifier.width(18.dp).height(18.dp))
                        Spacer(GlanceModifier.width(6.dp))
                        Text("Lyfra", style = TextStyle(color = white, fontSize = 12.sp, fontWeight = FontWeight.Bold))
                        Spacer(GlanceModifier.width(10.dp))
                        // Quick capture: a note / voice note / photo straight to Claude's inbox.
                        Text("＋ Note", modifier = GlanceModifier.cornerRadius(10.dp).background(Color(0xFF312E81)).padding(horizontal = 8.dp, vertical = 2.dp)
                            .clickable(androidx.glance.appwidget.action.actionStartActivity(app.lyfra.notes.QuickCaptureActivity.intent(androidx.glance.LocalContext.current))),
                            style = TextStyle(color = white, fontSize = 12.sp, fontWeight = FontWeight.Medium))
                        Spacer(GlanceModifier.defaultWeight())
                        Text(msgs.firstOrNull { !it.kind.startsWith("todo") }?.let { "AI · " + LyfraTime.clockRelative(it.at, System.currentTimeMillis()) + (msgs.count { !it.kind.startsWith("todo") }.let { n -> if (n > 1) " · $n today" else "" }) } ?: "",
                            style = TextStyle(color = grey, fontSize = 11.sp))
                    }
                }
            }
        }
    }

    /** Black with a soft indigo glow from the top-right and a faint violet one bottom-left. */
    private fun background(w: Int = 1200, h: Int = 640): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        c.drawColor(android.graphics.Color.BLACK)
        fun glow(x: Float, y: Float, r: Float, color: Int) = c.drawCircle(x, y, r, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            shader = android.graphics.RadialGradient(x, y, r, color, color and 0x00FFFFFF, android.graphics.Shader.TileMode.CLAMP)
        })
        glow(w * 0.95f, 0f, w * 0.65f, 0x594F46E5)
        glow(0f, h.toFloat(), w * 0.45f, 0x267C3AED)
        return bmp
    }

    /** The Lyfra mark in full colour: indigo lines, white stars, pink centre. */
    private fun logo(size: Int = 96): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        val s = size / 110f; val o = size / 2f
        val pts = listOf(-40f to -24f, -6f to -46f, 36f to -28f, 46f to 12f, 18f to 44f, -28f to 38f, -48f to 4f).map { (x, y) -> o + x * s to o + y * s }
        val line = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF818CF8.toInt(); strokeWidth = 3.2f * s }
        pts.indices.forEach { i -> val a = pts[i]; val b = pts[(i + 1) % pts.size]; c.drawLine(a.first, a.second, b.first, b.second, line) }
        listOf(1, 3, 5).forEach { c.drawLine(o, o, pts[it].first, pts[it].second, line) }
        val star = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE }
        listOf(5f, 6f, 5f, 6f, 5f, 6f, 4f).forEachIndexed { i, r -> c.drawCircle(pts[i].first, pts[i].second, r * s * 1.2f, star) }
        c.drawCircle(o, o, 10f * s, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF472B6.toInt() })
        return bmp
    }

    companion object {
        private const val PREFS = "lyfra_widget"

        private fun icon(kind: String?) = when (kind) {
            "walk" -> "🚶"; "water" -> "💧"; "food" -> "🍽"; "screen" -> "📵"; "sleep" -> "🌙"; "money" -> "💸"; "heart" -> "❤️"; "good" -> "✨"; "todo" -> "📝"; "todo_overdue" -> "⏰"; "todo_gym" -> "🏋️"; "delivery" -> "📦"; "travel" -> "✈️"; "train" -> "🚆"; else -> "💬"
        }

        /** Today's notes, newest first (yesterday's are dropped: the list starts fresh each day). */
        fun messages(ctx: Context): List<Msg> {
            val today = LyfraTime.localDate(System.currentTimeMillis())
            val arr = runCatching { org.json.JSONArray(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("list", "[]")) }.getOrNull() ?: return emptyList()
            return (0 until arr.length()).map { arr.getJSONObject(it) }
                .map { Msg(it.getString("text"), it.getLong("at"), it.optString("kind", "other"), it.optString("id").ifEmpty { null }) }
                .filter { LyfraTime.localDate(it.at) == today }.sortedByDescending { it.at }
        }

        /** Redraw (e.g. after a note changed). */
        suspend fun refresh(ctx: Context) = runCatching { TodayWidget.updateAll(ctx) }

        /** Called when Claude sends a widget message over the live link. Keeps today's last 20. */
        suspend fun setMessage(ctx: Context, text: String, kind: String, id: String? = null) {
            store(ctx, (listOf(Msg(text.take(280), System.currentTimeMillis(), kind, id)) + messages(ctx)).take(20))
            TodayWidget.updateAll(ctx)
        }

        private fun store(ctx: Context, list: List<Msg>) {
            val arr = org.json.JSONArray().apply { list.forEach { put(org.json.JSONObject().put("text", it.text).put("at", it.at).put("kind", it.kind).put("id", it.id ?: org.json.JSONObject.NULL)) } }
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("list", arr.toString()).apply()
        }

        /** Correct or remove an earlier message by its id. @return true if it was found. */
        suspend fun edit(ctx: Context, id: String, text: String?, delete: Boolean): Boolean {
            val list = messages(ctx)
            if (list.none { it.id == id }) return false
            store(ctx, if (delete) list.filter { it.id != id } else list.map { if (it.id == id && text != null) it.copy(text = text.take(280)) else it })
            TodayWidget.updateAll(ctx)
            return true
        }
    }
}

class MessageWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = MessageWidget()
}
