package com.example.ankiglasses

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class G2SetupTest {
    @Test
    fun earlyMtuIsReusedWithoutStartingTheSessionBeforeSubscription() {
        val setup = G2Setup()
        assertTrue(setup.connected())
        assertFalse(setup.mtuChanged(247))
        assertEquals(G2Setup.Stage.SERVICES, setup.stage)
        assertTrue(setup.servicesDiscovered())
        assertFalse(setup.servicesDiscovered())
        assertFalse(setup.mtuChanged(247))
        assertEquals(G2Setup.Stage.NOTIFICATIONS, setup.stage)
        assertTrue(setup.notificationsEnabled())
        assertEquals(G2Setup.Stage.READY, setup.stage)
        assertEquals(244, setup.maxWrite)
        assertFalse(setup.notificationsEnabled())
        assertFalse(setup.mtuChanged(247))
    }

    @Test
    fun absentPeerMtuIsNegotiatedOnlyAfterSubscription() {
        val setup = G2Setup()
        assertTrue(setup.connected())
        assertTrue(setup.servicesDiscovered())
        assertFalse(setup.finishMtu())
        assertTrue(setup.notificationsEnabled())
        assertEquals(G2Setup.Stage.MTU, setup.stage)
        assertTrue(setup.mtuChanged(247))
        assertEquals(G2Setup.Stage.READY, setup.stage)
        assertEquals(244, setup.maxWrite)
    }

    @Test
    fun failedMtuExchangeKeepsTheDefaultWriteSize() {
        val setup = G2Setup()
        setup.connected()
        setup.servicesDiscovered()
        setup.notificationsEnabled()
        assertTrue(setup.mtuChanged(null))
        assertEquals(G2Setup.Stage.READY, setup.stage)
        assertEquals(20, setup.maxWrite)
    }
}
