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

    private fun hasProc(frame: Int, addr: Int): Boolean = readProcInt(frame, addr, 0) != null

    private fun readProcInt(frame: Int, addr: Int, off: Int): Int? {
        val ew = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("f%05d.ewram.bin".format(frame))))
            .order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until 64) {
            val base = 0x24E68 + i * 0x6C
            if (ew.getInt(base) == addr) return ew.getInt(base + off)
        }
        return null
    }

    private fun readWin0V(frame: Int): Pair<Int, Int> {
        val io = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("f%05d.io.bin".format(frame))))
            .order(ByteOrder.LITTLE_ENDIAN)
        val win0v = io.getShort(0x44).toInt() and 0xFFFF
        return ((win0v ushr 8) and 0xFF) to (win0v and 0xFF)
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
        // Read captured gProcScr_ClassInfoDisplay (0x08A2F088) & WIN0V regs from f1860/f1920.
        val capEnt = readProcInt(1860, 0x08A2F088, 0x34)!!
        val capScript = readProcInt(1860, 0x08A2F088, 0x38)!!
        val capScriptNext = readProcInt(1920, 0x08A2F088, 0x38)!!
        val capStatsWord = readProcInt(1860, 0x08A2F088, 0x40)!!
        val capUnk46 = (readProcInt(1860, 0x08A2F088, 0x44)!! ushr 16) and 0xFFFF
        val capUnk46End = (readProcInt(1920, 0x08A2F088, 0x44)!! ushr 16) and 0xFFFF
        assertEquals(0x08A2F6C0, capEnt)
        assertEquals(0x08A2F1F8, capScript)
        assertEquals(0x08A2F1FC, capScriptNext)
        assertEquals(222, capUnk46)
        assertEquals(180, capUnk46End)
        assertEquals(68 to 92, readWin0V(1860))
        assertEquals(0 to 160, readWin0V(1920))
        assertTrue(hasProc(1860, 0x08A2F138))
        assertTrue(hasProc(9720, 0x08A2F088))
        assertFalse(hasProc(9780, 0x08A2F088))

        val capStats = intArrayOf(
            capStatsWord and 0xFF,
            (capStatsWord ushr 8) and 0xFF,
            (capStatsWord ushr 16) and 0xFF,
            (capStatsWord ushr 24) and 0xFF,
            12,
            7,
        )
        val script = listOf(
            ClassInfoDisplay.ScriptStep(ClassInfoDisplay.OP_HIT_CLOSE),
            ClassInfoDisplay.ScriptStep(ClassInfoDisplay.OP_WAIT_FRAMES, extra = 3),
            ClassInfoDisplay.ScriptStep(ClassInfoDisplay.OP_ROUND_END),
            ClassInfoDisplay.ScriptStep(ClassInfoDisplay.OP_END),
        )
        val env = FakeEnv()
        val proc = ClassInfoDisplay.startClassAnimDisplay(
            classReelEnt = capEnt,
            script = script,
            stats = capStats,
        )
        ClassInfoDisplay.init(env, proc)
        assertEquals(240, proc.unk46)

        // LoopWindowIn matches captured f1860 WIN0V (68, 92) & X (222), then f1920 (0, 160) & 180.
        for (tick in 0..20) {
            ClassInfoDisplay.loopWindowIn(env, proc)
            if (tick == 2) {
                assertEquals(capUnk46, env.lastX)
            }
            if (tick == 3) {
                assertEquals(68 to 92, env.lastWin)
            }
            if (tick < 20) assertFalse(proc.broken)
        }
        assertTrue(proc.broken)
        assertEquals(readWin0V(1920), env.lastWin)
        assertEquals(capUnk46End, env.lastX)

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

        // Stats display for captured row0 stat (0x10 = 16 -> 4 full pips of level 4).
        val statsProc = ClassInfoDisplay.startClassStatsDisplay(proc)
        ClassInfoDisplay.statsDisplayLoop(env, statsProc)
        val row0 = env.pips.filter { it.second == 16 }
        assertEquals(4, row0.size)
        assertEquals(4, row0.first().third)
        assertEquals(4, row0.last().third)
        // Clamped stat check: row4 = 12 -> 3 full pips, row5 = 7 -> 1 full + 1 rem of 3
        val row5 = env.pips.filter { it.second == 16 + 5 * 16 }
        assertEquals(2, row5.size)
        assertEquals(3, row5.last().third)

        // OnEnd
        ClassInfoDisplay.onEnd(env)
        assertTrue(env.events.contains("teardown"))
        assertEquals(2, env.modeSet)
    }
}
