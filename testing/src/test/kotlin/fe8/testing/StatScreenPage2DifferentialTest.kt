package fe8.testing

import fe8.game.RomView
import fe8.game.bm.BmSt
import fe8.game.bm.ItemInfo
import fe8.game.bm.PlaySt
import fe8.game.bm.SupportReliance
import fe8.game.bm.UnitTable
import fe8.game.statscreen.StatBarGfx
import fe8.game.statscreen.StatScreenPage2
import fe8.game.statscreen.StatScreenState
import fe8.game.text.Fe8Text
import fe8.game.ui.ItemIcon
import gba.core.VerifiesPort
import gba.testkit.GbaMem
import gba.testkit.ReferenceData
import gbafe.render.BgHardware
import gbafe.text.MsgHuffman
import gbafe.text.MsgStrings
import gbafe.text.TextHost
import gbafe.text.TextSystem
import java.io.File
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Differential verification of `IS-1e` ([StatScreenPage2], [ItemInfo.getDisplayRankStringFromExp],
 * and [ItemInfo.getWeaponExpProgressState]) against `ram_trace_prologue_statscreen` (`IS-cap1`)
 * for Eirika Page 2 (`slide 1->2`, `f1385..1398`, `call_PageSlide_OnLoop_19_entry -> exit` at
 * `f1390`, plus settled VRAM `f01391` and `f01410`).
 *
 * `GetCharacterAffinityIcon` and `GetSupportLevelUiChar` remain `Transcribed` (not tagged
 * `@VerifiesPort`) because `DisplaySupportList` finds zero active supports on Eirika in `IS-cap1`.
 */
class StatScreenPage2DifferentialTest {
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
        val items = ItemInfo(rom)
        val state = StatScreenState()
        val statBarGfx = StatBarGfx()
        val drawnIconLookupTable = ByteArray(ItemIcon.MAX_ICON_COUNT * ItemIcon.ICON_ENTRY_SIZE)
        val iconGfxIdLookupTable = ByteArray(ItemIcon.MAX_ICON_GFX_COUNT)

