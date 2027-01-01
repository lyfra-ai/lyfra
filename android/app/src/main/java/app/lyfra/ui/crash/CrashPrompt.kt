package app.lyfra.ui.crash

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.lyfra.util.CrashLog
import kotlinx.coroutines.launch

/**
 * After a crash, the next time the app opens: asks whether to send the crash report, showing exactly what
 * would be sent. "Always send" sends it without asking; "Never send" drops it. Changeable in Settings.
 */
@Composable
fun CrashPrompt() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var line by remember { mutableStateOf(CrashLog.pending(ctx)) }
    val mode = remember { CrashLog.mode(ctx) }
    LaunchedEffect(Unit) {
        when (mode) {
            CrashLog.Mode.ALWAYS -> { CrashLog.sendPending(ctx); line = null }
            CrashLog.Mode.NEVER -> { CrashLog.clearPending(ctx); line = null }
            CrashLog.Mode.ASK -> {}
        }
    }
    val shown = line ?: return
    if (mode != CrashLog.Mode.ASK) return
    var dontAsk by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { line = null },
        title = { Text("Lyfra closed unexpectedly") },
        text = {
            Column {
                Text("Send a crash report so it can be fixed? This is all it contains, plus the app version and phone model. None of your data.")
                Spacer(Modifier.height(10.dp))
                Text(shown, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(dontAsk, { dontAsk = it })
                    Text("Don't ask again", style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (dontAsk) CrashLog.setMode(ctx, CrashLog.Mode.ALWAYS)
                scope.launch { CrashLog.sendPending(ctx) }
                line = null
            }) { Text("Send") }
        },
        dismissButton = {
            TextButton(onClick = {
                if (dontAsk) CrashLog.setMode(ctx, CrashLog.Mode.NEVER) else CrashLog.clearPending(ctx)
                line = null
            }) { Text("Don't send") }
        },
    )
}
