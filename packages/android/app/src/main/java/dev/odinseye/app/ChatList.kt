package dev.odinseye.app

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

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
fun ChatList(phone: MainActivity, close: () -> Unit) {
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
            phone.conversations.startNew()
            close()
        }
        val active = ui.tasks?.count(Task::isOn) ?: 0
        RowButton(Icons.clock, stringResource(R.string.tasks), note = if (active > 0) stringResource(R.string.tasks_on, active) else "") {
            phone.taskActions.open()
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
                    if (nothing == R.string.chats_offline) TextButton({ phone.connection.turnOn {} }) {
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
                            phone.conversations.open(talk)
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
                            phone.conversations.open(chat)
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
