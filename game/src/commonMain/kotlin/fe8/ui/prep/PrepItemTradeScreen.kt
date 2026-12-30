package fe8.ui.prep

import fe8.data.GameDatabase
import fe8.data.TextRepo
import fe8.domain.GameUnit
import fe8.domain.prep.TradeLogic
import fe8.domain.prep.TradeOutcome
import fe8.domain.prep.TradePanel
import fe8.domain.prep.TradeRules
import fe8.domain.prep.TradeState
import fe8.ui.HandCursor
import fe8.ui.ItemList
import fe8.ui.PortraitFacing
import fe8.ui.PortraitView
import fe8.ui.SceneRenderer
import fe8.ui.Screen
import fe8.ui.ScreenTransition
import fe8.ui.UiAction
import fe8.ui.UiContext
import fe8.ui.UiInput
import fe8.ui.UiSound
import fe8.ui.UiWindow

/**
 * Modern two-unit preparations item trade screen built on `fe8.data`, `fe8.domain`, and `fe8.ui`.
 *
 * Replaces legacy `fe8.game.prep.PrepItemTrade` and its 30-method `*Hooks` interface with clean
 * [GameUnit] / [GameDatabase] / [UiWindow] / [PortraitView] / [ItemList] / [HandCursor] widgets
 * and **0 B/frame** steady-state updates and rendering.
 *
 * Also supports direct-touch row selection/swapping via [UiInput.pointerTapped].
 *
 * Spec: `src/prep_itemtrade.c`.
 */
