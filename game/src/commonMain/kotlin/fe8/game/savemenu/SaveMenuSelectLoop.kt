package fe8.game.savemenu

import fe8.game.scene.IntSupplier
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.render.BgHardware
import gbafe.text.Font
import gbafe.text.MsgStrings
import gbafe.text.Text
import gbafe.text.TextSystem

/**
 * Save slot selection and confirm loop of the save menu (`PC-4e1`, `src/savemenu.c` and
 * `src/savedraw.c`): reads the key status, moves the slot cursor, opens and closes the confirm
 * sub-box on BG1 and dispatches the chosen option. Everything the loop reaches that other tasks
 * own (slot cursor movement, help box, other write / copy / erase actions, `SaveMenu_NewGame`) is
 * called through [hooks].
 *
 * @param engine proc scheduler, for `Proc_Goto`
 * @param hardware display hardware (`gBG1TilemapBuffer`, BG sync)
 * @param text text renderer drawing into [subBoxText]
 * @param messages message table (`GetStringFromIndex`)
 * @param subBoxFont `gSaveMenuSubBoxFont` (see [SaveMenuScreen.subBoxFont])
 * @param subBoxText `gSaveMenuSubBoxText` (see [SaveMenuScreen.subBoxText])
 * @param bitfileToIndex `BitfileToIndex` (see [SaveDrawSlots.bitfileToIndex])
 */
