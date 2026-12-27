package fe8.testing

import fe8.game.RomView
import fe8.game.bm.ActiveUnit
import fe8.game.bm.BmSt
import fe8.game.bm.TradeMenu
import fe8.game.bm.UnitTable
import gba.core.VerifiesPort
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential test for `C14-trade-p3` against `ram_trace_ch1_trade`.
 */
class TradeMenuExecutionDifferentialTest {
    private val assetsRoot: Path = Path.of(System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"))
    private val runDir: Path = assetsRoot.resolve("reference/out/ram_trace_ch1_trade")
    private val rom: RomView by lazy {
        RomView(listOf(0x08000000 to Files.readAllBytes(assetsRoot.resolve("baserom.gba"))))
    }

    @Test
    @VerifiesPort(
        "TradeMenu_ApplyItemSwap",
        "TradeMenu_OnInitUnselected",
        "TradeMenu_OnLoopUnselected",
        "TradeMenu_OnInitSelected",
        "TradeMenu_OnLoopSelected",
        "TradeMenu_OnEndSelected",
        "TradeMenu_ClearDisplay",
        "TradeMenu_HelpBox_OnInit",
    )
    fun twoSwapsMatchCapturedEndInventoriesForFranzAndGilliam() {
        val franzAll = Files.readAllBytes(runDir.resolve("franz.watch.bin"))
        val gilliamAll = Files.readAllBytes(runDir.resolve("gilliam.watch.bin"))
        val units = UnitTable(rom)
        System.arraycopy(franzAll, 0, units.bytes, units.unitOffset(3), 0x48)
        System.arraycopy(gilliamAll, 0, units.bytes, units.unitOffset(4), 0x48)
        val active = ActiveUnit()
        val trade = TradeMenu(units, active, BmSt())
        trade.unitIds[TradeMenu.POS_L] = 3
        trade.unitIds[TradeMenu.POS_R] = 4

        val log = mutableListOf<String>()
        trade.hooks.displayUiHand = { x, y -> log += "hand:$x,$y" }
        trade.hooks.displayFrozenUiHand = { x, y -> log += "fhand:$x,$y" }
        trade.hooks.procGoto = { log += "goto:$it" }
        trade.hooks.procBreak = { log += "break" }
        trade.hooks.playSfx = { log += "sfx:${it.toString(16)}" }
        trade.hooks.endFaceById = { log += "endFace:$it" }
        trade.hooks.startHelpBox = { x, y, item -> log += "help:$x,$y:${item.toString(16)}" }
        trade.hooks.endHelpBox = { log += "endHelp" }

        // Swap 1: move Franz slot 0 (0x2B14) to Gilliam empty slot 1 (extra cell).
        trade.extraCell = true
        trade.tradeMenuOnInitUnselected()
        assertFalse(trade.extraCell)
        trade.tradeMenuOnLoopUnselected(TradeMenu.KEY_R, 0)
        assertTrue(log.contains("help:16,72:2b14"))
        trade.tradeMenuOnLoopUnselected(TradeMenu.KEY_A, 0)
        assertTrue(log.contains("goto:1"))

        trade.tradeMenuOnInitSelected()
        assertTrue(trade.extraCell)
        assertEquals(TradeMenu.POS_R, trade.hoverColumn)
        assertEquals(1, trade.hoverRow)
        trade.tradeMenuOnLoopSelected(TradeMenu.KEY_A, 0)
        assertTrue(trade.hasTraded)
        assertEquals(TradeMenu.UNIT_ACTION_TRADED, active.action.unitActionType)
        assertTrue(log.contains("break"))
        trade.tradeMenuOnEndSelected()
        assertEquals(TradeMenu.POS_L, trade.hoverColumn)
        assertEquals(0, trade.hoverRow)

        // Swap 2: swap Franz slot 2 (0x036C) with Gilliam slot 0 (0x2D14).
        trade.hoverColumn = TradeMenu.POS_L
        trade.hoverRow = 2
        trade.selectedColumn = TradeMenu.POS_R
        trade.selectedRow = 0
        trade.tradeMenuApplyItemSwap()

        // Compare directly against final captured frame of ram_trace_ch1_trade.
        val endOff = franzAll.size - 0x48
        for (slot in 0 until 5) {
            val expectedFranz = (franzAll[endOff + 0x1E + slot * 2].toInt() and 0xFF) or
                ((franzAll[endOff + 0x1E + slot * 2 + 1].toInt() and 0xFF) shl 8)
            val expectedGilliam = (gilliamAll[endOff + 0x1E + slot * 2].toInt() and 0xFF) or
                ((gilliamAll[endOff + 0x1E + slot * 2 + 1].toInt() and 0xFF) shl 8)
            assertEquals(expectedFranz, units.item(3, slot), "Franz slot $slot")
            assertEquals(expectedGilliam, units.item(4, slot), "Gilliam slot $slot")
        }

        trade.tradeMenuClearDisplay()
        assertTrue(log.contains("endFace:0"))
        assertTrue(log.contains("endFace:1"))

        trade.tradeMenuOnLoopUnselected(TradeMenu.KEY_B, 0)
        assertTrue(log.contains("goto:2"))
    }
}
