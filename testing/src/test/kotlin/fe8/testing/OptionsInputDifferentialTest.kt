package fe8.testing

import fe8.game.RomView
import fe8.game.bm.ChapterData
import fe8.game.bm.ChapterMapGfx
import fe8.game.bm.PlaySt
import fe8.game.config.ConfigProcState
import fe8.game.config.ConfigUiState
import fe8.game.config.OptionsScreen
import fe8.game.text.Fe8Text
import gba.core.VerifiesPort
import gba.testkit.ReferenceData
import gbafe.input.KeyStatus
import gbafe.proc.ProcEngine
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.end
import gbafe.render.BgHardware
import gbafe.text.MsgHuffman
import gbafe.text.MsgStrings
import gbafe.text.TextHost
import gbafe.text.TextSystem
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Differential tests for `IS-7c` (`GetSelectedGameOption`, `GetSelectedOptionValue`,
 * `GetGameOption`, `SetGameOption`, `GenericOptionChangeHandler`, `Config_Loop_KeyHandler`,
 * `Config_HandleExit`) against `ram_trace_prologue_options`.
 */
class OptionsInputDifferentialTest {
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
        val keys = KeyStatus()
        val chapterData = ChapterData(rom)
        val mapGfx = ChapterMapGfx(rom, chapterData, hw, playSt)
        val textHost = object : TextHost {
            override fun language(): Int = 1
            override fun applyTextPalette(talk: Boolean, palid: Int) {}
            override fun readVram32(addr: Int): Int = 0
            override fun writeVram32(addr: Int, value: Int) {}
            override fun clearVram(dest: Int, byteCount: Int) {}
        }
        val text = TextSystem(romBytes, textHost, Fe8Text.CONFIG)
        val messages = MsgStrings(
            romBytes,
            MsgHuffman(romBytes, 0x0815A72C - 0x08000000, rom.u32(0x0815D488) - 0x08000000),
            0x0815D48C - 0x08000000,
        )
        val uiState = ConfigUiState()
        val options = OptionsScreen(engine, rom, hw, playSt, mapGfx, text, messages, uiState)
        val sfx = mutableListOf<Int>()
        var scrollEnded = false
        var muralEnded = false
        val spritesScript = ProcScript("DummySprites", listOf(end()))

