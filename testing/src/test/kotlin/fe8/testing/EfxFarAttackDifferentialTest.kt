package fe8.testing

import fe8.game.bm.EfxFarAttack
import gba.core.VerifiesPort
import gbafe.anim.Anim
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential verification for `BA-p2e` (`EfxFarAttack`) against `ram_trace_banim_far_attack`
 * (`call_sub_80534AC_1..12` in `calls.txt`).
 */
class EfxFarAttackDifferentialTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_banim_far_attack",
    )

    private class FakeEnv(
        val anims: Array<Anim?>,
        val pos: Int,
    ) : EfxFarAttack.Env {
        val bgPositions = mutableListOf<Int>()
        var lastFarExist = false
        var lastInitPos = -1
        var dragonCopies = 0
        var bgUpdates = 0

        override fun distanceType(): Int = EfxFarAttack.EKR_DISTANCE_FAR
        override fun animPosition(anim: Anim): Int = pos
        override fun anim(index: Int): Anim? = anims[index]
        override fun ekrXPosReal(side: Int): Int = if (side == 0) 64 else 176
        override fun setBgPosition(value: Int) { bgPositions.add(value) }
        override fun setFarAttackExist(value: Boolean) { lastFarExist = value }
        override fun setInitPosReal(value: Int) { lastInitPos = value }
        override fun copyDragonTm(x: Int) { dragonCopies++ }
        override fun updateBgPositions(x: Int) { bgUpdates++ }
    }

    @Test
    @VerifiesPort(
        "NewEfxFarAttackWithDistance",
        "sub_80534AC",
        "sub_80534E4",
        "sub_8053514",
        "sub_8053584",
    )
    fun matchesFarCameraPanAgainstCapture() {
        val calls = Files.readAllLines(runDir.resolve("calls.txt"))
        val recordedXs = calls
            .filter { it.startsWith("call_sub_80534AC_") && it.contains("_entry ") }
            .take(12)
            .map { line ->
                val raw = line.split(" ")[4].toLong(16).toInt()
                raw
            }
        assertEquals(12, recordedXs.size)

        val anims = arrayOf<Anim?>(Anim(), Anim(), Anim(), Anim())
        val env = FakeEnv(anims, pos = EfxFarAttack.POS_R)
        val proc = EfxFarAttack.newEfxFarAttackWithDistance(env, anims[2]!!, arg = -1)
        assertNotNull(proc)
        assertTrue(env.lastFarExist)
        assertEquals(0, env.bgPositions.single())

        val producedXs = mutableListOf<Int>()
        EfxFarAttack.initOffset(env, proc!!)
        assertTrue(proc.broken)
        producedXs.add(64 - anims[0]!!.xPosition)

        proc.broken = false
        while (!proc.broken) {
            EfxFarAttack.panHalf1(env, proc)
            producedXs.add(64 - anims[0]!!.xPosition)
        }
        assertEquals(1, proc.timer)

        proc.broken = false
        while (!proc.broken) {
            EfxFarAttack.panHalf2(env, proc)
            producedXs.add(64 - anims[0]!!.xPosition)
        }
        assertEquals(recordedXs, producedXs)
        assertFalse(env.lastFarExist)
        assertEquals(EfxFarAttack.POS_L, env.lastInitPos)
        assertEquals(12, env.dragonCopies)
        assertEquals(12, env.bgUpdates)
    }
}
