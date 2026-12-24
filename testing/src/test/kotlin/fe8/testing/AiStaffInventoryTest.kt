package fe8.testing

import gba.testkit.ReferenceData
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Capture window inventory for `EP12-staff-inv` over `ram_trace_ai_staff` (`assets-ca0e4fc`).
 * Zero `@VerifiesPort` tags — freezes the exact observed `src/cp_staff.c` subset for
 * `EP12-staff-p1`.
 */
class AiStaffInventoryTest {
    private val ref = ReferenceData.fromEnvironment()

    @Test
    fun inventoryStaffCallsInCh6Turn1() {
        val callsFile = File(ref.root, "ram_trace_ai_staff/calls.txt")
        assumeTrue(callsFile.isFile, "Missing ram_trace_ai_staff/calls.txt")

        val entries = callsFile.readLines()
            .filter { it.isNotBlank() && "_entry " in it }
            .groupBy { it.substringBefore("_entry ").substringAfter("call_").substringBeforeLast("_") }

        assertEquals(24, entries["AiTryDoStaff"]?.size ?: 0, "AiTryDoStaff entries")
        assertEquals(2, entries["GetAiStaffFuncIndex"]?.size ?: 0, "GetAiStaffFuncIndex entries")
        assertEquals(2, entries["AiStaffHealMendRecover"]?.size ?: 0, "AiStaffHealMendRecover entries")
        assertEquals(0, entries["AiStaffAction"]?.size ?: 0, "AiStaffAction not reached (no wounded ally)")
        assertEquals(0, entries["GetAiSafestAccessibleAdjacentPosition"]?.size ?: 0, "no target in range")

        val exits = callsFile.readLines()
            .filter { it.startsWith("call_GetAiStaffFuncIndex_") && "_exit " in it }
            .map { it.trim().split(Regex("\\s+"))[3].toLong(16).toInt() }
        assertTrue(exits.all { it == 1 }, "Mend maps to sAiStaffFuncLut index 1: $exits")
    }
}
