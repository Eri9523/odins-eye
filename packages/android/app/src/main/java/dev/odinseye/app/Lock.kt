package dev.odinseye.app

import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.os.SystemClock
import kotlin.math.abs

/**
 * The app lock. Face or fingerprint to open, again after a while away; the device PIN at least
 * every so often and after a reboot, because biometrics are weaker than a secret the user knows.
 */
class Lock(private val screen: MainActivity) {
    private val preferences = screen.getSharedPreferences("lock", Context.MODE_PRIVATE)
    private var leftAt = 0L // When the app last went to the background, by elapsedRealtime. 0 means a cold start.
    private var prompting = false // The device PIN screen pauses us; do not treat that as leaving or re-lock behind it.

    var isOn: Boolean
        get() = preferences.getBoolean("on", true)
        set(value) = preferences.edit().putBoolean("on", value).apply()

    private var lastPin: Long
        get() = preferences.getLong("lastPin", 0L)
        set(value) = preferences.edit().putLong("lastPin", value).apply()

    private var bootAt: Long
        get() = preferences.getLong("bootAt", 0L)
        set(value) = preferences.edit().putLong("bootAt", value).apply()

    /** False when the phone has no biometrics and no PIN: then locking would shut the user out for good. */
    private val available
        get() = screen.getSystemService(BiometricManager::class.java).canAuthenticate(PROOF) == BiometricManager.BIOMETRIC_SUCCESS

    fun onLeave() {
        if (!prompting) leftAt = SystemClock.elapsedRealtime()
    }

    /** True if, on coming back to the front, the app must be unlocked again. */
    fun relocks() =
        isOn && !prompting && available && LockPolicy.relocks(leftAt, SystemClock.elapsedRealtime(), TIMEOUT)

    fun prompt(onUnlocked: () -> Unit) {
        if (prompting) return
        val pin = LockPolicy.needsPin(lastPin, System.currentTimeMillis(), PIN_EVERY, bootAt, bootStamp(), SLACK)
        prompting = true
        BiometricPrompt.Builder(screen)
            .setTitle(screen.getString(R.string.lock_title))
            .setAllowedAuthenticators(if (pin) Authenticators.DEVICE_CREDENTIAL else PROOF)
            .build()
            .authenticate(CancellationSignal(), screen.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    prompting = false
                    leftAt = SystemClock.elapsedRealtime()
                    if (pin) {
                        lastPin = System.currentTimeMillis()
                        bootAt = bootStamp()
                    }
                    onUnlocked()
                }

                override fun onAuthenticationError(code: Int, message: CharSequence) {
                    prompting = false // Stays locked; the lock screen offers to try again.
                }
            })
    }

    private fun bootStamp() = System.currentTimeMillis() - SystemClock.elapsedRealtime()

    private companion object {
        const val TIMEOUT = 15 * 60 * 1000L
        const val PIN_EVERY = 7 * 24 * 60 * 60 * 1000L
        const val SLACK = 10_000L // The boot stamp drifts a little with clock changes; this stops a false reboot.
        val PROOF = Authenticators.BIOMETRIC_WEAK or Authenticators.DEVICE_CREDENTIAL
    }
}

/** The decision logic, with no Android, so it is unit-tested. */
object LockPolicy {
    fun relocks(leftAtElapsed: Long, nowElapsed: Long, timeoutMs: Long) =
        leftAtElapsed <= 0L || nowElapsed - leftAtElapsed >= timeoutMs

    fun needsPin(lastPinWall: Long, nowWall: Long, everyMs: Long, storedBoot: Long, nowBoot: Long, slackMs: Long) =
        nowWall - lastPinWall >= everyMs || abs(nowBoot - storedBoot) > slackMs
}
