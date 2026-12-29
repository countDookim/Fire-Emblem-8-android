package fe8.game.prep

/**
 * Host callbacks for [PrepItemTrade] covering graphics, BG tilemaps, faces, audio, and item data.
 */
public interface PrepItemTradeHooks {
    /** Sets up backgrounds and priorities for the trade screen. */
    public fun setupGraphics() {}

    /** Sets BG0..BG3 layer priorities. */
    public fun setBgPriorities(bg0: Int, bg1: Int, bg2: Int, bg3: Int) {}

    /** Draws both unit UI frames (`DrawUiFrame2`). */
    public fun drawTradeFrames() {}

    /** Starts or updates a portrait face slot (`StartFace2`). */
    public fun startFace(slot: Int, unitId: Int, x: Int, y: Int, disp: Int) {}

    /** Ends a portrait face slot (`EndFaceById`). */
    public fun endFace(slot: Int) {}

    /** Ends the mural background (`EndMuralBackground_`). */
    public fun endMuralBackground() {}

    /** Fills a BG0 tilemap rectangle (`TileMap_FillRect`). */
    public fun fillBg0Rect(tileX: Int, tileY: Int, w: Int, h: Int, tile: Int) {}

    /** Returns the item count held by `unitId` (`GetUnitItemCount`). */
    public fun getUnitItemCount(unitId: Int): Int = 0

    /** Returns the item halfword at `slot` for `unitId`. */
    public fun getUnitItem(unitId: Int, slot: Int): Int = 0

    /** Writes the item halfword at `slot` for `unitId`. */
    public fun setUnitItem(unitId: Int, slot: Int, item: Int) {}

    /** Compacts out empty item slots (`UnitRemoveInvalidItems`). */
    public fun removeInvalidItems(unitId: Int) {}

    /** Returns whether `item` is usable on the prep screen (`CanUnitUseItemPrepScreen`). */
    public fun canUnitUseItemPrepScreen(unitId: Int, item: Int): Boolean = false

    /** Returns whether `item` is display-usable (`IsItemDisplayUsable`). */
    public fun isItemDisplayUsable(unitId: Int, item: Int): Boolean = true

    /** Returns remaining uses of `item` (`GetItemUses`). */
    public fun getItemUses(item: Int): Int = item ushr 8

    /** Returns the icon ID for `item` (`GetItemIconId`). */
    public fun getItemIconId(item: Int): Int = 0

    /** Draws an item name into `textSlot` on BG0. */
    public fun drawItemName(textSlot: Int, tileX: Int, tileY: Int, color: Int, item: Int) {}

    /** Draws a number or blank on BG0 (`PutNumberOrBlank`). */
    public fun putNumberOrBlank(tileX: Int, tileY: Int, color: Int, value: Int) {}

    /** Draws an item icon on BG0 (`DrawIcon`). */
    public fun drawItemIcon(tileX: Int, tileY: Int, iconId: Int, oam2: Int) {}

    /** Enables BG sync bits (`BG_EnableSyncByMask`). */
    public fun enableBgSyncByMask(mask: Int) {}

    /** Shows the system hand cursor (`ShowSysHandCursor`). */
    public fun showHandCursor(x: Int, y: Int, kind: Int, tileBase: Int) {}

    /** Positions the secondary UI cursor hand (`SetUiCursorHandConfig`). */
    public fun setUiCursorHandConfig(idx: Int, x: Int, y: Int, kind: Int) {}

    /** Hides the secondary UI cursor hand (`sub_80ACA84`). */
    public fun hideUiCursorHand(idx: Int) {}

    /** Plays a sound effect (`PlaySoundEffect`). */
    public fun playSoundEffect(songId: Int) {}

    /** Returns whether swapping the two slots is valid in Link Arena. */
    public fun checkValidLinkArenaSwap(
        unitAId: Int,
        slotA: Int,
        unitBId: Int,
        slotB: Int,
    ): Boolean = true

    /** Opens an item help box (`StartItemHelpBox`). */
    public fun startItemHelpBox(x: Int, y: Int, item: Int) {}

