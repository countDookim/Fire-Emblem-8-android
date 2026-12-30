package fe8.domain.prep

import fe8.domain.GameUnit
import fe8.domain.ItemStack

/**
 * Which unit inventory panel currently holds focus on the trade screen.
 *
 * Spec: `src/prep_itemtrade.c` (high bit of `cursorItemSlot` / `selectedItemSlot`).
 */
public enum class TradePanel(
    /** Zero-based panel index (`0` = left, `1` = right). */
    public val index: Int,
) {
    /** Left unit panel (`unitA`). */
    LEFT(0),

    /** Right unit panel (`unitB`). */
    RIGHT(1),
    ;

    /** The opposite trade panel. */
    public val other: TradePanel
        get() = if (this == LEFT) RIGHT else LEFT
}

/**
 * Outcome returned by [TradeLogic] actions so UI screens can emit semantic audio cues and
 * lifecycle transitions without allocating.
 */
public enum class TradeOutcome {
    /** No state change occurred. */
    NONE,

    /** Cursor moved vertically inside the active panel. */
    MOVED_VERTICAL,

    /** Cursor moved horizontally to the opposite panel. */
    MOVED_HORIZONTAL,

    /** First item slot was picked up for swapping. */
    SELECTED,

    /** Two item slots were swapped and both inventories compacted. */
    SWAPPED,

    /** Swap was rejected by [TradeRules.canSwap] (e.g. Link Arena rule). */
    SWAP_REJECTED,

    /** Active item selection was cancelled and cursor returned to the picked slot. */
    SELECTION_CANCELLED,

    /** Item help box was opened. */
    HELP_OPENED,

    /** Item help box was closed. */
    HELP_CLOSED,

    /** Player exited the trade screen cleanly. */
    EXIT,
}

/**
 * Moddable policy interface governing swap legality and item usability coloring on the trade
 * screen. Vanilla uses [VANILLA]; Link Arena or custom mods can inject alternate rules.
 *
 * Spec: `src/prep_itemtrade.c` (`IsItemDisplayUsable`, `CanUnitUseItemPrepScreen`,
 * `CheckValidLinkArenaSwap`).
 */
public interface TradeRules {
    /** Returns true if swapping [slotA] on [unitA] with [slotB] on [unitB] is allowed. */
    public fun canSwap(
        unitA: GameUnit,
        slotA: Int,
        unitB: GameUnit,
        slotB: Int,
    ): Boolean = true

    /** Returns true if [item] should render in normal (usable) color for [unit]. */
    public fun isItemUsable(unit: GameUnit, item: ItemStack): Boolean = true

    /** Shared default ruleset allowing every swap and marking every item usable. */
    public companion object {
        /** Default permissive trade ruleset. */
        public val VANILLA: TradeRules = object : TradeRules {}
    }
}

/**
 * Mutable, zero-allocation state for a two-unit item trade session.
 *
 * Replaces legacy `struct PrepMenuTradeProc` (`cursorItemSlot`, `selectedItemSlot`,
 * `helpBoxItemSlot`) with explicit typed panels and slot indices.
 *
 * Spec: `include/prep_itemtrade.h`, `src/prep_itemtrade.c`.
 */
public class TradeState {
    /** Unit displayed on the left panel. */
    public lateinit var leftUnit: GameUnit

    /** Unit displayed on the right panel. */
    public lateinit var rightUnit: GameUnit

    /** Panel currently holding the active cursor. */
    public var cursorPanel: TradePanel = TradePanel.LEFT

    /** Inventory slot index (`0 until capacity`) under the active cursor. */
    public var cursorSlot: Int = 0

    /** Panel holding the picked-up item slot, or `null` when nothing is selected. */
    public var selectedPanel: TradePanel? = null

    /** Slot index of the picked-up item, or [NO_SLOT] when nothing is selected. */
    public var selectedSlot: Int = NO_SLOT

    /** Whether the item help box is currently open over the hovered item. */
    public var helpBoxOpen: Boolean = false

    /** True when an item slot is currently picked up waiting for a trade target. */
    public val hasSelection: Boolean get() = selectedPanel != null && selectedSlot != NO_SLOT

    /** Returns the [GameUnit] assigned to [panel]. */
    public fun unit(panel: TradePanel): GameUnit =
        if (panel == TradePanel.LEFT) leftUnit else rightUnit

    /** Returns the currently hovered [ItemStack], or [ItemStack.EMPTY] on a trailing empty slot. */
    public fun hoveredItem(): ItemStack {
        val inv = unit(cursorPanel).inventory
        return if (cursorSlot in 0 until inv.capacity) inv[cursorSlot] else ItemStack.EMPTY
    }

