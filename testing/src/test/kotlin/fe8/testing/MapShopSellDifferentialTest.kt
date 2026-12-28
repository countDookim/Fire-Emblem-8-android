package fe8.testing

import fe8.game.RomView
import fe8.game.bm.ActiveUnit
import fe8.game.bm.ItemInfo
import fe8.game.bm.MapShop
import fe8.game.bm.PlaySt
import fe8.game.bm.UnitTable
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
 * Differential test for `C14-shop-p6` sell pricing/usability (`GetItemSellPrice`, `IsItemSellable`,
 * `Shop_HandleSellConfirmPrompt`) against `ram_trace_ch2_map_shop_sell` (Vanessa sells `0x1E15`,
 * gold `5000 -> 5225`).
 */
class MapShopSellDifferentialTest {
    private val assetsRoot: Path = Path.of(System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"))
    private val runDir: Path = assetsRoot.resolve("reference/out/ram_trace_ch2_map_shop_sell")
    private val rom: RomView by lazy {
        RomView(listOf(0x08000000 to Files.readAllBytes(assetsRoot.resolve("baserom.gba"))))
    }

    @Test
    @VerifiesPort("GetItemSellPrice", "IsItemSellable", "Shop_HandleSellConfirmPrompt")
    fun matchesCapturedArmorySellPriceUsabilityAndConfirmPrompt() {
        val beforeBytes = Files.readAllBytes(runDir.resolve("shop_entry.ewram.bin"))
        val beforeEwram = ByteBuffer.wrap(beforeBytes).order(ByteOrder.LITTLE_ENDIAN)
        val afterEwram = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("sell_after.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)

        val goldBefore = beforeEwram.getInt(0x2BCF0 + 0x08)
        val goldAfter = afterEwram.getInt(0x2BCF0 + 0x08)
        val soldItem = beforeEwram.getShort(0x2BF6C + 0x1E).toInt() and 0xFFFF
        val capturedDelta = goldAfter - goldBefore
        assertEquals(0x1E15, soldItem)
        assertEquals(225, capturedDelta)

        // Read captured GetItemSellPrice return value from calls.txt.
        val callLines = Files.readAllLines(runDir.resolve("calls.txt"))
        val sellExit = callLines.first { it.startsWith("call_GetItemSellPrice_1_exit ") }.split(' ')
        val capturedPrice = sellExit[3].toInt(16)
        assertEquals(capturedDelta, capturedPrice)

        val units = UnitTable(rom)
        units.loadFrom(beforeBytes)
        val items = ItemInfo(rom)
        val active = ActiveUnit()
        val playSt = PlaySt().apply { partyGoldAmount = goldBefore }
        val vanessaId = 5
        val shop = MapShop(units, active, items, playSt).apply {
            shopUnitId = vanessaId
            headLoc = 0
            unitItemCount = 2
        }
        val costs = mapOf(soldItem to 450, 0x0B03 to 0)
        shop.hooks.getItemCost = { costs[it] ?: 0 }

        assertEquals(capturedPrice, shop.getItemSellPrice(soldItem))
        assertTrue(shop.isItemSellable(soldItem))
        assertFalse(shop.isItemSellable(0x0B03)) // 0 sell price
        assertFalse(shop.isItemSellable(0x0101)) // Rapier (IA_UNSELLABLE)

        // Verify Shop_HandleSellConfirmPrompt against captured gold delta (5000 -> 5225).
        assertTrue(callLines.any { it.startsWith("call_Shop_HandleSellConfirmPrompt_") })
        var sfxPlayed = Pair(-1, -1)
        var removed = Pair(-1, -1)
        var countsUpdated = false
        var textsInited = false
        var goldBoxRefreshed = false
        var gotoLabel = -1
        shop.hooks.getTalkChoiceResult = { MapShop.TALK_CHOICE_YES }
        shop.hooks.playSeDelayed = { sfx, delay -> sfxPlayed = Pair(sfx, delay) }
        shop.hooks.unitRemoveItem = { uid, slot -> removed = Pair(uid, slot) }
        shop.hooks.updateShopItemCounts = { countsUpdated = true }
        shop.hooks.shopInitTextsOnSell = { textsInited = true }
        shop.hooks.displayGoldBoxText = { goldBoxRefreshed = true }
        shop.hooks.procGoto = { gotoLabel = it }

        shop.shopHandleSellConfirmPrompt()
        assertEquals(Pair(MapShop.SFX_SHOP_BUY, 8), sfxPlayed)
        assertEquals(MapShop.UNIT_ACTION_SHOPPED, active.action.unitActionType)
        assertEquals(goldAfter, playSt.partyGoldAmount)
        assertEquals(Pair(vanessaId, 0), removed)
        assertTrue(countsUpdated)
        assertTrue(textsInited)
        assertTrue(goldBoxRefreshed)
        assertEquals(-1, gotoLabel)

        // Selling last item jumps to PL_SHOP_SELL_NOITEM (7); declining jumps to PL_SHOP_SELL (4).
        shop.unitItemCount = 0
        shop.shopHandleSellConfirmPrompt()
        assertEquals(MapShop.PL_SHOP_SELL_NOITEM, gotoLabel)

        shop.hooks.getTalkChoiceResult = { 2 }
        shop.shopHandleSellConfirmPrompt()
        assertEquals(MapShop.PL_SHOP_SELL, gotoLabel)
    }
}
