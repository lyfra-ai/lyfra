package app.lyfra.ui.healthfile

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.hilt.navigation.compose.hiltViewModel
import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.data.entity.HealthRecordEntity
import app.lyfra.core.model.LyfraTime
import app.lyfra.ui.components.ChoicePill
import app.lyfra.ui.components.EditSheet
import app.lyfra.ui.components.ListItemRow
import app.lyfra.ui.components.Muted
import app.lyfra.ui.components.Panel
import app.lyfra.ui.components.Pill
import app.lyfra.ui.components.SectionCard
import app.lyfra.util.HealthFile
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.time.LocalDate
import javax.inject.Inject

@HiltViewModel
class HealthFileViewModel @Inject constructor(
    private val db: LyfraDatabase,
    @ApplicationContext private val ctx: Context,
) : ViewModel() {
    val records = db.plans().observeHealthRecords().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val profile = db.plans().observeProfile().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val goals = db.plans().observeGoals().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    private val thumbs = LruCache<String, Bitmap>(12)

    suspend fun page(name: String, small: Boolean): Bitmap? {
        val k = "$name:$small"
        return thumbs.get(k) ?: withContext(Dispatchers.IO) { HealthFile.bitmap(ctx, name, if (small) 4 else 1) }?.also { if (small) thumbs.put(k, it) }
    }

    fun add(uris: List<Uri>, date: String, kind: String, title: String, notes: String?, done: (String?) -> Unit) = viewModelScope.launch {
        val err = withContext(Dispatchers.IO) {
            runCatching {
                val pages = HealthFile.importPages(ctx, uris)
                if (pages.isEmpty()) error("no pages")
                HealthFile.add(ctx, db, date, kind, title, notes, pages)
            }.onFailure { app.lyfra.util.CrashLog.record(ctx, "records", it) }.exceptionOrNull()
        }
        done(err?.let { "Couldn't add it (${it.javaClass.simpleName})." })
    }

    fun update(r: HealthRecordEntity) = viewModelScope.launch(Dispatchers.IO) { db.plans().upsertHealthRecord(r.copy(updatedAt = System.currentTimeMillis())) }
    fun delete(r: HealthRecordEntity) = viewModelScope.launch(Dispatchers.IO) { HealthFile.delete(ctx, db, r) }
    fun setProfile(values: Map<String, String?>) = viewModelScope.launch(Dispatchers.IO) { values.forEach { (k, v) -> HealthFile.setProfile(db, k, v) } }
}

private val FIELDS = listOf(
    "birth_year" to "Year of birth", "sex" to "Sex", "height_cm" to "Height (cm)", "blood_group" to "Blood group", "diet" to "Diet (e.g. non-veg, no pork)",
    "conditions" to "Conditions (one per line)", "allergies" to "Allergies (one per line)", "medications" to "Medicines: name, dose, when (one per line)",
    "family_history" to "Family history (one per line)", "doctor_notes" to "Anything else your doctor said",
)

