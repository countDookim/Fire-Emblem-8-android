package fe8.testing

import fe8.game.opinfo.ClassNameIntro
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
 * Differential verification for `BA-reel-p4` (`ClassNameIntro` + `GetClassDisplayFontInfo`)
 * against `ram_trace_title_idle_reel`.
 */
class ClassNameIntroDifferentialTest {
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

    private class FakeEnv : ClassNameIntro.Env {
        val events = mutableListOf<String>()
        val startedLetters = mutableListOf<Int>()
        val brokenLetters = mutableListOf<Int>()
        var modeSet = -1

        override fun initIntroGraphics(proc: ClassNameIntro.ProcState) { events.add("initGfx") }
        override fun startIconAndFlare(proc: ClassNameIntro.ProcState) { events.add("iconFlare") }
        override fun startLetter(proc: ClassNameIntro.ProcState, index: Int) {
            startedLetters.add(index)
        }
        override fun breakLetter(proc: ClassNameIntro.ProcState, index: Int) {
            brokenLetters.add(index)
        }
        override fun gotoIconFadeOut(proc: ClassNameIntro.ProcState) { events.add("iconOut") }
        override fun enableOnlyBg1() { events.add("onlyBg1") }
        override fun endAllChildren(proc: ClassNameIntro.ProcState) { events.add("endChildren") }
        override fun setClassReelMode(mode: Int) { modeSet = mode }
    }

    @Test
    @VerifiesPort(
        "StartClassNameIntro",
        "ClassIntro_Init",
        "ClassIntro_LoopIn",
        "ClassIntro_LoopOut",
        "ClassIntro_DisableAllExceptBg1",
        "ClassIntro_OnEnd",
        "GetClassDisplayFontInfo",
    )
    fun matchesClassNameIntroAndDisplayFont() {
        // Confirm gProcScr_opinfoenter (0x08A2EF50) window and captured fields in EWRAM.
        val capEnt = readProcInt(1560, 0x08A2EF50, 0x40)!!
        val cap1620 = readProcInt(1620, 0x08A2EF50, 0x2C)!!
        val capLen = (cap1620 ushr 16) and 0xFFFF
        assertEquals(0x08A2F6C0, capEnt)
        assertEquals(4, capLen) // captured letter count on f1620 (slots 4..7)
        assertEquals(0x0058, cap1620 and 0xFFFF)
        assertTrue(hasProc(9240, 0x08A2EF50))
        assertFalse(hasProc(9300, 0x08A2EF50))

        // GetClassDisplayFontInfo
        assertEquals(0, ClassNameIntro.getClassDisplayFontInfo('A'))
        assertEquals(25, ClassNameIntro.getClassDisplayFontInfo('Z'))
        assertEquals(26, ClassNameIntro.getClassDisplayFontInfo('a'))
        assertEquals(51, ClassNameIntro.getClassDisplayFontInfo('z'))
        assertEquals(0x34, ClassNameIntro.getClassDisplayFontInfo('.'))
        assertEquals(-1, ClassNameIntro.getClassDisplayFontInfo(' '))

        val env = FakeEnv()
        val proc = ClassNameIntro.startClassNameIntro(capEnt, classId = 0x02)
        assertEquals(capEnt, proc.classReelEnt)
        assertEquals(0x02, proc.classId)
        proc.classNameLength = capLen
        ClassNameIntro.classIntroInit(env, proc)
        assertEquals(listOf("initGfx"), env.events)

        // LoopIn runs 0..96
        for (tick in 0..96) {
            ClassNameIntro.classIntroLoopIn(env, proc)
            if (tick < 96) assertFalse(proc.broken)
        }
        assertTrue(proc.broken)
        assertTrue(proc.iconStarted)
        assertEquals(listOf(1, 2, 3), env.startedLetters)

        // LoopOut runs 0..80
        proc.broken = false
        for (tick in 0..80) {
            ClassNameIntro.classIntroLoopOut(env, proc)
            if (tick < 80) assertFalse(proc.broken)
        }
        assertTrue(proc.broken)
        assertTrue(proc.iconGotoEnd)
        assertEquals(listOf(0, 1, 2, 3), env.brokenLetters)

        // DisableAllExceptBg1 & OnEnd
        ClassNameIntro.disableAllExceptBg1(env)
        assertTrue(env.events.contains("onlyBg1"))

        ClassNameIntro.onEnd(env, proc)
        assertTrue(env.events.contains("endChildren"))
        assertEquals(3, env.modeSet)
    }
}
