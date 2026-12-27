package fe8.testing

import fe8.game.bm.EkrPopup
import gba.core.VerifiesPort
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential verification for `BA-p7b` (`src/banim-ekrpopup.c` no-popup arm) against
 * `ram_trace_prologue_attack_gfx` (`f1982..f1985`).
 */
class EkrPopupDifferentialTest {
    @VerifiesPort("NewEkrPopup", "CheckEkrPopupEnded", "DeleteAnimsOnPopup")
    @Test
    fun matchesNoPopupCompletionAndCleanupAgainstBaCap1() {
        val atkDir = Path.of(
            System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
            "reference/out/ram_trace_prologue_attack_gfx",
        )
        val before = ByteBuffer.wrap(Files.readAllBytes(atkDir.resolve("f01982.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val after = ByteBuffer.wrap(Files.readAllBytes(atkDir.resolve("f01985.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)

        val distType = before.getShort(0x3E120).toInt() and 0xFFFF
        val factionL = before.getShort(0x3E114).toInt() and 0xFFFF
        val factionR = before.getShort(0x3E116).toInt() and 0xFFFF
        var endedCalls = 0
        var seVolume = -1

        val popup = EkrPopup(
            object : EkrPopup.Env {
                override val distanceType: Int = distType
                override fun factionPal(pos: Int): Int = if (pos == 0) factionL else factionR
                override fun hasGainedWeaponLevel(pos: Int): Boolean = false
                override fun didBreakWeapon(pos: Int): Boolean = false
                override fun weaponBefore(pos: Int): Int = 0
                override fun setSeVolume(volume: Int) {
                    seVolume = volume
                }

                override fun onEndPopupProc(proc: EkrPopup.ProcEkrPopup) {
                    endedCalls++
                }
            },
        )

        // Compare pre-call state directly against f1982.
        assertEquals(before.getInt(0x20144) != 0, popup.checkEkrPopupEnded())
        assertEquals(before.getInt(0x20140) == 0, popup.activeProc == null)
        assertFalse(popup.checkEkrPopupEnded())

        // Run NewEkrPopup and compare directly against f1985.
        popup.newEkrPopup()
        assertEquals(after.getInt(0x20144) != 0, popup.checkEkrPopupEnded())
        assertEquals(after.getInt(0x20140) == 0, popup.activeProc == null)
        assertTrue(popup.checkEkrPopupEnded())
        assertNull(popup.activeProc)
        assertEquals(1, endedCalls)
        assertEquals(-1, seVolume)
    }
}
