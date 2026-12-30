package dev.odinseye.app

import android.os.SystemClock
import android.text.format.DateUtils
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.delay

@Composable
fun Conversation(talk: Talk, onChoose: (String) -> Unit, onShow: (Item.Shown) -> Unit) {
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
fun elapsed(startedAt: Long): String {
    var seconds by remember(startedAt) { mutableLongStateOf((SystemClock.elapsedRealtime() - startedAt) / 1000) }
    LaunchedEffect(startedAt) {
        while (true) {
            delay(1000)
            seconds = (SystemClock.elapsedRealtime() - startedAt) / 1000
        }
    }
    return duration(seconds)
}

fun duration(seconds: Long) = if (seconds < 60) "$seconds s" else "${seconds / 60} min ${seconds % 60} s"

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
