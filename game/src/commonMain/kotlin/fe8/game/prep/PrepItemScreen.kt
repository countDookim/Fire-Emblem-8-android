package fe8.game.prep

/**
 * Host callbacks for [PrepItemScreen] covering graphics, BG tilemaps, sprites, text, faces,
 * convoy checks, and sub-screen transitions.
 */
public interface PrepItemScreenHooks {
    /** Returns whether convoy access is available (`HasConvoyAccess_`). */
    public fun hasConvoyAccess(): Boolean = false

    /** Returns the current party gold amount (`GetPartyGoldAmount`). */
    public fun getPartyGoldAmount(): Int = 0

    /** Returns the latest selected character ID (`PrepGetLatestCharId`). */
    public fun getLatestCharId(): Int = 0

    /** Rebuilds the prep unit list (`MakePrepUnitList`). */
    public fun makePrepUnitList() {}

    /** Returns the number of units in the prep list (`PrepGetUnitAmount`). */
    public fun getPrepUnitAmount(): Int = 0

    /** Returns the prep-list index for `charId` (`UnitGetIndexInPrepList`). */
    public fun getIndexInPrepList(charId: Int): Int = 0

    /** Returns the unit ID at `prepIdx` (`GetUnitFromPrepList`). */
    public fun getUnitFromPrepList(prepIdx: Int): Int = 0

    /** Sets up background configs (`SetupBackgrounds`). */
    public fun setupBackgrounds() {}

    /** Sets `DISPCNT` mode (`gLCDControlBuffer.dispcnt.mode`). */
    public fun setDisplayMode(mode: Int) {}

    /** Sets up face graphics slots (`SetupFaceGfxData`). */
    public fun setupFaceGfxData() {}

    /** Enables or disables all display layers (`SetDispEnable`). */
    public fun setDispEnable(enabled: Boolean) {}

    /** Sets BG0..BG3 layer priorities. */
    public fun setBgPriorities(bg0: Int, bg1: Int, bg2: Int, bg3: Int) {}

    /** Resets text font state (`ResetText`). */
    public fun resetText() {}

    /** Initializes text slot `slot` with tile width `width` (`InitText` / `InitTextDb`). */
    public fun initText(slot: Int, width: Int, doubleBuffered: Boolean = false) {}

    /** Resets icon graphics and loads palettes (`ResetIconGraphics_`, `LoadIconPalettes`). */
    public fun resetAndLoadIcons(palBank: Int) {}

    /** Loads UI frame and OBJ UI graphics (`LoadUiFrameGraphics`, `LoadObjUIGfx`). */
    public fun loadUiGraphics() {}

    /** Clears BG0, BG1, and BG2 tilemaps (`BG_Fill`). */
    public fun clearBg012() {}

    /** Sets the scroll position of BG layer `bg` (`BG_SetPosition`). */
    public fun setBgPosition(bg: Int, x: Int, y: Int) {}

    /** Enables BG sync bits (`BG_EnableSyncByMask`). */
    public fun enableBgSyncByMask(mask: Int) {}

    /** Sets window 0 enable state and bounds (`SetWinEnable`, `SetWin0Box`). */
    public fun setWindow0(left: Int, top: Int, right: Int, bottom: Int) {}

    /** Sets inside/outside window 0 layer masks (`SetWin0Layers`, `SetWOutLayers`). */
    public fun setWindowLayers(bg2Outside: Boolean, objBlendOutside: Boolean) {}

    /** Sets alpha blend coefficients and target masks (`SetBlendAlpha`, `SetBlendTargetA/B`). */
    public fun setBlendAlpha(eva: Int, evb: Int, targetA: Int, targetB: Int) {}

    /** Installs or clears the primary HBlank handler (`SetPrimaryHBlankHandler`). */
    public fun setHBlankInstalled(installed: Boolean) {}

    /** Draws the party funds text, number, and gold glyph on BG0. */
    public fun drawFundsText(tileX: Int, tileY: Int, amount: Int, goldGlyph: Int) {}

