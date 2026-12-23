package fe8.testing

import fe8.game.RomView
import fe8.game.bm.ChapterData
import fe8.game.bm.ChapterMapGfx
import fe8.game.bm.PlaySt
import fe8.game.config.ConfigUiState
import fe8.game.config.OptionsScreen
import fe8.game.config.OptionsSprites
import fe8.game.text.Fe8Text
import fe8.game.ui.MenuScrollBar
import fe8.game.ui.MenuScrollBarState
import fe8.game.ui.MuralBackground
import fe8.game.ui.UiHand
import fe8.game.ui.UiVArrow
import gba.core.VerifiesPort
import gba.testkit.ReferenceData
import gbafe.core.time.GameClock
import gbafe.proc.ProcEngine
import gbafe.render.BgHardware
import gbafe.render.OamBuffer
import gbafe.render.SpriteLayers
import gbafe.text.MsgHuffman
import gbafe.text.MsgStrings
import gbafe.text.TextHost
import gbafe.text.TextSystem
import java.io.File
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Differential tests for `IS-7b` (`ConfigSprites_Init`, `DrawConfigUiSprites`,
 * `StartMuralBackgroundExt`, `StartMenuScrollBarExt`, `EndMenuScrollBar`, `MenuScroll_Loop`,
 * `UnpackUiVArrowGfx`, `DisplayFrozenUiHand`) against `ram_trace_prologue_options`.
 */
