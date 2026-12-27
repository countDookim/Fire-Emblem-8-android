package fe8.testing

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Inventory test for `C14-shop-inv` over `ram_trace_ch2_map_shop` (`C14-shop-cap`).
 * Zero `@VerifiesPort` tags.
 */
class MapShopInventoryTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_ch2_map_shop",
    )

    @Test
    fun inventoriesChapter2ArmoryBuyAndExitCalls() {
        val calls = Files.readAllLines(runDir.resolve("calls.txt"))
        assertTrue(calls.any { it.startsWith("call_ArmoryCommandEffect_1_entry 1318 ") })
        assertTrue(calls.any { it.startsWith("call_StartShopScreen_1_entry 1318 ") })
        assertTrue(calls.any { it.startsWith("call_Shop_Init_1_entry 1340 ") })
        assertTrue(calls.any { it.startsWith("call_GetItemPurchasePrice_1_exit 1341 ") && it.contains(" 000001E0 ") })
        assertTrue(calls.any { it.startsWith("call_HandleShopBuyAction_1_exit 1526 ") })
        assertTrue(calls.any { it.startsWith("call_Shop_OnExit_1_entry 1656 ") })

        val start = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("r01213.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val end = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("f01695.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)

        assertEquals(5000, start.getInt(0x2BCF0 + 0x08))
        assertEquals(4520, end.getInt(0x2BCF0 + 0x08))
        assertEquals(0x1E02, end.getShort(0x2BF6C + 0x1E + 6).toInt() and 0xFFFF)
    }
}
