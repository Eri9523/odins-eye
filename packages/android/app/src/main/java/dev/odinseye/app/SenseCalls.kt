package dev.odinseye.app

import android.app.AlertDialog
import android.app.KeyguardManager
import android.view.WindowManager
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import org.json.JSONObject

private const val APPROVAL_SECONDS = 60L
private const val TURN_SECONDS = 145L // With the approval and the photo, less than the gateway waits for a call.

/** Runs the senses that the model calls, after asking the user if they have to approve it. Each call comes on the thread of its chat. */
class SenseCalls(private val screen: MainActivity) {
    private val ui = screen.ui
    /** Chats share one camera, microphone, screen and user, so their calls take turns. */
    private val senses = ReentrantLock(true)

    fun use(talk: Talk, name: String, arguments: JSONObject): JSONObject {
        if (!senses.tryLock(TURN_SECONDS, TimeUnit.SECONDS)) {
            return JSONObject().put("content", text("Another chat is using the phone. Try again later")).put("isError", true)
        }
        return try { useNow(talk, name, arguments) } finally { senses.unlock() }
    }

    private fun useNow(talk: Talk, name: String, arguments: JSONObject): JSONObject = try {
        val sense = Senses.available(screen).find { it.name == name } ?: error("This sense is off")
        if (!sense.isReady(screen)) {
            screen.runOnUiThread { if (sense.isServiceOn()) screen.requestAccess(sense) else ui.setup = listOf(sense) }
            error("Android does not allow this yet. The app is now asking the user for \"${screen.getString(sense.title)}\": they can ask again after that")
        }
        val request = sense.request(screen, arguments)
        if (request != null && request !in talk.approved) {
            if (screen.access.level(sense) == Level.ASK && !approve(talk, request)) error("The user said no")
            // The screen may have changed while the user was reading.
            if (sense.request(screen, arguments) != request) error("The screen changed. Read it again")
            if (sense.oncePerChat) talk.approved += request
            screen.runOnUiThread { talk.items += Item.Used(request) }
        }
        val behind = talk.behind.takeIf { name == Senses.SEE_SCREEN && screen.isInFront }
        JSONObject().put("content", behind?.let(Senses::image) ?: sense.use(screen, arguments))
    } catch (e: Exception) {
        JSONObject().put("content", text(e.message ?: e.toString())).put("isError", true)
    }

    /** Asks in the app, or over whatever app is in front. Silence means no. */
    private fun approve(talk: Talk, what: String): Boolean {
        var dialog: AlertDialog? = null
        val answer = screen.await<Boolean>(APPROVAL_SECONDS) { done ->
            val request = if (talk === ui.talk) what else screen.getString(R.string.ask_from, talk.title.take(60), what)
            val service = ScreenService.instance
            if (screen.isInFront || service == null || screen.getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
                val approval = Approval(request) {
                    ui.approval = null
                    Notices.endAsking(screen, talk)
                    done(it)
                }
                ui.approval = approval
                if (!screen.isInFront) Notices.ask(screen, talk, approval)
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
        if (answer == null) screen.runOnUiThread {
            dialog?.dismiss()
            ui.approval = null
            Notices.endAsking(screen, talk)
        }
        return answer == true
    }
}
