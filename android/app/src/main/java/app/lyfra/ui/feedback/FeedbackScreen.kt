package app.lyfra.ui.feedback

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import app.lyfra.sync.RelaySync
import app.lyfra.ui.components.ChoicePill
import app.lyfra.ui.components.Muted
import app.lyfra.ui.components.SectionCard
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.launch

@HiltViewModel
class FeedbackViewModel @Inject constructor(val relay: RelaySync) : ViewModel()

/** Tell the developer about a bug or an idea. Sent to the relay and kept there (Cloudflare). */
@Composable
fun FeedbackScreen(padding: PaddingValues, vm: FeedbackViewModel = hiltViewModel()) {
    var kind by rememberSaveable { mutableStateOf("bug") }
    var text by rememberSaveable { mutableStateOf("") }
    var contact by rememberSaveable { mutableStateOf("") }
    var sending by rememberSaveable { mutableStateOf(false) }
    var status by rememberSaveable { mutableStateOf<String?>(null) }
    var sent by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Column(
        Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (sent) SectionCard("Thanks!", accent = app.lyfra.ui.theme.Grad.food) {
            Text("Your feedback was sent to the Lyfra developer, who reads every report.", style = MaterialTheme.typography.bodyMedium)
            Button(onClick = { sent = false; text = ""; status = null }) { Text("Send more") }
        } else SectionCard("Send feedback", accent = app.lyfra.ui.theme.Grad.hero) {
            Muted("Found something broken, or have an idea? Write it here.")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("bug" to "🐞 Something's wrong", "idea" to "💡 Idea", "other" to "💬 Other").forEach { (k, l) ->
                    ChoicePill(l, kind == k) { kind = k }
                }
            }
            OutlinedTextField(
                text, { text = it.take(4000) }, Modifier.fillMaxWidth().heightIn(min = 150.dp), shape = RoundedCornerShape(16.dp),
                placeholder = { Text(if (kind == "bug") "What happened, and what did you expect?" else "Tell us what you have in mind") },
            )
            OutlinedTextField(
                contact, { contact = it.take(200) }, Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(16.dp),
                label = { Text("Email or handle (optional)") },
            )
            Muted("Goes to the Lyfra developer, with only the app version and phone model. Nothing else from your phone is included.")
            Button(
                enabled = !sending && text.isNotBlank(), modifier = Modifier.fillMaxWidth(),
                onClick = {
                    sending = true; status = null
                    scope.launch {
                        runCatching { vm.relay.sendFeedback(kind, text.trim(), contact.trim()) }
                            .onSuccess { sent = true }
                            .onFailure { status = "Couldn't send: ${it.message ?: "network error"}. Your text is kept; try again." }
                        sending = false
                    }
                },
            ) { Text(if (sending) "Sending…" else "Send") }
            status?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
    }
}
