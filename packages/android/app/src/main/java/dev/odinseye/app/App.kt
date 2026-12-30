package dev.odinseye.app

import android.os.SystemClock
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.ui.semantics.stateDescription
import kotlin.math.roundToInt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun App(phone: MainActivity) = Look {
    val ui = phone.ui
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val close: () -> Unit = { scope.launch { drawer.close() } }
    LaunchedEffect(drawer.targetValue) {
        // The closed drawer keeps its search field, which would go on taking what the user types.
        focus.clearFocus()
        keyboard?.hide()
        if (drawer.targetValue == DrawerValue.Open) phone.refresh()
    }
    val web = LocalUriHandler.current
    val links = remember(web) {
        object : UriHandler {
            override fun openUri(uri: String) =
                if (uri.startsWith(PhoneLink.SCHEME)) phone.openLink(uri) else web.openUri(uri)
        }
    }
    CompositionLocalProvider(LocalUriHandler provides links) {
        Surface(color = Colors.ground, contentColor = Colors.ink) {
            ModalNavigationDrawer(
                drawerState = drawer,
                gesturesEnabled = !ui.isInSettings && !ui.isInTasks && ui.shown == null,
                drawerContent = {
                    ModalDrawerSheet(drawerContainerColor = Color(0xFF151C1D), modifier = Modifier.width(320.dp)) {
                        BackHandler(drawer.isOpen, close)
                        ChatList(phone, close)
                    }
                },
            ) {
                Column(Modifier.fillMaxSize().season().safeDrawingPadding().imePadding()) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(Icons.menu, stringResource(R.string.chats)) { scope.launch { drawer.open() } }
                        Text(
                            ui.talk.chat?.title.orEmpty(), Modifier.weight(1f).padding(horizontal = 8.dp),
                            fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val tailscale = stringResource(R.string.tailscale)
                        Switch(
                            ui.isTailscaleOn, phone::setTailscale, Modifier.padding(end = 6.dp).semantics { contentDescription = tailscale },
                            thumbContent = { Icon(Icons.tailscale, null, Modifier.size(16.dp)) }, enabled = !ui.isConnecting,
                            colors = SwitchDefaults.colors(
                                checkedIconColor = Colors.ice, uncheckedThumbColor = Colors.soft, uncheckedIconColor = Colors.ground,
                                uncheckedTrackColor = Colors.raised, uncheckedBorderColor = Colors.soft,
                            ),
                        )
                        val task = ui.talk.chat?.let { chat -> ui.tasks?.find { it.chat == chat.id } }
                        if (task != null) IconButton(Icons.clock, stringResource(R.string.edit_task)) {
                            phone.openTasks()
                            phone.editTask(task)
                        }
                        else IconButton(Icons.pen, stringResource(R.string.new_chat), isEnabled = !ui.isConnecting, onClick = phone::newChat)
                    }
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        key(ui.talk) { if (ui.talk.items.isEmpty()) Greeting(phone) else Conversation(ui.talk, phone::choose) { ui.shown = it } }
                    }
                    ui.status?.let {
                        Text(
                            it, Modifier.padding(horizontal = 24.dp, vertical = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
                            color = if (ui.talk.hasNoQuota) Colors.bad else Colors.ice, fontSize = 15.sp,
                        )
                    }
                    ui.providers.firstOrNull()?.takeIf { ui.talk.hasNoQuota && !it.isFree }?.let { main ->
                        Button(
                            { phone.continueWith(main) }, Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp).height(52.dp),
                        ) { Text(stringResource(R.string.continue_with, main.name)) }
                    }
                    SignInLine(phone)
                    Composer(phone)
                }
            }
            if (ui.isInSettings) Settings(phone)
            if (ui.isInTasks) TasksScreen(phone)
            ui.shown?.let { shown -> key(shown) { ShownScreen(shown) { ui.shown = null } } }
            Sheets(phone)
            Dialogs(phone)
            if (ui.isLocked) LockScreen(phone)
        }
    }
}

/** Covers everything while the app waits for the user to prove who they are. */
@Composable
private fun LockScreen(phone: MainActivity) = Surface(
    Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null) {},
    color = Colors.ground, contentColor = Colors.ink,
) {
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(32.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.app_name), fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        Text(
            stringResource(R.string.lock_message), Modifier.padding(top = 8.dp, bottom = 24.dp),
            color = Colors.soft, textAlign = TextAlign.Center,
        )
        Button(phone::retryUnlock) { Text(stringResource(R.string.lock_unlock)) }
    }
}

