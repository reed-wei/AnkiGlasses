package com.example.ankiglasses

import android.content.res.Resources
import org.xmlpull.v1.XmlPullParser

internal enum class LensControl(val label: String, val icon: String, val title: Int, val short: Int = title) : ControllerAction {
    VOLUME_UP("Vol +", "V+", R.string.control_volume_up, R.string.control_vol_plus),
    VOLUME_DOWN("Vol -", "V-", R.string.control_volume_down, R.string.control_vol_minus),
    BRIGHTNESS_UP("Light +", "☼+", R.string.control_brightness_up, R.string.control_light_plus),
    BRIGHTNESS_DOWN("Light -", "☼-", R.string.control_brightness_down, R.string.control_light_minus),
    SYNC("Sync", "↕", R.string.review_sync),
    UP("Up", "▲", R.string.review_scroll_up, R.string.control_up),
    DOWN("Down", "▼", R.string.review_scroll_down, R.string.control_down),
    SELECT("Select", "✓", R.string.review_ring_select),
    REPLAY("Replay", "▶", R.string.review_audio_replay, R.string.control_replay),
    UNDO("Undo", "←", R.string.review_undo),
    DECKS("Decks", "≡", R.string.review_decks),
    FLIP("Flip", "↔", R.string.review_ring_flip),
    AGAIN("Again", "1", R.string.review_again), HARD("Hard", "2", R.string.review_hard),
    GOOD("Good", "3", R.string.review_good), EASY("Easy", "4", R.string.review_easy),
    ZOOM("Zoom", "+", R.string.review_zoom);

    override val bindingId get() = "lens:$name"
    override val bindingLabel get() = if (this == SELECT) R.string.controller_open_deck else title
}

internal enum class LensColumn(val title: Int) {
    FIRST(R.string.control_first_column), SECOND(R.string.control_second_column);

    val limit get() = 6
}

private fun reviewColumns(primary: List<LensControl>) = listOf(
    primary + listOf(LensControl.REPLAY, LensControl.UNDO),
    listOf(LensControl.UP, LensControl.DOWN, LensControl.DECKS, LensControl.SYNC, LensControl.ZOOM)
)

internal enum class LensControls(val title: Int, val columns: List<List<LensControl>>) {
    DECK(R.string.review_decks, listOf(
        listOf(LensControl.SELECT, LensControl.UP, LensControl.DOWN, LensControl.SYNC),
        listOf(LensControl.VOLUME_UP, LensControl.VOLUME_DOWN, LensControl.BRIGHTNESS_UP, LensControl.BRIGHTNESS_UP)
    )),
    REVIEW_FRONT(R.string.review_question_side, reviewColumns(listOf(LensControl.FLIP))),
    REVIEW(R.string.review_answer_side, reviewColumns(
        listOf(LensControl.AGAIN, LensControl.HARD, LensControl.GOOD, LensControl.EASY)
    ));

    fun allows(control: LensControl) = when (control) {
        LensControl.SELECT -> this == DECK
        LensControl.FLIP -> this == REVIEW_FRONT
        LensControl.REPLAY, LensControl.UNDO, LensControl.DECKS -> this != DECK
        LensControl.ZOOM -> this != DECK
        LensControl.AGAIN, LensControl.HARD, LensControl.GOOD, LensControl.EASY -> this == REVIEW
        else -> true
    }
}

internal data class LensControlLayout(val columns: List<List<LensControl>>) {
    val visual = columns.flatten()
    val firstIndex = visual.indices.firstOrNull()

    fun moveSlot(current: Int?, delta: Int): Int? {
        if (current == null || current !in visual.indices) return firstIndex
        return Math.floorMod(current + delta, visual.size)
    }

    fun move(current: LensControl?, delta: Int): LensControl? =
        moveSlot(visual.indexOf(current), delta)?.let(visual::get)

    fun isValidFor(page: LensControls) = columns.size == LensColumn.entries.size &&
        columns.zip(LensColumn.entries).all { (buttons, column) ->
            buttons.size <= column.limit && buttons.all(page::allows)
        }

    companion object {
        fun load(resources: Resources): Map<LensControls, LensControlLayout> = buildMap {
            resources.getXml(R.xml.lens_controls).use { xml ->
                while (xml.next() != XmlPullParser.END_DOCUMENT) {
                    if (xml.eventType != XmlPullParser.START_TAG || xml.name != "page") continue
                    val id = LensControls.valueOf(xml.getAttributeValue(null, "id"))
                    val columns = listOf("first", "second").map { column ->
                        checkNotNull(xml.getAttributeValue(null, column)).trim().split(Regex("\\s+")).filter(String::isNotEmpty)
                            .map(LensControl::valueOf)
                    }
                    val layout = LensControlLayout(columns)
                    check(layout.isValidFor(id))
                    check(put(id, layout) == null)
                }
            }
            check(keys == LensControls.entries.toSet())
        }
    }
}