    /** Starts or updates a portrait face slot (`StartFace2`, `SetFacePosition`, `EndFaceById`). */
    public fun updateFaceSlot(slot: Int, unitId: Int, x: Int, y: Int, disp: Int) {}

    /** Starts the menu scroll bar (`StartMenuScrollBarExt` / `UpdateMenuScrollBarConfig`). */
    public fun updateMenuScrollBar(
        x: Int,
        y: Int,
        vramTile: Int,
        pal: Int,
        offset: Int,
        rows: Int,
    ) {}

    /** Starts the mural background and standing unit map sprites. */
    public fun initMuralAndUnitSprites() {}

    /** Positions the active UI cursor hand (`SetUiCursorHandConfig`). */
    public fun setUiCursorHandConfig(idx: Int, x: Int, y: Int, kind: Int) {}

    /** Returns the character ID for `unitId` (`unit->pCharacterData->number`). */
    public fun getUnitCharId(unitId: Int): Int = unitId

    /** Stores the latest selected character ID (`PrepSetLatestCharId`). */
    public fun setLatestCharId(charId: Int) {}

    /** Returns the item count held by `unitId` (`GetUnitItemCount`). */
    public fun getUnitItemCount(unitId: Int): Int = 0

    /** Returns the item halfword at `slot` for `unitId`. */
    public fun getUnitItem(unitId: Int, slot: Int): Int = 0

    /** Returns whether `item` is usable on the prep screen (`CanUnitUseItemPrepScreen`). */
    public fun canUnitUseItemPrepScreen(unitId: Int, item: Int): Boolean = false

    /** Returns whether `item` is display-usable (`IsItemDisplayUsable`). */
    public fun isItemDisplayUsable(unitId: Int, item: Int): Boolean = true

    /** Returns remaining uses of `item` (`GetItemUses`). */
    public fun getItemUses(item: Int): Int = item ushr 8

    /** Returns icon ID for `item` (`GetItemIconId`). */
    public fun getItemIconId(item: Int): Int = 0

    /** Returns the level of `unitId`. */
    public fun getUnitLevel(unitId: Int): Int = 1

    /** Returns the experience of `unitId`. */
    public fun getUnitExp(unitId: Int): Int = 0

    /** Fills a BG tilemap rectangle (`TileMap_FillRect`). */
    public fun fillBgTileRect(bg: Int, tileX: Int, tileY: Int, w: Int, h: Int, tile: Int) {}

    /** Draws an item icon on BG0 (`DrawIcon`). */
    public fun drawItemIcon(tileX: Int, tileY: Int, iconId: Int, oam2: Int) {}

    /** Draws an item name into text slot `textSlot` on BG0. */
    public fun drawItemName(textSlot: Int, tileX: Int, tileY: Int, color: Int, item: Int) {}

    /** Draws a number or blank on BG0 (`PutNumberOrBlank`). */
    public fun putNumberOrBlank(tileX: Int, tileY: Int, color: Int, value: Int) {}

    /** Draws a localized string by `msgId` into text slot `textSlot` on BG0. */
    public fun drawPromptString(textSlot: Int, tileX: Int, tileY: Int, color: Int, msgId: Int) {}

    /** Draws the selected unit's chibi portrait, name, LV, and EXP (`DrawSelectedUnitDetails`). */
    public fun drawUnitSummaryHeader(unitId: Int, level: Int, exp: Int) {}

    /** Shows the system hand cursor (`ShowSysHandCursor`). */
    public fun showHandCursor(x: Int, y: Int, kind: Int, tileBase: Int) {}

    /** Updates only the system hand cursor X position (`SetSysHandCursorXPos`). */
    public fun setHandCursorXPos(x: Int) {}

    /** Redraws one grid row (`sub_809A114`). */
    public fun redrawUnitRow(row: Int) {}

    /** Plays a sound effect (`PlaySoundEffect`). */
    public fun playSoundEffect(songId: Int) {}

