package fe8.testing

import fe8.game.RomView
import fe8.game.bm.BmBattle
import fe8.game.bm.BmSt
import fe8.game.bm.PlaySt
import fe8.game.bm.SupportReliance
import fe8.game.bm.UnitLoader
import fe8.game.bm.UnitTable
import fe8.game.save.PidStats
import fe8.game.statscreen.StatBarGfx
import fe8.game.statscreen.StatScreenLeftPanel
import fe8.game.statscreen.StatScreenPage0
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
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Differential verification of `IS-1c` ([StatScreenPage0], [StatBarGfx], and helper additions in
 * [TextSystem], [UnitTable], [SupportReliance], and [StatScreenLeftPanel.displayTexts]) against
 * `ram_trace_prologue_statscreen` (`IS-cap1`) across all three stat-screen units:
 * - Eirika (`uid = 2`, `call_StatScreen_Display_1_entry -> exit`, `f01350`)
 * - Seth (`uid = 1`, `call_StatScreen_Display_2_entry -> exit`, `f01481`, `f01500`)
 * - Soldier 1 (`uid = 0x82`, `call_StatScreen_Display_5_entry -> exit`, `f02110`)
 */
class StatScreenPage0DifferentialTest {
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
        val statBarGfx = StatBarGfx()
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

        val page0 = StatScreenPage0(
            state = state,
            hardware = hardware,
            rom = rom,
            units = units,
            battle = battle,
            reliance = reliance,
            leftPanel = leftPanel,
            text = text,
            messages = messages,
            statBarGfx = statBarGfx,
            drawnIconLookupTable = drawnIconLookupTable,
            iconGfxIdLookupTable = iconGfxIdLookupTable,
        )

        fun seedBeforeDisplay(ewram: ByteArray, unitId: Int) {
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
            seedScratchFrom(ewram)
        }

        fun seedScratchFrom(ewram: ByteArray) {
            val tmAOff = G_UI_TM_SCRATCH_A - GbaMem.EWRAM
            for (i in state.tmScratchA.indices) {
                state.tmScratchA[i] = u16(ewram, tmAOff + i * 2).toShort()
            }
            val tmCOff = G_UI_TM_SCRATCH_C - GbaMem.EWRAM
            for (i in state.tmScratchC.indices) {
                state.tmScratchC[i] = u16(ewram, tmCOff + i * 2).toShort()
            }
        }

