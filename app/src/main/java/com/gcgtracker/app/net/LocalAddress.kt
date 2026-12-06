package com.gcgtracker.app.net

import java.net.Inet4Address
import java.net.NetworkInterface

/** Picks the IPv4 address phones on the same network should use to reach the tablet. */
object LocalAddress {
    /** Cellular interfaces: their (carrier NAT) addresses are not reachable from the table's phones. */
    private val CELLULAR = listOf("rmnet", "v4-rmnet", "ccmni", "pdp", "clat")

    /**
     * [addrs] are (interface name, IPv4 address) pairs. Prefers Wi-Fi (`wlan*`), then the
     * tablet's own hotspot (`ap*`, `swlan*`), then any other site-local address (not cellular).
     * Loopback and link-local addresses are never picked; returns null when nothing fits.
     */
    fun pick(addrs: List<Pair<String, String>>): String? {
        val usable = addrs.filter { (_, ip) -> parse(ip)?.let { !isLoopback(it) && !isLinkLocal(it) } == true }
        fun first(pred: (String, String) -> Boolean) = usable.firstOrNull { (i, ip) -> pred(i, ip) }?.second
        return first { iface, _ -> iface.startsWith("wlan") }
            ?: first { iface, _ -> iface.startsWith("ap") || iface.startsWith("swlan") }
            ?: first { iface, ip -> CELLULAR.none { iface.startsWith(it) } && isSiteLocal(parse(ip)!!) }
    }

    /** The current best address from the device's up, non-loopback interfaces, or null. */
    fun current(): String? = try {
        val pairs = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
            .flatMap { nif ->
                nif.inetAddresses.toList().filterIsInstance<Inet4Address>().mapNotNull { a ->
                    a.hostAddress?.let { nif.name to it }
                }
            }
        pick(pairs)
    } catch (e: Exception) {
        null
    }

    private fun parse(ip: String): IntArray? {
        val parts = ip.trim().split('.')
        if (parts.size != 4) return null
        val octets = parts.map { it.toIntOrNull() ?: return null }
        return if (octets.all { it in 0..255 }) octets.toIntArray() else null
    }

    private fun isLoopback(o: IntArray) = o[0] == 127
    private fun isLinkLocal(o: IntArray) = o[0] == 169 && o[1] == 254
    private fun isSiteLocal(o: IntArray) =
        o[0] == 10 || (o[0] == 172 && o[1] in 16..31) || (o[0] == 192 && o[1] == 168)
}
