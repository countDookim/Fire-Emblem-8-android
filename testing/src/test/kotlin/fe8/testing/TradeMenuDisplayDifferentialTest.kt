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
 * Differential test for `C14-trade-p2` against `ram_trace_ch1_trade`.
 */
class TradeMenuDisplayDifferentialTest {
    private val assetsRoot: Path = Path.of(System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"))
    private val runDir: Path = assetsRoot.resolve("reference/out/ram_trace_ch1_trade")
    private val rom: RomView by lazy {
        RomView(listOf(0x08000000 to Files.readAllBytes(assetsRoot.resolve("baserom.gba"))))
    }

    @Test
    @VerifiesPort(
        "TradeMenu_HighlightUpdater_OnInit",
        "TradeMenu_HighlightUpdater_OnLoop",
        "TradeMenu_GetAdjustedRow",
        "TradeMenu_InitItemText",
        "TradeMenu_RefreshItemText",
        "TradeMenu_RefreshSelectableCells",
        "TradeMenu_UpdateSelection",
        "TradeMenu_LoadForcedInitialHover",
    )
    fun displayAndNavigationMatchFranzGilliamLayout() {
        val franzBytes = Files.readAllBytes(runDir.resolve("franz.watch.bin")).copyOfRange(0, 0x48)
        val gilliamBytes = Files.readAllBytes(runDir.resolve("gilliam.watch.bin")).copyOfRange(0, 0x48)
        val units = UnitTable(rom)
        System.arraycopy(franzBytes, 0, units.bytes, units.unitOffset(3), 0x48)
        System.arraycopy(gilliamBytes, 0, units.bytes, units.unitOffset(4), 0x48)
        val bmSt = BmSt().apply { unk3F = 2 }
        val trade = TradeMenu(units, ActiveUnit(), bmSt)
        trade.unitIds[TradeMenu.POS_L] = 3
        trade.unitIds[TradeMenu.POS_R] = 4

        val log = mutableListOf<String>()
        trade.hooks.clearUiItemHover = { x, y, w -> log += "clear:$x,$y,$w" }
        trade.hooks.drawUiItemHover = { x, y, w -> log += "draw:$x,$y,$w" }
        trade.hooks.initTextDb = { c, r, w -> log += "init:$c,$r,$w" }
        trade.hooks.clearBg0Rows = { y, n -> log += "clearBg0:$y,$n" }
        trade.hooks.clearText = { c, r -> log += "ct:$c,$r" }
        trade.hooks.drawItemMenuLine = { c, r, item, _, x, y ->
            log += "line:$c,$r:${item.toString(16)}@$x,$y"
        }
        trade.hooks.enableBg0Sync = { log += "bg0sync" }
        trade.hooks.playSfx = { log += "sfx:${it.toString(16)}" }
        trade.hooks.procGoto = { log += "goto:$it" }

        trade.tradeMenuRefreshSelectableCells()
        // Franz has 4 items (0..3), Gilliam has 1 item (0).
        assertTrue(trade.hasItem[0][3])
        assertFalse(trade.hasItem[0][4])
        assertTrue(trade.hasItem[1][0])
        assertFalse(trade.hasItem[1][1])
        assertEquals(0, trade.tradeMenuGetAdjustedRow(TradeMenu.POS_R, 3))

        trade.tradeMenuInitItemText()
        assertEquals(10, log.count { it.startsWith("init:") })

        trade.tradeMenuRefreshItemText()
        assertTrue(log.contains("clearBg0:9,11"))
        assertTrue(log.contains("line:0,0:2b14@2,9"))
        assertTrue(log.contains("line:1,0:2d14@16,9"))
        assertTrue(log.contains("bg0sync"))

        bmSt.unk3F = -1
        assertTrue(trade.tradeMenuLoadForcedInitialHover())
        bmSt.unk3F = 2
        assertFalse(trade.tradeMenuLoadForcedInitialHover())
        assertEquals(TradeMenu.POS_L, trade.hoverColumn)
        assertEquals(2, trade.hoverRow)
        assertEquals(2, bmSt.unk3F)
        assertTrue(log.contains("goto:${TradeMenu.L_TRADEMENU_SELECTED}"))

        trade.tradeMenuHighlightUpdaterOnInit()
        assertEquals(TradeMenu.POS_INVALID, trade.highlightColumn)
        trade.tradeMenuHighlightUpdaterOnLoop()
        assertTrue(log.contains("draw:2,13,12"))

        // Moving RIGHT from Franz row 2 clamps to Gilliam row 0.
        assertTrue(trade.tradeMenuUpdateSelection(TradeMenu.KEY_RIGHT))
        assertEquals(TradeMenu.POS_R, trade.hoverColumn)
        assertEquals(0, trade.hoverRow)
        assertTrue(log.contains("sfx:67"))

        trade.tradeMenuHighlightUpdaterOnLoop()
        assertTrue(log.contains("clear:2,13,12"))
        assertTrue(log.contains("draw:16,9,12"))
    }
}
