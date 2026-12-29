package fe8.testing

import fe8.game.bm.UnitSort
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
 * Differential test for `PW-prep-menu-p2` against `ram_trace_prep_main_menu` (`f01707`, `f01797`, `f02081`).
 */
class PrepUnitSortDifferentialTest {
    private val assetsDir: Path = Path.of(System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"))
    private val runDir: Path = assetsDir.resolve("reference/out/ram_trace_prep_main_menu")

    @VerifiesPort(
        "PrepGetDeployedUnitAmt",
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
        val atMenuRam = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("f01797.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val afterSubRam = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("f02081.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)

        var wmPid = 0
        var inWmBase = false
        val roster = PrepRoster(
            isWorldMapBaseMenu = { inWmBase },
            getGMapBaseMenuPid = { wmPid },
            setGMapBaseMenuPid = { wmPid = it },
        )

        // Verify PrepGetLatestCharId / PrepSetLatestCharId on both normal prep and WM base menu arms.
        assertEquals(atMenuRam.getInt(0x0121CC + 0x104), roster.prepGetLatestCharId())
        roster.prepSetLatestCharId(afterSubRam.getInt(0x0121CC + 0x104))
        assertEquals(1, roster.prepGetLatestCharId())
        inWmBase = true
        roster.prepSetLatestCharId(0x0F)
        assertEquals(0x0F, roster.prepGetLatestCharId())
        assertEquals(0x0F, wmPid)
        inWmBase = false
        assertEquals(1, roster.prepGetLatestCharId())

        // Verify IsUnitInCurrentRoster on live Chapter 6 blue units.
        val units = EwramUnitAccess(beforeRam, rom)
        assertTrue(roster.isUnitInCurrentRoster(units, 1))
        assertFalse(roster.isUnitInCurrentRoster(units, 13)) // US_DEAD
        assertFalse(roster.isUnitInCurrentRoster(units, 15)) // US_BIT16

        // Exercise CA_SUPPLY branch: sets unit state = US_NOT_DEPLOYED and returns false.
        val supplyAccess = object : PrepUnitAccess by units {
            override fun attributes(unitId: Int): Int =
                if (unitId == 2) PrepRoster.CA_SUPPLY else units.attributes(unitId)
        }
        assertFalse(roster.isUnitInCurrentRoster(supplyAccess, 2))
        assertEquals(PrepRoster.US_NOT_DEPLOYED, units.state(2))

        // Restore unit 2 state and run MakePrepUnitList + PrepGetDeployedUnitAmt.
        val unitsFresh = EwramUnitAccess(beforeRam, rom)
        roster.makePrepUnitList(unitsFresh)
        assertEquals(10, roster.prepGetDeployedUnitAmt(unitsFresh, 10))
        assertEquals(8, roster.prepGetDeployedUnitAmt(unitsFresh, 8))
        assertEquals(PrepRoster.US_NOT_DEPLOYED, unitsFresh.state(9) and PrepRoster.US_NOT_DEPLOYED)
        assertEquals(PrepRoster.US_NOT_DEPLOYED, unitsFresh.state(10) and PrepRoster.US_NOT_DEPLOYED)

        // Verify InitUnitStack and PushUnit against real unit structs from f01707.
        val stackBuf = ByteArray(UnitSort.BLUE_UNIT_COUNT * UnitSort.UNIT_STRUCT_SIZE)
        val unitSort = UnitSort()
        unitSort.initUnitStack(stackBuf)
        assertEquals(0, unitSort.count)
        assertEquals(1, unitSort.nextIndex)

        val srcCopy = beforeRam.copyOf()
        val u1Off = 0x02BE4C
        val u2Off = 0x02BE4C + UnitSort.UNIT_STRUCT_SIZE
        val origU1MaxHp = srcCopy[u1Off + 0x12]
        unitSort.pushUnit(srcCopy, u1Off)
        unitSort.pushUnit(srcCopy, u2Off)

        assertEquals(2, unitSort.count)
        assertEquals(3, unitSort.nextIndex)
        assertEquals(1, stackBuf[0x0B].toInt() and 0xFF)
        assertEquals(2, stackBuf[UnitSort.UNIT_STRUCT_SIZE + 0x0B].toInt() and 0xFF)
        assertEquals(origU1MaxHp, stackBuf[0x12])
        assertEquals(0.toByte(), srcCopy[u1Off + 0x12]) // source maxHP cleared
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
