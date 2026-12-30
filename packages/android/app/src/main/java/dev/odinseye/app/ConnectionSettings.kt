@file:SuppressLint("MissingPermission") // A sense only runs when its permissions are granted.
@file:Suppress("DEPRECATION") // The only way to ask for the current network without a registered callback.

package dev.odinseye.app

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WifiManager
import android.provider.Settings
import android.view.accessibility.AccessibilityNodeInfo
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Android does not let apps list the saved networks, join them or connect Bluetooth devices, so this uses its settings
 * on screen.
 * The model only gives a name: it cannot touch the settings, where it could change its own permissions.
 */
class ConnectionSettings(private val screen: ScreenService) {
    private val wifi = screen.getSystemService(WifiManager::class.java)

    fun savedNetworks(): String = inSettings("android.settings.WIFI_SAVED_NETWORK_SETTINGS") {
        val seen = linkedSetOf<String>()
        everyPage { page ->
            seen += page.mapNotNull { it.text?.toString()?.trim()?.ifEmpty { null } }
            false
        }
        "Texts of the saved networks screen, headings included:\n" + seen.joinToString("\n")
    }

    fun joinNetwork(name: String): String {
        if (!wifi.isWifiEnabled) error("Wi-Fi is off")
        if (current() == name) return "Already connected to it"
        if (wifi.scanResults.none { it.SSID == name }) error("That network is not in range")
        return inSettings(Settings.ACTION_WIFI_SETTINGS) {
            tap(name)
            repeat(20) {
                Thread.sleep(1000)
                if (current() == name) return@inSettings "Connected"
                if (nodes().any { it.isEditable }) error("It is not saved: Android asks for its password. The user must type it")
            }
            error("It did not connect")
        }
    }

    fun connectBluetooth(name: String): String {
        val adapter = screen.getSystemService(BluetoothManager::class.java).adapter
        if (adapter?.isEnabled != true) error("Bluetooth is off")
        if (name in connectedAudio(adapter)) return "Already connected to it"
        if (adapter.bondedDevices.none { it.name == name || it.alias == name }) return pair(adapter, name)
        return inSettings(Settings.ACTION_BLUETOOTH_SETTINGS) {
            tap(name)
            repeat(12) {
                Thread.sleep(1000)
                if (name in connectedAudio(adapter)) return@inSettings "Connected"
            }
            "Tapped it, but it is not connected as an audio device. Other kinds cannot be checked"
        }
    }

    /** Android shows its own dialog, and the user confirms there. */
    private fun pair(adapter: BluetoothAdapter, name: String): String {
        val found = CompletableFuture<BluetoothDevice>()
        val paired = CompletableFuture<Boolean>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
                if (intent.action == BluetoothDevice.ACTION_FOUND) {
                    if (device.name == name) found.complete(device)
                } else if (device == found.getNow(null)) {
                    when (intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, 0)) {
                        BluetoothDevice.BOND_BONDED -> paired.complete(true)
                        BluetoothDevice.BOND_NONE -> paired.complete(false)
                    }
                }
            }
        }
        val filter = IntentFilter(BluetoothDevice.ACTION_FOUND)
        filter.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        screen.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        try {
            if (!adapter.startDiscovery()) error("Android did not start the search")
            val device = try { found.get(15, TimeUnit.SECONDS) } catch (_: TimeoutException) {
                error("It is not paired and was not found. Put it in pairing mode")
            }
            adapter.cancelDiscovery()
            if (!device.createBond()) error("Android did not start the pairing")
            val isPaired = try { paired.get(45, TimeUnit.SECONDS) } catch (_: TimeoutException) { false }
            return if (isPaired) "Paired. Audio devices connect by themselves" else error("It was not paired")
        } finally {
            adapter.cancelDiscovery()
            screen.unregisterReceiver(receiver)
        }
    }

    private fun connectedAudio(adapter: BluetoothAdapter): Set<String> =
        listOf(BluetoothProfile.A2DP, BluetoothProfile.HEADSET).flatMap { profile ->
            val ready = CompletableFuture<BluetoothProfile>()
            val isAsked = adapter.getProfileProxy(screen, object : BluetoothProfile.ServiceListener {
                override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                    ready.complete(proxy)
                }

                override fun onServiceDisconnected(profile: Int) = Unit
            }, profile)
            val proxy = try { if (isAsked) ready.get(3, TimeUnit.SECONDS) else null } catch (_: TimeoutException) { null }
            val names = proxy?.connectedDevices.orEmpty().flatMap { listOfNotNull(it.name, it.alias) }
            proxy?.let { adapter.closeProfileProxy(profile, it) }
            names
        }.toSet()

    private fun tap(name: String) {
        val isTapped = everyPage { page ->
            page.firstOrNull { it.isNamed(name) }?.let { found ->
                generateSequence(found) { it.parent }.firstOrNull { it.isClickable }
                    ?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            } == true
        }
        if (!isTapped) error("The settings do not show it")
    }

    private fun current() = wifi.connectionInfo.ssid?.removeSurrounding("\"")

    private fun AccessibilityNodeInfo.isNamed(name: String) =
        text?.toString() == name || contentDescription?.toString()?.let { it == name || it.startsWith("$name,") } == true

    /** Always comes back to the app. */
    private fun <T> inSettings(action: String, work: () -> T): T {
        val clear = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        screen.startActivity(Intent(action).addFlags(clear))
        try {
            repeat(10) {
                Thread.sleep(500)
                if (nodes().any { it.isScrollable }) {
                    Thread.sleep(1500) // The list fills after the screen opens.
                    return work()
                }
            }
            error("The settings did not open. Is the phone locked?")
        } finally {
            screen.startActivity(screen.packageManager.getLaunchIntentForPackage(screen.packageName))
        }
    }

    /** Scrolls down until `work` is true or the list ends. */
    private fun everyPage(work: (List<AccessibilityNodeInfo>) -> Boolean): Boolean {
        repeat(MAX_PAGES) {
            val page = nodes()
            if (work(page)) return true
            val list = page.lastOrNull { it.isScrollable } ?: return false
            if (!list.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) return false
            Thread.sleep(400)
        }
        return false
    }

    private fun nodes(): List<AccessibilityNodeInfo> {
        screen.clearCache()
        val root = screen.windows.firstNotNullOfOrNull { window -> window.root?.takeIf { it.packageName == SETTINGS } }
        fun all(node: AccessibilityNodeInfo): List<AccessibilityNodeInfo> =
            listOf(node) + (0 until node.childCount).mapNotNull(node::getChild).flatMap(::all)
        return root?.let(::all).orEmpty().filter { it.isVisibleToUser }
    }

    private companion object {
        const val SETTINGS = "com.android.settings"
        const val MAX_PAGES = 60
    }
}