    /** Constants for [TradeState]. */
    public companion object {
        /** Sentinel indicating no item slot is selected. */
        public const val NO_SLOT: Int = -1
    }
}

/**
 * Pure Kotlin domain logic for two-unit preparations item trading.
 *
 * Handles initial cursor placement, cross-panel navigation, vertical wrap on fresh presses,
 * trailing empty-slot exposure during swaps, swap validation, inventory compaction, and
 * help-box toggling with **0 B/frame** allocations.
 *
 * Spec: `src/prep_itemtrade.c`.
 */
public object TradeLogic {
    /**
     * Initializes [state] for trading between [leftUnit] and [rightUnit].
     *
     * When [initialRightSlot] is non-negative, places the cursor on that right-panel slot.
     * Otherwise places the cursor on the right panel if [leftUnit]'s inventory is empty, or slot
     * `0` of the left panel.
     *
     * Spec: `src/prep_itemtrade.c` (`PrepItemTrade_Init`).
     */
    public fun reset(
        state: TradeState,
        leftUnit: GameUnit,
        rightUnit: GameUnit,
        initialRightSlot: Int = -1,
    ) {
        state.leftUnit = leftUnit
        state.rightUnit = rightUnit
        state.selectedPanel = null
        state.selectedSlot = TradeState.NO_SLOT
        state.helpBoxOpen = false
        if (initialRightSlot >= 0) {
            state.cursorPanel = TradePanel.RIGHT
            state.cursorSlot = initialRightSlot.coerceIn(0, rightUnit.inventory.capacity - 1)
        } else if (leftUnit.inventory.isEmpty) {
            state.cursorPanel = TradePanel.RIGHT
            state.cursorSlot = 0
        } else {
            state.cursorPanel = TradePanel.LEFT
            state.cursorSlot = 0
        }
    }

    /**
     * Returns the number of navigable slots on [panel].
     *
     * While an item is selected on the opposite panel and the help box is closed, one trailing
     * empty slot is appended if the target inventory is not yet full so items can be handed over.
     *
     * Spec: `src/prep_itemtrade.c` (`PrepItemTrade_DpadKeyHandler`).
     */
    public fun navigableCount(state: TradeState, panel: TradePanel): Int {
        val inv = state.unit(panel).inventory
        var count = inv.count
        if (state.hasSelection &&
            !state.helpBoxOpen &&
            panel != state.selectedPanel &&
            count < inv.capacity
        ) {
            count++
        }
        return count
    }

    /**
     * Swaps [slotA] on [unitA] with [slotB] on [unitB] and compacts both inventories so empty
     * slots never remain between held items.
     *
     * Spec: `src/prep_itemtrade.c` (`PrepItemTrade_ApplyItemSwap`).
     */
    public fun applyItemSwap(
        unitA: GameUnit,
        slotA: Int,
        unitB: GameUnit,
        slotB: Int,
    ) {
        val itemA = unitA.inventory[slotA]
        val itemB = unitB.inventory[slotB]
        unitA.inventory[slotA] = itemB
        unitB.inventory[slotB] = itemA
        unitA.inventory.compact()
        unitB.inventory.compact()
    }

    /** Moves the cursor left to the left panel if currently on the right panel. */
    public fun moveLeft(state: TradeState): TradeOutcome {
        if (state.cursorPanel == TradePanel.LEFT) return TradeOutcome.NONE
        val count = navigableCount(state, TradePanel.LEFT)
        if (count <= 0) return TradeOutcome.NONE
        state.cursorPanel = TradePanel.LEFT
        state.cursorSlot = if (count > state.cursorSlot) state.cursorSlot else count - 1
        return TradeOutcome.MOVED_HORIZONTAL
    }

    /** Moves the cursor right to the right panel if currently on the left panel. */
    public fun moveRight(state: TradeState): TradeOutcome {
        if (state.cursorPanel == TradePanel.RIGHT) return TradeOutcome.NONE
        val count = navigableCount(state, TradePanel.RIGHT)
        if (count <= 0) return TradeOutcome.NONE
        state.cursorPanel = TradePanel.RIGHT
        state.cursorSlot = if (count > state.cursorSlot) state.cursorSlot else count - 1
        return TradeOutcome.MOVED_HORIZONTAL
    }

