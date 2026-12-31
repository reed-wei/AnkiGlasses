package com.example.ankiglasses

import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class ForegroundG2RecoveryTest {
    @Test
    fun waitsForLateDisconnectAndTriggersOnlyOnce() = runBlocking {
        var observed = 0
        flow {
            for (state in listOf(
                ForegroundG2State(true, true, false, false),
                ForegroundG2State(true, false, false, false),
                ForegroundG2State(false, false, false, true),
                ForegroundG2State(true, false, true, true),
                ForegroundG2State(true, false, false, true),
                ForegroundG2State(true, false, false, true)
            )) {
                observed++
                emit(state)
            }
        }.awaitForegroundG2Recovery()
        assertEquals(5, observed)
    }
}
