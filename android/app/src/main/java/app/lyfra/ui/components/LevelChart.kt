package app.lyfra.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import app.lyfra.core.data.entity.BatterySampleEntity
import app.lyfra.core.model.LyfraTime
import app.lyfra.core.model.PlugType

/** Battery level over time; charging periods shaded, gaps over 3h left blank. */
@Composable
fun LevelChart(samples: List<BatterySampleEntity>, from: Long, to: Long, modifier: Modifier = Modifier) {
    val line = MaterialTheme.colorScheme.primary
    val charge = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.18f)
    val grid = MaterialTheme.colorScheme.outlineVariant
    Column(modifier) {
        Canvas(Modifier.fillMaxWidth().height(160.dp)) {
            val w = size.width
            val h = size.height
            fun x(ts: Long) = ((ts - from).toFloat() / (to - from).coerceAtLeast(1)) * w
            fun y(level: Int) = h - level / 100f * h
            for (lvl in listOf(0, 15, 50, 100)) {
                drawLine(
                    grid, Offset(0f, y(lvl)), Offset(w, y(lvl)), strokeWidth = 1.dp.toPx(),
                    pathEffect = if (lvl == 15) PathEffect.dashPathEffect(floatArrayOf(8f, 8f)) else null,
                )
            }
            val pts = samples.filter { it.ts in from..to }
            for (i in 0 until pts.size - 1) {
                if (pts[i].plugged != PlugType.NONE.name) {
                    val x0 = x(pts[i].ts); val x1 = x(pts[i + 1].ts)
                    drawRect(charge, Offset(x0, 0f), Size((x1 - x0).coerceAtLeast(1f), h))
                }
            }
            val path = Path()
            var started = false
            var prevTs = 0L
            for (s in pts) {
                if (!started || s.ts - prevTs > 3 * 3_600_000L) path.moveTo(x(s.ts), y(s.level))
                else path.lineTo(x(s.ts), y(s.level))
                started = true; prevTs = s.ts
            }
            // Extend to "now" at the last known level.
            pts.lastOrNull()?.let { if (to - it.ts < 3 * 3_600_000L) path.lineTo(x(to), y(it.level)) }
            drawPath(path, line, style = Stroke(width = 2.dp.toPx()))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Muted(LyfraTime.clockRelative(from, to))
            Spacer(Modifier.width(8.dp))
            Muted("now")
        }
    }
}