class OptionsSpritesDifferentialTest {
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
        val oam = OamBuffer()
        val sprites = SpriteLayers()
        val hand = UiHand(rom, sprites)
        val clock = GameClock()
        val mapGfx = ChapterMapGfx(rom, chapterData, hw, playSt)
        val menuScrollBar = MenuScrollBar(engine, rom, hw, sprites)
        val mural = MuralBackground(engine, rom, hw)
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
        val optionsSprites = OptionsSprites(
            rom = rom,
            hardware = hw,
            sprites = sprites,
            uiHand = hand,
            menuScrollBar = menuScrollBar,
            optionsScreen = options,
            uiState = uiState,
            gameClock = clock,
            getGameOption = { opt ->
                when (opt) {
                    4 -> playSt.textSpeed
                    8 -> playSt.windowColor
                    else -> 0
                }
            },
        )
    }

    private fun createHarness(): Harness {
        assumeTrue(ref.available && romFile.isFile, "ROM / mGBA reference data not present")
        return Harness(ref.run(RUN), romFile.readBytes())
    }

    @Test
    @VerifiesPort("UnpackUiVArrowGfx")
    fun `unpackUiVArrowGfx loads spinning arrow tiles and palette bank 19`() {
        val h = createHarness()
        UiVArrow.unpackUiVArrowGfx(h.hw, h.rom, 0x80, 3)

        val vr = h.run.region("f01405", "vram")
        val ew = h.run.region("f01405", "ewram")
        val vramOff = 0x10000 + 0x80 * 32
        assertArrayEquals(
            vr.copyOfRange(vramOff, vramOff + 0x180),
            h.hw.vram.copyOfRange(vramOff, vramOff + 0x180),
            "OBJ VRAM 0x06011000 spinning arrow tiles",
        )
        for (c in 0 until 16) {
            val idx = 19 * 16 + c
            assertEquals(
                u16(ew, G_PAL_BUF - EWRAM + idx * 2),
                h.hw.palette[idx].toInt() and 0xFFFF,
                "pal[$idx] (bank 19)",
            )
        }
    }

    @Test
    @VerifiesPort("ConfigSprites_Init")
    fun `configSpritesInit loads icon palette 18 and vertical arrow graphics`() {
        val h = createHarness()
        h.optionsSprites.configSpritesInit()

        val ew = h.run.region("f01405", "ewram")
        for (c in 0 until 16) {
            val idx = 18 * 16 + c
            assertEquals(
                u16(ew, G_PAL_BUF - EWRAM + idx * 2),
                h.hw.palette[idx].toInt() and 0xFFFF,
                "pal[$idx] (icon bank 18)",
            )
        }
        val vr = h.run.region("f01405", "vram")
        val vramOff = 0x10000 + 0x80 * 32
        assertArrayEquals(
            vr.copyOfRange(vramOff, vramOff + 0x180),
            h.hw.vram.copyOfRange(vramOff, vramOff + 0x180),
            "OBJ VRAM spinning arrow tiles loaded by ConfigSprites_Init",
        )
    }

    @Test
    @VerifiesPort("StartMuralBackgroundExt")
    fun `startMuralBackgroundExt populates BG3 pal banks E-F, tilemap, and starts proc`() {
        val h = createHarness()
        h.hw.setupBackgrounds(
            intArrayOf(
                0x0000, 0x6000, 0,
                0x0000, 0x6800, 0,
                0x0000, 0x7000, 0,
                0x8000, 0x7800, 0,
            ),
        )
        val proc = h.mural.startMuralBackgroundExt(null, a = 18, b = 2, palOffset = 0)
        assertNotNull(proc)
        assertNotNull(h.engine.find(h.mural.script))

        val ew = h.run.region("f01405", "ewram")
        val bg3 = h.hw.mapBuffer(3)
        for (i in 0 until 20 * 0x20) {
            assertEquals(u16(ew, G_BG3_TM - EWRAM + i * 2), bg3[i].toInt() and 0xFFFF, "BG3[$i]")
        }
        for (bank in 0xE..0xF) {
            for (c in 0 until 16) {
                val idx = bank * 16 + c
                assertEquals(
                    u16(ew, G_PAL_BUF - EWRAM + idx * 2),
                    h.hw.palette[idx].toInt() and 0xFFFF,
                    "pal[$idx] (bank 0x${bank.toString(16)})",
                )
            }
        }
    }

    @Test
    @VerifiesPort("StartMenuScrollBarExt")
    fun `startMenuScrollBarExt spawns proc, positions it, and loads tiles and pal 17`() {
        val h = createHarness()
        val proc = h.menuScrollBar.startMenuScrollBarExt(null, 224, 47, 0x390 * 32, 1)
        val st = proc.state as MenuScrollBarState
        assertEquals(224, st.xBase)
        assertEquals(47, st.yBase)
        assertEquals(0x390, st.oam2Chr)
        assertEquals(0x1000, st.oam2Pal)

        val vr = h.run.region("f01405", "vram")
        val vramOff = 0x10000 + 0x390 * 32
        assertArrayEquals(
            vr.copyOfRange(vramOff, vramOff + 0x200),
            h.hw.vram.copyOfRange(vramOff, vramOff + 0x200),
            "OBJ VRAM 0x06017200 scrollbar tiles",
        )
    }

    @Test
    @VerifiesPort("EndMenuScrollBar")
    fun `endMenuScrollBar terminates active ProcScr_menu_scroll`() {
        val h = createHarness()
        h.menuScrollBar.startMenuScrollBarExt(null, 224, 47, 0x390 * 32, 1)
        assertNotNull(h.engine.find(h.menuScrollBar.script))
        h.menuScrollBar.endMenuScrollBar()
        assertNull(h.engine.find(h.menuScrollBar.script))
    }

    @Test
    @VerifiesPort("MenuScroll_Loop")
    fun `menuScrollLoop draws 10-segment scrollbar, decals, thumb, and bottom arrow for 13 rows`() {
        val h = createHarness()
        val proc = h.menuScrollBar.startMenuScrollBarExt(null, 224, 47, 0x390 * 32, 1)
        h.menuScrollBar.updateMenuScrollBarConfig(10, 0, 13, 6)
        h.sprites.clear()
        h.oam.clear(0, OamBuffer.OBJ_COUNT)
        h.oam.hiPut = 0

        h.menuScrollBar.menuScrollLoop(proc)
        h.sprites.pushLayerObjects(4) { entry ->
            h.oam.putHi(entry.oam1, entry.oam0, entry.obj!!.data, entry.oam2)
        }
        // 10 container + 4 full thumb + 1 partial thumb + 1 bottom arrow + 2 decals = 18 entries.
        assertEquals(18 * 4, h.oam.hiPut, "18 scrollbar OAM entries for 13 rows, 6 visible")
        val st = proc.state as MenuScrollBarState
        assertEquals(1, st.topArrowFrameIdx, "topArrowFrameIdx incremented")
        assertEquals(1, st.bottomArrowFrameIdx, "bottomArrowFrameIdx incremented")
    }

    @Test
    @VerifiesPort("DisplayFrozenUiHand")
    fun `displayFrozenUiHand puts static hand on layer 3 offset by -12`() {
        val h = createHarness()
        h.sprites.clear()
        h.oam.clear(0, OamBuffer.OBJ_COUNT)
        h.oam.hiPut = 0

        h.hand.displayFrozenUiHand(16, 40)
        h.sprites.pushLayerObjects(3) { entry ->
            h.oam.putHi(entry.oam1, entry.oam0, entry.obj!!.data, entry.oam2)
        }
        assertEquals(4, h.oam.hiPut, "one OAM entry emitted")
        h.oam.syncHi()
        val a0 = h.oam.oam[0].toInt() and 0xFFFF
        val a1 = h.oam.oam[1].toInt() and 0xFFFF
        // sSprite_Hand has +2 Y baked into its object data (OAM0_Y(2)), so y=40 emits 42.
        assertEquals(42, a0 and 0xFF, "hand Y == 40 + sSprite_Hand Y(+2)")
        assertEquals(4, a1 and 0x1FF, "hand X == 16 - 12 == 4")
    }

    @Test
    @VerifiesPort("DrawConfigUiSprites")
    fun `drawConfigUiSprites emits header, frozen hand, active hand, and updates scrollbar`() {
        val h = createHarness()
        h.menuScrollBar.startMenuScrollBarExt(null, 224, 47, 0x390 * 32, 1)
        h.uiState.maxOption = 13
        h.uiState.selectedOptionIdx = 0
        h.uiState.headOptionIdx = 0
        h.uiState.bg1YOffset = 0
        h.sprites.clear()
        h.oam.clear(0, OamBuffer.OBJ_COUNT)
        h.oam.hiPut = 0

        h.optionsSprites.drawConfigUiSprites()
        val sbSt = h.engine.find(h.menuScrollBar.script)!!.state as MenuScrollBarState
        assertEquals(10, sbSt.numSegments)
        assertEquals(13, sbSt.numTotalRows)
        assertEquals(6, sbSt.numVisibleRows)

        val push: (SpriteLayers.Entry) -> Unit = { entry ->
            h.oam.putHi(entry.oam1, entry.oam0, entry.obj!!.data, entry.oam2)
        }
        // SpriteLayers links layers 0..12 together, so pushing from layer 0 emits header (3) +
        // active hand (1) + frozen hand (1) = 5 OAM entries (20 shorts).
        h.sprites.pushLayerObjects(0, push)
        assertEquals(20, h.oam.hiPut, "header + active hand + frozen hand OAM shorts")
    }

    private companion object {
        const val RUN = "ram_trace_prologue_options"
        const val EWRAM = 0x02000000
        const val G_PAL_BUF = 0x020228A8
        const val G_BG3_TM = 0x020244A8

        fun u8(b: ByteArray, o: Int): Int = b[o].toInt() and 0xFF
        fun u16(b: ByteArray, o: Int): Int = u8(b, o) or (u8(b, o + 1) shl 8)
    }
}
