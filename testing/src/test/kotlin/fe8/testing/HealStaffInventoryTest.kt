package fe8.testing

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Inventory test for `C14-heal-inv` over `ram_trace_ch2_heal_staff` (`C14-heal-cap`).
 * Zero `@VerifiesPort` tags; freezes `C14-heal-p1`.
 */
class HealStaffInventoryTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_ch2_heal_staff",
    )

    @Test
    fun inventoriesStaffHealCallsAndHpRestore() {
        val calls = Files.readAllLines(runDir.resolve("calls.txt"))
        assertTrue(calls.any { it.startsWith("call_StaffCommandUsability_1_exit ") && it.contains(" 00000003 ") })
        assertTrue(calls.any { it.startsWith("call_StaffCommandUsability_2_exit ") && it.contains(" 00000001 ") })
        assertEquals(6, calls.count { it.startsWith("call_MakeTargetListForAdjacentHeal_") && it.contains("_entry ") })
        assertTrue(calls.any { it.startsWith("call_StaffCommandEffect_1_exit 3622 ") && it.contains(" 00000017 ") })
        assertTrue(calls.any { it.startsWith("call_ActionStaffDoorChestUseItem_1_entry 3668 ") })
        assertTrue(calls.any { it.startsWith("call_ExecStandardHeal_1_entry 3668 ") })
        assertTrue(calls.any { it.startsWith("call_GetUnitItemHealAmount_1_entry 3669 ") && it.contains(" 0202BFB4 00001E4B ") })
        assertTrue(calls.any { it.startsWith("call_GetUnitItemHealAmount_1_exit 3669 ") && it.contains(" 0000000E ") })

        val before = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("before_heal.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val after = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("after_heal.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(5, before.get(0x2BFFC + 0x13).toInt() and 0xFF)
        assertEquals(15, after.get(0x2BFFC + 0x13).toInt() and 0xFF)
        assertEquals(15, after.get(0x2BFFC + 0x12).toInt() and 0xFF)
    }
}
