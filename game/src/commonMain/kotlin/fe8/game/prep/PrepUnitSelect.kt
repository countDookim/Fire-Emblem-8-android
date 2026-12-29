package fe8.game.prep

/**
 * Host callbacks for [PrepUnitSelect] covering graphics, BG tilemap writes, text, sprites,
 * audio, and sub-screen transitions.
 */
public interface PrepUnitSelectHooks {
    /** Returns `true` when running inside Link Arena (`CheckInLinkArena`). */
    public fun checkInLinkArena(): Boolean = false

    /** Returns the item count held by `unitId` (`GetUnitItemCount`). */
    public fun getUnitItemCount(unitId: Int): Int = 0

    /** Returns the item halfword at `slot` for `unitId`. */
    public fun getUnitItem(unitId: Int, slot: Int): Int = 0

    /** Returns whether `item` is display-usable for `unitId` (`IsItemDisplayUsable`). */
    public fun isItemDisplayUsable(unitId: Int, item: Int): Boolean = true

    /** Returns the remaining uses of `item` (`GetItemUses`). */
    public fun getItemUses(item: Int): Int = item ushr 8

    /** Returns the icon ID for `item` (`GetItemIconId`). */
    public fun getItemIconId(item: Int): Int = 0

    /** Sets up backgrounds for the unit select screen (`SetupBackgrounds`). */
    public fun setupBackgrounds() {}

    /** Enables or disables all display layers (`SetDispEnable`). */
    public fun setDispEnable(enabled: Boolean) {}

    /** Clears BG0, BG1, and BG2 tilemaps (`BG_Fill`). */
    public fun clearBg012() {}

    /** Sets BG0..BG3 layer priorities. */
    public fun setBgPriorities(bg0: Int, bg1: Int, bg2: Int, bg3: Int) {}

    /** Sets scroll position of a BG layer (`BG_SetPosition`). */
    public fun setBgPosition(bg: Int, x: Int, y: Int) {}

    /** Enables BG sync bits (`BG_EnableSyncByMask`). */
    public fun enableBgSyncByMask(mask: Int) {}

    /** Resets color effects (`SetDefaultColorEffects`). */
    public fun setDefaultColorEffects() {}

    /** Resets text font state (`ResetText`). */
    public fun resetText() {}

    /** Initializes text handle `slot` with tile width `width` (`InitText`). */
    public fun initText(slot: Int, width: Int) {}

    /** Clears text handle `slot` (`ClearText`). */
    public fun clearText(slot: Int) {}

    /** Loads UI frames, icons, palettes, BG1, and OBJ graphics (`PrepUnit_InitGfx`). */
    public fun initUnitSelectGraphics() {}

    /** Applies standing unit sprite palettes (`ApplyUnitSpritePalettes`). */
    public fun applyUnitSpritePalettes() {}

    /** Clears OBJ palette bank `palIndex` (`CpuFastFill(0, PAL_OBJ(palIndex), 0x20)`). */
    public fun clearObjPalette(palIndex: Int) {}

    /** Rebuilds standing unit map sprites (`PrepUpdateSMS`). */
    public fun prepUpdateSms() {}

    /** Resets icon graphics (`ResetIconGraphics_`). */
    public fun resetIconGraphics() {}

    /** Fills a BG tilemap rectangle with zero tiles (`TileMap_FillRect`). */
    public fun fillBgTileRect(bg: Int, x: Int, y: Int, w: Int, h: Int, tile: Int) {}

    /** Draws an item icon on BG0 (`DrawIcon`). */
    public fun drawItemIcon(x: Int, y: Int, iconId: Int) {}

    /** Draws a unit-name entry into text slot `textSlot` on BG2. */
    public fun drawUnitName(textSlot: Int, tileX: Int, tileY: Int, color: Int, unitId: Int) {}

    /** Draws an item-name entry into text slot `textSlot` on BG0. */
    public fun drawItemName(textSlot: Int, tileX: Int, tileY: Int, color: Int, item: Int) {}

    /** Draws a number or blank on BG0 (`PutNumberOrBlank`). */
    public fun putNumberOrBlank(tileX: Int, tileY: Int, color: Int, value: Int) {}

