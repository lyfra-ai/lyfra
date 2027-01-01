package app.lyfra.winddown

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import app.lyfra.core.model.LyfraTime
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The pause before a chosen app opens, or the soft bedtime reminder on top of it. */
class WindDownActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pkg = intent.getStringExtra("pkg") ?: return finish()
        val mode = intent.getStringExtra("mode") ?: "pause_night"
        val cfg = WindDown.config(this)
        val appName = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault("this app")
        val usedMin = WindDown.usedTodayMin(this, setOf(pkg))
        val sleepLine = mutableStateOf<String?>(null)
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) { sleepLine.value = WindDown.sleepIfNow(this@WindDownActivity) }
        setContent {
            app.lyfra.ui.theme.LyfraTheme {
                Screen(mode, appName, usedMin, cfg, sleepLine.value,
                    onContinue = { why ->
                        why?.let { WindDown.countWhy(this, it) }
                        // After the pause it's yours for 10 minutes; a bedtime reminder comes back after 5.
                        WindDown.allowUntil(this, pkg, System.currentTimeMillis() + (if (mode == "overlay") 5 else 10) * 60_000L)
                        finish()
                    },
                    onClose = {
                        WindDown.allowUntil(this, pkg, 0)
                        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        finish()
                    })
            }
        }
    }
}

@Composable
internal fun Screen(mode: String, app: String, usedMin: Int, cfg: WindDown.Config, sleepLine: String?, onContinue: (String?) -> Unit, onClose: () -> Unit) {
    val total = if (mode == "overlay") 0 else cfg.pauseSec.coerceIn(3, 60)
    var left by remember { mutableIntStateOf(total) }
    var why by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { while (left > 0) { delay(1_000); left-- } }
    // In the phone's own 12/24-hour format, so "23:27" never reads as morning on a 12-hour phone.
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val now = java.time.format.DateTimeFormatter.ofPattern(if (android.text.format.DateFormat.is24HourFormat(ctx)) "HH:mm" else "h:mm a")
        .format(java.time.ZonedDateTime.now(LyfraTime.ZONE))
    Box(Modifier.fillMaxSize().background(Color(0xF20B1020)).padding(28.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(now, color = Color.White, fontSize = 44.sp, fontWeight = FontWeight.Light)
            Text(
                when (mode) {
                    "overlay" -> "Still on $app"
                    "pause_budget" -> "Opening $app"
                    else -> "Opening $app"
                }, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold,
            )
            val lines = listOfNotNull(
                "$usedMin min on $app today" + if (cfg.budgetMin > 0) " (your budget for these apps: ${cfg.budgetMin} min)" else "",
                sleepLine.takeIf { mode != "pause_budget" },
            )
            lines.forEach { Text(it, color = Color(0xFFCBD5E1), textAlign = TextAlign.Center) }
            if (total > 0 && left > 0) {
                Spacer(Modifier.height(8.dp))
                Box(contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(progress = { left / total.toFloat() }, modifier = Modifier.size(96.dp), color = Color(0xFF818CF8), strokeWidth = 6.dp)
                    Text("$left", color = Color.White, fontSize = 28.sp)
                }
                Text(if (left % 8 < 4) "Breathe in…" else "…and out", color = Color(0xFFCBD5E1))
            }
            if (cfg.askWhy && mode != "overlay") {
                Text("Why are you opening it?", color = Color.White)
                // Each chip on one line; the row wraps to a second line on narrow screens instead of breaking words.
                @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                androidx.compose.foundation.layout.FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    listOf("Bored", "Habit", "A message", "Need something").forEach { w ->
                        androidx.compose.material3.FilterChip(why == w, { why = w }, { Text(w, maxLines = 1, softWrap = false) })
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Button(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text(if (mode == "overlay") "Close $app" else "Don't open it") }
            OutlinedButton(onClick = { onContinue(why) }, enabled = left == 0, modifier = Modifier.fillMaxWidth()) {
                Text(when { left > 0 -> "Continue in $left s"; mode == "overlay" -> "5 more minutes"; else -> "Continue to $app" }, color = Color.White)
            }
        }
    }
}
