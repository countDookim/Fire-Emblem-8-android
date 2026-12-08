package fe8.testing

import fe8.game.RomView
import fe8.game.bm.UnitTable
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
 * Differential tests for `IS-1i` ([StatScreenPageNameState] and [StatScreenChrome] `PageNumCtrl`
 * indicators) against `ram_trace_prologue_statscreen` (`IS-cap1`), covering:
 * - Eirika / Seth (`f1333..1997`): initial `PageNumCtrl_OnInit`, LEFT/RIGHT page slides
 *   (`0 -> 1 -> 2 -> 1 -> 0` on Eirika, `0 -> 1 -> 0` on Seth), UP/DOWN unit slides
 *   (`yDispOff` in `-60..60`), and HelpBox pause spans (`f1565..1775` and `f1825..1955`).
 * - Enemy Soldier 1 (`f2094..2147`): initial display and page slide `0 -> 1`.
 *
 * `gProcScr_SSPageNumCtrl` remains `Transcribed` (command indices and proc fields are checked
 * against the `procs` watch here and in [StatScreenInventoryTest]).
 */
class StatScreenPageNumDifferentialTest {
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
        val units = UnitTable(rom)
        var clock: Int = 0
        var statArrowCalls: Int = 0

        val chrome = StatScreenChrome(
            engine = engine,
            rom = rom,
            hardware = hardware,
            oam = oam,
            layers = layers,
            state = state,
            gameClock = { clock },
            units = units,
            updateStatArrowSprites = { _, _, _ -> statArrowCalls++ },
        )

        fun layerCount(layer: Int): Int {
            var count = 0
            var it: SpriteLayers.Entry? = layers.layers[layer].next
            while (it != null && it.obj != null) {
                count++
                it = it.next
            }
            return count
        }

        fun pushLayerToOam(layer: Int): List<Triple<Int, Int, Int>> {
            val startIdx = oam.hiPut / 4
            var it: SpriteLayers.Entry? = layers.layers[layer].next
            while (it != null && it.obj != null) {
                oam.putHi(it.oam1, it.oam0, it.obj!!.data, it.oam2)
                it = it.next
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
                run.hasWatch("oam"),
            "$RUN lacks required watches",
        )
        return Triple(run, names, romFile.readBytes())
    }

    @Test
    @VerifiesPort("PageNumCtrl_OnInit")
    fun `pageNumCtrlOnInit initializes cursor positions, timers, and speeds against procs watch`() {
        val (run, names, romBytes) = openContext()
        val procsWatch = run.watch("procs")

        for ((frame, dumpName) in listOf(1333 to "r01333", 2094 to "r02094")) {
            val h = Harness(romBytes)
            val proc = h.engine.start(ProcScript("Dummy", listOf(block())), 3)
            val ps = StatScreenPageNameState().apply {
                xLeftCursor = 1
                xRightCursor = 2
                animTimerLeft = 99
                animTimerRight = 88
                animSpeedLeft = 77
                animSpeedRight = 66
            }
            proc.state = ps

            h.chrome.pageNumCtrlOnInit(proc)

            assertEquals(StatScreenChrome.PAGENUM_LEFTARROW_X, ps.xLeftCursor)
            assertEquals(StatScreenChrome.PAGENUM_RIGHTARROW_X, ps.xRightCursor)
            assertEquals(0, ps.animTimerLeft)
            assertEquals(0, ps.animTimerRight)
            assertEquals(StatScreenChrome.PAGENUM_ANIMSPEED, ps.animSpeedLeft)
            assertEquals(StatScreenChrome.PAGENUM_ANIMSPEED, ps.animSpeedRight)

            // Same-frame child run after OnInit executes UpdateArrows once by VBlank.
            h.clock = frame + CLOCK_OFFSET
            h.chrome.pageNumCtrlUpdateArrows(proc)

            val watched = ProcArrayDump.ofWatch(procsWatch, frame, names)
                .find("gProcScr_SSPageNumCtrl")!!
            assertStateMatchesProc(ps, watched, "watch f$frame")

            val ewram = run.region(dumpName, "ewram")
            val dumped = ProcArrayDump.ofEwram(ewram, names).find("gProcScr_SSPageNumCtrl")!!
            assertStateMatchesProc(ps, dumped, dumpName)
        }
    }

