package fe8.testing

import fe8.game.opinfo.ClassReel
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
 * Differential verification for `BA-reel-p3` (`ClassReel`) against `ram_trace_title_idle_reel`.
 */
class ClassReelLifecycleDifferentialTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_title_idle_reel",
    )

    private val rom: ByteBuffer = ByteBuffer.wrap(
        Files.readAllBytes(
            Path.of(
                System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
                "baserom.gba",
            ),
        ),
    ).order(ByteOrder.LITTLE_ENDIAN)

    private fun readOpInfoField(frame: Int, fieldOff: Int): Int? {
        val ew = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("f%05d.ewram.bin".format(frame))))
            .order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until 64) {
            val base = 0x24E68 + i * 0x6C
            if (ew.getInt(base) == 0x08A2EEF0) {
                return ew.getInt(base + fieldOff)
            }
        }
        return null
    }

    private class FakeEnv(
        val entries: IntArray,
    ) : ClassReel.Env {
        var activeProc: ClassReel.ProcState? = null
        var keys = 0
        val events = mutableListOf<String>()
        var lastAction = -1
        val fades = mutableListOf<Int>()

        override fun heldKeys(): Int = keys
        override fun classReelEntryPtr(classSet: Int, index: Int): Int =
            if (index < entries.size) entries[index] else 0
        override fun findClassReelProc(): ClassReel.ProcState? = activeProc
        override fun setupBackgrounds() { events.add("bg") }
        override fun newEfxAnimeDrvProc() { events.add("drvStart") }
        override fun endEfxAnimeDrvProc() { events.add("drvEnd") }
        override fun resetClassReelSpell() { events.add("resetSpell") }
        override fun disableAllDisplay() { events.add("dispOff") }
        override fun resetBgPositions() { events.add("bgPos0") }
        override fun endFadeProcs() { events.add("endFades") }
        override fun endAllChildren(proc: ClassReel.ProcState) { events.add("endChildren") }
        override fun fadeOutBgm(speed: Int) { fades.add(speed) }
        override fun setNextGameActionId(actionId: Int) { lastAction = actionId }
        override fun startClassNameIntro(proc: ClassReel.ProcState, entPtr: Int) {
            events.add("intro:${entPtr.toUInt().toString(16)}")
        }
        override fun startClassAnimDisplay(proc: ClassReel.ProcState, entPtr: Int) {
            events.add("anim:${entPtr.toUInt().toString(16)}")
        }
        override fun cleanupReelResources() { events.add("cleanup") }
    }

    @Test
    @VerifiesPort(
        "StartClassReel",
        "SetClassReelMode",
        "GetClassReelEntry",
        "ClassReel_Init",
        "sub_80B2904",
        "ClassReel_FadeOutBGM",
        "ClassReel_OnEnd",
    )
    fun matchesClassReelLifecycleAgainstCapture() {
        // Confirm gProcScr_opinfo active window f1560..f9780 in ram_trace_title_idle_reel
        // and read real captured proc fields + ROM ClassReelEnt pointers.
        val firstEnt = readOpInfoField(1560, 0x4C)!!
        val lastEnt = readOpInfoField(9720, 0x4C)!!
        val endEnt = readOpInfoField(9780, 0x4C)!!
        val endCur = readOpInfoField(9780, 0x04)!!
        assertEquals(0x08A2F6C0, firstEnt)
        assertEquals(0x08A2F904, lastEnt)
        assertEquals(0, endEnt)
        assertEquals(0x08A2EF28, endCur) // ClassReel_FadeOutBGM exit label (not button press)
        assertEquals(1, readOpInfoField(1560, 0x34))
        assertEquals(0x0B, readOpInfoField(9720, 0x34))
        assertFalse(readOpInfoField(9840, 0) != null)
        // Verify ROM ClassReelEnt word 0 matches the first entry pointer.
        val firstMsgId = rom.getInt(firstEnt - 0x08000000)
        assertEquals(0x6F6, firstMsgId)

        val env = FakeEnv(entries = intArrayOf(firstEnt, lastEnt))
        val proc = ClassReel.startClassReel(classSet = 1)
        env.activeProc = proc
        assertEquals(1, proc.classSet)

        ClassReel.classReelInit(env, proc)
        assertEquals(2, proc.mode)
        assertEquals(0, proc.index)
        assertTrue(env.events.contains("drvStart"))

        // Mode 2 starts intro for captured entry 0 (0x08A2F6C0)
        ClassReel.loop(env, proc)
        assertEquals(1, proc.mode)
        assertEquals(1, proc.index)
        assertEquals(firstEnt, proc.classReelEnt)
        assertTrue(env.events.contains("intro:8a2f6c0"))

        // SetClassReelMode(3) -> loop starts anim display
        ClassReel.setClassReelMode(env, 3)
        assertEquals(3, proc.mode)
        ClassReel.loop(env, proc)
        assertEquals(1, proc.mode)
        assertTrue(env.events.contains("anim:8a2f6c0"))

        // Button press exit path (Transcribed; untaken in ram_trace_title_idle_reel)
        env.keys = 1
        ClassReel.loop(env, proc)
        assertEquals(ClassReel.LABEL_END, proc.gotoLabel)
        assertEquals(ClassReel.GAME_ACTION_EVENT_RETURN, env.lastAction)
        assertEquals(listOf(1), env.fades)

        // End of table triggers LABEL_FADE_OUT (label 4) matching f9780 cur=0x08A2EF28
        proc.index = 2
        proc.mode = 2
        proc.gotoLabel = -1
        ClassReel.loop(env, proc)
        assertEquals(ClassReel.LABEL_FADE_OUT, proc.gotoLabel)
        assertEquals(ClassReel.GAME_ACTION_CLASS_REEL, env.lastAction)

        // FadeOutBGM & OnEnd
        ClassReel.fadeOutBgm(env)
        assertEquals(listOf(1, 3), env.fades)

        env.events.clear()
        ClassReel.onEnd(env, proc)
        assertEquals(listOf("endChildren", "drvEnd", "cleanup"), env.events)
    }
}
