package com.example.ankiglasses

internal suspend fun reconnectTwice(attempt: suspend () -> Boolean): Boolean {
    repeat(2) {
        if (attempt()) return true
    }
    return false
}