    /** Closes the active help box (`CloseHelpBox`). */
    public fun closeHelpBox() {}

    /** Starts an error help box (`StartPrepErrorHelpbox`). */
    public fun startErrorHelpBox(msgId: Int) {}

    /** Breaks the active `PROC_REPEAT` loop (`Proc_Break`). */
    public fun breakLoop() {}

    /** Configures alpha blend coefficients (`SetBlendConfig`, `SetBlendTargetA/B`). */
    public fun setBlendConfig(mode: Int, eva: Int, evb: Int, evy: Int) {}
}

/** Mutable state for `struct PrepMenuTradeProc` (`src/prep_itemtrade.c`). */
public class PrepItemTradeState {
    /** Unit IDs for left (`[0]`) and right (`[1]`) panels. */
    public val unitIds: IntArray = IntArray(2)

    /** Active cursor slot (`bit 3` = panel side, `bits 0..2` = item slot). */
    public var cursorItemSlot: Int = 0

    /** First selected item slot (`0xFF` = none). */
    public var selectedItemSlot: Int = NONE_SLOT

    /** Active help-box item slot (`0xFF` = closed). */
    public var helpBoxItemSlot: Int = NONE_SLOT

    /** Optional initial right-panel slot override (`-1` = auto). */
    public var initialRightSlot: Int = -1

    /** Whether the `PrepItemTrade` proc is active. */
    public var active: Boolean = false

    /** Constants for [PrepItemTradeState]. */
    public companion object {
        /** Sentinel slot value representing `0xFF` (none selected). */
        public const val NONE_SLOT: Int = 0xFF
        /** Maximum number of items held by a unit. */
        public const val UNIT_ITEM_COUNT: Int = 5
    }
}

/**
 * Port of `src/prep_itemtrade.c` (`PW-prep-items-p3`).
 */
public object PrepItemTrade {
    private const val ICON_OAM2_PAL4: Int = 0x4000
    private const val HAND_TILE_BASE: Int = 0x800
    private const val FACE_DISP_LEFT: Int = 0x0203 // FACE_96x80_FLIPPED | FACE_DISP_HLAYER(3)
    private const val FACE_DISP_RIGHT: Int = 0x0202 // FACE_96x80 | FACE_DISP_HLAYER(3)
    private const val SONG_CURSOR_UD: Int = 0x66
    private const val SONG_CURSOR_LR: Int = 0x67
    private const val SONG_SELECT: Int = 0x6A
    private const val SONG_CANCEL: Int = 0x6B
    private const val MSG_LINK_ARENA_ERROR: Int = 0x88B
    private const val KEY_A: Int = 0x0001
    private const val KEY_B: Int = 0x0002
    private const val KEY_RIGHT: Int = 0x0010
    private const val KEY_LEFT: Int = 0x0020
    private const val KEY_UP: Int = 0x0040
    private const val KEY_DOWN: Int = 0x0080
    private const val KEY_R: Int = 0x0100

    /**
     * Ported from src/prep_itemtrade.c: StartPrepItemTradeScreenProc.
     */
    public fun startProc(
        state: PrepItemTradeState,
        hooks: PrepItemTradeHooks,
        unitAId: Int,
        unitBId: Int,
    ): PrepItemTradeState {
        state.unitIds[0] = unitAId
        state.unitIds[1] = unitBId
        state.initialRightSlot = -1
        state.active = true
        init(state, hooks)
        return state
    }

