package dev.odinseye.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.LocaleManager
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.LocaleList
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.concurrent.thread

/** The only screen. It follows what Android tells it, and leaves the work to the classes that it creates. */
class MainActivity : ComponentActivity() {
    val ui = UiState()
    val access by lazy { Access(this) }
    /** One thread for each chat that is being answered. */
    private val parallel = Executors.newCachedThreadPool()
    /** Separate, so that the chat list loads while a message is being answered. */
    private val background = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    val gateway by lazy { Gateway(this) }
    val preferences by lazy { getSharedPreferences("ui", MODE_PRIVATE) }
    @Volatile var isInFront = false
        private set
    private var updateAsked: Int? = null
    /** When to ask for the weather again, in `SystemClock.elapsedRealtime`. */
    private var nextWeather = 0L
    private var stopWatching = {}
    /** The user called the assistant, so it listens as soon as the app is in front. */
    private var isCalled = false

    val conversations = Conversations(this)
    val senseCalls = SenseCalls(this)
    val attachments = Attachments(this)
    val voice = Voice(this)
    val taskActions = TaskActions(this)
    val providers = Providers(this)
    val connection = Connection(this)
    val signIn by lazy { SignIn(this) }
    val updater by lazy { Updater(this) }
    val lock by lazy { Lock(this) }

    val isPaired get() = gateway.isPaired

    private var afterPermission: (() -> Unit)? = null
    private val permissions = registerForActivityResult(RequestMultiplePermissions()) { granted ->
        ui.accessVersion++
        if (granted.values.any { it }) afterPermission?.invoke()
        afterPermission = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        current = this
        val locales = getSystemService(LocaleManager::class.java)
        if (locales.applicationLocales.isEmpty) locales.applicationLocales = LocaleList.forLanguageTags("en")
        enableEdgeToEdge(
            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        updater.open()
        ui.isTailscaleOn = Tailscale.isOn()
        stopWatching = Tailscale.watch(this) { isOn ->
            if (isOn == ui.isTailscaleOn) return@watch
            ui.isTailscaleOn = isOn
            refresh()
        }
        Scene.load(preferences)
        setContent { App(this) }
        ui.isPairing = !gateway.isPaired
        ui.isAuto = access.isAuto
        if (savedInstanceState == null) {
            openFrom(intent)
            if (preferences.getBoolean(SET_UP, false)) askPermissions() else ui.isChoosingSenses = true
        }
    }

    override fun onResume() {
        super.onResume()
        isInFront = true
        Scene.load(preferences) // The season may have changed.
        if (SystemClock.elapsedRealtime() > nextWeather + WEATHER_MILLIS) Scene.weather = null // Too old, if the server does not answer.
        refresh()
        ui.accessVersion++
        Notices.clear(this)
        showWork()
        if (isCalled) {
            isCalled = false
            voice.talk()
        }
        updateAsked?.let(updater::ask)
        updateAsked = null
        if (lock.relocks()) {
            ui.isLocked = true
            lock.prompt { ui.isLocked = false }
        }
    }

    fun retryUnlock() = lock.prompt { ui.isLocked = false }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFrom(intent)
    }

    /** The user tapped a notification or shared something from another app. */
    private fun openFrom(intent: Intent) {
        if (intent.action == Intent.ACTION_SEND) return receive(intent)
        if (intent.action == Intent.ACTION_ASSIST) return beCalled(intent)
        if (intent.getBooleanExtra(Notices.TASKS, false)) return taskActions.open()
        val version = intent.getIntExtra(Notices.UPDATE, 0)
        if (version > BuildConfig.VERSION_CODE) return openUpdate(version)
        val id = intent.getLongExtra(Notices.CHAT, 0)
        if (id == 0L) return
        val chat = Chat(id, intent.getStringExtra("title").orEmpty(), 0)
        val draft = intent.getStringExtra(Notices.DRAFT)
        val talk = ui.talks.find { it.chat?.id == id }
        if (talk != null) conversations.open(talk) else {
            // Shown before it loads, so that the draft is not lost without connection.
            if (draft != null && !ui.isConnecting && ui.talk.chat?.id != id) ui.talk = Talk(chat)
            conversations.open(chat, isNew = true)
        }
        if (draft != null && ui.talk.chat?.id == id) ui.draft = "${ui.draft}\n$draft".trim()
        showChat()
    }

    /** The empty chat shows how the update goes. */
    private fun openUpdate(version: Int) {
        showChat()
        if (ui.draft.isEmpty() && ui.attachment == null) conversations.startNew()
        ui.update = version
        updateAsked = version // Android only shows its dialog over an app that is already in front.
    }

