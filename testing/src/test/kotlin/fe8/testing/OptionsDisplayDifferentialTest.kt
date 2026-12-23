package fe8.testing

import fe8.game.RomView
import fe8.game.bm.ChapterData
import fe8.game.bm.ChapterMapGfx
import fe8.game.bm.MapMenu
import fe8.game.bm.PlaySt
import fe8.game.config.ConfigUiState
import fe8.game.config.OptionsScreen
import fe8.game.text.Fe8Text
import fe8.game.ui.GreenText
import fe8.game.ui.Menu
import fe8.game.ui.UiHand
import gba.core.VerifiesPort
import gba.testkit.ReferenceData
import gbafe.core.flags.FlagStore
import gbafe.core.time.GameClock
import gbafe.input.KeyStatus
import gbafe.proc.ProcEngine
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.end
import gbafe.render.BgHardware
import gbafe.render.SpriteLayers
import gbafe.text.MsgHuffman
import gbafe.text.MsgStrings
import gbafe.text.TextHost
import gbafe.text.TextSystem
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Differential tests for `IS-7a` (`MapMenu_OptionsCommand`, `Config_Init`, `DrawGameOptionIcon`,
 * `DrawGameOptionHelpText`, `DrawGameOptionText`, `DrawOptionValueTexts`, `PutGameOptionRow`)
 * against `ram_trace_prologue_options`.
 */
class OptionsDisplayDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val romFile = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
        "baserom.gba",
    )

    private inner class Harness(val run: ReferenceData.Run, romBytes: ByteArray) {
        val rom = RomView.ofRom(romBytes)
        val engine = ProcEngine()
        val hw = BgHardware()
        val playSt = PlaySt()
        val chapterData = ChapterData(rom)
        val keys = KeyStatus()
        val sprites = SpriteLayers()
        val hand = UiHand(rom, sprites)
        val gameClock = GameClock()
        val flags = object : FlagStore {
            override fun checkFlag(id: Int): Boolean = false
            override fun setFlag(id: Int) = Unit
            override fun clearFlag(id: Int) = Unit
        }
        val mapGfx = ChapterMapGfx(rom, chapterData, hw, playSt)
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
        val huffmanRoot = rom.u32(0x0815D488) - 0x08000000
        val messages = MsgStrings(
            romBytes,
            MsgHuffman(romBytes, 0x0815A72C - 0x08000000, huffmanRoot),
            0x0815D48C - 0x08000000,
        )
        val greenText = GreenText(engine, rom, hw, { gameClock.frames.toInt() })
        val uiState = ConfigUiState()
        val options = OptionsScreen(engine, rom, hw, playSt, mapGfx, text, messages, uiState)
        val menu = Menu(
            engine,
            rom,
            hw,
            text,
            messages,
            keys,
            hand,
            greenText,
            ProcScript("CamMove", listOf(end())),
        )
        val mapMenu = MapMenu(engine, rom, playSt, flags, hw, text, messages) {
            error("playerPhaseScript unused")
        }
        var scrollBarStarted = false
        var muralStarted = false
        var spritesStarted = false
        var configStarted = false

        init {
            options.hooks.getGameOption = { opt ->
                when (opt) {
                    4 -> playSt.textSpeed
                    8 -> playSt.windowColor
                    5 -> playSt.gameSpeed
                    1 -> playSt.disableTerrainDisplay
                    2 -> playSt.unitDisplayType
                    14 -> playSt.disableGoalDisplay
                    6 -> playSt.disableBgm
                    7 -> playSt.disableSoundEffects
                    else -> 0
                }
            }
            options.hooks.startMenuScrollBarExt = { _, _, _, _, _ ->
                scrollBarStarted = true
                null
            }
            options.hooks.startMuralBackgroundExt = { _, _, _ ->
                muralStarted = true
                null
            }
            options.hooks.drawSpritesScript = {
                spritesStarted = true
                ProcScript("DummySprites", listOf(end()))
            }
            mapMenu.hooks.startConfigField = { configStarted = true }
            mapMenu.install(menu, rom)
        }
    }

    private fun createHarness(): Harness {
        assumeTrue(ref.available && romFile.isFile, "ROM / mGBA reference data not present")
        return Harness(ref.run(RUN), romFile.readBytes())
    }

    @Test
    @VerifiesPort("MapMenu_OptionsCommand")
    fun `map menu options command starts ProcScr_Config_Field and returns 0x17`() {
        val h = createHarness()
        val ret = h.mapMenu.optionsCommand(Menu.MenuProc(), Menu.MenuItemProc())
        assertEquals(0x17, ret, "MENU_ACT_SKIPCURSOR | MENU_ACT_END | MENU_ACT_SND6A | MENU_ACT_CLEAR")
        assertTrue(h.configStarted, "ProcScr_Config_Field started")
    }

    @Test
    @VerifiesPort("Config_Init")
    fun `config init matches gConfigUiState, registers, palettes, and BG2 frame tilemap`() {
        val h = createHarness()
        val playStWatch = h.run.watch("gplayst")
        val cfg0 = playStWatch.u8(1290, 0x40)
        h.playSt.textSpeed = (cfg0 shr 5) and 3
        h.playSt.windowColor = (playStWatch.u8(1290, 0x41) shr 2) and 3

        val proc = h.engine.start(h.options.fieldScript, 3)
        h.engine.run(proc)
        assertNotNull(proc)
        assertEquals(13, h.uiState.maxOption)
        assertEquals(0, h.uiState.selectedOptionIdx)
        assertEquals(0, h.uiState.headOptionIdx)
        assertEquals(0, h.uiState.bg1YOffset)
        assertTrue(h.scrollBarStarted, "StartMenuScrollBarExt called")
        assertTrue(h.muralStarted, "StartMuralBackgroundExt called")
        assertTrue(h.spritesStarted, "gProcScr_DrawConfigUiSprites started")

        // Verify WIN0/WOUT/BLDCNT/BLDALPHA match gLCDControlBuffer at f01405 (IO WIN* are write-only).
        val iw = h.run.region("f01405", "iwram")
        val lcd = 0x3080 // gLCDControlBuffer at 0x03003080
        assertEquals(u16(iw, lcd + 0x2C), h.hw.lcd.winH[0] or (h.hw.lcd.winH[1] shl 8), "WIN0H")
        assertEquals(u16(iw, lcd + 0x30), h.hw.lcd.winV[0] or (h.hw.lcd.winV[1] shl 8), "WIN0V")
        assertEquals(u16(iw, lcd + 0x34) and 0x1F, h.hw.lcd.wincnt and 0x1F, "WININ")
        assertEquals(u16(iw, lcd + 0x36) and 0x1F, (h.hw.lcd.wincnt ushr 16) and 0x1F, "WINOUT")
        assertEquals(u16(iw, lcd + 0x3C), h.hw.lcd.bldcnt, "BLDCNT")
        assertEquals(u16(iw, lcd + 0x44), h.hw.lcd.blendCoeffA or (h.hw.lcd.blendCoeffB shl 8), "BLDALPHA")

        // Verify BG2 frame tilemap and sprite/icon palette banks 4 & 18.
        val ew = h.run.region("f01405", "ewram")
        val bg2 = h.hw.mapBuffer(2)
        for (i in 0 until 0x400) {
            assertEquals(u16(ew, G_BG2_TM - EWRAM + i * 2), bg2[i].toInt() and 0xFFFF, "BG2[$i]")
        }
        for (bank in intArrayOf(4, 18)) {
            for (c in 0 until 16) {
                val idx = bank * 16 + c
                assertEquals(
                    u16(ew, G_PAL_BUF - EWRAM + idx * 2),
                    h.hw.palette[idx].toInt() and 0xFFFF,
                    "pal[$idx] (bank $bank)",
                )
            }
        }
    }

    @Test
    @VerifiesPort("DrawGameOptionIcon")
    fun `drawGameOptionIcon writes 2x2 tile entries matching BG1 tilemap`() {
        val h = createHarness()
        val ew = h.run.region("f01405", "ewram")
        for (row in 0 until 6) {
            h.options.drawGameOptionIcon(row, 5)
            val y = 0x20 * ((row * 2 + 5) and 0x1F)
            val bg1 = h.hw.mapBuffer(1)
            for (off in intArrayOf(2, 3, 0x22, 0x23)) {
                assertEquals(
                    u16(ew, G_BG1_TM - EWRAM + (y + off) * 2),
                    bg1[y + off].toInt() and 0xFFFF,
                    "row $row BG1[${y + off}]",
                )
            }
        }
    }

    @Test
    @VerifiesPort("DrawGameOptionHelpText")
    fun `drawGameOptionHelpText renders active option help description glyphs into VRAM`() {
        val h = createHarness()
        h.text.resetText()
        h.text.initText(h.uiState.optionHelpText, 22)
        val vramDest =
            (h.text.defaultFont.vramDest - VRAM_BASE) + h.uiState.optionHelpText.chrPosition * 64
        h.uiState.selectedOptionIdx = 0
        h.options.drawGameOptionHelpText()
        val nonZeroBytes = (vramDest until vramDest + 22 * 64).count { h.hw.vram[it] != 0.toByte() }
        assertTrue(nonZeroBytes >= 100, "expected >=100 non-zero help glyph bytes, got $nonZeroBytes")
        val bg0 = h.hw.mapBuffer(0)
        assertTrue((bg0[18 * 0x20 + 4].toInt() and 0xFFFF) != 0, "help text tilemap written at (4,18)")
    }

    @Test
    @VerifiesPort("DrawGameOptionText")
    fun `drawGameOptionText renders option label glyphs into VRAM and BG1`() {
        val h = createHarness()
        h.text.resetText()
        h.text.initText(h.uiState.optionTexts[0], 9)
        val vramDest =
            (h.text.defaultFont.vramDest - VRAM_BASE) + h.uiState.optionTexts[0].chrPosition * 64
        h.options.drawGameOptionText(0, 0, 5)
        val nonZeroBytes = (vramDest until vramDest + 9 * 64).count { h.hw.vram[it] != 0.toByte() }
        assertTrue(nonZeroBytes >= 40, "expected >=40 non-zero label glyph bytes, got $nonZeroBytes")
        val bg1 = h.hw.mapBuffer(1)
        assertTrue((bg1[5 * 0x20 + 4].toInt() and 0xFFFF) != 0, "option label tilemap written at (4,5)")
    }

    @Test
    @VerifiesPort("DrawOptionValueTexts")
    fun `drawOptionValueTexts renders selector value glyphs into VRAM and BG1`() {
        val h = createHarness()
        h.text.resetText()
        h.text.initText(h.uiState.valueTexts[0], 14)
        val vramDest =
            (h.text.defaultFont.vramDest - VRAM_BASE) + h.uiState.valueTexts[0].chrPosition * 64
        h.options.drawOptionValueTexts(0, 0, 5)
        val nonZeroBytes = (vramDest until vramDest + 14 * 64).count { h.hw.vram[it] != 0.toByte() }
        assertTrue(nonZeroBytes >= 40, "expected >=40 non-zero value glyph bytes, got $nonZeroBytes")
        val bg1 = h.hw.mapBuffer(1)
        val x = h.options.selectorXPos(h.options.optionIdAt(0), 0) / 8
        assertTrue((bg1[5 * 0x20 + x].toInt() and 0xFFFF) != 0, "value tilemap written at ($x,5)")
    }

    @Test
    @VerifiesPort("PutGameOptionRow")
    fun `putGameOptionRow clears destination row, draws row 6 icon and text, and clears BG0 strip`() {
        val h = createHarness()
        h.text.resetText()
        for (i in 0..6) {
            h.text.initText(h.uiState.optionTexts[i], 9)
            h.text.initText(h.uiState.valueTexts[i], 14)
        }
        val bg1 = h.hw.mapBuffer(1)
        val bg0 = h.hw.mapBuffer(0)
        val y = (6 * 2 + 5) and 0x1F
        val yTmp = 0x20 * y
        bg1[yTmp + 0x20 + 0x1C] = 0x1234
        bg0[0x62 + 5] = 0x5678

        h.options.putGameOptionRow(6, 0)

        assertEquals(0, bg1[yTmp + 0x20 + 0x1C].toInt() and 0xFFFF, "BG1 cleared before redraw")
        assertEquals(0, bg0[0x62 + 5].toInt() and 0xFFFF, "BG0 strip cleared")
        assertTrue((bg1[yTmp + 2].toInt() and 0xFFFF) != 0, "row 6 icon drawn")
        assertTrue((bg1[yTmp + 4].toInt() and 0xFFFF) != 0, "row 6 label drawn")
    }

    private companion object {
        const val RUN = "ram_trace_prologue_options"
        const val EWRAM = 0x02000000
        const val VRAM_BASE = 0x06000000
        const val PAL_TEXT = 0x0859EF00
        const val G_PAL_BUF = 0x020228A8
        const val G_BG1_TM = 0x020234A8
        const val G_BG2_TM = 0x02023CA8

        fun u8(b: ByteArray, o: Int): Int = b[o].toInt() and 0xFF
        fun u16(b: ByteArray, o: Int): Int = u8(b, o) or (u8(b, o + 1) shl 8)
    }
}
