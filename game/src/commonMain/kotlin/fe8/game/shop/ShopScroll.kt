package fe8.game.shop

/**
 * Shop list cursor movement, page scrolling, BG2 offset smoothing, and arrow visibility
 * (`src/bmshop.c`, `C14-shop-p4`).
 *
 * All functions are marked `Transcribed` until backed by dedicated `tracecall` captures.
 */
public class ShopScroll {
    /** Mutable `gShopState` subset. */
    public class State {
        /** Currently highlighted item index (`head_loc`). */
        public var headLoc: Int = 0

        /** Previous `head_loc` (`sShopState.head_loc_bak`). */
        public var headLocBak: Int = 0

        /** Total items in list (`item_cnt`). */
        public var itemCnt: Int = 0

        /** Visible lines (`lines`). */
        public var lines: Int = 0

        /** Index of the top visible item (`hand_loc`). */
        public var handLoc: Int = 0

        /** Pixels per row (`px_per_line`, default `16`). */
        public var pxPerLine: Int = 16

        /** Scroll step size in pixels (`trig`, default `4`). */
        public var trig: Int = 4

        /** Negated BG2 base offset (`-bg2_base`). */
        public var bg2Base: Int = 0

        /** Current BG2 vertical offset relative to [bg2Base]. */
        public var bg2Off: Int = 0

        /** Line draw callback invoked when scrolling reveals a row. */
        public var drawLine: (rowIndex: Int) -> Unit = {}
    }

    /** Active scroll state. */
    public val state: State = State()

    /** Hooks to input, sound, and sprite subsystems outside this file. */
    public class Hooks {
        /** `gKeyStatusPtr->repeatedKeys`. */
        public var repeatedKeys: () -> Int = { 0 }

        /** `gKeyStatusPtr->newKeys`. */
        public var newKeys: () -> Int = { 0 }

        /** `PlaySoundEffect(sfxId)`. */
        public var playSoundEffect: (sfxId: Int) -> Unit = {}

        /** `DisplayUiVArrow(x, y, oam2Base, flipEn)`. */
        public var displayUiVArrow: (x: Int, y: Int, oam2Base: Int, flipEn: Boolean) -> Unit =
            { _, _, _, _ -> }
    }

    /** Replaceable hooks for subsystems outside this file. */
    public val hooks: Hooks = Hooks()

    /**
     * Ported from src/bmshop.c: ShopTryMoveHand
     */
    public fun shopTryMoveHand(pos: Int, total: Int, wrapEnabled: Boolean): Int {
        var next = pos
        if (next < 0) next = 0
        if (next >= total) next = total - 1
        val previous = next

        val rep = hooks.repeatedKeys()
        if ((rep and DPAD_UP) != 0) {
            if (next == 0) {
                if (wrapEnabled && (hooks.newKeys() and DPAD_UP) != 0) {
                    next = total - 1
                }
            } else {
                next--
            }
        } else if ((rep and DPAD_DOWN) != 0) {
            if (next == total - 1) {
                if (wrapEnabled && (hooks.newKeys() and DPAD_DOWN) != 0) {
                    next = 0
                }
            } else {
                next++
            }
        }

        if (previous != next) {
            hooks.playSoundEffect(SONG_SE_SYS_CURSOR_UD1)
        }
        return next
    }

    /**
     * Ported from src/bmshop.c: ShopTryScrollPage
     */
    public fun shopTryScrollPage(headLoc: Int, total: Int, lines: Int, handLoc: Int): Int {
        val prev = state.headLocBak
        state.headLocBak = headLoc

        if (headLoc == prev || lines > total) return 0
        if (headLoc < prev) {
            if (handLoc != 0 && (headLoc - handLoc) < 1) return -1
        } else if ((lines + handLoc) != total && (headLoc - handLoc) >= (lines - 1)) {
            return 1
        }
        return 0
    }

    /**
     * Ported from src/bmshop.c: ShopUpdateBg2Offset
     */
    public fun shopUpdateBg2Offset(off: Int, tar: Int, trig: Int): Int {
        val diff = tar - off
        val absDiff = if (diff < 0) -diff else diff
        if (absDiff < trig) return tar
        return when {
            diff < 0 -> off - trig
            diff > 0 -> off + trig
            else -> off
        }
    }

    /**
     * Ported from src/bmshop.c: RegisterShopState
     */
    public fun registerShopState(
        headLoc: Int,
        itemCnt: Int,
        lines: Int,
        handLoc: Int,
        bg2Base: Int,
        drawLine: (rowIndex: Int) -> Unit,
    ) {
        state.headLocBak = headLoc
        state.headLoc = headLoc
        state.itemCnt = itemCnt
        state.lines = lines
        state.handLoc = handLoc
        state.pxPerLine = 16
        state.trig = 4
        state.drawLine = drawLine
        state.bg2Base = -bg2Base
        state.bg2Off = handLoc * 16
    }

    /**
     * Ported from src/bmshop.c: Shop_TryMoveHandPage
     */
    public fun shopTryMoveHandPage() {
        state.headLoc = shopTryMoveHand(state.headLoc, state.itemCnt, false)
        when (shopTryScrollPage(state.headLoc, state.itemCnt, state.lines, state.handLoc)) {
            1 -> {
                state.handLoc++
                state.drawLine(state.handLoc + state.lines - 1)
            }
            -1 -> {
                state.handLoc--
                state.drawLine(state.handLoc)
            }
        }
        state.bg2Off = shopUpdateBg2Offset(
            state.bg2Off,
            state.handLoc * state.pxPerLine,
            state.trig,
        )
    }

    /**
     * Ported from src/bmshop.c: ShouldDisplayUpArrow
     */
    public fun shouldDisplayUpArrow(): Boolean = state.handLoc != 0

    /**
     * Ported from src/bmshop.c: ShouldDisplayDownArrow
     */
    public fun shouldDisplayDownArrow(): Boolean = state.handLoc + state.lines < state.itemCnt

    /**
     * Ported from src/bmshop.c: DisplayShopUiArrows
     */
    public fun displayShopUiArrows() {
        val oam2Base = (OBJPAL_SHOP_SPINARROW shl 12) + OBJCHR_SHOP_SPINARROW
        if (shouldDisplayUpArrow()) {
            hooks.displayUiVArrow(ARROW_X, UP_ARROW_Y, oam2Base, true)
        }
        if (shouldDisplayDownArrow()) {
            hooks.displayUiVArrow(ARROW_X, DOWN_ARROW_Y, oam2Base, false)
        }
    }

    /** Constants for `ShopScroll`. */
    public companion object {
        /** `DPAD_UP`. */
        public const val DPAD_UP: Int = 0x0040

        /** `DPAD_DOWN`. */
        public const val DPAD_DOWN: Int = 0x0080

        /** `SONG_SE_SYS_CURSOR_UD1`. */
        public const val SONG_SE_SYS_CURSOR_UD1: Int = 0x66

        /** `OBJPAL_SHOP_SPINARROW` (`include/bmshop.h`). */
        public const val OBJPAL_SHOP_SPINARROW: Int = 3

        /** `OBJCHR_SHOP_SPINARROW` (`include/bmshop.h`). */
        public const val OBJCHR_SHOP_SPINARROW: Int = 0x240

        /** Arrow screen X coordinate. */
        public const val ARROW_X: Int = 120

        /** Up arrow screen Y coordinate. */
        public const val UP_ARROW_Y: Int = 64

        /** Down arrow screen Y coordinate. */
        public const val DOWN_ARROW_Y: Int = 152
    }
}