    /** Emits one popup-box OAM sprite (`PutSpriteExt`). */
    public fun putPopupSprite(x: Int, y: Int, size: Int, oam2: Int) {}

    /** Starts the trade sub-screen (`StartPrepItemTradeScreenProc`). */
    public fun startTradeScreen(unitAId: Int, unitBId: Int) {}

    /** Jumps the `PrepItemScreen` proc to `label` (`Proc_Goto`). */
    public fun gotoLabel(label: Int) {}

    /** Breaks the active `PROC_REPEAT` loop (`Proc_Break`). */
    public fun breakLoop() {}

    /** Ends child graphics/workers on exit (`PrepItemScreen_OnEnd`). */
    public fun teardownScreenResources() {}
}

/**
 * Mutable state for `DrawFundsSpriteProc` (`src/prep_itemscreen.c`).
 *
 * @property x Screen X position in pixels.
 * @property y Screen Y position in pixels.
 * @property pal OBJ palette bank index.
 * @property visible Whether the sprite is currently drawn.
 */
public class PrepFundsSpriteState(
    public var x: Int = 0,
    public var y: Int = 0,
    public var pal: Int = 0,
    public var visible: Boolean = false,
)

/**
 * Mutable state for `DrawPrepUnitInfoBgProc` (`src/prep_itemscreen.c`).
 *
 * @property x Screen X position in pixels.
 * @property y Screen Y position in pixels.
 * @property visible Whether the background sprite is currently drawn.
 */
public class PrepUnitInfoBgState(
    public var x: Int = 0,
    public var y: Int = 0,
    public var visible: Boolean = false,
)

/** Mutable state for `struct PrepItemScreenProc` (`include/prepscreen.h:669`). */
public class PrepItemScreenState {
    /** Bit 0 flag at `+0x29`. */
    public var unk29: Int = 0

    /** Currently hovered prep-list unit index (`+0x2A`). */
    public var hoverUnitIdx: Int = 0

    /** Currently selected prep-list unit index (`+0x2B`, `0xFF` = none). */
    public var selectedUnitIdx: Int = NONE_INDEX

    /** Whether convoy access is available (`+0x2C`). */
    public var hasConvoyAccess: Boolean = false

    /** Popup helpbox index (`+0x2D`, `0xFF` = closed). */
    public var helpboxActiveIdx: Int = NONE_INDEX

    /** Selected popup action prompt index (`+0x2E`). */
    public var popupPromptIdx: Int = 0

    /** Current grid scroll amount per step (`+0x31`). */
    public var scrollAmount: Int = 0

    /** Whether a unit action popup is open (`+0x32`). */
    public var unitSelected: Boolean = false

    /** Vertical pixel scroll offset (`+0x34`). */
    public var scrollOffset: Int = 0

    /** Face X positions by slot (`+0x38`). */
    public val xFacePosBySlot: IntArray = IntArray(2)

    /** Face Y positions by slot (`+0x3C`). */
    public val yFacePosBySlot: IntArray = IntArray(2)

    /** Face display bits by slot (`+0x40`). */
    public val faceDispBySlot: IntArray = IntArray(2)

    /** Unit IDs currently displayed in face slots 0 and 1 (`+0x44`, `0` = none). */
    public val pUnitIds: IntArray = IntArray(2)

    /** Funds sprite child state (`gProcScr_DrawPrepFundsSprite`). */
    public val fundsSprite: PrepFundsSpriteState = PrepFundsSpriteState()

    /** Unit info background sprite child state (`gProcScr_DrawUnitInfoBgSprites`). */
    public val unitInfoBg: PrepUnitInfoBgState = PrepUnitInfoBgState()

    /** Whether the `PrepItemScreen` proc is currently active. */
    public var active: Boolean = false

    /** Current `BG0VOFS` register value set by `PrepItemScreen_OnHBlank`. */
    public var bg0Vofs: Int = 0

    /** Constants for [PrepItemScreenState]. */
    public companion object {
        /** Sentinel index representing `-1` stored as `u8` (`0xFF`). */
        public const val NONE_INDEX: Int = 0xFF
    }
}

