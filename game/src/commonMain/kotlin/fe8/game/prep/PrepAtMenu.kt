package fe8.game.prep

/**
 * Host callbacks for [PrepAtMenu] covering graphics, audio, submenu dispatch, and chapter config.
 */
public interface PrepAtMenuHooks {
    /** Returns `true` when running inside Link Arena (`CheckInLinkArena`). */
    public fun checkInLinkArena(): Boolean = false
    /** Returns the chapter deployable ally limit (`GetChapterAllyUnitCount`). */
    public fun getChapterAllyUnitCount(): Int = 10
    /** Returns `true` if viewing the map is allowed (`CanPrepScreenCheckMap`). */
    public fun canPrepScreenCheckMap(): Boolean = true
    /** Returns `true` if saving from preparations is allowed (`CanPrepScreenSave`). */
    public fun canPrepScreenSave(): Boolean = true
    /**
     * Adds the Support/Fortune menu item when available (`AtMenu_AddPrepScreenSupportMenuItem`).
     */
    public fun addSupportMenuItem(menu: PrepMenuProc, state: PrepAtMenuState) {}
    /** Reorders player units by deployment state (`ReorderPlayerUnitsBasedOnDeployment`). */
    public fun reorderPlayerUnitsBasedOnDeployment() {}
    /** Sets up BG/text/UI graphics during `AtMenu_Reinitialize`. */
    public fun setupPrepScreenGraphics() {}
    /** Starts `ProcScr_PrepScreenSpriteDraw`. */
    public fun startPrepScreenSpriteDraw() {}
    /** Restarts the sliding mural background (`RestartMuralBackground`). */
    public fun restartMuralBackground() {}
    /** Draws the chapter goal sprite text (`Prep_DrawChapterGoal`). */
    public fun drawChapterGoal() {}
    /** Opens the Chapter Status screen (`StartChapterStatusScreen_FromPrep`). */
    public fun startChapterStatusFromPrep() {}
    /** Opens the Prep Items screen (`StartPrepItemScreen`). */
    public fun startPrepItemScreen() {}
    /** Opens the Prep Unit Select screen (`ProcScr_PrepUnitScreen`). */
    public fun startPrepUnitScreen() {}
    /**
     * Opens the Support/Fortune submenu (`StartFortuneSubMenu`).
     */
    public fun startFortuneSubMenu() {}
    /** Opens the Prep Save screen (`StartPrepSaveScreen`). */
    public fun startPrepSaveScreen() {}
    /** Clears BG0/BG1 tilemap rect `(0, 0, 0xC, 0x13)` in `InitPrepScreenMainMenu`. */
    public fun clearPrepMenuTilemaps() {}
    /** Blinks the Start button sprite (`PrepSpriteDraw_BlinkButtonStart`). */
    public fun blinkButtonStart() {}
    /** Blinks the B button sprite (`PrepSpriteDraw_BlinkButtonB`). */
    public fun blinkButtonB() {}
    /** Cleans up Support submenu and restores main menu BG1 tiles (`AtMenu_CtrlLoop` B arm). */
    public fun cleanupAndRestoreMainMenu() {}
    /** Breaks the active repeat loop (`Proc_Break`). */
    public fun onBreakProc() {}
    /** Smoothly changes BGM volume (`StartBgmVolumeChange`). */
    public fun startBgmVolumeChange(from: Int, to: Int, duration: Int) {}
    /** Changes active BGM track (`ChangeBgm`). */
    public fun changeBgm(songId: Int) {}
    /** Plays a sound effect by song ID (`PlaySoundEffect`). */
    public fun playSoundEffect(songId: Int) {}
    /** Opens an R-button help box (`StartHelpBox`). */
    public fun startHelpBox(x: Int, y: Int, msgId: Int) {}
    /** Closes the active help box (`CloseHelpBox`). */
    public fun closeHelpBox() {}
    /** Counts enabled Support submenu items (`sub_80950C4`). */
    public fun countSupportSubmenuItems(mask: Int): Int = 0
    /** Resolves a Support submenu cursor slot to its item index (`sub_8095094`). */
    public fun resolveSupportSubmenuItem(handPos: Int, mask: Int): Int = 0
    /** Jumps `ProcScr_AtMenu` to a proc label (`Proc_Goto`). */
    public fun onGotoLabel(label: Int) {}
    /** Ends the active description handler proc (`sub_8095C2C`). */
    public fun onEndDescHandler() {}
}

