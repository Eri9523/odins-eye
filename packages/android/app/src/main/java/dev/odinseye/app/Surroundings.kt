@file:SuppressLint("MissingPermission") // A sense only runs when its permissions are granted.

package dev.odinseye.app

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.Ndef
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.math.roundToInt

/** What is around the phone. */
val surroundings = listOf(
    Sense(
        "read_networks", R.string.sense_networks,
        "Wi-Fi networks in range (name, signal, band, security) and the phone's current connections, with their " +
            "addresses, router and DNS.",
        permissions = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
        request = { phone, _ -> phone.getString(R.string.ask_networks) },
        use = { phone, _ -> text(networks(phone)) },
    ),
    Sense(
        "read_saved_networks", R.string.sense_saved_networks,
        "Names of the Wi-Fi networks saved on the phone. Opens Android's settings for some seconds.",
        settings = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
        isServiceOn = { ScreenService.instance != null },
        request = { phone, _ -> phone.getString(R.string.ask_saved_networks) },
        use = { _, _ -> text(connections().savedNetworks()) },
    ),
    Sense(
        "join_network", R.string.sense_join_network,
        "Connects the phone to a saved Wi-Fi network that is in range. 'name' is its exact name in read_networks.",
        """{"name":{"type":"string"}}""",
        permissions = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
        settings = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
        isServiceOn = { ScreenService.instance != null },
        startLevel = Level.ASK,
        request = { phone, arguments -> phone.getString(R.string.ask_join_network, arguments.getString("name")) },
        use = { _, arguments -> text(connections().joinNetwork(arguments.getString("name"))) },
    ),
    Sense(
        "connect_bluetooth", R.string.sense_connect_bluetooth,
        "Connects a Bluetooth device. 'name' is its exact name. If it is not paired, it must be in pairing mode, and the " +
            "user confirms on the phone.",
        """{"name":{"type":"string"}}""",
        permissions = listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT),
        settings = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
        isServiceOn = { ScreenService.instance != null },
        startLevel = Level.ASK,
        request = { phone, arguments -> phone.getString(R.string.ask_connect_bluetooth, arguments.getString("name")) },
        use = { _, arguments -> text(connections().connectBluetooth(arguments.getString("name"))) },
    ),
    Sense(
        "find_local_devices", R.string.sense_devices,
        "Devices that announce themselves on the local network, such as TVs, speakers, printers and servers, with " +
            "their address and port. Takes 6 seconds.",
        request = { phone, _ -> phone.getString(R.string.ask_devices) },
        use = { phone, _ -> text(localDevices(phone)) },
    ),
    Sense(
        "scan_network", R.string.sense_scan,
        "Finds the devices on the phone's Wi-Fi network by trying each address and the usual ports, also those that " +
            "find_local_devices misses. Gives addresses and open ports, not names. Takes about 25 seconds.",
        startLevel = Level.ASK,
        oncePerChat = true,
        request = { phone, _ -> phone.getString(R.string.ask_scan, Tunnel.range(phone)) },
        use = { phone, _ -> text(Tunnel.scan(phone)) },
    ),
    Sense(
        "find_bluetooth", R.string.sense_bluetooth,
        "Paired Bluetooth devices, and Bluetooth Low Energy devices nearby with their signal. Takes 6 seconds.",
        permissions = listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT),
        request = { phone, _ -> phone.getString(R.string.ask_bluetooth) },
        use = { phone, _ -> text(bluetooth(phone)) },
    ),
    Sense(
        "read_sensors", R.string.sense_sensors,
        "One reading of the phone's sensors: light, air pressure, magnetic field, movement, orientation, proximity.",
        request = { phone, _ -> phone.getString(R.string.ask_sensors) },
        use = { phone, _ -> text(sensors(phone, SENSORS)) },
    ),
    Sense(
        "read_steps", R.string.sense_steps, "Steps counted since the phone was last restarted.",
        permissions = listOf(Manifest.permission.ACTIVITY_RECOGNITION),
        request = { phone, _ -> phone.getString(R.string.ask_steps) },
        use = { phone, _ -> text(sensors(phone, mapOf(Sensor.TYPE_STEP_COUNTER to "Steps since restart"))) },
    ),
    Sense(
        "read_nfc", R.string.sense_nfc,
        "Waits up to 30 seconds for the user to hold an NFC tag to the back of the phone, and reads it. Tell them to.",
        request = { phone, _ -> phone.getString(R.string.ask_nfc) },
        use = { phone, _ -> text(nfc(phone)) },
    ),
)

private fun connections() = ConnectionSettings(ScreenService.instance ?: error("Screen access is off"))

private const val SCAN_MILLIS = 6000L
private const val HIDDEN = "Android showed none. It hides them when Odin's Eye is not in front"