    /** Draws a special character glyph on BG0 (`PutSpecialChar`). */
    public fun putSpecialChar(tileX: Int, tileY: Int, color: Int, glyph: Int) {}

    /** Draws a localized string by `msgId` into text slot `textSlot` on BG0. */
    public fun drawStringOnSlot(
        textSlot: Int,
        tileX: Int,
        tileY: Int,
        color: Int,
        xOffset: Int,
        msgId: Int,
    ) {}

    /** Draws the left-panel chibi face, name, LV, and EXP (`PrepUnit_DrawLeftUnitName`). */
    public fun drawLeftUnitName(unitId: Int) {}

    /** Starts the parallel worker drawing SMS and button sprites. */
    public fun startParallelWorker() {}

    /** Resets the system hand cursor (`ResetSysHandCursor`). */
    public fun resetSysHandCursor() {}

    /** Configures hand cursor text shadow (`DisplaySysHandCursorTextShadow`). */
    public fun displaySysHandCursorTextShadow(tileOffset: Int, enable: Int) {}

    /** Positions the system hand cursor (`ShowSysHandCursor`). */
    public fun showSysHandCursor(x: Int, y: Int, shadowType: Int, oamTileOffset: Int) {}

    /** Starts the menu scroll bar (`StartMenuScrollBarExt`). */
    public fun startMenuScrollBarExt(x: Int, y: Int, tileOffset: Int, palBank: Int) {}

    /** Updates the menu scroll bar (`UpdateMenuScrollBarConfig`). */
    public fun updateMenuScrollBarConfig(
        segmentHeight: Int,
        yOffset: Int,
        totalRows: Int,
        visibleRows: Int,
    ) {}

    /** Starts the R-button help prompt sprite (`StartHelpPromptSprite`). */
    public fun startHelpPromptSprite(x: Int, y: Int, palBank: Int) {}

    /** Starts green text cycling (`StartGreenText`). */
    public fun startGreenText() {}

    /** Loads help box graphics (`LoadHelpBoxGfx`). */
    public fun loadHelpBoxGfx(screenAddrBlock: Int, palBank: Int) {}

    /** Restarts the sliding mural background (`RestartMuralBackground`). */
    public fun restartMuralBackground() {}
}

/**
 * Mutable proc fields mirroring `struct ProcPrepUnit` (`include/prepscreen.h`).
 */
public class PrepUnitSelectState(
    /** Number of currently deployed units (`proc->cur_counter`, `+0x29`). */
    public var curCounter: Int = 0,
    /** Maximum deployable units allowed (`proc->max_counter`, `+0x2A`). */
    public var maxCounter: Int = 0,
    /** Previous cursor index in `gPrepUnitList` (`proc->list_num_pre`, `+0x2C`). */
    public var listNumPre: Int = 0,
    /** Current cursor index in `gPrepUnitList` (`proc->list_num_cur`, `+0x2E`). */
    public var listNumCur: Int = 0,
    /** Vertical scroll offset in pixels (`proc->yDiff_cur`, `+0x30`). */
    public var yDiffCur: Int = 0,
    /** Scroll speed in pixels per frame (`proc->scroll_val`, `+0x36`). */
    public var scrollVal: Int = 4,
    /** Blink counter for the Start button sprite (`proc->button_blank`, `+0x37`). */
    public var buttonBlank: Int = 0,
)

/**
 * Battle Preparations unit selection screen (`ProcPrepUnit`) mirroring `src/prep_unitselect.c`.
 */
