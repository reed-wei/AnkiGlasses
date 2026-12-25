package com.example.ankiglasses

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class G2ProtocolTest {
    @Test
    fun glassesBatteryAcceptsUnsolicitedDeviceInfoWithoutConfusingItWithBrightness() {
        assertEquals("08021065", G2Protocol.readBattery(101).payload.hex())
        val info = byteArrayOf(8, 2, 0x22, 7, 16, 35, 0x60, 95, 0x90.toByte(), 1, 1)
        val frame = G2Protocol.frames(G2Protocol.Request(9, 0, info, flag = 1), 42, 244)
            .single().apply { this[1] = 0x14 }
        val reply = checkNotNull(G2Protocol.Replies().accept(frame))
        assertEquals(95, reply.battery)
        assertNull(reply.brightness)
    }

    @Test
    fun deckTableUsesFourIndependentAlignedTextContainers() {
        val layout = LensControlLayout(LensControls.DECK.columns)
        val headers = listOf("Deck name", "New", "Learn", "Due")
        val rows = listOf(
            listOf("▶ Languages::" + "Japanese".repeat(30), "34", "2", "12"),
            listOf("日本語の長い牌組\n後半" + "名前".repeat(30), "0", "19", "121")
        )
        for (size in LensButtonSize.entries) {
            val page = LensPage.create(layout, size, "", "").withDeckTable(headers, rows)
            val frame = page.cells[1]
            assertEquals(LensCell(size.panelWidth, 0, LensPage.WIDTH - size.panelWidth,
                LensPage.HEIGHT, " ", borderRadius = LensPage.PANEL_RADIUS), frame)
            val columns = page.cells.drop(2)
            assertEquals(4, columns.size)
            assertEquals(size.panelWidth, columns.first().x)
            assertEquals(LensPage.WIDTH, columns.last().let { it.x + it.width })
            assertTrue(columns.zipWithNext().all { (left, right) -> left.x + left.width == right.x })
            assertTrue(columns.all { it.y == 0 && it.height == LensPage.HEIGHT && it.padding == 3 })
            assertEquals(headers, columns.map { it.text.lineSequence().first() })
            assertEquals(listOf("New\n34\n0", "Learn\n2\n19", "Due\n12\n121"), columns.drop(1).map { it.text })
            assertTrue(columns.first().text.lines()[1].endsWith("..."))
            assertTrue(columns.first().text.lines()[2].endsWith("..."))
            assertTrue(columns.all { it.text.lines().size == rows.size + 1 })
            assertTrue(columns.all { cell -> cell.text.lines().all { LensTextLayout.width(it) <= cell.width - 10 } })
            assertEquals(8, page.controlCells.size)
            assertEquals(2, page.buttonTileBounds().size)
            assertNull(page.imageGeometry(LensImageSlot.CARD))
            val payload = G2Protocol.reviewPage(101, "ak", page).payload.hex()
            assertTrue(payload.contains("48075207616b696e70757458016201206801"))
            assertEquals(1, Regex("5801").findAll(payload).count())
        }
    }

    @Test
    fun zoomPreservesTheCurrentViewportCenterAndCoversTheScreenWithFourTiles() {
        val snapshot = LensZoom.open(396, List(40) { "Line $it" }, emptyList(), 6, null)
            .apply(ZoomAction.RIGHT).apply(ZoomAction.DOWN)
        val enlarged = snapshot.apply(ZoomAction.IN)
        assertTrue(enlarged.scale > snapshot.scale)
        assertEquals(snapshot.x, enlarged.x)
        assertEquals(snapshot.y, enlarged.y)
        assertEquals(snapshot.lines, enlarged.lines)
        assertEquals(setOf(0 to 0, 288 to 0, 0 to 144, 288 to 144),
            LensZoom.bounds.values.map { it.x to it.y }.toSet())
        assertTrue(LensZoom.bounds.values.all { it.width == 288 && it.height == 144 })
    }

    @Test
    fun textCardDeclaresFixedImageSlotWithoutUploadingAnInitialBitmap() {
        val page = LensPage.create(LensControlLayout(LensControls.REVIEW.columns),
            LensButtonSize.MEDIUM, "Card", "")
        assertEquals(LensFocusBounds(234, 0, 288, 144), page.imageGeometry(LensImageSlot.CARD))
        assertEquals(LensFocusBounds(234, 144, 288, 144), page.imageGeometry(LensImageSlot.CARD_BOTTOM))
        assertNull(page.imageToSend(LensImageSlot.CARD, null))
        assertNull(LensPage.ready("Ready").imageGeometry(LensImageSlot.CARD))
        val payload = G2Protocol.reviewPage(101, "ak", page).payload
        assertTrue(payload.toString(Charsets.ISO_8859_1).contains("akimg"))
        val cardText = page.center.encodeToByteArray()
        assertTrue(payload.hex().contains(byteArrayOf(0x62, cardText.size.toByte()).hex() +
            cardText.hex() + "6807")) // Card text is above both image halves.
        assertTrue(payload.hex().contains("3205616b696d673802")) // akimg zOrderIndex (field 7): 2.
        assertTrue(payload.hex().contains("48035207616b696e70757458016201206801")) // Only akinput captures.
        assertEquals(1, Regex("5801").findAll(payload.hex()).count())
    }

    @Test
    fun syncNoticeChangesOnlyTheStatusTextWithoutRebuilding() {
        val layout = LensControlLayout(LensControls.REVIEW.columns)
        fun page(status: String) = LensPage.create(layout, LensButtonSize.MEDIUM, "Card", status)
        val idle = page("21:15\nP:50 G:80")
        val notice = page("Sync requested")
        assertEquals(2, notice.cells.size)
        assertEquals("Sync requested", notice.cells[0].text.trim())
        assertEquals(idle.cells[1], notice.cells[1])
        assertTrue(idle.hasSameLayoutAs(notice))
        assertTrue(notice.hasSameLayoutAs(idle))
    }

    @Test
    fun deckDefaultsAndShortColumnsFillTheEntireControlArea() {
        assertEquals(listOf(
            listOf(LensControl.SELECT, LensControl.UP, LensControl.DOWN, LensControl.SYNC),
            listOf(LensControl.VOLUME_UP, LensControl.VOLUME_DOWN, LensControl.BRIGHTNESS_UP, LensControl.BRIGHTNESS_UP)
        ), LensControls.DECK.columns)
        for (count in 1..6) {
            val layout = LensControlLayout(listOf(List(count) { LensControl.SYNC }, emptyList()))
            val page = LensPage.create(layout, LensButtonSize.MEDIUM, "Card", "")
            val cells = page.controlCells
            assertEquals(LensPage.STATUS_HEIGHT, cells.first().y)
            assertEquals(LensPage.HEIGHT, cells.last().let { it.y + it.height })
            assertTrue(cells.all { it.borderWidth == 0 })
            cells.zipWithNext().forEach { (first, second) -> assertEquals(first.y + first.height, second.y) }
            assertTrue(cells.maxOf { it.height } - cells.minOf { it.height } <= 1)
            assertTrue(page.cells.all { it.borderRadius == LensPage.PANEL_RADIUS })
        }
    }

    @Test
    fun twoColumnsWrapInOrderWithoutMergingDuplicateSlots() {
        val layout = LensControlLayout(LensControls.REVIEW.columns)
        assertEquals(listOf(LensControl.AGAIN, LensControl.HARD, LensControl.GOOD, LensControl.EASY,
            LensControl.REPLAY, LensControl.UNDO), layout.columns[0])
        assertEquals(listOf(LensControl.UP, LensControl.DOWN, LensControl.DECKS, LensControl.SYNC,
            LensControl.ZOOM), layout.columns[1])
        assertEquals(6, layout.moveSlot(5, 1))
        assertEquals(0, layout.moveSlot(10, 1))
        assertEquals(10, layout.moveSlot(0, -1))
        val full = LensControlLayout(List(2) { List(6) { LensControl.SYNC } })
        assertTrue(full.isValidFor(LensControls.REVIEW))
        assertEquals((0..11).toList(), generateSequence(full.firstIndex) { full.moveSlot(it, 1) }.take(12).toList())
        assertTrue(!LensControlLayout(listOf(List(7) { LensControl.SYNC }, emptyList())).isValidFor(LensControls.REVIEW))
    }

    @Test
    fun statusControlsAndCardNeverOverlapAndUseRequestedPanelWidths() {
        val layout = LensControlLayout(List(2) { List(6) { LensControl.SYNC } })
        for ((size, width) in LensButtonSize.entries.zip(listOf(160, 180, 200))) {
            val page = LensPage.create(layout, size, "Card", "12:02\nP:100 G:100", focusedIndex = 5)
            val (status, card) = page.cells
            assertEquals(width, status.width)
            assertEquals(width, card.x)
            assertEquals(LensPage.WIDTH, card.x + card.width)
            assertEquals("Card", card.text.trim())
            assertTrue(status.text.contains("P:100 G:100"))
            assertEquals(12, page.controlCells.size)
            assertEquals(5, page.focusedPreviewIndex)
            val (top, bottom) = page.buttonTileBounds().values.toList()
            assertEquals(status.height, top.y)
            assertEquals(top.y + top.height, bottom.y)
            assertEquals(LensPage.HEIGHT, bottom.y + bottom.height)
            for (bounds in listOf(top, bottom)) {
                assertTrue(bounds.x >= 0 && bounds.width % 8 == 0 && bounds.x + bounds.width <= card.x)
                assertTrue(bounds.height <= LensPage.IMAGE_HEIGHT)
                assertEquals(6, page.buttonsIn(bounds).size)
            }
        }
    }

    @Test
    fun launchUsesSessionSequence() {
        val launch = G2Protocol.startup(1_800_000_000L, "list").single { it.service == 1 }
        val frame = G2Protocol.frames(launch, 0x47, 244).single()
        assertEquals("aa214713010101200802109c01220a1a081206120408001000a142", frame.hex())
    }

    @Test
    fun ringMonitorDecodesSourceAndGestureWithoutTreatingEventsAsReplies() {
        val events = mutableListOf<G2Protocol.InputEvent>()
        val decoder = G2Protocol.Replies { events.add(it) }
        fun frames(payload: ByteArray, sequence: Int, maxWrite: Int = 244) =
            G2Protocol.frames(G2Protocol.Request(G2Protocol.DISPLAY, 0, payload, flag = 1),
                sequence, maxWrite).map { it.apply { this[1] = 0x14 } }

        val tap = byteArrayOf(8, 2, 0x6a, 4, 0x1a, 2, 0x10, 2)
        assertNull(decoder.accept(frames(tap, 1).single()))
        val release = byteArrayOf(8, 2, 0x6a, 6, 0x1a, 4, 8, 10, 0x10, 2)
        frames(release, 2, 12).forEach { assertNull(decoder.accept(it)) }
        val scroll = byteArrayOf(8, 2, 0x6a, 9, 0x12, 7, 8, 1, 0x12, 1, 0x61, 0x18, 2)
        assertNull(decoder.accept(frames(scroll, 3).single() + byteArrayOf(0, 0)))
        val broken = frames(tap, 4).single().apply { this[lastIndex] = 0 }
        assertNull(decoder.accept(broken))
        assertEquals(listOf(G2Protocol.InputEvent(0, 2, "system"),
            G2Protocol.InputEvent(10, 2, "system"), G2Protocol.InputEvent(2, null, "text")), events)
    }

    @Test
    fun fragmentedReplyRetainsItsTokenAndRejectsBadChecksum() {
        val response = G2Protocol.Request(G2Protocol.DISPLAY, 101,
            byteArrayOf(0x10, 101, 0x52, 2, 8, 9), flag = 0)
        val parts = G2Protocol.frames(response, 0x41, 12)
        val decoder = G2Protocol.Replies()
        assertNull(decoder.accept(parts[0]))
        assertEquals(G2Protocol.Reply(G2Protocol.DISPLAY, 101, true), decoder.accept(parts[1]))
        val invalid = parts[1].copyOf().apply { this[lastIndex] = 0 }
        assertNull(decoder.accept(parts[0]))
        assertNull(decoder.accept(invalid))
    }

    @Test
    fun updateEncodesTypedCharacterAndContainer() {
        val update = G2Protocol.update(101, "aka", "a")
        assertEquals("080510654a0c08011203616b6120012a0161", update.payload.hex())
    }

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    @Test
    fun brightnessTargetsTheG2SettingsService() {
        val request = G2Protocol.brightness(101, 60)
        assertEquals(0x09, request.service)
        assertEquals("080110651a040a02103c", request.payload.hex())
        assertEquals("0802106522020801", G2Protocol.readBrightness(101).payload.hex())
        val snapshot = byteArrayOf(8, 2, 16, 101, 34, 4, 8, 1, 16, 54)
        val reply = G2Protocol.frames(G2Protocol.Request(0x09, 101, snapshot), 1, 244).single()
        assertEquals(54, G2Protocol.Replies().accept(reply)?.brightness)
    }
}
