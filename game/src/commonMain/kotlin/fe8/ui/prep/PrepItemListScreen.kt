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
import fe8.domain.prep.PrepItemEntry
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

/**
 * Mutable, zero-allocation state for [PrepItemListScreen].
 *
 * Spec: `include/prepscreen.h` (`struct PrepItemListProc`).
 */
public class PrepItemListState {
    /** Active category tab (`0..8`). */
    public var currentPage: Int = 0

    /** Saved cursor index within each category tab. */
    public val pageCursorIndices: IntArray = IntArray(PrepItemCategory.COUNT)

    /** Saved top visible row offset within each category tab. */
    public val pageScrollRows: IntArray = IntArray(PrepItemCategory.COUNT)

    /** Whether the item help box is currently open. */
    public var helpBoxOpen: Boolean = false

    /** Character ID of the currently hovered item's owner (`0` = convoy). */
    public var currentOwnerCharacterId: Int = 0

    /** Unit ID of the currently hovered item's owner (`0` = convoy). */
    public var currentOwnerUnitId: Int = 0

    /** Resets all tab cursors and scroll offsets. */
    public fun reset() {
        currentPage = 0
        pageCursorIndices.fill(0)
        pageScrollRows.fill(0)
        helpBoxOpen = false
        currentOwnerCharacterId = 0
        currentOwnerUnitId = 0
    }
}

/**
 * Modern Battle Preparations Item List screen browsing all items owned by the convoy and blue
 * units (excluding the currently active unit), grouped by the nine weapon/item category tabs.
 *
 * Spec: `src/prep_itemlist.c`.
 */
