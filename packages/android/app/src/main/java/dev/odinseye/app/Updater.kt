package dev.odinseye.app

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.content.pm.PackageInstaller.SessionParams
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import kotlin.concurrent.thread

/**
 * Updates this app from the home server. Only the user can start it: it is not a sense, and nothing is downloaded before
 * their face, fingerprint or PIN. Then Android asks too, and refuses another app, another signature or an older version.
 */
class Updater(private val screen: MainActivity) {
    private val ui = screen.ui
    private val installer = screen.packageManager.packageInstaller
    private val action = "${screen.packageName}.UPDATE"

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION ->
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)?.let(screen::startActivity)
                PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> end(null)
                else -> {
                    android.util.Log.w("Updater", "Refused: ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
                    end(R.string.update_refused)
                }
            }
        }
    }

    fun open() {
        screen.registerReceiver(receiver, IntentFilter(action), Context.RECEIVER_NOT_EXPORTED)
    }

    fun close() = screen.unregisterReceiver(receiver)

    fun ask(version: Int) {
        if (ui.isUpdating) return
        if (screen.getSystemService(BiometricManager::class.java).canAuthenticate(PROOF) != BiometricManager.BIOMETRIC_SUCCESS) {
            return end(R.string.update_needs_lock)
        }
        ui.updateStatus = null
        BiometricPrompt.Builder(screen).setTitle(screen.getString(R.string.update_title))
            .setSubtitle(screen.getString(R.string.update_versions, BuildConfig.VERSION_CODE, version))
            .setAllowedAuthenticators(PROOF).build()
            .authenticate(CancellationSignal(), screen.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = install(version)
            })
    }

    private fun install(version: Int) {
        ui.isUpdating = true
        ui.updateStatus = screen.getString(R.string.update_downloading)
        thread {
            val result = runCatching {
                installer.mySessions.forEach { installer.abandonSession(it.sessionId) }
                val params = SessionParams(SessionParams.MODE_FULL_INSTALL)
                params.setAppPackageName(screen.packageName)
                params.setRequireUserAction(SessionParams.USER_ACTION_REQUIRED)
                val id = installer.createSession(params)
                try {
                    installer.openSession(id).use { session ->
                        screen.gateway.download(version) { from, size ->
                            session.openWrite("app", 0, size).use { to ->
                                from.copyTo(to)
                                session.fsync(to)
                            }
                        }
                        // Mutable, because Android adds the result to it.
                        val told = PendingIntent.getBroadcast(
                            screen, 0, Intent(action).setPackage(screen.packageName),
                            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                        )
                        // Before Android answers. Its screen can be left without an answer, so the user can start again from here.
                        screen.runOnUiThread { end(null) }
                        session.commit(told.intentSender)
                    }
                } catch (e: Exception) {
                    installer.abandonSession(id)
                    throw e
                }
            }
            if (result.isFailure) screen.runOnUiThread { end(R.string.update_failed) }
        }
    }

    private fun end(status: Int?) {
        ui.isUpdating = false
        ui.updateStatus = status?.let(screen::getString)
    }

    private companion object {
        const val PROOF = Authenticators.BIOMETRIC_WEAK or Authenticators.DEVICE_CREDENTIAL
    }
}
