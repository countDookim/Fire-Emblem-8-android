package fe8.game.prep

/**
 * Host callbacks for [PrepAtMenu] covering graphics, audio, submenu dispatch, and chapter config.
 */
public interface PrepAtMenuHooks {
    public fun checkInLinkArena(): Boolean = false
    public fun getChapterAllyUnitCount(): Int = 10
    public fun canPrepScreenCheckMap(): Boolean = true
    public fun canPrepScreenSave(): Boolean = true
    public fun addSupportMenuItem(menu: PrepMenuProc, state: PrepAtMenuState) {}
    public fun reorderPlayerUnitsBasedOnDeployment() {}
    public fun setupPrepScreenGraphics() {}
    public fun startPrepScreenSpriteDraw() {}
    public fun restartMuralBackground() {}
    public fun drawChapterGoal() {}
    public fun startChapterStatusFromPrep() {}
    public fun startPrepItemScreen() {}
    public fun startPrepUnitScreen() {}
    public fun startFortuneSubMenu() {}
    public fun startPrepSaveScreen() {}
    public fun startBgmVolumeChange(from: Int, to: Int, duration: Int) {}
    public fun changeBgm(songId: Int) {}
    public fun playSoundEffect(songId: Int) {}
    public fun startHelpBox(x: Int, y: Int, msgId: Int) {}
    public fun closeHelpBox() {}
    public fun countSupportSubmenuItems(mask: Int): Int = 0
    public fun resolveSupportSubmenuItem(handPos: Int, mask: Int): Int = 0
    public fun onGotoLabel(label: Int) {}
    public fun onEndDescHandler() {}
}

/**
 * Mutable proc fields mirroring `struct ProcAtMenu` (`src/prep_atmenu.c`).
 */
public class PrepAtMenuState(
    public var xDiff: Int = 0,
    public var yDiff: Int = 0,
    public var curCounter: Int = 0,
    public var maxCounter: Int = 0,
    public var unitCount: Int = 0,
    public var unk2F: Int = 0,
    public var unk30: Int = 0,
    public var unk31: Int = 0,
    public var unk32: Int = 0,
    public var state: Int = 0,
    public var doHelp: Boolean = false,
    public var endPrep: Boolean = false,
    public var curCmd: Int = 0,
    public var handPos: Int = 0,
    public var lastMenuIndex: Int = 0,
    public var active: Boolean = false,
    public var lastLabel: Int = -1,
)

/**
 * Battle Preparations main menu (`ProcScr_AtMenu`) logic mirroring `src/prep_atmenu.c` and
 * `InitPrepScreenMainMenu` in `src/prepscreen.c`.
 */
