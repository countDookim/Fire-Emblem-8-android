package fe8.testing

import fe8.game.prep.PrepUnitAccess
import fe8.game.unitlist.PrepUnitListMode
import fe8.game.unitlist.PrepUnitListModeHooks
import fe8.game.unitlist.UnitListState
import gba.core.VerifiesPort
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential test for `PW-prep-deploy-p3` against `ram_trace_prep_unit_select`
 * (`f02100..f02205`).
 */
class PrepUnitListModeDifferentialTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_prep_unit_select",
    )

    private fun readEwram(frame: String): ByteBuffer =
        ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("$frame.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)

    private fun unitAccess(ram: ByteBuffer): PrepUnitAccess = object : PrepUnitAccess {
        private fun off(unitId: Int): Int = 0x02BE4C + (unitId - 1) * 0x48
        override fun isValid(unitId: Int): Boolean =
            unitId in 1..62 && ram.getInt(off(unitId)) != 0
        override fun state(unitId: Int): Int = ram.getInt(off(unitId) + 0x0C)
        override fun setState(unitId: Int, value: Int) { ram.putInt(off(unitId) + 0x0C, value) }
        override fun charId(unitId: Int): Int = unitId
        override fun attributes(unitId: Int): Int = 0
    }

    @Test
    @VerifiesPort("StartUnitListScreenPrepMenu", "UnitList_TogglePrepDeployState")
    fun verifiesPrepMenuUnitListEntryAndToggleAgainstCapture() {
        val ram = readEwram("f02151")
        val targetAfterA = readEwram("f02183")
        val calls = Files.readAllLines(runDir.resolve("calls.txt"))
        assertTrue(calls.any { it.startsWith("call_StartUnitListScreenPrepMenu_1_entry 2100 ") })
        assertTrue(calls.any { it.startsWith("call_UnitList_TogglePrepDeployState_1_entry 2152 ") })

        val events = mutableListOf<String>()
        val mode = PrepUnitListMode(
            units = unitAccess(ram),
            hooks = object : PrepUnitListModeHooks {
                override fun getChapterAllyUnitCount(): Int = 10
                override fun startPrepUnitListProc(hasParent: Boolean) {
                    events += "start:$hasParent"
                }
                override fun deployUnit(state: UnitListState, unitId: Int) {
                    events += "deploy:$unitId"
                }
                override fun undeployUnit(state: UnitListState, unitId: Int) {
                    events += "undeploy:$unitId"
                }
            },
        )

        val state = UnitListState()
        mode.startUnitListScreenPrepMenu(state, hasParent = true)
        assertTrue(events.contains("start:true"))
        assertEquals(UnitListState.MODE_PREPMENU, state.mode)
        assertEquals(10, state.allyCount)
        assertEquals(0, state.deployedCount)

        // UnitListScreenProc at 0x02025234 (f02151 -> f02183): mode byte at +0x39 == 1.
        assertEquals(UnitListState.MODE_PREPMENU, ram.get(0x025234 + 0x39).toInt() and 0xFF)

        // Selected deployed unit [1] (unitId=1, Eirika, state=0x01) triggers undeploy path.
        mode.togglePrepDeployState(state, unitId = 1, cursorRow = 0)
        assertTrue(events.contains("undeploy:1"))
        // Eirika remains deployed in f02183 because she is force-deployed.
        assertEquals(
            ram.getInt(0x02BE4C + 0x0C),
            targetAfterA.getInt(0x02BE4C + 0x0C),
        )
    }
}
