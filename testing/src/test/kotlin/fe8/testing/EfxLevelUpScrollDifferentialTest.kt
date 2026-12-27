package fe8.testing

import fe8.game.bm.EfxLevelUpScroll
import gba.core.VerifiesPort
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential verification for `BA-level-p4` (`EfxLevelUpScroll`: `NewEfxPartsofScroll`,
 * `EfxUpdatePartsofScroll`, `EfxPartsofScrollMain`, `NewEfxleveluphb`, `EfxleveluphbMain`,
 * `EkrLvupHBlank`) against `ram_trace_prologue_levelup_anim` (`BA-level-cap`).
 */
class EfxLevelUpScrollDifferentialTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_prologue_levelup_anim",
    )

    private fun hasProc(procs: ByteBuffer, frame: Int, addr: Int): Boolean {
        val base = frame * 0x1B00
        for (i in 0 until 64) {
            if (procs.getInt(base + i * 0x6C) == addr) return true
        }
        return false
    }

    @Test
    @VerifiesPort(
        "NewEfxPartsofScroll",
        "EfxUpdatePartsofScroll",
        "EfxPartsofScrollMain",
        "NewEfxleveluphb",
        "EfxleveluphbMain",
        "EkrLvupHBlank",
    )
    fun matchesScrollBuffersAndHBlankLifecycleAgainstCapture() {
        val procs = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("procs.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)

        // Both ProcScr_EfxPartsofScroll (0x087593DC) and ProcScr_Efxleveluphb (0x0875945C)
        // start at f10166 and end at f10441.
        assertTrue(hasProc(procs, 10166, 0x087593DC))
        assertTrue(hasProc(procs, 10441, 0x087593DC))
        assertTrue(hasProc(procs, 10166, 0x0875945C))
        assertTrue(hasProc(procs, 10441, 0x0875945C))

        val scroll = EfxLevelUpScroll()
        val pScroll = scroll.newEfxPartsofScroll()
        val pHb = scroll.newEfxLevelupHb()
        assertEquals(0, pScroll.timer)
        assertEquals(0, pHb.timer)
        assertEquals(1, scroll.bgSemaphore)
        assertEquals(0, scroll.bg1ScrollFlip)
        assertEquals(0, scroll.bg2ScrollFlip)

        // Populate back buffers (table2/list2 while flip == 0) with scrollPos1=0x48, pos2=0x90.
        scroll.scrollPos1 = 0x48
        scroll.scrollPos2 = 0x90
        scroll.efxPartsofScrollMain()

        assertEquals(0, scroll.bg2Table2[0x00].toInt())
        assertEquals(0, scroll.bg2Table2[0x27].toInt())
        assertEquals(0x48, scroll.bg2Table2[0x28].toInt())
        assertEquals(0x48, scroll.bg2Table2[0x47].toInt())
        assertEquals(0x90, scroll.bg2Table2[0x48].toInt())
        assertEquals(0x90, scroll.bg2Table2[0x9F].toInt())
        assertEquals(0x48, scroll.bg1List2[0x30].toInt())
        assertEquals(0x90, scroll.bg1List2[0x60].toInt())

        // mainLoopEnded == false leaves flip unchanged and resets cursors.
        scroll.bg2Cursor = 5
        scroll.bg1Cursor = 7
        scroll.efxLevelupHbMain(mainLoopEnded = false)
        assertEquals(0, scroll.bg2ScrollFlip)
        assertEquals(0, scroll.bg2Cursor)
        assertEquals(0, scroll.bg1Cursor)

        // mainLoopEnded == true flips to table2/list2.
        scroll.efxLevelupHbMain(mainLoopEnded = true)
        assertEquals(1, scroll.bg2ScrollFlip)
        assertEquals(1, scroll.bg1ScrollFlip)

        // In VBlank, EkrLvupHBlank does not advance cursors or write registers.
        scroll.ekrLvupHBlank(inVBlank = true)
        assertEquals(0, scroll.bg2Cursor)
        assertEquals(0, scroll.bg1Cursor)

        // Outside VBlank, scans through all 160 lines matching the populated bands.
        for (line in 0 until 160) {
            scroll.ekrLvupHBlank(inVBlank = false)
            val expected = when {
                line < 0x28 -> 0
                line <= 0x47 -> 0x48
                else -> 0x90
            }
            assertEquals(expected, scroll.lastBg2Hofs, "line $line bg2")
            assertEquals(expected, scroll.lastBg1Hofs, "line $line bg1")
        }
        assertEquals(160, scroll.bg2Cursor)
        assertEquals(160, scroll.bg1Cursor)
    }
}
