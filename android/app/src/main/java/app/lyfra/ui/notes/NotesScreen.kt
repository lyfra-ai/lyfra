package app.lyfra.ui.notes

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.data.entity.TodoEntity
import app.lyfra.insights.QuickAdd
import app.lyfra.notes.Todos
import app.lyfra.ui.components.ChoicePill
import app.lyfra.ui.components.EditSheet
import app.lyfra.ui.components.ListHeader
import app.lyfra.ui.components.Pill
import app.lyfra.ui.components.PickDate
import app.lyfra.ui.components.PickTime
import app.lyfra.ui.components.RoundCheck
import app.lyfra.ui.components.ScreenHeader
import app.lyfra.ui.components.Segmented
import app.lyfra.ui.components.friendlyDate
import app.lyfra.ui.components.friendlyTime
import app.lyfra.ui.theme.Grad
import app.lyfra.ui.theme.StatusColors
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.UUID
import javax.inject.Inject

@HiltViewModel
class NotesViewModel @Inject constructor(
    @ApplicationContext private val ctx: Context,
    private val db: LyfraDatabase,
    private val sync: app.lyfra.sync.RelaySync,
) : ViewModel() {
    val todos = db.plans().observeTodos().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    fun save(t: TodoEntity) = viewModelScope.launch(Dispatchers.IO) { Todos.save(ctx, db, sync, t) }
    fun toggle(t: TodoEntity) = save(if (t.status == "done") t.copy(status = "todo", completedAt = null) else Todos.completed(t))
    fun delete(t: TodoEntity) = save(t.copy(deleted = true))
    fun restore(t: TodoEntity) = save(t.copy(deleted = false))

    /** One typed line → a task ("call mom tomorrow 6pm !high #family"). */
    fun quickAdd(line: String) {
        val p = QuickAdd.parse(line, LocalDate.parse(Todos.today()))
        if (p.title.isBlank()) return
        save(blank().copy(title = p.title, dueDate = p.due, remindAt = p.remindAt, priority = p.priority,
            tags = p.tags.joinToString(",").ifBlank { null }, repeat = p.repeat))
    }
}

private val PRI = listOf(1 to "High", 2 to "Medium", 3 to "Low")
private fun priColor(p: Int?) = when (p) { 1 -> Color(0xFFE11D48); 2 -> Color(0xFFF59E0B); 3 -> Color(0xFF0EA5E9); else -> Color(0xFF94A3B8) }

