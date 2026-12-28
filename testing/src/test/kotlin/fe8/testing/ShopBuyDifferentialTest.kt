package fe8.testing

import fe8.game.shop.ShopBuy
import fe8.game.shop.ShopDialogue
import fe8.game.shop.ShopItemLines
import fe8.game.shop.ShopScroll
import gba.core.VerifiesPort
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential test for `C14-shop-p5` (`ShopBuy.kt`) against `ram_trace_ch2_map_shop_ui2`.
 */
class ShopBuyDifferentialTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_ch2_map_shop_ui2",
    )

    @Test
    @VerifiesPort(
        "Shop_BuyDialogue",
        "DrawShopSoldItems",
        "Shop_InitBuyState",
    )
    fun matchesCapturedCh2ShopBuyInitAndDialogue() {
        val calls = Files.readAllLines(runDir.resolve("calls.txt"))
        for (name in listOf(
            "call_Shop_BuyDialogue_1_entry",
            "call_DrawShopSoldItems_1_entry",
            "call_Shop_InitBuyState_1_entry",
        )) {
            assertTrue(calls.any { it.startsWith("$name ") }, "Missing $name in calls.txt")
        }

        val dialogue = ShopDialogue()
        var startedMsg = -1
        dialogue.hooks.startTalkExt = { _, _, msg -> startedMsg = msg }
        val lines = ShopItemLines()
        val drawnItems = mutableListOf<Int>()
        lines.hooks.drawItemMenuLine = { _, item, _, _ -> drawnItems += item }
        val scroll = ShopScroll()
        val buy = ShopBuy(dialogue, lines, scroll)

        var bg2Pos = 0 to 0
        var bg2Synced = false
        buy.hooks.setBg2Position = { x, y -> bg2Pos = x to y }
        buy.hooks.enableBg2Sync = { bg2Synced = true }

        val proc = ShopBuy.ProcState().apply {
            shopItems[0] = 0x1E02
            shopItems[1] = 0x2E01
            shopItems[2] = 0x1E15
            shopItemCount = 3
            handIdx = 0
            headIdx = 0
        }

        buy.shopBuyDialogue(proc)
        assertEquals(ShopBuy.MSG_BUY_PROMPT_BASE, startedMsg)

        buy.drawShopSoldItems(proc)
        assertEquals(listOf(0x1E02, 0x2E01, 0x1E15), drawnItems)
        assertEquals(0 to -ShopBuy.BG2_BASE_Y, bg2Pos)
        assertTrue(bg2Synced)

        buy.shopInitBuyState(proc)
        assertEquals(3, scroll.state.itemCnt)
        assertEquals(ShopBuy.SHOP_TEXT_LINES, scroll.state.lines)
        assertEquals(-ShopBuy.BG2_BASE_Y, scroll.state.bg2Base)
    }

    @Test
    @VerifiesPort("ShopInitTexts_OnBuy", "InitShopBuyStatus")
    fun matchesCapturedShopBuyInitCalls() {
        val initDir = Path.of(
            System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
            "reference/out/ram_trace_ch2_map_shop_buy_init",
        )
        val calls = Files.readAllLines(initDir.resolve("calls.txt"))
        assertTrue(calls.any { it.startsWith("call_ShopInitTexts_OnBuy_1_entry ") })
        assertTrue(calls.any { it.startsWith("call_InitShopBuyStatus_1_entry ") })

        val dialogue = ShopDialogue()
        val lines = ShopItemLines()
        val scroll = ShopScroll()
        val buy = ShopBuy(dialogue, lines, scroll)

        var startedProc = false
        var bg2Synced = false
        var bg2Pos = 0 to 0
        val blankCalls = mutableListOf<Pair<Int, Int>>()
        buy.hooks.startBuyInitProc = { startedProc = true }
        buy.hooks.enableBg2Sync = { bg2Synced = true }
        buy.hooks.setBg2Position = { x, y -> bg2Pos = x to y }
        buy.hooks.putBlankText = { slot, dst -> blankCalls += slot to dst }

        val proc = ShopBuy.ProcState().apply {
            dialogueState.buyOrSell = ShopDialogue.SHOP_ST_SELL
            shopItems[0] = 0x1E02
            shopItemCount = 1
        }
        buy.shopInitTextsOnBuy(proc)
        assertTrue(startedProc)
        assertEquals(ShopDialogue.SHOP_ST_BUY, proc.dialogueState.buyOrSell)
        assertEquals(0 to -ShopBuy.BG2_BASE_Y, bg2Pos)
        assertTrue(bg2Synced)
        assertEquals(
            (0 until ShopBuy.SHOP_TEXT_LINES).map { it % 6 to (((it * 2) and 0x1F) * 32 + 7) },
            blankCalls,
        )

        // Verify non-zero handIdx shifts both blank-text slots/tiles and BG2 Y offset.
        blankCalls.clear()
        proc.handIdx = 2
        buy.shopInitTextsOnBuy(proc)
        assertEquals(0 to (2 * 0x10 - ShopBuy.BG2_BASE_Y), bg2Pos)
        assertEquals(
            (2 until 2 + ShopBuy.SHOP_TEXT_LINES).map { it % 6 to (((it * 2) and 0x1F) * 32 + 7) },
            blankCalls,
        )
        proc.handIdx = 0

        bg2Synced = false
        buy.initShopBuyStatus(proc)
        assertTrue(proc.broken)
        assertTrue(bg2Synced)
        assertEquals(1, scroll.state.itemCnt)
    }
}
