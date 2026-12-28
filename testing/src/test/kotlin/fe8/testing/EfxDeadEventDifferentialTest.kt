package fe8.testing

import fe8.game.bm.EfxDeadEvent
import gba.core.VerifiesPort
import gbafe.anim.Anim
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential verification for `BA-death-p1` (`EfxDeadEvent`) against the boss defeat-talk
 * window (`f9626..f9809`) in `ram_trace_prologue_levelup_anim`.
 */
class EfxDeadEventDifferentialTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_prologue_levelup_anim",
    )

    private fun readDeadEvent(procs: ByteBuffer, frame: Int): Pair<Int, Int>? {
        val base = frame * 0x1B00
        for (i in 0 until 64) {
            val slot = base + i * 0x6C
            if (procs.getInt(slot) == 0x085B9724) {
                val cur = procs.getInt(slot + 4)
                val timer = procs.getShort(slot + 0x2C).toInt()
                return cur to timer
            }
        }
        return null
    }

    private class FakeEnv(val otherAnim: Anim) : EfxDeadEvent.Env {
        var bgAndSpellIdle = false
        var banimDone = false
        var windowGone = false
        var eventExists = true
        var lastDeadEventExist = false
        var banimValid = true
        val events = mutableListOf<String>()

        override fun animAnotherSide(anim: Anim): Anim = otherAnim
        override fun animPosition(anim: Anim): Int = if (anim === otherAnim) 1 else 0
        override fun isBgAndSpellIdle(): Boolean = bgAndSpellIdle
        override fun isBanimDone(pos: Int): Boolean = banimDone
        override fun distanceType(): Int = EfxDeadEvent.EKR_DISTANCE_CLOSE
        override fun initPosReal(): Int = 1
        override fun setDeadEventExist(value: Boolean) {
            lastDeadEventExist = value
            events.add("deadEvt:$value")
        }
        override fun startFarAttack(ais: Anim, dir: Int) { events.add("far:$dir") }
        override fun startWindowAppear(direction: Int, duration: Int) {
            events.add("win:$direction,$duration")
        }
        override fun startNamewinAppear(direction: Int, duration: Int, unk: Int) {
            events.add("name:$direction,$duration,$unk")
        }
        override fun isWindowAppearGone(): Boolean = windowGone
        override fun enableGauge() { events.add("enGauge") }
        override fun asyncDispUp() { events.add("async") }
        override fun clearAndResetBg0() { events.add("clrBg0") }
        override fun gaugeSet4C50() { events.add("set4c50") }
        override fun displayDefeatTalkForPos(pos: Int) { events.add("talk:$pos") }
        override fun battleEventEngineExists(): Boolean = eventExists
        override fun playDeathSoundForArena() { events.add("sfx") }
        override fun startEfxDead(anim1: Anim, anim2: Anim) { events.add("efxDead") }
        override fun prepareScreenFx() { events.add("prepFx") }
        override fun setBanimValid(pos: Int, valid: Boolean) {
            banimValid = valid
            events.add("valid:$pos=$valid")
        }
        override fun enableBg0Sync() { events.add("syncBg0") }
        override fun disableGauge() { events.add("disGauge") }
        override fun unAsyncDispUp() { events.add("unAsync") }
        override fun gaugeClr4C50() { events.add("clr4c50") }
    }

    @Test
    @VerifiesPort(
        "NewEfxDeadEvent",
        "sub_8052DFC",
        "sub_8052E7C",
        "sub_8052EAC",
        "sub_8052F24",
        "sub_8052F84",
    )
    fun matchesBossDefeatTalkSequenceAgainstCapture() {
        val procs = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("procs.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)

        // Check captured ProcScr_efxDeadEvent transitions in ram_trace_prologue_levelup_anim.
        assertEquals(0x085B9734 to 24, readDeadEvent(procs, 9626))
        assertEquals(0x085B9734 to 7, readDeadEvent(procs, 9639))
        assertEquals(0x085B973C to 8, readDeadEvent(procs, 9640))
        assertEquals(0x085B9744 to 8, readDeadEvent(procs, 9641))
        assertEquals(0x085B974C to 8, readDeadEvent(procs, 9651))
        assertEquals(0x085B9754 to 8, readDeadEvent(procs, 9801))
        assertEquals(null, readDeadEvent(procs, 9810))

        val anim1 = Anim()
        val anim2 = Anim()
        val other = Anim()
        val env = FakeEnv(other)

        val proc = EfxDeadEvent.newEfxDeadEvent(env, anim1, anim2)
        assertTrue(env.lastDeadEventExist)
        assertEquals(anim1, proc.anim1)
        assertEquals(anim2, proc.anim2)

        // sub_8052DFC waits until idle & done, then sets timer = 7 (matching f9639).
        EfxDeadEvent.waitAnimDone(env, proc)
        assertFalse(proc.broken)
        env.bgAndSpellIdle = true
        env.banimDone = true
        EfxDeadEvent.waitAnimDone(env, proc)
        assertTrue(proc.broken)
        assertEquals(readDeadEvent(procs, 9639)!!.second, proc.timer)

        // sub_8052E7C increments timer to 8 (matching f9640) and opens windows.
        proc.broken = false
        EfxDeadEvent.openWindows(env, proc)
        assertTrue(proc.broken)
        assertEquals(readDeadEvent(procs, 9640)!!.second, proc.timer)
        assertTrue(env.events.contains("win:1,7"))
        assertTrue(env.events.contains("name:1,7,0"))

        // sub_8052EAC waits for windows, prepares BG0/gauge, calls defeat talk (f9641..f9650).
        proc.broken = false
        EfxDeadEvent.startDefeatTalk(env, proc)
        assertFalse(proc.broken)
        env.windowGone = true
        EfxDeadEvent.startDefeatTalk(env, proc)
        assertTrue(proc.broken)
        assertTrue(env.events.contains("clrBg0"))
        assertTrue(env.events.contains("talk:0"))

        // sub_8052F24 waits for battle event engine, then starts efxDead & closes windows.
        proc.broken = false
        EfxDeadEvent.finishDefeatTalk(env, proc)
        assertFalse(proc.broken)
        env.eventExists = false
        EfxDeadEvent.finishDefeatTalk(env, proc)
        assertTrue(proc.broken)
        assertFalse(env.banimValid)
        assertTrue(env.events.contains("efxDead"))
        assertTrue(env.events.contains("win:0,7"))
        assertTrue(env.events.contains("name:0,7,0"))
        assertTrue(env.events.contains("disGauge"))

        // sub_8052F84 waits for closing windows, clears gEkrDeadEventExist (f9801..f9809).
        proc.broken = false
        env.windowGone = false
        EfxDeadEvent.waitWindowsClosed(env, proc)
        assertFalse(proc.broken)
        env.windowGone = true
        EfxDeadEvent.waitWindowsClosed(env, proc)
        assertTrue(proc.broken)
        assertFalse(env.lastDeadEventExist)
    }
}
