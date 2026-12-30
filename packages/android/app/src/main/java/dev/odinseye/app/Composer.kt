package dev.odinseye.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Text above; below it, what to add and who answers on the left, voice and send on the right. */
@Composable
fun Composer(phone: MainActivity) {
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
            IconButton(Icons.mic, stringResource(R.string.talk), Colors.raised, isEnabled = !ui.isBusy, onClick = phone.voice::talk)
            val hasDraft = ui.draft.isNotBlank() || ui.attachment != null
            if (ui.talk.isThinking && !hasDraft) {
                IconButton(
                    Icons.stop, stringResource(R.string.stop), Colors.ice, Colors.ground, !ui.talk.isStopping, onClick = phone.conversations::stop,
                )
            } else {
                val canSend = hasDraft && !ui.isConnecting && !ui.talk.isStopping
                IconButton(
                    Icons.up, stringResource(R.string.send), if (canSend) Colors.ice else Colors.raised,
                    if (canSend) Colors.ground else Colors.ink, canSend,
                ) { phone.conversations.submit() }
            }
        }
    }
}

@Composable
private fun Listening(phone: MainActivity) = Row(Modifier.height(92.dp), verticalAlignment = Alignment.CenterVertically) {
    IconButton(Icons.close, stringResource(R.string.cancel), onClick = phone.voice::cancel)
    Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        Row(Modifier.height(36.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
            for (height in listOf(12, 20, 30, 18, 34, 24, 14, 28, 36, 22, 30, 16, 26, 18, 12)) {
                val shown = height * (.3f + .7f * phone.ui.voiceLevel)
                Box(Modifier.size(4.dp, shown.dp).background(Colors.ice, CircleShape))
            }
        }
        Text(stringResource(R.string.listening), color = Colors.soft, fontSize = 14.sp)
    }
    IconButton(Icons.check, stringResource(R.string.finish), Colors.ice, Colors.ground, onClick = phone.voice::finish)
}
