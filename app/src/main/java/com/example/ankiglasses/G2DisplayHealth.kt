package com.example.ankiglasses

internal class G2DisplayHealth {
    private var missedHeartbeats = 0
    val needsProbe get() = missedHeartbeats >= 2

    fun heartbeat(acknowledged: Boolean) {
        if (acknowledged) confirmed()
        else missedHeartbeats = (missedHeartbeats + 1).coerceAtMost(2)
    }

    fun confirmed() {
        missedHeartbeats = 0
    }
}
