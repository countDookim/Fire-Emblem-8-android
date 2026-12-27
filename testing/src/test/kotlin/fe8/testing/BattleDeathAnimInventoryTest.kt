package fe8.testing

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Capture inventory for `BA-death-inv` over `ram_trace_prologue_kill_anim` (`BA-death-cap`).
 *
 * Zero `@VerifiesPort` tags: records which `src/banim-efxdeath.c` procs and callbacks execute
 * during Seth's melee kill of Soldier 1 with full battle animations ON.
 */
class BattleDeathAnimInventoryTest {
    @Test
    fun inventoriesDeathAnimationProcsAndBlendFade() {
        val runDir = Path.of(
            System.getenv("FE8_ASSETS")
                ?: error("FE8_ASSETS not set"),
            "reference/out/ram_trace_prologue_kill_anim",
        )
        val calls = Files.readAllLines(runDir.resolve("calls.txt"))
        assertTrue(calls.any { it.startsWith("call_NewEfxDead_1_entry 1968 ") })
        assertTrue(calls.any { it.startsWith("call_NewEfxDeadPika_1_entry 1969 ") })
        assertTrue(calls.any { it.startsWith("call_NewEfxDeadAlpha_1_entry 1999 ") })
        // Generic Soldier has no defeat talk quote, so NewEfxDeadEvent never executes.
        assertTrue(calls.none { it.contains("NewEfxDeadEvent") })

        val procs = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("procs.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val io = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("displayio.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val frames = procs.capacity() / 0x1B00

        fun activeRange(scriptAddr: Int): Pair<Int, Int>? {
            var first = -1
            var last = -1
            for (f in 1..frames) {
                val base = (f - 1) * 0x1B00
                var found = false
                for (i in 0 until 64) {
                    if (procs.getInt(base + i * 0x6C) == scriptAddr) {
                        found = true
                        break
                    }
                }
                if (found) {
                    if (first == -1) first = f
                    last = f
                }
            }
            return if (first == -1) null else first to last
        }

        assertEquals(null, activeRange(0x085B9724)) // ProcScr_efxDeadEvent
        assertEquals(1968 to 2019, activeRange(0x085B975C)) // ProcScr_efxDead
        assertEquals(1969 to 2011, activeRange(0x085B977C)) // ProcScr_efxDeadPika
        assertEquals(1999 to 2063, activeRange(0x085B9794)) // ProcScr_efxDeadAlpha

        // Verify BLDCNT and BLDALPHA fade start, midpoint, end, and restore.
        assertEquals(0x3C02, io.getShort((1998 - 1) * 0x60 + 0x50).toInt() and 0xFFFF)
        assertEquals(0x2C00, io.getShort((2000 - 1) * 0x60 + 0x50).toInt() and 0xFFFF)
        assertEquals(0x1010, io.getShort((2000 - 1) * 0x60 + 0x52).toInt() and 0xFFFF)
        assertEquals(0x1008, io.getShort((2031 - 1) * 0x60 + 0x52).toInt() and 0xFFFF)
        assertEquals(0x1000, io.getShort((2063 - 1) * 0x60 + 0x52).toInt() and 0xFFFF)
        assertEquals(0x0010, io.getShort((2064 - 1) * 0x60 + 0x52).toInt() and 0xFFFF)
    }
}
