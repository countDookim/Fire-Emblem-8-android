package fe8.testing

import fe8.data.RangeSquaresArt
import fe8.data.RangeTint
import fe8.domain.map.ReachSquare
import fe8.domain.map.ReachTiles
import fe8.game.RomView
import fe8.game.bm.BmMap
import fe8.game.bm.BmMapRender
import fe8.game.bm.BmSt
import fe8.game.bm.ChapterData
import fe8.game.bm.RangeSquaresProc
import fe8.ui.backend.BgRangeSquaresCanvas
import fe8.ui.map.RangeShading
import fe8.ui.map.RangeSquaresCanvas
import fe8.ui.map.RangeSquaresView
import gba.testkit.AllocationMeter
import gbafe.proc.ProcEngine
import gbafe.render.BgHardware
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.io.File

/**
 * The range squares where no capture goes: their colourings, squares shown again while up,
 * tiles scrolling into view and taking them down. `RangeSquaresDifferentialTest` holds the
 * frames against mGBA.
 */
class RangeSquaresViewTest {
    /** Pictures numbered by their first byte: 1 to 6 growing, 7 grown. */
    private val art = RangeSquaresArt(
        opening = List(6) { byteArrayOf((it + 1).toByte()) },
        grown = byteArrayOf(7),
        moveCycle = ShortArray(48) { (100 + it).toShort() },
        attackCycle = ShortArray(48) { (200 + it).toShort() },
        staffCycle = ShortArray(48) { (300 + it).toShort() },
    )

    /** Walking reach in column 0, striking reach in columns 0 and 1. */
    private val tiles = object : ReachTiles {
        override fun canWalkTo(x: Int, y: Int): Boolean = x == 0
        override fun canStrike(x: Int, y: Int): Boolean = x == 0 || x == 1
    }

    /** Records what the view asks of its layer. */
    private class Canvas : RangeSquaresCanvas {
        val calls = ArrayList<String>()
        val cells = HashMap<Pair<Int, Int>, ReachSquare>()

        fun take(): List<String> = calls.toList().also { calls.clear() }

        override fun open() {
            calls += "open"
        }

        override fun setPicture(picture: ByteArray) {
            calls += "picture ${picture[0]}"
        }

        override fun setStillPicture(picture: ByteArray) {
            calls += "still ${picture[0]}"
        }

        override fun drawSquare(column: Int, row: Int, square: ReachSquare) {
            cells[column to row] = square
        }

        override fun present() {
            calls += "present"
        }

        override fun setColors(square: ReachSquare, cycle: ShortArray, offset: Int) {
            calls += "$square ${cycle[offset]}"
        }

        override fun clear() {
            calls += "clear"
        }

        override fun close() {
            calls += "close"
        }
    }

    private val canvas = Canvas()
    private var clock = 0
    private val view = RangeSquaresView(lazyOf(art), tiles, canvas, { clock })

    @Test
    fun `squares open over the window and grow one picture per frame`() {
        view.show(RangeShading(walk = true), column = -1, row = 3)
        assertEquals(listOf("still 7", "open", "present"), canvas.take())
        assertEquals(15 * 10, canvas.cells.size)
        assertEquals(ReachSquare.NONE, canvas.cells[0 to 0], "map column -1")
        assertEquals(ReachSquare.WALK, canvas.cells[1 to 0], "both reaches show as walking")
        assertEquals(ReachSquare.STRIKE, canvas.cells[2 to 9])
        for (picture in 1..6) {
            assertTrue(view.isOpening, "before picture $picture")
            view.update()
            assertEquals(listOf("WALK 100", "picture $picture"), canvas.take())
        }
        assertTrue(view.isOpening, "the frame the last picture shows on")
        view.update()
        assertFalse(view.isOpening)
        view.update()
        assertEquals(listOf("WALK 100", "WALK 100"), canvas.take())
    }

    @Test
    fun `colours move two along every four frames and wrap after sixteen steps`() {
        view.show(RangeShading(walk = true, strike = RangeTint.ATTACK), 0, 0)
        repeat(7) { view.update() }
        canvas.take()
        for ((frame, offset) in listOf(3 to 0, 4 to 2, 7 to 2, 63 to 30, 64 to 0)) {
            clock = frame
            view.update()
            val expected = listOf("WALK ${100 + offset}", "STRIKE ${200 + offset}")
            assertEquals(expected, canvas.take(), "frame $frame")
        }
    }

    @Test
    fun `squares shown again are grown and keep their colouring`() {
        view.show(RangeShading(walk = true), 0, 0)
        view.update()
        canvas.take()
        view.show(RangeShading(walk = false, strike = RangeTint.STAFF), 0, 0)
        assertEquals(listOf("picture 7", "still 7", "open", "present"), canvas.take())
        assertEquals(RangeShading(walk = true), view.shading)
        assertEquals(1, view.openingFrame, "the growing goes on")
    }