@Composable
private fun Greeting(phone: MainActivity) {
    val ui = phone.ui
    val greeting = stringResource(
        when (LocalTime.now().hour) {
            in 6..11 -> R.string.greeting_morning
            in 12..19 -> R.string.greeting_afternoon
            else -> R.string.greeting_evening
        }
    )
    val name = BuildConfig.USER_NAME
    Column(Modifier.padding(horizontal = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val label = stringResource(R.string.eye)
        Tree(ui.isListening, Modifier.width(168.dp).semantics { contentDescription = label })
        Spacer(Modifier.height(24.dp))
        Text(
            if (name.isEmpty()) greeting else stringResource(R.string.greeting_name, greeting, name),
            Modifier.semantics { heading() }, fontFamily = FontFamily.Serif, fontSize = 31.sp, lineHeight = 38.sp,
            textAlign = TextAlign.Center,
        )
        ui.update?.let { version ->
            TextButton({ phone.updater.ask(version) }, Modifier.padding(top = 12.dp), enabled = !ui.isUpdating) {
                Text(stringResource(R.string.update_ready))
            }
            ui.updateStatus?.let {
                Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = Colors.soft, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun Conversation(talk: Talk, onChoose: (String) -> Unit, onShow: (Item.Shown) -> Unit) {
    val list = rememberLazyListState()
    val last = talk.items.size + if (talk.isThinking) 1 else 0
    LaunchedEffect(last) { if (last > 0) list.animateScrollToItem(last - 1) }
    val isDragged by list.interactionSource.collectIsDraggedAsState()
    var follows by remember { mutableStateOf(true) }
    LaunchedEffect(talk.isThinking) { if (talk.isThinking) follows = true }
    LaunchedEffect(isDragged) { if (isDragged) follows = false }
    // Follows the text until its start reaches the top, so that it can be read from there.
    LaunchedEffect(talk.unfinished) { if (follows && talk.unfinished.isNotEmpty()) list.scrollToItem(talk.items.size) }
    LaunchedEffect(talk.steps == null) {
        if (follows && talk.steps != null) list.animateScrollToItem(talk.items.size + if (talk.unfinished.isEmpty()) 0 else 1)
    }
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 20.dp), list, verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        itemsIndexed(talk.items) { i, item ->
            when (item) {
                is Item.Mine -> Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
                    item.picture?.let {
                        Image(
                            it.asImageBitmap(), stringResource(R.string.photo),
                            Modifier.padding(bottom = 6.dp).heightIn(max = 240.dp).clip(RoundedCornerShape(20.dp)),
                        )
                    }
                    Column(
                        Modifier.widthIn(max = 300.dp).background(Color(0xFF263132), RoundedCornerShape(22.dp, 22.dp, 6.dp, 22.dp))
                            .padding(horizontal = 16.dp, vertical = 11.dp)
                    ) {
                        item.file?.let { Text(it, color = Colors.ice, fontSize = 14.sp) }
                        SelectionContainer { Text(item.text, fontSize = 16.sp, lineHeight = 23.sp) }
                    }
                }
                is Item.Used -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.check, null, Modifier.size(18.dp), Colors.ice)
                    Text(item.text, Modifier.padding(start = 8.dp), color = Colors.soft, fontSize = 14.sp)
                }
                is Item.Ran -> Text(
                    ranAt(item.time), Modifier.fillMaxWidth().padding(top = 10.dp), color = Colors.soft, fontSize = 14.sp,
                    textAlign = TextAlign.Center,
                )
                is Item.Shown -> ShownItem(item, { onShow(item) })
                is Item.Reply -> Reply(item.text)
                is Item.Asked ->
                    if (i == talk.items.lastIndex) ChoiceCard(item.choice, onChoose)
                    else Text(item.choice.question, fontSize = 17.sp, lineHeight = 25.sp)
            }
        }
        if (talk.unfinished.isNotEmpty()) item { Reply(talk.unfinished) }
        if (talk.isThinking) item {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                talk.steps?.let { StepList(it) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Tree(true, Modifier.width(44.dp))
                    val doing = doingLabel(talk.doing)?.let { "${stringResource(it)}…" } ?: thinkingWord()
                    Text(
                        if (talk.isStopping) stringResource(R.string.stopping) else "$doing ${elapsed(talk.startedAt)}",
                        Modifier.padding(start = 12.dp), color = Colors.soft,
                    )
                }
            }
        }
    }
}

/** For example "Yesterday, 08:00". */
private fun ranAt(time: String): String {
    val millis = LocalDateTime.parse(time).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    val day = DateUtils.getRelativeTimeSpanString(millis, System.currentTimeMillis(), DateUtils.DAY_IN_MILLIS)
    return "$day, ${time.takeLast(5)}"
}

/** A playful word that changes now and then, like Claude Code's. */
@Composable
private fun thinkingWord(): String {
    val words = stringArrayResource(R.array.thinking)
    var word by remember { mutableStateOf(words.random()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(6000)
            word = words.random()
        }
    }
    return "$word…"
}

/** Seconds since the answer started, so that a long one does not look stuck. */
@Composable
private fun elapsed(startedAt: Long): String {
    var seconds by remember(startedAt) { mutableLongStateOf((SystemClock.elapsedRealtime() - startedAt) / 1000) }
    LaunchedEffect(startedAt) {
        while (true) {
            delay(1000)
            seconds = (SystemClock.elapsedRealtime() - startedAt) / 1000
        }
    }
    return duration(seconds)
}

private fun duration(seconds: Long) = if (seconds < 60) "$seconds s" else "${seconds / 60} min ${seconds % 60} s"

@Composable
private fun Reply(source: String) = SelectionContainer {
    val blocks = remember(source, Colors.ice) { blocks(source) } // The links carry the color.
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp)) {
        for (block in blocks) when (block) {
            is Block.Paragraphs -> Text(block.text, fontSize = 17.sp, lineHeight = 25.sp)
            is Block.Table -> Table(block.rows)
        }
    }
}

/** Fills the width, or scrolls sideways when the columns do not fit. */
@Composable
private fun Table(rows: List<List<AnnotatedString>>) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    val wanted = rows.first().indices.map { column -> (rows.maxOf { it[column].length } * 8 + 24).coerceIn(64, 180) }
    val stretch = maxOf(1f, maxWidth.value / wanted.sum())
    Column(
        Modifier.horizontalScroll(rememberScrollState()).clip(RoundedCornerShape(14.dp))
            .border(1.dp, Colors.line, RoundedCornerShape(14.dp)).width((wanted.sum() * stretch).dp)
    ) {
        rows.forEachIndexed { index, row ->
            if (index > 0) HorizontalDivider(color = Colors.line)
            Row(if (index == 0) Modifier.background(Colors.panel) else Modifier) {
                row.forEachIndexed { column, cell ->
                    Text(
                        cell, Modifier.weight(wanted[column].toFloat()).padding(horizontal = 12.dp, vertical = 9.dp),
                        color = if (index == 0) Colors.soft else Colors.ink, fontSize = 15.sp, lineHeight = 21.sp,
                        fontWeight = if (index == 0) FontWeight.SemiBold else null,
                    )
                }
            }
        }
    }
}

