package app.lyfra.ui.chat

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.FileProvider
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.data.entity.InboxMessageEntity
import app.lyfra.core.model.LyfraTime
import app.lyfra.ui.components.ChoicePill
import app.lyfra.ui.components.EditSheet
import app.lyfra.ui.components.IconBadge
import app.lyfra.ui.components.Muted
import app.lyfra.ui.components.Pill
import app.lyfra.ui.components.friendlyDate
import app.lyfra.ui.components.friendlyTime
import app.lyfra.ui.theme.StatusColors
import app.lyfra.util.Inbox
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import javax.inject.Inject

/** Whether the chat is on screen, so a reply that arrives while you're reading it doesn't also notify. */
object ChatVisibility { @Volatile var open = false }

@HiltViewModel
class ChatViewModel @Inject constructor(
    private val db: LyfraDatabase,
    @ApplicationContext private val ctx: Context,
) : ViewModel() {
    val messages = db.plans().observeInbox().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    private val thumbs = LruCache<String, Bitmap>(24)

    suspend fun photo(name: String): Bitmap? = thumbs.get(name) ?: withContext(Dispatchers.IO) { Inbox.bitmap(ctx, name) }?.also { thumbs.put(name, it) }

    fun send(text: String, photo: Uri?, done: (Boolean) -> Unit) = viewModelScope.launch {
        val ok = withContext(Dispatchers.IO) {
            runCatching { Inbox.send(ctx, db, text, photo?.let { Inbox.savePhoto(ctx, it) }) }
                .onFailure { app.lyfra.util.CrashLog.record(ctx, "chat", it) }.isSuccess
        }
        done(ok)
    }

    fun delete(m: InboxMessageEntity) = viewModelScope.launch(Dispatchers.IO) { Inbox.delete(ctx, db, m) }
    fun clear(days: Int, done: (Int) -> Unit) = viewModelScope.launch { done(withContext(Dispatchers.IO) { Inbox.clearOlderThan(ctx, db, days) }) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatScreen(padding: PaddingValues, vm: ChatViewModel = hiltViewModel()) {
    val ctx = LocalContext.current
    val msgs by vm.messages.collectAsStateWithLifecycle()
    var text by rememberSaveable { mutableStateOf("") }
    // Saveable: the camera app can push Lyfra out of memory; the picked photo must survive that.
    var photoStr by rememberSaveable { mutableStateOf<String?>(null) }
    val photo: Uri? = photoStr?.let(Uri::parse)
    var shotPath by rememberSaveable { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<InboxMessageEntity?>(null) }
    var clearing by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf<String?>(null) }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()

    LifecycleResumeEffect(Unit) { ChatVisibility.open = true; onPauseOrDispose { ChatVisibility.open = false } }
    DisposableEffect(Unit) { onDispose { ChatVisibility.open = false } }

    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { if (it != null) photoStr = it.toString() }
    // Each shot gets its own file. Some camera apps report "cancelled" even after saving, finish writing the file a
    // moment after returning, or the result is lost when Lyfra is recreated meanwhile; so the file itself decides,
    // we wait briefly for it, and on resume we pick up a shot taken since the camera was opened.
    val camScope = androidx.compose.runtime.rememberCoroutineScope()
    val camPrefs = remember { ctx.getSharedPreferences("chat_camera", Context.MODE_PRIVATE) }
    fun shotUri(f: File) = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f).toString()
    fun recoverShot(): Boolean {
        val since = camPrefs.getLong("since", 0L).takeIf { it > 0 } ?: return false
        val f = File(ctx.cacheDir, "camera").listFiles()?.filter { it.length() > 0 && it.lastModified() >= since - 5_000 }?.maxByOrNull { it.lastModified() }
            ?: return false
        camPrefs.edit().remove("since").apply()
        photoStr = shotUri(f); shotPath = f.absolutePath
        return true
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        camScope.launch {
            val f = shotPath?.let(::File)
            var waited = 0
            while (f != null && f.length() == 0L && waited < 4_000) { kotlinx.coroutines.delay(250); waited += 250 }
            if (f != null && f.length() > 0) { camPrefs.edit().remove("since").apply(); photoStr = shotUri(f) }
            else if (!recoverShot()) {
                camPrefs.edit().remove("since").apply()
                if (ok) app.lyfra.util.CrashLog.record(ctx, "camera", IllegalStateException("camera said OK but the photo file is empty (${f?.name})"))
                info = if (ok) "The camera didn't save the photo. Try again, or pick it from the gallery (+)." else "No photo taken."
            }
        }
    }
    fun takePhoto() {
        val dir = File(ctx.cacheDir, "camera").apply { mkdirs() }
        dir.listFiles()?.filter { it.lastModified() < System.currentTimeMillis() - 86_400_000L }?.forEach { it.delete() }
        val f = File(dir, "shot-${System.currentTimeMillis()}.jpg")
        shotPath = f.absolutePath
        camPrefs.edit().putLong("since", System.currentTimeMillis()).apply()
        runCatching { camera.launch(FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)) }
            .onFailure { camPrefs.edit().remove("since").apply(); info = "Couldn't open the camera."; app.lyfra.util.CrashLog.record(ctx, "camera", it) }
    }
    // Back from the camera but the result never arrived (Lyfra was recreated): take the newest shot.
    LifecycleResumeEffect(Unit) { if (photoStr == null) recoverShot(); onPauseOrDispose { } }

    val all = msgs ?: emptyList()
    LaunchedEffect(all.size) { if (all.isNotEmpty()) list.animateScrollToItem(list.layoutInfo.totalItemsCount.coerceAtLeast(1) - 1) }
    val today = LocalDate.now(LyfraTime.ZONE)
    val pending = all.count { it.author == "me" && it.status == "pending" }

    Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Muted(if (pending > 0) "$pending waiting for your AI · picked up next time you talk to it" else "Leave meals, gym photos or notes here; your AI picks them up next time you talk.",
                        )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (all.isNotEmpty()) Pill("🧹 Clear old chats", MaterialTheme.colorScheme.onSurfaceVariant) { clearing = true }
                }
            }
            if (msgs != null && all.isEmpty()) item {
                Column(Modifier.fillMaxWidth().padding(top = 48.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconBadge("💬", MaterialTheme.colorScheme.primary, 72.dp)
                    Text("Nothing here yet", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Muted("Snap your lunch or your gym machine and add a line. It stays on your phone until your AI reads it, logs it, and replies here.")
                }
            }
            var lastDay: String? = null
            all.forEach { m ->
                val day = LyfraTime.localDate(m.ts)
                if (day != lastDay) {
                    val label = friendlyDate(day, today)
                    item(key = "d-$day") { Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) { Pill(label, MaterialTheme.colorScheme.onSurfaceVariant) } }
                    lastDay = day
                }
                item(key = m.id) {
                    Bubble(m, vm, onPhoto = { viewing = it }, onLong = { if (m.author == "me") deleting = m })
                }
            }
        }

        // Composer
        Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 6.dp, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp)) {
                photo?.let { uri ->
                    Row(Modifier.padding(start = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        val bmp by produceState<Bitmap?>(null, uri) {
                            value = withContext(Dispatchers.IO) {
                                runCatching { android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(ctx.contentResolver, uri)) { d, i, _ ->
                                    val s = 240f / maxOf(i.size.width, i.size.height); d.setTargetSize((i.size.width * s).toInt().coerceAtLeast(1), (i.size.height * s).toInt().coerceAtLeast(1))
                                } }.getOrNull()
                            }
                        }
                        bmp?.let { Image(it.asImageBitmap(), null, Modifier.size(64.dp).clip(RoundedCornerShape(14.dp)), contentScale = ContentScale.Crop) }
                        Spacer(Modifier.width(8.dp))
                        Text("Photo attached", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                        IconButton(onClick = { photoStr = null }) { Icon(Icons.Filled.Close, "Remove photo") }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { Icon(Icons.Filled.Add, "Photo from gallery") }
                    IconButton(onClick = { takePhoto() }) { Text("📷", style = MaterialTheme.typography.titleLarge) }
                    OutlinedTextField(text, { text = it }, Modifier.weight(1f), placeholder = { Text("Message your AI…") }, maxLines = 5,
                        shape = RoundedCornerShape(24.dp), colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant))
                    Spacer(Modifier.width(6.dp))
                    FilledIconButton(enabled = !sending && (text.isNotBlank() || photo != null), onClick = {
                        sending = true
                        vm.send(text, photo) { ok ->
                            sending = false
                            if (ok) { text = ""; photoStr = null } else info = "Couldn't save that photo. Try another one."
                        }
                    }, modifier = Modifier.size(48.dp)) { Icon(Icons.AutoMirrored.Filled.Send, "Send") }
                }
            }
        }
    }

    viewing?.let { name ->
        Dialog(onDismissRequest = { viewing = null }) {
            val bmp by produceState<Bitmap?>(null, name) { value = vm.photo(name) }
            bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).clickable { viewing = null }, contentScale = ContentScale.Fit) }
        }
    }
    deleting?.let { m ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text("Delete this message?") },
            text = { Text(if (m.status == "pending") "Your AI won't see it." else "It's removed from this phone.") },
            confirmButton = { TextButton(onClick = { vm.delete(m); deleting = null }) { Text("Delete", color = StatusColors.bad) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } })
    }
    if (clearing) {
        var days by remember { mutableIntStateOf(30) }
        EditSheet("Clear old chats", { clearing = false }, actions = {
            Button(onClick = { vm.clear(days) { n -> info = if (n == 0) "Nothing older than $days days." else "Cleared $n message${if (n == 1) "" else "s"}." }; clearing = false },
                shape = CircleShape) { Text("Clear") }
        }) {
            Muted("Removes messages and their photos older than:")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(7, 30, 90).forEach { d -> ChoicePill("$d days", days == d) { days = d } }
            }
            Muted("Waiting messages that old are removed too, so your AI won't see them.")
        }
    }
    info?.let { msg ->
        LaunchedEffect(msg) { kotlinx.coroutines.delay(3_000); info = null }
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.inverseSurface, modifier = Modifier.padding(top = 8.dp)) {
                Text(msg, Modifier.padding(horizontal = 16.dp, vertical = 10.dp), color = MaterialTheme.colorScheme.inverseOnSurface)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Bubble(m: InboxMessageEntity, vm: ChatViewModel, onPhoto: (String) -> Unit, onLong: () -> Unit) {
    val mine = m.author == "me"
    val bg = if (mine) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface
    val fg = if (mine) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    val shape = if (mine) RoundedCornerShape(22.dp, 22.dp, 6.dp, 22.dp) else RoundedCornerShape(22.dp, 22.dp, 22.dp, 6.dp)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start, verticalAlignment = Alignment.Bottom) {
        if (!mine) { IconBadge("✨", MaterialTheme.colorScheme.primary, 32.dp); Spacer(Modifier.width(6.dp)) }
        Column(horizontalAlignment = if (mine) Alignment.End else Alignment.Start, modifier = Modifier.widthIn(max = 290.dp)) {
            Surface(shape = shape, color = bg, shadowElevation = if (mine) 0.dp else 1.dp,
                modifier = Modifier.clip(shape).combinedClickable(onClick = {}, onLongClick = onLong)) {
                Column(Modifier.padding(6.dp)) {
                    m.photo?.let { name ->
                        val bmp by produceState<Bitmap?>(null, name) { value = vm.photo(name) }
                        val b = bmp
                        if (b != null) Image(b.asImageBitmap(), "Photo", Modifier.width(260.dp).aspectRatio(b.width.toFloat() / b.height.coerceAtLeast(1))
                            .clip(RoundedCornerShape(18.dp)).clickable { onPhoto(name) }, contentScale = ContentScale.Crop)
                        else Box(Modifier.width(260.dp).aspectRatio(1.33f).clip(RoundedCornerShape(18.dp)).background(fg.copy(alpha = 0.1f)))
                    }
                    m.text?.let { Text(it, Modifier.padding(horizontal = 8.dp, vertical = 4.dp), color = fg, style = MaterialTheme.typography.bodyLarge) }
                    Row(Modifier.align(Alignment.End).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(friendlyTime(LyfraTime.clock(m.ts)), style = MaterialTheme.typography.labelSmall, color = fg.copy(alpha = 0.7f))
                        if (mine) Text(if (m.status == "done") "  ✓✓" else "  🕓", style = MaterialTheme.typography.labelSmall,
                            color = if (m.status == "done") fg else fg.copy(alpha = 0.7f), fontWeight = FontWeight.Bold)
                    }
                }
            }
            if (mine) {
                val note = when {
                    m.status == "pending" -> "Waiting for your AI"
                    m.handledNote != null -> "✓ " + m.handledNote
                    else -> "✓ Handled by your AI"
                }
                Text(note, Modifier.padding(top = 2.dp, end = 4.dp), style = MaterialTheme.typography.labelSmall,
                    color = if (m.status == "pending") MaterialTheme.colorScheme.onSurfaceVariant else StatusColors.good)
            }
        }
    }
}
