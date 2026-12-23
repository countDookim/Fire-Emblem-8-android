package fe8.testing

import fe8.game.RomView
import fe8.game.flags.Fe8EventFlags
import fe8.game.guide.GuideDraw
import fe8.game.guide.GuideListScroll
import fe8.game.guide.GuideProcState
import fe8.game.guide.GuideScreen
import fe8.game.guide.GuideState
import fe8.game.text.Fe8Text
import gba.core.VerifiesPort
import gba.testkit.ReferenceData
import gbafe.input.KeyStatus
import gbafe.proc.ProcEngine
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
 * Differential tests for `IS-8c` (`GuideMenuRefresh_SyncBg1`, `GuideMenuRefresh_SyncBg0Bg1`,
 * `GuideEntry_RedrawUp`, `GuideEntry_RedrawDown`, `sub_80CE750`, `sub_80CE858`, `sub_80CEC68`,
 * `GetGuideAction`) against `ram_trace_prologue_guide`.
 */
class GuideListMovementDifferentialTest {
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
        val state = GuideState()
        val draw = GuideDraw(rom, hw, flags, text, messages, state)
        val scroll = GuideListScroll(engine, rom, hw, flags, keys, text, messages, state, draw) {}

        init {
            text.resetText()
            text.initSystemTextFont()
            for (i in 0 until 7) {
                text.initText(state.categoryTexts[i], 9)
                text.initText(state.entryTexts[i], 18)
            }
            state.entries[0] = 0
            state.entries[1] = 1
        }
    }

    private fun createHarness(): Harness {
        assumeTrue(ref.available && romFile.isFile, "ROM / mGBA reference data not present")
        return Harness(romFile.readBytes())
    }

    @Test
    @VerifiesPort("GuideMenuRefresh_SyncBg1")
    fun `syncBg1 sets BG1 sync bit`() {
        val h = createHarness()
        h.hw.modifiedBgs = 0
        h.scroll.syncBg1()
        assertEquals(0x02, h.hw.modifiedBgs, "BG1_SYNC_BIT set")
    }

    @Test
    @VerifiesPort("GuideMenuRefresh_SyncBg0Bg1")
    fun `syncBg0Bg1 sets BG0 and BG1 sync bits`() {
        val h = createHarness()
        h.hw.modifiedBgs = 0
        h.scroll.syncBg0Bg1()
        assertEquals(0x03, h.hw.modifiedBgs, "BG0_SYNC_BIT | BG1_SYNC_BIT set")
    }

    @Test
    @VerifiesPort("GuideEntry_RedrawUp")
    fun `entryRedrawUp renders entry at BG1 row 5`() {
        val h = createHarness()
        val proc = h.engine.start(h.scroll.entryListRedrawUpScript, 3)
        (proc.state as GuideProcState).unk34 = 0
        h.scroll.entryRedrawUp(proc)
        assertTrue(h.hw.mapBuffer(1)[5 * 0x20 + 11] != 0.toShort(), "row 5 drawn")
    }

    @Test
    @VerifiesPort("GuideEntry_RedrawDown")
    fun `entryRedrawDown renders entry at BG1 row 15`() {
        val h = createHarness()
        val proc = h.engine.start(h.scroll.entryListRedrawDownScript, 3)
        (proc.state as GuideProcState).unk34 = 1
        h.scroll.entryRedrawDown(proc)
        assertTrue(h.hw.mapBuffer(1)[15 * 0x20 + 11] != 0.toShort(), "row 15 drawn")
    }

    @Test
    @VerifiesPort("sub_80CE750")
    fun `scrollListUp shifts category rows down and spawns entry redraw up`() {
        val h = createHarness()
        val bg1 = h.hw.mapBuffer(1)
        h.state.state = GuideState.GUIDE_STATE_0
        h.state.topicCategories[0] = 1
        bg1[0xA2] = 0x1111
        val proc = h.engine.start(h.scroll.entryListRedrawUpScript, 3)
        h.scroll.scrollListUp(proc, 0)
        assertEquals(0x1111, bg1[0xE2].toInt() and 0xFFFF, "shifted row down by 2 tile rows")

        h.state.state = GuideState.GUIDE_STATE_1
        h.scroll.scrollListUp(proc, 0)
        assertNotNull(h.engine.find(h.scroll.entryListRedrawUpScript))
    }

    @Test
    @VerifiesPort("sub_80CE858")
    fun `scrollListDown shifts category rows up and spawns entry redraw down`() {
        val h = createHarness()
        val bg1 = h.hw.mapBuffer(1)
        h.state.state = GuideState.GUIDE_STATE_0
        h.state.topicCategories[0] = 1
        bg1[0xE2] = 0x2222
        val proc = h.engine.start(h.scroll.entryListRedrawDownScript, 3)
        h.scroll.scrollListDown(proc, 0)
        assertEquals(0x2222, bg1[0xA2].toInt() and 0xFFFF, "shifted row up by 2 tile rows")

        h.state.state = GuideState.GUIDE_STATE_1
        h.scroll.scrollListDown(proc, 1)
        assertNotNull(h.engine.find(h.scroll.entryListRedrawDownScript))
    }

    @Test
    @VerifiesPort("sub_80CEC68")
    fun `tintCategoryPanel rewrites BG2 palette bank bits preserving tile indices`() {
        val h = createHarness()
        val bg2 = h.hw.mapBuffer(2)
        bg2[160] = 0x1234
        h.scroll.tintCategoryPanel(0x2000)
        assertEquals(0x2234, bg2[160].toInt() and 0xFFFF)
        assertEquals(0x2000, bg2[160 + 8].toInt() and 0xFFFF)
    }

    @Test
    @VerifiesPort("GetGuideAction")
    fun `getGuideAction decodes SELECT, A, B, LEFT, RIGHT, and UP-DOWN per state`() {
        val h = createHarness()

        h.state.state = GuideState.GUIDE_STATE_0
        h.keys.newKeys = 0x0004 // SELECT
        h.keys.repeatedKeys = 0
        assertEquals(GuideListScroll.ACTION_SORT, h.scroll.getGuideAction())

        h.keys.newKeys = 0x0001 // A
        assertEquals(GuideListScroll.ACTION_A_PRESS, h.scroll.getGuideAction())

        h.state.state = GuideState.GUIDE_STATE_2
        h.keys.newKeys = 0x0010 // RIGHT
        assertEquals(GuideListScroll.ACTION_ADVANCE_TEXT, h.scroll.getGuideAction())

        h.keys.newKeys = 0x0020 // LEFT
        assertEquals(GuideListScroll.ACTION_REVERSE_TEXT, h.scroll.getGuideAction())

        h.keys.newKeys = 0x0002 // B
        assertEquals(GuideListScroll.ACTION_CANCEL, h.scroll.getGuideAction())

        h.keys.newKeys = 0
        h.keys.repeatedKeys = 0x0080 // DOWN
        assertEquals(GuideListScroll.ACTION_MOVE, h.scroll.getGuideAction())
    }
}