/** Text above; below it, what to add and who answers on the left, voice and send on the right. */
@Composable
private fun Composer(phone: MainActivity) {
    val ui = phone.ui
    Column(
        Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp).fillMaxWidth().covered(28.dp, top = 14.dp).padding(top = 14.dp)
            .background(Colors.panel, RoundedCornerShape(28.dp)).border(1.dp, Colors.line, RoundedCornerShape(28.dp))
            .padding(8.dp)
    ) {
        if (ui.isListening) return@Column Listening(phone)
        ui.attachment?.let {
            Row(
                Modifier.padding(4.dp).background(Colors.raised, RoundedCornerShape(16.dp)).padding(start = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(it.name, Modifier.weight(1f, fill = false), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                IconButton(Icons.close, stringResource(R.string.remove)) { ui.attachment = null }
            }
        }
        val hint = stringResource(R.string.hint)
        BasicTextField(
            ui.draft, { ui.draft = it }, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            textStyle = TextStyle(Colors.ink, 17.sp, lineHeight = 24.sp), maxLines = 8, cursorBrush = SolidColor(Colors.ice),
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences),
        ) { field ->
            Box {
                if (ui.draft.isEmpty()) Text(hint, color = Colors.soft, fontSize = 17.sp, lineHeight = 24.sp)
                field()
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(Icons.plus, stringResource(R.string.add), Colors.raised) { ui.sheet = Sheet.ADD }
            Row(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) {
                ui.provider?.let {
                    Row(
                        Modifier.weight(1f, fill = false).height(44.dp).clip(CircleShape).background(Colors.raised)
                            .clickable(onClickLabel = stringResource(R.string.provider), role = Role.Button) { ui.sheet = Sheet.PROVIDER }
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            ui.model?.name ?: it.name, Modifier.weight(1f, fill = false), fontSize = 15.sp, fontWeight = FontWeight.Medium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Icon(Icons.down, null, Modifier.padding(start = 4.dp).size(16.dp), Colors.soft)
                    }
                }
                Box(
                    Modifier.height(44.dp).clip(CircleShape).background(if (ui.isAuto) Colors.ice else Colors.raised)
                        .toggleable(ui.isAuto, role = Role.Switch) { if (it) ui.isTurningAutoOn = true else phone.setAuto(false) }
                        .padding(horizontal = 14.dp),
                    Alignment.Center,
                ) {
                    Text(
                        stringResource(R.string.auto), color = if (ui.isAuto) Colors.ground else Colors.soft, fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
            IconButton(Icons.mic, stringResource(R.string.talk), Colors.raised, isEnabled = !ui.isBusy, onClick = phone::talk)
            val hasDraft = ui.draft.isNotBlank() || ui.attachment != null
            if (ui.talk.isThinking && !hasDraft) {
                IconButton(
                    Icons.stop, stringResource(R.string.stop), Colors.ice, Colors.ground, !ui.talk.isStopping, onClick = phone::stop,
                )
            } else {
                val canSend = hasDraft && !ui.isConnecting && !ui.talk.isStopping
                IconButton(
                    Icons.up, stringResource(R.string.send), if (canSend) Colors.ice else Colors.raised,
                    if (canSend) Colors.ground else Colors.ink, canSend,
                ) { phone.submit() }
            }
        }
    }
}

@Composable
private fun Listening(phone: MainActivity) = Row(Modifier.height(92.dp), verticalAlignment = Alignment.CenterVertically) {
    IconButton(Icons.close, stringResource(R.string.cancel), onClick = phone::cancelListening)
    Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        Row(Modifier.height(36.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
            for (height in listOf(12, 20, 30, 18, 34, 24, 14, 28, 36, 22, 30, 16, 26, 18, 12)) {
                val shown = height * (.3f + .7f * phone.ui.voiceLevel)
                Box(Modifier.size(4.dp, shown.dp).background(Colors.ice, CircleShape))
            }
        }
        Text(stringResource(R.string.listening), color = Colors.soft, fontSize = 14.sp)
    }
    IconButton(Icons.check, stringResource(R.string.finish), Colors.ice, Colors.ground, onClick = phone::finishListening)
}

@Composable
private fun ChatRow(
    title: String, note: String, color: Color, onDelete: (() -> Unit)? = null, isThinking: Boolean = false,
    isUnread: Boolean = false, onOpen: () -> Unit,
) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (isThinking) Colors.raised else Color.Transparent)
        .combinedClickable(onLongClickLabel = stringResource(R.string.delete), onLongClick = onDelete, onClick = onOpen)
        .heightIn(min = 58.dp).padding(horizontal = 10.dp, vertical = 8.dp),
    Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
) {
    if (isThinking) Tree(true, Modifier.width(32.dp))
    if (isUnread) Box(Modifier.size(10.dp).background(Colors.ice, CircleShape))
    Column(Modifier.weight(1f)) {
        Text(
            title, fontWeight = if (isUnread) FontWeight.Bold else FontWeight.Medium, maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(note, color = color, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    onDelete?.let { IconButton(Icons.trash, stringResource(R.string.delete), tint = Colors.soft, onClick = it) }
}

@Composable
private fun ChatList(phone: MainActivity, close: () -> Unit) {
    val ui = phone.ui
    var query by remember { mutableStateOf("") }
    Column(Modifier.fillMaxHeight().padding(horizontal = 12.dp, vertical = 12.dp)) {
        Text("Odin's Eye", Modifier.padding(10.dp), fontFamily = FontFamily.Serif, fontSize = 25.sp)
        val search = stringResource(R.string.search)
        BasicTextField(
            query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, cursorBrush = SolidColor(Colors.ice),
            textStyle = TextStyle(Colors.ink, 16.sp),
        ) { field ->
            Row(
                Modifier.height(44.dp).background(Colors.raised, CircleShape).padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.find, null, Modifier.size(20.dp), Colors.soft)
                Box(Modifier.padding(start = 10.dp).weight(1f)) {
                    if (query.isEmpty()) Text(search, color = Colors.soft)
                    field()
                }
            }
        }
        RowButton(Icons.pen, stringResource(R.string.new_chat), Colors.ice) {
            phone.newChat()
            close()
        }
        val active = ui.tasks?.count(Task::isOn) ?: 0
        RowButton(Icons.clock, stringResource(R.string.tasks), note = if (active > 0) stringResource(R.string.tasks_on, active) else "") {
            phone.openTasks()
            close()
        }
        HorizontalDivider(Modifier.padding(vertical = 4.dp), color = Colors.line)
        Box(Modifier.weight(1f)) {
            val open = ui.talks.reversed().filter { it.title.contains(query, ignoreCase = true) }
            val found = ui.chats?.filter { it.title.contains(query, ignoreCase = true) && ui.talks.none { talk -> talk.chat?.id == it.id } }
            val nothing = when {
                open.isNotEmpty() -> null
                found == null -> if (phone.isPaired) R.string.chats_offline else R.string.not_linked
                ui.chats.isNullOrEmpty() -> R.string.no_chats
                found.isEmpty() -> R.string.no_match
                else -> null
            }
            if (nothing != null) {
                Column(Modifier.padding(10.dp)) {
                    Text(stringResource(nothing), color = Colors.soft)
                    if (nothing == R.string.chats_offline) TextButton({ phone.turnOnTailscale {} }) {
                        Text(stringResource(R.string.turn_on))
                    }
                }
            } else {
                val list = rememberLazyListState()
                // Otherwise the list stays where it was, and hides a chat that moves to the top.
                LaunchedEffect(open.firstOrNull()?.id, found?.firstOrNull()?.id) { list.scrollToItem(0) }
                LazyColumn(state = list) {
                    items(open, key = { it.id }) { talk ->
                        val note = if (talk.isThinking) "${stringResource(R.string.thinking)} · ${elapsed(talk.startedAt)}"
                        else talk.status.orEmpty()
                        ChatRow(talk.title, note, Colors.ice, isThinking = talk.isThinking) {
                            phone.openTalk(talk)
                            close()
                        }
                    }
                    items(found.orEmpty(), key = { it.id }) { chat ->
                        val took = ui.unread[chat.id]
                        val isUnread = chat.id in ui.unread
                        val ago = DateUtils.getRelativeTimeSpanString(
                            chat.updated, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS,
                            if (isUnread) DateUtils.FORMAT_ABBREV_RELATIVE else 0,
                        ).toString()
                        val note = when {
                            took != null -> stringResource(R.string.new_reply, ago, duration(took))
                            isUnread -> stringResource(R.string.new_result, ago)
                            else -> ago
                        }
                        ChatRow(
                            chat.title, note, if (isUnread) Colors.ice else Colors.soft, { ui.chatToDelete = chat },
                            isUnread = isUnread,
                        ) {
                            phone.openChat(chat)
                            close()
                        }
                    }
                }
            }
        }
        HorizontalDivider(color = Colors.line)
        if (query.isEmpty() && ui.closedChats.isNotEmpty()) {
            RowButton(Icons.trash, stringResource(R.string.delete_all), Colors.soft) { ui.isDeletingChats = true }
        }
        RowButton(Icons.gear, stringResource(R.string.settings)) {
            ui.isInSettings = true
            close()
        }
    }
}

@Composable
private fun Settings(phone: MainActivity) {
    val ui = phone.ui
    var isChoosingApps by remember { mutableStateOf(false) }
    BackHandler { ui.isInSettings = false }
    Surface(Modifier.fillMaxSize(), color = Colors.ground, contentColor = Colors.ink) {
        Column(Modifier.safeDrawingPadding()) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(Icons.back, stringResource(R.string.back)) { ui.isInSettings = false }
                Text(stringResource(R.string.settings), Modifier.semantics { heading() }, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            }
            LazyColumn(Modifier.padding(horizontal = 20.dp)) {
                item { Section(stringResource(R.string.senses), stringResource(R.string.senses_hint)) }
                items(Senses.all) { sense ->
                    key(ui.accessVersion) {
                        val level = phone.access.level(sense)
                        val missing = level != Level.OFF && !sense.isReady(phone)
                        Setting(
                            stringResource(sense.title), stringResource(level.label()), level != Level.OFF,
                            if (missing) stringResource(R.string.needs_permission) else null,
                        ) { ui.sense = sense }
                    }
                }
                item {
                    Setting(stringResource(R.string.private_apps), "", false, stringResource(R.string.private_apps_hint)) {
                        isChoosingApps = true
                    }
                }
                item { Section(stringResource(R.string.general)) }
                item {
                    Setting(stringResource(R.string.language), LANGUAGES.getValue(currentLanguage()), true) { ui.sheet = Sheet.LANGUAGE }
                }
                item {
                    val value = Scene.chosenSeason?.title ?: R.string.automatic
                    Setting(stringResource(R.string.season), stringResource(value), true) { ui.sheet = Sheet.SEASON }
                }
                item {
                    val value = Scene.chosenPalette?.title ?: R.string.color_of_season
                    Setting(stringResource(R.string.color), stringResource(value), true) { ui.sheet = Sheet.COLOR }
                }
                item {
                    val value = stringResource(if (Scene.followsWeather) R.string.assistant_on else R.string.level_off)
                    Setting(stringResource(R.string.weather), value, Scene.followsWeather, stringResource(R.string.weather_hint)) {
                        phone.setFollowsWeather(!Scene.followsWeather)
                    }
                }
                item {
                    var lockOn by remember { mutableStateOf(phone.lock.isOn) }
                    val value = stringResource(if (lockOn) R.string.assistant_on else R.string.level_off)
                    Setting(stringResource(R.string.app_lock), value, lockOn, stringResource(R.string.app_lock_hint)) {
                        lockOn = !lockOn
                        phone.lock.isOn = lockOn
                    }
                }
                item {
                    val linked = stringResource(if (phone.isPaired) R.string.linked else R.string.not_linked)
                    Setting(stringResource(R.string.server), linked, phone.isPaired) { ui.isPairing = true }
                }
                ui.login?.let { login ->
                    item {
                        val isOut = login.isOut(System.currentTimeMillis())
                        val ends = login.expires?.takeIf { !isOut }?.let {
                            stringResource(R.string.sign_in_until, DateUtils.formatDateTime(phone, it, DateUtils.FORMAT_SHOW_DATE))
                        }
                        val note = if (isOut) stringResource(R.string.sign_in_ended) else ends
                        val action = if (isOut) R.string.sign_in else R.string.sign_in_renew
                        Setting(stringResource(R.string.claude_account), stringResource(action), true, note, phone.signIn::openBrowser)
                    }
                }
                item {
                    key(ui.accessVersion) {
                        val isOn = phone.isAssistant
                        Setting(
                            stringResource(R.string.assistant), stringResource(if (isOn) R.string.assistant_on else R.string.assistant_choose),
                            isOn, stringResource(R.string.assistant_hint), phone::chooseAssistant,
                        )
                    }
                }
                item {
                    Setting(stringResource(R.string.widget), stringResource(R.string.add), false, onClick = phone::addWidget)
                }
                item {
                    val value = if (ui.update == null) BuildConfig.VERSION_NAME else stringResource(R.string.update)
                    Setting(stringResource(R.string.version), value, ui.update != null, ui.updateStatus) {
                        ui.update?.let(phone.updater::ask) ?: phone.refresh()
                    }
                }
            }
        }
    }
    if (isChoosingApps) PrivateApps(phone.access) { isChoosingApps = false }
}

private val LANGUAGES = mapOf("en" to "English", "es" to "Español")

@Composable
private fun currentLanguage(): String =
    androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language.takeIf { it in LANGUAGES } ?: "en"

private fun Level.label() = when (this) {
    Level.OFF -> R.string.level_off
    Level.ASK -> R.string.level_ask
    Level.ALLOW -> R.string.level_allow
}

@Composable
fun Section(title: String, hint: String? = null) = Column(Modifier.padding(top = 20.dp, bottom = 4.dp)) {
    Text(title, Modifier.semantics { heading() }, fontWeight = FontWeight.SemiBold)
    hint?.let { Text(it, color = Colors.soft, fontSize = 14.sp) }
}

@Composable
fun Setting(name: String, value: String, isOn: Boolean, note: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 54.dp).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(name)
            note?.let { Text(it, color = Colors.soft, fontSize = 14.sp) }
        }
        Text(value, Modifier.padding(start = 12.dp), color = if (isOn) Colors.ice else Colors.soft, fontSize = 15.sp)
    }
    HorizontalDivider(color = Colors.rule)
}

