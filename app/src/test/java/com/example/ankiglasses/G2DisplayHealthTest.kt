package com.example.ankiglasses

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class G2DisplayHealthTest {
    @Test
    fun probesOnlyAfterTwoConsecutiveMisses() {
        val health = G2DisplayHealth()
        health.heartbeat(false)
        assertFalse(health.needsProbe)
        health.heartbeat(true)
        health.heartbeat(false)
        assertFalse(health.needsProbe)
        health.heartbeat(false)
        assertTrue(health.needsProbe)
        health.confirmed()
        assertFalse(health.needsProbe)
    }
}
