package fe8.testing

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Inventory test for `PW-prep-items-inv` over `ram_trace_prep_items_trade` (`PW-prep-items-cap`).
 * Zero `@VerifiesPort` tags (`INV` task); freezes `PW-prep-items-p1..p3`.
 */
class PrepItemsAndTradeInventoryTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_prep_items_trade",
    )

    @Test
    fun inventoriesPrepItemsAndTradeCallsAndSwap() {
        val calls = Files.readAllLines(runDir.resolve("calls.txt"))
        assertTrue(calls.any { it.startsWith("call_StartPrepItemScreen_1_entry 1830 ") })
        assertTrue(calls.any { it.startsWith("call_PrepItemScreen_Init_1_entry 1830 ") })
        assertTrue(calls.any { it.startsWith("call_PrepItemScreen_SetupGfx_1_entry 1830 ") })
        assertTrue(
            calls.any { it.startsWith("call_PrepItemScreen_Loop_MainKeyHandler_1_entry 1917 ") },
        )
        assertTrue(calls.any { it.startsWith("call_PrepItemScreen_OnEnd_1_entry 1978 ") })
        assertTrue(calls.any { it.startsWith("call_StartPrepItemTradeScreenProc_1_entry 1978 ") })
        assertTrue(calls.any { it.startsWith("call_PrepItemTrade_Init_1_entry 1978 ") })
        assertTrue(calls.any { it.startsWith("call_PrepItemTrade_ApplyItemSwap_1_entry 2074 ") })
        assertTrue(calls.any { it.startsWith("call_PrepItemScreen_SetupGfx_2_entry 2117 ") })
        assertTrue(calls.any { it.startsWith("call_PrepItemScreen_OnEnd_2_entry 2302 ") })

        // Verify PrepItemScreenProc state transitions (0x020254BC).
        val pis = 0x0254BC
        val f1881 = ewram("f01881")
        assertEquals(0, f1881.get(pis + 0x2A).toInt() and 0xFF) // hoverUnitIdx
        assertEquals(0xFF, f1881.get(pis + 0x2B).toInt() and 0xFF) // selectedUnitIdx = -1
        assertEquals(0, f1881.get(pis + 0x32).toInt() and 0xFF) // unitSelected = 0

        val f1913 = ewram("f01913")
        assertEquals(1, f1913.get(pis + 0x2A).toInt() and 0xFF) // hoverUnitIdx
        assertEquals(0, f1913.get(pis + 0x2B).toInt() and 0xFF) // selectedUnitIdx = 0
        assertEquals(1, f1913.get(pis + 0x32).toInt() and 0xFF) // unitSelected = 1 (popup open)

        val f1967 = ewram("f01967")
        assertEquals(2, f1967.get(pis + 0x2A).toInt() and 0xFF) // hoverUnitIdx = 2 (trade partner)
        assertEquals(0, f1967.get(pis + 0x2B).toInt() and 0xFF) // selectedUnitIdx = 0

        // Verify item transfer between blue slot 0 and blue slot 2 at f02029 -> f02105.
        val before = ewram("f02029")
        val after = ewram("f02105")
        assertEquals(
            listOf(0x1601, 0x2009, 0x036C, 0, 0),
            readItems(before, 0),
        )
        assertEquals(
            listOf(0x0A3F, 0x016C, 0x233F, 0, 0),
            readItems(before, 2),
        )
        assertEquals(
            listOf(0x2009, 0x036C, 0, 0, 0),
            readItems(after, 0),
        )
        assertEquals(
            listOf(0x0A3F, 0x016C, 0x233F, 0x1601, 0),
            readItems(after, 2),
        )

        // Verify clean return to AtMenu (0x08A1829C) with no PrepItemScreen proc active.
        val f2353 = ewram("f02353")
        assertEquals(0, findProc(f2353, 0x08A189A4.toInt()))
        assertTrue(findProc(f2353, 0x08A1829C.toInt()) != 0)
    }

    private fun ewram(frame: String): ByteBuffer =
        ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("$frame.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)

    private fun readItems(ram: ByteBuffer, unitSlot: Int): List<Int> {
        val base = 0x02BE4C + unitSlot * 0x48 + 0x1E
        return (0 until 5).map { ram.getShort(base + it * 2).toInt() and 0xFFFF }
    }

    private fun findProc(ram: ByteBuffer, procScrAddr: Int): Int {
        val base = 0x024E68
        for (i in 0 until 64) {
            val p = base + i * 0x6C
            if (ram.getInt(p) == procScrAddr) return p
        }
        return 0
    }
}

