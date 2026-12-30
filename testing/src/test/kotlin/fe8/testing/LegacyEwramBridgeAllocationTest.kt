package fe8.testing

import fe8.domain.GameSession
import fe8.game.RomView
import fe8.game.bm.BmContainer
import fe8.game.bm.BmSt
import fe8.game.bm.PlaySt
import fe8.game.bm.UnitTable
import fe8.game.bridge.LegacyEwramBridge
import gba.testkit.AllocationMeter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/**
 * Verifies that [LegacyEwramBridge] performs **0 B** heap allocations per full session sync in
 * both directions. Automatically isolated in `:testing:serialTest` by `AllocationMeter` usage.
 */
@Tag("serial")
class LegacyEwramBridgeAllocationTest {
    @Test
    fun fullSessionSyncAllocatesZeroBytes() {
        val rom = buildSyntheticRom()
        val unitTable = UnitTable(rom)
        unitTable.initUnits()
        val container = BmContainer()
        val playSt = PlaySt()
        val bmSt = BmSt()
        val session = GameSession()
        val blue = session.roster.unit(0x01)!!
        blue.characterId = 1
        blue.classId = 2
        LegacyEwramBridge.syncSessionToLegacy(session, unitTable, container, playSt, bmSt)

        val toLegacy = AllocationMeter.measureMin(warmup = 500, iterations = 1000) {
            LegacyEwramBridge.syncSessionToLegacy(session, unitTable, container, playSt, bmSt)
        }
        val fromLegacy = AllocationMeter.measureMin(warmup = 500, iterations = 1000) {
            LegacyEwramBridge.syncSessionFromLegacy(
                unitTable,
                rom,
                container,
                playSt,
                bmSt,
                session,
            )
        }
        assertEquals(0L, toLegacy, "syncSessionToLegacy allocated $toLegacy bytes")
        assertEquals(0L, fromLegacy, "syncSessionFromLegacy allocated $fromLegacy bytes")
    }

    private fun buildSyntheticRom(): RomView {
        val bytes = ByteArray(0x01000000)
        val charBase = LegacyEwramBridge.CHARACTER_DATA_ADDR - 0x08000000
        bytes[charBase + 4] = 1
        val classBase = LegacyEwramBridge.CLASS_DATA_ADDR - 0x08000000
        bytes[classBase + LegacyEwramBridge.CLASS_ENTRY_SIZE + 4] = 2
        return RomView.ofRom(bytes)
    }
}
