package com.example.ankiglasses

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal fun ComponentActivity.setReviewContent(content: @Composable () -> Unit) {
    val uiContext = AndroidUiDispatcher.Main
    val uiClock = checkNotNull(uiContext[MonotonicFrameClock])
    val reviewClock = object : MonotonicFrameClock {
        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
            // G2 page effects need frames even while the phone window is stopped.
            val time = if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                withTimeoutOrNull(48) { uiClock.withFrameNanos { it } }
            } else null
            if (time == null) delay(16)
            return onFrame(time ?: System.nanoTime())
        }
    }
    val recomposer = Recomposer(uiContext + reviewClock)
    val view = ComposeView(this).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        setParentCompositionContext(recomposer)
        setContent(content)
    }
    lifecycleScope.launch(uiContext + reviewClock, start = CoroutineStart.UNDISPATCHED) {
        try {
            recomposer.runRecomposeAndApplyChanges()
        } finally {
            recomposer.cancel()
        }
    }
    setContentView(view)
}
