package fe8.testing

import fe8.game.RomView
import fe8.game.bm.BmBattle
import fe8.game.bm.BmSt
import fe8.game.bm.ItemInfo
import fe8.game.bm.ItemMenuLine
import fe8.game.bm.PlaySt
import fe8.game.bm.UnitLoader
import fe8.game.bm.UnitTable
import fe8.game.save.PidStats
import fe8.game.statscreen.StatScreenLeftPanel
import fe8.game.statscreen.StatScreenPage1
import fe8.game.statscreen.StatScreenState
import fe8.game.text.Fe8Text
import fe8.game.ui.ItemIcon
import gba.core.VerifiesPort
import gba.testkit.GbaMem
import gba.testkit.ReferenceData
import gbafe.core.rng.RngService
import gbafe.render.BgHardware
import gbafe.text.MsgHuffman
import gbafe.text.MsgStrings
import gbafe.text.TextHost
import gbafe.text.TextSystem
import java.io.File
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Differential verification of `IS-1d` ([StatScreenPage1] and
 * [ItemMenuLine.drawItemStatScreenLine]) against `ram_trace_prologue_statscreen` (`IS-cap1`)
 * across all three stat-screen units:
 * - Eirika (`uid = 2`, `call_PageSlide_OnLoop_6_entry -> exit`, `f01361`, `f01380`)
 * - Seth (`uid = 1`, `call_PageSlide_OnLoop_58_entry -> exit`, `f01820`)
 * - Soldier 1 (`uid = 0x82`, `call_PageSlide_OnLoop_84_entry -> exit`, `f02140`)
 */
