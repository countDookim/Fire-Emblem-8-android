package gbafe.text

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TextSystemInitAndNumberTest {
    private val blankStr = byteArrayOf('-'.code.toByte(), '-'.code.toByte(), 0)

    private fun testTextSystem(vramWrites: MutableMap<Int, Int> = HashMap()): TextSystem {
        val rom = ByteArray(0x1000)
        // Minimal color LUT pointer at 0x08000020 pointing to 0x08000C00 (512 zero bytes).
        rom[0x20] = 0x00
        rom[0x21] = 0x0C
        rom[0x22] = 0x00
        rom[0x23] = 0x08
        // Minimal ASCII glyph table at 0x08000100: glyphs at 0x08000300 + idx * 0x48 (width = 6).
        val glyphTable = 0x100
        val glyphBase = 0x300
        for ((idx, c) in listOf('0'.code, '1'.code, '2'.code, '-'.code, '?'.code).withIndex()) {
            val gOff = glyphBase + idx * 0x48
            val ptr = 0x08000000 + gOff
            rom[glyphTable + c * 4] = ptr.toByte()
            rom[glyphTable + c * 4 + 1] = (ptr shr 8).toByte()
            rom[glyphTable + c * 4 + 2] = (ptr shr 16).toByte()
            rom[glyphTable + c * 4 + 3] = (ptr shr 24).toByte()
            rom[gOff + 5] = 6 // width = 6
        }
        val host = object : TextHost {
            override fun language(): Int = 1
            override fun applyTextPalette(talk: Boolean, palid: Int) {}
            override fun readVram32(addr: Int): Int = vramWrites[addr] ?: 0
            override fun writeVram32(addr: Int, value: Int) {
                vramWrites[addr] = value
            }
            override fun clearVram(dest: Int, byteCount: Int) {
                for (a in dest until dest + byteCount step 4) vramWrites[a] = 0
            }
        }
        val config = TextSystem.Config(
            glyphsSystem = 0x08000000 + glyphTable,
            glyphsTalk = 0x08000000 + glyphTable,
            drawGlyph = 0x08004219,
            getDrawDest = 0x080041E9,
            colorLutTable = 0x08000020, // 0-filled LUT in rom
        )
        return TextSystem(rom, host, config)
    }

    @Test
    fun `initTextInitInfo initializes entries until null sentinel`() {
        val text = testTextSystem()
        text.initTextFont(null, 0x06001000, 0x80, 0)
        val a = Text()
        val b = Text()
        val skipped = Text().apply { tileWidth = 99 }

        text.initTextInitInfo(
            arrayOf(
                TextInitInfo(a, 12),
                TextInitInfo(b, 8),
                TextInitInfo(null, 0),
                TextInitInfo(skipped, 4),
            ),
        )

        assertEquals(0, a.chrPosition)
        assertEquals(12, a.tileWidth)
        assertFalse(a.dbEnabled)
        assertEquals(12, b.chrPosition)
        assertEquals(8, b.tileWidth)
        assertEquals(20, text.activeFont.chrCounter)
        assertEquals(99, skipped.tileWidth)
    }

    @Test
    fun `drawNumberOrBlank draws number or skips back 8 px and draws blank`() {
        val text = testTextSystem()
        text.initTextFont(null, 0x06001000, 0x80, 0)
        val th = Text()
        text.initText(th, 8)

        text.setCursor(th, 20)
        var blankCalled = false
        text.drawNumberOrBlank(th, 21) {
            blankCalled = true
            blankStr
        }
        assertFalse(blankCalled)
        assertTrue(th.x != 20)

        text.setCursor(th, 20)
        text.drawNumberOrBlank(th, 255) {
            blankCalled = true
            blankStr
        }
        assertTrue(blankCalled)
        // Pen moved back 8 (to 12), then drew two '-' glyphs of width 6 -> 24.
        assertEquals(24, th.x)

        blankCalled = false
        text.setCursor(th, 4)
        text.drawNumberOrBlank(th, -1) {
            blankCalled = true
            blankStr
        }
        assertTrue(blankCalled)
        // u8 wrap: (4 - 8) & 0xFF = 252, + 12 = 264 -> masked to 256 by drawTextGlyph -> 8.
        assertEquals(8, th.x)
    }

    @Test
    fun `formatTime and putTime format hms and blink colons`() {
        val text = testTextSystem()
        val hms = IntArray(3)

        assertFalse(text.formatTime(2174, hms))
        assertEquals(0, hms[0])
        assertEquals(0, hms[1])
        assertEquals(36, hms[2])

        assertTrue(text.formatTime(2194, hms))
        assertEquals(0, hms[0])
        assertEquals(0, hms[1])
        assertEquals(36, hms[2])

        assertFalse(text.formatTime(216000 + 3600 * 5 + 60 * 9, hms))
        assertEquals(1, hms[0])
        assertEquals(5, hms[1])
        assertEquals(9, hms[2])

        assertTrue(text.formatTime(215999999, hms))
        assertEquals(999, hms[0])
        assertEquals(59, hms[1])
        assertEquals(59, hms[2])
    }
}
