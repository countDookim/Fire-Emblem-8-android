package fe8.testing

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Inventory test for `C14-trade-inv` over `ram_trace_ch1_trade` (`C14-trade-cap`).
 * Zero `@VerifiesPort` tags; freezes exact observed procs, calls, and dual-unit inventory
 * swaps for `C14-trade-p1..p3`.
 *
 * Observed active procs (relative to watch step 0 = frame 1213):
 * - `sProc_Menu` (0x085B64D0) / `sProc_MenuItem` (0x085B6510): steps 41..177
 * - `ProcScr_TradeMenu` (0x0859BB1C): steps 78..162
 * - `ProcScr_TradeMenu_HighlightUpdater` (0x0859BB04): steps 80..162
 * - `gProcScr_E_FACE` (0x08591154) / `gProcScr_FaceBlink` (0x08591264): steps 80..162
 *
 * Observed `tracecall` sequence:
 * `TradeCommandEffect` -> `StartTradeMenu` -> `TradeMenu_ApplyItemSwap` (x2).
 */
class TradeMenuInventoryTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_ch1_trade",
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
    fun inventoriesTradeMenuProcsCallsAndItemSwaps() {
        val procs = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("procs.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val franz = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("franz.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val gilliam = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("gilliam.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val calls = Files.readAllLines(runDir.resolve("calls.txt"))

        assertTrue(calls.any { it.startsWith("call_TradeCommandEffect_1_entry 1279 ") })
        assertTrue(calls.any { it.startsWith("call_StartTradeMenu_1_entry 1292 ") })
        assertTrue(calls.any { it.startsWith("call_TradeMenu_ApplyItemSwap_1_entry 1321 ") })
        assertTrue(calls.any { it.startsWith("call_TradeMenu_ApplyItemSwap_2_entry 1367 ") })

        assertEquals(78 to 162, readProcRange(procs, 0x0859BB1C))
        assertEquals(80 to 162, readProcRange(procs, 0x0859BB04))

        // Start inventories.
        assertEquals(0x2B14, franz.getShort(0x1E).toInt() and 0xFFFF)
        assertEquals(0x2E01, franz.getShort(0x20).toInt() and 0xFFFF)
        assertEquals(0x036C, franz.getShort(0x22).toInt() and 0xFFFF)
        assertEquals(0x036C, franz.getShort(0x24).toInt() and 0xFFFF)
        assertEquals(0x2D14, gilliam.getShort(0x1E).toInt() and 0xFFFF)
        assertEquals(0x0000, gilliam.getShort(0x20).toInt() and 0xFFFF)

        // End inventories after occupied swap + empty-slot move.
        val endBase = (franz.capacity() / 0x48 - 1) * 0x48
        assertEquals(0x2E01, franz.getShort(endBase + 0x1E).toInt() and 0xFFFF)
        assertEquals(0x036C, franz.getShort(endBase + 0x20).toInt() and 0xFFFF)
        assertEquals(0x2D14, franz.getShort(endBase + 0x22).toInt() and 0xFFFF)
        assertEquals(0x0000, franz.getShort(endBase + 0x24).toInt() and 0xFFFF)
        assertEquals(0x036C, gilliam.getShort(endBase + 0x1E).toInt() and 0xFFFF)
        assertEquals(0x2B14, gilliam.getShort(endBase + 0x20).toInt() and 0xFFFF)
        assertEquals(0x0000, gilliam.getShort(endBase + 0x22).toInt() and 0xFFFF)
    }
}
