# android

Kotlin and Compose app for the phone: chats by text, voice, photos and files, and the senses that the model can use. See [the design](../../docs/design.md).

`MainActivity.kt` is the only screen of the app. It follows what Android tells it and gives each kind of work to one class: `Conversations`
(messages and answers), `SenseCalls` (what the model asks of the phone, and the approvals), `Attachments`, `Voice`, `TaskActions`,
`Providers`, `Connection`, `SignIn`, `Updater` and `Lock`. They share `UiState`, which the Compose functions draw: `App.kt` puts together
`ConversationScreen.kt`, `Composer.kt`, `ChatList.kt`, `SettingsScreen.kt`, `TasksScreen.kt`, `Sheets.kt` and `Dialogs.kt`.

The senses are in `Sense.kt`, `Surroundings.kt`, `Personal.kt`, `Actions.kt` and `Reach.kt`. To add one, add it to one of those
lists; the gateway does not change. The user sets the level of
each one in Settings. All start on, and the app asks on its first start whether to keep
them on. Those that
start at `Level.ASK` need approval until the user allows them, or turns on auto mode for those with `canBeAuto`. `Access.kt` holds the levels and the apps that are never read.

The interface is in English (default) and Spanish. To add a language, add its `values-LANG/strings.xml` and list it in
`xml/locales.xml` and in `LANGUAGES` (`SettingsScreen.kt`).

The season (`Season.kt`) changes what falls behind the chat, the tree and the highlight color. It also leaves snow, petals, grass or dry
leaves on the message field (`Cover.kt`), which a finger moves away. It follows the calendar, and the user can fix
the season and the color in Settings.

When it rains or there is a storm where the user is, `Weather.kt` draws that instead of what the season drops. The gateway asks for it, and the
user can turn it off in Settings.

Other apps can share a text, link, photo or file with it, which opens a new chat with that ready to send.

The model can make pages (artifacts) and show pictures of the server, which open from the chat (`Shown.kt`). A page runs its own JavaScript
but has no internet, files or links: its content policy and the WebView block them.

An answer can end with options to choose (`Choice.kt`). The one that the user taps is sent as their message.

While the model works, the chat shows its steps (`Steps.kt`), or what it is doing if it gave none. The notification shows them too, with a
Stop button, and out of the app it asks Android to put the count next to the clock (a Live Update), which the user or the phone may not allow.

The notification of an answer takes a reply or has the first three options to choose, if they can be read there. The one of an approval has Allow and No, if the request fits there (`NoticeAction.kt`). Allowing
and replying need the phone unlocked. If Android has closed the app, the reply waits as a draft in its chat.

The user can choose the app as the phone's assistant. `AssistActivity` keeps a picture of the app that was on the screen, which leaves the phone only
if the model uses `see_screen`, with that sense's level and private apps. Then the app opens an empty chat and listens.

Answers can carry `phone:` links, which open a photo, contact, event or app on the phone (`PhoneLink.kt`).

The server cannot reach the phone, so `TaskAlarm` (`Tasks.kt`) sets an exact alarm for a minute after the next scheduled task, asks for
its result and shows the notification. Without connection it tries again, each time later, up to once an hour.

## Set up an environment

Do this once for each environment (`dev` or `pro`), after deploying its gateway. The [main page](../../README.md#get-started) has the commands:

1. Copy the gateway's `cert.pem` to `app/src/ENV/res/raw/gateway.crt`. Git ignores it.
2. Create `gateway-ENV.properties` here with the `url` of the gateway and, for the greeting, your `name`. Git
   ignores it.
3. Install the app and [pair the phone](../gateway/README.md#pair-a-phone).

## Build and install

Needs JDK 17 (`JAVA_HOME`) and the Android SDK (`ANDROID_HOME`). The phone must be connected to Tailscale to use
the app.

```sh
./gradlew :app:assembleDevDebug
./gradlew :app:testDevDebugUnitTest
./install.sh dev
```

To offer an update to the phone without a cable, run `./publish.sh dev "what is new"` on the server, or `pro` from `main`, after committing. The app
then shows "Update available". `Updater.kt` downloads it only after the user's face, fingerprint or PIN, and Android asks again before installing it.
Android only accepts the same signature. The signing key is on the server, so whoever controls the server can sign an update: the
approval on the phone is then the only limit. Update only when you expect one.

For `pro`, from `main`: `./gradlew :app:assembleProRelease`, then `./install.sh pro`.
Both apps can be installed at once. `install.sh` fails if screen control or notifications stop working after the update.
Do not run instrumentation tests on a phone in use: they force the app to stop, and Android leaves screen control off.
