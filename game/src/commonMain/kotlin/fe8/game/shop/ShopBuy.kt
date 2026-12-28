package fe8.game.shop

/**
 * Shop buy screen dialogue, list initialization, and key loop (`src/bmshop.c`, `C14-shop-p5`).
 *
 * All functions are marked `Transcribed` until backed by dedicated `tracecall` captures.
 */
public class ShopBuy(
    private val dialogue: ShopDialogue,
    private val itemLines: ShopItemLines,
    private val scroll: ShopScroll,
) {
    /** Active buy-state proc fields. */
    public class ProcState {
        /** Embedded dialogue state (`shopType`, `unitId`, `buyOrSell`). */
        public val dialogueState: ShopDialogue.ShopState = ShopDialogue.ShopState()

        /** Loaded shop items (0-terminated). */
        public val shopItems: IntArray = IntArray(MAX_SHOP_ITEMS)

        /** Number of non-zero entries in [shopItems]. */
        public var shopItemCount: Int = 0

        /** Current highlighted item index (`head_loc`). */
        public var headLoc: Int = 0

        /** Top visible row index (`hand_loc`). */
        public var handLoc: Int = 0

        /** Saved highlighted index (`head_idx`). */
        public var headIdx: Int = 0

        /** Saved top visible row index (`hand_idx`). */
        public var handIdx: Int = 0

        /** Non-zero while an item help box is displayed (`helpTextActive`). */
        public var helpTextActive: Boolean = false

        /** Set to `true` when `Proc_Break(proc)` is invoked. */
        public var broken: Boolean = false
    }

    /** Hooks to text, BG, input, help box, and proc subsystems outside this file. */
    public class Hooks {
        /** `SetTextFont(0); InitSystemTextFont()`. */
        public var initSystemTextFont: () -> Unit = {}

        /** `ClearText(&gShopItemTexts[slot])`. */
        public var clearText: (slot: Int) -> Unit = {}

        /** `BG_SetPosition(BG_2, x, y)`. */
        public var setBg2Position: (x: Int, y: Int) -> Unit = { _, _ -> }

        /** `BG_EnableSyncByMask(BG2_SYNC_BIT)`. */
        public var enableBg2Sync: () -> Unit = {}

        /** `DisplayUiHand(x, y)`. */
        public var displayUiHand: (x: Int, y: Int) -> Unit = { _, _ -> }

        /** `StartItemHelpBox(x, y, item)`. */
        public var startItemHelpBox: (x: Int, y: Int, item: Int) -> Unit = { _, _, _ -> }

        /** `CloseHelpBox()`. */
        public var closeHelpBox: () -> Unit = {}

        /** `gKeyStatusPtr->newKeys`. */
        public var newKeys: () -> Int = { 0 }

        /** `GetItemPurchasePrice(unitId, item)`. */
        public var getItemPurchasePrice: (unitId: Int, item: Int) -> Int = { _, _ -> 0 }

        /** `GetPartyGoldAmount()`. */
        public var getPartyGoldAmount: () -> Int = { 0 }

        /** `SetTalkNumber(value)`. */
        public var setTalkNumber: (value: Int) -> Unit = {}

        /** `Proc_Goto(proc, label)`. */
        public var procGoto: (label: Int) -> Unit = {}

        /** `PlaySoundEffect(sfxId)`. */
        public var playSoundEffect: (sfxId: Int) -> Unit = {}

        /** `ShopInitTexts_OnBuy` child proc start hook. */
        public var startBuyInitProc: () -> Unit = {}

        /** `PutBlankText(&gShopItemTexts[slot], dstTile)`. */
        public var putBlankText: (slot: Int, dstTile: Int) -> Unit = { _, _ -> }
    }

    /** Replaceable hooks for subsystems outside this file. */
    public val hooks: Hooks = Hooks()

    /**
     * Ported from src/bmshop.c: Shop_BuyDialogue
     */
    public fun shopBuyDialogue(proc: ProcState) {
        dialogue.startShopDialogue(MSG_BUY_PROMPT_BASE, proc.dialogueState)
    }

    /**
     * Transcribed from src/bmshop.c: ShopInitTexts_OnBuy (not verified: no tracecall capture yet)
     */
    public fun shopInitTextsOnBuy(proc: ProcState) {
        proc.dialogueState.buyOrSell = ShopDialogue.SHOP_ST_BUY
        hooks.startBuyInitProc()
        hooks.initSystemTextFont()
        for (i in 0 until SHOP_TEXT_LINES) {
            hooks.putBlankText(i % (SHOP_TEXT_LINES + 1), tilemapIndex(7, (i * 2) and 0x1F))
        }
        hooks.setBg2Position(0, -BG2_BASE_Y)
        hooks.enableBg2Sync()
    }

    /**
     * Ported from src/bmshop.c: DrawShopSoldItems
     */
    public fun drawShopSoldItems(proc: ProcState) {
        hooks.initSystemTextFont()
        for (i in proc.handIdx until proc.handIdx + SHOP_TEXT_LINES) {
            hooks.clearText(i % (SHOP_TEXT_LINES + 1))
        }
        for (i in proc.handIdx until proc.handIdx + SHOP_TEXT_LINES) {
            val item = if (i < proc.shopItems.size) proc.shopItems[i] else 0
            if (item == 0) break
            itemLines.drawShopItemPriceLine(
                i % (SHOP_TEXT_LINES + 1),
                item,
                proc.dialogueState.unitId,
                tilemapIndex(7, (i * 2) and 0x1F),
            )
        }
        hooks.setBg2Position(0, proc.handIdx * 0x10 - BG2_BASE_Y)
        hooks.enableBg2Sync()
    }

    /**
     * Transcribed from src/bmshop.c: ShopDrawBuyItemLine (not verified: no tracecall capture yet)
     */
    public fun shopDrawBuyItemLine(proc: ProcState, itemIndex: Int) {
        val slot = itemIndex % (SHOP_TEXT_LINES + 1)
        hooks.initSystemTextFont()
        hooks.enableBg2Sync()
        hooks.clearText(slot)
        val item = if (itemIndex in proc.shopItems.indices) proc.shopItems[itemIndex] else 0
        if (item != 0) {
            itemLines.drawShopItemPriceLine(
                slot,
                item,
                proc.dialogueState.unitId,
                tilemapIndex(7, (itemIndex * 2) and 0x1F),
            )
        }
    }

    /**
     * Ported from src/bmshop.c: Shop_InitBuyState
     */
    public fun shopInitBuyState(proc: ProcState) {
        scroll.registerShopState(
            headLoc = proc.headIdx,
            itemCnt = proc.shopItemCount,
            lines = SHOP_TEXT_LINES,
            handLoc = proc.handIdx,
            bg2Base = BG2_BASE_Y,
            drawLine = { row -> shopDrawBuyItemLine(proc, row) },
        )
    }

    /**
     * Transcribed from src/bmshop.c: InitShopBuyStatus (not verified: no tracecall capture yet)
     */
    public fun initShopBuyStatus(proc: ProcState) {
        shopInitBuyState(proc)
        drawShopSoldItems(proc)
        proc.broken = true
    }

    /**
     * Transcribed from src/bmshop.c: Shop_Loop_BuyKeyHandler (not verified: no tracecall capture yet)
     */
    public fun shopLoopBuyKeyHandler(proc: ProcState) {
        scroll.shopTryMoveHandPage()
        hooks.setBg2Position(0, scroll.state.bg2Base + scroll.state.bg2Off)

        val prevHead = proc.headLoc
        val cursorMoved = scroll.state.headLoc != prevHead
        proc.headLoc = scroll.state.headLoc
        proc.handLoc = scroll.state.handLoc
        proc.headIdx = proc.headLoc
        proc.handIdx = proc.handLoc

        val cursorY = proc.headLoc * 16 - (proc.handLoc * 16 - BG2_BASE_Y)
        hooks.displayUiHand(HAND_X, cursorY)

        if (proc.helpTextActive && cursorMoved) {
            hooks.startItemHelpBox(HAND_X, cursorY, proc.shopItems[proc.headLoc])
        }

        scroll.displayShopUiArrows()

        if (scroll.state.bg2Off != scroll.state.handLoc * scroll.state.pxPerLine) {
            return
        }

        val keys = hooks.newKeys()
        if (proc.helpTextActive) {
            if ((keys and (B_BUTTON or R_BUTTON)) != 0) {
                proc.helpTextActive = false
                hooks.closeHelpBox()
            }
            return
        }

        if ((keys and R_BUTTON) != 0) {
            proc.helpTextActive = true
            hooks.startItemHelpBox(HAND_X, cursorY, proc.shopItems[proc.headLoc])
            return
        }

        val price = hooks.getItemPurchasePrice(proc.dialogueState.unitId, proc.shopItems[proc.headLoc])
        when {
            (keys and A_BUTTON) != 0 -> {
                if (price > hooks.getPartyGoldAmount()) {
                    dialogue.startShopDialogue(MSG_NOT_ENOUGH_GOLD_BASE, proc.dialogueState)
                    hooks.procGoto(ShopDialogue.PL_SHOP_BUY)
                } else {
                    hooks.setTalkNumber(price)
                    dialogue.startShopDialogue(MSG_CONFIRM_BUY_BASE, proc.dialogueState)
                    proc.broken = true
                }
            }
            (keys and B_BUTTON) != 0 -> {
                hooks.playSoundEffect(SONG_SE_SYS_WINDOW_CANSEL1)
                hooks.procGoto(ShopDialogue.PL_SHOP_SELL_NOITEM)
            }
        }
    }

    private fun tilemapIndex(x: Int, y: Int): Int = y * 32 + x

    /** Constants for `ShopBuy`. */
    public companion object {
        /** `SHOP_TEXT_LINES`. */
        public const val SHOP_TEXT_LINES: Int = 5

        /** Maximum shop inventory slots. */
        public const val MAX_SHOP_ITEMS: Int = 20

        /** `BG2` base offset in pixels (`0x48` = 72). */
        public const val BG2_BASE_Y: Int = 72

        /** UI hand X coordinate in shop list. */
        public const val HAND_X: Int = 56

        /** `A_BUTTON`. */
        public const val A_BUTTON: Int = 0x0001

        /** `B_BUTTON`. */
        public const val B_BUTTON: Int = 0x0002

        /** `R_BUTTON`. */
        public const val R_BUTTON: Int = 0x0100

        /** `SONG_SE_SYS_WINDOW_CANSEL1`. */
        public const val SONG_SE_SYS_WINDOW_CANSEL1: Int = 0x6B

        /** Base message ID for buy prompt (`0x8A3`). */
        public const val MSG_BUY_PROMPT_BASE: Int = 0x8A3

        /** Base message ID for insufficient gold (`0x8B2`). */
        public const val MSG_NOT_ENOUGH_GOLD_BASE: Int = 0x8B2

        /** Base message ID for buy confirm (`0x8B5`). */
        public const val MSG_CONFIRM_BUY_BASE: Int = 0x8B5
    }
}
