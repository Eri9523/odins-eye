package dev.odinseye.app

import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** What the user does in a notification without opening the app. */
class NoticeAction : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(ID) ?: return
        if (intent.action == STOP) return Working.stop(context, id)
        val isChoice = intent.action.orEmpty().startsWith(CHOOSE)
        if (intent.action != REPLY && !isChoice) {
            Approval.inNotice?.takeIf { it.id == id }?.answer(intent.action == ALLOW)
            return
        }
        val text = (if (isChoice) intent.getStringExtra(TEXT) else RemoteInput.getResultsFromIntent(intent)?.getCharSequence(TEXT)?.toString())
            ?.trim().orEmpty()
        val chat = Chat(intent.getLongExtra(Notices.CHAT, 0), intent.getStringExtra("title").orEmpty(), 0)
        val tell = { isSent: Boolean -> Notices.replied(context, id, chat, text, isSent) }
        // Android may have closed the app, and the senses need it.
        if (text.isNotEmpty()) MainActivity.current?.conversations?.reply(chat, text, tell) ?: tell(false)
    }

    companion object {
        const val ALLOW = "allow"
        const val DENY = "deny"
        const val STOP = "stop"
        const val REPLY = "reply"
        /** Followed by the number of the option, because each action needs another name. */
        const val CHOOSE = "choose"
        const val TEXT = "text"
        private const val ID = "id"

        fun intent(context: Context, action: String, id: String): Intent =
            Intent(context, NoticeAction::class.java).setAction(action).putExtra(ID, id)

        /** Another one for each action and id, because Android does not compare the extras. */
        fun pending(context: Context, intent: Intent, flag: Int): PendingIntent = PendingIntent.getBroadcast(
            context, "${intent.action}${intent.getStringExtra(ID)}".hashCode(), intent, flag or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}

/** A question and its options with numbers, because Android cuts the long names of the buttons. Null if it is too long to be read there. */
fun numbered(choice: Choice): String? =
    (listOf(choice.question) + choice.options.mapIndexed { i, option -> "${i + 1}. ${option.title}" }).joinToString("\n").takeIf { it.length <= MAX_CHOICE }

private const val MAX_CHOICE = 400
private const val MAX_CHARACTERS = 200
private const val MAX_LINES = 5

/** Android cuts long texts, and nobody should allow what they cannot read. */
fun fitsInNotice(request: String) = request.length <= MAX_CHARACTERS && request.lines().size <= MAX_LINES
