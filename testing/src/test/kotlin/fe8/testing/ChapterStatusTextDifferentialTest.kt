package fe8.testing

import fe8.game.RomView
import fe8.game.bm.BattleMapNodes
import fe8.game.bm.BmGold
import fe8.game.bm.BmMap
import fe8.game.bm.BmSt
import fe8.game.bm.CamMove
import fe8.game.bm.ChapterData
import fe8.game.bm.PlaySt
import fe8.game.bm.PlayerInterface
import fe8.game.bm.UnitLoader
import fe8.game.bm.UnitSprites
import fe8.game.bm.UnitTable
import fe8.game.chapterstatus.ChapterStatusProcState
import fe8.game.chapterstatus.ChapterStatusScreen
import fe8.game.chapterstatus.ChapterStatusText
import fe8.game.text.Fe8Text
import fe8.game.ui.GreenText
import fe8.game.ui.HelpPromptSprite
import fe8.game.ui.UiFrame
import gba.core.VerifiesPort
import gba.testkit.ReferenceData
import gbafe.core.rng.RngService
import gbafe.proc.ProcEngine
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
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Differential tests for `IS-6b` ([ChapterStatusText], [BmGold], [TextSystem.initTextInitInfo],
 * [TextSystem.drawNumberOrBlank]) against `ram_trace_prologue_status`:
 * - `ChapterStatus_DrawText`, `InitTextInitInfo`, `SplitObjectiveTextOnNewline`,
 *   `DrawChapterStatusStatValues`, `GetPartyGoldAmount` across `call_ChapterStatus_DrawText_1`
 *   (`f1281..1282`, settled `f1305`) and `_2` (`f1886..1887`, settled `f1910`).
 * - `DrawChapterStatusTextForUnit`, `Text_DrawNumberOrBlank`, `UpdateUnitSpritePal` across
 *   Blue Eirika (`f1281`, `f1305`, `f1910`), `RIGHT` toggle to Red O'Neill (`f1310..1325`,
 *   `f1915..1930`), and `LEFT` toggle back to Blue Eirika (`f1330..1345`).
 */
class ChapterStatusTextDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val romFile = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
        "baserom.gba",
    )

    private fun assumeInputs() {
        assumeTrue(ref.available, "mGBA reference data not present (run tools/setup.sh)")
        assumeTrue(romFile.isFile, "ROM not present (run tools/setup.sh)")
    }

    @Test
    @VerifiesPort("ChapterStatus_DrawText", "InitTextInitInfo", "SplitObjectiveTextOnNewline")
    fun `chapterStatusDrawText matches state, chapstattext, StatusScreenSt, tilemaps, and VRAM`() {
        assumeInputs()
        val romBytes = romFile.readBytes()
        verifyDrawTextCall(romBytes, idx = 1, initPriorFrame = 1265, settledFullFrame = 1305)
        verifyDrawTextCall(romBytes, idx = 2, initPriorFrame = 1850, settledFullFrame = 1910)
    }

    private fun verifyDrawTextCall(
        romBytes: ByteArray,
        idx: Int,
        initPriorFrame: Int,
        settledFullFrame: Int,
    ) {
        val h = Harness(ref.run(RUN), romBytes)
        val ewInitEntry = h.run.region("call_ChapterStatus_Init_${idx}_entry", "ewram")
        val iwInitEntry = h.run.region("call_ChapterStatus_Init_${idx}_entry", "iwram")
        val vrPrior = h.run.region("f%05d".format(initPriorFrame), "vram")
        val ewEntry = h.run.region("call_ChapterStatus_DrawText_${idx}_entry", "ewram")
        val iwEntry = h.run.region("call_ChapterStatus_DrawText_${idx}_entry", "iwram")
        val ewExit = h.run.region("call_ChapterStatus_DrawText_${idx}_exit", "ewram")
        val iwExit = h.run.region("call_ChapterStatus_DrawText_${idx}_exit", "iwram")
        val vrSettled = h.run.region("f%05d".format(settledFullFrame), "vram")

        val procAddr = procAddressFromCalls(h.run, "call_ChapterStatus_DrawText_${idx}_entry")
        val procOff = procAddr - EWRAM

        // Run ChapterStatus_Init on the pre-init snapshot so BG0/BG1/BG2/VRAM match entry, then
        // verify ChapterStatus_DrawText through the hooked ChapterStatusScreen.hooks.drawText.
        h.seedFrom(ewInitEntry, iwInitEntry, vrPrior)
        val proc = h.engine.start(h.chapterStatus.script, 3)
        val state = proc.state as ChapterStatusProcState
        h.chapterStatus.init(proc)

        // Verify seeded state agrees with call_ChapterStatus_DrawText_N_entry.
        assertEquals(u8(ewEntry, procOff + CS_UNIT_INDEX), state.unitIndex)
        assertEquals(u8(ewEntry, procOff + CS_NUM_ALLY), state.numAllyUnits)
        assertEquals(u8(ewEntry, procOff + CS_NUM_ENEMY), state.numEnemyUnits)

        // Verify SplitObjectiveTextOnNewline directly on the chapter objective text.
        val objTextId = h.chapterData.statusObjectiveTextId(h.playSt.chapterIndex)
        val objStr = h.messages.getStringFromIndex(objTextId)
        h.text.setTextFont(null)
        assertEquals(-1, h.chapterStatusText.splitObjectiveTextOnNewline(objStr))

        // Dirty numObjectiveTextLines to confirm ChapterStatus_DrawText sets it to 1.
        state.numObjectiveTextLines = 2
        h.hardware.modifiedBgs = 0
        h.chapterStatus.hooks.drawText(proc)

        // Proc state: numObjectiveTextLines = 1.
        assertEquals(1, state.numObjectiveTextLines, "drawText $idx numObjectiveTextLines")
        assertEquals(u8(ewExit, procOff + CS_NUM_OBJ_LINES), state.numObjectiveTextLines)

        // gChapterStatusText[0..1] (16 bytes at 0x02004BAC).
        val chapTextActual = ByteArray(16)
        h.chapterStatus.statusScreenSt.objectiveText[0].serialize(chapTextActual, 0)
        h.chapterStatus.statusScreenSt.objectiveText[1].serialize(chapTextActual, 8)
        assertArrayEquals(
            ewExit.copyOfRange(G_CHAPTER_STATUS_TEXT - EWRAM, G_CHAPTER_STATUS_TEXT - EWRAM + 16),
            chapTextActual,
            "drawText $idx gChapterStatusText[0..1]",
        )

        // gStatusScreenSt (th 8 bytes + font 24 bytes at 0x02004BBC).
        assertStatusScreenStMatches(h, ewExit, "drawText $idx")

        // BG0 and BG1 tilemaps match call_ChapterStatus_DrawText_N_exit.
        assertBgTilemapMatches(h, ewExit, 0, "drawText $idx")
        assertBgTilemapMatches(h, ewExit, 1, "drawText $idx")
        assertTrue((h.hardware.modifiedBgs and 1) != 0, "drawText $idx BG0 sync marked")

        // BLDCNT (0x0844) & BLDALPHA (0x030D) match exit IWRAM.
        assertBlendMatches(h, iwExit, "drawText $idx")

        // Flush BGs and check BG VRAM (text tiles 0x06001000..0x06001800, mini-portrait
        // 0x280..0x28F at 0x5000..0x5200) and OBJ VRAM (0x3C0..0x3DF at 0x17800..0x17C00).
        h.hardware.flushBackgrounds()
        assertArrayEquals(
            vrSettled.copyOfRange(0x1000, 0x1800),
            h.hardware.vram.copyOfRange(0x1000, 0x1800),
            "drawText $idx BG text VRAM 0x1000..0x1800 vs f$settledFullFrame",
        )
        assertArrayEquals(
            vrSettled.copyOfRange(0x5000, 0x5200),
            h.hardware.vram.copyOfRange(0x5000, 0x5200),
            "drawText $idx BG mini-portrait VRAM 0x280..0x28F vs f$settledFullFrame",
        )
        assertArrayEquals(
            vrSettled.copyOfRange(0x17800, 0x17C00),
            h.hardware.vram.copyOfRange(0x17800, 0x17C00),
            "drawText $idx OBJ unit text VRAM 0x3C0..0x3DF vs f$settledFullFrame",
        )
    }

    @Test
    @VerifiesPort("DrawChapterStatusStatValues", "GetPartyGoldAmount")
    fun `drawChapterStatusStatValues and getPartyGoldAmount match BG0 and non-ch5 gold`() {
        assumeInputs()
        val h = Harness(ref.run(RUN), romFile.readBytes())
        val ewExit = h.run.region("call_ChapterStatus_DrawText_1_exit", "ewram")
        val iwExit = h.run.region("call_ChapterStatus_DrawText_1_exit", "iwram")
        h.seedFrom(ewExit, iwExit)

        // Verify GetPartyGoldAmount returns playSt.partyGoldAmount on non-chapter-5 (both 0 and
        // non-zero amounts so a hardcoded-zero regression is caught).
        assertEquals(0, BmGold.getPartyGoldAmount(h.playSt))
        val savedGold = h.playSt.partyGoldAmount
        h.playSt.partyGoldAmount = 5432
        assertEquals(5432, BmGold.getPartyGoldAmount(h.playSt))
        h.playSt.partyGoldAmount = savedGold

        // Pre-dirty the 16x7 stat area (0..15, 14..20) and the turn/gold/LV/HP cells so
        // DrawChapterStatusStatValues must clear and redraw every entry to match ewExit.
        val bg0 = h.hardware.mapBuffer(0)
        for (row in 14..20) {
            for (col in 0..15) {
                bg0[row * 32 + col] = 0x1234.toShort()
            }
        }
        bg0[9 * 32 + 17] = 0
        bg0[9 * 32 + 18] = 0
        bg0[11 * 32 + 17] = 0
        bg0[11 * 32 + 18] = 0
        h.hardware.modifiedBgs = 0

        h.chapterStatusText.drawChapterStatusStatValues()

        assertTrue((h.hardware.modifiedBgs and 1) != 0, "BG0 sync enabled")
        assertBgTilemapMatches(h, ewExit, 0, "statValues")
    }

    @Test
    @VerifiesPort("DrawChapterStatusTextForUnit", "Text_DrawNumberOrBlank", "UpdateUnitSpritePal")
    fun `drawChapterStatusTextForUnit and updateUnitSpritePal match Eirika and O'Neill toggles`() {
        assumeInputs()
        val romBytes = romFile.readBytes()

        // 1) Entry 1: Blue Eirika (f1305) -> RIGHT Red O'Neill (f1325) -> LEFT Blue Eirika (f1345).
        verifyUnitToggle(romBytes, settledFullFrame = 1305, unitId = UNIT_EIRIKA, label = "Eirika f1305")
        verifyUnitToggle(romBytes, settledFullFrame = 1325, unitId = UNIT_ONEILL, label = "O'Neill f1325")
        verifyUnitToggle(romBytes, settledFullFrame = 1345, unitId = UNIT_EIRIKA, label = "Eirika f1345")

        // 2) Entry 2: Blue Eirika (f1910) -> RIGHT Red O'Neill (f1930).
        verifyUnitToggle(romBytes, settledFullFrame = 1910, unitId = UNIT_EIRIKA, label = "Eirika f1910")
        verifyUnitToggle(romBytes, settledFullFrame = 1930, unitId = UNIT_ONEILL, label = "O'Neill f1930")
    }

    private fun verifyUnitToggle(
        romBytes: ByteArray,
        settledFullFrame: Int,
        unitId: Int,
        label: String,
    ) {
        val h = Harness(ref.run(RUN), romBytes)
        val ew = h.run.region("f%05d".format(settledFullFrame), "ewram")
        val iw = h.run.region("f%05d".format(settledFullFrame), "iwram")
        val vr = h.run.region("f%05d".format(settledFullFrame), "vram")
        h.seedFrom(ew, iw, vr)

        // Ensure ChapterStatus_SetupFont has initialized statusScreenSt.font and .th.
        h.chapterStatus.setupFont()

        // Dirty mini-portrait BG0 (25..28, 9..12), OBJ text VRAM (0x17800..0x17C00), OBJ sprite
        // palettes 11..15 (banks 27..31), and LCD blend registers to ensure the call writes them.
        val bg0 = h.hardware.mapBuffer(0)
        for (y in 9..12) {
            for (x in 25..28) {
                bg0[y * 32 + x] = 0x5555.toShort()
            }
        }
        h.hardware.vram.fill(0xAA.toByte(), 0x17800, 0x17C00)
        h.hardware.vram.fill(0xAA.toByte(), 0x5000, 0x5200)
        h.hardware.palette.fill(0x1111.toShort(), 27 * 16, 32 * 16)
        h.hardware.lcd.setBlendConfig(0, 0, 0, 0)
        h.hardware.lcd.setBlendTargetA(0, 0, 0, 0, 0)
        h.hardware.lcd.setBlendTargetB(0, 0, 0, 0, 0)
        h.hardware.modifiedBgs = 0
        h.hardware.modifiedPalette = false

        h.chapterStatusText.drawChapterStatusTextForUnit(unitId)

        // gStatusScreenSt.th and .font match settled dump.
        assertStatusScreenStMatches(h, ew, label)

        // BG0 mini-portrait tiles (25..28, 9..12) and BG0 sync.
        for (y in 9..12) {
            for (x in 25..28) {
                val off = y * 32 + x
                assertEquals(
                    u16(ew, BG0_BUFFER - EWRAM + off * 2),
                    bg0[off].toInt() and 0xFFFF,
                    "$label BG0($x, $y)",
                )
            }
        }
        assertTrue((h.hardware.modifiedBgs and 1) != 0, "$label BG0 sync marked")

        // Mini-portrait BG VRAM 0x280..0x28F (0x5000..0x5200) and palette bank 4.
        assertArrayEquals(
            vr.copyOfRange(0x5000, 0x5200),
            h.hardware.vram.copyOfRange(0x5000, 0x5200),
            "$label BG 0x280..0x28F",
        )
        for (c in 0 until 16) {
            val palIdx = 4 * 16 + c
            assertEquals(
                u16(ew, PALETTE_BUFFER - EWRAM + palIdx * 2),
                h.hardware.palette[palIdx].toInt() and 0xFFFF,
                "$label BG pal 4[$c]",
            )
        }

        // OBJ text strips 0x3C0..0x3DF (0x17800..0x17C00).
        assertArrayEquals(
            vr.copyOfRange(0x17800, 0x17C00),
            h.hardware.vram.copyOfRange(0x17800, 0x17C00),
            "$label OBJ 0x3C0..0x3DF",
        )

        // UpdateUnitSpritePal(false) restored OBJ palettes 11..15 (banks 27..31) and requested sync.
        assertTrue(h.hardware.modifiedPalette, "$label palette sync marked")
        for (bank in 27..31) {
            for (c in 0 until 16) {
                val palIdx = bank * 16 + c
                assertEquals(
                    u16(ew, PALETTE_BUFFER - EWRAM + palIdx * 2),
                    h.hardware.palette[palIdx].toInt() and 0xFFFF,
                    "$label OBJ pal bank $bank[$c]",
                )
            }
        }

        // BLDCNT (0x0844) & BLDALPHA (0x030D).
        assertBlendMatches(h, iw, label)
    }

    private fun assertStatusScreenStMatches(h: Harness, ewram: ByteArray, label: String) {
        val stOff = G_STATUS_SCREEN_ST - EWRAM
        val actual = ByteArray(0x20)
        h.chapterStatus.statusScreenSt.th.serialize(actual, 0)
        h.chapterStatus.statusScreenSt.font.serialize(actual, 8)
        assertArrayEquals(
            ewram.copyOfRange(stOff, stOff + 0x20),
            actual,
            "$label gStatusScreenSt",
        )
    }

    private fun assertBgTilemapMatches(h: Harness, ewram: ByteArray, bg: Int, label: String) {
        val bufOff = BG0_BUFFER - EWRAM + bg * 0x800
        val expected = (0 until 0x400).map { u16(ewram, bufOff + it * 2) }
        val actual = h.hardware.mapBuffer(bg).map { it.toInt() and 0xFFFF }
        assertEquals(expected, actual, "$label BG$bg tilemap")
    }

    private fun assertBlendMatches(h: Harness, iwram: ByteArray, label: String) {
        val lcdOff = LCD_BUFFER - IWRAM
        assertEquals(0x0844, h.hardware.lcd.bldcnt, "$label BLDCNT == 0x0844")
        assertEquals(u16(iwram, lcdOff + 0x3C), h.hardware.lcd.bldcnt, "$label BLDCNT vs IWRAM")
        assertEquals(13, h.hardware.lcd.blendCoeffA, "$label EVA == 13")
        assertEquals(3, h.hardware.lcd.blendCoeffB, "$label EVB == 3")
        assertEquals(u8(iwram, lcdOff + 0x44), h.hardware.lcd.blendCoeffA, "$label EVA vs IWRAM")
        assertEquals(u8(iwram, lcdOff + 0x45), h.hardware.lcd.blendCoeffB, "$label EVB vs IWRAM")
        assertEquals(u8(iwram, lcdOff + 0x46), h.hardware.lcd.blendY, "$label BLDY vs IWRAM")
    }

    private fun procAddressFromCalls(run: ReferenceData.Run, tag: String): Int {
        val callsFile = File(ref.root, "$RUN/calls.txt")
        val row = callsFile.readLines()
            .map { it.trim().split(Regex("\\s+")) }
            .first { it[0] == tag }
        return row[3].toInt(16)
    }

    private class Harness(
        val run: ReferenceData.Run,
        romBytes: ByteArray,
    ) {
        val rom = RomView.ofRom(romBytes)
        val engine = ProcEngine()
        val hardware = BgHardware()
        val oam = OamBuffer()
        val sprites = SpriteLayers()
        val playSt = PlaySt()
        val bmSt = BmSt()
        val units = UnitTable(rom)
        val unitLoader = UnitLoader(units, rom, { 0 }, RngService(), { false })
        val chapterData = ChapterData(rom)
        val unitSprites = UnitSprites(rom, hardware, bmSt)
        val helpPromptSprite = HelpPromptSprite(engine, sprites, hardware, rom)
        val fade = ScreenFade(engine, hardware.lcd)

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
                hardware.vram.fill(0, dest - VRAM_BASE, dest - VRAM_BASE + byteCount)
            }
        }

        val text = TextSystem(romBytes, textHost, Fe8Text.CONFIG)
        val messages: MsgStrings
        val playerInterface: PlayerInterface
        val chapterStatus: ChapterStatusScreen
        val chapterStatusText: ChapterStatusText

        init {
            val root = u32(romBytes, 0x0815D488 - ROM_BASE) - ROM_BASE
            messages = MsgStrings(
                romBytes,
                MsgHuffman(romBytes, 0x0815A72C - ROM_BASE, root),
                0x0815D48C - ROM_BASE,
            )
            playerInterface = PlayerInterface(
                engine = engine,
                bm = bmSt,
                playSt = playSt,
                units = units,
                rom = rom,
                hw = hardware,
                oam = oam,
                text = text,
                messages = messages,
                camMoveScript = CamMove(engine, bmSt).script,
                greenText = GreenText(engine, rom, hardware) { 0 },
            )
            chapterStatus = ChapterStatusScreen(
                engine = engine,
                rom = rom,
                hardware = hardware,
                playSt = playSt,
                units = units,
                text = text,
                fade = fade,
                helpPromptSprite = helpPromptSprite,
                unitSprites = unitSprites,
                battleMapNodes = NoNodes,
            )
            chapterStatusText = ChapterStatusText(
                rom = rom,
                hardware = hardware,
                playSt = playSt,
                units = units,
                unitLoader = unitLoader,
                chapterData = chapterData,
                text = text,
                messages = messages,
                unitSprites = unitSprites,
                battleMapNodes = NoNodes,
                statusScreenSt = chapterStatus.statusScreenSt,
                setupFont = chapterStatus::setupFont,
                putFaceChibi = playerInterface::putFaceChibi,
            )
            chapterStatus.hooks.drawText = chapterStatusText::drawText
        }

        fun seedFrom(ewram: ByteArray, iwram: ByteArray, vram: ByteArray? = null) {
            playSt.decode(ewram, PLAY_ST - EWRAM)
            bmSt.decode(ewram, BM_ST - EWRAM)
            units.loadFrom(ewram)
            for (bg in 0..3) {
                val at = BG0_BUFFER - EWRAM + bg * 0x800
                val buf = hardware.mapBuffer(bg)
                for (i in buf.indices) {
                    buf[i] = u16(ewram, at + 2 * i).toShort()
                }
            }
            for (i in 0 until 0x200) {
                hardware.palette[i] = u16(ewram, PALETTE_BUFFER - EWRAM + 2 * i).toShort()
            }
            hardware.lcd.readFrom(iwram, LCD_BUFFER - IWRAM)
            if (vram != null) {
                vram.copyInto(hardware.vram)
            }
            text.initTextFont(null, TextSystem.VRAM_DEFAULT, TextSystem.CHR_DEFAULT, TextSystem.PAL_DEFAULT)
            text.activeFont.chrCounter = u16(ewram, DEFAULT_FONT - EWRAM + 0x12)
            text.loadSpecialCharList(ewram, SPECIAL_CHAR_LIST - EWRAM)
        }
    }

    private object NoNodes : BattleMapNodes {
        override fun chapterId(node: Int): Int = error("story chapter reads no node")
        override fun isCleared(node: Int): Boolean = error("story chapter reads no node")
        override fun encounters(node: Int): Int = error("story chapter reads no node")
        override fun placementFlag(node: Int): Int = error("story chapter reads no node")
    }

    private companion object {
        const val RUN = "ram_trace_prologue_status"
        const val EWRAM = 0x02000000
        const val IWRAM = 0x03000000
        const val VRAM_BASE = 0x06000000
        const val ROM_BASE = 0x08000000

        const val G_CHAPTER_STATUS_TEXT = 0x02004BAC
        const val G_STATUS_SCREEN_ST = 0x02004BBC
        const val PALETTE_BUFFER = 0x020228A8
        const val BG0_BUFFER = 0x02022CA8
        const val DEFAULT_FONT = 0x02028E58
        const val SPECIAL_CHAR_LIST = 0x02028E78
        const val BM_ST = 0x0202BCB0
        const val PLAY_ST = 0x0202BCF0
        const val LCD_BUFFER = 0x03003080

        const val PAL_TEXT = 0x0859EF00

        const val CS_NUM_OBJ_LINES = 0x2C
        const val CS_UNIT_INDEX = 0x2E
        const val CS_NUM_ALLY = 0x30
        const val CS_NUM_ENEMY = 0x31

        const val UNIT_EIRIKA = 0x02
        const val UNIT_ONEILL = 0x81

        fun u8(b: ByteArray, o: Int) = b[o].toInt() and 0xFF
        fun u16(b: ByteArray, o: Int) = u8(b, o) or (u8(b, o + 1) shl 8)
        fun u32(b: ByteArray, o: Int) = u16(b, o) or (u16(b, o + 2) shl 16)
    }
}
