package app.lyfra.ui.money

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.lyfra.core.data.entity.SpendLabelEntity
import app.lyfra.ui.components.Muted
import app.lyfra.ui.components.Palette
import app.lyfra.ui.components.SectionCard
import app.lyfra.util.Money

/** An icon for a spending category, by keyword (works for the user's own labels too). */
fun categoryIcon(c: String): String {
    val k = c.lowercase()
    return listOf(
        "veg" to "🥦", "fruit" to "🍎", "fish" to "🐟", "chicken" to "🍗", "meat" to "🥩", "grocer" to "🛒", "milk" to "🥛", "dairy" to "🥛",
        "fuel" to "⛽", "petrol" to "⛽", "gift" to "🎁", "medic" to "💊", "pharma" to "💊", "health" to "🩺", "cloth" to "👕", "jewel" to "💍",
        "subscri" to "🔁", "delivery" to "🛵", "dining" to "🍽", "restaurant" to "🍽", "shop" to "🛍", "bill" to "🧾", "rent" to "🏠",
        "travel" to "✈️", "cab" to "🚕", "transport" to "🚌", "invest" to "📈", "transfer" to "↔️", "reimburs" to "↩️", "education" to "📚",
        "entertain" to "🎬", "fitness" to "🏋️", "gym" to "🏋️", "local" to "🏪", "refund" to "↩️",
    ).firstOrNull { k.contains(it.first) }?.second ?: "🏷️"
}

/**
 * Your payee → category rules ("payments to this vendor are Vegetables"), as category cards with this
 * month's total, each rule removable, and new rules addable. Claude adds them too (label_spends).
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun SpendLabelsCard(
    labels: List<SpendLabelEntity>, totals: Map<String, Long>,
    onAdd: (match: String, label: String) -> Unit, onRemove: (SpendLabelEntity) -> Unit,
) {
    var open by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf(false) }
    SectionCard("Your spend labels", accent = app.lyfra.ui.theme.Grad.money) {
        val byLabel = labels.groupBy { it.label }.toSortedMap(compareByDescending<String> { totals[it] ?: 0L }.thenBy { it })
        if (byLabel.isEmpty()) Muted("Tell your AI what payments are for (\"payments to Fresh Catch are fish\"), or add a rule here. New spends to that payee get the category automatically.")
        val entries = byLabel.entries.toList()
        val active = entries.filter { (totals[it.key] ?: 0L) > 0 }
        val idle = entries.filter { (totals[it.key] ?: 0L) <= 0 }
        val monthTotal = active.sumOf { totals[it.key] ?: 0L }.coerceAtLeast(1L)
        active.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { (label, rules) ->
                    val i = entries.indexOfFirst { it.key == label }
                    val color = Palette.series[i % Palette.series.size]
                    val sel = open == label
                    val total = totals[label] ?: 0L
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(20.dp)).background(color.copy(alpha = if (sel) 0.26f else 0.12f))
                        .clickable { open = if (sel) null else label }.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(categoryIcon(label), style = MaterialTheme.typography.titleMedium)
                            Text(" $label", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                        Text(Money.rupees(total), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        app.lyfra.ui.components.MiniMeter(total.toFloat() / monthTotal, color, Modifier.fillMaxWidth())
                        Text("${rules.size} payee${if (rules.size == 1) "" else "s"}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (pair.size == 1) androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
            }
        }
        if (idle.isNotEmpty()) {
            Text("No spend this month", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp))
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                idle.forEach { (label, _) ->
                    app.lyfra.ui.components.ChoicePill("${categoryIcon(label)} $label", open == label, MaterialTheme.colorScheme.onSurfaceVariant) {
                        open = if (open == label) null else label
                    }
                }
            }
        }
        open?.let { label ->
            labels.filter { it.label == label }.forEach { r ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Payee contains \"${r.match}\"", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { onRemove(r) }) { Text("Remove", color = app.lyfra.ui.theme.StatusColors.bad) }
                }
            }
        }
        OutlinedButton(onClick = { adding = true }) { Text("+ Add a rule") }
    }
    if (adding) {
        var match by remember { mutableStateOf("") }
        var label by remember { mutableStateOf("") }
        val ok = match.trim().count { it.isLetter() } >= 3 && label.isNotBlank()
        app.lyfra.ui.components.EditSheet("New spend label", { adding = false }, actions = {
            androidx.compose.material3.Button(enabled = ok, onClick = { onAdd(match.trim(), label.trim()); adding = false },
                shape = androidx.compose.foundation.shape.CircleShape) { Text("Save") }
        }) {
            OutlinedTextField(match, { match = it }, label = { Text("Payee name contains") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp))
            OutlinedTextField(label, { label = it }, label = { Text("Category (e.g. Vegetables)") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp))
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                labels.map { it.label }.distinct().forEachIndexed { i, l ->
                    app.lyfra.ui.components.ChoicePill("${categoryIcon(l)} $l", label == l, Palette.series[i % Palette.series.size]) { label = l }
                }
            }
            Muted("At least 3 letters, so one rule can't relabel everything.")
        }
    }
}
