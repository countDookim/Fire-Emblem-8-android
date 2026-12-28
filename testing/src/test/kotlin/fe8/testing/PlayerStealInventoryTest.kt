package fe8.testing

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Inventory test for `C14-steal-inv` over `ram_trace_ch8_steal` (zero `@VerifiesPort`).
 */
class PlayerStealInventoryTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_ch8_steal",
    )

    @Test
    fun inventoriesCapturedCh8PlayerStealCallsAndItemTransfer() {
        val calls = Files.readAllLines(runDir.resolve("calls.txt"))
        for (name in listOf(
            "call_StealCommandEffect_1_entry",
            "call_MakeTargetListForSteal_1_entry",
            "call_ActionSteal_1_entry",
        )) {
            assertTrue(calls.any { it.startsWith("$name ") }, "Missing $name in calls.txt")
        }

        val before = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("steal_menu.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val after = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("after_steal.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)

        val colm = 0x2BE4C + 7 * 0x48
        val red9 = 0x2CFBC + 9 * 0x48
        assertEquals(0, before.getShort(colm + 0x22).toInt() and 0xFFFF)
        assertEquals(0x16A, before.getShort(red9 + 0x20).toInt() and 0xFFFF)
        assertEquals(0x16A, after.getShort(colm + 0x22).toInt() and 0xFFFF)
        assertEquals(0, after.getShort(red9 + 0x20).toInt() and 0xFFFF)
    }
}
