package fe8.testing

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Capture inventory for `BA-i7` over `ram_trace_prologue_attack_gfx` (`f1860..f1986`).
 *
 * Zero `@VerifiesPort` tags: verifies the exp-bar VRAM/BG1 boundary dumps and confirms the
 * no-popup path (`ProcScr_ekrPopup` never runs) to freeze `BA-p7a` and `BA-p7b`.
 */
class BattleExpAndPopupInventoryTest {
    @Test
    fun inventoriesExpBarBoundaryDumpsAndNoPopupArm() {
        val atkDir = Path.of(
            System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
            "reference/out/ram_trace_prologue_attack_gfx",
        )
        // Required boundary dumps exist for exp-bar setup/end and post-battle popup check.
        for (frame in listOf(1860, 1861, 1940, 1982, 1985)) {
            val p = atkDir.resolve("f%05d.vram.bin".format(frame))
            assertTrue(Files.exists(p), "missing $p")
        }

        val procs = ByteBuffer.wrap(Files.readAllBytes(atkDir.resolve("procs.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        // Confirm gProc_ekrBattle spans the exp-bar & popup check window (f1860..1986).
        var battleActive = 0
        var popupActive = 0
        for (f in 1860..1986) {
            val base = (f - 1) * 0x1B00
            for (i in 0 until 64) {
                when (procs.getInt(base + i * 0x6C)) {
                    0x085B9378 -> battleActive++ // gProc_ekrBattle
                    0x0878D520 -> popupActive++ // ProcScr_ekrPopup
                }
            }
        }
        assertEquals(127, battleActive)
        assertEquals(0, popupActive)
    }
}
