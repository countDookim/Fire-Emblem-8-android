package fe8.testing

import fe8.game.RomView
import fe8.game.bm.BmSt
import fe8.game.bm.ChapterData
import fe8.game.bm.ChapterMapGfx
import fe8.game.bm.PlaySt
import fe8.game.bm.UnitSprites
import fe8.game.bm.UnitTable
import fe8.game.save.PidStats
import fe8.game.statscreen.StatScreen
import fe8.game.statscreen.StatScreenState
import fe8.game.text.Fe8Text
import fe8.game.ui.HelpBoxInfo
import fe8.game.ui.ItemIcon
import gba.core.VerifiesPort
import gba.testkit.GbaMem
import gba.testkit.ReferenceData
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.block
import gbafe.render.BgHardware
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
import org.junit.jupiter.api.Test

/**
 * Differential tests for `IS-1a` ([StatScreenState] and [StatScreen]) against
 * `ram_trace_prologue_statscreen` (`IS-cap1`), covering both player Eirika
 * (`f1325..1331`, `call_StartStatScreen_1_*`, `r01326`, `r01331`, `f01350`) and enemy
 * Soldier 1 `(8,6)` (`f2085..2091`, `call_StartStatScreen_2_*`, `r02091`, `f02110`):
 * - `SetStatScreenConfig`: `f01320 -> call_StartStatScreen_1_entry` (`sStatScreenInfo.config`).
 * - `StartStatScreen`: `gStatScreen` init, `PidStatsAddStatViewAmt`, `SONG_SE_SYS_WINDOW_SELECT1`,
 *   blocking `gProcScr_StatScreen` launch, and `StatScreen_BlackenScreen` + `BMapDispSuspend`.
 * - `StatScreen_BlackenScreen`: `DISPCNT`, `BLDCNT`, `BLDY`, `gPaletteBuffer[0]`, palette sync.
 * - `StatScreen_InitDisplay`: LCD BG/window/blend registers, `BG1`/`BG2`/`BG3` tilemaps, all
 *   stat-screen palette banks, and flushed BG/OBJ VRAM tiles (`0x220`, `0x580`, `0x10000+0x240`,
 *   `0x440`, `0x60`, `0x400`, legacy frame, and BG1/BG3 tilemaps).
 *
 * `gProcScr_StatScreen`, `GetLastStatScreenUid`, and `SetLastStatScreenUid` remain
 * `Transcribed` (not tagged `@VerifiesPort`) until `IS-1b..k` exercise full screen lifecycle.
 */
class StatScreenDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val romFile = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
        "baserom.gba",
    )

    private class Harness(
        val run: ReferenceData.Run,
        val names: Map<Int, String>,
        val romBytes: ByteArray,
    ) {
        val rom = RomView.ofRom(romBytes)
        val engine = ProcEngine()
        val hardware = BgHardware()
        val playSt = PlaySt()
        val bmSt = BmSt()
        val units = UnitTable(rom)
        val pidStats = PidStats(rom)
        val chapterData = ChapterData(rom)
        val unitSprites = UnitSprites(rom, hardware, bmSt)
        val chapterMapGfx = ChapterMapGfx(rom, chapterData, hardware, playSt)

        var suspendCalls = 0
        val playedSounds = mutableListOf<Int>()

        private val drawnIconLookupTable = ByteArray(
            ItemIcon.MAX_ICON_COUNT * ItemIcon.ICON_ENTRY_SIZE,
        )
        private val iconGfxIdLookupTable = ByteArray(0x20)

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

        val statScreen = StatScreen(
            engine = engine,
            rom = rom,
            hardware = hardware,
            playSt = playSt,
            units = units,
            pidStats = pidStats,
        ).also { ss ->
            chapterMapGfx.resetText = { text.resetText() }
            chapterMapGfx.loadLegacyUiFrameGraphics = {
                val color = playSt.windowColor
                rom.decompressInto(rom.u32(LEGACY_FRAME_IMAGES + 4 * color), hardware.vram, 0)
                val palAddr = rom.u32(LEGACY_FRAME_PALETTES + 4 * color)
                for (i in 0 until 16) {
                    hardware.palette[16 + i] = rom.u16(palAddr + 2 * i).toShort()
                }
                hardware.enablePaletteSync()
            }
            chapterMapGfx.resetIconGraphics = {
                ItemIcon.resetIconGraphics(drawnIconLookupTable, iconGfxIdLookupTable)
            }
            chapterMapGfx.loadIconPalettes = { palId ->
                ItemIcon.loadIconPalettes(hardware, rom, palId)
            }

            ss.hooks.sub80156D4 = { chapterMapGfx.sub80156D4() }
            ss.hooks.applyUnitSpritePalettes = { unitSprites.applyUnitSpritePalettes() }
            ss.hooks.registerBlankTile = { tile -> hardware.vramFill16(0, tile * 0x20, 0x20) }
            ss.hooks.unpackUiBarPalette = { palId ->
                val bank = if (palId < 0) StatScreenState.BGPAL_6 else palId
                val palAddr = rom.u32(STAT_BAR_PALETTE_LOOKUP + 4 * playSt.windowColor)
                for (i in 0 until 16) {
                    hardware.palette[bank * 16 + i] = rom.u16(palAddr + 2 * i).toShort()
                }
                hardware.enablePaletteSync()
            }
            ss.hooks.clearSlide = {
                hardware.lcd.bgCnt[0] = (hardware.lcd.bgCnt[0] and 3.inv()) or 1
                hardware.lcd.bgCnt[1] = (hardware.lcd.bgCnt[1] and 3.inv()) or 3
                hardware.lcd.bgCnt[2] = (hardware.lcd.bgCnt[2] and 3.inv()) or 2
                hardware.lcd.bgCnt[3] = (hardware.lcd.bgCnt[3] and 3.inv()) or 3
                hardware.lcd.setBlendConfig(0, 0x10, 0, 0)
                ss.state.inTransition = false
            }
            ss.hooks.bMapDispSuspend = { suspendCalls++ }
            ss.hooks.playSoundEffect = { playedSounds.add(it) }
        }

        fun seedFrom(ewram: ByteArray, iwram: ByteArray, vram: ByteArray? = null) {
            playSt.decode(ewram, GPLAYST - GbaMem.EWRAM)
            bmSt.decode(ewram, GBMST - GbaMem.EWRAM)
            units.loadFrom(ewram)
            ewram.copyInto(
                pidStats.data,
                0,
                GPID_STATS_DATA - GbaMem.EWRAM,
                GPID_STATS_DATA - GbaMem.EWRAM + PidStats.SIZE,
            )
            for (c in 0 until 512) {
                hardware.palette[c] = u16(ewram, GPALETTE_BUFFER - GbaMem.EWRAM + c * 2).toShort()
            }
            for (bg in 0..3) {
                val tmOff = BG0_TILEMAP - GbaMem.EWRAM + bg * 0x800
                val buf = hardware.mapBuffer(bg)
                for (i in buf.indices) {
                    buf[i] = u16(ewram, tmOff + i * 2).toShort()
                }
            }
            hardware.lcd.readFrom(iwram, GLCD_CONTROL - GbaMem.IWRAM)
            if (vram != null) {
                vram.copyInto(hardware.vram)
            }
            statScreen.state.info.unk00 = u8(ewram, S_STATSCREEN_INFO - GbaMem.EWRAM)
            statScreen.state.info.unitId = u8(ewram, S_STATSCREEN_INFO - GbaMem.EWRAM + 1)
            statScreen.state.info.config = u16(ewram, S_STATSCREEN_INFO - GbaMem.EWRAM + 2)
        }
    }

    private fun createHarness(): Harness {
        assumeTrue(
            ref.available && romFile.isFile,
            "ROM / mGBA reference data not present (run tools/setup.sh)",
        )
        val names = ProcArrayDump.romNames()
        assumeTrue(names.isNotEmpty(), "decomp nm file not present")
        val run = ref.run(RUN)
        assumeTrue(run.hasWatch("procs"), "$RUN lacks procs watch")
        return Harness(run, names, romFile.readBytes())
    }

    @Test
    @VerifiesPort("SetStatScreenConfig")
    fun `setStatScreenConfig updates sStatScreenInfo config matching f01320 to f1325`() {
        val h = createHarness()
        val ew1320 = h.run.region("f01320", "ewram")
        val ewStart1Entry = h.run.region("call_StartStatScreen_1_entry", "ewram")

        h.statScreen.state.info.config = u16(ew1320, S_STATSCREEN_INFO - GbaMem.EWRAM + 2)
        assertEquals(0, h.statScreen.state.info.config)

        val expectedConfig = u16(ewStart1Entry, S_STATSCREEN_INFO - GbaMem.EWRAM + 2)
        assertEquals(0x1F, expectedConfig)

        h.statScreen.state.setStatScreenConfig(expectedConfig)
        assertEquals(expectedConfig, h.statScreen.state.info.config)

        h.statScreen.state.setStatScreenConfig(0)
        assertEquals(0, h.statScreen.state.info.config)
    }

    @Test
    @VerifiesPort("StartStatScreen")
    fun `startStatScreen matches Eirika and enemy Soldier 1 entries and exits`() {
        val h = createHarness()

        // Case 1: Player Eirika (unitId = 2, charId = 1) at f1325.
        val ew1Entry = h.run.region("call_StartStatScreen_1_entry", "ewram")
        val iw1Entry = h.run.region("call_StartStatScreen_1_entry", "iwram")
        val ew1Exit = h.run.region("call_StartStatScreen_1_exit", "ewram")
        val iw1Exit = h.run.region("call_StartStatScreen_1_exit", "iwram")

        h.seedFrom(ew1Entry, iw1Entry)
        val state = h.statScreen.state
        // Dirty every gStatScreen field before StartStatScreen to prove each one is initialized.
        state.xDispOff = 12
        state.yDispOff = -7
        state.page = 2
        state.unit = 0x82
        state.help = HelpBoxInfo(10, 20, 30)
        state.pageSlideKey = 0x10
        state.inTransition = true

        val parent1 = h.engine.start(ProcScript("gProcScr_PlayerPhase", listOf(block())), 2)
        h.statScreen.startStatScreen(UNIT_ID_EIRIKA, parent1)

        assertStatScreenMatchesEwram(state, UNIT_ID_EIRIKA, ew1Exit)
        assertEquals(
            u8(ew1Exit, GPID_STATS_DATA - GbaMem.EWRAM + 4),
            h.pidStats.statViewAmt(PID_EIRIKA),
            "Eirika statViewAmt incremented",
        )
        assertEquals(
            u16(ew1Exit, GPID_STATS_DATA - GbaMem.EWRAM + 1),
            h.pidStats.favval(PID_EIRIKA),
            "Eirika favval +2",
        )
        assertEquals(listOf(StatScreen.SONG_SE_SYS_WINDOW_SELECT1), h.playedSounds)
        assertEquals(1, h.suspendCalls)
        assertEquals(1, parent1.lockCnt)
        val ssProc1 = h.engine.find(h.statScreen.script)
        assertNotNull(ssProc1)
        assertEquals(3, ssProc1!!.scrCur)
        assertEquals(2, ssProc1.sleepTime)
        assertLcdMatches(h, iw1Exit)

        // Case 2: Enemy Soldier 1 (unitId = 0x82, charId = 130) at f2085.
        val h2 = createHarness()
        val ew2Entry = h2.run.region("call_StartStatScreen_2_entry", "ewram")
        val iw2Entry = h2.run.region("call_StartStatScreen_2_entry", "iwram")
        val ew2Exit = h2.run.region("call_StartStatScreen_2_exit", "ewram")
        val iw2Exit = h2.run.region("call_StartStatScreen_2_exit", "iwram")

        h2.seedFrom(ew2Entry, iw2Entry)
        h2.statScreen.state.xDispOff = -4
        h2.statScreen.state.yDispOff = 9
        h2.statScreen.state.page = 1
        h2.statScreen.state.unit = 1
        h2.statScreen.state.help = HelpBoxInfo(1, 2, 3)
        h2.statScreen.state.pageSlideKey = 0x20
        h2.statScreen.state.inTransition = true

        val pidBefore = h2.pidStats.data.copyOf()
        val parent2 = h2.engine.start(ProcScript("gProcScr_PlayerPhase", listOf(block())), 2)
        h2.statScreen.startStatScreen(UNIT_ID_SOLDIER1, parent2)

        assertStatScreenMatchesEwram(h2.statScreen.state, UNIT_ID_SOLDIER1, ew2Exit)
        assertArrayEquals(pidBefore, h2.pidStats.data, "Enemy unit leaves PidStats untouched")
        assertEquals(listOf(StatScreen.SONG_SE_SYS_WINDOW_SELECT1), h2.playedSounds)
        assertEquals(1, h2.suspendCalls)
        assertEquals(1, parent2.lockCnt)
        val ssProc2 = h2.engine.find(h2.statScreen.script)
        assertNotNull(ssProc2)
        assertEquals(3, ssProc2!!.scrCur)
        assertEquals(2, ssProc2.sleepTime)
        assertLcdMatches(h2, iw2Exit)
    }

    @Test
    @VerifiesPort("StatScreen_BlackenScreen")
    fun `blackenScreen disables display, sets darken blend, and clears backdrop color`() {
        val h = createHarness()
        val ew1Entry = h.run.region("call_StartStatScreen_1_entry", "ewram")
        val iw1Entry = h.run.region("call_StartStatScreen_1_entry", "iwram")
        val ew1Exit = h.run.region("call_StartStatScreen_1_exit", "ewram")
        val iw1Exit = h.run.region("call_StartStatScreen_1_exit", "iwram")

        h.seedFrom(ew1Entry, iw1Entry)
        // Ensure every side effect of blackenScreen is exercised even when entry backdrop is 0.
        h.hardware.palette[0] = 0x7FFF.toShort()
        h.hardware.modifiedPalette = false
        h.hardware.lcd.setBlendBackdropB(1)
        h.hardware.lcd.setBlendTargetA(1, 1, 1, 1, 1)

        h.statScreen.blackenScreen()

        assertEquals(0, h.hardware.palette[0].toInt() and 0xFFFF)
        assertEquals(
            u16(ew1Exit, GPALETTE_BUFFER - GbaMem.EWRAM),
            h.hardware.palette[0].toInt() and 0xFFFF,
        )
        assertTrue(h.hardware.modifiedPalette)
        assertLcdMatches(h, iw1Exit)

        // Also check against r01326 and enemy Soldier 1 entry -> exit.
        val iw1326 = h.run.region("r01326", "iwram")
        assertLcdMatches(h, iw1326)

        val h2 = createHarness()
        val ew2Entry = h2.run.region("call_StartStatScreen_2_entry", "ewram")
        val iw2Entry = h2.run.region("call_StartStatScreen_2_entry", "iwram")
        val iw2Exit = h2.run.region("call_StartStatScreen_2_exit", "iwram")
        h2.seedFrom(ew2Entry, iw2Entry)
        h2.hardware.palette[0] = 0x1234.toShort()
        h2.hardware.modifiedPalette = false
        h2.statScreen.blackenScreen()
        assertEquals(0, h2.hardware.palette[0].toInt() and 0xFFFF)
        assertTrue(h2.hardware.modifiedPalette)
        assertLcdMatches(h2, iw2Exit)
    }

    @Test
    @VerifiesPort("StatScreen_InitDisplay")
    fun `initDisplay matches Eirika and Soldier 1 LCD, tilemaps, palettes, and VRAM`() {
        verifyInitDisplayCase(
            preEwramName = "r01326",
            preIwramName = "r01326",
            preVramName = "f01325",
            postEntryName = "call_StatScreen_Display_1_entry",
            settledRamName = "r01331",
            settledFullName = "f01350",
            preDirtyMu = false,
        )
        verifyInitDisplayCase(
            preEwramName = "call_StartStatScreen_2_exit",
            preIwramName = "call_StartStatScreen_2_exit",
            preVramName = "f02080",
            postEntryName = "call_StatScreen_Display_5_entry",
            settledRamName = "r02091",
            settledFullName = "f02110",
            preDirtyMu = true,
        )
    }

    private fun verifyInitDisplayCase(
        preEwramName: String,
        preIwramName: String,
        preVramName: String,
        postEntryName: String,
        settledRamName: String,
        settledFullName: String,
        preDirtyMu: Boolean,
    ) {
        val h = createHarness()
        val ewPre = h.run.region(preEwramName, "ewram")
        val iwPre = h.run.region(preIwramName, "iwram")
        val vrPre = h.run.region(preVramName, "vram")
        val ewPost = h.run.region(postEntryName, "ewram")
        val iwPost = h.run.region(postEntryName, "iwram")
        val ewSettledRam = h.run.region(settledRamName, "ewram")
        val ewSettled = h.run.region(settledFullName, "ewram")
        val vrSettled = h.run.region(settledFullName, "vram")

        h.seedFrom(ewPre, iwPre, vrPre)
        h.hardware.modifiedBgs = 0
        h.hardware.modifiedPalette = false
        h.statScreen.state.inTransition = true
        val dummyProc = h.engine.start(ProcScript("Dummy", listOf(block())), 3)
        if (preDirtyMu) {
            h.statScreen.state.mu = dummyProc
        }

        h.statScreen.initDisplay(dummyProc)

        // State fields cleared by StatScreen_InitDisplay + ClearSlide.
        assertNull(h.statScreen.state.mu, "$postEntryName mu cleared")
        assertFalse(h.statScreen.state.inTransition, "$postEntryName inTransition cleared")
        assertTrue((h.hardware.modifiedBgs and 0xF) == 0xF, "$postEntryName BG sync bits set")
        assertTrue(h.hardware.modifiedPalette, "$postEntryName palette sync flag set")

        // LCD control registers (DISPCNT, BG0..3CNT, BG offsets, WIN0, WININ/WINOUT, BLDCNT/Y).
        assertLcdMatches(h, iwPost)

        // BG1 (Halo), BG2 (cleared), BG3 (Background) tilemaps match StatScreen_Display entry.
        for (bg in listOf(1, 2, 3)) {
            val tmOff = BG0_TILEMAP - GbaMem.EWRAM + bg * 0x800
            val actual = h.hardware.mapBuffer(bg).map { it.toInt() and 0xFFFF }
            val expected = (0 until 0x400).map { u16(ewPost, tmOff + it * 2) }
            assertEquals(expected, actual, "$postEntryName BG$bg tilemap")
        }

        // BG1 & BG3 are untouched by StatScreen_Display, so they also match settled f01350/f02110.
        for (bg in listOf(1, 3)) {
            val tmOff = BG0_TILEMAP - GbaMem.EWRAM + bg * 0x800
            val actual = h.hardware.mapBuffer(bg).map { it.toInt() and 0xFFFF }
            val expected = (0 until 0x400).map { u16(ewSettled, tmOff + it * 2) }
            assertEquals(expected, actual, "$settledFullName BG$bg tilemap")
        }

        // BG2 outside PutFace80x72 (1..10, 1..9) and TileMap_CopyRect(12..29, 2..19) stays 0.
        val bg2SettledOff = BG0_TILEMAP - GbaMem.EWRAM + 2 * 0x800
        for (row in 0 until 32) {
            for (col in 0 until 32) {
                val inFace = col in 1..10 && row in 1..9
                val inRightPanel = col in 12..29 && row in 2..19
                if (!inFace && !inRightPanel) {
                    val idx = row * 32 + col
                    assertEquals(
                        u16(ewSettled, bg2SettledOff + idx * 2),
                        h.hardware.mapBuffer(2)[idx].toInt() and 0xFFFF,
                        "$settledFullName BG2 untouched ($col,$row)",
                    )
                }
            }
        }
        // Also check BG0..3 map offsets match settled r01331/r02091.
        assertEquals(0x6000, h.hardware.vramTilemapOffsets[0])
        assertEquals(0x6800, h.hardware.vramTilemapOffsets[1])
        assertEquals(0x7000, h.hardware.vramTilemapOffsets[2])
        assertEquals(0x7800, h.hardware.vramTilemapOffsets[3])
        assertEquals(u16(ewSettledRam, BG0_TILEMAP - GbaMem.EWRAM + 0x800 + 12 * 2),
            h.hardware.mapBuffer(1)[12].toInt() and 0xFFFF)

        // Stat-screen palette banks (BG 0, 1, 3, 4..5, 6, 7, 12..15; OBJ 16..17, 19..20, 27..31).
        val checkedBanks = listOf(
            0, 1, 3, 4, 5, 6, 7, 12, 13, 14, 15, 16, 17, 19, 20, 27, 28, 29, 30, 31,
        )
        for (bank in checkedBanks) {
            for (c in 0 until 16) {
                val idx = bank * 16 + c
                assertEquals(
                    u16(ewPost, GPALETTE_BUFFER - GbaMem.EWRAM + idx * 2),
                    h.hardware.palette[idx].toInt() and 0xFFFF,
                    "$postEntryName palette[$idx] (bank $bank)",
                )
            }
        }
        // Verify palette banks not animated by Display/GreenText/PageNumCtrl match f01350/f02110.
        for (bank in listOf(0, 3, 4, 5, 6, 7, 12, 13, 14, 15, 19, 20, 27, 28, 29, 30, 31)) {
            for (c in 0 until 16) {
                val idx = bank * 16 + c
                // idx 14 = GreenText shimmer; idx 318 (0x13*16+14) = PageNumCtrl arrow blink.
                if (idx == 14 || idx == 318) continue
                assertEquals(
                    u16(ewSettled, GPALETTE_BUFFER - GbaMem.EWRAM + idx * 2),
                    h.hardware.palette[idx].toInt() and 0xFFFF,
                    "$settledFullName palette[$idx] (bank $bank)",
                )
            }
        }

        // Flush backgrounds and verify all VRAM tile regions written by StatScreen_InitDisplay.
        h.hardware.flushBackgrounds()

        val vramRanges = listOf(
            0x0000 to 0x0C00, // Legacy UI frame (before EquipmentText)
            0x0C00 to 0x0E00, // Img_StatscreenEquipmentText (0x60 * 0x20)
            0x0E00 to 0x1000, // Legacy UI frame (after EquipmentText)
            0x4400 to 0x5660, // Img_StatscreenHalo (0x220 * 0x20)
            0x6800 to 0x7000, // Flushed BG1 tilemap (Halo)
            0x7800 to 0x8000, // Flushed BG3 tilemap (Background)
            0x8000 to 0x8020, // Blank tile 0x400 (RegisterBlankTile)
            0x8800 to 0x9400, // gUnknown_08A01F24 (0x440 * 0x20)
            0xB000 to 0x10000, // Img_StatscreenBG (0x580 * 0x20)
            0x14800 to 0x158C0, // Img_StatscreenObjs (0x10000 + 0x240 * 0x20)
        )
        for ((start, end) in vramRanges) {
            assertArrayEquals(
                vrSettled.copyOfRange(start, end),
                h.hardware.vram.copyOfRange(start, end),
                "$settledFullName VRAM 0x${start.toString(16)}..0x${end.toString(16)}",
            )
        }
    }

    private fun assertStatScreenMatchesEwram(
        state: StatScreenState,
        expectedUnitId: Int,
        ewram: ByteArray,
    ) {
        val off = G_STATSCREEN - GbaMem.EWRAM
        assertEquals(u8(ewram, off + 0x00), state.page, "gStatScreen.page")
        assertEquals(u16(ewram, off + 0x02), state.pageSlideKey, "gStatScreen.pageSlideKey")
        assertEquals(s16(ewram, off + 0x04), state.xDispOff, "gStatScreen.xDispOff")
        assertEquals(s16(ewram, off + 0x06), state.yDispOff, "gStatScreen.yDispOff")
        assertEquals(u8(ewram, off + 0x08) != 0, state.inTransition, "gStatScreen.inTransition")
        assertEquals(expectedUnitId, state.unit, "gStatScreen.unit")
        assertEquals(0, u32(ewram, off + 0x14), "gStatScreen.help NULL in dump")
        assertNull(state.help, "gStatScreen.help")
    }

    private fun assertLcdMatches(h: Harness, iwram: ByteArray) {
        val lcdOff = GLCD_CONTROL - GbaMem.IWRAM
        val actual = h.hardware.lcd
        assertEquals(u16(iwram, lcdOff + 0x00), actual.dispcnt, "DISPCNT")
        for (bg in 0..3) {
            assertEquals(u16(iwram, lcdOff + 0x0C + 4 * bg), actual.bgCnt[bg], "BG${bg}CNT")
            assertEquals(u16(iwram, lcdOff + 0x1C + 4 * bg), actual.bgHofs[bg], "BG${bg}HOFS")
            assertEquals(u16(iwram, lcdOff + 0x1E + 4 * bg), actual.bgVofs[bg], "BG${bg}VOFS")
            assertEquals(u8(iwram, lcdOff + 0x2C + bg), actual.winH[bg], "winH[$bg]")
            assertEquals(u8(iwram, lcdOff + 0x30 + bg), actual.winV[bg], "winV[$bg]")
        }
        assertEquals(u32(iwram, lcdOff + 0x34), actual.wincnt, "WINCNT")
        assertEquals(u16(iwram, lcdOff + 0x3C), actual.bldcnt, "BLDCNT")
        assertEquals(u8(iwram, lcdOff + 0x44), actual.blendCoeffA, "blendCoeffA")
        assertEquals(u8(iwram, lcdOff + 0x45), actual.blendCoeffB, "blendCoeffB")
        assertEquals(u8(iwram, lcdOff + 0x46), actual.blendY, "blendY")
    }

    private companion object {
        const val RUN = "ram_trace_prologue_statscreen"

        const val UNIT_ID_EIRIKA = 0x02
        const val UNIT_ID_SOLDIER1 = 0x82
        const val PID_EIRIKA = 0x01

        const val G_STATSCREEN = 0x02003BFC
        const val GPALETTE_BUFFER = 0x020228A8
        const val BG0_TILEMAP = 0x02022CA8
        const val GBMST = 0x0202BCB0
        const val GPLAYST = 0x0202BCF0
        const val S_STATSCREEN_INFO = 0x0203E764
        const val GPID_STATS_DATA = 0x0203E894
        const val GLCD_CONTROL = 0x03003080
        const val VRAM_BASE = 0x06000000

        const val PAL_TEXT = 0x0859EF00
        const val LEGACY_FRAME_PALETTES = 0x085B6440
        const val LEGACY_FRAME_IMAGES = 0x085B6460
        const val STAT_BAR_PALETTE_LOOKUP = 0x085B6480

        fun u8(b: ByteArray, o: Int) = b[o].toInt() and 0xFF
        fun u16(b: ByteArray, o: Int) = u8(b, o) or (u8(b, o + 1) shl 8)
        fun s16(b: ByteArray, o: Int) = u16(b, o).toShort().toInt()
        fun u32(b: ByteArray, o: Int) = u16(b, o) or (u16(b, o + 2) shl 16)
    }
}
