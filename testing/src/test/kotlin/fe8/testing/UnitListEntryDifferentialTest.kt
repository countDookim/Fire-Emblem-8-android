package fe8.testing

import fe8.game.RomView
import fe8.game.bm.BattleMapKind
import fe8.game.bm.BattleMapNodes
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
import fe8.game.bm.UnitSprites
import fe8.game.bm.UnitTable
import fe8.game.flags.Fe8EventFlags
import fe8.game.scene.IntSupplier
import fe8.game.text.Fe8Text
import fe8.game.ui.GreenText
import fe8.game.ui.HelpBox
import fe8.game.ui.HelpPromptSprite
import fe8.game.ui.ItemIcon
import fe8.game.ui.Menu
import fe8.game.ui.UiHand
import fe8.game.unitlist.UnitListScreen
import fe8.game.unitlist.UnitListState
import gba.core.VerifiesPort
import gba.testkit.RamSymbols
import gba.testkit.ReferenceData
import gbafe.core.flags.FlagStore
import gbafe.core.rng.RngService
import gbafe.core.time.GameClock
import gbafe.input.KeyStatus
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.block
import gbafe.proc.ProcScripts.end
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
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Differential tests for `IS-5a` (`MapMenu_UnitCommand`, `StartUnitListScreenField`,
 * `UnitList_Init`, `UnitList_SetBlendEffects`, `sub_8090B48`, `sub_8090D00`, `sub_8090D80`,
 * and `sub_8097FDC`) against `ram_trace_prologue_unit_list` (`f1248..1290` initial entry and
 * `call_UnitList_ResetFromStatScreen_1_entry` `f1584` StatScreen return).
 */
class UnitListEntryDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val sym = RamSymbols.fromEnvironment()
    private val romFile = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
        "baserom.gba",
    )

    @Test
    @VerifiesPort(
        "MapMenu_UnitCommand",
        "StartUnitListScreenField",
        "UnitList_Init",
        "UnitList_SetBlendEffects",
    )
    fun `map menu Unit command opens field unit list and settles blend effects at f1290`() {
        val h = createHarness()
        h.seedFrame(1248)
        h.runFrames(1249..1265)

        // f1265 A on Unit item invokes MapMenu_UnitCommand -> StartUnitListScreenField.
        assertEquals(listOf(0x17), h.unitCommandReturns)
        assertNull(h.engine.find(h.menu.menuScript), "map menu ended at f1265")
        assertEquals(1, h.lock, "LockGame active at f1265")

        val phaseProc = h.engine.find(h.phase.script)!!
        val phaseAt1265 = h.dumpProcs(1265).find("gProcScr_PlayerPhase")!!
        assertEquals(phaseAt1265.scrCur, phaseProc.scrCur, "PlayerPhase jumped to label 10")

        val ulProc = h.engine.find(h.unitList.fieldScript)!!
        assertEquals("bmenu", ulProc.name)
        assertEquals(8, ulProc.mark)
        assertEquals(UnitListState.MODE_FIELD, h.unitList.state.mode)
        assertNotNull(h.engine.find(h.screenFade.toBlack), "ProcScr_FadeToBlack started f1265")

        h.runFrames(1266..1290)

        // Verify UnitList_Init reset fields and sub_8090D80 populated expected proc state.
        val st = h.unitList.state
        assertEquals(0, st.listState)
        assertEquals(1, st.unk31)
        assertEquals(0, st.rowCursor)
        assertEquals(0, st.colCursor)
        assertEquals(0, st.unitIndex)
        assertEquals(UnitListState.PAGE_1, st.page)
        assertEquals(UnitListState.PAGE_1, st.pageTarget)
        assertEquals(0, st.yScrollOff)
        assertEquals(1, st.sortKey)
        assertEquals(0, st.hasSorted)
        assertEquals(1, st.sortDirTmp)
        assertEquals(0, st.sortDir)
        assertEquals(0, st.sortCol)
        assertEquals(UnitListState.MODE_FIELD, st.mode)
        assertEquals(2, st.deployedCount)
        assertEquals(6, st.maxPages)

        // Settled f1290: idling at label 1 repeat(loopMain) with UnitList_SetBlendEffects applied.
        val ul1290Ref = h.dumpProcs(1290).find("ProcScr_UnitListScreen_Field")!!
        assertEquals(ul1290Ref.scrCur, ulProc.scrCur)
        assertEquals(1, h.bmSt.gameGfxSemaphore)

        val ew1290 = h.run.region("f01290", "ewram")
        val iw1290 = h.run.region("f01290", "iwram")
        val refLcd = gbafe.render.LcdControl().apply { readFrom(iw1290, G_LCD_CONTROL - IWRAM_BASE) }
        assertEquals(refLcd.bldcnt, h.hw.lcd.bldcnt, "BLDCNT at f1290")
        assertEquals(refLcd.blendCoeffA, h.hw.lcd.blendCoeffA, "BLDALPHA EVA at f1290")
        assertEquals(refLcd.blendCoeffB, h.hw.lcd.blendCoeffB, "BLDALPHA EVB at f1290")
        assertEquals(refLcd.blendY, h.hw.lcd.blendY, "BLDY at f1290")
        assertEquals(
            u8(ew1290, G_PROC_UL_UNIT_START + UL_DEPLOYED_CNT),
            st.deployedCount,
            "deployedCount at f1290",
        )
    }

    @Test
    @VerifiesPort("sub_8090B48", "sub_8090D00", "sub_8097FDC")
    fun `blue roster scan, battle UI stats, unit sprites, and row glow colors match trace`() {
        val h = createHarness()
        h.seedCallSnapshot("call_UnitList_Init_1_entry")

        val st = h.unitList.state
        val proc = h.engine.start(ProcScript("UnitListTestProc", listOf(block())), 3)
        st.mode = UnitListState.MODE_FIELD
        st.deployedCount = 0
        st.maxPages = 6

        h.unitList.sub8090D00(proc)
        h.unitList.sub8097FDC()

        val afterScanEw = h.run.region("call_SortUnitList_1_entry", "ewram")
        val refCount = u8(afterScanEw, G_UNKNOWN_0200F158 - EWRAM_BASE)
        assertEquals(refCount, st.sortedUnitCount)
        assertEquals(2, st.deployedCount)
        assertEquals(6, st.maxPages)
        // Seth + Eirika total ROM supporters checked via CanUnitSupportNow.
        val expectedChecks =
            h.battle.supportReliance.getUnitSupporterCount(1) +
                h.battle.supportReliance.getUnitSupporterCount(2)
        assertEquals(expectedChecks, h.supportChecks.size)
        assertEquals(12, h.supportChecks.size)

        for (i in 0 until refCount) {
            val base = G_SORTED_UNITS_BUF - EWRAM_BASE + i * 12
            val expectedUnitId = unitPtrToId(u32(afterScanEw, base))
            val ent = st.sortedUnitsBuf[i]
            assertEquals(expectedUnitId, ent.unitId, "entry[$i] unitId")
            assertEquals(s16(afterScanEw, base + 4), ent.battleAttack, "entry[$i] battleAttack")
            assertEquals(s16(afterScanEw, base + 6), ent.battleHitRate, "entry[$i] battleHitRate")
            assertEquals(
                s16(afterScanEw, base + 8),
                ent.battleAvoidRate,
                "entry[$i] battleAvoidRate",
            )
            assertEquals(u8(afterScanEw, base + 10), ent.supportCount, "entry[$i] supportCount")
            assertTrue(st.sortedUnits[i] === ent, "sortedUnits[$i] points to sortedUnitsBuf[$i]")
        }

        // Verify UseUnitSprite loaded slots match gUnitSpriteSlots in call_SortUnitList_1_entry.
        val slotSym = sym["gUnitSpriteSlots"]
        val slotBase = slotSym.address - EWRAM_BASE
        for (id in 0 until 0xD0) {
            assertEquals(
                u8(afterScanEw, slotBase + id),
                h.unitSprites.slots[id].toInt() and 0xFF,
                "gUnitSpriteSlots[$id]",
            )
        }

        // Verify gUnknown_02013460 row glow colors from sub_8097FDC.
        val initExitEw = h.run.region("call_UnitList_Init_1_exit", "ewram")
        for (i in 0 until UnitListState.ROW_GLOW_COLOR_COUNT) {
            assertEquals(
                u16(initExitEw, G_UNKNOWN_02013460 - EWRAM_BASE + i * 2),
                st.rowGlowColors[i].toInt() and 0xFFFF,
                "rowGlowColors[$i]",
            )
        }
    }

    @Test
    @VerifiesPort("sub_8090D80")
    fun `display init populates BG1, BG2, VRAM, palettes, LCD, text, and StatScreen return`() {
        val h = createHarness()
        h.seedFrame(1248)
        h.runFrames(1249..1290)

        val initExitEw = h.run.region("call_UnitList_Init_1_exit", "ewram")
        val f1290Ew = h.run.region("f01290", "ewram")
        val f1290Iw = h.run.region("f01290", "iwram")
        val f1290Vram = h.run.region("f01290", "vram")
        val st = h.unitList.state

        // 1) Entire BG1 tilemap (panel TSA + spinning arrow tiles at +0x280).
        val bg1 = h.hw.mapBuffer(1)
        for (i in 0 until 0x400) {
            assertEquals(
                u16(f1290Ew, G_BG1_TILEMAP - EWRAM_BASE + i * 2),
                bg1[i].toInt() and 0xFFFF,
                "BG1 tilemap[$i]",
            )
        }

        // 2) BG2 Name label tilemap at (3..6, 5..6) and its glyph tiles in BG VRAM.
        val bg2 = h.hw.mapBuffer(2)
        for (y in 5..6) {
            for (x in 3..6) {
                val idx = y * 32 + x
                assertEquals(
                    u16(f1290Ew, G_BG2_TILEMAP - EWRAM_BASE + idx * 2),
                    bg2[idx].toInt() and 0xFFFF,
                    "BG2($x,$y)",
                )
            }
        }
        val nameTileBase = 0x1000 + st.titleNameText.chrPosition * 64
        val nameTileBytes = st.titleNameText.tileWidth * 64
        assertArrayEquals(
            f1290Vram.copyOfRange(nameTileBase, nameTileBase + nameTileBytes),
            h.hw.vram.copyOfRange(nameTileBase, nameTileBase + nameTileBytes),
            "Name label BG VRAM tiles",
        )

        // 3) OBJ VRAM blocks loaded by sub_8090D80 (excluding 0x10280..0x103FF written by
        //    IS-5d UnitListScreenSprites_Init's gImg_UiSpinningArrow_Horizontal).
        val objVramRanges = listOf(
            "LoadObjUIGfx_row0" to (0x10000 until 0x10240),
            "LoadObjUIGfx_row1" to (0x10400 until 0x10640),
            "LoadObjUIGfx_row2" to (0x10800 until 0x10A40),
            "LoadObjUIGfx_row3" to (0x10C00 until 0x10E40),
            "LoadHelpBoxGfx_box" to (0x13360 until 0x14360),
            "Img_08A1CD68" to (0x14800 until 0x14A00),
            "Img_UnitListBanners" to (0x15800 until 0x16800),
        )
        for ((label, range) in objVramRanges) {
            assertArrayEquals(
                f1290Vram.copyOfRange(range.first, range.last + 1),
                h.hw.vram.copyOfRange(range.first, range.last + 1),
                "OBJ VRAM $label",
            )
        }

        // 4) Palettes owned by sub_8090D80 (BG 0, 1, 4..5, 15; OBJ 0x10..0x11, 0x15, 0x19..0x1F).
        //    OBJ bank 0x11 (overwritten at f1275 by IS-5f InitMenuScrollBarImg) and OBJ 0x19[14]
        //    (cycled by IS-5d UnitListScreenSprites_Main) are compared against initExitEw.
        val palBanks = listOf(0, 1, 4, 5, 15, 0x10, 0x11, 0x15, 0x19, 0x1A, 0x1B, 0x1C, 0x1D, 0x1E, 0x1F)
        for (bank in palBanks) {
            for (c in 0 until 16) {
                val refEw = if (bank == 0x11 || (bank == 0x19 && c == 14)) initExitEw else f1290Ew
                val idx = bank * 16 + c
                assertEquals(
                    u16(refEw, G_PALETTE_BUFFER - EWRAM_BASE + idx * 2),
                    h.hw.palette[idx].toInt() and 0xFFFF,
                    "palette bank=0x${bank.toString(16)} color=$c",
                )
            }
        }

        // 5) Text handles match call_UnitList_Init_1_exit layout.
        for (i in 0 until 7) {
            assertTextHandle(initExitEw, G_UNKNOWN_0200E060 + i * 8, st.rowNameTexts[i], "E060[$i]")
            for (j in 0 until 3) {
                assertTextHandle(
                    initExitEw,
                    G_UNKNOWN_0200E098 + (i * 3 + j) * 8,
                    st.rowColTexts[i][j],
                    "E098[$i][$j]",
                )
            }
        }
        assertTextHandle(initExitEw, G_UNKNOWN_0200E140, st.titleNameText, "E140")
        assertTextHandle(initExitEw, G_UNKNOWN_0200E148, st.headerText, "E148")
        assertTextHandle(initExitEw, G_UNKNOWN_0200E150, st.sortLabelText, "E150")

        // 6) Weapon icon cache, child procs, and LCD control registers.
        assertTrue(st.weaponIconCache.all { it == 0xFF }, "weaponIconCache filled with 0xFF")
        assertNotNull(st.spriteProc)
        assertNotNull(st.muralProc)
        assertEquals(0, st.helpActive)
        assertEquals(0, st.unk3c)

        val refLcd = gbafe.render.LcdControl().apply { readFrom(f1290Iw, G_LCD_CONTROL - IWRAM_BASE) }
        assertEquals(refLcd.dispcnt, h.hw.lcd.dispcnt, "DISPCNT")
        assertArrayEquals(refLcd.bgCnt, h.hw.lcd.bgCnt, "BG0..3CNT")
        assertEquals(refLcd.bgVofs[0], h.hw.lcd.bgVofs[0], "BG0VOFS")
        assertArrayEquals(refLcd.winH, h.hw.lcd.winH, "WIN0/1H")
        assertArrayEquals(refLcd.winV, h.hw.lcd.winV, "WIN0/1V")
        assertEquals(refLcd.wincnt, h.hw.lcd.wincnt, "WINCNT")

        // Hook invocations on initial entry.
        assertEquals(listOf(1 to 0), h.sortCalls)
        assertEquals(listOf(1), h.sortLabelCalls)
        assertEquals(listOf(0 to 1, 1 to 1), h.putRowCalls)
        assertEquals(listOf(Triple(6, 1, true)), h.headerCalls)
        assertEquals(listOf(Triple(null, 0, 10)), h.muralCalls)
        assertEquals(emptyList<Boolean>(), h.restoreCursorCalls)

        // 7) StatScreen return arm (unk_29 == 4, gPlaySt.lastUnitSortType = 0x87 at f1584).
        val hReturn = createHarness()
        hReturn.seedCallSnapshot("call_UnitList_ResetFromStatScreen_1_entry")
        val retProc = hReturn.engine.start(hReturn.unitList.fieldScript, 3)
        val rst = hReturn.unitList.state
        rst.listState = UnitListState.STATE_STAT_SCREEN
        rst.page = UnitListState.PAGE_2
        rst.mode = UnitListState.MODE_FIELD
        rst.sortKey = 1
        rst.sortDir = 0
        rst.sortDirTmp = 1

        hReturn.unitList.sub8090D80(retProc)

        assertEquals(7, rst.sortKey, "lastUnitSortType 0x87 -> sortKey 7")
        assertEquals(1, rst.sortDir, "lastUnitSortType 0x87 -> sortDir 1")
        assertEquals(1, rst.sortDirTmp, "lastUnitSortType 0x87 -> sortDirTmp 1")
        assertEquals(UnitListState.PAGE_2, rst.page, "unk_29 == 4 preserves page 2")
        assertEquals(0, rst.listState, "unk_29 reset from 4 to 0")
        assertEquals(listOf(7 to 1), hReturn.sortCalls)
        assertEquals(listOf(false), hReturn.restoreCursorCalls)
        assertEquals(listOf(7), hReturn.sortLabelCalls)
    }

    private fun assertTextHandle(
        ewram: ByteArray,
        addr: Int,
        actual: gbafe.text.Text,
        label: String,
    ) {
        val off = addr - EWRAM_BASE
        val expectedChr = u16(ewram, off)
        val expectedWidth = u8(ewram, off + 4)
        val expectedDb = u8(ewram, off + 5) != 0
        assertEquals(expectedChr, actual.chrPosition, "$label chrPosition")
        assertEquals(expectedWidth, actual.tileWidth, "$label tileWidth")
        assertEquals(expectedDb, actual.dbEnabled, "$label dbEnabled")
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
        val hand = UiHand(rom, sprites)
        val screenFade = ScreenFade(engine, hw.lcd)
        val unitSprites = UnitSprites(rom, hw, bmSt)
        val chapterMapGfx = ChapterMapGfx(rom, chapterData, hw, playSt)

        var clock = 0
        var lock = 0

        private val drawnIconLookupTable = ByteArray(
            ItemIcon.MAX_ICON_COUNT * ItemIcon.ICON_ENTRY_SIZE,
        )
        private val iconGfxIdLookupTable = ByteArray(ItemIcon.MAX_ICON_GFX_COUNT)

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
        val battle = BmBattle(
            rom,
            units,
            UnitLoader(units, rom, { 0 }, RngService(), { false }),
            playSt,
            bmSt,
        ) { y, x ->
            map.terrain[y, x]
        }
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
        val phase: PlayerPhase
        val menu: Menu
        val mapMenu: MapMenu
        val unitList: UnitListScreen

        val unitCommandReturns = mutableListOf<Int>()
        val supportChecks = mutableListOf<Pair<Int, Int>>()
        val sortCalls = mutableListOf<Pair<Int, Int>>()
        val sortLabelCalls = mutableListOf<Int>()
        val putRowCalls = mutableListOf<Pair<Int, Int>>()
        val headerCalls = mutableListOf<Triple<Int, Int, Boolean>>()
        val restoreCursorCalls = mutableListOf<Boolean>()
        val muralCalls = mutableListOf<Triple<Proc?, Int, Int>>()

        private val dummySpriteScript = ProcScript("ProcScr_bmview", listOf(block()))
        private val dummyMuralScript = ProcScript("ProcScr_SlidingWallBg", listOf(block()))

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
            menu = Menu(engine, rom, hw, text, messages, keys, hand, greenText, camMove.script)
            menu.hooks.lockGame = { lock++ }
            menu.hooks.unlockGame = { lock-- }
            menu.hooks.gameClock = IntSupplier { clock }

            val unusedFlags = object : FlagStore {
                override fun checkFlag(id: Int): Boolean = error("no flag read on story map")
                override fun setFlag(id: Int) = Unit
                override fun clearFlag(id: Int) = Unit
            }
            mapMenu = MapMenu(engine, rom, playSt, unusedFlags, hw, text, messages) {
                phase.script
            }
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

            unitList.hooks.lockGame = { lock++ }
            unitList.hooks.unlockGame = { lock-- }
            unitList.hooks.bMapDispSuspend = { battleMap.bMapDispSuspend() }
            unitList.hooks.bMapDispResume = { battleMap.bMapDispResume() }
            unitList.hooks.canUnitSupportNow = { unitId, num ->
                supportChecks.add(unitId to num)
                false
            }
            unitList.hooks.sortUnitList = { key, order ->
                sortCalls.add(key to order)
                if (key == 1 && order == 0 && unitList.state.sortedUnitCount == 2) {
                    val tmp = unitList.state.sortedUnits[0]
                    unitList.state.sortedUnits[0] = unitList.state.sortedUnits[1]
                    unitList.state.sortedUnits[1] = tmp
                    true
                } else {
                    false
                }
            }
            unitList.hooks.drawSortKeyLabel = { key -> sortLabelCalls.add(key) }
            unitList.hooks.putRow = { _, unitNum, _, page, _ ->
                putRowCalls.add(unitNum to page)
            }
            unitList.hooks.drawPageHeaders = { maxPages, page, drawHeaders ->
                headerCalls.add(Triple(maxPages, page, drawHeaders))
            }
            unitList.hooks.restoreUnitListCursor = { _, isPrepMenu ->
                restoreCursorCalls.add(isPrepMenu)
            }
            unitList.hooks.spriteProcScript = { dummySpriteScript }
            unitList.hooks.startMuralBackground = { parent, vramOff, pal ->
                muralCalls.add(Triple(parent, vramOff, pal))
                if (parent != null) engine.start(dummyMuralScript, parent) else engine.start(dummyMuralScript, 0)
            }
            unitList.hooks.loopMain = { /* stay idling at label 1 for settled f1290 checks */ }

            mapMenu.hooks.battleMapKind = { BattleMapKind.getBattleMapKind(playSt.chapterIndex, NoNodes) }
            mapMenu.hooks.isGuideLocked = { false }
            mapMenu.hooks.guideTextShowGreenOrNormal = { true }
            mapMenu.hooks.startUnitListScreenField = { unitList.startUnitListScreenField() }
            mapMenu.install(menu, rom)

            val realUnitCmd = menu.callbacks.getValue(MapMenu.UNIT_COMMAND)
            menu.callbacks[MapMenu.UNIT_COMMAND] = Menu.MenuFunc { m, item, d, n ->
                realUnitCmd.invoke(m, item, d, n).also { unitCommandReturns.add(it) }
            }
            phase.hooks.unitSelectEnabled = true
            phase.hooks.startMapMenu = { x ->
                menu.startOrphanMenuAdjusted(Menu.MAP_MENU_DEF, x, 1, 0x17)
            }
        }

        fun dumpProcs(step: Int) = ProcArrayDump.ofWatch(run.watch("procs"), step, names)

        fun seedFrame(frame: Int) {
            val tag = "f%05d".format(frame)
            seedFromBytes(
                ew = run.region(tag, "ewram"),
                iw = run.region(tag, "iwram"),
                vram = run.region(tag, "vram"),
            )
            val phaseProc = engine.start(phase.script, 2)
            engine.goto(phaseProc, 9)
            engine.run(engine.root(2))
        }

        fun seedCallSnapshot(tag: String) {
            seedFromBytes(
                ew = run.region(tag, "ewram"),
                iw = run.region(tag, "iwram"),
                vram = null,
            )
        }

        private fun seedFromBytes(ew: ByteArray, iw: ByteArray, vram: ByteArray?) {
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

            clock = u32(iw, G_GAME_CLOCK - IWRAM_BASE)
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

    private object NoNodes : BattleMapNodes {
        override fun chapterId(node: Int): Int = error("a story chapter reads no node")
        override fun isCleared(node: Int): Boolean = error("a story chapter reads no node")
        override fun encounters(node: Int): Int = error("a story chapter reads no node")
        override fun placementFlag(node: Int): Int = error("a story chapter reads no node")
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

    private companion object {
        const val RUN = "ram_trace_prologue_unit_list"
        const val ROM_BASE = 0x08000000
        const val EWRAM_BASE = 0x02000000
        const val IWRAM_BASE = 0x03000000
        const val VRAM_BASE = 0x06000000

        const val PAL_TEXT = 0x0859EF00
        const val G_GAME_CLOCK = 0x03000014
        const val G_LCD_CONTROL = 0x03003080
        const val G_KEY_STATUS = 0x02024CC0
        const val G_HAND_PREV = 0x02024E5C
        const val G_PALETTE_BUFFER = 0x020228A8
        const val G_BG0_TILEMAP = 0x02022CA8
        const val G_BG1_TILEMAP = 0x020234A8
        const val G_BG2_TILEMAP = 0x02023CA8
        const val G_DEFAULT_FONT = 0x02028E58
        const val G_BMST = 0x0202BCB0
        const val G_PLAYST = 0x0202BCF0
        const val G_BM_MAP_UNIT = 0x0202E4D8
        const val G_BM_MAP_TERRAIN = 0x0202E4DC
        const val G_SORTED_UNITS_BUF = 0x0200D3E0
        const val G_UNKNOWN_0200E060 = 0x0200E060
        const val G_UNKNOWN_0200E098 = 0x0200E098
        const val G_UNKNOWN_0200E140 = 0x0200E140
        const val G_UNKNOWN_0200E148 = 0x0200E148
        const val G_UNKNOWN_0200E150 = 0x0200E150
        const val G_UNKNOWN_0200F158 = 0x0200F158
        const val G_UNKNOWN_02013460 = 0x02013460
        const val G_SMS_SYNC_FLAG = 0x0203A4CC
        const val G_PROC_UL_UNIT_START = 0x020253E4 - EWRAM_BASE

        const val UL_DEPLOYED_CNT = 0x3B
        const val ADDR_UNIT_SETH = 0x0202BE4C
        const val ADDR_UNIT_EIRIKA = 0x0202BE94

        fun u8(b: ByteArray, off: Int): Int = b[off].toInt() and 0xFF
        fun u16(b: ByteArray, off: Int): Int = u8(b, off) or (u8(b, off + 1) shl 8)
        fun s16(b: ByteArray, off: Int): Int = u16(b, off).toShort().toInt()
        fun u32(b: ByteArray, off: Int): Int = u16(b, off) or (u16(b, off + 2) shl 16)
    }
}