    /**
     * Partially ported from src/prep_itemtrade.c: PrepItemTrade_Init
     * (unexercised: `initialRightSlot != -1` and empty-left-inventory branches).
     */
    public fun init(state: PrepItemTradeState, hooks: PrepItemTradeHooks) {
        hooks.setupGraphics()
        hooks.setBgPriorities(bg0 = 1, bg1 = 2, bg2 = 0, bg3 = 3)

        state.selectedItemSlot = PrepItemTradeState.NONE_SLOT
        state.cursorItemSlot = if (state.initialRightSlot != -1) {
            state.initialRightSlot + 8
        } else if (hooks.getUnitItemCount(state.unitIds[0]) == 0) {
            8
        } else {
            0
        }
        state.helpBoxItemSlot = PrepItemTradeState.NONE_SLOT

        hooks.startFace(0, state.unitIds[0], 64, -4, FACE_DISP_LEFT)
        hooks.startFace(1, state.unitIds[1], 174, -4, FACE_DISP_RIGHT)
        hooks.drawTradeFrames()
        hooks.enableBgSyncByMask(7)

        drawPrepScreenItems(hooks, textBaseSlot = 15, tileX = 2, tileY = 9, state.unitIds[0], false)
        drawPrepScreenItems(
            hooks,
            textBaseSlot = 20,
            tileX = 16,
            tileY = 9,
            state.unitIds[1],
            false,
        )

        showCursorAtSlot(hooks, state.cursorItemSlot)
        hooks.setBlendConfig(mode = 1, eva = 0xE, evb = 4, evy = 0)
    }

    /**
     * Partially ported from src/prep_itemtrade.c: DrawPrepScreenItems
     * (unexercised: `checkPrepUsability = true` branch).
     */
    public fun drawPrepScreenItems(
        hooks: PrepItemTradeHooks,
        textBaseSlot: Int,
        tileX: Int,
        tileY: Int,
        unitId: Int,
        checkPrepUsability: Boolean,
    ) {
        hooks.fillBg0Rect(tileX, tileY, w = 11, h = 9, tile = 0)
        val itemCount = hooks.getUnitItemCount(unitId)
        for (i in 0 until itemCount) {
            val item = hooks.getUnitItem(unitId, i)
            val usable = if (checkPrepUsability) {
                hooks.canUnitUseItemPrepScreen(unitId, item)
            } else {
                hooks.isItemDisplayUsable(unitId, item)
            }
            hooks.drawItemName(
                textBaseSlot + i,
                tileX + 2,
                tileY + i * 2,
                if (!usable) 1 else 0,
                item,
            )
            hooks.putNumberOrBlank(
                tileX + 11,
                tileY + i * 2,
                if (usable) 2 else 1,
                hooks.getItemUses(item),
            )
            hooks.drawItemIcon(tileX, tileY + i * 2, hooks.getItemIconId(item), ICON_OAM2_PAL4)
        }
    }

    /**
     * Transcribed from src/prep_itemtrade.c: DrawPrepScreenItemIcons
     * (not verified: not called in `ram_trace_prep_items_trade`).
     */
    public fun drawPrepScreenItemIcons(
        hooks: PrepItemTradeHooks,
        tileX: Int,
        tileY: Int,
        unitId: Int,
    ) {
        val itemCount = hooks.getUnitItemCount(unitId)
        for (i in 0 until itemCount) {
            val item = hooks.getUnitItem(unitId, i)
            hooks.drawItemIcon(tileX, tileY + i * 2, hooks.getItemIconId(item), ICON_OAM2_PAL4)
        }
    }

    /**
     * Ported from src/prep_itemtrade.c: PrepItemTrade_ApplyItemSwap.
     */
    public fun applyItemSwap(
        hooks: PrepItemTradeHooks,
        unitAId: Int,
        itemSlotA: Int,
        unitBId: Int,
        itemSlotB: Int,
    ) {
        val itemTmp = hooks.getUnitItem(unitAId, itemSlotA)
        hooks.setUnitItem(unitAId, itemSlotA, hooks.getUnitItem(unitBId, itemSlotB))
        hooks.setUnitItem(unitBId, itemSlotB, itemTmp)
        hooks.removeInvalidItems(unitAId)
        hooks.removeInvalidItems(unitBId)
    }

