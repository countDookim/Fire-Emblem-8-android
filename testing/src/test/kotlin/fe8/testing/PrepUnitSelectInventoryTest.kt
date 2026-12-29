package fe8.testing

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Inventory test for `PW-prep-deploy-inv` over `ram_trace_prep_unit_select` (`PW-prep-deploy-cap`).
 * Zero `@VerifiesPort` tags (`INV` task); freezes `PW-prep-deploy-p1..p3`.
 */
class PrepUnitSelectInventoryTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_prep_unit_select",
    )

    @Test
    fun inventoriesPrepUnitSelectCallsAndDeployTransitions() {
        val calls = Files.readAllLines(runDir.resolve("calls.txt"))
        assertTrue(calls.any { it.startsWith("call_ProcPrepUnit_OnInit_1_entry 1808 ") })
        assertTrue(calls.any { it.startsWith("call_ProcPrepUnit_InitScreen_1_entry 1808 ") })
        assertTrue(calls.any { it.startsWith("call_ProcPrepUnit_Idle_1_entry 1825 ") })
        // Attempt 1: forced unit [0] (0x0202BE4C) -> rejected (returns 0).
        assertTrue(
            calls.any {
                it.startsWith("call_PrepCheckCanUnselectUnit_1_entry 1860 ") &&
                    it.contains(" 0202BE4C ")
            },
        )
        assertTrue(
            calls.any {
                it.startsWith("call_PrepCheckCanUnselectUnit_1_exit 1860 ") &&
                    it.contains(" 00000000 ")
            },
        )
        // Attempt 2: optional unit [1] (0x0202BE94) -> undeployed (returns 1).
        assertTrue(
            calls.any {
                it.startsWith("call_PrepCheckCanUnselectUnit_2_entry 1904 ") &&
                    it.contains(" 0202BE94 ")
            },
        )
        assertTrue(
            calls.any {
                it.startsWith("call_PrepCheckCanUnselectUnit_2_exit 1904 ") &&
                    it.contains(" 00000001 ")
            },
        )
        // Attempt 3: optional unit [1] (0x0202BE94) -> re-deployed (returns 1).
        assertTrue(
            calls.any {
                it.startsWith("call_PrepCheckCanSelectUnit_1_entry 1926 ") &&
                    it.contains(" 0202BE94 ")
            },
        )
        assertTrue(
            calls.any {
                it.startsWith("call_PrepCheckCanSelectUnit_1_exit 1926 ") &&
                    it.contains(" 00000001 ")
            },
        )
        // SELECT opens UnitListScreenPrepMenu, A triggers UnitList_TogglePrepDeployState, B returns.
        assertTrue(calls.any { it.startsWith("call_StartUnitListScreenPrepMenu_1_entry 2100 ") })
        assertTrue(calls.any { it.startsWith("call_UnitList_TogglePrepDeployState_1_entry 2152 ") })
        assertTrue(calls.any { it.startsWith("call_ProcPrepUnit_InitScreen_2_entry 2205 ") })

        // Verify deploy bitmask across frames (bit 0x08 = US_NOT_DEPLOYED).
        assertEquals("1111111111000", deployBits(ewram("f01859")))
        assertEquals("1111111111000", deployBits(ewram("f01881"))) // forced reject
        assertEquals("1011111111000", deployBits(ewram("f01925"))) // optional undeploy
        assertEquals("1111111111000", deployBits(ewram("f01947"))) // optional re-deploy
        assertEquals("1111111111000", deployBits(ewram("f02089"))) // scrolled down

        // Verify ProcPrepUnit fields at 0x020254BC (cur_counter=+0x29, max_counter=+0x2A,
        // list_num_pre=+0x2C, list_num_cur=+0x2E).
        val base = 0x0254BC
        assertEquals(10, ewram("f01859").get(base + 0x29).toInt() and 0xFF)
        assertEquals(10, ewram("f01859").get(base + 0x2A).toInt() and 0xFF)
        assertEquals(0, ewram("f01859").getShort(base + 0x2E).toInt() and 0xFFFF)

        assertEquals(1, ewram("f01903").getShort(base + 0x2E).toInt() and 0xFFFF)
        assertEquals(9, ewram("f01925").get(base + 0x29).toInt() and 0xFF)
        assertEquals(10, ewram("f01947").get(base + 0x29).toInt() and 0xFF)
        assertEquals(11, ewram("f02089").getShort(base + 0x2E).toInt() and 0xFFFF)
        assertEquals(11, ewram("f02089").getShort(base + 0x2C).toInt() and 0xFFFF)
    }

    private fun ewram(frame: String): ByteBuffer =
        ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("$frame.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)

    private fun deployBits(ram: ByteBuffer): String {
        val listOff = 0x0121CC
        val maxNum = ram.get(listOff + 0x100).toInt() and 0xFF
        val sb = StringBuilder(maxNum)
        for (i in 0 until maxNum) {
            val unitPtr = ram.getInt(listOff + i * 4)
            val state = ram.getInt(unitPtr - 0x02000000 + 0x0C)
            sb.append(if ((state and 0x08) != 0) '0' else '1')
        }
        return sb.toString()
    }
}
