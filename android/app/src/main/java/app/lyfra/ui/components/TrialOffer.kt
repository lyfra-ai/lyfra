package app.lyfra.ui.components

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.lyfra.sync.Trial

/**
 * "Try free for 2 weeks": shown only in builds that have a trial relay, and only while no relay is saved.
 * Says plainly what a trial means before anything connects; [onStart] runs after the person agrees.
 */
@Composable
fun TrialOffer(onStart: () -> Unit) {
    if (!Trial.available) return
    var ask by remember { mutableStateOf(false) }
    Text("No relay yet? You can try Lyfra with your AI first.", style = MaterialTheme.typography.bodyMedium)
    OutlinedButton(onClick = { ask = true }) { Text("Try free for 2 weeks") }
    if (ask) AlertDialog(
        onDismissRequest = { ask = false },
        title = { Text("Try Lyfra free for 2 weeks") },
        text = {
            Text(
                "This connects your phone to a trial relay run by Lyfra's developer, so you can use Lyfra with your AI before setting up your own relay.\n\n" +
                    "• Your data stays on this phone. The trial relay stores none of it.\n\n" +
                    "• Your AI's questions and this phone's answers pass through the trial relay in readable form on their way. So for these two weeks you are trusting the person who runs it. With your own relay, nobody else is in between.\n\n" +
                    "• Like any relay, it could also send your phone the same requests your AI can: read the data Lyfra shares with your AI, add or change entries such as notes, food and reminders, and show you notifications. Photos, health-record pages, Do Not Disturb and app pauses are switched off while you are on the trial.\n\n" +
                    "• It stops ${Trial.DAYS} days after your first connection. Setting up your own relay is free and takes about ten minutes; you can switch at any time in Settings → AI connection.",
            )
        },
        confirmButton = { TextButton(onClick = { ask = false; onStart() }) { Text("Start trial") } },
        dismissButton = { TextButton(onClick = { ask = false }) { Text("Not now") } },
    )
}

/** Days left on the trial, asked from the trial relay. [tick] changes when the saved relay or token changes. */
@Composable
fun TrialNote(token: String?, tick: Int = 0) {
    var status by remember { mutableStateOf<Trial.Status?>(null) }
    LaunchedEffect(token, tick) { status = Trial.status(token) }
    Text(
        Trial.line(status) + if (status?.state != "ended") " To move to your own relay: type its address above, tap Generate token, then Save." else "",
        style = MaterialTheme.typography.bodySmall,
        color = if (status?.state == "ended" || status?.open == false || (status?.state == "active" && (status?.daysLeft ?: 9) <= 3)) app.lyfra.ui.theme.StatusColors.warn else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
