package fe8.testing

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Inventory test for `C14-green-inv` over `ram_trace_ch2_green_phase` (`C14-green-cap`).
 * Zero `@VerifiesPort` tags; freezes `C14-green-p1`.
 */
class GreenPhaseInventoryTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_ch2_green_phase",
    )

    @Test
    fun inventoriesGreenPhaseCycleAndActiveProcs() {
        val gplayst = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("gplayst.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val nSteps = gplayst.capacity() / 0x4C
        val phases = mutableListOf<Int>()
        for (s in 0 until nSteps) {
            val ph = gplayst.get(s * 0x4C + 0x0F).toInt() and 0xFF
            if (phases.isEmpty() || phases.last() != ph) {
                phases += ph
            }
        }
        // Turn 1 BLUE (0x00) -> GREEN (0x40) -> Turn 2 BLUE (0x00).
        assertTrue(phases.contains(0x40), "expected FACTION_GREEN (0x40) phase")
        assertEquals(0x00, phases.first())
        assertEquals(0x00, phases.last())
        assertEquals(2, gplayst.getShort((nSteps - 1) * 0x4C + 0x10).toInt() and 0xFFFF)
    }
}