    @Test
    fun `only squares in the movement colours are wiped when taken down`() {
        val wiped = listOf(
            RangeShading(walk = true) to true,
            RangeShading(walk = true, strike = RangeTint.ATTACK) to true,
            RangeShading(walk = false, strike = RangeTint.MOVE) to true,
            RangeShading(walk = false, strike = RangeTint.ATTACK) to false,
            RangeShading(walk = false, strike = RangeTint.STAFF) to false,
        )
        for ((shading, isWiped) in wiped) {
            view.show(shading, 0, 0)
            canvas.take()
            view.hide()
            val expected = if (isWiped) listOf("clear", "close") else listOf("close")
            assertEquals(expected, canvas.take(), "$shading")
            assertNull(view.shading)
            view.update()
            view.hide()
            assertEquals(emptyList<String>(), canvas.take(), "nothing once down")
        }
    }

    @Test
    fun `the legacy callers' bits pick the colouring`() {
        assertEquals(RangeShading(walk = true), RangeSquaresProc.shadingOf(1))
        assertEquals(RangeShading(false, RangeTint.ATTACK), RangeSquaresProc.shadingOf(2))
        assertEquals(RangeShading(true, RangeTint.ATTACK), RangeSquaresProc.shadingOf(3))
        assertEquals(RangeShading(false, RangeTint.STAFF), RangeSquaresProc.shadingOf(4))
        assertEquals(RangeShading(true, RangeTint.STAFF), RangeSquaresProc.shadingOf(5))
        assertEquals(RangeShading(false, RangeTint.MOVE), RangeSquaresProc.shadingOf(0x10))
    }

    @Test
    fun `a strike square over a drawn one takes the still picture`() {
        val hardware = BgHardware()
        val layer = hardware.mapBuffer(2)
        val layered = BgRangeSquaresCanvas(hardware)
        fun cell() = listOf(0, 1, 0x20, 0x21).map { layer[0x42 + it].toInt() }
        layered.drawSquare(1, 1, ReachSquare.STRIKE)
        assertEquals(listOf(0x5280, 0x5281, 0x5282, 0x5283), cell())
        layered.drawSquare(1, 1, ReachSquare.STRIKE)
        assertEquals(listOf(0x5284, 0x5285, 0x5286, 0x5287), cell())
        layered.drawSquare(1, 1, ReachSquare.WALK)
        assertEquals(listOf(0x4280, 0x4281, 0x4282, 0x4283), cell())
        layered.drawSquare(1, 1, ReachSquare.NONE)
        assertEquals(listOf(0, 0, 0, 0), cell())
    }

    @Test
    fun `tiles scrolling into view get their squares while the squares show`() {
        val romFile = File(
            System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
            "baserom.gba",
        )
        assumeTrue(romFile.isFile, "ROM not present (run tools/setup.sh)")
        val rom = RomView.ofRom(romFile.readBytes())
        val bm = BmSt()
        val map = BmMap(rom, ChapterData(rom), bm).also { it.initChapterMap(0) }
        val hardware = BgHardware()
        val render = BmMapRender(bm, map, hardware)
        val engine = ProcEngine()
        val squares = RangeSquaresProc(engine, bm, map, hardware, rom, render)
        map.bmMapFill(map.movement, -1)
        map.bmMapFill(map.range, 0)
        // Column 15 is just off the 15 tile window; rows 2 and 3 are reached on it.
        map.movement[2, 15] = 1
        map.range[3, 15] = 1

        squares.show(RangeSquaresProc.LIMITVIEW_BLUE or RangeSquaresProc.LIMITVIEW_RED)
        val layer = hardware.mapBuffer(2)
        fun entry(row: Int) = layer[row * 0x40 + 15 * 2].toInt()
        assertEquals(0, entry(2), "not in the window yet")
        render.renderBmMapColumn(15)
        assertEquals(0x4280, entry(2))
        assertEquals(0x5280, entry(3))
        assertEquals(0, entry(4))

        squares.hide()
        render.renderBmMapColumn(15)
        assertTrue(layer.all { it.toInt() == 0 }, "nothing is drawn once hidden")
    }

    @Test
    @Tag("serial")
    fun `a frame of squares and a scrolled tile allocate nothing`() {
        if (!AllocationMeter.supported) return
        val onLayers = RangeSquaresView(
            lazyOf(art), tiles, BgRangeSquaresCanvas(BgHardware()), { clock },
        )
        onLayers.show(RangeShading(walk = true, strike = RangeTint.ATTACK), 0, 0)
        val bytes = AllocationMeter.measureMin(warmup = 200, iterations = 10) {
            repeat(64) {
                clock++
                onLayers.update()
                onLayers.drawTile(it and 3, 0, 0, 0)
            }
        }
        assertEquals(0L, bytes)
    }
}