@Composable
private fun PrivateApps(access: Access, onClose: () -> Unit) {
    val apps = remember { access.apps().toList() }
    AlertDialog(
        onClose, title = { Text(stringResource(R.string.private_apps)) },
        confirmButton = { TextButton(onClose) { Text(stringResource(R.string.ok)) } },
        text = {
            LazyColumn {
                items(apps) { (label, app) ->
                    var isPrivate by remember(app) { mutableStateOf(access.isPrivate(app)) }
                    Choice(label, isPrivate, Role.Checkbox) {
                        isPrivate = !isPrivate
                        access.setPrivate(app, isPrivate)
                    }
                }
            }
        },
    )
}

@Composable
private fun Sheets(phone: MainActivity) {
    val ui = phone.ui
    val close = { ui.sheet = null }
    when (ui.sheet) {
        Sheet.ADD -> BottomSheet(stringResource(R.string.add), close) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Tile(Icons.camera, stringResource(R.string.camera), Modifier.weight(1f)) { close(); phone.takePhoto() }
                Tile(Icons.photo, stringResource(R.string.photos), Modifier.weight(1f)) { close(); phone.pickPhoto() }
                Tile(Icons.file, stringResource(R.string.files), Modifier.weight(1f)) { close(); phone.pickFile() }
            }
        }
        Sheet.PROVIDER -> BottomSheet(stringResource(R.string.provider), close, titleSize = 24.sp) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for ((index, provider) in ui.providers.withIndex()) {
                    val isChosen = provider == ui.provider
                    if (provider.isFree) {
                        val count = provider.models.size
                        val note = ui.model?.name.takeIf { isChosen } ?: pluralStringResource(R.plurals.free_available, count, count, provider.name)
                        ProviderRow(stringResource(R.string.free_models), note, isChosen, opensMore = true) { ui.sheet = Sheet.FREE_MODELS }
                    } else {
                        val note = if (index == 0) stringResource(R.string.main_provider) else null
                        ProviderRow(provider.name, note, isChosen, isMain = index == 0) { phone.choose(provider) }
                    }
                }
                ui.provider?.let {
                    if (it.models.isNotEmpty() && !it.isFree) Models(it, ui.model, phone::setModel)
                    if (it.efforts.isNotEmpty()) Effort(it.efforts, ui.effort, phone::setEffort)
                    if (it.isCustom) TextButton({ close(); ui.providerToDelete = it }, Modifier.fillMaxWidth().height(52.dp)) {
                        Text(stringResource(R.string.delete_provider), color = Colors.bad)
                    }
                }
                TextButton(
                    { close(); ui.providerStatus = null; ui.isAddingProvider = true },
                    Modifier.fillMaxWidth().padding(top = 16.dp).height(52.dp),
                ) { Text(stringResource(R.string.add_provider)) }
            }
        }
        Sheet.FREE_MODELS -> BottomSheet(stringResource(R.string.free_models), close, onBack = { ui.sheet = Sheet.PROVIDER }) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.free_message), Modifier.padding(bottom = 8.dp), Colors.soft, fontSize = 14.sp, lineHeight = 20.sp)
                for (provider in ui.providers.filter(Provider::isFree)) {
                    for (model in provider.models) {
                        val note = if (model.seesPhotos) stringResource(R.string.sees_photos) else null
                        ProviderRow(model.name, note, provider == ui.provider && model == ui.model) {
                            close()
                            phone.chooseFree(provider, model)
                        }
                    }
                    Text(
                        stringResource(R.string.free_changes, provider.name), Modifier.padding(top = 14.dp), Colors.soft, fontSize = 14.sp,
                        lineHeight = 20.sp,
                    )
                }
            }
        }
        Sheet.LANGUAGE -> BottomSheet(stringResource(R.string.language), close) {
            val current = currentLanguage()
            for ((tag, name) in LANGUAGES) Choice(name, tag == current) { close(); phone.setLanguage(tag) }
        }
        Sheet.SEASON -> BottomSheet(stringResource(R.string.season), close) {
            for (season in listOf(null) + Season.entries) {
                Choice(stringResource(season?.title ?: R.string.automatic), season == Scene.chosenSeason) {
                    close()
                    Scene.choose(phone.preferences, season = season)
                }
            }
        }
        Sheet.COLOR -> BottomSheet(stringResource(R.string.color), close) {
            for (palette in listOf(null) + Palette.entries) {
                val color = (palette ?: Scene.season.palette).light
                Choice(stringResource(palette?.title ?: R.string.color_of_season), palette == Scene.chosenPalette, color = color) {
                    close()
                    Scene.choose(phone.preferences, palette = palette)
                }
            }
        }
        null -> Unit
    }
    ui.sense?.let { sense ->
        BottomSheet(stringResource(sense.title), { ui.sense = null }) {
            val current = phone.access.level(sense)
            for (level in Level.entries) {
                Choice(stringResource(level.label()), level == current) {
                    phone.access.setLevel(sense, level)
                    ui.sense = null
                    ui.accessVersion++
                    if (level != Level.OFF && !sense.isReady(phone)) phone.requestAccess(sense)
                }
            }
        }
    }
    ui.signIn?.let { SignInSheet(phone, it) }
    ui.approval?.let { approval ->
        BottomSheet(stringResource(R.string.approval_title), { approval.answer(false) }) {
            Text(
                approval.request, Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), fontSize = 17.sp,
                lineHeight = 24.sp,
            )
            Row(Modifier.padding(top = 18.dp), Arrangement.spacedBy(10.dp)) {
                FilledTonalButton({ approval.answer(false) }, Modifier.weight(1f).height(52.dp)) { Text(stringResource(R.string.deny)) }
                Button({ approval.answer(true) }, Modifier.weight(1f).height(52.dp)) { Text(stringResource(R.string.allow)) }
            }
        }
    }
}

