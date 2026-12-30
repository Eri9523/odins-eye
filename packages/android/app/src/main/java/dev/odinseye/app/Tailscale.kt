package dev.odinseye.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.Looper
import java.net.NetworkInterface

/** The gateway is only reachable through Tailscale. */
object Tailscale {
    private const val PACKAGE = "com.tailscale.ipn"

    /** Mobile operators also use 100.64.0.0/10, so only VPN interfaces count. */
    fun isOn(): Boolean = NetworkInterface.getNetworkInterfaces().asSequence()
        .filter { it.name.startsWith("tun") && it.isUp }
        .flatMap { it.inetAddresses.asSequence() }
        .map { it.address }
        .any { it.size == 4 && it[0].toInt() == 100 && it[1].toInt() and 0xC0 == 64 }

    fun turnOn(context: Context) = tell(context, "CONNECT_VPN")

    fun turnOff(context: Context) = tell(context, "DISCONNECT_VPN")

    private fun tell(context: Context, action: String) = context.sendBroadcast(
        Intent("$PACKAGE.$action").setComponent(ComponentName(PACKAGE, "$PACKAGE.IPNReceiver"))
    )

    /** Tells, on the main thread, when it turns on or off, also from outside this app. Returns how to stop. */
    fun watch(context: Context, onChange: (Boolean) -> Unit): () -> Unit {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onLinkPropertiesChanged(network: Network, link: LinkProperties) = onChange(isOn())
            // Its interface can outlive the network for a moment, and Android has only one VPN at a time.
            override fun onLost(network: Network) = onChange(false)
        }
        val vpn = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_VPN)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build()
        connectivity.registerNetworkCallback(vpn, callback, Handler(Looper.getMainLooper()))
        return { connectivity.unregisterNetworkCallback(callback) }
    }

    /** Opens its app, for when it needs a sign-in or the VPN permission. False if it is not installed. */
    fun open(context: Context): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(PACKAGE) ?: return false
        context.startActivity(intent)
        return true
    }
}
