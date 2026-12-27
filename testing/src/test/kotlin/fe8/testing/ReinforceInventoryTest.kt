package fe8.testing

import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Inventory test for `C14-reinforce-inv` over `ram_trace_ch2_reinforce` (`C14-reinforce-cap`).
 * Zero `@VerifiesPort` tags; freezes `C14-reinforce-p1`.
 */
class ReinforceInventoryTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_ch2_reinforce",
    )

    @Test
    fun inventoriesTurnReinforcementLoadCalls() {
        val calls = Files.readAllLines(runDir.resolve("calls.txt"))
        assertEquals(6, calls.count { it.startsWith("call_RunPhaseSwitchEvents_") && it.contains("_entry ") })
        assertTrue(calls.any { it.startsWith("call_RunPhaseSwitchEvents_3_exit 2226 ") && it.contains(" 00000001 ") })
        assertTrue(calls.any { it.startsWith("call_RunPhaseSwitchEvents_6_exit 3422 ") && it.contains(" 00000001 ") })
        assertTrue(calls.any { it.startsWith("call_Event2C_LoadUnits_1_entry 3422 ") })
        assertTrue(calls.any { it.startsWith("call_Event2C_LoadUnits_1_exit 3424 ") && it.contains(" 00000002 ") })
        assertEquals(2, calls.count { it.startsWith("call_LoadUnit_800F704_") && it.contains("_entry ") })
        assertEquals(2, calls.count { it.startsWith("call_LoadUnit_") && !it.contains("800F704") && it.contains("_entry ") })
        assertEquals(2, calls.count { it.startsWith("call_GenUnitDefinitionFinalPosition_") && it.contains("_entry ") })
    }
}