@Composable
private fun SignInSheet(phone: MainActivity, step: SignInStep) {
    val ui = phone.ui
    val isOut = ui.login?.isOut(System.currentTimeMillis()) == true
    val title = when {
        step == SignInStep.CODE -> R.string.sign_in_code_title
        isOut -> R.string.sign_in_ended
        else -> R.string.claude_account
    }
    BottomSheet(stringResource(title), phone.signIn::putOff) {
        Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) {
            val message = if (step == SignInStep.CODE) R.string.sign_in_code_message else R.string.sign_in_message
            Text(stringResource(message), color = Colors.soft)
            ui.signInStatus?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = Colors.bad) }
            if (step == SignInStep.CODE) {
                var code by remember { mutableStateOf("") }
                Line(R.string.sign_in_code, code) { code = it }
                FilledTonalButton({ code = phone.signIn.copied() }, Modifier.fillMaxWidth().height(52.dp)) { Text(stringResource(R.string.paste)) }
                Button(
                    { phone.signIn.finish(code) }, Modifier.fillMaxWidth().height(52.dp), enabled = code.isNotBlank() && !ui.isSigningIn,
                ) { Text(stringResource(if (ui.isSigningIn) R.string.sign_in_checking else R.string.sign_in_finish)) }
                TextButton(phone.signIn::openBrowser, Modifier.fillMaxWidth().height(52.dp), enabled = !ui.isSigningIn) {
                    Text(stringResource(R.string.sign_in_again))
                }
            } else {
                Button(phone.signIn::openBrowser, Modifier.fillMaxWidth().height(52.dp), enabled = !ui.isSigningIn) {
                    Text(stringResource(if (ui.isSigningIn) R.string.sign_in_opening else R.string.sign_in))
                }
                FilledTonalButton(phone.signIn::putOff, Modifier.fillMaxWidth().height(52.dp)) { Text(stringResource(R.string.not_now)) }
            }
        }
    }
}

