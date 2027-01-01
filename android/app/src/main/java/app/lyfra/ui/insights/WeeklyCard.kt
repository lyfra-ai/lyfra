package app.lyfra.ui.insights

import androidx.compose.foundation.background
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.lyfra.insights.WeeklyReport
import app.lyfra.ui.components.Muted
import app.lyfra.ui.components.SectionCard
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import app.lyfra.ui.theme.StatusColors

/** The weekly report card: health, money, habits, streaks, highlights and one focus for next week. */
@Composable
fun WeeklyCard(r: WeeklyReport, onPrev: (() -> Unit)? = null, onNext: (() -> Unit)? = null) {
    SectionCard("Week ${r.title}", accent = app.lyfra.ui.theme.Grad.day) {
        if (onPrev != null || onNext != null) Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { onPrev?.invoke() }, enabled = onPrev != null) {
                androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous week")
            }
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                app.lyfra.ui.components.Pill(if (r.metrics.optInt("days_covered") < 7) "${r.metrics.optInt("days_covered")} of 7 days so far" else "Full week")
            }
            IconButton(onClick = { onNext?.invoke() }, enabled = onNext != null) {
                androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next week")
            }
        }
        val ctx = androidx.compose.ui.platform.LocalContext.current
        val noteTick by app.lyfra.util.WeeklyNote.changes.collectAsState()
        val note = androidx.compose.runtime.remember(r.weekStart, noteTick) { app.lyfra.util.WeeklyNote.get(ctx, r.weekStart.toString()) }
        note?.let {
            app.lyfra.ui.components.Panel(androidx.compose.ui.graphics.Color(0xFF7C3AED)) {
                Text("💬 Your AI on your week", style = MaterialTheme.typography.labelMedium, color = androidx.compose.ui.graphics.Color(0xFF7C3AED), fontWeight = FontWeight.SemiBold)
                Text(it, style = MaterialTheme.typography.bodyMedium)
            }
        }
        r.focus?.let {
            app.lyfra.ui.components.Panel(MaterialTheme.colorScheme.primary) {
                Text("🎯 Focus for next week", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                Text(it, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            }
        }
        val ofN = Regex("""^(\d+) of (\d+)""")
        r.sections.forEach { s ->
            Text(s.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
            s.rows.chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { row ->
                        val color = when (row.good) { true -> StatusColors.good; false -> StatusColors.warn; null -> MaterialTheme.colorScheme.onSurface }
                        Column(Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)).padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(row.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                            Text(row.value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = color)
                            ofN.find(row.value)?.let { m ->
                                val (x, n) = m.destructured
                                app.lyfra.ui.components.MiniMeter(x.toFloat() / n.toFloat().coerceAtLeast(1f),
                                    if (row.good == null) MaterialTheme.colorScheme.primary else color, Modifier.fillMaxWidth().padding(vertical = 2.dp))
                            }
                            row.note?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
        if (r.highlights.isNotEmpty()) {
            Text("Highlights", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
            r.highlights.forEach { Text("✨ $it", style = MaterialTheme.typography.bodyMedium) }
        }
        Muted("From your own data only; days with nothing recorded are left out.")
    }
}
