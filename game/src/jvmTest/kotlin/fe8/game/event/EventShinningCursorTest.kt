package fe8.game.event

import fe8.game.RomView
import fe8.game.bm.BmSt
import gba.testkit.AllocationMeter
import gbafe.render.BgHardware
import gbafe.render.OamBuffer
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

class EventShinningCursorTest {
    private fun loadRom(): RomView {
        val dir = System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets"
        val file = File(dir, "baserom.gba")
        assumeTrue(file.isFile, "ROM not present")
        return RomView.ofRom(file.readBytes())
    }

    @Test
    fun `advance subtracts camera offset and masks negative screen coordinates`() {
        val rom = loadRom()
        val bm = BmSt()
        val hardware = BgHardware()
        val oam = OamBuffer()
        val cursor = EventShinningCursor(rom, bm, hardware, oam)

        // Baseline at camera = (0, 0).
        cursor.advance(x = 4, y = 5, counter = 0)
        val baseOam = oam.buffer.copyOf()

        // Positive camera offset shifts sprite positions by (-16, -32) while keeping flags/attr2.
        oam.syncHi()
        bm.cameraX = 16
        bm.cameraY = 32
        val next = cursor.advance(x = 4, y = 5, counter = 0)
        assertEquals(1, next)
        assertTrue(hardware.modifiedPalette)
        for (i in 0 until 4) {
            val base0 = baseOam[i * 4].toInt() and 0xFFFF
            val base1 = baseOam[i * 4 + 1].toInt() and 0xFFFF
            val got0 = oam.buffer[i * 4].toInt() and 0xFFFF
            val got1 = oam.buffer[i * 4 + 1].toInt() and 0xFFFF
            assertEquals(base0 and 0xFF00, got0 and 0xFF00, "entry $i attr0 upper bits")
            assertEquals(((base0 and 0xFF) - 32) and 0xFF, got0 and 0xFF, "entry $i y")
            assertEquals(base1 and 0xFE00, got1 and 0xFE00, "entry $i attr1 upper bits")
            assertEquals(((base1 and 0x1FF) - 16) and 0x1FF, got1 and 0x1FF, "entry $i x")
            assertEquals(
                EventShinningCursor.CURSOR_OAM2,
                oam.buffer[i * 4 + 2].toInt() and 0xFFFF,
                "entry $i attr2",
            )
        }

        // Negative screen coordinates: tmpX = 64 - 80 = -16, tmpY = 80 - 96 = -16.
        // Masking to 9/8 bits prevents sign bits from corrupting attr0/attr1 upper flags.
        oam.syncHi()
        bm.cameraX = 80
        bm.cameraY = 96
        cursor.advance(x = 4, y = 5, counter = 16)
        for (i in 0 until 4) {
            val base0 = baseOam[i * 4].toInt() and 0xFFFF
            val base1 = baseOam[i * 4 + 1].toInt() and 0xFFFF
            val got0 = oam.buffer[i * 4].toInt() and 0xFFFF
            val got1 = oam.buffer[i * 4 + 1].toInt() and 0xFFFF
            assertEquals(base0 and 0xFF00, got0 and 0xFF00, "neg entry $i attr0 upper bits")
            assertEquals(((base0 and 0xFF) - 96) and 0xFF, got0 and 0xFF, "neg entry $i y")
            assertEquals(base1 and 0xFE00, got1 and 0xFE00, "neg entry $i attr1 upper bits")
            assertEquals(((base1 and 0x1FF) - 80) and 0x1FF, got1 and 0x1FF, "neg entry $i x")
        }
    }

    @Test
    fun `advance allocates zero bytes per frame after init`() {
        assumeTrue(AllocationMeter.supported, "AllocationMeter not supported")
        val rom = loadRom()
        val bm = BmSt()
        val hardware = BgHardware()
        val oam = OamBuffer()
        val cursor = EventShinningCursor(rom, bm, hardware, oam)

        var counter = 0
        counter = cursor.advance(4, 5, counter)
        val bytes = AllocationMeter.measureMin(warmup = 500, iterations = 1000) {
            oam.hiPut = 0
            counter = cursor.advance(4, 5, counter)
        }
        assertEquals(0L, bytes)
    }
}