    /**
     * Transcribed from src/prep_itemtrade.c: PrepItemTrade_DpadKeyHandler
     * (not verified: cursor already landed on right empty slot in `ram_trace_prep_items_trade`).
     */
    public fun dpadKeyHandler(
        state: PrepItemTradeState,
        hooks: PrepItemTradeHooks,
        newKeys: Int,
        repeatedKeys: Int,
    ): Boolean {
        if ((repeatedKeys and KEY_LEFT) != 0) {
            if ((state.cursorItemSlot and 8) == 0) return false
            val count = adjustedItemCount(state, hooks, side = 0, compareSide = 0)
            if (count <= 0) return false
            state.cursorItemSlot = if (count > (state.cursorItemSlot and 7)) {
                state.cursorItemSlot - 8
            } else {
                count - 1
            }
            hooks.playSoundEffect(SONG_CURSOR_LR)
            return true
        }
        if ((repeatedKeys and KEY_RIGHT) != 0) {
            if ((state.cursorItemSlot and 8) != 0) return false
            val count = adjustedItemCount(state, hooks, side = 1, compareSide = 1)
            if (count <= 0) return false
            state.cursorItemSlot = if (count > (state.cursorItemSlot and 7)) {
                state.cursorItemSlot + 8
            } else {
                count + 7
            }
            hooks.playSoundEffect(SONG_CURSOR_LR)
            return true
        }
        val side = state.cursorItemSlot ushr 3
        if ((repeatedKeys and KEY_UP) != 0) {
            val count = adjustedItemCount(state, hooks, side = side, compareSide = side)
            if ((state.cursorItemSlot and 7) > 0) {
                state.cursorItemSlot--
                hooks.playSoundEffect(SONG_CURSOR_UD)
                return true
            }
            if ((newKeys and KEY_UP) != 0) {
                state.cursorItemSlot = (state.cursorItemSlot and 8) + count - 1
                hooks.playSoundEffect(SONG_CURSOR_UD)
                return true
            }
        } else if ((repeatedKeys and KEY_DOWN) != 0) {
            val count = adjustedItemCount(state, hooks, side = side, compareSide = side)
            if ((state.cursorItemSlot and 7) < count - 1) {
                state.cursorItemSlot++
                hooks.playSoundEffect(SONG_CURSOR_UD)
                return true
            }
            if ((newKeys and KEY_DOWN) != 0) {
                state.cursorItemSlot = state.cursorItemSlot and 8
                hooks.playSoundEffect(SONG_CURSOR_UD)
                return true
            }
        }
        return false
    }

