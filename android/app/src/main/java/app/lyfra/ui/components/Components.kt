package app.lyfra.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.materialIcon
import androidx.compose.material.icons.materialPath
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * Rounded "glass" card with a soft gradient tint in the section's colours and a small gradient
 * accent bar beside the title.
 */
@Composable
fun SectionCard(
    title: String,
    modifier: Modifier = Modifier,
    accent: List<Color> = app.lyfra.ui.theme.Grad.day,
    onClick: (() -> Unit)? = null,
    /** Shown at the right end of the title row (e.g. a card's own day stepper). */
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    // Clean white card with a soft shadow and a faint wash of the section colour in one corner.
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(28.dp)
    val tint = androidx.compose.ui.graphics.Brush.radialGradient(
        listOf(accent.first().copy(alpha = 0.09f), Color.Transparent), radius = 700f, center = androidx.compose.ui.geometry.Offset(0f, 0f),
    )
    var m = modifier.fillMaxWidth()
        .shadow(6.dp, shape, ambientColor = accent.first().copy(alpha = 0.25f), spotColor = accent.first().copy(alpha = 0.18f))
        .clip(shape)
        .background(MaterialTheme.colorScheme.surface)
        .background(tint)
    if (onClick != null) m = m.clickable(onClick = onClick)
    Column(m.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(androidx.compose.foundation.shape.CircleShape)
                .background(androidx.compose.ui.graphics.Brush.linearGradient(accent)))
            androidx.compose.foundation.layout.Spacer(Modifier.size(10.dp))
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp,
                maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            trailing?.invoke()
            // Space so a card's own › (open) isn't right against the › of its day stepper.
            if (trailing != null && onClick != null) androidx.compose.foundation.layout.Spacer(Modifier.size(14.dp))
            if (onClick != null) Text("›", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.outline)
        }
        content()
    }
}

@Composable
fun KeyValue(key: String, value: String, valueColor: Color = Color.Unspecified) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
        Text(key, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = valueColor, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun Muted(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Core icons have no battery glyph; this tiny one avoids pulling in material-icons-extended. */
val BatteryIcon: ImageVector by lazy {
    materialIcon(name = "Lyfra.Battery") {
        materialPath {
            moveTo(15.67f, 4f); horizontalLineTo(14f); verticalLineTo(2f); horizontalLineToRelative(-4f)
            verticalLineToRelative(2f); horizontalLineTo(8.33f)
            curveTo(7.6f, 4f, 7f, 4.6f, 7f, 5.33f); verticalLineToRelative(15.33f)
            curveTo(7f, 21.4f, 7.6f, 22f, 8.33f, 22f); horizontalLineToRelative(7.33f)
            curveToRelative(0.74f, 0f, 1.34f, -0.6f, 1.34f, -1.33f); verticalLineTo(5.33f)
            curveTo(17f, 4.6f, 16.4f, 4f, 15.67f, 4f); close()
        }
    }
}

@Suppress("unused")
private val keepIconsImport = Icons.Filled
