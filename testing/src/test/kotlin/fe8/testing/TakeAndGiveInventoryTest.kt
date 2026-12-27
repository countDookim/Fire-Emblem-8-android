package fe8.testing

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Inventory test for `C14-transfer-inv` over `ram_trace_ch1_take_give` (`C14-transfer-cap`).
 * Zero `@VerifiesPort` tags; freezes `C14-transfer-p1` and `C14-transfer-p2`.
 */
class TakeAndGiveInventoryTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_ch1_take_give",
    )

    @Test
    fun inventoriesTakeAndGiveCallsAndUnitLinks() {
        val calls = Files.readAllLines(runDir.resolve("calls.txt"))
        assertTrue(calls.any { it.startsWith("call_TakeEffect_1_entry 2459 ") })
        assertTrue(calls.any { it.startsWith("call_TakeEffect_1_exit 2460 ") && it.contains(" 00000007 ") })
        assertTrue(calls.any { it.startsWith("call_TakeSelection_OnInit_1_entry 2459 ") })
        assertTrue(calls.any { it.startsWith("call_TakeSelection_OnChange_1_entry 2460 ") })
        assertTrue(calls.any { it.startsWith("call_TakeSelection_OnSelect_1_entry 2480 ") })
        assertTrue(calls.any { it.startsWith("call_UnitGive_1_entry 2480 ") && it.contains(" 0202BEDC 0202BE4C ") })
        assertTrue(calls.any { it.startsWith("call_GiveEffect_1_entry 3905 ") })
        assertTrue(calls.any { it.startsWith("call_GiveEffect_1_exit 3906 ") && it.contains(" 00000007 ") })
        assertTrue(calls.any { it.startsWith("call_GiveSelection_OnInit_1_entry 3905 ") })
        assertTrue(calls.any { it.startsWith("call_GiveSelection_OnSelect_1_entry 3926 ") })
        assertTrue(calls.any { it.startsWith("call_UnitGive_2_entry 3926 ") && it.contains(" 0202BE4C 0202BEDC ") })

        val afterTake = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("after_take.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(4, afterTake.get(0x2BE4C + 0x1B).toInt() and 0xFF) // Seth carries unit 4
        assertEquals(0, afterTake.get(0x2BEDC + 0x1B).toInt() and 0xFF) // Franz empty
        assertEquals(1, afterTake.get(0x2BF24 + 0x1B).toInt() and 0xFF) // Gilliam carried by Seth

        val afterGive = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("after_give.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0, afterGive.get(0x2BE4C + 0x1B).toInt() and 0xFF) // Seth empty
        assertEquals(4, afterGive.get(0x2BEDC + 0x1B).toInt() and 0xFF) // Franz carries unit 4
        assertEquals(3, afterGive.get(0x2BF24 + 0x1B).toInt() and 0xFF) // Gilliam carried by Franz
    }
}
