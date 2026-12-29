package fe8.testing

import fe8.game.prep.PrepMenuHooks
import fe8.game.prep.PrepMenuProc
import gba.core.VerifiesPort
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential test for `PW-prep-menu-p3` against `ram_trace_prep_main_menu`
 * (`f01797`, `f01829`, `f01861`, `f01893`, `f01925`, `f01957`, `f02081`).
 */
class PrepMenuProcDifferentialTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_prep_main_menu",
    )

    @VerifiesPort(
        "StartPrepScreenMenu",
        "PrepMenu_OnInit",
        "PrepMenu_CtrlLoop",
        "PrepMenu_OnEnd",
        "SetPrepScreenMenuItem",
        "SetPrepScreenMenuSelectedItem",
        "DrawPrepScreenMenuFrameAt",
        "SetPrepScreenMenuPosition",
    )
    @Test
    fun matchesPrepMenuProcCursorAndFrameAgainstCapture() {
        var syncMask = 0
        var frameCalls = 0
        var textCalls = 0
        var lastSfx = 0
        var ended = 0
        var activated = 0
        val hooks = object : PrepMenuHooks {
            override fun drawUiFrame2(x: Int, y: Int, width: Int, height: Int, style: Int) {
                assertEquals(1, x)
                assertEquals(6, y)
                assertEquals(10, width)
                assertEquals(12, height)
                frameCalls++
            }

            override fun putMenuItemText(x: Int, y: Int, color: Int, msgId: Int) {
                textCalls++
            }

            override fun enableBgSync(mask: Int) {
                syncMask = mask
            }

            override fun playSoundEffect(songId: Int) {
                lastSfx = songId
            }
        }

        val menu = PrepMenuProc(hooks)
        menu.startPrepScreenMenu()
        assertTrue(menu.isActive)
        assertEquals(0, menu.curIndex)
        assertEquals(0, menu.maxIndex)

        // Register the 5 Chapter 6 AtMenu items (UNIT=0, ITEM=1, SUPPORT=4, CHECKMAP=7, SAVE=2).
        menu.setPrepScreenMenuItem(0, { activated++ }, 0, 0x574, 0)
        menu.setPrepScreenMenuItem(1, { activated++ }, 0, 0x576, 0)
        menu.setPrepScreenMenuItem(4, null, 1, 0x577, 0)
        menu.setPrepScreenMenuItem(7, { activated++ }, 0, 0x578, 0)
        menu.setPrepScreenMenuItem(2, { activated++ }, 0, 0x579, 0)
        assertEquals(5, menu.maxIndex)

        // SetPrepScreenMenuItem update branch preserves maxIndex.
        menu.setPrepScreenMenuItem(4, { activated++ }, 0, 0x577, 0)
        assertEquals(5, menu.maxIndex)

        // SetPrepScreenMenuSelectedItem selects by command index, not slot.
        menu.setPrepScreenMenuSelectedItem(7)
        assertEquals(3, menu.curIndex)
        menu.setPrepScreenMenuSelectedItem(0)
        assertEquals(0, menu.curIndex)

        // DrawPrepScreenMenuFrameAt matches f01797 (xPos=1, yPos=6, max_index=5).
        menu.drawPrepScreenMenuFrameAt(1, 6)
        assertEquals(1, frameCalls)
        assertEquals(5, textCalls)
        assertEquals(PrepMenuProc.BG0_SYNC_BIT or PrepMenuProc.BG1_SYNC_BIT, syncMask)

        // SetPrepScreenMenuPosition updates position & triggers BG0 sync only.
        menu.setPrepScreenMenuPosition(1, 6)
        assertEquals(10, textCalls)
        assertEquals(PrepMenuProc.BG0_SYNC_BIT, syncMask)

        // Cycle DOWN x5 and compare every step against mGBA ProcScr_PrepMenu dumps.
        val frames = listOf("f01797", "f01829", "f01861", "f01893", "f01925", "f01957")
        for ((step, frame) in frames.withIndex()) {
            val ram = ewram(frame)
            assertEquals(readPrepMenuByte(ram, 0x2A), menu.curIndex, "cur_index at $frame")
            assertEquals(readPrepMenuByte(ram, 0x2B), menu.maxIndex, "max_index at $frame")
            assertEquals(readPrepMenuByte(ram, 0x34), menu.xPos, "xPos at $frame")
            assertEquals(readPrepMenuByte(ram, 0x36), menu.yPos, "yPos at $frame")
            if (step < frames.lastIndex) {
                menu.prepMenuCtrlLoop(PrepMenuProc.DPAD_DOWN, PrepMenuProc.DPAD_DOWN)
                assertEquals(PrepMenuProc.SONG_CURSOR_UD, lastSfx)
            }
        }

        // Verify hand cursor coordinates match (xPos+1)*8+4, (yPos+1)*8+cur*16.
        menu.prepMenuCtrlLoop(0, 0)
        assertEquals(20, menu.handX)
        assertEquals(56, menu.handY)

        // Verify A activates item effect and START callback runs.
        menu.prepMenuCtrlLoop(PrepMenuProc.A_BUTTON, 0)
        assertEquals(1, activated)
        assertTrue(menu.paused)
        assertEquals(PrepMenuProc.SONG_SELECT, lastSfx)

        // Verify PrepMenu_OnEnd invokes callback and clears isActive.
        menu.onEnd = { ended++ }
        menu.prepMenuOnEnd()
        assertFalse(menu.isActive)
        assertEquals(1, ended)
    }

    private fun ewram(frame: String): ByteBuffer =
        ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("$frame.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)

    private fun readPrepMenuByte(buf: ByteBuffer, fieldOff: Int): Int {
        for (i in 0 until 64) {
            val off = 0x024E68 + i * 0x6C
            if (buf.getInt(off) == 0x08A186EC) {
                return buf.get(off + fieldOff).toInt() and 0xFF
            }
        }
        return -1
    }
}