/**
 * Port of `src/prep_itemscreen.c` (`PW-prep-items-p1`).
 */
public object PrepItemScreen {
    private const val DISPLAY_HEIGHT: Int = 160
    private const val TEXT_SPECIAL_G: Int = 0x1E
    private const val FUNDS_X: Int = 168
    private const val FUNDS_Y: Int = 133
    private const val FUNDS_PAL: Int = 11
    private const val FACE_DISP_LEFT: Int = 0x0502 or 0x0001
    private const val FACE_DISP_RIGHT: Int = 0x0502
    private const val BG_SYNC_0: Int = 1
    private const val BG_SYNC_012: Int = 7
    private const val MSG_CHOOSE_UNIT: Int = 0x583
    private const val MSG_CHOOSE_UNIT_LINE2: Int = 0x584
    private const val ICON_OAM2_PAL4: Int = 0x4000
    private const val HAND_TILE_BASE: Int = 0x800
    private const val SONG_CURSOR: Int = 0x65
    private const val SONG_SELECT: Int = 0x6A
    private const val SONG_CANCEL: Int = 0x6B
    private const val SONG_ERROR: Int = 0x6C
    private const val KEY_A: Int = 0x0001
    private const val KEY_B: Int = 0x0002
    private const val KEY_RIGHT: Int = 0x0010
    private const val KEY_LEFT: Int = 0x0020
    private const val KEY_UP: Int = 0x0040
    private const val KEY_DOWN: Int = 0x0080
    private const val KEY_R: Int = 0x0100
    private const val KEY_L: Int = 0x0200
    private const val SPRITE_8x8: Int = 0
    private const val SPRITE_16x8: Int = 1
    private const val SPRITE_32x8: Int = 2

    /**
     * Ported from src/prep_itemscreen.c: StartPrepItemScreen.
     */
    public fun startPrepItemScreen(
        state: PrepItemScreenState,
        hooks: PrepItemScreenHooks,
    ): PrepItemScreenState {
        state.active = true
        init(state, hooks)
        setupGfx(state, hooks)
        return state
    }

    /**
     * Ported from src/prep_itemscreen.c: PrepItemScreen_Init.
     */
    public fun init(state: PrepItemScreenState, hooks: PrepItemScreenHooks) {
        state.unk29 = 0
        state.selectedUnitIdx = PrepItemScreenState.NONE_INDEX
        state.helpboxActiveIdx = PrepItemScreenState.NONE_INDEX
        state.popupPromptIdx = 0
        state.scrollOffset = 0
        state.pUnitIds[1] = 0
        state.pUnitIds[0] = 0
        state.hasConvoyAccess = hooks.hasConvoyAccess()
    }

    /**
     * Ported from src/prep_itemscreen.c: PrepItemScreen_OnHBlank.
     */
    public fun onHBlank(state: PrepItemScreenState, regVcount: Int): Int {
        var vcount = regVcount + 1
        if (vcount > DISPLAY_HEIGHT) {
            vcount = 0
        }
        if (vcount == 0) {
            state.bg0Vofs = 248
        }
        if (vcount == 72) {
            state.bg0Vofs = 252
        }
        return state.bg0Vofs
    }

    /**
     * Ported from src/prep_itemscreen.c: StartDrawPrepFundsSprite.
     */
    public fun startDrawPrepFundsSprite(
        state: PrepItemScreenState,
        x: Int,
        y: Int,
        pal: Int,
    ) {
        state.fundsSprite.visible = false
        state.fundsSprite.x = x
        state.fundsSprite.y = y
        state.fundsSprite.pal = pal
    }

    /**
     * Ported from src/prep_itemscreen.c: StartDrawPrepUnitInfoBgSprites.
     */
    public fun startDrawPrepUnitInfoBgSprites(state: PrepItemScreenState) {
        state.unitInfoBg.visible = false
        state.unitInfoBg.x = 0
        state.unitInfoBg.y = 0
    }

