package fe8.testing

import fe8.game.RomView
import fe8.game.bm.ItemInfo
import fe8.game.bm.PlaySt
import fe8.game.bm.SupportReliance
import fe8.game.bm.UnitTable
import fe8.game.statscreen.StatScreenHelp
import fe8.game.statscreen.StatScreenState
import fe8.game.text.Fe8Text
import fe8.game.ui.HelpBox
import fe8.game.ui.HelpBoxExtInfo
import fe8.game.ui.HelpBoxIntroState
import fe8.game.ui.HelpBoxMoveCtrl
import fe8.game.ui.HelpBoxScrollState
import fe8.game.ui.HelpPromptSprite
import fe8.game.ui.MsgSpecialPrefix
import fe8.game.ui.UiHand
import gba.core.VerifiesPort
import gba.testkit.GbaMem
import gba.testkit.ReferenceData
import gba.testkit.WatchTrace
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.block
import gbafe.render.BgHardware
import gbafe.render.SpriteLayers
import gbafe.text.MsgHuffman
import gbafe.text.MsgStrings
import gbafe.text.TextSystem
import java.io.File
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Timeout

/**
 * Differential verification of `IS-2f` (`PC-11f` reuse) against `ram_trace_prologue_statscreen`
 * (`IS-cap1`) across Window A (`f1565..1781`, Seth Page 0, 7 nodes, `pretextLines = 0`,
 * `textSpeed = 1`) and Window B (`f1825..1961`, Seth Page 1, `ITEM_SWORD_STEEL` `pretextLines = 2`,
 * `ITEM_LANCE_SILVER` `pretextLines = 2`, `ITEM_VULNERARY` `pretextLines = 0`, `textSpeed = 1`).
 *
 * Verifies per frame:
 * - `ProcScr_HelpBoxIntro` existence, `scrCur`, parent root, `item`, `msg`, and `pretextLines`
 *   (once `HelpBoxSetupstringLines` has executed),
 * - `gProcScr_HelpBoxTextScroll` existence, `scrCur`, parent root, `string` offset advancement,
 *   `pretextLines` (including `CHFE_L_NL` strip advance), `step`, `speed == 1`, and
 *   `charsPerStep == 1`,
 * - `gHelpBoxSt.text[0..2]` cursor positions, colors, and serialized descriptors (plus
 *   `gHelpBoxSt.font`) against `helpbox.watch.bin` and EWRAM dumps,
 * - `ClearHelpBoxText` clearing on multi-node retargeting and box close (`texts[0..2]` cursors
 *   reset to `0`, active intro/scroll procs stopped, OBJ VRAM strip tiles cleared to `0x44`),
 * - full OBJ VRAM text strip bytes (`0x13000`, `0x13800`, `0x14000`, both halves) at all 10
 *   settled VRAM dumps (`f01590..f01770` and `f01850..f01950`).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(300)
class HelpBoxTextProgressionDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private var rom: RomView? = null

    @AfterAll
    fun releaseReferenceData() {
        rom = null
    }

    private class Rig(
        val engine: ProcEngine,
        val layers: SpriteLayers,
        val vram: TextVram,
        val state: StatScreenState,
        val units: UnitTable,
        val playSt: PlaySt,
        val box: HelpBox,
        val uiHand: UiHand,
        val ssHelp: StatScreenHelp,
        var repeatedKeys: Int = 0,
        var newKeys: Int = 0,
        var clock: Int = 0,
    )

    private data class WindowSummary(
        val introStarts: Int,
        val introPretextValues: List<Int>,
        val scrollSteps: Int,
        val scrollPretextValues: Set<Int>,
        val clearEvents: Int,
    )

    private fun newRig(view: RomView): Rig {
        val romBytes = view.wholeRomBytes()
        val engine = ProcEngine().also { it.init() }
        val hardware = BgHardware()
        val layers = SpriteLayers()
        val vram = TextVram()
        val textSystem = TextSystem(romBytes, vram, Fe8Text.CONFIG)
        textSystem.resetText()
        val messages = MsgStrings(
            romBytes,
            MsgHuffman(
                romBytes,
                0x0815A72C - 0x08000000,
                u32(romBytes, 0x0815D488 - 0x08000000) and 0x01FFFFFF,
            ),
            0x0815D48C - 0x08000000,
        )
        val prompt = HelpPromptSprite(engine, layers, hardware, view)
        val playSt = PlaySt().apply { textSpeed = 1 }
        val specialPrefix = MsgSpecialPrefix(view, messages, playSt) { 0 }
        val itemInfo = ItemInfo(view)
        val box = HelpBox(
            engine, layers, hardware, view, textSystem, prompt, messages,
            textSpeed = { playSt.textSpeed },
        )
        box.hooks.stringInsertSpecialPrefix = specialPrefix::stringInsertSpecialPrefixByCtrl
        HelpBoxExtInfo(itemInfo, messages, textSystem).wireExtInfo(box)
        val uiHand = UiHand(view, layers)
        lateinit var rig: Rig
        val ctrl = HelpBoxMoveCtrl(
            engine,
            box,
            uiHand,
            HelpBoxMoveCtrl.Hooks(
                newKeys = { rig.newKeys },
                repeatedKeys = { rig.repeatedKeys },
                gameClock = { rig.clock },
            ),
        )
        val state = StatScreenState()
        val units = UnitTable(view)
        val supportReliance = SupportReliance(view, units, playSt)
        val ssHelp = StatScreenHelp(
            state = state,
            helpBox = box,
            moveCtrl = ctrl,
            rom = view,
            units = units,
            itemInfo = itemInfo,
            supportReliance = supportReliance,
        )
        rig = Rig(engine, layers, vram, state, units, playSt, box, uiHand, ssHelp)
        return rig
    }

    @Test
    @VerifiesPort(
        "HelpBoxTextScroll_OnLoop",
        "HelpBoxSetupstringLines",
        "HelpBoxDrawstring",
        "HelpBoxIntroDrawTexts",
        "StartHelpBoxTextInit",
        "ClearHelpBoxText",
    )
    fun `window A page 0 and window B page 1 help-box text progression match IS-cap1`() {
        assumeTrue(ref.available, "mGBA reference data not present (run tools/setup.sh)")
        val romFile = File(
            System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
            "baserom.gba",
        )
        assumeTrue(romFile.isFile, "ROM not present")
        val view = rom ?: RomView.ofRom(romFile.readBytes()).also { rom = it }
        val names = ProcArrayDump.romNames()
        assumeTrue(names.isNotEmpty(), "decomp nm file not present")
        val run = ref.run(RUN)
        assumeTrue(run.hasWatch("procs"), "$RUN has no procs watch")
        assumeTrue(run.hasWatch("keys"), "$RUN has no keys watch")
        assumeTrue(run.hasWatch("helpbox"), "$RUN has no helpbox watch")
        assumeTrue(run.hasWatch("statscreen"), "$RUN has no statscreen watch")
        for (fnum in WINDOW_A_VRAM_STEPS + WINDOW_B_VRAM_STEPS) {
            assumeTrue(run.dumps.containsKey("f%05d".format(fnum)), "$RUN f$fnum not present")
        }

        val procs = run.watch("procs")
        val keys = run.watch("keys")
        val helpboxWatch = run.watch("helpbox")
        val statscreen = run.watch("statscreen")
        val iw1565 = run.region("r01565", "iwram")
        val clockDelta = u32(iw1565, ADDR_G_GAME_CLOCK - GbaMem.IWRAM) - 1565

        // Window A (f1565..1781): Seth Page 0, 7 nodes, pretextLines = 0, textSpeed = 1.
        val rigA = newRig(view)
        val ew1565 = run.region("r01565", "ewram")
        rigA.units.loadFrom(ew1565)
        val unitAddrA = statscreen.u32(1565, SS_UNIT)
        rigA.state.unit = u8(ew1565, unitAddrA - EWRAM + UNIT_INDEX)
        rigA.state.help = null

        val ssProcA = rigA.engine.start(
            ProcScript("gProcScr_StatScreen", listOf(block())) { Any() },
            2,
        )
        val summaryA = verifyTextWindow(
            rig = rigA,
            run = run,
            statScreenProc = ssProcA,
            pageId = StatScreenState.PAGE_0,
            procs = procs,
            keys = keys,
            helpboxWatch = helpboxWatch,
            names = names,
            first = 1565,
            last = 1781,
            fontCheckFromStep = 1572,
            closeStep = 1776,
            clockDelta = clockDelta,
            settledVramSteps = WINDOW_A_VRAM_STEPS,
        )
        assertEquals(7, summaryA.introStarts, "Window A opened 7 nodes")
        assertEquals(List(7) { 0 }, summaryA.introPretextValues, "Window A pretextLines = 0")
        assertTrue(summaryA.scrollSteps > 0, "Window A scroll ran")
        assertEquals(setOf(0, 1), summaryA.scrollPretextValues, "Window A CHFE_L_NL strip advance")
        assertEquals(7, summaryA.clearEvents, "Window A 6 retarget clears + 1 close clear")

        // Window B (f1825..1961): Seth Page 1, ITEM_SWORD_STEEL (2), ITEM_LANCE_SILVER (2), ITEM_VULNERARY (0).
        val rigB = newRig(view)
        val ew1825 = run.region("r01825", "ewram")
        rigB.units.loadFrom(ew1825)
        val unitAddrB = statscreen.u32(1825, SS_UNIT)
        rigB.state.unit = u8(ew1825, unitAddrB - EWRAM + UNIT_INDEX)
        rigB.state.help = null
        rigB.uiHand.prevX = s16(ew1825, ADDR_S_PREV_HAND - EWRAM)
        rigB.uiHand.prevY = s16(ew1825, ADDR_S_PREV_HAND + 2 - EWRAM)
        rigB.uiHand.prevClockFrame = u32(ew1825, ADDR_S_PREV_HAND_CLOCK - EWRAM)

        val ssProcB = rigB.engine.start(
            ProcScript("gProcScr_StatScreen", listOf(block())) { Any() },
            2,
        )
        val summaryB = verifyTextWindow(
            rig = rigB,
            run = run,
            statScreenProc = ssProcB,
            pageId = StatScreenState.PAGE_1,
            procs = procs,
            keys = keys,
            helpboxWatch = helpboxWatch,
            names = names,
            first = 1825,
            last = 1961,
            fontCheckFromStep = 1832,
            closeStep = 1956,
            clockDelta = clockDelta,
            settledVramSteps = WINDOW_B_VRAM_STEPS,
        )
        assertEquals(3, summaryB.introStarts, "Window B opened 3 nodes")
        assertEquals(listOf(2, 2, 0), summaryB.introPretextValues, "Window B pretextLines 2, 2, 0")
        assertTrue(summaryB.scrollSteps > 0, "Window B scroll ran")
        assertEquals(
            setOf(0, 1, 2),
            summaryB.scrollPretextValues,
            "Window B pretextLines 2 weapons + Vulnerary 0->1",
        )
        assertEquals(3, summaryB.clearEvents, "Window B 2 retarget clears + 1 close clear")
    }

    private fun verifyTextWindow(
        rig: Rig,
        run: ReferenceData.Run,
        statScreenProc: Proc,
        pageId: Int,
        procs: WatchTrace,
        keys: WatchTrace,
        helpboxWatch: WatchTrace,
        names: Map<Int, String>,
        first: Int,
        last: Int,
        fontCheckFromStep: Int,
        closeStep: Int,
        clockDelta: Int,
        settledVramSteps: Set<Int>,
    ): WindowSummary {
        val ownFont = ByteArray(0x18)
        val ownStrip = ByteArray(8)
        var stringBase = -1
        var introStarts = 0
        val introPretextValues = ArrayList<Int>()
        var recordedPretextForCurrentIntro = false
        var scrollSteps = 0
        val scrollPretextValues = HashSet<Int>()
        var clearEvents = 0
        var prevHadBox = false
        var prevIntroPresent = false
        var prevMsgId = -1
        var prevItem = -1

        for (step in first..last) {
            rig.clock = step + clockDelta
            rig.repeatedKeys = keys.u16(step, KEYS_REPEATED)
            rig.newKeys = keys.u16(step, KEYS_NEW)
            rig.layers.clear()

            if (step == first) {
                rig.ssHelp.startStatScreenHelp(pageId, statScreenProc)
                rig.engine.run(rig.engine.root(2))
            } else {
                rig.engine.run(rig.engine.root(2))
                rig.engine.run(rig.engine.root(3))
            }

            val dump = ProcArrayDump.ofWatch(procs, step, names)
            val boxRow = dump.find(BOX)

            // 1. ProcScr_HelpBoxIntro per-frame checks.
            val introRow = dump.find(INTRO)
            val introProc = rig.engine.find(rig.box.introScript)
            if (introRow == null) {
                assertNull(introProc, "ProcScr_HelpBoxIntro ended f$step")
                recordedPretextForCurrentIntro = false
            } else {
                assertNotNull(introProc, "ProcScr_HelpBoxIntro active f$step")
                assertEquals(introRow.scrCur, introProc!!.scrCur, "intro scrCur f$step")
                assertEquals(3, introRow.u32(0x14), "intro parent root f$step")
                val s = introProc.state as HelpBoxIntroState
                assertEquals(introRow.u32(0x58), s.item, "intro item f$step")
                assertEquals(introRow.u32(0x5C), s.msg, "intro msg f$step")
                if (introRow.scrCur == 1 && (s.msg != prevMsgId || s.item != prevItem)) {
                    introStarts++
                    prevMsgId = s.msg
                    prevItem = s.item
                    recordedPretextForCurrentIntro = false
                }
                // C reuses freed ProcScr_HelpBoxIntro slots without zeroing +0x64 until
                // HelpBoxSetupstringLines runs at scrCur >= 2.
                if (introRow.scrCur >= 2) {
                    assertEquals(introRow.u16(0x64), s.pretextLines, "intro pretextLines f$step")
                    if (!recordedPretextForCurrentIntro) {
                        introPretextValues += s.pretextLines
                        recordedPretextForCurrentIntro = true
                    }
                }
            }

            // 2. gProcScr_HelpBoxTextScroll per-frame checks.
            val scrollRow = dump.find(SCROLL)
            val scrollProc = rig.engine.find(rig.box.textScrollScript)
            if (scrollRow == null) {
                assertNull(scrollProc, "gProcScr_HelpBoxTextScroll ended f$step")
            } else {
                assertNotNull(scrollProc, "gProcScr_HelpBoxTextScroll active f$step")
                val s = scrollProc!!.state as HelpBoxScrollState
                if (stringBase < 0) {
                    stringBase = scrollRow.u32(0x2C)
                }
                scrollSteps++
                scrollPretextValues += s.pretextLines
                assertEquals(scrollRow.scrCur, scrollProc.scrCur, "scroll scrCur f$step")
                assertEquals(3, scrollRow.u32(0x14), "scroll parent root f$step")
                assertEquals(stringBase + s.offset, scrollRow.u32(0x2C), "scroll string f$step")
                assertEquals(scrollRow.u16(0x5C), s.pretextLines, "scroll pretextLines f$step")
                assertEquals(scrollRow.u16(0x5E), s.step, "scroll step f$step")
                assertEquals(scrollRow.u16(0x60), s.speed, "scroll speed f$step")
                assertEquals(scrollRow.u16(0x62), s.charsPerStep, "scroll charsPerStep f$step")
                assertEquals(1, s.speed, "scroll speed == 1 f$step")
                assertEquals(1, s.charsPerStep, "scroll charsPerStep == 1 f$step")
            }

            // 3. gHelpBoxSt.text[0..2] cursor positions, colors, and font against helpbox.watch.bin.
            assertEquals(helpboxWatch.u16(step, 0x30), rig.box.oam2Base, "oam2_base f$step")
            for ((i, strip) in rig.box.texts.withIndex()) {
                val at = 0x18 + i * 8
                assertEquals(helpboxWatch.u8(step, at + 2), strip.x, "text[$i].x cursor f$step")
                assertEquals(
                    helpboxWatch.u8(step, at + 3),
                    strip.colorId,
                    "text[$i].colorId f$step",
                )
                strip.serialize(ownStrip, 0)
                assertEquals(
                    (0 until 8).map { helpboxWatch.u8(step, at + it) },
                    (0 until 8).map { ownStrip[it].toInt() and 0xFF },
                    "gHelpBoxSt.text[$i] f$step",
                )
            }
            if (step >= fontCheckFromStep) {
                rig.box.font.serialize(ownFont, 0)
                assertEquals(
                    (0 until 0x18).map { helpboxWatch.u8(step, it) },
                    (0 until 0x18).map { ownFont[it].toInt() and 0xFF },
                    "gHelpBoxSt.font f$step",
                )
            }

            // 4. ClearHelpBoxText verification on retargeting and close.
            val isRetargetFrame = prevHadBox && !prevIntroPresent && introRow != null
            val isCloseFrame = step == closeStep
            if (isRetargetFrame || isCloseFrame) {
                clearEvents++
                assertNull(scrollProc, "ClearHelpBoxText stopped scroll f$step")
                if (isCloseFrame) {
                    assertNull(introProc, "ClearHelpBoxText stopped intro on close f$step")
                }
                for (i in 0 until 3) {
                    assertEquals(0, rig.box.texts[i].x, "ClearHelpBoxText reset text[$i].x f$step")
                }
                assertStripsCleared(rig.vram.vram, step)
            }
            if (boxRow != null) prevHadBox = true
            prevIntroPresent = introRow != null

            // 5. EWRAM gHelpBoxSt verification at checkpoint dumps.
            val dumpName = listOf("r%05d", "f%05d").map { it.format(step) }
                .firstOrNull { run.dumps.containsKey(it) }
            if (dumpName != null && step >= fontCheckFromStep) {
                val ew = run.region(dumpName, "ewram")
                rig.box.font.serialize(ownFont, 0)
                assertEquals(
                    (0 until 0x18).map { u8(ew, G_HELP_BOX_ST - EWRAM + it) },
                    (0 until 0x18).map { ownFont[it].toInt() and 0xFF },
                    "ewram gHelpBoxSt.font $dumpName",
                )
                for ((i, strip) in rig.box.texts.withIndex()) {
                    strip.serialize(ownStrip, 0)
                    val at = G_HELP_BOX_ST - EWRAM + 0x18 + i * 8
                    assertEquals(
                        (0 until 8).map { u8(ew, at + it) },
                        (0 until 8).map { ownStrip[it].toInt() and 0xFF },
                        "ewram gHelpBoxSt.text[$i] $dumpName",
                    )
                }
            }

            // 6. Full OBJ VRAM text strip bytes at all 10 settled dumps.
            if (step in settledVramSteps) {
                val vramDump = run.region("f%05d".format(step), "vram")
                checkStrips(vramDump, rig.vram.vram, step)
            }
        }
        return WindowSummary(
            introStarts = introStarts,
            introPretextValues = introPretextValues,
            scrollSteps = scrollSteps,
            scrollPretextValues = scrollPretextValues,
            clearEvents = clearEvents,
        )
    }

    private fun assertStripsCleared(own: ByteArray, step: Int) {
        for (strip in 0 until 3) {
            for (half in 0..1) {
                val at = DEFAULT_STRIP_VRAM_OFFSET + strip * 0x800 + half * 0x400
                for (k in 0 until STRIP_ROW_BYTES) {
                    assertEquals(
                        BG_FILL_BYTE,
                        own[at + k].toInt() and 0xFF,
                        "cleared strip $strip half $half +$k f$step",
                    )
                }
            }
        }
    }

    private fun checkStrips(capture: ByteArray, own: ByteArray, step: Int) {
        var nonBgPixels = 0
        for (strip in 0 until 3) {
            for (half in 0..1) {
                val at = DEFAULT_STRIP_VRAM_OFFSET + strip * 0x800 + half * 0x400
                for (k in 0 until STRIP_ROW_BYTES) {
                    val c = capture[at + k].toInt() and 0xFF
                    assertEquals(
                        c,
                        own[at + k].toInt() and 0xFF,
                        "strip $strip half $half +$k f$step",
                    )
                    if (c != BG_FILL_BYTE) nonBgPixels++
                }
            }
        }
        assertTrue(nonBgPixels > 100, "rendered glyph pixels present in strips f$step")
    }

    private companion object {
        const val RUN = "ram_trace_prologue_statscreen"
        const val BOX = "gProcScr_HelpBox"
        const val INTRO = "ProcScr_HelpBoxIntro"
        const val SCROLL = "gProcScr_HelpBoxTextScroll"

        val WINDOW_A_VRAM_STEPS = setOf(1590, 1620, 1650, 1680, 1710, 1740, 1770)
        val WINDOW_B_VRAM_STEPS = setOf(1850, 1880, 1950)

        const val EWRAM = GbaMem.EWRAM
        const val ADDR_G_GAME_CLOCK = 0x03000014
        const val ADDR_S_PREV_HAND = 0x0203DDE0
        const val ADDR_S_PREV_HAND_CLOCK = 0x0203DDE4
        const val G_HELP_BOX_ST = 0x0203E794

        const val KEYS_REPEATED = 0x06
        const val KEYS_NEW = 0x08

        const val SS_UNIT = 0x0C
        const val UNIT_INDEX = 0x0B

        const val DEFAULT_STRIP_VRAM_OFFSET = 0x13000
        const val STRIP_ROW_BYTES = 0x360
        const val BG_FILL_BYTE = 0x44

        fun u8(b: ByteArray, o: Int): Int = b[o].toInt() and 0xFF
        fun u16(b: ByteArray, o: Int): Int = u8(b, o) or (u8(b, o + 1) shl 8)
        fun s16(b: ByteArray, o: Int): Int = u16(b, o).toShort().toInt()
        fun u32(b: ByteArray, o: Int): Int = u16(b, o) or (u16(b, o + 2) shl 16)
    }
}
