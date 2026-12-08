package fe8.testing

import fe8.game.RomView
import fe8.game.bm.UnitTable
import fe8.game.statscreen.StatScreenEffectState
import fe8.game.statscreen.StatScreenEffects
import fe8.game.statscreen.StatScreenState
import gba.core.VerifiesPort
import gba.testkit.GbaMem
import gba.testkit.ReferenceData
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.block
import gbafe.proc.ProcScripts.repeat
import gbafe.render.BgHardware
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Differential tests for `IS-1g` ([StatScreenEffects] unit slide and `ClearSlide`) against
 * `ram_trace_prologue_statscreen` (`IS-cap1`), covering:
 * - `FindNextUnit`: forward/backward Blue faction cycling (`Eirika <-> Seth`) with
 *   `sStatScreenInfo.config == 0x1F`.
 * - `StartUnitSlide`, `UnitSlide_InitFadeOut`, `UnitSlide_FadeOutLoop`, `UnitSlide_SetNewUnit`,
 *   `UnitSlide_InitFadeIn`, `UnitSlide_FadeInLoop`, and `ClearSlide` across all 3 unit slide
 *   windows:
 *   - `DOWN` (`+1`) Eirika -> Seth (`f1475..1488`, `StatScreen_Display` at `f1480`)
 *   - `UP` (`-1`) Seth -> Eirika (`f1505..1518`, `StatScreen_Display` at `f1510`)
 *   - `DOWN` (`+1`) Eirika -> Seth (`f1535..1548`, `StatScreen_Display` at `f1540`)
 * - `ClearSlide` at init (`f01325 -> call_StatScreen_Display_1_entry`, `mu == null`) and at the
 *   end of each unit slide (`r01488`, `r01518`, `r01548`, `mu != null`).
 *
 * `gProcScr_SSUnitSlide` remains `Transcribed` (command indices and proc lifetimes are checked
 * against the `procs` watch here and in [StatScreenInventoryTest]).
 * `FindNextUnit` is `Partially ported` because Red/Green factions and non-valid/config-skip/egg
 * branches are unexercised in `IS-cap1`.
 */
class StatScreenUnitSlideDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val romFile = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
        "baserom.gba",
    )

    private data class UnitSlideWindow(
        val label: String,
        val preDump: String,
        val startFrame: Int,
        val fadeOutEndFrame: Int,
        val displayCallFrame: Int,
        val fadeInStartFrame: Int,
        val fadeInEndFrame: Int,
        val yieldFrame: Int,
        val endFrame: Int,
        val sourceUnitId: Int,
        val targetUnitId: Int,
        val targetUnitAddr: Int,
        val direction: Int,
        val initFadeOutCallIndex: Int,
    )

    private class Harness(romBytes: ByteArray) {
        val rom = RomView.ofRom(romBytes)
        val engine = ProcEngine()
        val hardware = BgHardware()
        val state = StatScreenState()
        val units = UnitTable(rom)

        val playedSounds = mutableListOf<Int>()
        val muPositions = mutableListOf<Pair<Int, Int>>()
        val displayProcArgs = mutableListOf<Proc?>()
        var endGlowCalls = 0
        var startGlowCalls = 0
        var statScreenProc: Proc? = null

        val effects = StatScreenEffects(
            engine = engine,
            hardware = hardware,
            state = state,
            units = units,
            lcd = hardware.lcd,
        ).also { fx ->
            fx.hooks.playSoundEffect = { playedSounds.add(it) }
            fx.hooks.setMuScreenPosition = { mu, x, y ->
                assertSame(state.mu, mu)
                muPositions.add(x to y)
            }
            fx.hooks.statScreenDisplay = { proc ->
                displayProcArgs.add(proc)
            }
            fx.hooks.findStatScreenProc = { statScreenProc }
            fx.hooks.endGlowBlendCtrl = { endGlowCalls++ }
            fx.hooks.startGlowBlendCtrl = { startGlowCalls++ }
        }

        fun seedFrom(ewram: ByteArray, iwram: ByteArray) {
            units.loadFrom(ewram)
            hardware.lcd.readFrom(iwram, G_LCD_CONTROL - GbaMem.IWRAM)
            state.info.unk00 = u8(ewram, S_STATSCREEN_INFO - GbaMem.EWRAM)
            state.info.unitId = u8(ewram, S_STATSCREEN_INFO - GbaMem.EWRAM + 1)
            state.info.config = u16(ewram, S_STATSCREEN_INFO - GbaMem.EWRAM + 2)
            state.unit = addrToUnitId(u32(ewram, G_STATSCREEN + SS_UNIT - GbaMem.EWRAM))
            state.yDispOff = s16(ewram, G_STATSCREEN + SS_Y_DISP_OFF - GbaMem.EWRAM)
            state.inTransition = u8(ewram, G_STATSCREEN + SS_IN_TRANSITION - GbaMem.EWRAM) != 0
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
            run.hasWatch("procs") && run.hasWatch("statscreen"),
            "$RUN lacks procs/statscreen watches",
        )
        return Triple(run, names, romFile.readBytes())
    }

    @Test
    @VerifiesPort("FindNextUnit")
    fun `findNextUnit cycles Blue units forward and backward matching IS-cap1`() {
        val (run, _, romBytes) = openContext()
        val ssWatch = run.watch("statscreen")
        val callsFile = File(ref.root, "$RUN/calls.txt")
        assumeTrue(callsFile.isFile, "$RUN has no calls.txt")
        val displayFrames = callsFile.readLines()
            .filter { it.startsWith("call_StatScreen_Display_") && it.contains("_entry ") }
            .map { it.split(" ")[1].toInt() }

        for (w in SLIDE_WINDOWS) {
            val h = Harness(romBytes)
            h.seedFrom(run.region(w.preDump, "ewram"), run.region(w.preDump, "iwram"))
            assertEquals(0x1F, h.state.info.config, "${w.label}: STATSCREEN_CONFIG_MAP")
            assertEquals(w.sourceUnitId, h.state.unit, "${w.label}: source unit")

            val next = h.effects.findNextUnit(w.sourceUnitId, w.direction)
            assertEquals(w.targetUnitId, next, "${w.label}: FindNextUnit(${w.direction})")
            assertEquals(
                w.targetUnitAddr,
                ssWatch.u32(w.displayCallFrame, SS_UNIT),
                "${w.label}: watch target unit at f${w.displayCallFrame}",
            )
            assertTrue(
                w.displayCallFrame in displayFrames,
                "${w.label}: StatScreen_Display called at f${w.displayCallFrame}",
            )
        }

        // Check opposite wrap-around directions on the Prologue roster (Seth=1, Eirika=2).
        val h = Harness(romBytes)
        h.seedFrom(run.region("f01470", "ewram"), run.region("f01470", "iwram"))
        assertEquals(UNIT_EIRIKA, h.effects.findNextUnit(UNIT_SETH, +1))
        assertEquals(UNIT_SETH, h.effects.findNextUnit(UNIT_EIRIKA, -1))
    }

    @Test
    @VerifiesPort("StartUnitSlide")
    fun `startUnitSlide starts blocking gProcScr_SSUnitSlide and plays SONG_C8`() {
        val (run, names, romBytes) = openContext()
        val procsWatch = run.watch("procs")

        for (w in SLIDE_WINDOWS) {
            val h = Harness(romBytes)
            h.seedFrom(run.region(w.preDump, "ewram"), run.region(w.preDump, "iwram"))
            val parent = h.engine.start(ProcScript("gProcScr_StatScreen", listOf(block())), 2)

            h.effects.startUnitSlide(w.targetUnitId, w.direction, parent)

            assertEquals(
                listOf(StatScreenEffects.SONG_C8),
                h.playedSounds,
                "${w.label}: SONG_C8 played",
            )
            val slideProc = h.engine.find(h.effects.unitSlideScript)
            assertNotNull(slideProc, "${w.label}: gProcScr_SSUnitSlide started")
            assertSame(parent, slideProc!!.parent, "${w.label}: parent link")
            assertEquals(1, parent.lockCnt, "${w.label}: parent locked")
            assertEquals(1, slideProc.scrCur, "${w.label}: paused at initial PROC_YIELD")

            val eff = slideProc.state as StatScreenEffectState
            assertEquals(w.targetUnitId, eff.newItem, "${w.label}: eff.newItem")
            assertEquals(w.direction, eff.direction, "${w.label}: eff.direction")

            val watched = ProcArrayDump.ofWatch(procsWatch, w.startFrame, names)
                .find("gProcScr_SSUnitSlide")!!
            assertEquals(eff.newItem, watched.u16(EFF_NEW_ITEM), "${w.label}: watch newItem")
            assertEquals(eff.direction, watched.u32(EFF_DIRECTION), "${w.label}: watch direction")
        }
    }

    @Test
    @VerifiesPort("UnitSlide_InitFadeOut")
    fun `unitSlideInitFadeOut matches call_UnitSlide_InitFadeOut dumps across all 3 windows`() {
        val (run, _, romBytes) = openContext()

        for (w in SLIDE_WINDOWS) {
            val idx = w.initFadeOutCallIndex
            val entryEwram = run.region("call_UnitSlide_InitFadeOut_${idx}_entry", "ewram")
            val entryIwram = run.region("call_UnitSlide_InitFadeOut_${idx}_entry", "iwram")
            val exitEwram = run.region("call_UnitSlide_InitFadeOut_${idx}_exit", "ewram")
            val exitIwram = run.region("call_UnitSlide_InitFadeOut_${idx}_exit", "iwram")

            val h = Harness(romBytes)
            h.seedFrom(entryEwram, entryIwram)
            h.state.inTransition = false

            val proc = h.engine.start(ProcScript("Dummy", listOf(block())), 2)
            proc.state = StatScreenEffectState().apply {
                newItem = w.targetUnitId
                direction = w.direction
            }

            h.effects.unitSlideInitFadeOut(proc)

            val eff = proc.state as StatScreenEffectState
            assertTrue(h.state.inTransition, "${w.label}: inTransition")
            assertEquals(4, eff.timer, "${w.label}: timer == 4")
            assertEquals(0, eff.yDispInit, "${w.label}: yDispInit == 0")
            assertEquals(
                if (w.direction > 0) -60 else 60,
                eff.yDispFinal,
                "${w.label}: yDispFinal",
            )
            assertEquals(
                u8(exitEwram, G_STATSCREEN + SS_IN_TRANSITION - GbaMem.EWRAM) != 0,
                h.state.inTransition,
                "${w.label}: exit EWRAM inTransition",
            )
            assertBgPrioritiesMatchIwram(h, exitIwram, "${w.label} InitFadeOut exit")
            assertEquals(
                u16(exitIwram, G_LCD_CONTROL + LCD_BLDCNT - GbaMem.IWRAM),
                h.hardware.lcd.bldcnt,
                "${w.label}: exit IWRAM BLDCNT",
            )
        }
    }

    @Test
    @VerifiesPort(
        "UnitSlide_FadeOutLoop",
        "UnitSlide_SetNewUnit",
        "UnitSlide_InitFadeIn",
        "UnitSlide_FadeInLoop",
        "ClearSlide",
    )
    fun `unit slide lifecycle matches watches, LCD blend, and MU positions across 3 windows`() {
        val (run, names, romBytes) = openContext()
        val procsWatch = run.watch("procs")
        val ssWatch = run.watch("statscreen")

        for (w in SLIDE_WINDOWS) {
            val h = Harness(romBytes)
            h.seedFrom(run.region(w.preDump, "ewram"), run.region(w.preDump, "iwram"))
            val muProc = h.engine.start(ProcScript("ProcScr_Mu", listOf(block())), 5)
            h.state.mu = muProc

            var launched = false
            val parentScript = ProcScript(
                "gProcScr_StatScreen",
                listOf(
                    repeat(
                        ProcFunc { proc ->
                            if (!launched) {
                                launched = true
                                h.effects.startUnitSlide(w.targetUnitId, w.direction, proc)
                            }
                        },
                    ),
                ),
            )
            val root = h.engine.start(parentScript, 2)
            h.statScreenProc = root

            // Steps 0..4: 5 UnitSlide_FadeOutLoop frames (f1475..1479, f1505..1509, f1535..1539).
            for (step in 0 until FADE_STEPS) {
                val frame = w.startFrame + step
                val prevYDisp = h.state.yDispOff
                h.engine.run(root)

                val expectedAlphaA = 4 + 3 * step
                val expectedAlphaB = 16 - expectedAlphaA
                assertTrue(h.state.inTransition, "${w.label} f$frame: inTransition")
                assertEquals(listOf(1, 3, 2, 0), bgPriorities(h), "${w.label} f$frame: bg prios")
                assertEquals(0x1768, h.hardware.lcd.bldcnt, "${w.label} f$frame: BLDCNT")
                assertEquals(expectedAlphaA, h.hardware.lcd.blendCoeffA, "${w.label} f$frame: EVA")
                assertEquals(expectedAlphaB, h.hardware.lcd.blendCoeffB, "${w.label} f$frame: EVB")

                if (step == 0) {
                    val startIwram = run.region("r%05d".format(frame), "iwram")
                    assertEquals(
                        u16(startIwram, G_LCD_CONTROL + LCD_BLDCNT - GbaMem.IWRAM),
                        h.hardware.lcd.bldcnt,
                        "${w.label} r%05d BLDCNT".format(frame),
                    )
                    assertEquals(
                        u8(startIwram, G_LCD_CONTROL + LCD_EVA - GbaMem.IWRAM),
                        h.hardware.lcd.blendCoeffA,
                        "${w.label} r%05d EVA".format(frame),
                    )
                    assertEquals(
                        u8(startIwram, G_LCD_CONTROL + LCD_EVB - GbaMem.IWRAM),
                        h.hardware.lcd.blendCoeffB,
                        "${w.label} r%05d EVB".format(frame),
                    )
                }

                assertEquals(
                    80 to (138 + prevYDisp),
                    h.muPositions.last(),
                    "${w.label} f$frame: MU screen pos",
                )
                assertEquals(
                    watchedMuPos(procsWatch, frame),
                    h.muPositions.last(),
                    "${w.label} f$frame: watch MU pos",
                )
                assertEquals(
                    s16(ssWatch, frame, SS_Y_DISP_OFF),
                    h.state.yDispOff,
                    "${w.label} f$frame: yDispOff",
                )

                val slideProc = h.engine.find(h.effects.unitSlideScript)!!
                val eff = slideProc.state as StatScreenEffectState
                val watchedSlide = ProcArrayDump.ofWatch(procsWatch, frame, names)
                    .find("gProcScr_SSUnitSlide")!!
                assertEquals(
                    watchedSlide.u16(EFF_TIMER).toShort().toInt(),
                    eff.timer,
                    "${w.label} f$frame: timer",
                )
                assertEquals(4, slideProc.scrCur, "${w.label} f$frame: scrCur")
                assertEquals(watchedSlide.scrCur, slideProc.scrCur, "${w.label} f$frame: watch cur")
                assertEquals(
                    step == FADE_STEPS - 1,
                    slideProc.idleCb == null,
                    "${w.label} f$frame: Proc_Break on final fade-out step",
                )
            }
            assertEquals(1, h.endGlowCalls, "${w.label}: EndGlowBlendCtrl called once")
            assertTrue(
                h.displayProcArgs.isEmpty(),
                "${w.label}: Display not called during fade-out",
            )

            // Step 5: UnitSlide_SetNewUnit (GBA displayCallFrame) + UnitSlide_InitFadeIn +
            // FadeInLoop step 0 (GBA fadeInStartFrame; VBlank spans 2 extra frames mid-Display).
            val prevYDispAtSwitch = h.state.yDispOff
            h.engine.run(root)

            assertEquals(w.targetUnitId, h.state.unit, "${w.label}: unit switched")
            assertEquals(
                w.targetUnitAddr,
                ssWatch.u32(w.displayCallFrame, SS_UNIT),
                "${w.label}: watch unit at f${w.displayCallFrame}",
            )
            assertEquals(1, h.displayProcArgs.size, "${w.label}: StatScreen_Display called once")
            assertSame(root, h.displayProcArgs.single(), "${w.label}: StatScreen_Display arg")

            val fadeIn0Proc = h.engine.find(h.effects.unitSlideScript)!!
            val fadeIn0Eff = fadeIn0Proc.state as StatScreenEffectState
            val watchedFadeIn0 = ProcArrayDump.ofWatch(procsWatch, w.fadeInStartFrame, names)
                .find("gProcScr_SSUnitSlide")!!
            assertEquals(
                if (w.direction > 0) 60 else -60,
                fadeIn0Eff.yDispInit,
                "${w.label} f${w.fadeInStartFrame}: fadeIn yDispInit",
            )
            assertEquals(0, fadeIn0Eff.yDispFinal, "${w.label}: fadeIn yDispFinal")
            assertEquals(15, h.hardware.lcd.blendCoeffA, "${w.label}: fadeIn0 EVA")
            assertEquals(1, h.hardware.lcd.blendCoeffB, "${w.label}: fadeIn0 EVB")
            assertEquals(0x1768, h.hardware.lcd.bldcnt, "${w.label}: fadeIn0 BLDCNT")
            assertEquals(
                80 to (138 + prevYDispAtSwitch),
                h.muPositions.last(),
                "${w.label} f${w.fadeInStartFrame}: MU pos",
            )
            assertEquals(
                watchedMuPos(procsWatch, w.fadeInStartFrame),
                h.muPositions.last(),
                "${w.label} f${w.fadeInStartFrame}: watch MU pos",
            )
            assertEquals(
                s16(ssWatch, w.fadeInStartFrame, SS_Y_DISP_OFF),
                h.state.yDispOff,
                "${w.label} f${w.fadeInStartFrame}: yDispOff",
            )
            assertEquals(
                watchedFadeIn0.u16(EFF_TIMER).toShort().toInt(),
                fadeIn0Eff.timer,
                "${w.label} f${w.fadeInStartFrame}: timer",
            )
            assertEquals(7, fadeIn0Proc.scrCur, "${w.label} f${w.fadeInStartFrame}: scrCur")

            // Steps 6..9: remaining 4 UnitSlide_FadeInLoop frames.
            for (k in 1 until FADE_STEPS) {
                val frame = w.fadeInStartFrame + k
                val prevYDisp = h.state.yDispOff
                h.engine.run(root)

                val alphaB = 1 + 3 * k
                val alphaA = 16 - alphaB
                assertEquals(alphaA, h.hardware.lcd.blendCoeffA, "${w.label} f$frame: EVA")
                assertEquals(alphaB, h.hardware.lcd.blendCoeffB, "${w.label} f$frame: EVB")
                assertEquals(
                    80 to (138 + prevYDisp),
                    h.muPositions.last(),
                    "${w.label} f$frame: MU pos",
                )
                assertEquals(
                    watchedMuPos(procsWatch, frame),
                    h.muPositions.last(),
                    "${w.label} f$frame: watch MU pos",
                )
                assertEquals(
                    s16(ssWatch, frame, SS_Y_DISP_OFF),
                    h.state.yDispOff,
                    "${w.label} f$frame: yDispOff",
                )

                val slideProc = h.engine.find(h.effects.unitSlideScript)!!
                val eff = slideProc.state as StatScreenEffectState
                val watchedSlide = ProcArrayDump.ofWatch(procsWatch, frame, names)
                    .find("gProcScr_SSUnitSlide")!!
                assertEquals(
                    watchedSlide.u16(EFF_TIMER).toShort().toInt(),
                    eff.timer,
                    "${w.label} f$frame: timer",
                )
                assertEquals(watchedSlide.scrCur, slideProc.scrCur, "${w.label} f$frame: scrCur")
                assertEquals(
                    frame == w.fadeInEndFrame,
                    slideProc.idleCb == null,
                    "${w.label} f$frame: Proc_Break on final fade-in step",
                )
            }

            // Step 10: PROC_YIELD (f1487, f1517, f1547).
            val muCountBeforeYield = h.muPositions.size
            h.engine.run(root)
            val yieldProc = h.engine.find(h.effects.unitSlideScript)!!
            assertEquals(muCountBeforeYield, h.muPositions.size, "${w.label}: yield keeps MU pos")
            assertEquals(8, yieldProc.scrCur, "${w.label} f${w.yieldFrame}: scrCur == 8")
            assertEquals(
                ProcArrayDump.ofWatch(procsWatch, w.yieldFrame, names)
                    .find("gProcScr_SSUnitSlide")!!.scrCur,
                yieldProc.scrCur,
                "${w.label} f${w.yieldFrame}: watch scrCur",
            )
            assertTrue(h.state.inTransition, "${w.label} f${w.yieldFrame}: still inTransition")

            // Step 11: StartGlowBlendCtrl, ClearSlide, PROC_END (f1488, f1518, f1548).
            h.engine.run(root)
            val endIwram = run.region("r%05d".format(w.endFrame), "iwram")

            assertEquals(1, h.startGlowCalls, "${w.label}: StartGlowBlendCtrl called once")
            assertEquals(80 to 138, h.muPositions.last(), "${w.label} f${w.endFrame}: MU reset")
            assertEquals(
                watchedMuPos(procsWatch, w.endFrame),
                h.muPositions.last(),
                "${w.label} f${w.endFrame}: watch MU reset",
            )
            assertBgPrioritiesMatchIwram(h, endIwram, "${w.label} f${w.endFrame}")
            assertEquals(0, h.hardware.lcd.bldcnt and 0xC0, "${w.label}: BLDCNT effect cleared")
            assertEquals(0x10, h.hardware.lcd.blendCoeffA, "${w.label}: EVA == 0x10")
            assertEquals(0, h.hardware.lcd.blendCoeffB, "${w.label}: EVB == 0")
            assertEquals(0, h.hardware.lcd.blendY, "${w.label}: EVY == 0")
            assertFalse(h.state.inTransition, "${w.label} f${w.endFrame}: inTransition == false")
            assertEquals(
                0,
                ssWatch.u8(w.endFrame, SS_IN_TRANSITION),
                "${w.label} f${w.endFrame}: watch inTransition == 0",
            )
            assertNull(h.engine.find(h.effects.unitSlideScript), "${w.label}: proc ended")
            assertNull(
                ProcArrayDump.ofWatch(procsWatch, w.endFrame, names)
                    .find("gProcScr_SSUnitSlide"),
                "${w.label} f${w.endFrame}: watch proc ended",
            )
            assertEquals(0, root.lockCnt, "${w.label}: parent unblocked")
        }
    }

    @Test
    @VerifiesPort("ClearSlide")
    fun `clearSlide matches init f1325 to Display 1 entry and unit-slide end dumps`() {
        val (run, _, romBytes) = openContext()

        // Init path (StatScreen_InitDisplay -> ClearSlide with state.mu == null).
        val hInit = Harness(romBytes)
        hInit.hardware.lcd.readFrom(run.region("f01325", "iwram"), G_LCD_CONTROL - GbaMem.IWRAM)
        hInit.state.mu = null
        hInit.state.inTransition = true

        hInit.effects.clearSlide(null)

        val display1EntryIwram = run.region("call_StatScreen_Display_1_entry", "iwram")
        assertTrue(hInit.muPositions.isEmpty(), "ClearSlide skips MU when state.mu == null")
        assertBgPrioritiesMatchIwram(hInit, display1EntryIwram, "InitDisplay ClearSlide")
        assertEquals(
            u16(display1EntryIwram, G_LCD_CONTROL + LCD_BLDCNT - GbaMem.IWRAM),
            hInit.hardware.lcd.bldcnt,
            "InitDisplay ClearSlide BLDCNT",
        )
        assertEquals(
            u8(display1EntryIwram, G_LCD_CONTROL + LCD_EVA - GbaMem.IWRAM),
            hInit.hardware.lcd.blendCoeffA,
            "InitDisplay ClearSlide EVA",
        )
        assertEquals(
            u8(display1EntryIwram, G_LCD_CONTROL + LCD_EVB - GbaMem.IWRAM),
            hInit.hardware.lcd.blendCoeffB,
            "InitDisplay ClearSlide EVB",
        )
        assertEquals(
            u8(display1EntryIwram, G_LCD_CONTROL + LCD_EVY - GbaMem.IWRAM),
            hInit.hardware.lcd.blendY,
            "InitDisplay ClearSlide EVY",
        )
        assertFalse(hInit.state.inTransition, "InitDisplay ClearSlide inTransition == false")

        // End path across all 3 unit slide end frames (state.mu != null).
        for (w in SLIDE_WINDOWS) {
            val hEnd = Harness(romBytes)
            hEnd.hardware.lcd.readFrom(
                run.region("r%05d".format(w.displayCallFrame), "iwram"),
                G_LCD_CONTROL - GbaMem.IWRAM,
            )
            hEnd.state.mu = hEnd.engine.start(ProcScript("ProcScr_Mu", listOf(block())), 5)
            hEnd.state.inTransition = true

            hEnd.effects.clearSlide(null)

            val endIwram = run.region("r%05d".format(w.endFrame), "iwram")
            assertEquals(listOf(80 to 138), hEnd.muPositions, "${w.label}: ClearSlide MU pos")
            assertBgPrioritiesMatchIwram(hEnd, endIwram, "${w.label} ClearSlide end")
            assertEquals(0, hEnd.hardware.lcd.bldcnt and 0xC0, "${w.label}: ClearSlide blend none")
            assertEquals(0x10, hEnd.hardware.lcd.blendCoeffA, "${w.label}: ClearSlide EVA")
            assertEquals(0, hEnd.hardware.lcd.blendCoeffB, "${w.label}: ClearSlide EVB")
            assertEquals(0, hEnd.hardware.lcd.blendY, "${w.label}: ClearSlide EVY")
            assertFalse(hEnd.state.inTransition, "${w.label}: ClearSlide inTransition == false")
        }
    }

    private fun bgPriorities(h: Harness): List<Int> =
        (0..3).map { h.hardware.lcd.bgCnt[it] and 3 }

    private fun assertBgPrioritiesMatchIwram(h: Harness, iwram: ByteArray, label: String) {
        val expected = (0..3).map { bg ->
            u16(iwram, G_LCD_CONTROL + LCD_BG0CNT + 4 * bg - GbaMem.IWRAM) and 3
        }
        assertEquals(expected, bgPriorities(h), "$label BG priorities")
    }

    private fun watchedMuPos(procs: gba.testkit.WatchTrace, step: Int): Pair<Int, Int> {
        val mu = ProcArrayDump.ofWatch(procs, step, ProcArrayDump.romNames())
            .find("ProcScr_Mu")!!
        val x = mu.u16(MU_X_Q4).toShort().toInt() shr 4
        val y = mu.u16(MU_Y_Q4).toShort().toInt() shr 4
        return x to y
    }

    private companion object {
        const val RUN = "ram_trace_prologue_statscreen"
        const val FADE_STEPS = 5

        const val UNIT_SETH = 0x01
        const val UNIT_EIRIKA = 0x02
        const val ADDR_UNIT_SETH = 0x0202BE4C
        const val ADDR_UNIT_EIRIKA = 0x0202BE94

        const val G_STATSCREEN = 0x02003BFC
        const val S_STATSCREEN_INFO = 0x0203E764
        const val G_LCD_CONTROL = 0x03003080

        const val SS_Y_DISP_OFF = 0x06
        const val SS_IN_TRANSITION = 0x08
        const val SS_UNIT = 0x0C

        const val EFF_DIRECTION = 0x38
        const val EFF_NEW_ITEM = 0x4A
        const val EFF_TIMER = 0x4C

        const val MU_X_Q4 = 0x4C
        const val MU_Y_Q4 = 0x4E

        const val LCD_BG0CNT = 0x0C
        const val LCD_BLDCNT = 0x3C
        const val LCD_EVA = 0x44
        const val LCD_EVB = 0x45
        const val LCD_EVY = 0x46

        val SLIDE_WINDOWS = listOf(
            UnitSlideWindow(
                label = "DOWN Eirika->Seth",
                preDump = "f01470",
                startFrame = 1475,
                fadeOutEndFrame = 1479,
                displayCallFrame = 1480,
                fadeInStartFrame = 1482,
                fadeInEndFrame = 1486,
                yieldFrame = 1487,
                endFrame = 1488,
                sourceUnitId = UNIT_EIRIKA,
                targetUnitId = UNIT_SETH,
                targetUnitAddr = ADDR_UNIT_SETH,
                direction = +1,
                initFadeOutCallIndex = 1,
            ),
            UnitSlideWindow(
                label = "UP Seth->Eirika",
                preDump = "f01500",
                startFrame = 1505,
                fadeOutEndFrame = 1509,
                displayCallFrame = 1510,
                fadeInStartFrame = 1512,
                fadeInEndFrame = 1516,
                yieldFrame = 1517,
                endFrame = 1518,
                sourceUnitId = UNIT_SETH,
                targetUnitId = UNIT_EIRIKA,
                targetUnitAddr = ADDR_UNIT_EIRIKA,
                direction = -1,
                initFadeOutCallIndex = 2,
            ),
            UnitSlideWindow(
                label = "DOWN Eirika->Seth 2",
                preDump = "f01530",
                startFrame = 1535,
                fadeOutEndFrame = 1539,
                displayCallFrame = 1540,
                fadeInStartFrame = 1542,
                fadeInEndFrame = 1546,
                yieldFrame = 1547,
                endFrame = 1548,
                sourceUnitId = UNIT_EIRIKA,
                targetUnitId = UNIT_SETH,
                targetUnitAddr = ADDR_UNIT_SETH,
                direction = +1,
                initFadeOutCallIndex = 3,
            ),
        )

        fun addrToUnitId(addr: Int): Int = when (addr) {
            ADDR_UNIT_SETH -> UNIT_SETH
            ADDR_UNIT_EIRIKA -> UNIT_EIRIKA
            else -> error("Unexpected unit addr: 0x${addr.toString(16)}")
        }

        fun u8(b: ByteArray, o: Int): Int = b[o].toInt() and 0xFF
        fun u16(b: ByteArray, o: Int): Int = u8(b, o) or (u8(b, o + 1) shl 8)
        fun s16(b: ByteArray, o: Int): Int = u16(b, o).toShort().toInt()
        fun u32(b: ByteArray, o: Int): Int = u16(b, o) or (u16(b, o + 2) shl 16)
        fun s16(trace: gba.testkit.WatchTrace, step: Int, o: Int): Int =
            trace.u16(step, o).toShort().toInt()
    }
}