/**
 * Mutable proc fields mirroring `struct ProcAtMenu` (`src/prep_atmenu.c`).
 */
public class PrepAtMenuState(
    /** Horizontal scroll offset (`proc->xDiff`). */
    public var xDiff: Int = 0,
    /** Vertical scroll offset (`proc->yDiff`). */
    public var yDiff: Int = 0,
    /** Currently deployed unit count (`proc->cur_counter`). */
    public var curCounter: Int = 0,
    /** Maximum deployable units (`proc->max_counter`). */
    public var maxCounter: Int = 0,
    /** Total roster unit count (`proc->unit_count`). */
    public var unitCount: Int = 0,
    /** Support submenu availability bitmask (`proc->unk_2F`). */
    public var unk2F: Int = 0,
    /** Auxiliary byte `proc->unk_30`. */
    public var unk30: Int = 0,
    /** Auxiliary byte `proc->unk_31`. */
    public var unk31: Int = 0,
    /** Auxiliary byte `proc->unk_32`. */
    public var unk32: Int = 0,
    /**
     * Active submenu dispatch ID (`proc->state`: 1=unit, 2=item, 3=save, 4=support, 5=status).
     */
    public var state: Int = 0,
    /** Whether the R-button help box is open (`proc->do_help`). */
    public var doHelp: Boolean = false,
    /** Whether preparations are ending to start battle (`proc->end_prep`). */
    public var endPrep: Boolean = false,
    /** Last selected main menu command ID (`proc->cur_cmd`). */
    public var curCmd: Int = 0,
    /** Active Support submenu cursor slot (`proc->hand_pos`). */
    public var handPos: Int = 0,
    /** Last tracked main menu item index (`proc->unk_35`). */
    public var lastMenuIndex: Int = 0,
    /** Whether `ProcScr_AtMenu` is currently active. */
    public var active: Boolean = false,
    /** Most recent `Proc_Goto` label reached by `ProcScr_AtMenu`. */
    public var lastLabel: Int = -1,
)

/**
 * Battle Preparations main menu (`ProcScr_AtMenu`) logic mirroring `src/prep_atmenu.c` and
 * `InitPrepScreenMainMenu` in `src/prepscreen.c`.
 */