    /**
     * Partially ported from src/prep_itemtrade.c: PrepItemTrade_Loop_MainKeyHandler
     * (unexercised: `R_BUTTON` helpbox, Link Arena swap check, and selected `B_BUTTON` arms).
     */
    public fun loopMainKeyHandler(
        state: PrepItemTradeState,
        hooks: PrepItemTradeHooks,
        newKeys: Int,
        repeatedKeys: Int,
    ) {
        if (state.helpBoxItemSlot != PrepItemTradeState.NONE_SLOT) {
            if ((newKeys and (KEY_B or KEY_R)) != 0) {
                hooks.closeHelpBox()
                state.helpBoxItemSlot = PrepItemTradeState.NONE_SLOT
                return
            }
        } else {
            if ((newKeys and KEY_R) != 0) {
                val side = state.cursorItemSlot ushr 3
                val item = hooks.getUnitItem(state.unitIds[side], state.cursorItemSlot and 7)
                if (item == 0) return
                hooks.startItemHelpBox(
                    cursorX(state.cursorItemSlot),
                    cursorY(state.cursorItemSlot),
                    item,
                )
                state.helpBoxItemSlot = state.cursorItemSlot
                return
            }
            if (state.selectedItemSlot != PrepItemTradeState.NONE_SLOT) {
                if ((newKeys and KEY_A) != 0) {
                    val selSide = state.selectedItemSlot ushr 3
                    val curSide = state.cursorItemSlot ushr 3
                    if (!hooks.checkValidLinkArenaSwap(
                            state.unitIds[selSide],
                            state.selectedItemSlot and 7,
                            state.unitIds[curSide],
                            state.cursorItemSlot and 7,
                        )
                    ) {
                        hooks.startErrorHelpBox(MSG_LINK_ARENA_ERROR)
                        return
                    }
                    applyItemSwap(
                        hooks,
                        state.unitIds[selSide],
                        state.selectedItemSlot and 7,
                        state.unitIds[curSide],
                        state.cursorItemSlot and 7,
                    )
                    drawPrepScreenItems(hooks, 15, 2, 9, state.unitIds[0], false)
                    drawPrepScreenItems(hooks, 20, 16, 9, state.unitIds[1], false)
                    hooks.enableBgSyncByMask(1)

                    val itemCount = hooks.getUnitItemCount(state.unitIds[selSide])
                    if (itemCount == 0) {
                        state.selectedItemSlot = (state.selectedItemSlot + 8) and 8
                    } else if (itemCount <= (state.selectedItemSlot and 7)) {
                        state.selectedItemSlot = ((state.selectedItemSlot and 8) + itemCount) - 1
                    }
                    hooks.playSoundEffect(SONG_SELECT)
                    hooks.hideUiCursorHand(0)
                    state.cursorItemSlot = state.selectedItemSlot
                    state.selectedItemSlot = PrepItemTradeState.NONE_SLOT
                    showCursorAtSlot(hooks, state.cursorItemSlot)
                    return
                }
                if ((newKeys and KEY_B) != 0) {
                    state.cursorItemSlot = state.selectedItemSlot
                    state.selectedItemSlot = PrepItemTradeState.NONE_SLOT
                    showCursorAtSlot(hooks, state.cursorItemSlot)
                    hooks.playSoundEffect(SONG_CANCEL)
                    hooks.hideUiCursorHand(0)
                    return
                }
            } else {
                if ((newKeys and KEY_A) != 0) {
                    val otherSide = ((state.cursorItemSlot ushr 3) + 1) and 1
                    val otherCount = hooks.getUnitItemCount(state.unitIds[otherSide])
                    state.selectedItemSlot = state.cursorItemSlot
                    hooks.setUiCursorHandConfig(
                        0,
                        cursorX(state.cursorItemSlot),
                        cursorY(state.cursorItemSlot),
                        0,
                    )
                    state.cursorItemSlot = if (otherCount < PrepItemTradeState.UNIT_ITEM_COUNT) {
                        ((state.cursorItemSlot + 8) and 8) + otherCount
                    } else {
                        (state.cursorItemSlot + 8) and 0xF
                    }
                    showCursorAtSlot(hooks, state.cursorItemSlot)
                    hooks.playSoundEffect(SONG_SELECT)
                    return
                }
                if ((newKeys and KEY_B) != 0) {
                    hooks.breakLoop()
                    hooks.playSoundEffect(SONG_CANCEL)
                    return
                }
            }
        }

        if (!dpadKeyHandler(state, hooks, newKeys, repeatedKeys)) {
            return
        }
        showCursorAtSlot(hooks, state.cursorItemSlot)
    }

    /**
     * Ported from src/prep_itemtrade.c: PrepItemTrade_OnEnd.
     */
    public fun onEnd(state: PrepItemTradeState, hooks: PrepItemTradeHooks) {
        hooks.endMuralBackground()
        hooks.endFace(0)
        hooks.endFace(1)
        state.active = false
    }

    private fun adjustedItemCount(
        state: PrepItemTradeState,
        hooks: PrepItemTradeHooks,
        side: Int,
        compareSide: Int,
    ): Int {
        var count = hooks.getUnitItemCount(state.unitIds[side])
        if (state.selectedItemSlot != PrepItemTradeState.NONE_SLOT &&
            state.helpBoxItemSlot == PrepItemTradeState.NONE_SLOT &&
            compareSide != (state.selectedItemSlot ushr 3) &&
            count < PrepItemTradeState.UNIT_ITEM_COUNT
        ) {
            count++
        }
        return count
    }

    private fun cursorX(slot: Int): Int = (slot ushr 3) * 0x70 + 0x10

    private fun cursorY(slot: Int): Int = (slot and 7) * 0x10 + 0x48

    private fun showCursorAtSlot(hooks: PrepItemTradeHooks, slot: Int) {
        hooks.showHandCursor(cursorX(slot), cursorY(slot), 0xB, HAND_TILE_BASE)
    }
}