/** The first value given to the callback, or null after the time. */
private fun <T : Any> firstOf(seconds: Long, start: ((T) -> Unit) -> Unit): T? {
    val found = CompletableFuture<T>()
    start { found.complete(it) }
    return try { found.get(seconds, TimeUnit.SECONDS) } catch (_: TimeoutException) { null }
}

@Suppress("DEPRECATION") // The replacements need a callback that stays registered.
fun networks(context: Context): String {
    val wifi = context.getSystemService(WifiManager::class.java)
    val connectivity = context.getSystemService(ConnectivityManager::class.java)
    val current = connectivity.allNetworks.mapNotNull { network ->
        val abilities = connectivity.getNetworkCapabilities(network) ?: return@mapNotNull null
        val link = connectivity.getLinkProperties(network) ?: return@mapNotNull null
        val kind = when {
            abilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            abilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ->
                "Wi-Fi ${wifi.connectionInfo.ssid}, ${wifi.connectionInfo.rssi} dBm"
            abilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile data"
            else -> "Other"
        }
        val router = link.routes.firstOrNull { it.isDefaultRoute && it.hasGateway() }?.gateway?.hostAddress
        "$kind | addresses ${link.linkAddresses.joinToString()} | router ${router ?: "none"} | " +
            "DNS ${link.dnsServers.joinToString { it.hostAddress.orEmpty() }}"
    }
    val connected = "Connected:\n" + current.joinToString("\n").ifEmpty { "nothing" }
    if (!wifi.isWifiEnabled) return "$connected\n\nWi-Fi is off"
    if (!context.getSystemService(LocationManager::class.java).isLocationEnabled) {
        return "$connected\n\nAndroid only shows the networks in range when location is on"
    }
    var receiver: BroadcastReceiver? = null
    val isFresh = try {
        firstOf<Boolean>(10) { done ->
            receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) =
                    done(intent.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false))
            }
            context.registerReceiver(
                receiver, IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION), Context.RECEIVER_EXPORTED
            )
            if (!wifi.startScan()) done(false)
        }
    } finally {
        receiver?.let(context::unregisterReceiver)
    }
    val seen = wifi.scanResults.sortedByDescending { it.level }.take(60).joinToString("\n") {
        "${it.SSID.ifEmpty { "(hidden)" }} | ${it.level} dBm | ${it.frequency} MHz | ${it.capabilities}"
    }
    val age = if (isFresh == true) "now" else "from a recent scan, Android limits new ones"
    return "$connected\n\nIn range ($age):\n${seen.ifEmpty { HIDDEN }}"
}

private val SERVICES = listOf(
    "_googlecast", "_androidtvremote2", "_airplay", "_amzn-wplay", "_spotify-connect", "_sonos", "_hap", "_matter",
    "_hue", "_home-assistant", "_ipp", "_printer", "_http", "_https", "_ssh", "_smb", "_adb-tls-connect",
).map { "$it._tcp" }

fun localDevices(context: Context): String {
    val manager = context.getSystemService(NsdManager::class.java)
    val found = ConcurrentHashMap<String, String>()
    val details = ConcurrentHashMap.newKeySet<NsdManager.ServiceInfoCallback>()
    val searches = SERVICES.map { type ->
        object : NsdManager.DiscoveryListener {
            override fun onServiceFound(service: NsdServiceInfo) {
                val key = "${service.serviceName} | $type"
                if (found.putIfAbsent(key, "address unknown") != null) return
                val callback = object : NsdManager.ServiceInfoCallback {
                    override fun onServiceUpdated(info: NsdServiceInfo) {
                        found[key] = "${info.hostAddresses.joinToString { it.hostAddress.orEmpty() }} port ${info.port}"
                    }

                    override fun onServiceInfoCallbackRegistrationFailed(error: Int) {
                        details.remove(this)
                    }

                    override fun onServiceLost() = Unit
                    override fun onServiceInfoCallbackUnregistered() = Unit
                }
                details += callback
                manager.registerServiceInfoCallback(service, Runnable::run, callback)
            }

            override fun onServiceLost(service: NsdServiceInfo) = Unit
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onStartDiscoveryFailed(type: String, error: Int) = Unit
            override fun onStopDiscoveryFailed(type: String, error: Int) = Unit
        }.also { manager.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, it) }
    }
    Thread.sleep(SCAN_MILLIS)
    // Stopping one that failed to start throws.
    searches.forEach { runCatching { manager.stopServiceDiscovery(it) } }
    details.forEach { runCatching { manager.unregisterServiceInfoCallback(it) } }
    return found.toSortedMap().map { (name, address) -> "$name | $address" }.joinToString("\n")
        .ifEmpty { "No device announced itself. Many do not, so this is not proof that there are none" }
}

