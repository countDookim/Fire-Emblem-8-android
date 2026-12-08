package fe8.testing

import fe8.game.RomView
import fe8.game.statscreen.StatScreenChrome
import fe8.game.statscreen.StatScreenEffectState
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
import gbafe.render.LcdControl
import gbafe.render.OamBuffer
import gbafe.render.SpriteLayers
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Differential tests for `IS-1j` (`GlowBlendCtrl` and `BgOffCtrl` in [StatScreenChrome]) against
 * `ram_trace_prologue_statscreen` (`IS-cap1`), covering:
 * - `GlowBlendCtrl_OnInit`, `GlowBlendCtrl_OnLoop`, `StartGlowBlendCtrl`, `EndGlowBlendCtrl`:
 *   all 5 active windows (`f1333..1474`, `f1488..1504`, `f1518..1534`, `f1548..1997`,
 *   `f2094..2147`), full `0 -> 0x40 -> 0` oscillation cycles, `EndGlowBlendCtrl` at unit slide
 *   starts (`f1475`, `f1505`, `f1535`), and `StartGlowBlendCtrl` at unit slide finishes (`f1487`
 *   yield -> `f1488`, `f1517` yield -> `f1518`, `f1547` yield -> `f1548`), comparing `timer` /
 *   `blendDirection` against `procs` watch and `DISPCNT` / `BLDCNT` / `BLDALPHA` against
 *   IWRAM/IO dumps.
 * - `BgOffCtrl_OnLoop`: both sessions (`f1333..1997` and `f2094..2147`), especially unit slides
 *   (`f1475..1488`, `f1505..1518`, `f1535..1548`) where `yDispOff != 0` drives `BG0VOFS` /
 *   `BG2VOFS` = `(-yDispOff) and 0xFF` against IWRAM/IO dumps.
 *
 * `gProcScr_SSGlowyBlendCtrl` and `gProcScr_SSBgOffsetCtrl` remain `Transcribed` (command indices
 * and proc lifetimes are checked against the `procs` watch here and in
 * [StatScreenInventoryTest]).
 */
class StatScreenGlowAndBgOffDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val romFile = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
        "baserom.gba",
    )

    private class Harness(
        romBytes: ByteArray,
        lcdOverride: LcdControl? = null,
    ) {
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
            lcd = lcdOverride,
        )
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
            "$RUN lacks required watches",
        )
        return Triple(run, names, romFile.readBytes())
    }

    @Test
    @VerifiesPort(
        "GlowBlendCtrl_OnInit",
        "GlowBlendCtrl_OnLoop",
        "StartGlowBlendCtrl",
        "EndGlowBlendCtrl",
    )
    fun `glowBlendCtrl matches procs watch, oscillation cycles, and LCD and IO dumps`() {
        val (run, names, romBytes) = openContext()
        val procsWatch = run.watch("procs")
        val dumpsByFrame = buildDumpMap(run)

        // Direct unit check for GlowBlendCtrl_OnInit preserving WIN0 and backdrop-A bits.
        run {
            val h = Harness(romBytes)
            h.hardware.lcd.readFrom(
                run.region("call_StatScreen_Display_1_exit", "iwram"),
                G_LCD_CONTROL - GbaMem.IWRAM,
            )
            val proc = h.engine.start(ProcScript("Dummy", listOf(block())), 3)
            val eff = StatScreenEffectState().apply {
                timer = 0x33
                blendDirection = 1
            }
            proc.state = eff

            h.chrome.glowBlendCtrlOnInit(proc)

            assertEquals(0x3F00, h.hardware.lcd.dispcnt, "OnInit DISPCNT preserves WIN0")
            assertEquals(0, eff.timer, "OnInit resets timer")
            assertEquals(0, eff.blendDirection, "OnInit resets blendDirection")
            assertEquals(0x0862, h.hardware.lcd.bldcnt, "OnInit BLDCNT BG1->BG3 + BD_A")
            assertEquals(0, h.hardware.lcd.blendCoeffA, "OnInit EVA == 0")
            assertEquals(0x10, h.hardware.lcd.blendCoeffB, "OnInit EVB == 0x10")
            assertEquals(0, h.hardware.lcd.blendY, "OnInit EVY == 0")
        }

        // Session 1: Eirika / Seth (f1333..1997), spanning 4 glow windows and 3 unit slides.
        val h1 = Harness(romBytes)
        h1.hardware.lcd.readFrom(
            run.region("call_StatScreen_Display_1_exit", "iwram"),
            G_LCD_CONTROL - GbaMem.IWRAM,
        )
        var started1 = false
        val root1 = h1.engine.start(
            ProcScript(
                "gProcScr_StatScreen",
                listOf(
                    repeat(
                        ProcFunc { proc ->
                            if (!started1) {
                                started1 = true
                                h1.engine.start(h1.chrome.glowBlendCtrlScript, proc)
                            }
                        },
                    ),
                ),
            ),
            2,
        )

        var observedPeaks = 0
        var observedTroughs = 0
        var prevSnapshot: Triple<Int, Int, Pair<Int, Int>>? = null

        for (step in 1333..1997) {
            when (step) {
                in UNIT_SLIDE_START_FRAMES -> {
                    // UnitSlide ends glow blend and disables BG1 before UnitSlide_InitFadeOut.
                    h1.chrome.endGlowBlendCtrl()
                    assertNull(h1.engine.find(h1.chrome.glowBlendCtrlScript), "f$step ended")
                    assertNull(
                        ProcArrayDump.ofWatch(procsWatch, step, names).find(GLOW_PROC_NAME),
                        "f$step watch ended",
                    )
                    assertEquals(0x3D00, h1.hardware.lcd.dispcnt, "f$step DISPCNT BG1 off")
                    val initIdx = UNIT_SLIDE_START_FRAMES.indexOf(step) + 1
                    val initEntryIw = run.region(
                        "call_UnitSlide_InitFadeOut_${initIdx}_entry",
                        "iwram",
                    )
                    assertEquals(
                        u16(initEntryIw, G_LCD_CONTROL + LCD_DISPCNT - GbaMem.IWRAM),
                        h1.hardware.lcd.dispcnt,
                        "f$step DISPCNT matches UnitSlide_InitFadeOut_${initIdx}_entry",
                    )
                    // Simulate UnitSlide setting blend targets (BLDCNT=0x1768) for unit fade.
                    h1.hardware.lcd.setBlendTargetA(0, 0, 0, 1, 0)
                    h1.hardware.lcd.setBlendTargetB(1, 1, 1, 0, 1)
                    h1.hardware.lcd.setBlendConfig(1, 0x10, 0, 0)
                    prevSnapshot = snapshotLcd(h1.hardware.lcd)
                    continue
                }

                in UNIT_SLIDE_ACTIVE_BODY_FRAMES -> {
                    // GlowBlendCtrl stays absent while UnitSlide runs and yields (f1487/1517/1547).
                    assertNull(h1.engine.find(h1.chrome.glowBlendCtrlScript), "f$step inactive")
                    assertNull(
                        ProcArrayDump.ofWatch(procsWatch, step, names).find(GLOW_PROC_NAME),
                        "f$step watch inactive",
                    )
                    val dumpName = dumpsByFrame[step]
                    if (dumpName != null && dumpName.startsWith("f")) {
                        val io = run.region(dumpName, "io")
                        assertEquals(0x3D00, u16(io, IO_DISPCNT), "$dumpName IO DISPCNT BG1 off")
                    }
                    prevSnapshot = snapshotLcd(h1.hardware.lcd)
                    continue
                }

                in UNIT_SLIDE_END_FRAMES -> {
                    // After UnitSlide PROC_YIELD (f1487/1517/1547), f1488/1518/1548 calls
                    // StartGlowBlendCtrl() on PROC_TREE_3 and ClearSlide(), then tree 3 runs.
                    h1.chrome.startGlowBlendCtrl()
                    val spawned = h1.engine.find(h1.chrome.glowBlendCtrlScript)
                    assertNotNull(spawned, "f$step StartGlowBlendCtrl spawned proc")
                    assertEquals(3, spawned!!.rootIndex, "f$step started on PROC_TREE_3")
                    assertEquals(1, spawned.scrCur, "f$step paused at initial PROC_YIELD")
                    // ClearSlide SetDefaultColorEffects
                    h1.hardware.lcd.setBlendConfig(0, 0x10, 0, 0)
                    h1.engine.run(h1.engine.root(3))
                }

                in GLOW_SKIPPED_FRAMES -> {
                    // GBA PageSlide DisplayPage VBlank overrun skipped tree 3 on this frame.
                    val watched = ProcArrayDump.ofWatch(procsWatch, step, names)
                        .find(GLOW_PROC_NAME)!!
                    val glowProc = h1.engine.find(h1.chrome.glowBlendCtrlScript)!!
                    val eff = glowProc.state as StatScreenEffectState
                    assertEquals(watched.s16(GLOW_TIMER), eff.timer, "f$step skipped timer")
                    assertEquals(watched.s16(GLOW_DIR), eff.blendDirection, "f$step skipped dir")
                    prevSnapshot = snapshotLcd(h1.hardware.lcd)
                    continue
                }

                else -> {
                    if (step < 1475) {
                        h1.engine.run(root1)
                    } else {
                        h1.engine.run(h1.engine.root(3))
                    }
                }
            }

            val glowProc = h1.engine.find(h1.chrome.glowBlendCtrlScript)
            assertNotNull(glowProc, "f$step glow proc live")
            val eff = glowProc!!.state as StatScreenEffectState
            val watched = ProcArrayDump.ofWatch(procsWatch, step, names).find(GLOW_PROC_NAME)!!
            assertEquals(watched.scrCur, glowProc.scrCur, "f$step scrCur")
            assertEquals(watched.s16(GLOW_TIMER), eff.timer, "f$step timer")
            assertEquals(watched.s16(GLOW_DIR), eff.blendDirection, "f$step blendDirection")

            if (eff.timer == 0x40 && eff.blendDirection == 1) observedPeaks++
            if (eff.timer == 0 && eff.blendDirection == 0) observedTroughs++

            if (step < 1995) {
                assertEquals(0x3F00, h1.hardware.lcd.dispcnt, "f$step DISPCNT")
                assertEquals(0x0862, h1.hardware.lcd.bldcnt, "f$step BLDCNT")
            }
            assertEquals(eff.timer ushr 3, h1.hardware.lcd.blendCoeffA, "f$step EVA")
            assertEquals(0x10, h1.hardware.lcd.blendCoeffB, "f$step EVB")

            val dumpName = dumpsByFrame[step]
            if (dumpName != null) {
                assertGlowMatchesDump(run, dumpName, h1.hardware.lcd, prevSnapshot, step < 1995)
            }
            prevSnapshot = snapshotLcd(h1.hardware.lcd)
        }

        // Peaks at f1396, f1611, f1739, f1868, f1997; troughs at f1461, f1675, f1804, f1932.
        assertEquals(5, observedPeaks, "observed 5 full 0x40 oscillation peaks")
        assertEquals(4, observedTroughs, "observed 4 full 0 oscillation troughs")

        // Session 2: Enemy Soldier 1 (f2094..2147).
        val h2 = Harness(romBytes)
        h2.hardware.lcd.readFrom(
            run.region("call_StatScreen_Display_5_exit", "iwram"),
            G_LCD_CONTROL - GbaMem.IWRAM,
        )
        var started2 = false
        val root2 = h2.engine.start(
            ProcScript(
                "gProcScr_StatScreen",
                listOf(
                    repeat(
                        ProcFunc { proc ->
                            if (!started2) {
                                started2 = true
                                h2.engine.start(h2.chrome.glowBlendCtrlScript, proc)
                            }
                        },
                    ),
                ),
            ),
            2,
        )

        var prevSnapshot2: Triple<Int, Int, Pair<Int, Int>>? = null
        for (step in 2094..2147) {
            h2.engine.run(root2)

            val glowProc = h2.engine.find(h2.chrome.glowBlendCtrlScript)!!
            val eff = glowProc.state as StatScreenEffectState
            val watched = ProcArrayDump.ofWatch(procsWatch, step, names).find(GLOW_PROC_NAME)!!
            assertEquals(watched.scrCur, glowProc.scrCur, "f$step scrCur")
            assertEquals(watched.s16(GLOW_TIMER), eff.timer, "f$step timer")
            assertEquals(watched.s16(GLOW_DIR), eff.blendDirection, "f$step blendDirection")
            if (step < 2145) {
                assertEquals(0x3F00, h2.hardware.lcd.dispcnt, "f$step DISPCNT")
                assertEquals(0x0862, h2.hardware.lcd.bldcnt, "f$step BLDCNT")
            }

            val dumpName = dumpsByFrame[step]
            if (dumpName != null) {
                assertGlowMatchesDump(run, dumpName, h2.hardware.lcd, prevSnapshot2, step < 2145)
            }
            prevSnapshot2 = snapshotLcd(h2.hardware.lcd)
        }
    }

    @Test
    @VerifiesPort("BgOffCtrl_OnLoop")
    fun `bgOffCtrlOnLoop syncs BG0VOFS and BG2VOFS to (-yDispOff) and 0xFF across both sessions`() {
        val (run, names, romBytes) = openContext()
        val procsWatch = run.watch("procs")
        val ssWatch = run.watch("statscreen")
        val dumpsByFrame = buildDumpMap(run)

        val slideVofsTraces = List(3) { ArrayList<Int>() }

        for ((startFrame, endFrame) in listOf(1333 to 1997, 2094 to 2147)) {
            val customLcd = LcdControl()
            val h = Harness(romBytes, lcdOverride = customLcd)
            // Seed dirty non-zero values to verify BgOffCtrl overwrites BG0 and BG2 X/Y.
            customLcd.setBgPosition(0, 123, 45)
            customLcd.setBgPosition(2, 67, 89)

            var started = false
            val root = h.engine.start(
                ProcScript(
                    "gProcScr_StatScreen",
                    listOf(
                        repeat(
                            ProcFunc { proc ->
                                if (!started) {
                                    started = true
                                    h.engine.start(h.chrome.bgOffCtrlScript, proc)
                                }
                            },
                        ),
                    ),
                ),
                2,
            )

            var prevBg0Y = 0
            var prevBg2Y = 0
            var prevPrevBg0Y = 0
            var prevPrevBg2Y = 0

            for (step in startFrame..endFrame) {
                // BgOffCtrl is an older sibling of UnitSlide, so it reads the incoming yDispOff
                // from the end of step - 1 before UnitSlide updates yDispOff later in step.
                h.state.yDispOff = ssWatch.s16(step - 1, SS_Y_DISP_OFF)
                h.engine.run(root)

                val bgProc = h.engine.find(h.chrome.bgOffCtrlScript)
                assertNotNull(bgProc, "f$step bgOffCtrl live")
                val watched = ProcArrayDump.ofWatch(procsWatch, step, names)
                    .find(BGOFF_PROC_NAME)!!
                assertEquals(watched.scrCur, bgProc!!.scrCur, "f$step scrCur")

                val expectedY = (-h.state.yDispOff) and 0xFF
                assertEquals(0, customLcd.bgHofs[0], "f$step BG0HOFS")
                assertEquals(0, customLcd.bgHofs[2], "f$step BG2HOFS")
                assertEquals(expectedY, customLcd.bgVofs[0], "f$step BG0VOFS")
                assertEquals(expectedY, customLcd.bgVofs[2], "f$step BG2VOFS")
                // Verify customLcd override isolated hardware.lcd.
                assertEquals(
                    0,
                    h.hardware.lcd.bgVofs[0],
                    "lcd override keeps hardware.lcd untouched",
                )

                if (step in 1477..1486) slideVofsTraces[0].add(customLcd.bgVofs[0])
                if (step in 1507..1516) slideVofsTraces[1].add(customLcd.bgVofs[0])
                if (step in 1537..1546) slideVofsTraces[2].add(customLcd.bgVofs[0])

                val dumpName = dumpsByFrame[step]
                if (dumpName != null) {
                    val iwram = run.region(dumpName, "iwram")
                    val lcdBase = G_LCD_CONTROL - GbaMem.IWRAM
                    assertEquals(
                        u16(iwram, lcdBase + LCD_BG0VOFS),
                        customLcd.bgVofs[0],
                        "$dumpName IWRAM BG0VOFS",
                    )
                    assertEquals(
                        u16(iwram, lcdBase + LCD_BG2VOFS),
                        customLcd.bgVofs[2],
                        "$dumpName IWRAM BG2VOFS",
                    )
                    if (dumpName == "f01481" || dumpName == "f01511") {
                        // StatScreen_Display overran VBlank on f1480/f1510, so IO retains
                        // the last flushed frame (f1479/f1509 = step - 2).
                        val io = run.region(dumpName, "io")
                        assertEquals(prevPrevBg0Y, u16(io, IO_BG0VOFS), "$dumpName IO BG0VOFS")
                        assertEquals(prevPrevBg2Y, u16(io, IO_BG2VOFS), "$dumpName IO BG2VOFS")
                    }
                }

                prevPrevBg0Y = prevBg0Y
                prevPrevBg2Y = prevBg2Y
                prevBg0Y = customLcd.bgVofs[0]
                prevBg2Y = customLcd.bgVofs[2]
            }
        }

        // Non-zero (-yDispOff) & 0xFF sequences across all 3 unit slides.
        assertEquals(listOf(5, 14, 32, 60, 60, 60, 207, 231, 246, 253), slideVofsTraces[0])
        assertEquals(listOf(251, 242, 224, 196, 196, 196, 49, 25, 10, 3), slideVofsTraces[1])
        assertEquals(listOf(5, 14, 32, 60, 60, 60, 207, 231, 246, 253), slideVofsTraces[2])

        // Check StatScreen_Display call dumps during slides (yDispOff == +/-60).
        val displayExpectations = listOf(
            "call_StatScreen_Display_1_exit" to 0,
            "call_StatScreen_Display_2_entry" to 60,
            "call_StatScreen_Display_3_entry" to 196,
            "call_StatScreen_Display_4_entry" to 60,
            "call_StatScreen_Display_5_exit" to 0,
        )
        for ((dumpName, expectedVofs) in displayExpectations) {
            val iwram = run.region(dumpName, "iwram")
            val lcdBase = G_LCD_CONTROL - GbaMem.IWRAM
            assertEquals(expectedVofs, u16(iwram, lcdBase + LCD_BG0VOFS), "$dumpName BG0VOFS")
            assertEquals(expectedVofs, u16(iwram, lcdBase + LCD_BG2VOFS), "$dumpName BG2VOFS")
        }
    }

    private fun assertGlowMatchesDump(
        run: ReferenceData.Run,
        dumpName: String,
        lcd: LcdControl,
        prevSnapshot: Triple<Int, Int, Pair<Int, Int>>?,
        checkDispAndBldcnt: Boolean,
    ) {
        val iwram = run.region(dumpName, "iwram")
        val lcdBase = G_LCD_CONTROL - GbaMem.IWRAM
        if (checkDispAndBldcnt) {
            assertEquals(u16(iwram, lcdBase + LCD_DISPCNT), lcd.dispcnt, "$dumpName IWRAM DISPCNT")
            assertEquals(u16(iwram, lcdBase + LCD_BLDCNT), lcd.bldcnt, "$dumpName IWRAM BLDCNT")
        }
        assertEquals(u8(iwram, lcdBase + LCD_EVA), lcd.blendCoeffA, "$dumpName IWRAM EVA")
        assertEquals(u8(iwram, lcdBase + LCD_EVB), lcd.blendCoeffB, "$dumpName IWRAM EVB")

        if (dumpName.startsWith("f") && prevSnapshot != null) {
            // Full frame dumps are taken at VBlank before step's ExecMainUpdate, so IO holds
            // the previous frame's flushed gLCDControlBuffer.
            val io = run.region(dumpName, "io")
            val (prevDispcnt, prevBldcnt, prevAlpha) = prevSnapshot
            if (checkDispAndBldcnt) {
                assertEquals(prevDispcnt, u16(io, IO_DISPCNT), "$dumpName IO DISPCNT")
                assertEquals(prevBldcnt, u16(io, IO_BLDCNT), "$dumpName IO BLDCNT")
            }
            assertEquals(prevAlpha.first, io[IO_BLDALPHA_A].toInt() and 0xFF, "$dumpName IO EVA")
            assertEquals(prevAlpha.second, io[IO_BLDALPHA_B].toInt() and 0xFF, "$dumpName IO EVB")
        }
    }

    private fun snapshotLcd(lcd: LcdControl): Triple<Int, Int, Pair<Int, Int>> =
        Triple(lcd.dispcnt, lcd.bldcnt, lcd.blendCoeffA to lcd.blendCoeffB)

    private fun buildDumpMap(run: ReferenceData.Run): Map<Int, String> {
        val map = HashMap<Int, String>()
        // Prefer full f* dumps over r* dumps when both exist at the same frame.
        for ((name, frame) in run.dumps) {
            if (name.startsWith("r")) map[frame] = name
        }
        for ((name, frame) in run.dumps) {
            if (name.startsWith("f")) map[frame] = name
        }
        return map
    }

    private companion object {
        const val RUN = "ram_trace_prologue_statscreen"
        const val GLOW_PROC_NAME = "gProcScr_SSGlowyBlendCtrl"
        const val BGOFF_PROC_NAME = "gProcScr_SSBgOffsetCtrl"

        const val G_LCD_CONTROL = 0x03003080

        const val SS_Y_DISP_OFF = 0x06

        const val GLOW_TIMER = 0x4C
        const val GLOW_DIR = 0x4E

        const val LCD_DISPCNT = 0x00
        const val LCD_BG0VOFS = 0x1E
        const val LCD_BG2VOFS = 0x26
        const val LCD_BLDCNT = 0x3C
        const val LCD_EVA = 0x44
        const val LCD_EVB = 0x45

        const val IO_DISPCNT = 0x00
        const val IO_BG0VOFS = 0x12
        const val IO_BG2VOFS = 0x1A
        const val IO_BLDCNT = 0x50
        const val IO_BLDALPHA_A = 0x52
        const val IO_BLDALPHA_B = 0x53

        val UNIT_SLIDE_START_FRAMES = listOf(1475, 1505, 1535)
        val UNIT_SLIDE_ACTIVE_BODY_FRAMES =
            (1476..1487).toSet() + (1506..1517).toSet() + (1536..1547).toSet()
        val UNIT_SLIDE_END_FRAMES = setOf(1488, 1518, 1548)
        val GLOW_SKIPPED_FRAMES = setOf(1451, 1800, 1980)

        fun u8(b: ByteArray, o: Int): Int = b[o].toInt() and 0xFF
        fun u16(b: ByteArray, o: Int): Int = u8(b, o) or (u8(b, o + 1) shl 8)
        fun WatchTrace.s16(step: Int, o: Int): Int = u16(step, o).toShort().toInt()
        fun ProcArrayDump.Proc.s16(o: Int): Int = u16(o).toShort().toInt()
    }
}
