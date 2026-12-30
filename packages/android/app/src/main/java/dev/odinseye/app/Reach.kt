package dev.odinseye.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.io.IOException
import java.net.ConnectException
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.json.JSONObject

/** What lets the model work beyond the phone. The gateway uses these; the model does not see them. */
val reach = listOf(
    Sense(
        "use_server", R.string.sense_server, "Lets the model work on the server.",
        startLevel = Level.ASK,
        canBeAuto = false, // In auto mode, Claude Code decides what to ask.
        request = { phone, arguments -> phone.getString(R.string.ask_server, arguments.getString("what")) },
        use = { _, _ -> text("Allowed") },
    ),
    Sense(
        "open_connection", R.string.sense_reach, "Lets the server reach devices on the phone's Wi-Fi network.",
        startLevel = Level.ASK,
        oncePerChat = true,
        request = { phone, arguments ->
            val host = arguments.getString("host")
            val address = Tunnel.address(phone, host).hostAddress.orEmpty()
            val name = if (host == address) host else "$host ($address)"
            phone.getString(R.string.ask_reach, name, arguments.getInt("port"))
        },
        use = { phone, arguments ->
            Tunnel.open(phone, arguments)
            text("Connected")
        },
    ),
)

object Tunnel {
    private const val CONNECT_MILLIS = 5000
    private const val PROBE_MILLIS = 600
    private val PORTS = sortedMapOf(
        22 to "SSH", 80 to "web", 443 to "web", 445 to "files", 554 to "camera", 1400 to "Sonos", 1883 to "MQTT",
        3000 to "LG TV", 5555 to "ADB", 6466 to "Android TV remote", 7000 to "AirPlay", 8001 to "Samsung TV",
        8008 to "Cast", 8060 to "Roku", 8080 to "web", 8123 to "Home Assistant", 8443 to "web", 9100 to "printer",
    )
    /** Kept, so that a name cannot point to another device after the user approved it. */
    private val addresses = ConcurrentHashMap<String, InetAddress>()

    @Suppress("DEPRECATION") // The replacement needs a callback that stays registered.
    private fun wifi(context: Context): Network {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        return connectivity.allNetworks.firstOrNull {
            val abilities = connectivity.getNetworkCapabilities(it) ?: return@firstOrNull false
            abilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                !abilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        } ?: error("The phone is not on Wi-Fi")
    }

    fun address(context: Context, host: String): InetAddress {
        val network = wifi(context)
        return addresses.getOrPut("${network.networkHandle} $host") {
            InetAddress.getAllByName(host).filter(::isLocal).minByOrNull { if (it is Inet4Address) 0 else 1 }
                ?: error("$host is not on the local network")
        }
    }

    /** Private addresses only: not this phone, the internet or Tailscale. */
    fun isLocal(address: InetAddress): Boolean = when {
        address.isLoopbackAddress || address.isAnyLocalAddress || address.isMulticastAddress -> false
        address is Inet6Address -> address.isLinkLocalAddress ||
            address.address[0].toInt() and 0xfe == 0xfc && !address.address.take(6).toByteArray().contentEquals(TAILSCALE)
        else -> address.isSiteLocalAddress || address.isLinkLocalAddress
    }

    private val TAILSCALE = byteArrayOf(0xfd.toByte(), 0x7a, 0x11, 0x5c, 0xa1.toByte(), 0xe0.toByte())

    /** Android does not let an app bind to Wi-Fi while Tailscale is on, so this checks the way it took. */
    fun connect(context: Context, host: String, port: Int): Socket {
        val device = Socket()
        try {
            device.connect(InetSocketAddress(address(context, host), port), CONNECT_MILLIS)
            val link = context.getSystemService(ConnectivityManager::class.java).getLinkProperties(wifi(context))
            val own = link?.linkAddresses.orEmpty().map { it.address.address.toList() }
            if (device.localAddress.address.toList() !in own) throw IOException("Tailscale sends $host to another network")
        } catch (e: IOException) {
            device.close()
            throw e
        }
        return device
    }

