package com.example.ankiglasses

internal suspend fun reconnectTwice(attempt: suspend (Int) -> Boolean): Boolean {
    repeat(2) { index ->
        if (attempt(index + 1)) return true
    }
    return false
}
