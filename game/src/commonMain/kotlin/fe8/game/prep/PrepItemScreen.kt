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
    public fun updateMenuScrollBar(x: Int, y: Int, vramTile: Int, pal: Int, offset: Int, rows: Int) {}

    /** Starts the mural background and standing unit map sprites (`RestartMuralBackground`, etc.). */
    public fun initMuralAndUnitSprites() {}

    /** Positions the active UI cursor hand (`SetUiCursorHandConfig`). */
    public fun setUiCursorHandConfig(idx: Int, x: Int, y: Int, kind: Int) {}
}

/** Mutable state for `DrawFundsSpriteProc` (`src/prep_itemscreen.c`). */
public class PrepFundsSpriteState(
    public var x: Int = 0,
    public var y: Int = 0,
    public var pal: Int = 0,
    public var visible: Boolean = false,
)

/** Mutable state for `DrawPrepUnitInfoBgProc` (`src/prep_itemscreen.c`). */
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
    private const val FACE_DISP_LEFT: Int = 0x0502 or 0x0001 // FACE_96x80_FLIPPED | FLIPPED | HLAYER4 | BLEND
    private const val BG_SYNC_0: Int = 1
    private const val BG_SYNC_012: Int = 7

    /**
     * Ported from `src/prep_itemscreen.c: StartPrepItemScreen`.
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
     * Ported from `src/prep_itemscreen.c: PrepItemScreen_Init`.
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
     * Ported from `src/prep_itemscreen.c: PrepItemScreen_OnHBlank`.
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
     * Ported from `src/prep_itemscreen.c: StartDrawPrepFundsSprite`.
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
     * Ported from `src/prep_itemscreen.c: StartDrawPrepUnitInfoBgSprites`.
     */
    public fun startDrawPrepUnitInfoBgSprites(state: PrepItemScreenState) {
        state.unitInfoBg.visible = false
        state.unitInfoBg.x = 0
        state.unitInfoBg.y = 0
    }

    /**
     * Ported from `src/prep_itemscreen.c: PrepItemScreen_DrawFunds`.
     */
    public fun drawFunds(state: PrepItemScreenState, hooks: PrepItemScreenHooks) {
        hooks.drawFundsText(19, 17, hooks.getPartyGoldAmount(), TEXT_SPECIAL_G)
        state.fundsSprite.visible = true
        state.fundsSprite.x = FUNDS_X
        state.fundsSprite.y = FUNDS_Y
        hooks.enableBgSyncByMask(BG_SYNC_0)
    }

    /**
     * Partially ported from `src/prep_itemscreen.c: PrepItemScreen_SetupGfx`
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
     * Ported from `src/prep_itemscreen.c: UpdatePrepItemScreenFace`.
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
}
