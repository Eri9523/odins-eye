package dev.odinseye.app

import java.net.InetAddress
import java.net.ServerSocket
import org.junit.Assert.assertEquals
import org.junit.Test

class TunnelTest {
    @Test
    fun onlyLocalDevicesAreReachable() {
        val local = listOf("192.168.1.1", "10.0.0.2", "172.16.4.1", "169.254.1.1", "fe80::1", "fd00::1")
        val other = listOf("127.0.0.1", "::1", "0.0.0.0", "8.8.8.8", "100.100.1.1", "172.32.0.1", "224.0.0.251",
            "fd7a:115c:a1e0::1", "2001:4860:4860::8888", "::ffff:127.0.0.1")
        for (address in local) assertEquals(address, true, Tunnel.isLocal(InetAddress.getByName(address)))
        for (address in other) assertEquals(address, false, Tunnel.isLocal(InetAddress.getByName(address)))
    }

    @Test
    fun scanCoversTheNetworkButNotThePhone() {
        val phone = InetAddress.getByName("192.168.1.200")
        val whole = Tunnel.neighbours(phone, 24).map { it.hostAddress }
        assertEquals(253, whole.size)
        assertEquals(listOf("192.168.1.1", "192.168.1.254"), listOf(whole.first(), whole.last()))
        assertEquals(false, "192.168.1.200" in whole)
        assertEquals(whole, Tunnel.neighbours(phone, 16).map { it.hostAddress })
        assertEquals(listOf("192.168.1.201", "192.168.1.202"), Tunnel.neighbours(phone, 29).map { it.hostAddress }.take(2))
        assertEquals(0, Tunnel.neighbours(phone, 32).size)
    }

    @Test
    fun scanTellsOpenPortsFromDevicesThatOnlyRefuse() {
        val here = InetAddress.getByName("127.0.0.1")
        val closed = ServerSocket(0, 1, here).use { it.localPort }
        ServerSocket(0, 1, here).use { server ->
            assertEquals(mapOf(here to setOf(server.localPort)), Tunnel.probe(listOf(here), listOf(closed, server.localPort)))
        }
        assertEquals(mapOf(here to emptySet<Int>()), Tunnel.probe(listOf(here), listOf(closed)))
    }
}