    @Test
    @VerifiesPort("PageNumCtrl_CheckSlide")
    fun `pageNumCtrlCheckSlide applies DPAD_LEFT and DPAD_RIGHT kickback and clears key`() {
        val (run, names, romBytes) = openContext()
        val procsWatch = run.watch("procs")
        val ssWatch = run.watch("statscreen")

        for (step in listOf(1355, 1385, 1415, 1445, 1795, 1975, 2115)) {
            val h = Harness(romBytes)
            val proc = h.engine.start(ProcScript("Dummy", listOf(block())), 3)
            val ps = StatScreenPageNameState()
            proc.state = ps
            h.chrome.pageNumCtrlOnInit(proc)

            val key = SLIDE_START_KEYS.getValue(step)
            h.state.pageSlideKey = key
            h.chrome.pageNumCtrlCheckSlide(proc)

            assertEquals(0, h.state.pageSlideKey, "f$step: pageSlideKey cleared")
            assertEquals(0, ssWatch.u16(step, SS_PAGE_SLIDE_KEY), "f$step: trace pageSlideKey == 0")
            if (key == KEY_LEFT) {
                assertEquals(StatScreenChrome.PAGENUM_SELECT_ANIMSPEED, ps.animSpeedLeft)
                assertEquals(
                    StatScreenChrome.PAGENUM_LEFTARROW_X - StatScreenChrome.PAGENUM_SELECT_XOFF,
                    ps.xLeftCursor,
                )
                assertEquals(StatScreenChrome.PAGENUM_ANIMSPEED, ps.animSpeedRight)
                assertEquals(StatScreenChrome.PAGENUM_RIGHTARROW_X, ps.xRightCursor)
            } else {
                assertEquals(StatScreenChrome.PAGENUM_SELECT_ANIMSPEED, ps.animSpeedRight)
                assertEquals(
                    StatScreenChrome.PAGENUM_RIGHTARROW_X + StatScreenChrome.PAGENUM_SELECT_XOFF,
                    ps.xRightCursor,
                )
                assertEquals(StatScreenChrome.PAGENUM_ANIMSPEED, ps.animSpeedLeft)
                assertEquals(StatScreenChrome.PAGENUM_LEFTARROW_X, ps.xLeftCursor)
            }

            // Trace dump at end of frame reflects CheckSlide + 1 frame of UpdateArrows.
            val watched = ProcArrayDump.ofWatch(procsWatch, step, names)
                .find("gProcScr_SSPageNumCtrl")!!
            assertEquals(
                watched.s16(PNUM_SPD_LEFT),
                if (ps.animSpeedLeft > 4) ps.animSpeedLeft - 1 else 4,
                "f$step speedLeft after UpdateArrows",
            )
            assertEquals(
                watched.s16(PNUM_SPD_RIGHT),
                if (ps.animSpeedRight > 4) ps.animSpeedRight - 1 else 4,
                "f$step speedRight after UpdateArrows",
            )
        }
    }

    @Test
    @VerifiesPort("PageNumCtrl_UpdateArrows")
    fun `pageNumCtrlUpdateArrows emits layer 0 arrow OAM matching hardware dumps`() {
        val (run, names, romBytes) = openContext()
        val procsWatch = run.watch("procs")
        val ssWatch = run.watch("statscreen")
        val oamWatch = run.watch("oam")

        val dumpFrames = listOf(1350, 1361, 1380, 1391, 1410, 1440, 1470, 1500, 1790, 2110, 2140)
        for (step in dumpFrames) {
            val dumpName = "f%05d".format(step)
            val iwram = run.region(dumpName, "iwram")
            val h = Harness(romBytes)

            val prevProc = ProcArrayDump.ofWatch(procsWatch, step - 1, names)
                .find("gProcScr_SSPageNumCtrl")!!
            val proc = h.engine.start(ProcScript("Dummy", listOf(block())), 3)
            val ps = StatScreenPageNameState().apply {
                xLeftCursor = prevProc.s16(PNUM_X_LEFT)
                xRightCursor = prevProc.s16(PNUM_X_RIGHT)
                animTimerLeft = prevProc.u16(PNUM_TIMER_LEFT)
                animTimerRight = prevProc.u16(PNUM_TIMER_RIGHT)
                animSpeedLeft = prevProc.s16(PNUM_SPD_LEFT)
                animSpeedRight = prevProc.s16(PNUM_SPD_RIGHT)
            }
            proc.state = ps

            h.clock = u32(iwram, G_GAME_CLOCK - GbaMem.IWRAM)
            h.state.xDispOff = ssWatch.s16(step - 1, SS_X_DISP_OFF)
            h.state.yDispOff = ssWatch.s16(step - 1, SS_Y_DISP_OFF)

            h.chrome.pageNumCtrlUpdateArrows(proc)
            val layer0 = h.pushLayerToOam(StatScreenChrome.LAYER_ARROWS)

            assertEquals(2, layer0.size, "$dumpName layer 0 arrow count")
            val watchedNext = ProcArrayDump.ofWatch(procsWatch, step, names)
                .find("gProcScr_SSPageNumCtrl")!!
            assertStateMatchesProc(ps, watchedNext, "$dumpName state")
            assertTrue(
                containsSubsequence(oamEntries(oamWatch.step(step + 1)), layer0),
                "$dumpName layer 0 arrows in oam[f${step + 1}]",
            )
        }
    }

