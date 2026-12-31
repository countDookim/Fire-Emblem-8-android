package fe8.ui.prep

import fe8.data.GameDatabase
import fe8.data.TextRepo
import fe8.domain.Convoy
import fe8.domain.GameUnit
import fe8.domain.UnitRoster
import fe8.domain.prep.ConvoyFilterRules
import fe8.domain.prep.ConvoyItemList
import fe8.domain.prep.ConvoyRules
import fe8.domain.prep.PrepItemCategory
import fe8.ui.HandCursor
import fe8.ui.ItemList
import fe8.ui.SceneRenderer
import fe8.ui.Screen
import fe8.ui.ScreenTransition
import fe8.ui.TextColor
import fe8.ui.UiAction
import fe8.ui.UiContext
import fe8.ui.UiInput
import fe8.ui.UiSound
import fe8.ui.UiWindow

/** Active interaction phase on [PrepSupplyScreen]. */
public enum class SupplyMode {
    /** Selecting between `Give` (`0`) and `Take` (`1`). */
    GIVE_TAKE_MENU,

    /** Choosing an item slot from the active unit's inventory to deposit. */
    GIVE,

    /** Browsing a category tab in the convoy to withdraw an item. */
    TAKE,
}

/**
 * Mutable, zero-allocation state for [PrepSupplyScreen].
 *
 * Spec: `include/prepscreen.h` (`struct PrepItemSupplyProc`).
 */
public class PrepSupplyState {
    /** Current screen phase. */
    public var mode: SupplyMode = SupplyMode.GIVE_TAKE_MENU

    /** Selected menu option in [SupplyMode.GIVE_TAKE_MENU] (`0` = Give, `1` = Take). */
    public var menuIndex: Int = 0

    /** Selected unit inventory slot in [SupplyMode.GIVE]. */
    public var unitSlotIndex: Int = 0

    /** Active item category tab (`0..8`). */
    public var currentPage: Int = 0

    /** Saved cursor index within each category tab. */
    public val pageCursorIndices: IntArray = IntArray(PrepItemCategory.COUNT)

    /** Saved top visible row offset within each category tab. */
    public val pageScrollRows: IntArray = IntArray(PrepItemCategory.COUNT)

    /** Whether an item/menu help box is currently open. */
    public var helpBoxOpen: Boolean = false

    /** Resets all cursors and returns to [SupplyMode.GIVE_TAKE_MENU]. */
    public fun reset() {
        mode = SupplyMode.GIVE_TAKE_MENU
        menuIndex = 0
        unitSlotIndex = 0
        currentPage = 0
        pageCursorIndices.fill(0)
        pageScrollRows.fill(0)
        helpBoxOpen = false
    }
}

/**
 * Modern Battle Preparations Supply screen (`Give` / `Take` between one unit and the convoy).
 *
 * Built on `fe8.data`, `fe8.domain.prep`, and `fe8.ui` with **0 B/frame** steady-state updates
 * and rendering.
 *
 * Spec: `src/prep_itemsupply.c`.
 */