public class PrepUnitSelect(
    /** Roster state helper (`gPrepUnitList`). */
    public val roster: PrepRoster,
    /** Unit table access used for roster construction and state reads/writes. */
    public val units: PrepUnitAccess,
    /** Host graphics/audio/UI callbacks. */
    public val hooks: PrepUnitSelectHooks = object : PrepUnitSelectHooks {},
) {
    private val autoCapState: PrepAutoCapState = PrepAutoCapState()

    /**
     * Ported from `src/prep_unitselect.c: ProcPrepUnit_OnInit`.
     *
     * Rebuilds `gPrepUnitList`, selects the latest character ID from `gPrepUnitList`,
     * and copies deployment counters and vertical scroll offset from [parent].
     */
    public fun onInit(state: PrepUnitSelectState, parent: PrepAtMenuState) {
        roster.makePrepUnitList(units)
        val latestCharId = roster.prepGetLatestCharId()
        val index = unitGetIndexInPrepList(latestCharId)
        state.listNumCur = index
        state.maxCounter = parent.maxCounter
        state.curCounter = parent.curCounter
        state.yDiffCur = parent.yDiff
        state.listNumPre = index
        state.buttonBlank = 0
    }

    /**
     * Partially ported from `src/prep_unitselect.c: ProcPrepUnit_InitScreen`
     * (graphics, BG tilemap, and sprite rendering delegated to [hooks]).
     *
     * Configures layers, initializes text and graphics, rebuilds standing unit sprites,
     * positions the hand cursor and scroll bar, and draws the initial 6 visible roster rows.
     */
    public fun initScreen(state: PrepUnitSelectState) {
        hooks.setupBackgrounds()
        hooks.setDispEnable(false)
        adjustInitialScroll(state)
        hooks.clearBg012()
        hooks.setBgPriorities(bg0 = 2, bg1 = 2, bg2 = 1, bg3 = 3)
        hooks.setBgPosition(bg = 0, x = 0, y = 0)
        hooks.setBgPosition(bg = 1, x = 0, y = 0)
        hooks.setBgPosition(bg = 2, x = 0, y = state.yDiffCur - 0x18)
        hooks.setBgPosition(bg = 3, x = 0, y = 0)

        initTexts()
        initGfx()
        hooks.enableBgSyncByMask(BG0_SYNC_BIT or BG1_SYNC_BIT or BG2_SYNC_BIT)
        hooks.setDefaultColorEffects()

        initSms(state)
        hooks.startParallelWorker()
        hooks.resetSysHandCursor()
        hooks.displaySysHandCursorTextShadow(tileOffset = 0x600, enable = 1)
        hooks.showSysHandCursor(
            x = (state.listNumCur % 2) * 56 + 0x70,
            y = (state.listNumCur / 2) * 16 + 0x18 - state.yDiffCur,
            shadowType = 7,
            oamTileOffset = 0x800,
        )

        hooks.startMenuScrollBarExt(x = 0xE0, y = 0x20, tileOffset = 0x200, palBank = 2)
        val totalRows = (roster.prepGetUnitAmount() - 1) / 2 + 1
        hooks.updateMenuScrollBarConfig(
            segmentHeight = 0xA,
            yOffset = state.yDiffCur,
            totalRows = totalRows,
            visibleRows = 6,
        )
        hooks.startHelpPromptSprite(x = 0x20, y = 0x8F, palBank = 9)

        val currentUnitId = roster.getUnitFromPrepList(state.listNumCur)
        drawUnitItems(currentUnitId)
        hooks.drawLeftUnitName(currentUnitId)

        val startLine = state.yDiffCur / 0x10
        for (i in 0 until 6) {
            drawUnitListNames(startLine + i)
        }

        drawPickLeftBar(state, redrawHeader = true)
        hooks.startGreenText()
        hooks.loadHelpBoxGfx(screenAddrBlock = 0x29, palBank = 5)
        hooks.restartMuralBackground()
    }

    /**
     * Ported from `src/prep_unitselect.c: PrepUnit_InitTexts`.
     *
     * Allocates 14 unit-name text slots (width 5), 5 item-name slots (width 7),
     * and 3 label slots (`0x13` width 7, `0x14` width 10, `0x15` width 12).
     */
    public fun initTexts() {
        hooks.resetText()
        for (i in 0 until 14) {
            hooks.initText(slot = i, width = 5)
        }
        for (i in 0 until 5) {
            hooks.initText(slot = i + 0x0E, width = 7)
        }
        hooks.initText(slot = 0x13, width = 7)
        hooks.initText(slot = 0x14, width = 10)
        hooks.initText(slot = 0x15, width = 12)
    }

    /**
     * Partially ported from `src/prep_unitselect.c: PrepUnit_InitGfx`
     * (decompressions and palette copies delegated to [hooks]).
     */
    public fun initGfx() {
        hooks.initUnitSelectGraphics()
    }

    /**
     * Ported from `src/prep_unitselect.c: PrepUnit_InitSMS`.
     *
     * Applies unit sprite palettes, clears OBJ palette `0x0B`, rebuilds `gPrepUnitList`,
     * auto-caps deployed units against [state], and updates standing unit sprites.
     */
    public fun initSms(state: PrepUnitSelectState) {
        hooks.applyUnitSpritePalettes()
        hooks.clearObjPalette(0x0B)
        roster.makePrepUnitList(units)
        autoCapState.curCounter = state.curCounter
        autoCapState.maxCounter = state.maxCounter
        autoCapState.unitCount = 0
        roster.prepAutoCapDeployUnits(units, autoCapState)
        hooks.prepUpdateSms()
    }

    /**
     * Partially ported from `src/prep_unitselect.c: PrepUnit_DrawUnitListNames`
     * (unexercised: `CheckInLinkArena()` arm).
     *
     * Draws up to 2 unit names on roster row [line] into BG2 using the 14-slot rolling
     * text buffer (`line % 7`). Force-deployed units render green, undeployed render gray,
     * and regular deployed units render white.
     */
    public fun drawUnitListNames(line: Int) {
        val baseIndex = line * 2
        val wrappedLine = line % 7
        val unitAmount = roster.prepGetUnitAmount()
        val inLinkArena = hooks.checkInLinkArena()

        for (col in 0 until 2) {
            val listIndex = baseIndex + col
            if (listIndex >= unitAmount) continue
            val unitId = roster.getUnitFromPrepList(listIndex)
            val charId = units.charId(unitId)
            val unitState = units.state(unitId)

            val color = when {
                !inLinkArena && roster.isCharacterForceDeployed(charId) -> TEXT_COLOR_SYSTEM_GREEN
                (unitState and PrepRoster.US_NOT_DEPLOYED) != 0 -> TEXT_COLOR_SYSTEM_GRAY
                else -> TEXT_COLOR_SYSTEM_WHITE
            }

            val textSlot = wrappedLine * 2 + col
            hooks.clearText(textSlot)
            hooks.drawUnitName(
                textSlot = textSlot,
                tileX = 0x10 + col * 7,
                tileY = baseIndex % 0x20,
                color = color,
                unitId = unitId,
            )
        }
        hooks.enableBgSyncByMask(BG2_SYNC_BIT)
    }

    /**
     * Ported from `src/prep_unitselect.c: PrepUnit_DrawPickLeftBar`.
     *
     * Draws the remaining-slot count and `cur / max` deployment counter on BG0.
     * When [redrawHeader] is `true`, also draws the header labels (`0x5A1`, `0x5A2`).
     */
    public fun drawPickLeftBar(state: PrepUnitSelectState, redrawHeader: Boolean) {
        if (redrawHeader) {
            hooks.clearText(0x15)
            hooks.drawStringOnSlot(0x15, 0x0D, 0x01, TEXT_COLOR_SYSTEM_WHITE, 6, 0x5A1)
            hooks.drawStringOnSlot(0x15, 0x0D, 0x01, TEXT_COLOR_SYSTEM_WHITE, 0x29, 0x5A2)
        }

        val isFull = state.curCounter == state.maxCounter
        hooks.fillBgTileRect(bg = 0, x = 0x10, y = 0x01, w = 1, h = 1, tile = 0)
        hooks.putNumberOrBlank(
            tileX = 0x11,
            tileY = 0x01,
            color = if (isFull) TEXT_COLOR_SYSTEM_GRAY else TEXT_COLOR_SYSTEM_BLUE,
            value = state.maxCounter - state.curCounter,
        )

        hooks.fillBgTileRect(bg = 0, x = 0x18, y = 0x01, w = 4, h = 1, tile = 0)
        hooks.putNumberOrBlank(
            tileX = 0x19,
            tileY = 0x01,
            color = if (isFull) TEXT_COLOR_SYSTEM_GREEN else TEXT_COLOR_SYSTEM_BLUE,
            value = state.curCounter,
        )
        hooks.putSpecialChar(0x1A, 0x01, TEXT_COLOR_SYSTEM_WHITE, TEXT_SPECIAL_SLASH)
        hooks.putNumberOrBlank(
            tileX = 0x1C,
            tileY = 0x01,
            color = if (isFull) TEXT_COLOR_SYSTEM_GREEN else TEXT_COLOR_SYSTEM_BLUE,
            value = state.maxCounter,
        )
        hooks.enableBgSyncByMask(BG0_SYNC_BIT)
    }

    /**
     * Ported from `src/prep_unitselect.c: PrepUnit_DrawUnitItems`.
     *
     * Clears the left inventory panel on BG0 and draws each item's icon, name, and uses.
     */
    public fun drawUnitItems(unitId: Int) {
        hooks.resetIconGraphics()
        hooks.fillBgTileRect(bg = 0, x = 1, y = 5, w = 0x0B, h = 0x0A, tile = 0)

        val count = hooks.getUnitItemCount(unitId)
        for (i in 0 until count) {
            val item = hooks.getUnitItem(unitId, i)
            val usable = hooks.isItemDisplayUsable(unitId, item)
            val tileY = 5 + 2 * i

            hooks.drawItemIcon(x = 1, y = tileY, iconId = hooks.getItemIconId(item))
            hooks.clearText(i + 0x0E)
            hooks.drawItemName(
                textSlot = i + 0x0E,
                tileX = 3,
                tileY = tileY,
                color = if (usable) TEXT_COLOR_SYSTEM_WHITE else TEXT_COLOR_SYSTEM_GRAY,
                item = item,
            )
            hooks.putNumberOrBlank(
                tileX = 11,
                tileY = tileY,
                color = if (usable) TEXT_COLOR_SYSTEM_BLUE else TEXT_COLOR_SYSTEM_GRAY,
                value = hooks.getItemUses(item),
            )
        }
        hooks.enableBgSyncByMask(BG0_SYNC_BIT)
    }

    private fun unitGetIndexInPrepList(charId: Int): Int {
        val amount = roster.prepGetUnitAmount()
        for (i in 0 until amount) {
            val unitId = roster.getUnitFromPrepList(i)
            if (units.charId(unitId) == charId) return i
        }
        return 0
    }

    private fun adjustInitialScroll(state: PrepUnitSelectState) {
        val amt = (roster.prepGetUnitAmount() - 1) ushr 1
        val lst = state.listNumCur / 2
        val dif = state.yDiffCur / 16
        val needsScroll = (dif > 0 && lst <= dif) || (dif + 5 < amt && lst >= dif + 5)
        if (!needsScroll) return

        if (lst <= dif) {
            state.yDiffCur = if (lst == 0) 0 else (lst - 1) * 16
            return
        }
        state.yDiffCur = if (lst == amt) (lst - 5) * 16 else (lst - 4) * 16
    }

    /** Constants matching `include/hardware.h` and `include/fontgrp.h`. */
    public companion object {
        /** BG0 tilemap sync bit (`BG0_SYNC_BIT`). */
        public const val BG0_SYNC_BIT: Int = 1 shl 0
        /** BG1 tilemap sync bit (`BG1_SYNC_BIT`). */
        public const val BG1_SYNC_BIT: Int = 1 shl 1
        /** BG2 tilemap sync bit (`BG2_SYNC_BIT`). */
        public const val BG2_SYNC_BIT: Int = 1 shl 2
        /** System white text palette index (`TEXT_COLOR_SYSTEM_WHITE`). */
        public const val TEXT_COLOR_SYSTEM_WHITE: Int = 0
        /** System gray text palette index (`TEXT_COLOR_SYSTEM_GRAY`). */
        public const val TEXT_COLOR_SYSTEM_GRAY: Int = 1
        /** System blue text palette index (`TEXT_COLOR_SYSTEM_BLUE`). */
        public const val TEXT_COLOR_SYSTEM_BLUE: Int = 2
        /** System green text palette index (`TEXT_COLOR_SYSTEM_GREEN`). */
        public const val TEXT_COLOR_SYSTEM_GREEN: Int = 4
        /** Special glyph ID for slash (`TEXT_SPECIAL_SLASH`). */
        public const val TEXT_SPECIAL_SLASH: Int = 0x16
    }
}
