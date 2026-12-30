package dev.odinseye.app

import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun Settings(phone: MainActivity) {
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

val LANGUAGES = mapOf("en" to "English", "es" to "Español")

@Composable
fun currentLanguage(): String =
    androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language.takeIf { it in LANGUAGES } ?: "en"

fun Level.label() = when (this) {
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
