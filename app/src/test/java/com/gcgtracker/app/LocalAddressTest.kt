package com.gcgtracker.app

import com.gcgtracker.app.net.LocalAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LocalAddressTest {
    @Test
    fun prefersWifiOverCellularAndLoopback() {
        assertEquals(
            "192.168.1.20",
            LocalAddress.pick(listOf("lo" to "127.0.0.1", "rmnet0" to "10.1.2.3", "wlan0" to "192.168.1.20")),
        )
    }

    @Test
    fun hotspotOnly() {
        assertEquals("192.168.43.1", LocalAddress.pick(listOf("ap0" to "192.168.43.1")))
    }

    @Test
    fun loopbackOnlyGivesNull() {
        assertNull(LocalAddress.pick(listOf("lo" to "127.0.0.1")))
    }

    @Test
    fun wifiBeatsHotspotAndHotspotBeatsOtherSiteLocal() {
        assertEquals("192.168.1.5", LocalAddress.pick(listOf("swlan0" to "192.168.43.1", "wlan0" to "192.168.1.5")))
        assertEquals("192.168.43.1", LocalAddress.pick(listOf("eth0" to "10.0.0.2", "swlan0" to "192.168.43.1")))
    }

    @Test
    fun fallsBackToAnySiteLocal() {
        assertEquals("172.20.0.4", LocalAddress.pick(listOf("lo" to "127.0.0.1", "eth0" to "172.20.0.4")))
        assertNull(LocalAddress.pick(listOf("eth0" to "8.8.8.8", "wlan1" to "169.254.3.3")))
    }
}
