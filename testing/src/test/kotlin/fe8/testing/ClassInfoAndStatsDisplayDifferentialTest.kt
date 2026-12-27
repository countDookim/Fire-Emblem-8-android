package fe8.testing

import fe8.game.opinfo.ClassInfoDisplay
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
 * Differential verification for `BA-reel-p6` (`ClassInfoDisplay`) against
 * `ram_trace_title_idle_reel`.
 */
class ClassInfoAndStatsDisplayDifferentialTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_title_idle_reel",
    )

    private fun hasProc(frame: Int, addr: Int): Boolean {
        val ew = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("f%05d.ewram.bin".format(frame))))
            .order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until 64) {
            if (ew.getInt(0x24E68 + i * 0x6C) == addr) return true
        }
        return false
    }

    private class FakeEnv : ClassInfoDisplay.Env {
        val events = mutableListOf<String>()
        var lastWin = -1 to -1
        var lastX = -1
        val rounds = mutableListOf<Int>()
        var blocksEnded = 0
        var blocking = false
        var modeSet = -1
        val pips = mutableListOf<Triple<Int, Int, Int>>()

        override fun initShowcaseResources(proc: ClassInfoDisplay.DisplayProcState) {
            events.add("init")
        }
        override fun setWin0Box(top: Int, bottom: Int) { lastWin = top to bottom }
        override fun setAnimAndTerrainPos(x: Int) { lastX = x }
        override fun updateMiniAnimRound(roundType: Int) { rounds.add(roundType) }
        override fun endMiniAnimBlock() { blocksEnded++ }
        override fun isMiniAnimBlocking(): Boolean = blocking
        override fun teardownShowcaseResources() { events.add("teardown") }
        override fun setClassReelMode(mode: Int) { modeSet = mode }
        override fun putGaugePip(x: Int, y: Int, pipLevel: Int) {
            pips.add(Triple(x, y, pipLevel))
        }
    }

    @Test
    @VerifiesPort(
        "StartClassAnimDisplay",
        "ClassInfoDisplay_Init",
        "ClassInfoDisplay_LoopWindowIn",
        "ClassInfoDisplay_ExecScript",
        "ClassInfoDisplay_LoopScript",
        "ClassInfoDisplay_OnEnd",
        "StartClassStatsDisplay",
        "ClassStatsDisplay_Loop",
    )
    fun matchesClassInfoAndStatsDisplayAgainstCapture() {
        // Confirm gProcScr_ClassInfoDisplay (0x08A2F088) and gProcScr_opinfogaugedraw (0x08A2F138).
        assertTrue(hasProc(1860, 0x08A2F088))
        assertTrue(hasProc(1860, 0x08A2F138))
        assertTrue(hasProc(9720, 0x08A2F088))
        assertFalse(hasProc(9780, 0x08A2F088))

        val script = listOf(
            ClassInfoDisplay.ScriptStep(ClassInfoDisplay.OP_HIT_CLOSE),
            ClassInfoDisplay.ScriptStep(ClassInfoDisplay.OP_WAIT_FRAMES, extra = 3),
            ClassInfoDisplay.ScriptStep(ClassInfoDisplay.OP_ROUND_END),
            ClassInfoDisplay.ScriptStep(ClassInfoDisplay.OP_END),
        )
        val env = FakeEnv()
        val proc = ClassInfoDisplay.startClassAnimDisplay(
            classReelEnt = 0x08A20001,
            script = script,
            stats = intArrayOf(35, 8, 5, 0, 12, 7),
        )
        ClassInfoDisplay.init(env, proc)
        assertEquals(240, proc.unk46)

        // LoopWindowIn opens 0..160 over 21 ticks, clamping X to 180.
        for (tick in 0..20) {
            ClassInfoDisplay.loopWindowIn(env, proc)
            if (tick < 20) assertFalse(proc.broken)
        }
        assertTrue(proc.broken)
        assertEquals(0 to 160, env.lastWin)
        assertEquals(180, env.lastX)

        // ExecScript & LoopScript
        proc.broken = false
        ClassInfoDisplay.execScript(env, proc)
        assertEquals(listOf(ClassInfoDisplay.ANIM_ROUND_HIT_CLOSE), env.rounds)
        ClassInfoDisplay.loopScript(env, proc)
        assertEquals(1, proc.scriptIndex)

        proc.broken = false
        ClassInfoDisplay.execScript(env, proc)
        ClassInfoDisplay.loopScript(env, proc)
        ClassInfoDisplay.loopScript(env, proc)
        assertFalse(proc.broken)
        ClassInfoDisplay.loopScript(env, proc)
        assertTrue(proc.broken)
        assertEquals(2, proc.scriptIndex)

        proc.broken = false
        env.blocking = false
        ClassInfoDisplay.loopScript(env, proc)
        assertFalse(proc.broken)
        env.blocking = true
        ClassInfoDisplay.loopScript(env, proc)
        assertTrue(proc.broken)
        assertEquals(3, proc.scriptIndex)

        ClassInfoDisplay.execScript(env, proc)
        assertEquals(10, proc.gotoLabel)

        // Stats display clamps 35 -> 30 (7 full pips + 1 remainder pip of 2).
        val statsProc = ClassInfoDisplay.startClassStatsDisplay(proc)
        ClassInfoDisplay.statsDisplayLoop(env, statsProc)
        val row0 = env.pips.filter { it.second == 16 }
        assertEquals(8, row0.size)
        assertEquals(4, row0.first().third)
        assertEquals(2, row0.last().third)

        // OnEnd
        ClassInfoDisplay.onEnd(env)
        assertTrue(env.events.contains("teardown"))
        assertEquals(2, env.modeSet)
    }
}
