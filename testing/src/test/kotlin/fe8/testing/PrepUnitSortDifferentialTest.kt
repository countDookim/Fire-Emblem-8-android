package fe8.testing

import fe8.game.bm.UnitSort
import fe8.game.prep.PrepRoster
import fe8.game.prep.PrepUnitAccess
import gba.core.VerifiesPort
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential test for `PW-prep-menu-p2` against `ram_trace_prep_main_menu`
 * (`f01707`, `f01797`, `f02081`).
 */
class PrepUnitSortDifferentialTest {
    private val assetsDir: Path = Path.of(System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"))
    private val runDir: Path = assetsDir.resolve("reference/out/ram_trace_prep_main_menu")

    @VerifiesPort(
        "PrepGetLatestCharId",
        "PrepSetLatestCharId",
        "IsUnitInCurrentRoster",
        "InitUnitStack",
        "PushUnit",
    )
    @Test
    fun matchesPrepSortHelpersAndUnitStackAgainstCapture() {
        val rom = ByteBuffer.wrap(Files.readAllBytes(assetsDir.resolve("baserom.gba")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val beforeRam = Files.readAllBytes(runDir.resolve("f01707.ewram.bin"))
        val atMenuRam = Files.readAllBytes(runDir.resolve("f01797.ewram.bin"))
        val atMenuBuf = ByteBuffer.wrap(atMenuRam).order(ByteOrder.LITTLE_ENDIAN)
        val afterSubBuf = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("f02081.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)

        var wmPid = 0
        var inWmBase = false
        val roster = PrepRoster(
            isWorldMapBaseMenu = { inWmBase },
            getGMapBaseMenuPid = { wmPid },
            setGMapBaseMenuPid = { wmPid = it },
        )

        // Verify PrepGetLatestCharId / PrepSetLatestCharId against captured gPrepUnitList.latest_pid.
        assertEquals(atMenuBuf.getInt(0x0121CC + 0x104), roster.prepGetLatestCharId())
        roster.prepSetLatestCharId(afterSubBuf.getInt(0x0121CC + 0x104))
        assertEquals(1, roster.prepGetLatestCharId())

        // Verify IsUnitInCurrentRoster on live Chapter 6 blue units.
        val units = EwramUnitAccess(beforeRam, rom)
        assertTrue(roster.isUnitInCurrentRoster(units, 1))
        assertFalse(roster.isUnitInCurrentRoster(units, 13)) // US_DEAD
        assertFalse(roster.isUnitInCurrentRoster(units, 15)) // US_BIT16

        // Run the full ReorderPlayerUnitsBasedOnDeployment push sequence on f01707.ewram.bin
        // and compare the resulting stack bytes against gPrepUnitPool (0x020111CC) /
        // gUnitArrayBlue (0x0202BE4C) in f01797.ewram.bin.
        val stackBuf = ByteArray(UnitSort.BLUE_UNIT_COUNT * UnitSort.UNIT_STRUCT_SIZE)
        val unitSort = UnitSort()
        unitSort.initUnitStack(stackBuf)
        assertEquals(0, unitSort.count)
        assertEquals(1, unitSort.nextIndex)

        val srcCopy = beforeRam.copyOf()
        val reorderUnits = EwramUnitAccess(srcCopy, rom)
        // Chapter 6 force-deploys Eirika (charId == 0x01).
        for (i in 1 until 64) {
            if (!reorderUnits.isValid(i)) continue
            reorderUnits.setState(i, reorderUnits.state(i) and 0xFDFFFFFF.toInt())
            if (roster.isUnitInCurrentRoster(reorderUnits, i) && reorderUnits.charId(i) == 0x01) {
                unitSort.pushUnit(srcCopy, 0x02BE4C + (i - 1) * UnitSort.UNIT_STRUCT_SIZE)
            }
        }
        for (i in 1 until 64) {
            if (!reorderUnits.isValid(i)) continue
            if (!roster.isUnitInCurrentRoster(reorderUnits, i) || reorderUnits.charId(i) != 0x01) {
                unitSort.pushUnit(srcCopy, 0x02BE4C + (i - 1) * UnitSort.UNIT_STRUCT_SIZE)
            }
        }

        assertEquals(17, unitSort.count)
        assertEquals(18, unitSort.nextIndex)
        val poolBytes = unitSort.count * UnitSort.UNIT_STRUCT_SIZE
        val expectedPool = atMenuRam.copyOfRange(0x0111CC, 0x0111CC + poolBytes)
        val expectedBlue = atMenuRam.copyOfRange(0x02BE4C, 0x02BE4C + poolBytes)
        assertArrayEquals(expectedPool, stackBuf.copyOfRange(0, poolBytes), "gPrepUnitPool mismatch")
        assertArrayEquals(expectedBlue, stackBuf.copyOfRange(0, poolBytes), "gUnitArrayBlue mismatch")
        // Verify source maxHP was cleared on PushUnit.
        assertEquals(0.toByte(), srcCopy[0x02BE4C + 0x12])
    }

    private class EwramUnitAccess(
        ewram: ByteArray,
        private val rom: ByteBuffer,
    ) : PrepUnitAccess {
        private val buf = ByteBuffer.wrap(ewram).order(ByteOrder.LITTLE_ENDIAN)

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