public class PrepAtMenu(
    public val roster: PrepRoster,
    public val menu: PrepMenuProc,
    private val hooks: PrepAtMenuHooks = DefaultHooks,
) {
    /** Active `ProcAtMenu` state. */
    public val state: PrepAtMenuState = PrepAtMenuState()

    /** Reusable counter struct passed to [PrepRoster.prepAutoCapDeployUnits]. */
    private val autoCapState: PrepAutoCapState = PrepAutoCapState()

    /**
     * Ported from `src/prep_atmenu.c: StartPrepAtMenu`.
     *
     * Starts `ProcScr_AtMenu` on `PROC_TREE_3`.
     */
    public fun startPrepAtMenu() {
        state.active = true
        state.lastLabel = 0
    }

    /**
     * Ported from `src/prep_atmenu.c: PrepAtMenu_OnInit`.
     *
     * Resets latest character ID, scroll offsets, deploy cap, and menu state fields.
     */
    public fun prepAtMenuOnInit() {
        roster.prepSetLatestCharId(0)
        state.xDiff = 0
        state.yDiff = 0
        state.maxCounter = if (hooks.checkInLinkArena()) 5 else hooks.getChapterAllyUnitCount()
        state.unk30 = 0
        state.unk31 = 0
        state.unk32 = 0
        state.state = 0
        state.doHelp = false
        state.endPrep = false
        state.curCmd = 0
        state.handPos = 0
    }

    /**
     * Ported from `src/prep_atmenu.c: AtMenu_Reinitialize`.
     *
     * Rebuilds `gPrepUnitList`, auto-caps deployed units, reorders player units, initializes the
     * main menu via [initPrepScreenMainMenu], and refreshes prep visuals.
     */
    public fun atMenuReinitialize(units: PrepUnitAccess) {
        hooks.setupPrepScreenGraphics()
        roster.makePrepUnitList(units)
        autoCapState.maxCounter = state.maxCounter
        roster.prepAutoCapDeployUnits(units, autoCapState)
        state.curCounter = autoCapState.curCounter
        state.maxCounter = autoCapState.maxCounter
        state.unitCount = autoCapState.unitCount
        hooks.reorderPlayerUnitsBasedOnDeployment()
        initPrepScreenMainMenu()
        hooks.startPrepScreenSpriteDraw()
        hooks.restartMuralBackground()
        hooks.drawChapterGoal()
        val activeCmd = menu.cmds[menu.curIndex]
        state.lastMenuIndex = activeCmd?.index ?: 0
    }

    /**
     * Ported from `src/prepscreen.c: InitPrepScreenMainMenu`.
     *
     * Starts `ProcPrepMenu`, populates the standard or Link Arena items, sets position `(1, 6)`
     * (or `(1, 5)` in Link Arena), and selects `state.curCmd`.
     */
    public fun initPrepScreenMainMenu() {
        menu.startPrepScreenMenu()
        if (!hooks.checkInLinkArena()) {
            menu.setPrepScreenMenuItem(PREP_MAINMENU_UNIT, { state.state = 1 }, COLOR_WHITE, MSG_UNIT, 0)
            menu.setPrepScreenMenuItem(PREP_MAINMENU_ITEM, { state.state = 2 }, COLOR_WHITE, MSG_ITEM, 0)
            hooks.addSupportMenuItem(menu, state)
            val checkMapColor = if (hooks.canPrepScreenCheckMap()) COLOR_WHITE else COLOR_GRAY
            menu.setPrepScreenMenuItem(PREP_MAINMENU_CHECKMAP, { state.state = 5 }, checkMapColor, MSG_CHECKMAP, 0)
            val saveColor = if (hooks.canPrepScreenSave()) COLOR_WHITE else COLOR_GRAY
            menu.setPrepScreenMenuItem(PREP_MAINMENU_SAVE, { state.state = 3 }, saveColor, MSG_SAVE, 0)
        } else {
            menu.setPrepScreenMenuItem(PREP_MAINMENU_UNIT, { state.state = 1 }, COLOR_WHITE, MSG_UNIT, 0)
            menu.setPrepScreenMenuItem(PREP_MAINMENU_ITEM, { state.state = 2 }, COLOR_WHITE, MSG_ITEM, 0)
            menu.setPrepScreenMenuItem(PREP_MAINMENU_UNK3, null, COLOR_WHITE, MSG_LINK_ARENA_UNK3, 0)
        }
        val x = 1
        val y = if (hooks.checkInLinkArena()) 5 else 6
        menu.setPrepScreenMenuPosition(x, y)
        menu.setPrepScreenMenuSelectedItem(state.curCmd)
    }

    /**
     * Ported from `src/prep_atmenu.c: AtMenu_CtrlLoop`.
     *
     * Processes one frame of the Support/Fortune submenu cursor loop inside `ProcScr_AtMenu`.
     */
    public fun atMenuCtrlLoop(newKeys: Int, repeatedKeys: Int) {
        val prevHand = state.handPos
        val xPos = 0x1C
        val yPos = state.handPos * 16 + 0x30

        if (state.doHelp) {
            if (((PrepMenuProc.R_BUTTON or PrepMenuProc.B_BUTTON) and newKeys) != 0) {
                hooks.closeHelpBox()
                state.doHelp = false
            }
            return
        }

        if ((PrepMenuProc.A_BUTTON and newKeys) != 0) {
            hooks.playSoundEffect(PrepMenuProc.SONG_SELECT)
            if (hooks.resolveSupportSubmenuItem(state.handPos, state.unk2F) == 2) {
                hooks.changeBgm(SONG_BONDS)
            }
            state.state = 4
            gotoLabel(8)
            return
        }

        if ((PrepMenuProc.R_BUTTON and newKeys) != 0) {
            state.doHelp = true
            val item = hooks.resolveSupportSubmenuItem(state.handPos, state.unk2F)
            val msgId = when (item) {
                0 -> MSG_SUPPORT_HELP_0
                1 -> MSG_SUPPORT_HELP_1
                2 -> MSG_SUPPORT_HELP_2
                else -> MSG_SUPPORT_HELP_3
            }
            hooks.startHelpBox(xPos, yPos, msgId)
            return
        }

        if ((PrepMenuProc.B_BUTTON and newKeys) != 0) {
            hooks.playSoundEffect(PrepMenuProc.SONG_CANCEL)
            gotoLabel(1)
            return
        }

        val count = hooks.countSupportSubmenuItems(state.unk2F)
        if ((PrepMenuProc.DPAD_UP and repeatedKeys) != 0) {
            if (state.handPos > 0) {
                state.handPos -= 1
            } else if ((PrepMenuProc.DPAD_UP and newKeys) != 0 && count > 0) {
                state.handPos = count - 1
            }
        }
        if ((PrepMenuProc.DPAD_DOWN and repeatedKeys) != 0) {
            if (state.handPos < count - 1) {
                state.handPos += 1
            } else if ((PrepMenuProc.DPAD_DOWN and newKeys) != 0) {
                state.handPos = 0
            }
        }
        if (prevHand != state.handPos) {
            hooks.playSoundEffect(PrepMenuProc.SONG_CURSOR_UD)
        }
    }

    /**
     * Ported from `src/prep_atmenu.c: AtMenuSetUnitStateAndEndFlag`.
     *
     * Clears `US_BIT25` on all valid player units (`1..63`) and sets `proc->end_prep = 1`.
     */
    public fun atMenuSetUnitStateAndEndFlag(units: PrepUnitAccess) {
        for (i in 1 until 64) {
            if (!units.isValid(i)) continue
            units.setState(i, units.state(i) and US_BIT25.inv())
        }
        state.endPrep = true
    }

    /**
     * Ported from `src/prep_atmenu.c: AtMenu_StartSubmenu`.
     *
     * Ends any active description handler and dispatches the submenu matching [PrepAtMenuState.state].
     */
    public fun atMenuStartSubmenu() {
        hooks.onEndDescHandler()
        when (state.state) {
            1 -> hooks.startPrepUnitScreen()
            2 -> hooks.startPrepItemScreen()
            3 -> hooks.startPrepSaveScreen()
            4 -> hooks.startFortuneSubMenu()
            5 -> hooks.startChapterStatusFromPrep()
        }
    }

    /**
     * Ported from `src/prep_atmenu.c: AtMenu_OnSubmenuEnd`.
     *
     * Restores BGM volume after Save (`state == 3`), routes back to label 7 (Save) or label 9
     * (all other submenus), and resets `proc->state = 0`.
     */
    public fun atMenuOnSubmenuEnd() {
        if (state.state == 3) {
            hooks.startBgmVolumeChange(0x80, 0x100, 0x20)
        }
        when (state.state) {
            3 -> gotoLabel(7)
            1, 2, 4, 5 -> gotoLabel(9)
        }
        state.state = 0
    }

    private fun gotoLabel(label: Int) {
        state.lastLabel = label
        hooks.onGotoLabel(label)
    }

    private object DefaultHooks : PrepAtMenuHooks

    public companion object {
        public const val PREP_MAINMENU_UNIT: Int = 0
        public const val PREP_MAINMENU_ITEM: Int = 1
        public const val PREP_MAINMENU_SAVE: Int = 2
        public const val PREP_MAINMENU_UNK3: Int = 3
        public const val PREP_MAINMENU_SUPPORT: Int = 4
        public const val PREP_MAINMENU_CHECKMAP: Int = 7

        public const val COLOR_WHITE: Int = 0
        public const val COLOR_GRAY: Int = 1

        public const val MSG_UNIT: Int = 0x574
        public const val MSG_ITEM: Int = 0x576
        public const val MSG_SUPPORT: Int = 0x577
        public const val MSG_CHECKMAP: Int = 0x578
        public const val MSG_SAVE: Int = 0x579
        public const val MSG_LINK_ARENA_UNK3: Int = 0x75C

        public const val MSG_SUPPORT_HELP_0: Int = 0x5B8
        public const val MSG_SUPPORT_HELP_1: Int = 0x5B9
        public const val MSG_SUPPORT_HELP_2: Int = 0x5BA
        public const val MSG_SUPPORT_HELP_3: Int = 0x57F

        public const val US_BIT25: Int = 1 shl 25
        public const val SONG_BONDS: Int = 0x39
    }
}