public class PrepItemTradeScreen(
    /** Left-panel unit (`unitA`). */
    private val leftUnit: GameUnit,
    /** Right-panel unit (`unitB`). */
    private val rightUnit: GameUnit,
    /** Loaded game database for item icon and name metadata. */
    private val database: GameDatabase,
    /** Optional text repository resolving item `nameTextId` strings. */
    private val textRepo: TextRepo? = null,
    /** Moddable swap-validation and usability-coloring policy. */
    private val rules: TradeRules = TradeRules.VANILLA,
    /** Optional initial right-panel cursor slot (`-1` = auto). */
    private val initialRightSlot: Int = -1,
    /** Optional callback invoked when a swap fails [TradeRules.canSwap]. */
    private val onSwapRejected: (() -> Unit)? = null,
) : Screen {
    /** Mutable trade cursor and selection state. */
    public val state: TradeState = TradeState()

    private val leftWindow = UiWindow(
        tileX = LEFT_WINDOW_TILE_X,
        tileY = WINDOW_TILE_Y,
        widthTiles = WINDOW_WIDTH_TILES,
        heightTiles = WINDOW_HEIGHT_TILES,
    )
    private val rightWindow = UiWindow(
        tileX = RIGHT_WINDOW_TILE_X,
        tileY = WINDOW_TILE_Y,
        widthTiles = WINDOW_WIDTH_TILES,
        heightTiles = WINDOW_HEIGHT_TILES,
    )
    private val leftPortrait = PortraitView(
        slot = 0,
        centerX = LEFT_PORTRAIT_X,
        topY = PORTRAIT_Y,
        facing = PortraitFacing.LEFT,
        priority = 3,
    )
    private val rightPortrait = PortraitView(
        slot = 1,
        centerX = RIGHT_PORTRAIT_X,
        topY = PORTRAIT_Y,
        facing = PortraitFacing.RIGHT,
        priority = 3,
    )
    private val leftList = ItemList(
        xPx = LEFT_LIST_X,
        yPx = LIST_Y,
        widthPx = LIST_WIDTH_PX,
        maxRows = leftUnit.inventory.capacity,
    )
    private val rightList = ItemList(
        xPx = RIGHT_LIST_X,
        yPx = LIST_Y,
        widthPx = LIST_WIDTH_PX,
        maxRows = rightUnit.inventory.capacity,
    )
    private val activeCursor = HandCursor()
    private val frozenCursor = HandCursor()
    private var leftUnitName: String = ""
    private var rightUnitName: String = ""

    override fun onEnter(context: UiContext) {
        TradeLogic.reset(state, leftUnit, rightUnit, initialRightSlot)
        leftUnitName = unitNameFor(leftUnit)
        rightUnitName = unitNameFor(rightUnit)
        leftPortrait.show(portraitIdFor(leftUnit), PortraitFacing.LEFT)
        rightPortrait.show(portraitIdFor(rightUnit), PortraitFacing.RIGHT)
        refreshItemLists()
        syncCursors(context.clock)
    }

    override fun onExit(context: UiContext) {
        leftPortrait.hide()
        rightPortrait.hide()
        activeCursor.hide()
        frozenCursor.hide()
    }

    override fun update(input: UiInput, context: UiContext): ScreenTransition {
        if (input.pointerTapped) {
            val tapped = handlePointerTap(input.pointerX, input.pointerY, context)
            if (tapped != null) return tapped
        }

        if (input.isPressed(UiAction.INFO)) {
            TradeLogic.toggleHelpBox(state)
            syncCursors(context.clock)
            return ScreenTransition.None
        }

        if (state.helpBoxOpen) {
            if (input.isPressed(UiAction.CANCEL)) {
                TradeLogic.cancel(state)
                context.playSound(UiSound.CANCEL)
                syncCursors(context.clock)
                return ScreenTransition.None
            }
        } else {
            if (input.isPressed(UiAction.CONFIRM)) {
                val outcome = TradeLogic.confirm(state, rules)
                handleOutcome(outcome, context)
                syncCursors(context.clock)
                return ScreenTransition.None
            }

            if (input.isPressed(UiAction.CANCEL)) {
                val outcome = TradeLogic.cancel(state)
                handleOutcome(outcome, context)
                syncCursors(context.clock)
                return if (outcome == TradeOutcome.EXIT) {
                    ScreenTransition.Pop
                } else {
                    ScreenTransition.None
                }
            }
        }

        val moved = when {
            input.isRepeated(UiAction.LEFT) -> TradeLogic.moveLeft(state)
            input.isRepeated(UiAction.RIGHT) -> TradeLogic.moveRight(state)
            input.isRepeated(UiAction.UP) ->
                TradeLogic.moveUp(state, input.isPressed(UiAction.UP))
            input.isRepeated(UiAction.DOWN) ->
                TradeLogic.moveDown(state, input.isPressed(UiAction.DOWN))
            else -> TradeOutcome.NONE
        }
        if (moved != TradeOutcome.NONE) {
            handleOutcome(moved, context)
            syncSelectionHighlights()
        }
        syncCursors(context.clock)
        return ScreenTransition.None
    }

    override fun render(renderer: SceneRenderer, context: UiContext) {
        leftPortrait.draw(renderer)
        rightPortrait.draw(renderer)
        leftWindow.draw(renderer, context.windowColor)
        rightWindow.draw(renderer, context.windowColor)
        drawUnitNames(renderer)
        leftList.draw(renderer)
        rightList.draw(renderer)
        frozenCursor.draw(renderer, context.clock)
        activeCursor.draw(renderer, context.clock)
    }

    private fun drawUnitNames(renderer: SceneRenderer) {
        if (leftUnitName.isNotEmpty()) {
            val leftNameX = (NAME_BANNER_WIDTH_PX - renderer.measureTextWidth(leftUnitName)) / 2
            renderer.drawText(leftNameX, NAME_BANNER_Y_PX, leftUnitName)
        }
        if (rightUnitName.isNotEmpty()) {
            val rightNameX =
                RIGHT_NAME_BANNER_X_PX +
                    (NAME_BANNER_WIDTH_PX - renderer.measureTextWidth(rightUnitName)) / 2
            renderer.drawText(rightNameX, NAME_BANNER_Y_PX, rightUnitName)
        }
    }

    private fun handlePointerTap(px: Int, py: Int, context: UiContext): ScreenTransition? {
        if (state.helpBoxOpen) return null
        val allowEmptyLeft = state.hasSelection && state.selectedPanel == TradePanel.RIGHT
        val allowEmptyRight = state.hasSelection && state.selectedPanel == TradePanel.LEFT
        val leftHit = leftList.hitTestRow(px, py, allowEmptySlot = allowEmptyLeft)
        val rightHit = rightList.hitTestRow(px, py, allowEmptySlot = allowEmptyRight)
        when {
            leftHit >= 0 -> {
                state.cursorPanel = TradePanel.LEFT
                state.cursorSlot = leftHit
            }
            rightHit >= 0 -> {
                state.cursorPanel = TradePanel.RIGHT
                state.cursorSlot = rightHit
            }
            else -> return null
        }
        val outcome = TradeLogic.confirm(state, rules)
        handleOutcome(outcome, context)
        syncSelectionHighlights()
        syncCursors(context.clock)
        return ScreenTransition.None
    }

    private fun handleOutcome(outcome: TradeOutcome, context: UiContext) {
        when (outcome) {
            TradeOutcome.MOVED_VERTICAL -> context.playSound(UiSound.CURSOR_MOVE_VERTICAL)
            TradeOutcome.MOVED_HORIZONTAL -> context.playSound(UiSound.CURSOR_MOVE_HORIZONTAL)
            TradeOutcome.SELECTED -> {
                context.playSound(UiSound.CONFIRM)
                syncSelectionHighlights()
            }
            TradeOutcome.SWAPPED -> {
                context.playSound(UiSound.CONFIRM)
                refreshItemLists()
            }
            TradeOutcome.SWAP_REJECTED -> {
                context.playSound(UiSound.ERROR)
                onSwapRejected?.invoke()
            }
            TradeOutcome.SELECTION_CANCELLED -> {
                context.playSound(UiSound.CANCEL)
                syncSelectionHighlights()
            }
            TradeOutcome.EXIT -> context.playSound(UiSound.CANCEL)
            TradeOutcome.HELP_OPENED,
            TradeOutcome.HELP_CLOSED,
            TradeOutcome.NONE,
            -> Unit
        }
    }

    private fun refreshItemLists() {
        populateList(leftList, leftUnit, TradePanel.LEFT)
        populateList(rightList, rightUnit, TradePanel.RIGHT)
        syncSelectionHighlights()
    }

    private fun populateList(list: ItemList, unit: GameUnit, panel: TradePanel) {
        list.clear()
        val inv = unit.inventory
        for (i in 0 until inv.count) {
            val stack = inv[i]
            val def = database.item(stack.itemId)
            val name = when {
                def != null && textRepo != null -> textRepo.message(def.nameTextId)
                def != null -> def.id
                else -> ""
            }
            list.setRow(
                index = i,
                itemId = stack.itemId,
                name = name,
                uses = stack.uses,
                iconId = def?.iconId ?: -1,
                usable = rules.isItemUsable(unit, stack),
                selected = state.cursorPanel == panel && state.cursorSlot == i,
            )
        }
    }

    private fun syncSelectionHighlights() {
        val leftSelected = if (state.cursorPanel == TradePanel.LEFT) state.cursorSlot else -1
        val rightSelected = if (state.cursorPanel == TradePanel.RIGHT) state.cursorSlot else -1
        leftList.setSelectedIndex(leftSelected)
        rightList.setSelectedIndex(rightSelected)
    }

    private fun syncCursors(clock: Int) {
        val curX = panelCursorX(state.cursorPanel)
        val curY = LIST_Y + state.cursorSlot * ItemList.DEFAULT_ROW_HEIGHT_PX
        activeCursor.moveTo(curX, curY, clock)

        val selPanel = state.selectedPanel
        if (selPanel != null && state.selectedSlot != TradeState.NO_SLOT) {
            val selX = panelCursorX(selPanel)
            val selY = LIST_Y + state.selectedSlot * ItemList.DEFAULT_ROW_HEIGHT_PX
            frozenCursor.showFrozen(selX, selY)
        } else {
            frozenCursor.hide()
        }
    }

    private fun panelCursorX(panel: TradePanel): Int =
        if (panel == TradePanel.LEFT) LEFT_LIST_X else RIGHT_LIST_X

    private fun portraitIdFor(unit: GameUnit): Int =
        database.character(unit.characterId)?.portraitId ?: 0

    private fun unitNameFor(unit: GameUnit): String {
        val def = database.character(unit.characterId) ?: return ""
        return if (textRepo != null) textRepo.message(def.nameTextId) else def.id
    }

    /** Vanilla FE8 trade screen layout metrics matching `src/prep_itemtrade.c`. */
    public companion object {
        private const val NAME_BANNER_WIDTH_PX = 48
        private const val NAME_BANNER_Y_PX = 0
        private const val RIGHT_NAME_BANNER_X_PX = 192

        private const val WINDOW_TILE_Y = 8
        private const val WINDOW_WIDTH_TILES = 14
        private const val WINDOW_HEIGHT_TILES = 12
        private const val LEFT_WINDOW_TILE_X = 1
        private const val RIGHT_WINDOW_TILE_X = 15

        private const val LEFT_PORTRAIT_X = 64
        private const val RIGHT_PORTRAIT_X = 174
        private const val PORTRAIT_Y = -4

        private const val LEFT_LIST_X = 16
        private const val RIGHT_LIST_X = 128
        private const val LIST_Y = 72
        private const val LIST_WIDTH_PX = 92
    }
}
