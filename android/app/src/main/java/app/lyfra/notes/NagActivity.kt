package app.lyfra.notes

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import app.lyfra.core.data.LyfraDatabase
import app.lyfra.sync.RelaySync
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** Full-screen card for a task that has used up its snoozes: Start / Done / Tomorrow. */
@AndroidEntryPoint
class NagActivity : ComponentActivity() {
    @Inject lateinit var db: LyfraDatabase
    @Inject lateinit var sync: RelaySync

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) }
        val id = intent.getStringExtra(Nag.EXTRA_ID) ?: return finish()
        setContent {
            var title by remember { mutableStateOf("") }
            var line by remember { mutableStateOf("") }
            androidx.compose.runtime.LaunchedEffect(id) {
                withContext(Dispatchers.IO) { db.plans().allTodos().firstOrNull { it.id == id } }?.let { t ->
                    title = t.title
                    line = "Reminded ${t.nags} time${if (t.nags == 1) "" else "s"}" + (if (t.snoozes > 0) ", snoozed ${t.snoozes}" else "") + "."
                } ?: finish()
            }
            fun act(a: String) = lifecycleScope.launch { withContext(Dispatchers.IO) { Nag.act(this@NagActivity, db, sync, a, id) }; finish() }
            Box(Modifier.fillMaxSize().background(Color(0xFF1E1B4B)).padding(28.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text("📝", fontSize = 48.sp)
                    Text(title, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
                    Text(line, color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodyMedium)
                    Button(onClick = { act(Nag.A_START) }, modifier = Modifier.fillMaxWidth()) { Text("Start now") }
                    Button(onClick = { act(Nag.A_DONE) }, modifier = Modifier.fillMaxWidth()) { Text("Done") }
                    OutlinedButton(onClick = { act(Nag.A_TOMORROW) }, modifier = Modifier.fillMaxWidth()) { Text("Move to tomorrow", color = Color.White) }
                }
            }
        }
    }
}