    /**
     * Ported from src/prep_itemscreen.c: PrepItemScreen_DrawFunds.
     */
    public fun drawFunds(state: PrepItemScreenState, hooks: PrepItemScreenHooks) {
        hooks.drawFundsText(19, 17, hooks.getPartyGoldAmount(), TEXT_SPECIAL_G)
        state.fundsSprite.visible = true
        state.fundsSprite.x = FUNDS_X
        state.fundsSprite.y = FUNDS_Y
        hooks.enableBgSyncByMask(BG_SYNC_0)
    }

    /**
     * Partially ported from src/prep_itemscreen.c: PrepItemScreen_SetupGfx
     * (unexercised: `selectedUnitIdx != 0xFF` restore branch on initial entry).
     */
    public fun setupGfx(state: PrepItemScreenState, hooks: PrepItemScreenHooks) {
        hooks.setupBackgrounds()
        hooks.setDisplayMode(0)
        hooks.setupFaceGfxData()
        hooks.setDispEnable(false)
        hooks.setBgPriorities(bg0 = 0, bg1 = 2, bg2 = 1, bg3 = 3)
        hooks.resetText()
        hooks.resetAndLoadIcons(palBank = 4)
        hooks.loadUiGraphics()

        hooks.makePrepUnitList()
        state.hoverUnitIdx = hooks.getIndexInPrepList(hooks.getLatestCharId())

        hooks.setHBlankInstalled(false)
        hooks.clearBg012()

        for (i in 0 until 15) {
            hooks.initText(i, width = 5, doubleBuffered = false)
        }
        for (i in 0 until 5) {
            hooks.initText(15 + i, width = 7, doubleBuffered = false)
            hooks.initText(20 + i, width = 7, doubleBuffered = false)
        }
        hooks.initText(25, width = 8, doubleBuffered = true)
        hooks.initText(26, width = 8, doubleBuffered = true)
        hooks.initText(27, width = 8, doubleBuffered = false)
        hooks.initText(30, width = 7, doubleBuffered = false)
        hooks.initText(31, width = 5, doubleBuffered = false)

        hooks.setWindow0(left = 0, top = 4, right = 240, bottom = 68)
        hooks.setWindowLayers(bg2Outside = false, objBlendOutside = true)

        hooks.setBgPosition(bg = 0, x = 4, y = -4)
        hooks.setBgPosition(bg = 1, x = 0, y = 4)
        hooks.setBgPosition(bg = 2, x = -40, y = (state.scrollOffset - 4) and 0xFF)
        hooks.enableBgSyncByMask(BG_SYNC_012)

        hooks.initMuralAndUnitSprites()

        if (state.selectedUnitIdx != PrepItemScreenState.NONE_INDEX) {
            val sx = (state.selectedUnitIdx % 3) * 64 + 24
            val sy = (state.selectedUnitIdx / 3) * 16 + 4 - state.scrollOffset
            hooks.setUiCursorHandConfig(0, sx, sy, 2)
            updateFace(
                state,
                hooks,
                slot = 0,
                unitId = hooks.getUnitFromPrepList(state.selectedUnitIdx),
                x = 60,
                y = 76,
                disp = FACE_DISP_LEFT,
            )
        }

        val unitCount = hooks.getPrepUnitAmount()
        val rows = if (unitCount > 0) ((unitCount - 1) / 3) + 1 else 0
        hooks.updateMenuScrollBar(224, 11, 0x200, 4, state.scrollOffset, rows)
        hooks.setBlendAlpha(eva = 8, evb = 8, targetA = 0x02, targetB = 0x02)
        hooks.setHBlankInstalled(true)
        startDrawPrepFundsSprite(state, FUNDS_X, FUNDS_Y, FUNDS_PAL)
        startDrawPrepUnitInfoBgSprites(state)
    }

