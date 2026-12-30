package dev.odinseye.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.KeyguardManager
import android.app.LocaleManager
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.LocaleList
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.locks.ReentrantLock
import org.json.JSONArray
import org.json.JSONObject
import kotlin.concurrent.thread

class MainActivity : ComponentActivity() {
    private val screen = UUID.randomUUID().toString()
    val ui = UiState()
    val access by lazy { Access(this) }
    /** One thread for each chat that is being answered. */
    private val conversations = Executors.newCachedThreadPool()
    /** Separate, so that the chat list loads while a message is being answered. */
    private val background = Executors.newSingleThreadExecutor()
    /** What the user writes while the model works, in order. Never behind a request that waits for the network. */
    private val messages = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    val gateway by lazy { Gateway(this) }
    val preferences by lazy { getSharedPreferences("ui", MODE_PRIVATE) }
    /** When the user last opened each chat, to know which results of tasks are new. */
    private val readChats by lazy { getSharedPreferences("read_chats", MODE_PRIVATE) }
    private val photoFile by lazy { File(cacheDir, "photos/photo.jpg") }
    /** Set while the model, and not the user, is waiting for the photo. */
    private var onPhoto: ((ByteArray?) -> Unit)? = null
    /** Chats share one camera, microphone, screen and user, so their calls take turns. */
    private val senses = ReentrantLock(true)
    @Volatile private var isInFront = false
    private var updateAsked: Int? = null
    /** When to ask for the weather again, in `SystemClock.elapsedRealtime`. */
    private var nextWeather = 0L
    private var recognizer: SpeechRecognizer? = null
    private var onHeard: ((String?) -> Unit)? = null
    private var voice: TextToSpeech? = null
    private var stopWatching = {}
    /** The user called the assistant, so it listens as soon as the app is in front. */
    private var isCalled = false

    val signIn by lazy { SignIn(this) }
    val updater by lazy { Updater(this) }
    val lock by lazy { Lock(this) }

    val isPaired get() = gateway.isPaired

