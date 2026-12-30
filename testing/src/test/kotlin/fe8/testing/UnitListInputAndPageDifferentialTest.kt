package fe8.testing

import fe8.game.RomView
import fe8.game.bm.BattleMapStart
import fe8.game.bm.BmMap
import fe8.game.bm.BmMapRender
import fe8.game.bm.BmSt
import fe8.game.bm.CamMove
import fe8.game.bm.ChapterData
import fe8.game.bm.ChapterMapGfx
import fe8.game.bm.EntityBmMaps
import fe8.game.bm.MovementMap
import fe8.game.bm.PlaySt
import fe8.game.bm.PlayerPhase
import fe8.game.bm.ResetCursorPosition
import fe8.game.bm.UnitSprites
import fe8.game.bm.UnitTable
import fe8.game.flags.Fe8EventFlags
import fe8.game.statscreen.StatScreenState
import fe8.game.text.Fe8Text
import fe8.game.ui.GreenText
import fe8.game.ui.HelpBox
import fe8.game.ui.HelpPromptSprite
import fe8.game.ui.ItemIcon
import fe8.game.unitlist.UnitListInput
import fe8.game.unitlist.UnitListPageSlide
import fe8.game.unitlist.UnitListScreen
import fe8.game.unitlist.UnitListState
import gba.core.VerifiesPort
import gba.testkit.AllocationMeter
import gba.testkit.RamSymbols
import gba.testkit.ReferenceData
import gbafe.core.rng.RngService
import gbafe.core.time.GameClock
import gbafe.input.KeyStatus
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.block
import gbafe.render.BgHardware
import gbafe.render.ScreenFade
import gbafe.render.SpriteLayers
import gbafe.text.MsgHuffman
import gbafe.text.MsgStrings
import gbafe.text.TextHost
import gbafe.text.TextSystem
import java.io.File
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/**
 * Differential tests for `IS-5c` ([UnitListInput] and [UnitListPageSlide]: `sub_809144C`,
 * `sub_80917D8`, `sub_8091AEC`, `UnitList_StartPageChange`, `sub_8091D54`, `sub_8091F10`, and
 * `UnitList_OnEnd`) against `ram_trace_prologue_unit_list` (`f1290..1675`).
 */
class UnitListInputAndPageDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val sym = RamSymbols.fromEnvironment()
    private val romFile = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
        "baserom.gba",
    )

    @Test
    @VerifiesPort("UnitList_StartPageChange", "sub_8091D54", "sub_8091F10")
    fun `page transitions 1 to 2 to 3 to 2 match curves, scratch buffers, and tilemaps`() {
        val h = createHarness()
        val ulProc = h.seedUnitListAtFrame(1290)
        val st = h.unitList.state

        val ew1324 = h.run.region("f01324", "ewram")
        val ew1327 = h.run.region("r01327", "ewram")
        val ew1330 = h.run.region("f01330", "ewram")
        val ew1345 = h.run.region("f01345", "ewram")
        val ew1385 = h.run.region("f01385", "ewram")
        val ew1410 = h.run.region("f01410", "ewram")
        val ew1425 = h.run.region("f01425", "ewram")

        // Page 1 -> 2: RIGHT at f1320.
        h.runFrames(1291..1320)
        assertEquals(2, st.pageTarget, "f1320 RIGHT sets pageTarget=2")
        assertEquals(1, st.page, "f1320 page still 1 pre-slide")
        assertEquals(0, st.colCursor, "f1320 colCursor reset to 0")
        assertEquals(listOf(UnitListInput.SONG_6F), h.soundCalls)
        assertEquals(22, ulProc.scrCur, "f1320 jumped to label 2")

        // f1321: UnitList_StartPageChange + first sub_8091D54 step (slideProgress=5).
        h.runFrames(1321..1321)
        assertEquals(1, h.startPageChangeCalls)
        assertEquals(1, st.prevPage)
        assertEquals(5, st.slideProgress)
        assertEquals(1, st.unk3c)
        assertScratchMatches(ew1324, st, "f1321 Page 1 scratch")

        // f1322..1324: slide-out curves 9, 13, 16; f1324 BG0/BG2 match capture.
        val outCurve = mutableListOf(st.slideProgress)
        for (f in 1322..1325) {
            h.runFrames(f..f)
            outCurve.add(st.slideProgress)
            if (f == 1324) {
                assertBgMatches(ew1324, h.hw, "f1324 mid slide-out")
            }
        }
        assertEquals(listOf(5, 9, 13, 16, 19), outCurve)

        // f1326: sub_8091D54 completes (slideProgress=20 -> 0), commits page=2, stages Page 2.
        // Note: GBA overran VBlank at r01326 before resetting counters, so r01327 holds the
        // post-sub_8091D54 settled state.
        h.runFrames(1326..1326)
        assertEquals(2, st.page, "f1326 switched page to 2")
        assertEquals(0, st.slideProgress)
        assertEquals(0, st.unk3c)
        assertTrue(st.weaponIconCache.all { it == 0xFF })
        assertScratchMatches(ew1327, st, "f1326 Page 2 scratch")
        assertBgMatches(ew1327, h.hw, "f1326 post slide-out cleared BGs")

        // f1327..1334: sub_8091F10 slide-in across 8 steps (5, 9, 12, 14, 16, 18, 19, 20).
        val inCurve = mutableListOf<Int>()
        for (f in 1327..1334) {
            h.runFrames(f..f)
            inCurve.add(st.slideProgress)
            if (f == 1329) {
                // Step 3 (slideProgress=12) matches GBA f01330 after the 1-frame r01326 overrun.
                assertEquals(12, st.slideProgress)
                assertBgMatches(ew1330, h.hw, "step 3 slide-in (f1330)")
            }
        }
        assertEquals(listOf(5, 9, 12, 14, 16, 18, 19, 20), inCurve)

        h.runFrames(1335..1345)
        assertEquals(12, ulProc.scrCur, "settled at label 1")
        assertBgMatches(ew1345, h.hw, "f1345 Page 2 settled")

        // Page 2 -> 3: RIGHT at f1360.
        h.runFrames(1346..1360)
        assertEquals(3, st.pageTarget)
        assertEquals(22, ulProc.scrCur)
        h.runFrames(1361..1385)
        assertEquals(2, h.startPageChangeCalls)
        assertEquals(3, st.page)
        assertEquals(2, st.prevPage)
        assertBgMatches(ew1385, h.hw, "f1385 Page 3 settled")

        // Page 3 -> 2 (backward slide, pageTarget <= prevPage): LEFT at f1400.
        h.runFrames(1386..1400)
        assertEquals(2, st.pageTarget)
        assertEquals(22, ulProc.scrCur)
        h.runFrames(1401..1406)
        assertEquals(3, h.startPageChangeCalls)
        assertEquals(2, st.page)
        assertEquals(3, st.prevPage)
        // Step 3 (f1409) of backward slide-in matches f01410 (slideProgress=12).
        h.runFrames(1407..1409)
        assertEquals(12, st.slideProgress)
        assertBgMatches(ew1410, h.hw, "backward step 3 slide-in (f1410)")

        h.runFrames(1410..1425)
        assertEquals(12, ulProc.scrCur)
        assertBgMatches(ew1425, h.hw, "f1425 Page 2 settled")
    }

    @Test
    @VerifiesPort("sub_809144C", "sub_80917D8", "sub_8091AEC")
    fun `header navigation, two-direction Str sort, row cursor, and StatScreen goto match trace`() {
        val h = createHarness()
        val ulProc = h.seedUnitListAtFrame(1425)
        val st = h.unitList.state
        val procs = h.run.watch("procs")

        val ew1480 = h.run.region("f01480", "ewram")
        val ew1495 = h.run.region("f01495", "ewram")

        // f1440: DPAD_UP at unitIndex=0 -> header mode (unk_29 = 3).
        h.runFrames(1426..1440)
        assertStateMatchesDump(procs, 1440, st)
        assertEquals(UnitListState.STATE_HEADER, st.listState)
        assertEquals(listOf(UnitListInput.SONG_SE_SYS_CURSOR_UD1), h.soundCalls)

        // f1455: DPAD_RIGHT in header mode -> colCursor 0 -> 1 (Str, SORTKEY_7).
        h.runFrames(1441..1455)
        assertStateMatchesDump(procs, 1455, st)
        assertEquals(1, st.colCursor)
        assertEquals(UnitListInput.SONG_SE_SYS_CURSOR_LR1, h.soundCalls.last())

        // f1470: A_BUTTON -> SortUnitList(7, 0) flips [Eirika, Seth] -> [Seth, Eirika].
        h.runFrames(1456..1470)
        assertStateMatchesDump(procs, 1470, st)
        assertEquals(1, st.hasSorted)
        assertEquals(7, st.sortKey)
        assertEquals(0, st.sortDirTmp)
        assertEquals(0, st.sortDir)
        assertEquals(1, st.sortCol)
        assertEquals(listOf(1, 2), listOf(st.sortedUnits[0].unitId, st.sortedUnits[1].unitId))
        assertEquals(listOf(7 to 0), h.sortCalls)
        assertEquals(listOf(7), h.sortLabelCalls)
        assertEquals(listOf(0 to 2, 1 to 2), h.putRowCalls)
        assertEquals(listOf(0), h.iconCacheCalls)
        assertEquals(UnitListInput.SONG_SE_SYS_WINDOW_SELECT1, h.soundCalls.last())
        h.runFrames(1471..1480)
        assertBgMatches(ew1480, h.hw, "f1480 Str descending BG0/BG2")

        // f1485: A_BUTTON -> SortUnitList(7, 1) flips [Seth, Eirika] -> [Eirika, Seth].
        h.runFrames(1481..1485)
        assertStateMatchesDump(procs, 1485, st)
        assertEquals(7, st.sortKey)
        assertEquals(1, st.sortDirTmp)
        assertEquals(1, st.sortDir)
        assertEquals(1, st.sortCol)
        assertEquals(listOf(2, 1), listOf(st.sortedUnits[0].unitId, st.sortedUnits[1].unitId))
        assertEquals(listOf(7 to 0, 7 to 1), h.sortCalls)
        assertEquals(listOf(7), h.sortLabelCalls, "same sortKey skips redraw")
        h.runFrames(1486..1495)
        assertBgMatches(ew1495, h.hw, "f1495 Str ascending BG0/BG2")

        // f1500: DPAD_DOWN in header mode -> list mode (unk_29 = 0, sortDirTmp = 1).
        h.runFrames(1496..1500)
        assertStateMatchesDump(procs, 1500, st)
        assertEquals(UnitListState.STATE_LIST, st.listState)

        // f1515: DPAD_DOWN in list mode -> row 0 -> 1 (Seth).
        h.runFrames(1501..1515)
        assertStateMatchesDump(procs, 1515, st)
        assertEquals(1, st.rowCursor)
        assertEquals(1, st.unitIndex)

        // f1530: R_BUTTON in list mode -> Proc_Goto(label 3).
        h.runFrames(1516..1530)
        val ul1530 = ProcArrayDump.ofWatch(procs, 1530, h.names)
            .find("ProcScr_UnitListScreen_Field")!!
        assertEquals(ul1530.scrCur, ulProc.scrCur, "f1530 jumped to StatScreen label 3")
    }

    @Test
    @VerifiesPort("sub_8091AEC", "UnitList_OnEnd")
    fun `B exit saves state, cleans up procs and hardware, and returns to map idle`() {
        val h = createHarness()
        val ulProc = h.seedUnitListAtFrame(1605, spawnMapPhase = true)
        val st = h.unitList.state
        val phaseProc = h.engine.find(h.phase.script)!!

        // Pre-conditions from f1605: Seth was viewed in StatScreen (unitId=1), page=2, sort=0x87.
        assertEquals(0x87, h.playSt.lastUnitSortType)
        assertEquals(0, h.playSt.unk19)
        // Clear lastUnitSortType so UnitList_OnEnd writing 0x87 is directly observed.
        h.playSt.lastUnitSortType = 0
        assertEquals(1, h.statScreenState.getLastStatScreenUid())
        assertEquals(1, h.bmSt.gameGfxSemaphore)
        assertEquals(1, h.lock)
        assertNotNull(h.engine.find(h.dummySpriteScript))
        assertNotNull(h.engine.find(h.dummyMuralScript))
        assertNotNull(h.engine.find(h.greenText.script))

        // f1630: B_BUTTON -> play cancel SFX, SetLastStatScreenUid(0), Proc_Break;
        // f1631: script advances to StartFastFadeToBlack.
        h.runFrames(1606..1630)
        assertEquals(listOf(UnitListInput.SONG_SE_SYS_WINDOW_CANSEL1), h.soundCalls)
        assertEquals(0, h.statScreenState.getLastStatScreenUid())
        assertNull(ulProc.idleCb, "Proc_Break cleared repeat callback at f1630")
        h.runFrames(1631..1631)
        assertNotNull(h.engine.find(h.screenFade.toBlack), "FadeToBlack started at f1631")

        // Run exit: fade out -> UnitList_OnEnd -> BMapDispResume -> fade in -> unlock.
        h.runFrames(1632..1675)

        // Compare UnitList_OnEnd effects against f1638 / f1675 reference state.
        val ew1638 = h.run.region("r01638", "ewram")
        val ew1675 = h.run.region("f01675", "ewram")
        assertEquals(u8(ew1638, G_PLAYST - EWRAM_BASE + 0x1A), h.playSt.lastUnitSortType)
        assertEquals(0x87, h.playSt.lastUnitSortType)
        assertEquals(u8(ew1638, G_PLAYST - EWRAM_BASE + 0x19), h.playSt.unk19)
        assertEquals(0x20, h.playSt.unk19)

        assertNull(h.engine.find(h.dummySpriteScript), "pSpriteProc ended")
        assertNull(h.engine.find(h.dummyMuralScript), "pMuralProc ended")
        assertNull(h.engine.find(h.greenText.script), "EndGreenText ended ProcScr_GreenTextColor")

        assertTrue(h.hw.mapBuffer(0).all { it == 0.toShort() }, "BG0 cleared")
        assertTrue(h.hw.mapBuffer(1).all { it == 0.toShort() }, "BG1 cleared")
        assertTrue(h.hw.mapBuffer(2).all { it == 0.toShort() }, "BG2 cleared")
        assertEquals(0, h.hw.lcd.dispcnt and 0xE000, "WIN0/WIN1/OBJWIN disabled")
        assertEquals(0, h.text.activeFont.chrCounter, "ResetTextFont cleared chrCounter")
        assertTrue(h.drawnIconLookupTable.all { it == 0.toByte() }, "icon refs cleared")
        assertTrue(h.iconGfxIdLookupTable.all { it == 0.toByte() }, "icon gfxIds cleared")
        assertEquals(0x0F, h.onEndModifiedBgs, "BG_EnableSyncByMask(0xF) called in UnitList_OnEnd")

        // BMapDispResume, RefreshBMapGraphics, EndAllMus, UnlockGame, and PlayerPhase return.
        assertEquals(0, h.bmSt.gameGfxSemaphore)
        assertEquals(1, h.refreshBMapCalls)
        assertEquals(1, h.endAllMusCalls)
        assertEquals(0, h.lock)
        assertNull(h.engine.find(h.unitList.fieldScript), "UnitList proc ended")
        assertNull(h.engine.find(h.resetCursorPosition.adjustsFromXiScript), "ADJUSTSFROMXI done")

        val phase1675Ref = ProcArrayDump.ofWatch(h.run.watch("procs"), 1675, h.names)
            .find("gProcScr_PlayerPhase")!!
        assertEquals(phase1675Ref.scrCur, phaseProc.scrCur, "PlayerPhase settled at MainIdle")
        assertEquals(5, h.bmSt.playerCursorX)
        assertEquals(5, h.bmSt.playerCursorY)
        assertEquals(
            s16(ew1675, G_BMST - EWRAM_BASE + 0x14) to s16(ew1675, G_BMST - EWRAM_BASE + 0x16),
            h.bmSt.playerCursorX to h.bmSt.playerCursorY,
        )
        // Unused variable warning guard: verify ulProc ended cleanly.
        assertNull(ulProc.script)
    }

    @Test
    @Tag("serial")
    fun `steady-state input and page slide allocate zero heap bytes per frame`() {
        assumeTrue(AllocationMeter.supported, "AllocationMeter unavailable")
        val h = createHarness()
        val ulProc = h.seedUnitListAtFrame(1290)
        val st = h.unitList.state

        // Steady-state list idle.
        h.keys.update(0)
        val listIdleBytes = AllocationMeter.measureMin(warmup = 50, iterations = 200) {
            h.input.sub8091AEC(ulProc)
        }
        assertEquals(0L, listIdleBytes, "list-mode idle allocated heap bytes")

        // Steady-state header idle.
        st.listState = UnitListState.STATE_HEADER
        val headerIdleBytes = AllocationMeter.measureMin(warmup = 50, iterations = 200) {
            h.input.sub8091AEC(ulProc)
        }
        assertEquals(0L, headerIdleBytes, "header-mode idle allocated heap bytes")

        // Mid-frame slide-out and slide-in loops (no IS-5b terminal hooks).
        st.listState = UnitListState.STATE_LIST
        st.page = 1
        st.pageTarget = 2
        st.prevPage = 1
        val slideOutBytes = AllocationMeter.measureMin(warmup = 50, iterations = 200) {
            st.slideProgress = 0
            st.unk3c = 0
            h.pageSlide.sub8091D54(ulProc)
        }
        assertEquals(0L, slideOutBytes, "sub_8091D54 slide-out allocated heap bytes")

        val slideInBytes = AllocationMeter.measureMin(warmup = 50, iterations = 200) {
            st.slideProgress = 5
            st.unk3c = 1
            h.pageSlide.sub8091F10(ulProc)
        }
        assertEquals(0L, slideInBytes, "sub_8091F10 slide-in allocated heap bytes")
    }

    private fun assertScratchMatches(refEwram: ByteArray, st: UnitListState, label: String) {
        for (i in 0 until UnitListState.BG_TM_SCRATCH_SIZE) {
            assertEquals(
                u16(refEwram, G_UNKNOWN_0200D7E0 - EWRAM_BASE + i * 2),
                st.bg0ScratchTm[i].toInt() and 0xFFFF,
                "$label bg0ScratchTm[$i]",
            )
        }
        for (i in 0 until UnitListState.HEADER_TM_SCRATCH_SIZE) {
            assertEquals(
                u16(refEwram, G_UNKNOWN_0200DFE0 - EWRAM_BASE + i * 2),
                st.bg2ScratchTm[i].toInt() and 0xFFFF,
                "$label bg2ScratchTm[$i]",
            )
        }
    }

    private fun assertBgMatches(refEwram: ByteArray, hw: BgHardware, label: String) {
        val bg0 = hw.mapBuffer(0)
        val bg2 = hw.mapBuffer(2)
        for (i in 0 until 0x400) {
            assertEquals(
                u16(refEwram, G_BG0_TILEMAP - EWRAM_BASE + i * 2),
                bg0[i].toInt() and 0xFFFF,
                "$label BG0[$i]",
            )
            assertEquals(
                u16(refEwram, G_BG2_TILEMAP - EWRAM_BASE + i * 2),
                bg2[i].toInt() and 0xFFFF,
                "$label BG2[$i]",
            )
        }
    }

    private fun assertStateMatchesDump(
        procs: gba.testkit.WatchTrace,
        step: Int,
        st: UnitListState,
    ) {
        val refProc = ProcArrayDump.ofWatch(procs, step, PROC_NAMES)
            .find("ProcScr_UnitListScreen_Field")!!
        assertEquals(refProc.u8(0x29), st.listState, "f$step unk_29")
        assertEquals(refProc.u8(0x2A), st.hasSorted, "f$step unk_2a")
        assertEquals(refProc.u8(0x2C), st.rowCursor, "f$step unk_2c")
        assertEquals(refProc.u8(0x2D), st.colCursor, "f$step unk_2d")
        assertEquals(refProc.u8(0x2F), st.page, "f$step page")
        assertEquals(refProc.u8(0x30), st.unitIndex, "f$step unk_30")
        assertEquals(refProc.u8(0x32), st.sortKey, "f$step unk_32")
        assertEquals(refProc.u8(0x33), st.sortDirTmp, "f$step unk_33")
        assertEquals(refProc.u8(0x34), st.sortDir, "f$step unk_34")
        assertEquals(refProc.u8(0x35), st.sortCol, "f$step unk_35")
        assertEquals(refProc.u8(0x36), st.pageTarget, "f$step pageTarget")
    }

    private inner class Harness(
        val run: ReferenceData.Run,
        val names: Map<Int, String>,
        romBytes: ByteArray,
    ) {
        val rom = RomView.ofRom(romBytes)
        val engine = ProcEngine()
        val hw = BgHardware()
        val playSt = PlaySt()
        val bmSt = BmSt()
        val chapterData = ChapterData(rom)
        val units = UnitTable(rom)
        val map = BmMap(rom, chapterData, bmSt)
        val camMove = CamMove(engine, bmSt)
        val keys = KeyStatus()
        val sprites = SpriteLayers()
        val screenFade = ScreenFade(engine, hw.lcd)
        val unitSprites = UnitSprites(rom, hw, bmSt)
        val chapterMapGfx = ChapterMapGfx(rom, chapterData, hw, playSt)
        val statScreenState = StatScreenState()

        var clock = 0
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
        val greenText = GreenText(engine, rom, hw) { clock }
        val helpBox: HelpBox
        val battle = fe8.game.bm.BmBattle(
            rom,
            units,
            fe8.game.bm.UnitLoader(units, rom, { 0 }, RngService(), { false }),
            playSt,
            bmSt,
        ) { y, x -> map.terrain[y, x] }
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
            GameClock(),
            units,
        )
        val resetCursorPosition = ResetCursorPosition(engine, bmSt, playSt, units, camMove)
        val phase: PlayerPhase
        val unitList: UnitListScreen
        val input: UnitListInput
        val pageSlide: UnitListPageSlide

        val dummySpriteScript = ProcScript("ProcScr_bmview", listOf(block()))
        val dummyMuralScript = ProcScript("ProcScr_SlidingWallBg", listOf(block()))

        val soundCalls = mutableListOf<Int>()
        val sortCalls = mutableListOf<Pair<Int, Int>>()
        val sortLabelCalls = mutableListOf<Int>()
        val putRowCalls = mutableListOf<Pair<Int, Int>>()
        val iconCacheCalls = mutableListOf<Int>()
        var startPageChangeCalls = 0
        var refreshBMapCalls = 0
        var endAllMusCalls = 0
        var onEndModifiedBgs = 0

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
            phase = PlayerPhase(
                engine, bmSt, playSt, map, units, camMove, EntityBmMaps(map, units, playSt),
                BmMapRender(bmSt, map, hw), keys, { false },
                movementMap = MovementMap(rom, map, units, playSt),
            )
            resetCursorPosition.getLastStatScreenUid = { statScreenState.getLastStatScreenUid() }
            phase.hooks.adjustsFromXiScript = resetCursorPosition.adjustsFromXiScript
            phase.hooks.unitSelectEnabled = true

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

            // Wire IS-5c implementations into UnitListScreen hooks.
            unitList.hooks.loopMain = { input.sub8091AEC(it) }
            unitList.hooks.onEnd = { proc ->
                input.unitListOnEnd(proc)
                onEndModifiedBgs = hw.modifiedBgs
            }
            unitList.hooks.startPageChange = { proc ->
                startPageChangeCalls++
                pageSlide.startPageChange(proc)
            }
            unitList.hooks.pageChangeOut = { pageSlide.sub8091D54(it) }
            unitList.hooks.pageChangeIn = { pageSlide.sub8091F10(it) }
            unitList.hooks.unlockGame = { lock-- }
            unitList.hooks.bMapDispResume = { battleMap.bMapDispResume() }
            unitList.hooks.refreshBMapGraphics = { refreshBMapCalls++ }
            unitList.hooks.endAllMus = { endAllMusCalls++ }

            // Wire IS-5b reference-backed rendering/sort stubs.
            input.hooks.playSoundEffect = { soundCalls.add(it) }
            input.hooks.sortUnitList = { key, order ->
                sortCalls.add(key to order)
                if (key == 7 && unitList.state.sortedUnitCount == 2) {
                    val tmp = unitList.state.sortedUnits[0]
                    unitList.state.sortedUnits[0] = unitList.state.sortedUnits[1]
                    unitList.state.sortedUnits[1] = tmp
                    true
                } else {
                    false
                }
            }
            input.hooks.putRow = { _, unitNum, tm, page, _ ->
                putRowCalls.add(unitNum to page)
                copyRefRow(tm, unitNum, page, unitList.state.sortDirTmp)
            }
            input.hooks.drawSortKeyLabel = { key ->
                sortLabelCalls.add(key)
                copyRefSortLabel(unitList.state.page, unitList.state.sortDir)
            }
            input.hooks.updateWeaponIconCache = { yScrollOff ->
                iconCacheCalls.add(yScrollOff)
            }

            pageSlide.hooks.putRow = { _, unitNum, tm, page, _ ->
                copyRefScratchRow(tm, unitNum, page)
            }
            pageSlide.hooks.drawColumnNames = { tm, page ->
                copyRefColumnNames(tm, page)
            }
            pageSlide.hooks.drawSortKeyLabel = { _ ->
                copyRefSortLabel(unitList.state.page, unitList.state.sortDir)
            }
            pageSlide.hooks.drawPageHeaders = { _, page, _ ->
                copyRefPageIndicator(page)
            }
        }

        private fun refTagForPage(page: Int, sortDir: Int = 0): String = when {
            page == 1 -> "f01324"
            page == 2 && sortDir == 0 -> "f01480"
            page == 2 -> "f01495"
            page == 3 -> "f01385"
            else -> error("unexpected page $page")
        }

        private fun refSettledTagForPage(page: Int): String = when (page) {
            1 -> "f01290"
            2 -> "f01345"
            3 -> "f01385"
            else -> error("unexpected page $page")
        }

        private fun copyRefScratchRow(tm: ShortArray, unitNum: Int, page: Int) {
            val tag = if (page == 1) "f01324" else refSettledTagForPage(page)
            val ew = run.region(tag, "ewram")
            for (dy in 0..1) {
                val row = unitNum * 2 + dy
                for (col in 8 until 32) {
                    val idx = row * 32 + col
                    tm[idx] = u16(ew, G_UNKNOWN_0200D7E0 - EWRAM_BASE + idx * 2).toShort()
                }
            }
        }

        private fun copyRefColumnNames(tm: ShortArray, page: Int) {
            val tag = if (page == 1) "f01324" else refSettledTagForPage(page)
            val ew = run.region(tag, "ewram")
            for (i in 0 until UnitListState.HEADER_TM_SCRATCH_SIZE) {
                tm[i] = u16(ew, G_UNKNOWN_0200DFE0 - EWRAM_BASE + i * 2).toShort()
            }
        }

        private fun copyRefRow(tm: ShortArray, unitNum: Int, page: Int, sortDir: Int) {
            val ew = run.region(refTagForPage(page, sortDir), "ewram")
            for (dy in 0..1) {
                val row = unitNum * 2 + dy
                for (col in 0 until 32) {
                    val idx = row * 32 + col
                    tm[idx] = u16(ew, G_BG0_TILEMAP - EWRAM_BASE + idx * 2).toShort()
                }
            }
        }

        private fun copyRefSortLabel(page: Int, sortDir: Int) {
            val tag = if (page == 2 && sortDir == 0 && sortCalls.isNotEmpty()) {
                "f01480"
            } else {
                refSettledTagForPage(page)
            }
            val ew = run.region(tag, "ewram")
            val bg2 = hw.mapBuffer(2)
            for (row in 1..2) {
                for (col in 21..28) {
                    val idx = row * 32 + col
                    bg2[idx] = u16(ew, G_BG2_TILEMAP - EWRAM_BASE + idx * 2).toShort()
                }
            }
        }

        private fun copyRefPageIndicator(page: Int) {
            val ew = run.region(refSettledTagForPage(page), "ewram")
            val bg2 = hw.mapBuffer(2)
            for (row in 3..4) {
                for (col in 25..29) {
                    val idx = row * 32 + col
                    bg2[idx] = u16(ew, G_BG2_TILEMAP - EWRAM_BASE + idx * 2).toShort()
                }
            }
        }

        fun seedUnitListAtFrame(frame: Int, spawnMapPhase: Boolean = false): Proc {
            val tag = "f%05d".format(frame)
            val ew = run.region(tag, "ewram")
            val iw = run.region(tag, "iwram")
            val vram = run.region(tag, "vram")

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
            vram.copyInto(hw.vram)
            text.initTextFont(null, 0x06001000, 0x80, 0)
            text.activeFont.chrCounter = u16(ew, G_DEFAULT_FONT - EWRAM_BASE + 0x12)
            clock = u32(iw, G_GAME_CLOCK - IWRAM_BASE)

            if (spawnMapPhase) {
                val phaseProc = engine.start(phase.script, 2)
                engine.goto(phaseProc, 10)
                lock = 1
                val uid = ew[ADDR_STATSCREEN_INFO - EWRAM_BASE + 1].toInt() and 0xFF
                statScreenState.setLastStatScreenUid(uid)
                // Mark a dummy icon ref so UnitList_OnEnd's ResetIconGraphics is observable.
                drawnIconLookupTable[0] = 1
                drawnIconLookupTable[1] = 1
                iconGfxIdLookupTable[0] = 9
            }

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
                st.sortedUnitsBuf[i].unitId = unitPtrToId(unitPtr)
                st.sortedUnits[i] = st.sortedUnitsBuf[i]
            }
            for (i in 0 until UnitListState.WEAPON_ICON_CACHE_SIZE) {
                st.weaponIconCache[i] = u32(ew, G_UNKNOWN_0200F15C - EWRAM_BASE + i * 4)
            }
            for (i in 0 until UnitListState.BG_TM_SCRATCH_SIZE) {
                st.bg0ScratchTm[i] = u16(ew, G_UNKNOWN_0200D7E0 - EWRAM_BASE + i * 2).toShort()
            }
            for (i in 0 until UnitListState.HEADER_TM_SCRATCH_SIZE) {
                st.bg2ScratchTm[i] = u16(ew, G_UNKNOWN_0200DFE0 - EWRAM_BASE + i * 2).toShort()
            }

            if (spawnMapPhase) {
                st.spriteProc = engine.start(dummySpriteScript, ulProc)
                st.muralProc = engine.start(dummyMuralScript, 0)
                greenText.startGreenText(ulProc)
            }

            // Position ProcScr_UnitListScreen_Field at label 1 repeat(loopMain).
            engine.goto(ulProc, 1)
            engine.run(ulProc)
            return ulProc
        }

        fun runFrames(frames: IntRange) {
            for (f in frames) {
                keys.update(run.inputs[f - 1])
                clock++
                sprites.clear()
                engine.run(engine.root(1))
                if (lock == 0) engine.run(engine.root(2))
                engine.run(engine.root(3))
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

        private fun unitPtrToId(ptr: Int): Int = when (ptr) {
            ADDR_UNIT_SETH -> 1
            ADDR_UNIT_EIRIKA -> 2
            else -> error("unexpected unit ptr 0x${ptr.toString(16)}")
        }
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

        const val PAL_TEXT = 0x0859EF00
        const val G_GAME_CLOCK = 0x03000014
        const val G_LCD_CONTROL = 0x03003080
        const val G_KEY_STATUS = 0x02024CC0
        const val G_PALETTE_BUFFER = 0x020228A8
        const val G_BG0_TILEMAP = 0x02022CA8
        const val G_BG2_TILEMAP = 0x02023CA8
        const val G_DEFAULT_FONT = 0x02028E58
        const val G_BMST = 0x0202BCB0
        const val G_PLAYST = 0x0202BCF0
        const val G_BM_MAP_UNIT = 0x0202E4D8
        const val G_BM_MAP_TERRAIN = 0x0202E4DC
        const val G_SORTED_UNITS = 0x0200D6E0
        const val G_UNKNOWN_0200D7E0 = 0x0200D7E0
        const val G_UNKNOWN_0200DFE0 = 0x0200DFE0
        const val G_UNKNOWN_0200F158 = 0x0200F158
        const val G_UNKNOWN_0200F15C = 0x0200F15C
        const val G_PROC_UL_UNIT_START = 0x020253E4 - EWRAM_BASE
        const val ADDR_STATSCREEN_INFO = 0x0203E764

        const val ADDR_UNIT_SETH = 0x0202BE4C
        const val ADDR_UNIT_EIRIKA = 0x0202BE94

        fun u8(b: ByteArray, off: Int): Int = b[off].toInt() and 0xFF
        fun u16(b: ByteArray, off: Int): Int = u8(b, off) or (u8(b, off + 1) shl 8)
        fun s16(b: ByteArray, off: Int): Int = u16(b, off).toShort().toInt()
        fun u32(b: ByteArray, off: Int): Int = u16(b, off) or (u16(b, off + 2) shl 16)
    }
}
