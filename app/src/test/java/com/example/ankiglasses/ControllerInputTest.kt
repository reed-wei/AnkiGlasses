package com.example.ankiglasses

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ControllerInputTest {
    @Test
    fun preservesRingDefaultsButAllowsRemapping() {
        val top = ControllerSignal.fromRing(G2Protocol.InputEvent(1, null, "text"))
        val bottom = ControllerSignal.fromRing(G2Protocol.InputEvent(2, 2, "system"))
        val doubleClick = ControllerSignal.fromRing(G2Protocol.InputEvent(3, 2, "system"))
        assertEquals(NavigationAction.BACKWARD, ControllerBindings.defaults[top])
        assertEquals(NavigationAction.FORWARD, ControllerBindings.defaults[bottom])
        assertEquals(NavigationAction.SELECT, ControllerBindings.defaults[doubleClick])
        assertNull(ControllerSignal.fromRing(G2Protocol.InputEvent(3, 1, "system")))
        assertNull(ControllerSignal.fromRing(G2Protocol.InputEvent(3, null, "text")))
        val single = ControllerSignal.fromRing(G2Protocol.InputEvent(0, 2, "system"))
        assertEquals(ControllerSignal("r1:0"), single)
        assertNull(ControllerBindings.defaults[single])
    }

    @Test
    fun axisDirectionTriggersOnceUntilReleased() {
        val axes = ControllerAxes()
        assertNull(axes.update(1, 0, 0.4f))
        assertEquals(ControllerSignal("axis:0:+"), axes.update(1, 0, 0.7f))
        assertNull(axes.update(1, 0, 0.5f))
        assertNull(axes.update(1, 0, 1f))
        assertEquals(ControllerSignal("axis:0:+"), axes.update(2, 0, 1f))
        assertNull(axes.update(1, 0, 0.3f))
        assertEquals(ControllerSignal("axis:0:+"), axes.update(1, 0, 1f))
        assertEquals(ControllerSignal("axis:0:-"), axes.update(1, 0, -1f))
    }

    @Test
    fun roundTripsMultipleSignalsForOneActionAndOneActionPerSignal() {
        val first = ControllerSignal("key:11:0")
        val second = ControllerSignal("axis:15:+")
        val bindings = ControllerBindings.defaults + (first to LensControl.EASY) + (second to LensControl.EASY)
        assertEquals(bindings, ControllerBindings.decode(ControllerBindings.encode(bindings)))
        val reassigned = bindings + (first to LensControl.GOOD)
        assertEquals(LensControl.GOOD, ControllerBindings.decode(ControllerBindings.encode(reassigned))[first])
        assertEquals(LensControl.EASY, reassigned[second])
    }
}
