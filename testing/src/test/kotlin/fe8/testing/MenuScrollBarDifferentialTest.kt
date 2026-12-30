package fe8.testing

import fe8.game.RomView
import fe8.game.ui.MenuScrollBar
import fe8.game.ui.MenuScrollBarState
import gba.core.VerifiesPort
import gba.testkit.AllocationMeter
import gba.testkit.ReferenceData
import gba.testkit.WatchTrace
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.block
import gbafe.proc.ProcScripts.end
import gbafe.render.BgHardware
import java.io.File
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/**
 * Differential tests for `IS-5f` ([MenuScrollBar]: `MenuScroll_Init`, `MenuScroll_Loop`,
 * `StartMenuScrollBar`, `PutMenuScrollBarAt`, `UpdateMenuScrollBarConfig`, and
 * `InitMenuScrollBarImg`) against `ram_trace_prologue_unit_list` (`f1275..1530` and
 * `f1586..1637`).
 */
class MenuScrollBarDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val romFile = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
        "baserom.gba",
    )

    @Test
    @VerifiesPort("MenuScroll_Init", "StartMenuScrollBar")
    fun `startMenuScrollBar runs MenuScroll_Init with default OAM2 fields and links parent`() {
        val h = createHarness()
        val bmview = h.engine.start(ProcScript("ProcScr_bmview", listOf(block(), end())), 3)

        val proc = h.scrollBar.startMenuScrollBar(bmview)
        assertSame(h.scrollBar.script, proc.script)
        assertSame(bmview, proc.parent)
        assertEquals("menu_scroll", proc.name)
        assertEquals(4, proc.scrCur)
        assertNotNull(proc.idleCb)

        val st = proc.state as MenuScrollBarState
        assertEquals(0, st.xBase)
        assertEquals(0, st.yBase)
        assertEquals(0, st.numSegments)
        assertEquals(0, st.currentSegment)
        assertEquals(0, st.prevSegment)
        assertEquals(0, st.numTotalRows)
        assertEquals(0, st.numVisibleRows)
        assertEquals(0x390, st.oam2Chr)
        assertEquals(0x1000, st.oam2Pal)
        assertEquals(0, st.topArrowFrameIdx)
        assertEquals(0, st.bottomArrowFrameIdx)

        // Mutate every field and verify MenuScroll_Init resets all of them cleanly.
        st.xBase = 224
        st.yBase = 64
        st.numSegments = 10
        st.currentSegment = 3
        st.prevSegment = 2
        st.numTotalRows = 12
        st.numVisibleRows = 6
        st.oam2Chr = 0x10
        st.oam2Pal = 0x2000
        st.topArrowFrameIdx = 7
        st.bottomArrowFrameIdx = 9

        h.scrollBar.menuScrollInit(proc)
        assertEquals(0, st.xBase)
        assertEquals(0, st.yBase)
        assertEquals(0, st.numSegments)
        assertEquals(0, st.currentSegment)
        assertEquals(0, st.prevSegment)
        assertEquals(0, st.numTotalRows)
        assertEquals(0, st.numVisibleRows)
        assertEquals(0x390, st.oam2Chr)
        assertEquals(0x1000, st.oam2Pal)
        assertEquals(0, st.topArrowFrameIdx)
        assertEquals(0, st.bottomArrowFrameIdx)

        // parent = null starts ProcScr_menu_scroll on PROC_TREE_VSYNC (0).
        h.engine.end(proc)
        val rootProc = h.scrollBar.startMenuScrollBar(null)
        assertNull(rootProc.parent)
        assertEquals(0, rootProc.rootIndex)
    }

    @Test
    @VerifiesPort("PutMenuScrollBarAt", "UpdateMenuScrollBarConfig", "InitMenuScrollBarImg")
    fun `setup helpers configure proc fields, OBJ VRAM 0x06017200, and OBJ palette 1`() {
        val h = createHarness()
        val vr1290 = h.run.region("f01290", "vram")
        val pal1290 = h.run.region("f01290", "pal")
        val vr1605 = h.run.region("f01605", "vram")
        val pal1605 = h.run.region("f01605", "pal")

        // Helpers are safe no-ops when ProcScr_menu_scroll is not active.
        h.scrollBar.putMenuScrollBarAt(224, 64)
        h.scrollBar.updateMenuScrollBarConfig(10, 0, 2, 6)

        val bmview = h.engine.start(ProcScript("ProcScr_bmview", listOf(block(), end())), 3)
        val proc = h.scrollBar.startMenuScrollBar(bmview)
        val st = proc.state as MenuScrollBarState

        // Pre-seed non-default OAM2 fields so InitMenuScrollBarImg(0x7200, 1) must update them.
        st.oam2Chr = 0x123
        st.oam2Pal = 0x4000

        h.scrollBar.putMenuScrollBarAt(224, 64)
        h.scrollBar.updateMenuScrollBarConfig(10, 0, 2, 6)
        h.scrollBar.initMenuScrollBarImg(0x7200, 1)

        // Compare against ProcScr_menu_scroll state in procs watch at f1275, f1290, f1586, f1605.
        val procs = h.run.watch("procs")
        for (frame in listOf(1275, 1290, 1586, 1605)) {
            assertScrollProcMatchesTrace(procs, frame, proc)
        }

        // Verify Img_MenuScrollBar decompressed into OBJ VRAM at 0x06017200..0x06017400.
        assertArrayEquals(
            vr1290.copyOfRange(0x17200, 0x17400),
            h.hw.vram.copyOfRange(0x17200, 0x17400),
            "OBJ VRAM 0x06017200 vs f1290",
        )
        assertArrayEquals(
            vr1605.copyOfRange(0x17200, 0x17400),
            h.hw.vram.copyOfRange(0x17200, 0x17400),
            "OBJ VRAM 0x06017200 vs f1605",
        )

        // Verify Pal_MenuScrollBar loaded into OBJ palette bank 1 (gPaletteBuffer[0x110..0x11F]).
        assertTrue(h.hw.modifiedPalette, "InitMenuScrollBarImg enables palette sync")
        for (c in 0 until 16) {
            val idx = 0x110 + c
            assertEquals(
                u16(pal1290, idx * 2),
                h.hw.palette[idx].toInt() and 0xFFFF,
                "OBJ pal 1[$c] vs f1290",
            )
            assertEquals(
                u16(pal1605, idx * 2),
                h.hw.palette[idx].toInt() and 0xFFFF,
                "OBJ pal 1[$c] vs f1605",
            )
        }
    }

    @Test
    @VerifiesPort("MenuScroll_Loop")
    @Tag("serial")
    fun `menuScrollLoop across active windows returns early with zero OAM and zero alloc`() {
        val h = createHarness()
        val procs = h.run.watch("procs")
        val oam = h.run.watch("oam")
        val pal = h.run.watch("pal")

        val bmview = h.engine.start(ProcScript("ProcScr_bmview", listOf(block(), end())), 3)
        val proc = h.scrollBar.startMenuScrollBar(bmview)
        h.scrollBar.putMenuScrollBarAt(224, 64)
        h.scrollBar.updateMenuScrollBarConfig(10, 0, 2, 6)
        h.scrollBar.initMenuScrollBarImg(0x7200, 1)

        // Step through both active windows (f1275..1530 and f1586..1637), mirroring
        // UnitListScreenSprites_Main calling UpdateMenuScrollBarConfig every frame.
        for (window in listOf(1275..1530, 1586..1637)) {
            for (frame in window) {
                h.scrollBar.updateMenuScrollBarConfig(10, 0, 2, 6)
                h.engine.run(bmview)
                assertScrollProcMatchesTrace(procs, frame, proc)

                // Reference OAM emits zero menu scroll bar sprites (chr 0x390..0x39F, pal 1).
                for (obj in 0 until 128) {
                    val a0 = oam.u16(frame, obj * 8)
                    val a2 = oam.u16(frame, obj * 8 + 4)
                    if (((a0 shr 8) and 3) == 2) continue
                    val chr = a2 and 0x3FF
                    val objPal = (a2 ushr 12) and 0xF
                    assertTrue(
                        !(chr in 0x390..0x39F && objPal == 1),
                        "f$frame OAM[$obj] unexpectedly used MenuScrollBar tile chr=$chr",
                    )
                }

                // OBJ palette bank 1 matches Pal_MenuScrollBar once VBlank palette sync lands
                // (f1279..1530 and f1590..1637; f1275..1278 and f1586..1589 precede sync).
                if (frame >= 1279 && frame <= 1530 || frame >= 1590) {
                    for (c in 0 until 16) {
                        val idx = 0x110 + c
                        assertEquals(
                            pal.u16(frame, idx * 2),
                            h.hw.palette[idx].toInt() and 0xFFFF,
                            "f$frame OBJ pal 1[$c]",
                        )
                    }
                }
            }
        }

        // Zero heap allocations per frame in MenuScroll_Loop.
        if (AllocationMeter.supported) {
            val bytes = AllocationMeter.measureMin(warmup = 200, iterations = 1000) {
                h.scrollBar.menuScrollLoop(proc)
            }
            assertEquals(0L, bytes, "MenuScroll_Loop allocated heap bytes")
        }
    }

    private fun assertScrollProcMatchesTrace(
        procs: WatchTrace,
        frame: Int,
        proc: Proc,
    ) {
        val traceBytes = procs.step(frame)
        var foundOff = -1
        for (slot in 0 until 64) {
            val off = slot * PROC_BYTES
            if (u32(traceBytes, off) == ADDR_PROC_SCR_MENU_SCROLL) {
                foundOff = off
                break
            }
        }
        assertTrue(foundOff >= 0, "ProcScr_menu_scroll missing in trace at f$frame")

        val scrCurOffset = u32(traceBytes, foundOff + 0x04) - ADDR_PROC_SCR_MENU_SCROLL
        assertEquals(scrCurOffset / 8, proc.scrCur, "f$frame scrCur")

        val st = proc.state as MenuScrollBarState
        assertEquals(u16(traceBytes, foundOff + 0x2A), st.xBase, "f$frame xBase")
        assertEquals(u8(traceBytes, foundOff + 0x2C), st.yBase, "f$frame yBase")
        assertEquals(u8(traceBytes, foundOff + 0x2D), st.numSegments, "f$frame numSegments")
        assertEquals(u16(traceBytes, foundOff + 0x2E), st.currentSegment, "f$frame currentSegment")
        assertEquals(u16(traceBytes, foundOff + 0x30), st.prevSegment, "f$frame prevSegment")
        assertEquals(u16(traceBytes, foundOff + 0x32), st.numTotalRows, "f$frame numTotalRows")
        assertEquals(u8(traceBytes, foundOff + 0x34), st.numVisibleRows, "f$frame numVisibleRows")
        assertEquals(u16(traceBytes, foundOff + 0x36), st.oam2Chr, "f$frame oam2Chr")
        assertEquals(u16(traceBytes, foundOff + 0x38), st.oam2Pal, "f$frame oam2Pal")
        assertEquals(u8(traceBytes, foundOff + 0x3A), st.topArrowFrameIdx, "f$frame topArrowIdx")
        assertEquals(
            u8(traceBytes, foundOff + 0x3B),
            st.bottomArrowFrameIdx,
            "f$frame bottomArrowIdx",
        )
    }

    private fun createHarness(): Harness {
        assumeTrue(ref.available, "mGBA reference data not present (run tools/setup.sh)")
        assumeTrue(romFile.isFile, "baserom.gba not present")
        val run = ref.run(RUN)
        for (watchName in listOf("procs", "oam", "pal")) {
            assumeTrue(run.hasWatch(watchName), "$RUN has no $watchName watch")
        }
        return Harness(run, romFile.readBytes())
    }

    private class Harness(
        val run: ReferenceData.Run,
        romBytes: ByteArray,
    ) {
        val rom = RomView.ofRom(romBytes)
        val engine = ProcEngine()
        val hw = BgHardware()
        val scrollBar = MenuScrollBar(engine, rom, hw)
    }

    private companion object {
        const val RUN = "ram_trace_prologue_unit_list"
        const val PROC_BYTES = 108
        const val ADDR_PROC_SCR_MENU_SCROLL = 0x08A18808

        fun u8(b: ByteArray, off: Int): Int = b[off].toInt() and 0xFF
        fun u16(b: ByteArray, off: Int): Int = u8(b, off) or (u8(b, off + 1) shl 8)
        fun u32(b: ByteArray, off: Int): Int = u16(b, off) or (u16(b, off + 2) shl 16)
    }
}
