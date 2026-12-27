package fe8.testing

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Capture inventory for `BA-i10` over `ram_trace_prologue_battle_gfx` (`f14429..f15120`).
 *
 * Zero `@VerifiesPort` tags: records scripted Seth vs Valter pre-battle dialogue, dodge/MISS
 * popup, ending fade, and `ProcScr_ScriptBattleDeamon` completion to freeze `BA-p10a`/`BA-p10b`.
 */
class ScriptedBattleAnimInventoryTest {
    @Test
    fun inventoriesScriptedQuoteMissAndDeamonCompletion() {
        val batDir = Path.of(
            System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
            "reference/out/ram_trace_prologue_battle_gfx",
        )
        val procs = ByteBuffer.wrap(Files.readAllBytes(batDir.resolve("procs.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)

        assertEquals(14430 to 15075, procSpan(procs, 14429, 15120, 0x08591F18)) // ScriptBattle
        assertEquals(14479 to 14630, procSpan(procs, 14429, 15120, 0x08591AF8)) // BattleEvent
        assertEquals(14730 to 14763, procSpan(procs, 14429, 15120, 0x085B9664)) // EfxAvoid
        assertEquals(14731 to 14783, procSpan(procs, 14429, 15120, 0x08758A30)) // subAnimeEmu
        assertEquals(15035 to 15074, procSpan(procs, 14429, 15120, 0x085B9B1C)) // BattleEnding
        assertEquals(15075 to 15091, procSpan(procs, 14429, 15120, 0x0859ADC8)) // BMXFADE
    }

    private fun procSpan(buf: ByteBuffer, start: Int, end: Int, addr: Int): Pair<Int, Int>? {
        var first = -1
        var last = -1
        for (f in start..end) {
            val base = (f - 1) * 0x1B00
            for (i in 0 until 64) {
                if (buf.getInt(base + i * 0x6C) == addr) {
                    if (first == -1) first = f
                    last = f
                    break
                }
            }
        }
        return if (first == -1) null else first to last
    }
}
