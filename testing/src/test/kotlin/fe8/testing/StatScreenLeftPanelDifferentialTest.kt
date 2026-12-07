package fe8.testing

import fe8.game.RomView
import fe8.game.bm.BmBattle
import fe8.game.bm.BmSt
import fe8.game.bm.PlaySt
import fe8.game.bm.UnitLoader
import fe8.game.bm.UnitTable
import fe8.game.save.PidStats
import fe8.game.statscreen.StatScreenLeftPanel
import fe8.game.statscreen.StatScreenState
import fe8.game.text.Fe8Text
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
 * Differential tests for `IS-1b` ([StatScreenLeftPanel]) against `ram_trace_prologue_statscreen`
 * (`IS-cap1`), covering Eirika (`r01331 -> r01333`, `f01350`, `f1510`,
 * `call_StatScreen_Display_1`), Seth (`r01480`, `f01481`, `f01500`, `f1540`,
 * `call_StatScreen_Display_2`), and enemy Soldier 1 `(8,6)` (`r02091 -> r02094`, `f02110`,
 * `call_StatScreen_Display_5`):
 * - `InitTexts`: all 35 `gStatScreen.text` strips (`chrPosition`, `tileWidth`, cleared state/VRAM).
 * - `DisplayLeftPanel`: `BG0` tilemap rows `10..17` (cols `0..11`), `CHARANAME`/`CLASSNAME`
 *   VRAM tiles, special character VRAM tiles, and `BmBattle.actor` UI battle stats.
 * - `DisplayBwl`: early returns on first playthrough (Eirika/Seth) and null-stats / non-blue
 *   (Soldier 1) leaving `tmScratchA` row 14 and `gStatScreen.text[STATSCREEN_TEXT_BWL]` untouched.
 *
 * `DisplayTexts` remains `Transcribed` (not tagged `@VerifiesPort`) because its callers
 * (`DisplayPage0/1/2`) belong to `IS-1c/d/e`.
 */
class StatScreenLeftPanelDifferentialTest {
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