public class PrepSupplyScreen(
    /** Unit exchanging items with the convoy. */
    private val unit: GameUnit,
    /** Live unit roster (used when populating category views). */
    private val roster: UnitRoster,
    /** Live party convoy storage. */
    private val convoy: Convoy,
    /** Loaded game database for item names, icons, and categories. */
    private val database: GameDatabase,
    /** Optional text repository resolving `nameTextId` strings. */
    private val textRepo: TextRepo? = null,
    /** Moddable convoy filter and deposit ruleset. */
    private val rules: ConvoyFilterRules = ConvoyFilterRules.VANILLA,
    /** Optional pre-allocated item list buffer. */
    public val itemList: ConvoyItemList = ConvoyItemList(),
) : Screen {
    /** Mutable screen state. */
    public val state: PrepSupplyState = PrepSupplyState()

    private val menuWindow = UiWindow(tileX = 8, tileY = 4, widthTiles = 6, heightTiles = 5)
    private val unitWindow = UiWindow(tileX = 1, tileY = 8, widthTiles = 14, heightTiles = 12)
    private val convoyWindow = UiWindow(tileX = 15, tileY = 4, widthTiles = 14, heightTiles = 16)
    private val unitListView = ItemList(
        xPx = UNIT_LIST_X,
        yPx = UNIT_LIST_Y,
        widthPx = LIST_WIDTH_PX,
        maxRows = unit.inventory.capacity,
    )
    private val convoyListView = ItemList(
        xPx = CONVOY_LIST_X,
        yPx = CONVOY_LIST_Y,
        widthPx = LIST_WIDTH_PX,
        maxRows = ConvoyRules.DEFAULT_VISIBLE_ROWS,
    )
    private val activeCursor = HandCursor()
    private val frozenCursor = HandCursor()
    private var giveLabel: String = LABEL_GIVE
    private var takeLabel: String = LABEL_TAKE

    override fun onEnter(context: UiContext) {
        state.reset()
        state.menuIndex = if (unit.inventory.isEmpty) 1 else 0
        giveLabel = resolveLabel(TEXT_ID_GIVE, LABEL_GIVE)
        takeLabel = resolveLabel(TEXT_ID_TAKE, LABEL_TAKE)
        rebuildConvoyView()
        refreshUnitView()
        syncCursors(context.clock)
    }

    override fun onExit(context: UiContext) {
        activeCursor.hide()
        frozenCursor.hide()
    }

    override fun update(input: UiInput, context: UiContext): ScreenTransition {
        val transition = when (state.mode) {
            SupplyMode.GIVE_TAKE_MENU -> updateGiveTakeMenu(input, context)
            SupplyMode.GIVE -> updateGiveMode(input, context)
            SupplyMode.TAKE -> updateTakeMode(input, context)
        }
        syncCursors(context.clock)
        return transition
    }

    override fun render(renderer: SceneRenderer, context: UiContext) {
        menuWindow.draw(renderer, context.windowColor)
        unitWindow.draw(renderer, context.windowColor)
        convoyWindow.draw(renderer, context.windowColor)
        drawGiveTakeLabels(renderer)
        unitListView.draw(renderer)
        convoyListView.draw(renderer)
        frozenCursor.draw(renderer, context.clock)
        activeCursor.draw(renderer, context.clock)
    }

    private fun updateGiveTakeMenu(input: UiInput, context: UiContext): ScreenTransition {
        if (input.isPressed(UiAction.INFO)) {
            state.helpBoxOpen = !state.helpBoxOpen
            return ScreenTransition.None
        }
        if (state.helpBoxOpen) {
            if (input.isPressed(UiAction.CANCEL)) {
                state.helpBoxOpen = false
                context.playSound(UiSound.CANCEL)
            }
            return ScreenTransition.None
        }
        if (input.isPressed(UiAction.CONFIRM)) {
            if (state.menuIndex == 0) {
                if (!convoy.isFull && !unit.inventory.isEmpty) {
                    state.mode = SupplyMode.GIVE
                    if (state.unitSlotIndex >= unit.inventory.count) {
                        state.unitSlotIndex = (unit.inventory.count - 1).coerceAtLeast(0)
                    }
                    refreshUnitView()
                    context.playSound(UiSound.CONFIRM)
                } else {
                    context.playSound(UiSound.ERROR)
                }
            } else {
                if (!unit.inventory.isFull) {
                    state.mode = SupplyMode.TAKE
                    rebuildConvoyView()
                    context.playSound(UiSound.CONFIRM)
                } else {
                    context.playSound(UiSound.ERROR)
                }
            }
            return ScreenTransition.None
        }
        if (input.isPressed(UiAction.CANCEL)) {
            context.playSound(UiSound.CANCEL)
            return ScreenTransition.Pop
        }

        val prev = state.menuIndex
        if (input.isRepeated(UiAction.UP)) {
            state.menuIndex = if (state.menuIndex != 0) {
                state.menuIndex - 1
            } else if (input.isPressed(UiAction.UP)) {
                1
            } else {
                0
            }
        }
        if (input.isRepeated(UiAction.DOWN)) {
            state.menuIndex = if (state.menuIndex == 0) {
                1
            } else if (input.isPressed(UiAction.DOWN)) {
                0
            } else {
                1
            }
        }
        if (state.menuIndex != prev) {
            context.playSound(UiSound.CURSOR_MOVE_VERTICAL)
        }
        return ScreenTransition.None
    }

    private fun updateGiveMode(input: UiInput, context: UiContext): ScreenTransition {
        if (state.helpBoxOpen) {
            if (input.isPressed(UiAction.INFO) || input.isPressed(UiAction.CANCEL)) {
                state.helpBoxOpen = false
                context.playSound(UiSound.CANCEL)
            }
            return ScreenTransition.None
        }
        if (input.isPressed(UiAction.INFO)) {
            if (unit.inventory[state.unitSlotIndex].isNotEmpty) {
                state.helpBoxOpen = true
            }
            return ScreenTransition.None
        }
        if (input.isPressed(UiAction.CONFIRM)) {
            val targetPage = ConvoyRules.deposit(unit, state.unitSlotIndex, convoy, database, rules)
            if (targetPage < 0) {
                context.playSound(UiSound.ERROR)
                return ScreenTransition.None
            }
            state.currentPage = targetPage
            rebuildConvoyView()
            refreshUnitView()
            val remaining = unit.inventory.count
            if (remaining == 0 || convoy.isFull) {
                state.mode = SupplyMode.GIVE_TAKE_MENU
                unitListView.setSelectedIndex(-1)
                context.playSound(UiSound.CANCEL)
            } else {
                if (remaining <= state.unitSlotIndex) {
                    state.unitSlotIndex = remaining - 1
                }
                context.playSound(UiSound.CONFIRM)
            }
            return ScreenTransition.None
        }
        if (input.isPressed(UiAction.CANCEL)) {
            state.mode = SupplyMode.GIVE_TAKE_MENU
            unitListView.setSelectedIndex(-1)
            context.playSound(UiSound.CANCEL)
            return ScreenTransition.None
        }

        val count = unit.inventory.count
        if (count > 0) {
            val prev = state.unitSlotIndex
            if (input.isRepeated(UiAction.UP)) {
                state.unitSlotIndex = if (state.unitSlotIndex > 0) {
                    state.unitSlotIndex - 1
                } else if (input.isPressed(UiAction.UP)) {
                    count - 1
                } else {
                    0
                }
            }
            if (input.isRepeated(UiAction.DOWN)) {
                state.unitSlotIndex = if (state.unitSlotIndex < count - 1) {
                    state.unitSlotIndex + 1
                } else if (input.isPressed(UiAction.DOWN)) {
                    0
                } else {
                    count - 1
                }
            }
            if (state.unitSlotIndex != prev) {
                unitListView.setSelectedIndex(state.unitSlotIndex)
                context.playSound(UiSound.CURSOR_MOVE_VERTICAL)
            }
        }
        return ScreenTransition.None
    }

    private fun updateTakeMode(input: UiInput, context: UiContext): ScreenTransition {
        if (state.helpBoxOpen) {
            if (input.isPressed(UiAction.INFO) || input.isPressed(UiAction.CANCEL)) {
                state.helpBoxOpen = false
                context.playSound(UiSound.CANCEL)
            }
            return ScreenTransition.None
        }
        if (input.isPressed(UiAction.INFO)) {
            if (itemList.count > 0) {
                state.helpBoxOpen = true
            } else {
                context.playSound(UiSound.ERROR)
            }
            return ScreenTransition.None
        }
        if (input.isPressed(UiAction.CONFIRM)) {
            val idx = state.pageCursorIndices[state.currentPage]
            if (!ConvoyRules.withdraw(unit, itemList, idx, convoy)) {
                context.playSound(UiSound.ERROR)
                return ScreenTransition.None
            }
            rebuildConvoyView()
            refreshUnitView()
            if (unit.inventory.isFull) {
                state.mode = SupplyMode.GIVE_TAKE_MENU
                convoyListView.setSelectedIndex(-1)
                context.playSound(UiSound.CANCEL)
            } else {
                context.playSound(UiSound.CONFIRM)
            }
            return ScreenTransition.None
        }
        if (input.isPressed(UiAction.CANCEL)) {
            state.mode = SupplyMode.GIVE_TAKE_MENU
            convoyListView.setSelectedIndex(-1)
            state.helpBoxOpen = false
            context.playSound(UiSound.CANCEL)
            return ScreenTransition.None
        }
        if (input.isRepeated(UiAction.LEFT)) {
            state.currentPage = if (state.currentPage == 0) {
                PrepItemCategory.COUNT - 1
            } else {
                state.currentPage - 1
            }
            rebuildConvoyView()
            context.playSound(UiSound.CURSOR_MOVE_HORIZONTAL)
            return ScreenTransition.None
        }
        if (input.isRepeated(UiAction.RIGHT)) {
            state.currentPage = if (state.currentPage == PrepItemCategory.COUNT - 1) {
                0
            } else {
                state.currentPage + 1
            }
            rebuildConvoyView()
            context.playSound(UiSound.CURSOR_MOVE_HORIZONTAL)
            return ScreenTransition.None
        }

        val page = state.currentPage
        val prev = state.pageCursorIndices[page]
        if (input.isRepeated(UiAction.UP) && state.pageCursorIndices[page] > 0) {
            state.pageCursorIndices[page]--
        }
        if (input.isRepeated(UiAction.DOWN) && state.pageCursorIndices[page] < itemList.count - 1) {
            state.pageCursorIndices[page]++
        }
        if (state.pageCursorIndices[page] != prev) {
            ConvoyRules.clampPageCursor(
                itemList.count,
                state.pageCursorIndices,
                state.pageScrollRows,
                page,
            )
            populateConvoyRows()
            context.playSound(UiSound.CURSOR_MOVE_VERTICAL)
        }
        return ScreenTransition.None
    }

    private fun rebuildConvoyView() {
        itemList.rebuild(
            roster = roster,
            convoy = convoy,
            excludedUnit = unit,
            page = state.currentPage,
            includeUnits = false,
            includeConvoy = true,
            database = database,
            rules = rules,
        )
        ConvoyRules.clampPageCursor(
            itemList.count,
            state.pageCursorIndices,
            state.pageScrollRows,
            state.currentPage,
        )
        populateConvoyRows()
    }

    private fun refreshUnitView() {
        unitListView.clear()
        val inv = unit.inventory
        for (i in 0 until inv.count) {
            val stack = inv[i]
            val def = database.item(stack.itemId)
            val name = itemName(def?.nameTextId ?: 0, def?.id ?: "")
            unitListView.setRow(
                index = i,
                itemId = stack.itemId,
                name = name,
                uses = stack.uses,
                iconId = def?.iconId ?: -1,
                usable = rules.isItemUsable(unit, stack),
                selected = state.mode == SupplyMode.GIVE && state.unitSlotIndex == i,
            )
        }
    }

    private fun populateConvoyRows() {
        convoyListView.clear()
        val page = state.currentPage
        val topRow = state.pageScrollRows[page]
        val cursor = state.pageCursorIndices[page]
        for (row in 0 until ConvoyRules.DEFAULT_VISIBLE_ROWS) {
            val idx = topRow + row
            if (idx >= itemList.count) break
            val entry = itemList[idx]
            val def = database.item(entry.item.itemId)
            convoyListView.setRow(
                index = row,
                itemId = entry.item.itemId,
                name = itemName(def?.nameTextId ?: 0, def?.id ?: ""),
                uses = entry.item.uses,
                iconId = def?.iconId ?: -1,
                usable = rules.isItemUsable(unit, entry.item),
                selected = state.mode == SupplyMode.TAKE && cursor == idx,
            )
        }
    }

    private fun drawGiveTakeLabels(renderer: SceneRenderer) {
        val giveColor = if (!convoy.isFull && !unit.inventory.isEmpty) {
            TextColor.WHITE
        } else {
            TextColor.GRAY
        }
        val takeColor = if (!unit.inventory.isFull) TextColor.WHITE else TextColor.GRAY
        renderer.drawText(MENU_X, MENU_Y, giveLabel, giveColor)
        renderer.drawText(MENU_X, MENU_Y + ItemList.DEFAULT_ROW_HEIGHT_PX, takeLabel, takeColor)
    }

    private fun syncCursors(clock: Int) {
        when (state.mode) {
            SupplyMode.GIVE_TAKE_MENU -> {
                frozenCursor.hide()
                activeCursor.moveTo(
                    MENU_X,
                    MENU_Y + state.menuIndex * ItemList.DEFAULT_ROW_HEIGHT_PX,
                    clock,
                )
            }
            SupplyMode.GIVE -> {
                frozenCursor.showFrozen(MENU_X, MENU_Y)
                activeCursor.moveTo(
                    UNIT_LIST_X,
                    UNIT_LIST_Y + state.unitSlotIndex * ItemList.DEFAULT_ROW_HEIGHT_PX,
                    clock,
                )
            }
            SupplyMode.TAKE -> {
                frozenCursor.showFrozen(MENU_X, MENU_Y + ItemList.DEFAULT_ROW_HEIGHT_PX)
                val page = state.currentPage
                val visibleRow = (state.pageCursorIndices[page] - state.pageScrollRows[page])
                    .coerceIn(0, ConvoyRules.DEFAULT_VISIBLE_ROWS - 1)
                activeCursor.moveTo(
                    CONVOY_LIST_X,
                    CONVOY_LIST_Y + visibleRow * ItemList.DEFAULT_ROW_HEIGHT_PX,
                    clock,
                )
            }
        }
    }

    private fun resolveLabel(textId: Int, fallback: String): String {
        val resolved = textRepo?.messageOrNull(textId)
        return if (!resolved.isNullOrEmpty()) resolved else fallback
    }

    private fun itemName(nameTextId: Int, fallbackId: String): String =
        if (textRepo != null && nameTextId != 0) textRepo.message(nameTextId) else fallbackId

    /** Layout metrics matching `src/prep_itemsupply.c`. */
    public companion object {
        private const val MENU_X = 68
        private const val MENU_Y = 36
        private const val UNIT_LIST_X = 16
        private const val UNIT_LIST_Y = 72
        private const val CONVOY_LIST_X = 128
        private const val CONVOY_LIST_Y = 40
        private const val LIST_WIDTH_PX = 92
        private const val TEXT_ID_GIVE = 0x59E
        private const val TEXT_ID_TAKE = 0x59F
        private const val LABEL_GIVE = "Give"
        private const val LABEL_TAKE = "Take"
    }
}
