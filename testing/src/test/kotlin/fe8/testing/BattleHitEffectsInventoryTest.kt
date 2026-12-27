package fe8.testing

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Capture inventory for `BA-i6` over `ram_trace_prologue_attack_gfx` and
 * `ram_trace_prologue_battle_gfx` (`BA-cap1`).
 *
 * Zero `@VerifiesPort` tags: freezes proc spans for `BA-p6a`, `BA-p6b`, `BA-p6c`, and confirms
 * PSG register write logs exist for `BA-p3e`.
 */
class BattleHitEffectsInventoryTest {
    @Test
    fun inventoriesHitEffectsAndPsgEvidenceAcrossBaCap1() {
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

        // Attack hit effects (Eirika vs Soldier).
        assertEquals(1505 to 1994, procSpan(atkProcs, 1463, 2038, 0x085B9A34)) // StatusUnit
        assertEquals(1577 to 1793, procSpan(atkProcs, 1463, 2038, 0x085B99E4)) // FlashUnit
        assertEquals(1577 to 1790, procSpan(atkProcs, 1463, 2038, 0x085B9994)) // FlashHPBar
        assertEquals(1577 to 1803, procSpan(atkProcs, 1463, 2038, 0x085B98B4)) // HitQuake
        assertEquals(1577 to 1809, procSpan(atkProcs, 1463, 2038, 0x085D8DC4)) // NormalEffect
        assertEquals(1581 to 1806, procSpan(atkProcs, 1463, 2038, 0x085D8DDC)) // NormalEffectBG
        assertEquals(1578 to 1790, procSpan(atkProcs, 1463, 2038, 0x085B98CC)) // FlashBG

        // Scripted Seth vs Valter hit/miss effects.
        assertEquals(14648 to 15041, procSpan(batProcs, 14429, 15120, 0x085B9A34)) // StatusUnit
        assertEquals(14730 to 14741, procSpan(batProcs, 14429, 15120, 0x085D8D44)) // DamageMoji
        assertEquals(14731 to 14785, procSpan(batProcs, 14429, 15120, 0x085D8D5C)) // DamageMojiOBJ
        assertEquals(14731 to 14991, procSpan(batProcs, 14429, 15120, 0x085B989C)) // efxQuake
        assertEquals(14890 to 14898, procSpan(batProcs, 14429, 15120, 0x085B99E4)) // FlashUnit
        assertEquals(14890 to 14895, procSpan(batProcs, 14429, 15120, 0x085B9994)) // FlashHPBar
        assertEquals(14890 to 14908, procSpan(batProcs, 14429, 15120, 0x085B98B4)) // HitQuake

        // Audio / PSG evidence exists for BA-p3e.
        assertTrue(Files.size(atkDir.resolve("psg_writes.txt")) > 0L)
        assertTrue(Files.size(atkDir.resolve("audio.s16")) > 0L)
        assertTrue(Files.size(batDir.resolve("psg_writes.txt")) > 0L)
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
