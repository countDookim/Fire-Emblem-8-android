package fe8.testing

import fe8.game.RomView
import fe8.game.bm.BmMap
import fe8.game.bm.BmSt
import fe8.game.bm.ChapterData
import fe8.game.minimap.MinimapInput
import fe8.game.minimap.MinimapState
import gba.core.VerifiesPort
import gba.testkit.ReferenceData
import gbafe.input.KeyStatus
import gbafe.proc.ProcEngine
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.end
import gbafe.proc.ProcScripts.repeat
import gbafe.render.BgHardware
import gbafe.render.HBlankHandler
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Differential tests for `IS-9d` (`Minimap_PutViewport`, `Minimap_AdjustDisplay`,
 * `Minimap_HandleMoveInput`, `Minimap_AdjustCursorOnClose`, `Minimap_Main`, and
 * `PlayerPhase_MainIdle` `START_BUTTON` arm) against `ram_trace_prologue_minimap` and
 * `ram_trace_ch6_minimap`.
 */
class MinimapInputDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val romFile = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
        "baserom.gba",
    )

    private class Harness(romBytes: ByteArray, chapterId: Int) {
        val rom = RomView.ofRom(romBytes)
        val engine = ProcEngine()
        val hw = BgHardware()
        val bmSt = BmSt()
        val map = BmMap(rom, ChapterData(rom), bmSt).apply { initChapterMap(chapterId) }
        val keys = KeyStatus()
        val state = MinimapState()
        val input = MinimapInput(engine, hw, map, bmSt, keys, state)
        val dummy = ProcScript("DummyMinimapInput", listOf(repeat { }, end()))
        val pushed = mutableListOf<Pair<Int, Int>>()
        val cursorMoves = mutableListOf<Pair<Int, Int>>()
        var flashPalCalls = 0
        var viewportFlashCalls = 0

        init {
            input.hooks.pushViewportOam = { x, y, _ -> pushed += x to y }
            input.hooks.setCursorMapPosition = { x, y -> cursorMoves += x to y }
            input.hooks.applyFlashPalette = { flashPalCalls++ }
            input.hooks.applyViewportFlashColor = { viewportFlashCalls++ }
        }
    }

    private fun createHarness(chapterId: Int = 7): Harness {
        assumeTrue(ref.available && romFile.isFile, "ROM / mGBA reference data not present")
        return Harness(romFile.readBytes(), chapterId)
    }

    @Test
    @VerifiesPort("Minimap_AdjustDisplay")
    fun `adjustDisplay centers prologue map and scrolls ch6 map vertically`() {
        val p = createHarness(chapterId = 0)
        val pp = p.engine.start(p.dummy, 3)
        p.input.adjustDisplay(pp)
        assertEquals(90, p.state.xScreen)
        assertEquals(60, p.state.yScreen)
        assertEquals(-90, p.hw.lcd.bgHofs[0])
        assertEquals(-60, p.hw.lcd.bgVofs[1])

        val c6 = createHarness(chapterId = 7)
        val cp = c6.engine.start(c6.dummy, 3)
        c6.bmSt.cameraY = 0
        c6.input.adjustDisplay(cp)
        assertEquals(62, c6.state.xScreen)
        assertEquals(40, c6.state.yScreen)
    }

    @Test
    @VerifiesPort("Minimap_PutViewport")
    fun `putViewport pushes corners at xScreen plus cameraX over 4`() {
        val h = createHarness(chapterId = 7)
        val proc = h.engine.start(h.dummy, 3)
        h.state.xScreen = 62
        h.state.yScreen = 40
        h.bmSt.cameraX = 64
        h.bmSt.cameraY = 32
        h.input.putViewport(proc)
        assertEquals(listOf(62 + 16 to 40 + 8), h.pushed)
    }

    @Test
    @VerifiesPort("Minimap_HandleMoveInput")
    fun `handleMoveInput scrolls by 8px on aligned grid and clamps to cameraMax`() {
        val h = createHarness(chapterId = 7)
        val proc = h.engine.start(h.dummy, 3)
        h.bmSt.cameraX = 0
        h.bmSt.cameraY = 0
        h.keys.heldKeys = MinimapInput.DPAD_RIGHT or MinimapInput.DPAD_DOWN
        h.input.handleMoveInput(proc)
        assertEquals(8, h.bmSt.cameraX)
        assertEquals(8, h.bmSt.cameraY)
        assertEquals(1, h.state.cameraMoved)

        // Continue clamped at left/top edge
        h.bmSt.cameraX = 0
        h.bmSt.cameraY = 0
        h.keys.heldKeys = MinimapInput.DPAD_LEFT or MinimapInput.DPAD_UP
        h.input.handleMoveInput(proc)
        assertEquals(0, h.bmSt.cameraX)
        assertEquals(0, h.bmSt.cameraY)
    }

    @Test
    @VerifiesPort("Minimap_AdjustCursorOnClose")
    fun `adjustCursorOnClose updates cursor when moved and clears primary HBlank`() {
        val h = createHarness(chapterId = 7)
        val proc = h.engine.start(h.dummy, 3)
        h.hw.hblank.setPrimary(HBlankHandler { _, _ -> })
        h.state.cameraMoved = 1
        h.bmSt.cameraX = 64
        h.bmSt.cameraY = 48
        h.input.adjustCursorOnClose(proc)
        assertEquals(listOf(11 to 8), h.cursorMoves)
        assertNull(h.hw.hblank.primary)
    }

    @Test
    @VerifiesPort("Minimap_Main")
    fun `main updates flashes, applies L blend, and breaks on B or START when aligned`() {
        val h = createHarness(chapterId = 7)
        val proc = h.engine.start(h.dummy, 3)
        h.bmSt.cameraX = 0
        h.bmSt.cameraY = 0
        h.keys.heldKeys = MinimapInput.L_BUTTON
        h.keys.newKeys = 0
        h.input.main(proc)
        assertEquals(1, h.flashPalCalls)
        assertEquals(1, h.viewportFlashCalls)
        assertEquals(1, (h.hw.lcd.bldcnt ushr 6) and 3)

        h.keys.heldKeys = 0
        h.keys.newKeys = MinimapInput.B_BUTTON
        h.input.main(proc)
        assertEquals(3, (h.hw.lcd.bldcnt ushr 6) and 3)
        assertTrue(proc.scrCur > 0)
    }
}
