package fe8.testing

import fe8.game.opinfo.ClassIntroSprites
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
 * Differential verification for `BA-reel-p5` (`ClassIntroSprites`) against
 * `ram_trace_title_idle_reel`.
 */
class ClassIntroSpritesDifferentialTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_title_idle_reel",
    )

    private fun hasProc(frame: Int, addr: Int): Boolean = readProcInts(frame, addr, 0).isNotEmpty()

    private fun readProcInts(frame: Int, addr: Int, off: Int): List<Int> {
        val ew = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("f%05d.ewram.bin".format(frame))))
            .order(ByteOrder.LITTLE_ENDIAN)
        val out = mutableListOf<Int>()
        for (i in 0 until 64) {
            val base = 0x24E68 + i * 0x6C
            if (ew.getInt(base) == addr) out.add(ew.getInt(base + off))
        }
        return out
    }

    private class FakeEnv : ClassIntroSprites.Env {
        val letters = mutableListOf<List<Int>>()
        val cleared = mutableListOf<Int>()
        val iconFades = mutableListOf<Int>()

        override fun drawLetterAffine(
            charIndex: Int,
            x: Int,
            y: Int,
            scaleX: Int,
            scaleY: Int,
            alpha: Int,
        ) {
            letters.add(listOf(charIndex, x, y, scaleX, scaleY, alpha))
        }

        override fun clearLetterProcSlot(charIndex: Int) { cleared.add(charIndex) }
        override fun loadIconGfx(proc: ClassIntroSprites.IconProcState): Int = 2
        override fun updateIconPaletteFade(fade: Int, numIcons: Int, unk2e: Int) {
            iconFades.add(fade)
        }
    }

    @Test
    @VerifiesPort(
        "StartClassNameIntroLetter",
        "ClassIntroLetter_Init",
        "ClassIntroLetter_LoopFadeIn",
        "ClassIntroLetter_LoopDisplay",
        "ClassIntroLetter_LoopFadeOut",
        "StartClassNameIntroIcon",
        "ClassIntroIcon_Init",
        "ClassIntroIcon_LoopFadeIn",
    )
    fun matchesClassIntroLettersAndIconsAgainstCapture() {
        // Read captured gProcScr_opinfoview (0x08A2EFC0) & gProcScr_opinfoicon (0x08A2EFF8).
        val letterWords = readProcInts(1620, 0x08A2EFC0, 0x2C)
        assertEquals(listOf(0x00580000, 0x00640001, 0x00700002, 0x007C0003), letterWords)
        val iconWord = readProcInts(1680, 0x08A2EFF8, 0x2C).single()
        val capClassId = iconWord and 0xFF
        val capNumIcons = (iconWord ushr 16) and 0xFFFF
        assertEquals(0x02, capClassId)
        assertEquals(1, capNumIcons)
        assertFalse(hasProc(9240, 0x08A2EFC0))
        assertFalse(hasProc(9240, 0x08A2EFF8))

        val env = FakeEnv()
        val capBaseX = (letterWords[0] ushr 16) and 0xFFFF
        val letter = ClassIntroSprites.startLetter(charIndex = 2)
        ClassIntroSprites.letterInit(letter, parentBaseX = capBaseX)
        val expectedX = (letterWords[2] ushr 16) and 0xFFFF
        assertEquals(expectedX, letter.xPos)

        // LoopFadeIn: 16 steps (0x00..0xF0 -> 0x100)
        for (step in 0 until 16) {
            ClassIntroSprites.letterLoopFadeIn(env, letter)
            if (step < 15) assertFalse(letter.broken)
        }
        assertTrue(letter.broken)
        assertEquals(0, letter.timer)
        assertEquals(16, env.letters.size)
        assertEquals(listOf(2, expectedX - 32, 0x18, 0, 0x100, 16), env.letters.first())

        // LoopDisplay
        env.letters.clear()
        ClassIntroSprites.letterLoopDisplay(env, letter)
        assertEquals(listOf(2, expectedX, 0x18, 0x100, 0x100, 0), env.letters.last())

        // LoopFadeOut: 33 steps (0x00..0x100 in steps of 8)
        letter.broken = false
        for (step in 0..32) {
            ClassIntroSprites.letterLoopFadeOut(env, letter)
            if (step < 32) assertFalse(letter.broken)
        }
        assertTrue(letter.broken)
        assertEquals(listOf(2), env.cleared)

        // Icon
        val icon = ClassIntroSprites.startIcon(classId = capClassId)
        assertEquals(capClassId, icon.classId)
        ClassIntroSprites.iconInit(env, icon)
        assertEquals(2, icon.numIcons)
        for (tick in 1..33) {
            ClassIntroSprites.iconLoopFadeIn(env, icon)
            if (tick < 33) assertFalse(icon.broken)
        }
        assertTrue(icon.broken)
        assertEquals(0, env.iconFades.last())
        assertEquals(33, env.iconFades.size)
    }
}
