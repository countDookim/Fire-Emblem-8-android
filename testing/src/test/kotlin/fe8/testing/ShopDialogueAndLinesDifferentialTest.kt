package fe8.testing

import fe8.game.shop.ShopDialogue
import fe8.game.shop.ShopItemLines
import gba.core.VerifiesPort
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential test for `C14-shop-p3` (`ShopDialogue.kt`, `ShopItemLines.kt`) against
 * `ram_trace_ch2_map_shop_ui`.
 */
class ShopDialogueAndLinesDifferentialTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_ch2_map_shop_ui",
    )

    @Test
    @VerifiesPort(
        "StartShopDialogue",
        "Shop_EntryDialogue",
        "Shop_HandleEntryDialoguePrompt",
        "UpdateShopItemCounts",
        "DrawShopItemPriceLine",
    )
    fun matchesCapturedCh2ShopDialogueAndLineCalls() {
        val calls = Files.readAllLines(runDir.resolve("calls.txt"))
        for (name in listOf(
            "call_StartShopDialogue_1_entry",
            "call_Shop_EntryDialogue_1_entry",
            "call_Shop_HandleEntryDialoguePrompt_1_entry",
            "call_UpdateShopItemCounts_1_entry",
            "call_DrawShopItemPriceLine_1_entry",
        )) {
            assertTrue(calls.any { it.startsWith("$name ") }, "Missing $name in calls.txt")
        }

        val exitEw = ByteBuffer.wrap(
            Files.readAllBytes(runDir.resolve("call_UpdateShopItemCounts_1_exit.ewram.bin")),
        ).order(ByteOrder.LITTLE_ENDIAN)
        val procAddr = 0x02530C
        val shopItems = IntArray(20) { i -> exitEw.getShort(procAddr + 0x30 + 2 * i).toInt() and 0xFFFF }
        val capturedShopCount = exitEw.get(procAddr + 0x5A).toInt() and 0xFF
        val capturedUnitCount = exitEw.get(procAddr + 0x5B).toInt() and 0xFF
        val capturedShopType = exitEw.get(procAddr + 0x61).toInt() and 0xFF
        assertEquals(5, capturedShopCount)
        assertEquals(3, capturedUnitCount)
        assertEquals(ShopDialogue.SHOP_TYPE_ARMORY, capturedShopType)

        // ShopDialogue: entry prompt + YES -> PL_SHOP_BUY
        val dialogue = ShopDialogue()
        val log = mutableListOf<String>()
        dialogue.hooks.setInitTalkTextFont = { log += "font" }
        dialogue.hooks.clearTalkText = { log += "clear" }
        dialogue.hooks.startTalkExt = { x, y, msg -> log += "talk:$x,$y,$msg" }
        dialogue.hooks.setTalkPrintColor = { log += "col:$it" }
        dialogue.hooks.setTalkFlag = { log += "flag:$it" }
        dialogue.hooks.setActiveTalkFace = { log += "face:$it" }
        dialogue.hooks.procGoto = { log += "goto:$it" }
        dialogue.hooks.getTalkChoiceResult = { ShopDialogue.TALK_CHOICE_YES }

        val state = ShopDialogue.ShopState().apply {
            shopType = capturedShopType
            unitId = 5
        }
        dialogue.shopEntryDialogue(state)
        assertEquals(
            listOf("font", "clear", "talk:8,2,${ShopDialogue.MSG_SHOP_ENTRY_BASE}", "col:0", "flag:1", "flag:2", "flag:4", "face:1"),
            log,
        )
        log.clear()
        dialogue.shopHandleEntryDialoguePrompt(state)
        assertEquals(listOf("goto:${ShopDialogue.PL_SHOP_BUY}"), log)

        // ShopItemLines: counts + price line color based on gold
        val lines = ShopItemLines()
        var drawnColor = -1
        var drawnPrice = -1
        var drawnTile = -1
        lines.hooks.getUnitItemCount = { capturedUnitCount }
        lines.hooks.getItemPurchasePrice = { _, _ -> 480 }
        lines.hooks.isItemDisplayUsable = { _, _ -> true }
        lines.hooks.getPartyGoldAmount = { 5000 }
        lines.hooks.putNumber = { tile, col, v ->
            drawnTile = tile
            drawnColor = col
            drawnPrice = v
        }

        val (sc, uc) = lines.updateShopItemCounts(shopItems, 5)
        assertEquals(capturedShopCount, sc)
        assertEquals(capturedUnitCount, uc)

        lines.drawShopItemPriceLine(0, shopItems[0], 5, 7)
        assertEquals(7 + ShopItemLines.PRICE_TILE_OFFSET, drawnTile)
        assertEquals(ShopItemLines.TEXT_COLOR_SYSTEM_BLUE, drawnColor)
        assertEquals(480, drawnPrice)

        lines.hooks.getPartyGoldAmount = { 100 }
        lines.drawShopItemPriceLine(0, shopItems[0], 5, 7)
        assertEquals(ShopItemLines.TEXT_COLOR_SYSTEM_GRAY, drawnColor)
    }
}
