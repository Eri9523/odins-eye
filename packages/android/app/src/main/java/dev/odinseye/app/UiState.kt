package dev.odinseye.app

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

sealed interface Item {
    data class Mine(val text: String, val picture: Bitmap?, val file: String?) : Item
    data class Reply(val text: String) : Item
    /** A page or a picture that the model made. The picture is null if it is a page, or if it cannot be read. */
    class Shown(val caption: String, val picture: Bitmap?, val page: String?) : Item
    class Asked(val choice: Choice) : Item
    data class Used(val text: String) : Item
    /** When a task wrote what follows. */
    data class Ran(val time: String) : Item
}

enum class Sheet { ADD, PROVIDER, FREE_MODELS, LANGUAGE, SEASON, COLOR }

class Approval(val request: String, val answer: (Boolean) -> Unit) {
    val id = UUID.randomUUID().toString()

    companion object {
        /** The one that a notification asks for. Only the main thread changes it. */
        var inNotice: Approval? = null
    }
}

/** An open chat. It goes on in the background while the user is in another one. Only the main thread changes it. */
class Talk(chat: Chat? = null) {
    val id = UUID.randomUUID().toString()
    /** What the gateway calls the answer in progress. */
    @Volatile var turn = ""
    val items = mutableStateListOf<Item>()
    /** Null until the first reply. */
    var chat by mutableStateOf(chat)
    var draft by mutableStateOf("")
    var attachment by mutableStateOf<Attachment?>(null)
    var status by mutableStateOf<String?>(null)
    /** The free models refused the last message, which is in the draft again. */
    var hasNoQuota by mutableStateOf(false)
    var isThinking by mutableStateOf(false)
    /** When the answer started, in `SystemClock.elapsedRealtime`. */
    var startedAt = 0L
    /** The reply while it is being written. */
    var unfinished by mutableStateOf("")
    var isStopping by mutableStateOf(false)
    var steps by mutableStateOf<Steps?>(null)
    /** What the server calls what it is doing. */
    var doing by mutableStateOf<String?>(null)
    /** The app that the user was in when they called the assistant, as JPEG. */
    @Volatile var behind: ByteArray? = null
    /** Requests of senses that ask once per chat. */
    val approved: MutableSet<String> = ConcurrentHashMap.newKeySet()
    /** Sent while the answer was already on its way, so it goes as the next message. */
    var late: Triple<Item, String, Attachment?>? = null
    val title get() = chat?.title ?: items.firstNotNullOfOrNull { (it as? Item.Mine)?.text } ?: draft
    val isUnused get() = chat == null && items.isEmpty() && draft.isEmpty() && attachment == null && behind == null
    /** The last thing that the user asked, to tell in a notification what it is about. */
    val question get() = short(items.filterIsInstance<Item.Mine>().lastOrNull()?.text ?: title)
}

/** One line of at most `max` characters, cut between words if it can. */
fun short(text: String, max: Int = 50): String {
    val line = text.trim().replace(Regex("\\s+"), " ")
    if (line.length <= max) return line
    val cut = line.take(max - 1)
    return cut.substringBeforeLast(' ', cut).trimEnd(' ', ',', '.', ';', ':') + "…"
}

/** What the screen shows. Only the main thread changes it. */
class UiState {
    /** The chat on the screen. */
    var talk by mutableStateOf(Talk())
    /** The chats that are being answered, and those that failed out of sight. */
    val talks = mutableStateListOf<Talk>()
    /** Chats with a reply that arrived out of sight, and the seconds that it took. Null if a task wrote it. */
    val unread = mutableStateMapOf<Long, Long?>()
    var isConnecting by mutableStateOf(false)
    val isBusy get() = isConnecting || talk.isThinking
    var draft
        get() = talk.draft
        set(value) { talk.draft = value }
    var attachment
        get() = talk.attachment
        set(value) { talk.attachment = value }
    var status
        get() = talk.status
        set(value) { talk.status = value }
    var isListening by mutableStateOf(false)
    var voiceLevel by mutableFloatStateOf(0f)

    var providers by mutableStateOf(emptyList<Provider>())
    var provider by mutableStateOf<Provider?>(null)
    var isAddingProvider by mutableStateOf(false)
    var isSavingProvider by mutableStateOf(false)
    var providerStatus by mutableStateOf<String?>(null)
    var providerToDelete by mutableStateOf<Provider?>(null)
    /** Null for what the server uses by default. */
    var model by mutableStateOf<Model?>(null)
    var effort by mutableStateOf<String?>(null)
    /** Null when the server cannot be reached. */
    var chats by mutableStateOf<List<Chat>?>(null)

    /** A newer version of this app, or null. */
    var update by mutableStateOf<Int?>(null)
    var isUpdating by mutableStateOf(false)
    var updateStatus by mutableStateOf<String?>(null)

    /** Null if unknown. */
    var login by mutableStateOf<Login?>(null)
    var signIn by mutableStateOf<SignInStep?>(null)
    var isSigningIn by mutableStateOf(false)
    var signInStatus by mutableStateOf<String?>(null)

    /** The page or picture that fills the screen. */
    var shown by mutableStateOf<Item.Shown?>(null)
    var isInSettings by mutableStateOf(false)
    var isInTasks by mutableStateOf(false)
    var isLocked by mutableStateOf(false)
    /** Null when the server cannot be reached. */
    var tasks by mutableStateOf<List<Task>?>(null)
    /** The one in the form, with changes that the server does not have yet. */
    var task by mutableStateOf<Task?>(null)
    var taskStatus by mutableStateOf<String?>(null)
    var sheet by mutableStateOf<Sheet?>(null)
    var sense by mutableStateOf<Sense?>(null)
    var approval by mutableStateOf<Approval?>(null)
    var isPairing by mutableStateOf(false)
    var isAuto by mutableStateOf(false)
    var isTurningAutoOn by mutableStateOf(false)
    var isChoosingSenses by mutableStateOf(false)
    /** Senses that the user has to turn on in Android's settings, asked one by one on the first start. */
    var setup by mutableStateOf(emptyList<Sense>())
    var chatToDelete by mutableStateOf<Chat?>(null)
    var isDeletingChats by mutableStateOf(false)
    /** The chats that are not open. */
    val closedChats get() = chats.orEmpty().filter { chat -> (talks + talk).none { it.chat?.id == chat.id } }
    var isTailscaleOn by mutableStateOf(false)
    var isTurningTailscaleOff by mutableStateOf(false)
    /** What to do once Tailscale is on. */
    var afterTailscale by mutableStateOf<(() -> Unit)?>(null)
    /** Changes when permissions may have changed. */
    var accessVersion by mutableIntStateOf(0)
}