/** Stays above the composer while Claude's session has ended or is about to. */
@Composable
private fun SignInLine(phone: MainActivity) {
    val login = phone.ui.login ?: return
    val now = System.currentTimeMillis()
    val isOut = login.isOut(now)
    val days = login.daysLeft(now)
    if (!isOut && days == null) return
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).background(Colors.panel, RoundedCornerShape(18.dp))
            .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (days == null) stringResource(R.string.sign_in_ended) else pluralStringResource(R.plurals.sign_in_ends, days, days),
            Modifier.weight(1f), color = if (isOut) Colors.bad else Colors.ink, fontSize = 14.sp,
        )
        TextButton(phone.signIn::openBrowser, enabled = !phone.ui.isSigningIn) {
            Text(stringResource(if (isOut) R.string.sign_in else R.string.sign_in_renew))
        }
    }
}

/** As wide as its parent, and this much more on each side. */
private fun Modifier.widenBy(side: Dp) = layout { content, limits ->
    val extra = side.roundToPx()
    val width = limits.maxWidth + 2 * extra
    val placed = content.measure(limits.copy(minWidth = width, maxWidth = width))
    layout(limits.maxWidth, placed.height) { placed.place(-extra, 0) }
}

/** The background of the chosen one goes past the margin, so that all the names stay aligned with the title. */
@Composable
private fun ProviderRow(
    name: String, note: String?, isChosen: Boolean, isMain: Boolean = false, opensMore: Boolean = false, onClick: () -> Unit,
) = Row(
    Modifier.padding(bottom = 4.dp).widenBy(12.dp).clip(RoundedCornerShape(16.dp))
        .background(if (isChosen) Colors.raised else Color.Transparent).semantics { selected(isChosen) }
        .clickable(role = if (opensMore) Role.Button else Role.RadioButton, onClick = onClick)
        .heightIn(min = if (isMain) 72.dp else 58.dp).padding(horizontal = 12.dp, vertical = 8.dp),
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        if (isMain) Text(name, fontSize = 20.sp, fontWeight = FontWeight.SemiBold) else Text(name)
        note?.let { Text(it, color = Colors.soft, fontSize = 14.sp) }
    }
    if (isChosen) Icon(Icons.check, null, tint = Colors.ice)
    if (opensMore) Icon(Icons.next, null, Modifier.size(20.dp), Colors.soft)
}