private fun blank() = TodoEntity(UUID.randomUUID().toString(), "", null, "todo", null, null, null, null, null, null, null, null,
    System.currentTimeMillis(), null, false, System.currentTimeMillis())

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun NotesScreen(padding: PaddingValues, vm: NotesViewModel = hiltViewModel()) {
    val all by vm.todos.collectAsStateWithLifecycle()
    var view by remember { mutableStateOf("today") } // today / upcoming / all / done
    var tag by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var line by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<TodoEntity?>(null) }
    val snack = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val today = LocalDate.parse(Todos.today())
    val t = today.toString()

    val open = all.filter { it.status != "done" }
    val dueNow = open.filter { it.dueDate != null && it.dueDate!! <= t }
    val doneToday = all.count { it.status == "done" && it.completedAt != null && app.lyfra.core.model.LyfraTime.localDate(it.completedAt!!) == t } +
        all.count { it.repeat != null && it.status != "done" && it.completedAt != null && app.lyfra.core.model.LyfraTime.localDate(it.completedAt!!) == t }
    val tags = all.flatMap { it.tags?.split(",") ?: emptyList() }.filter { it.isNotBlank() }.distinct().sorted()

    val base = when (view) {
        "today" -> open.filter { it.dueDate == null && it.status == "doing" || (it.dueDate != null && it.dueDate!! <= t) }
        "upcoming" -> open.filter { it.dueDate != null && it.dueDate!! > t }
        "done" -> all.filter { it.status == "done" }.sortedByDescending { it.completedAt ?: 0L }
        else -> open
    }.filter { tag == null || it.tags?.split(",")?.contains(tag) == true }
        .filter { query.isBlank() || it.title.contains(query, true) || it.description?.contains(query, true) == true }

    fun section(x: TodoEntity): String {
        val d = x.dueDate ?: return "Someday"
        val diff = java.time.temporal.ChronoUnit.DAYS.between(today, LocalDate.parse(d))
        return when { diff < 0 -> "Overdue"; diff == 0L -> "Today"; diff == 1L -> "Tomorrow"; diff < 7 -> "This week"; else -> "Later" }
    }
    val order = listOf("Overdue", "Today", "Tomorrow", "This week", "Later", "Someday")
    val groups = if (view == "done") mapOf("Completed" to base)
    else base.sortedWith(compareBy<TodoEntity>({ it.dueDate ?: "9999" }, { it.priority ?: 9 }, { it.remindAt ?: "99" }))
        .groupBy(::section).toSortedMap(compareBy { order.indexOf(it) })

    fun complete(x: TodoEntity) {
        vm.toggle(x)
        if (x.status != "done") scope.launch {
            snack.currentSnackbarData?.dismiss()
            if (snack.showSnackbar("Done: ${x.title.take(40)}", "Undo", duration = androidx.compose.material3.SnackbarDuration.Short) == SnackbarResult.ActionPerformed) vm.save(x)
        }
    }
    fun remove(x: TodoEntity) {
        vm.delete(x)
        scope.launch {
            snack.currentSnackbarData?.dismiss()
            if (snack.showSnackbar("Deleted: ${x.title.take(40)}", "Undo", duration = androidx.compose.material3.SnackbarDuration.Short) == SnackbarResult.ActionPerformed) vm.restore(x)
        }
    }

    Box(Modifier.fillMaxSize().padding(padding)) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item(key = "header") {
                val total = dueNow.size + doneToday
                ScreenHeader(
                    "Tasks",
                    when {
                        open.isEmpty() -> "All clear."
                        dueNow.isEmpty() -> "Nothing due today · ${open.size} open"
                        else -> "${dueNow.size} to do today" + (dueNow.count { Todos.overdue(it) }.takeIf { it > 0 }?.let { " · $it overdue" } ?: "")
                    },
                    Grad.hero, progress = if (total > 0) doneToday.toFloat() / total else null,
                    progressLabel = if (total > 0) "$doneToday/$total" else null,
                ) {
                    IconButton(onClick = { searching = !searching; if (!searching) query = "" }) { Icon(Icons.Default.Search, "Search") }
                }
            }
            item(key = "add") {
                TextField(
                    line, { line = it }, Modifier.fillMaxWidth(),
                    placeholder = { Text("Add a task…  e.g. call mom tomorrow 6pm !high #family", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    singleLine = true, shape = RoundedCornerShape(20.dp),
                    colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { vm.quickAdd(line); line = "" }),
                    trailingIcon = {
                        FilledIconButton(onClick = { if (line.isBlank()) editing = blank() else { vm.quickAdd(line); line = "" } }, Modifier.padding(end = 4.dp)) {
                            Icon(Icons.Default.Add, if (line.isBlank()) "New task" else "Add")
                        }
                    },
                )
                if (line.isNotBlank()) {
                    val p = QuickAdd.parse(line, today)
                    FlowRow(Modifier.padding(top = 6.dp, start = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        p.due?.let { Pill("📅 " + friendlyDate(it, today)) }
                        p.remindAt?.let { Pill("⏰ " + friendlyTime(it)) }
                        p.repeat?.let { Pill("🔁 $it") }
                        p.priority?.let { pr -> Pill(PRI.first { it.first == pr }.second, priColor(pr)) }
                        p.tags.forEach { Pill("#$it", Color(0xFF7C3AED)) }
                    }
                }
            }
            if (searching) item(key = "search") {
                TextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = { Text("Search tasks") }, singleLine = true, shape = RoundedCornerShape(20.dp),
                    leadingIcon = { Icon(Icons.Default.Search, null) },
                    colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent))
            }
            item(key = "views") {
                Segmented(listOf("today" to "Today", "upcoming" to "Upcoming", "all" to "All", "done" to "Done"), view, { view = it })
                if (tags.isNotEmpty()) FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    tags.forEach { x -> ChoicePill("#$x", tag == x, Color(0xFF7C3AED)) { tag = if (tag == x) null else x } }
                }
            }
            if (base.isEmpty()) item(key = "empty") {
                Column(Modifier.fillMaxWidth().padding(vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(if (view == "today" && all.isNotEmpty()) "🎉" else "✨", style = MaterialTheme.typography.displaySmall)
                    Spacer(Modifier.height(8.dp))
                    Text(when {
                        all.isEmpty() -> "Type a task above, or ask your AI:\n\"remind me to pay rent on the 5th\""
                        view == "today" -> "Nothing due today."
                        view == "done" -> "Nothing finished yet."
                        else -> "No tasks here."
                    }, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
            }
            groups.forEach { (name, rows) ->
                item(key = "h-$name") { ListHeader(name, rows.size, if (name == "Overdue") StatusColors.bad else MaterialTheme.colorScheme.onSurfaceVariant) }
                items(rows, key = { it.id }) { x ->
                    Box(Modifier.animateItem()) {
                        SwipeRow(x, today, onToggle = { complete(x) }, onDelete = { remove(x) }, onOpen = { editing = x })
                    }
                }
            }
            if (view != "done" && base.isNotEmpty()) item(key = "hint") {
                Text("Swipe right to complete, left to delete.", Modifier.fillMaxWidth().padding(top = 8.dp), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).padding(16.dp))
    }

    editing?.let { e -> Editor(e, today, onDismiss = { editing = null }, onSave = { vm.save(it); editing = null }, onDelete = { remove(e); editing = null }) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeRow(t: TodoEntity, today: LocalDate, onToggle: () -> Unit, onDelete: () -> Unit, onOpen: () -> Unit) {
    val state = rememberSwipeToDismissBoxState(confirmValueChange = { v ->
        when (v) { SwipeToDismissBoxValue.StartToEnd -> { onToggle(); false }; SwipeToDismissBoxValue.EndToStart -> { onDelete(); true }; else -> false }
    })
    SwipeToDismissBox(
        state,
        backgroundContent = {
            val dir = state.dismissDirection
            val (c, label, align) = when (dir) {
                SwipeToDismissBoxValue.StartToEnd -> Triple(StatusColors.good, if (t.status == "done") "↺  Reopen" else "✓  Done", Alignment.CenterStart)
                SwipeToDismissBoxValue.EndToStart -> Triple(StatusColors.bad, "Delete", Alignment.CenterEnd)
                else -> Triple(Color.Transparent, "", Alignment.Center)
            }
            Box(Modifier.fillMaxSize().clip(RoundedCornerShape(20.dp)).background(c.copy(alpha = 0.9f)).padding(horizontal = 20.dp), contentAlignment = align) {
                if (dir == SwipeToDismissBoxValue.EndToStart) Icon(Icons.Default.Delete, label, tint = Color.White)
                else Text(label, color = Color.White, fontWeight = FontWeight.Bold)
            }
        },
    ) { TaskCard(t, today, onToggle, onOpen) }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun TaskCard(t: TodoEntity, today: LocalDate, onToggle: () -> Unit, onOpen: () -> Unit) {
    val done = t.status == "done"
    val checks = Todos.checklist(t)
    val accent = priColor(t.priority)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surface)
            .clickable(onClick = onOpen).height(androidx.compose.foundation.layout.IntrinsicSize.Min),
    ) {
        Box(Modifier.width(5.dp).fillMaxHeight().background(if (t.priority != null && !done) accent else Color.Transparent))
        Row(Modifier.weight(1f).padding(start = 12.dp, end = 14.dp, top = 14.dp, bottom = 14.dp), verticalAlignment = Alignment.Top) {
            RoundCheck(done, if (t.priority != null) accent else MaterialTheme.colorScheme.primary, onToggle)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(t.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    textDecoration = if (done) TextDecoration.LineThrough else null,
                    color = if (done) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface)
                t.description?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                val pills = buildList<Pair<String, Color>> {
                    if (t.status == "doing") add("In progress" to Color(0xFF2563EB))
                    t.dueDate?.let { d -> if (!done) add("📅 " + friendlyDate(d, today) to if (Todos.overdue(t)) StatusColors.bad else if (Todos.dueToday(t)) Color(0xFF059669) else Color(0xFF64748B)) }
                    t.remindAt?.let { add("⏰ " + friendlyTime(it) to Color(0xFF64748B)) }
                    t.repeat?.let { add("🔁 $it" to Color(0xFF64748B)) }
                    Todos.liveStreak(t).takeIf { it >= 2 }?.let { n -> add("🔥 $n ${if (t.repeat == "daily") "days" else "weeks"}" + (if (t.bestStreak > n) " · best ${t.bestStreak}" else "") to Color(0xFFEA580C)) }
                    t.tags?.split(",")?.filter { it.isNotBlank() }?.forEach { add("#$it" to Color(0xFF7C3AED)) }
                }
                if (pills.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    pills.forEach { (s, c) -> Pill(s, c) }
                }
                if (checks.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                    LinearProgressIndicator(progress = { checks.count { it.done }.toFloat() / checks.size }, Modifier.weight(1f).height(6.dp).clip(CircleShape),
                        color = accent.takeIf { t.priority != null } ?: MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.surfaceVariant)
                    Spacer(Modifier.width(8.dp))
                    Text("${checks.count { it.done }}/${checks.size}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun Editor(t: TodoEntity, today: LocalDate, onDismiss: () -> Unit, onSave: (TodoEntity) -> Unit, onDelete: () -> Unit) {
    var title by remember { mutableStateOf(t.title) }
    var desc by remember { mutableStateOf(t.description ?: "") }
    var status by remember { mutableStateOf(t.status) }
    var due by remember { mutableStateOf(t.dueDate) }
    var remind by remember { mutableStateOf(t.remindAt) }
    var pri by remember { mutableStateOf(t.priority) }
    var repeat by remember { mutableStateOf(t.repeat) }
    var tags by remember { mutableStateOf(t.tags?.split(",")?.joinToString(" ") { "#$it" } ?: "") }
    val checks = remember { mutableStateListOf<Todos.Check>().apply { addAll(Todos.checklist(t)) } }
    var newCheck by remember { mutableStateOf("") }
    var pickDate by remember { mutableStateOf(false) }
    var pickTime by remember { mutableStateOf(false) }
    val fieldColors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent)

    fun build(): TodoEntity {
        val dueDate = due ?: if (remind != null || repeat != null) Todos.today() else null
        val b = t.copy(
            title = title.trim(), description = desc.trim().ifBlank { null }, dueDate = dueDate, remindAt = remind, priority = pri, repeat = repeat,
            tags = tags.lowercase().split(Regex("[\\s,]+")).map { it.trim('#') }.filter { it.isNotBlank() }.joinToString(",").ifBlank { null },
            checklistJson = Todos.checklistJson(checks.toList()),
        )
        return if (status == "done" && t.status != "done") Todos.completed(b)
        else b.copy(status = status, completedAt = if (status == "done") t.completedAt ?: System.currentTimeMillis() else null)
    }

    EditSheet(
        if (t.title.isEmpty()) "New task" else "Task", onDismiss,
        actions = {
            if (t.title.isNotEmpty()) IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, "Delete", tint = StatusColors.bad) }
            androidx.compose.material3.Button(enabled = title.isNotBlank(), onClick = { onSave(build()) }, shape = CircleShape) { Text("Save") }
        },
    ) {
        TextField(title, { title = it }, Modifier.fillMaxWidth(), placeholder = { Text("What needs doing?") },
            textStyle = MaterialTheme.typography.titleLarge, shape = RoundedCornerShape(16.dp), colors = fieldColors)
        TextField(desc, { desc = it }, Modifier.fillMaxWidth(), placeholder = { Text("Details") }, minLines = 2, shape = RoundedCornerShape(16.dp), colors = fieldColors)
        Segmented(listOf("todo" to "To do", "doing" to "In progress", "done" to "Done"), status, { status = it })

        Label("When")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ChoicePill("Today", due == today.toString()) { due = today.toString() }
            ChoicePill("Tomorrow", due == today.plusDays(1).toString()) { due = today.plusDays(1).toString() }
            val custom = due != null && due != today.toString() && due != today.plusDays(1).toString()
            ChoicePill(if (custom) "📅 " + friendlyDate(due!!, today) else "📅 Pick date", custom) { pickDate = true }
            if (due != null) ChoicePill("No date", false, MaterialTheme.colorScheme.outline) { due = null }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ChoicePill(remind?.let { "⏰ " + friendlyTime(it) } ?: "⏰ Remind me", remind != null) { pickTime = true }
            if (remind != null) ChoicePill("No reminder", false, MaterialTheme.colorScheme.outline) { remind = null }
            listOf("daily" to "🔁 Daily", "weekly" to "🔁 Weekly").forEach { (k, l) -> ChoicePill(l, repeat == k) { repeat = if (repeat == k) null else k } }
        }

        Label("Priority")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PRI.forEach { (v, l) -> ChoicePill(l, pri == v, priColor(v)) { pri = if (pri == v) null else v } }
        }

        Label("Tags")
        TextField(tags, { tags = it }, Modifier.fillMaxWidth(), placeholder = { Text("#home #work") }, singleLine = true, shape = RoundedCornerShape(16.dp), colors = fieldColors)

        Label("Checklist" + if (checks.isNotEmpty()) " · ${checks.count { it.done }}/${checks.size}" else "")
        checks.forEachIndexed { i, c ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                RoundCheck(c.done, MaterialTheme.colorScheme.primary, { checks[i] = c.copy(done = !c.done) })
                Spacer(Modifier.width(12.dp))
                Text(c.text, Modifier.weight(1f), textDecoration = if (c.done) TextDecoration.LineThrough else null)
                TextButton(onClick = { checks.removeAt(i) }) { Text("✕", color = MaterialTheme.colorScheme.outline) }
            }
        }
        TextField(newCheck, { newCheck = it }, Modifier.fillMaxWidth(), placeholder = { Text("+ Add item") }, singleLine = true, shape = RoundedCornerShape(16.dp), colors = fieldColors,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (newCheck.isNotBlank()) { checks.add(Todos.Check(newCheck.trim(), false)); newCheck = "" } }))
        AnimatedVisibility(t.linkKind != null) { Text("Linked to a ${t.linkKind}.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline) }
    }
    if (pickDate) PickDate(due ?: today.toString(), { pickDate = false }) { due = it }
    if (pickTime) PickTime(remind, { pickTime = false }) { remind = it }
}

@Composable
private fun Label(s: String) = Text(s, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
