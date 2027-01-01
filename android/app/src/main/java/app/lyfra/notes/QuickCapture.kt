package app.lyfra.notes

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.service.quicksettings.TileService
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import app.lyfra.core.data.LyfraDatabase
import app.lyfra.util.Inbox
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

/**
 * Quick capture: a small card (from the Quick Settings tile or the widget) that sends a note, a dictated
 * voice note or a photo straight to Claude's Chat inbox, without opening the app. Start with voice=true to dictate at once.
 */
@AndroidEntryPoint
class QuickCaptureActivity : ComponentActivity() {
    @Inject lateinit var db: LyfraDatabase

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val voiceFirst = intent.getBooleanExtra(EXTRA_VOICE, false)
        setContent {
            app.lyfra.ui.theme.LyfraTheme {
                var text by remember { mutableStateOf("") }
                var photo by remember { mutableStateOf<Uri?>(null) }
                var sending by remember { mutableStateOf(false) }
                val focus = remember { FocusRequester() }
                val speak = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
                    r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { said -> text = listOf(text.trim(), said).filter { it.isNotEmpty() }.joinToString(" ") }
                }
                fun dictate() = runCatching {
                    speak.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        .putExtra(RecognizerIntent.EXTRA_PROMPT, "Note for your AI"))
                }.onFailure { Toast.makeText(this, "No voice typing on this phone", Toast.LENGTH_SHORT).show() }
                val shot = remember { File(File(cacheDir, "camera").apply { mkdirs() }, "capture.jpg") }
                val shotUri = remember { FileProvider.getUriForFile(this, "$packageName.files", shot) }
                val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) photo = shotUri }
                val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u -> if (u != null) photo = u }
                LaunchedEffect(Unit) { if (voiceFirst) dictate() else runCatching { focus.requestFocus() } }

                // The window itself is transparent (theme), so only this rounded card shows: no square behind it.
                Surface(Modifier.fillMaxWidth().padding(16.dp), shape = RoundedCornerShape(28.dp),
                    color = MaterialTheme.colorScheme.surface, border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Note for your AI", style = MaterialTheme.typography.titleLarge)
                        Text("Goes to the Chat inbox; your AI handles it next time you talk.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().heightIn(min = 96.dp).focusRequester(focus),
                            shape = RoundedCornerShape(16.dp),
                            placeholder = { Text("Ate 2 dosas and filter coffee… / Did legs, squats 80×5…") })
                        if (photo != null) Text("📷 Photo attached", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val pad = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 8.dp)
                            androidx.compose.material3.FilledTonalButton(onClick = { dictate() }, Modifier.weight(1f), contentPadding = pad) { Text("🎤 Speak", maxLines = 1) }
                            androidx.compose.material3.FilledTonalButton(onClick = { runCatching { camera.launch(shotUri) } }, Modifier.weight(1f), contentPadding = pad) { Text("📷 Camera", maxLines = 1) }
                            androidx.compose.material3.FilledTonalButton(onClick = { pick.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                                Modifier.weight(1f), contentPadding = pad) { Text("🖼 Photo", maxLines = 1) }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            androidx.compose.material3.TextButton(onClick = { finish() }, Modifier.weight(1f)) { Text("Cancel") }
                            Button(modifier = Modifier.weight(1f), enabled = !sending && (text.isNotBlank() || photo != null), onClick = {
                                sending = true
                                lifecycleScope.launch {
                                    val ok = withContext(Dispatchers.IO) {
                                        runCatching { Inbox.send(this@QuickCaptureActivity, db, text, photo?.let { Inbox.savePhoto(this@QuickCaptureActivity, it) }) }.isSuccess
                                    }
                                    shot.delete()
                                    Toast.makeText(this@QuickCaptureActivity, if (ok) "Sent to your AI's inbox" else "Couldn't save it", Toast.LENGTH_SHORT).show()
                                    if (ok) finish() else sending = false
                                }
                            }) { Text("Send") }
                        }
                    }
                }
            }
        }
    }

    companion object {
        const val EXTRA_VOICE = "voice"
        fun intent(ctx: android.content.Context, voice: Boolean = false) =
            Intent(ctx, QuickCaptureActivity::class.java).putExtra(EXTRA_VOICE, voice).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }
}

/** Quick Settings tile: "Note for your AI". */
class QuickCaptureTile : TileService() {
    override fun onClick() {
        super.onClick()
        val i = QuickCaptureActivity.intent(this)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 9500, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated") startActivityAndCollapse(i)
        }
    }
}
