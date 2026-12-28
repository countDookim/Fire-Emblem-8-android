package fe8.testing

import fe8.game.RomView
import fe8.game.bm.ActiveUnit
import fe8.game.bm.UnitTable
import fe8.game.bm.VisitAction
import fe8.game.ui.Menu
import gba.core.VerifiesPort
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential test for `C14-visit-p1` against `ram_trace_ch1_visit`.
 */
class VisitActionDifferentialTest {
    private val assetsRoot: Path = Path.of(System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"))
    private val runDir: Path = assetsRoot.resolve("reference/out/ram_trace_ch1_visit")
    private val rom: RomView by lazy {
        RomView(listOf(0x08000000 to Files.readAllBytes(assetsRoot.resolve("baserom.gba"))))
    }

    @Test
    @VerifiesPort(
        "VisitCommandEffect",
        "ActionVisitAndSeize",
        "StartAvailableTileEvent",
        "GetAvailableTileEventCommand",
    )
    fun visitHouseAt10_4MatchesCapturedCallsAndActionType() {
        val eirikaAll = Files.readAllBytes(runDir.resolve("eirika.watch.bin"))
        val eirikaEnd = eirikaAll.copyOfRange(eirikaAll.size - 0x48, eirikaAll.size)
        val units = UnitTable(rom)
        System.arraycopy(eirikaEnd, 0, units.bytes, units.unitOffset(2), 0x48)
        val active = ActiveUnit().apply {
            unitId = 2
            action.subjectIndex = 2
        }
        val visit = VisitAction(units, active)
        val calls = Files.readAllLines(runDir.resolve("calls.txt"))
        val visitRet = calls.first { it.startsWith("call_VisitCommandEffect_1_exit ") }
            .split(" ")[3].toInt(16)
        val actionRet = calls.first { it.startsWith("call_ActionVisitAndSeize_1_exit ") }
            .split(" ")[3].toInt(16)

        val log = mutableListOf<String>()
        val houseMatch = VisitAction.TileEventMatch(
            commandId = VisitAction.TILE_COMMAND_VISIT,
            xPos = 10,
            yPos = 4,
            givenMoney = 0,
            scriptPtr = 0x089ED000,
        )
        visit.hooks.menuFrozenHelpBox = { _, msg -> log += "help:${msg.toString(16)}" }
        visit.hooks.searchAvailableTileEvent = { x, y ->
            if (x == 10 && y == 4) houseMatch else null
        }
        visit.hooks.setBmMapUnit = { x, y, cid -> log += "map:$x,$y,$cid" }
        visit.hooks.clearActiveEventRegistry = { log += "clearReg" }
        visit.hooks.startEventFromInfo = { m, exec -> log += "event:${m.commandId}@${m.xPos},${m.yPos}:$exec" }

        assertEquals(0x08, visit.visitCommandEffect(5, Menu.MENU_DISABLED))
        assertTrue(log.contains("help:84c"))
        assertEquals(visitRet, visit.visitCommandEffect(5, Menu.MENU_ENABLED))
        assertEquals(0x17, visitRet)
        assertEquals(0x10, active.action.unitActionType)

        assertEquals(VisitAction.TILE_COMMAND_VISIT, visit.getAvailableTileEventCommand(10, 4))
        assertEquals(VisitAction.TILE_COMMAND_NONE, visit.getAvailableTileEventCommand(8, 4))
        visit.hooks.isSkirmish = { true }
        assertEquals(VisitAction.TILE_COMMAND_NONE, visit.getAvailableTileEventCommand(10, 4))
        visit.hooks.isSkirmish = { false }

        assertEquals(actionRet, visit.actionVisitAndSeize())
        assertEquals(0, actionRet)
        assertTrue(log.any { it.startsWith("map:10,4,") })
        assertTrue(log.contains("clearReg"))
        assertTrue(log.contains("event:16@10,4:1"))
    }
}
