package fe8.testing

import fe8.game.RomView
import fe8.game.bm.ChapterData
import fe8.game.bm.ChapterMapGfx
import fe8.game.bm.PlaySt
import fe8.game.config.ConfigUiState
import fe8.game.config.OptionsScreen
import fe8.game.text.Fe8Text
import fe8.game.ui.HelpBox
import fe8.game.ui.HelpPromptSprite
import fe8.game.ui.UiFrame
import fe8.game.ui.UiHand
import gba.core.VerifiesPort
import gba.testkit.ReferenceData
import gbafe.input.KeyStatus
import gbafe.proc.ProcEngine
import gbafe.render.BgHardware
import gbafe.render.SpriteLayers
import gbafe.text.MsgHuffman
import gbafe.text.MsgStrings
import gbafe.text.TextHost
import gbafe.text.TextSystem
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Differential tests for `IS-7d` (`WindowColorOptionChangeHandler`, `UnpackUiFrameBuffered`,
 * `EndHelpBox`) against `ram_trace_prologue_options`.
 */
class OptionsWindowColorDifferentialTest {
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
        val sprites = SpriteLayers()
        val hand = UiHand(rom, sprites)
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
        val helpBox = HelpBox(
            engine,
            sprites,
            hw,
            rom,
            text,
            HelpPromptSprite(engine, sprites, hw, rom),
            messages,
        )

        init {
            options.wireSelfCallbacks()
            options.hooks.keys = keys
            options.hooks.startMenuScrollBarExt = { _, _, _, _, _ -> null }
            options.hooks.startMuralBackgroundExt = { _, _, _ -> null }
        }
    }

    private fun createHarness(): Harness {
        assumeTrue(ref.available && romFile.isFile, "ROM / mGBA reference data not present")
        return Harness(ref.run(RUN), romFile.readBytes())
    }

    @Test
    @VerifiesPort("UnpackUiFrameBuffered")
    fun `unpackUiFrameBuffered updates BG palette bank 1 matching windowColor 0, 1, and 2`() {
        val h = createHarness()
        val palBuf = h.run.watch("palbuf")

        val frames = listOf(0 to 1495, 1 to 1510, 2 to 1530)
        for ((color, f) in frames) {
            UiFrame.unpackUiFrameBuffered(h.hw, h.rom, color, -1)
            for (c in 0 until 16) {
                val idx = 16 + c
                assertEquals(
                    palBuf.u16(f, 0x20 + c * 2),
                    h.hw.palette[idx].toInt() and 0xFFFF,
                    "windowColor $color (f$f) pal[$idx]",
                )
            }
        }
    }

    @Test
    @VerifiesPort("WindowColorOptionChangeHandler")
    fun `windowColorOptionChangeHandler steps 0-1-2 and refreshes PLTT bank 1 live`() {
        val h = createHarness()
        val palBuf = h.run.watch("palbuf")
        val proc = h.engine.start(h.options.fieldScript, 3)
        h.engine.run(proc)

        h.playSt.windowColor = 0
        h.uiState.selectedOptionIdx = 12 // GAME_OPTION_WINDOW_COLOR
        UiFrame.unpackUiFrameBuffered(h.hw, h.rom, 0, -1)
        val before = h.hw.palette.copyOfRange(16, 32)

        // Step 0 -> 1.
        h.keys.repeatedKeys = DPAD_RIGHT
        assertFalse(h.options.windowColorOptionChangeHandler(proc))
        assertEquals(1, h.playSt.windowColor)
        for (c in 0 until 16) {
            assertEquals(
                palBuf.u16(1510, 0x20 + c * 2),
                h.hw.palette[16 + c].toInt() and 0xFFFF,
                "after 0->1 pal[1][$c]",
            )
        }
        assertNotEquals(before.toList(), h.hw.palette.copyOfRange(16, 32).toList())

        // Step 1 -> 2.
        h.keys.repeatedKeys = DPAD_RIGHT
        assertFalse(h.options.windowColorOptionChangeHandler(proc))
        assertEquals(2, h.playSt.windowColor)
        for (c in 0 until 16) {
            assertEquals(
                palBuf.u16(1530, 0x20 + c * 2),
                h.hw.palette[16 + c].toInt() and 0xFFFF,
                "after 1->2 pal[1][$c]",
            )
        }
    }

    @Test
    @VerifiesPort("EndHelpBox")
    fun `endHelpBox immediately terminates active gProcScr_HelpBox`() {
        val h = createHarness()
        h.engine.start(h.helpBox.script, 3)
        assertNotNull(h.engine.find(h.helpBox.script), "HelpBox active before EndHelpBox")
        h.helpBox.endHelpBox()
        assertNull(h.engine.find(h.helpBox.script), "HelpBox ended immediately by EndHelpBox")
    }

    private companion object {
        const val RUN = "ram_trace_prologue_options"
        const val DPAD_RIGHT = 0x0010
    }
}
