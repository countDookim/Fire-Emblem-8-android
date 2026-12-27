package fe8.testing

import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Inventory test for `C14-seize-inv` over `ram_trace_ch1_seize` (`C14-seize-cap`).
 * Zero `@VerifiesPort` tags; freezes `C14-seize-p1`.
 */
class SeizeInventoryTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_ch1_seize",
    )

    @Test
    fun inventoriesSeizeCallsAndActionType() {
        val calls = Files.readAllLines(runDir.resolve("calls.txt"))
        assertTrue(calls.any { it.startsWith("call_UnitActionMenu_CanSeize_1_exit 1294 ") && it.contains(" 00000003 ") })
        assertTrue(calls.any { it.startsWith("call_UnitActionMenu_CanSeize_2_exit 2233 ") && it.contains(" 00000001 ") })
        assertTrue(calls.any { it.startsWith("call_UnitActionMenu_Seize_1_exit 2264 ") && it.contains(" 00000017 ") })
        assertTrue(calls.any { it.startsWith("call_ActionVisitAndSeize_1_exit 2268 ") && it.contains(" 00000000 ") })

        val endEwram = Files.readAllBytes(runDir.resolve("f02316.ewram.bin"))
        assertEquals(0x11, endEwram[0x3A958 + 0x11].toInt() and 0xFF)
    }
}