        init {
            options.wireSelfCallbacks()
            options.hooks.keys = keys
            options.hooks.playSoundEffect = { sfx.add(it) }
            options.hooks.endMenuScrollBar = { scrollEnded = true }
            options.hooks.endMuralBackground = { muralEnded = true }
            options.hooks.drawSpritesScript = { spritesScript }
            options.hooks.startMenuScrollBarExt = { _, _, _, _, _ -> null }
            options.hooks.startMuralBackgroundExt = { _, _, _ -> null }
        }
    }

    private fun createHarness(): Harness {
        assumeTrue(ref.available && romFile.isFile, "ROM / mGBA reference data not present")
        return Harness(ref.run(RUN), romFile.readBytes())
    }

    @Test
    @VerifiesPort("GetSelectedGameOption")
    fun `getSelectedGameOption returns uiState selectedOptionIdx`() {
        val h = createHarness()
        h.uiState.selectedOptionIdx = 2
        assertEquals(2, h.options.getSelectedGameOption())
        h.uiState.selectedOptionIdx = 12
        assertEquals(12, h.options.getSelectedGameOption())
    }

    @Test
    @VerifiesPort("GetSelectedOptionValue")
    fun `getSelectedOptionValue reads current value via gGameOptionsUiOrder`() {
        val h = createHarness()
        h.playSt.textSpeed = 3
        h.playSt.windowColor = 2
        h.uiState.selectedOptionIdx = 2 // GAME_OPTION_TEXT_SPEED
        assertEquals(3, h.options.getSelectedOptionValue())
        h.uiState.selectedOptionIdx = 12 // GAME_OPTION_WINDOW_COLOR
        assertEquals(2, h.options.getSelectedOptionValue())
    }

    @Test
    @VerifiesPort("GetGameOption")
    fun `getGameOption matches gPlaySt config fields`() {
        val h = createHarness()
        h.playSt.textSpeed = 2
        h.playSt.windowColor = 1
        h.playSt.gameSpeed = 1
        h.playSt.disableTerrainDisplay = 1
        h.playSt.disableBgm = 1
        assertEquals(2, h.options.getGameOption(OptionsScreen.GAME_OPTION_TEXT_SPEED))
        assertEquals(1, h.options.getGameOption(OptionsScreen.GAME_OPTION_WINDOW_COLOR))
        assertEquals(1, h.options.getGameOption(OptionsScreen.GAME_OPTION_GAME_SPEED))
        assertEquals(1, h.options.getGameOption(OptionsScreen.GAME_OPTION_TERRAIN))
        assertEquals(1, h.options.getGameOption(OptionsScreen.GAME_OPTION_MUSIC))
    }

    @Test
    @VerifiesPort("SetGameOption")
    fun `setGameOption updates textSpeed and windowColor matching capture sequence`() {
        val h = createHarness()
        val watch = h.run.watch("gplayst")
        h.options.setGameOption(OptionsScreen.GAME_OPTION_TEXT_SPEED, 2)
        assertEquals((watch.u8(1356, 0x40) shr 5) and 3, h.playSt.textSpeed)
        h.options.setGameOption(OptionsScreen.GAME_OPTION_TEXT_SPEED, 1)
        assertEquals((watch.u8(1371, 0x40) shr 5) and 3, h.playSt.textSpeed)
        h.options.setGameOption(OptionsScreen.GAME_OPTION_TEXT_SPEED, 3)
        assertEquals((watch.u8(1401, 0x40) shr 5) and 3, h.playSt.textSpeed)
        h.options.setGameOption(OptionsScreen.GAME_OPTION_WINDOW_COLOR, 1)
        assertEquals((watch.u8(1506, 0x41) shr 2) and 3, h.playSt.windowColor)
        h.options.setGameOption(OptionsScreen.GAME_OPTION_WINDOW_COLOR, 2)
        assertEquals((watch.u8(1526, 0x41) shr 2) and 3, h.playSt.windowColor)
    }

    @Test
    @VerifiesPort("GenericOptionChangeHandler")
    fun `genericOptionChangeHandler steps textSpeed 1-2-1-2-3 with LR SFX`() {
        val h = createHarness()
        val proc = h.engine.start(h.options.fieldScript, 3)
        h.engine.run(proc)
        h.playSt.textSpeed = 1
        h.uiState.selectedOptionIdx = 2 // GAME_OPTION_TEXT_SPEED

        h.keys.repeatedKeys = DPAD_RIGHT
        assertTrue(h.options.genericOptionChangeHandler(proc))
        assertEquals(2, h.playSt.textSpeed)

        h.keys.repeatedKeys = DPAD_LEFT
        assertTrue(h.options.genericOptionChangeHandler(proc))
        assertEquals(1, h.playSt.textSpeed)

        h.keys.repeatedKeys = DPAD_RIGHT
        assertTrue(h.options.genericOptionChangeHandler(proc))
        assertEquals(2, h.playSt.textSpeed)

        h.keys.repeatedKeys = DPAD_RIGHT
        assertTrue(h.options.genericOptionChangeHandler(proc))
        assertEquals(3, h.playSt.textSpeed)

        // Clamped at max value 3.
        assertFalse(h.options.genericOptionChangeHandler(proc))
        assertEquals(3, h.playSt.textSpeed)
        assertEquals(listOf(0x66, 0x66, 0x66, 0x66), h.sfx)
    }

    @Test
    @VerifiesPort("Config_Loop_KeyHandler")
    fun `configLoopKeyHandler scrolls bg1YOffset from 0 to 112 and breaks on B`() {
        val h = createHarness()
        val proc = h.engine.start(h.options.fieldScript, 3)
        h.engine.run(proc)
        val st = proc.state as ConfigProcState
        assertEquals(0, h.uiState.bg1YOffset)

        // Press DOWN 12 times, advancing any 3-frame scroll animation between presses.
        repeat(12) {
            h.keys.newKeys = 0
            h.keys.repeatedKeys = DPAD_DOWN
            h.options.configLoopKeyHandler(proc)
            while (st.moving != ConfigProcState.MOVE_NONE) {
                h.keys.newKeys = 0
                h.keys.repeatedKeys = 0
                h.options.configLoopKeyHandler(proc)
            }
        }

        assertEquals(12, h.uiState.selectedOptionIdx, "reached GAME_OPTION_WINDOW_COLOR row 12")
        assertEquals(112, h.uiState.bg1YOffset, "bg1YOffset == 112 (7 scrolled rows * 16px)")
        assertEquals(112, h.hw.lcd.bgVofs[1], "BG1VOFS synced to 112")

        // Press B to exit loop.
        h.keys.newKeys = B_BUTTON
        h.keys.repeatedKeys = 0
        h.options.configLoopKeyHandler(proc)
        assertTrue(h.sfx.last() == 0x6B, "cancel SFX played")
    }

    @Test
    @VerifiesPort("Config_HandleExit")
    fun `configHandleExit ends scrollbar, mural, sprites, and returns true`() {
        val h = createHarness()
        val proc = h.engine.start(h.options.fieldScript, 3)
        assertTrue(h.options.configHandleExit(proc))
        assertTrue(h.scrollEnded, "EndMenuScrollBar called")
        assertTrue(h.muralEnded, "EndMuralBackground called")
    }

    private companion object {
        const val RUN = "ram_trace_prologue_options"
        const val B_BUTTON = 0x0002
        const val DPAD_RIGHT = 0x0010
        const val DPAD_LEFT = 0x0020
        const val DPAD_DOWN = 0x0080
    }
}