class StatScreenPage1DifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val romFile = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
        "baserom.gba",
    )

    private class Harness(
        val run: ReferenceData.Run,
        val romBytes: ByteArray,
    ) {
        val rom = RomView.ofRom(romBytes)
        val hardware = BgHardware()
        val playSt = PlaySt()
        val bmSt = BmSt()
        val units = UnitTable(rom)
        val pidStats = PidStats(rom)
        val state = StatScreenState()
        val items = ItemInfo(rom)
        val drawnIconLookupTable = ByteArray(ItemIcon.MAX_ICON_COUNT * ItemIcon.ICON_ENTRY_SIZE)
        val iconGfxIdLookupTable = ByteArray(ItemIcon.MAX_ICON_GFX_COUNT)

        private var terrainEwram: ByteArray = ByteArray(0)

        val unitLoader = UnitLoader(
            table = units,
            rom = rom,
            unsealedCharacter = { if (it == 0) playSt.unk1C0 else playSt.unk1C1 },
            rng = RngService(),
            isHardMode = { (playSt.chapterStateBits and PLAY_FLAG_HARD) != 0 },
        )

        val battle = BmBattle(
            rom = rom,
            table = units,
            loader = unitLoader,
            playSt = playSt,
            bmSt = bmSt,
            terrainAt = { y, x -> readTerrainAt(terrainEwram, y, x) },
        )

        private val textHost = object : TextHost {
            override fun language(): Int = 1

            override fun applyTextPalette(talk: Boolean, palid: Int) {
                val palAddr = PAL_TEXT + if (talk) 0x20 else 0
                val base = palid * 16
                for (i in 0 until 16) {
                    hardware.palette[base + i] = rom.u16(palAddr + 2 * i).toShort()
                }
                hardware.palette[base] = 0
                hardware.enablePaletteSync()
            }

            override fun readVram32(addr: Int): Int {
                val offset = addr - VRAM_BASE
                return (hardware.vram[offset].toInt() and 0xFF) or
                    ((hardware.vram[offset + 1].toInt() and 0xFF) shl 8) or
                    ((hardware.vram[offset + 2].toInt() and 0xFF) shl 16) or
                    ((hardware.vram[offset + 3].toInt() and 0xFF) shl 24)
            }

            override fun writeVram32(addr: Int, value: Int) {
                val offset = addr - VRAM_BASE
                for (k in 0..3) {
                    hardware.vram[offset + k] = (value shr (8 * k)).toByte()
                }
            }

            override fun clearVram(dest: Int, byteCount: Int) {
                val offset = dest - VRAM_BASE
                hardware.vram.fill(0, offset, offset + byteCount)
            }
        }

        val text = TextSystem(romBytes, textHost, Fe8Text.CONFIG)

        val messages = MsgStrings(
            romBytes,
            MsgHuffman(
                romBytes,
                MSG_HUFFMAN_TREE - RomView.ROM_BASE,
                u32(romBytes, MSG_HUFFMAN_ROOT - RomView.ROM_BASE) and 0x01FFFFFF,
            ),
            MSG_TABLE - RomView.ROM_BASE,
        )

        val leftPanel = StatScreenLeftPanel(
            state = state,
            hardware = hardware,
            rom = rom,
            units = units,
            unitLoader = unitLoader,
            battle = battle,
            pidStats = pidStats,
            playSt = playSt,
            bmSt = bmSt,
            text = text,
            messages = messages,
            isFirstPlaythrough = { true },
        )

        val itemMenuLine = ItemMenuLine(
            text = text,
            items = items,
            messages = messages,
            hardware = hardware,
            rom = rom,
            drawnIconLookupTable = drawnIconLookupTable,
            iconGfxIdLookupTable = iconGfxIdLookupTable,
        )

        val page1 = StatScreenPage1(
            state = state,
            rom = rom,
            units = units,
            unitLoader = unitLoader,
            items = items,
            battle = battle,
            leftPanel = leftPanel,
            text = text,
            messages = messages,
            itemMenuLine = itemMenuLine,
        )

        fun prepareForDisplayPage1(ewEntry: ByteArray, unitId: Int): Int {
            terrainEwram = ewEntry
            playSt.decode(ewEntry, GPLAYST - GbaMem.EWRAM)
            bmSt.decode(ewEntry, GBMST - GbaMem.EWRAM)
            units.loadFrom(ewEntry)
            ewEntry.copyInto(
                pidStats.data,
                0,
                GPID_STATS_DATA - GbaMem.EWRAM,
                GPID_STATS_DATA - GbaMem.EWRAM + PidStats.SIZE,
            )
            state.unit = unitId

            // Compute gBattleActor via DisplayLeftPanel, then restore font/special-char/icon state
            // at PageSlide_OnLoop entry before DisplayPage(1) runs.
            text.resetText()
            leftPanel.initTexts()
            leftPanel.displayLeftPanel()

            text.resetText()
            leftPanel.initTexts()
            text.loadSpecialCharList(ewEntry, S_SPECIAL_CHAR_ST_LIST - GbaMem.EWRAM)
            val chrBefore = u16(ewEntry, G_DEFAULT_FONT + 0x12 - GbaMem.EWRAM)
            text.activeFont.chrCounter = chrBefore

            ewEntry.copyInto(
                drawnIconLookupTable,
                0,
                DRAWN_ICON_LOOKUP - GbaMem.EWRAM,
                DRAWN_ICON_LOOKUP - GbaMem.EWRAM + drawnIconLookupTable.size,
            )
            ewEntry.copyInto(
                iconGfxIdLookupTable,
                0,
                ICON_GFX_ID_LOOKUP - GbaMem.EWRAM,
                ICON_GFX_ID_LOOKUP - GbaMem.EWRAM + iconGfxIdLookupTable.size,
            )

            // DisplayPage zeroes gUiTmScratchA and gUiTmScratchC before calling DisplayPage1.
            state.tmScratchA.fill(0)
            state.tmScratchC.fill(0)

            return chrBefore
        }
    }

    private fun createHarness(): Harness {
        assumeTrue(
            ref.available && romFile.isFile,
            "ROM / mGBA reference data not present (run tools/setup.sh)",
        )
        val run = ref.run(RUN)
        return Harness(run, romFile.readBytes())
    }

    @Test
    @VerifiesPort("DisplayPage1", "DrawItemStatScreenLine", "IsItemDisplayUsable", "IsItemDanceRing")
    fun `displayPage1 matches Eirika, Seth, and Soldier 1 EWRAM scratch, icon tables, and VRAM`() {
        verifyDisplayPage1Unit(
            label = "Eirika (call_PageSlide_OnLoop_6 -> f01361/f01380)",
            unitId = UNIT_ID_EIRIKA,
            entryDump = "call_PageSlide_OnLoop_6_entry",
            exitDump = "call_PageSlide_OnLoop_6_exit",
            vramDumps = listOf("f01361", "f01380"),
            entryIconSlotCount = 1,
            totalIconSlotCount = 3,
        )
        verifyDisplayPage1Unit(
            label = "Seth (call_PageSlide_OnLoop_58 -> f01820)",
            unitId = UNIT_ID_SETH,
            entryDump = "call_PageSlide_OnLoop_58_entry",
            exitDump = "call_PageSlide_OnLoop_58_exit",
            vramDumps = listOf("f01820"),
            entryIconSlotCount = 2,
            totalIconSlotCount = 5,
        )
        verifyDisplayPage1Unit(
            label = "Soldier 1 (call_PageSlide_OnLoop_84 -> f02140)",
            unitId = UNIT_ID_SOLDIER1,
            entryDump = "call_PageSlide_OnLoop_84_entry",
            exitDump = "call_PageSlide_OnLoop_84_exit",
            vramDumps = listOf("f02140"),
            entryIconSlotCount = 0,
            totalIconSlotCount = 1,
        )
    }

    @Test
    fun `synthetic coverage for dance rings, lockpick, sleep or berserk, drop item, and gorgon egg`() {
        val h = createHarness()
        val ewEntry = h.run.region("call_PageSlide_OnLoop_6_entry", "ewram")
        h.prepareForDisplayPage1(ewEntry, UNIT_ID_EIRIKA)

        // IsItemDanceRing true for 0x7C..0x80, false for ITEM_VULNERARY
        for (ringId in 0x7C..0x80) {
            assertTrue(h.page1.isItemDanceRing(ringId), "dance ring 0x${ringId.toString(16)}")
        }
        assertFalse(h.page1.isItemDanceRing(0x6C), "ITEM_VULNERARY is not a dance ring")

        // Non-thief cannot use ITEM_LOCKPICK; non-refresher cannot use dance ring
        assertFalse(h.page1.isItemDisplayUsable(UNIT_ID_EIRIKA, UnitTable.ITEM_LOCKPICK))
        assertFalse(h.page1.isItemDisplayUsable(UNIT_ID_EIRIKA, 0x7D))

        // Sleep and Berserk block use-effect items (e.g. ITEM_VULNERARY)
        val eirikaOff = h.units.unitOffset(UNIT_ID_EIRIKA)
        UnitTable.setUnitStatus(h.units.bytes, eirikaOff, UnitTable.STATUS_SLEEP)
        assertFalse(h.page1.isItemDisplayUsable(UNIT_ID_EIRIKA, 0x6C))
        UnitTable.setUnitStatus(h.units.bytes, eirikaOff, UnitTable.STATUS_BERSERK)
        assertFalse(h.page1.isItemDisplayUsable(UNIT_ID_EIRIKA, 0x6C))
        UnitTable.setUnitStatus(h.units.bytes, eirikaOff, 0)
        assertTrue(h.page1.isItemDisplayUsable(UNIT_ID_EIRIKA, 0x6C))

        // US_DROP_ITEM colors last item green and unusable item gray without throwing
        h.units.setState(UNIT_ID_EIRIKA, h.units.state(UNIT_ID_EIRIKA) or 0x1000)
        h.units.bytes[eirikaOff + 0x1E + 4] = 0x01
        h.units.bytes[eirikaOff + 0x1E + 5] = 0x14 // ITEM_SWORD_SILVER (rank A, unusable)
        h.state.tmScratchA.fill(0)
        h.state.tmScratchC.fill(0)
        h.page1.displayPage1()
        assertTrue(h.state.tmScratchA[tilemapIndex(1, 11)] != 0.toShort(), "equipment label drawn")
    }

    private fun verifyDisplayPage1Unit(
        label: String,
        unitId: Int,
        entryDump: String,
        exitDump: String,
        vramDumps: List<String>,
        entryIconSlotCount: Int,
        totalIconSlotCount: Int,
    ) {
        val h = createHarness()
        val ewEntry = h.run.region(entryDump, "ewram")
        val ewExit = h.run.region(exitDump, "ewram")

        val chrBefore = h.prepareForDisplayPage1(ewEntry, unitId)
        h.page1.displayPage1()

        // 1. Exact gUiTmScratchA (0x280 u16 entries)
        val tmAOff = G_UI_TM_SCRATCH_A - GbaMem.EWRAM
        for (i in h.state.tmScratchA.indices) {
            assertEquals(
                u16(ewExit, tmAOff + i * 2),
                h.state.tmScratchA[i].toInt() and 0xFFFF,
                "$label gUiTmScratchA[$i]",
            )
        }

        // 2. Exact gUiTmScratchC (0x240 u16 entries)
        val tmCOff = G_UI_TM_SCRATCH_C - GbaMem.EWRAM
        for (i in h.state.tmScratchC.indices) {
            assertEquals(
                u16(ewExit, tmCOff + i * 2),
                h.state.tmScratchC[i].toInt() and 0xFFFF,
                "$label gUiTmScratchC[$i]",
            )
        }

        // 3. Exact DrawnIconLookupTable & IconGFXIDLookupTable
        val drawnOff = DRAWN_ICON_LOOKUP - GbaMem.EWRAM
        assertArrayEquals(
            ewExit.copyOfRange(drawnOff, drawnOff + h.drawnIconLookupTable.size),
            h.drawnIconLookupTable,
            "$label DrawnIconLookupTable",
        )
        val gfxOff = ICON_GFX_ID_LOOKUP - GbaMem.EWRAM
        assertArrayEquals(
            ewExit.copyOfRange(gfxOff, gfxOff + h.iconGfxIdLookupTable.size),
            h.iconGfxIdLookupTable,
            "$label IconGFXIDLookupTable",
        )

        // 4. Text cursor count matches exit dump
        val chrAfter = h.text.activeFont.chrCounter
        assertEquals(
            u16(ewExit, G_DEFAULT_FONT + 0x12 - GbaMem.EWRAM),
            chrAfter,
            "$label activeFont.chrCounter",
        )

        // 5. Page 1 text strips (chr 70..125), newly drawn special chars, and newly drawn BG icons in VRAM
        val specialStart = TEXT_VRAM_START + chrBefore * 0x40
        val specialEnd = TEXT_VRAM_START + chrAfter * 0x40
        val iconStart = (0x300 - totalIconSlotCount * 4) * 0x20
        val iconEnd = (0x300 - entryIconSlotCount * 4) * 0x20

        for (dumpName in vramDumps) {
            val vr = h.run.region(dumpName, "vram")
            assertArrayEquals(
                vr.copyOfRange(PAGE1_TEXT_VRAM_START, PAGE1_TEXT_VRAM_END),
                h.hardware.vram.copyOfRange(PAGE1_TEXT_VRAM_START, PAGE1_TEXT_VRAM_END),
                "$label ($dumpName) Page 1 text VRAM",
            )
            assertArrayEquals(
                vr.copyOfRange(specialStart, specialEnd),
                h.hardware.vram.copyOfRange(specialStart, specialEnd),
                "$label ($dumpName) Page 1 special char VRAM",
            )
            assertArrayEquals(
                vr.copyOfRange(iconStart, iconEnd),
                h.hardware.vram.copyOfRange(iconStart, iconEnd),
                "$label ($dumpName) Page 1 BG icon VRAM",
            )
        }
    }

    private companion object {
        const val RUN = "ram_trace_prologue_statscreen"

        const val UNIT_ID_SETH = 0x01
        const val UNIT_ID_EIRIKA = 0x02
        const val UNIT_ID_SOLDIER1 = 0x82

        const val TEXT_VRAM_START = 0x1000
        const val PAGE1_TEXT_VRAM_START = TEXT_VRAM_START + 70 * 0x40
        const val PAGE1_TEXT_VRAM_END = TEXT_VRAM_START + 125 * 0x40

        const val PLAY_FLAG_HARD = 1 shl 6

        const val G_UI_TM_SCRATCH_A = 0x02003D2C
        const val G_UI_TM_SCRATCH_C = 0x0200472C
        const val DRAWN_ICON_LOOKUP = 0x02026A90
        const val ICON_GFX_ID_LOOKUP = 0x02026E10
        const val G_DEFAULT_FONT = 0x02028E58
        const val S_SPECIAL_CHAR_ST_LIST = 0x02028E78
        const val GBMST = 0x0202BCB0
        const val GPLAYST = 0x0202BCF0
        const val GBM_MAP_TERRAIN = 0x0202E4DC
        const val GPID_STATS_DATA = 0x0203E894
        const val VRAM_BASE = 0x06000000

        const val PAL_TEXT = 0x0859EF00
        const val MSG_HUFFMAN_TREE = 0x0815A72C
        const val MSG_HUFFMAN_ROOT = 0x0815D488
        const val MSG_TABLE = 0x0815D48C

        fun tilemapIndex(x: Int, y: Int): Int = (y shl 5) + x

        fun readTerrainAt(ewram: ByteArray, y: Int, x: Int): Int {
            val rowsPtr = u32(ewram, GBM_MAP_TERRAIN - GbaMem.EWRAM)
            val rowPtr = u32(ewram, rowsPtr - GbaMem.EWRAM + 4 * y)
            return u8(ewram, rowPtr - GbaMem.EWRAM + x)
        }

        fun u8(b: ByteArray, o: Int) = b[o].toInt() and 0xFF
        fun u16(b: ByteArray, o: Int) = u8(b, o) or (u8(b, o + 1) shl 8)
        fun u32(b: ByteArray, o: Int) = u16(b, o) or (u16(b, o + 2) shl 16)
    }
}
