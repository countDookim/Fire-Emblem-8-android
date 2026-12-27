package fe8.testing

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Inventory test for `BA-reel-inv` over existing `ram_trace_title_idle_reel`.
 * Zero `@VerifiesPort` tags; freezes exact active Class Reel procs and windows for `BA-reel-p1..p6`.
 */
class ClassReelInventoryTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_title_idle_reel",
    )

    private fun readProcRange(frames: List<Int>, addr: Int): Pair<Int, Int>? {
        var first = -1
        var last = -1
        for (f in frames) {
            val file = runDir.resolve("f%05d.ewram.bin".format(f))
            val ew = ByteBuffer.wrap(Files.readAllBytes(file)).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until 64) {
                if (ew.getInt(0x24E68 + i * 0x6C) == addr) {
                    if (first == -1) first = f
                    last = f
                    break
                }
            }
        }
        return if (first == -1) null else first to last
    }

    @Test
    fun inventoriesClassReelProcsAndWindows() {
        val frames = (60..13380 step 60).toList()

        // Root opinfo + EfxAnimeDrv + ClassInfoDisplay + EkrUnitMainMini + gauge draw.
        assertEquals(1560 to 9780, readProcRange(frames, 0x08A2EEF0)) // gProcScr_opinfo
        assertEquals(1560 to 9780, readProcRange(frames, 0x085B9DAC)) // ProcScr_EfxAnimeDrv
        assertEquals(1560 to 9240, readProcRange(frames, 0x08A2EF50)) // gProcScr_opinfoenter
        assertEquals(1620 to 9180, readProcRange(frames, 0x08A2EFC0)) // gProcScr_opinfoview
        assertEquals(1680 to 9180, readProcRange(frames, 0x08A2EFF8)) // gProcScr_opinfoicon
        assertEquals(1680 to 9120, readProcRange(frames, 0x08A2F038)) // ClassIntro_FlareFX
        assertEquals(1680 to 9120, readProcRange(frames, 0x08A2F068)) // ClassIntro_BurstFX
        assertEquals(1860 to 9720, readProcRange(frames, 0x08A2F088)) // gProcScr_ClassInfoDisplay
        assertEquals(1860 to 9720, readProcRange(frames, 0x085B9DC4)) // ProcScr_EkrUnitMainMini
        assertEquals(1860 to 9720, readProcRange(frames, 0x08A2F138)) // gProcScr_opinfogaugedraw

        // Confirm display dumps (VRAM/OAM/PAL) exist at key reel boundaries.
        for (f in listOf(1560, 1680, 1860, 9780)) {
            assertTrue(Files.exists(runDir.resolve("f%05d.vram.bin".format(f))))
            assertTrue(Files.exists(runDir.resolve("f%05d.oam.bin".format(f))))
            assertTrue(Files.exists(runDir.resolve("f%05d.pal.bin".format(f))))
        }
    }
}
