package fe8.testing

import fe8.game.bm.EfxCriticalAndRoundChecks
import gba.core.VerifiesPort
import gbafe.anim.Anim
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential verification for `BA-p2d` (crit & round-check subset) against
 * `ram_trace_banim_left_exp_and_bg` (`f1885..f1904`).
 */
class EfxCriticalAndRoundChecksDifferentialTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_banim_left_exp_and_bg",
    )

    private fun readTimer(procs: ByteBuffer, frame: Int, addr: Int): Int? {
        val base = frame * 0x1B00
        for (i in 0 until 64) {
            val slot = base + i * 0x6C
            if (procs.getInt(slot) == addr) return procs.getShort(slot + 0x2C).toInt()
        }
        return null
    }

    private class FakeEnv(val otherAnim: Anim) : EfxCriticalAndRoundChecks.Env {
        val events = mutableListOf<String>()
        var roundFlag = 0

        override fun animAnotherSide(anim: Anim): Anim = otherAnim
        override fun roundFlagByAnim(anim: Anim): Int = roundFlag
        override fun clearBg1Position() { events.add("clrBg1Pos") }
        override fun startPierceCriticalEffect(anim: Anim) { events.add("pierce") }
        override fun registerCriticalBgGfx(size: Int) { events.add("gfx:$size") }
        override fun registerCriticalBgPal(size: Int) { events.add("pal:$size") }
        override fun writeCriticalBgMap(anim: Anim) { events.add("tsa") }
        override fun setSomeColorEffect() { events.add("blend") }
        override fun onStartCriticalBgAndCol(anim: Anim) { events.add("bg+col") }
    }

    @Test
    @VerifiesPort(
        "CheckRound1",
        "CheckRound2",
        "CheckRoundCrit",
        "NewEfxPierceCritical",
        "efxCriricalEffectMain",
        "NewEfxCriricalEffectBG",
        "NewEfxCriricalEffectBGCOL",
    )
    fun matchesCriticalEffectAndRoundChecksAgainstCapture() {
        val procs = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("procs.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)

        // Confirm captured crit proc lifecycle f1885..f1904 in ram_trace_banim_left_exp_and_bg.
        assertEquals(0, readTimer(procs, 1885, 0x085D8D74))
        assertEquals(1, readTimer(procs, 1886, 0x085D8D74))
        assertEquals(0, readTimer(procs, 1886, 0x085D8D8C))
        assertEquals(0, readTimer(procs, 1887, 0x085D8DA4))
        assertEquals(17, readTimer(procs, 1903, 0x085D8D74))
        assertEquals(null, readTimer(procs, 1904, 0x085D8D74))
        assertEquals(17, readTimer(procs, 1904, 0x085D8D8C))

        // CheckRound1 / CheckRound2 / CheckRoundCrit
        assertTrue(EfxCriticalAndRoundChecks.checkRound1(6))
        assertTrue(EfxCriticalAndRoundChecks.checkRound1(7))
        assertTrue(EfxCriticalAndRoundChecks.checkRound1(8))
        assertFalse(EfxCriticalAndRoundChecks.checkRound1(1))

        assertTrue(EfxCriticalAndRoundChecks.checkRound2(0))
        assertTrue(EfxCriticalAndRoundChecks.checkRound2(1))
        assertTrue(EfxCriticalAndRoundChecks.checkRound2(9))
        assertFalse(EfxCriticalAndRoundChecks.checkRound2(7))

        val anim = Anim().apply {
            currentRoundType = EfxCriticalAndRoundChecks.ANIM_ROUND_CRIT_CLOSE
        }
        val other = Anim()
        assertTrue(EfxCriticalAndRoundChecks.checkRoundCrit(anim))
        anim.currentRoundType = EfxCriticalAndRoundChecks.ANIM_ROUND_CRIT_FAR
        assertTrue(EfxCriticalAndRoundChecks.checkRoundCrit(anim))
        anim.currentRoundType = EfxCriticalAndRoundChecks.ANIM_ROUND_HIT_CLOSE
        assertFalse(EfxCriticalAndRoundChecks.checkRoundCrit(anim))

        // Non-pierce critical effect matches f1885..f1903 (breaks at timer == 17).
        val env = FakeEnv(other)
        val proc = EfxCriticalAndRoundChecks.newEfxPierceCritical(env, anim)
        assertNotNull(proc)
        assertEquals(listOf("clrBg1Pos"), env.events)

        for (tick in 1..17) {
            EfxCriticalAndRoundChecks.efxCriricalEffectMain(env, proc!!)
            if (tick == 1) {
                assertTrue(env.events.contains("bg+col"))
            }
            if (tick < 17) {
                assertFalse(proc.broken)
            }
        }
        assertTrue(proc!!.broken)
        assertEquals(readTimer(procs, 1903, 0x085D8D74), proc.timer)

        // NewEfxCriricalEffectBG & BGCOL
        env.events.clear()
        val bgProc = EfxCriticalAndRoundChecks.newEfxCriricalEffectBg(env, anim)
        assertEquals(0, bgProc.timer)
        assertEquals(listOf("gfx:8192", "pal:32", "tsa", "blend"), env.events)

        val colProc = EfxCriticalAndRoundChecks.newEfxCriricalEffectBgCol(anim)
        assertEquals(0, colProc.timer)
        assertEquals(0, colProc.frame)
        assertEquals(-1, EfxCriticalAndRoundChecks.CRITICAL_BGCOL_FRAMES.last())
        assertEquals(0xF, EfxCriticalAndRoundChecks.CRITICAL_BGCOL_FRAMES[30])
    }
}
