package fe8.testing

import fe8.game.prep.PrepAutoCapState
import fe8.game.prep.PrepRoster
import fe8.game.prep.PrepUnitAccess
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
 * Differential test for `PW-prep-menu-p1` against `ram_trace_prep_main_menu` (`f01707`, `f01797`).
 */
class PrepRosterInitDifferentialTest {
    private val assetsDir: Path = Path.of(System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"))
    private val runDir: Path = assetsDir.resolve("reference/out/ram_trace_prep_main_menu")

    @VerifiesPort(
        "MakePrepUnitList",
        "GetUnitFromPrepList",
        "RegisterPrepUnitList",
        "PrepGetUnitAmount",
        "PrepSetUnitAmount",
        "IsCharacterForceDeployed",
        "CalcForceDeployedUnitCounts",
        "PrepAutoCapDeployUnits",
    )
    @Test
    fun matchesPrepUnitListAndAutoCapAgainstCapture() {
        val rom = ByteBuffer.wrap(Files.readAllBytes(assetsDir.resolve("baserom.gba")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val beforeRam = Files.readAllBytes(runDir.resolve("f01707.ewram.bin"))
        val afterRam = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("f01797.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)

        val units = EwramUnitAccess(beforeRam, rom)
        // Chapter 6 (CHAPTER_L_6) force-deploys Eirika (0x01).
        val roster = PrepRoster(
            checkInLinkArena = { false },
            isStoryBattleMap = { true },
            isForceDeployedChar = { it == 0x01 },
        )

        // Verify RegisterPrepUnitList / GetUnitFromPrepList / PrepSetUnitAmount / PrepGetUnitAmount.
        roster.registerPrepUnitList(0, 7)
        assertEquals(7, roster.getUnitFromPrepList(0))
        roster.prepSetUnitAmount(1)
        assertEquals(1, roster.prepGetUnitAmount())

        // Verify IsCharacterForceDeployed and CalcForceDeployedUnitCounts.
        assertTrue(roster.isCharacterForceDeployed(0x01))
        assertFalse(roster.isCharacterForceDeployed(0x02))
        assertEquals(1, roster.calcForceDeployedUnitCounts(units))

        // Run MakePrepUnitList on f01707 EWRAM and compare every slot against f01797 gPrepUnitList.
        roster.makePrepUnitList(units)
        val expectedAmount = afterRam.getInt(0x0121CC + 0x100)
        assertEquals(expectedAmount, roster.prepGetUnitAmount())
        assertEquals(13, roster.prepGetUnitAmount())
        for (i in 0 until expectedAmount) {
            val ptr = afterRam.getInt(0x0121CC + i * 4)
            val expectedUid = ((ptr - 0x0202BE4C) / 0x48) + 1
            assertEquals(expectedUid, roster.getUnitFromPrepList(i), "Slot $i mismatch")
        }

        // Run PrepAutoCapDeployUnits with Chapter 6 max deploy = 10 and verify return counts & states.
        val capState = PrepAutoCapState(maxCounter = 10)
        roster.prepAutoCapDeployUnits(units, capState)
        assertEquals(10, capState.curCounter)
        assertEquals(10, capState.maxCounter)
        assertEquals(13, capState.unitCount)
        for (i in 1..17) {
            val expectedState = afterRam.getInt(0x02BE4C + (i - 1) * 0x48 + 0x0C)
            assertEquals(expectedState, units.state(i), "Unit $i state mismatch")
        }

        // Also exercise the over-cap branch (`curCounter >= maxCounter` sets state = US_NOT_DEPLOYED).
        val tightCap = PrepAutoCapState(maxCounter = 8)
        roster.prepAutoCapDeployUnits(units, tightCap)
        assertEquals(8, tightCap.curCounter)
        assertEquals(PrepRoster.US_NOT_DEPLOYED, units.state(9))
        assertEquals(PrepRoster.US_NOT_DEPLOYED, units.state(10))

        // And the unitCount < maxCounter clamp branch.
        val wideCap = PrepAutoCapState(maxCounter = 20)
        roster.prepAutoCapDeployUnits(units, wideCap)
        assertEquals(13, wideCap.maxCounter)
    }

    private class EwramUnitAccess(
        ewram: ByteArray,
        private val rom: ByteBuffer,
    ) : PrepUnitAccess {
        private val buf = ByteBuffer.wrap(ewram.copyOf()).order(ByteOrder.LITTLE_ENDIAN)

        private fun off(unitId: Int): Int = 0x02BE4C + (unitId - 1) * 0x48

        override fun isValid(unitId: Int): Boolean =
            unitId in 1..62 && buf.getInt(off(unitId)) != 0

        override fun state(unitId: Int): Int = buf.getInt(off(unitId) + 0x0C)

        override fun setState(unitId: Int, value: Int) {
            buf.putInt(off(unitId) + 0x0C, value)
        }

        override fun charId(unitId: Int): Int {
            val pChar = buf.getInt(off(unitId)) - 0x08000000
            return rom.get(pChar + 4).toInt() and 0xFF
        }

        override fun attributes(unitId: Int): Int {
            val pChar = buf.getInt(off(unitId)) - 0x08000000
            val pClass = buf.getInt(off(unitId) + 4) - 0x08000000
            return rom.getInt(pChar + 0x28) or rom.getInt(pClass + 0x28)
        }
    }
}