    @Test
    @VerifiesPort("PageNumCtrl_UpdatePageNum")
    fun `pageNumCtrlUpdatePageNum emits layer 2 page digits and slash matching hardware OAM`() {
        val (run, _, romBytes) = openContext()
        val ssWatch = run.watch("statscreen")
        val oamWatch = run.watch("oam")

        val dumpCases = listOf(
            "f01350" to 0,
            "f01380" to 1,
            "f01410" to 2,
            "r01488" to 0,
            "f02110" to 0,
            "f02140" to 1,
        )
        for ((dumpName, expectedPage) in dumpCases) {
            val step = dumpName.substring(1).toInt()
            val h = Harness(romBytes)
            val proc = h.engine.start(ProcScript("Dummy", listOf(block())), 3)

            h.state.page = ssWatch.u8(step, SS_PAGE)
            h.state.pageAmt = ssWatch.u8(step, SS_PAGE_AMT)
            h.state.xDispOff = ssWatch.s16(step - 1, SS_X_DISP_OFF)
            h.state.yDispOff = ssWatch.s16(step - 1, SS_Y_DISP_OFF)
            assertEquals(expectedPage, h.state.page, "$dumpName page")

            h.chrome.pageNumCtrlUpdatePageNum(proc)
            val layer2 = h.pushLayerToOam(StatScreenChrome.LAYER_PAGE_NUM)

            assertEquals(3, layer2.size, "$dumpName layer 2 count")
            assertTrue(
                containsSubsequence(oamEntries(oamWatch.step(step + 1)), layer2),
                "$dumpName layer 2 page num in oam[f${step + 1}]",
            )
        }
    }

    @Test
    @VerifiesPort("PageNumCtrl_DisplayMuPlatform")
    fun `pageNumCtrlDisplayMuPlatform emits layer 11 platform sprite matching hardware OAM`() {
        val (run, _, romBytes) = openContext()
        val ssWatch = run.watch("statscreen")
        val oamWatch = run.watch("oam")

        val dumpFrames = listOf(
            "f01350", "f01380", "f01410", "r01488", "f01500", "f01530", "f02110", "f02140",
        )
        for (dumpName in dumpFrames) {
            val step = dumpName.substring(1).toInt()
            val h = Harness(romBytes)
            val proc = h.engine.start(ProcScript("Dummy", listOf(block())), 3)

            h.state.xDispOff = ssWatch.s16(step - 1, SS_X_DISP_OFF)
            h.state.yDispOff = ssWatch.s16(step - 1, SS_Y_DISP_OFF)

            h.chrome.pageNumCtrlDisplayMuPlatform(proc)
            val layer11 = h.pushLayerToOam(StatScreenChrome.LAYER_MU_PLATFORM)

            assertEquals(1, layer11.size, "$dumpName layer 11 count")
            assertTrue(
                containsSubsequence(oamEntries(oamWatch.step(step + 1)), layer11),
                "$dumpName layer 11 MU platform in oam[f${step + 1}]",
            )
        }
    }