public class PrepAtMenu(
    /** Roster state helper (`gPrepUnitList`). */
    public val roster: PrepRoster,
    /** Generic menu proc driving the main menu choices. */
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
     * Partially ported from `src/prep_atmenu.c: AtMenu_Reinitialize`
     * (unexercised: Link Arena BG1 layout; graphics, BG, and description setup delegated to hooks).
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
     * Partially ported from `src/prepscreen.c: InitPrepScreenMainMenu`
     * (unexercised: Link Arena and disabled CheckMap/Save arms).
     *
     * Starts `ProcPrepMenu`, populates the standard or Link Arena items with exact callbacks
     * (`src/prepscreen.c:167-235`), registers `onPressB`/`onPressStart`, clears the BG0/BG1
     * tilemap rect `(0, 0, 0xC, 0x13)`, sets position `(1, 6)` (or `(1, 5)` in Link Arena),
     * and selects `state.curCmd`.
     */
    public fun initPrepScreenMainMenu() {
        menu.startPrepScreenMenu()
        if (!hooks.checkInLinkArena()) {
            menu.setPrepScreenMenuItem(
                PREP_MAINMENU_UNIT,
                {
                    state.state = 1
                    gotoLabel(0xA)
                },
                COLOR_WHITE,
                MSG_UNIT,
                0,
            )
            menu.setPrepScreenMenuItem(
                PREP_MAINMENU_ITEM,
                {
                    state.state = 2
                    gotoLabel(0xA)
                },
                COLOR_WHITE,
                MSG_ITEM,
                0,
            )
            hooks.addSupportMenuItem(menu, state)
            val checkMapColor = if (hooks.canPrepScreenCheckMap()) COLOR_WHITE else COLOR_GRAY
            menu.setPrepScreenMenuItem(
                PREP_MAINMENU_CHECKMAP,
                { gotoLabel(0x5) },
                checkMapColor,
                MSG_CHECKMAP,
                0,
            )
            val saveColor = if (hooks.canPrepScreenSave()) COLOR_WHITE else COLOR_GRAY
            menu.setPrepScreenMenuItem(
                PREP_MAINMENU_SAVE,
                {
                    hooks.playSoundEffect(PrepMenuProc.SONG_SELECT)
                    state.state = 3
                    gotoLabel(0x8)
                },
                saveColor,
                MSG_SAVE,
                0,
            )
        } else {
            menu.setPrepScreenMenuItem(
                PREP_MAINMENU_UNIT,
                {
                    state.state = 1
                    gotoLabel(0xA)
                },
                COLOR_WHITE,
                MSG_UNIT,
                0,
            )
            menu.setPrepScreenMenuItem(
                PREP_MAINMENU_ITEM,
                {
                    state.state = 2
                    gotoLabel(0xA)
                },
                COLOR_WHITE,
                MSG_ITEM,
                0,
            )
            menu.setPrepScreenMenuItem(
                PREP_MAINMENU_UNK3,
                { gotoLabel(0x5) },
                COLOR_WHITE,
                MSG_LINK_ARENA_UNK3,
                0,
            )
        }
        menu.onPressB = ::onPressB
        menu.onPressStart = ::onPressStart
        hooks.clearPrepMenuTilemaps()
        val x = 1
        val y = if (hooks.checkInLinkArena()) 5 else 6
        menu.setPrepScreenMenuPosition(x, y)
        menu.setPrepScreenMenuSelectedItem(state.curCmd)
    }

    private fun onPressB(): Boolean {
        if (hooks.checkInLinkArena()) {
            gotoLabel(0x5)
            return true
        }
        if (!hooks.canPrepScreenCheckMap()) {
            return false
        }
        hooks.blinkButtonB()
        gotoLabel(0x5)
        return true
    }

    private fun onPressStart(): Boolean {
        if (state.curCounter == 0) {
            return false
        }
        hooks.blinkButtonStart()
        gotoLabel(0xB)
        return true
    }

    /**
     * Transcribed from `src/prep_atmenu.c: AtMenu_CtrlLoop`
     * (not verified: Support/Fortune submenu not entered in `ram_trace_prep_main_menu`).
     *
     * Processes one frame of the Support/Fortune submenu cursor loop inside `ProcScr_AtMenu`.
     */
    public fun atMenuCtrlLoop(newKeys: Int, repeatedKeys: Int) {
        val prevHand = state.handPos
        val xPos = 0x1C
        var yPos = state.handPos * 16 + 0x30

        if (state.doHelp) {
            if (((PrepMenuProc.R_BUTTON or PrepMenuProc.B_BUTTON) and newKeys) != 0) {
                hooks.closeHelpBox()
                state.doHelp = false
                return
            }
        } else {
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
                hooks.startHelpBox(xPos, yPos, supportHelpMsgId(state.handPos))
                return
            }

            if ((PrepMenuProc.B_BUTTON and newKeys) != 0) {
                hooks.cleanupAndRestoreMainMenu()
                menu.setPrepScreenMenuPosition(1, 6)
                hooks.playSoundEffect(PrepMenuProc.SONG_CANCEL)
                hooks.onBreakProc()
                return
            }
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
            yPos = state.handPos * 16 + 0x30
            if (state.doHelp) {
                hooks.startHelpBox(xPos, yPos, supportHelpMsgId(state.handPos))
            }
            menu.handX = xPos
            menu.handY = yPos
            hooks.playSoundEffect(PrepMenuProc.SONG_CURSOR_UD)
        }
    }

    private fun supportHelpMsgId(handPos: Int): Int {
        val item = hooks.resolveSupportSubmenuItem(handPos, state.unk2F)
        return when (item) {
            0 -> MSG_SUPPORT_HELP_0
            1 -> MSG_SUPPORT_HELP_1
            2 -> MSG_SUPPORT_HELP_2
            else -> MSG_SUPPORT_HELP_3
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
     * Partially ported from `src/prep_atmenu.c: AtMenu_StartSubmenu`
     * (unexercised: `state == 2/3/4/5` arms).
     *
     * Ends any active description handler and dispatches the submenu matching
     * [PrepAtMenuState.state].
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
     * Partially ported from `src/prep_atmenu.c: AtMenu_OnSubmenuEnd`
     * (unexercised: `state == 2/3/4/5` arms).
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

    /** Menu item IDs, color indices, message IDs, unit flag, and BGM constants. */
    public companion object {
        /** Unit selection command (`PREP_MAINMENU_UNIT`). */
        public const val PREP_MAINMENU_UNIT: Int = 0
        /** Item management command (`PREP_MAINMENU_ITEM`). */
        public const val PREP_MAINMENU_ITEM: Int = 1
        /** Save command (`PREP_MAINMENU_SAVE`). */
        public const val PREP_MAINMENU_SAVE: Int = 2
        /** Link Arena command slot (`PREP_MAINMENU_UNK3`). */
        public const val PREP_MAINMENU_UNK3: Int = 3
        /** Support/Fortune command (`PREP_MAINMENU_SUPPORT`). */
        public const val PREP_MAINMENU_SUPPORT: Int = 4
        /** Map inspection command (`PREP_MAINMENU_CHECKMAP`). */
        public const val PREP_MAINMENU_CHECKMAP: Int = 7

        /** Enabled white text color (`TEXT_COLOR_SYSTEM_WHITE`). */
        public const val COLOR_WHITE: Int = 0
        /** Disabled gray text color (`TEXT_COLOR_SYSTEM_GRAY`). */
        public const val COLOR_GRAY: Int = 1

        /** Message ID for `PREP_MAINMENU_UNIT` (`0x574`). */
        public const val MSG_UNIT: Int = 0x574
        /** Message ID for `PREP_MAINMENU_ITEM` (`0x576`). */
        public const val MSG_ITEM: Int = 0x576
        /** Message ID for `PREP_MAINMENU_SUPPORT` (`0x577`). */
        public const val MSG_SUPPORT: Int = 0x577
        /** Message ID for `PREP_MAINMENU_CHECKMAP` (`0x578`). */
        public const val MSG_CHECKMAP: Int = 0x578
        /** Message ID for `PREP_MAINMENU_SAVE` (`0x579`). */
        public const val MSG_SAVE: Int = 0x579
        /** Message ID for `PREP_MAINMENU_UNK3` (`0x75C`). */
        public const val MSG_LINK_ARENA_UNK3: Int = 0x75C

        /** Support submenu help text 0 (`0x5B8`). */
        public const val MSG_SUPPORT_HELP_0: Int = 0x5B8
        /** Support submenu help text 1 (`0x5B9`). */
        public const val MSG_SUPPORT_HELP_1: Int = 0x5B9
        /** Support submenu help text 2 (`0x5BA`). */
        public const val MSG_SUPPORT_HELP_2: Int = 0x5BA
        /** Support submenu help text 3 (`0x57F`). */
        public const val MSG_SUPPORT_HELP_3: Int = 0x57F

        /** `US_BIT25` cleared by `AtMenuSetUnitStateAndEndFlag`. */
        public const val US_BIT25: Int = 1 shl 25
        /** `SONG_BONDS` (`0x39`). */
        public const val SONG_BONDS: Int = 0x39
    }
}
