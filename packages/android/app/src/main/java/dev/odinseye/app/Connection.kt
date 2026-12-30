package dev.odinseye.app

import android.os.Handler
import android.os.Looper

private const val CONNECT_SECONDS = 15

/** Links the phone to the server and turns on the network that leads there. */
class Connection(private val screen: MainActivity) {
    private val ui = screen.ui
    private val gateway get() = screen.gateway
    private val main = Handler(Looper.getMainLooper())

    fun pair(code: String) {
        if (!Tailscale.isOn()) {
            ui.afterTailscale = { pair(code) }
            return
        }
        ui.status = screen.getString(R.string.pairing)
        screen.load({ gateway.pair(code) }) { paired ->
            ui.status = screen.getString(if (paired) R.string.paired else R.string.wrong_code)
            ui.isPairing = !paired
            screen.refresh()
        }
    }

    fun turnOn(next: () -> Unit) {
        Tailscale.turnOn(screen)
        ui.isConnecting = true
        ui.status = screen.getString(R.string.connecting)
        whenConnected(CONNECT_SECONDS, next)
    }

    /** Asks first if it would cut an answer in progress. */
    fun set(on: Boolean) {
        if (on) turnOn {}
        else if (ui.talks.any { it.isThinking }) ui.isTurningTailscaleOff = true
        else Tailscale.turnOff(screen)
    }

    private fun whenConnected(secondsLeft: Int, next: () -> Unit) {
        if (screen.isDestroyed) return
        if (Tailscale.isOn()) {
            ui.isConnecting = false
            ui.status = null
            screen.refresh()
            next()
        } else if (secondsLeft > 0) {
            main.postDelayed({ whenConnected(secondsLeft - 1, next) }, 1000)
        } else {
            ui.isConnecting = false
            ui.status = screen.getString(if (Tailscale.open(screen)) R.string.tailscale_failed else R.string.tailscale_missing)
        }
    }
}
