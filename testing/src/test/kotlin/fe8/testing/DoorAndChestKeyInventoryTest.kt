package fe8.testing

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Inventory test for `C14-key-inv` over `ram_trace_ch8_key` (zero `@VerifiesPort`).
 */
class DoorAndChestKeyInventoryTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_ch8_key",
    )

    @Test
    fun inventoriesCapturedCh8DoorUnlockCallsAndTerrainChange() {
        val calls = Files.readAllLines(runDir.resolve("calls.txt"))
        assertTrue(calls.any { it.startsWith("call_DoorCommandEffect_1_entry ") })
        assertTrue(calls.any { it.startsWith("call_ExecKeyItem_1_entry ") })

        val before = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("colm_at_door.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val after = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("after_door.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)

        fun terrainAt(buf: ByteBuffer, x: Int, y: Int): Int {
            val tp = buf.getInt(0x02E4DC) - 0x02000000
            val row = buf.getInt(tp + 4 * y) - 0x02000000
            return buf.get(row + x).toInt() and 0xFF
        }
        assertEquals(0x1E, terrainAt(before, 20, 7)) // TERRAIN_DOOR
        assertEquals(0x17, terrainAt(after, 20, 7)) // opened floor
    }
}
