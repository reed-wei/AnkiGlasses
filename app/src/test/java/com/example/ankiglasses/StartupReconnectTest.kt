package com.example.ankiglasses

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupReconnectTest {
    @Test
    fun stopsOnTheFirstSuccess() = runBlocking {
        var attempts = 0
        assertTrue(reconnectTwice { ++attempts == 1 })
        assertEquals(1, attempts)
    }

    @Test
    fun retriesOnceAndStopsAfterTwoFailures() = runBlocking {
        var attempts = 0
        assertTrue(reconnectTwice { ++attempts == 2 })
        assertEquals(2, attempts)
        attempts = 0
        assertFalse(reconnectTwice { attempts++; false })
        assertEquals(2, attempts)
    }

    @Test
    fun reportsBothAttemptNumbersOnFailure() = runBlocking {
        val attempts = mutableListOf<Int>()
        assertFalse(reconnectTwice { attempts.add(it); false })
        assertEquals(listOf(1, 2), attempts)
    }

    @Test
    fun cancellationDoesNotStartAnotherAttempt() = runBlocking {
        var attempts = 0
        val result = runCatching {
            reconnectTwice { attempts++; throw CancellationException() }
        }
        assertTrue(result.exceptionOrNull() is CancellationException)
        assertEquals(1, attempts)
    }
}
