package dev.odinseye.app

import android.app.TimePickerDialog
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.format.TextStyle as DayStyle

@Composable
fun TasksScreen(phone: MainActivity) {
    val task = phone.ui.task
    BackHandler { if (task != null) phone.ui.task = null else phone.ui.isInTasks = false }
    Surface(Modifier.fillMaxSize(), color = Colors.ground, contentColor = Colors.ink) {
        Column(Modifier.safeDrawingPadding().imePadding()) {
            if (task != null) TaskForm(phone, task) else TaskRows(phone)
        }
    }
}

@Composable
private fun Header(title: Int, onBack: () -> Unit, more: @Composable () -> Unit = {}) =
    Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(Icons.back, stringResource(R.string.back), onClick = onBack)
        Text(
            stringResource(title), Modifier.weight(1f).semantics { heading() }, fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
        )
        more()
    }

@Composable
private fun Status(text: String?) {
    if (text != null) Text(
        text, Modifier.padding(horizontal = 20.dp, vertical = 10.dp).semantics { liveRegion = LiveRegionMode.Polite },
        color = Colors.ice, fontSize = 15.sp,
    )
}

@Composable
private fun TaskRows(phone: MainActivity) {
    val ui = phone.ui
    val tasks = ui.tasks
    Header(R.string.tasks, { ui.isInTasks = false }) {
        IconButton(Icons.plus, stringResource(R.string.new_task)) { phone.taskActions.edit(Task()) }
    }
    Status(ui.taskStatus)
    if (tasks.isNullOrEmpty()) Column(
        Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 60.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally,
    ) {
        if (tasks == null) {
            Text(stringResource(R.string.tasks_offline), color = Colors.soft, textAlign = TextAlign.Center)
            TextButton(phone.taskActions::load) { Text(stringResource(R.string.try_again)) }
        } else {
            Text(stringResource(R.string.no_tasks))
            Text(stringResource(R.string.no_tasks_hint), color = Colors.soft, fontSize = 14.sp, textAlign = TextAlign.Center)
            Button({ phone.taskActions.edit(Task()) }, Modifier.padding(top = 12.dp).height(52.dp)) { Text(stringResource(R.string.new_task)) }
        }
    } else LazyColumn(Modifier.padding(horizontal = 20.dp)) {
        items(tasks, key = { it.id ?: 0 }) { TaskRow(phone, it) }
    }
}

@Composable
private fun TaskRow(phone: MainActivity, task: Task) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).clickable(role = Role.Button) { phone.taskActions.edit(task) }.padding(vertical = 14.dp)) {
            Text(task.name, color = if (task.isOn) Colors.ink else Colors.soft, fontWeight = FontWeight.Medium)
            Text(task.schedule(phone), color = Colors.soft, fontSize = 14.sp)
            val hasFailed = task.isOn && !task.isRunning && task.result == "failed"
            Text(lastTime(task), color = if (hasFailed) Colors.bad else Colors.soft, fontSize = 14.sp)
        }
        Switch(
            task.isOn, { phone.taskActions.save(task.copy(isOn = it)) },
            Modifier.padding(start = 12.dp).semantics { contentDescription = task.name },
            colors = SwitchDefaults.colors(
                uncheckedThumbColor = Colors.soft, uncheckedTrackColor = Colors.raised, uncheckedBorderColor = Colors.soft,
            ),
        )
    }
    HorizontalDivider(color = Colors.rule)
}

