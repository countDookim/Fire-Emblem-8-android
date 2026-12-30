package fe8.testing

import fe8.game.RomView
import fe8.game.bm.BattleMapStart
import fe8.game.bm.BmBattle
import fe8.game.bm.BmMap
import fe8.game.bm.BmMapRender
import fe8.game.bm.BmSt
import fe8.game.bm.CamMove
import fe8.game.bm.ChapterData
import fe8.game.bm.ChapterMapGfx
import fe8.game.bm.EntityBmMaps
import fe8.game.bm.MapMenu
import fe8.game.bm.MovementMap
import fe8.game.bm.PlaySt
import fe8.game.bm.PlayerPhase
import fe8.game.bm.UnitLoader
import fe8.game.bm.UnitSpriteHandles
import fe8.game.bm.UnitSprites
import fe8.game.bm.UnitSpritesOam
import fe8.game.bm.UnitTable
import fe8.game.flags.Fe8EventFlags
import fe8.game.save.PidStats
import fe8.game.scene.IntSupplier
import fe8.game.statscreen.StatScreen
import fe8.game.statscreen.StatScreenState
import fe8.game.text.Fe8Text
import fe8.game.ui.GreenText
import fe8.game.ui.HelpBox
import fe8.game.ui.HelpPromptSprite
import fe8.game.ui.ItemIcon
import fe8.game.ui.Menu
import fe8.game.ui.MenuScrollBar
import fe8.game.ui.MenuScrollBarState
import fe8.game.ui.MuralBackground
import fe8.game.ui.UiHand
import fe8.game.unitlist.UnitListInput
import fe8.game.unitlist.UnitListPageSlide
import fe8.game.unitlist.UnitListPages
import fe8.game.unitlist.UnitListScreen
import fe8.game.unitlist.UnitListSort
import fe8.game.unitlist.UnitListSprites
import fe8.game.unitlist.UnitListSpritesState
import fe8.game.unitlist.UnitListState
import gba.core.VerifiesPort
import gba.testkit.AllocationMeter
import gba.testkit.RamSymbols
import gba.testkit.ReferenceData
import gbafe.core.flags.FlagStore
import gbafe.core.rng.RngService
import gbafe.core.time.GameClock
import gbafe.input.KeyStatus
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.end
import gbafe.proc.ProcScripts.sleep
import gbafe.render.BgHardware
import gbafe.render.OamBuffer
import gbafe.render.ScreenFade
import gbafe.render.SpriteLayers
import gbafe.text.MsgHuffman
import gbafe.text.MsgStrings
import gbafe.text.TextHost
import gbafe.text.TextSystem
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
 * Differential tests for `IS-5d` (`UnitListScreenSprites_Init`, `UnitListScreenSprites_Main`,
 * `UnitListScreenSprites_Dummy`, `sub_8090418`, `UnitList_StartStatScreen`,
 * `UnitList_ResetFromStatScreen`, `UnitList_ResetDispFromStatScreen`, and `ProcScr_bmview`)
 * against `ram_trace_prologue_unit_list` (`f1275..1530`, `f1530..1605`, and `f1586..1637`).
 */
class UnitListSpritesAndStatReturnDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val sym = RamSymbols.fromEnvironment()
    private val romFile = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
        "baserom.gba",
    )

    @Test
    @VerifiesPort("UnitListScreenSprites_Init")
    fun `init spawns menu scrollbar, syncs unit sprites, and loads spinning arrow VRAM`() {
        val h = createHarness()
        h.seedFromSnapshot("f01290")
        h.hw.vram.fill(0, 0x10280, 0x10400)
        h.unitSprites.syncFlag = 2
        val ulProc = h.engine.start(h.unitList.fieldScript, 3)
        h.unitList.state.yScrollOff = 0
        h.unitList.state.sortedUnitCount = 2

        val bmview = h.engine.start(h.listSprites.script, ulProc)
        val st = bmview.state as UnitListSpritesState
        assertSame(h.listSprites.script, bmview.script)
        assertSame(ulProc, bmview.parent)
        assertEquals("bmview", bmview.name)
        assertSame(h.unitList.state, st.parentState)
        assertEquals(0, st.arrowBobClock)
        assertEquals(0, st.glowClock)
        assertEquals(0, st.prevScrollOff)
        assertEquals(0, st.isScrolling)
        assertEquals(7, st.leftArrowX)
        assertEquals(225, st.rightArrowX)
        assertEquals(0, st.leftArrowPhase)
        assertEquals(0, st.rightArrowPhase)
        assertEquals(4, st.leftArrowSpeed)
        assertEquals(4, st.rightArrowSpeed)
        assertEquals(0, h.unitSprites.syncFlag, "ForceSyncUnitSpriteSheet cleared syncFlag")

        val sbProc = st.scrollBarProc!!
        assertSame(bmview, sbProc.parent)
        val sbSt = sbProc.state as MenuScrollBarState
        assertEquals(224, sbSt.xBase)
        assertEquals(64, sbSt.yBase)
        assertEquals(10, sbSt.numSegments)
        assertEquals(0, sbSt.currentSegment)
        assertEquals(2, sbSt.numTotalRows)
        assertEquals(6, sbSt.numVisibleRows)
        assertEquals(0x390, sbSt.oam2Chr)
        assertEquals(0x1000, sbSt.oam2Pal)

        val vr1290 = h.run.region("f01290", "vram")
        assertArrayEquals(
            vr1290.copyOfRange(0x10280, 0x10400),
            h.hw.vram.copyOfRange(0x10280, 0x10400),
            "gImg_UiSpinningArrow_Horizontal at 0x06010280",
        )
    }

    @Test
    @VerifiesPort("UnitListScreenSprites_Main")
    @Tag("serial")
    fun `sprites main matches OAM, bounce, palette glow across f1275-1530 and f1586-1637`() {
        // Seed at f1290 and check OAM + glow across f1290..1530 (accounting for GBA overrun
        // frames 1326, 1366, 1406 where ProcScr_bmview did not run on hardware).
        val h = createHarness()
        h.seedFromSnapshot("f01290", spawnUnitList = true)

        val procs = h.run.watch("procs")
        val oamWatch = h.run.watch("oam")
        val palWatch = h.run.watch("pal")

        val bmview = h.engine.find(h.listSprites.script)!!
        val st = bmview.state as UnitListSpritesState
        assertBmviewStateMatches(procs, 1290, st, checkClocks = true)

        // Step 1 frame from f1289's ProcScr_bmview counters and verify f1290 OAM and glow match.
        h.seedBmviewPreStep(procs, 1290, st)
        h.runMainAndSyncOamOnly()
        assertBmviewStateMatches(procs, 1290, st, checkClocks = true)
        assertOamMatchesDump(oamWatch, 1290, h.lastPushedHiPut, h.oam, "f1290 Page 1")
        assertGlowMatches(palWatch, 1290, h.hw, h.run.region("f01290", "ewram"))
        assertBmviewStateMatches(procs, 1290, st, checkClocks = true)

        // Run through Page 1 -> 2 -> 3 -> 2, header cursor, Str sorts, and row 1 Seth (1291..1530).
        var checkedRightBounce1320 = false
        var checkedLeftBounce1400 = false
        for (f in 1291..1530) {
            if (f in OVERRUN_STEPS) {
                // GBA missed VBlank on r01326/r01366/r01406, so UnitList runs page slide without
                // running ProcScr_bmview's clock step on that overrun frame.
                h.runFramesWithoutSprites(f)
                continue
            }
            h.runFrames(f..f)
            if (f == 1320) {
                assertEquals(231, st.rightArrowX, "f1320 RIGHT bounce rightArrowX=231")
                assertEquals(30, st.rightArrowSpeed, "f1320 RIGHT bounce speed decremented")
                checkedRightBounce1320 = true
            }
            if (f == 1400) {
                assertEquals(1, st.leftArrowX, "f1400 LEFT bounce leftArrowX=1")
                assertEquals(30, st.leftArrowSpeed, "f1400 LEFT bounce speed decremented")
                checkedLeftBounce1400 = true
            }
            when (f) {
                1345, 1385, 1425, 1465, 1480, 1495, 1525 -> {
                    assertBmviewStateMatches(procs, f, st, checkClocks = true)
                    assertOamMatchesDump(oamWatch, f, h.lastPushedHiPut, h.oam, "f$f")
                    assertGlowMatches(palWatch, f, h.hw, h.run.region("f%05d".format(f), "ewram"))
                }
            }
        }
        assertTrue(checkedRightBounce1320)
        assertTrue(checkedLeftBounce1400)

        // Also check StatScreen return window f1586..1637 from f1586/r01586 state.
        h.runFrames(1531..1586)
        val bmviewRet = h.engine.find(h.listSprites.script)!!
        val stRet = bmviewRet.state as UnitListSpritesState
        h.seedBmviewFromProcs(procs, 1586, stRet)
        h.runFrames(1587..1605)
        assertNotNull(h.engine.find(h.listSprites.script), "ProcScr_bmview active at f1605")
        assertOamMatchesDump(
            oamWatch,
            1605,
            h.lastPushedHiPut,
            h.oam,
            "f1605 post-StatScreen Page 2 row 1",
        )
        assertGlowMatches(palWatch, 1605, h.hw, h.run.region("f01605", "ewram"))

        h.runFrames(1606..1637)
        assertNotNull(h.engine.find(h.listSprites.script), "ProcScr_bmview active until f1637")
        assertOamMatchesDump(oamWatch, 1637, h.lastPushedHiPut, h.oam, "f1637 pre-OnEnd")
        assertGlowMatches(palWatch, 1637, h.hw)

        // Steady-state 0 B/frame allocation check on UnitListScreenSprites_Main.
        if (AllocationMeter.supported) {
            val bmviewProc = h.engine.find(h.listSprites.script)!!
            h.keys.update(0)
            val bytes = AllocationMeter.measureMin(warmup = 50, iterations = 200) {
                h.sprites.clear()
                h.listSprites.main(bmviewProc)
            }
            assertEquals(0L, bytes, "UnitListScreenSprites_Main allocated heap bytes")
        }
    }

    @Test
    @VerifiesPort("UnitListScreenSprites_Dummy")
    fun `sprites dummy is a pure no-op terminator on ProcScr_bmview`() {
        val h = createHarness()
        h.seedFromSnapshot("f01290")
        val ulProc = h.engine.start(h.unitList.fieldScript, 3)
        val bmview = h.engine.start(h.listSprites.script, ulProc)

        // Verify ROM ProcScr_bmview (0x08A17B08) structure: name, call(Init), repeat(Main),
        // call(Dummy), end.
        assertEquals(0x01, h.rom.u16(ADDR_PROCSCR_BMVIEW + 0x00)) // PROC_NAME
        assertEquals(0x02, h.rom.u16(ADDR_PROCSCR_BMVIEW + 0x08)) // PROC_CALL (Init)
        assertEquals(0x03, h.rom.u16(ADDR_PROCSCR_BMVIEW + 0x10)) // PROC_REPEAT (Main)
        assertEquals(0x02, h.rom.u16(ADDR_PROCSCR_BMVIEW + 0x18)) // PROC_CALL (Dummy)
        assertEquals(0x08090B44 or 1, h.rom.u32(ADDR_PROCSCR_BMVIEW + 0x1C))
        assertEquals(0x00, h.rom.u16(ADDR_PROCSCR_BMVIEW + 0x20)) // PROC_END

        val palBefore = h.hw.palette.copyOf()
        val vramBefore = h.hw.vram.copyOf()
        val spritesAllocBefore = h.sprites.allocIt

        h.listSprites.dummy()
        assertArrayEquals(palBefore, h.hw.palette, "dummy() must not modify palette")
        assertArrayEquals(vramBefore, h.hw.vram, "dummy() must not modify VRAM")
        assertEquals(spritesAllocBefore, h.sprites.allocIt, "dummy() must not push sprites")

        // Break repeat(Main) so ProcScr_bmview executes call(Dummy) then ends cleanly.
        h.engine.breakProc(bmview)
        h.engine.run(bmview)
        assertNull(bmview.script, "ProcScr_bmview ended after UnitListScreenSprites_Dummy")
        assertArrayEquals(palBefore, h.hw.palette)
        assertArrayEquals(vramBefore, h.hw.vram)
        assertEquals(spritesAllocBefore, h.sprites.allocIt)
    }

    @Test
    @VerifiesPort("sub_8090418")
    fun `sub_8090418 restores row 1 Seth from GetLastStatScreenUid matching r01586`() {
        val h = createHarness()
        h.seedFromSnapshot("call_UnitList_ResetFromStatScreen_1_entry")
        val ulProc = h.engine.start(h.unitList.fieldScript, 3)
        val st = h.unitList.state
        st.sortedUnitCount = 2
        st.sortedUnitsBuf[0].unitId = 2 // Eirika (index 2)
        st.sortedUnitsBuf[1].unitId = 1 // Seth (index 1)
        st.sortedUnits[0] = st.sortedUnitsBuf[0]
        st.sortedUnits[1] = st.sortedUnitsBuf[1]
        st.unitIndex = 0
        st.rowCursor = 0
        st.yScrollOff = 16

        h.statScreenState.setLastStatScreenUid(1)
        h.unitList.sub8090418(ulProc, isPrepMenu = false)

        val r1586 = ProcArrayDump.ofWatch(h.run.watch("procs"), 1586, h.names)
            .find("ProcScr_UnitListScreen_Field")!!
        assertEquals(r1586.u8(0x30), st.unitIndex, "unitIndex restored to 1 (Seth)")
        assertEquals(r1586.u8(0x2C), st.rowCursor, "rowCursor restored to 1")
        assertEquals(r1586.u16(0x3E), st.yScrollOff, "yScrollOff restored to 0")

        // When GetLastStatScreenUid matches row 0 (Eirika, uid 2), restores row 0.
        st.yScrollOff = 16
        st.rowCursor = 3
        h.statScreenState.setLastStatScreenUid(2)
        h.unitList.sub8090418(ulProc, isPrepMenu = false)
        assertEquals(0, st.unitIndex)
        assertEquals(0, st.rowCursor)
        assertEquals(0, st.yScrollOff)
    }

    @Test
    @VerifiesPort("UnitList_StartStatScreen")
    fun `startStatScreen cleans up child procs, configures StatScreen, and saves sort type`() {
        val h = createHarness()
        val calls = readCalls(h.run)
        assertTrue(calls.any { it[0] == "call_UnitList_StartStatScreen_1_entry" && it[1] == "1531" })
        assertTrue(calls.any { it[0] == "call_UnitList_StartStatScreen_1_exit" && it[1] == "1531" })

        h.seedFromSnapshot("f01248", spawnMapPhase = true)
        h.runFrames(1249..1531)

        val ulProc = h.engine.find(h.unitList.fieldScript)!!
        val st = h.unitList.state
        val refProc1531 = ProcArrayDump.ofWatch(h.run.watch("procs"), 1531, h.names)
            .find("ProcScr_UnitListScreen_Field")!!
        val ew1531 = h.run.region("r01531", "ewram")
        val iw1531 = h.run.region("r01531", "iwram")

        assertEquals(1, h.endAllMusCalls, "EndAllMus called")
        assertNull(h.engine.find(h.listSprites.script), "ProcScr_bmview ended")
        assertNull(h.engine.find(h.scrollBar.script), "ProcScr_menu_scroll ended")
        assertNull(h.engine.find(h.mural.script), "ProcScr_SlidingWallBg ended")
        assertNull(h.engine.find(h.greenText.script), "ProcScr_GreenTextColor ended")

        val refLcd1531 = gbafe.render.LcdControl().apply {
            readFrom(iw1531, G_LCD_CONTROL - IWRAM_BASE)
        }
        assertEquals(0, h.hw.lcd.dispcnt and 0xE000, "WIN0/WIN1/OBJWIN disabled")
        assertEquals(refLcd1531.dispcnt and 0xE000, h.hw.lcd.dispcnt and 0xE000)

        assertEquals(
            u16(ew1531, ADDR_STATSCREEN_INFO - EWRAM_BASE + 2),
            h.statScreenState.info.config,
            "sStatScreenInfo.config == 0x1F",
        )
        assertEquals(0x1F, h.statScreenState.info.config)
        assertEquals(listOf(1), h.startedStatScreenUnits, "StartStatScreen called for Seth (1)")
        assertEquals(
            u8(ew1531, G_PLAYST - EWRAM_BASE + 0x1A),
            h.playSt.lastUnitSortType,
            "gPlaySt.lastUnitSortType == 0x87",
        )
        assertEquals(0x87, h.playSt.lastUnitSortType)
        assertEquals(UnitListState.STATE_STAT_SCREEN, st.listState)
        assertEquals(refProc1531.u8(0x28), ulProc.lockCnt, "ulProc blocked by StatScreen")
        assertEquals(refProc1531.scrCur, ulProc.scrCur)
    }

    @Test
    @VerifiesPort("UnitList_ResetFromStatScreen")
    fun `resetFromStatScreen rebuilds display, restores Seth row 1, and blanks layers`() {
        val h = createHarness()
        val calls = readCalls(h.run)
        assertTrue(
            calls.any { it[0] == "call_UnitList_ResetFromStatScreen_1_entry" && it[1] == "1584" },
        )
        assertTrue(
            calls.any { it[0] == "call_UnitList_ResetFromStatScreen_1_exit" && it[1] == "1586" },
        )

        h.seedFromSnapshot("f01248", spawnMapPhase = true)
        h.runFrames(1249..1580)
        // Dummy StatScreen closes on B at f1580 -> sleeps 1 -> ends f1582 -> ulProc sleep(1)
        // f1583 -> UnitList_ResetFromStatScreen at f1584!
        h.runFrames(1581..1584)

        val ulProc = h.engine.find(h.unitList.fieldScript)!!
        val st = h.unitList.state

        assertEquals(1, h.statScreenState.getLastStatScreenUid())
        assertEquals(UnitListState.STATE_LIST, st.listState)
        assertEquals(UnitListState.PAGE_2, st.page)
        assertEquals(1, st.unitIndex)
        assertEquals(1, st.rowCursor)
        assertEquals(0, st.yScrollOff)
        assertEquals(7, st.sortKey)
        assertEquals(1, st.sortDir)
        assertNotNull(h.engine.find(h.listSprites.script), "ProcScr_bmview restarted")
        assertNotNull(h.engine.find(h.scrollBar.script), "ProcScr_menu_scroll restarted")
        assertNotNull(h.engine.find(h.mural.script), "ProcScr_SlidingWallBg restarted")
        assertNotNull(h.engine.find(h.greenText.script), "ProcScr_GreenTextColor restarted")

        val dispIo1584 = h.run.watch("displayio")
        assertEquals(u16(dispIo1584.step(1584), 0x00), h.hw.lcd.dispcnt, "DISPCNT == 0x2000")
        assertEquals(0x2000, h.hw.lcd.dispcnt)
        assertEquals(32, ulProc.scrCur, "sleeping before UnitList_ResetDispFromStatScreen")
    }

    @Test
    @VerifiesPort("UnitList_ResetDispFromStatScreen")
    fun `resetDispFromStatScreen restores DISPCNT 0x3F00 and settles Page 2 row 1 Seth`() {
        val h = createHarness()
        h.seedFromSnapshot("f01248", spawnMapPhase = true)
        h.runFrames(1249..1584)
        assertEquals(0x2000, h.hw.lcd.dispcnt, "precondition: blanked by ResetFromStatScreen")

        // Next frame (f1585) runs UnitList_ResetDispFromStatScreen and goto(1) -> SetBlendEffects.
        h.runFrames(1585..1585)
        val ulProc = h.engine.find(h.unitList.fieldScript)!!
        val dispIo = h.run.watch("displayio")
        assertEquals(u16(dispIo.step(1591), 0x00), h.hw.lcd.dispcnt, "DISPCNT == 0x3F00")
        assertEquals(0x3F00, h.hw.lcd.dispcnt)
        assertEquals(12, ulProc.scrCur, "returned to label 1 idle loop")

        // Direct invocation also enables all 5 display layers from 0.
        h.hw.lcd.setDispEnable(0, 0, 0, 0, 0)
        h.unitList.resetDispFromStatScreen()
        assertEquals(0x1F00, h.hw.lcd.dispcnt and 0x1F00)

        // Advance to settled f1605 and verify Page 2, BG0/BG2, BG0VOFS, OAM, and palette.
        h.runFrames(1586..1586)
        h.seedBmviewFromProcs(
            h.run.watch("procs"),
            1586,
            h.engine.find(h.listSprites.script)!!.state as UnitListSpritesState,
        )
        h.runFrames(1587..1605)
        val ew1605 = h.run.region("f01605", "ewram")
        val bg0 = h.hw.mapBuffer(0)
        val bg2 = h.hw.mapBuffer(2)
        for (i in 0 until 0x400) {
            assertEquals(
                u16(ew1605, G_BG0_TILEMAP - EWRAM_BASE + i * 2),
                bg0[i].toInt() and 0xFFFF,
                "f1605 BG0[$i]",
            )
            assertEquals(
                u16(ew1605, G_BG2_TILEMAP - EWRAM_BASE + i * 2),
                bg2[i].toInt() and 0xFFFF,
                "f1605 BG2[$i]",
            )
        }
        assertEquals(u16(dispIo.step(1605), 0x12), h.hw.lcd.bgVofs[0], "f1605 BG0VOFS == 200")
        assertOamMatchesDump(h.run.watch("oam"), 1605, h.lastPushedHiPut, h.oam, "f1605 settled")
    }

    private fun readCalls(run: ReferenceData.Run): List<List<String>> {
        val callsFile = File(ref.root, "${run.name}/calls.txt")
        assumeTrue(callsFile.isFile, "${run.name} has no calls.txt")
        return callsFile.readLines().filter { it.isNotBlank() }.map { it.trim().split(Regex("\\s+")) }
    }

    private fun assertBmviewStateMatches(
        procs: gba.testkit.WatchTrace,
        step: Int,
        st: UnitListSpritesState,
        checkClocks: Boolean,
    ) {
        val refProc = ProcArrayDump.ofWatch(procs, step, PROC_NAMES).find("ProcScr_bmview")!!
        assertEquals(refProc.u16(0x38), st.prevScrollOff, "f$step unk_38")
        assertEquals(refProc.u8(0x3A), st.isScrolling, "f$step unk_3a")
        assertEquals(refProc.u16(0x3E).toShort().toInt(), st.leftArrowX, "f$step unk_3e")
        assertEquals(refProc.u16(0x40).toShort().toInt(), st.rightArrowX, "f$step unk_40")
        assertEquals(refProc.u16(0x46).toShort().toInt(), st.leftArrowSpeed, "f$step unk_46")
        assertEquals(refProc.u16(0x48).toShort().toInt(), st.rightArrowSpeed, "f$step unk_48")
        if (checkClocks) {
            assertEquals(refProc.u8(0x3B), st.arrowBobClock, "f$step unk_3b")
            assertEquals(refProc.u8(0x3C), st.glowClock, "f$step unk_3c")
        }
    }

    private fun assertGlowMatches(
        palWatch: gba.testkit.WatchTrace,
        step: Int,
        hw: BgHardware,
        ewram: ByteArray? = null,
    ) {
        val actual = hw.palette[0x19E].toInt() and 0xFFFF
        if (ewram != null) {
            assertEquals(
                u16(ewram, G_PALETTE_BUFFER - EWRAM_BASE + 0x19E * 2),
                actual,
                "f$step ewram gPaletteBuffer[0x19E]",
            )
        }
        // palWatch is sampled before OnVBlank syncs gPaletteBuffer, so frame `step` lands in
        // PAL RAM at `step + 1`.
        assertEquals(palWatch.u16(step + 1, 0x19E * 2), actual, "f$step pal RAM[0x19E]")
    }

    private fun assertOamMatchesDump(
        oamWatch: gba.testkit.WatchTrace,
        step: Int,
        pushedHiPut: Int,
        oam: OamBuffer,
        label: String,
    ) {
        // oamWatch is sampled before OnVBlank syncs gOamHi to hardware OAM, so frame `step`
        // lands in OAM RAM at `step + 1` (same timing as palWatch above).
        val oamStep = step + 1
        val expectedCount = countActiveOam(oamWatch, oamStep)
        assertEquals(expectedCount * 4, pushedHiPut, "$label active OAM entry count")
        for (i in 0 until expectedCount) {
            for (hwIdx in 0..2) {
                val expected = oamWatch.u16(oamStep, i * 8 + hwIdx * 2)
                val actual = oam.oam[i * 4 + hwIdx].toInt() and 0xFFFF
                assertEquals(expected, actual, "$label OAM[$i] halfword $hwIdx")
            }
        }
    }

    private fun countActiveOam(oamWatch: gba.testkit.WatchTrace, step: Int): Int {
        var count = 0
        for (i in 0 until OamBuffer.OBJ_COUNT) {
            val a0 = oamWatch.u16(step, i * 8)
            val a1 = oamWatch.u16(step, i * 8 + 2)
            val a2 = oamWatch.u16(step, i * 8 + 4)
            if (((a0 shr 8) and 3) == 2) break
            if (a0 == 0 && a1 == 0 && a2 == 0) break
            if ((a0 and 0xFF) == OamBuffer.OFFSCREEN_Y && (a1 and 0x1FF) == 0) break
            count++
        }
        return count
    }

    private inner class Harness(
        val run: ReferenceData.Run,
        val names: Map<Int, String>,
        romBytes: ByteArray,
    ) {
        val rom = RomView.ofRom(romBytes)
        val engine = ProcEngine()
        val hw = BgHardware()
        val oam = OamBuffer()
        val playSt = PlaySt()
        val bmSt = BmSt()
        val chapterData = ChapterData(rom)
        val units = UnitTable(rom)
        val map = BmMap(rom, chapterData, bmSt)
        val camMove = CamMove(engine, bmSt)
        val keys = KeyStatus()
        val sprites = SpriteLayers()
        val hand = UiHand(rom, sprites)
        val screenFade = ScreenFade(engine, hw.lcd)
        val unitSprites = UnitSprites(rom, hw, bmSt)
        val handles = UnitSpriteHandles(rom, unitSprites, units)
        val chapterMapGfx = ChapterMapGfx(rom, chapterData, hw, playSt)
        val statScreenState = StatScreenState()
        val gameClock = GameClock()

        var lock = 0

        val drawnIconLookupTable = ByteArray(ItemIcon.MAX_ICON_COUNT * ItemIcon.ICON_ENTRY_SIZE)
        val iconGfxIdLookupTable = ByteArray(ItemIcon.MAX_ICON_GFX_COUNT)

        private val textHost = object : TextHost {
            override fun language(): Int = 1

            override fun applyTextPalette(talk: Boolean, palid: Int) {
                val palAddr = PAL_TEXT + if (talk) 0x20 else 0
                val base = palid * 16
                for (i in 0 until 16) {
                    hw.palette[base + i] = rom.u16(palAddr + 2 * i).toShort()
                }
                hw.palette[base] = 0
                hw.enablePaletteSync()
            }

            override fun readVram32(addr: Int): Int {
                val offset = addr - VRAM_BASE
                return (hw.vram[offset].toInt() and 0xFF) or
                    ((hw.vram[offset + 1].toInt() and 0xFF) shl 8) or
                    ((hw.vram[offset + 2].toInt() and 0xFF) shl 16) or
                    ((hw.vram[offset + 3].toInt() and 0xFF) shl 24)
            }

            override fun writeVram32(addr: Int, value: Int) {
                val offset = addr - VRAM_BASE
                for (k in 0..3) {
                    hw.vram[offset + k] = (value shr (8 * k)).toByte()
                }
            }

            override fun clearVram(dest: Int, byteCount: Int) {
                val offset = dest - VRAM_BASE
                hw.vram.fill(0, offset, offset + byteCount)
            }
        }

        val text = TextSystem(romBytes, textHost, Fe8Text.CONFIG)
        val messages: MsgStrings
        val greenText = GreenText(engine, rom, hw, IntSupplier { gameClock.frames.toInt() })
        val helpBox: HelpBox
        val unitLoader = UnitLoader(units, rom, { 0 }, RngService(), { false })
        val battle: BmBattle
        val flags = object : FlagStore {
            override fun checkFlag(id: Int): Boolean = false
            override fun setFlag(id: Int) = Unit
            override fun clearFlag(id: Int) = Unit
        }
        val unitSpritesOam = UnitSpritesOam(
            rom = rom,
            units = units,
            handles = handles,
            bmSt = bmSt,
            playSt = playSt,
            chapters = chapterData,
            flags = flags,
            oam = oam,
            unitSprites = unitSprites,
            spriteLayers = sprites,
        )
        val battleMap = BattleMapStart(
            engine,
            playSt,
            bmSt,
            hw,
            chapterData,
            map,
            chapterMapGfx,
            BmMapRender(bmSt, map, hw),
            Fe8EventFlags.create(),
            RngService(),
            gameClock,
            units,
        )
        val phase: PlayerPhase
        val menu: Menu
        val mapMenu: MapMenu
        val unitList: UnitListScreen
        val pages: UnitListPages
        val sort: UnitListSort
        val input: UnitListInput
        val pageSlide: UnitListPageSlide
        val scrollBar = MenuScrollBar(engine, rom, hw)
        val mural = MuralBackground(engine, rom, hw)
        val listSprites: UnitListSprites
        val pidStats: PidStats
        val statScreen: StatScreen

        var endAllMusCalls = 0
        var lastPushedHiPut = 0
        val startedStatScreenUnits = mutableListOf<Int>()

        private val dummyStatScreenScript = ProcScript(
            "gProcScr_StatScreen",
            listOf(
                gbafe.proc.ProcScripts.repeat { proc ->
                    if ((keys.newKeys and 0x0002) != 0) {
                        statScreenState.info.unitId = units.index(statScreenState.unit) and 0xFF
                        engine.breakProc(proc)
                    }
                },
                sleep(2),
                end(),
            ),
        )

        private val pushSprite: (SpriteLayers.Entry) -> Unit = { entry ->
            oam.putHi(entry.oam1, entry.oam0, entry.obj!!.data, entry.oam2)
        }

        init {
            val root = u32(romBytes, 0x0815D488 - ROM_BASE) - ROM_BASE
            messages = MsgStrings(
                romBytes,
                MsgHuffman(romBytes, 0x0815A72C - ROM_BASE, root),
                0x0815D48C - ROM_BASE,
            )
            helpBox = HelpBox(
                engine,
                sprites,
                hw,
                rom,
                text,
                HelpPromptSprite(engine, sprites, hw, rom),
                messages,
            )
            battle = BmBattle(rom, units, unitLoader, playSt, bmSt) { y, x -> map.terrain[y, x] }
            unitSprites.clockSource = gameClock

            phase = PlayerPhase(
                engine, bmSt, playSt, map, units, camMove, EntityBmMaps(map, units, playSt),
                BmMapRender(bmSt, map, hw), keys, { false },
                movementMap = MovementMap(rom, map, units, playSt),
            )
            menu = Menu(engine, rom, hw, text, messages, keys, hand, greenText, camMove.script)
            menu.hooks.lockGame = { lock++ }
            menu.hooks.unlockGame = { lock-- }
            menu.hooks.gameClock = IntSupplier { gameClock.frames.toInt() }

            mapMenu = MapMenu(engine, rom, playSt, flags, hw, text, messages) { phase.script }

            unitList = UnitListScreen(
                engine = engine,
                rom = rom,
                hardware = hw,
                playSt = playSt,
                units = units,
                battle = battle,
                unitSprites = unitSprites,
                chapterMapGfx = chapterMapGfx,
                greenText = greenText,
                helpBox = helpBox,
                screenFade = screenFade,
                text = text,
                messages = messages,
                drawnIconLookupTable = drawnIconLookupTable,
                iconGfxIdLookupTable = iconGfxIdLookupTable,
            )
            pages = UnitListPages(
                rom = rom,
                hardware = hw,
                units = units,
                unitLoader = unitLoader,
                battle = battle,
                text = text,
                messages = messages,
                state = unitList.state,
                drawnIconLookupTable = drawnIconLookupTable,
                iconGfxIdLookupTable = iconGfxIdLookupTable,
            )
            sort = UnitListSort(rom, units, battle, unitList.state)
            input = UnitListInput(
                engine = engine,
                rom = rom,
                hardware = hw,
                keys = keys,
                playSt = playSt,
                units = units,
                statScreenState = statScreenState,
                greenText = greenText,
                helpBox = helpBox,
                text = text,
                state = unitList.state,
                drawnIconLookupTable = drawnIconLookupTable,
                iconGfxIdLookupTable = iconGfxIdLookupTable,
            )
            pageSlide = UnitListPageSlide(
                engine = engine,
                rom = rom,
                hardware = hw,
                state = unitList.state,
                drawnIconLookupTable = drawnIconLookupTable,
                iconGfxIdLookupTable = iconGfxIdLookupTable,
            )
            listSprites = UnitListSprites(
                engine = engine,
                rom = rom,
                hardware = hw,
                keys = keys,
                sprites = sprites,
                uiHand = hand,
                menuScrollBar = scrollBar,
                unitSprites = unitSprites,
                unitSpritesOam = unitSpritesOam,
                unitListState = unitList.state,
                clockSource = gameClock,
            )
            pidStats = PidStats(rom)
            statScreen = StatScreen(
                engine = engine,
                rom = rom,
                hardware = hw,
                playSt = playSt,
                units = units,
                pidStats = pidStats,
                state = statScreenState,
            )

            // Wire IS-5a..f together cleanly.
            unitList.wireStatScreenCallbacks()
            unitList.hooks.lockGame = { lock++ }
            unitList.hooks.unlockGame = { lock-- }
            unitList.hooks.bMapDispSuspend = { battleMap.bMapDispSuspend() }
            unitList.hooks.bMapDispResume = { battleMap.bMapDispResume() }
            unitList.hooks.endAllMus = { endAllMusCalls++ }
            unitList.hooks.canUnitSupportNow = { uid, num ->
                battle.supportReliance.canUnitSupportNow(uid, num)
            }
            unitList.hooks.sortUnitList = { key, order -> sort.sortUnitList(key, order) }
            unitList.hooks.drawSortKeyLabel = { key -> pages.sub8090238(key) }
            unitList.hooks.putRow = { proc, unitNum, tm, page, putName ->
                pages.putRow(proc, unitNum, tm, page, putName)
            }
            unitList.hooks.drawPageHeaders = { maxPages, page, drawHeaders ->
                pages.sub8092298(maxPages, page, drawHeaders)
            }
            unitList.hooks.spriteProcScript = { listSprites.script }
            unitList.hooks.startMuralBackground = { parent, vramOff, pal ->
                mural.startMuralBackground(parent, vramOff, pal)
            }
            unitList.hooks.loopMain = { input.sub8091AEC(it) }
            unitList.hooks.onEnd = { input.unitListOnEnd(it) }
            unitList.hooks.startPageChange = { pageSlide.startPageChange(it) }
            unitList.hooks.pageChangeOut = { pageSlide.sub8091D54(it) }
            unitList.hooks.pageChangeIn = { pageSlide.sub8091F10(it) }
            unitList.hooks.setStatScreenConfig = { statScreen.state.setStatScreenConfig(it) }
            unitList.hooks.getLastStatScreenUid = { statScreen.state.getLastStatScreenUid() }
            unitList.hooks.openStatScreen = { uid, parent ->
                startedStatScreenUnits.add(uid)
                statScreenState.unit = uid
                engine.startBlocking(dummyStatScreenScript, parent)
            }

            input.hooks.sortUnitList = { key, order -> sort.sortUnitList(key, order) }
            input.hooks.putRow = { proc, unitNum, tm, page, putName ->
                pages.putRow(proc, unitNum, tm, page, putName)
            }
            input.hooks.drawSortKeyLabel = { key -> pages.sub8090238(key) }
            input.hooks.updateWeaponIconCache = { yScrollOff -> pages.sub8090358(yScrollOff) }

            pageSlide.hooks.putRow = { proc, unitNum, tm, page, putName ->
                pages.putRow(proc, unitNum, tm, page, putName)
            }
            pageSlide.hooks.drawColumnNames = { tm, page -> pages.drawColumnNames(tm, page) }
            pageSlide.hooks.drawSortKeyLabel = { key -> pages.sub8090238(key) }
            pageSlide.hooks.drawPageHeaders = { maxPages, page, drawHeaders ->
                pages.sub8092298(maxPages, page, drawHeaders)
            }

            mapMenu.hooks.battleMapKind = {
                fe8.game.bm.BattleMapKind.getBattleMapKind(playSt.chapterIndex, NoNodes)
            }
            mapMenu.hooks.isGuideLocked = { false }
            mapMenu.hooks.guideTextShowGreenOrNormal = { true }
            mapMenu.hooks.startUnitListScreenField = { unitList.startUnitListScreenField() }
            mapMenu.install(menu, rom)

            phase.hooks.unitSelectEnabled = true
            phase.hooks.startMapMenu = { x ->
                menu.startOrphanMenuAdjusted(Menu.MAP_MENU_DEF, x, 1, 0x17)
            }
        }

        fun seedFromSnapshot(
            tag: String,
            spawnMapPhase: Boolean = false,
            spawnUnitList: Boolean = false,
        ) {
            val ew = run.region(tag, "ewram")
            val iw = run.region(tag, "iwram")
            val vram = if (tag.startsWith("f")) run.region(tag, "vram") else null

            playSt.decode(ew, G_PLAYST - EWRAM_BASE)
            bmSt.decode(ew, G_BMST - EWRAM_BASE)
            map.initChapterMap(playSt.chapterIndex)
            units.loadFrom(ew)
            readPool(ew, iw, G_BM_MAP_TERRAIN, map, map.terrain)
            readPool(ew, iw, G_BM_MAP_UNIT, map, map.unit)
            for (bg in 0..3) {
                val at = G_BG0_TILEMAP + bg * 0x800 - EWRAM_BASE
                val buf = hw.mapBuffer(bg)
                for (i in 0 until 0x400) buf[i] = u16(ew, at + i * 2).toShort()
            }
            for (i in 0 until 0x200) {
                hw.palette[i] = u16(ew, G_PALETTE_BUFFER - EWRAM_BASE + i * 2).toShort()
            }
            hw.lcd.readFrom(iw, G_LCD_CONTROL - IWRAM_BASE)
            keys.readFrom(ew, G_KEY_STATUS - EWRAM_BASE)
            hand.prevX = s16(ew, G_HAND_PREV - EWRAM_BASE)
            hand.prevY = s16(ew, G_HAND_PREV - EWRAM_BASE + 2)
            hand.prevClockFrame = u32(ew, G_HAND_PREV - EWRAM_BASE + 4)
            if (vram != null) {
                vram.copyInto(hw.vram)
            }
            text.initTextFont(null, 0x06001000, 0x80, 0)
            text.activeFont.chrCounter = u16(ew, G_DEFAULT_FONT - EWRAM_BASE + 0x12)

            val slotBase = sym["gUnitSpriteSlots"].address - EWRAM_BASE
            for (i in 0 until 0xD0) unitSprites.slots[i] = ew[slotBase + i]
            unitSprites.gfx32Counter = u8(ew, sym["gSMS32xGfxIndexCounter"].address - EWRAM_BASE)
            unitSprites.gfx16Counter = u8(ew, sym["gSMS16xGfxIndexCounter"].address - EWRAM_BASE)
            unitSprites.syncFlag = u8(ew, G_SMS_SYNC_FLAG - EWRAM_BASE)
            gameClock.frames = u32(iw, G_GAME_CLOCK - IWRAM_BASE).toLong()

            if (spawnMapPhase) {
                val phaseProc = engine.start(phase.script, 2)
                engine.goto(phaseProc, 9)
                engine.run(engine.root(2))
            }

            if (spawnUnitList) {
                val ulProc = engine.start(unitList.fieldScript, 3)
                val st = unitList.state
                st.listState = u8(ew, G_PROC_UL_UNIT_START + 0x29)
                st.hasSorted = u8(ew, G_PROC_UL_UNIT_START + 0x2A)
                st.helpActive = u8(ew, G_PROC_UL_UNIT_START + 0x2B)
                st.rowCursor = u8(ew, G_PROC_UL_UNIT_START + 0x2C)
                st.colCursor = u8(ew, G_PROC_UL_UNIT_START + 0x2D)
                st.maxPages = u8(ew, G_PROC_UL_UNIT_START + 0x2E)
                st.page = u8(ew, G_PROC_UL_UNIT_START + 0x2F)
                st.unitIndex = u8(ew, G_PROC_UL_UNIT_START + 0x30)
                st.unk31 = u8(ew, G_PROC_UL_UNIT_START + 0x31)
                st.sortKey = u8(ew, G_PROC_UL_UNIT_START + 0x32)
                st.sortDirTmp = u8(ew, G_PROC_UL_UNIT_START + 0x33)
                st.sortDir = u8(ew, G_PROC_UL_UNIT_START + 0x34)
                st.sortCol = u8(ew, G_PROC_UL_UNIT_START + 0x35)
                st.pageTarget = u8(ew, G_PROC_UL_UNIT_START + 0x36)
                st.prevPage = u8(ew, G_PROC_UL_UNIT_START + 0x37)
                st.slideProgress = u8(ew, G_PROC_UL_UNIT_START + 0x38)
                st.mode = u8(ew, G_PROC_UL_UNIT_START + 0x39)
                st.allyCount = u8(ew, G_PROC_UL_UNIT_START + 0x3A)
                st.deployedCount = u8(ew, G_PROC_UL_UNIT_START + 0x3B)
                st.unk3c = u16(ew, G_PROC_UL_UNIT_START + 0x3C)
                st.yScrollOff = u16(ew, G_PROC_UL_UNIT_START + 0x3E)
                st.sortedUnitCount = u8(ew, G_UNKNOWN_0200F158 - EWRAM_BASE)
                for (i in 0 until st.sortedUnitCount) {
                    val ptr = u32(ew, G_SORTED_UNITS - EWRAM_BASE + i * 4)
                    val unitPtr = u32(ew, ptr - EWRAM_BASE)
                    st.sortedUnitsBuf[i].unitId = when (unitPtr) {
                        ADDR_UNIT_SETH -> 1
                        ADDR_UNIT_EIRIKA -> 2
                        else -> error("unexpected unit ptr")
                    }
                    st.sortedUnits[i] = st.sortedUnitsBuf[i]
                }
                for (i in 0 until UnitListState.ROW_GLOW_COLOR_COUNT) {
                    st.rowGlowColors[i] = u16(ew, G_UNKNOWN_02013460 - EWRAM_BASE + i * 2).toShort()
                }
                st.spriteProc = engine.start(listSprites.script, ulProc)
                st.muralProc = mural.startMuralBackground(null, 0, 10)
                greenText.startGreenText(ulProc)
                seedBmviewFromProcs(
                    run.watch("procs"),
                    1290,
                    st.spriteProc!!.state as UnitListSpritesState,
                )
                engine.goto(ulProc, 1)
                engine.run(ulProc)
                // Re-sync ProcScr_bmview to exact f1290 state after engine.run(ulProc) stepped it.
                seedBmviewFromProcs(
                    run.watch("procs"),
                    1290,
                    st.spriteProc!!.state as UnitListSpritesState,
                )
            }
        }

        fun seedBmviewPreStep(
            procs: gba.testkit.WatchTrace,
            step: Int,
            st: UnitListSpritesState,
        ) {
            seedBmviewFromProcs(procs, step, st)
            st.arrowBobClock = (st.arrowBobClock - 1) and 0xFF
            st.glowClock = (st.glowClock - 1) and 0xFF
            st.leftArrowPhase = (st.leftArrowPhase - st.leftArrowSpeed).toShort().toInt()
            st.rightArrowPhase = (st.rightArrowPhase - st.rightArrowSpeed).toShort().toInt()
        }

        fun seedBmviewFromProcs(
            procs: gba.testkit.WatchTrace,
            step: Int,
            st: UnitListSpritesState,
        ) {
            val refProc = ProcArrayDump.ofWatch(procs, step, names).find("ProcScr_bmview")!!
            st.prevScrollOff = refProc.u16(0x38)
            st.isScrolling = refProc.u8(0x3A)
            st.arrowBobClock = refProc.u8(0x3B)
            st.glowClock = refProc.u8(0x3C)
            st.leftArrowX = refProc.u16(0x3E).toShort().toInt()
            st.rightArrowX = refProc.u16(0x40).toShort().toInt()
            st.leftArrowPhase = refProc.u16(0x42).toShort().toInt()
            st.rightArrowPhase = refProc.u16(0x44).toShort().toInt()
            st.leftArrowSpeed = refProc.u16(0x46).toShort().toInt()
            st.rightArrowSpeed = refProc.u16(0x48).toShort().toInt()
        }

        fun runMainAndSyncOamOnly() {
            val bmview = engine.find(listSprites.script)!!
            sprites.clear()
            oam.clear(0, OamBuffer.OBJ_COUNT)
            oam.hiPut = 0
            listSprites.main(bmview)
            sprites.pushLayerObjects(0, pushSprite)
            sprites.pushLayerObjects(13, pushSprite)
            lastPushedHiPut = oam.hiPut
            oam.syncHi()
        }

        fun runFramesWithoutSprites(frame: Int) {
            val bmview = engine.find(listSprites.script)
            val savedClock = bmview?.let { (it.state as UnitListSpritesState) }
            val bob = savedClock?.arrowBobClock ?: 0
            val glow = savedClock?.glowClock ?: 0
            val lp = savedClock?.leftArrowPhase ?: 0
            val rp = savedClock?.rightArrowPhase ?: 0
            val ls = savedClock?.leftArrowSpeed ?: 4
            val rs = savedClock?.rightArrowSpeed ?: 4
            val lx = savedClock?.leftArrowX ?: 7
            val rx = savedClock?.rightArrowX ?: 225
            runFrames(frame..frame)
            if (savedClock != null) {
                savedClock.arrowBobClock = bob
                savedClock.glowClock = glow
                savedClock.leftArrowPhase = lp
                savedClock.rightArrowPhase = rp
                savedClock.leftArrowSpeed = ls
                savedClock.rightArrowSpeed = rs
                savedClock.leftArrowX = lx
                savedClock.rightArrowX = rx
            }
        }

        fun runFrames(frames: IntRange) {
            for (f in frames) {
                keys.update(run.inputs[f - 1])
                gameClock.increment()
                sprites.clear()
                oam.clear(0, OamBuffer.OBJ_COUNT)
                oam.hiPut = 0
                engine.run(engine.root(1))
                if (lock == 0) engine.run(engine.root(2))
                engine.run(engine.root(3))
                engine.run(engine.root(5))
                sprites.pushLayerObjects(0, pushSprite)
                engine.run(engine.root(4))
                sprites.pushLayerObjects(13, pushSprite)
                engine.run(engine.root(0))
                lastPushedHiPut = oam.hiPut
                oam.syncHi()
            }
        }

        private fun readPool(
            ew: ByteArray,
            iw: ByteArray,
            handle: Int,
            map: BmMap,
            pool: BmMap.Pool,
        ) {
            fun word(a: Int): Int =
                if (a >= IWRAM_BASE) u32(iw, a - IWRAM_BASE) else u32(ew, a - EWRAM_BASE)
            fun byte(a: Int): Int = ew[a - EWRAM_BASE].toInt() and 0xFF
            val first = word(word(handle) - 8)
            for (y in -2 until map.sizeY + 2) {
                for (x in 0 until map.sizeX + 2) {
                    pool[y, x] = byte(first + (y + 2) * (map.sizeX + 2) + x)
                }
            }
        }
    }

    private object NoNodes : fe8.game.bm.BattleMapNodes {
        override fun chapterId(node: Int): Int = error("a story chapter reads no node")
        override fun isCleared(node: Int): Boolean = error("a story chapter reads no node")
        override fun encounters(node: Int): Int = error("a story chapter reads no node")
        override fun placementFlag(node: Int): Int = error("a story chapter reads no node")
    }

    private fun createHarness(): Harness {
        assumeTrue(
            ref.available && romFile.isFile,
            "ROM / mGBA reference data not present (run tools/setup.sh)",
        )
        val names = ProcArrayDump.romNames().also {
            assumeTrue(it.isNotEmpty(), "decomp nm file not present")
        }
        return Harness(ref.run(RUN), names, romFile.readBytes())
    }

    private companion object {
        val PROC_NAMES: Map<Int, String> by lazy { ProcArrayDump.romNames() }

        const val RUN = "ram_trace_prologue_unit_list"
        const val ROM_BASE = 0x08000000
        const val EWRAM_BASE = 0x02000000
        const val IWRAM_BASE = 0x03000000
        const val VRAM_BASE = 0x06000000

        const val ADDR_PROCSCR_BMVIEW = 0x08A17B08
        const val PAL_TEXT = 0x0859EF00
        const val G_GAME_CLOCK = 0x03000014
        const val G_LCD_CONTROL = 0x03003080
        const val G_KEY_STATUS = 0x02024CC0
        const val G_HAND_PREV = 0x02024E5C
        const val G_PALETTE_BUFFER = 0x020228A8
        const val G_BG0_TILEMAP = 0x02022CA8
        const val G_BG2_TILEMAP = 0x02023CA8
        const val G_DEFAULT_FONT = 0x02028E58
        const val G_BMST = 0x0202BCB0
        const val G_PLAYST = 0x0202BCF0
        const val G_BM_MAP_UNIT = 0x0202E4D8
        const val G_BM_MAP_TERRAIN = 0x0202E4DC
        const val G_SMS_SYNC_FLAG = 0x0203A4CC
        const val ADDR_STATSCREEN_INFO = 0x0203E764
        const val G_SORTED_UNITS = 0x0200D6E0
        const val G_UNKNOWN_0200F158 = 0x0200F158
        const val G_UNKNOWN_02013460 = 0x02013460
        const val G_PROC_UL_UNIT_START = 0x020253E4 - EWRAM_BASE
        const val ADDR_UNIT_SETH = 0x0202BE4C
        const val ADDR_UNIT_EIRIKA = 0x0202BE94

        val OVERRUN_STEPS = setOf(1326, 1366, 1406)

        fun u8(b: ByteArray, off: Int): Int = b[off].toInt() and 0xFF
        fun u16(b: ByteArray, off: Int): Int = u8(b, off) or (u8(b, off + 1) shl 8)
        fun s16(b: ByteArray, off: Int): Int = u16(b, off).toShort().toInt()
        fun u32(b: ByteArray, off: Int): Int = u16(b, off) or (u16(b, off + 2) shl 16)
    }
}
