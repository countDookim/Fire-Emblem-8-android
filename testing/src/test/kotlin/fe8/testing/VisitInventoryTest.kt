package fe8.testing

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Inventory test for `C14-visit-inv` over `ram_trace_ch1_visit` (`C14-visit-cap`).
 * Zero `@VerifiesPort` tags; freezes exact observed procs and call sequence for `C14-visit-p1`.
 *
 * Observed active procs (relative to watch step 0 = frame 1213):
 * - `sProc_Menu` (0x085B64D0) / `sProc_MenuItem` (0x085B6510): steps 91..165
 * - `ProcScr_StdEventEngine` (0x08591AC0): steps 170..268
 * - `gProcScr_E_FACE` (0x08591154) / `gProcScr_FaceBlink` (0x08591264): steps 222..268
 */
class VisitInventoryTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_ch1_visit",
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
    fun inventoriesVisitProcsAndEventDispatch() {
        val procs = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("procs.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val eirika = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("eirika.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val calls = Files.readAllLines(runDir.resolve("calls.txt"))

        assertTrue(calls.any { it.startsWith("call_VisitCommandEffect_1_entry 1380 ") })
        assertTrue(calls.any { it.startsWith("call_ActionVisitAndSeize_1_entry 1384 ") })
        assertTrue(calls.any { it.startsWith("call_StartAvailableTileEvent_1_entry 1384 ") })

        assertEquals(91 to 165, readProcRange(procs, 0x085B64D0))
        assertEquals(170 to 268, readProcRange(procs, 0x08591AC0))
        assertEquals(222 to 268, readProcRange(procs, 0x08591154))

        // Eirika moves from (6,5) to House (10,4).
        assertEquals(6, eirika.get(0x10).toInt() and 0xFF)
        assertEquals(5, eirika.get(0x11).toInt() and 0xFF)
        val endBase = (eirika.capacity() / 0x48 - 1) * 0x48
        assertEquals(10, eirika.get(endBase + 0x10).toInt() and 0xFF)
        assertEquals(4, eirika.get(endBase + 0x11).toInt() and 0xFF)
    }
}
