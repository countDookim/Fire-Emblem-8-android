package fe8.testing

import fe8.game.RomView
import fe8.game.statscreen.StatScreenChrome
import fe8.game.statscreen.StatScreenPageNameState
import fe8.game.statscreen.StatScreenState
import gba.core.VerifiesPort
import gba.testkit.GbaMem
import gba.testkit.ReferenceData
import gba.testkit.WatchTrace
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.block
import gbafe.proc.ProcScripts.repeat
import gbafe.proc.ProcScripts.startChild
import gbafe.render.BgHardware
import gbafe.render.OamBuffer
import gbafe.render.SpriteLayers
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Differential tests for `IS-1h` ([StatScreenPageNameState] and [StatScreenChrome]) against
 * `ram_trace_prologue_statscreen` (`IS-cap1`), covering:
 * - Eirika / Seth (`f1333..1997`): initial Page 0 display, page slides `0 -> 1 -> 2 -> 1 -> 0`
 *   (Eirika) and `0 -> 1 -> 0` (Seth), unit slides `Eirika <-> Seth` (`yDispOff` in `-60..60`),
 *   and HelpBox pause spans (`f1565..1775` and `f1825..1955`).
 * - Enemy Soldier 1 (`f2094..2147`): initial Page 0 display and page slide `0 -> 1`.
 *
 * `gProcScr_SSPageNameCtrl` remains `Transcribed` (command indices and proc fields are verified
 * against the `procs` watch here and in [StatScreenInventoryTest]).
 */
class StatScreenPageNameDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val romFile = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
        "baserom.gba",
    )

    private class Harness(romBytes: ByteArray) {
        val rom = RomView.ofRom(romBytes)
        val engine = ProcEngine()
        val hardware = BgHardware()
        val oam = OamBuffer()
        val layers = SpriteLayers()
        val state = StatScreenState()
        var clock: Int = 0

        val chrome = StatScreenChrome(
            engine = engine,
            rom = rom,
            hardware = hardware,
            oam = oam,
            layers = layers,
            state = state,
            gameClock = { clock },
        )

        fun pushLayer4ToOam(): List<Triple<Int, Int, Int>> {
            val startIdx = oam.hiPut / 4
            layers.pushLayerObjects(StatScreenChrome.LAYER_PAGE_NAME) { entry ->
                oam.putHi(entry.oam1, entry.oam0, entry.obj!!.data, entry.oam2)
            }
            val endIdx = oam.hiPut / 4
            val entries = ArrayList<Triple<Int, Int, Int>>(endIdx - startIdx)
            for (idx in startIdx until endIdx) {
                val base = idx * 4
                entries.add(
                    Triple(
                        oam.buffer[base].toInt() and 0xFFFF,
                        oam.buffer[base + 1].toInt() and 0xFFFF,
                        oam.buffer[base + 2].toInt() and 0xFFFF,
                    ),
                )
            }
            return entries
        }
    }

    private fun openContext(): Triple<ReferenceData.Run, Map<Int, String>, ByteArray> {
        assumeTrue(
            ref.available && romFile.isFile,
            "ROM / mGBA reference data not present (run tools/setup.sh)",
        )
        val names = ProcArrayDump.romNames()
        assumeTrue(names.isNotEmpty(), "decomp nm file not present")
        val run = ref.run(RUN)
        assumeTrue(
            run.hasWatch("procs") &&
                run.hasWatch("statscreen") &&
                run.hasWatch("oam") &&
                run.hasWatch("pal"),
            "$RUN lacks required watches",
        )
        return Triple(run, names, romFile.readBytes())
    }

    @Test
    @VerifiesPort("PageNameCtrl_OnInit")
    fun `pageNameCtrlOnInit sets affine slot 8 to identity and initializes pageNum`() {
        val (run, names, romBytes) = openContext()
        val procsWatch = run.watch("procs")
        val ssWatch = run.watch("statscreen")

        val initDumps = listOf(
            Triple(1333, "r01333", 0),
            Triple(2094, "r02094", 0),
        )
        for ((frame, dumpName, expectedPage) in initDumps) {
            val h = Harness(romBytes)
            // Dirty affine slot 8 and proc state before calling OnInit.
            h.oam.setObjAffine(StatScreenChrome.AFFINE_SLOT, 0x123, 0x456, 0x789, 0x321)
            h.state.page = ssWatch.u8(frame, SS_PAGE)
            assertEquals(expectedPage, h.state.page, "trace page at f$frame")

            val proc = h.engine.start(ProcScript("Dummy", listOf(block())), 3)
            val ps = StatScreenPageNameState().apply { pageNum = 99 }
            proc.state = ps

            h.chrome.pageNameCtrlOnInit(proc)

            assertEquals(expectedPage, ps.pageNum, "pageNum at f$frame")
            assertEquals(listOf(256, 0, 0, 256), affine8FromBuffer(h.oam.buffer), "aff8 f$frame")

            val iwram = run.region(dumpName, "iwram")
            assertEquals(
                affine8FromMem(iwram, G_OAM - GbaMem.IWRAM),
                affine8FromBuffer(h.oam.buffer),
                "$dumpName gOam affine 8",
            )
            val watched = ProcArrayDump.ofWatch(procsWatch, frame, names)
                .find("gProcScr_SSPageNameCtrl")!!
            assertEquals(ps.pageNum, watched.u8(PN_PAGE_NUM), "watch pageNum f$frame")
        }

        // Also verify pageNum initialization for pages 1 and 2 from trace states.
        for (page in 0..2) {
            val h = Harness(romBytes)
            h.state.page = page
            val proc = h.engine.start(ProcScript("Dummy", listOf(block())), 3)
            proc.state = StatScreenPageNameState().apply { pageNum = 0x55 }
            h.chrome.pageNameCtrlOnInit(proc)
            assertEquals(page, (proc.state as StatScreenPageNameState).pageNum)
            assertEquals(listOf(256, 0, 0, 256), affine8FromBuffer(h.oam.buffer))
        }
    }

    @Test
    @VerifiesPort("DisplayPageNameSprite")
    fun `displayPageNameSprite writes layer 4 sprites, offsets, and PAL_OBJ(3)+0xE cycle`() {
        val (run, _, romBytes) = openContext()
        val ssWatch = run.watch("statscreen")
        val oamWatch = run.watch("oam")
        val palWatch = run.watch("pal")

        // Settled frames across pages 0, 1, 2 and both factions (Eirika, Seth, Soldier 1).
        val settledDumps = listOf(
            "f01350" to 0,
            "f01380" to 1,
            "f01410" to 2,
            "r01488" to 0,
            "r02094" to 0,
            "f02110" to 0,
            "f02140" to 1,
        )
        for ((dumpName, pageId) in settledDumps) {
            val step = dumpName.substring(1).toInt()
            val iwram = run.region(dumpName, "iwram")
            val ewram = run.region(dumpName, "ewram")
            val h = Harness(romBytes)
            h.clock = u32(iwram, G_GAME_CLOCK - GbaMem.IWRAM)
            h.state.xDispOff = ssWatch.s16(step - 1, SS_X_DISP_OFF)
            h.state.yDispOff = ssWatch.s16(step - 1, SS_Y_DISP_OFF)
            h.hardware.modifiedPalette = false

            h.chrome.displayPageNameSprite(pageId)
            val entries = h.pushLayer4ToOam()

            assertTrue(h.hardware.modifiedPalette, "$dumpName EnablePaletteSync")
            val palIdx = StatScreenChrome.PAL_PAGE_NAME_INDEX
            assertEquals(
                u16(ewram, G_PALETTE_BUFFER - GbaMem.EWRAM + palIdx * 2),
                h.hardware.palette[palIdx].toInt() and 0xFFFF,
                "$dumpName gPaletteBuffer[0x13E]",
            )
            assertEquals(
                palWatch.u16(step + 1, StatScreenChrome.PAL_PAGE_NAME_INDEX * 2),
                h.hardware.palette[StatScreenChrome.PAL_PAGE_NAME_INDEX].toInt() and 0xFFFF,
                "$dumpName pal.watch[f${step + 1}]",
            )
            assertTrue(
                containsSubsequence(oamEntries(oamWatch.step(step + 1)), entries),
                "$dumpName page $pageId OAM entries in f${step + 1}",
            )
        }

        // Unit-slide frames with non-zero yDispOff (-60..60).
        val unitSlideFrames = listOf(1477, 1478, 1479, 1483, 1484, 1485, 1507, 1508, 1509, 1514)
        for (step in unitSlideFrames) {
            val h = Harness(romBytes)
            h.clock = step + CLOCK_OFFSET
            h.state.xDispOff = ssWatch.s16(step - 1, SS_X_DISP_OFF)
            h.state.yDispOff = ssWatch.s16(step - 1, SS_Y_DISP_OFF)
            assertTrue(h.state.yDispOff != 0, "f$step should have non-zero yDispOff")

            h.chrome.displayPageNameSprite(0)
            val entries = h.pushLayer4ToOam()

            assertTrue(
                containsSubsequence(oamEntries(oamWatch.step(step + 1)), entries),
                "f$step yDispOff=${h.state.yDispOff} OAM in f${step + 1}",
            )
        }

        // Verify all 16 palette cycle indices (colorId 0..15) for page 0 across f1515..1585.
        val seenColorIds = HashSet<Int>()
        for (step in 1515..1585) {
            val h = Harness(romBytes)
            h.clock = step + CLOCK_OFFSET
            seenColorIds.add((h.clock / 4) % 16)
            h.chrome.displayPageNameSprite(0)
            assertEquals(
                palWatch.u16(step + 1, StatScreenChrome.PAL_PAGE_NAME_INDEX * 2),
                h.hardware.palette[StatScreenChrome.PAL_PAGE_NAME_INDEX].toInt() and 0xFFFF,
                "page 0 cycle f$step",
            )
        }
        assertEquals(16, seenColorIds.size, "all 16 palette cycle entries verified")
    }

    @Test
    @VerifiesPort(
        "PageNameCtrl_OnInit",
        "PageNameCtrl_OnIdle",
        "PageNameCtrl_AnimOut",
        "PageNameCtrl_AnimIn",
    )
    fun `pageNameCtrlScript matches procs, affine slot 8, OAM, and palette across both sessions`() {
        val (run, names, romBytes) = openContext()
        val procsWatch = run.watch("procs")
        val ssWatch = run.watch("statscreen")
        val oamWatch = run.watch("oam")
        val palWatch = run.watch("pal")

        val observedAnimOutPd = ArrayList<Int>()
        val observedAnimInPd = ArrayList<Int>()
        var observedSleepFrames = 0

        for ((startFrame, endFrame) in listOf(1333 to 1997, 2094 to 2147)) {
            val h = Harness(romBytes)
            var started = false
            val parentScript = ProcScript(
                "gProcScr_StatScreen",
                listOf(
                    repeat(
                        ProcFunc { proc ->
                            if (!started) {
                                started = true
                                h.engine.start(h.chrome.pageNameCtrlScript, proc)
                            }
                        },
                    ),
                ),
            )
            val root = h.engine.start(parentScript, 3)

            for (step in startFrame..endFrame) {
                if (step in CATCHUP_FRAMES) {
                    // VBlank catchup after DisplayPage / StatScreen_Display: tree 3 did not step.
                    continue
                }

                h.oam.syncHi()
                h.layers.clear()
                h.hardware.modifiedPalette = false

                h.state.page = ssWatch.u8(step, SS_PAGE)
                h.state.pageSlideKey = SLIDE_START_KEYS[step] ?: 0
                h.state.xDispOff = ssWatch.s16(step - 1, SS_X_DISP_OFF)
                h.state.yDispOff = ssWatch.s16(step - 1, SS_Y_DISP_OFF)
                h.clock = step + CLOCK_OFFSET

                h.engine.run(root)
                val pushedEntries = h.pushLayer4ToOam()

                val pnProc = h.engine.find(h.chrome.pageNameCtrlScript)
                assertNotNull(pnProc, "f$step: gProcScr_SSPageNameCtrl live")
                val ps = pnProc!!.state as StatScreenPageNameState
                val watched = ProcArrayDump.ofWatch(procsWatch, step, names)
                    .find("gProcScr_SSPageNameCtrl")!!

                assertEquals(watched.scrCur, pnProc.scrCur, "f$step: scrCur")
                assertEquals(watched.u8(PN_PAGE_NUM), ps.pageNum, "f$step: pageNum")
                if (ps.yScale != 0) {
                    assertEquals(
                        watched.u16(PN_Y_SCALE).toShort().toInt(),
                        ps.yScale,
                        "f$step: yScale",
                    )
                }

                val isSleepFrame = (pnProc.scrCur == SCR_CUR_SLEEP)
                if (isSleepFrame) {
                    observedSleepFrames++
                    assertTrue(pushedEntries.isEmpty(), "f$step sleep(1): no sprites pushed")
                    assertFalse(h.hardware.modifiedPalette, "f$step sleep(1): no palette sync")
                } else {
                    assertTrue(pushedEntries.isNotEmpty(), "f$step: sprites pushed")
                    assertTrue(h.hardware.modifiedPalette, "f$step: palette sync enabled")
                }

                // Track AnimOut / AnimIn affine pd values on first Eirika slide (f1356..1367).
                if (step in 1356..1360) {
                    observedAnimOutPd.add(affine8FromBuffer(h.oam.buffer)[3])
                }
                if (step in 1362..1367) {
                    observedAnimInPd.add(affine8FromBuffer(h.oam.buffer)[3])
                }

                // Compare against VBlank-synced hardware watches at step + 1.
                if (step !in VBLANK_SPILL_FRAMES && (step + 1) !in CATCHUP_FRAMES) {
                    val hwOamNext = oamWatch.step(step + 1)
                    assertEquals(
                        affine8FromMem(hwOamNext, 0),
                        affine8FromBuffer(h.oam.buffer),
                        "f$step -> oam[f${step + 1}] affine 8",
                    )

                    val hwObjsNext = oamEntries(hwOamNext)
                    if (isSleepFrame) {
                        assertFalse(
                            hwObjsNext.any {
                                it.first != OamBuffer.OFFSCREEN_Y &&
                                    it.third == PAGE_NAME_BACK_OAM2
                            },
                            "f$step sleep(1) -> no active backdrop in oam[f${step + 1}]",
                        )
                    } else {
                        assertTrue(
                            containsSubsequence(hwObjsNext, pushedEntries),
                            "f$step -> oam[f${step + 1}] layer 4 entries",
                        )
                    }

                    if (step != 1512 && !isSleepFrame) {
                        val palIdx = StatScreenChrome.PAL_PAGE_NAME_INDEX
                        assertEquals(
                            palWatch.u16(step + 1, palIdx * 2),
                            h.hardware.palette[palIdx].toInt() and 0xFFFF,
                            "f$step -> pal[f${step + 1}][0x13E]",
                        )
                    }
                }
            }
        }

        assertEquals(listOf(307, 385, 512, 771, 1560), observedAnimOutPd, "AnimOut pd sequence")
        assertEquals(listOf(1560, 771, 512, 385, 307, 256), observedAnimInPd, "AnimIn pd sequence")
        assertEquals(7, observedSleepFrames, "7 sleep(1) frames across 7 page slides")
    }

    private companion object {
        const val RUN = "ram_trace_prologue_statscreen"

        const val KEY_RIGHT = 0x0010
        const val KEY_LEFT = 0x0020

        const val SS_PAGE = 0x00
        const val SS_X_DISP_OFF = 0x04
        const val SS_Y_DISP_OFF = 0x06

        const val PN_PAGE_NUM = 0x36
        const val PN_Y_SCALE = 0x38

        const val G_GAME_CLOCK = 0x03000014
        const val G_OAM = 0x03003140
        const val G_PALETTE_BUFFER = 0x020228A8

        const val CLOCK_OFFSET = 869
        const val SCR_CUR_SLEEP = 5
        const val PAGE_NAME_BACK_OAM2 = 0x4E93

        val SLIDE_START_KEYS = mapOf(
            1355 to KEY_RIGHT,
            1385 to KEY_RIGHT,
            1415 to KEY_LEFT,
            1445 to KEY_LEFT,
            1795 to KEY_RIGHT,
            1975 to KEY_LEFT,
            2115 to KEY_RIGHT,
        )

        val VBLANK_SPILL_FRAMES = setOf(1450, 1480, 1510, 1540, 1800, 1980)
        val CATCHUP_FRAMES = setOf(1451, 1481, 1511, 1541, 1801, 1981)

        fun u16(bytes: ByteArray, offset: Int): Int =
            (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)

        fun s16(bytes: ByteArray, offset: Int): Int = u16(bytes, offset).toShort().toInt()

        fun u32(bytes: ByteArray, offset: Int): Int =
            u16(bytes, offset) or (u16(bytes, offset + 2) shl 16)

        fun WatchTrace.s16(step: Int, offset: Int): Int = u16(step, offset).toShort().toInt()

        fun affine8FromBuffer(buffer: ShortArray): List<Int> {
            val base = StatScreenChrome.AFFINE_SLOT * 16
            return listOf(
                buffer[base + 3].toInt(),
                buffer[base + 7].toInt(),
                buffer[base + 11].toInt(),
                buffer[base + 15].toInt(),
            )
        }

        fun affine8FromMem(mem: ByteArray, oamOffset: Int): List<Int> {
            val base = oamOffset + StatScreenChrome.AFFINE_SLOT * 32
            return listOf(
                s16(mem, base + 6),
                s16(mem, base + 14),
                s16(mem, base + 22),
                s16(mem, base + 30),
            )
        }

        fun oamEntries(oamBytes: ByteArray): List<Triple<Int, Int, Int>> =
            List(OamBuffer.OBJ_COUNT) { idx ->
                val base = idx * 8
                Triple(u16(oamBytes, base), u16(oamBytes, base + 2), u16(oamBytes, base + 4))
            }

        fun containsSubsequence(
            haystack: List<Triple<Int, Int, Int>>,
            needle: List<Triple<Int, Int, Int>>,
        ): Boolean {
            if (needle.isEmpty()) return true
            val limit = haystack.size - needle.size
            for (i in 0..limit) {
                if (haystack.subList(i, i + needle.size) == needle) return true
            }
            return false
        }
    }
}
