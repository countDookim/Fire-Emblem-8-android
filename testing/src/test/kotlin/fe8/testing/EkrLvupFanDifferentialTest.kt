package fe8.testing

import fe8.game.bm.EkrLvupFan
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
 * Differential verification for `BA-level-p1` (`EkrLvupFan`, `ekrBattleLvupHanlder`,
 * `ekrBattle_ExecEkrLvup`, `ekrBattle_WaitEkrLvupIdle`, `CheckEkrLvupDone`) against
 * `ram_trace_prologue_levelup_anim` (`BA-level-cap`).
 */
class EkrLvupFanDifferentialTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_prologue_levelup_anim",
    )

    private fun readProcPresent(procs: ByteBuffer, frame: Int, addr: Int): Boolean {
        val base = frame * 0x1B00
        for (i in 0 until 64) {
            if (procs.getInt(base + i * 0x6C) == addr) return true
        }
        return false
    }

    private fun readProcTimer(procs: ByteBuffer, frame: Int, addr: Int): Int? {
        val base = frame * 0x1B00
        for (i in 0 until 64) {
            val slot = base + i * 0x6C
            if (procs.getInt(slot) == addr) {
                return procs.getShort(slot + 0x2C).toInt()
            }
        }
        return null
    }

    private class FakeEnv(
        val expPrev: IntArray,
        val expGain: IntArray,
        val anims: IntArray,
    ) : EkrLvupFan.Env {
        val seVolumes = mutableListOf<Int>()
        val sfxPlayed = mutableListOf<Pair<Int, Int>>()
        val posPlayed = mutableListOf<Triple<Int, Int, Int>>()
        var bg1Cleared = 0
        val gaugeSetup44 = mutableListOf<Int>()
        var bgPriorities: List<Int>? = null
        var win0Box: List<Int>? = null
        var startedLevelupAnim: Int = -1
        var levelupFinished: Boolean = false
        var endedLevelup: Int = 0

        override fun banimExpGain(pos: Int): Int = expGain[pos]
        override fun banimExpPrevious(pos: Int): Int = expPrev[pos]
        override fun setSeVolume(volume: Int) {
            seVolumes.add(volume)
        }
        override fun efxPlaySe(songId: Int, volume: Int) {
            sfxPlayed.add(songId to volume)
        }
        override fun m4aPlayWithPositionCtrl(songId: Int, x: Int, flag: Int) {
            posPlayed.add(Triple(songId, x, flag))
        }
        override fun spellFxClearBg1() {
            bg1Cleared++
        }
        override fun ekrGaugeSetup44(value: Int) {
            gaugeSetup44.add(value)
        }
        override fun setBgPriorities(bg0: Int, bg1: Int, bg2: Int, bg3: Int) {
            bgPriorities = listOf(bg0, bg1, bg2, bg3)
        }
        override fun setWin0Box(left: Int, top: Int, right: Int, bottom: Int) {
            win0Box = listOf(left, top, right, bottom)
        }
        override fun animSlot(index: Int): Int = anims[index]
        override fun newEkrLevelup(animPtr: Int) {
            startedLevelupAnim = animPtr
        }
        override fun isLevelupProcFinished(): Boolean = levelupFinished
        override fun endEkrLevelup() {
            endedLevelup++
        }
    }

    @Test
    @VerifiesPort(
        "NewEkrLvlupFan",
        "EkrLvupFanMain",
        "ekrBattleLvupHanlder",
        "ekrBattle_ExecEkrLvup",
        "ekrBattle_WaitEkrLvupIdle",
        "CheckEkrLvupDone",
    )
    fun matchesLevelUpFanfareAndBattleHandoffAgainstCapture() {
        val procs = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("procs.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val calls = Files.readAllLines(runDir.resolve("calls.txt"))

        // Parse r0 (gain=0x50=80) and r1 (total=0xA7=167) from call_NewEkrLvlupFan_1_entry.
        val fanCall = calls.first { it.startsWith("call_NewEkrLvlupFan_1_entry ") }.split(" ")
        val capturedGain = fanCall[3].toInt(16)
        val capturedTotal = fanCall[4].toInt(16)
        val capturedPrev = capturedTotal - capturedGain
        assertEquals(80, capturedGain)
        assertEquals(87, capturedPrev)
        assertEquals(167, capturedTotal)

        // Parse anim pointer (r0 = 0x02029008 = gAnims[2]) from call_NewEkrLevelup_1_entry.
        val lvupCall = calls.first { it.startsWith("call_NewEkrLevelup_1_entry ") }.split(" ")
        val capturedAnimPtr = lvupCall[3].toLong(16).toInt()
        assertEquals(0x02029008, capturedAnimPtr)

        val env = FakeEnv(
            expPrev = intArrayOf(0, capturedPrev),
            expGain = intArrayOf(0, capturedGain),
            anims = intArrayOf(0x02028F78, 0x02028FC0, capturedAnimPtr, 0x02029050),
        )

        // Verify ekrBattleLvupHanlder drives NewEkrLvlupFan at timer 0x18 and EXEC_EKR_LVUP at 0x29.
        val battleProc = EkrLvupFan.BattleProcState()
        var fanProc: EkrLvupFan.FanProcState? = null
        var fanStartTick = -1
        for (tick in 1..0x29) {
            EkrLvupFan.ekrBattleLvupHandler(env, battleProc) {
                fanStartTick = tick
                fanProc = EkrLvupFan.newEkrLvlupFan(env)
            }
        }
        assertEquals(0x18, fanStartTick)
        assertEquals(listOf(0x80), env.seVolumes)
        assertEquals(EkrLvupFan.BattleCallback.EXEC_EKR_LVUP, battleProc.idleCb)
        assertEquals(1, env.bg1Cleared)
        assertEquals(listOf(0), env.gaugeSetup44)
        assertEquals(listOf(0, 1, 2, 3), env.bgPriorities)
        assertEquals(listOf(0, 0, 0xF0, 0xA0), env.win0Box)

        // Verify NewEkrLvlupFan -> EkrLvupFanMain timer matches ProcScr_ekrLvupFan in capture.
        val fp = fanProc!!
        assertEquals(0, fp.timer)
        assertTrue(readProcPresent(procs, 10056, 0x085B93A0))
        assertTrue(readProcPresent(procs, 10182, 0x085B93A0))
        assertFalse(readProcPresent(procs, 10183, 0x085B93A0))

        for (tick in 1..0x74) {
            EkrLvupFan.ekrLvupFanMain(env, fp)
            if (tick == 0x10) {
                assertEquals(listOf(0x5B to 0x100), env.sfxPlayed)
                assertEquals(listOf(Triple(0x5B, 0x78, 0)), env.posPlayed)
            }
            if (tick < 0x74) {
                assertFalse(fp.broken)
            }
        }
        assertTrue(fp.broken)
        assertEquals(listOf(0x80, 0x100), env.seVolumes)
        // Confirm captured timer reached 0x74 inside ProcScr_ekrLvupFan's active window.
        val capturedFinalTimer = readProcTimer(procs, 10182, 0x085B93A0)
        assertEquals(0x74, capturedFinalTimer)

        // Verify ekrBattle_ExecEkrLvup dispatches NewEkrLevelup with captured right anim pointer.
        EkrLvupFan.ekrBattleExecEkrLvup(env, battleProc)
        assertEquals(capturedAnimPtr, env.startedLevelupAnim)
        assertEquals(EkrLvupFan.BattleCallback.WAIT_EKR_LVUP_IDLE, battleProc.idleCb)

        // Verify CheckEkrLvupDone and ekrBattle_WaitEkrLvupIdle wait then transition to popup.
        env.levelupFinished = false
        assertFalse(EkrLvupFan.checkEkrLvupDone(env))
        EkrLvupFan.ekrBattleWaitEkrLvupIdle(env, battleProc)
        assertEquals(EkrLvupFan.BattleCallback.WAIT_EKR_LVUP_IDLE, battleProc.idleCb)
        assertEquals(0, env.endedLevelup)

        env.levelupFinished = true
        assertTrue(EkrLvupFan.checkEkrLvupDone(env))
        EkrLvupFan.ekrBattleWaitEkrLvupIdle(env, battleProc)
        assertEquals(1, env.endedLevelup)
        assertEquals(EkrLvupFan.BattleCallback.NEW_EKR_POPUP, battleProc.idleCb)
    }
}
