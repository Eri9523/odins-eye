package dev.odinseye.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager

/** What Android opens when the user calls the phone's assistant. It is invisible: it keeps what was on the screen and opens the app. */
class AssistActivity : Activity() {
    private var isOpened = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Android does not let accessibility see an app under a window that takes the touches.
        window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        Handler(Looper.getMainLooper()).postDelayed({ open(null) }, MAX_MILLIS)
        val senses = Access(this)
        val isAllowed = Senses.all.first { it.name == Senses.SEE_SCREEN }.let { senses.level(it) != Level.OFF }
        val service = ScreenService.instance.takeIf { isAllowed } ?: return open(null)
        Thread {
            val picture = runCatching { service.see() }.getOrNull() // Fails with a private app.
            runOnUiThread { open(picture) }
        }.start()
    }

    private fun open(picture: ByteArray?) {
        if (isOpened) return
        isOpened = true
        behind = picture
        startActivity(Intent(this, MainActivity::class.java).setAction(Intent.ACTION_ASSIST).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    companion object {
        private const val MAX_MILLIS = 800L

        /** Stays on the phone unless the model asks to see the screen. */
        private var behind: ByteArray? = null

        fun takeBehind() = behind.also { behind = null }
    }
}