        val reliance = SupportReliance(
            rom = rom,
            table = units,
            playSt = playSt,
            gameStateBits = { bmSt.gameStateBits },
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

        val page2 = StatScreenPage2(
            state = state,
            hardware = hardware,
            rom = rom,
            units = units,
            items = items,
            reliance = reliance,
            text = text,
            messages = messages,
            statBarGfx = statBarGfx,
            drawnIconLookupTable = drawnIconLookupTable,
            iconGfxIdLookupTable = iconGfxIdLookupTable,
        )

        fun seedBeforeDisplayPage2(ewram: ByteArray, preVram: ByteArray, unitId: Int) {
            playSt.decode(ewram, GPLAYST - GbaMem.EWRAM)
            bmSt.decode(ewram, GBMST - GbaMem.EWRAM)
            units.loadFrom(ewram)
            state.unit = unitId
            state.page = StatScreenState.PAGE_2

            preVram.copyInto(hardware.vram, 0, 0, minOf(preVram.size, hardware.vram.size))

            ewram.copyInto(
                drawnIconLookupTable,
                0,
                DRAWN_ICON_LOOKUP - GbaMem.EWRAM,
                DRAWN_ICON_LOOKUP - GbaMem.EWRAM + drawnIconLookupTable.size,
            )
            ewram.copyInto(
                iconGfxIdLookupTable,
                0,
                ICON_GFX_ID_LOOKUP - GbaMem.EWRAM,
                ICON_GFX_ID_LOOKUP - GbaMem.EWRAM + iconGfxIdLookupTable.size,
            )

            text.resetText()
            text.activeFont.chrCounter = u16(ewram, G_DEFAULT_FONT + 0x12 - GbaMem.EWRAM)
            text.loadSpecialCharList(ewram, S_SPECIAL_CHAR_ST_LIST - GbaMem.EWRAM)

            for (i in state.text.indices) {
                val off = G_STATSCREEN_TEXT - GbaMem.EWRAM + i * 8
                val strip = state.text[i]
                strip.chrPosition = u16(ewram, off)
                strip.x = u8(ewram, off + 2)
                strip.colorId = u8(ewram, off + 3)
                strip.tileWidth = u8(ewram, off + 4)
                strip.dbEnabled = ewram[off + 5].toInt() != 0
                strip.dbId = u8(ewram, off + 6)
                strip.isPrinting = ewram[off + 7].toInt() != 0
            }

            // DisplayPage(2) zeroes gUiTmScratchA and gUiTmScratchC before calling DisplayPage2().
            state.tmScratchA.fill(0)
            state.tmScratchC.fill(0)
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
    @VerifiesPort("GetDisplayRankStringFromExp")
    fun `getDisplayRankStringFromExp maps Eirika ranks matching special char IDs in IS-cap1`() {
        val h = createHarness()
        val ewEntry = h.run.region(ENTRY_DUMP, "ewram")
        val ewExit = h.run.region(EXIT_DUMP, "ewram")
        h.units.loadFrom(ewEntry)

        val unitOffset = h.units.unitOffset(UNIT_ID_EIRIKA)
        val swordWexp = u8(h.units.bytes, unitOffset + OFF_RANKS + 0)
        val lanceWexp = u8(h.units.bytes, unitOffset + OFF_RANKS + 1)
        val axeWexp = u8(h.units.bytes, unitOffset + OFF_RANKS + 2)
        val bowWexp = u8(h.units.bytes, unitOffset + OFF_RANKS + 3)

        assertEquals(1, swordWexp, "Eirika Sword wexp in IS-cap1")
        assertEquals(0, lanceWexp, "Eirika Lance wexp in IS-cap1")
        assertEquals(0, axeWexp, "Eirika Axe wexp in IS-cap1")
        assertEquals(0, bowWexp, "Eirika Bow wexp in IS-cap1")

        // sSpecialCharStList[17] (chr 201) = E (0x1D), sSpecialCharStList[18] (chr 202) = -- (0x14).
        val scOff = S_SPECIAL_CHAR_ST_LIST - GbaMem.EWRAM
        assertEquals(
            u8(ewExit, scOff + 17 * 4 + 1),
            h.items.getDisplayRankStringFromExp(swordWexp),
            "Sword rank special char matches sSpecialCharStList[17]",
        )
        for ((name, wexp) in listOf("Lance" to lanceWexp, "Axe" to axeWexp, "Bow" to bowWexp)) {
            assertEquals(
                u8(ewExit, scOff + 18 * 4 + 1),
                h.items.getDisplayRankStringFromExp(wexp),
                "$name rank special char matches sSpecialCharStList[18]",
            )
        }
    }

    @Test
    @VerifiesPort("GetWeaponExpProgressState")
    fun `getWeaponExpProgressState computes Eirika Sword and zero rank progress matching IS-cap1`() {
        val h = createHarness()
        val ewEntry = h.run.region(ENTRY_DUMP, "ewram")
        h.units.loadFrom(ewEntry)

        val unitOffset = h.units.unitOffset(UNIT_ID_EIRIKA)
        val out = IntArray(2)

        h.items.getWeaponExpProgressState(
            u8(h.units.bytes, unitOffset + OFF_RANKS + 0),
            out,
        )
        assertEquals(0, out[0], "Eirika Sword WPN_LEVEL_E value")
        assertEquals(30, out[1], "Eirika Sword WPN_LEVEL_E max")

        h.items.getWeaponExpProgressState(
            u8(h.units.bytes, unitOffset + OFF_RANKS + 1),
            out,
        )
        assertEquals(0, out[0], "Eirika Lance WPN_LEVEL_0 value")
        assertEquals(0, out[1], "Eirika Lance WPN_LEVEL_0 max")
    }

    @Test
    @VerifiesPort("DisplayWeaponExp")
    fun `displayWeaponExp draws 4 weapon icons, rank chars, and 5-tile bars matching exit and VRAM`() {
        val h = createHarness()
        val ewEntry = h.run.region(ENTRY_DUMP, "ewram")
        val ewExit = h.run.region(EXIT_DUMP, "ewram")
        val vrPre = h.run.region(PRE_VRAM_DUMP, "vram")

        h.seedBeforeDisplayPage2(ewEntry, vrPre, UNIT_ID_EIRIKA)

        h.page2.displayWeaponExp(0, 1, 1, 0)
        h.page2.displayWeaponExp(1, 1, 3, 1)
        h.page2.displayWeaponExp(2, 9, 1, 2)
        h.page2.displayWeaponExp(3, 9, 3, 3)

        assertPage2OutputsMatch(h, ewExit, vrPre, "DisplayWeaponExp")
    }

    @Test
    @VerifiesPort("DisplaySupportList")
    fun `displaySupportList leaves support rows and text strips untouched when Eirika has zero active supports`() {
        val h = createHarness()
        val ewEntry = h.run.region(ENTRY_DUMP, "ewram")
        val ewExit = h.run.region(EXIT_DUMP, "ewram")
        val vrPre = h.run.region(PRE_VRAM_DUMP, "vram")

        h.seedBeforeDisplayPage2(ewEntry, vrPre, UNIT_ID_EIRIKA)
        val chrBefore = h.text.activeFont.chrCounter
        val drawnBefore = h.drawnIconLookupTable.copyOf()
        val gfxBefore = h.iconGfxIdLookupTable.copyOf()

        assertEquals(7, h.reliance.getUnitSupporterCount(UNIT_ID_EIRIKA))
        for (i in 0 until 7) {
            assertEquals(0, h.reliance.getUnitSupportLevel(UNIT_ID_EIRIKA, i))
        }

        h.page2.displaySupportList()

        // Support rows (y = 6..17) in gUiTmScratchA must remain zero matching call_PageSlide_OnLoop_19_exit.
        val tmAOff = G_UI_TM_SCRATCH_A - GbaMem.EWRAM
        for (y in 6 until 18) {
            for (x in 0 until 18) {
                val idx = tilemapIndex(x, y)
                assertEquals(
                    u16(ewExit, tmAOff + idx * 2),
                    h.state.tmScratchA[idx].toInt() and 0xFFFF,
                    "DisplaySupportList untouched tmScratchA($x,$y)",
                )
            }
        }
        assertEquals(chrBefore, h.text.activeFont.chrCounter, "no special chars allocated")
        assertArrayEquals(drawnBefore, h.drawnIconLookupTable, "no icons drawn")
        assertArrayEquals(gfxBefore, h.iconGfxIdLookupTable, "no icon GFX slots claimed")
    }

    @Test
    @VerifiesPort("DisplayPage2")
    fun `displayPage2 matches Eirika Page 2 EWRAM scratch, icon tables, and settled VRAM`() {
        val h = createHarness()
        val ewEntry = h.run.region(ENTRY_DUMP, "ewram")
        val ewExit = h.run.region(EXIT_DUMP, "ewram")
        val vrPre = h.run.region(PRE_VRAM_DUMP, "vram")

        h.seedBeforeDisplayPage2(ewEntry, vrPre, UNIT_ID_EIRIKA)
        h.page2.displayPage2()

        assertPage2OutputsMatch(h, ewExit, vrPre, "DisplayPage2")
    }

    @Test
    fun `synthetic coverage for WPN_EXP_S, progress fill, magic branch, and active supports`() {
        val h = createHarness()
        val ewEntry = h.run.region(ENTRY_DUMP, "ewram")
        val vrPre = h.run.region(PRE_VRAM_DUMP, "vram")
        h.seedBeforeDisplayPage2(ewEntry, vrPre, UNIT_ID_EIRIKA)

        // All rank thresholds for getDisplayRankStringFromExp & getWeaponExpProgressState.
        val out = IntArray(2)
        val expectedRanks = listOf(
            0 to 0x14,
            1 to 0x1D,
            31 to 0x1C,
            71 to 0x1B,
            121 to 0x1A,
            181 to 0x19,
            251 to 0x18,
        )
        for ((wexp, expectedChar) in expectedRanks) {
            assertEquals(expectedChar, h.items.getDisplayRankStringFromExp(wexp), "rank for wexp=$wexp")
        }
        h.items.getWeaponExpProgressState(16, out)
        assertEquals(15, out[0], "E rank half progress")
        assertEquals(30, out[1], "E rank max")
        h.items.getWeaponExpProgressState(51, out)
        assertEquals(20, out[0], "D rank progress")
        assertEquals(40, out[1], "D rank max")
        h.items.getWeaponExpProgressState(96, out)
        assertEquals(25, out[0], "C rank progress")
        assertEquals(50, out[1], "C rank max")
        h.items.getWeaponExpProgressState(151, out)
        assertEquals(30, out[0], "B rank progress")
        assertEquals(60, out[1], "B rank max")
        h.items.getWeaponExpProgressState(216, out)
        assertEquals(35, out[0], "A rank progress")
        assertEquals(70, out[1], "A rank max")
        h.items.getWeaponExpProgressState(251, out)
        assertEquals(0, out[0], "S rank value")
        assertEquals(0, out[1], "S rank max")

        // Magic branch + S rank + non-zero E rank progress + active supports (C and A totaling 5).
        val unitOff = h.units.unitOffset(UNIT_ID_EIRIKA)
        h.units.bytes[unitOff + OFF_RANKS + 0] = 0
        h.units.bytes[unitOff + OFF_RANKS + 4] = 251.toByte() // Staff S
        h.units.bytes[unitOff + OFF_RANKS + 5] = 16.toByte() // Anima E (half fill)
        // Give Eirika two supports: slot 0 = C (85), slot 1 = A (245), total = 4 (< 5),
        // then another slot 2 = C (85) so total = 5 (MAX_SIMULTANEOUS_SUPPORT_COUNT -> green).
        h.units.bytes[unitOff + OFF_SUPPORTS + 0] = 85.toByte()
        h.units.bytes[unitOff + OFF_SUPPORTS + 1] = 245.toByte()
        h.units.bytes[unitOff + OFF_SUPPORTS + 2] = 85.toByte()

        assertEquals(0x1B, h.reliance.getSupportLevelUiChar(1))
        assertEquals(0x19, h.reliance.getSupportLevelUiChar(3))
        assertEquals(0x79 + 6, h.reliance.getCharacterAffinityIcon(1)) // Eirika Light (affinity 6)
        assertEquals(-1, h.reliance.getCharacterAffinityIcon(0))

        h.state.tmScratchA.fill(0)
        h.state.tmScratchC.fill(0)
        h.page2.displayPage2()

        // Magic icons: Anima (0x75) at (1,1), Staff (0x74) at (9,3); physical Sword (0x70) not drawn.
        assertEquals(1, h.drawnIconLookupTable[0x75 * 4].toInt() and 0xFF, "Anima icon drawn")
        assertEquals(1, h.drawnIconLookupTable[0x74 * 4].toInt() and 0xFF, "Staff icon drawn")
        assertEquals(0, h.drawnIconLookupTable[0x70 * 4].toInt() and 0xFF, "Sword icon not drawn")
        assertTrue(h.state.tmScratchA[tilemapIndex(1, 1)] != 0.toShort(), "Anima icon")
        assertTrue(h.state.tmScratchA[tilemapIndex(9, 3)] != 0.toShort(), "Staff icon")
        assertTrue(h.state.tmScratchA[tilemapIndex(13, 3)] != 0.toShort(), "Staff S rank char")
        // Bar 0 (Anima wexp = 16 -> filled = 17 px) writes filled color (1 / 5) in tile 0x402.
        assertTrue(h.hardware.vram[0x402 * 0x20 + 4] != 0.toByte(), "Anima progress bar filled")
        // 3 active supports rendered at y = 6, 8, 10.
        for (row in listOf(6, 8, 10)) {
            assertTrue(h.state.tmScratchA[tilemapIndex(4, row)] != 0.toShort(), "affinity icon row $row")
            assertTrue(h.state.tmScratchA[tilemapIndex(7, row)] != 0.toShort(), "partner name row $row")
            assertTrue(h.state.tmScratchA[tilemapIndex(13, row)] != 0.toShort(), "support rank row $row")
        }
        assertEquals(0.toShort(), h.state.tmScratchA[tilemapIndex(7, 12)], "4th support row empty")
    }

    private fun assertPage2OutputsMatch(
        h: Harness,
        ewExit: ByteArray,
        vrPre: ByteArray,
        label: String,
    ) {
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

        // 4. Text cursor count matches exit dump (201 -> 203)
        assertEquals(
            u16(ewExit, G_DEFAULT_FONT + 0x12 - GbaMem.EWRAM),
            h.text.activeFont.chrCounter,
            "$label activeFont.chrCounter",
        )

        // 5. Settled VRAM checks against both f01391 and f01410
        val specialEnd = TEXT_VRAM_START + h.text.activeFont.chrCounter * 0x40
        for (vramDump in SETTLED_VRAM_DUMPS) {
            val vr = h.run.region(vramDump, "vram")

            // Special characters allocated on Page 2 (tiles 201..202: E and --)
            assertArrayEquals(
                vr.copyOfRange(PAGE2_SPECIAL_VRAM_START, specialEnd),
                h.hardware.vram.copyOfRange(PAGE2_SPECIAL_VRAM_START, specialEnd),
                "$label ($vramDump) special char VRAM",
            )

            // Weapon-type BG icons 0x70..0x73 (slots 4..7 -> tiles 0x2E4..0x2F3)
            assertArrayEquals(
                vr.copyOfRange(WTYPE_ICON_VRAM_START, WTYPE_ICON_VRAM_END),
                h.hardware.vram.copyOfRange(WTYPE_ICON_VRAM_START, WTYPE_ICON_VRAM_END),
                "$label ($vramDump) weapon-type icon VRAM",
            )

            // Each of the 4 weapon-exp stat bars draws 5 tiles at 0x401 + num * 6
            for (num in 0 until 4) {
                val barStart = (0x401 + num * 6) * 0x20
                val barEnd = barStart + 5 * 0x20
                assertArrayEquals(
                    vr.copyOfRange(barStart, barEnd),
                    h.hardware.vram.copyOfRange(barStart, barEnd),
                    "$label ($vramDump) stat bar $num VRAM",
                )
            }
        }

        // Gap tiles (0x406, 0x40C, 0x412) between width-5 weapon-exp bars remain untouched from f01380.
        for (num in 0 until 3) {
            val gapStart = (0x401 + num * 6 + 5) * 0x20
            val gapEnd = gapStart + 0x20
            assertArrayEquals(
                vrPre.copyOfRange(gapStart, gapEnd),
                h.hardware.vram.copyOfRange(gapStart, gapEnd),
                "$label gap tile after bar $num untouched",
            )
        }
    }

    private companion object {
        const val RUN = "ram_trace_prologue_statscreen"
        const val ENTRY_DUMP = "call_PageSlide_OnLoop_19_entry"
        const val EXIT_DUMP = "call_PageSlide_OnLoop_19_exit"
        const val PRE_VRAM_DUMP = "f01380"
        val SETTLED_VRAM_DUMPS = listOf("f01391", "f01410")

        const val UNIT_ID_EIRIKA = 0x02
        const val OFF_RANKS = 0x28
        const val OFF_SUPPORTS = 0x32

        const val TEXT_VRAM_START = 0x1000
        const val PAGE2_SPECIAL_VRAM_START = TEXT_VRAM_START + 201 * 0x40

        const val WTYPE_ICON_VRAM_START = 0x2E4 * 0x20
        const val WTYPE_ICON_VRAM_END = 0x2F4 * 0x20

        const val G_STATSCREEN = 0x02003BFC
        const val G_STATSCREEN_TEXT = G_STATSCREEN + 0x18
        const val G_UI_TM_SCRATCH_A = 0x02003D2C
        const val G_UI_TM_SCRATCH_C = 0x0200472C
        const val DRAWN_ICON_LOOKUP = 0x02026A90
        const val ICON_GFX_ID_LOOKUP = 0x02026E10
        const val G_DEFAULT_FONT = 0x02028E58
        const val S_SPECIAL_CHAR_ST_LIST = 0x02028E78
        const val GBMST = 0x0202BCB0
        const val GPLAYST = 0x0202BCF0
        const val VRAM_BASE = 0x06000000

        const val PAL_TEXT = 0x0859EF00
        const val MSG_HUFFMAN_TREE = 0x0815A72C
        const val MSG_HUFFMAN_ROOT = 0x0815D488
        const val MSG_TABLE = 0x0815D48C

        fun tilemapIndex(x: Int, y: Int): Int = (y shl 5) + x

        fun u8(b: ByteArray, o: Int) = b[o].toInt() and 0xFF
        fun u16(b: ByteArray, o: Int) = u8(b, o) or (u8(b, o + 1) shl 8)
        fun u32(b: ByteArray, o: Int) = u16(b, o) or (u16(b, o + 2) shl 16)
    }
}
