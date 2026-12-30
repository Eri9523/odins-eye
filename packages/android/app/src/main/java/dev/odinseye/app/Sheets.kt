package dev.odinseye.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

@Composable
fun Sheets(phone: MainActivity) {
    val ui = phone.ui
    val close = { ui.sheet = null }
    when (ui.sheet) {
        Sheet.ADD -> BottomSheet(stringResource(R.string.add), close) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Tile(Icons.camera, stringResource(R.string.camera), Modifier.weight(1f)) { close(); phone.attachments.takePhoto() }
                Tile(Icons.photo, stringResource(R.string.photos), Modifier.weight(1f)) { close(); phone.attachments.pickPhoto() }
                Tile(Icons.file, stringResource(R.string.files), Modifier.weight(1f)) { close(); phone.attachments.pickFile() }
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
                        ProviderRow(provider.name, note, isChosen, isMain = index == 0) { phone.providers.choose(provider) }
                    }
                }
                ui.provider?.let {
                    if (it.models.isNotEmpty() && !it.isFree) Models(it, ui.model, phone.providers::setModel)
                    if (it.efforts.isNotEmpty()) Effort(it.efforts, ui.effort, phone.providers::setEffort)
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
                            phone.providers.chooseFree(provider, model)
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
fun SignInLine(phone: MainActivity) {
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