    private fun showChat() {
        taskActions.close()
        ui.isInSettings = false
        ui.shown = null
    }

    /** Listens in an empty chat, so that nothing that was already written is sent with what the user says. */
    private fun beCalled(intent: Intent) {
        val behind = AssistActivity.takeBehind()
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0 || ui.isConnecting) return
        ui.afterTailscale = null
        voice.cancel()
        showChat()
        conversations.startNew()
        ui.talk.behind = behind
        isCalled = !ui.isPairing && preferences.getBoolean(SET_UP, false)
    }

    val isAssistant get() = getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_ASSISTANT)

    /** Android only lets the user choose it by hand. */
    fun chooseAssistant() = try {
        startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
    } catch (_: ActivityNotFoundException) {
        startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
    }

    /** Prepares a new chat with what was shared. Nothing is sent until the user does it. */
    private fun receive(intent: Intent) {
        // Android repeats the last intent when the app is opened again from the recent ones.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0 || ui.isConnecting) return
        // Either would send whatever is in the chat on the screen.
        ui.afterTailscale = null
        voice.cancel()
        showChat()
        conversations.startNew()
        ui.draft = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()
        val file = intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) ?: return
        if (isFromOutside(file.scheme, file.authority, packageName)) attachments.attach(file, intent.type)
        else ui.status = getString(R.string.bad_file)
    }

    override fun onPause() {
        isInFront = false
        lock.onLeave()
        showWork()
        super.onPause()
    }

    override fun onDestroy() {
        if (current === this) current = null
        stopWatching()
        updater.close()
        parallel.shutdown()
        background.shutdown()
        conversations.close()
        voice.close()
        super.onDestroy()
    }

    fun chooseSenses(on: Boolean) {
        ui.isChoosingSenses = false
        access.startsOn = on
        ui.accessVersion++
        preferences.edit().putBoolean(SET_UP, true).apply()
        askPermissions()
        if (on) ui.setup = Senses.all.filter { it.settings != null && !it.isReady(this) }.distinctBy { it.settings?.action }
    }

    /** Asks once for each sense, so an update that adds senses asks only for the new ones. */
    private fun askPermissions() {
        val asked = preferences.getStringSet(ASKED, null).orEmpty()
        val needed = Senses.all.filter { it.name !in asked && access.level(it) != Level.OFF && !it.isReady(this) }
            .flatMap(Sense::permissions).distinct() + listOf(Manifest.permission.POST_NOTIFICATIONS).filter { it !in asked }
        preferences.edit().putStringSet(ASKED, (Senses.all.map(Sense::name) + Manifest.permission.POST_NOTIFICATIONS).toSet()).apply()
        if (needed.isNotEmpty()) permissions.launch(needed.toTypedArray())
    }

    fun addWidget() {
        if (!Widget.add(this)) ui.status = getString(R.string.no_widget)
    }

    fun setAuto(on: Boolean) {
        access.isAuto = on
        ui.isAuto = on
        ui.accessVersion++
    }

    fun setLanguage(tag: String) {
        getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(tag)
    }

    /** What the notification says of the work in progress. */
    fun showWork() = Working.show(this, ui.talks.filter(Talk::isThinking), isAway = !isInFront)

    // Work out of the main thread

    fun fail(error: Throwable, provider: Provider? = null, talk: Talk = ui.talk) {
        if (error is NotPairedException) ui.isPairing = true
        if (error is SignedOutException) signIn.showEnded() // It stays on the screen, so the status does not repeat it.
        talk.status = if (error is SignedOutException) null else message(error, provider)
    }

    fun message(error: Throwable, provider: Provider? = null) = when (error) {
        is NotPairedException -> getString(R.string.not_linked)
        is SignedOutException -> getString(R.string.sign_in_ended)
        is BusyException -> getString(R.string.busy)
        is NoAnswerException -> getString(R.string.no_answer, provider?.name ?: getString(R.string.server))
        is NoQuotaException ->
            if (error.seconds > 0) getString(R.string.no_quota_until, duration(error.seconds / 60 + 1)) else getString(R.string.no_quota)
        else -> getString(R.string.unreachable)
    }

    private fun duration(minutes: Long) = if (minutes < 60) "$minutes min" else "${minutes / 60} h ${minutes % 60} min"

    fun inParallel(work: () -> Unit) = parallel.execute(work)

    /** One after another. */
    fun <T> inBackground(work: () -> T, onDone: (Result<T>) -> Unit) = background.execute {
        val result = runCatching(work)
        runOnUiThread { onDone(result) }
    }

    /** Tells the user if it fails. */
    fun <T> load(work: () -> T, show: (T) -> Unit) = inBackground(work) { it.onSuccess(show).onFailure(::fail) }

    /** In the background, because the location may take long. Whatever fails leaves the sky of the season. */
    private fun refreshWeather() {
        if (!Scene.followsWeather || !isInFront || SystemClock.elapsedRealtime() < nextWeather) return
        nextWeather = SystemClock.elapsedRealtime() + WEATHER_MILLIS
        thread {
            val weather = runCatching { Senses.roughPlace(this, access)?.let { gateway.weather(it.latitude, it.longitude) } }.getOrNull()
            runOnUiThread { Scene.weather = weather.takeIf { Scene.followsWeather } }
        }
    }

    fun setFollowsWeather(on: Boolean) {
        Scene.follow(preferences, on)
        nextWeather = 0
        refreshWeather()
    }

    private val refreshAgain = Runnable { if (isInFront) refresh() }

    /** Loads providers and chats, quietly. Without an answer it tries again while the app is in front. */
    fun refresh() {
        main.removeCallbacks(refreshAgain)
        if (!gateway.isPaired) return
        background.execute {
            val state = if (Tailscale.isOn()) runCatching { gateway.state() }.getOrNull() else null
            val lost = state?.working.orEmpty().filter(conversations::isLost).mapNotNull { work ->
                runCatching { work to work.chat?.let { conversations.items(gateway.messages(it)) }.orEmpty() }.getOrNull()
            }
            val tasks = if (state != null) runCatching { TaskAlarm.sync(this, gateway) }.getOrNull() else null
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                ui.chats = state?.chats
                for ((work, items) in lost) conversations.rejoin(work, state?.chats?.find { it.id == work.chat }, items)
                taskActions.show(tasks)
                if (state == null) {
                    main.removeCallbacks(refreshAgain)
                    main.postDelayed(refreshAgain, REFRESH_MILLIS)
                    return@runOnUiThread
                }
                if (ui.status == getString(R.string.unreachable)) ui.status = null
                signIn.show(state.login)
                ui.update = state.app.takeIf { it > BuildConfig.VERSION_CODE }
                refreshWeather()
                providers.update(state.providers)
            }
        }
    }

    // What the senses use

    /** `then` goes on if the user allows it. */
    fun ask(permission: String, then: () -> Unit) {
        afterPermission = then
        permissions.launch(arrayOf(permission))
    }

    fun requestAccess(sense: Sense) {
        if (sense.settings != null && !sense.isServiceOn()) return startActivity(sense.settings)
        if (sense.permissions.isNotEmpty()) permissions.launch(sense.permissions.toTypedArray())
    }

    fun requireFront() {
        if (!isInFront) error("Odin's Eye must be in front for this")
    }

    /** The user tapped a phone: link. */
    fun openLink(link: String) {
        val isOpen = try {
            PhoneLink.intent(this, link)?.let(::startActivity) != null
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
        ui.status = if (isOpen) null else getString(R.string.bad_link)
    }

    /** Opens another app for the model. */
    fun start(intent: Intent) {
        requireFront() // Android ignores it from the background.
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            error("No app can do this")
        }
    }

    /** What was said, or null. */
    fun listen(): String? {
        requireFront()
        return await(LISTEN_SECONDS, voice::listen)
    }

    /** Starts something on the main thread and waits for its answer. Null if it does not come in time. */
    fun <T> await(seconds: Long, start: ((T) -> Unit) -> Unit): T? {
        val result = CompletableFuture<T>()
        runOnUiThread {
            try {
                if (isDestroyed) error("Odin's Eye was closed")
                start { result.complete(it) }
            } catch (e: Exception) {
                result.completeExceptionally(e)
            }
        }
        return try { result.get(seconds, TimeUnit.SECONDS) } catch (_: TimeoutException) { null }
    }

    companion object {
        /** For what the user does in a notification. Only the main thread changes it. */
        @SuppressLint("StaticFieldLeak") // Cleared when it closes.
        var current: MainActivity? = null
            private set
        private const val SET_UP = "areSensesChosen"
        private const val REFRESH_MILLIS = 3000L
        private const val ASKED = "askedSenses"
        private const val WEATHER_MILLIS = 15 * 60_000L
        private const val LISTEN_SECONDS = 60L
    }
}

/** Whether a shared file belongs to another app, so that none can make this one read its own private files. */
fun isFromOutside(scheme: String?, authority: String?, app: String) =
    scheme == "content" && authority != null && !authority.substringAfterLast('@').startsWith(app)