    @Test
    @VerifiesPort(
        "PageNumCtrl_OnInit",
        "PageNumCtrl_CheckSlide",
        "PageNumCtrl_UpdateArrows",
        "PageNumCtrl_UpdatePageNum",
        "PageNumCtrl_DisplayMuPlatform",
        "PageNumCtrl_DisplayBlinkIcons",
    )
    fun `pageNumCtrlScript matches procs watch and hardware OAM across both sessions`() {
        val (run, names, romBytes) = openContext()
        val procsWatch = run.watch("procs")
        val ssWatch = run.watch("statscreen")
        val oamWatch = run.watch("oam")

        val sessions = listOf(
            Triple(1333, 1997, "r01333"),
            Triple(2094, 2147, "r02094"),
        )
        for ((startFrame, endFrame, seedDump) in sessions) {
            val h = Harness(romBytes)
            h.units.loadFrom(run.region(seedDump, "ewram"))

            var started = false
            val parentScript = ProcScript(
                "gProcScr_StatScreen",
                listOf(
                    repeat(
                        ProcFunc { proc ->
                            if (!started) {
                                started = true
                                // Start PageNameCtrl before PageNumCtrl as in gProcScr_StatScreen
                                // so PageNameCtrl sees pageSlideKey before CheckSlide clears it.
                                h.engine.start(h.chrome.pageNameCtrlScript, proc)
                                h.engine.start(h.chrome.pageNumCtrlScript, proc)
                            }
                        },
                    ),
                ),
            )
            val root = h.engine.start(parentScript, 3)

            for (step in startFrame..endFrame) {
                if (step in CATCHUP_FRAMES) {
                    continue
                }

                h.oam.syncHi()
                h.layers.clear()

                h.state.page = ssWatch.u8(step, SS_PAGE)
                h.state.pageAmt = ssWatch.u8(step, SS_PAGE_AMT)
                h.state.pageSlideKey = SLIDE_START_KEYS[step] ?: 0
                h.state.xDispOff = ssWatch.s16(step - 1, SS_X_DISP_OFF)
                h.state.yDispOff = ssWatch.s16(step - 1, SS_Y_DISP_OFF)
                h.state.inTransition = ssWatch.u8(step, SS_IN_TRANSITION) != 0
                h.state.unit = addrToUnitId(ssWatch.u32(step - 1, SS_UNIT))
                h.clock = step + CLOCK_OFFSET

                h.engine.run(root)

                val layer0 = h.pushLayerToOam(StatScreenChrome.LAYER_ARROWS)
                val layer2 = h.pushLayerToOam(StatScreenChrome.LAYER_PAGE_NUM)
                val layer4Count = h.layerCount(StatScreenChrome.LAYER_PAGE_NAME)
                val layer4 = h.pushLayerToOam(StatScreenChrome.LAYER_PAGE_NAME)
                val layer11 = h.pushLayerToOam(StatScreenChrome.LAYER_MU_PLATFORM)

                val pnumProc = h.engine.find(h.chrome.pageNumCtrlScript)
                assertNotNull(pnumProc, "f$step: gProcScr_SSPageNumCtrl live")
                val ps = pnumProc!!.state as StatScreenPageNameState
                val watched = ProcArrayDump.ofWatch(procsWatch, step, names)
                    .find("gProcScr_SSPageNumCtrl")!!

                assertEquals(watched.scrCur, pnumProc.scrCur, "f$step: scrCur")
                assertStateMatchesProc(ps, watched, "f$step")
                assertEquals(0, h.state.pageSlideKey, "f$step: pageSlideKey cleared")

                assertEquals(2, layer0.size, "f$step: 2 arrow sprites")
                assertEquals(3, layer2.size, "f$step: 3 page num sprites")
                assertEquals(1, layer11.size, "f$step: 1 MU platform sprite")

                // Compare against VBlank-synced hardware OAM at step + 1.
                if (step !in VBLANK_SPILL_FRAMES && (step + 1) !in CATCHUP_FRAMES) {
                    val hwObjsNext = oamEntries(oamWatch.step(step + 1))
                    assertTrue(
                        containsSubsequence(hwObjsNext, layer0),
                        "f$step -> oam[f${step + 1}] layer 0 arrows",
                    )
                    assertTrue(
                        containsSubsequence(hwObjsNext, layer2),
                        "f$step -> oam[f${step + 1}] layer 2 page num",
                    )
                    assertTrue(
                        containsSubsequence(hwObjsNext, layer11),
                        "f$step -> oam[f${step + 1}] layer 11 MU platform",
                    )
                    // Verify layer 4 entries (PageNameCtrl; no blink icons emitted) match hw OAM.
                    assertTrue(
                        containsSubsequence(hwObjsNext, layer4),
                        "f$step -> oam[f${step + 1}] layer 4 entries",
                    )
                    val pnameProc = h.engine.find(h.chrome.pageNameCtrlScript)!!
                    if (pnameProc.scrCur != SCR_CUR_SLEEP) {
                        assertEquals(2, layer4Count, "f$step: layer 4 only has page name sprites")
                    } else {
                        assertEquals(0, layer4Count, "f$step sleep(1): layer 4 empty")
                        assertTrue(layer4.isEmpty(), "f$step sleep(1): layer 4 empty")
                    }
                }
            }
            assertEquals(
                0,
                h.statArrowCalls,
                "session f$startFrame..$endFrame: no rescue stat arrows",
            )
        }
    }