public class SaveMenuSelectLoop(
    private val engine: ProcEngine,
    private val hardware: BgHardware,
    private val text: TextSystem,
    private val messages: MsgStrings,
    private val subBoxFont: Font,
    private val subBoxText: Text,
    private val bitfileToIndex: (Int) -> Int,
    /** Callbacks for the parts of the loop that later tasks own. */
    public val hooks: Hooks = Hooks(),
) {
    /** External callbacks of the loop. Defaults are no-ops until wired (see [SaveMenuAssembly]). */
    public class Hooks(
        /** `gKeyStatusPtr->newKeys`. */
        public var newKeys: IntSupplier = IntSupplier { 0 },
        /** `PlaySoundEffect(songId)`. */
        public var playSoundEffect: (songId: Int) -> Unit = {},
        /** `CloseHelpBox`. */
        public var closeHelpBox: () -> Unit = {},
        /**
         * `LoadHelpBoxGfx` + `StartHelpBoxExt_NoHelpSprite(48, 48, MSG_882)`, the suspend-overwrite
         * confirmation prompt (`src/savemenu.c`).
         */
        public var startSuspendLostHelpBox: () -> Unit = {},
        /**
         * `LoadHelpBoxGfx` + `StartItemHelpBox(0x50, y, (u16)-2)`
         * ([fe8.game.ui.HelpBox.SAVE_INFO_ITEM]), the slot info box at [y].
         */
        public var startSlotInfoHelpBox: (y: Int) -> Unit = {},
        /** `LoadSaveMenuInfo(slot)`; 0 when the slot is not valid. */
        public var loadSaveMenuInfo: (slot: Int) -> Int = { 0 },
        /** `SaveMenuTryMoveSaveSlotCursor(proc, position)`; true if the cursor moved. */
        public var tryMoveSaveSlotCursor: (state: SaveMenuState, position: Int) -> Boolean =
            { _, _ -> false },
        /**
         * `SaveMenu_NewGame(proc)`. Wired to [SaveMenuNewGame.saveMenuNewGame] by
         * [SaveMenuAssembly.wireNewGame].
         */
        public var newGame: (Proc) -> Unit = {},
        /**
         * `SaveMenuWriteNewGame(proc)`. Wired to [SaveMenuNewGame.saveMenuWriteNewGame] by
         * [SaveMenuAssembly.wireNewGame].
         */
        public var writeNewGame: (Proc) -> Unit = {},
        /** `CopyGameSave(from, to)`. */
        public var copyGameSave: (from: Int, to: Int) -> Unit = { _, _ -> },
        /** `InvalidateGameSave(slot)`. */
        public var invalidateGameSave: (slot: Int) -> Unit = {},
        /** `ReadGameSave(slot)`. */
        public var readGameSave: (slot: Int) -> Unit = {},
        /** `WriteGameSave(slot)`, wired to [fe8.game.save.BmGameSave.writeGameSave]. */
        public var writeGameSave: (slot: Int) -> Unit = {},
    )

    /**
     * Frame function of the slot select step (`gProcScr_SaveMenuPostChapter` repeat command):
     * ignores input while the help box animates, moves the slot cursor (cursor_config 0) or
     * the sub-box selection (otherwise), and on `A` / `B` runs [execSaveMenuMiscOption] or
     * cancels.
     *
     * Partially ported from src/savemenu.c: SaveMenu_SaveSlotSelectLoop. Verified (`PC-11j`,
     * title continue run `f1050..1176` and resume run `f1018..1063`, `SaveMenuProc` fields per
     * frame): `A` on `MAIN_MENU_OPTION_RESTART` with a suspend save (into
     * [execSaveMenuMiscOption]), `LEFT` with `cursor_config` 2, `A` on
     * `MAIN_MENU_OPTION_RESUME` (`SaveMenu_NewGame`), and idle frames; `PC-cap1` covers
     * `MAIN_MENU_OPTION_INVALID`; `PC-9cap` (`ram_trace_difficulty_overwrite`) covers
     * `MAIN_MENU_OPTION_NEW_GAME` with and without a suspend save (`A`, `LEFT`, cancel, confirm);
     * `PC-11l` (`ram_trace_title_empty_wrap` and `ram_trace_title_slot_nav`) covers `UP`/`DOWN`
     * slot moves, `R` save-info help box, `B` Copy source cancel (`cursor_slot != NO_SLOT`),
     * and `B` back to main (`PL_SAVEMENU_BACK_TO_MAIN`); `PC-11m` (`ram_trace_title_copy_erase`
     * and `ram_trace_title_erase_suspend`) covers `RIGHT`, `MAIN_MENU_OPTION_COPY` execution,
     * and `MAIN_MENU_OPTION_ERASE` open/cancel/confirm. Unverified: `B` exit when
     * `MAIN_MENU_OPTION_7` or `MAIN_MENU_OPTION_INVALID` is set, and the `MAIN_MENU_OPTION_7`
     * arm.
     */
    public fun saveMenuSaveSlotSelectLoop(proc: Proc) {
        val state = proc.state as SaveMenuState
        state.jumpLabel = SaveMenuPostChapter.PL_SAVEMENU_SAVE_SLOT_SEL

        if (saveMenuWaitHelpBoxAnim(state)) return

        val keys = hooks.newKeys()
        if (state.cursorConfig == CURSOR_CONFIG_HIDDEN) {
            if (keys and DPAD_UP != 0) {
                if (hooks.tryMoveSaveSlotCursor(state, SLOT_MOVE_UP)) {
                    hooks.playSoundEffect(SONG_SE_SYS_CURSOR_UD1)
                }
            } else if (keys and DPAD_DOWN != 0) {
                if (hooks.tryMoveSaveSlotCursor(state, SLOT_MOVE_DOWN)) {
                    hooks.playSoundEffect(SONG_SE_SYS_CURSOR_UD1)
                }
            }
        } else if (keys and DPAD_LEFT != 0) {
            if (state.cursorConfig != CURSOR_CONFIG_CONFIRM) {
                state.cursorConfig = CURSOR_CONFIG_CONFIRM
                hooks.playSoundEffect(SONG_SE_SYS_CURSOR_LR1)
                saveMenuHandleHelpBox(state)
            }
        } else if (keys and DPAD_RIGHT != 0) {
            if (state.cursorConfig != CURSOR_CONFIG_CANCEL) {
                state.cursorConfig = CURSOR_CONFIG_CANCEL
                hooks.playSoundEffect(SONG_SE_SYS_CURSOR_LR1)
                saveMenuHandleHelpBox(state)
            }
        }

        if (keys and A_BUTTON != 0) {
            state.scrollCnt = 0
            when (state.mainSelBitfile) {
                PostSaveMenu.MAIN_MENU_OPTION_RESTART -> {
                    if (state.susSlotCur != NO_SLOT) {
                        execSaveMenuMiscOption(proc)
                        return
                    }
                    hooks.playSoundEffect(SONG_SE_SYS_WINDOW_SELECT1)
                    hooks.newGame(proc)
                    return
                }
                PostSaveMenu.MAIN_MENU_OPTION_7 -> {
                    if (state.susSlotCur != NO_SLOT) {
                        state.bookmarkAngleScale = BOOKMARK_DISMISS_START_SCALE
                    }
                    hooks.playSoundEffect(SONG_SE_SYS_WINDOW_SELECT1)
                    hooks.newGame(proc)
                    return
                }
                PostSaveMenu.MAIN_MENU_OPTION_RESUME -> {
                    hooks.playSoundEffect(SONG_SE_SYS_WINDOW_SELECT1)
                    hooks.newGame(proc)
                    return
                }
                PostSaveMenu.MAIN_MENU_OPTION_NEW_GAME -> {
                    if (state.susSlotCur != NO_SLOT) {
                        hooks.playSoundEffect(SONG_SE_SYS_WINDOW_SELECT1)
                        execSaveMenuMiscOption(proc)
                        return
                    }
                }
                MAIN_MENU_OPTION_COPY, MAIN_MENU_OPTION_ERASE,
                PostSaveMenu.MAIN_MENU_OPTION_INVALID -> {
                    execSaveMenuMiscOption(proc)
                    return
                }
                else -> return
            }

            hooks.writeNewGame(proc)
            engine.goto(proc, SaveMenuPostChapter.PL_SAVEMENU_SLOT_SELECTED)
            hooks.playSoundEffect(SONG_60)
        } else if (keys and B_BUTTON != 0) {
            state.scrollCnt = 0
            hooks.playSoundEffect(SONG_SE_SYS_WINDOW_CANSEL1)

            if (state.cursorConfig != CURSOR_CONFIG_HIDDEN) {
                saveMenuDrawSubSelBox(state, false)
                saveMenuHandleHelpBox(state)
                return
            }

            if (state.cursorSlot != NO_SLOT) {
                // Cancel Copy destination picking and return the cursor to the Copy source slot.
                state.susSlot = state.cursorSlot
                state.cursorSlot = NO_SLOT
                return
            }

            if (state.mainSelBitfile and
                (PostSaveMenu.MAIN_MENU_OPTION_7 or PostSaveMenu.MAIN_MENU_OPTION_INVALID) != 0
            ) {
                engine.goto(proc, SaveMenuPostChapter.PL_SAVEMENU_EXIT_FADE)
                state.mainSelBitfile = state.mainSelBitfile or PostSaveMenu.MAIN_MENU_OPTION_EXIT
                return
            }

            engine.goto(proc, PL_SAVEMENU_BACK_TO_MAIN)
        }
    }

    /**
     * Confirms or opens the sub-box for the chosen main option. With the sub-box closed
     * (`cursor_config == 0`) it opens it (`cursor_config` 1 for `MAIN_MENU_OPTION_INVALID`, else
     * 2); with it open, `cursor_config == 1` runs the option (for
     * `MAIN_MENU_OPTION_INVALID`, `WriteGameSave` of `sus_slot`, then the jump to
     * `PL_SAVEMENU_SLOT_SELECTED`) and any other value cancels.
     *
     * Partially ported from src/savemenu.c: ExecSaveMenuMiscOption. Verified (`PC-11j`, title
     * continue run `f1094` open and `f1176` confirm; `PC-cap1` for `MAIN_MENU_OPTION_INVALID`;
     * `PC-9cap` `ram_trace_difficulty_overwrite` for `MAIN_MENU_OPTION_NEW_GAME` open, cancel,
     * and confirm; `PC-11l` `ram_trace_title_slot_nav` `f1312` for `MAIN_MENU_OPTION_COPY`
     * source selection and destination jump; `PC-11m` `ram_trace_title_copy_erase` and
     * `ram_trace_title_erase_suspend` for `MAIN_MENU_OPTION_COPY` execution and
     * `MAIN_MENU_OPTION_ERASE` open, cancel, and confirm). Unverified: `MAIN_MENU_OPTION_EXTRAS`,
     * and the cancel branch of `MAIN_MENU_OPTION_RESTART`.
     */
    public fun execSaveMenuMiscOption(proc: Proc) {
        val state = proc.state as SaveMenuState
        if (state.cursorConfig == CURSOR_CONFIG_HIDDEN) {
            hooks.playSoundEffect(SONG_SE_SYS_WINDOW_SELECT1)

            when (state.mainSelBitfile) {
                MAIN_MENU_OPTION_COPY -> {
                    if (state.cursorSlot == NO_SLOT) {
                        // First A press locks the copy source slot and jumps to an empty slot.
                        state.cursorSlot = state.susSlot
                        hooks.tryMoveSaveSlotCursor(state, SLOT_MOVE_DOWN)
                        return
                    }
                    hooks.copyGameSave(state.cursorSlot, state.susSlot)
                    engine.goto(proc, SaveMenuPostChapter.PL_SAVEMENU_SLOT_SELECTED)
                    return
                }
                MAIN_MENU_OPTION_ERASE -> {
                    state.cursorConfig = CURSOR_CONFIG_CANCEL
                    saveMenuDrawSubSelBox(state, true)
                }
                PostSaveMenu.MAIN_MENU_OPTION_INVALID -> {
                    state.cursorConfig = CURSOR_CONFIG_CONFIRM
                    saveMenuDrawSubSelBox(state, true)
                }
                PostSaveMenu.MAIN_MENU_OPTION_RESTART,
                PostSaveMenu.MAIN_MENU_OPTION_EXTRAS,
                PostSaveMenu.MAIN_MENU_OPTION_NEW_GAME -> {
                    state.cursorConfig = CURSOR_CONFIG_CANCEL
                    saveMenuDrawSubSelBox(state, true)
                }
            }

            saveMenuHandleHelpBox(state)
            return
        }

        when (state.mainSelBitfile) {
            PostSaveMenu.MAIN_MENU_OPTION_EXTRAS -> {
                if (state.cursorConfig == CURSOR_CONFIG_CONFIRM) {
                    state.bookmarkAngleScale = BOOKMARK_DISMISS_START_SCALE
                    hooks.readGameSave(state.susSlot)
                    hooks.playSoundEffect(SONG_SE_SYS_WINDOW_SELECT1)
                    if (state.extraSelBitfile != PostSaveMenu.EXTRA_MENU_OPTION_MAP) {
                        if (state.extraSelBitfile == EXTRA_MENU_OPTION_BONUS_CLAIM) {
                            engine.goto(proc, PL_SAVEMENU_EXEC_EXTRA_MISC_OPTION)
                        }
                    } else {
                        hooks.newGame(proc)
                    }
                } else {
                    hooks.playSoundEffect(SONG_SE_SYS_WINDOW_CANSEL1)
                }
            }
            PostSaveMenu.MAIN_MENU_OPTION_RESTART -> {
                if (state.cursorConfig == CURSOR_CONFIG_CONFIRM) {
                    state.bookmarkAngleScale = BOOKMARK_DISMISS_START_SCALE
                    hooks.playSoundEffect(SONG_SE_SYS_WINDOW_SELECT1)
                    hooks.newGame(proc)
                } else {
                    hooks.playSoundEffect(SONG_SE_SYS_WINDOW_CANSEL1)
                }
            }
            PostSaveMenu.MAIN_MENU_OPTION_NEW_GAME -> {
                if (state.cursorConfig == CURSOR_CONFIG_CONFIRM) {
                    hooks.writeNewGame(proc)
                    engine.goto(proc, SaveMenuPostChapter.PL_SAVEMENU_SLOT_SELECTED)
                    hooks.playSoundEffect(SONG_60)
                } else {
                    hooks.playSoundEffect(SONG_SE_SYS_WINDOW_CANSEL1)
                }
            }
            MAIN_MENU_OPTION_ERASE -> {
                if (state.cursorConfig == CURSOR_CONFIG_CONFIRM) {
                    hooks.invalidateGameSave(state.susSlot)
                    engine.goto(proc, SaveMenuPostChapter.PL_SAVEMENU_SLOT_SELECTED)
                    hooks.playSoundEffect(SONG_SE_SYS_WINDOW_SELECT1)
                } else {
                    hooks.playSoundEffect(SONG_SE_SYS_WINDOW_CANSEL1)
                }
            }
            PostSaveMenu.MAIN_MENU_OPTION_INVALID -> {
                if (state.cursorConfig == CURSOR_CONFIG_CONFIRM) {
                    hooks.writeGameSave(state.susSlot)
                    engine.goto(proc, SaveMenuPostChapter.PL_SAVEMENU_SLOT_SELECTED)
                    hooks.playSoundEffect(SONG_60)
                } else {
                    engine.goto(proc, SaveMenuPostChapter.PL_SAVEMENU_EXIT_FADE)
                    state.mainSelBitfile =
                        state.mainSelBitfile or PostSaveMenu.MAIN_MENU_OPTION_EXIT
                    hooks.playSoundEffect(SONG_SE_SYS_WINDOW_CANSEL1)
                }
            }
        }

        saveMenuDrawSubSelBox(state, false)
        saveMenuHandleHelpBox(state)
    }

    /**
     * Returns true while the help box opens or closes, during which the buttons are ignored
     * (`ctrl_timer` counts down from 8). `B`, `R` or a D-pad press with the box open closes it;
     * `R` otherwise opens the slot info box.
     *
     * Partially ported from src/savemenu.c: SaveMenuWaitHelpBoxAnim. Verified (`PC-11j`,
     * title continue and resume runs, and `PC-cap1` for idle `ctrl_timer == 0`; `PC-11l`,
     * `ram_trace_title_slot_nav` `f1092..1138`, `f1167..1213`, and `f1347`): the `R` slot info
     * box open (`loadSaveMenuInfo` returning 2 and 0), the `ctrl_timer == 8` hold, close on `B`
     * (`f1132`) and `R` (`f1207`), and the 8-frame countdown. Unverified: close on D-pad press
     */
    public fun saveMenuWaitHelpBoxAnim(state: SaveMenuState): Boolean {
        val keys = hooks.newKeys()
        if (state.ctrlTimer == CTRL_TIMER_MAX) {
            if (keys and (B_BUTTON or R_BUTTON or DPAD_ANY) != 0) {
                hooks.closeHelpBox()
                state.ctrlTimer = CTRL_TIMER_MAX - 1
            }
        } else if (keys and R_BUTTON != 0) {
            when (hooks.loadSaveMenuInfo(state.susSlot)) {
                INFO_RESULT_INVALID -> hooks.playSoundEffect(SONG_6C)
                INFO_RESULT_VALID_1, INFO_RESULT_LOADED -> {
                    val boxY = state.susSlot * SLOT_INFO_BOX_Y_STRIDE + SLOT_INFO_BOX_BASE_Y
                    hooks.startSlotInfoHelpBox(boxY)
                    state.ctrlTimer = CTRL_TIMER_MAX
                }
            }
        }

        if (state.ctrlTimer == 0) return false
        if (state.ctrlTimer < CTRL_TIMER_MAX) state.ctrlTimer--
        return state.ctrlTimer != 0
    }

    /**
     * Opens the `MSG_882` suspend-overwrite warning help box for the restart, new game, and
     * extras options while the confirm sub-box is open, and closes the help box when there is no
     * suspend save or no sub-box.
     *
     * Partially ported from src/savemenu.c: SaveMenuHandleHelpBox. Verified (`PC-11j`, title
     * continue run, and `PC-9cap` `ram_trace_difficulty_overwrite`): the open for
     * `MAIN_MENU_OPTION_RESTART` (`f1094`) and `MAIN_MENU_OPTION_NEW_GAME` (`f1140`/`f1200`),
     * the no-repeat while `hb_en` (`f1155`, `f1240`), the close with `cursor_config` 0 (`f1176`,
     * `f1180`, `f1264`), and the `sus_slot_cur == 0xFF` close (`PC-cap1`). Unverified: extras open
     */
    public fun saveMenuHandleHelpBox(state: SaveMenuState) {
        if (state.susSlotCur == NO_SLOT || state.cursorConfig == CURSOR_CONFIG_HIDDEN) {
            hooks.closeHelpBox()
            state.hbEn = false
            return
        }

        when (state.mainSelBitfile) {
            PostSaveMenu.MAIN_MENU_OPTION_RESTART,
            PostSaveMenu.MAIN_MENU_OPTION_NEW_GAME,
            PostSaveMenu.MAIN_MENU_OPTION_EXTRAS -> {
                if (!state.hbEn) {
                    hooks.startSuspendLostHelpBox()
                    state.hbEn = true
                }
            }
        }
    }

    /**
     * Draws the confirm sub-box on BG1 (row 17, column 7): the option label from
     * `SaveMenuSubSelBoxTexts` of the chosen main option and `MSG_142` ([MSG_CANCEL]) when [draw]
     * is true, or clears it ([draw] false, which also resets `cursor_config`).
     *
     * Partially ported from src/savedraw.c: SaveMenuDrawSubSelBox. Verified (`PC-11h`, title
     * continue run; `PC-cap1`; `PC-9cap` `ram_trace_difficulty_overwrite`; `PC-11m`
     * `ram_trace_title_copy_erase`): the `MAIN_MENU_OPTION_RESTART`, `MAIN_MENU_OPTION_INVALID`,
     * `MAIN_MENU_OPTION_NEW_GAME`, and `MAIN_MENU_OPTION_ERASE` draws and clears. Unverified:
     * the `MAIN_MENU_OPTION_COPY` and `MAIN_MENU_OPTION_EXTRAS` entries in
     * `SaveMenuSubSelBoxTexts`.
     */
    public fun saveMenuDrawSubSelBox(state: SaveMenuState, draw: Boolean) {
        val index = bitfileToIndex(state.mainSelBitfile and BYTE_MASK)
        saveMenuDrawSubSelBoxExt(SUB_SEL_BOX_TEXTS.getOrElse(index) { 0 }, draw)
        if (!draw) state.cursorConfig = CURSOR_CONFIG_HIDDEN
    }

    /**
     * Draws message [msgId] and `MSG_142` ([MSG_CANCEL]) into [subBoxText] when [draw] is true
     * and puts it at BG1 tile (7, 17), or clears that 12x2 tile strip ([draw] false); then syncs
     * BG1.
     *
     * Ported from src/savedraw.c: SaveMenuDrawSubSelBoxExt
     */
    public fun saveMenuDrawSubSelBoxExt(msgId: Int, draw: Boolean) {
        val tilemap = hardware.mapBuffer(BG_LAYER_1)
        if (draw) {
            val label = messages.getStringFromIndex(msgId)
            text.setTextFont(subBoxFont)
            text.clearText(subBoxText)
            text.setCursor(subBoxText, 0)
            text.setColor(subBoxText, TEXT_COLOR_SYSTEM_WHITE)
            text.drawString(subBoxText, label)
            text.setCursor(subBoxText, CANCEL_TEXT_X)
            text.drawString(subBoxText, messages.getStringFromIndex(MSG_CANCEL))
            text.putText(subBoxText, tilemap, SUB_BOX_ROW * TILEMAP_WIDTH + SUB_BOX_COLUMN)
        } else {
            // TileMap_FillRect(dest, 0xb, 1, 0) fills width + 1 columns by height + 1 rows.
            for (row in 0 until SUB_BOX_HEIGHT) {
                for (col in 0 until SUB_BOX_WIDTH) {
                    tilemap[(SUB_BOX_ROW + row) * TILEMAP_WIDTH + SUB_BOX_COLUMN + col] = 0
                }
            }
        }
        hardware.enableBgSyncByMask(BG1_SYNC_BIT)
    }

    private companion object {
        /** `A_BUTTON` (`include/gba/io_reg.h`): GBA A button mask. */
        const val A_BUTTON = 1 shl 0

        /** `B_BUTTON` (`include/gba/io_reg.h`): GBA B button mask. */
        const val B_BUTTON = 1 shl 1

        /** `R_BUTTON` (`include/gba/io_reg.h`): GBA R button mask. */
        const val R_BUTTON = 1 shl 8

        /** `DPAD_RIGHT` (`include/gba/io_reg.h`): GBA D-pad Right mask. */
        const val DPAD_RIGHT = 1 shl 4

        /** `DPAD_LEFT` (`include/gba/io_reg.h`): GBA D-pad Left mask. */
        const val DPAD_LEFT = 1 shl 5

        /** `DPAD_UP` (`include/gba/io_reg.h`): GBA D-pad Up mask. */
        const val DPAD_UP = 1 shl 6

        /** `DPAD_DOWN` (`include/gba/io_reg.h`): GBA D-pad Down mask. */
        const val DPAD_DOWN = 1 shl 7

        /** `DPAD_ANY` (`include/gba/io_reg.h`): mask of all four D-pad directions. */
        const val DPAD_ANY = 0xF0

        /** `SONG_60` (`include/constants/songs.h`): save-success fanfare SFX. */
        const val SONG_60 = 0x60

        /** `SONG_SE_SYS_CURSOR_UD1` (`include/constants/songs.h`): vertical cursor move SFX. */
        const val SONG_SE_SYS_CURSOR_UD1 = 0x66

        /** `SONG_SE_SYS_CURSOR_LR1` (`include/constants/songs.h`): horizontal cursor move SFX. */
        const val SONG_SE_SYS_CURSOR_LR1 = 0x67

        /** `SONG_SE_SYS_WINDOW_SELECT1` (`include/constants/songs.h`): menu confirm SFX. */
        const val SONG_SE_SYS_WINDOW_SELECT1 = 0x6A

        /** `SONG_SE_SYS_WINDOW_CANSEL1` (`include/constants/songs.h`): menu cancel SFX. */
        const val SONG_SE_SYS_WINDOW_CANSEL1 = 0x6B

        /** `SONG_6C` (`include/constants/songs.h`): `SE_SYS_MISS1` (invalid slot on R-press). */
        const val SONG_6C = 0x6C

        /** `MAIN_MENU_OPTION_COPY` (`include/savemenu.h`, `1 << 2`). */
        const val MAIN_MENU_OPTION_COPY = 1 shl 2

        /** `MAIN_MENU_OPTION_ERASE` (`include/savemenu.h`, `1 << 3`). */
        const val MAIN_MENU_OPTION_ERASE = 1 shl 3

        /** `EXTRA_MENU_OPTION_BONUS_CLAIM` (`include/savemenu.h`, `1 << 5`). */
        const val EXTRA_MENU_OPTION_BONUS_CLAIM = 1 shl 5

        /** `PL_SAVEMENU_BACK_TO_MAIN` (`include/savemenu.h`). */
        const val PL_SAVEMENU_BACK_TO_MAIN = 4

        /** `PL_SAVEMENU_EXEC_EXTRA_MISC_OPTION` (`include/savemenu.h`). */
        const val PL_SAVEMENU_EXEC_EXTRA_MISC_OPTION = 14

        /** `CTRL_TIMER_MAX` (`include/savemenu.h`): 8-frame help box open/close animation hold. */
        const val CTRL_TIMER_MAX = 8

        /** Sentinel slot index (`0xFF`, `(u8)-1` in C) when no slot is active or selected. */
        const val NO_SLOT = 0xFF

        /** Low-byte mask for `u8` bitfield arguments (`BitfileToIndex` takes `u8`). */
        const val BYTE_MASK = 0xFF

        /** `cursor_config == 0`: confirm sub-box closed; D-pad moves the slot cursor. */
        const val CURSOR_CONFIG_HIDDEN = 0

        /** `cursor_config == 1`: confirm sub-box open on the left action button. */
        const val CURSOR_CONFIG_CONFIRM = 1

        /** `cursor_config == 2`: confirm sub-box open on the right cancel button. */
        const val CURSOR_CONFIG_CANCEL = 2

        /** `position = -1` passed to `SaveMenuTryMoveSaveSlotCursor` for D-pad Up. */
        const val SLOT_MOVE_UP = -1

        /** `position = 1` passed to `SaveMenuTryMoveSaveSlotCursor` for D-pad Down / Copy jump. */
        const val SLOT_MOVE_DOWN = 1

        /** `SaveMenuProc::unk_44` (`0xF0`): initial scale when dismissing the suspend bookmark. */
        const val BOOKMARK_DISMISS_START_SCALE = 0xF0

        /** `LoadSaveMenuInfo` return value (`0`) when the save slot is empty or invalid. */
        const val INFO_RESULT_INVALID = 0

        /** First `LoadSaveMenuInfo` valid case (`1`) handled in `SaveMenuWaitHelpBoxAnim`. */
        const val INFO_RESULT_VALID_1 = 1

        /** `LoadSaveMenuInfo` return value (`2`) when slot metadata is loaded for the help box. */
        const val INFO_RESULT_LOADED = 2

        /** Vertical pixel stride (`0x20` = 32 px) between save slot info help boxes. */
        const val SLOT_INFO_BOX_Y_STRIDE = 0x20

        /** Base screen Y (`0x2C` = 44 px) for slot 0's info help box (`src/savemenu.c`). */
        const val SLOT_INFO_BOX_BASE_Y = 0x2C

        /** `BG_1` (`include/hardware.h`): BG1 layer hosting the confirm sub-box text. */
        const val BG_LAYER_1 = 1

        /** `BG1_SYNC_BIT` (`include/hardware.h`, `1 << 1`): sync flag for BG1 tilemap. */
        const val BG1_SYNC_BIT = 1 shl 1

        /** `TEXT_COLOR_SYSTEM_WHITE` (`include/fontgrp.h`, `0`): palette color index for text. */
        const val TEXT_COLOR_SYSTEM_WHITE = 0

        /**
         * `MSG_142` (`include/constants/msg.h`): cancel button label in
         * `SaveMenuDrawSubSelBoxExt`.
         */
        const val MSG_CANCEL = 0x142

        /** Pixel X cursor (`0x2C` = 44 px) for the `MSG_142` cancel label inside `subBoxText`. */
        const val CANCEL_TEXT_X = 0x2C

        /**
         * BG1 tile row (`17`) of the confirm sub-box
         * (`TILEMAP_LOCATED(gBG1TilemapBuffer, 7, 17)`).
         */
        const val SUB_BOX_ROW = 17

        /** BG1 tile column (`7`) of the confirm sub-box. */
        const val SUB_BOX_COLUMN = 7

        /** Cleared tile width (`0xC` = `0xB + 1` from `TileMap_FillRect(..., 0xb, 1, 0)`). */
        const val SUB_BOX_WIDTH = 0xC

        /** Cleared tile height (`2` = `1 + 1` from `TileMap_FillRect(..., 0xb, 1, 0)`). */
        const val SUB_BOX_HEIGHT = 2

        /** GBA 256x256 BG tilemap stride in tiles (`32`). */
        const val TILEMAP_WIDTH = 32

        /**
         * `SaveMenuSubSelBoxTexts` (`src/savedraw.c`), indexed by `BitfileToIndex`:
         * `0` (Resume), `MSG_143` (Restart), `MSG_144` (Copy), `MSG_140` (Erase),
         * `MSG_143` (New Game), `MSG_143` (Extras), `MSG_145` (Invalid/Save).
         */
        val SUB_SEL_BOX_TEXTS = intArrayOf(0, 0x143, 0x144, 0x140, 0x143, 0x143, 0x145)
    }
}
