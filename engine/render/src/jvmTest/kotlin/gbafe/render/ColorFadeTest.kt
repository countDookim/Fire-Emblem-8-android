package gbafe.render

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ColorFadeTest {
    @Test
    fun `efxPalWhiteInOut blends only selected lines towards white`() {
        val pal = ShortArray(0x40) { 0x1234.toShort() }
        // Distinct channels in line 1: r=2, g=10, b=20
        pal[0x10] = (2 or (10 shl 5) or (20 shl 10)).toShort()
        // At ref = 0x10, _ref = 0x20 so every colour becomes 0x7FFF.
        val full = pal.copyOf()
        ColorFade.efxPalWhiteInOut(full, line = 1, length = 2, ref = 0x10)
        assertEquals(0x1234, full[0x0F].toInt() and 0xFFFF)
        for (i in 0x10 until 0x30) {
            assertEquals(0x7FFF, full[i].toInt() and 0xFFFF)
        }
        assertEquals(0x1234, full[0x30].toInt() and 0xFFFF)

        // At ref = 0, _ref = 0 so palette is unchanged.
        val none = pal.copyOf()
        ColorFade.efxPalWhiteInOut(none, line = 1, length = 1, ref = 0)
        assertEquals(pal[0x10], none[0x10])

        // At ref = 8, _ref = 16 -> c' = c + (((31 - c) * 16) shr 5)
        val half = pal.copyOf()
        ColorFade.efxPalWhiteInOut(half, line = 1, length = 1, ref = 8)
        val expected = (2 + 14) or ((10 + 10) shl 5) or ((20 + 5) shl 10)
        assertEquals(expected, half[0x10].toInt() and 0xFFFF)
    }
}