    /**
     * Partially ported from src/prep_itemscreen.c: UpdatePrepItemScreenFace
     * (unexercised: same-unit reposition and non-null replacement arms).
     */
    public fun updateFace(
        state: PrepItemScreenState,
        hooks: PrepItemScreenHooks,
        slot: Int,
        unitId: Int,
        x: Int,
        y: Int,
        disp: Int,
    ) {
        hooks.updateFaceSlot(slot, unitId, x, y, disp)
        state.pUnitIds[slot] = unitId
        state.xFacePosBySlot[slot] = x
        state.yFacePosBySlot[slot] = y
        state.faceDispBySlot[slot] = disp
    }

    /**
     * Ported from src/prep_itemscreen.c: PutPrepItemScreenPromptText.
     */
    public fun putPromptText(hooks: PrepItemScreenHooks, tileX: Int, tileY: Int) {
        hooks.fillBgTileRect(bg = 0, tileX = tileX, tileY = tileY, w = 10, h = 6, tile = 0)
        hooks.drawPromptString(25, tileX + 1, tileY + 1, color = 0, msgId = MSG_CHOOSE_UNIT)
        hooks.drawPromptString(26, tileX + 1, tileY + 3, color = 0, msgId = MSG_CHOOSE_UNIT_LINE2)
    }

    /**
     * Partially ported from src/prep_itemscreen.c: PrepItemScreen_DrawUnitItems
     * (unexercised: `flags & 4` prep-usability check and `unitId == 0` empty-unit arm).
     */
    public fun drawUnitItems(
        hooks: PrepItemScreenHooks,
        textBaseSlot: Int,
        tileX: Int,
        tileY: Int,
        unitId: Int,
        flags: Int,
    ) {
        hooks.fillBgTileRect(bg = 0, tileX = tileX, tileY = tileY, w = 12, h = 20, tile = 0)
        if ((flags and 2) != 0) {
            hooks.resetAndLoadIcons(palBank = 4)
        }
        if (unitId == 0) {
            return
        }
        val itemCount = hooks.getUnitItemCount(unitId)
        for (i in 0 until itemCount) {
            val item = hooks.getUnitItem(unitId, i)
            val isUnusable = if ((flags and 4) != 0) {
                !hooks.canUnitUseItemPrepScreen(unitId, item)
            } else {
                !hooks.isItemDisplayUsable(unitId, item)
            }
            if ((flags and 1) == 0) {
                hooks.drawItemName(
                    textBaseSlot + i,
                    tileX + 2,
                    tileY + i * 2,
                    if (isUnusable) 1 else 0,
                    item,
                )
            }
            hooks.drawItemIcon(tileX, tileY + i * 2, hooks.getItemIconId(item), ICON_OAM2_PAL4)
            hooks.putNumberOrBlank(
                tileX + 11,
                tileY + i * 2,
                if (!isUnusable) 2 else 1,
                hooks.getItemUses(item),
            )
        }
    }

    /**
     * Ported from src/prep_itemscreen.c: PrepItemScreen_DrawSelectedUnitDetails.
     */
    public fun drawSelectedUnitDetails(
        state: PrepItemScreenState,
        hooks: PrepItemScreenHooks,
    ) {
        val unitId = hooks.getUnitFromPrepList(state.selectedUnitIdx)
        state.unitSelected = true
        hooks.fillBgTileRect(bg = 0, tileX = 0, tileY = 0, w = 32, h = 32, tile = 0)
        drawUnitItems(hooks, textBaseSlot = 15, tileX = 2, tileY = 9, unitId = unitId, flags = 0)
        state.unitInfoBg.visible = true
        state.unitInfoBg.x = 0
        state.unitInfoBg.y = 31
        hooks.drawUnitSummaryHeader(unitId, hooks.getUnitLevel(unitId), hooks.getUnitExp(unitId))
        hooks.enableBgSyncByMask(BG_SYNC_012)
    }

