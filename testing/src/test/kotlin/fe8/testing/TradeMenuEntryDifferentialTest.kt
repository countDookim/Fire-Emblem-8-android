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
 * Differential test for `C14-trade-p1` against `ram_trace_ch1_trade`.
 */
class TradeMenuEntryDifferentialTest {
    private val assetsRoot: Path = Path.of(System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"))
    private val runDir: Path = assetsRoot.resolve("reference/out/ram_trace_ch1_trade")
    private val rom: RomView by lazy {
        RomView(listOf(0x08000000 to Files.readAllBytes(assetsRoot.resolve("baserom.gba"))))
    }

    @Test
    @VerifiesPort(
        "TradeCommandEffect",
        "TradeTargetSelection_OnInit",
        "TradeSelection_OnChange",
        "TradeSelection_OnSelect",
        "ItemSubMenu_TradeItem",
        "StartTradeMenu",
        "TradeMenu_InitUnitNameDisplay",
        "TradeMenu_InitItemDisplay",
    )
    fun tradeEntryAndDisplaySetupMatchCapturedCalls() {
        val franzBytes = Files.readAllBytes(runDir.resolve("franz.watch.bin")).copyOfRange(0, 0x48)
        val gilliamBytes = Files.readAllBytes(runDir.resolve("gilliam.watch.bin")).copyOfRange(0, 0x48)
        val units = UnitTable(rom)
        System.arraycopy(franzBytes, 0, units.bytes, units.unitOffset(3), 0x48)
        System.arraycopy(gilliamBytes, 0, units.bytes, units.unitOffset(4), 0x48)
        val active = ActiveUnit().apply {
            unitId = 3
            action.itemSlotIndex = 1
        }
        val bmSt = BmSt()
        val trade = TradeMenu(units, active, bmSt)
        val calls = Files.readAllLines(runDir.resolve("calls.txt"))
        val cmdRet = calls.first { it.startsWith("call_TradeCommandEffect_1_exit ") }
            .split(" ")[3].toInt(16)

        val log = mutableListOf<String>()
        trade.hooks.clearBg0Bg1 = { log += "clearBg" }
        trade.hooks.makeTradeTargetList = { log += "targets:$it" }
        trade.hooks.newTargetSelection = { log += "sel:${it.toString(16)}" }
        trade.hooks.startSubtitleHelp = { log += "sub:${it.toString(16)}" }
        trade.hooks.changeActiveUnitFacing = { x, y -> log += "face:$x,$y" }
        trade.hooks.drawUnitInfoWindow = { log += "info:$it" }
        trade.hooks.closeItemSubMenu = { log += "closeSub" }
        trade.hooks.endFaceById = { log += "endFace:$it" }
        trade.hooks.startTradeMenuProc = { log += "proc:${it.toString(16)}"; 77 }
        trade.hooks.getUnitItemCount = { if (it == 3) 4 else 1 }
        trade.hooks.getUnitPortraitId = { it * 10 }
        trade.hooks.startFace = { slot, fid, x, y, disp -> log += "sface:$slot,$fid@$x,$y:$disp" }
        trade.hooks.drawUiFrame2 = { x, y, w, h, st -> log += "frame:$x,$y,${w}x$h:$st" }
        trade.hooks.resetTextFont = { log += "resetFont" }
        trade.hooks.resetIconGraphics = { log += "resetIcons" }
        trade.hooks.loadIconPalettes = { log += "pal:$it" }
        trade.hooks.initItemText = { log += "initText" }
        trade.hooks.refreshItemText = { log += "refreshText" }
        trade.hooks.enableBg0Bg1Sync = { log += "sync01" }

        assertEquals(cmdRet, trade.tradeCommandEffect())
        assertEquals(0x07, cmdRet)
        assertTrue(log.contains("targets:3"))
        assertTrue(log.contains("sel:859d2f8"))

        trade.tradeTargetSelectionOnInit()
        assertTrue(log.contains("sub:874"))
        assertEquals(0, trade.tradeSelectionOnChange(4, 7, 2))
        assertTrue(log.contains("face:7,2"))
        assertTrue(log.contains("info:4"))

        assertEquals(1, trade.itemSubMenuTradeItem())
        assertEquals(1, bmSt.unk3F)
        assertTrue(log.contains("closeSub"))
        assertTrue(log.contains("endFace:0"))

        assertEquals(0x17, trade.tradeSelectionOnSelect(4))
        assertEquals(TradeMenu.UNIT_ACTION_TRADED_1D, active.action.unitActionType)
        assertEquals(3, trade.unitIds[0])
        assertEquals(4, trade.unitIds[1])
        assertFalse(trade.hasTraded)
        assertEquals(TradeMenu.POS_L, trade.hoverColumn)
        assertEquals(0, trade.hoverRow)
        assertTrue(log.contains("proc:859bb1c"))

        trade.tradeMenuInitUnitNameDisplay()
        assertTrue(log.contains("sface:0,30@48,16:2"))
        assertTrue(log.contains("sface:1,40@192,16:3"))

        trade.tradeMenuInitItemDisplay()
        assertTrue(log.contains("frame:1,8,14x12:0"))
        assertTrue(log.contains("frame:15,8,14x12:0"))
        assertTrue(log.contains("pal:4"))
        assertTrue(log.contains("initText"))
        assertTrue(log.contains("refreshText"))
        assertTrue(log.contains("sync01"))
    }
}