    /** The phone's own IPv4 address on the Wi-Fi network, and the length of the network's prefix. */
    private fun own(context: Context): Pair<InetAddress, Int> =
        context.getSystemService(ConnectivityManager::class.java).getLinkProperties(wifi(context))?.linkAddresses.orEmpty()
            .firstOrNull { it.address is Inet4Address && isLocal(it.address) }?.let { it.address to it.prefixLength }
            ?: error("The Wi-Fi network has no private IPv4 address")

    fun range(context: Context): String {
        val (own, prefix) = own(context)
        return "${own.hostAddress}/${prefix.coerceAtLeast(24)}"
    }

    /** The other addresses of the network, or of the phone's part of it if it is bigger than 256. */
    fun neighbours(own: InetAddress, prefix: Int): List<InetAddress> {
        val bytes = own.address
        val last = bytes[3].toInt() and 0xff
        val size = 1 shl (32 - prefix.coerceIn(24, 32))
        val first = last and -size
        return (first + 1..first + size - 2).filter { it != last }
            .map { InetAddress.getByAddress(bytes.copyOf().also { address -> address[3] = it.toByte() }) }
    }

    /** The open ports of each device that answered. One that only refuses is there too, with none. */
    fun probe(hosts: List<InetAddress>, ports: Collection<Int>): Map<InetAddress, Set<Int>> {
        val found = ConcurrentHashMap<InetAddress, MutableSet<Int>>()
        fun seen(host: InetAddress) = found.computeIfAbsent(host) { ConcurrentHashMap.newKeySet() }
        val pool = Executors.newFixedThreadPool(128)
        for (port in ports) for (host in hosts) pool.execute {
            try {
                Socket().use { it.connect(InetSocketAddress(host, port), PROBE_MILLIS) }
                seen(host) += port
            } catch (e: ConnectException) {
                // Android also uses this one when nobody is at the address.
                if ("UNREACH" !in e.message.orEmpty()) seen(host)
            } catch (_: IOException) {
            }
        }
        pool.shutdown()
        if (!pool.awaitTermination(90, TimeUnit.SECONDS)) pool.shutdownNow()
        return found
    }

    fun scan(context: Context): String {
        val (own, prefix) = own(context)
        val hosts = neighbours(own, prefix).ifEmpty { error("The Wi-Fi network has no other addresses") }
        // Connecting a datagram socket sends nothing, but shows the way that Android takes.
        val way = DatagramSocket().use {
            it.connect(InetSocketAddress(hosts.first(), 9))
            it.localAddress
        }
        if (way != own) error("Tailscale sends this Wi-Fi's addresses to another network")
        val found = probe(hosts, PORTS.keys)
        val devices = hosts.filter { it in found }.joinToString("\n") { host ->
            val open = found.getValue(host).sorted().joinToString { "$it ${PORTS[it]}" }
            "${host.hostAddress} | ${open.ifEmpty { "there, but none of the usual ports is open" }}"
        }
        return "Scanned ${range(context)}\n" +
            devices.ifEmpty { "No device answered. The Wi-Fi may keep devices apart, or they may be asleep" }
    }

    fun open(phone: MainActivity, arguments: JSONObject) {
        val device = connect(phone, arguments.getString("host"), arguments.getInt("port"))
        try {
            val server = phone.gateway.stream(arguments.getString("stream"))
            copy(device, server)
            copy(server, device)
        } catch (e: IOException) {
            device.close()
            throw e
        }
    }

    /** When one side ends, both close. */
    private fun copy(from: Socket, to: Socket) = thread(isDaemon = true) {
        try {
            from.getInputStream().copyTo(to.getOutputStream())
        } catch (_: IOException) {
        } finally {
            runCatching { to.close() }
            runCatching { from.close() }
        }
    }
}
