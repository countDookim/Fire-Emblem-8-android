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
        "ClassReel_ButtonPress_GoToTitle",
        "sub_80B2904",
        "ClassReel_FadeOutBGM",
        "ClassReel_OnEnd",
    )
    fun matchesClassReelLifecycleAgainstCapture() {
        // Confirm gProcScr_opinfo active window f1560..f9780 in ram_trace_title_idle_reel.
        assertTrue(readOpInfoField(1560, 0) != null)
        assertTrue(readOpInfoField(9780, 0) != null)
        assertFalse(readOpInfoField(9840, 0) != null)

        val env = FakeEnv(entries = intArrayOf(0x08A20001, 0x08A20002))
        val proc = ClassReel.startClassReel(classSet = 1)
        env.activeProc = proc
        assertEquals(1, proc.classSet)

        ClassReel.classReelInit(env, proc)
        assertEquals(2, proc.mode)
        assertEquals(0, proc.index)
        assertTrue(env.events.contains("drvStart"))

        // Mode 2 starts intro for entry 0
        ClassReel.loop(env, proc)
        assertEquals(1, proc.mode)
        assertEquals(1, proc.index)
        assertEquals(0x08A20001, proc.classReelEnt)
        assertTrue(env.events.contains("intro:8a20001"))

        // SetClassReelMode(3) -> loop starts anim display
        ClassReel.setClassReelMode(env, 3)
        assertEquals(3, proc.mode)
        ClassReel.loop(env, proc)
        assertEquals(1, proc.mode)
        assertTrue(env.events.contains("anim:8a20001"))

        // Mode 1 + A button triggers GoToTitle (label 5, fadeOut speed 1)
        env.keys = 1
        ClassReel.loop(env, proc)
        assertEquals(ClassReel.LABEL_END, proc.gotoLabel)
        assertEquals(ClassReel.GAME_ACTION_EVENT_RETURN, env.lastAction)
        assertEquals(listOf(1), env.fades)

        // End of table triggers LABEL_FADE_OUT (label 4)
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
