package dev.odinseye.app

import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import java.net.URI
import java.net.URISyntaxException

/** Claude's session on the home server. `expires` is in milliseconds, or null if unknown. */
data class Login(val isIn: Boolean, val expires: Long?) {
    fun isOut(now: Long) = !isIn || expires != null && expires <= now

    /** Days until it ends, or null if that is far away or unknown. */
    fun daysLeft(now: Long): Int? {
        if (isOut(now) || expires == null) return null
        return ((expires - now + DAY - 1) / DAY).toInt().takeIf { it <= SOON_DAYS }
    }

    private companion object {
        const val DAY = 24 * 3600 * 1000L
        const val SOON_DAYS = 3
    }
}

/** Only Claude's own pages: the user is going to type their password there. */
fun isClaudePage(url: String): Boolean = try {
    val page = URI(url)
    page.scheme == "https" && page.userInfo == null && page.port == -1 &&
        page.host in listOf("claude.ai", "claude.com", "platform.claude.com", "console.anthropic.com")
} catch (_: URISyntaxException) {
    false
}

enum class SignInStep { ASK, CODE }

/** Signs Claude in on the server. The user does it in their browser and brings back a code, which never goes into a chat. */
class SignIn(private val screen: MainActivity) {
    private val ui = screen.ui
    private var isPutOff = false

    /** Asks by itself when the session has ended, until the user puts it off. */
    fun show(login: Login?) {
        ui.login = login
        if (login == null) return
        val isOut = login.isOut(System.currentTimeMillis())
        if (!isOut) isPutOff = false
        if (isOut && !isPutOff && ui.signIn == null) ask()
        if (!isOut && ui.signIn == SignInStep.ASK && ui.signInStatus == null) ui.signIn = null
    }

    /** A message failed because of it. */
    fun showEnded() {
        ui.login = Login(false, null)
        if (ui.signIn == null) ask()
    }

    private fun ask() {
        ui.signInStatus = null
        ui.signIn = SignInStep.ASK
    }

    fun putOff() {
        isPutOff = true
        ui.signIn = null
    }

    fun openBrowser() = work({ screen.gateway.signIn() }) { page ->
        ui.signIn = if (isClaudePage(page) && open(page)) SignInStep.CODE else SignInStep.ASK
        if (ui.signIn == SignInStep.ASK) ui.signInStatus = screen.getString(R.string.sign_in_no_page)
    }

    private fun open(page: String): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(page))
        // Chooses the browser, because Claude's own app also opens these links.
        intent.selector = Intent(Intent.ACTION_VIEW, Uri.fromParts("https", "", null)).addCategory(Intent.CATEGORY_BROWSABLE)
        return try {
            screen.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }

    /** What the user copied, after they tap "Paste". */
    fun copied(): String =
        screen.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(screen)?.toString().orEmpty().trim()

    fun finish(code: String) = work({ screen.gateway.finishSignIn(code.trim()) }) { isRight ->
        if (isRight) {
            isPutOff = false
            ui.login = null
            ui.signIn = null
            ui.status = screen.getString(R.string.signed_in)
            screen.refresh()
        } else {
            ui.signInStatus = screen.getString(R.string.sign_in_wrong)
        }
    }

    private fun <T> work(ask: () -> T, onDone: (T) -> Unit) {
        if (ui.isSigningIn) return
        ui.isSigningIn = true
        ui.signInStatus = null
        screen.inBackground(ask) { result ->
            ui.isSigningIn = false
            result.onSuccess(onDone).onFailure {
                if (ui.signIn == null) ui.signIn = SignInStep.ASK
                ui.signInStatus = screen.getString(R.string.unreachable)
            }
        }
    }
}