public class PrepItemListScreen(
    /** Active unit receiving items (excluded from the browsed owner list). */
    private val activeUnit: GameUnit,
    /** Live unit roster. */
    private val roster: UnitRoster,
    /** Live party convoy storage. */
    private val convoy: Convoy,
    /** Loaded game database for item/character names, icons, and categories. */
    private val database: GameDatabase,
    /** Optional text repository resolving `nameTextId` strings. */
    private val textRepo: TextRepo? = null,
    /** Moddable convoy filter and category ruleset. */
    private val rules: ConvoyFilterRules = ConvoyFilterRules.VANILLA,
    /** Optional pre-allocated item list buffer. */
    public val itemList: ConvoyItemList = ConvoyItemList(),
    /** Optional callback invoked when the player confirms a convoy-owned entry. */
    private val onSelectConvoyItem: ((PrepItemEntry) -> Unit)? = null,
    /** Optional callback invoked when the player confirms a unit-owned entry. */
    private val onSelectUnitItem: ((PrepItemEntry) -> Unit)? = null,
) : Screen {
    /** Mutable browse state. */
    public val state: PrepItemListState = PrepItemListState()

    private val ownerWindow = UiWindow(tileX = 1, tileY = 4, widthTiles = 13, heightTiles = 4)
    private val listWindow = UiWindow(tileX = 15, tileY = 4, widthTiles = 14, heightTiles = 16)
    private val listView = ItemList(
        xPx = LIST_X,
        yPx = LIST_Y,
        widthPx = LIST_WIDTH_PX,
        maxRows = ConvoyRules.DEFAULT_VISIBLE_ROWS,
    )
    private val activeCursor = HandCursor()
    private var supplyLabel: String = OWNER_SUPPLY
    private var currentOwnerName: String = OWNER_SUPPLY

    override fun onEnter(context: UiContext) {
        state.reset()
        supplyLabel = resolveLabel(TEXT_ID_SUPPLY, OWNER_SUPPLY)
        rebuildPage()
        syncCursor(context.clock)
    }

    override fun onExit(context: UiContext) {
        activeCursor.hide()
    }

    override fun update(input: UiInput, context: UiContext): ScreenTransition {
        if (state.helpBoxOpen) {
            if (input.isPressed(UiAction.INFO) || input.isPressed(UiAction.CANCEL)) {
                state.helpBoxOpen = false
                context.playSound(UiSound.CANCEL)
            }
            syncCursor(context.clock)
            return ScreenTransition.None
        }
        if (input.isPressed(UiAction.INFO)) {
            if (itemList.count > 0) {
                state.helpBoxOpen = true
            } else {
                context.playSound(UiSound.ERROR)
            }
            syncCursor(context.clock)
            return ScreenTransition.None
        }
        if (input.isPressed(UiAction.CONFIRM)) {
            if (itemList.count == 0) {
                context.playSound(UiSound.ERROR)
                return ScreenTransition.None
            }
            val entry = itemList[state.pageCursorIndices[state.currentPage]]
            context.playSound(UiSound.CONFIRM)
            if (entry.ownerCharacterId == 0) {
                onSelectConvoyItem?.invoke(entry)
            } else {
                onSelectUnitItem?.invoke(entry)
            }
            return ScreenTransition.None
        }
        if (input.isPressed(UiAction.CANCEL)) {
            context.playSound(UiSound.CANCEL)
            return ScreenTransition.Pop
        }
        if (input.isRepeated(UiAction.LEFT)) {
            state.currentPage = if (state.currentPage == 0) {
                PrepItemCategory.COUNT - 1
            } else {
                state.currentPage - 1
            }
            rebuildPage()
            context.playSound(UiSound.CURSOR_MOVE_HORIZONTAL)
            syncCursor(context.clock)
            return ScreenTransition.None
        }
        if (input.isRepeated(UiAction.RIGHT)) {
            state.currentPage = if (state.currentPage == PrepItemCategory.COUNT - 1) {
                0
            } else {
                state.currentPage + 1
            }
            rebuildPage()
            context.playSound(UiSound.CURSOR_MOVE_HORIZONTAL)
            syncCursor(context.clock)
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
            populateRows()
            syncOwner()
            context.playSound(UiSound.CURSOR_MOVE_VERTICAL)
        }
        syncCursor(context.clock)
        return ScreenTransition.None
    }

    override fun render(renderer: SceneRenderer, context: UiContext) {
        ownerWindow.draw(renderer, context.windowColor)
        listWindow.draw(renderer, context.windowColor)
        renderer.drawText(OWNER_TEXT_X, OWNER_TEXT_Y, currentOwnerName, TextColor.WHITE)
        listView.draw(renderer)
        activeCursor.draw(renderer, context.clock)
    }

    private fun rebuildPage() {
        itemList.rebuild(
            roster = roster,
            convoy = convoy,
            excludedUnit = activeUnit,
            page = state.currentPage,
            includeUnits = true,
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
        populateRows()
        syncOwner()
    }

    private fun populateRows() {
        listView.clear()
        val page = state.currentPage
        val topRow = state.pageScrollRows[page]
        val cursor = state.pageCursorIndices[page]
        for (row in 0 until ConvoyRules.DEFAULT_VISIBLE_ROWS) {
            val idx = topRow + row
            if (idx >= itemList.count) break
            val entry = itemList[idx]
            val def = database.item(entry.item.itemId)
            listView.setRow(
                index = row,
                itemId = entry.item.itemId,
                name = resolveName(def?.nameTextId ?: 0, def?.id ?: ""),
                uses = entry.item.uses,
                iconId = def?.iconId ?: -1,
                usable = rules.isItemUsable(activeUnit, entry.item),
                selected = cursor == idx,
            )
        }
    }

    private fun syncOwner() {
        if (itemList.count == 0) {
            state.currentOwnerCharacterId = 0
            state.currentOwnerUnitId = 0
            currentOwnerName = ""
            return
        }
        val entry = itemList[state.pageCursorIndices[state.currentPage]]
        state.currentOwnerCharacterId = entry.ownerCharacterId
        state.currentOwnerUnitId = entry.ownerUnitId
        currentOwnerName = if (entry.ownerCharacterId == 0) {
            supplyLabel
        } else {
            val charDef = database.character(entry.ownerCharacterId)
            resolveName(charDef?.nameTextId ?: 0, charDef?.id ?: "")
        }
    }

    private fun syncCursor(clock: Int) {
        if (itemList.count == 0) {
            activeCursor.hide()
            return
        }
        val page = state.currentPage
        val visibleRow = (state.pageCursorIndices[page] - state.pageScrollRows[page])
            .coerceIn(0, ConvoyRules.DEFAULT_VISIBLE_ROWS - 1)
        activeCursor.moveTo(
            LIST_X,
            LIST_Y + visibleRow * ItemList.DEFAULT_ROW_HEIGHT_PX,
            clock,
        )
    }

    private fun resolveLabel(textId: Int, fallback: String): String {
        val resolved = textRepo?.messageOrNull(textId)
        return if (!resolved.isNullOrEmpty()) resolved else fallback
    }

    private fun resolveName(nameTextId: Int, fallbackId: String): String =
        if (textRepo != null && nameTextId != 0) textRepo.message(nameTextId) else fallbackId

    /** Layout metrics matching `src/prep_itemlist.c`. */
    public companion object {
        private const val OWNER_TEXT_X = 16
        private const val OWNER_TEXT_Y = 40
        private const val LIST_X = 128
        private const val LIST_Y = 40
        private const val LIST_WIDTH_PX = 92
        private const val TEXT_ID_SUPPLY = 0x598
        private const val OWNER_SUPPLY = "Supply"
    }
}
