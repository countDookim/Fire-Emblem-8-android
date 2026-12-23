package fe8.testing

import fe8.game.RomView
import fe8.game.flags.Fe8EventFlags
import fe8.game.guide.GuideDetails
import fe8.game.guide.GuideDraw
import fe8.game.guide.GuideListScroll
import fe8.game.guide.GuideProcState
import fe8.game.guide.GuideScreen
import fe8.game.guide.GuideState
import fe8.game.text.Fe8Text
import fe8.game.ui.MenuScrollBar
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
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Differential tests for `IS-8d` (`GetStringNextLine`, `MoveGuideDetailText`,
 * `GuideDetailsRedraw_Init`, `GuideDetailsRedraw_Loop`, `Guide_MainLoop`, `Guide_OnEnd`,
 * `LockMenuScrollBar`, `UnlockMenuScrollBar`) against `ram_trace_prologue_guide`.
 */
class GuideDetailsAndExitDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val romFile = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
        "baserom.gba",
    )

    private inner class Harness(romBytes: ByteArray) {
        val rom = RomView.ofRom(romBytes)
        val engine = ProcEngine()
        val hw = BgHardware()
        val flags = Fe8EventFlags.create()
        val keys = KeyStatus()
        val menuScrollBar = MenuScrollBar(engine, rom, hw)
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
        val listScroll = GuideListScroll(engine, rom, hw, flags, keys, text, messages, state, draw) {}
        var scrollLocked = false
        var scrollUnlocked = false
        var scrollEnded = false
        var muralEnded = false
        val spritesScript = ProcScript("DummySprites", listOf(end()))
        val details = GuideDetails(
            engine = engine,
            rom = rom,
            hardware = hw,
            flags = flags,
            keys = keys,
            text = text,
            messages = messages,
            state = state,
            draw = draw,
            listScroll = listScroll,
            playSoundEffect = {},
            lockMenuScrollBar = { scrollLocked = true },
            unlockMenuScrollBar = { scrollUnlocked = true },
            endMenuScrollBar = { scrollEnded = true },
            endMuralBackground = { muralEnded = true },
            drawSpritesScript = { spritesScript },
        )

        init {
            text.resetText()
            text.initSystemTextFont()
            for (i in 0 until 7) {
                text.initText(state.categoryTexts[i], 9)
                text.initText(state.entryTexts[i], 18)
            }
            state.entries[0] = 0
        }
    }

    private fun createHarness(): Harness {
        assumeTrue(ref.available && romFile.isFile, "ROM / mGBA reference data not present")
        return Harness(romFile.readBytes())
    }

    @Test
    @VerifiesPort("GetStringNextLine")
    fun `getStringNextLine advances past NL byte and stops at NUL`() {
        val h = createHarness()
        val sample = byteArrayOf(0x41, 0x42, 0x01, 0x43, 0x00)
        assertEquals(3, h.details.getStringNextLine(sample, 0))
        assertEquals(-1, h.details.getStringNextLine(sample, 3))
        assertEquals(-1, h.details.getStringNextLine(null, 0))
    }

    @Test
    @VerifiesPort("MoveGuideDetailText")
    fun `moveGuideDetailText wraps lines and draws detail title and body on BG1`() {
        val h = createHarness()
        h.details.moveGuideDetailText(0, GuideDetails.DETAILS_STAY)
        assertTrue(h.state.numDetailLines >= 1, "counted detail lines")
        assertTrue(h.hw.mapBuffer(1)[5 * 0x20 + 10] != 0.toShort(), "detail title drawn")
        assertTrue(h.hw.mapBuffer(1)[0x100 + 11] != 0.toShort(), "detail line 0 drawn")
    }

    @Test
    @VerifiesPort("GuideDetailsRedraw_Init")
    fun `detailsRedrawInit draws incoming detail line at BG1 row 18`() {
        val h = createHarness()
        val proc = h.engine.start(h.details.detailsRedrawScript, 3)
        (proc.state as GuideProcState).unk34 = 0
        h.details.detailsRedrawInit(proc)
        assertEquals(0, h.hw.mapBuffer(1)[17 * 0x20 + 11].toInt(), "row 17 untouched")
        assertTrue(h.hw.mapBuffer(1)[18 * 0x20 + 11] != 0.toShort(), "row 18 detail line drawn")
        assertEquals(0, (proc.state as GuideProcState).unk34, "unk34 reset to 0")
    }

    @Test
    @VerifiesPort("GuideDetailsRedraw_Loop")
    fun `detailsRedrawLoop shifts BG1 rows and flips unk34`() {
        val h = createHarness()
        val bg1 = h.hw.mapBuffer(1)
        bg1[0x12A] = 0x1234
        val proc = h.engine.start(h.details.detailsRedrawScript, 3)
        val st = proc.state as GuideProcState
        st.unk38 = 1
        st.unk34 = 0
        h.details.detailsRedrawLoop(proc)
        assertEquals(0x1234, bg1[0x10A].toInt() and 0xFFFF, "shifted row up")
        assertEquals(1, st.unk34, "first pass sets unk34 = 1")
    }

    @Test
    @VerifiesPort("Guide_MainLoop")
    fun `guideMainLoop transitions state 0-1-2, sets readFlag, and returns via B`() {
        val h = createHarness()
        val proc = h.engine.start(h.details.detailsRedrawScript, 3)
        val readFlag = h.rom.u16(GuideScreen.GUIDE_TABLE + 8)
        h.state.state = GuideState.GUIDE_STATE_0

        // A: 0 -> 1
        h.keys.newKeys = 0x0001
        h.details.guideMainLoop(proc)
        assertEquals(GuideState.GUIDE_STATE_1, h.state.state)

        // A: 1 -> 2 (sets readFlag and locks scrollbar)
        h.keys.newKeys = 0x0001
        h.details.guideMainLoop(proc)
        assertEquals(GuideState.GUIDE_STATE_2, h.state.state)
        assertTrue(h.flags.checkFlag(readFlag), "readFlag set on entering detail")
        assertTrue(h.scrollLocked, "scrollbar locked in detail view")

        // B: 2 -> 1 (unlocks scrollbar)
        h.keys.newKeys = 0x0002
        h.details.guideMainLoop(proc)
        assertEquals(GuideState.GUIDE_STATE_1, h.state.state)
        assertTrue(h.scrollUnlocked, "scrollbar unlocked returning to entry list")
    }

    @Test
    @VerifiesPort("Guide_OnEnd")
    fun `guideOnEnd ends mural and menu scrollbar`() {
        val h = createHarness()
        h.details.guideOnEnd()
        assertTrue(h.muralEnded)
        assertTrue(h.scrollEnded)
    }

    @Test
    @VerifiesPort("LockMenuScrollBar")
    fun `lockMenuScrollBar moves ProcScr_menu_scroll to label 1 block`() {
        val h = createHarness()
        val proc = h.menuScrollBar.startMenuScrollBar(null)
        h.menuScrollBar.lockMenuScrollBar()
        assertNotNull(proc.script)
        assertEquals(4, proc.scrCur, "jumped to label 1 (PROC_BLOCK)")
    }

    @Test
    @VerifiesPort("UnlockMenuScrollBar")
    fun `unlockMenuScrollBar moves ProcScr_menu_scroll back to label 0 loop`() {
        val h = createHarness()
        val proc = h.menuScrollBar.startMenuScrollBar(null)
        h.menuScrollBar.lockMenuScrollBar()
        h.menuScrollBar.unlockMenuScrollBar()
        assertEquals(2, proc.scrCur, "jumped back to label 0 (MenuScroll_Loop)")
    }

    private companion object {
        const val VRAM_BASE = 0x06000000
    }
}
