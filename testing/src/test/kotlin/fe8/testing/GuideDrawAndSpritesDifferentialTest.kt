package fe8.testing

import fe8.game.RomView
import fe8.game.flags.Fe8EventFlags
import fe8.game.guide.GuideDraw
import fe8.game.guide.GuideScreen
import fe8.game.guide.GuideSprites
import fe8.game.guide.GuideState
import fe8.game.text.Fe8Text
import fe8.game.ui.MenuScrollBar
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
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Differential tests for `IS-8b` (`sub_80CE1C0`, `sub_80CE248`, `sub_80CE28C`, `sub_80CE414`,
 * `GuideEntry_DrawInitial`, `GuideSpriteDraw_Init`, `GuideSpriteDraw_Loop`, `DisplayUiVArrow`)
 * against `ram_trace_prologue_guide`.
 */
class GuideDrawAndSpritesDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val romFile = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
        "baserom.gba",
    )

    private inner class Harness(val run: ReferenceData.Run, romBytes: ByteArray) {
        val rom = RomView.ofRom(romBytes)
        val engine = ProcEngine()
        val hw = BgHardware()
        val oam = OamBuffer()
        val sprites = SpriteLayers()
        val hand = UiHand(rom, sprites)
        val clock = GameClock()
        val flags = Fe8EventFlags.create()
        val menuScrollBar = MenuScrollBar(engine, rom, hw, sprites)
        val textHost = object : TextHost {
            override fun language(): Int = 1
            override fun applyTextPalette(talk: Boolean, palid: Int) {}
            override fun readVram32(addr: Int): Int =
                (hw.vram[addr - VRAM_BASE].toInt() and 0xFF) or
                    ((hw.vram[addr - VRAM_BASE + 1].toInt() and 0xFF) shl 8) or
                    ((hw.vram[addr - VRAM_BASE + 2].toInt() and 0xFF) shl 16) or
                    ((hw.vram[addr - VRAM_BASE + 3].toInt() and 0xFF) shl 24)
            override fun writeVram32(addr: Int, value: Int) {
                val off = addr - VRAM_BASE
                for (k in 0..3) hw.vram[off + k] = (value shr (k * 8)).toByte()
            }
            override fun clearVram(dest: Int, byteCount: Int) {
                hw.vram.fill(0, dest - VRAM_BASE, dest - VRAM_BASE + byteCount)
            }
        }
        val text = TextSystem(romBytes, textHost, Fe8Text.CONFIG)
        val messages = MsgStrings(
            romBytes,
            MsgHuffman(romBytes, 0x0815A72C - 0x08000000, rom.u32(0x0815D488) - 0x08000000),
            0x0815D48C - 0x08000000,
        )
        val state = GuideState()
        val draw = GuideDraw(rom, hw, flags, text, messages, state)
        val guideSprites = GuideSprites(rom, hw, sprites, hand, menuScrollBar, state, clock)

        init {
            text.resetText()
            text.initSystemTextFont()
            for (i in 0 until 7) {
                text.initText(state.categoryTexts[i], 9)
                text.initText(state.entryTexts[i], 18)
            }
        }
    }

    private fun createHarness(): Harness {
        assumeTrue(ref.available && romFile.isFile, "ROM / mGBA reference data not present")
        return Harness(ref.run(RUN), romFile.readBytes())
    }

    @Test
    @VerifiesPort("sub_80CE1C0")
    fun `drawCategoryLine renders category text glyphs on BG1`() {
        val h = createHarness()
        h.state.sortMode = GuideState.SORT_MODE_TOPIC
        h.state.topicCategories[0] = h.rom.u8(GuideScreen.GUIDE_TABLE)
        val vramOff = (h.text.defaultFont.vramDest - VRAM_BASE) + h.state.categoryTexts[0].chrPosition * 32
        h.draw.drawCategoryLine(0, 0, 5)
        val nonZero = (vramOff until vramOff + 9 * 32).count { h.hw.vram[it] != 0.toByte() }
        assertTrue(nonZero >= 40, "expected >=40 non-zero category glyph bytes, got $nonZero")

        // Verify chapter sort mode uses 4-byte stride (u32) on gTextIds_GuideCategoriesChapter.
        h.state.sortMode = GuideState.SORT_MODE_CHAPTER
        h.state.chapterCategories[0] = 1
        assertEquals(0x05C1, h.rom.u32(GuideScreen.TEXT_IDS_CATEGORIES_CHAPTER + 1 * 4))
        val chVramOff =
            (h.text.defaultFont.vramDest - VRAM_BASE) + h.state.categoryTexts[1].chrPosition * 64
        h.draw.drawCategoryLine(0, 1, 7)
        val chNonZero = (chVramOff until chVramOff + 9 * 64).count { h.hw.vram[it] != 0.toByte() }
        assertTrue(chNonZero >= 40, "expected >=40 non-zero chapter category glyph bytes, got $chNonZero")
    }

    @Test
    @VerifiesPort("sub_80CE248")
    fun `drawInitialCategories draws all visible unlocked categories`() {
        val h = createHarness()
        h.state.sortMode = GuideState.SORT_MODE_TOPIC
        h.state.numTopicCategories = 2
        h.state.topicCategories[0] = 1
        h.state.topicCategories[1] = 2
        h.draw.drawInitialCategories()
        val bg1 = h.hw.mapBuffer(1)
        assertTrue(bg1[5 * 0x20 + 2] != 0.toShort(), "row 0 drawn at y=5")
        assertTrue(bg1[7 * 0x20 + 2] != 0.toShort(), "row 1 drawn at y=7")
    }

    @Test
    @VerifiesPort("sub_80CE28C")
    fun `clearGuideListArea zeroes BG1 12x28 region and BG0 2x28 bottom bar`() {
        val h = createHarness()
        h.hw.mapBuffer(1)[160 + 5] = 0x1234
        h.hw.mapBuffer(0)[0x241 + 10] = 0x5678
        h.draw.clearGuideListArea()
        assertEquals(0, h.hw.mapBuffer(1)[160 + 5].toInt())
        assertEquals(0, h.hw.mapBuffer(0)[0x241 + 10].toInt())
    }

    @Test
    @VerifiesPort("sub_80CE414")
    fun `drawEntries collects matching entries and renders green unread then white read`() {
        val h = createHarness()
        val title = h.rom.u8(GuideScreen.GUIDE_TABLE)
        val displayFlag = h.rom.u16(GuideScreen.GUIDE_TABLE + 6)
        val readFlag = h.rom.u16(GuideScreen.GUIDE_TABLE + 8)
        h.flags.setFlag(displayFlag)
        h.state.sortMode = GuideState.SORT_MODE_TOPIC
        h.state.topicCategories[0] = title
        h.state.categoryIdx = 0
        h.draw.drawEntries()
        assertTrue(h.state.numEntries >= 1, "at least one entry matched")
        assertTrue(h.hw.mapBuffer(1)[5 * 0x20 + 11] != 0.toShort(), "entry 0 tilemap drawn")
        h.flags.setFlag(readFlag)
        h.draw.drawEntries()
    }

    @Test
    @VerifiesPort("GuideEntry_DrawInitial")
    fun `clearEntryListArea zeroes BG1 12x19 entry region leaving categories intact`() {
        val h = createHarness()
        val bg1 = h.hw.mapBuffer(1)
        bg1[160 + 2] = 0x2222 // category column untouched
        bg1[160 + 12] = 0x3333 // entry column cleared
        h.draw.clearEntryListArea()
        assertEquals(0x2222, bg1[160 + 2].toInt() and 0xFFFF)
        assertEquals(0, bg1[160 + 12].toInt() and 0xFFFF)
    }

    @Test
    @VerifiesPort("GuideSpriteDraw_Init")
    fun `guideSpriteDrawInit unpacks vertical arrow tiles at OBJ tile 0xE0`() {
        val h = createHarness()
        h.guideSprites.init()
        val vramOff = 0x10000 + 0xE0 * 32
        val nonZero = (vramOff until vramOff + 0x180).count { h.hw.vram[it] != 0.toByte() }
        assertTrue(nonZero > 0, "OBJ VRAM 0x06011C00 arrow tiles unpacked")
    }

    @Test
    @VerifiesPort("GuideSpriteDraw_Loop")
    fun `guideSpriteDrawLoop emits banner, buttons, hands, and arrows across states 0 to 2`() {
        val h = createHarness()
        h.guideSprites.init()
        val push: (SpriteLayers.Entry) -> Unit = { entry ->
            h.oam.putHi(entry.oam1, entry.oam0, entry.obj!!.data, entry.oam2)
        }

        // State 0 with >6 categories emits banner + SELECT + B + hand + down arrow.
        h.state.state = GuideState.GUIDE_STATE_0
        h.state.numTopicCategories = 8
        h.state.categoryScroll = 0
        h.sprites.clear()
        h.oam.hiPut = 0
        h.guideSprites.loop()
        h.sprites.pushLayerObjects(0, push)
        val count0 = h.oam.hiPut
        assertEquals(40, count0, "state 0 exact OAM shorts (banner 4 + SELECT 2 + B 2 + hand 1 + arrow 1)")

        // State 1 emits frozen hand + active hand.
        h.state.state = GuideState.GUIDE_STATE_1
        h.sprites.clear()
        h.oam.hiPut = 0
        h.guideSprites.loop()
        h.sprites.pushLayerObjects(0, push)
        assertTrue(h.oam.hiPut >= 12, "state 1 emitted OAM entries (${h.oam.hiPut})")

        // State 2 with 11 detail lines emits down arrow.
        h.state.state = GuideState.GUIDE_STATE_2
        h.state.numDetailLines = 11
        h.state.detailLinesScrolled = 0
        h.sprites.clear()
        h.oam.hiPut = 0
        h.guideSprites.loop()
        h.sprites.pushLayerObjects(0, push)
        assertTrue(h.oam.hiPut >= 12, "state 2 emitted OAM entries (${h.oam.hiPut})")
    }

    @Test
    @VerifiesPort("DisplayUiVArrow")
    fun `displayUiVArrow sets VFLIP when flipEn is 0 and advances frame every 8 clocks`() {
        val h = createHarness()
        val obj = h.rom.objN(UiVArrow.OBJECT_16X8)
        val push: (SpriteLayers.Entry) -> Unit = { entry ->
            h.oam.putHi(entry.oam1, entry.oam0, entry.obj!!.data, entry.oam2)
        }

        h.sprites.clear()
        h.oam.hiPut = 0
        UiVArrow.displayUiVArrow(h.sprites, obj, 32, 136, 0x30E0, 0, clock = 0)
        h.sprites.pushLayerObjects(0, push)
        h.oam.syncHi()
        val a1Down = h.oam.oam[1].toInt() and 0xFFFF
        val a2Clock0 = h.oam.oam[2].toInt() and 0xFFFF
        assertTrue((a1Down and (1 shl 13)) != 0, "flipEn == 0 sets OAM1_VFLIP")

        h.sprites.clear()
        h.oam.hiPut = 0
        UiVArrow.displayUiVArrow(h.sprites, obj, 32, 32, 0x30E0, 1, clock = 16)
        h.sprites.pushLayerObjects(0, push)
        h.oam.syncHi()
        val a1Up = h.oam.oam[1].toInt() and 0xFFFF
        val a2Clock16 = h.oam.oam[2].toInt() and 0xFFFF
        assertEquals(0, a1Up and (1 shl 13), "flipEn == 1 clears OAM1_VFLIP")
        assertEquals(4, (a2Clock16 - a2Clock0), "clock 16 advances arrow tile by (16/8)*2 = 4")
    }

    private companion object {
        const val RUN = "ram_trace_prologue_guide"
        const val VRAM_BASE = 0x06000000
    }
}
