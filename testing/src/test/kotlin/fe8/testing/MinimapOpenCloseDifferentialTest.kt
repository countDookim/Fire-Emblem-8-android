package fe8.testing

import fe8.game.RomView
import fe8.game.minimap.MinimapAnim
import fe8.game.minimap.MinimapScreen
import fe8.game.minimap.MinimapState
import gba.core.VerifiesPort
import gba.testkit.ReferenceData
import gbafe.proc.ProcEngine
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.end
import gbafe.proc.ProcScripts.repeat
import gbafe.render.BgHardware
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Differential tests for `IS-9c` (`sub_80131D0`, `sub_80131F0`, `InitMinimapWindowBuffers`,
 * `Minimap_OnHBlank`, `Minimap_InitOpenAnim`, `Minimap_OpenAnim`, `Minimap_InitCloseAnim`,
 * `Minimap_CloseAnim`) against `ram_trace_prologue_minimap` and `ram_trace_ch6_minimap`.
 */
class MinimapOpenCloseDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val romFile = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
        "baserom.gba",
    )

    private class Harness(romBytes: ByteArray) {
        val rom = RomView.ofRom(romBytes)
        val engine = ProcEngine()
        val hw = BgHardware()
        val state = MinimapState()
        val sfx = mutableListOf<Int>()
        val anim = MinimapAnim(engine, rom, hw, state) { sfx += it }
        val dummyScript = ProcScript("DummyMinimap", listOf(repeat { }, end()))
    }

    private fun createHarness(): Harness {
        assumeTrue(ref.available && romFile.isFile, "ROM / mGBA reference data not present")
        return Harness(romFile.readBytes())
    }

    private fun i16(bytes: ByteArray, off: Int): Short =
        ((bytes[off].toInt() and 0xFF) or ((bytes[off + 1].toInt() and 0xFF) shl 8)).toShort()

    @Test
    @VerifiesPort("sub_80131D0")
    fun `clearWindowBounds fills 160 scanlines with 240 and -1`() {
        val h = createHarness()
        val buf = ShortArray(320) { 42 }
        h.anim.clearWindowBounds(buf)
        for (y in 0 until 160) {
            assertEquals(240.toShort(), buf[y * 2])
            assertEquals((-1).toShort(), buf[y * 2 + 1])
        }
    }

    @Test
    @VerifiesPort("sub_80131F0")
    fun `rasterizeEdge records clamped min and max X per scanline`() {
        val h = createHarness()
        val buf = ShortArray(320)
        h.anim.clearWindowBounds(buf)
        h.anim.rasterizeEdge(buf, 10, 20, 50, 60)
        assertEquals(10.toShort(), buf[20 * 2])
        assertEquals(10.toShort(), buf[20 * 2 + 1])
        assertEquals(49.toShort(), buf[59 * 2])
        assertEquals(49.toShort(), buf[59 * 2 + 1])
    }

    @Test
    @VerifiesPort("InitMinimapWindowBuffers")
    fun `swapWindowBuffers exchanges front and back buffer indices`() {
        val h = createHarness()
        h.state.frontWinBufIdx = 1
        h.state.backWinBufIdx = 0
        h.anim.swapWindowBuffers()
        assertEquals(0, h.state.frontWinBufIdx)
        assertEquals(1, h.state.backWinBufIdx)
    }

    @Test
    @VerifiesPort("Minimap_OnHBlank")
    fun `onHBlank writes WIN0H from displayed buffer and flips on vcount 160`() {
        val h = createHarness()
        val io = ByteArray(0x60)
        h.state.frontWinBufIdx = 0
        h.state.displayedWinBufIdx = 1
        h.state.winBuf[1][22] = 12
        h.state.winBuf[1][23] = 200
        h.anim.onHBlank(10, io)
        assertEquals(200, io[0x40].toInt() and 0xFF)
        assertEquals(12, io[0x41].toInt() and 0xFF)

        h.state.winBuf[0][0] = 30
        h.state.winBuf[0][1] = 180
        h.anim.onHBlank(160, io)
        assertEquals(0, h.state.displayedWinBufIdx)
        assertEquals(180, io[0x40].toInt() and 0xFF)
        assertEquals(30, io[0x41].toInt() and 0xFF)

        // Scanline 159 -> nextLine 160 (VBlank) must return without OOB or modifying WIN0H.
        h.anim.onHBlank(159, io)
        assertEquals(0, h.state.displayedWinBufIdx)
        assertEquals(180, io[0x40].toInt() and 0xFF)
        assertEquals(30, io[0x41].toInt() and 0xFF)
    }

    @Test
    @VerifiesPort("Minimap_InitOpenAnim")
    fun `initOpenAnim configures WIN0, blend, and primary HBlank handler`() {
        val h = createHarness()
        val proc = h.engine.start(h.dummyScript, 3)
        h.state.animClock = 9
        h.anim.initOpenAnim(proc)
        assertEquals(0, h.state.animClock)
        assertEquals(1, h.state.frontWinBufIdx)
        assertEquals(0, h.state.backWinBufIdx)
        assertSame(h.anim, h.hw.hblank.primary)
        assertEquals(3, (h.hw.lcd.bldcnt ushr 6) and 3)
    }

    @Test
    @VerifiesPort("Minimap_OpenAnim")
    fun `openAnim matches gMinimapWinBuf against prologue reference`() {
        val h = createHarness()
        val proc = h.engine.start(h.dummyScript, 3)
        val exitEwram = ref.run("ram_trace_prologue_minimap")
            .region("call_InitMinimapWindowBuffers_10_exit", "ewram")
        h.state.xRegionRadius = 15 * 2
        h.state.yRegionRadius = 10 * 2
        h.anim.initOpenAnim(proc)
        repeat(10) {
            h.anim.openAnim(proc)
        }
        assertEquals(10, h.state.animClock)
        val front = h.state.winBuf[h.state.frontWinBufIdx]
        val bufAddr = if (h.state.frontWinBufIdx == 0) 0x0000 else 0x0280
        for (y in 0 until 160) {
            assertEquals(i16(exitEwram, bufAddr + y * 4), front[y * 2], "line $y left")
            assertEquals(i16(exitEwram, bufAddr + y * 4 + 2), front[y * 2 + 1], "line $y right")
        }
    }

    @Test
    @VerifiesPort("Minimap_InitCloseAnim")
    fun `initCloseAnim plays close SFX and resets clock and blend`() {
        val h = createHarness()
        val proc = h.engine.start(h.dummyScript, 3)
        h.state.animClock = 12
        h.anim.initCloseAnim(proc)
        assertEquals(listOf(MinimapScreen.SONG_MINIMAP_CLOSE), h.sfx)
        assertEquals(0, h.state.animClock)
        assertEquals(4, h.hw.lcd.blendY and 0x1F)
    }

    @Test
    @VerifiesPort("Minimap_CloseAnim")
    fun `closeAnim steps blendY down and breaks proc after frame 16`() {
        val h = createHarness()
        val proc = h.engine.start(h.dummyScript, 3)
        h.state.xRegionRadius = 15 * 2
        h.state.yRegionRadius = 10 * 2
        h.anim.initCloseAnim(proc)
        repeat(17) {
            h.anim.closeAnim(proc)
        }
        assertEquals(17, h.state.animClock)
        assertEquals(0, h.hw.lcd.blendY and 0x1F)
        assertTrue(proc.scrCur > 0)
    }
}
