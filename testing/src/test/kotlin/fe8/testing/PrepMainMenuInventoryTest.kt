package fe8.testing

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Inventory test for `PW-prep-menu-inv` over `ram_trace_prep_main_menu` (`PW-prep-menu-cap`).
 * Zero `@VerifiesPort` tags (`INV` task); freezes `PW-prep-menu-p1..p4`.
 */
class PrepMainMenuInventoryTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_prep_main_menu",
    )

    @Test
    fun inventoriesPrepAtMenuCallsAndProcTransitions() {
        val calls = Files.readAllLines(runDir.resolve("calls.txt"))
        assertTrue(calls.any { it.startsWith("call_StartPrepAtMenu_1_entry 1716 ") })
        assertTrue(calls.any { it.startsWith("call_AtMenu_Reinitialize_1_entry 1719 ") })
        assertTrue(calls.any { it.startsWith("call_MakePrepUnitList_1_entry 1719 ") })
        assertTrue(calls.any { it.startsWith("call_PrepAutoCapDeployUnits_1_entry 1719 ") })
        assertTrue(calls.any { it.startsWith("call_PrepAutoCapDeployUnits_1_exit 1719 ") && it.contains(" 0000000A ") })
        assertTrue(calls.any { it.startsWith("call_InitPrepScreenMainMenu_1_entry 1720 ") })
        assertTrue(calls.any { it.startsWith("call_StartPrepScreenMenu_1_entry 1720 ") })
        assertTrue(calls.any { it.startsWith("call_AtMenu_Reinitialize_2_entry 2032 ") })
        assertTrue(calls.any { it.startsWith("call_InitPrepScreenMainMenu_2_exit 2034 ") })

        // Verify gPrepUnitList (0x020121CC) before and after AtMenu_Reinitialize.
        assertEquals(0, readInt(ewram("f01707"), 0x0121CC + 0x100))
        assertEquals(13, readInt(ewram("f01797"), 0x0121CC + 0x100))
        assertEquals(0, readInt(ewram("f01797"), 0x0121CC + 0x104)) // latest_pid before submenu
        assertEquals(1, readInt(ewram("f02081"), 0x0121CC + 0x104)) // latest_pid after PrepUnitSelect

        // Verify ProcScr_AtMenu (0x08A182CC) / ProcScr_PrepMenu (0x08A187B8?) fields via cur_index progression.
        val expectedMenuIdx = listOf(
            "f01797" to 0,
            "f01829" to 1,
            "f01861" to 2,
            "f01893" to 3,
            "f01925" to 4,
            "f01957" to 0,
            "f02081" to 0,
        )
        for ((frame, idx) in expectedMenuIdx) {
            val ram = ewram(frame)
            val curIdx = findPrepMenuByte(ram, 0x2A)
            val maxIdx = findPrepMenuByte(ram, 0x2B)
            val xPos = findPrepMenuByte(ram, 0x34)
            val yPos = findPrepMenuByte(ram, 0x36)
            assertEquals(idx, curIdx, "PrepMenu.cur_index mismatch at $frame")
            assertEquals(5, maxIdx, "PrepMenu.max_index mismatch at $frame")
            assertEquals(1, xPos, "PrepMenu.xPos mismatch at $frame")
            assertEquals(6, yPos, "PrepMenu.yPos mismatch at $frame")
        }

        // Verify PrepMenu is absent inside PrepUnitSelect (f02019) and after battle launch (f02173).
        assertEquals(-1, findPrepMenuByte(ewram("f02019"), 0x2A))
        assertEquals(-1, findPrepMenuByte(ewram("f02173"), 0x2A))
    }

    private fun ewram(frame: String): ByteBuffer =
        ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("$frame.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)

    private fun readInt(buf: ByteBuffer, off: Int): Int = buf.getInt(off)

    private fun findPrepMenuByte(buf: ByteBuffer, fieldOff: Int): Int {
        val base = 0x024E68
        for (i in 0 until 64) {
            val off = base + i * 0x6C
            val script = buf.getInt(off)
            if (script == 0x08A186EC) { // ProcScr_PrepMenu
                return buf.get(off + fieldOff).toInt() and 0xFF
            }
        }
        return -1
    }
}