    private val camera = registerForActivityResult(StartActivityForResult()) { result ->
        val photo = if (result.resultCode == RESULT_OK) attempt { jpeg(Uri.fromFile(photoFile)) } else null
        photoFile.delete()
        val model = onPhoto
        if (model != null) model(photo) else photo?.let { ui.attachment = photoAttachment(it) }
    }
    private val gallery = registerForActivityResult(PickVisualMedia()) { uri -> uri?.let(::attach) }
    private val documents = registerForActivityResult(OpenDocument()) { uri -> uri?.let(::attach) }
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
            talk()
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
        if (intent.getBooleanExtra(Notices.TASKS, false)) return openTasks()
        val version = intent.getIntExtra(Notices.UPDATE, 0)
        if (version > BuildConfig.VERSION_CODE) return openUpdate(version)
        val id = intent.getLongExtra(Notices.CHAT, 0)
        if (id == 0L) return
        val chat = Chat(id, intent.getStringExtra("title").orEmpty(), 0)
        val draft = intent.getStringExtra(Notices.DRAFT)
        val talk = ui.talks.find { it.chat?.id == id }
        if (talk != null) openTalk(talk) else {
            // Shown before it loads, so that the draft is not lost without connection.
            if (draft != null && !ui.isConnecting && ui.talk.chat?.id != id) ui.talk = Talk(chat)
            openChat(chat, isNew = true)
        }
        if (draft != null && ui.talk.chat?.id == id) ui.draft = "${ui.draft}\n$draft".trim()
        showChat()
    }

    /** The empty chat shows how the update goes. */
    private fun openUpdate(version: Int) {
        showChat()
        if (ui.draft.isEmpty() && ui.attachment == null) newChat()
        ui.update = version
        updateAsked = version // Android only shows its dialog over an app that is already in front.
    }

    private fun showChat() {
        closeTasks()
        ui.isInSettings = false
        ui.shown = null
    }

    /** Listens in an empty chat, so that nothing that was already written is sent with what the user says. */
    private fun beCalled(intent: Intent) {
        val behind = AssistActivity.takeBehind()
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0 || ui.isConnecting) return
        ui.afterTailscale = null
        cancelListening()
        showChat()
        newChat()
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
        cancelListening()
        showChat()
        newChat()
        ui.draft = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()
        val file = intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) ?: return
        if (isFromOutside(file.scheme, file.authority, packageName)) attach(file, intent.type)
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
        conversations.shutdown()
        background.shutdown()
        messages.shutdown()
        recognizer?.destroy()
        voice?.shutdown()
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

    // Conversation

    fun submit(spoken: Boolean = false) {
        val attachment = ui.attachment
        val text = ui.draft.trim().ifEmpty {
            if (attachment == null) return
            getString(if (attachment.type.startsWith("image/")) R.string.photo_question else R.string.file_question)
        }
        val talk = ui.talk
        if (!canSend(talk) { submit(spoken) }) return
        ui.draft = ""
        ui.attachment = null
        ui.status = null
        talk.hasNoQuota = false
        if (talk.isThinking) sendMore(talk, text, attachment) else send(talk, text, attachment, spoken)
    }

    /** Sends the option that the user tapped. What they were writing stays. */
    fun choose(option: String) {
        val talk = ui.talk
        if (talk.isThinking || !canSend(talk) { choose(option) }) return
        ui.status = null
        talk.hasNoQuota = false
        send(talk, option, null, spoken = false)
    }

    /** If it needs Tailscale, `again` runs once it is on. */
    private fun canSend(talk: Talk, again: () -> Unit): Boolean {
        if (ui.isConnecting || talk.isStopping) return false
        if (!gateway.isPaired) {
            ui.isPairing = true
            return false
        }
        if (!talk.isThinking && !Tailscale.isOn()) {
            ui.afterTailscale = again
            return false
        }
        return true
    }

    /** What the notification says of the work in progress. */
    private fun showWork() = Working.show(this, ui.talks.filter(Talk::isThinking), isAway = !isInFront)

    private fun send(talk: Talk, text: String, attachment: Attachment?, spoken: Boolean) {
        val before = talk.items.size
        talk.items += mine(text, attachment)
        talk.turn = UUID.randomUUID().toString()
        talk.startedAt = SystemClock.elapsedRealtime()
        follow(talk, before, text, attachment, spoken)
    }

    /** Goes on with an answer that the server is working on, which the app forgot when Android closed it. */
    private fun rejoin(work: Work, chat: Chat?, items: List<Item>) {
        if (ui.isConnecting || followers[work.turn] == screen) return
        val shown = ui.talk
        val talk = Talk(chat)
        talk.items += items
        talk.items += work.texts.map { Item.Mine(it, null, null) }
        talk.turn = work.turn
        talk.startedAt = SystemClock.elapsedRealtime() - work.seconds * 1000
        if (shown.isUnused || chat != null && shown.chat?.id == chat.id) {
            talk.draft = shown.draft
            talk.attachment = shown.attachment
            ui.talk = talk
        }
        follow(talk, items.size, isBack = true)
    }

    /** Shows the answer while it comes. The items from `before` on go back to the draft if it fails. */
    private fun follow(
        talk: Talk, before: Int, text: String = "", attachment: Attachment? = null, spoken: Boolean = false, isBack: Boolean = false,
    ) {
        val provider = ui.provider
        val model = ui.model?.id
        val effort = ui.effort
        val chat = talk.chat?.id
        val turn = talk.turn
        followers[turn] = screen
        Working.begin(this)
        talk.isThinking = true
        ui.talks += talk
        showWork()
        conversations.execute {
            val tools = JSONArray(Senses.available(this).map(Sense::toTool))
            val result = runCatching {
                gateway.send(turn, chat, provider?.id, model, effort, text, attachment, tools, access.isAuto, isBack, { followers[turn] == screen }, { part ->
                    runOnUiThread {
                        talk.items += Item.Reply(part)
                        talk.steps = null
                        showWork()
                    }
                }, { attachment, caption ->
                    val shown = shown(attachment, caption)
                    runOnUiThread { talk.items += shown }
                }, { text, isNew ->
                    runOnUiThread { talk.unfinished = if (isNew) text else talk.unfinished + text }
                }, { steps ->
                    runOnUiThread {
                        talk.steps = steps
                        showWork()
                    }
                }, { doing ->
                    runOnUiThread {
                        talk.doing = doing
                        showWork()
                    }
                }, { name, arguments -> useSense(talk, name, arguments) })
            }
            runOnUiThread {
                if (result.exceptionOrNull() is AbandonedException) return@runOnUiThread Working.end(this)
                talk.isThinking = false
                talk.isStopping = false
                talk.unfinished = ""
                talk.steps = null
                talk.doing = null
                showWork()
                result.onSuccess { talk.chat = it.chat }
                if (!isInFront && result.getOrNull()?.isStopped != true) {
                    val title = getString(if (result.isSuccess) R.string.answer_ready else R.string.answer_failed)
                    Notices.tell(this, title, talk, result.getOrNull())
                }
                if (isDestroyed) return@runOnUiThread Working.end(this)
                val isShown = talk === ui.talk
                if (isShown || result.isSuccess) ui.talks -= talk
                result.onSuccess {
                    if (it.text.isNotEmpty()) talk.items += Item.Reply(it.text)
                    it.choice?.let { choice -> talk.items += Item.Asked(choice) }
                    if (it.isStopped) talk.items += Item.Used(getString(R.string.stopped))
                    if (!isShown) ui.unread[it.chat.id] = (SystemClock.elapsedRealtime() - talk.startedAt) / 1000
                    if (spoken && !it.isStopped && isShown) say(it.told)
                    refresh()
                    if (isBack && talk.late == null) reload(talk)
                    sendLate(talk)
                }
                result.onFailure {
                    val unsent = talk.items.drop(before).filterIsInstance<Item.Mine>().joinToString("\n") { mine -> mine.text }
                    talk.items.removeRange(before, talk.items.size)
                    talk.late = null
                    talk.draft = "$unsent\n${talk.draft}".trim()
                    if (talk.attachment == null) talk.attachment = attachment
                    fail(it, provider, talk)
                    talk.hasNoQuota = it is NoQuotaException
                    if (it is RefusedException) refresh() // The model may be gone.
                }
                Working.end(this) // After sending a late message, so that it does not stop between both.
            }
        }
    }

    private fun sendMore(talk: Talk, text: String, attachment: Attachment?) {
        val item = mine(text, attachment)
        talk.items += item
        val turn = talk.turn
        messages.execute {
            val isTaken = runCatching { gateway.more(turn, text, attachment) { talk.isThinking && talk.turn == turn } }
            runOnUiThread {
                isTaken.onSuccess {
                    if (!it) talk.late = Triple(item, text, attachment)
                    if (!talk.isThinking) sendLate(talk)
                }
                isTaken.onFailure {
                    // Not there if the whole message failed too: then it is already back in the draft.
                    if (talk.items.remove(item)) {
                        talk.draft = "$text\n${talk.draft}".trim()
                        if (talk.attachment == null) talk.attachment = attachment
                    }
                    fail(it, talk = talk)
                }
            }
        }
    }

    /** After `rejoin`, which does not know the photos nor the order of what was sent. */
    private fun reload(talk: Talk) {
        val chat = talk.chat ?: return
        val size = talk.items.size
        load({ items(gateway.messages(chat.id)) }) { items ->
            if (talk.isThinking || talk.items.size != size) return@load
            talk.items.clear()
            talk.items += items
        }
    }

    private fun sendLate(talk: Talk) {
        val (item, text, attachment) = talk.late ?: return
        talk.late = null
        talk.items.remove(item)
        send(talk, text, attachment, spoken = false)
    }

    fun stop() {
        val talk = ui.talk
        talk.isStopping = true
        conversations.execute {
            val result = runCatching { gateway.stop(talk.turn) }
            runOnUiThread {
                result.onFailure {
                    talk.isStopping = false
                    fail(it, talk = talk)
                }
            }
        }
    }

    /** Sends what the user wrote in the notification of an answer. `onDone` gets false if it could not. */
    fun reply(chat: Chat, text: String, onDone: (Boolean) -> Unit) {
        val open = (ui.talks + ui.talk).find { it.chat?.id == chat.id }
        if (!gateway.isPaired || !Tailscale.isOn() || ui.isConnecting || open?.isStopping == true) return onDone(false)
        if (open != null) {
            if (open.isThinking) sendMore(open, text, null) else send(open, text, null, spoken = false)
            return onDone(true)
        }
        background.execute {
            val items = runCatching { items(gateway.messages(chat.id)) }.getOrNull()
            runOnUiThread {
                // The user may have opened it meanwhile.
                val isFree = (ui.talks + ui.talk).none { it.chat?.id == chat.id }
                if (items != null && isFree) send(Talk(chat).also { it.items += items }, text, null, spoken = false)
                onDone(items != null && isFree)
            }
        }
    }

    private fun shown(attachment: Attachment, caption: String): Item.Shown {
        val isPage = attachment.type == "text/html"
        val picture = if (isPage) null else runCatching { decode(ImageDecoder.createSource(ByteBuffer.wrap(attachment.data)), MAX_SHOWN_SIDE) }
        return Item.Shown(caption, picture?.getOrNull(), if (isPage) attachment.data.decodeToString() else null)
    }

    private fun mine(text: String, attachment: Attachment?): Item.Mine {
        val picture = attachment?.takeIf { it.type.startsWith("image/") }
            ?.let { BitmapFactory.decodeByteArray(it.data, 0, it.data.size) }
        return Item.Mine(text, picture, attachment?.name.takeIf { picture == null })
    }

    private fun fail(error: Throwable, provider: Provider? = null, talk: Talk = ui.talk) {
        if (error is NotPairedException) ui.isPairing = true
        if (error is SignedOutException) signIn.showEnded() // It stays on the screen, so the status does not repeat it.
        talk.status = if (error is SignedOutException) null else message(error, provider)
    }

    private fun message(error: Throwable, provider: Provider? = null) = when (error) {
        is NotPairedException -> getString(R.string.not_linked)
        is SignedOutException -> getString(R.string.sign_in_ended)
        is BusyException -> getString(R.string.busy)
        is NoAnswerException -> getString(R.string.no_answer, provider?.name ?: getString(R.string.server))
        is NoQuotaException ->
            if (error.seconds > 0) getString(R.string.no_quota_until, duration(error.seconds / 60 + 1)) else getString(R.string.no_quota)
        else -> getString(R.string.unreachable)
    }

    private fun duration(minutes: Long) = if (minutes < 60) "$minutes min" else "${minutes / 60} h ${minutes % 60} min"

    fun newChat() {
        if (!ui.isConnecting) ui.talk = Talk()
    }

    fun openTalk(talk: Talk) {
        if (ui.isConnecting) return
        ui.talk = talk
        if (!talk.isThinking) ui.talks -= talk
    }

    /** `isNew` if a task may have written in it since it was opened. */
    fun openChat(chat: Chat, isNew: Boolean = chat.id in ui.unread) {
        val shown = ui.talk.takeIf { it.chat?.id == chat.id }
        if (ui.isConnecting || shown != null && (!isNew || shown.isThinking)) return
        load({ items(gateway.messages(chat.id)) }) { items ->
            if (ui.isConnecting) return@load
            ui.talks.find { it.chat?.id == chat.id && it.isThinking }?.let { return@load openTalk(it) }
            val talk = Talk(chat)
            if (shown != null) {
                talk.draft = shown.draft
                talk.attachment = shown.attachment
            }
            ui.talk = talk
            ui.unread -= chat.id
            readChats.edit().putLong("${chat.id}", System.currentTimeMillis()).apply()
            Notices.clear(this, chat.id)
            talk.items += items
        }
    }

    private fun items(messages: List<Message>): List<Item> = messages.flatMap { message ->
        val choice = message.attachment?.takeIf { it.type == Choice.TYPE }?.let(Choice::from)
        val senses = Senses.all.filter { it.name in message.senses }.map { getString(it.title) }
        val item = when {
            message.role == "task" -> Item.Ran(message.text)
            message.isMine -> mine(message.text, message.attachment)
            choice != null -> Item.Reply(message.text).takeIf { it.text.isNotEmpty() }
            message.attachment != null -> shown(message.attachment, message.text)
            message.text.isEmpty() -> Item.Used(getString(R.string.stopped))
            else -> Item.Reply(message.text)
        }
        listOfNotNull(Item.Used(senses.joinToString()).takeIf { senses.isNotEmpty() }, item, choice?.let(Item::Asked))
    }

    fun deleteChat(chat: Chat) = load({ gateway.delete(chat.id) }) {
        if (ui.talk.chat?.id == chat.id) newChat()
        refresh()
    }

    /** After a failure the list shows those that are left. */
    fun deleteChats(chats: List<Chat>) = load({ runCatching { chats.forEach { gateway.delete(it.id) } } }) {
        it.onFailure(::fail)
        refresh()
    }

    // Tasks

    fun openTasks() {
        ui.isInSettings = false
        ui.task = null
        ui.isInTasks = true
        loadTasks()
    }

    private fun closeTasks() {
        ui.isInTasks = false
        ui.task = null
    }

    fun editTask(task: Task) {
        ui.taskStatus = null
        ui.task = task
    }

    fun loadTasks() = withTasks({}) {}

    fun saveTask(task: Task, tryNow: Boolean = false) {
        val what = task.what.trim()
        val missing = when {
            what.isEmpty() -> R.string.task_needs_what
            task.repeat == Repeat.DAYS && task.days.isEmpty() -> R.string.task_needs_day
            else -> null
        }
        if (missing != null) {
            ui.taskStatus = getString(missing)
            return
        }
        val complete = task.copy(what = what, name = task.name.trim().ifEmpty { short(what, 40) })
        withTasks({
            val saved = gateway.save(complete)
            if (tryNow) gateway.tryNow(saved.id!!)
        }) {
            ui.task = null
            if (tryNow) ui.taskStatus = getString(R.string.task_trying)
        }
    }

    fun deleteTask(task: Task) = withTasks({ gateway.deleteTask(task.id!!) }) {
        task.chat?.let { Notices.clear(this, it) }
        ui.task = null
    }

    fun openResults(task: Task) {
        val chat = task.chat ?: return
        closeTasks()
        openChat(Chat(chat, task.name, 0), isNew = true)
    }

    /** Does the work and loads the tasks again, also if it fails. */
    private fun withTasks(work: () -> Unit, onDone: () -> Unit) {
        if (!gateway.isPaired) {
            ui.isPairing = true
            return
        }
        if (!Tailscale.isOn()) {
            ui.afterTailscale = { withTasks(work, onDone) }
            return
        }
        ui.taskStatus = null
        background.execute {
            val result = runCatching(work)
            val tasks = runCatching { TaskAlarm.sync(this, gateway) }
            runOnUiThread {
                show(tasks.getOrNull())
                val error = result.exceptionOrNull() ?: tasks.exceptionOrNull()
                if (error is NotPairedException) ui.isPairing = true
                if (result.isSuccess) onDone()
                if (error != null) ui.taskStatus = message(error)
            }
        }
    }

    private fun show(tasks: List<Task>?) {
        ui.tasks = tasks
        for (task in tasks.orEmpty()) {
            if (task.chat == null || task.notice.isNullOrEmpty()) continue
            if (task.told > readChats.getLong("${task.chat}", 0) && ui.talks.none { it.chat?.id == task.chat }) ui.unread[task.chat] = null
        }
    }

    private fun <T> load(work: () -> T, show: (T) -> Unit) {
        background.execute {
            val result = runCatching(work)
            runOnUiThread { result.onSuccess(show).onFailure(::fail) }
        }
    }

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
            val lost = state?.working.orEmpty().filter { followers[it.turn] != screen }.mapNotNull { work ->
                runCatching { work to work.chat?.let { items(gateway.messages(it)) }.orEmpty() }.getOrNull()
            }
            val tasks = if (state != null) runCatching { TaskAlarm.sync(this, gateway) }.getOrNull() else null
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                ui.chats = state?.chats
                for ((work, items) in lost) rejoin(work, state?.chats?.find { it.id == work.chat }, items)
                show(tasks)
                if (state == null) {
                    main.removeCallbacks(refreshAgain)
                    main.postDelayed(refreshAgain, REFRESH_MILLIS)
                    return@runOnUiThread
                }
                if (ui.status == getString(R.string.unreachable)) ui.status = null
                ui.providers = state.providers
                signIn.show(state.login)
                ui.update = state.app.takeIf { it > BuildConfig.VERSION_CODE }
                refreshWeather()
                val chosen = state.providers.find { it.id == preferences.getString("provider", null) }
                val freeModel = preferences.getString("free_model", null)
                val main = state.providers.firstOrNull()
                if (freeModel != null && main != null && chosen?.models.orEmpty().none { it.id == preferences.getString("model_${chosen?.id}", null) }) {
                    choose(main)
                    ui.status = getString(R.string.model_gone, freeModel, main.name)
                } else {
                    show(chosen ?: main)
                }
            }
        }
    }

    fun choose(provider: Provider) {
        show(provider)
        preferences.edit().putString("provider", provider.id).remove("free_model").apply()
    }

    /** Keeps the name too, to tell the user if the model goes away. */
    fun chooseFree(provider: Provider, model: Model) {
        choose(provider)
        setModel(model)
        preferences.edit().putString("free_model", model.name).apply()
    }

    /** Sends again, to the main provider, what the free models refused. */
    fun continueWith(provider: Provider) {
        choose(provider)
        submit()
    }

    fun <T> inBackground(work: () -> T, onDone: (Result<T>) -> Unit) = background.execute {
        val result = runCatching(work)
        runOnUiThread { onDone(result) }
    }

    fun addProvider(name: String, url: String, key: String, model: String) {
        if (ui.isSavingProvider) return
        ui.isSavingProvider = true
        ui.providerStatus = null
        background.execute {
            val result = runCatching { gateway.addProvider(name, url, key, model) }
            runOnUiThread {
                ui.isSavingProvider = false
                result.onSuccess {
                    ui.isAddingProvider = false
                    ui.providers += it
                    choose(it)
                }.onFailure {
                    if (it is NotPairedException) ui.isPairing = true
                    ui.providerStatus = if (it is RefusedException) getString(R.string.provider_refused) else message(it)
                }
            }
        }
    }

    fun deleteProvider(provider: Provider) = load({ gateway.deleteProvider(provider.id) }) { refresh() }

    /** Each provider keeps its own model and effort. */
    private fun show(provider: Provider?) {
        ui.provider = provider
        val model = preferences.getString("model_${provider?.id}", null)
        val effort = preferences.getString("effort_${provider?.id}", null)
        ui.model = provider?.models?.find { it.id == model }
        ui.effort = provider?.efforts?.find { it == effort }
    }

    fun setModel(model: Model?) {
        ui.model = model
        preferences.edit().putString("model_${ui.provider?.id}", model?.id).apply()
    }

    fun setEffort(effort: String?) {
        ui.effort = effort
        preferences.edit().putString("effort_${ui.provider?.id}", effort).apply()
    }

    fun pair(code: String) {
        if (!Tailscale.isOn()) {
            ui.afterTailscale = { pair(code) }
            return
        }
        ui.status = getString(R.string.pairing)
        load({ gateway.pair(code) }) { paired ->
            ui.status = getString(if (paired) R.string.paired else R.string.wrong_code)
            ui.isPairing = !paired
            refresh()
        }
    }

    fun turnOnTailscale(next: () -> Unit) {
        Tailscale.turnOn(this)
        ui.isConnecting = true
        ui.status = getString(R.string.connecting)
        whenConnected(CONNECT_SECONDS, next)
    }

    /** Asks first if it would cut an answer in progress. */
    fun setTailscale(on: Boolean) {
        if (on) turnOnTailscale {}
        else if (ui.talks.any { it.isThinking }) ui.isTurningTailscaleOff = true
        else Tailscale.turnOff(this)
    }

    private fun whenConnected(secondsLeft: Int, next: () -> Unit) {
        if (isDestroyed) return
        if (Tailscale.isOn()) {
            ui.isConnecting = false
            ui.status = null
            refresh()
            next()
        } else if (secondsLeft > 0) {
            main.postDelayed({ whenConnected(secondsLeft - 1, next) }, 1000)
        } else {
            ui.isConnecting = false
            ui.status = getString(if (Tailscale.open(this)) R.string.tailscale_failed else R.string.tailscale_missing)
        }
    }

    // Senses. The model's calls run on the thread of their chat.

    fun requestAccess(sense: Sense) {
        if (sense.settings != null && !sense.isServiceOn()) return startActivity(sense.settings)
        if (sense.permissions.isNotEmpty()) permissions.launch(sense.permissions.toTypedArray())
    }

    private fun useSense(talk: Talk, name: String, arguments: JSONObject): JSONObject {
        if (!senses.tryLock(TURN_SECONDS, TimeUnit.SECONDS)) {
            return JSONObject().put("content", text("Another chat is using the phone. Try again later")).put("isError", true)
        }
        return try { useSenseNow(talk, name, arguments) } finally { senses.unlock() }
    }

    private fun useSenseNow(talk: Talk, name: String, arguments: JSONObject): JSONObject = try {
        val sense = Senses.available(this).find { it.name == name } ?: error("This sense is off")
        if (!sense.isReady(this)) {
            runOnUiThread { if (sense.isServiceOn()) requestAccess(sense) else ui.setup = listOf(sense) }
            error("Android does not allow this yet. The app is now asking the user for \"${getString(sense.title)}\": they can ask again after that")
        }
        val request = sense.request(this, arguments)
        if (request != null && request !in talk.approved) {
            if (access.level(sense) == Level.ASK && !approve(talk, request)) error("The user said no")
            // The screen may have changed while the user was reading.
            if (sense.request(this, arguments) != request) error("The screen changed. Read it again")
            if (sense.oncePerChat) talk.approved += request
            runOnUiThread { talk.items += Item.Used(request) }
        }
        val behind = talk.behind.takeIf { name == Senses.SEE_SCREEN && isInFront }
        JSONObject().put("content", behind?.let(Senses::image) ?: sense.use(this, arguments))
    } catch (e: Exception) {
        JSONObject().put("content", text(e.message ?: e.toString())).put("isError", true)
    }

    /** Asks in the app, or over whatever app is in front. Silence means no. */
    private fun approve(talk: Talk, what: String): Boolean {
        var dialog: AlertDialog? = null
        val answer = await<Boolean>(APPROVAL_SECONDS) { done ->
            val request = if (talk === ui.talk) what else getString(R.string.ask_from, talk.title.take(60), what)
            val service = ScreenService.instance
            if (isInFront || service == null || getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
                val approval = Approval(request) {
                    ui.approval = null
                    Notices.endAsking(this, talk)
                    done(it)
                }
                ui.approval = approval
                if (!isInFront) Notices.ask(this, talk, approval)
                return@await
            }
            dialog = AlertDialog.Builder(service, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(R.string.approval_title)
                .setMessage(request)
                .setNegativeButton(R.string.deny) { _, _ -> done(false) }
                .setPositiveButton(R.string.allow) { _, _ -> done(true) }
                .setOnDismissListener { done(false) }
                .create()
                .apply {
                    window?.setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
                    show()
                }
        }
        if (answer == null) runOnUiThread {
            dialog?.dismiss()
            ui.approval = null
            Notices.endAsking(this, talk)
        }
        return answer == true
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

    fun photoForModel(): JSONArray {
        requireFront()
        val photo = await<ByteArray?>(PHOTO_SECONDS) { done ->
            onPhoto = done
            takePhoto()
        }
        runOnUiThread { onPhoto = null }
        return Senses.image(photo ?: error("The user took no photo"))
    }

    /** What was said, or null. */
    fun listen(): String? {
        requireFront()
        return await(LISTEN_SECONDS, ::startListening)
    }

    private fun <T> await(seconds: Long, start: ((T) -> Unit) -> Unit): T? {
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

    // Attachments

    fun takePhoto() {
        photoFile.parentFile?.mkdirs()
        photoFile.delete()
        val uri = FileProvider.getUriForFile(this, "$packageName.photos", photoFile)
        val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, uri)
            .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        intent.clipData = ClipData.newRawUri(null, uri)
        try {
            camera.launch(intent)
        } catch (_: ActivityNotFoundException) {
            ui.status = getString(R.string.no_camera)
            onPhoto?.invoke(null)
        }
    }

    fun pickPhoto() = gallery.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))

    fun pickFile() = documents.launch(arrayOf("application/pdf", "text/*", "application/json", "image/*"))

    /** Out of the main thread, because the file may still have to come from the internet. */
    private fun attach(uri: Uri, knownType: String? = null) {
        val talk = ui.talk
        talk.status = getString(R.string.opening_file)
        conversations.execute {
            val file = runCatching { read(uri, knownType) }
            runOnUiThread {
                file.onSuccess { talk.attachment = it }
                talk.status = if (file.isSuccess) null else getString(R.string.bad_file)
            }
        }
    }

    private fun read(uri: Uri, knownType: String?): Attachment {
        val type = (contentResolver.getType(uri) ?: knownType).orEmpty()
        if (type.startsWith("image/")) return photoAttachment(jpeg(uri))
        val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: getString(R.string.files)
        val data = contentResolver.openInputStream(uri)?.use { it.readNBytes(MAX_FILE + 1) }
        if (data == null || data.size > MAX_FILE) throw IOException("Too large")
        return Attachment(name, if (type == "application/pdf") type else "text/plain", data)
    }

    private fun photoAttachment(jpeg: ByteArray) = Attachment(getString(R.string.photo), "image/jpeg", jpeg)

    private fun <T> attempt(read: () -> T): T? = try {
        read()
    } catch (_: IOException) {
        ui.status = getString(R.string.bad_file)
        null
    } catch (_: SecurityException) {
        ui.status = getString(R.string.bad_file)
        null
    }

    fun jpeg(uri: Uri): ByteArray {
        val source = if (uri.scheme == "file") ImageDecoder.createSource(photoFile)
        else ImageDecoder.createSource(contentResolver, uri)
        return ByteArrayOutputStream().also { decode(source, MAX_SIDE).compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
    }

    private fun decode(source: ImageDecoder.Source, maxSide: Int): Bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        val scale = maxSide.toFloat() / maxOf(info.size.width, info.size.height)
        if (scale < 1) {
            decoder.setTargetSize(
                (info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1)
            )
        }
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }

    // Voice

    fun talk() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            afterPermission = ::talk
            return permissions.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
        }
        voice?.stop()
        startListening { heard ->
            if (heard == null) return@startListening
            ui.draft = "${ui.draft} $heard".trim()
            submit(spoken = true)
        }
    }

    private fun startListening(done: (String?) -> Unit) {
        recognizer?.destroy()
        ui.status = null
        if (!SpeechRecognizer.isRecognitionAvailable(this)) return done(null)
        ui.isListening = true
        onHeard = done
        recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onResults(results: Bundle) {
                    val heard = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    stopListening(heard?.firstOrNull()?.ifBlank { null })
                }

                override fun onError(error: Int) {
                    stopListening(null)
                    ui.status = getString(R.string.not_understood)
                }

                override fun onRmsChanged(rmsdB: Float) {
                    ui.voiceLevel = (rmsdB / 10).coerceIn(0f, 1f)
                }

                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onPartialResults(partialResults: Bundle?) = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            startListening(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )
            )
        }
    }

    private fun stopListening(heard: String?) {
        ui.isListening = false
        ui.voiceLevel = 0f
        val done = onHeard
        onHeard = null
        done?.invoke(heard)
    }

    fun cancelListening() {
        recognizer?.cancel()
        stopListening(null)
    }

    fun finishListening() {
        recognizer?.stopListening()
    }

    private fun say(text: String) {
        voice?.let {
            it.speak(text, TextToSpeech.QUEUE_FLUSH, null, null)
            return
        }
        voice = TextToSpeech(this) { if (it == TextToSpeech.SUCCESS) say(text) }
    }

    companion object {
        /** For what the user does in a notification. Only the main thread changes it. */
        @SuppressLint("StaticFieldLeak") // Cleared when it closes.
        var current: MainActivity? = null
            private set
        /** Which screen of the app follows each answer, by its turn. */
        private val followers = ConcurrentHashMap<String, String>()
        private const val MAX_SHOWN_SIDE = 3000
        private const val SET_UP = "areSensesChosen"
        private const val REFRESH_MILLIS = 3000L
        private const val ASKED = "askedSenses"
        private const val MAX_SIDE = 1568
        private const val MAX_FILE = 15 * 1024 * 1024
        private const val CONNECT_SECONDS = 15
        private const val APPROVAL_SECONDS = 60L
        private const val WEATHER_MILLIS = 15 * 60_000L
        private const val LISTEN_SECONDS = 60L
        private const val PHOTO_SECONDS = 85L
        private const val TURN_SECONDS = 145L // With the approval and the photo, less than the gateway waits for a call.
    }
}

/** Whether a shared file belongs to another app, so that none can make this one read its own private files. */
fun isFromOutside(scheme: String?, authority: String?, app: String) =
    scheme == "content" && authority != null && !authority.substringAfterLast('@').startsWith(app)
