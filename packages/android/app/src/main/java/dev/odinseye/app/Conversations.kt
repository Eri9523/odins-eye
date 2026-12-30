package dev.odinseye.app

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.os.SystemClock
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import org.json.JSONArray

private const val MAX_SHOWN_SIDE = 3000

/** Sends what the user writes and shows the answers. Several chats can be answered at once. */
class Conversations(private val screen: MainActivity) {
    private val me = UUID.randomUUID().toString()
    private val ui = screen.ui
    private val gateway get() = screen.gateway
    /** What the user writes while the model works, in order. Never behind a request that waits for the network. */
    private val messages = Executors.newSingleThreadExecutor()
    /** When the user last opened each chat, to know which results of tasks are new. */
    private val readChats by lazy { screen.getSharedPreferences("read_chats", Context.MODE_PRIVATE) }

    fun readAt(chat: Long) = readChats.getLong("$chat", 0)

    /** Whether the server works on an answer that this screen does not follow. */
    fun isLost(work: Work) = followers[work.turn] != me

    fun submit(spoken: Boolean = false) {
        val attachment = ui.attachment
        val text = ui.draft.trim().ifEmpty {
            if (attachment == null) return
            screen.getString(if (attachment.type.startsWith("image/")) R.string.photo_question else R.string.file_question)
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

    private fun send(talk: Talk, text: String, attachment: Attachment?, spoken: Boolean) {
        val before = talk.items.size
        talk.items += mine(text, attachment)
        talk.turn = UUID.randomUUID().toString()
        talk.startedAt = SystemClock.elapsedRealtime()
        follow(talk, before, text, attachment, spoken)
    }

    /** Goes on with an answer that the server is working on, which the app forgot when Android closed it. */
    fun rejoin(work: Work, chat: Chat?, items: List<Item>) {
        if (ui.isConnecting || followers[work.turn] == me) return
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
        followers[turn] = me
        Working.begin(screen)
        talk.isThinking = true
        ui.talks += talk
        screen.showWork()
        screen.inParallel {
            val tools = JSONArray(Senses.available(screen).map(Sense::toTool))
            val result = runCatching {
                gateway.send(turn, chat, provider?.id, model, effort, text, attachment, tools, screen.access.isAuto, isBack, { followers[turn] == me }, { part ->
                    screen.runOnUiThread {
                        talk.items += Item.Reply(part)
                        talk.steps = null
                        screen.showWork()
                    }
                }, { attachment, caption ->
                    val shown = shown(attachment, caption)
                    screen.runOnUiThread { talk.items += shown }
                }, { text, isNew ->
                    screen.runOnUiThread { talk.unfinished = if (isNew) text else talk.unfinished + text }
                }, { steps ->
                    screen.runOnUiThread {
                        talk.steps = steps
                        screen.showWork()
                    }
                }, { doing ->
                    screen.runOnUiThread {
                        talk.doing = doing
                        screen.showWork()
                    }
                }, { name, arguments -> screen.senseCalls.use(talk, name, arguments) })
            }
            screen.runOnUiThread {
                if (result.exceptionOrNull() is AbandonedException) return@runOnUiThread Working.end(screen)
                talk.isThinking = false
                talk.isStopping = false
                talk.unfinished = ""
                talk.steps = null
                talk.doing = null
                screen.showWork()
                result.onSuccess { talk.chat = it.chat }
                if (!screen.isInFront && result.getOrNull()?.isStopped != true) {
                    val title = screen.getString(if (result.isSuccess) R.string.answer_ready else R.string.answer_failed)
                    Notices.tell(screen, title, talk, result.getOrNull())
                }
                if (screen.isDestroyed) return@runOnUiThread Working.end(screen)
                val isShown = talk === ui.talk
                if (isShown || result.isSuccess) ui.talks -= talk
                result.onSuccess {
                    if (it.text.isNotEmpty()) talk.items += Item.Reply(it.text)
                    it.choice?.let { choice -> talk.items += Item.Asked(choice) }
                    if (it.isStopped) talk.items += Item.Used(screen.getString(R.string.stopped))
                    if (!isShown) ui.unread[it.chat.id] = (SystemClock.elapsedRealtime() - talk.startedAt) / 1000
                    if (spoken && !it.isStopped && isShown) screen.voice.say(it.told)
                    screen.refresh()
                    if (isBack && talk.late == null) reload(talk)
                    sendLate(talk)
                }
                result.onFailure {
                    val unsent = talk.items.drop(before).filterIsInstance<Item.Mine>().joinToString("\n") { mine -> mine.text }
                    talk.items.removeRange(before, talk.items.size)
                    talk.late = null
                    talk.draft = "$unsent\n${talk.draft}".trim()
                    if (talk.attachment == null) talk.attachment = attachment
                    screen.fail(it, provider, talk)
                    talk.hasNoQuota = it is NoQuotaException
                    if (it is RefusedException) screen.refresh() // The model may be gone.
                }
                Working.end(screen) // After sending a late message, so that it does not stop between both.
            }
        }
    }

    private fun sendMore(talk: Talk, text: String, attachment: Attachment?) {
        val item = mine(text, attachment)
        talk.items += item
        val turn = talk.turn
        messages.execute {
            val isTaken = runCatching { gateway.more(turn, text, attachment) { talk.isThinking && talk.turn == turn } }
            screen.runOnUiThread {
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
                    screen.fail(it, talk = talk)
                }
            }
        }
    }

    /** After `rejoin`, which does not know the photos nor the order of what was sent. */
    private fun reload(talk: Talk) {
        val chat = talk.chat ?: return
        val size = talk.items.size
        screen.load({ items(gateway.messages(chat.id)) }) { items ->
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
        screen.inParallel {
            val result = runCatching { gateway.stop(talk.turn) }
            screen.runOnUiThread {
                result.onFailure {
                    talk.isStopping = false
                    screen.fail(it, talk = talk)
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
        screen.inBackground({ items(gateway.messages(chat.id)) }) { result ->
            val items = result.getOrNull()
            // The user may have opened it meanwhile.
            val isFree = (ui.talks + ui.talk).none { it.chat?.id == chat.id }
            if (items != null && isFree) send(Talk(chat).also { it.items += items }, text, null, spoken = false)
            onDone(items != null && isFree)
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

    fun startNew() {
        if (!ui.isConnecting) ui.talk = Talk()
    }

    fun open(talk: Talk) {
        if (ui.isConnecting) return
        ui.talk = talk
        if (!talk.isThinking) ui.talks -= talk
    }

    /** `isNew` if a task may have written in it since it was opened. */
    fun open(chat: Chat, isNew: Boolean = chat.id in ui.unread) {
        val shown = ui.talk.takeIf { it.chat?.id == chat.id }
        if (ui.isConnecting || shown != null && (!isNew || shown.isThinking)) return
        screen.load({ items(gateway.messages(chat.id)) }) { items ->
            if (ui.isConnecting) return@load
            ui.talks.find { it.chat?.id == chat.id && it.isThinking }?.let { return@load open(it) }
            val talk = Talk(chat)
            if (shown != null) {
                talk.draft = shown.draft
                talk.attachment = shown.attachment
            }
            ui.talk = talk
            ui.unread -= chat.id
            readChats.edit().putLong("${chat.id}", System.currentTimeMillis()).apply()
            Notices.clear(screen, chat.id)
            talk.items += items
        }
    }

    fun items(messages: List<Message>): List<Item> = messages.flatMap { message ->
        val choice = message.attachment?.takeIf { it.type == Choice.TYPE }?.let(Choice::from)
        val senses = Senses.all.filter { it.name in message.senses }.map { screen.getString(it.title) }
        val item = when {
            message.role == "task" -> Item.Ran(message.text)
            message.isMine -> mine(message.text, message.attachment)
            choice != null -> Item.Reply(message.text).takeIf { it.text.isNotEmpty() }
            message.attachment != null -> shown(message.attachment, message.text)
            message.text.isEmpty() -> Item.Used(screen.getString(R.string.stopped))
            else -> Item.Reply(message.text)
        }
        listOfNotNull(Item.Used(senses.joinToString()).takeIf { senses.isNotEmpty() }, item, choice?.let(Item::Asked))
    }

    fun delete(chat: Chat) = screen.load({ gateway.delete(chat.id) }) {
        if (ui.talk.chat?.id == chat.id) startNew()
        screen.refresh()
    }

    /** After a failure the list shows those that are left. */
    fun delete(chats: List<Chat>) = screen.load({ runCatching { chats.forEach { gateway.delete(it.id) } } }) {
        it.onFailure(screen::fail)
        screen.refresh()
    }

    /** Sends again, to the main provider, what the free models refused. */
    fun continueWith(provider: Provider) {
        screen.providers.choose(provider)
        submit()
    }

    fun close() = messages.shutdown()

    private companion object {
        /** Which screen of the app follows each answer, by its turn. */
        val followers = ConcurrentHashMap<String, String>()
    }
}
