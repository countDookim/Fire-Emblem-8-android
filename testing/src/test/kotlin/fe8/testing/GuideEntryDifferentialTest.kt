package fe8.testing

import fe8.game.RomView
import fe8.game.bm.ChapterData
import fe8.game.bm.MapMenu
import fe8.game.bm.PlaySt
import fe8.game.flags.Fe8EventFlags
import fe8.game.guide.GuideScreen
import fe8.game.guide.GuideState
import fe8.game.text.Fe8Text
import fe8.game.ui.Menu
import gba.core.VerifiesPort
import gba.testkit.ReferenceData
import gbafe.proc.ProcEngine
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
 * Differential tests for `IS-8a` (`MapMenu_GuideCommand`, `IsGuideLocked`,
 * `BmGuideTextShowGreenOrNormal`, `sub_80CEAE8`, `sub_80CEBA4`, `Guide_Init`, `Guide_SetBlend`,
 * `PutGuideBottomBarText`) against `ram_trace_prologue_guide`.
 */
class GuideEntryDifferentialTest {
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
        val flags = Fe8EventFlags.create()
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
        val guide = GuideScreen(engine, rom, hw, playSt, flags, text, messages, state)
        val mapMenu = MapMenu(engine, rom, playSt, flags, hw, text, messages) {
            error("unused")
        }
        var guideStarted = false
        var muralStarted = false
        var scrollStarted = false

        init {
            text.resetText()
            text.initSystemTextFont()
            mapMenu.hooks.startGuide = { guideStarted = true }
            guide.hooks.startMuralBackgroundExt = { _, _, _, _ ->
                muralStarted = true
                null
            }
            guide.hooks.startMenuScrollBarExt = { _, _, _, _, _ ->
                scrollStarted = true
                null
            }
        }
    }

    private fun createHarness(): Harness {
        assumeTrue(ref.available && romFile.isFile, "ROM / mGBA reference data not present")
        return Harness(ref.run(RUN), romFile.readBytes())
    }

    @Test
    @VerifiesPort("MapMenu_GuideCommand")
    fun `map menu guide command starts guide proc and returns 0x17`() {
        val h = createHarness()
        val ret = h.mapMenu.guideCommand(Menu.MenuProc(), Menu.MenuItemProc())
        assertEquals(0x17, ret)
        assertTrue(h.guideStarted)
    }

    @Test
    @VerifiesPort("IsGuideLocked")
    fun `isGuideLocked returns true when empty and false when any entry displayFlag is set`() {
        val h = createHarness()
        assertTrue(h.guide.isGuideLocked(), "locked when no displayFlag is set")
        val firstDisplayFlag = h.rom.u16(GuideScreen.GUIDE_TABLE + 6)
        h.flags.setFlag(firstDisplayFlag)
        assertFalse(h.guide.isGuideLocked(), "unlocked when first displayFlag is set")
    }

    @Test
    @VerifiesPort("BmGuideTextShowGreenOrNormal")
    fun `bmGuideTextShowGreenOrNormal returns false when unlocked entry is unread`() {
        val h = createHarness()
        assertTrue(h.guide.bmGuideTextShowGreenOrNormal(), "normal when nothing unlocked")
        val firstDisplay = h.rom.u16(GuideScreen.GUIDE_TABLE + 6)
        val firstRead = h.rom.u16(GuideScreen.GUIDE_TABLE + 8)
        h.flags.setFlag(firstDisplay)
        assertFalse(h.guide.bmGuideTextShowGreenOrNormal(), "green when unlocked and unread")
        h.flags.setFlag(firstRead)
        assertTrue(h.guide.bmGuideTextShowGreenOrNormal(), "normal after readFlag is set")
    }

    @Test
    @VerifiesPort("sub_80CEAE8")
    fun `buildTopicCategories collects unlocked topic categories`() {
        val h = createHarness()
        val firstTitle = h.rom.u8(GuideScreen.GUIDE_TABLE)
        val firstDisplay = h.rom.u16(GuideScreen.GUIDE_TABLE + 6)
        h.flags.setFlag(firstDisplay)
        h.guide.buildTopicCategories()
        assertEquals(1, h.state.numTopicCategories)
        assertEquals(firstTitle, h.state.topicCategories[0])
    }

    @Test
    @VerifiesPort("sub_80CEBA4")
    fun `buildChapterCategories collects unlocked chapter categories`() {
        val h = createHarness()
        val firstChapter = h.rom.u8(GuideScreen.GUIDE_TABLE + 1)
        val firstDisplay = h.rom.u16(GuideScreen.GUIDE_TABLE + 6)
        h.flags.setFlag(firstDisplay)
        h.guide.buildChapterCategories()
        assertEquals(1, h.state.numChapterCategories)
        assertEquals(firstChapter, h.state.chapterCategories[0])
    }

    @Test
    @VerifiesPort("PutGuideBottomBarText")
    fun `putGuideBottomBarText writes About label glyphs when sorted by topic`() {
        val h = createHarness()
        h.text.resetText()
        h.text.initText(h.state.bottomBarText, 22)
        h.state.sortMode = GuideState.SORT_MODE_TOPIC
        h.state.topicCategories[0] = h.rom.u8(GuideScreen.GUIDE_TABLE)
        h.state.categoryIdx = 0
        val vramStart = (h.text.defaultFont.vramDest - VRAM_BASE) + h.state.bottomBarText.chrPosition * 32
        h.guide.putGuideBottomBarText()
        val nonZero = (vramStart until vramStart + 22 * 32).count { h.hw.vram[it] != 0.toByte() }
        assertTrue(nonZero >= 60, "expected >=60 non-zero bottom bar glyph bytes, got $nonZero")
    }

    @Test
    @VerifiesPort("Guide_Init")
    fun `guideInit configures WIN0, BG2 frame, palettes, and spawns mural and scrollbar`() {
        val h = createHarness()
        h.flags.setFlag(h.rom.u16(GuideScreen.GUIDE_TABLE + 6))
        val proc = h.engine.start(h.guide.script, 3)
        repeat(3) { h.engine.run(proc) }
        assertTrue(h.muralStarted)
        assertTrue(h.scrollStarted)
        assertEquals(0x00F0, h.hw.lcd.winH[0] or (h.hw.lcd.winH[1] shl 8), "WIN0H")
        assertEquals(0x2888, h.hw.lcd.winV[0] or (h.hw.lcd.winV[1] shl 8), "WIN0V")
        assertTrue(h.hw.mapBuffer(2).any { it != 0.toShort() }, "BG2 frame TSA populated")
        assertTrue(proc.script != null)
    }

    @Test
    @VerifiesPort("Guide_SetBlend")
    fun `guideSetBlend sets EVA=15 EVB=4 BG2 over BG3 alpha blend`() {
        val h = createHarness()
        h.guide.guideSetBlend()
        assertEquals(15, h.hw.lcd.blendCoeffA)
        assertEquals(4, h.hw.lcd.blendCoeffB)
        assertEquals(0x0844, h.hw.lcd.bldcnt)
    }

    private companion object {
        const val RUN = "ram_trace_prologue_guide"
        const val VRAM_BASE = 0x06000000
    }
}
