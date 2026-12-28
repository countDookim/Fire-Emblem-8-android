package fe8.testing

import fe8.game.bm.EfxHpBar
import gbafe.anim.Anim
import gbafe.anim.AnimPool
import gba.core.VerifiesPort
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Verifies the `next == 0` death arm of `EfxHpBar_DeclineToDeath` against
 * `ram_trace_prologue_levelup_anim` (`f1874`: generic enemy `NewEfxDead`; `f9626`: boss
 * `NewEfxDeadEvent`), and the `CheckRound2` `FAR` arm of `EfxHpBar_MoveCameraOnEnd` against
 * `ram_trace_banim_far_attack` (`f1668`: `gProc_efxFarAttack`).
 */
class EfxHpBarDeathArmDifferentialTest {
    private val assets: Path = Path.of(System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"))

    private fun hasProc(watch: ByteArray, stride: Int, frame: Int, targetScr: Int): Boolean {
        val base = frame * stride
        val buf = ByteBuffer.wrap(watch).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until stride / 0x6C) {
            if (buf.getInt(base + i * 0x6C) == targetScr) return true
        }
        return false
    }

    @Test
    @VerifiesPort("EfxHpBar_DeclineToDeath")
    fun deathArmMatchesCapturedEfxDeadAndEfxDeadEvent() {
        val procs = Files.readAllBytes(
            assets.resolve("reference/out/ram_trace_prologue_levelup_anim/procs.watch.bin"),
        )
        val stride = 6912
        // f1874: efxHPBar finishes and spawns ProcScr_efxDead (0x085B975C) on generic enemy.
        assertTrue(hasProc(procs, stride, 1874, 0x085B9604))
        assertTrue(hasProc(procs, stride, 1874, 0x085B975C))
        assertFalse(hasProc(procs, stride, 1874, 0x085B9724))
        // f9626: efxHPBar finishes and spawns ProcScr_efxDeadEvent (0x085B9724) on boss.
        assertTrue(hasProc(procs, stride, 9626, 0x085B9604))
        assertTrue(hasProc(procs, stride, 9626, 0x085B9724))

        val pool = AnimPool()
        val leftFront = pool.slots[0].apply { state2 = 0 }
        val leftBack = pool.slots[1].apply { state2 = 0 }
        val rightFront = pool.slots[2].apply { state2 = 0x0200 }
        val rightBack = pool.slots[3].apply { state2 = 0x0200 }
        val anims = arrayOf<Anim?>(leftFront, leftBack, rightFront, rightBack)
        val log = mutableListOf<String>()
        val banimValid = booleanArrayOf(true, true)
        var defeatTalk = false

        val env = object : EfxHpBar.Env {
            override fun roundFlag(anim: Anim): Int = 0
            override fun nextRoundIsRound2(proc: EfxHpBar.ProcEfxHpBar): Boolean = false
            override fun ekrPid(side: Int): Int = if (side == 0) 0x68 else 0x02
            override fun checkBattleDefeatTalk(pid: Int): Boolean = defeatTalk && pid == 0x68
            override fun newEfxDeadEvent(animFront: Anim, animBack: Anim) {
                log += "deadEvent"
            }
            override fun playDeathSoundForArena() {
                log += "deathSfx"
            }
            override fun newEfxDead(animFront: Anim, animBack: Anim) {
                log += "dead"
            }
            override fun setBanimValid(side: Int, valid: Boolean) {
                banimValid[side] = valid
            }
        }
        val hp = EfxHpBar(env, anims, IntArray(2)) { 0 }

        // Generic enemy kill: PlayDeathSoundForArena, NewEfxDead, gBanimValid[0] = false.
        val genericProc = EfxHpBar.ProcEfxHpBar().apply {
            animMainThis = leftFront
            next = 0
            cur = 0
            finished = true
            timer2 = 0x1E
        }
        assertTrue(hp.declineToDeath(genericProc))
        assertEquals(listOf("deathSfx", "dead"), log)
        assertFalse(banimValid[0])
        assertTrue(banimValid[1])

        // Boss kill (defeat talk): NewEfxDeadEvent only, gBanimValid stays true.
        log.clear()
        banimValid[0] = true
        defeatTalk = true
        val bossProc = EfxHpBar.ProcEfxHpBar().apply {
            animMainThis = leftFront
            next = 0
            cur = 0
            finished = true
            timer2 = 0x1E
        }
        assertTrue(hp.declineToDeath(bossProc))
        assertEquals(listOf("deadEvent"), log)
        assertTrue(banimValid[0])
    }

    @Test
    @VerifiesPort("EfxHpBar_MoveCameraOnEnd")
    fun moveCameraOnEndFarArmMatchesCapturedFarAttack() {
        val runDir = assets.resolve("reference/out/ram_trace_banim_far_attack")
        val procs = Files.readAllBytes(runDir.resolve("procs.watch.bin"))
        val dist = Files.readAllBytes(runDir.resolve("ekrdist.watch.bin"))
        val stride = 6912
        // f1664: efxHPBar active; f1668: gProc_efxFarAttack starts.
        assertTrue(hasProc(procs, stride, 1664, 0x085B9604))
        assertTrue(hasProc(procs, stride, 1668, 0x085B97C4))
        val capDist = ByteBuffer.wrap(dist).order(ByteOrder.LITTLE_ENDIAN).getShort(1664 * 2).toInt()
        assertEquals(EfxHpBar.EKR_DISTANCE_FAR, capDist)

        val pool = AnimPool()
        val animThis = pool.slots[0].apply { state2 = 0 }
        var spawnedDist = 999
        val env = object : EfxHpBar.Env {
            override fun roundFlag(anim: Anim): Int = 0
            override fun nextRoundIsRound2(proc: EfxHpBar.ProcEfxHpBar): Boolean = true
            override fun distanceType(): Int = capDist
            override fun newEfxFarAttackWithDistance(anim: Anim, distance: Int) {
                spawnedDist = distance
            }
        }
        val hp = EfxHpBar(env, Array(4) { pool.slots[it] }, IntArray(2)) { 0 }
        hp.bgSemaphore = 0
        hp.spellAnimExists = 0
        val proc = EfxHpBar.ProcEfxHpBar().apply { this.animThis = animThis }
        assertTrue(hp.moveCameraOnEnd(proc))
        assertEquals(16, proc.cur)
        assertEquals(-1, spawnedDist)
    }
}