    private companion object {
        const val RUN = "ram_trace_prologue_statscreen"

        const val KEY_RIGHT = 0x0010
        const val KEY_LEFT = 0x0020

        const val SS_PAGE = 0x00
        const val SS_PAGE_AMT = 0x01
        const val SS_PAGE_SLIDE_KEY = 0x02
        const val SS_X_DISP_OFF = 0x04
        const val SS_Y_DISP_OFF = 0x06
        const val SS_IN_TRANSITION = 0x08
        const val SS_UNIT = 0x0C

        const val PNUM_X_LEFT = 0x2A
        const val PNUM_X_RIGHT = 0x2C
        const val PNUM_TIMER_LEFT = 0x2E
        const val PNUM_TIMER_RIGHT = 0x30
        const val PNUM_SPD_LEFT = 0x32
        const val PNUM_SPD_RIGHT = 0x34

        const val G_GAME_CLOCK = 0x03000014
        const val ADDR_UNIT_SETH = 0x0202BE4C
        const val ADDR_UNIT_EIRIKA = 0x0202BE94
        const val ADDR_UNIT_SOLDIER1 = 0x0202D004

        const val CLOCK_OFFSET = 869
        const val SCR_CUR_SLEEP = 5

        val SLIDE_START_KEYS = mapOf(
            1355 to KEY_RIGHT,
            1385 to KEY_RIGHT,
            1415 to KEY_LEFT,
            1445 to KEY_LEFT,
            1795 to KEY_RIGHT,
            1975 to KEY_LEFT,
            2115 to KEY_RIGHT,
        )

        val VBLANK_SPILL_FRAMES = setOf(1450, 1480, 1481, 1510, 1511, 1540, 1541, 1800, 1980)
        val CATCHUP_FRAMES = setOf(1451, 1481, 1482, 1511, 1512, 1541, 1542, 1801, 1981)

        fun addrToUnitId(addr: Int): Int = when (addr) {
            ADDR_UNIT_SETH -> 0x01
            ADDR_UNIT_EIRIKA -> 0x02
            ADDR_UNIT_SOLDIER1 -> 0x82
            else -> error("Unexpected unit addr: 0x${addr.toString(16)}")
        }

        fun assertStateMatchesProc(
            ps: StatScreenPageNameState,
            watched: ProcArrayDump.Proc,
            label: String,
        ) {
            assertEquals(watched.s16(PNUM_X_LEFT), ps.xLeftCursor, "$label: xLeftCursor")
            assertEquals(watched.s16(PNUM_X_RIGHT), ps.xRightCursor, "$label: xRightCursor")
            assertEquals(watched.u16(PNUM_TIMER_LEFT), ps.animTimerLeft, "$label: animTimerLeft")
            assertEquals(watched.u16(PNUM_TIMER_RIGHT), ps.animTimerRight, "$label: animTimerRight")
            assertEquals(watched.s16(PNUM_SPD_LEFT), ps.animSpeedLeft, "$label: animSpeedLeft")
            assertEquals(watched.s16(PNUM_SPD_RIGHT), ps.animSpeedRight, "$label: animSpeedRight")
        }

        fun u16(bytes: ByteArray, offset: Int): Int =
            (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)

        fun u32(bytes: ByteArray, offset: Int): Int =
            u16(bytes, offset) or (u16(bytes, offset + 2) shl 16)

        fun WatchTrace.s16(step: Int, offset: Int): Int = u16(step, offset).toShort().toInt()

        fun ProcArrayDump.Proc.s16(offset: Int): Int = u16(offset).toShort().toInt()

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