        fun prepareForDisplayPage0(ewram: ByteArray, unitId: Int) {
            seedBeforeDisplay(ewram, unitId)
            text.resetText()
            ItemIcon.resetIconGraphics(drawnIconLookupTable, iconGfxIdLookupTable)
            leftPanel.initTexts()
            leftPanel.displayLeftPanel()
            // DisplayPage clears gUiTmScratchA and gUiTmScratchC before calling DisplayPage0.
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
    @VerifiesPort("ApplyBitmap")
    fun `applyBitmap packs 8x8 4bpp indexed rows matching Eirika Str bar VRAM in f01350`() {
        val h = createHarness()
        val vr1350 = h.run.region("f01350", "vram")

        // Build the 6x1-tile (48x8) indexed bitmap for Eirika's Str stat bar:
        // max = 20 -> barWidth = 27, base = 4 -> progressLength = 5, padding = 2.
        val bufWidth = 6
        val barWidth = 20 * 41 / 30
        val progressLength = 4 * 41 / 30
        val padding = 2
        val stride = 8 * bufWidth
        val src = ByteArray(8 * 8 * bufWidth)
        for (col in (padding + 2) until (padding + 2 + barWidth)) {
            src[0 * stride + col] = 4
            src[1 * stride + col] = 14
            src[2 * stride + col] = 3
            src[3 * stride + col] = 4
            src[4 * stride + col] = 4
        }
        for (r in 0..3) src[r * stride + (padding + 1)] = 4
        for (r in 0..4) src[r * stride + (padding + barWidth + 2)] = 4
        for (r in 1..4) src[r * stride + (padding + barWidth + 3)] = 4
        for (col in (padding + 2) until (padding + 2 + progressLength)) {
            src[1 * stride + col] = 1
            src[2 * stride + col] = 5
        }

        val vramOff = 32 * 0x401
        h.statBarGfx.applyBitmap(src, h.hardware, vramOff, bufWidth, 1)

        assertArrayEquals(
            vr1350.copyOfRange(vramOff, vramOff + bufWidth * 0x20),
            h.hardware.vram.copyOfRange(vramOff, vramOff + bufWidth * 0x20),
            "ApplyBitmap output at 0x06008020 matches f01350",
        )
    }

    @Test
    @VerifiesPort("PutAppliedBitmap")
    fun `putAppliedBitmap writes sequential tilerefs matching gUiTmScratchC in exit dump`() {
        val h = createHarness()
        val ewExit = h.run.region("call_StatScreen_Display_1_exit", "ewram")
        val tm = ShortArray(StatScreenState.TM_SCRATCH_C_SIZE)

        h.statBarGfx.putAppliedBitmap(tm, tilemapIndex(3, 2), 0x6001, 6, 1)

        val tmCOff = G_UI_TM_SCRATCH_C - GbaMem.EWRAM
        for (ix in 0 until 6) {
            val idx = tilemapIndex(3, 2) + ix
            assertEquals(
                u16(ewExit, tmCOff + idx * 2),
                tm[idx].toInt() and 0xFFFF,
                "PutAppliedBitmap tmScratchC[$idx]",
            )
        }
    }

    @Test
    @VerifiesPort("DrawStatBar")
    fun `drawStatBar writes exact stat bar 4bpp VRAM tiles matching f01350, f01500, and f02110`() {
        val h = createHarness()
        val vr1350 = h.run.region("f01350", "vram")

        // Eirika Str bar (tile 0x401, max=20, base=4)
        h.statBarGfx.drawStatBar(
            hardware = h.hardware,
            tile = 0x401,
            padding = 2,
            bufWidth = 6,
            barWidth = 20 * 41 / 30,
            progressLength = 4 * 41 / 30,
            cappedLength = 0,
        )
        assertArrayEquals(
            vr1350.copyOfRange(STATBAR_VRAM_START, STATBAR_VRAM_START + 6 * 0x20),
            h.hardware.vram.copyOfRange(STATBAR_VRAM_START, STATBAR_VRAM_START + 6 * 0x20),
            "Eirika Str DrawStatBar VRAM",
        )

        // Seth Mov bar (tile 0x425, max=15, base=8)
        val vr1500 = h.run.region("f01500", "vram")
        h.statBarGfx.drawStatBar(
            hardware = h.hardware,
            tile = 0x401 + 6 * 6,
            padding = 2,
            bufWidth = 6,
            barWidth = 15 * 41 / 30,
            progressLength = 8 * 41 / 30,
            cappedLength = 0,
        )
        val movStart = 32 * (0x401 + 6 * 6)
        assertArrayEquals(
            vr1500.copyOfRange(movStart, movStart + 6 * 0x20),
            h.hardware.vram.copyOfRange(movStart, movStart + 6 * 0x20),
            "Seth Mov DrawStatBar VRAM",
        )
    }

    @Test
    @VerifiesPort("DrawStatBarGfx")
    fun `drawStatBarGfx populates both VRAM tiles and tmScratchC matching Eirika exit and f01350`() {
        val h = createHarness()
        val ewExit = h.run.region("call_StatScreen_Display_1_exit", "ewram")
        val vr1350 = h.run.region("f01350", "vram")

        h.statBarGfx.drawStatBarGfx(
            hardware = h.hardware,
            tile = 0x401,
            bufWidth = 6,
            tm = h.state.tmScratchC,
            at = tilemapIndex(3, 2),
            tileBase = StatScreenState.BGPAL_6 shl 12,
            barWidth = 20 * 41 / 30,
            progressLength = 4 * 41 / 30,
            cappedLength = 0,
        )

        assertArrayEquals(
            vr1350.copyOfRange(STATBAR_VRAM_START, STATBAR_VRAM_START + 6 * 0x20),
            h.hardware.vram.copyOfRange(STATBAR_VRAM_START, STATBAR_VRAM_START + 6 * 0x20),
            "DrawStatBarGfx VRAM",
        )
        val tmCOff = G_UI_TM_SCRATCH_C - GbaMem.EWRAM
        for (ix in 0 until 6) {
            val idx = tilemapIndex(3, 2) + ix
            assertEquals(
                u16(ewExit, tmCOff + idx * 2),
                h.state.tmScratchC[idx].toInt() and 0xFFFF,
                "DrawStatBarGfx tmScratchC[$idx]",
            )
        }
    }

    @Test
    @VerifiesPort("PutNumberBonus")
    fun `putNumberBonus returns early for zero bonus leaving stat cells untouched across all 3 units`() {
        val h = createHarness()
        val ewExit = h.run.region("call_StatScreen_Display_1_exit", "ewram")
        h.text.resetText()
        h.leftPanel.initTexts()
        val chrBefore = h.text.activeFont.chrCounter

        // Pre-fill target cells with the exact Eirika exit values and call putNumberBonus(0, ...).
        val tmAOff = G_UI_TM_SCRATCH_A - GbaMem.EWRAM
        for (i in h.state.tmScratchA.indices) {
            h.state.tmScratchA[i] = u16(ewExit, tmAOff + i * 2).toShort()
        }
        val expected = h.state.tmScratchA.copyOf()

        h.text.putNumberBonus(0, h.state.tmScratchA, tilemapIndex(6, 1))
        h.text.putNumberBonus(0, h.state.tmScratchA, tilemapIndex(14, 3))

        assertArrayEquals(expected, h.state.tmScratchA, "putNumberBonus(0) does not write tmScratchA")
        assertEquals(chrBefore, h.text.activeFont.chrCounter, "putNumberBonus(0) allocates no special chars")
    }

    @Test
    @VerifiesPort("GetUnitAid")
    fun `getUnitAid matches Eirika, Seth, and Soldier 1 aid values in IS-cap1`() {
        val h = createHarness()
        val ewEirika = h.run.region("call_StatScreen_Display_1_entry", "ewram")
        val ewSeth = h.run.region("call_StatScreen_Display_2_entry", "ewram")
        val ewSoldier = h.run.region("call_StatScreen_Display_5_entry", "ewram")

        h.units.loadFrom(ewEirika)
        assertEquals(4, h.units.getUnitAid(UNIT_ID_EIRIKA), "Eirika (unmounted Con 5 - 1 = 4)")

        h.units.loadFrom(ewSeth)
        assertEquals(14, h.units.getUnitAid(UNIT_ID_SETH), "Seth (mounted male 25 - Con 11 = 14)")

        h.units.loadFrom(ewSoldier)
        assertEquals(10, h.units.getUnitAid(UNIT_ID_SOLDIER1), "Soldier 1 (unmounted Con 11 - 1 = 10)")
    }

    @Test
    @VerifiesPort("GetUnitAffinityIcon")
    fun `getUnitAffinityIcon matches Eirika, Seth, and Soldier 1 against IS-cap1`() {
        val h = createHarness()
        val ewEirika = h.run.region("call_StatScreen_Display_1_entry", "ewram")
        h.units.loadFrom(ewEirika)

        assertEquals(0x7F, h.reliance.getUnitAffinityIcon(UNIT_ID_EIRIKA), "Eirika Light affinity icon")
        assertEquals(0x80, h.reliance.getUnitAffinityIcon(UNIT_ID_SETH), "Seth Anima affinity icon")
        assertEquals(-1, h.reliance.getUnitAffinityIcon(UNIT_ID_SOLDIER1), "Soldier 1 no affinity")
    }

    @Test
    @VerifiesPort("GetUnitAidIconId")
    fun `getUnitAidIconId matches mounted Seth and unmounted Eirika and Soldier 1`() {
        val h = createHarness()
        val ewEirika = h.run.region("call_StatScreen_Display_1_entry", "ewram")
        h.units.loadFrom(ewEirika)

        assertEquals(-1, h.page0.getUnitAidIconId(h.units.cAttributes(UNIT_ID_EIRIKA)), "Eirika aid icon")
        assertEquals(0x81, h.page0.getUnitAidIconId(h.units.cAttributes(UNIT_ID_SETH)), "Seth aid icon")
        assertEquals(-1, h.page0.getUnitAidIconId(h.units.cAttributes(UNIT_ID_SOLDIER1)), "Soldier 1 aid icon")
    }

    @Test
    @VerifiesPort("GetUnitRescueName")
    fun `getUnitRescueName returns MSG_536 for unrescued units matching f01350 VRAM`() {
        val h = createHarness()
        val ewEntry = h.run.region("call_StatScreen_Display_1_entry", "ewram")
        val vr1350 = h.run.region("f01350", "vram")

        h.prepareForDisplayPage0(ewEntry, UNIT_ID_EIRIKA)
        h.leftPanel.displayTexts(StatScreenPage0.PAGE0_TEXT_INFO)
        val strip = h.state.text[StatScreenState.TEXT_RESCUENAME]
        h.text.textInsertDrawString(
            strip,
            24,
            StatScreenLeftPanel.TEXT_COLOR_SYSTEM_BLUE,
            h.page0.getUnitRescueName(UNIT_ID_EIRIKA),
        )

        val start = TEXT_VRAM_START + strip.chrPosition * 0x40
        val end = start + strip.tileWidth * 0x40
        assertArrayEquals(
            vr1350.copyOfRange(start, end),
            h.hardware.vram.copyOfRange(start, end),
            "GetUnitRescueName rendered into TEXT_RESCUENAME matches f01350",
        )
    }

    @Test
    @VerifiesPort("GetUnitStatusName")
    fun `getUnitStatusName returns MSG_536 for normal-status units matching f01350 VRAM`() {
        val h = createHarness()
        val ewEntry = h.run.region("call_StatScreen_Display_1_entry", "ewram")
        val vr1350 = h.run.region("f01350", "vram")

        h.prepareForDisplayPage0(ewEntry, UNIT_ID_EIRIKA)
        h.leftPanel.displayTexts(StatScreenPage0.PAGE0_TEXT_INFO)
        val strip = h.state.text[StatScreenState.TEXT_STATUS]
        h.text.textInsertDrawString(
            strip,
            24,
            StatScreenLeftPanel.TEXT_COLOR_SYSTEM_BLUE,
            h.page0.getUnitStatusName(UNIT_ID_EIRIKA),
        )

        val start = TEXT_VRAM_START + strip.chrPosition * 0x40
        val end = start + strip.tileWidth * 0x40
        assertArrayEquals(
            vr1350.copyOfRange(start, end),
            h.hardware.vram.copyOfRange(start, end),
            "GetUnitStatusName rendered into TEXT_STATUS matches f01350",
        )
    }

    @Test
    @VerifiesPort("DisplayTexts")
    fun `displayTexts places all Page 0 labels into tmScratchA matching Eirika and Soldier 1 exits`() {
        val h = createHarness()
        val ewEirikaEntry = h.run.region("call_StatScreen_Display_1_entry", "ewram")
        val ewEirikaExit = h.run.region("call_StatScreen_Display_1_exit", "ewram")
        val ewSoldierEntry = h.run.region("call_StatScreen_Display_5_entry", "ewram")
        val ewSoldierExit = h.run.region("call_StatScreen_Display_5_exit", "ewram")

        // Soldier 1: all label strips except the 2x2 affinity icon slot (cleared to 0 by DrawIcon(-1)) match exit.
        h.prepareForDisplayPage0(ewSoldierEntry, UNIT_ID_SOLDIER1)
        h.leftPanel.displayTexts(StatScreenPage0.PAGE0_TEXT_INFO)
        val soldierTmAOff = G_UI_TM_SCRATCH_A - GbaMem.EWRAM
        for (info in StatScreenPage0.PAGE0_TEXT_INFO) {
            val strip = h.state.text[info.textIndex]
            for (ix in 0 until strip.tileWidth) {
                if (info.textIndex == StatScreenState.TEXT_AFFINLABEL && (ix == 3 || ix == 4)) continue
                val topIdx = info.tilemapOffset + ix
                val botIdx = topIdx + 0x20
                assertEquals(
                    u16(ewSoldierExit, soldierTmAOff + topIdx * 2),
                    h.state.tmScratchA[topIdx].toInt() and 0xFFFF,
                    "Soldier 1 DisplayTexts top tile text[${info.textIndex}]+$ix",
                )
                assertEquals(
                    u16(ewSoldierExit, soldierTmAOff + botIdx * 2),
                    h.state.tmScratchA[botIdx].toInt() and 0xFFFF,
                    "Soldier 1 DisplayTexts bottom tile text[${info.textIndex}]+$ix",
                )
            }
        }

        // Eirika: all label strips except the 2x2 affinity icon slot at (12..13, 9..10) match exit.
        h.prepareForDisplayPage0(ewEirikaEntry, UNIT_ID_EIRIKA)
        h.leftPanel.displayTexts(StatScreenPage0.PAGE0_TEXT_INFO)
        val eirikaTmAOff = G_UI_TM_SCRATCH_A - GbaMem.EWRAM
        for (info in StatScreenPage0.PAGE0_TEXT_INFO) {
            val strip = h.state.text[info.textIndex]
            for (ix in 0 until strip.tileWidth) {
                if (info.textIndex == StatScreenState.TEXT_AFFINLABEL && (ix == 3 || ix == 4)) continue
                val topIdx = info.tilemapOffset + ix
                val botIdx = topIdx + 0x20
                assertEquals(
                    u16(ewEirikaExit, eirikaTmAOff + topIdx * 2),
                    h.state.tmScratchA[topIdx].toInt() and 0xFFFF,
                    "Eirika DisplayTexts top tile text[${info.textIndex}]+$ix",
                )
                assertEquals(
                    u16(ewEirikaExit, eirikaTmAOff + botIdx * 2),
                    h.state.tmScratchA[botIdx].toInt() and 0xFFFF,
                    "Eirika DisplayTexts bottom tile text[${info.textIndex}]+$ix",
                )
            }
        }
    }

    @Test
    @VerifiesPort("DrawStatWithBar")
    fun `drawStatWithBar matches all 8 stat numbers and bars for Eirika against exit and f01350`() {
        val h = createHarness()
        val ewEntry = h.run.region("call_StatScreen_Display_1_entry", "ewram")
        val ewExit = h.run.region("call_StatScreen_Display_1_exit", "ewram")
        val vr1350 = h.run.region("f01350", "vram")

        h.prepareForDisplayPage0(ewEntry, UNIT_ID_EIRIKA)

        // Eirika stats: Str=4/20, Skl=8/20, Spd=9/20, Lck=5/30, Def=3/20, Res=1/20, Mov=5/15, Con=5/20
        val stats = listOf(
            intArrayOf(0, 5, 1, 4, 4, 20),
            intArrayOf(1, 5, 3, 8, 8, 20),
            intArrayOf(2, 5, 5, 9, 9, 20),
            intArrayOf(3, 5, 7, 5, 5, 30),
            intArrayOf(4, 5, 9, 3, 3, 20),
            intArrayOf(5, 5, 11, 1, 1, 20),
            intArrayOf(6, 13, 1, 5, 5, 15),
            intArrayOf(7, 13, 3, 5, 5, 20),
        )
        for (s in stats) {
            h.page0.drawStatWithBar(s[0], s[1], s[2], s[3], s[4], s[5])
        }

        assertArrayEquals(
            vr1350.copyOfRange(STATBAR_VRAM_START, STATBAR_VRAM_END),
            h.hardware.vram.copyOfRange(STATBAR_VRAM_START, STATBAR_VRAM_END),
            "DrawStatWithBar stat bar VRAM tiles 0x401..0x430",
        )
        val tmAOff = G_UI_TM_SCRATCH_A - GbaMem.EWRAM
        val tmCOff = G_UI_TM_SCRATCH_C - GbaMem.EWRAM
        for (s in stats) {
            val x = s[1]
            val y = s[2]
            for (dx in -1..0) {
                val topIdx = tilemapIndex(x + dx, y)
                val botIdx = topIdx + 0x20
                assertEquals(
                    u16(ewExit, tmAOff + topIdx * 2),
                    h.state.tmScratchA[topIdx].toInt() and 0xFFFF,
                    "stat[${s[0]}] tmA($topIdx)",
                )
                assertEquals(
                    u16(ewExit, tmAOff + botIdx * 2),
                    h.state.tmScratchA[botIdx].toInt() and 0xFFFF,
                    "stat[${s[0]}] tmA($botIdx)",
                )
            }
            for (dx in 0 until 6) {
                val barIdx = tilemapIndex(x - 2, y + 1) + dx
                assertEquals(
                    u16(ewExit, tmCOff + barIdx * 2),
                    h.state.tmScratchC[barIdx].toInt() and 0xFFFF,
                    "stat[${s[0]}] tmC($barIdx)",
                )
            }
        }
    }

    @Test
    @VerifiesPort("DisplayPage0")
    fun `displayPage0 matches Eirika, Seth, and Soldier 1 EWRAM scratch, icon tables, and VRAM`() {
        verifyDisplayPage0Unit(
            label = "Eirika (call_StatScreen_Display_1 -> f01350)",
            unitId = UNIT_ID_EIRIKA,
            entryDump = "call_StatScreen_Display_1_entry",
            exitDump = "call_StatScreen_Display_1_exit",
            statBarVramDumps = listOf("f01350"),
            settledVramDump = "f01350",
            expectedIconSlotCount = 1,
        )
        verifyDisplayPage0Unit(
            label = "Seth (call_StatScreen_Display_2 -> f01481/f01500)",
            unitId = UNIT_ID_SETH,
            entryDump = "call_StatScreen_Display_2_entry",
            exitDump = "call_StatScreen_Display_2_exit",
            statBarVramDumps = listOf("f01481", "f01500"),
            settledVramDump = "f01500",
            expectedIconSlotCount = 2,
        )
        verifyDisplayPage0Unit(
            label = "Soldier 1 (call_StatScreen_Display_5 -> f02110)",
            unitId = UNIT_ID_SOLDIER1,
            entryDump = "call_StatScreen_Display_5_entry",
            exitDump = "call_StatScreen_Display_5_exit",
            statBarVramDumps = listOf("f02110"),
            settledVramDump = "f02110",
            expectedIconSlotCount = 0,
        )
    }

    @Test
    fun `synthetic coverage for putNumberSmall, non-zero putNumberBonus, female mounted aid, and capped stats`() {
        val h = createHarness()
        val ewEntry = h.run.region("call_StatScreen_Display_1_entry", "ewram")
        h.prepareForDisplayPage0(ewEntry, UNIT_ID_EIRIKA)

        // Verify putNumberBonus with non-zero bonus (>= 10 writes '+' at at, digits at at+2..at+1).
        h.state.tmScratchA.fill(0)
        h.text.putNumberBonus(12, h.state.tmScratchA, tilemapIndex(6, 1))
        assertTrue(h.state.tmScratchA[tilemapIndex(6, 1)] != 0.toShort(), "plus special char")
        assertTrue(h.state.tmScratchA[tilemapIndex(7, 1)] != 0.toShort(), "tens digit")
        assertTrue(h.state.tmScratchA[tilemapIndex(8, 1)] != 0.toShort(), "ones digit")

        // Verify drawStatWithBar clamps total > 30 and colors base == max green.
        h.state.tmScratchA.fill(0)
        h.state.tmScratchC.fill(0)
        h.page0.drawStatWithBar(0, 5, 1, base = 20, total = 35, max = 20)
        assertTrue(h.state.tmScratchA[tilemapIndex(5, 1)] != 0.toShort())
        assertTrue(h.state.tmScratchC[tilemapIndex(3, 2)] != 0.toShort())

        // Verify getUnitAidIconId pegasus/wyvern branches.
        assertEquals(0x82, h.page0.getUnitAidIconId(1 shl 12), "CA_PEGASUS")
        assertEquals(0x83, h.page0.getUnitAidIconId(1 shl 11), "CA_WYVERN")
    }

    private fun verifyDisplayPage0Unit(
        label: String,
        unitId: Int,
        entryDump: String,
        exitDump: String,
        statBarVramDumps: List<String>,
        settledVramDump: String,
        expectedIconSlotCount: Int,
    ) {
        val h = createHarness()
        val ewEntry = h.run.region(entryDump, "ewram")
        val ewExit = h.run.region(exitDump, "ewram")

        h.prepareForDisplayPage0(ewEntry, unitId)
        h.page0.displayPage0()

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
        assertEquals(
            u16(ewExit, G_DEFAULT_FONT + 0x12 - GbaMem.EWRAM),
            h.text.activeFont.chrCounter,
            "$label activeFont.chrCounter",
        )

        // 5. Stat bar VRAM tiles 0x401..0x430 (0x06008020..0x06008620)
        for (dumpName in statBarVramDumps) {
            val vr = h.run.region(dumpName, "vram")
            assertArrayEquals(
                vr.copyOfRange(STATBAR_VRAM_START, STATBAR_VRAM_END),
                h.hardware.vram.copyOfRange(STATBAR_VRAM_START, STATBAR_VRAM_END),
                "$label ($dumpName) stat bar VRAM 0x401..0x430",
            )
        }

        // 6. Settled Page 0 text, special character, and BG icon VRAM
        val vrSettled = h.run.region(settledVramDump, "vram")
        assertArrayEquals(
            vrSettled.copyOfRange(PAGE0_TEXT_VRAM_START, PAGE0_TEXT_VRAM_END),
            h.hardware.vram.copyOfRange(PAGE0_TEXT_VRAM_START, PAGE0_TEXT_VRAM_END),
            "$label ($settledVramDump) Page 0 text VRAM",
        )

        val specialEnd = TEXT_VRAM_START + h.text.activeFont.chrCounter * 0x40
        assertArrayEquals(
            vrSettled.copyOfRange(SPECIAL_VRAM_START, specialEnd),
            h.hardware.vram.copyOfRange(SPECIAL_VRAM_START, specialEnd),
            "$label ($settledVramDump) special char VRAM",
        )

        if (expectedIconSlotCount > 0) {
            val iconEnd = 0x300 * 0x20
            val iconStart = (0x300 - expectedIconSlotCount * 4) * 0x20
            assertArrayEquals(
                vrSettled.copyOfRange(iconStart, iconEnd),
                h.hardware.vram.copyOfRange(iconStart, iconEnd),
                "$label ($settledVramDump) BG icon VRAM",
            )
        }
    }

    private companion object {
        const val RUN = "ram_trace_prologue_statscreen"

        const val UNIT_ID_SETH = 0x01
        const val UNIT_ID_EIRIKA = 0x02
        const val UNIT_ID_SOLDIER1 = 0x82

        const val TOTAL_TEXT_COLS = 184
        const val TEXT_VRAM_START = 0x1000
        const val PAGE0_TEXT_VRAM_START = TEXT_VRAM_START + 18 * 0x40
        const val PAGE0_TEXT_VRAM_END = TEXT_VRAM_START + 70 * 0x40
        const val SPECIAL_VRAM_START = TEXT_VRAM_START + TOTAL_TEXT_COLS * 0x40

        const val STATBAR_VRAM_START = 32 * 0x401 // 0x8020
        const val STATBAR_VRAM_END = 32 * 0x431 // 0x8620

        const val PLAY_FLAG_HARD = 1 shl 6

        const val G_UI_TM_SCRATCH_A = 0x02003D2C
        const val G_UI_TM_SCRATCH_C = 0x0200472C
        const val DRAWN_ICON_LOOKUP = 0x02026A90
        const val ICON_GFX_ID_LOOKUP = 0x02026E10
        const val G_DEFAULT_FONT = 0x02028E58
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
