package app.lyfra.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/*
 * The app's current look: big headline headers, soft tinted pills instead of bordered chips, bottom sheets
 * instead of dialogs, and real date/time pickers instead of typed "YYYY-MM-DD".
 */

/** A screen's top: large title, one line of what matters now, an optional ring and actions. */
@Composable
fun ScreenHeader(
    title: String, subtitle: String?, accent: List<Color>, modifier: Modifier = Modifier,
    progress: Float? = null, progressLabel: String? = null, trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(28.dp)
    Row(
        modifier.fillMaxWidth().clip(shape)
            .background(Brush.linearGradient(accent.map { it.copy(alpha = 0.16f) } + Color.Transparent))
            .padding(horizontal = 20.dp, vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        if (progress != null) ProgressRing(progress, accent.first(), progressLabel)
        trailing?.invoke(this)
    }
}

@Composable
fun ProgressRing(fraction: Float, color: Color, label: String?, size: androidx.compose.ui.unit.Dp = 56.dp) {
    val f by animateFloatAsState(fraction.coerceIn(0f, 1f), spring(stiffness = 120f), label = "ring")
    val track = MaterialTheme.colorScheme.surfaceVariant
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size)) {
            val w = 6.dp.toPx()
            drawArc(track, 0f, 360f, false, Offset(w / 2, w / 2), androidx.compose.ui.geometry.Size(this.size.width - w, this.size.height - w), style = Stroke(w))
            drawArc(color, -90f, 360f * f, false, Offset(w / 2, w / 2), androidx.compose.ui.geometry.Size(this.size.width - w, this.size.height - w), style = Stroke(w, cap = StrokeCap.Round))
        }
        label?.let { Text(it, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold) }
    }
}

/** Small tinted label: a date, a tag, a status. */
@Composable
fun Pill(text: String, color: Color = MaterialTheme.colorScheme.primary, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    var m = modifier.clip(CircleShape).background(color.copy(alpha = 0.12f))
    if (onClick != null) m = m.clickable(onClick = onClick)
    Text(text, m.padding(horizontal = 10.dp, vertical = 4.dp), color = color, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium, maxLines = 1)
}

/** A choice chip in the same style: filled when selected. */
@Composable
fun ChoicePill(text: String, selected: Boolean, color: Color = MaterialTheme.colorScheme.primary, onClick: () -> Unit) {
    val bg by animateColorAsState(if (selected) color else color.copy(alpha = 0.10f), label = "pill")
    Text(
        text, Modifier.clip(CircleShape).background(bg).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
        color = if (selected) Color.White else color, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1,
    )
}

/** Horizontal segmented switch (pill track with a filled selection). */
@Composable
fun Segmented(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEach { (k, l) ->
            val sel = k == selected
            val bg by animateColorAsState(if (sel) MaterialTheme.colorScheme.surface else Color.Transparent, label = "seg")
            Box(Modifier.weight(1f).clip(CircleShape).background(bg).clickable { onSelect(k) }.padding(vertical = 9.dp), contentAlignment = Alignment.Center) {
                Text(l, style = MaterialTheme.typography.labelLarge, fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                    color = if (sel) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
    }
}

/** Round, springy check. */
@Composable
fun RoundCheck(checked: Boolean, color: Color, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val fill by animateColorAsState(if (checked) color else Color.Transparent, label = "check")
    val s by animateFloatAsState(if (checked) 1f else 0.6f, spring(dampingRatio = 0.4f), label = "tick")
    Box(
        modifier.size(26.dp).clip(CircleShape).background(fill).border(2.dp, color, CircleShape).clickable(onClick = onToggle),
        contentAlignment = Alignment.Center,
    ) { if (checked) Text("✓", Modifier.scale(s), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
}

/** Section title inside a list, with a count. */
@Composable
fun ListHeader(text: String, count: Int? = null, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 2.dp, start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text.uppercase(), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = color, letterSpacing = 1.sp)
        count?.let { Spacer(Modifier.width(8.dp)); Text("$it", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.outline) }
    }
}

/** Bottom sheet with a title and scrolling content: used instead of dialogs for editing. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditSheet(title: String, onDismiss: () -> Unit, actions: @Composable RowScope.() -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 20.dp).navigationBarsPadding()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                actions()
            }
            Spacer(Modifier.height(8.dp))
            Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp), content = content)
        }
    }
}

/** Material date picker in a dialog. Dates are local "YYYY-MM-DD". */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PickDate(initial: String?, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val start = runCatching { LocalDate.parse(initial) }.getOrNull()?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli()
    val st = rememberDatePickerState(initialSelectedDateMillis = start)
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = { st.selectedDateMillis?.let { onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toString()) }; onDismiss() }) { Text("Set") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    ) { DatePicker(st) }
}

