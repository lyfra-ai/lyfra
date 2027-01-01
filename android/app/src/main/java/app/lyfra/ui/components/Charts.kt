package app.lyfra.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Fixed categorical palette, readable in light and dark. */
object Palette {
    val teal = Color(0xFF1F9E89)
    val blue = Color(0xFF3B7DD8)
    val purple = Color(0xFF8E5CD9)
    val orange = Color(0xFFE8833A)
    val pink = Color(0xFFD9548F)
    val yellow = Color(0xFFE0B400)
    val green = Color(0xFF4CAF50)
    val red = Color(0xFFD9534F)
    val slate = Color(0xFF7A8899)
    val cyan = Color(0xFF26A6C9)
    val brown = Color(0xFFA0715A)
    val lime = Color(0xFF9BBF2A)
    val series = listOf(teal, orange, blue, pink, purple, yellow, green, cyan, brown, lime, red, slate)

    // Sleep stages
    val deep = Color(0xFF3949AB)
    val light = Color(0xFF64B5F6)
    val rem = Color(0xFF9575CD)
    val awake = Color(0xFFFFB74D)
}

/** Progress ring with a big number in the middle. */
@Composable
fun Ring(
    progress: Float, value: String, caption: String, color: Color, modifier: Modifier = Modifier, size: Dp = 92.dp,
    colors: List<Color>? = null, onColor: Color = Color.Unspecified, track: Color = MaterialTheme.colorScheme.surfaceVariant,
) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(size), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(size)) {
                val stroke = 9.dp.toPx()
                val inset = stroke / 2
                val arcSize = Size(this.size.width - stroke, this.size.height - stroke)
                drawArc(track, -90f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
                val sweep = 360f * progress.coerceIn(0f, 1f)
                if (sweep > 0f) {
                    val brush = colors?.let { Brush.sweepGradient(it + it.first(), center = Offset(this.size.width / 2, this.size.height / 2)) }
                    if (brush != null) drawArc(brush, -90f, sweep, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
                    else drawArc(color, -90f, sweep, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
                }
            }
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, color = onColor)
        }
        Spacer(Modifier.height(4.dp))
        Text(caption, style = MaterialTheme.typography.labelMedium,
            color = if (onColor != Color.Unspecified) onColor.copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

/** Vertical bars with optional goal line; last bar highlighted. */
@Composable
fun Bars(
    values: List<Float>,
    labels: List<String>,
    color: Color,
    modifier: Modifier = Modifier,
    height: Dp = 110.dp,
    goal: Float? = null,
    highlight: Int? = values.lastIndex,
    topLabels: List<String>? = null,
    unit: String = "",
    points: List<String>? = null,
    format: (Float) -> String = ::chartValue,
) {
    val dim = color.copy(alpha = 0.5f)
    val grid = MaterialTheme.colorScheme.outlineVariant
    var sel by remember(values.size) { mutableStateOf<Int?>(null) }
    val highlight = sel ?: highlight
    Column(modifier.fillMaxWidth()) {
        Readout(sel?.let { readoutText(it, format(values[it]), unit, points, labels) })
        if (topLabels != null) Row(Modifier.fillMaxWidth()) {
            topLabels.forEach { Text(it, Modifier.weight(1f), fontSize = 9.sp, textAlign = TextAlign.Center, maxLines = 1, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Canvas(Modifier.fillMaxWidth().height(height).pointerInput(values.size) {
            detectTapGestures { o -> if (values.isNotEmpty()) slotAt(o.x, size.width, values.size).let { sel = if (sel == it) null else it } }
        }) {
            if (values.isEmpty()) return@Canvas
            val max = maxOf(values.maxOrNull() ?: 0f, goal ?: 0f, 1e-6f) * 1.08f
            val slot = size.width / values.size
            val bw = slot * 0.62f
            values.forEachIndexed { i, v ->
                val h = (size.height * (v / max)).coerceIn(0f, size.height)
                val top = size.height - h
                drawRoundRect(
                    Brush.verticalGradient(
                        if (i == highlight) listOf(color, color.copy(alpha = 0.55f)) else listOf(dim, dim.copy(alpha = 0.15f)),
                        startY = top, endY = size.height,
                    ),
                    Offset(i * slot + (slot - bw) / 2, top), Size(bw, h), CornerRadius(6.dp.toPx()),
                )
            }
            goal?.let {
                val y = size.height - size.height * (it / max)
                drawLine(grid, Offset(0f, y), Offset(size.width, y), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
            }
        }
        Row(Modifier.fillMaxWidth()) {
            labels.forEach { Text(it, Modifier.weight(1f), fontSize = 10.sp, textAlign = TextAlign.Center, maxLines = 1, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

/** Stacked vertical bars (e.g. sleep stages per night). */
@Composable
fun StackedBars(
    stacks: List<List<Float>>, colors: List<Color>, labels: List<String>, modifier: Modifier = Modifier, height: Dp = 120.dp, goal: Float? = null,
    points: List<String>? = null, readout: ((Int) -> String)? = null,
) {
    val grid = MaterialTheme.colorScheme.outlineVariant
    var sel by remember(stacks.size) { mutableStateOf<Int?>(null) }
    Column(modifier.fillMaxWidth()) {
        Readout(sel?.let { i -> readout?.invoke(i) ?: readoutText(i, chartValue(stacks[i].sum()), "", points, labels) })
        Canvas(Modifier.fillMaxWidth().height(height).pointerInput(stacks.size) {
            detectTapGestures { o -> if (stacks.isNotEmpty()) slotAt(o.x, size.width, stacks.size).let { sel = if (sel == it) null else it } }
        }) {
            if (stacks.isEmpty()) return@Canvas
            val max = maxOf(stacks.maxOf { it.sum() }, goal ?: 0f, 1e-6f) * 1.08f
            val slot = size.width / stacks.size
            val bw = slot * 0.62f
            stacks.forEachIndexed { i, segs ->
                var y = size.height
                segs.forEachIndexed { j, v ->
                    val h = (size.height * (v / max)).coerceIn(0f, size.height)
                    val c = colors[j % colors.size]
                    if (h > 0) drawRect(if (sel == null || sel == i) c else c.copy(alpha = 0.35f), Offset(i * slot + (slot - bw) / 2, y - h), Size(bw, h))
                    y -= h
                }
            }
            goal?.let {
                val gy = size.height - size.height * (it / max)
                drawLine(grid, Offset(0f, gy), Offset(size.width, gy), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
            }
        }
        Row(Modifier.fillMaxWidth()) {
            labels.forEach { Text(it, Modifier.weight(1f), fontSize = 10.sp, textAlign = TextAlign.Center, maxLines = 1, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

/** Line with soft area fill; nulls break the line. */
@Composable
fun LineTrend(
    values: List<Float?>, color: Color, modifier: Modifier = Modifier, height: Dp = 90.dp, startLabel: String? = null, endLabel: String? = null,
    unit: String = "", points: List<String>? = null, format: (Float) -> String = ::chartValue,
) {
    var sel by remember(values.size) { mutableStateOf<Int?>(null) }
    Column(modifier.fillMaxWidth()) {
        Readout(sel?.let { i -> values[i]?.let { readoutText(i, format(it), unit, points, emptyList()) } ?: readoutText(i, "nothing recorded", "", points, emptyList()) })
        Canvas(Modifier.fillMaxWidth().height(height).pointerInput(values.size) {
            detectTapGestures { o ->
                if (values.isEmpty()) return@detectTapGestures
                // Nearest point that has a value.
                val raw = if (values.size <= 1) 0 else kotlin.math.round(o.x / (size.width.toFloat() / (values.size - 1))).toInt().coerceIn(0, values.lastIndex)
                val i = values.indices.filter { values[it] != null }.minByOrNull { kotlin.math.abs(it - raw) } ?: raw
                sel = if (sel == i) null else i
            }
        }) {
            val present = values.filterNotNull()
            if (present.isEmpty()) return@Canvas
            val lo = present.min(); val hi = present.max()
            val pad = maxOf((hi - lo) * 0.15f, 1f)
            val min = lo - pad; val max = hi + pad
            fun x(i: Int) = if (values.size <= 1) size.width / 2 else i * size.width / (values.size - 1)
            fun y(v: Float) = size.height - (v - min) / (max - min) * size.height
            val line = Path(); val area = Path()
            var open = false; var firstX = 0f; var lastX = 0f
            values.forEachIndexed { i, v ->
                if (v == null) {
                    if (open) { area.lineTo(lastX, size.height); area.lineTo(firstX, size.height); area.close() }
                    open = false; return@forEachIndexed
                }
                if (!open) { line.moveTo(x(i), y(v)); area.moveTo(x(i), size.height); area.lineTo(x(i), y(v)); firstX = x(i); open = true }
                else { line.lineTo(x(i), y(v)); area.lineTo(x(i), y(v)) }
                lastX = x(i)
            }
            if (open) { area.lineTo(lastX, size.height); area.lineTo(firstX, size.height); area.close() }
            drawPath(area, Brush.verticalGradient(listOf(color.copy(alpha = 0.28f), color.copy(alpha = 0.02f))))
            drawPath(line, color, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
            values.withIndex().lastOrNull { it.value != null }?.let { (i, v) -> drawCircle(color, 4.dp.toPx(), Offset(x(i), y(v!!))) }
            sel?.let { i -> values.getOrNull(i)?.let { v -> drawCircle(color, 6.dp.toPx(), Offset(x(i), y(v))); drawCircle(Color.White, 3.dp.toPx(), Offset(x(i), y(v))) } }
        }
        if (startLabel != null || endLabel != null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Muted(startLabel ?: ""); Muted(endLabel ?: "")
        }
    }
}

/** Donut with centre label. */
@Composable
fun Donut(slices: List<Float>, colors: List<Color>, center: String, sub: String, modifier: Modifier = Modifier, size: Dp = 140.dp) {
    val track = MaterialTheme.colorScheme.surfaceVariant
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size)) {
            val stroke = 20.dp.toPx()
            val inset = stroke / 2
            val s = Size(this.size.width - stroke, this.size.height - stroke)
            val total = slices.sum()
            if (total <= 0f) {
                drawArc(track, 0f, 360f, false, Offset(inset, inset), s, style = Stroke(stroke)); return@Canvas
            }
            var start = -90f
            slices.forEachIndexed { i, v ->
                val sweep = 360f * v / total
                drawArc(colors[i % colors.size], start, (sweep - 1.2f).coerceAtLeast(0.5f), false, Offset(inset, inset), s, style = Stroke(stroke))
                start += sweep
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(center, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun Legend(items: List<Pair<Color, String>>, modifier: Modifier = Modifier) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items.forEach { (c, label) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(c))
                Spacer(Modifier.width(4.dp))
                Text(label, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

/** 24 cells, one per hour, intensity = value / max. */
@Composable
fun HeatStrip(values: List<Float>, color: Color, modifier: Modifier = Modifier) {
    val empty = MaterialTheme.colorScheme.surfaceVariant
    Column(modifier.fillMaxWidth()) {
        Canvas(Modifier.fillMaxWidth().height(22.dp)) {
            val max = (values.maxOrNull() ?: 0f).coerceAtLeast(1e-6f)
            val w = size.width / 24f
            for (i in 0 until 24) {
                val v = values.getOrElse(i) { 0f }
                drawRoundRect(empty, Offset(i * w + 1, 0f), Size(w - 2, size.height), CornerRadius(3.dp.toPx()))
                if (v > 0) drawRoundRect(color.copy(alpha = 0.15f + 0.85f * (v / max)), Offset(i * w + 1, 0f), Size(w - 2, size.height), CornerRadius(3.dp.toPx()))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf("00", "06", "12", "18", "24").forEach { Text(it, fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

/** A labelled horizontal bar row: "Instagram ████████░░ 1h 20m". */
@Composable
fun HBar(label: String, fraction: Float, valueText: String, color: Color) {
    val track = MaterialTheme.colorScheme.surfaceVariant
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(110.dp), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Box(Modifier.weight(1f).height(10.dp).clip(RoundedCornerShape(5.dp)).background(track)) {
            Box(Modifier.fillMaxWidth((if (fraction.isFinite()) fraction else 0f).coerceIn(0.02f, 1f)).height(10.dp).clip(RoundedCornerShape(5.dp)).background(color))
        }
        Text(valueText, Modifier.width(72.dp), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.End, maxLines = 1)
    }
}

/** Day timeline 07:00–22:00 with event blocks and a "now" marker. */
@Composable
fun DayTimeline(blocks: List<Pair<Long, Long>>, dayStart: Long, now: Long, color: Color, modifier: Modifier = Modifier) {
    val track = MaterialTheme.colorScheme.surfaceVariant
    val nowColor = MaterialTheme.colorScheme.error
    val from = dayStart + 7 * 3_600_000L
    val to = dayStart + 22 * 3_600_000L
    Column(modifier.fillMaxWidth()) {
        Canvas(Modifier.fillMaxWidth().height(26.dp)) {
            fun x(t: Long) = ((t - from).toFloat() / (to - from)).coerceIn(0f, 1f) * size.width
            drawRoundRect(track, Offset.Zero, size, CornerRadius(6.dp.toPx()))
            blocks.forEach { (s, e) ->
                val x0 = x(s); val x1 = x(e)
                if (x1 > x0) drawRoundRect(color, Offset(x0, 0f), Size(maxOf(x1 - x0, 3f), size.height), CornerRadius(4.dp.toPx()))
            }
            if (now in from..to) drawLine(nowColor, Offset(x(now), -4f), Offset(x(now), size.height + 4f), 2.dp.toPx())
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf("07", "10", "13", "16", "19", "22").forEach { Text(it, fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

/** Big number + small caption, used in stat rows. */
@Composable
fun Stat(value: String, caption: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified) {
    Column(modifier) {
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = color, maxLines = 1)
        Text(caption, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}

/** Floating bars from low to high per day (e.g. heart-rate range), with optional dots for a typical value. */
@Composable
fun RangeBars(
    lows: List<Float?>, highs: List<Float?>, labels: List<String>, colors: List<Color>, modifier: Modifier = Modifier, height: Dp = 120.dp, mids: List<Float?>? = null,
    unit: String = "", points: List<String>? = null,
) {
    val grid = MaterialTheme.colorScheme.outlineVariant
    val dot = MaterialTheme.colorScheme.onSurface
    var sel by remember(lows.size) { mutableStateOf<Int?>(null) }
    Column(modifier.fillMaxWidth()) {
        Readout(sel?.let { i ->
            val a = lows.getOrNull(i); val b = highs.getOrNull(i)
            readoutText(i, if (a == null || b == null) "nothing recorded" else "${chartValue(a)}–${chartValue(b)}" + (mids?.getOrNull(i)?.let { " (typical ${chartValue(it)})" } ?: ""), if (a == null) "" else unit, points, labels)
        })
        Canvas(Modifier.fillMaxWidth().height(height).pointerInput(lows.size) {
            detectTapGestures { o -> if (lows.isNotEmpty()) slotAt(o.x, size.width, lows.size).let { sel = if (sel == it) null else it } }
        }) {
            val all = (lows + highs).filterNotNull()
            if (all.isEmpty()) return@Canvas
            val lo = all.min() - 5; val hi = all.max() + 5
            fun y(v: Float) = size.height - (v - lo) / (hi - lo) * size.height
            val slot = size.width / lows.size
            val bw = slot * 0.42f
            listOf(60f, 100f, 140f).filter { it in lo..hi }.forEach { drawLine(grid, Offset(0f, y(it)), Offset(size.width, y(it)), 1.dp.toPx()) }
            lows.indices.forEach { i ->
                val a = lows[i]; val b = highs.getOrNull(i)
                if (a != null && b != null) {
                    drawRoundRect(Brush.verticalGradient(colors, startY = y(b), endY = y(a)),
                        Offset(i * slot + (slot - bw) / 2, y(b)), Size(bw, (y(a) - y(b)).coerceAtLeast(3f)), CornerRadius(bw / 2))
                }
                mids?.getOrNull(i)?.let { drawCircle(dot, 3.dp.toPx(), Offset(i * slot + slot / 2, y(it))) }
            }
        }
        Row(Modifier.fillMaxWidth()) {
            labels.forEach { Text(it, Modifier.weight(1f), fontSize = 10.sp, textAlign = TextAlign.Center, maxLines = 1, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

/** Exact number for a chart value: thousands separators for big ones, one decimal for small. */
fun chartValue(v: Float): String = when {
    kotlin.math.abs(v) >= 100 -> "%,d".format(kotlin.math.round(v).toInt())
    kotlin.math.abs(v) >= 10 -> "%.0f".format(v)
    else -> "%.1f".format(v)
}

/** What a tap on point [i] says: "Mon 23 Nov: 7,799 steps". [points] are full names per point; [labels] the axis ticks. */
internal fun readoutText(i: Int, value: String, unit: String, points: List<String>?, labels: List<String>): String {
    val name = points?.getOrNull(i) ?: labels.getOrNull(i)?.takeIf { it.isNotBlank() }
    return (if (name != null) "$name: " else "") + value + if (unit.isNotEmpty()) " $unit" else ""
}

/** The value of the tapped bar or point, shown above the chart (tap again to hide). */
@Composable
internal fun Readout(text: String?) {
    if (text == null) { Text("Tap a bar or point for its exact value", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)); return }
    Text(text, fontSize = 12.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 8.dp, vertical = 2.dp))
}

/** Index of the slot under a tap, for [n] evenly spaced bars. */
internal fun slotAt(x: Float, width: Int, n: Int) = (x / (width.toFloat() / n)).toInt().coerceIn(0, n - 1)

/** "Mon 23 Nov" for a yyyy-MM-dd day, used in chart readouts. */
fun dayPoint(date: String): String = runCatching {
    val d = java.time.LocalDate.parse(date)
    "${d.dayOfWeek.name.take(3).lowercase().replaceFirstChar(Char::uppercase)} ${d.dayOfMonth} ${d.month.name.take(3).lowercase().replaceFirstChar(Char::uppercase)}"
}.getOrDefault(date)

/** Minutes as "7h 20m". */
fun hmMin(min: Float): String = app.lyfra.core.model.LyfraTime.hm((min * 60).toLong())
