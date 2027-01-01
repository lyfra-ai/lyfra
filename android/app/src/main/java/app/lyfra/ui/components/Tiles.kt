package app.lyfra.ui.components

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lyfra.core.data.entity.InsightEntity
import app.lyfra.ui.theme.Grad

/** A learned fact as a headline value: big number, short label, full sentence on tap. */
data class Tile(val group: String, val big: String, val small: String, val body: String?)

fun InsightEntity.toTile(): Tile {
    val o = runCatching { org.json.JSONObject(dataJson.orEmpty()) }.getOrNull()
    val big = o?.optString("big")?.takeIf { it.isNotEmpty() }
    return Tile(
        group = o?.optString("group")?.takeIf { it.isNotEmpty() } ?: "Other",
        big = big ?: title,
        small = o?.optString("small")?.takeIf { it.isNotEmpty() } ?: if (big == null) "tap for details" else title,
        body = body,
    )
}

private fun emoji(group: String) = when (group) {
    "Rhythm" -> "🌙"; "Health" -> "💪"; "Phone" -> "📱"; "Money" -> "💸"; "Work" -> "💼"
    "Connections" -> "🔗"; "Mood" -> "🙂"; "Places" -> "📍"; "Weather" -> "🌦"; else -> "✨"
}

private fun colors(group: String) = when (group) {
    "Rhythm" -> Grad.sleep; "Health" -> Grad.activity; "Phone" -> Grad.phone; "Money" -> Grad.money
    "Work" -> Grad.day; "Mood" -> Grad.food; "Places" -> Grad.calls; else -> Grad.insight
}

/** Two tiles per row. Tapping a tile shows its sentence (when [expandable]). */
@Composable
fun TileGrid(tiles: List<Tile>, expandable: Boolean = true) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        tiles.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                row.forEach { t -> TileCard(t, expandable, Modifier.weight(1f)) }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
fun TileCard(t: Tile, expandable: Boolean, modifier: Modifier = Modifier) {
    var open by remember(t) { mutableStateOf(false) }
    val c = colors(t.group)
    Column(
        modifier.clip(RoundedCornerShape(18.dp))
            .background(Brush.linearGradient(c.map { it.copy(alpha = 0.14f) }))
            .then(if (expandable && t.body != null) Modifier.clickable { open = !open } else Modifier)
            .padding(12.dp)
            .animateContentSize(),
    ) {
        Text("${emoji(t.group)}  ${t.group}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        Text(
            t.big, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = c.last().let { Color(it.red * 0.75f, it.green * 0.75f, it.blue * 0.75f) },
        )
        Text(t.small, style = MaterialTheme.typography.bodySmall, maxLines = if (open) 3 else 2, overflow = TextOverflow.Ellipsis)
        if (open && t.body != null) {
            Spacer(Modifier.height(6.dp))
            Text(t.body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