/** Material time picker in a dialog. Times are "HH:MM". */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PickTime(initial: String?, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val (h, m) = initial?.split(":")?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 2 }?.let { it[0] to it[1] } ?: (9 to 0)
    val st = rememberTimePickerState(h, m, is24Hour = false)
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = { onPick("%02d:%02d".format(java.util.Locale.ROOT, st.hour, st.minute)); onDismiss() }) { Text("Set") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        text = { TimePicker(st) },
    )
}

/** "18:00" → "6 pm", "09:30" → "9:30 am". */
fun friendlyTime(hhmm: String): String {
    val (h, m) = hhmm.split(":").map { it.toIntOrNull() ?: 0 }.let { (it.getOrNull(0) ?: 0) to (it.getOrNull(1) ?: 0) }
    val h12 = if (h % 12 == 0) 12 else h % 12
    return "$h12${if (m == 0) "" else ":%02d".format(m)} ${if (h < 12) "am" else "pm"}"
}

/** "2026-12-04" → "Tomorrow" / "Mon 7 Dec" / "Yesterday". */
fun friendlyDate(date: String, today: LocalDate): String {
    val d = runCatching { LocalDate.parse(date) }.getOrNull() ?: return date
    val diff = java.time.temporal.ChronoUnit.DAYS.between(today, d)
    return when (diff) {
        0L -> "Today"; 1L -> "Tomorrow"; -1L -> "Yesterday"
        else -> d.dayOfWeek.name.take(3).lowercase().replaceFirstChar(Char::uppercase) + " ${d.dayOfMonth} " +
            d.month.name.take(3).lowercase().replaceFirstChar(Char::uppercase) + (if (d.year != today.year) " ${d.year}" else "")
    }
}

/** A round tinted badge holding an emoji: the leading icon of list rows. */
@Composable
fun IconBadge(emoji: String, color: Color, size: androidx.compose.ui.unit.Dp = 40.dp) {
    Box(Modifier.size(size).clip(CircleShape).background(color.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
        Text(emoji, fontSize = (size.value * 0.45f).sp)
    }
}

/** One list item: badge, title and subtitle, a value on the right. */
@Composable
fun ListItemRow(
    emoji: String, color: Color, title: String, subtitle: String?, trailing: String?,
    trailingColor: Color = Color.Unspecified, trailingSub: String? = null, onClick: (() -> Unit)? = null,
) {
    var m = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
    if (onClick != null) m = m.clickable(onClick = onClick)
    Row(m.padding(vertical = 8.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBadge(emoji, color)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            subtitle?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
        }
        if (trailing != null) Column(horizontalAlignment = Alignment.End) {
            Text(trailing, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold, color = trailingColor)
            trailingSub?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

/** A thin rounded progress bar. */
@Composable
fun MiniMeter(fraction: Float, color: Color, modifier: Modifier = Modifier) {
    val f by animateFloatAsState(fraction.coerceIn(0f, 1f).let { if (it.isNaN()) 0f else it }, spring(), label = "meter")
    Box(modifier.height(6.dp).clip(CircleShape).background(color.copy(alpha = 0.15f))) {
        Box(Modifier.fillMaxWidth(f).height(6.dp).clip(CircleShape).background(color))
    }
}

/** A soft tinted panel inside a card, for grouping a few rows. */
@Composable
fun Panel(color: Color, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(color.copy(alpha = 0.07f)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
}

/**
 * Today's date that moves on by itself: re-read whenever the app comes back to the foreground and at midnight,
 * so a screen left open overnight doesn't keep showing yesterday.
 */
@Composable
fun rememberCurrentDay(): LocalDate {
    val zone = app.lyfra.core.model.LyfraTime.ZONE
    var day by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(LocalDate.now(zone)) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { day = LocalDate.now(zone); onPauseOrDispose { } }
    androidx.compose.runtime.LaunchedEffect(day) {
        val next = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        kotlinx.coroutines.delay((next - System.currentTimeMillis()).coerceAtLeast(0) + 1_000)
        day = LocalDate.now(zone)
    }
    return day
}
