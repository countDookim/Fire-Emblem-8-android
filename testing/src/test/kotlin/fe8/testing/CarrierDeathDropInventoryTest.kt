package fe8.testing

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Inventory test for `C14-deathdrop-inv` over `ram_trace_carrier_death_drop` (zero `@VerifiesPort`).
 */
class CarrierDeathDropInventoryTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_carrier_death_drop",
    )

    @Test
    fun inventoriesCapturedCarrierDeathDropCallsAndCoordinates() {
        val calls = Files.readAllLines(runDir.resolve("calls.txt"))
        for (name in listOf(
            "call_DropRescueOnDeath_1_entry",
            "call_UnitGetDeathDropLocation_1_entry",
            "call_DeathDropSpriteAnim_Loop_1_entry",
            "call_DeathDropSpriteAnim_ExecAnyTrap_1_entry",
            "call_DeathDropSpriteAnim_End_1_entry",
            "call_ExecTrapAfterDeathDrop_1_entry",
        )) {
            assertTrue(calls.any { it.startsWith("$name ") }, "Missing $name in calls.txt")
        }

        val afterEw = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("after_death.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val vanessa = 0x2BF6C
        val moulder = 0x2BFB4
        assertEquals(0, afterEw.get(vanessa + 0x13).toInt() and 0xFF) // HP = 0
        assertEquals(0x05, afterEw.getInt(vanessa + 0x0C)) // US_HIDDEN | US_DEAD
        assertEquals(0, afterEw.get(vanessa + 0x1B).toInt() and 0xFF) // rescue cleared
        assertEquals(9, afterEw.get(moulder + 0x10).toInt() and 0xFF)
        assertEquals(9, afterEw.get(moulder + 0x11).toInt() and 0xFF)
        assertEquals(0, afterEw.getInt(moulder + 0x0C))
    }
}
