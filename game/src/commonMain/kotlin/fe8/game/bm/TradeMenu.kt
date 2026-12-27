package fe8.game.bm

/**
 * Dual-column Trade menu (`src/bmmenu.c`, `src/bmtrade.c`, `C14-trade-p1`).
 */
public class TradeMenu(
    private val units: UnitTable,
    private val active: ActiveUnit,
    private val bmSt: BmSt = BmSt(),
) {
    /** Active trade menu state (`struct TradeMenuProc`). */
    public val unitIds: IntArray = IntArray(2)
    public val hasItem: Array<BooleanArray> = Array(2) { BooleanArray(UNIT_ITEM_COUNT + 1) }
    public var hasTraded: Boolean = false
    public var hoverColumn: Int = POS_L
    public var hoverRow: Int = 0
    public var selectedColumn: Int = POS_L
    public var selectedRow: Int = 0
    public var tradeTutorialState: Int = 0
    public var forcedInitialHover: Int = 0
    public var highlightColumn: Int = POS_INVALID
    public var highlightRow: Int = 0
    public var extraCell: Boolean = false
    public var extraColumn: Int = 0
    public var extraRow: Int = 0

    /** Hooks to external UI/proc/target subsystems outside `TradeMenu`. */
    public class Hooks {
        public var clearBg0Bg1: () -> Unit = {}
        public var makeTradeTargetList: (unitId: Int) -> Unit = {}
        public var newTargetSelection: (selectInfoAddr: Int) -> Unit = {}
        public var startSubtitleHelp: (textId: Int) -> Unit = {}
        public var changeActiveUnitFacing: (tx: Int, ty: Int) -> Unit = { _, _ -> }
        public var drawUnitInfoWindow: (unitId: Int) -> Unit = {}
        public var closeItemSubMenu: () -> Unit = {}
        public var endFaceById: (slot: Int) -> Unit = {}
        public var startTradeMenuProc: (procScrAddr: Int) -> Int = { 0 }
        public var checkTradeTutorial: () -> Boolean = { false }
        public var drawUiFrame2: (x: Int, y: Int, w: Int, h: Int, style: Int) -> Unit =
            { _, _, _, _, _ -> }
        public var resetTextFont: () -> Unit = {}
        public var resetIconGraphics: () -> Unit = {}
        public var loadIconPalettes: (palId: Int) -> Unit = {}
        public var startFace: (slot: Int, fid: Int, x: Int, y: Int, disp: Int) -> Unit =
            { _, _, _, _, _ -> }
        public var getUnitPortraitId: (unitId: Int) -> Int = { 0 }
        public var initItemText: () -> Unit = {}
        public var refreshItemText: () -> Unit = {}
        public var enableBg0Bg1Sync: () -> Unit = {}
        public var getUnitItemCount: (unitId: Int) -> Int = { 0 }
        public var clearUiItemHover: (x: Int, y: Int, w: Int) -> Unit = { _, _, _ -> }
        public var drawUiItemHover: (x: Int, y: Int, w: Int) -> Unit = { _, _, _ -> }
        public var initTextDb: (col: Int, row: Int, width: Int) -> Unit = { _, _, _ -> }
        public var clearBg0Rows: (y: Int, rows: Int) -> Unit = { _, _ -> }
        public var clearText: (col: Int, row: Int) -> Unit = { _, _ -> }
        public var isItemDisplayUsable: (unitId: Int, item: Int) -> Boolean = { _, _ -> true }
        public var drawItemMenuLine: (
            col: Int,
            row: Int,
            item: Int,
            usable: Boolean,
            xTile: Int,
            yTile: Int,
        ) -> Unit = { _, _, _, _, _, _ -> }
        public var enableBg0Sync: () -> Unit = {}
        public var playSfx: (songId: Int) -> Unit = {}
        public var unitRemoveInvalidItems: (unitId: Int) -> Unit = {}
        public var displayUiHand: (x: Int, y: Int) -> Unit = { _, _ -> }
        public var displayFrozenUiHand: (x: Int, y: Int) -> Unit = { _, _ -> }
        public var procGoto: (label: Int) -> Unit = {}
        public var procBreak: () -> Unit = {}
        public var startHelpBox: (x: Int, y: Int, item: Int) -> Unit = { _, _, _ -> }
        public var endHelpBox: () -> Unit = {}
    }

    /** Replaceable hooks for subsystems outside this file. */
    public val hooks: Hooks = Hooks()

    /**
     * Ported from src/bmmenu.c: TradeCommandEffect
     *
     * Clears BG0/BG1, builds `MakeTradeTargetList(gActiveUnit)`, starts target selection
     * `gSelectInfo_Trade (0x0859D2F8)`, and returns `0x07`.
     */
    public fun tradeCommandEffect(): Int {
        hooks.clearBg0Bg1()
        hooks.makeTradeTargetList(active.unitId)
        hooks.newTargetSelection(G_SELECT_INFO_TRADE)
        return UnitItemMenu.MENU_ACT_SKIPCURSOR or
            UnitItemMenu.MENU_ACT_END or
            UnitItemMenu.MENU_ACT_SND6A
    }

    /**
     * Ported from src/bmmenu.c: TradeTargetSelection_OnInit
     *
     * Starts the trade subtitle help prompt (`0x874`).
     */
    public fun tradeTargetSelectionOnInit() {
        hooks.startSubtitleHelp(MSG_TRADE_SUBTITLE_HELP)
    }

    /**
     * Ported from src/bmmenu.c: TradeSelection_OnChange
     *
     * Faces the active unit toward target ([targetX], [targetY]) and updates the info window.
     */
    public fun tradeSelectionOnChange(targetUnitId: Int, targetX: Int, targetY: Int): Int {
        hooks.changeActiveUnitFacing(targetX, targetY)
        hooks.drawUnitInfoWindow(targetUnitId)
        return 0
    }

    /**
     * Ported from src/bmmenu.c: TradeSelection_OnSelect
     *
     * Sets `gActionData.unitActionType = UNIT_ACTION_TRADED_1D (0x1D)`, starts the trade menu
     * between the active unit and [targetUnitId], and returns `0x17`.
     */
    public fun tradeSelectionOnSelect(targetUnitId: Int): Int {
        active.action.unitActionType = UNIT_ACTION_TRADED_1D
        startTradeMenu(active.unitId, targetUnitId)
        return UnitItemMenu.MENU_ACT_SKIPCURSOR or
            UnitItemMenu.MENU_ACT_END or
            UnitItemMenu.MENU_ACT_SND6A or
            UnitItemMenu.MENU_ACT_CLEAR
    }

    /**
     * Ported from src/bmmenu.c: ItemSubMenu_TradeItem
     *
     * Saves the hovered item slot to `gBmSt.unk3F`, closes the item submenu/face, and delegates
     * to [tradeCommandEffect].
     */
    public fun itemSubMenuTradeItem(): Int {
        bmSt.unk3F = active.action.itemSlotIndex
        hooks.closeItemSubMenu()
        hooks.endFaceById(0)
        tradeCommandEffect()
        return 1
    }

    /**
     * Partially ported from src/bmtrade.c: StartTradeMenu
     * (unexercised: Easy-mode trade tutorial lock path gated by `checkTradeTutorial`).
     */
    public fun startTradeMenu(lUnitId: Int, rUnitId: Int): Int {
        val procId = hooks.startTradeMenuProc(PROC_SCR_TRADE_MENU)
        unitIds[POS_L] = lUnitId
        unitIds[POS_R] = rUnitId
        hasTraded = false
        hoverColumn = if (hooks.getUnitItemCount(lUnitId) == 0) POS_R else POS_L
        hoverRow = 0
        tradeTutorialState = if (hooks.checkTradeTutorial()) 1 else 0
        return procId
    }

    /**
     * Ported from src/bmtrade.c: TradeMenu_InitUnitNameDisplay
     *
     * Starts both unit portraits at their trade-menu screen coordinates.
     */
    public fun tradeMenuInitUnitNameDisplay() {
        hooks.startFace(0, hooks.getUnitPortraitId(unitIds[POS_L]), L_FACE_X, FACE_Y, L_FACE_DISP)
        hooks.startFace(1, hooks.getUnitPortraitId(unitIds[POS_R]), R_FACE_X, FACE_Y, R_FACE_DISP)
    }

    /**
     * Ported from src/bmtrade.c: TradeMenu_InitItemDisplay
     *
     * Draws both 14x12 item panel frames, resets font/icons, loads icon palette 4, initializes
     * item texts, refreshes rows, and syncs BG0/BG1.
     */
    public fun tradeMenuInitItemDisplay() {
        hooks.drawUiFrame2(1, 8, 14, 12, 0)
        hooks.drawUiFrame2(15, 8, 14, 12, 0)
        hooks.resetTextFont()
        hooks.resetIconGraphics()
        hooks.loadIconPalettes(4)
        hooks.initItemText()
        hooks.refreshItemText()
        hooks.enableBg0Bg1Sync()
    }

    /**
     * Ported from src/bmtrade.c: TradeMenu_HighlightUpdater_OnInit
     */
    public fun tradeMenuHighlightUpdaterOnInit() {
        highlightColumn = POS_INVALID
    }

    /**
     * Ported from src/bmtrade.c: TradeMenu_HighlightUpdater_OnLoop
     *
     * Clears the previous hover bar (if valid) and draws the new one when the cursor moves.
     */
    public fun tradeMenuHighlightUpdaterOnLoop() {
        if (highlightColumn == hoverColumn && highlightRow == hoverRow) return
        if (highlightColumn != POS_INVALID) {
            hooks.clearUiItemHover(tileX(highlightColumn), tileY(highlightRow), HOVER_WIDTH)
        }
        hooks.drawUiItemHover(tileX(hoverColumn), tileY(hoverRow), HOVER_WIDTH)
        highlightColumn = hoverColumn
        highlightRow = hoverRow
    }

    /**
     * Ported from src/bmtrade.c: TradeMenu_GetAdjustedRow
     *
     * Walks upward from [row] in column [col] until an occupied cell is found (or returns -1).
     */
    public fun tradeMenuGetAdjustedRow(col: Int, row: Int): Int {
        var r = row
        while (r >= 0 && !hasItem[col][r]) {
            r--
        }
        return r
    }

    /**
     * Ported from src/bmtrade.c: TradeMenu_InitItemText
     */
    public fun tradeMenuInitItemText() {
        for (col in 0 until 2) {
            for (row in 0 until UNIT_ITEM_COUNT) {
                hooks.initTextDb(col, row, ITEM_PANEL_WIDTH)
            }
        }
    }

    /**
     * Ported from src/bmtrade.c: TradeMenu_RefreshItemText
     */
    public fun tradeMenuRefreshItemText() {
        hooks.clearBg0Rows(9, 11)
        for (col in 0 until 2) {
            val uid = unitIds[col]
            for (row in 0 until UNIT_ITEM_COUNT) {
                val item = units.item(uid, row)
                hooks.clearText(col, row)
                if (item != 0) {
                    hooks.drawItemMenuLine(
                        col,
                        row,
                        item,
                        hooks.isItemDisplayUsable(uid, item),
                        colBaseX(col) + 1,
                        8 + row * 2 + 1,
                    )
                }
            }
        }
        hooks.enableBg0Sync()
    }

    /**
     * Ported from src/bmtrade.c: TradeMenu_RefreshSelectableCells
     */
    public fun tradeMenuRefreshSelectableCells() {
        for (col in 0 until 2) {
            val uid = unitIds[col]
            for (row in 0 until UNIT_ITEM_COUNT) {
                hasItem[col][row] = units.item(uid, row) != 0
            }
        }
        hasItem[POS_L][UNIT_ITEM_COUNT] = false
        hasItem[POS_R][UNIT_ITEM_COUNT] = false
    }

    /**
     * Ported from src/bmtrade.c: TradeMenu_UpdateSelection
     *
     * Handles DPAD left/right/up/down navigation across the two 5-row columns.
     */
    public fun tradeMenuUpdateSelection(repeatedKeys: Int): Boolean {
        var changed = false
        if ((repeatedKeys and KEY_LEFT) != 0 && hoverColumn == POS_R) {
            val adj = tradeMenuGetAdjustedRow(POS_L, hoverRow)
            if (adj >= 0) {
                hoverColumn = POS_L
                hoverRow = adj
                changed = true
                hooks.playSfx(SONG_CURSOR_LR)
            }
        }
        if ((repeatedKeys and KEY_RIGHT) != 0 && hoverColumn == POS_L) {
            val adj = tradeMenuGetAdjustedRow(POS_R, hoverRow)
            if (adj >= 0) {
                hoverColumn = POS_R
                hoverRow = adj
                changed = true
                hooks.playSfx(SONG_CURSOR_LR)
            }
        }
        if ((repeatedKeys and KEY_UP) != 0) {
            if (hoverRow > 0) {
                hoverRow--
                changed = true
                hooks.playSfx(SONG_CURSOR_UD)
            }
        }
        if ((repeatedKeys and KEY_DOWN) != 0) {
            if (hoverRow + 1 < UNIT_ITEM_COUNT && hasItem[hoverColumn][hoverRow + 1]) {
                hoverRow++
                changed = true
                hooks.playSfx(SONG_CURSOR_UD)
            }
        }
        return changed
    }

    /**
     * Ported from src/bmtrade.c: TradeMenu_LoadForcedInitialHover
     *
     * Reads `gBmSt.unk3F` into `hoverRow` (when non-zero / valid) and resets `unk3F`.
     */
    public fun tradeMenuLoadForcedInitialHover() {
        val forced = bmSt.unk3F
        if (forced != 0) {
            hoverColumn = POS_L
            hoverRow = forced
            forcedInitialHover = forced
            bmSt.unk3F = 0
        }
    }

    /**
     * Ported from src/bmtrade.c: TradeMenu_ApplyItemSwap
     *
     * Swaps the hovered and selected item slots, sets `hasTraded = true` and
     * `gActionData.unitActionType = UNIT_ACTION_TRADED (0x1B)`, compacts both inventories via
     * `UnitRemoveInvalidItems`, and refreshes item text.
     */
    public fun tradeMenuApplyItemSwap() {
        val unitA = unitIds[hoverColumn]
        val unitB = unitIds[selectedColumn]
        val offA = units.unitOffset(unitA) + UnitLoader.OFF_ITEMS + hoverRow * 2
        val offB = units.unitOffset(unitB) + UnitLoader.OFF_ITEMS + selectedRow * 2
        val b = units.bytes
        val loA = b[offA]
        val hiA = b[offA + 1]
        b[offA] = b[offB]
        b[offA + 1] = b[offB + 1]
        b[offB] = loA
        b[offB + 1] = hiA
        hasTraded = true
        active.action.unitActionType = UNIT_ACTION_TRADED
        hooks.unitRemoveInvalidItems(unitIds[POS_L])
        hooks.unitRemoveInvalidItems(unitIds[POS_R])
        compactUnitItems(unitIds[POS_L])
        compactUnitItems(unitIds[POS_R])
        tradeMenuRefreshItemText()
    }

    /**
     * Ported from src/bmtrade.c: TradeMenu_OnInitUnselected
     */
    public fun tradeMenuOnInitUnselected() {
        tradeMenuRefreshSelectableCells()
        extraCell = false
    }

    /**
     * Ported from src/bmtrade.c: TradeMenu_OnLoopUnselected
     */
    public fun tradeMenuOnLoopUnselected(newKeys: Int, repeatedKeys: Int) {
        tradeMenuUpdateSelection(repeatedKeys)
        hooks.displayUiHand(tileX(hoverColumn) * 8, tileY(hoverRow) * 8)
        when {
            (newKeys and KEY_A) != 0 -> {
                hooks.procGoto(L_TRADEMENU_SELECTED)
                hooks.playSfx(SONG_SYS_SELECT)
            }
            (newKeys and KEY_B) != 0 -> {
                hooks.procGoto(L_TRADEMENU_END)
                hooks.playSfx(SONG_SYS_CANCEL)
            }
            (newKeys and KEY_R) != 0 -> {
                tradeMenuHelpBoxOnInit()
            }
        }
    }

    /**
     * Ported from src/bmtrade.c: TradeMenu_OnInitSelected
     */
    public fun tradeMenuOnInitSelected() {
        selectedColumn = hoverColumn
        selectedRow = hoverRow
        hoverColumn = hoverColumn xor 1
        val lastRow = tradeMenuGetAdjustedRow(hoverColumn, UNIT_ITEM_COUNT - 1)
        if (lastRow != UNIT_ITEM_COUNT - 1) {
            hoverRow = lastRow + 1
            hasItem[hoverColumn][hoverRow] = true
            extraCell = true
            extraColumn = hoverColumn
            extraRow = hoverRow
        } else if (hoverRow > lastRow) {
            hoverRow = lastRow
        }
    }

    /**
     * Ported from src/bmtrade.c: TradeMenu_OnLoopSelected
     */
    public fun tradeMenuOnLoopSelected(newKeys: Int, repeatedKeys: Int) {
        tradeMenuUpdateSelection(repeatedKeys)
        hooks.displayUiHand(tileX(hoverColumn) * 8, tileY(hoverRow) * 8)
        hooks.displayFrozenUiHand(tileX(selectedColumn) * 8, tileY(selectedRow) * 8)
        when {
            (newKeys and KEY_A) != 0 -> {
                tradeMenuApplyItemSwap()
                hooks.playSfx(SONG_SYS_SELECT)
                hooks.procBreak()
            }
            (newKeys and KEY_B) != 0 -> {
                hooks.playSfx(SONG_SYS_CANCEL)
                hooks.procBreak()
            }
            (newKeys and KEY_R) != 0 -> {
                tradeMenuHelpBoxOnInit()
            }
        }
    }

    /**
     * Ported from src/bmtrade.c: TradeMenu_OnEndSelected
     */
    public fun tradeMenuOnEndSelected() {
        hoverColumn = selectedColumn
        hoverRow = selectedRow
        tradeMenuRefreshSelectableCells()
        if (!hasItem[hoverColumn][0]) {
            hoverColumn = hoverColumn xor 1
        }
        hoverRow = tradeMenuGetAdjustedRow(hoverColumn, hoverRow)
    }

    /**
     * Ported from src/bmtrade.c: TradeMenu_ClearDisplay
     */
    public fun tradeMenuClearDisplay() {
        hooks.endFaceById(0)
        hooks.endFaceById(1)
    }

    /**
     * Ported from src/bmtrade.c: TradeMenu_HelpBox_OnInit
     */
    public fun tradeMenuHelpBoxOnInit() {
        val item = units.item(unitIds[hoverColumn], hoverRow)
        if (item == 0) {
            hooks.endHelpBox()
            return
        }
        hooks.startHelpBox(tileX(hoverColumn) * 8, tileY(hoverRow) * 8, item)
    }

    private fun compactUnitItems(unitId: Int) {
        val base = units.unitOffset(unitId) + UnitLoader.OFF_ITEMS
        val b = units.bytes
        var write = 0
        for (read in 0 until UNIT_ITEM_COUNT) {
            val lo = b[base + read * 2]
            val hi = b[base + read * 2 + 1]
            if (lo.toInt() != 0 || hi.toInt() != 0) {
                b[base + write * 2] = lo
                b[base + write * 2 + 1] = hi
                write++
            }
        }
        while (write < UNIT_ITEM_COUNT) {
            b[base + write * 2] = 0
            b[base + write * 2 + 1] = 0
            write++
        }
    }

    private fun colBaseX(col: Int): Int = if (col == POS_L) 1 else 15
    private fun tileX(col: Int): Int = if (col == POS_L) 2 else 16
    private fun tileY(row: Int): Int = 9 + row * 2

    public companion object {
        public const val POS_L: Int = 0
        public const val POS_R: Int = 1
        public const val POS_INVALID: Int = 0xFF
        public const val UNIT_ITEM_COUNT: Int = 5
        public const val ITEM_PANEL_WIDTH: Int = 8
        public const val HOVER_WIDTH: Int = 12

        public const val KEY_A: Int = 0x01
        public const val KEY_B: Int = 0x02
        public const val KEY_RIGHT: Int = 0x10
        public const val KEY_LEFT: Int = 0x20
        public const val KEY_UP: Int = 0x40
        public const val KEY_DOWN: Int = 0x80
        public const val KEY_R: Int = 0x100
        public const val SONG_CURSOR_UD: Int = 0x66
        public const val SONG_CURSOR_LR: Int = 0x67
        public const val SONG_SYS_SELECT: Int = 0x6A
        public const val SONG_SYS_CANCEL: Int = 0x6B
        public const val L_TRADEMENU_SELECTED: Int = 1
        public const val L_TRADEMENU_END: Int = 2

        public const val UNIT_ACTION_TRADED: Int = 0x1B
        public const val UNIT_ACTION_TRADED_1D: Int = 0x1D

        public const val G_SELECT_INFO_TRADE: Int = 0x0859D2F8
        public const val PROC_SCR_TRADE_MENU: Int = 0x0859BB1C
        public const val MSG_TRADE_SUBTITLE_HELP: Int = 0x874

        public const val L_FACE_X: Int = 48
        public const val R_FACE_X: Int = 192
        public const val FACE_Y: Int = 16
        public const val L_FACE_DISP: Int = 0x02
        public const val R_FACE_DISP: Int = 0x03
    }
}
