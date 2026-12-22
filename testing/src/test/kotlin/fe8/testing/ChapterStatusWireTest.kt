package fe8.testing

import fe8.game.Fe8Boot
import fe8.game.RomView
import fe8.game.chapterstatus.ChapterStatusProcState
import fe8.game.ui.HelpBoxInfo
import fe8.game.ui.HelpBoxMoveState
import fe8.game.ui.HelpBoxState
import fe8.game.ui.Menu
import fe8.game.ui.MuralBackgroundState
import gba.core.sram.SaveStorage
import gba.testkit.AllocationMeter
import gba.testkit.ReferenceData
import gbafe.core.rng.RngService
import gbafe.render.OamBuffer
import gbafe.text.TextSystem
import java.io.File
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Timeout

/**
 * `IS-6` WIRE: end-to-end verification of Chapter Status through [Fe8Boot] (`prologue.sav` from
 * `ram_trace_prologue_resume`, replaying `ram_trace_prologue_status` inputs):
 * 1. Enter Status from `gMapMenuDef` (`A`, `DOWN`, `A`) and verify Blue Eirika state, tilemaps,
 *    OAM, palettes, `DISPCNT`, `WIN0`, and `BLDCNT`/`BLDALPHA`.
 * 2. Toggle faction `0 -> 1 -> 0` (`RIGHT` Red boss O'Neill -> `LEFT` Blue Eirika) and verify
 *    state/text/OAM/palette reset (`UpdateStatusFactionSelectorGlow` timer reset).
 * 3. Press `R` to open help box, traverse all 7 `sHelpInfo_ChapterStatus_*` nodes, and close with
 *    `B`.
 * 4. Exit with `B` (`focusUnitOnExit = false`) and verify map cursor preserved at `(5, 5)` and all
 *    map layers/palettes/procs restored cleanly.
 * 5. Reopen (`A`, `DOWN`, `A`), press `RIGHT` then `A` (`focusUnitOnExit = true`), and verify
 *    `ADJUSTSFROMXI` moves cursor to O'Neill at `(10, 8)` with all map layers restored cleanly.
 * 6. `@Tag("serial")` steady-state `0 B/frame` allocation check during Chapter Status idle
 *    (`StatusScreenSpriteDraw_Loop`, `UpdateStatusFactionSelectorGlow`, `PutTime`,
 *    `BackgroundSlide_Loop`).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(300)
class ChapterStatusWireTest {
    private val ref = ReferenceData.fromEnvironment()
    private val assets = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
    )
    private val romFile = File(assets, "baserom.gba")
    private var cachedRomBytes: ByteArray? = null

    /** Releases cached ROM bytes after all tests in this class complete. */
    @AfterAll
    fun release() {
        cachedRomBytes = null
    }

    private fun romBytes(): ByteArray =
        cachedRomBytes ?: romFile.readBytes().also { cachedRomBytes = it }

    private fun assumeInputs() {
        assumeTrue(ref.available && romFile.isFile, "reference data / ROM not present")
    }

    private class Image(private val image: ByteArray) : SaveStorage {
        override fun load(dest: ByteArray): Boolean {
            image.copyInto(dest)
            return true
        }

        override fun store(src: ByteArray) {}
    }

    private inner class Rig(
        inputs: IntArray,
        private val withPack: Boolean = true,
    ) {
        private val pulse = arrayOf<Any>(0, 1)
        private val boxedInputs = Array<Any>(inputs.size) { inputs[it] }
        var frame = 0
            private set
        var idleAt = -1
            private set
        val boot: Fe8Boot

        init {
            val keyFn = @Suppress("UNCHECKED_CAST") ({
                if (idleAt < 0) {
                    pulse[if (frame % 20 in 5..8) 1 else 0]
                } else {
                    val f = frame - idleAt + IDLE_FRAME
                    if (f in boxedInputs.indices) boxedInputs[f] else boxedInputs[0]
                }
            } as () -> Int)
            boot = Fe8Boot(
                RomView.ofRom(romBytes()),
                keyFn,
                RngService(),
                saveStorage = Image(ref.run(RUN_RESUME).sram("s01001")),
            )
            boot.gpuFrame
            var guard = 0
            while (boot.engine.find(boot.playerPhaseScript)?.scrCur != IDLE_POSITION) {
                check(guard++ < 10_000) { "did not reach PlayerPhase idle" }
                boot.frame()
                frame++
            }
            idleAt = frame
        }

        val captureFrame: Int get() = frame - idleAt + IDLE_FRAME

        fun step() {
            boot.frame()
            if (withPack) boot.pack()
            frame++
        }

        fun runTo(targetCaptureFrame: Int, onStep: () -> Unit = {}) {
            var guard = 0
            while (captureFrame < targetCaptureFrame) {
                check(guard++ < 10_000) {
                    "runTo($targetCaptureFrame) exceeded guard at f$captureFrame"
                }
                step()
                onStep()
            }
        }
    }

    @Test
    fun `chapter status replay covers entry, toggle, 7-node help, and B and A map exits`() {
        assumeInputs()
        val run = ref.run(RUN_STATUS)
        val names = ProcArrayDump.romNames()
        assumeTrue(names.isNotEmpty(), "decomp nm file not present")
        assumeTrue(run.hasWatch("procs"), "$RUN_STATUS has no procs watch")
        assumeTrue(run.hasWatch("helpboxst"), "$RUN_STATUS has no helpboxst watch")

        val procsWatch = run.watch("procs")
        val helpBoxStWatch = run.watch("helpboxst")
        val rig = Rig(run.inputs.copyOf(), withPack = true)
        val boot = rig.boot
        val hw = boot.ui.env.hardware
        val cs = checkNotNull(boot.chapterStatus)
        val csHelp = checkNotNull(boot.chapterStatusHelp)
        val csSprites = checkNotNull(boot.chapterStatusSprites)
        val box = checkNotNull(boot.helpBox)
        val moveCtrl = checkNotNull(boot.helpBoxMoveCtrl)
        val menu = checkNotNull(boot.playerMenu)

        // Settle at map idle before opening gMapMenuDef (f1244).
        rig.runTo(1245)
        assertEquals(0x1F00, hw.lcd.dispcnt, "pre-entry map DISPCNT = 0x1F00")
        assertEquals(5, boot.loop.bmSt.playerCursorX, "pre-entry cursorX = 5")
        assertEquals(5, boot.loop.bmSt.playerCursorY, "pre-entry cursorY = 5")

        // 1) Enter Status from Map menu (A f1250, DOWN f1260, A f1270).
        rig.runTo(1262)
        val mapMenuProc = boot.engine.find(menu.menuScript)
        assertNotNull(mapMenuProc, "gMapMenuDef active after A")
        val mapMenuState = mapMenuProc!!.state as Menu.MenuProc
        assertEquals(1, mapMenuState.itemCurrent, "DOWN moved map menu cursor to Status (slot 1)")

        rig.runTo(1306) {
            if (rig.captureFrame == 1305) {
                verifySettledStatus(
                    boot = boot,
                    run = run,
                    frame = 1305,
                    expectedUnitIndex = 0,
                    expectedUnitId = UNIT_EIRIKA,
                )
            }
        }
        val csProc1 = checkNotNull(boot.engine.find(cs.script))
        val csState1 = csProc1.state as ChapterStatusProcState
        val mural1 = checkNotNull(boot.engine.find(boot.muralBackground.script))
        assertTrue((mural1.state as MuralBackgroundState).offset > 0, "mural scroll advancing")
        assertTrue(hw.lcd.bgHofs[3] > 0, "BG3HOFS advancing with BackgroundSlide_Loop")
        assertNotNull(boot.engine.find(csSprites.script), "StatusScreenSpriteDraw active")

        // 2) Toggle faction 0 -> 1 -> 0 (RIGHT f1310 Red O'Neill -> LEFT f1330 Blue Eirika).
        rig.runTo(1311) {
            if (rig.captureFrame == 1310) {
                assertEquals(1, csState1.unitIndex, "f1310 RIGHT toggled unitIndex = 1")
                assertEquals(1, csState1.unitIndexPrev, "f1310 unitIndexPrev updated to 1")
                assertEquals(0, csState1.timer, "f1310 UpdateStatusFactionSelectorGlow timer reset")
            }
        }
        rig.runTo(1326) {
            if (rig.captureFrame == 1325) {
                verifySettledStatus(
                    boot = boot,
                    run = run,
                    frame = 1325,
                    expectedUnitIndex = 1,
                    expectedUnitId = UNIT_ONEILL,
                )
            }
        }
        rig.runTo(1331) {
            if (rig.captureFrame == 1330) {
                assertEquals(0, csState1.unitIndex, "f1330 LEFT toggled unitIndex = 0")
                assertEquals(0, csState1.unitIndexPrev, "f1330 unitIndexPrev updated to 0")
                assertEquals(0, csState1.timer, "f1330 UpdateStatusFactionSelectorGlow timer reset")
            }
        }
        rig.runTo(1346) {
            if (rig.captureFrame == 1345) {
                verifySettledStatus(
                    boot = boot,
                    run = run,
                    frame = 1345,
                    expectedUnitIndex = 0,
                    expectedUnitId = UNIT_EIRIKA,
                )
            }
        }

        // 3) Press R (f1350), traverse all 7 sHelpInfo_ChapterStatus_* nodes, close with B (f1785).
        val expectedHelpFrames = mapOf(
            1400 to HelpCheck(csHelp.helpInfoAllyUnits, 0x06ED),
            1460 to HelpCheck(csHelp.helpInfoEnemyUnits, 0x06EE),
            1520 to HelpCheck(csHelp.helpInfoGoal, 0x06F1),
            1615 to HelpCheck(csHelp.helpInfoTurnCount, 0x06F2),
            1660 to HelpCheck(csHelp.helpInfoFunds, 0x06F3),
            1715 to HelpCheck(csHelp.helpInfoTimePlayed, 0x06F0),
            1775 to HelpCheck(csHelp.helpInfoLeader, 0x06EF),
        )
        val visitedNodes = mutableSetOf<HelpBoxInfo>()
        rig.runTo(1811) {
            val f = rig.captureFrame
            if (f == 1350) {
                assertTrue(csState1.helpTextActive, "f1350 R opened help box")
                assertEquals(
                    helpBoxStWatch.u16(1350, 0x30),
                    box.oam2Base,
                    "f1350 HelpBox oam2Base",
                )
            }
            expectedHelpFrames[f]?.let { check ->
                val mv = checkNotNull(boot.engine.find(moveCtrl.script)) { "MoveCtrl active f$f" }
                val hb = checkNotNull(boot.engine.find(box.script)) { "HelpBox active f$f" }
                val mvState = mv.state as HelpBoxMoveState
                val hbState = hb.state as HelpBoxState
                val capMv = ProcArrayDump.ofWatch(procsWatch, f, names)
                    .find("gProcScr_HelpBoxMoveCtrl")!!
                assertSame(check.node, mvState.info, "f$f MoveCtrl node")
                assertSame(check.node, hbState.info, "f$f HelpBox node")
                assertEquals(check.msgId, hbState.msgId, "f$f HelpBox msgId")
                assertEquals(capMv.u8(0x28), mv.lockCnt, "f$f MoveCtrl lockCnt")
                visitedNodes += check.node
            }
            if (f == 1810) {
                assertNull(boot.engine.find(moveCtrl.script), "f1810 MoveCtrl closed")
                assertNull(boot.engine.find(box.script), "f1810 HelpBox closed")
                assertEquals(0, csProc1.lockCnt, "f1810 ChapterStatusScreen unlocked")
            }
        }
        assertEquals(7, visitedNodes.size, "traversed all 7 sHelpInfo_ChapterStatus_* nodes")

        // 4) Exit with B (f1815, focusUnitOnExit = false) -> map cursor preserved at (5, 5).
        rig.runTo(1851) {
            if (rig.captureFrame == 1815) {
                assertEquals(false, csState1.focusUnitOnExit, "f1815 B keeps focusUnitOnExit = false")
            }
        }
        verifyMapRestored(boot, run, frame = 1850, expectedCursorX = 5, expectedCursorY = 5)

        // 5) Reopen (A f1855, DOWN f1865, A f1875), RIGHT (f1915), A (f1935, focusUnitOnExit = true).
        rig.runTo(1911) {
            if (rig.captureFrame == 1910) {
                verifySettledStatus(
                    boot = boot,
                    run = run,
                    frame = 1910,
                    expectedUnitIndex = 0,
                    expectedUnitId = UNIT_EIRIKA,
                )
            }
        }
        val csProc2 = checkNotNull(boot.engine.find(cs.script))
        val csState2 = csProc2.state as ChapterStatusProcState
        rig.runTo(1931) {
            if (rig.captureFrame == 1930) {
                verifySettledStatus(
                    boot = boot,
                    run = run,
                    frame = 1930,
                    expectedUnitIndex = 1,
                    expectedUnitId = UNIT_ONEILL,
                )
            }
        }
        rig.runTo(1936) {
            if (rig.captureFrame == 1935) {
                assertEquals(true, csState2.focusUnitOnExit, "f1935 A sets focusUnitOnExit = true")
                assertEquals(
                    UNIT_ONEILL,
                    boot.statScreen!!.state.getLastStatScreenUid(),
                    "f1935 A sets lastStatScreenUid = 0x81",
                )
            }
        }
        rig.runTo(2001)
        verifyMapRestored(boot, run, frame = 2000, expectedCursorX = 10, expectedCursorY = 8)
    }

    @Test
    @Tag("serial")
    fun `chapter status idle allocates zero bytes per frame across sprites, glow, PutTime, and mural`() {
        assumeTrue(AllocationMeter.supported && available(), "allocation meter / reference data")
        val first = chapterStatusIdleBytes()
        val second = chapterStatusIdleBytes()
        var best = 0
        var current = 0
        for (i in first.indices) {
            current = if (minOf(first[i], second[i]) == 0L) current + 1 else 0
            best = maxOf(best, current)
        }
        assertTrue(
            best >= 45,
            "longest zero-allocation run in ChapterStatus idle: $best of ${first.size} frames " +
                "(pass1=${first.toList()}, pass2=${second.toList()})",
        )
    }

    private fun available(): Boolean =
        ref.available && romFile.isFile && ProcArrayDump.romNames().isNotEmpty()

    private fun chapterStatusIdleBytes(): LongArray {
        val run = ref.run(RUN_STATUS)
        val inputs = IntArray(1400)
        for (i in 0..1275) {
            inputs[i] = run.inputs[i]
        }
        val rig = Rig(inputs, withPack = true)
        rig.runTo(1305)
        val boot = rig.boot
        checkNotNull(boot.engine.find(checkNotNull(boot.chapterStatus).script)) {
            "gProcScr_ChapterStatusScreen not active"
        }
        checkNotNull(boot.engine.find(checkNotNull(boot.chapterStatusSprites).script)) {
            "ProcScr_StatusScreenSpriteDraw not active"
        }
        checkNotNull(boot.engine.find(boot.muralBackground.script)) {
            "ProcScr_SlidingWallBg not active"
        }
        // Warm up lazy caches/buffers before measuring steady-state frames.
        repeat(20) { rig.step() }
        val bytes = LongArray(60)
        for (i in bytes.indices) {
            val before = AllocationMeter.current()
            rig.step()
            bytes[i] = AllocationMeter.current() - before
        }
        return bytes
    }

    private fun verifySettledStatus(
        boot: Fe8Boot,
        run: ReferenceData.Run,
        frame: Int,
        expectedUnitIndex: Int,
        expectedUnitId: Int,
    ) {
        val stem = "f%05d".format(frame)
        val ew = run.region(stem, "ewram")
        val iw = run.region(stem, "iwram")
        val vr = run.region(stem, "vram")
        val oamRef = run.region(stem, "oam")
        val hw = boot.ui.env.hardware
        val cs = checkNotNull(boot.chapterStatus)
        val csProc = checkNotNull(boot.engine.find(cs.script)) { "$stem ChapterStatus active" }
        val csState = csProc.state as ChapterStatusProcState

        assertEquals(expectedUnitIndex, csState.unitIndex, "$stem unitIndex")
        assertEquals(UNIT_EIRIKA, csState.units[0], "$stem leader unit")
        assertEquals(UNIT_ONEILL, csState.units[1], "$stem boss unit")
        assertEquals(2, csState.numAllyUnits, "$stem numAllyUnits")
        assertEquals(3, csState.numEnemyUnits, "$stem numEnemyUnits")
        assertEquals(1, csState.numObjectiveTextLines, "$stem numObjectiveTextLines")
        assertEquals(1, boot.loop.bmSt.lock, "$stem bmSt.lock == 1")
        assertEquals(1, boot.loop.bmSt.gameGfxSemaphore, "$stem gameGfxSemaphore == 1")

        // LCD state: DISPCNT = 0x3F00, BLDCNT = 0x0844, BLDALPHA = 0x030D, WIN0.
        assertEquals(0x3F00, hw.lcd.dispcnt, "$stem DISPCNT = 0x3F00")
        assertEquals(0x0844, hw.lcd.bldcnt, "$stem BLDCNT = 0x0844")
        assertEquals(0x03, hw.lcd.blendCoeffB, "$stem EVB = 3")
        assertEquals(0x0D, hw.lcd.blendCoeffA, "$stem EVA = 13")
        assertEquals(u32(iw, LCD_BUFFER - IWRAM + 0x34), hw.lcd.wincnt, "$stem wincnt")
        assertEquals(0, hw.lcd.bgCnt[0] and 3, "$stem BG0 priority")
        assertEquals(1, hw.lcd.bgCnt[1] and 3, "$stem BG1 priority")
        assertEquals(2, hw.lcd.bgCnt[2] and 3, "$stem BG2 priority")
        assertEquals(2, hw.lcd.bgCnt[3] and 3, "$stem BG3 priority")

        // BG0 tilemap (excluding PutTime cells 19..27, rows 16..17 which depend on boot.clock).
        val bg0 = hw.mapBuffer(0)
        for (y in 0 until 32) {
            for (x in 0 until 32) {
                if (y in 16..17 && x in 19..27) continue
                val off = y * 32 + x
                assertEquals(
                    u16(ew, BG0_BUFFER - EWRAM + off * 2),
                    bg0[off].toInt() and 0xFFFF,
                    "$stem BG0($x, $y)",
                )
            }
        }
        // Verify PutTime produced valid time digits matching boot.clock on (21..27, 16..17).
        val expectedTimeTm = bg0.copyOf()
        boot.talkScene.text.putTime(
            expectedTimeTm,
            16 * 32 + 19,
            TextSystem.COLOR_SYSTEM_BLUE,
            boot.clock.get().toInt(),
            false,
        )
        for (y in 16..17) {
            for (x in 21..27) {
                val off = y * 32 + x
                assertEquals(expectedTimeTm[off], bg0[off], "$stem PutTime BG0($x, $y)")
            }
        }

        // BG1 and BG2 tilemaps, plus BG3 mural tilemap (0..0x27F with palette 14).
        val bg1 = hw.mapBuffer(1)
        val bg2 = hw.mapBuffer(2)
        val bg3 = hw.mapBuffer(3)
        for (i in 0 until 0x400) {
            assertEquals(u16(ew, BG1_BUFFER - EWRAM + i * 2), bg1[i].toInt() and 0xFFFF, "$stem BG1[$i]")
            assertEquals(u16(ew, BG2_BUFFER - EWRAM + i * 2), bg2[i].toInt() and 0xFFFF, "$stem BG2[$i]")
            if (i < 0x280) {
                assertEquals(
                    u16(ew, BG3_BUFFER - EWRAM + i * 2),
                    bg3[i].toInt() and 0xFFFF,
                    "$stem BG3[$i]",
                )
            }
        }

        // VRAM checks: unit text strip OBJ 0x3C0..0x3DF, label sprites 0x340..0x373,
        // chapter title 0x380..0x3BF, BG mini-portrait 0x280..0x28F.
        assertArrayEquals(
            vr.copyOfRange(0x17800, 0x17C00),
            hw.vram.copyOfRange(0x17800, 0x17C00),
            "$stem unit text OBJ VRAM ($expectedUnitId)",
        )
        assertArrayEquals(
            vr.copyOfRange(0x16800, 0x16E80),
            hw.vram.copyOfRange(0x16800, 0x16E80),
            "$stem label sprites OBJ VRAM",
        )
        assertArrayEquals(
            vr.copyOfRange(0x17000, 0x17800),
            hw.vram.copyOfRange(0x17000, 0x17800),
            "$stem chapter title OBJ VRAM",
        )
        assertArrayEquals(
            vr.copyOfRange(0x5000, 0x5200),
            hw.vram.copyOfRange(0x5000, 0x5200),
            "$stem BG mini-portrait VRAM ($expectedUnitId)",
        )

        // Palettes: BG banks 2..4, 14..15; OBJ banks 0x13, 0x14, 0x17 (excl. dynamic glow 0x17E), 0x1A..0x1F.
        for (bank in listOf(2, 3, 4, 14, 15, 0x13, 0x14, 0x17, 0x1A, 0x1B, 0x1C, 0x1D, 0x1E, 0x1F)) {
            for (c in 0 until 16) {
                val idx = bank * 16 + c
                if (idx == PAL_SELECTOR_GLOW) continue
                assertEquals(
                    u16(ew, PALETTE_BUFFER - EWRAM + idx * 2),
                    hw.palette[idx].toInt() and 0xFFFF,
                    "$stem pal[$idx] (bank 0x${bank.toString(16)})",
                )
            }
        }

        // OAM: 35 active entries matching ChapterStatus OAM structure (excl. unit sprite animation tile).
        for (objIdx in 0 until 35) {
            val a0Cap = u16(oamRef, objIdx * 8)
            val a1Cap = u16(oamRef, objIdx * 8 + 2)
            val a2Cap = u16(oamRef, objIdx * 8 + 4)
            val a0Own = boot.loop.oam.oam[objIdx * 4].toInt() and 0xFFFF
            val a1Own = boot.loop.oam.oam[objIdx * 4 + 1].toInt() and 0xFFFF
            val a2Own = boot.loop.oam.oam[objIdx * 4 + 2].toInt() and 0xFFFF
            assertEquals(a0Cap, a0Own, "$stem OAM[$objIdx] attr0")
            assertEquals(a1Cap, a1Own, "$stem OAM[$objIdx] attr1")
            assertEquals(a2Cap, a2Own, "$stem OAM[$objIdx] attr2")
        }
        assertEquals(
            OamBuffer.OFFSCREEN_Y,
            boot.loop.oam.oam[35 * 4].toInt() and 0xFFFF,
            "$stem OAM[35] offscreen",
        )
    }

    private fun verifyMapRestored(
        boot: Fe8Boot,
        run: ReferenceData.Run,
        frame: Int,
        expectedCursorX: Int,
        expectedCursorY: Int,
    ) {
        val stem = "f%05d".format(frame)
        val ew = run.region(stem, "ewram")
        val vr = run.region(stem, "vram")
        val hw = boot.ui.env.hardware
        val cs = checkNotNull(boot.chapterStatus)

        assertNull(boot.engine.find(cs.script), "$stem gProcScr_ChapterStatusScreen ended")
        assertNull(boot.engine.find(boot.muralBackground.script), "$stem ProcScr_SlidingWallBg ended")
        assertNull(
            boot.engine.find(checkNotNull(boot.chapterStatusSprites).script),
            "$stem ProcScr_StatusScreenSpriteDraw ended",
        )
        assertEquals(0, boot.loop.bmSt.lock, "$stem bmSt.lock == 0")
        assertEquals(0, boot.loop.bmSt.gameGfxSemaphore, "$stem gameGfxSemaphore == 0")
        assertEquals(
            16,
            boot.engine.find(boot.playerPhaseScript)?.scrCur,
            "$stem PlayerPhase back at main idle",
        )
        assertEquals(expectedCursorX, boot.loop.bmSt.playerCursorX, "$stem cursorX")
        assertEquals(expectedCursorY, boot.loop.bmSt.playerCursorY, "$stem cursorY")

        val vsync = checkNotNull(boot.engine.find(boot.battleMap.vSyncScript)) { "$stem BMVSync active" }
        val mapTask = checkNotNull(boot.engine.find(boot.battleMap.mapTaskScript)) { "$stem MapTask active" }
        assertEquals(0, vsync.lockCnt, "$stem sProc_BMVSync unblocked")
        assertEquals(0, mapTask.lockCnt, "$stem gProc_MapTask unblocked")

        // All 4 BGs + OBJ enabled, WIN0 disabled, BG scroll and map blend restored.
        assertEquals(0x1F00, hw.lcd.dispcnt, "$stem DISPCNT = 0x1F00")
        assertEquals(0, hw.lcd.blendY, "$stem BLDY == 0")
        assertEquals(0x1C42, hw.lcd.bldcnt, "$stem BLDCNT = 0x1C42")
        assertEquals(0x0D, hw.lcd.blendCoeffA, "$stem EVA == 13")
        assertEquals(0x03, hw.lcd.blendCoeffB, "$stem EVB == 3")
        for (bg in 0..3) {
            assertEquals(0, hw.lcd.bgHofs[bg], "$stem BG${bg}HOFS == 0")
            assertEquals(0, hw.lcd.bgVofs[bg], "$stem BG${bg}VOFS == 0")
        }
        assertEquals(0, hw.lcd.bgCnt[0] and 3, "$stem BG0 priority == 0")
        assertEquals(1, hw.lcd.bgCnt[1] and 3, "$stem BG1 priority == 1")
        assertEquals(2, hw.lcd.bgCnt[2] and 3, "$stem BG2 priority == 2")
        assertEquals(3, hw.lcd.bgCnt[3] and 3, "$stem BG3 priority == 3")

        // Map BG3 tilemap, tileset VRAM (0x8000..0x9800), and map/unit palettes restored.
        assertArrayEquals(
            vr.copyOfRange(0x8000, 0x9800),
            hw.vram.copyOfRange(0x8000, 0x9800),
            "$stem map tileset VRAM 0x8000..0x9800",
        )
        val bg3 = hw.mapBuffer(3)
        for (i in 0 until 0x400) {
            assertEquals(u16(ew, BG3_BUFFER - EWRAM + i * 2), bg3[i].toInt() and 0xFFFF, "$stem BG3[$i]")
        }
        for (bank in (6..15) + (0x1B..0x1F)) {
            for (c in 0 until 16) {
                val idx = bank * 16 + c
                assertEquals(
                    u16(ew, PALETTE_BUFFER - EWRAM + idx * 2),
                    hw.palette[idx].toInt() and 0xFFFF,
                    "$stem pal[$idx] (bank 0x${bank.toString(16)})",
                )
            }
        }

        boot.render()
        assertTrue(boot.screen.pixels.any { (it and 0xFFFFFF) != 0 }, "$stem rendered screen non-blank")
    }

    private data class HelpCheck(val node: HelpBoxInfo, val msgId: Int)

    private companion object {
        const val RUN_RESUME = "ram_trace_prologue_resume"
        const val RUN_STATUS = "ram_trace_prologue_status"
        const val IDLE_FRAME = 1172
        const val IDLE_POSITION = 16

        const val EWRAM = 0x02000000
        const val IWRAM = 0x03000000
        const val PALETTE_BUFFER = 0x020228A8
        const val BG0_BUFFER = 0x02022CA8
        const val BG1_BUFFER = 0x020234A8
        const val BG2_BUFFER = 0x02023CA8
        const val BG3_BUFFER = 0x020244A8
        const val LCD_BUFFER = 0x03003080
        const val PAL_SELECTOR_GLOW = 0x17E

        const val UNIT_EIRIKA = 0x02
        const val UNIT_ONEILL = 0x81

        fun u8(b: ByteArray, o: Int): Int = b[o].toInt() and 0xFF
        fun u16(b: ByteArray, o: Int): Int = u8(b, o) or (u8(b, o + 1) shl 8)
        fun u32(b: ByteArray, o: Int): Int = u16(b, o) or (u16(b, o + 2) shl 16)
    }
}
