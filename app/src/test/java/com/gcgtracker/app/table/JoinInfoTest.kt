package com.gcgtracker.app.table

import kotlin.test.Test
import kotlin.test.assertEquals

class JoinInfoTest {
    @Test
    fun readyWithAddressAndPort() {
        assertEquals(JoinInfo.Ready("http://192.168.1.20:8080/"), JoinInfo.of("192.168.1.20", 8080))
    }

    @Test
    fun noAddressAsksForWifi() {
        assertEquals(JoinInfo.NoWifi, JoinInfo.of(null, 8080))
        assertEquals(JoinInfo.NoWifi, JoinInfo.of(null, null))
    }

    @Test
    fun noPortYetIsStarting() {
        assertEquals(JoinInfo.Starting, JoinInfo.of("10.0.0.5", null))
    }

    @Test
    fun messages() {
        assertEquals("Connect the tablet to Wi-Fi", JoinInfo.NoWifi.message)
        assertEquals("Starting server…", JoinInfo.Starting.message)
        assertEquals("http://10.0.0.5:8081/", JoinInfo.of("10.0.0.5", 8081).message)
    }
}