@Composable
private fun Models(provider: Provider, chosen: Model?, onChoose: (Model?) -> Unit) {
    Section(stringResource(R.string.model))
    Row(
        Modifier.padding(top = 6.dp).fillMaxWidth().height(IntrinsicSize.Min).clip(RoundedCornerShape(28.dp))
            .background(Colors.raised).padding(4.dp).selectableGroup(),
    ) {
        for (model in listOf(null) + provider.models) {
            val isChosen = model == chosen
            Column(
                Modifier.weight(1f).fillMaxHeight().heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp))
                    .background(if (isChosen) Colors.ice else Color.Transparent)
                    .selectable(isChosen, role = Role.RadioButton) { onChoose(model) },
                Arrangement.Center, Alignment.CenterHorizontally,
            ) {
                val color = if (isChosen) Colors.ground else Colors.soft
                Text(
                    model?.name ?: stringResource(R.string.by_default), color = color, fontSize = 15.sp,
                    fontWeight = FontWeight.Medium, maxLines = 1,
                )
                if (model == null && provider.defaultModel.isNotEmpty()) {
                    Text("(${provider.defaultModel})", color = color, fontSize = 11.sp, lineHeight = 13.sp, maxLines = 1)
                }
            }
        }
    }
}

/** The first stop is the server's own level. */
@Composable
private fun Effort(efforts: List<String>, chosen: String?, onChoose: (String?) -> Unit) {
    val stops = listOf(null) + efforts
    val name = effortName(chosen)
    Row(Modifier.padding(top = 24.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.effort), Modifier.weight(1f).semantics { heading() }, fontWeight = FontWeight.SemiBold)
        Text(name, color = Colors.ice)
    }
    val label = stringResource(R.string.effort)
    Slider(
        stops.indexOf(chosen).toFloat(),
        { value -> stops[value.roundToInt()].let { if (it != chosen) onChoose(it) } },
        Modifier.semantics { contentDescription = label; stateDescription = name },
        valueRange = 0f..efforts.size.toFloat(), steps = efforts.size - 1,
        colors = SliderDefaults.colors(inactiveTrackColor = Colors.raised, inactiveTickColor = Colors.soft),
    )
    Row {
        Text(effortName(null), Modifier.weight(1f), Colors.soft, fontSize = 14.sp)
        Text(effortName(efforts.last()), color = Colors.soft, fontSize = 14.sp)
    }
}

@Composable
private fun effortName(effort: String?) = when (effort) {
    null -> stringResource(R.string.by_default)
    "low" -> stringResource(R.string.effort_low)
    "medium" -> stringResource(R.string.effort_medium)
    "high" -> stringResource(R.string.effort_high)
    "xhigh" -> stringResource(R.string.effort_xhigh)
    "max" -> stringResource(R.string.effort_max)
    else -> effort
}

