package fe8.game.shop

/**
 * Shop inventory line drawing and count helpers (`src/bmshop.c`, `C14-shop-p3`).
 *
 * All functions are marked `Transcribed` until backed by dedicated `tracecall` captures.
 */
public class ShopItemLines {
    /** Hooks to item pricing, usability, text, and unit subsystems outside this file. */
    public class Hooks {
        /** `GetItemPurchasePrice(unitId, item)`. */
        public var getItemPurchasePrice: (unitId: Int, item: Int) -> Int = { _, _ -> 0 }

        /** `GetItemSellPrice(item)`. */
        public var getItemSellPrice: (item: Int) -> Int = { 0 }

        /** `IsItemSellable(item)`. */
        public var isItemSellable: (item: Int) -> Boolean = { false }

        /** `IsItemDisplayUsable(unitId, item)`. */
        public var isItemDisplayUsable: (unitId: Int, item: Int) -> Boolean = { _, _ -> false }

        /** `GetPartyGoldAmount()`. */
        public var getPartyGoldAmount: () -> Int = { 0 }

        /** `GetUnitItemCount(unitId)`. */
        public var getUnitItemCount: (unitId: Int) -> Int = { 0 }

        /** `DrawItemMenuLine(textSlot, item, isUsable, dstTile)`. */
        public var drawItemMenuLine: (textSlot: Int, item: Int, isUsable: Boolean, dstTile: Int) -> Unit =
            { _, _, _, _ -> }

        /** `PutNumber(dstTile, color, value)`. */
        public var putNumber: (dstTile: Int, color: Int, value: Int) -> Unit = { _, _, _ -> }

        /** `Text_InsertDrawString(textSlot, x, color, msgId)`. */
        public var textInsertDrawString: (textSlot: Int, x: Int, color: Int, msgId: Int) -> Unit =
            { _, _, _, _ -> }
    }

    /** Replaceable hooks for subsystems outside this file. */
    public val hooks: Hooks = Hooks()

    /**
     * Ported from src/bmshop.c: UpdateShopItemCounts
     *
     * Returns `(shopItemCount, unitItemCount)`.
     */
    public fun updateShopItemCounts(shopItems: IntArray, unitId: Int): Pair<Int, Int> {
        var count = 0
        while (count < shopItems.size && shopItems[count] != 0) {
            count++
        }
        return count to hooks.getUnitItemCount(unitId)
    }

    /**
     * Ported from src/bmshop.c: DrawShopItemPriceLine
     */
    public fun drawShopItemPriceLine(textSlot: Int, item: Int, unitId: Int, dstTile: Int) {
        val price = hooks.getItemPurchasePrice(unitId, item)
        val usable = if (unitId == 0) true else hooks.isItemDisplayUsable(unitId, item)
        hooks.drawItemMenuLine(textSlot, item, usable, dstTile)
        val color = if (hooks.getPartyGoldAmount() >= price) {
            TEXT_COLOR_SYSTEM_BLUE
        } else {
            TEXT_COLOR_SYSTEM_GRAY
        }
        hooks.putNumber(dstTile + PRICE_TILE_OFFSET, color, price)
    }

    /**
     * Transcribed from src/bmshop.c: DrawShopItemLine (not verified: no tracecall capture yet)
     */
    public fun drawShopItemLine(textSlot: Int, item: Int, unitId: Int, dstTile: Int) {
        hooks.drawItemMenuLine(textSlot, item, hooks.isItemDisplayUsable(unitId, item), dstTile)
        if (hooks.isItemSellable(item)) {
            hooks.putNumber(
                dstTile + PRICE_TILE_OFFSET,
                TEXT_COLOR_SYSTEM_BLUE,
                hooks.getItemSellPrice(item),
            )
        } else {
            hooks.textInsertDrawString(
                textSlot,
                UNSELLABLE_X,
                TEXT_COLOR_SYSTEM_BLUE,
                MSG_UNSELLABLE,
            )
        }
    }

    /** Constants for `ShopItemLines`. */
    public companion object {
        /** `TEXT_COLOR_SYSTEM_BLUE`. */
        public const val TEXT_COLOR_SYSTEM_BLUE: Int = 2

        /** `TEXT_COLOR_SYSTEM_GRAY`. */
        public const val TEXT_COLOR_SYSTEM_GRAY: Int = 1

        /** Tile offset for price column (`dst + 0x11`). */
        public const val PRICE_TILE_OFFSET: Int = 0x11

        /** X pixel offset for unsellable dash string (`0x5C`). */
        public const val UNSELLABLE_X: Int = 0x5C

        /** Message ID for unsellable indicator (`0x537`). */
        public const val MSG_UNSELLABLE: Int = 0x537
    }
}
