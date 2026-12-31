package com.example.ankiglasses

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class ReviewCompositionTest {
    @Test
    fun appliesGlassesPageChangesBeforeThePhoneActivityResumes() {
        val flipped = mutableStateOf(false)
        val initialPage = CountDownLatch(1)
        val answerWhileStopped = CountDownLatch(1)
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.lifecycle.addObserver(LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_STOP) flipped.value = true
                })
                activity.setReviewContent {
                    val answer = flipped.value
                    Text(if (answer) "Answer" else "Question")
                    LaunchedEffect(answer) {
                        if (!answer) initialPage.countDown()
                        if (answer && activity.lifecycle.currentState == Lifecycle.State.CREATED) {
                            answerWhileStopped.countDown()
                        }
                    }
                }
            }
            assertTrue("Question page never rendered", initialPage.await(5, TimeUnit.SECONDS))
            InstrumentationRegistry.getInstrumentation().uiAutomation
                .executeShellCommand("input keyevent KEYCODE_HOME").use { }
            assertTrue("Answer page waited for the phone to resume", answerWhileStopped.await(5, TimeUnit.SECONDS))
        }
    }
}