fun bluetooth(context: Context): String {
    val adapter = context.getSystemService(BluetoothManager::class.java).adapter
    if (adapter?.isEnabled != true) error("Bluetooth is off")
    val seen = ConcurrentHashMap<String, Pair<String?, Int>>()
    val callback = object : ScanCallback() {
        override fun onScanResult(type: Int, result: ScanResult) {
            val name = result.scanRecord?.deviceName ?: result.device.name ?: seen[result.device.address]?.first
            seen[result.device.address] = name to result.rssi
        }
    }
    (adapter.bluetoothLeScanner ?: error("Bluetooth is off")).startScan(callback)
    Thread.sleep(SCAN_MILLIS)
    adapter.bluetoothLeScanner?.stopScan(callback)
    val (named, unnamed) = seen.values.sortedByDescending { it.second }.partition { it.first != null }
    return "Paired:\n${adapter.bondedDevices.joinToString("\n") { it.name ?: it.address }.ifEmpty { "none" }}\n\n" +
        "Nearby:\n${named.joinToString("\n") { "${it.first} | ${it.second} dBm" }.ifEmpty { "none with a name" }}\n" +
        "Without a name: ${unnamed.size}"
}

val SENSORS = mapOf(
    Sensor.TYPE_LIGHT to "Light (lux)", Sensor.TYPE_PRESSURE to "Air pressure (hPa)",
    Sensor.TYPE_MAGNETIC_FIELD to "Magnetic field x, y, z (µT)", Sensor.TYPE_ACCELEROMETER to "Acceleration x, y, z (m/s²)",
    Sensor.TYPE_GYROSCOPE to "Rotation x, y, z (rad/s)", Sensor.TYPE_PROXIMITY to "Nearest object (cm)",
    Sensor.TYPE_AMBIENT_TEMPERATURE to "Air temperature (°C)", Sensor.TYPE_RELATIVE_HUMIDITY to "Humidity (%)",
    Sensor.TYPE_ROTATION_VECTOR to "Heading, pitch, roll (degrees, heading from magnetic north)",
)

fun sensors(context: Context, wanted: Map<Int, String>): String {
    val manager = context.getSystemService(SensorManager::class.java)
    val values = ConcurrentHashMap<Int, FloatArray>()
    val listener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            values[event.sensor.type] = event.values.clone()
        }

        override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
    }
    val main = Handler(Looper.getMainLooper())
    for (type in wanted.keys) {
        manager.getDefaultSensor(type)?.let { manager.registerListener(listener, it, SensorManager.SENSOR_DELAY_UI, main) }
    }
    Thread.sleep(1500)
    manager.unregisterListener(listener)
    return wanted.mapNotNull { (type, name) ->
        val reading = values[type] ?: return@mapNotNull null
        val shown = when (type) {
            Sensor.TYPE_ROTATION_VECTOR -> {
                val matrix = FloatArray(9).also { SensorManager.getRotationMatrixFromVector(it, reading) }
                SensorManager.getOrientation(matrix, FloatArray(3)).map { Math.toDegrees(it.toDouble()).roundToInt() }
                    .let { (heading, pitch, roll) -> "${(heading + 360) % 360}, $pitch, $roll" }
            }
            Sensor.TYPE_MAGNETIC_FIELD, Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_GYROSCOPE -> reading.take(3).joinToString()
            else -> reading.first().toString()
        }
        "$name: $shown"
    }.joinToString("\n").ifEmpty { error("The sensors gave no reading") }
}

private fun nfc(phone: MainActivity): String {
    phone.requireFront()
    val adapter = NfcAdapter.getDefaultAdapter(phone)
    if (adapter?.isEnabled != true) error("NFC is off")
    val flags = NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or NfcAdapter.FLAG_READER_NFC_F or
        NfcAdapter.FLAG_READER_NFC_V
    val tag = try {
        firstOf<Tag>(30) { done -> phone.runOnUiThread { adapter.enableReaderMode(phone, { done(it) }, flags, null) } }
    } finally {
        phone.runOnUiThread { if (!phone.isDestroyed) adapter.disableReaderMode(phone) }
    } ?: error("No tag was held to the phone")
    val records = Ndef.get(tag)?.cachedNdefMessage?.records.orEmpty().map { record ->
        record.toUri()?.toString() ?: "${record.toMimeType() ?: "data"}: ${record.payload.decodeToString()}"
    }
    return "Technologies: ${tag.techList.joinToString { it.substringAfterLast('.') }}\n" +
        "Content:\n${records.joinToString("\n").ifEmpty { "none that can be read" }}"
}
