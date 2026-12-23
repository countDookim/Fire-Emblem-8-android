package fe8.testing

import fe8.game.bm.MapAnimScanline
import gba.core.VerifiesPort
import gba.testkit.ReferenceData
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Differential verification for `EP-22b` (`sub_8081FFC`) against
 * `ram_trace_mapanim_infobox_scanline` (`EP-22cap`, `assets-4aefc71`).
 */
class MapAnimScanlineGradientDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val runDir = "ram_trace_mapanim_infobox_scanline"

    private fun u16(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

    private fun u32(b: ByteArray, off: Int): Int =
        u16(b, off) or (u16(b, off + 2) shl 16)

    @Test
    @VerifiesPort("sub_8081FFC")
    fun perScanlinePaletteEntriesMatchCapture() {
        val dir = File(ref.root, runDir)
        assumeTrue(File(dir, "calls.txt").isFile, "Missing calls.txt")

        // Seed buffers from the first call's EWRAM snapshot (f1876, vcount=160).
        val ew = File(dir, "call_sub_8081FFC_1_entry.ewram.bin").readBytes()
        val scanline = MapAnimScanline()
        for (i in scanline.bufA.indices) {
            scanline.bufA[i] = u16(ew, BUF_A_OFF + i * 2).toShort()
        }
        scanline.bufs[0] = (u32(ew, BUFS_OFF) - BUF_A_ADDR) / 2
        scanline.bufs[1] = (u32(ew, BUFS_OFF + 4) - BUF_A_ADDR) / 2

        var lastEntryA = -1
        var lastEntryB = -1
        var lastLine = -1
        scanline.paletteWriter = MapAnimScanline.PaletteLineWriter { line, index, color ->
            lastLine = line
            when (index) {
                0x11 -> lastEntryA = color
                0x21 -> lastEntryB = color
            }
        }

        // Check all 227 non-VBlank scanlines (calls 1..227: vcount 160..227, 0..158).
        for (i in 1..227) {
            val io = File(dir, "call_sub_8081FFC_${i}_entry.io.bin").readBytes()
            val palOut = File(dir, "call_sub_8081FFC_${i}_exit.pal.bin").readBytes()
            val vcount = u16(io, 0x06)
            lastEntryA = -1
            lastEntryB = -1
            scanline.sub8081FFC(vcount)
            val expectedA = u16(palOut, 0x11 * 2)
            val expectedB = u16(palOut, 0x21 * 2)
            val expectedLine = if (vcount >= 160) 0 else vcount + 1
            assertEquals(expectedLine, lastLine, "call #$i (vcount=$vcount) line")
            assertEquals(expectedA, lastEntryA, "call #$i (vcount=$vcount) PLTT[17]")
            assertEquals(expectedB, lastEntryB, "call #$i (vcount=$vcount) PLTT[33]")
        }
    }

    private companion object {
        const val BUF_A_ADDR = 0x0203E254
        const val BUF_A_OFF = 0x03E254
        const val BUFS_OFF = 0x03E754
    }
}
