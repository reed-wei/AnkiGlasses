package com.example.ankiglasses

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class G2ProtocolTest {
    @Test
    fun textControlsScrollOneBorderedColumnWithoutChangingItsLayout() {
        val layout = LensControlLayout(LensControls.REVIEW.columns)
        val labels = layout.visual.associateWith { "Long label\nwith more text" }
        for (size in LensButtonSize.entries) {
            fun page(focus: Int, names: Map<LensControl, String> = emptyMap()) =
                LensPage.create(layout, size, "Card", "", focusedIndex = focus).withTextControls(layout, names)
            val first = page(0)
            val last = page(layout.visual.lastIndex)
            assertTrue(first.hasSameLayoutAs(last))
            assertEquals("Card", first.center.trim())
            assertTrue(first.buttonTileBounds().isEmpty())
            assertEquals(LensPage.create(layout, size, "Card", "").imageGeometry(LensImageSlot.CARD),
                first.imageGeometry(LensImageSlot.CARD))
            val column = first.cells.last()
            assertEquals(LensFocusBounds(0, LensPage.STATUS_HEIGHT, size.panelWidth, LensPage.HEIGHT - LensPage.STATUS_HEIGHT),
                LensFocusBounds(column.x, column.y, column.width, column.height))
            assertEquals(LensCell.BORDER_WIDTH, column.borderWidth)
            assertEquals(LensPage.PANEL_RADIUS, column.borderRadius)
            fun labelsIn(page: LensPage) = page.cells.last().text.lines().map { it.removePrefix("▶ ").trim() }
            assertEquals(layout.visual.take(8).map { it.label }, labelsIn(first))
            assertEquals(layout.visual.takeLast(8).map { it.label }, labelsIn(last))
            val backwards = page(layout.visual.lastIndex - 1)
            assertTrue(last.hasSameLayoutAs(backwards))
            assertEquals(layout.visual.dropLast(1).takeLast(8).map { it.label }, labelsIn(backwards))
            assertTrue(backwards.cells.last().text.lines().last().startsWith("▶ "))
            assertTrue(column.text.startsWith("▶ "))
            assertTrue(last.cells.last().text.lines().last().startsWith("▶ "))
            assertEquals(labelsIn(page(0, labels)), labelsIn(page(1, labels)))
            assertTrue(page(0, labels).cells.last().text.lines().all { LensTextLayout.noWrapWidth(it) <= column.width - 12 })
        }
    }

    @Test
    fun textModeDeckTableStaysWithinEightTextContainersWithOneCapture() {
        val layout = LensControlLayout(LensControls.DECK.columns)
        val page = LensPage.create(layout, LensButtonSize.MEDIUM, "", "")
            .withDeckTable(listOf("Deck", "New", "Learn", "Due"), listOf(listOf("Example", "1", "2", "3")))
            .withTextControls(layout, emptyMap()).withStatus("Ready")
        assertTrue(page.hasDeckTable)
        assertTrue(page.center.contains("Example"))
        assertEquals(7, page.cells.size)
        assertEquals(page.cells, page.previewCells.mapIndexed { i, cell -> if (i == 0) page.cells[0] else cell })
        val payload = G2Protocol.reviewPage(101, "ak", page).payload.hex()
        assertEquals(1, Regex("5801").findAll(payload).count())
        // Blank receiver at x=180, y=0, width=32, height=64; only it captures events.
        assertTrue(payload.contains("08b4011820204048085207616b696e70757458016201206801"))
        assertTrue(payload.startsWith("080710653a"))
        // The rebuild wrapper declares seven page cells plus the separate input capture.
        val wrapper = payload.substring(10)
        val lengthBytes = if (wrapper.substring(0, 2).toInt(16) >= 128) 4 else 2
        assertTrue(wrapper.substring(lengthBytes).startsWith("0808"))
    }
    @Test
    fun linkSyncMatchesTheCapturedSingleFrameAtDefaultMtu() {
        val request = G2Protocol.linkSync(101)
        assertEquals("aa212a0801018000080e10656a002743", G2Protocol.frames(request, 42, 20).single().hex())
        assertTrue(request.optionalReply)
    }

    @Test
    fun leftTempleMustMatchTheRightTemplesPair() {
        assertTrue(G2TemplePair.matchesLeft("Even G2_123_R_A", "Even G2_123_L_B"))
        assertTrue(!G2TemplePair.matchesLeft("Even G2_123_R_A", "Even G2_456_L_B"))
        assertTrue(!G2TemplePair.matchesLeft("Even G2_123_R_A", "Even G2_123_R_B"))
    }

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
            assertEquals(9, page.controlCells.size)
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
    fun exitRebuildContainsOnlyOneBorderlessTextContainer() {
        val page = LensPage.ready("Exiting")
        assertTrue(page.controlCells.isEmpty())
        assertTrue(LensImageSlot.entries.none { page.imageGeometry(it) != null })
        assertEquals(0, page.cells.single().borderWidth)
        assertEquals("Exiting", page.cells.single().text.trim())
        // Rebuild wrapper starts with count=1, immediately followed by the text container.
        assertTrue(G2Protocol.reviewPage(101, "akx", page).payload.hex()
            .matches(Regex("080710653a[0-9a-f]{2}08011a[0-9a-f]+")))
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
            listOf(LensControl.VOLUME_UP, LensControl.VOLUME_DOWN, LensControl.BRIGHTNESS_UP,
                LensControl.BRIGHTNESS_DOWN, LensControl.EXIT)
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
        assertEquals(listOf(LensControl.UP, LensControl.DOWN, LensControl.VOLUME_UP, LensControl.VOLUME_DOWN,
            LensControl.ZOOM, LensControl.DECKS), layout.columns[1])
        assertEquals(6, layout.moveSlot(5, 1))
        assertEquals(0, layout.moveSlot(11, 1))
        assertEquals(11, layout.moveSlot(0, -1))
        val full = LensControlLayout(List(2) { List(6) { LensControl.SYNC } })
        assertTrue(full.isValidFor(LensControls.REVIEW))
        assertEquals((0..11).toList(), generateSequence(full.firstIndex) { full.moveSlot(it, 1) }.take(12).toList())
        assertTrue(LensControlLayout(listOf(List(25) { LensControl.SYNC })).isValidFor(LensControls.REVIEW))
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
        assertEquals("080110651a060a040802103c", request.payload.hex())
        assertTrue(!request.brightnessRead)
        assertEquals("0802106522020801", G2Protocol.readBrightness(101).payload.hex())
        assertTrue(G2Protocol.readBrightness(101).brightnessRead)
        val snapshot = byteArrayOf(8, 2, 16, 101, 34, 6, 8, 1, 16, 54, 96, 100)
        val reply = G2Protocol.frames(G2Protocol.Request(0x09, 101, snapshot, flag = 1), 1, 244)
            .single().apply { this[1] = 0x14 }
        val settings = G2Protocol.Replies().accept(reply, brightnessToken = 101)
        assertEquals(54, settings?.brightness)
        assertNull(settings?.battery)
        assertNull(G2Protocol.Replies().accept(reply, brightnessToken = 102)?.brightness)
    }
}
