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
import org.junit.jupiter.api.Assertions.assertFalse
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

    @Test
    @VerifiesPort(
        "ArmoryCommandEffect",
        "StartShopScreen",
        "Shop_Init",
        "GetItemPurchasePrice",
        "GetItemSellPrice",
        "IsItemSellable",
        "HandleShopBuyAction",
        "Shop_OnExit",
    )
    fun chapter2ArmoryPricesBuyAndExitMatchCapture() {
        val ewram = Files.readAllBytes(runDir.resolve("r01213.ewram.bin"))
        val units = UnitTable(rom)
        units.loadFrom(ewram)
        val active = ActiveUnit().apply { unitId = 5 } // Vanessa
        val playSt = PlaySt().apply { partyGoldAmount = 5000 }
        val shop = MapShop(units, active, ItemInfo(rom), playSt, BmSt())

        val capturedPrices = mapOf(
            0x1E02 to 0x1E0,
            0x2E01 to 0x1CC,
            0x1E15 to 0x1C2,
            0x2D14 to 0x168,
            0x2D1F to 0x10E,
        )
        val log = mutableListOf<String>()
        shop.hooks.startShopProc = { u, ptr, t -> log += "start:$u:${ptr.toString(16)}:$t" }
        shop.hooks.initShopScreenConfig = { log += "cfg" }
        shop.hooks.getItemCost = { capturedPrices[it] ?: 0 }
        shop.hooks.playSeDelayed = { id, d -> log += "sfx:${id.toString(16)}:$d" }
        shop.hooks.updateShopItemCounts = { log += "counts" }
        shop.hooks.drawShopSoldItems = { log += "sold" }
        shop.hooks.displayGoldBoxText = { log += "gold" }
        shop.hooks.onShopExit = { log += "exit" }

        assertEquals(0x17, shop.armoryCommandEffect(0x089ED7CC))
        assertTrue(log.contains("start:5:89ed7cc:0"))

        shop.shopInit(capturedPrices.keys.toIntArray())
        assertEquals(5, shop.shopItemCount)
        assertTrue(log.contains("cfg"))

        for ((item, expectedPrice) in capturedPrices) {
            assertEquals(expectedPrice, shop.getItemPurchasePrice(5, item))
        }
        assertEquals(240, shop.getItemSellPrice(0x1E02))
        assertTrue(shop.isItemSellable(0x1E02))
        assertFalse(shop.isItemSellable(0))

        shop.handleShopBuyAction()
        assertEquals(4520, playSt.partyGoldAmount)
        assertEquals(MapShop.UNIT_ACTION_SHOPPED, active.action.unitActionType)
        assertTrue(log.contains("sfx:b9:8"))
        assertTrue(log.contains("gold"))

        shop.shopOnExit()
        assertTrue(log.contains("exit"))
    }
}