    /**
     * Partially ported from src/prep_itemscreen.c: PrepItemDrawPopupBox
     * (unexercised: `w <= 0 || h <= 0` guard and odd-width 8x8/16x8 remainder loops).
     */
    public fun drawPopupBox(
        hooks: PrepItemScreenHooks,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        oam2: Int,
    ) {
        if (w <= 0 || h <= 0) {
            return
        }
        hooks.putPopupSprite(x, y, SPRITE_8x8, oam2 + 0)
        hooks.putPopupSprite(x + w * 8, y, SPRITE_8x8, oam2 + 3)
        hooks.putPopupSprite(x + w * 8, y + h * 8, SPRITE_8x8, oam2 + 13)
        hooks.putPopupSprite(x, y + h * 8, SPRITE_8x8, oam2 + 10)

        var j = 1
        while (j < w - 1) {
            hooks.putPopupSprite(x + j * 8, y, SPRITE_16x8, oam2 + 1)
            hooks.putPopupSprite(x + j * 8, y + h * 8, SPRITE_16x8, oam2 + 11)
            j += 2
        }
        while (j < w) {
            hooks.putPopupSprite(x + j * 8, y, SPRITE_8x8, oam2 + 1)
            hooks.putPopupSprite(x + j * 8, y + h * 8, SPRITE_8x8, oam2 + 11)
            j++
        }

        for (i in 1 until h) {
            hooks.putPopupSprite(x, y + i * 8, SPRITE_8x8, oam2 + 4)
            hooks.putPopupSprite(x + w * 8, y + i * 8, SPRITE_8x8, oam2 + 9)
        }

        for (i in 1 until h) {
            var k = 1
            while (k < w - 3) {
                hooks.putPopupSprite(x + k * 8, y + i * 8, SPRITE_32x8, oam2 + 5)
                k += 4
            }
            while (k < w - 1) {
                hooks.putPopupSprite(x + k * 8, y + i * 8, SPRITE_16x8, oam2 + 5)
                k += 2
            }
            while (k < w) {
                hooks.putPopupSprite(x + k * 8, y + i * 8, SPRITE_8x8, oam2 + 5)
                k++
            }
        }
    }

    /**
     * Partially ported from src/prep_itemscreen.c: PrepItemScreen_DpadKeyHandler
     * (unexercised: `L_BUTTON` fast-scroll and vertical scroll-row redraw arms).
     */
    public fun dpadKeyHandler(
        state: PrepItemScreenState,
        hooks: PrepItemScreenHooks,
        repeatedKeys: Int,
        heldKeys: Int,
    ): Boolean {
        val previous = state.hoverUnitIdx
        var keys = repeatedKeys
        state.scrollAmount = 4
        if ((heldKeys and KEY_L) != 0) {
            keys = heldKeys
            state.scrollAmount = 8
        }
        val unitAmount = hooks.getPrepUnitAmount()
        if ((keys and KEY_UP) != 0 && (state.hoverUnitIdx - 3) >= 0) {
            state.hoverUnitIdx -= 3
        }
        if ((keys and KEY_DOWN) != 0 && (state.hoverUnitIdx + 3) < unitAmount) {
            state.hoverUnitIdx += 3
        }
        if ((keys and KEY_LEFT) != 0 && (state.hoverUnitIdx % 3) != 0) {
            state.hoverUnitIdx--
        }
        if ((keys and KEY_RIGHT) != 0 &&
            (state.hoverUnitIdx % 3) < 2 &&
            (state.hoverUnitIdx + 1) < unitAmount
        ) {
            state.hoverUnitIdx++
        }

        if (state.hoverUnitIdx != previous) {
            val hoverYPos = (state.hoverUnitIdx / 3) * 16
            val yMax = if (unitAmount > 0) ((unitAmount - 1) / 3) * 16 else 0
            val cursorX = (state.hoverUnitIdx % 3) * 64 + 24
            if (hoverYPos - state.scrollOffset > 32 && state.scrollOffset + 48 < yMax) {
                hooks.redrawUnitRow((state.scrollOffset ushr 4) + 4)
                hooks.setHandCursorXPos(cursorX)
            } else if (hoverYPos - state.scrollOffset < 16 && state.scrollOffset != 0) {
                hooks.redrawUnitRow((state.scrollOffset ushr 4) - 1)
                hooks.setHandCursorXPos(cursorX)
            } else {
                val cursorY = (state.hoverUnitIdx / 3) * 16 + 4 - state.scrollOffset
                hooks.showHandCursor(cursorX, cursorY, 7, HAND_TILE_BASE)
            }
            hooks.playSoundEffect(SONG_CURSOR)
            return true
        }
        return false
    }

