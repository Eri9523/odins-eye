package dev.odinseye.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalTime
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
                            ui.isTailscaleOn, phone.connection::set, Modifier.padding(end = 6.dp).semantics { contentDescription = tailscale },
                            thumbContent = { Icon(Icons.tailscale, null, Modifier.size(16.dp)) }, enabled = !ui.isConnecting,
                            colors = SwitchDefaults.colors(
                                checkedIconColor = Colors.ice, uncheckedThumbColor = Colors.soft, uncheckedIconColor = Colors.ground,
                                uncheckedTrackColor = Colors.raised, uncheckedBorderColor = Colors.soft,
                            ),
                        )
                        val task = ui.talk.chat?.let { chat -> ui.tasks?.find { it.chat == chat.id } }
                        if (task != null) IconButton(Icons.clock, stringResource(R.string.edit_task)) {
                            phone.taskActions.open()
                            phone.taskActions.edit(task)
                        }
                        else IconButton(Icons.pen, stringResource(R.string.new_chat), isEnabled = !ui.isConnecting, onClick = phone.conversations::startNew)
                    }
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        key(ui.talk) { if (ui.talk.items.isEmpty()) Greeting(phone) else Conversation(ui.talk, phone.conversations::choose) { ui.shown = it } }
                    }
                    ui.status?.let {
                        Text(
                            it, Modifier.padding(horizontal = 24.dp, vertical = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
                            color = if (ui.talk.hasNoQuota) Colors.bad else Colors.ice, fontSize = 15.sp,
                        )
                    }
                    ui.providers.firstOrNull()?.takeIf { ui.talk.hasNoQuota && !it.isFree }?.let { main ->
                        Button(
                            { phone.conversations.continueWith(main) }, Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp).height(52.dp),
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
