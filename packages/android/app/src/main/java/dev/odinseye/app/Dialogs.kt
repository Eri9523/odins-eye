package dev.odinseye.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun Dialogs(phone: MainActivity) {
    val ui = phone.ui
    if (ui.isPairing) {
        var code by remember { mutableStateOf("") }
        Ask(R.string.pairing_title, R.string.pairing_message, R.string.pair, { ui.isPairing = false }, {
            ui.isPairing = false
            phone.connection.pair(code)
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
            phone.providers.delete(provider)
        }) { Text("“${provider.name}”", Modifier.padding(top = 12.dp)) }
    }
    ui.afterTailscale?.let { next ->
        Ask(R.string.tailscale_title, R.string.tailscale_message, R.string.turn_on, { ui.afterTailscale = null }, {
            ui.afterTailscale = null
            phone.connection.turnOn(next)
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
            phone.conversations.delete(chat)
        }) { Text("“${chat.title}”", Modifier.padding(top = 12.dp)) }
    }
    if (ui.isDeletingChats) {
        val chats = ui.closedChats
        Ask(R.string.delete_all_title, R.string.delete_all_message, R.string.delete, { ui.isDeletingChats = false }, {
            ui.isDeletingChats = false
            phone.conversations.delete(chats)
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
            TextButton({ phone.providers.add(name, url, key, model) }, enabled = isReady) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton({ ui.isAddingProvider = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
fun Line(label: Int, value: String, type: KeyboardType = KeyboardType.Text, onChange: (String) -> Unit) = OutlinedTextField(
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