    /**
     * Moves the cursor up inside the active panel, wrapping to the bottom only on a fresh press
     * ([initialPress] == `true`).
     */
    public fun moveUp(state: TradeState, initialPress: Boolean): TradeOutcome {
        val count = navigableCount(state, state.cursorPanel)
        if (count <= 0) return TradeOutcome.NONE
        if (state.cursorSlot > 0) {
            state.cursorSlot--
            return TradeOutcome.MOVED_VERTICAL
        }
        if (initialPress) {
            state.cursorSlot = count - 1
            return TradeOutcome.MOVED_VERTICAL
        }
        return TradeOutcome.NONE
    }

    /**
     * Moves the cursor down inside the active panel, wrapping to slot `0` only on a fresh press
     * ([initialPress] == `true`).
     */
    public fun moveDown(state: TradeState, initialPress: Boolean): TradeOutcome {
        val count = navigableCount(state, state.cursorPanel)
        if (count <= 0) return TradeOutcome.NONE
        if (state.cursorSlot < count - 1) {
            state.cursorSlot++
            return TradeOutcome.MOVED_VERTICAL
        }
        if (initialPress) {
            state.cursorSlot = 0
            return TradeOutcome.MOVED_VERTICAL
        }
        return TradeOutcome.NONE
    }

    /**
     * Selects the hovered item slot, or swaps the previously selected slot with the hovered slot
     * if a selection is already active.
     *
     * Spec: `src/prep_itemtrade.c` (`PrepItemTrade_Loop_MainKeyHandler`).
     */
    public fun confirm(state: TradeState, rules: TradeRules = TradeRules.VANILLA): TradeOutcome {
        if (state.helpBoxOpen) return TradeOutcome.NONE

        val selPanel = state.selectedPanel
        if (selPanel != null && state.selectedSlot != TradeState.NO_SLOT) {
            val selUnit = state.unit(selPanel)
            val curUnit = state.unit(state.cursorPanel)
            if (!rules.canSwap(selUnit, state.selectedSlot, curUnit, state.cursorSlot)) {
                return TradeOutcome.SWAP_REJECTED
            }
            applyItemSwap(selUnit, state.selectedSlot, curUnit, state.cursorSlot)

            val remaining = selUnit.inventory.count
            val targetPanel: TradePanel
            val targetSlot: Int
            if (remaining == 0) {
                targetPanel = selPanel.other
                targetSlot = 0
            } else if (remaining <= state.selectedSlot) {
                targetPanel = selPanel
                targetSlot = remaining - 1
            } else {
                targetPanel = selPanel
                targetSlot = state.selectedSlot
            }

            state.cursorPanel = targetPanel
            state.cursorSlot = targetSlot
            state.selectedPanel = null
            state.selectedSlot = TradeState.NO_SLOT
            return TradeOutcome.SWAPPED
        }

        val otherPanel = state.cursorPanel.other
        val otherInv = state.unit(otherPanel).inventory
        val otherCount = otherInv.count
        state.selectedPanel = state.cursorPanel
        state.selectedSlot = state.cursorSlot
        state.cursorPanel = otherPanel
        state.cursorSlot = if (otherCount < otherInv.capacity) otherCount else state.cursorSlot
        return TradeOutcome.SELECTED
    }

    /**
     * Closes the help box if open, cancels the active item selection if present, or exits the
     * trade screen.
     *
     * Spec: `src/prep_itemtrade.c` (`PrepItemTrade_Loop_MainKeyHandler`).
     */
    public fun cancel(state: TradeState): TradeOutcome {
        if (state.helpBoxOpen) {
            state.helpBoxOpen = false
            return TradeOutcome.HELP_CLOSED
        }
        val selPanel = state.selectedPanel
        if (selPanel != null && state.selectedSlot != TradeState.NO_SLOT) {
            state.cursorPanel = selPanel
            state.cursorSlot = state.selectedSlot
            state.selectedPanel = null
            state.selectedSlot = TradeState.NO_SLOT
            return TradeOutcome.SELECTION_CANCELLED
        }
        return TradeOutcome.EXIT
    }

    /**
     * Toggles the item help box for the currently hovered slot (no-op when opening on an empty
     * slot).
     *
     * Spec: `src/prep_itemtrade.c` (`PrepItemTrade_Loop_MainKeyHandler`).
     */
    public fun toggleHelpBox(state: TradeState): TradeOutcome {
        if (state.helpBoxOpen) {
            state.helpBoxOpen = false
            return TradeOutcome.HELP_CLOSED
        }
        if (state.hoveredItem().isEmpty) return TradeOutcome.NONE
        state.helpBoxOpen = true
        return TradeOutcome.HELP_OPENED
    }
}
