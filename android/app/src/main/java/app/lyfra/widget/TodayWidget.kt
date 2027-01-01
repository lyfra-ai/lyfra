package app.lyfra.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.layout.ContentScale
import androidx.glance.layout.fillMaxSize
import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.model.LyfraTime
import app.lyfra.ui.MainActivity
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlin.math.min

@EntryPoint
@InstallIn(SingletonComponent::class)
interface WidgetEntryPoint { fun db(): LyfraDatabase }

/** Home-screen widget: four rings for sleep, steps, spend and screen time, filled toward your goals. */
class TodayWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Single

    data class RingData(val value: String, val label: String, val fraction: Float, val colors: IntArray)

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val bmp = render(load(context))
        provideContent {
            Image(
                ImageProvider(bmp), contentDescription = "Lyfra today",
                modifier = GlanceModifier.fillMaxSize().cornerRadius(28.dp).clickable(actionStartActivity<MainActivity>()),
                contentScale = ContentScale.Fit,
            )
        }
    }

    internal suspend fun load(ctx: Context): List<RingData> {
        val db = EntryPointAccessors.fromApplication(ctx, WidgetEntryPoint::class.java).db()
        val now = System.currentTimeMillis()
        val today = LyfraTime.localDate(now)
        val start = LyfraTime.dayStart(now)
        val goals = db.plans().activeGoals().associateBy { it.id }
        val sleepMin = db.health().sleepFrom(today).filter { it.localDate == today }.sumOf { it.durationMin }
        val steps = db.health().dailyFrom(today).firstOrNull { it.localDate == today }?.steps ?: 0
        fun net(l: List<app.lyfra.core.data.entity.TxnEntity>) =
            l.sumOf { when (it.direction) { "DEBIT" -> it.amountPaise; "REFUND" -> -it.amountPaise; else -> 0L } }.coerceAtLeast(0)
        val spent = net(db.txns().between(start, now + 1))
        // Spend ring: today vs your daily share of a monthly budget, else vs your 30-day daily average.
        val days = java.time.LocalDate.now(LyfraTime.ZONE).lengthOfMonth()
        val perDay = goals["spend"]?.let { (it.target * 100 / days).toLong() }
            ?: (net(db.txns().between(start - 30 * 86_400_000L, start)) / 30).coerceAtLeast(50_000)
        val hidden = setOf("com.sec.android.app.launcher", "com.android.systemui", "com.samsung.android.honeyboard", ctx.packageName)
        val screen = db.usage().hourlyBetween(start, now + 1).filter { it.pkg !in hidden }.sumOf { it.fgSeconds }
        val sleepGoal = goals["sleep"]?.target ?: 480.0
        val stepGoal = goals["steps"]?.target ?: 8000.0
        val screenGoal = (goals["screen"]?.target ?: 240.0) * 60
        return listOf(
            RingData(if (sleepMin > 0) LyfraTime.hm(sleepMin * 60L) else "—", "sleep", (sleepMin / sleepGoal).toFloat(), intArrayOf(0xFFC4B5FD.toInt(), 0xFF7C3AED.toInt())),
            RingData(if (steps >= 1000) "%.1fk".format(steps / 1000f) else "$steps", "steps", (steps / stepGoal).toFloat(), intArrayOf(0xFF5EEAD4.toInt(), 0xFF22C55E.toInt())),
            RingData("₹" + if (spent >= 100_000_00) "%.1fL".format(spent / 1e7) else if (spent >= 1_000_00) "%.1fk".format(spent / 1e5) else "${spent / 100}", "spent",
                (spent.toFloat() / perDay), intArrayOf(0xFFFDA4AF.toInt(), 0xFFF59E0B.toInt())),
            RingData(LyfraTime.hm(screen), "screen", (screen / screenGoal).toFloat(), intArrayOf(0xFFFDBA74.toInt(), 0xFFF97316.toInt())),
        )
    }

    /** [background]: false draws the rings on transparent, for the message widget's own card. */
    internal fun render(rings: List<RingData>, w: Int = 1200, h: Int = 380, background: Boolean = true): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        if (background) {
            val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), intArrayOf(0xFF4F46E5.toInt(), 0xFF7C3AED.toInt(), 0xFF2563EB.toInt()), null, Shader.TileMode.CLAMP)
            }
            c.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), 64f, 64f, bg)
        }
        val cell = w / 4f
        val stroke = h * 0.075f
        val r = min(cell * 0.90f, h * 0.78f) / 2f - stroke / 2
        val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = stroke; color = 0x33FFFFFF }
        val vSize = h * 0.15f
        val value = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); textSize = vSize; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD); textAlign = Paint.Align.CENTER }
        val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xD9FFFFFF.toInt(); textSize = h * 0.12f; textAlign = Paint.Align.CENTER }
        rings.forEachIndexed { i, d ->
            val cx = cell * i + cell / 2; val cy = r + stroke / 2 + h * 0.03f
            val oval = RectF(cx - r, cy - r, cx + r, cy + r)
            c.drawArc(oval, 0f, 360f, false, track)
            val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = stroke; strokeCap = Paint.Cap.ROUND
                shader = SweepGradient(cx, cy, d.colors, null).also { g -> g.setLocalMatrix(android.graphics.Matrix().apply { postRotate(-90f, cx, cy) }) }
            }
            val sweep = 360f * d.fraction.coerceIn(0f, 1f)
            if (sweep > 0.5f) c.drawArc(oval, -90f, sweep.coerceAtLeast(6f), false, arc)
            val fit = if (value.measureText(d.value) > r * 1.6f) r * 1.6f / value.measureText(d.value) else 1f
            value.textSize = vSize * fit
            c.drawText(d.value, cx, cy + value.textSize / 3, value)
            value.textSize = vSize
            c.drawText(d.label, cx, h - h * 0.05f, label)
        }
        return bmp
    }

    companion object {
        suspend fun updateAll(ctx: Context) {
            TodayWidget().updateAll(ctx)
            MessageWidget().updateAll(ctx)
        }
    }
}

class TodayWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TodayWidget()
}
