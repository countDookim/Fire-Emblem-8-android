package fe8.testing

import fe8.game.shop.ShopBuy
import fe8.game.shop.ShopDialogue
import fe8.game.shop.ShopItemLines
import fe8.game.shop.ShopScroll
import fe8.game.shop.ShopSell
import gba.core.VerifiesPort
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential test for `C14-shop-p6` (`ShopSell.kt`, `TalkChoice_OnBuy`/`OnSell`,
 * `DrawShopItemLine`, `Shop_Loop_BuyKeyHandler`) against `ram_trace_ch2_map_shop_sell_ui`
 * and `ram_trace_ch2_map_shop_buy_ui`.
 */
class ShopSellUiDifferentialTest {
    private val outRoot: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out",
    )

    @Test
    @VerifiesPort(
        "Shop_SellDialogue",
        "Shop_InitSellState",
        "ShopInitTexts_OnSell",
        "ShopDrawDefaultSellItemLine",
        "InitShopSellStatus",
        "Shop_Loop_SellKeyHandler",
        "DrawShopItemLine",
        "TalkChoice_OnSell",
    )
    fun matchesCapturedCh2SellUiCallsAndBehavior() {
        val calls = Files.readAllLines(outRoot.resolve("ram_trace_ch2_map_shop_sell_ui/calls.txt"))
        for (name in listOf(
            "call_Shop_SellDialogue_1_entry",
            "call_Shop_InitSellState_1_entry",
            "call_ShopInitTexts_OnSell_1_entry",
            "call_ShopDrawDefaultSellItemLine_1_entry",
            "call_InitShopSellStatus_1_entry",
            "call_Shop_Loop_SellKeyHandler_1_entry",
            "call_DrawShopItemLine_1_entry",
            "call_TalkChoice_OnSell_1_entry",
        )) {
            assertTrue(calls.any { it.startsWith("$name ") }, "Missing $name in calls.txt")
        }

        val dialogue = ShopDialogue()
        val msgs = mutableListOf<Int>()
        var sellTextsInited = false
        dialogue.hooks.startTalkExt = { _, _, msg -> msgs += msg }
        dialogue.hooks.shopInitTextsOnSell = { sellTextsInited = true }

        val lines = ShopItemLines()
        var putNumberPrice = -1
        var unsellableMsg = -1
        lines.hooks.isItemSellable = { it != 0x0B03 }
        lines.hooks.getItemSellPrice = { 225 }
        lines.hooks.putNumber = { _, _, v -> putNumberPrice = v }
        lines.hooks.textInsertDrawString = { _, _, _, msg -> unsellableMsg = msg }

        val scroll = ShopScroll()
        val sell = ShopSell(dialogue, lines, scroll)
        var procStart = false
        var bg2Synced = false
        var talkNum = -1
        var keys = 0
        var gotoLabel = -1
        sell.hooks.startSellInitProc = { procStart = true }
        sell.hooks.enableBg2Sync = { bg2Synced = true }
        sell.hooks.isItemSellable = { it != 0x0B03 }
        sell.hooks.getItemSellPrice = { 225 }
        sell.hooks.setTalkNumber = { talkNum = it }
        sell.hooks.newKeys = { keys }
        sell.hooks.procGoto = { gotoLabel = it }

        val proc = ShopSell.ProcState().apply {
            unitItems[0] = 0x1E15
            unitItems[1] = 0x0B03
            unitItemCount = 2
        }

        dialogue.talkChoiceOnSell(proc.dialogueState)
        assertTrue(sellTextsInited)

        sell.shopSellDialogue(proc)
        assertEquals(listOf(ShopSell.MSG_SELL_PROMPT_BASE), msgs)

        sell.shopInitTextsOnSell(proc)
        assertTrue(procStart)
        assertEquals(ShopDialogue.SHOP_ST_SELL, proc.dialogueState.buyOrSell)

        bg2Synced = false
        sell.initShopSellStatus(proc)
        assertTrue(proc.broken)
        assertTrue(bg2Synced)
        assertEquals(225, putNumberPrice)
        assertEquals(ShopItemLines.MSG_UNSELLABLE, unsellableMsg)
        assertEquals(2, scroll.state.itemCnt)

        // Pressing A on sellable item opens confirm prompt with sell price 225.
        proc.broken = false
        keys = ShopBuy.A_BUTTON
        sell.shopLoopSellKeyHandler(proc)
        assertEquals(225, talkNum)
        assertTrue(proc.broken)
        assertEquals(ShopBuy.MSG_CONFIRM_BUY_BASE, msgs.last())

        // Pressing B returns to PL_SHOP_ANYTHING_ELSE.
        keys = ShopBuy.B_BUTTON
        sell.shopLoopSellKeyHandler(proc)
        assertEquals(ShopSell.PL_SHOP_ANYTHING_ELSE, gotoLabel)
    }

    @Test
    @VerifiesPort("TalkChoice_OnBuy", "Shop_Loop_BuyKeyHandler")
    fun matchesCapturedCh2BuyUiCallsAndBehavior() {
        val calls = Files.readAllLines(outRoot.resolve("ram_trace_ch2_map_shop_buy_ui/calls.txt"))
        assertTrue(calls.any { it.startsWith("call_TalkChoice_OnBuy_1_entry ") })
        assertTrue(calls.any { it.startsWith("call_Shop_Loop_BuyKeyHandler_1_entry ") })

        val dialogue = ShopDialogue()
        var buyTextsInited = false
        var msg = -1
        dialogue.hooks.shopInitTextsOnBuy = { buyTextsInited = true }
        dialogue.hooks.startTalkExt = { _, _, m -> msg = m }

        val scroll = ShopScroll()
        val buy = ShopBuy(dialogue, ShopItemLines(), scroll)
        var talkNum = -1
        var keys = ShopBuy.A_BUTTON
        buy.hooks.newKeys = { keys }
        buy.hooks.getItemPurchasePrice = { _, _ -> 480 }
        buy.hooks.getPartyGoldAmount = { 5000 }
        buy.hooks.setTalkNumber = { talkNum = it }

        val proc = ShopBuy.ProcState().apply {
            dialogueState.buyOrSell = ShopDialogue.SHOP_ST_SELL
            shopItems[0] = 0x1E02
            shopItemCount = 1
        }
        dialogue.talkChoiceOnBuy(proc.dialogueState)
        assertTrue(buyTextsInited)

        scroll.registerShopState(0, 1, 5, 0, 72) {}
        buy.shopLoopBuyKeyHandler(proc)
        assertEquals(480, talkNum)
        assertEquals(ShopBuy.MSG_CONFIRM_BUY_BASE, msg)
        assertTrue(proc.broken)
    }
}