@Composable
fun HealthFileScreen(padding: PaddingValues, vm: HealthFileViewModel = hiltViewModel()) {
    val ctx = LocalContext.current
    val records by vm.records.collectAsStateWithLifecycle()
    val profileRows by vm.profile.collectAsStateWithLifecycle()
    val goals by vm.goals.collectAsStateWithLifecycle()
    val profile = profileRows.associate { it.key to it.value }
    var editing by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var open by remember { mutableStateOf<HealthRecordEntity?>(null) }
    var info by remember { mutableStateOf<String?>(null) }
    var shotPath by rememberSaveable { mutableStateOf<String?>(null) }

    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(HealthFile.MAX_PAGES)) { if (it.isNotEmpty()) picked = it }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { if (it.isNotEmpty()) picked = it }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val f = shotPath?.let(::File)
        if (f != null && f.length() > 0) picked = listOf(FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)) else if (ok) info = "The camera didn't save the photo."
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, padding.calculateTopPadding() + 12.dp, 16.dp, padding.calculateBottomPadding() + 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text("My health file", style = MaterialTheme.typography.headlineSmall)
            Muted("Your conditions, medicines and reports, kept encrypted on this phone. Any assistant you connect reads them from the first message, and your AI reads new reports and pulls out the values.")
            info?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
        item {
            SectionCard("Profile", accent = app.lyfra.ui.theme.Grad.activity) {
                if (profile.isEmpty()) Muted("Nothing yet. Add conditions, allergies and medicines so advice fits you.")
                FIELDS.forEach { (k, label) ->
                    val v = profile[k] ?: return@forEach
                    val shown = if (k in HealthFile.LIST_KEYS) HealthFile.list(v).joinToString(" · ") else v
                    if (shown.isNotBlank()) Row { Text(label.substringBefore(" ("), Modifier.padding(end = 8.dp), style = MaterialTheme.typography.labelLarge); Text(shown, style = MaterialTheme.typography.bodyMedium) }
                }
                OutlinedButton(onClick = { editing = true }) { Text(if (profile.isEmpty()) "Add details" else "Edit") }
            }
        }
        item {
            SectionCard("Targets", accent = app.lyfra.ui.theme.Grad.food) {
                val shown = goals.filter { it.category == null }
                if (shown.isEmpty()) Muted("No targets yet. Set them in Settings → Goals & budgets, or ask your AI.")
                else Muted(shown.joinToString(" · ") { "${it.metric}: ${"%,.0f".format(it.target)}" } + ". Edit in Settings → Goals & budgets.")
            }
        }
        item {
            Text("Records", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                Pill("🖼 Photos") { photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                Pill("📄 PDF / files") { files.launch(arrayOf("application/pdf", "image/*")) }
                Pill("📷 Camera") {
                    val dir = File(ctx.cacheDir, "camera").apply { mkdirs() }
                    val f = File(dir, "record-${System.currentTimeMillis()}.jpg"); shotPath = f.absolutePath
                    runCatching { camera.launch(FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)) }.onFailure { info = "Couldn't open the camera." }
                }
            }
        }
        val list = records ?: emptyList()
        if (records != null && list.isEmpty()) item { Muted("No records yet: lab reports, prescriptions, scans, vaccination cards.") }
        list.groupBy { it.date.take(4) }.forEach { (year, rs) ->
            item { Text(year, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            rs.forEach { r ->
                item(key = r.id) {
                    val flagged = r.valuesJson?.let { runCatching { JSONArray(it) }.getOrNull() }?.let { a -> (0 until a.length()).count { a.getJSONObject(it).optString("flag").let { f -> f.isNotEmpty() && f != "normal" } } } ?: 0
                    ListItemRow(HealthFile.KIND_EMOJI[r.kind] ?: "📄", MaterialTheme.colorScheme.primary, r.title,
                        "${r.date} · ${HealthFile.KIND_LABEL[r.kind]} · ${HealthFile.pages(r).size} page${if (HealthFile.pages(r).size == 1) "" else "s"} · " + if (r.summary != null) "read by your AI ✓" else "waiting for your AI",
                        trailing = if (flagged > 0) "$flagged flagged" else null, trailingColor = MaterialTheme.colorScheme.error, onClick = { open = r })
                }
            }
        }
    }

    if (editing) ProfileSheet(profile, onDismiss = { editing = false }) { vm.setProfile(it); editing = false }
    if (picked.isNotEmpty()) AddSheet(picked.size, onDismiss = { picked = emptyList() }) { date, kind, title, notes, done ->
        vm.add(picked, date, kind, title, notes) { err -> info = err; done(); if (err == null) picked = emptyList() }
    }
    open?.let { r -> RecordDialog(records?.firstOrNull { it.id == r.id } ?: r, vm, onDismiss = { open = null }) }
}

