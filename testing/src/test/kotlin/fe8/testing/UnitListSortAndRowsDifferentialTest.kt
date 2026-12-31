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
import fe8.game.bm.ItemInfo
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
import fe8.game.unitlist.SortedUnitEnt
import fe8.game.unitlist.UnitListPages
import fe8.game.unitlist.UnitListScreen
import fe8.game.unitlist.UnitListSort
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
import gbafe.render.BgHardware
import gbafe.render.ScreenFade
import gbafe.render.SpriteLayers
import gbafe.text.MsgHuffman
import gbafe.text.MsgStrings
import gbafe.text.TextHost
import gbafe.text.TextSystem
import java.io.File
import org.junit.jupiter.api.Assertions.assertAll
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.function.Executable

/**
 * Differential tests for `IS-5b` (`sub_8090238`, `sub_8090324`, `sub_8090358`,
 * `UnitList_DrawColumnNames`, `sub_8092298`, `UnitList_PutRow`, `SortUnitList`, and
 * `gUnitListScreenFields`) against `ram_trace_prologue_unit_list` (`f1273`, `f1290`, `f1345`,
 * `f1385`, `f1470`, `f1485`, and `f1584`).
 */
class UnitListSortAndRowsDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val sym = RamSymbols.fromEnvironment()
    private val romFile = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
        "baserom.gba",
    )

    @Test
    @VerifiesPort("SortUnitList")
    fun `SortUnitList matches f1273, f1470, f1485, f1584 and fields match ROM`() {
        val h = createHarness()

        // Verify gUnitListScreenFields (0x08A17C48) 10x9 table matches ROM byte-for-byte.
        for (page in 0 until UnitListPages.FIELD_PAGE_COUNT) {
            for (col in 0 until UnitListPages.FIELD_COL_COUNT) {
                val addr = UnitListPages.FIELDS_ROM_ADDR +
                    (page * UnitListPages.FIELD_COL_COUNT + col) * UnitListPages.FIELD_ENTRY_BYTES
                val field = UnitListPages.FIELDS[page][col]
                assertEquals(h.rom.u8(addr), field.sortKey, "field[$page][$col].sortKey")
                assertEquals(h.rom.u32(addr + 4), field.labelString, "field[$page][$col].label")
                assertEquals(h.rom.u8(addr + 8), field.xColumn, "field[$page][$col].xColumn")
                assertEquals(h.rom.u32(addr + 12), field.helpTextId, "field[$page][$col].helpText")
            }
        }

        // f1273: SortUnitList(1, 0) reorders [Seth, Eirika] -> [Eirika, Seth].
        assertSortCallMatches(h, "call_SortUnitList_1", key = 1, order = 0, expectedChanged = true)
        assertFalse(h.sort.sortUnitList(1, 0), "already sorted (1, 0) returns false")

        // f1470: SortUnitList(7, 0) descending power reorders [Eirika, Seth] -> [Seth, Eirika].
        assertSortCallMatches(h, "call_SortUnitList_2", key = 7, order = 0, expectedChanged = true)
        assertFalse(h.sort.sortUnitList(7, 0), "already sorted (7, 0) returns false")

        // f1485: SortUnitList(7, 1) ascending power reorders [Seth, Eirika] -> [Eirika, Seth].
        assertSortCallMatches(h, "call_SortUnitList_3", key = 7, order = 1, expectedChanged = true)

        // f1584: SortUnitList(7, 1) on StatScreen return reorders [Seth, Eirika] -> [Eirika, Seth].
        assertSortCallMatches(h, "call_SortUnitList_4", key = 7, order = 1, expectedChanged = true)
    }

    @Test
    fun `every column sorts both ways without throwing`() {
        val h = createHarness()
        h.seedFrame(1248)
        h.runFrames(1249..1290)
        val state = h.unitList.state
        fun order(key: Int, direction: Int): List<Int> {
            h.sort.sortUnitList(key, direction)
            return (0 until state.sortedUnitCount).map { state.sortedUnits[it].unitId }
        }

        for (key in UnitListSort.SORTKEY_1..UnitListSort.SORTKEY_SOLO_ANIMATION) {
            for (direction in 0..1) {
                assertEquals(setOf(SETH, EIRIKA), order(key, direction).toSet(), "key $key")
            }
        }
        // Name is ascending on the first press; numeric columns put the largest first.
        assertEquals(listOf(EIRIKA, SETH), order(1, 0), "name ascending")
        assertEquals(listOf(SETH, EIRIKA), order(1, 1), "name descending")
        // Current HP depends on the damage taken so far, so take the expectation from the units.
        val byHp = listOf(SETH, EIRIKA).sortedByDescending { h.units.currentHp(it) }
        assertEquals(byHp, order(5, 0), "HP largest first")
        assertEquals(byHp.reversed(), order(5, 1), "HP smallest first")
        for (key in listOf(6, 18, 19, 20)) {
            assertEquals(listOf(SETH, EIRIKA), order(key, 0), "key $key largest first")
            assertEquals(listOf(EIRIKA, SETH), order(key, 1), "key $key smallest first")
        }
        assertFalse(h.sort.sortUnitList(20, 1), "already sorted returns false")
        assertFalse(h.sort.sortUnitList(0, 0), "an unknown key leaves the list alone")
    }

    @Test
    fun `every column orders two units by its own value in both directions`() {
        val h = createHarness()
        h.seedFrame(1248)
        h.runFrames(1249..1290)
        val pair = SortPair(h)
        val cases = sortCases(pair)
        assertEquals(
            (UnitListSort.SORTKEY_1..UnitListSort.SORTKEY_SOLO_ANIMATION).toSet(),
            cases.map { it.key }.toSet(),
            "every sort key has a case",
        )
        val state = h.unitList.state
        fun order(key: Int, direction: Int): List<Int> {
            h.sort.sortUnitList(key, direction)
            return (0 until state.sortedUnitCount).map { state.sortedUnits[it].unitId }
        }

        assertAll(
            cases.map { case ->
                Executable {
                    pair.makeEqual()
                    case.arrange(pair)
                    val expected =
                        listOf(case.first, if (case.first == SETH) EIRIKA else SETH)
                    val label = "key ${case.key} (${case.label})"
                    assertEquals(expected, order(case.key, 0), "$label, direction 0")
                    assertEquals(expected.reversed(), order(case.key, 1), "$label, direction 1")
                }
            },
        )
    }

    /**
     * One case per value a column reads (`src/unitlistscreen.c`: `SortUnitList`). The two units
     * tie on everything `arrange` leaves alone, so reading any other value keeps the list still
     * in one of the two directions.
     */
    private fun sortCases(pair: SortPair): List<SortCase> {
        /** Gives Eirika the larger byte at [offset] of the unit struct. */
        fun largerByte(key: Int, label: String, offset: Int, larger: Int = 20, smaller: Int = 10) =
            SortCase(key, label, EIRIKA) {
                byte(EIRIKA, offset, larger)
                byte(SETH, offset, smaller)
            }

        fun largerField(key: Int, label: String, set: SortedUnitEnt.(Int) -> Unit) =
            SortCase(key, label, EIRIKA) {
                entry(EIRIKA).set(20)
                entry(SETH).set(10)
            }

        fun weapons(label: String, eirika: Int, seth: Int) = SortCase(14, label, EIRIKA) {
            for (id in listOf(SETH, EIRIKA)) byte(id, UNIT_RANKS, 200)
            halfword(EIRIKA, UNIT_ITEMS, eirika)
            halfword(SETH, UNIT_ITEMS, seth)
        }

        fun stateBits(key: Int, label: String, eirika: Int, seth: Int, first: Int = EIRIKA) =
            SortCase(key, label, first) {
                word(EIRIKA, UNIT_STATE, eirika)
                word(SETH, UNIT_STATE, seth)
            }

        return listOf(
            SortCase(1, "name", EIRIKA) { nameOrder() },
            SortCase(1, "unselectable unit", SETH) {
                nameOrder()
                word(EIRIKA, UNIT_STATE, UnitTable.US_UNSELECTABLE)
            },
            SortCase(2, "class", EIRIKA) { classOrder() },
            largerByte(3, "level", UNIT_LEVEL),
            largerByte(4, "exp as unsigned", UNIT_EXP, larger = 200),
            largerByte(5, "current HP", UNIT_CUR_HP),
            largerByte(6, "max HP", UNIT_MAX_HP, larger = 40, smaller = 30),
            largerByte(7, "power", UNIT_POW),
            largerByte(8, "skill", UNIT_SKL),
            largerByte(9, "speed", UNIT_SPD),
            largerByte(10, "luck", UNIT_LCK),
            largerByte(11, "defense", UNIT_DEF),
            largerByte(12, "resistance", UNIT_RES),
            SortCase(13, "affinity", EIRIKA) { affinities(eirika = 1, seth = 2) },
            SortCase(13, "no affinity", EIRIKA) { affinities(eirika = 0, seth = 1) },
            weapons(
                "weapon id before uses",
                eirika = item(SLIM_SWORD, uses = 5),
                seth = item(IRON_SWORD, uses = 40),
            ),
            weapons(
                "weapon uses at equal id",
                eirika = item(IRON_SWORD, uses = 40),
                seth = item(IRON_SWORD, uses = 5),
            ),
            largerField(15, "attack") { battleAttack = it },
            largerField(16, "hit") { battleHitRate = it },
            largerField(17, "avoid") { battleAvoidRate = it },
            largerByte(18, "Mov", UNIT_MOV_BONUS, larger = 2, smaller = 0),
            largerByte(19, "Con", UNIT_CON_BONUS, larger = 2, smaller = 0),
            // Both units are mounted here, so the one with less Con has more Aid.
            largerByte(20, "Aid", UNIT_CON_BONUS, larger = 0, smaller = 2),
            // The high nibble is the status duration, which the column ignores.
            largerByte(21, "status", UNIT_STATUS, larger = 0x13, smaller = 0x51),
            stateBits(22, "rescuing", eirika = US_RESCUING, seth = 0),
        ) + (0 until 8).map { rank ->
            largerByte(23 + rank, "weapon rank $rank", UNIT_RANKS + rank, larger = 200)
        } + listOf(
            largerField(31, "support count") { supportCount = it },
            stateBits(32, "solo animation", eirika = 0xC000, seth = 0),
            stateBits(32, "solo animation bits", eirika = 0x8000, seth = 0x4000),
        )
    }

    /** A column under test: [arrange] makes the unit [first] lead in direction 0. */
    private class SortCase(
        val key: Int,
        val label: String,
        val first: Int,
        val arrange: SortPair.() -> Unit,
    )

    /** Writes the two listed units' structs and sort entries. */
    private class SortPair(private val h: Harness) {
        private val sethCharacter = u32(h.units.bytes, at(SETH, UNIT_CHARACTER))
        private val eirikaCharacter = u32(h.units.bytes, at(EIRIKA, UNIT_CHARACTER))
        private val sethClass = u32(h.units.bytes, at(SETH, UNIT_CLASS))
        private val eirikaClass = u32(h.units.bytes, at(EIRIKA, UNIT_CLASS))

        private fun at(id: Int, offset: Int): Int = h.units.unitOffset(id) + offset

        fun byte(id: Int, offset: Int, value: Int) {
            h.units.bytes[at(id, offset)] = value.toByte()
        }

        fun halfword(id: Int, offset: Int, value: Int) {
            byte(id, offset, value)
            byte(id, offset + 1, value ushr 8)
        }

        fun word(id: Int, offset: Int, value: Int) {
            halfword(id, offset, value)
            halfword(id, offset + 2, value ushr 16)
        }

        fun entry(id: Int): SortedUnitEnt = h.unitList.state.sortedUnits
            .take(h.unitList.state.sortedUnitCount)
            .first { it.unitId == id }

        /** Makes both units mounted copies of Seth that tie on every column. */
        fun makeEqual() {
            for (id in listOf(SETH, EIRIKA)) {
                word(id, UNIT_CHARACTER, sethCharacter)
                word(id, UNIT_CLASS, sethClass)
                byte(id, UNIT_LEVEL, 5)
                byte(id, UNIT_EXP, 30)
                word(id, UNIT_STATE, 0)
                byte(id, UNIT_MAX_HP, 30)
                byte(id, UNIT_CUR_HP, 10)
                for (stat in UNIT_POW..UNIT_LCK) byte(id, stat, 5)
                byte(id, UNIT_CON_BONUS, 0)
                byte(id, UNIT_MOV_BONUS, 0)
                for (slot in 0 until 5) halfword(id, UNIT_ITEMS + 2 * slot, 0)
                for (rank in 0 until 8) byte(id, UNIT_RANKS + rank, 10)
                byte(id, UNIT_STATUS, 0)
                byte(id, UNIT_BARRIER, 0)
                entry(id).apply {
                    battleAttack = 10
                    battleHitRate = 10
                    battleAvoidRate = 10
                    supportCount = 1
                }
            }
        }

        /** Gives each unit its own character, whose `sort_order` puts Eirika first. */
        fun nameOrder() {
            assertTrue(
                h.rom.u8(eirikaCharacter + 0x0A) < h.rom.u8(sethCharacter + 0x0A),
                "Eirika's name sorts before Seth's",
            )
            word(EIRIKA, UNIT_CHARACTER, eirikaCharacter)
        }

        /** Gives Eirika whichever of the two classes has the smaller `sort_order`. */
        fun classOrder() {
            val (low, high) = listOf(sethClass, eirikaClass).sortedBy { h.rom.u8(it + 0x0A) }
            assertTrue(h.rom.u8(low + 0x0A) < h.rom.u8(high + 0x0A), "class sort orders differ")
            word(EIRIKA, UNIT_CLASS, low)
            word(SETH, UNIT_CLASS, high)
        }

        /** Gives each unit a character with the given affinity (0 is none). */
        fun affinities(eirika: Int, seth: Int) {
            word(EIRIKA, UNIT_CHARACTER, characterWithAffinity(eirika))
            word(SETH, UNIT_CHARACTER, characterWithAffinity(seth))
        }

        private fun characterWithAffinity(affinity: Int): Int = (0 until 0xFF)
            .map { CHARACTER_DATA + it * CHARACTER_DATA_SIZE }
            .first { h.rom.u8(it + 0x09) == affinity }
    }

    @Test
    @VerifiesPort("sub_8090238", "UnitList_DrawColumnNames", "sub_8092298", "UnitList_PutRow")
    fun `Page 1 entry f1290 BG0, BG2, and BG VRAM match trace`() {
        val h = createHarness()
        h.seedFrame(1248)
        h.runFrames(1249..1290)

        val f1290Ew = h.run.region("f01290", "ewram")
        val f1290Vram = h.run.region("f01290", "vram")

        assertTilemapMatches(f1290Ew, G_BG0_TILEMAP, h.hw.mapBuffer(0), "f1290 BG0")
        assertTilemapMatches(f1290Ew, G_BG2_TILEMAP, h.hw.mapBuffer(2), "f1290 BG2")

        // Compare BG0/BG2 font tiles drawn at f1290 (skipping unused InitTextDb halves).
        val fontEnd = 0x1000 + h.text.activeFont.chrCounter * 64
        val st = h.unitList.state
        val row0End = 0x1000 + (st.rowNameTexts[0].tileWidth + st.rowColTexts[0][0].tileWidth) * 64
        val row1Start = 0x1000 + st.rowNameTexts[1].chrPosition * 64
        val row1End = 0x1000 + (st.rowColTexts[1][0].chrPosition + st.rowColTexts[1][0].tileWidth) * 64
        val drawnRanges = listOf(
            0x1000 until row0End,
            row1Start until row1End,
            (0x1000 + st.titleNameText.chrPosition * 64) until fontEnd,
        )
        for (range in drawnRanges) {
            assertArrayEquals(
                f1290Vram.copyOfRange(range.first, range.last + 1),
                h.hw.vram.copyOfRange(range.first, range.last + 1),
                "f1290 BG font VRAM 0x${range.first.toString(16)}",
            )
        }
    }

    @Test
    @VerifiesPort(
        "sub_8090238",
        "sub_8090324",
        "sub_8090358",
        "UnitList_DrawColumnNames",
        "sub_8092298",
        "UnitList_PutRow",
    )
    fun `Page 2 f1345, Page 3 f1385, and Str sorts f1470 and f1485 match trace`() {
        val h = createHarness()
        h.seedFrame(1248)
        h.runFrames(1249..1290)

        val st = h.unitList.state
        val proc = h.engine.find(h.unitList.fieldScript)!!

        // 1) StartPageChange Page 1 -> check gUnknown_0200D7E0 & gUnknown_0200DFE0 at f1321.
        st.bg0ScratchTm.fill(0)
        for (row in 0 until st.sortedUnitCount) {
            h.pages.putRow(proc, row, st.bg0ScratchTm, UnitListState.PAGE_1, putName = false)
        }
        st.bg2ScratchTm.fill(0)
        h.pages.drawColumnNames(st.bg2ScratchTm, UnitListState.PAGE_1)

        val exit1321Ew = h.run.region("call_UnitList_StartPageChange_1_exit", "ewram")
        assertTilemapMatches(
            exit1321Ew,
            G_UNKNOWN_0200D7E0,
            st.bg0ScratchTm,
            "f1321 gUnknown_0200D7E0",
        )
        assertTilemapRowsMatch(
            exit1321Ew,
            G_UNKNOWN_0200DFE0,
            st.bg2ScratchTm,
            rows = 2,
            label = "f1321 gUnknown_0200DFE0",
        )

        // 2) Transition to Page 2 (sub_8091D54 completion at f1327 -> settled f1345).
        transitionToPage(h, proc, UnitListState.PAGE_2)

        val r1327Ew = h.run.region("r01327", "ewram")
        assertTilemapMatches(
            r1327Ew,
            G_UNKNOWN_0200D7E0,
            st.bg0ScratchTm,
            "r01327 gUnknown_0200D7E0",
        )
        assertTilemapRowsMatch(
            r1327Ew,
            G_UNKNOWN_0200DFE0,
            st.bg2ScratchTm,
            rows = 2,
            label = "r01327 gUnknown_0200DFE0",
        )
        slideInPage(h, st.bg0ScratchTm, st.bg2ScratchTm)

        val f1345Ew = h.run.region("f01345", "ewram")
        val f1345Vram = h.run.region("f01345", "vram")
        assertTilemapMatches(f1345Ew, G_BG0_TILEMAP, h.hw.mapBuffer(0), "f1345 Page 2 BG0")
        assertTilemapMatches(f1345Ew, G_BG2_TILEMAP, h.hw.mapBuffer(2), "f1345 Page 2 BG2")
        assertWeaponCacheMatches(f1345Ew, st.weaponIconCache, "f1345 gUnknown_0200F15C")
        val page2FontEnd = 0x1000 + h.text.activeFont.chrCounter * 64
        assertArrayEquals(
            f1345Vram.copyOfRange(0x1000 + st.titleNameText.chrPosition * 64, page2FontEnd),
            h.hw.vram.copyOfRange(0x1000 + st.titleNameText.chrPosition * 64, page2FontEnd),
            "f1345 BG font VRAM",
        )
        // Page 2 affinity icon VRAM slot (icon slot 1 -> tile 0x2FC, 0x80 bytes at 0x5F80).
        assertArrayEquals(
            f1345Vram.copyOfRange(0x5F80, 0x6000),
            h.hw.vram.copyOfRange(0x5F80, 0x6000),
            "f1345 Page 2 affinity icon VRAM",
        )

        // 3) Transition to Page 3 (f1367 -> settled f1385).
        transitionToPage(h, proc, UnitListState.PAGE_3)
        slideInPage(h, st.bg0ScratchTm, st.bg2ScratchTm)

        val f1385Ew = h.run.region("f01385", "ewram")
        val f1385Vram = h.run.region("f01385", "vram")
        assertTilemapMatches(f1385Ew, G_BG0_TILEMAP, h.hw.mapBuffer(0), "f1385 Page 3 BG0")
        assertTilemapMatches(f1385Ew, G_BG2_TILEMAP, h.hw.mapBuffer(2), "f1385 Page 3 BG2")
        assertWeaponCacheMatches(f1385Ew, st.weaponIconCache, "f1385 gUnknown_0200F15C")
        assertEquals(0x08, st.weaponIconCache[0], "Eirika weapon icon cached")
        assertEquals(0x02, st.weaponIconCache[1], "Seth weapon icon cached")
        // Page 3 weapon icon VRAM slots (slot 1 at 0x5F80 and slot 2 at 0x5F00).
        assertArrayEquals(
            f1385Vram.copyOfRange(0x5F00, 0x6000),
            h.hw.vram.copyOfRange(0x5F00, 0x6000),
            "f1385 Page 3 weapon icon VRAM",
        )

        // sub_8090324 duplicate-hit early return and sub_8090358 post-sort scan on Page 3.
        h.pages.sub8090324(0x08)
        assertEquals(0x08, st.weaponIconCache[0])
        assertEquals(0x02, st.weaponIconCache[1])
        assertEquals(0xFF, st.weaponIconCache[2])
        h.pages.sub8090358(0)
        assertWeaponCacheMatches(f1385Ew, st.weaponIconCache, "sub_8090358 keeps Page 3 icons")
        // Verify !iconInUse path clears the stale cached icon slot via ItemIcon.clearIconGfx.
        st.weaponIconCache[2] = 0x10
        h.pages.sub8090358(0)
        assertEquals(
            0xFF,
            st.weaponIconCache[2],
            "stale cached icon is cleared to 0xFF",
        )

        // 4) Switch back to Page 2, then Str sort (7, 0) at f1470 -> f1480, and (7, 1) at f1485.
        transitionToPage(h, proc, UnitListState.PAGE_2)
        slideInPage(h, st.bg0ScratchTm, st.bg2ScratchTm)

        assertTrue(h.sort.sortUnitList(UnitListSort.SORTKEY_7, 0), "SortUnitList(7, 0)")
        for (row in 0 until st.sortedUnitCount) {
            h.pages.putRow(proc, row, h.hw.mapBuffer(0), UnitListState.PAGE_2, putName = true)
        }
        h.pages.sub8090358(0)
        h.pages.sub8090238(UnitListSort.SORTKEY_7)

        val f1480Ew = h.run.region("f01480", "ewram")
        val f1480Vram = h.run.region("f01480", "vram")
        assertTilemapMatches(f1480Ew, G_BG0_TILEMAP, h.hw.mapBuffer(0), "f1480 Sort(7,0) BG0")
        assertTilemapMatches(f1480Ew, G_BG2_TILEMAP, h.hw.mapBuffer(2), "f1480 Sort(7,0) BG2")
        val f1480FontEnd = 0x1000 + h.text.activeFont.chrCounter * 64
        assertArrayEquals(
            f1480Vram.copyOfRange(0x1000 + st.titleNameText.chrPosition * 64, f1480FontEnd),
            h.hw.vram.copyOfRange(0x1000 + st.titleNameText.chrPosition * 64, f1480FontEnd),
            "f1480 BG font VRAM",
        )

        assertTrue(h.sort.sortUnitList(UnitListSort.SORTKEY_7, 1), "SortUnitList(7, 1)")
        for (row in 0 until st.sortedUnitCount) {
            h.pages.putRow(proc, row, h.hw.mapBuffer(0), UnitListState.PAGE_2, putName = true)
        }
        h.pages.sub8090358(0)

        val r1485Ew = h.run.region("r01485", "ewram")
        assertTilemapMatches(r1485Ew, G_BG0_TILEMAP, h.hw.mapBuffer(0), "r1485 Sort(7,1) BG0")
        assertTilemapMatches(r1485Ew, G_BG2_TILEMAP, h.hw.mapBuffer(2), "r1485 Sort(7,1) BG2")
    }

    private fun assertSortCallMatches(
        h: Harness,
        callPrefix: String,
        key: Int,
        order: Int,
        expectedChanged: Boolean,
    ) {
        h.seedCallSnapshot("${callPrefix}_entry")
        val entryEw = h.run.region("${callPrefix}_entry", "ewram")
        val exitEw = h.run.region("${callPrefix}_exit", "ewram")
        h.seedSortedUnits(entryEw)

        val changed = h.sort.sortUnitList(key, order)
        assertEquals(expectedChanged, changed, "$callPrefix changed")

        val count = u8(exitEw, G_UNKNOWN_0200F158 - EWRAM_BASE)
        assertEquals(count, h.unitList.state.sortedUnitCount, "$callPrefix count")
        for (i in 0 until count) {
            val expectedPtr = u32(exitEw, G_SORTED_UNITS - EWRAM_BASE + i * 4)
            val expectedBufIdx = (expectedPtr - G_SORTED_UNITS_BUF) / 12
            val expectedUnitId = unitPtrToId(u32(exitEw, expectedPtr - EWRAM_BASE))
            val actual = h.unitList.state.sortedUnits[i]
            assertEquals(expectedUnitId, actual.unitId, "$callPrefix sortedUnits[$i].unitId")
            assertTrue(
                actual === h.unitList.state.sortedUnitsBuf[expectedBufIdx],
                "$callPrefix sortedUnits[$i] === buf[$expectedBufIdx]",
            )
        }
    }

    private fun transitionToPage(h: Harness, proc: Proc, targetPage: Int) {
        val st = h.unitList.state
        val bg0 = h.hw.mapBuffer(0)
        val bg2 = h.hw.mapBuffer(2)
        st.page = targetPage
        st.pageTarget = targetPage

        fillRect(bg2, 5 * 32 + 8, 0x16, 1, 0)
        fillRect(bg0, 8, 0x16, 0x1F, 0)
        st.weaponIconCache.fill(0xFF)
        ItemIcon.resetIconGraphics(h.drawnIconLookupTable, h.iconGfxIdLookupTable)
        h.pages.sub8090238(st.sortKey)

        for (row in 0 until st.sortedUnitCount) {
            h.pages.putRow(proc, row, st.bg0ScratchTm, targetPage, putName = false)
        }
        h.pages.drawColumnNames(st.bg2ScratchTm, targetPage)
        h.pages.sub8092298(st.maxPages, targetPage, drawColumnNames = false)
    }

    private fun slideInPage(h: Harness, bg0Scratch: ShortArray, bg2Scratch: ShortArray) {
        val bg0 = h.hw.mapBuffer(0)
        val bg2 = h.hw.mapBuffer(2)
        for (i in 0 until 20) {
            val srcCol = i + 8
            for (r in 0 until 12) {
                bg0[8 + r * 32 + i] = bg0Scratch[r * 32 + srcCol]
            }
            for (r in 0 until 2) {
                bg2[0xA8 + r * 32 + i] = bg2Scratch[r * 32 + srcCol]
            }
        }
    }

    private fun fillRect(tm: ShortArray, at: Int, w: Int, h: Int, value: Int) {
        val shortVal = value.toShort()
        for (row in 0..h) {
            val start = at + row * 32
            tm.fill(shortVal, start, start + w + 1)
        }
    }

    private fun assertTilemapMatches(
        ewram: ByteArray,
        addr: Int,
        actual: ShortArray,
        label: String,
    ) {
        assertTilemapRowsMatch(ewram, addr, actual, rows = 32, label = label)
    }

    private fun assertTilemapRowsMatch(
        ewram: ByteArray,
        addr: Int,
        actual: ShortArray,
        rows: Int,
        label: String,
    ) {
        val base = addr - EWRAM_BASE
        for (row in 0 until rows) {
            for (col in 0 until 32) {
                val idx = row * 32 + col
                assertEquals(
                    u16(ewram, base + idx * 2),
                    actual[idx].toInt() and 0xFFFF,
                    "$label ($col,$row)",
                )
            }
        }
    }

    private fun assertWeaponCacheMatches(
        ewram: ByteArray,
        actual: IntArray,
        label: String,
    ) {
        val base = G_UNKNOWN_0200F15C - EWRAM_BASE
        for (i in 0 until UnitListState.WEAPON_ICON_CACHE_SIZE) {
            assertEquals(u32(ewram, base + i * 4), actual[i], "$label[$i]")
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

    private fun unitPtrToId(ptr: Int): Int = when (ptr) {
        ADDR_UNIT_SETH -> 1
        ADDR_UNIT_EIRIKA -> 2
        else -> error("unexpected unit ptr 0x${ptr.toString(16)}")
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

        val drawnIconLookupTable = ByteArray(
            ItemIcon.MAX_ICON_COUNT * ItemIcon.ICON_ENTRY_SIZE,
        )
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
        val unitLoader = UnitLoader(units, rom, { 0 }, RngService(), { false })
        val items = ItemInfo(rom)
        val battle = BmBattle(rom, units, unitLoader, playSt, bmSt) { y, x ->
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
        val pages: UnitListPages
        val sort: UnitListSort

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
            pages = UnitListPages(
                rom = rom,
                hardware = hw,
                units = units,
                unitLoader = unitLoader,
                battle = battle,
                text = text,
                messages = messages,
                state = unitList.state,
                items = items,
                drawnIconLookupTable = drawnIconLookupTable,
                iconGfxIdLookupTable = iconGfxIdLookupTable,
            )
            sort = UnitListSort(rom, units, battle, unitList.state)

            unitList.hooks.lockGame = { lock++ }
            unitList.hooks.unlockGame = { lock-- }
            unitList.hooks.bMapDispSuspend = { battleMap.bMapDispSuspend() }
            unitList.hooks.bMapDispResume = { battleMap.bMapDispResume() }
            unitList.hooks.canUnitSupportNow = { _, _ -> false }
            unitList.hooks.sortUnitList = { key, order -> sort.sortUnitList(key, order) }
            unitList.hooks.drawSortKeyLabel = { key -> pages.sub8090238(key) }
            unitList.hooks.putRow = { proc, unitNum, tm, page, putName ->
                pages.putRow(proc, unitNum, tm, page, putName)
            }
            unitList.hooks.drawPageHeaders = { maxPages, page, drawHeaders ->
                pages.sub8092298(maxPages, page, drawHeaders)
            }
            unitList.hooks.spriteProcScript = { dummySpriteScript }
            unitList.hooks.startMuralBackground = { parent, _, _ ->
                if (parent != null) {
                    engine.start(dummyMuralScript, parent)
                } else {
                    engine.start(dummyMuralScript, 0)
                }
            }
            unitList.hooks.loopMain = { /* stay idling at label 1 for settled checks */ }

            mapMenu.hooks.battleMapKind = {
                BattleMapKind.getBattleMapKind(playSt.chapterIndex, NoNodes)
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

        fun seedSortedUnits(ew: ByteArray) {
            val st = unitList.state
            val count = u8(ew, G_UNKNOWN_0200F158 - EWRAM_BASE)
            st.sortedUnitCount = count
            for (i in 0 until count) {
                val bufOff = G_SORTED_UNITS_BUF - EWRAM_BASE + i * 12
                val ent = st.sortedUnitsBuf[i]
                ent.unitId = unitPtrToId(u32(ew, bufOff))
                ent.battleAttack = s16(ew, bufOff + 4)
                ent.battleHitRate = s16(ew, bufOff + 6)
                ent.battleAvoidRate = s16(ew, bufOff + 8)
                ent.supportCount = u8(ew, bufOff + 10)
            }
            for (i in 0 until count) {
                val ptr = u32(ew, G_SORTED_UNITS - EWRAM_BASE + i * 4)
                val bufIdx = (ptr - G_SORTED_UNITS_BUF) / 12
                st.sortedUnits[i] = st.sortedUnitsBuf[bufIdx]
            }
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

    private companion object {
        const val SETH = 1
        const val EIRIKA = 2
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
        const val G_BG2_TILEMAP = 0x02023CA8
        const val G_DEFAULT_FONT = 0x02028E58
        const val G_BMST = 0x0202BCB0
        const val G_PLAYST = 0x0202BCF0
        const val G_BM_MAP_UNIT = 0x0202E4D8
        const val G_BM_MAP_TERRAIN = 0x0202E4DC
        const val G_SORTED_UNITS_BUF = 0x0200D3E0
        const val G_SORTED_UNITS = 0x0200D6E0
        const val G_UNKNOWN_0200D7E0 = 0x0200D7E0
        const val G_UNKNOWN_0200DFE0 = 0x0200DFE0
        const val G_UNKNOWN_0200F158 = 0x0200F158
        const val G_UNKNOWN_0200F15C = 0x0200F15C
        const val G_SMS_SYNC_FLAG = 0x0203A4CC
        const val ADDR_UNIT_SETH = 0x0202BE4C
        const val ADDR_UNIT_EIRIKA = 0x0202BE94
        const val CHARACTER_DATA = 0x08803D64
        const val CHARACTER_DATA_SIZE = 0x34
        const val IRON_SWORD = 0x01
        const val SLIM_SWORD = 0x02
        const val US_RESCUING = 1 shl 4

        // `struct Unit` offsets.
        const val UNIT_CHARACTER = 0x00
        const val UNIT_CLASS = 0x04
        const val UNIT_LEVEL = 0x08
        const val UNIT_EXP = 0x09
        const val UNIT_STATE = 0x0C
        const val UNIT_MAX_HP = 0x12
        const val UNIT_CUR_HP = 0x13
        const val UNIT_POW = 0x14
        const val UNIT_SKL = 0x15
        const val UNIT_SPD = 0x16
        const val UNIT_DEF = 0x17
        const val UNIT_RES = 0x18
        const val UNIT_LCK = 0x19
        const val UNIT_CON_BONUS = 0x1A
        const val UNIT_MOV_BONUS = 0x1D
        const val UNIT_ITEMS = 0x1E
        const val UNIT_RANKS = 0x28
        const val UNIT_STATUS = 0x30
        const val UNIT_BARRIER = 0x31

        fun item(id: Int, uses: Int): Int = id or (uses shl 8)

        fun u8(b: ByteArray, off: Int): Int = b[off].toInt() and 0xFF
        fun u16(b: ByteArray, off: Int): Int = u8(b, off) or (u8(b, off + 1) shl 8)
        fun s16(b: ByteArray, off: Int): Int = u16(b, off).toShort().toInt()
        fun u32(b: ByteArray, off: Int): Int = u16(b, off) or (u16(b, off + 2) shl 16)
    }
}
