package fe8.testing

import fe8.game.RomView
import fe8.game.bm.ActiveUnit
import fe8.game.bm.PlaySt
import fe8.game.bm.SeizeAction
import fe8.game.bm.UnitTable
import fe8.game.bm.VisitAction
import fe8.game.ui.Menu
import gba.core.VerifiesPort
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential test for `C14-seize-p1` against `ram_trace_ch1_seize`.
 */
class SeizeActionDifferentialTest {
    private val assetsRoot: Path = Path.of(System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"))
    private val runDir: Path = assetsRoot.resolve("reference/out/ram_trace_ch1_seize")
    private val rom: RomView by lazy {
        RomView(listOf(0x08000000 to Files.readAllBytes(assetsRoot.resolve("baserom.gba"))))
    }

    @Test
    @VerifiesPort("CanUnitSeize", "UnitActionMenu_CanSeize", "UnitActionMenu_Seize")
    fun seizeUsabilityAndExecutionMatchChapter1GateCapture() {
        val ewram = Files.readAllBytes(runDir.resolve("f02255.ewram.bin"))
        val units = UnitTable(rom)
        units.loadFrom(ewram)
        val playSt = PlaySt().apply {
            chapterIndex = ewram[0x2BCF0 + 0x0E].toInt() and 0xFF
            chapterModeIndex = ewram[0x2BCF0 + 0x1B].toInt() and 0xFF
        }
        val active = ActiveUnit().apply {
            unitId = 2 // Eirika in chapter1.sav slot
            action.subjectIndex = 2
        }
        val visit = VisitAction(units, active)
        visit.hooks.searchAvailableTileEvent = { x, y ->
            if (x == 2 && y == 2) {
                VisitAction.TileEventMatch(VisitAction.TILE_COMMAND_SEIZE, 2, 2, 0, 0x089ED100)
            } else {
                null
            }
        }
        val seize = SeizeAction(units, active, playSt, visit)

        // Seth (unit 1) cannot seize; Eirika (unit 2) can.
        assertFalse(seize.canUnitSeize(1))
        assertTrue(seize.canUnitSeize(2))

        // At gate (2,2), UnitActionMenu_CanSeize returns MENU_ENABLED (1).
        assertEquals(Menu.MENU_ENABLED, seize.unitActionMenuCanSeize())
        // Off gate (2,5), returns MENU_NOTSHOWN (3).
        units.bytes[units.unitOffset(2) + 0x11] = 5
        assertEquals(Menu.MENU_NOTSHOWN, seize.unitActionMenuCanSeize())
        units.bytes[units.unitOffset(2) + 0x11] = 2

        val calls = Files.readAllLines(runDir.resolve("calls.txt"))
        val expectedRet = calls.first { it.startsWith("call_UnitActionMenu_Seize_1_exit ") }
            .split(" ")[3].toInt(16)
        assertEquals(expectedRet, seize.unitActionMenuSeize())
        assertEquals(0x17, expectedRet)
        assertEquals(SeizeAction.UNIT_ACTION_SEIZE, active.action.unitActionType)
        assertTrue((units.state(2) and SeizeAction.US_HAS_MOVED) != 0)
    }
}