@Composable
private fun ProfileSheet(profile: Map<String, String>, onDismiss: () -> Unit, onSave: (Map<String, String?>) -> Unit) {
    val values = remember { FIELDS.associate { (k, _) -> k to mutableStateOf(profile[k]?.let { v -> if (k in HealthFile.LIST_KEYS) HealthFile.list(v).joinToString("\n") else v } ?: "") } }
    EditSheet("Health profile", onDismiss, actions = {
        TextButton(onClick = onDismiss) { Text("Cancel") }
        TextButton(onClick = {
            onSave(values.mapValues { (k, s) ->
                val t = s.value.trim()
                if (k in HealthFile.LIST_KEYS) JSONArray(t.lines().map { it.trim() }.filter { it.isNotEmpty() }).toString() else t.ifEmpty { null }
            })
        }) { Text("Save") }
    }) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FIELDS.forEach { (k, label) ->
                var v by values[k]!!
                OutlinedTextField(v, { v = it }, label = { Text(label) }, singleLine = k !in HealthFile.LIST_KEYS && k != "doctor_notes", modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun AddSheet(count: Int, onDismiss: () -> Unit, onSave: (String, String, String, String?, () -> Unit) -> Unit) {
    var title by remember { mutableStateOf("") }
    var date by remember { mutableStateOf(LocalDate.now(LyfraTime.ZONE).toString()) }
    var kind by remember { mutableStateOf("lab") }
    var notes by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    val ok = title.isNotBlank() && Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(date)
    EditSheet("Add record ($count file${if (count == 1) "" else "s"})", onDismiss, actions = {
        TextButton(onClick = onDismiss, enabled = !saving) { Text("Cancel") }
        TextButton(onClick = { saving = true; onSave(date, kind, title.trim(), notes.trim().ifEmpty { null }) { saving = false } }, enabled = ok && !saving) { Text(if (saving) "Saving…" else "Save") }
    }) {
        OutlinedTextField(title, { title = it }, label = { Text("Title, e.g. Blood test – Thyrocare") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(date, { date = it }, label = { Text("Date on the report (YYYY-MM-DD)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            HealthFile.KINDS.forEach { k -> ChoicePill("${HealthFile.KIND_EMOJI[k]} ${HealthFile.KIND_LABEL[k]}", kind == k) { kind = k } }
        }
        OutlinedTextField(notes, { notes = it }, label = { Text("Notes (optional)") }, modifier = Modifier.fillMaxWidth())
        if (saving) Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.padding(end = 8.dp)); Muted("Encrypting pages…") }
    }
}

@Composable
private fun RecordDialog(r: HealthRecordEntity, vm: HealthFileViewModel, onDismiss: () -> Unit) {
    var zoom by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var title by remember(r.id) { mutableStateOf(r.title) }
    var date by remember(r.id) { mutableStateOf(r.date) }
    var notes by remember(r.id) { mutableStateOf(r.notes ?: "") }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${HealthFile.KIND_EMOJI[r.kind]} ${r.title}", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
                r.summary?.let { Panel(MaterialTheme.colorScheme.primary) { Text("Your AI's summary", style = MaterialTheme.typography.labelLarge); Text(it) } }
                    ?: Muted("Your AI hasn't read this yet. It will the next time you talk to it.")
                val values = r.valuesJson?.let { runCatching { JSONArray(it) }.getOrNull() }
                if (values != null && values.length() > 0) {
                    Text("Values", style = MaterialTheme.typography.titleSmall)
                    for (i in 0 until values.length()) {
                        val v = values.getJSONObject(i)
                        val flag = v.optString("flag").takeIf { it.isNotEmpty() && it != "normal" }
                        val range = listOfNotNull(v.opt("ref_low")?.takeIf { it != org.json.JSONObject.NULL }, v.opt("ref_high")?.takeIf { it != org.json.JSONObject.NULL }).joinToString("–")
                        Row {
                            Text(v.optString("name"), Modifier.weight(1f))
                            Text("${v.opt("value")} ${v.optString("unit")}" + (flag?.let { " ($it)" } ?: ""),
                                color = if (flag != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                        }
                        if (range.isNotEmpty()) Muted("normal $range")
                    }
                }
                HealthFile.pages(r).forEach { name ->
                    val bmp by produceState<Bitmap?>(null, name) { value = vm.page(name, small = true) }
                    bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxWidth().clickable { zoom = name }, contentScale = ContentScale.FillWidth) }
                        ?: Spacer(Modifier.height(120.dp))
                }
                OutlinedTextField(title, { title = it }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(date, { date = it }, label = { Text("Date (YYYY-MM-DD)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(notes, { notes = it }, label = { Text("Notes") }, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        if (title.isNotBlank() && Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(date)) vm.update(r.copy(title = title.trim(), date = date, notes = notes.trim().ifEmpty { null }))
                        onDismiss()
                    }) { Text("Save") }
                    TextButton(onClick = { confirmDelete = true }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                }
            }
        }
    }
    zoom?.let { name ->
        Dialog(onDismissRequest = { zoom = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            val bmp by produceState<Bitmap?>(null, name) { value = vm.page(name, small = false) }
            androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().clickable { zoom = null }, contentAlignment = Alignment.Center) {
                bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), contentScale = ContentScale.FillWidth) } ?: CircularProgressIndicator()
            }
        }
    }
    if (confirmDelete) androidx.compose.material3.AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete this record?") },
        text = { Text("Its pages are deleted from this phone. This can't be undone.") },
        confirmButton = { TextButton(onClick = { vm.delete(r); confirmDelete = false; onDismiss() }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
    )
}
