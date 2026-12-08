package fe8.testing

import fe8.game.statscreen.StatScreenEffectState
import fe8.game.statscreen.StatScreenEffects
import fe8.game.statscreen.StatScreenState
import fe8.game.ui.HelpBoxInfo
import gba.core.VerifiesPort
import gba.testkit.GbaMem
import gba.testkit.ReferenceData
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.block
import gbafe.proc.ProcScripts.repeat
import gbafe.render.BgHardware
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Differential tests for `IS-1f` ([StatScreenEffectState] and [StatScreenEffects]) against
 * `ram_trace_prologue_statscreen` (`IS-cap1`), covering all 7 observed page slide windows across
 * both directions (`DPAD_RIGHT`, `DPAD_LEFT`) and both factions (player Eirika/Seth and enemy
 * Soldier 1):
 * - Eirika Page 0 -> 1 (`DPAD_RIGHT`, `f1355..1368`, calls `1..13`)
 * - Eirika Page 1 -> 2 (`DPAD_RIGHT`, `f1385..1398`, calls `14..26`)
 * - Eirika Page 2 -> 1 (`DPAD_LEFT`, `f1415..1428`, calls `27..39`)
 * - Eirika Page 1 -> 0 (`DPAD_LEFT`, `f1445..1459`, calls `40..52`)
 * - Seth Page 0 -> 1 (`DPAD_RIGHT`, `f1795..1809`, calls `53..65`)
 * - Seth Page 1 -> 0 (`DPAD_LEFT`, `f1975..1989`, calls `66..78`)
 * - Enemy Soldier 1 Page 0 -> 1 (`DPAD_RIGHT`, `f2115..2128`, calls `79..91`)
 *
 * `gProcScr_SSPageSlide` remains `Transcribed` (proc array slot lifetimes and `scrCur` are
 * checked against the `procs` watch here and in [StatScreenInventoryTest]).
 * `StartPageSlide` is `Partially ported` because the `Proc_Find(gProcScr_SSPageSlide)` re-entry
 * guard is not triggered in `IS-cap1`.
 */
class StatScreenPageSlideDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()

    private data class SlideWindow(
        val label: String,
        val startFrame: Int,
        val lastLoopFrame: Int,
        val endFrame: Int,
        val preDump: String,
        val midFrameDump: Pair<Int, String>?,
        val newPage: Int,
        val key: Int,
        val firstCallIndex: Int,
    )

    private class Harness {
        val engine = ProcEngine()
        val hardware = BgHardware()
        val state = StatScreenState()
        val playedSounds = mutableListOf<Int>()
        val displayedPages = mutableListOf<Int>()
        var onDisplayPage: (Int) -> Unit = {}

        val effects = StatScreenEffects(
            engine = engine,
            hardware = hardware,
            state = state,
        ).also { fx ->
            fx.hooks.playSoundEffect = { playedSounds.add(it) }
            fx.hooks.displayPage = { pageId ->
                displayedPages.add(pageId)
                onDisplayPage(pageId)
            }
        }

        fun seedTilemapsAndScratch(ewram: ByteArray) {
            for (bg in listOf(0, 2)) {
                val off = BG0_TILEMAP - GbaMem.EWRAM + bg * 0x800
                val buf = hardware.mapBuffer(bg)
                for (i in buf.indices) {
                    buf[i] = u16(ewram, off + i * 2).toShort()
                }
            }
            val offA = G_UI_TM_SCRATCH_A - GbaMem.EWRAM
            for (i in state.tmScratchA.indices) {
                state.tmScratchA[i] = u16(ewram, offA + i * 2).toShort()
            }
            val offC = G_UI_TM_SCRATCH_C - GbaMem.EWRAM
            for (i in state.tmScratchC.indices) {
                state.tmScratchC[i] = u16(ewram, offC + i * 2).toShort()
            }
        }

        fun seedScratchFrom(ewram: ByteArray) {
            val offA = G_UI_TM_SCRATCH_A - GbaMem.EWRAM
            for (i in state.tmScratchA.indices) {
                state.tmScratchA[i] = u16(ewram, offA + i * 2).toShort()
            }
            val offC = G_UI_TM_SCRATCH_C - GbaMem.EWRAM
            for (i in state.tmScratchC.indices) {
                state.tmScratchC[i] = u16(ewram, offC + i * 2).toShort()
            }
        }
    }

    private fun openRun(): Pair<ReferenceData.Run, Map<Int, String>> {
        assumeTrue(ref.available, "mGBA reference data not present (run tools/setup.sh)")
        val names = ProcArrayDump.romNames()
        assumeTrue(names.isNotEmpty(), "decomp nm file not present")
        val run = ref.run(RUN)
        assumeTrue(
            run.hasWatch("procs") && run.hasWatch("statscreen"),
            "$RUN lacks procs/statscreen watches",
        )
        return run to names
    }

    @Test
    @VerifiesPort("StartPageSlide")
    fun `startPageSlide initializes state, sound, and blocking proc across all 7 windows`() {
        val (run, names) = openRun()
        val procsWatch = run.watch("procs")
        val ssWatch = run.watch("statscreen")

        for (w in SLIDE_WINDOWS) {
            val h = Harness()
            val ewPre = run.region(w.preDump, "ewram")
            h.seedTilemapsAndScratch(ewPre)
            // Dirty fields that StartPageSlide must overwrite or clear.
            h.state.help = HelpBoxInfo(1, 2, 3)
            h.state.pageSlideKey = 0
            h.state.inTransition = false

            val parent = h.engine.start(ProcScript("gProcScr_StatScreen", listOf(block())), 2)
            h.effects.startPageSlide(w.key, w.newPage, parent)

            assertEquals(
                listOf(StatScreenEffects.SONG_6F),
                h.playedSounds,
                "${w.label}: SONG_6F played",
            )
            assertEquals(w.key, h.state.pageSlideKey, "${w.label}: pageSlideKey")
            assertNull(h.state.help, "${w.label}: help cleared")
            assertTrue(h.state.inTransition, "${w.label}: inTransition set")
            assertEquals(
                1,
                ssWatch.u8(w.startFrame, SS_IN_TRANSITION),
                "${w.label}: trace inTransition at f${w.startFrame}",
            )
            assertEquals(
                0,
                ssWatch.u32(w.startFrame, SS_HELP),
                "${w.label}: trace help NULL at f${w.startFrame}",
            )

            val slideProc = h.engine.find(h.effects.pageSlideScript)
            assertNotNull(slideProc, "${w.label}: gProcScr_SSPageSlide started")
            assertTrue(slideProc!!.parent === parent, "${w.label}: parent link")
            assertEquals(1, parent.lockCnt, "${w.label}: parent locked")
            assertEquals(1, slideProc.scrCur, "${w.label}: paused at PROC_REPEAT")

            val eff = slideProc.state as StatScreenEffectState
            assertEquals(0, eff.timer, "${w.label}: timer == 0")
            assertEquals(w.newPage, eff.newItem, "${w.label}: newItem == ${w.newPage}")
            assertEquals(w.key, eff.key, "${w.label}: key == ${w.key}")

            val tracedSlide = ProcArrayDump.ofWatch(procsWatch, w.startFrame, names)
                .find("gProcScr_SSPageSlide")!!
            assertEquals(eff.newItem, tracedSlide.u16(EFF_NEW_ITEM), "${w.label}: watch newItem")
            assertEquals(eff.key, tracedSlide.u16(EFF_KEY), "${w.label}: watch key")
        }
    }

    @Test
    @VerifiesPort("PageSlide_OnLoop", "PageSlide_OnEnd")
    fun `pageSlideOnLoop and pageSlideOnEnd match tilemaps and lifecycle across 7 windows`() {
        val (run, names) = openRun()
        val procsWatch = run.watch("procs")
        val ssWatch = run.watch("statscreen")

        for (w in SLIDE_WINDOWS) {
            val h = Harness()
            val entry0Ewram = run.region(
                "call_PageSlide_OnLoop_${w.firstCallIndex}_entry",
                "ewram",
            )
            h.seedTilemapsAndScratch(entry0Ewram)
            h.state.page = w.newPage
            h.state.help = HelpBoxInfo(10, 20, 30)

            var launched = false
            val parentScript = ProcScript(
                "gProcScr_StatScreen",
                listOf(
                    repeat(
                        ProcFunc { proc ->
                            if (!launched) {
                                launched = true
                                h.effects.startPageSlide(w.key, w.newPage, proc)
                            }
                        },
                    ),
                ),
            )
            val root = h.engine.start(parentScript, 2)

            // Frame 0..12: 13 PageSlide_OnLoop steps matching call_PageSlide_OnLoop_<k>_exit.
            for (step in 0 until LOOP_STEPS) {
                val callIdx = w.firstCallIndex + step
                val exitEwram = run.region("call_PageSlide_OnLoop_${callIdx}_exit", "ewram")
                val exitIwram = run.region("call_PageSlide_OnLoop_${callIdx}_exit", "iwram")

                h.hardware.modifiedBgs = 0
                h.onDisplayPage = { pageId ->
                    assertEquals(5, step, "${w.label}: DisplayPage only at step 5")
                    assertEquals(w.newPage, pageId, "${w.label}: DisplayPage arg")
                    h.seedScratchFrom(exitEwram)
                }

                h.engine.run(root)

                if (step < 5) {
                    assertTrue(
                        h.displayedPages.isEmpty(),
                        "${w.label} step $step: DisplayPage not called yet",
                    )
                } else {
                    assertEquals(
                        listOf(w.newPage),
                        h.displayedPages,
                        "${w.label} step $step: DisplayPage called once",
                    )
                }

                val expectedSync = exitIwram[S_MODIFIED_BGS - GbaMem.IWRAM].toInt() and 0xFF
                assertEquals(
                    expectedSync,
                    h.hardware.modifiedBgs,
                    "${w.label} step $step: sModifiedBGs",
                )

                assertPageRegionMatches(
                    h,
                    exitEwram,
                    "${w.label} step $step (call $callIdx)",
                )
                assertFullBg0Bg2Matches(
                    h,
                    exitEwram,
                    "${w.label} step $step (call $callIdx)",
                )

                val slideProc = h.engine.find(h.effects.pageSlideScript)
                assertNotNull(slideProc, "${w.label} step $step: proc still active")
                val eff = slideProc!!.state as StatScreenEffectState
                val dumpedSlide = ProcArrayDump.ofEwram(exitEwram, names)
                    .find("gProcScr_SSPageSlide")!!
                assertEquals(
                    dumpedSlide.u16(EFF_TIMER).toShort().toInt(),
                    eff.timer,
                    "${w.label} step $step: timer",
                )
                assertTrue(h.state.inTransition, "${w.label} step $step: inTransition remains true")

                if (w.midFrameDump != null && step == w.midFrameDump.first) {
                    val midEwram = run.region(w.midFrameDump.second, "ewram")
                    assertPageRegionMatches(
                        h,
                        midEwram,
                        "${w.label} ${w.midFrameDump.second}",
                    )
                }
            }

            // At end of step 12 (lastLoopFrame), proc broke out of repeat and waits for OnEnd.
            val lastSlide = h.engine.find(h.effects.pageSlideScript)!!
            assertNull(lastSlide.idleCb, "${w.label}: Proc_Break cleared idleCb")
            assertNotNull(
                ProcArrayDump.ofWatch(procsWatch, w.lastLoopFrame, names)
                    .find("gProcScr_SSPageSlide"),
                "${w.label}: trace proc active at f${w.lastLoopFrame}",
            )

            // Frame 13 (endFrame): PageSlide_OnEnd clears inTransition, PROC_END unblocks parent.
            h.engine.run(root)

            assertFalse(h.state.inTransition, "${w.label}: inTransition cleared on end")
            assertEquals(
                0,
                ssWatch.u8(w.endFrame, SS_IN_TRANSITION),
                "${w.label}: trace inTransition == 0 at f${w.endFrame}",
            )
            assertNull(h.engine.find(h.effects.pageSlideScript), "${w.label}: proc ended")
            assertNull(
                ProcArrayDump.ofWatch(procsWatch, w.endFrame, names)
                    .find("gProcScr_SSPageSlide"),
                "${w.label}: trace proc ended at f${w.endFrame}",
            )
            assertEquals(0, root.lockCnt, "${w.label}: parent unblocked")

            val endEwram = run.region("r%05d".format(w.endFrame), "ewram")
            assertPageRegionMatches(h, endEwram, "${w.label} f${w.endFrame}")
            assertEquals(
                0,
                endEwram[G_STATSCREEN - GbaMem.EWRAM + SS_IN_TRANSITION].toInt() and 0xFF,
                "${w.label}: end dump inTransition == 0",
            )
        }
    }

    private fun assertPageRegionMatches(h: Harness, ewram: ByteArray, label: String) {
        val bg0Off = BG0_TILEMAP - GbaMem.EWRAM
        val bg2Off = bg0Off + 2 * 0x800
        val bg0 = h.hardware.mapBuffer(0)
        val bg2 = h.hardware.mapBuffer(2)
        for (row in PAGE_Y until PAGE_Y + PAGE_H) {
            for (col in PAGE_X until PAGE_X + PAGE_W) {
                val idx = row * 32 + col
                assertEquals(
                    u16(ewram, bg0Off + idx * 2),
                    bg0[idx].toInt() and 0xFFFF,
                    "$label BG0($col,$row)",
                )
                assertEquals(
                    u16(ewram, bg2Off + idx * 2),
                    bg2[idx].toInt() and 0xFFFF,
                    "$label BG2($col,$row)",
                )
            }
        }
    }

    private fun assertFullBg0Bg2Matches(h: Harness, ewram: ByteArray, label: String) {
        for (bg in listOf(0, 2)) {
            val tmOff = BG0_TILEMAP - GbaMem.EWRAM + bg * 0x800
            val buf = h.hardware.mapBuffer(bg)
            for (i in buf.indices) {
                assertEquals(
                    u16(ewram, tmOff + i * 2),
                    buf[i].toInt() and 0xFFFF,
                    "$label BG$bg[$i]",
                )
            }
        }
    }

    private companion object {
        const val RUN = "ram_trace_prologue_statscreen"
        const val LOOP_STEPS = 13

        const val KEY_RIGHT = StatScreenEffects.DPAD_RIGHT
        const val KEY_LEFT = StatScreenEffects.DPAD_LEFT

        const val PAGE_X = 12
        const val PAGE_Y = 2
        const val PAGE_W = 18
        const val PAGE_H = 18

        const val G_STATSCREEN = 0x02003BFC
        const val G_UI_TM_SCRATCH_A = 0x02003D2C
        const val G_UI_TM_SCRATCH_C = 0x0200472C
        const val BG0_TILEMAP = 0x02022CA8
        const val S_MODIFIED_BGS = 0x0300000D

        const val SS_IN_TRANSITION = 0x08
        const val SS_HELP = 0x14

        const val EFF_NEW_ITEM = 0x4A
        const val EFF_TIMER = 0x4C
        const val EFF_KEY = 0x52

        val SLIDE_WINDOWS = listOf(
            SlideWindow(
                "Eirika 0->1 RIGHT",
                1355, 1367, 1368, "f01350", 6 to "f01361", 1, KEY_RIGHT, 1,
            ),
            SlideWindow(
                "Eirika 1->2 RIGHT",
                1385, 1397, 1398, "f01380", 6 to "f01391", 2, KEY_RIGHT, 14,
            ),
            SlideWindow(
                "Eirika 2->1 LEFT",
                1415, 1427, 1428, "f01410", null, 1, KEY_LEFT, 27,
            ),
            SlideWindow(
                "Eirika 1->0 LEFT",
                1445, 1458, 1459, "f01440", null, 0, KEY_LEFT, 40,
            ),
            SlideWindow(
                "Seth 0->1 RIGHT",
                1795, 1808, 1809, "f01790", null, 1, KEY_RIGHT, 53,
            ),
            SlideWindow(
                "Seth 1->0 LEFT",
                1975, 1988, 1989, "r01961", null, 0, KEY_LEFT, 66,
            ),
            SlideWindow(
                "Soldier 1 0->1 RIGHT",
                2115, 2127, 2128, "f02110", null, 1, KEY_RIGHT, 79,
            ),
        )

        fun u8(b: ByteArray, o: Int): Int = b[o].toInt() and 0xFF
        fun u16(b: ByteArray, o: Int): Int = u8(b, o) or (u8(b, o + 1) shl 8)
        fun u32(b: ByteArray, o: Int): Int = u16(b, o) or (u16(b, o + 2) shl 16)
    }
}
