package fe8.testing

import fe8.game.RomView
import fe8.game.bm.ActiveUnit
import fe8.game.bm.BmSt
import fe8.game.bm.ItemInfo
import fe8.game.bm.MapShop
import fe8.game.bm.PlaySt
import fe8.game.bm.UnitTable
import gba.core.VerifiesPort
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential test for `MapShop` against `ram_trace_ch2_map_shop` (`C14-shop-cap`).
 */
class MapShopDifferentialTest {
    private val assetsRoot: Path = Path.of(System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"))
    private val runDir: Path = assetsRoot.resolve("reference/out/ram_trace_ch2_map_shop")
    private val rom: RomView by lazy {
        RomView(listOf(0x08000000 to Files.readAllBytes(assetsRoot.resolve("baserom.gba"))))
    }

    private fun readLeU32(buf: ByteArray, off: Int): Int =
        (buf[off].toInt() and 0xFF) or
            ((buf[off + 1].toInt() and 0xFF) shl 8) or
            ((buf[off + 2].toInt() and 0xFF) shl 16) or
            ((buf[off + 3].toInt() and 0xFF) shl 24)

    @Test
    @VerifiesPort(
        "ArmoryCommandEffect",
        "StartShopScreen",
        "Shop_Init",
        "GetItemPurchasePrice",
        "HandleShopBuyAction",
        "Shop_OnExit",
    )
    fun chapter2ArmoryPricesBuyAndExitMatchCapture() {
        val ewram = Files.readAllBytes(runDir.resolve("r01213.ewram.bin"))
        val buyEntry = Files.readAllBytes(runDir.resolve("call_HandleShopBuyAction_1_entry.ewram.bin"))
        val buyExit = Files.readAllBytes(runDir.resolve("call_HandleShopBuyAction_1_exit.ewram.bin"))
        val goldBefore = readLeU32(buyEntry, 0x2BCF0 + 0x08)
        val goldAfter = readLeU32(buyExit, 0x2BCF0 + 0x08)

        val calls = Files.readAllLines(runDir.resolve("calls.txt"))
        val capturedPrices = (1..5).associate { i ->
            val item = calls.first { it.startsWith("call_GetItemPurchasePrice_${i}_entry ") }
                .split(" ")[4].toInt(16)
            val price = calls.first { it.startsWith("call_GetItemPurchasePrice_${i}_exit ") }
                .split(" ")[3].toInt(16)
            item to price
        }

        val units = UnitTable(rom)
        units.loadFrom(ewram)
        val active = ActiveUnit().apply { unitId = 5 } // Vanessa
        val playSt = PlaySt().apply { partyGoldAmount = goldBefore }
        val shop = MapShop(units, active, ItemInfo(rom), playSt, BmSt())

        val log = mutableListOf<String>()
        shop.hooks.startAvailableTileEvent = { x, y -> log += "tileEvent:$x,$y" }
        shop.hooks.startShopProc = { u, ptr, t -> log += "start:$u:${ptr.toString(16)}:$t" }
        shop.hooks.initShopScreenConfig = { log += "cfg" }
        shop.hooks.getItemCost = { capturedPrices[it] ?: 0 }
        shop.hooks.playSeDelayed = { id, d -> log += "sfx:${id.toString(16)}:$d" }
        shop.hooks.updateShopItemCounts = { log += "counts" }
        shop.hooks.drawShopSoldItems = { log += "sold" }
        shop.hooks.displayGoldBoxText = { log += "gold" }
        shop.hooks.endGoldBoxProcs = { log += "endGold" }
        shop.hooks.showMuSprites = { log += "showMu" }

        assertEquals(0x17, shop.armoryCommandEffect())
        assertEquals(1, log.count { it.startsWith("tileEvent:") })

        shop.startShopScreen(5, 0x089ED7CC, MapShop.SHOP_TYPE_ARMORY)
        assertTrue(log.contains("start:5:89ed7cc:0"))

        shop.shopInit(capturedPrices.keys.toIntArray())
        assertEquals(5, shop.shopItemCount)
        assertTrue(log.contains("cfg"))

        for ((item, expectedPrice) in capturedPrices) {
            assertEquals(expectedPrice, shop.getItemPurchasePrice(5, item))
        }

        shop.handleShopBuyAction()
        assertEquals(goldAfter, playSt.partyGoldAmount)
        assertEquals(MapShop.UNIT_ACTION_SHOPPED, active.action.unitActionType)
        assertTrue(log.contains("sfx:b9:8"))
        assertTrue(log.contains("gold"))

        shop.shopOnExit()
        assertTrue(log.contains("endGold"))
        assertTrue(log.contains("showMu"))
    }
}