    /**
     * Partially ported from src/prep_itemscreen.c: PrepItemScreen_Loop_MainKeyHandler
     * (unexercised: `R_BUTTON` stat screen branch and invalid-trade `SONG_6C` reject branch).
     */
    public fun loopMainKeyHandler(
        state: PrepItemScreenState,
        hooks: PrepItemScreenHooks,
        newKeys: Int,
        repeatedKeys: Int,
        heldKeys: Int,
    ) {
        if ((state.scrollOffset and 15) != 0) {
            return
        }
        if ((newKeys and KEY_R) != 0) {
            hooks.breakLoop()
            return
        }
        if ((newKeys and KEY_A) != 0) {
            val unitA = hooks.getUnitFromPrepList(state.hoverUnitIdx)
            val unitB = hooks.getUnitFromPrepList(state.selectedUnitIdx)
            val countA = hooks.getUnitItemCount(unitA)
            val countB = hooks.getUnitItemCount(unitB)
            if (state.hoverUnitIdx != state.selectedUnitIdx && (countA > 0 || countB > 0)) {
                hooks.gotoLabel(6)
                hooks.playSoundEffect(SONG_SELECT)
                return
            }
            hooks.playSoundEffect(SONG_ERROR)
            return
        }
        if ((newKeys and KEY_B) != 0) {
            updateFace(state, hooks, slot = 1, unitId = 0, x = 0, y = 0, disp = 0)
            hooks.gotoLabel(2)
            hooks.playSoundEffect(SONG_CANCEL)
            return
        }
        if (dpadKeyHandler(state, hooks, repeatedKeys, heldKeys)) {
            val hoverUnit = hooks.getUnitFromPrepList(state.hoverUnitIdx)
            val selUnit = hooks.getUnitFromPrepList(state.selectedUnitIdx)
            updateFace(
                state,
                hooks,
                slot = 1,
                unitId = hoverUnit,
                x = 180,
                y = 76,
                disp = FACE_DISP_RIGHT,
            )
            drawUnitItems(
                hooks,
                textBaseSlot = 20,
                tileX = 17,
                tileY = 9,
                unitId = hoverUnit,
                flags = 2,
            )
            drawUnitItems(
                hooks,
                textBaseSlot = 15,
                tileX = 2,
                tileY = 9,
                unitId = selUnit,
                flags = 1,
            )
            hooks.enableBgSyncByMask(BG_SYNC_0)
        }
    }

    /**
     * Ported from src/prep_itemscreen.c: StartPrepItemTradeScreen.
     */
    public fun startTradeScreen(state: PrepItemScreenState, hooks: PrepItemScreenHooks) {
        onEnd(state, hooks)
        val unitA = hooks.getUnitFromPrepList(state.selectedUnitIdx)
        val unitB = hooks.getUnitFromPrepList(state.hoverUnitIdx)
        hooks.startTradeScreen(unitA, unitB)
    }

    /**
     * Ported from src/prep_itemscreen.c: PrepItemScreen_OnEnd.
     */
    public fun onEnd(state: PrepItemScreenState, hooks: PrepItemScreenHooks) {
        val unitId = hooks.getUnitFromPrepList(state.hoverUnitIdx)
        hooks.setLatestCharId(hooks.getUnitCharId(unitId))
        updateFace(state, hooks, slot = 0, unitId = 0, x = 0, y = 0, disp = 0)
        updateFace(state, hooks, slot = 1, unitId = 0, x = 0, y = 0, disp = 0)
        hooks.teardownScreenResources()
        hooks.setHBlankInstalled(false)
        state.active = false
    }
}
