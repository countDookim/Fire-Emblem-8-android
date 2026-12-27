package fe8.testing

import fe8.game.bm.EfxFlashUnit
import fe8.game.bm.EfxStatusUnit
import gba.core.VerifiesPort
import gbafe.anim.Anim
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential verification for `BA-p6c` (`EfxFlashHPBarMain1`/`RestorePal` and
 * `EfxStatusUnit`) against `ram_trace_prologue_attack_gfx` (`BA-cap1`).
 *
 * `EfxFlashHPBarDelay` and `EfxStatusUnitFlashing` are intentionally untagged (unexercised).
 */
class EfxStatusUnitDifferentialTest {
    @VerifiesPort(
        "EfxFlashHPBarMain1",
        "EfxFlashHPBarRestorePal",
        "NewEfxStatusUnit",
        "EndEfxStatusUnits",
        "EfxStatusUnitMain",
        "EfxStatusUnitEnd",
    )
    @Test
    fun matchesHpBarFlashAndStatusUnitLifecycleAgainstBaCap1() {
        val atkDir = Path.of(
            System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
            "reference/out/ram_trace_prologue_attack_gfx",
        )
        val procs = ByteBuffer.wrap(Files.readAllBytes(atkDir.resolve("procs.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val pal = Files.readAllBytes(atkDir.resolve("pal.watch.bin"))
        val rom = Files.readAllBytes(Path.of(System.getenv("FE8_ASSETS")!!, "baserom.gba"))

        val animL = Anim()
        val animR = Anim()
        val hpPalLOff = 0x360 // OBPAL_EFXHPBAR_L = 11
        val greenRom = rom.copyOfRange(0x802B84, 0x802B84 + 0x20)
        val restoredRom = rom.copyOfRange(0x802B04 + 0x20, 0x802B04 + 0x40)
        val capFlashPal = pal.copyOfRange(
            (1578 - 1) * 0x400 + hpPalLOff,
            (1578 - 1) * 0x400 + hpPalLOff + 0x20,
        )
        val capRestorePal = pal.copyOfRange(
            (1584 - 1) * 0x400 + hpPalLOff,
            (1584 - 1) * 0x400 + hpPalLOff + 0x20,
        )
        assertArrayEquals(greenRom, capFlashPal)
        assertArrayEquals(restoredRom, capRestorePal)

        var simHpPal = ByteArray(0x20)
        var hpPalSyncs = 0
        var hpBarRestored = false
        val flash = EfxFlashUnit(
            object : EfxFlashUnit.Env {
                override fun animPosition(anim: Anim): Int = if (anim === animL) 0 else 1
                override fun copyFlashUnitPalette(pos: Int) {}
                override fun restoreUnitPalette(pos: Int) {}
                override fun enablePaletteSync() {
                    hpPalSyncs++
                }

                override fun gaugeHp(pos: Int): Int = 22
                override fun factionPal(pos: Int): Int = 1
                override fun copyFlashHpBarPalette(pos: Int, purple: Boolean) {
                    assertEquals(0, pos)
                    assertFalse(purple)
                    simHpPal = greenRom.copyOf()
                }

                override fun restoreHpBarPalette(pos: Int, purple: Boolean, factionPal: Int) {
                    assertEquals(0, pos)
                    assertFalse(purple)
                    assertEquals(1, factionPal)
                    hpBarRestored = true
                    simHpPal = rom.copyOfRange(
                        0x802B04 + factionPal * 0x20,
                        0x802B04 + (factionPal + 1) * 0x20,
                    )
                }
            },
        )

        val fhSlot = findProcSlot(procs, 1577, 0x085B9994)
        val fhOff = (1577 - 1) * 0x1B00 + fhSlot * 0x6C
        val fhTerm = procs.getShort(fhOff + 0x2E).toInt() and 0xFFFF
        val fhTerm2 = procs.getShort(fhOff + 0x30).toInt() and 0xFFFF
        val fhProc = flash.newEfxFlashHpBar(animL, fhTerm, fhTerm2)
        assertTrue(fhProc.brokeImmediately)
        for (tick in 1..fhTerm2) {
            val done = flash.flashHpBarMain1(fhProc)
            assertArrayEquals(capFlashPal, simHpPal, "HP bar flash mismatch at tick $tick")
            assertEquals(tick == fhTerm2, done)
        }
        assertTrue(flash.flashHpBarRestorePal(fhProc))
        assertTrue(hpBarRestored)
        assertArrayEquals(capRestorePal, simHpPal)
        assertEquals(fhTerm2 + 1, hpPalSyncs)

        // Verify ProcScr_efxStatusUnit (0x085B9A34) lifecycle at f1505..f1995.
        val statusInit = BooleanArray(2)
        val statusRestored = IntArray(2)
        var statusSyncs = 0
        val status = EfxStatusUnit(
            object : EfxStatusUnit.Env {
                override fun animPosition(anim: Anim): Int = if (anim === animL) 0 else 1
                override fun unitStatusIndex(pos: Int): Int = 0
                override val debugMode: Int = 0
                override fun initSplitPalette(pos: Int) {
                    statusInit[pos] = true
                }

                override fun restoreUnitPalette(pos: Int) {
                    statusRestored[pos]++
                }

                override fun enablePaletteSync() {
                    statusSyncs++
                }
            },
        )

        // Confirm 2 active procs at f1505 with debuff=0 and invalid=0, gone at f1995.
        assertEquals(2, countProcs(procs, 1505, 0x085B9A34))
        assertEquals(2, countProcs(procs, 1994, 0x085B9A34))
        assertEquals(0, countProcs(procs, 1995, 0x085B9A34))

        val sL = status.newEfxStatusUnit(animL)
        val sR = status.newEfxStatusUnit(animR)
        assertTrue(statusInit[0] && statusInit[1])
        assertEquals(0, sL.debuff)
        assertEquals(0, sR.debuff)
        assertNotNull(status.activeProcs[0])
        assertNotNull(status.activeProcs[1])

        // UNIT_STATUS_NONE returns early without triggering palette sync.
        status.efxStatusUnitMain(sL)
        status.efxStatusUnitMain(sR)
        assertEquals(0, statusSyncs)

        // EndEfxStatusUnits invokes EfxStatusUnitEnd and clears both handles.
        status.endEfxStatusUnits(animL)
        status.endEfxStatusUnits(animR)
        assertNull(status.activeProcs[0])
        assertNull(status.activeProcs[1])
        assertEquals(1, statusRestored[0])
        assertEquals(1, statusRestored[1])
        assertEquals(2, statusSyncs)
    }

    private fun findProcSlot(procs: ByteBuffer, frame: Int, scriptAddr: Int): Int {
        val base = (frame - 1) * 0x1B00
        for (i in 0 until 64) {
            if (procs.getInt(base + i * 0x6C) == scriptAddr) return i
        }
        error("proc 0x${scriptAddr.toString(16)} not active at f$frame")
    }

    private fun countProcs(procs: ByteBuffer, frame: Int, scriptAddr: Int): Int {
        val base = (frame - 1) * 0x1B00
        var count = 0
        for (i in 0 until 64) {
            if (procs.getInt(base + i * 0x6C) == scriptAddr) count++
        }
        return count
    }
}
