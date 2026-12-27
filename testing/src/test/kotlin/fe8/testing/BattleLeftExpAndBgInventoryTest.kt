package fe8.testing

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Inventory test for `BA-i4c` over `ram_trace_banim_left_exp_and_bg` (`BA-cap4`).
 * Zero `@VerifiesPort` tags; freezes `BA-p8c` (`gBanimBG != 0` battle background & fades)
 * and documents that `gBanimExpGain[L]` stays 0 in this capture (`BA-p5d` stays blocked).
 */
class BattleLeftExpAndBgInventoryTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_banim_left_exp_and_bg",
    )

    private fun hasProc(procs: ByteBuffer, frame: Int, addr: Int): Boolean {
        val base = frame * 0x1B00
        for (i in 0 until 64) {
            if (procs.getInt(base + i * 0x6C) == addr) return true
        }
        return false
    }

    @Test
    fun inventoriesUniqueBattleBgAndFadeCalls() {
        val procs = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("procs.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val banimBg = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("banimbg.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val expGain = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("expgain.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val calls = Files.readAllLines(runDir.resolve("calls.txt"))

        // PutBanimBG runs twice (r0 = 2) with gBanimBG = 3 (PLAY_ANIMCONF_ON_UNIQUE_BG).
        assertTrue(calls.any { it.startsWith("call_PutBanimBG_1_entry 1678 08075AD8 00000002 ") })
        assertTrue(calls.any { it.startsWith("call_PutBanimBG_2_entry 2531 08075AD8 00000002 ") })

        // EfxChapterMapFadeOUT runs 28 times across entry/exit fades.
        val fadeEntries = calls.count {
            it.startsWith("call_EfxChapterMapFadeOUT_") && it.contains("_entry ")
        }
        assertEquals(28, fadeEntries)

        // Check gBanimBG values (0 outside battle, 3 during unique BG battle).
        val bgValues = (1400 until banimBg.capacity() / 2)
            .map { banimBg.getShort(it * 2).toInt() }
            .toSet()
        assertEquals(setOf(0, 3), bgValues)

        // Check gBanimExpGain[L] (always 0 here) vs [R] (32, 33).
        val leftGains = (1400 until expGain.capacity() / 8)
            .map { expGain.getShort(it * 8 + 4).toInt() }
            .toSet()
        val rightGains = (1400 until expGain.capacity() / 8)
            .map { expGain.getShort(it * 8 + 6).toInt() }
            .toSet()
        assertEquals(setOf(0), leftGains)
        assertEquals(setOf(0, 32, 33), rightGains)

        // Confirm ekrBattleStarting, ekrBattleEnding, and bonus crit procs are active.
        assertTrue(hasProc(procs, 1678, 0x085B9AD4)) // ProcScr_ekrBattleStarting
        assertTrue(hasProc(procs, 2296, 0x085B9B1C)) // ProcScr_ekrBattleEnding
        assertTrue(hasProc(procs, 1885, 0x085D8D74)) // ProcScr_efxCriricalEffect
        assertTrue(hasProc(procs, 1886, 0x085D8D8C)) // ProcScr_efxCriricalEffectBG
        assertTrue(hasProc(procs, 1887, 0x085D8DA4)) // ProcScr_efxCriricalEffectBGCOL
    }
}
