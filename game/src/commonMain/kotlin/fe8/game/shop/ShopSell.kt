package fe8.game.shop

/**
 * Shop sell screen dialogue, list initialization, and key loop (`src/bmshop.c`, `C14-shop-p6`).
 */
public class ShopSell(
    private val dialogue: ShopDialogue,
    private val itemLines: ShopItemLines,
    private val scroll: ShopScroll,
) {
    /** Active sell-state proc fields. */
    public class ProcState {
        /** Embedded dialogue state (`shopType`, `unitId`, `buyOrSell`). */
        public val dialogueState: ShopDialogue.ShopState = ShopDialogue.ShopState()

        /** Unit inventory items (0-terminated, up to 5 entries). */
        public val unitItems: IntArray = IntArray(UNIT_ITEM_COUNT)

        /** Number of non-zero entries in [unitItems]. */
        public var unitItemCount: Int = 0

        /** Current highlighted item index (`head_loc`). */
        public var headLoc: Int = 0

        /** Top visible row index (`hand_loc`). */
        public var handLoc: Int = 0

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

        /** `PutBlankText(&gShopItemTexts[slot], dstTile)`. */
        public var putBlankText: (slot: Int, dstTile: Int) -> Unit = { _, _ -> }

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

        /** `IsItemSellable(item)`. */
        public var isItemSellable: (item: Int) -> Boolean = { false }

        /** `GetItemSellPrice(item)`. */
        public var getItemSellPrice: (item: Int) -> Int = { 0 }

        /** `SetTalkNumber(value)`. */
        public var setTalkNumber: (value: Int) -> Unit = {}

        /** `Proc_Goto(proc, label)`. */
        public var procGoto: (label: Int) -> Unit = {}

        /** `PlaySoundEffect(sfxId)`. */
        public var playSoundEffect: (sfxId: Int) -> Unit = {}

        /** `Proc_Start(ProcScr_ShopSellInit, PROC_TREE_3)`. */
        public var startSellInitProc: () -> Unit = {}

        /** `ShopDrawSellItemLine(proc, itemIndex)` callback for scrolling. */
        public var drawSellLine: (itemIndex: Int) -> Unit = {}
    }

    /** Replaceable hooks for subsystems outside this file. */
    public val hooks: Hooks = Hooks()

    /**
     * Ported from src/bmshop.c: Shop_SellDialogue
     */
    public fun shopSellDialogue(proc: ProcState) {
        dialogue.startShopDialogue(MSG_SELL_PROMPT_BASE, proc.dialogueState)
    }

    /**
     * Ported from src/bmshop.c: Shop_InitSellState
     */
    public fun shopInitSellState(proc: ProcState) {
        scroll.registerShopState(
            headLoc = proc.headLoc,
            itemCnt = proc.unitItemCount,
            lines = ShopBuy.SHOP_TEXT_LINES,
            handLoc = 0,
            bg2Base = ShopBuy.BG2_BASE_Y,
            drawLine = { row -> hooks.drawSellLine(row) },
        )
    }

    /**
     * Ported from src/bmshop.c: ShopInitTexts_OnSell
     */
    public fun shopInitTextsOnSell(proc: ProcState) {
        proc.dialogueState.buyOrSell = ShopDialogue.SHOP_ST_SELL
        hooks.startSellInitProc()
        hooks.initSystemTextFont()
        for (i in 0 until ShopBuy.SHOP_TEXT_LINES) {
            hooks.putBlankText(i % (ShopBuy.SHOP_TEXT_LINES + 1), tilemapIndex(7, (i * 2) and 0x1F))
        }
        hooks.setBg2Position(0, -ShopBuy.BG2_BASE_Y)
        hooks.enableBg2Sync()
    }

    /**
     * Ported from src/bmshop.c: ShopDrawDefaultSellItemLine
     */
    public fun shopDrawDefaultSellItemLine(proc: ProcState) {
        hooks.initSystemTextFont()
        for (i in 0 until ShopBuy.SHOP_TEXT_LINES) {
            hooks.clearText(i % (ShopBuy.SHOP_TEXT_LINES + 1))
        }
        for (i in 0 until ShopBuy.SHOP_TEXT_LINES) {
            val item = if (i < proc.unitItems.size) proc.unitItems[i] else 0
            if (item == 0) break
            itemLines.drawShopItemLine(
                i % (ShopBuy.SHOP_TEXT_LINES + 1),
                item,
                proc.dialogueState.unitId,
                tilemapIndex(7, (i * 2) and 0x1F),
            )
        }
        hooks.enableBg2Sync()
    }

    /**
     * Ported from src/bmshop.c: InitShopSellStatus
     */
    public fun initShopSellStatus(proc: ProcState) {
        shopInitSellState(proc)
        shopDrawDefaultSellItemLine(proc)
        proc.broken = true
    }

    /**
     * Ported from src/bmshop.c: Shop_Loop_SellKeyHandler
     */
    public fun shopLoopSellKeyHandler(proc: ProcState) {
        scroll.shopTryMoveHandPage()
        hooks.setBg2Position(0, scroll.state.bg2Base + scroll.state.bg2Off)

        val prevHead = proc.headLoc
        val cursorMoved = scroll.state.headLoc != prevHead
        proc.headLoc = scroll.state.headLoc
        proc.handLoc = scroll.state.handLoc

        val cursorY = proc.headLoc * 16 - (proc.handLoc * 16 - ShopBuy.BG2_BASE_Y)
        hooks.displayUiHand(ShopBuy.HAND_X, cursorY)

        if (proc.helpTextActive && cursorMoved) {
            hooks.startItemHelpBox(ShopBuy.HAND_X, cursorY, proc.unitItems[proc.headLoc])
        }

        if (scroll.state.bg2Off != scroll.state.handLoc * scroll.state.pxPerLine) {
            return
        }

        val keys = hooks.newKeys()
        if (proc.helpTextActive) {
            if ((keys and (ShopBuy.B_BUTTON or ShopBuy.R_BUTTON)) != 0) {
                proc.helpTextActive = false
                hooks.closeHelpBox()
            }
            return
        }

        if ((keys and ShopBuy.R_BUTTON) != 0) {
            proc.helpTextActive = true
            hooks.startItemHelpBox(ShopBuy.HAND_X, cursorY, proc.unitItems[proc.headLoc])
            return
        }

        val item = proc.unitItems[proc.headLoc]
        when {
            (keys and ShopBuy.A_BUTTON) != 0 -> {
                if (!hooks.isItemSellable(item)) {
                    dialogue.startShopDialogue(MSG_CANT_SELL_BASE, proc.dialogueState)
                    hooks.procGoto(ShopDialogue.PL_SHOP_SELL)
                } else {
                    hooks.setTalkNumber(hooks.getItemSellPrice(item))
                    dialogue.startShopDialogue(ShopBuy.MSG_CONFIRM_BUY_BASE, proc.dialogueState)
                    proc.broken = true
                }
            }
            (keys and ShopBuy.B_BUTTON) != 0 -> {
                hooks.playSoundEffect(ShopBuy.SONG_SE_SYS_WINDOW_CANSEL1)
                hooks.procGoto(PL_SHOP_ANYTHING_ELSE)
            }
        }
    }

    private fun tilemapIndex(x: Int, y: Int): Int = y * 32 + x

    /** Constants for `ShopSell`. */
    public companion object {
        /** `UNIT_ITEM_COUNT`. */
        public const val UNIT_ITEM_COUNT: Int = 5

        /** `PL_SHOP_ANYTHING_ELSE` (`include/bmshop.h`). */
        public const val PL_SHOP_ANYTHING_ELSE: Int = 8

        /** Base message ID for sell prompt (`0x8A9`). */
        public const val MSG_SELL_PROMPT_BASE: Int = 0x8A9

        /** Base message ID for unsellable refusal (`0x8BB`). */
        public const val MSG_CANT_SELL_BASE: Int = 0x8BB
    }
}
