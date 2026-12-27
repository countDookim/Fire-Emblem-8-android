package fe8.testing

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Capture inventory for `BA-i9` over `ram_trace_prologue_attack_gfx` and
 * `ram_trace_prologue_battle_gfx` (`BA-cap1`).
 *
 * Zero `@VerifiesPort` tags: records core melee main-loop, gauge, dispUP, and ChienCHR spans
 * to freeze `BA-p9e`, `BA-p9f`, `BA-p9g`, and `BA-p9h`.
 */
class BattleRenderPipelineInventoryTest {
    @Test
    fun inventoriesCoreBattleMainLoopAndRenderProcs() {
        val base = Path.of(
            System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
            "reference/out",
        )
        val atkDir = base.resolve("ram_trace_prologue_attack_gfx")
        val batDir = base.resolve("ram_trace_prologue_battle_gfx")

        val atkProcs = ByteBuffer.wrap(Files.readAllBytes(atkDir.resolve("procs.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val batProcs = ByteBuffer.wrap(Files.readAllBytes(batDir.resolve("procs.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)

        assertEquals(1464 to 1495, procSpan(atkProcs, 1463, 2038, 0x085B9AD4)) // Starting
        assertEquals(1464 to 2026, procSpan(atkProcs, 1463, 2038, 0x085B9358)) // Deamon
        assertEquals(1480 to 2000, procSpan(atkProcs, 1463, 2038, 0x085B95EC)) // DispUP
        assertEquals(1480 to 2008, procSpan(atkProcs, 1463, 2038, 0x085B93B8)) // Gauge
        assertEquals(1496 to 1988, procSpan(atkProcs, 1463, 2038, 0x085B9378)) // Battle
        assertEquals(1750 to 1752, procSpan(atkProcs, 1463, 2038, 0x085B9D94)) // ChienCHR
        assertEquals(1989 to 2027, procSpan(atkProcs, 1463, 2038, 0x085B9B1C)) // BattleEnding

        assertEquals(14853 to 14855, procSpan(batProcs, 14429, 15120, 0x085B9D94)) // ChienCHR
        assertTrue(Files.exists(atkDir.resolve("oam.watch.bin")))
        assertTrue(Files.exists(atkDir.resolve("pal.watch.bin")))
        assertTrue(Files.exists(atkDir.resolve("displayio.watch.bin")))
        assertTrue(Files.exists(atkDir.resolve("anims.watch.bin")))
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