@Composable
private fun lastTime(task: Task): String {
    val ran = task.ran?.let {
        DateUtils.getRelativeTimeSpanString(it, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
            .replaceFirstChar(Char::lowercase)
    }
    return when {
        task.isRunning -> stringResource(R.string.task_running)
        !task.isOn && (task.repeat != Repeat.ONCE || ran == null) -> stringResource(R.string.task_paused)
        ran == null -> stringResource(R.string.task_never)
        task.result == "failed" -> stringResource(R.string.task_failed_ago, ran)
        task.result == "quiet" -> stringResource(R.string.task_quiet, ran)
        else -> stringResource(R.string.task_last, ran)
    }
}

@Composable
private fun TaskForm(phone: MainActivity, task: Task) {
    val ui = phone.ui
    var isDeleting by remember { mutableStateOf(false) }
    Header(if (task.id == null) R.string.new_task else R.string.edit_task, { ui.task = null })
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            Field(R.string.task_name, task.name, R.string.task_name_hint, isLong = false) { ui.task = task.copy(name = it.take(100)) }
            Field(R.string.task_what, task.what, R.string.task_what_hint, isLong = true) { ui.task = task.copy(what = it.take(4000)) }
            Text(stringResource(R.string.task_limits), Modifier.padding(top = 8.dp), color = Colors.soft, fontSize = 14.sp)
            Section(stringResource(R.string.task_when))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (repeat in Repeat.entries) Pill(stringResource(repeat.title), repeat == task.repeat) { ui.task = task.copy(repeat = repeat) }
            }
            if (task.repeat == Repeat.DAYS) Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.SpaceBetween) {
                for (day in 0..6) Day(phone, day, day in task.days) {
                    ui.task = task.copy(days = if (it) task.days + day else task.days - day)
                }
            }
            if (task.repeat != Repeat.HOURLY) Setting(stringResource(R.string.task_time), task.time, true) {
                val (hour, minute) = task.time.split(":").map(String::toInt)
                TimePickerDialog(phone, android.R.style.Theme_DeviceDefault_Dialog_Alert, { _, h, m ->
                    ui.task = ui.task?.copy(time = "%02d:%02d".format(java.util.Locale.ROOT, h, m))
                }, hour, minute, true).show()
            }
            Section(stringResource(R.string.task_tell))
            for (always in listOf(true, false)) {
                Choice(stringResource(if (always) R.string.tell_always else R.string.tell_news), always == task.tellsAlways) {
                    ui.task = task.copy(tellsAlways = always)
                }
            }
            Text(stringResource(R.string.tell_failed), Modifier.padding(vertical = 8.dp), color = Colors.soft, fontSize = 14.sp)
            Section(stringResource(R.string.task_sends))
            for (sends in Sends.entries) Choice(stringResource(sends.title), sends == task.sends) { ui.task = task.copy(sends = sends) }
            if (task.id != null) {
                Row(Modifier.padding(top = 12.dp), Arrangement.spacedBy(10.dp)) {
                    FilledTonalButton({ phone.taskActions.openResults(task) }, Modifier.weight(1f).heightIn(min = 52.dp), task.chat != null) {
                        Text(stringResource(R.string.task_results), textAlign = TextAlign.Center)
                    }
                    FilledTonalButton({ phone.taskActions.save(task, tryNow = true) }, Modifier.weight(1f).heightIn(min = 52.dp)) {
                        Text(stringResource(R.string.task_try), textAlign = TextAlign.Center)
                    }
                }
                TextButton({ isDeleting = true }, Modifier.fillMaxWidth().padding(vertical = 8.dp).height(52.dp)) {
                    Text(stringResource(R.string.delete_task), color = Colors.bad)
                }
            }
        }
        Status(ui.taskStatus)
        Button({ phone.taskActions.save(task) }, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp).height(52.dp)) {
            Text(stringResource(R.string.save))
        }
    }
    if (isDeleting) Ask(R.string.delete_task_title, R.string.delete_task_message, R.string.delete, { isDeleting = false }, {
        isDeleting = false
        phone.taskActions.delete(task)
    })
}

@Composable
private fun Field(title: Int, value: String, hint: Int, isLong: Boolean, onChange: (String) -> Unit) {
    val name = stringResource(title)
    Section(name)
    BasicTextField(
        value, onChange, Modifier.fillMaxWidth().semantics { contentDescription = name }, singleLine = !isLong,
        minLines = if (isLong) 3 else 1, cursorBrush = SolidColor(Colors.ice), textStyle = TextStyle(Colors.ink, 16.sp, lineHeight = 23.sp),
        keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences),
    ) { field ->
        Box(Modifier.background(Colors.panel, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 13.dp)) {
            if (value.isEmpty()) Text(stringResource(hint), color = Colors.soft)
            field()
        }
    }
}

@Composable
private fun Pill(name: String, isChosen: Boolean, onClick: () -> Unit) = Box(
    Modifier.height(44.dp).clip(CircleShape).background(if (isChosen) Colors.ice else Colors.panel)
        .selectable(isChosen, role = Role.RadioButton, onClick = onClick).padding(horizontal = 15.dp),
    Alignment.Center,
) { Text(name, color = if (isChosen) Colors.ground else Colors.ink) }

@Composable
private fun Day(phone: MainActivity, day: Int, isChosen: Boolean, onChange: (Boolean) -> Unit) {
    val name = Task.dayName(phone, day, DayStyle.FULL)
    Box(
        Modifier.size(44.dp).clip(CircleShape).background(if (isChosen) Colors.ice else Colors.panel)
            .toggleable(isChosen, role = Role.Checkbox, onValueChange = onChange).semantics { contentDescription = name },
        Alignment.Center,
    ) { Text(Task.dayName(phone, day, DayStyle.NARROW), color = if (isChosen) Colors.ground else Colors.ink) }
}