@Composable
private fun Dialogs(phone: MainActivity) {
    val ui = phone.ui
    if (ui.isPairing) {
        var code by remember { mutableStateOf("") }
        Ask(R.string.pairing_title, R.string.pairing_message, R.string.pair, { ui.isPairing = false }, {
            ui.isPairing = false
            phone.pair(code)
        }) {
            OutlinedTextField(
                code, { code = it.filter(Char::isDigit).take(8) }, Modifier.padding(top = 12.dp), singleLine = true,
                label = { Text(stringResource(R.string.pairing_hint)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
        }
    }
    if (ui.isAddingProvider) AddProvider(phone)
    ui.providerToDelete?.let { provider ->
        Ask(R.string.delete_provider_title, R.string.delete_provider_message, R.string.delete, { ui.providerToDelete = null }, {
            ui.providerToDelete = null
            phone.deleteProvider(provider)
        }) { Text("“${provider.name}”", Modifier.padding(top = 12.dp)) }
    }
    ui.afterTailscale?.let { next ->
        Ask(R.string.tailscale_title, R.string.tailscale_message, R.string.turn_on, { ui.afterTailscale = null }, {
            ui.afterTailscale = null
            phone.turnOnTailscale(next)
        })
    }
    if (ui.isTurningTailscaleOff) {
        Ask(R.string.tailscale_off_title, R.string.tailscale_off_message, R.string.turn_off, { ui.isTurningTailscaleOff = false }, {
            ui.isTurningTailscaleOff = false
            Tailscale.turnOff(phone)
        })
    }
    if (ui.isTurningAutoOn) {
        Ask(R.string.auto_title, R.string.auto_message, R.string.turn_on, { ui.isTurningAutoOn = false }, {
            ui.isTurningAutoOn = false
            phone.setAuto(true)
        })
    }
    if (ui.isChoosingSenses && !ui.isPairing) {
        Ask(
            R.string.senses_title, R.string.senses_message, R.string.turn_all_on, { phone.chooseSenses(false) },
            { phone.chooseSenses(true) }, no = R.string.leave_off, onDismiss = { ui.isChoosingSenses = false },
        )
    }
    ui.setup.firstOrNull()?.takeIf { !ui.isPairing }?.let { sense ->
        val next = { ui.setup = ui.setup.drop(1) }
        Ask(sense.title, R.string.setup_message, R.string.open_settings, next, {
            next()
            phone.requestAccess(sense)
        })
    }
    ui.chatToDelete?.let { chat ->
        Ask(R.string.delete_chat, R.string.delete_message, R.string.delete, { ui.chatToDelete = null }, {
            ui.chatToDelete = null
            phone.deleteChat(chat)
        }) { Text("“${chat.title}”", Modifier.padding(top = 12.dp)) }
    }
    if (ui.isDeletingChats) {
        val chats = ui.closedChats
        Ask(R.string.delete_all_title, R.string.delete_all_message, R.string.delete, { ui.isDeletingChats = false }, {
            ui.isDeletingChats = false
            phone.deleteChats(chats)
        }) { Text(stringResource(R.string.delete_all_count, chats.size), Modifier.padding(top = 12.dp)) }
    }
}

@Composable
private fun AddProvider(phone: MainActivity) {
    val ui = phone.ui
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    var model by remember { mutableStateOf("") }
    val isReady = !ui.isSavingProvider && listOf(name, url, key).none(String::isBlank)
    AlertDialog(
        { ui.isAddingProvider = false }, title = { Text(stringResource(R.string.add_provider)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.provider_message))
                Line(R.string.provider_name, name) { name = it.take(40) }
                Line(R.string.provider_url, url, KeyboardType.Uri) { url = it }
                if (url.trim().startsWith("http://", ignoreCase = true)) {
                    Text(stringResource(R.string.provider_not_encrypted), color = Colors.bad, fontSize = 14.sp)
                }
                Line(R.string.provider_key, key, KeyboardType.Password) { key = it }
                Line(R.string.provider_model, model) { model = it }
                ui.providerStatus?.let {
                    Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = Colors.bad)
                }
            }
        },
        confirmButton = {
            TextButton({ phone.addProvider(name, url, key, model) }, enabled = isReady) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton({ ui.isAddingProvider = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun Line(label: Int, value: String, type: KeyboardType = KeyboardType.Text, onChange: (String) -> Unit) = OutlinedTextField(
    value, onChange, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(label)) },
    visualTransformation = if (type == KeyboardType.Password) PasswordVisualTransformation() else VisualTransformation.None,
    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = type),
)

@Composable
fun Ask(
    title: Int, message: Int, yes: Int, onNo: () -> Unit, onYes: () -> Unit, no: Int = R.string.cancel,
    onDismiss: () -> Unit = onNo, more: @Composable () -> Unit = {},
) = AlertDialog(
        onDismiss, title = { Text(stringResource(title)) },
        text = { Column { Text(stringResource(message)); more() } },
        confirmButton = { TextButton(onYes) { Text(stringResource(yes)) } },
        dismissButton = { TextButton(onNo) { Text(stringResource(no)) } },
    )

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BottomSheet(title: String, onClose: () -> Unit, onBack: (() -> Unit)? = null, titleSize: TextUnit = 19.sp, content: @Composable () -> Unit) =
    ModalBottomSheet(
        onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Colors.panel,
        contentColor = Colors.ink,
    ) {
        Column(Modifier.navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 24.dp)) {
            Row(Modifier.padding(bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                onBack?.let { IconButton(Icons.back, stringResource(R.string.back), onClick = it) }
                Text(title, Modifier.semantics { heading() }, fontSize = titleSize, fontWeight = FontWeight.SemiBold)
            }
            content()
        }
    }

@Composable
fun Choice(name: String, isChosen: Boolean, role: Role = Role.RadioButton, color: Color? = null, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().semantics { selected(isChosen) }.clickable(role = role, onClick = onClick).heightIn(min = 54.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    color?.let { Box(Modifier.padding(end = 14.dp).size(22.dp).background(it, CircleShape)) }
    Text(name, Modifier.weight(1f))
    if (isChosen) Icon(Icons.check, null, tint = Colors.ice)
}

private fun androidx.compose.ui.semantics.SemanticsPropertyReceiver.selected(value: Boolean) =
    set(androidx.compose.ui.semantics.SemanticsProperties.Selected, value)

@Composable
private fun Tile(icon: ImageVector, name: String, modifier: Modifier, onClick: () -> Unit) = Column(
    modifier.height(98.dp).clip(RoundedCornerShape(20.dp)).background(Colors.raised).clickable(role = Role.Button, onClick = onClick),
    Arrangement.spacedBy(10.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
) {
    Icon(icon, null, Modifier.size(26.dp))
    Text(name, fontSize = 15.sp, fontWeight = FontWeight.Medium)
}

@Composable
private fun RowButton(
    icon: ImageVector, name: String, color: Color = LocalContentColor.current, note: String = "", onClick: () -> Unit,
) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button, onClick = onClick)
        .heightIn(min = 52.dp).padding(horizontal = 10.dp),
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    Icon(icon, null, Modifier.size(22.dp), color)
    Text(name, Modifier.weight(1f), color = color, fontWeight = FontWeight.Medium)
    Text(note, color = Colors.soft, fontSize = 14.sp)
}

@Composable
fun IconButton(
    icon: ImageVector, label: String, background: Color = Color.Transparent, tint: Color = Colors.ink,
    isEnabled: Boolean = true, onClick: () -> Unit,
) = Box(
    Modifier.size(44.dp).clip(CircleShape).background(background)
        .clickable(isEnabled, role = Role.Button, onClick = onClick).semantics { contentDescription = label },
    Alignment.Center,
) { Icon(icon, null, tint = if (isEnabled) tint else tint.copy(alpha = .45f)) }
