package fe8.game.shop

/**
 * Shop dialogue and entry prompt helpers (`src/bmshop.c`, `C14-shop-p3`).
 *
 * All functions are marked `Transcribed` until backed by dedicated `tracecall` captures.
 */
public class ShopDialogue {
    /** Active shop proc state subset used by dialogue helpers. */
    public class ShopState {
        /** `proc->shopType` (`0` = armory, `1` = vendor, `2` = secret shop). */
        public var shopType: Int = SHOP_TYPE_ARMORY

        /** `proc->unitId` (`0` = preparations shop with no active unit). */
        public var unitId: Int = 0

        /** `proc->buy_or_sel` (`SHOP_ST_BUY = 0`, `SHOP_ST_SELL = 1`). */
        public var buyOrSell: Int = SHOP_ST_BUY
    }

    /** Hooks to talk/text/proc/unit subsystems outside this file. */
    public class Hooks {
        /** `SetInitTalkTextFont()`. */
        public var setInitTalkTextFont: () -> Unit = {}

        /** `ClearTalkText()`. */
        public var clearTalkText: () -> Unit = {}

        /** `StartTalkExt(x, y, msgId)` (resolved string from message index). */
        public var startTalkExt: (x: Int, y: Int, msgId: Int) -> Unit = { _, _, _ -> }

        /** `SetTalkPrintColor(color)`. */
        public var setTalkPrintColor: (color: Int) -> Unit = {}

        /** `SetTalkFlag(flag)`. */
        public var setTalkFlag: (flag: Int) -> Unit = {}

        /** `SetActiveTalkFace(slot)`. */
        public var setActiveTalkFace: (slot: Int) -> Unit = {}

        /** `Proc_Goto(proc, label)`. */
        public var procGoto: (label: Int) -> Unit = {}

        /** `GetTalkChoiceResult()`. */
        public var getTalkChoiceResult: () -> Int = { TALK_CHOICE_CANCEL }

        /** `GetUnitItemCount(unitId)`. */
        public var getUnitItemCount: (unitId: Int) -> Int = { 0 }

        /** `ShopInitTexts_OnBuy(proc)`. */
        public var shopInitTextsOnBuy: () -> Unit = {}

        /** `ShopInitTexts_OnSell(proc)`. */
        public var shopInitTextsOnSell: () -> Unit = {}
    }

    /** Replaceable hooks for subsystems outside this file. */
    public val hooks: Hooks = Hooks()

    /**
     * Ported from src/bmshop.c: StartShopDialogue
     */
    public fun startShopDialogue(baseMsgId: Int, state: ShopState) {
        val msgId = baseMsgId + DIALOGUE_OFFSET_LUT[state.shopType]
        hooks.setInitTalkTextFont()
        hooks.clearTalkText()
        hooks.startTalkExt(8, 2, msgId)
        hooks.setTalkPrintColor(0)
        hooks.setTalkFlag(TALK_FLAG_INSTANTSHIFT)
        hooks.setTalkFlag(TALK_FLAG_NOBUBBLE)
        hooks.setTalkFlag(TALK_FLAG_NOSKIP)
        hooks.setActiveTalkFace(1)
    }

    /**
     * Transcribed from src/bmshop.c: TalkChoice_OnBuy (not verified: no tracecall capture yet)
     */
    public fun talkChoiceOnBuy(state: ShopState) {
        if (state.buyOrSell != SHOP_ST_BUY) {
            hooks.shopInitTextsOnBuy()
        }
    }

    /**
     * Transcribed from src/bmshop.c: TalkChoice_OnSell (not verified: no tracecall capture yet)
     */
    public fun talkChoiceOnSell(state: ShopState) {
        if (state.buyOrSell != SHOP_ST_SELL) {
            hooks.shopInitTextsOnSell()
        }
    }

    /**
     * Ported from src/bmshop.c: Shop_EntryDialogue
     */
    public fun shopEntryDialogue(state: ShopState) {
        if (state.unitId == 0) {
            hooks.procGoto(PL_SHOP_PREP_ENTRY)
        } else {
            startShopDialogue(MSG_SHOP_ENTRY_BASE, state)
        }
    }

    /**
     * Ported from src/bmshop.c: Shop_HandleEntryDialoguePrompt
     */
    public fun shopHandleEntryDialoguePrompt(state: ShopState) {
        when (hooks.getTalkChoiceResult()) {
            TALK_CHOICE_YES -> hooks.procGoto(PL_SHOP_BUY)
            TALK_CHOICE_NO -> {
                if (hooks.getUnitItemCount(state.unitId) == 0) {
                    startShopDialogue(MSG_SHOP_NOTHING_TO_SELL_BASE, state)
                    hooks.procGoto(PL_SHOP_SELL_NOITEM)
                } else {
                    hooks.procGoto(PL_SHOP_SELL)
                }
            }
            else -> hooks.procGoto(PL_SHOP_EXIT)
        }
    }

    /** Constants for `ShopDialogue`. */
    public companion object {
        /** `SHOP_TYPE_ARMORY`. */
        public const val SHOP_TYPE_ARMORY: Int = 0

        /** `SHOP_TYPE_VENDOR`. */
        public const val SHOP_TYPE_VENDOR: Int = 1

        /** `SHOP_TYPE_SECRET_SHOP`. */
        public const val SHOP_TYPE_SECRET_SHOP: Int = 2

        /** `SHOP_ST_BUY`. */
        public const val SHOP_ST_BUY: Int = 0

        /** `SHOP_ST_SELL`. */
        public const val SHOP_ST_SELL: Int = 1

        /** `TALK_CHOICE_CANCEL`. */
        public const val TALK_CHOICE_CANCEL: Int = 0

        /** `TALK_CHOICE_YES`. */
        public const val TALK_CHOICE_YES: Int = 1

        /** `TALK_CHOICE_NO`. */
        public const val TALK_CHOICE_NO: Int = 2

        /** `TALK_FLAG_INSTANTSHIFT`. */
        public const val TALK_FLAG_INSTANTSHIFT: Int = 1 shl 0

        /** `TALK_FLAG_NOBUBBLE`. */
        public const val TALK_FLAG_NOBUBBLE: Int = 1 shl 1

        /** `TALK_FLAG_NOSKIP`. */
        public const val TALK_FLAG_NOSKIP: Int = 1 shl 2

        /** `PL_SHOP_BUY` proc label. */
        public const val PL_SHOP_BUY: Int = 1

        /** `PL_SHOP_SELL` proc label. */
        public const val PL_SHOP_SELL: Int = 4

        /** `PL_SHOP_SELL_NOITEM` proc label. */
        public const val PL_SHOP_SELL_NOITEM: Int = 7

        /** `PL_SHOP_EXIT` proc label. */
        public const val PL_SHOP_EXIT: Int = 12

        /** `PL_SHOP_PREP_ENTRY` proc label. */
        public const val PL_SHOP_PREP_ENTRY: Int = 13

        /** Base message index for shop entry prompt (`0x89A`). */
        public const val MSG_SHOP_ENTRY_BASE: Int = 0x89A

        /** Base message index for empty inventory sell reply (`0x8AC`). */
        public const val MSG_SHOP_NOTHING_TO_SELL_BASE: Int = 0x8AC

        /** `gShopDialogueOffsetLut`. */
        public val DIALOGUE_OFFSET_LUT: IntArray = intArrayOf(0, 1, 2)
    }
}