        fun seedFrom(ewram: ByteArray, unitId: Int) {
            terrainEwram = ewram
            playSt.decode(ewram, GPLAYST - GbaMem.EWRAM)
            bmSt.decode(ewram, GBMST - GbaMem.EWRAM)
            units.loadFrom(ewram)
            ewram.copyInto(
                pidStats.data,
                0,
                GPID_STATS_DATA - GbaMem.EWRAM,
                GPID_STATS_DATA - GbaMem.EWRAM + PidStats.SIZE,
            )
            state.unit = unitId
            val bg0Off = BG0_TILEMAP - GbaMem.EWRAM
            val bg0 = hardware.mapBuffer(0)
            for (i in bg0.indices) {
                bg0[i] = u16(ewram, bg0Off + i * 2).toShort()
            }
        }
    }

    private fun createHarness(): Harness {
        assumeTrue(
            ref.available && romFile.isFile,
            "ROM / mGBA reference data not present (run tools/setup.sh)",
        )
        val run = ref.run(RUN)
        assumeTrue(run.hasWatch("statscreen"), "$RUN lacks statscreen watch")
        return Harness(run, romFile.readBytes())
    }

    @Test
    @VerifiesPort("InitTexts")
    fun `initTexts configures all 35 text handles and clears VRAM matching r01331 and r02091`() {
        val h = createHarness()
        val ew1331 = h.run.region("r01331", "ewram")
        val ew2091 = h.run.region("r02091", "ewram")
        val watch = h.run.watch("statscreen")
        val watch1331 = watch.step(1331)

        // Dirty VRAM text region and handles first to verify InitTexts resets and zeroes them.
        h.hardware.vram.fill(
            0x5A.toByte(),
            TEXT_VRAM_START,
            TEXT_VRAM_START + TOTAL_TEXT_COLS * 0x40,
        )
        for (strip in h.state.text) {
            strip.chrPosition = 999
            strip.tileWidth = 99
            strip.x = 77
            strip.colorId = 5
            strip.dbEnabled = true
            strip.dbId = 1
            strip.isPrinting = true
        }

        h.text.resetText()
        h.leftPanel.initTexts()

        assertEquals(TOTAL_TEXT_COLS, h.text.activeFont.chrCounter)
        val expectedZero = ByteArray(TOTAL_TEXT_COLS * 0x40)
        assertArrayEquals(
            expectedZero,
            h.hardware.vram.copyOfRange(
                TEXT_VRAM_START,
                TEXT_VRAM_START + TOTAL_TEXT_COLS * 0x40,
            ),
            "InitTexts clears VRAM strips for all 184 columns",
        )

        for (i in 0 until StatScreenState.TEXT_MAX) {
            val strip = h.state.text[i]
            val ewOff = G_STATSCREEN - GbaMem.EWRAM + 0x18 + i * 8
            val wOff = 0x18 + i * 8

            assertEquals(u16(ew1331, ewOff), strip.chrPosition, "r01331 text[$i].chrPosition")
            assertEquals(u8(ew1331, ewOff + 4), strip.tileWidth, "r01331 text[$i].tileWidth")
            assertEquals(u16(watch1331, wOff), strip.chrPosition, "watch@1331 text[$i].chrPosition")
            assertEquals(u8(watch1331, wOff + 4), strip.tileWidth, "watch@1331 text[$i].tileWidth")
            assertEquals(u16(ew2091, ewOff), strip.chrPosition, "r02091 text[$i].chrPosition")
            assertEquals(u8(ew2091, ewOff + 4), strip.tileWidth, "r02091 text[$i].tileWidth")

            assertEquals(0, strip.x, "text[$i].x")
            assertEquals(0, strip.colorId, "text[$i].colorId")
            assertFalse(strip.dbEnabled, "text[$i].dbEnabled")
            assertEquals(0, strip.dbId, "text[$i].dbId")
            assertFalse(strip.isPrinting, "text[$i].isPrinting")
        }
    }

    @Test
    @VerifiesPort("DisplayLeftPanel")
    fun `displayLeftPanel matches Eirika, Seth, and Soldier 1 tilemap, VRAM, and battle stats`() {
        verifyLeftPanelUnit(
            label = "Eirika (f1331->f1333, f01350)",
            unitId = UNIT_ID_EIRIKA,
            entryDump = "call_StatScreen_Display_1_entry",
            exitDump = "call_StatScreen_Display_1_exit",
            settledDump = "f01350",
            watchStep = 1333,
            expectedSpecialCount = 14,
        )
        verifyLeftPanelUnit(
            label = "Seth (f1480->f1481, f01500)",
            unitId = UNIT_ID_SETH,
            entryDump = "call_StatScreen_Display_2_entry",
            exitDump = "call_StatScreen_Display_2_exit",
            settledDump = "f01500",
            watchStep = 1481,
            expectedSpecialCount = 14,
        )
        verifyLeftPanelUnit(
            label = "Soldier 1 (f2091->f2094, f02110)",
            unitId = UNIT_ID_SOLDIER1,
            entryDump = "call_StatScreen_Display_5_entry",
            exitDump = "call_StatScreen_Display_5_exit",
            settledDump = "f02110",
            watchStep = 2094,
            expectedSpecialCount = 14,
        )

        // Also check Eirika reload (f1511) and Seth reload (f1541) watch snapshots match.
        val h = createHarness()
        val watch = h.run.watch("statscreen")
        val w1511 = watch.step(1511)
        val w1541 = watch.step(1541)
        assertEquals(36, u8(w1511, 0x18 + 2), "f1511 Eirika CHARANAME.x")
        assertEquals(19, u8(w1511, 0x18 + 8 + 2), "f1511 Eirika CLASSNAME.x")
        assertEquals(33, u8(w1541, 0x18 + 2), "f1541 Seth CHARANAME.x")
        assertEquals(31, u8(w1541, 0x18 + 8 + 2), "f1541 Seth CLASSNAME.x")
    }

    @Test
    @VerifiesPort("DisplayBwl")
    fun `displayBwl returns early on first playthrough and enemy leaving scratch untouched`() {
        val cases = listOf(
            Triple("Eirika", UNIT_ID_EIRIKA, "call_StatScreen_Display_1_entry" to "f01350"),
            Triple("Seth", UNIT_ID_SETH, "call_StatScreen_Display_2_entry" to "f01500"),
            Triple("Soldier 1", UNIT_ID_SOLDIER1, "call_StatScreen_Display_5_entry" to "f02110"),
        )
        for ((name, unitId, dumps) in cases) {
            val h = createHarness()
            val ewEntry = h.run.region(dumps.first, "ewram")
            val vrSettled = h.run.region(dumps.second, "vram")

            h.seedFrom(ewEntry, unitId)
            h.text.resetText()
            h.leftPanel.initTexts()

            // Fill tmScratchA with a sentinel pattern to prove DisplayBwl writes nothing.
            for (i in h.state.tmScratchA.indices) {
                h.state.tmScratchA[i] = (0x1234 + i).toShort()
            }
            val expectedScratch = h.state.tmScratchA.copyOf()

            h.leftPanel.displayBwl()

            assertArrayEquals(
                expectedScratch,
                h.state.tmScratchA,
                "$name: DisplayBwl leaves tmScratchA (row 14) untouched",
            )
            val bwlStrip = h.state.text[StatScreenState.TEXT_BWL]
            assertEquals(0, bwlStrip.x, "$name: BWL text x untouched")
            assertEquals(0, bwlStrip.colorId, "$name: BWL text colorId untouched")

            val bwlVramStart = TEXT_VRAM_START + bwlStrip.chrPosition * 0x40
            val bwlVramEnd = bwlVramStart + bwlStrip.tileWidth * 0x40
            assertArrayEquals(
                vrSettled.copyOfRange(bwlVramStart, bwlVramEnd),
                h.hardware.vram.copyOfRange(bwlVramStart, bwlVramEnd),
                "$name: BWL VRAM strip remains cleared",
            )
        }
    }

    private fun verifyLeftPanelUnit(
        label: String,
        unitId: Int,
        entryDump: String,
        exitDump: String,
        settledDump: String,
        watchStep: Int,
        expectedSpecialCount: Int,
    ) {
        val h = createHarness()
        val ewEntry = h.run.region(entryDump, "ewram")
        val ewExit = h.run.region(exitDump, "ewram")
        val ewSettled = h.run.region(settledDump, "ewram")
        val vrSettled = h.run.region(settledDump, "vram")
        val watchBytes = h.run.watch("statscreen").step(watchStep)

        h.seedFrom(ewEntry, unitId)
        h.text.resetText()
        h.leftPanel.initTexts()
        h.leftPanel.displayLeftPanel()

        val bg0 = h.hardware.mapBuffer(0)
        // Left panel occupies cols 0..11 across all 32 rows (rows 10..18 populated, others 0).
        val bg0ExitOff = BG0_TILEMAP - GbaMem.EWRAM
        val bg0SettledOff = BG0_TILEMAP - GbaMem.EWRAM
        for (row in 0 until 32) {
            for (col in 0 until 12) {
                val idx = row * 32 + col
                val actual = bg0[idx].toInt() and 0xFFFF
                assertEquals(
                    u16(ewExit, bg0ExitOff + idx * 2),
                    actual,
                    "$label exit BG0($col,$row)",
                )
                assertEquals(
                    u16(ewSettled, bg0SettledOff + idx * 2),
                    actual,
                    "$label settled BG0($col,$row)",
                )
            }
            // BG_Fill(gBG0TilemapBuffer, 0) also zeroes the right half before DisplayPage runs.
            for (col in 12 until 32) {
                val idx = row * 32 + col
                assertEquals(0, bg0[idx].toInt() and 0xFFFF, "$label BG0 cleared($col,$row)")
            }
        }

        // Verify CHARANAME and CLASSNAME text handles against exit dump and watch snapshot.
        for (textIdx in listOf(StatScreenState.TEXT_CHARANAME, StatScreenState.TEXT_CLASSNAME)) {
            val strip = h.state.text[textIdx]
            val ewOff = G_STATSCREEN - GbaMem.EWRAM + 0x18 + textIdx * 8
            val wOff = 0x18 + textIdx * 8
            assertEquals(u8(ewExit, ewOff + 2), strip.x, "$label text[$textIdx].x vs exit")
            assertEquals(u8(ewExit, ewOff + 3), strip.colorId, "$label text[$textIdx].color")
            assertEquals(u8(watchBytes, wOff + 2), strip.x, "$label text[$textIdx].x vs watch")
        }

        // Verify CHARANAME (0x1000..0x11C0) and CLASSNAME (0x11C0..0x13C0) VRAM tiles.
        assertArrayEquals(
            vrSettled.copyOfRange(0x1000, 0x13C0),
            h.hardware.vram.copyOfRange(0x1000, 0x13C0),
            "$label VRAM CHARANAME + CLASSNAME",
        )

        // Verify special character tiles written by DisplayLeftPanel (Lv, E, HP, /, digits/dashes).
        val specialEnd = TEXT_VRAM_START + h.text.activeFont.chrCounter * 0x40
        val leftPanelSpecialCount = countSpecialCharsInLeftPanel(bg0)
        assertTrue(leftPanelSpecialCount in 1..expectedSpecialCount)
        assertEquals(
            TOTAL_TEXT_COLS + leftPanelSpecialCount,
            h.text.activeFont.chrCounter,
            "$label special char column count",
        )
        assertArrayEquals(
            vrSettled.copyOfRange(SPECIAL_VRAM_START, specialEnd),
            h.hardware.vram.copyOfRange(SPECIAL_VRAM_START, specialEnd),
            "$label VRAM left-panel special chars",
        )

        // Verify BattleGenerateUiStats output on BmBattle.actor.
        val baOff = GBATTLE_ACTOR - GbaMem.EWRAM
        val actor = h.battle.actor
        assertEquals(u16(ewExit, baOff + 0x48), actor.weapon, "$label actor.weapon")
        assertEquals(u16(ewExit, baOff + 0x4A), actor.weaponBefore, "$label actor.weaponBefore")
        assertEquals(u8(ewExit, baOff + 0x51), actor.weaponSlotIndex, "$label actor.weaponSlot")
        assertEquals(s16(ewExit, baOff + 0x5A), actor.battleAttack, "$label actor.battleAttack")
        assertEquals(s16(ewExit, baOff + 0x5C), actor.battleDefense, "$label actor.battleDefense")
        assertEquals(s16(ewExit, baOff + 0x5E), actor.battleSpeed, "$label actor.battleSpeed")
        assertEquals(s16(ewExit, baOff + 0x60), actor.battleHitRate, "$label actor.battleHitRate")
        assertEquals(
            s16(ewExit, baOff + 0x62),
            actor.battleAvoidRate,
            "$label actor.battleAvoidRate",
        )
        assertEquals(s16(ewExit, baOff + 0x66), actor.battleCritRate, "$label actor.battleCritRate")
        assertEquals(
            s16(ewExit, baOff + 0x68),
            actor.battleDodgeRate,
            "$label actor.battleDodgeRate",
        )
    }

    private fun countSpecialCharsInLeftPanel(bg0: ShortArray): Int {
        var maxSlot = -1
        for (row in 15..18) {
            for (col in 1..8) {
                val entry = bg0[row * 32 + col].toInt() and 0xFFFF
                if (entry != 0) {
                    val chr = entry and 0x3FF
                    val slot = (chr - TextSystem.CHR_DEFAULT) / 2 - TOTAL_TEXT_COLS
                    if (slot > maxSlot) maxSlot = slot
                }
            }
        }
        return maxSlot + 1
    }

    private companion object {
        const val RUN = "ram_trace_prologue_statscreen"

        const val UNIT_ID_SETH = 0x01
        const val UNIT_ID_EIRIKA = 0x02
        const val UNIT_ID_SOLDIER1 = 0x82

        const val TOTAL_TEXT_COLS = 184
        const val TEXT_VRAM_START = 0x1000
        const val SPECIAL_VRAM_START = TEXT_VRAM_START + TOTAL_TEXT_COLS * 0x40

        const val PLAY_FLAG_HARD = 1 shl 6

        const val G_STATSCREEN = 0x02003BFC
        const val BG0_TILEMAP = 0x02022CA8
        const val GBMST = 0x0202BCB0
        const val GPLAYST = 0x0202BCF0
        const val GBM_MAP_TERRAIN = 0x0202E4DC
        const val GBATTLE_ACTOR = 0x0203A4EC
        const val GPID_STATS_DATA = 0x0203E894
        const val VRAM_BASE = 0x06000000

        const val PAL_TEXT = 0x0859EF00
        const val MSG_HUFFMAN_TREE = 0x0815A72C
        const val MSG_HUFFMAN_ROOT = 0x0815D488
        const val MSG_TABLE = 0x0815D48C

        fun readTerrainAt(ewram: ByteArray, y: Int, x: Int): Int {
            val rowsPtr = u32(ewram, GBM_MAP_TERRAIN - GbaMem.EWRAM)
            val rowPtr = u32(ewram, rowsPtr - GbaMem.EWRAM + 4 * y)
            return u8(ewram, rowPtr - GbaMem.EWRAM + x)
        }

        fun u8(b: ByteArray, o: Int) = b[o].toInt() and 0xFF
        fun u16(b: ByteArray, o: Int) = u8(b, o) or (u8(b, o + 1) shl 8)
        fun s16(b: ByteArray, o: Int) = u16(b, o).toShort().toInt()
        fun u32(b: ByteArray, o: Int) = u16(b, o) or (u16(b, o + 2) shl 16)
    }
}
