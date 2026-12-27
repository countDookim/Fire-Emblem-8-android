package fe8.testing

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Inventory test for `BA-level-inv` over `ram_trace_prologue_levelup_anim` (`BA-level-cap`).
 * Zero `@VerifiesPort` tags; freezes exact active procs and windows for `BA-level-p1..p5`.
 */
class BattleLevelUpAnimInventoryTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_prologue_levelup_anim",
    )

    private fun readProcRange(procs: ByteBuffer, fStart: Int, fEnd: Int, addr: Int): Pair<Int, Int>? {
        var first = -1
        var last = -1
        for (f in fStart..fEnd) {
            val base = f * 0x1B00
            for (i in 0 until 64) {
                if (procs.getInt(base + i * 0x6C) == addr) {
                    if (first == -1) first = f
                    last = f
                    break
                }
            }
        }
        return if (first == -1) null else first to last
    }

    @Test
    fun inventoriesLevelUpAnimProcsCallsAndStatGains() {
        val procs = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("procs.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val unit1 = Files.readAllBytes(runDir.resolve("unit1.watch.bin"))
        val red0 = Files.readAllBytes(runDir.resolve("red0.watch.bin"))
        val calls = Files.readAllLines(runDir.resolve("calls.txt"))

        // Tracecalls recorded exact level-up handoff and teardown.
        assertTrue(calls.any { it.startsWith("call_NewEkrLvlupFan_1_entry 10057 ") })
        assertTrue(calls.any { it.startsWith("call_NewEkrLevelup_1_entry 10075 ") })
        assertTrue(calls.any { it.startsWith("call_EkrLvup_OnEnd_1_entry 10443 ") })

        // Verify all observed level-up procs (0-indexed frames).
        assertEquals(10056 to 10182, readProcRange(procs, 10040, 10500, 0x085B93A0)) // ekrLvupFan
        assertEquals(10074 to 10442, readProcRange(procs, 10040, 10500, 0x0875932C)) // EkrLevelup
        assertEquals(10075 to 10099, readProcRange(procs, 10040, 10500, 0x08759524)) // efxLvupOBJ2
        assertEquals(10099 to 10135, readProcRange(procs, 10040, 10500, 0x08759544)) // efxLvupBGCOL
        assertEquals(10099 to 10133, readProcRange(procs, 10040, 10500, 0x087594F4)) // efxLvupBG2
        assertEquals(10133 to 10153, readProcRange(procs, 10040, 10500, 0x08759484)) // Efxlvupbg
        assertEquals(10166 to 10441, readProcRange(procs, 10040, 10500, 0x087593DC)) // PartsofScroll
        assertEquals(10166 to 10441, readProcRange(procs, 10040, 10500, 0x0875945C)) // Efxleveluphb
        assertEquals(10194 to 10428, readProcRange(procs, 10040, 10500, 0x08759564)) // EkrLvupApfx
        assertEquals(10239 to 10429, readProcRange(procs, 10040, 10500, 0x0875957C)) // eobjLvup

        // Verify Eirika level-up writeback (f10000 -> f10500) and boss defeat.
        assertEquals(1, unit1[10000 * 0x48 + 8].toInt() and 0xFF)
        assertEquals(87, unit1[10000 * 0x48 + 9].toInt() and 0xFF)
        assertEquals(16, unit1[10000 * 0x48 + 0x12].toInt() and 0xFF)
        assertEquals(2, unit1[10500 * 0x48 + 8].toInt() and 0xFF)
        assertEquals(67, unit1[10500 * 0x48 + 9].toInt() and 0xFF)
        assertEquals(17, unit1[10500 * 0x48 + 0x12].toInt() and 0xFF)
        assertEquals(3, red0[10000 * 0x48 + 0x13].toInt() and 0xFF)
        assertEquals(0, red0[10500 * 0x48 + 0x13].toInt() and 0xFF)
    }
}
