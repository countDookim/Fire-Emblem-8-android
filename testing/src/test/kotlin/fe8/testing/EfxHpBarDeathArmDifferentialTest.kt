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
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Verifies the `next == 0` death arm of `EfxHpBar_DeclineToDeath` against
 * `ram_trace_prologue_levelup_anim` (`f1873..f1875`: generic enemy `NewEfxDead`;
 * `f9625..f9627`: boss `NewEfxDeadEvent`).
 */
class EfxHpBarDeathArmDifferentialTest {
    private val assets: Path = Path.of(System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"))

    private fun findProcOffset(watch: ByteArray, stride: Int, frame: Int, targetScr: Int): Int {
        val base = frame * stride
        val buf = ByteBuffer.wrap(watch).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until stride / 0x6C) {
            val off = base + i * 0x6C
            if (buf.getInt(off) == targetScr) return off
        }
        return -1
    }

    @Test
    @VerifiesPort("EfxHpBar_DeclineToDeath")
    fun deathArmMatchesCapturedEfxDeadAndEfxDeadEvent() {
        val procs = Files.readAllBytes(
            assets.resolve("reference/out/ram_trace_prologue_levelup_anim/procs.watch.bin"),
        )
        val buf = ByteBuffer.wrap(procs).order(ByteOrder.LITTLE_ENDIAN)
        val stride = 6912
        val scrHpBar = 0x085B9604
        val scrDead = 0x085B975C
        val scrDeadEvent = 0x085B9724
        val gAnims0Addr = 0x02028F78
        val gAnims1Addr = 0x02028FC0
        val gAnims2Addr = 0x02029008

        val pool = AnimPool()
        val leftFront = pool.slots[0].apply { state2 = 0 }
        val leftBack = pool.slots[1].apply { state2 = 0 }
        val rightFront = pool.slots[2].apply { state2 = 0x0200 }
        val rightBack = pool.slots[3].apply { state2 = 0x0200 }
        val anims = arrayOf<Anim?>(leftFront, leftBack, rightFront, rightBack)
        val log = mutableListOf<String>()
        val banimValid = booleanArrayOf(true, true)
        var defeatTalk = false
        var deadFront: Anim? = null
        var deadBack: Anim? = null

        val env = object : EfxHpBar.Env {
            override fun roundFlag(anim: Anim): Int = 0
            override fun nextRoundIsRound2(proc: EfxHpBar.ProcEfxHpBar): Boolean = false
            override fun ekrPid(side: Int): Int = if (side == 0) 0x68 else 0x02
            override fun checkBattleDefeatTalk(pid: Int): Boolean = defeatTalk && pid == 0x68
            override fun newEfxDeadEvent(animFront: Anim, animBack: Anim) {
                log += "deadEvent"
                deadFront = animFront
                deadBack = animBack
            }
            override fun playDeathSoundForArena() {
                log += "deathSfx"
            }
            override fun newEfxDead(animFront: Anim, animBack: Anim) {
                log += "dead"
                deadFront = animFront
                deadBack = animBack
            }
            override fun setBanimValid(side: Int, valid: Boolean) {
                banimValid[side] = valid
            }
        }

        // Generic enemy kill (f1873 -> f1875): spawns ProcScr_efxDead (0x085B975C).
        val genHpOff = findProcOffset(procs, stride, 1873, scrHpBar)
        assertTrue(genHpOff >= 0)
        assertEquals(0x085B9614, buf.getInt(genHpOff + 0x04))
        assertEquals(1, buf.getInt(genHpOff + 0x4C))
        assertEquals(0, buf.getInt(genHpOff + 0x50))
        assertEquals(30, buf.getInt(genHpOff + 0x54))
        assertEquals(1, buf.getInt(genHpOff + 0x58))
        assertEquals(gAnims2Addr, buf.getInt(genHpOff + 0x5C))
        assertEquals(gAnims0Addr, buf.getInt(genHpOff + 0x60))
        assertEquals(gAnims0Addr, buf.getInt(genHpOff + 0x64))

        val genDeadOff = findProcOffset(procs, stride, 1874, scrDead)
        assertTrue(genDeadOff >= 0)
        assertEquals(-1, findProcOffset(procs, stride, 1874, scrDeadEvent))
        assertEquals(gAnims0Addr, buf.getInt(genDeadOff + 0x5C))
        assertEquals(gAnims1Addr, buf.getInt(genDeadOff + 0x60))

        val genHpNextOff = findProcOffset(procs, stride, 1875, scrHpBar)
        assertTrue(genHpNextOff >= 0)
        assertEquals(0x085B961C, buf.getInt(genHpNextOff + 0x04))
        assertEquals(1, buf.getShort(genHpNextOff + 0x2E).toInt())

        val hpGen = EfxHpBar(env, anims, IntArray(2)) { 0 }
        hpGen.hitNow[0] = 1
        val genericProc = EfxHpBar.ProcEfxHpBar().apply {
            animMainThis = leftFront
            animMainOther = rightFront
            animThis = leftFront
            thisHp = buf.getInt(genHpOff + 0x4C)
            next = buf.getInt(genHpOff + 0x50)
            diff = buf.getInt(genHpOff + 0x48)
            cur = buf.getShort(genHpOff + 0x2E).toInt()
            timer = buf.getShort(genHpOff + 0x2C).toInt()
            timer2 = buf.getInt(genHpOff + 0x54)
            finished = buf.getInt(genHpOff + 0x58) != 0
            scrCur = 2
        }
        assertTrue(hpGen.step(genericProc))
        assertTrue(genericProc.broken)
        assertEquals(listOf("deathSfx", "dead"), log)
        assertSame(leftFront, deadFront)
        assertSame(leftBack, deadBack)
        assertSame(leftFront, genericProc.animMainThis)
        assertSame(rightFront, genericProc.animMainOther)
        assertEquals(1, hpGen.hpLutOff[0])
        assertEquals(0, hpGen.hitNow[0])
        assertFalse(banimValid[0])
        assertTrue(banimValid[1])
        assertTrue(hpGen.step(genericProc))
        assertEquals(3, genericProc.scrCur)
        assertEquals(buf.getShort(genHpNextOff + 0x2E).toInt(), genericProc.cur)

        // Boss kill (f9625 -> f9627): spawns ProcScr_efxDeadEvent (0x085B9724).
        val bossHpOff = findProcOffset(procs, stride, 9625, scrHpBar)
        assertTrue(bossHpOff >= 0)
        assertEquals(0x085B9614, buf.getInt(bossHpOff + 0x04))
        assertEquals(3, buf.getInt(bossHpOff + 0x4C))
        assertEquals(0, buf.getInt(bossHpOff + 0x50))
        assertEquals(30, buf.getInt(bossHpOff + 0x54))
        assertEquals(1, buf.getInt(bossHpOff + 0x58))
        assertEquals(gAnims2Addr, buf.getInt(bossHpOff + 0x5C))
        assertEquals(gAnims0Addr, buf.getInt(bossHpOff + 0x60))
        assertEquals(gAnims0Addr, buf.getInt(bossHpOff + 0x64))

        val bossDeadOff = findProcOffset(procs, stride, 9626, scrDeadEvent)
        assertTrue(bossDeadOff >= 0)
        assertEquals(gAnims0Addr, buf.getInt(bossDeadOff + 0x5C))
        assertEquals(gAnims1Addr, buf.getInt(bossDeadOff + 0x60))

        val bossHpNextOff = findProcOffset(procs, stride, 9627, scrHpBar)
        assertTrue(bossHpNextOff >= 0)
        assertEquals(0x085B961C, buf.getInt(bossHpNextOff + 0x04))
        assertEquals(1, buf.getShort(bossHpNextOff + 0x2E).toInt())

        log.clear()
        banimValid[0] = true
        deadFront = null
        deadBack = null
        defeatTalk = true
        val hpBoss = EfxHpBar(env, anims, IntArray(2)) { 0 }
        hpBoss.hitNow[0] = 1
        val bossProc = EfxHpBar.ProcEfxHpBar().apply {
            animMainThis = leftFront
            animMainOther = rightFront
            animThis = leftFront
            thisHp = buf.getInt(bossHpOff + 0x4C)
            next = buf.getInt(bossHpOff + 0x50)
            diff = buf.getInt(bossHpOff + 0x48)
            cur = buf.getShort(bossHpOff + 0x2E).toInt()
            timer = buf.getShort(bossHpOff + 0x2C).toInt()
            timer2 = buf.getInt(bossHpOff + 0x54)
            finished = buf.getInt(bossHpOff + 0x58) != 0
            scrCur = 2
        }
        assertTrue(hpBoss.step(bossProc))
        assertTrue(bossProc.broken)
        assertEquals(listOf("deadEvent"), log)
        assertSame(leftFront, deadFront)
        assertSame(leftBack, deadBack)
        assertSame(leftFront, bossProc.animMainThis)
        assertSame(rightFront, bossProc.animMainOther)
        assertEquals(1, hpBoss.hpLutOff[0])
        assertEquals(0, hpBoss.hitNow[0])
        assertTrue(banimValid[0])
        assertTrue(hpBoss.step(bossProc))
        assertEquals(3, bossProc.scrCur)
        assertEquals(buf.getShort(bossHpNextOff + 0x2E).toInt(), bossProc.cur)
    }
}
