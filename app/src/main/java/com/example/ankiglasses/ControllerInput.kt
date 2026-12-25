package com.example.ankiglasses

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent

internal sealed interface ControllerAction {
    val bindingId: String
    val bindingLabel: Int
}

internal enum class NavigationAction(override val bindingLabel: Int) : ControllerAction {
    BACKWARD(R.string.review_ring_slide_backward), FORWARD(R.string.review_ring_slide_forward),
    SELECT(R.string.review_ring_select);

    override val bindingId get() = "nav:$name"
}

internal val controllerActions: List<ControllerAction> =
    NavigationAction.entries + LensControl.entries + ZoomAction.entries

internal enum class ControllerPage(val title: Int, private val layout: LensControls? = null) {
    DECKS(R.string.review_decks, LensControls.DECK),
    QUESTION(R.string.review_question_side, LensControls.REVIEW_FRONT),
    ANSWER(R.string.review_answer_side, LensControls.REVIEW),
    ZOOM(R.string.review_zoom);

    fun allows(action: ControllerAction): Boolean = when (action) {
        is NavigationAction -> true
        is LensControl -> layout?.allows(action) == true
        is ZoomAction -> this == ZOOM
    }

    val actions get() = controllerActions.filter(::allows)
}

internal data class ControllerSignal(val id: String) {
    fun label(): String {
        val fields = id.split(':')
        val code = fields.getOrNull(1)?.toIntOrNull() ?: return id
        return when (fields[0]) {
            "r1" -> "R1 · " + when (code) {
                0 -> "Single press"
                1 -> "Scroll Top"
                2 -> "Scroll Bottom"
                3 -> "Double Click"
                9 -> "Long press"
                10 -> "Long press release"
                else -> "$code"
            }
            "axis" -> "Gamepad · ${MotionEvent.axisToString(code).removePrefix("AXIS_")} ${fields.last()}"
            "key", "pad" -> {
                val modifiers = fields.getOrNull(2)?.toIntOrNull() ?: 0
                val prefix = if (fields[0] == "pad") "Gamepad · " else ""
                val key = when (code) {
                    KeyEvent.KEYCODE_BUTTON_THUMBL -> "LS"
                    KeyEvent.KEYCODE_BUTTON_THUMBR -> "RS"
                    KeyEvent.KEYCODE_BUTTON_L1 -> "LB"
                    KeyEvent.KEYCODE_BUTTON_R1 -> "RB"
                    KeyEvent.KEYCODE_BUTTON_L2 -> "LT"
                    KeyEvent.KEYCODE_BUTTON_R2 -> "RT"
                    else -> KeyEvent.keyCodeToString(code).removePrefix("KEYCODE_").replace('_', ' ')
                }
                prefix + modifierNames.filter { modifiers and it.first != 0 }.joinToString("") { "${it.second}+" } + key
            }
            else -> id
        }
    }

    companion object {
        private val modifierNames = listOf(KeyEvent.META_CTRL_ON to "Ctrl", KeyEvent.META_ALT_ON to "Alt",
            KeyEvent.META_SHIFT_ON to "Shift", KeyEvent.META_META_ON to "Meta", KeyEvent.META_SYM_ON to "Sym",
            KeyEvent.META_FUNCTION_ON to "Fn")
        private val modifierMask = modifierNames.fold(0) { mask, (bit, _) -> mask or bit }

        fun fromRing(event: G2Protocol.InputEvent): ControllerSignal? {
            if (event.source != null && event.source != 2) return null
            if (event.type !in listOf(0, 1, 2, 3, 9, 10)) return null
            if (event.channel != "system" && (event.channel != "text" || event.type !in 1..2)) return null
            return ControllerSignal("r1:${event.type}")
        }

        fun fromKey(event: KeyEvent): ControllerSignal? {
            if (event.keyCode == KeyEvent.KEYCODE_UNKNOWN || KeyEvent.isModifierKey(event.keyCode)) return null
            val pad = KeyEvent.isGamepadButton(event.keyCode) || event.isFromSource(InputDevice.SOURCE_GAMEPAD) ||
                event.isFromSource(InputDevice.SOURCE_DPAD)
            if (!pad && !event.isFromSource(InputDevice.SOURCE_KEYBOARD)) return null
            val modifiers = KeyEvent.normalizeMetaState(event.metaState) and modifierMask
            return ControllerSignal("${if (pad) "pad" else "key"}:${event.keyCode}:$modifiers")
        }
    }
}

internal class ControllerAxes {
    private val held = mutableMapOf<Pair<Int, Int>, Int>()
    private val stickAxes = setOf(MotionEvent.AXIS_X, MotionEvent.AXIS_Y, MotionEvent.AXIS_Z,
        MotionEvent.AXIS_RZ, MotionEvent.AXIS_RX, MotionEvent.AXIS_RY, MotionEvent.AXIS_HAT_X, MotionEvent.AXIS_HAT_Y)

    fun update(device: Int, axis: Int, value: Float): ControllerSignal? {
        val key = device to axis
        val previous = held[key] ?: 0
        val next = when {
            value >= 0.65f -> 1
            value <= -0.65f -> -1
            kotlin.math.abs(value) <= 0.35f -> 0
            else -> previous
        }
        if (next == previous) return null
        if (next == 0) {
            held.remove(key)
            return null
        }
        held[key] = next
        return ControllerSignal("axis:$axis:${if (next > 0) "+" else "-"}")
    }

    fun signals(event: MotionEvent): List<ControllerSignal> {
        if (!event.isFromSource(InputDevice.SOURCE_JOYSTICK) || event.actionMasked != MotionEvent.ACTION_MOVE) {
            return emptyList()
        }
        val available = event.device?.motionRanges.orEmpty().asSequence()
            .filter { it.source and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK }
            .map { it.axis }.toSet()
        return buildList {
            for (axis in stickAxes) {
                if (axis in available) update(event.deviceId, axis, event.getAxisValue(axis))?.let(::add)
            }
            // Android drivers can report one physical trigger on both axes.
            fun trigger(primary: Int, alias: Int) {
                val value = listOf(primary, alias).filter { it in available }
                    .maxOfOrNull { event.getAxisValue(it) } ?: return
                update(event.deviceId, primary, value.coerceAtLeast(0f))?.let(::add)
            }
            trigger(MotionEvent.AXIS_LTRIGGER, MotionEvent.AXIS_BRAKE)
            trigger(MotionEvent.AXIS_RTRIGGER, MotionEvent.AXIS_GAS)
        }
    }
}

internal object ControllerBindings {
    val defaults = mapOf(ControllerSignal("r1:1") to NavigationAction.BACKWARD,
        ControllerSignal("r1:2") to NavigationAction.FORWARD, ControllerSignal("r1:3") to NavigationAction.SELECT)

    fun decode(values: Set<String>): Map<ControllerSignal, ControllerAction> =
        values.sorted().mapNotNull { entry ->
            val action = controllerActions.firstOrNull { it.bindingId == entry.substringAfter('=', "") }
            val signal = entry.substringBefore('=')
            if (action == null || signal.isBlank()) null else ControllerSignal(signal) to action
        }.toMap()

    fun encode(bindings: Map<ControllerSignal, ControllerAction>): Set<String> =
        bindings.mapTo(mutableSetOf()) { (signal, action) -> "${signal.id}=${action.bindingId}" }
}
