package fe8.testing

import fe8.game.RomView
import fe8.game.bm.BmBattle
import fe8.game.bm.BmSt
import fe8.game.bm.ChapterData
import fe8.game.bm.ChapterMapGfx
import fe8.game.bm.PlaySt
import fe8.game.bm.SupportReliance
import fe8.game.bm.UnitLoader
import fe8.game.bm.UnitSpriteHandles
import fe8.game.bm.UnitSprites
import fe8.game.bm.UnitSpritesOam
import fe8.game.bm.UnitTable
import fe8.game.text.Fe8Text
import fe8.game.ui.GreenText
import fe8.game.ui.HelpBox
import fe8.game.ui.HelpPromptSprite
import fe8.game.ui.ItemIcon
import fe8.game.ui.MuralBackground
import fe8.game.ui.MuralBackgroundState
import fe8.game.unitlist.UnitListScreen
import fe8.game.unitlist.UnitListState
import gba.core.VerifiesPort
import gba.testkit.RamSymbols
import gba.testkit.ReferenceData
import gbafe.core.flags.FlagStore
import gbafe.core.rng.RngService
import gbafe.proc.ProcEngine
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.block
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
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Differential tests for `IS-5e` ([MuralBackground], [SupportReliance.canUnitSupportNow], and
 * [UnitSpritesOam.putUnitSprite]) against `ram_trace_prologue_unit_list` (`f1272..1530` and
 * `f1584..1637`).
 */
class UnitListSharedHelpersDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val sym = RamSymbols.fromEnvironment()
    private val romFile = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
        "baserom.gba",
    )

    @Test
    @VerifiesPort("StartMuralBackground", "BackgroundSlide_Init", "BackgroundSlide_Loop")
    fun `startMuralBackground and BackgroundSlide match BG3 VRAM, tilemap, palettes, and scroll`() {
        val h = createHarness()
        val ew1290 = h.run.region("f01290", "ewram")
        val iw1290 = h.run.region("f01290", "iwram")
        val vr1290 = h.run.region("f01290", "vram")
        val pal1290 = h.run.region("f01290", "pal")

        // Mirror SetupBackgrounds BG3 configuration before StartMuralBackground(null, 0, 10).
        h.hw.setupBackgrounds(null, false)
        h.hw.modifiedPalette = false

        val proc = h.mural.startMuralBackground(parent = null, vramOffset = 0, pal = 10)
        assertSame(h.mural.script, proc.script)
        assertNull(proc.parent)
        assertEquals(0, proc.rootIndex, "parent == null starts on PROC_TREE_VSYNC (0)")
        assertEquals(0, (proc.state as MuralBackgroundState).offset, "BackgroundSlide_Init offset")
        assertTrue(h.hw.modifiedPalette, "StartMuralBackground enables palette sync")

        // Palette banks 10..11 match gPaletteBuffer and PAL RAM at f1290.
        for (bank in 10..11) {
            for (c in 0 until 16) {
                val idx = bank * 16 + c
                assertEquals(
                    u16(ew1290, G_PALETTE_BUFFER - EWRAM_BASE + idx * 2),
                    h.hw.palette[idx].toInt() and 0xFFFF,
                    "gPaletteBuffer bank=$bank color=$c",
                )
                assertEquals(
                    u16(pal1290, idx * 2),
                    h.hw.palette[idx].toInt() and 0xFFFF,
                    "pal RAM bank=$bank color=$c",
                )
            }
        }

        // Decompressed Img_CommGameBgScreen in BG3 VRAM (0x8000..0xD000).
        assertArrayEquals(
            vr1290.copyOfRange(0x8000, 0xD000),
            h.hw.vram.copyOfRange(0x8000, 0xD000),
            "Img_CommGameBgScreen in BG3 VRAM",
        )

        // First 0x280 entries of gBG3TilemapBuffer populated with sequential tile + pal 10.
        val bg3 = h.hw.mapBuffer(3)
        for (i in 0 until 0x280) {
            assertEquals(
                u16(ew1290, G_BG3_TILEMAP - EWRAM_BASE + i * 2),
                bg3[i].toInt() and 0xFFFF,
                "BG3 tilemap[$i]",
            )
        }
        for (i in 0x280 until 0x400) {
            assertEquals(0, bg3[i].toInt() and 0xFFFF, "BG3 tilemap trailing[$i]")
        }

        // Verify BackgroundSlide_Loop across f1278..1530 against procs & displayio watches.
        val procsWatch = h.run.watch("procs")
        val dispWatch = h.run.watch("displayio")
        val state = proc.state as MuralBackgroundState
        assertEquals(findMuralProcOffset(procsWatch, 1278), state.offset, "f1278 init offset")
        assertEquals(u16(dispWatch.step(1278), IO_BG3HOFS), h.hw.lcd.bgHofs[3], "f1278 BG3HOFS")

        val checkFrames = setOf(1279, 1280, 1281, 1282, 1285, 1290, 1330, 1480, 1525, 1530)
        var bgHofsAt1290 = -1
        for (f in 1279..1530) {
            h.engine.run(h.engine.root(0))
            if (f == 1290) {
                bgHofsAt1290 = h.hw.lcd.bgHofs[3]
            }
            if (f in checkFrames) {
                assertEquals(findMuralProcOffset(procsWatch, f), state.offset, "f$f offset")
                assertEquals(
                    u16(dispWatch.step(f), IO_BG3HOFS),
                    h.hw.lcd.bgHofs[3],
                    "f$f BG3HOFS",
                )
                assertEquals(
                    u16(dispWatch.step(f), IO_BG3VOFS),
                    h.hw.lcd.bgVofs[3],
                    "f$f BG3VOFS",
                )
            }
        }
        assertEquals(
            u16(iw1290, G_LCD_CONTROL - IWRAM_BASE + 0x1C + 3 * 4),
            bgHofsAt1290,
            "f1290 gLCDControlBuffer BG3HOFS",
        )

        // StatScreen return window: ProcScr_SlidingWallBg restarted at f1589 -> f1605.
        h.engine.end(proc)
        val iw1605 = h.run.region("f01605", "iwram")
        val retProc = h.mural.startMuralBackground(parent = null, vramOffset = 0, pal = 10)
        val retState = retProc.state as MuralBackgroundState
        for (f in 1590..1605) {
            h.engine.run(h.engine.root(0))
        }
        assertEquals(findMuralProcOffset(procsWatch, 1605), retState.offset, "f1605 return offset")
        assertEquals(
            u16(iw1605, G_LCD_CONTROL - IWRAM_BASE + 0x1C + 3 * 4),
            h.hw.lcd.bgHofs[3],
            "f1605 BG3HOFS",
        )
    }

    @Test
    @VerifiesPort("CanUnitSupportNow")
    fun `canUnitSupportNow matches Prologue supportCount 0 across all Eirika and Seth slots`() {
        val h = createHarness()
        val initEntryEw = h.run.region("call_UnitList_Init_1_entry", "ewram")
        val sortExitEw = h.run.region("call_SortUnitList_1_exit", "ewram")
        val f1290Ew = h.run.region("f01290", "ewram")
        val statRetEntryEw = h.run.region("call_UnitList_ResetFromStatScreen_1_entry", "ewram")

        h.seedFromEwram(initEntryEw)

        val supportReliance = h.battle.supportReliance
        var totalChecks = 0
        for (unitId in listOf(1, 2)) {
            val count = supportReliance.getUnitSupporterCount(unitId)
            for (num in 0 until count) {
                assertFalse(
                    supportReliance.canUnitSupportNow(unitId, num),
                    "unit $unitId slot $num cannot support in Prologue",
                )
                totalChecks++
            }
        }
        assertEquals(12, totalChecks, "5 Seth + 7 Eirika supporter slots checked")

        // Verify via UnitListScreen.sub8090D00 wired to real supportReliance::canUnitSupportNow.
        val testProc = h.engine.start(ProcScript("CanSupportTestProc", listOf(block())), 3)
        h.unitList.state.mode = UnitListState.MODE_FIELD
        h.unitList.hooks.canUnitSupportNow = { id, num ->
            supportReliance.canUnitSupportNow(id, num)
        }
        h.unitList.sub8090D00(testProc)

        val refCount = u8(sortExitEw, G_UNKNOWN_0200F158 - EWRAM_BASE)
        assertEquals(2, refCount)
        for (i in 0 until refCount) {
            val expectedCount = u8(sortExitEw, G_SORTED_UNITS_BUF - EWRAM_BASE + i * 12 + 10)
            assertEquals(expectedCount, h.unitList.state.sortedUnitsBuf[i].supportCount, "slot $i")
            assertEquals(
                u8(f1290Ew, G_SORTED_UNITS_BUF - EWRAM_BASE + i * 12 + 10),
                h.unitList.state.sortedUnitsBuf[i].supportCount,
                "f1290 slot $i",
            )
        }

        // Also check StatScreen return snapshot (f1584).
        h.seedFromEwram(statRetEntryEw)
        for (unitId in listOf(1, 2)) {
            val count = supportReliance.getUnitSupporterCount(unitId)
            for (num in 0 until count) {
                assertFalse(
                    supportReliance.canUnitSupportNow(unitId, num),
                    "f1584 unit $unitId slot $num",
                )
            }
        }
    }

    @Test
    @VerifiesPort("PutUnitSprite")
    fun `putUnitSprite emits exact 16x16 Eirika and 16x32 Seth OAM entries across sort orders`() {
        val h = createHarness()

        // 1) Page 1 settled (f1290): [Eirika (id=2, 16x16), Seth (id=1, 16x32)] at x=8, y=56/72.
        h.verifyUnitListSpriteOrder(
            frame = 1290,
            unitOrder = listOf(2 to 56, 1 to 72),
            oamStartIndex = 2,
        )

        // 2) After descending Str sort (f1480): [Seth (id=1, 16x32), Eirika (id=2, 16x16)].
        h.verifyUnitListSpriteOrder(
            frame = 1480,
            unitOrder = listOf(1 to 56, 2 to 72),
            oamStartIndex = 5,
        )

        // 3) StatScreen return settled (f1605): [Eirika (id=2, 16x16), Seth (id=1, 16x32)].
        h.verifyUnitListSpriteOrder(
            frame = 1605,
            unitOrder = listOf(2 to 56, 1 to 72),
            oamStartIndex = 4,
        )

        // 4) Cold sprite load path via PutUnitSprite -> UseUnitSprite matches gUnitSpriteSlots.
        val ew1290 = h.run.region("f01290", "ewram")
        h.seedFromEwram(ew1290)
        h.unitSprites.resetUnitSprites()
        h.layers.clear()
        h.oam.clear(0, OamBuffer.OBJ_COUNT)
        h.oam.hiPut = 0

        // Load Seth (1) then Eirika (2) as sub_8090D00 does, then draw in [Eirika, Seth] order.
        h.unitSpritesOam.putUnitSprite(4, 8, 72, 1)
        h.layers.clear()
        h.unitSpritesOam.putUnitSprite(4, 8, 56, 2)
        h.unitSpritesOam.putUnitSprite(4, 8, 72, 1)
        h.layers.pushLayerObjects(4) { entry ->
            h.oam.putHi(entry.oam1, entry.oam0, entry.obj!!.data, entry.oam2)
        }

        val slotBase = sym["gUnitSpriteSlots"].address - EWRAM_BASE
        for (unitId in listOf(1, 2)) {
            val smsId = h.units.getUnitSMSId(unitId)
            assertEquals(
                u8(ew1290, slotBase + smsId),
                h.unitSprites.slots[smsId].toInt() and 0xFF,
                "cold UseUnitSprite slot[$smsId] for unit $unitId",
            )
        }
        val oam1290 = h.run.region("f01290", "oam")
        for (entryIdx in 0..1) {
            for (hwIdx in 0..2) {
                assertEquals(
                    u16(oam1290, (2 + entryIdx) * 8 + hwIdx * 2),
                    h.oam.buffer[entryIdx * 4 + hwIdx].toInt() and 0xFFFF,
                    "cold OAM[$entryIdx] halfword $hwIdx",
                )
            }
        }
    }

    private fun createHarness(): Harness {
        assumeTrue(
            ref.available && romFile.isFile,
            "ROM / mGBA reference data not present (run tools/setup.sh)",
        )
        return Harness(ref.run(RUN), sym, romFile.readBytes())
    }

    private class Harness(
        val run: ReferenceData.Run,
        private val sym: RamSymbols,
        romBytes: ByteArray,
    ) {
        val rom = RomView.ofRom(romBytes)
        val engine = ProcEngine()
        val hw = BgHardware()
        val oam = OamBuffer()
        val layers = SpriteLayers()
        val playSt = PlaySt()
        val bmSt = BmSt()
        val units = UnitTable(rom)
        val chapters = ChapterData(rom)
        val unitSprites = UnitSprites(rom, hw, bmSt)
        val handles = UnitSpriteHandles(rom, unitSprites, units)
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
            chapters = chapters,
            flags = flags,
            oam = oam,
            unitSprites = unitSprites,
            spriteLayers = layers,
        )
        val mural = MuralBackground(engine, rom, hw)
        val textHost = object : TextHost {
            override fun language(): Int = 1
            override fun applyTextPalette(talk: Boolean, palid: Int) = Unit
            override fun readVram32(addr: Int): Int = 0
            override fun writeVram32(addr: Int, value: Int) = Unit
            override fun clearVram(dest: Int, byteCount: Int) = Unit
        }
        val text = TextSystem(romBytes, textHost, Fe8Text.CONFIG)
        val messages: MsgStrings
        val battle: BmBattle
        val unitList: UnitListScreen

        init {
            val root = u32(romBytes, 0x0815D488 - ROM_BASE) - ROM_BASE
            messages = MsgStrings(
                romBytes,
                MsgHuffman(romBytes, 0x0815A72C - ROM_BASE, root),
                0x0815D48C - ROM_BASE,
            )
            battle = BmBattle(
                rom,
                units,
                UnitLoader(units, rom, { 0 }, RngService(), { false }),
                playSt,
                bmSt,
            ) { _, _ -> 0 }
            val drawnIconLookupTable = ByteArray(
                ItemIcon.MAX_ICON_COUNT * ItemIcon.ICON_ENTRY_SIZE,
            )
            val iconGfxIdLookupTable = ByteArray(ItemIcon.MAX_ICON_GFX_COUNT)
            unitList = UnitListScreen(
                engine = engine,
                rom = rom,
                hardware = hw,
                playSt = playSt,
                units = units,
                battle = battle,
                unitSprites = unitSprites,
                chapterMapGfx = ChapterMapGfx(rom, chapters, hw, playSt),
                greenText = GreenText(engine, rom, hw) { 0 },
                helpBox = HelpBox(
                    engine,
                    layers,
                    hw,
                    rom,
                    text,
                    HelpPromptSprite(engine, layers, hw, rom),
                    messages,
                ),
                screenFade = ScreenFade(engine, hw.lcd),
                text = text,
                messages = messages,
                drawnIconLookupTable = drawnIconLookupTable,
                iconGfxIdLookupTable = iconGfxIdLookupTable,
            )
        }

        fun seedFromEwram(ew: ByteArray) {
            playSt.decode(ew, G_PLAYST - EWRAM_BASE)
            bmSt.decode(ew, G_BMST - EWRAM_BASE)
            units.loadFrom(ew)

            val slotBase = sym["gUnitSpriteSlots"].address - EWRAM_BASE
            for (i in 0 until 0xD0) {
                unitSprites.slots[i] = ew[slotBase + i]
            }
            unitSprites.gfx32Counter = u8(ew, sym["gSMS32xGfxIndexCounter"].address - EWRAM_BASE)
            unitSprites.gfx16Counter = u8(ew, sym["gSMS16xGfxIndexCounter"].address - EWRAM_BASE)
            unitSprites.syncFlag = u8(ew, G_SMS_SYNC_FLAG - EWRAM_BASE)
        }

        fun verifyUnitListSpriteOrder(
            frame: Int,
            unitOrder: List<Pair<Int, Int>>,
            oamStartIndex: Int,
        ) {
            val tag = "f%05d".format(frame)
            val ew = run.region(tag, "ewram")
            val refOam = run.region(tag, "oam")
            seedFromEwram(ew)

            layers.clear()
            oam.clear(0, OamBuffer.OBJ_COUNT)
            oam.hiPut = 0

            for ((unitId, y) in unitOrder) {
                unitSpritesOam.putUnitSprite(4, 8, y, unitId)
            }
            layers.pushLayerObjects(4) { entry ->
                oam.putHi(entry.oam1, entry.oam0, entry.obj!!.data, entry.oam2)
            }

            assertEquals(8, oam.hiPut, "f$frame pushed 2 OAM entries")
            for (i in 0..1) {
                for (hwIdx in 0..2) {
                    assertEquals(
                        u16(refOam, (oamStartIndex + i) * 8 + hwIdx * 2),
                        oam.buffer[i * 4 + hwIdx].toInt() and 0xFFFF,
                        "f$frame OAM[${oamStartIndex + i}] halfword $hwIdx",
                    )
                }
            }
        }
    }

    private fun findMuralProcOffset(procsWatch: gba.testkit.WatchTrace, step: Int): Int {
        val bytes = procsWatch.step(step)
        for (slot in 0 until 64) {
            val off = slot * 108
            if (u32(bytes, off) == ADDR_PROC_SCR_SLIDING_WALL_BG) {
                return s16(bytes, off + 0x4C)
            }
        }
        error("ProcScr_SlidingWallBg not active at step $step")
    }

    private companion object {
        const val RUN = "ram_trace_prologue_unit_list"
        const val ROM_BASE = 0x08000000
        const val EWRAM_BASE = 0x02000000
        const val IWRAM_BASE = 0x03000000

        const val ADDR_PROC_SCR_SLIDING_WALL_BG = 0x08A006E4
        const val G_PALETTE_BUFFER = 0x020228A8
        const val G_BG3_TILEMAP = 0x020244A8
        const val G_BMST = 0x0202BCB0
        const val G_PLAYST = 0x0202BCF0
        const val G_SORTED_UNITS_BUF = 0x0200D3E0
        const val G_UNKNOWN_0200F158 = 0x0200F158
        const val G_SMS_SYNC_FLAG = 0x0203A4CC
        const val G_LCD_CONTROL = 0x03003080

        const val IO_BG3HOFS = 0x1C
        const val IO_BG3VOFS = 0x1E

        fun u8(b: ByteArray, off: Int): Int = b[off].toInt() and 0xFF
        fun u16(b: ByteArray, off: Int): Int = u8(b, off) or (u8(b, off + 1) shl 8)
        fun s16(b: ByteArray, off: Int): Int = u16(b, off).toShort().toInt()
        fun u32(b: ByteArray, off: Int): Int = u16(b, off) or (u16(b, off + 2) shl 16)
    }
}
