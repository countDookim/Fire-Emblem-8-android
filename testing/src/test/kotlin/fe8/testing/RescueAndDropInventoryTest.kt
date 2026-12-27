package fe8.testing

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Inventory test for `C14-rescue-inv` over `ram_trace_ch1_rescue_drop` (`C14-rescue-cap`).
 * Zero `@VerifiesPort` tags; freezes `C14-rescue-p1` and `C14-rescue-p2`.
 */
class RescueAndDropInventoryTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_ch1_rescue_drop",
    )

    private fun readProcRange(procs: ByteBuffer, addr: Int): Pair<Int, Int>? {
        val nSteps = procs.capacity() / 0x1B00
        var first = -1
        var last = -1
        for (s in 0 until nSteps) {
            val base = s * 0x1B00
            for (i in 0 until 64) {
                if (procs.getInt(base + i * 0x6C) == addr) {
                    if (first == -1) first = s
                    last = s
                    break
                }
            }
        }
        return if (first == -1) null else first to last
    }

    @Test
    fun inventoriesRescueAndDropCallsProcsAndUnitLinks() {
        val procs = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("procs.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val franz = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("franz.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val gilliam = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("gilliam.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val calls = Files.readAllLines(runDir.resolve("calls.txt"))

        assertTrue(calls.any { it.startsWith("call_RescueEffect_1_entry 1265 ") })
        assertTrue(calls.any { it.startsWith("call_ActionRescue_1_entry 1282 ") })
        assertTrue(calls.any { it.startsWith("call_DropEffect_1_entry 2207 ") })
        assertTrue(calls.any { it.startsWith("call_ActionDrop_1_entry 2224 ") })

        assertEquals(1011 to 1015, readProcRange(procs, 0x0859DA6C)) // sProcScr_AfterDropAction

        // After rescue (f1318 -> step 105): Franz rescue=4 (US_RESCUING), Gilliam rescue=3 (US_RESCUED).
        val midBase = 105 * 0x48
        assertEquals(4, franz.get(midBase + 0x1B).toInt() and 0xFF)
        assertEquals(3, gilliam.get(midBase + 0x1B).toInt() and 0xFF)

        // End state after drop: both rescue=0, Gilliam placed at (7,2).
        val endBase = (franz.capacity() / 0x48 - 1) * 0x48
        assertEquals(0, franz.get(endBase + 0x1B).toInt() and 0xFF)
        assertEquals(0, gilliam.get(endBase + 0x1B).toInt() and 0xFF)
        assertEquals(7, gilliam.get(endBase + 0x10).toInt() and 0xFF)
        assertEquals(2, gilliam.get(endBase + 0x11).toInt() and 0xFF)
    }
}
