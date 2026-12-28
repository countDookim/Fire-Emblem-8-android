package fe8.game.bm

/**
 * Map `Armory` / `Vendor` shop core (`src/bmmenu.c`, `src/bmshop.c`, `C14-shop-p1..p5`).
 */
public class MapShop(
    private val units: UnitTable,
    private val active: ActiveUnit,
    private val items: ItemInfo,
    private val playSt: PlaySt,
    private val bmSt: BmSt = BmSt(),
) {
    /** Active shop unit id. */
    public var shopUnitId: Int = 0

    /** Active shop stock list (ROM pointer). */
    public var shopListPtr: Int = 0

    /** Active shop stock items (up to [MAX_SHOP_ITEMS]). */
    public val shopItems: IntArray = IntArray(MAX_SHOP_ITEMS)

    /** Number of items currently loaded in [shopItems]. */
    public var shopItemCount: Int = 0

    /** Hovered stock index (`head_loc`). */
    public var headLoc: Int = 0

    /** Hooks to external UI/proc/sound subsystems outside `MapShop`. */
    public class Hooks {
        /** `StartAvailableTileEvent(x, y)`. */
        public var startAvailableTileEvent: (x: Int, y: Int) -> Unit = { _, _ -> }

        /** `StartShopScreen(unitId, stockPtr, shopType)`. */
        public var startShopProc: (unitId: Int, stockPtr: Int, shopType: Int) -> Unit = { _, _, _ -> }

        /** `InitShopScreenConfig()`. */
        public var initShopScreenConfig: () -> Unit = {}

        /** `PlaySeDelayed(sfxId, delay)`. */
        public var playSeDelayed: (sfxId: Int, delay: Int) -> Unit = { _, _ -> }

        /** `UpdateShopItemCounts()`. */
        public var updateShopItemCounts: () -> Unit = {}

        /** `DrawShopSoldItems()`. */
        public var drawShopSoldItems: () -> Unit = {}

        /** `DisplayGoldBoxText()`. */
        public var displayGoldBoxText: () -> Unit = {}

        /** `Proc_EndEach(gProcScr_GoldBox)`. */
        public var endGoldBoxProcs: () -> Unit = {}

        /** `Proc_ForEach(ProcScr_Mu, ShowMu)`. */
        public var showMuSprites: () -> Unit = {}

        /** `GetItemCost(item)` (returns total cost of [item] using durability). */
        public var getItemCost: (item: Int) -> Int = { 0 }
    }

    /** Replaceable hooks for subsystems outside this file. */
    public val hooks: Hooks = Hooks()

    /**
     * Ported from src/bmmenu.c: ArmoryCommandEffect
     *
     * Calls `StartAvailableTileEvent(gActiveUnit->xPos, gActiveUnit->yPos)` and returns `0x17`.
     */
    public fun armoryCommandEffect(): Int {
        val off = units.unitOffset(active.unitId)
        val x = units.bytes[off + OFF_X].toInt() and 0xFF
        val y = units.bytes[off + OFF_Y].toInt() and 0xFF
        hooks.startAvailableTileEvent(x, y)
        return UnitItemMenu.MENU_ACT_SKIPCURSOR or
            UnitItemMenu.MENU_ACT_END or
            UnitItemMenu.MENU_ACT_SND6A or
            UnitItemMenu.MENU_ACT_CLEAR
    }

    /**
     * Ported from src/bmshop.c: StartShopScreen
     */
    public fun startShopScreen(unitId: Int, stockPtr: Int, shopType: Int) {
        shopUnitId = unitId
        shopListPtr = stockPtr
        hooks.startShopProc(unitId, stockPtr, shopType)
    }

    /**
     * Partially ported from src/bmshop.c: Shop_Init
     * (unexercised: BG/portrait/dialogue setup delegated to hooks).
     */
    public fun shopInit(stockItems: IntArray) {
        shopItemCount = stockItems.size.coerceAtMost(MAX_SHOP_ITEMS)
        for (i in 0 until shopItemCount) {
            shopItems[i] = stockItems[i]
        }
        headLoc = 0
        hooks.initShopScreenConfig()
    }

    /**
     * Ported from src/bmshop.c: GetItemPurchasePrice
     *
     * Prep-screen shops charge 1.5x; carrying `ITEM_SILVERCARD (0x73)` halves the price.
     */
    public fun getItemPurchasePrice(unitId: Int, item: Int): Int {
        var cost = hooks.getItemCost(item)
        if ((bmSt.gameStateBits and BM_FLAG_PREPSCREEN) != 0) {
            cost += cost / 2
        }
        return if (unitHasItem(unitId, ITEM_SILVERCARD)) cost / 2 else cost
    }

    /**
     * Transcribed from src/bmshop.c: GetItemSellPrice
     * (not verified: no shop-sell capture yet).
     */
    public fun getItemSellPrice(item: Int): Int = hooks.getItemCost(item) / 2

    /**
     * Transcribed from src/bmshop.c: IsItemSellable
     * (not verified: no shop-sell capture yet).
     */
    public fun isItemSellable(item: Int): Boolean {
        if ((items.getItemAttributes(item) and UnitItemMenu.IA_UNSELLABLE) != 0) return false
        return getItemSellPrice(item) != 0
    }

    /**
     * Ported from src/bmshop.c: HandleShopBuyAction
     *
     * Plays buy SFX `0xB9` (delay 8), sets `gActionData.unitActionType = UNIT_ACTION_SHOPPED`,
     * deducts purchase price from `gPlaySt.partyGoldAmount`, and refreshes the shop/gold UI.
     */
    public fun handleShopBuyAction() {
        hooks.playSeDelayed(SFX_SHOP_BUY, 8)
        active.action.unitActionType = UNIT_ACTION_SHOPPED
        val item = shopItems[headLoc]
        playSt.partyGoldAmount -= getItemPurchasePrice(shopUnitId, item)
        hooks.updateShopItemCounts()
        hooks.drawShopSoldItems()
        hooks.displayGoldBoxText()
    }

    /**
     * Ported from src/bmshop.c: Shop_OnExit
     */
    public fun shopOnExit() {
        hooks.endGoldBoxProcs()
        hooks.showMuSprites()
    }

    private fun unitHasItem(unitId: Int, itemIndex: Int): Boolean {
        for (slot in 0 until 5) {
            if (items.getItemIndex(units.item(unitId, slot)) == itemIndex) {
                return true
            }
        }
        return false
    }

    /** Constants for `MapShop`. */
    public companion object {
        /** `SHOP_TYPE_ARMORY`. */
        public const val SHOP_TYPE_ARMORY: Int = 0

        /** `UNIT_ACTION_SHOPPED`. */
        public const val UNIT_ACTION_SHOPPED: Int = 0x17

        /** `BM_FLAG_PREPSCREEN`. */
        public const val BM_FLAG_PREPSCREEN: Int = 0x10

        /** `ITEM_SILVERCARD`. */
        public const val ITEM_SILVERCARD: Int = 0x73

        /** Shop buy sound effect ID. */
        public const val SFX_SHOP_BUY: Int = 0xB9

        /** Maximum shop inventory entries. */
        public const val MAX_SHOP_ITEMS: Int = 20

        private const val OFF_X: Int = 0x10
        private const val OFF_Y: Int = 0x11
    }
}
