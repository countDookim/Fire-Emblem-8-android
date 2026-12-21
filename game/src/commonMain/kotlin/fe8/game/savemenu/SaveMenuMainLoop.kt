package fe8.game.savemenu

import fe8.game.save.BmSaveLib
import gbafe.input.KeyStatus
import gbafe.proc.Proc
import gbafe.proc.ProcEngine

/**
 * The main menu loop of the title save menu (`src/savemenu.c`, `src/savedraw.c`, `PC-11c`):
 * `SameMenu_CtrlLoop`, `SaveMenuScrollSlot`, `SaveMenuSlotSelDrawSprite`,
 * `SaveMenuTryMoveSaveSlotCursor`, and `SaveMenuModifySaveSlot`. [SaveMenuNewGame.Hooks.funcs]
 * takes the first three by their C names; [SaveMenuSelectLoop.Hooks.tryMoveSaveSlotCursor] takes
 * `SaveMenuTryMoveSaveSlotCursor`; [SaveMenuSlotFlip.Hooks.modifySaveSlot] takes
 * `SaveMenuModifySaveSlot`.
 */
public class SaveMenuMainLoop(
    private val engine: ProcEngine,
    private val keys: KeyStatus,
    private val saveLib: BmSaveLib,
    /** Callbacks for the parts owned by other tasks. */
    public val hooks: Hooks = Hooks(),
) {
    /** Parts owned by other tasks. */
    public class Hooks(
        /** `PlaySoundEffect(songId)`. */
        public var playSoundEffect: (songId: Int) -> Unit = {},
        /** `StartBgmVolumeChange(volumeInit, volumeEnd, duration, parent)`, run on New Game. */
        public var startBgmVolumeChange: (Int, Int, Int, Int) -> Unit = { _, _, _, _ -> },
        /**
         * `StartHelpPromptSprite(x, y, palId, proc)` (`src/statscreen.c`), a no-op until
         * [SaveMenuAssembly.wireNewGame] sets
         * [fe8.game.ui.HelpPromptSprite.startHelpPromptSprite].
         */
        public var startHelpPromptSprite: (x: Int, y: Int, palId: Int, parent: Proc) -> Unit =
            { _, _, _, _ -> },
    )

    /**
     * Walks the main list with UP / DOWN (`main_select` clamps within `0..<unk_31`, or wraps on a
     * fresh press) and, on A, stores the chosen option in `main_sel_bitfile` and starts the slot
     * scroll (Resume, Restart, Copy, Erase), the difficulty select (New Game) or the Extras list;
     * B exits to the title screen.
     *
     * Partially ported from src/savemenu.c: SameMenu_CtrlLoop (verified: UP and DOWN in the
     * middle of the list, UP/DOWN wrap-around presses and B exit in `ram_trace_title_empty_wrap`
     * and `ram_trace_title_slot_nav`, A on Resume + goto `PL_SCROLL_SLOT`, A on Restart +
     * `SaveMenuModifySaveSlot` + goto `PL_SCROLL_SLOT`, A on Copy + `SaveMenuModifySaveSlot`,
     * and A on Erase + `SaveMenuModifySaveSlot` + goto `PL_SCROLL_SLOT` in `PC-11m`;
     * not verified: A on New Game and Extras; sound effect ids are not in the dumps)
     */
    public fun sameMenuCtrlLoop(proc: Proc) {
        val state = proc.state as SaveMenuState
        state.jumpLabel = SaveMenuNewGame.PL_MAIN_LOOP

        if (keys.repeatedKeys and DPAD_UP != 0) {
            if (state.mainSelect != 0) {
                state.mainSelect--
                hooks.playSoundEffect(SONG_SE_SYS_CURSOR_UD1)
            } else if (keys.newKeys and DPAD_UP != 0) {
                state.mainSelect = (state.mainOptionCount - 1) and BYTE_MASK
                hooks.playSoundEffect(SONG_SE_SYS_CURSOR_UD1)
            }
        } else if (keys.repeatedKeys and DPAD_DOWN != 0) {
            if (state.mainSelect < state.mainOptionCount - 1) {
                state.mainSelect++
                hooks.playSoundEffect(SONG_SE_SYS_CURSOR_UD1)
            } else if (keys.newKeys and DPAD_DOWN != 0) {
                state.mainSelect = 0
                hooks.playSoundEffect(SONG_SE_SYS_CURSOR_UD1)
            }
        }

        if (keys.newKeys and A_BUTTON != 0) {
            state.mainSelBitfile =
                SaveMenuChoice.saveMenuGetBitfile(state.mainOptions, state.mainSelect)
            hooks.playSoundEffect(SONG_SE_SYS_WINDOW_SELECT1)
            state.scrollCnt = 0

            when (state.mainSelBitfile) {
                PostSaveMenu.MAIN_MENU_OPTION_RESUME -> {
                    state.susSlot = state.susSlotCur
                    engine.goto(proc, SaveMenuNewGame.PL_SCROLL_SLOT)
                }
                PostSaveMenu.MAIN_MENU_OPTION_RESTART,
                SaveMenuChoice.MAIN_MENU_OPTION_COPY,
                SaveMenuChoice.MAIN_MENU_OPTION_ERASE,
                -> {
                    state.susSlot = saveMenuModifySaveSlot(
                        saveLib.readLastGameSaveId(),
                        true,
                        SLOT_SEARCH_ASCENDING,
                    )
                    engine.goto(proc, SaveMenuNewGame.PL_SCROLL_SLOT)
                }
                PostSaveMenu.MAIN_MENU_OPTION_NEW_GAME -> {
                    state.susSlot = saveMenuModifySaveSlot(
                        state.susSlot,
                        false,
                        SLOT_SEARCH_ASCENDING,
                    )
                    engine.goto(proc, SaveMenuNewGame.PL_DIFFICULTY_SEL)
                    hooks.startBgmVolumeChange(BGM_VOLUME, BGM_END_VOLUME, BGM_DURATION, 0)
                }
                PostSaveMenu.MAIN_MENU_OPTION_EXTRAS -> {
                    if (state.extraSelect >= state.maxChoice) state.extraSelect = 0
                    engine.goto(proc, SaveMenuNewGame.PL_8)
                }
                else -> return
            }
        } else if (keys.newKeys and B_BUTTON != 0) {
            hooks.playSoundEffect(SONG_SE_SYS_WINDOW_CANSEL1)
            engine.goto(proc, SaveMenuNewGame.PL_NEW_GAME)
            state.mainSelBitfile = PostSaveMenu.MAIN_MENU_OPTION_EXIT
        }
    }

    /**
     * One frame of the slot scroll after A on the main list: sets the jump label, advances
     * `scroll_cnt`, and shifts [SaveMenuState.menuXOffset] (`unk_2f` in the decomp) left on a
     * 14-frame quadratic ease (`-0x24` wrapping modulo 256 to `0xDC` = 220 px at frame 14),
     * ending the repeat at frame 14.
     *
     * Ported from src/savemenu.c: SaveMenuScrollSlot
     */
    public fun saveMenuScrollSlot(proc: Proc) {
        val state = proc.state as SaveMenuState
        state.jumpLabel = SaveMenuNewGame.PL_SCROLL_SLOT
        state.scrollCnt = (state.scrollCnt + 1) and BYTE_MASK

        // `unk` in the decomp: remaining frames until the 14-frame ease settles at 0xDC.
        val remainingFrames = SCROLL_FRAMES - state.scrollCnt
        val ease = remainingFrames * SCROLL_DISTANCE * remainingFrames / SCROLL_DIVISOR
        state.menuXOffset = (-MENU_BASE_OFFSET - ease) and BYTE_MASK

        if (state.scrollCnt == SCROLL_FRAMES) engine.breakProc(proc)
    }

    /**
     * Starts the help prompt sprite on the slot select unless the New Game option is chosen.
     *
     * Partially ported from src/savemenu.c: SaveMenuSlotSelDrawSprite (verified: invokes the
     * prompt sprite hook for Resume and Restart in the title runs and skips it for New Game in
     * `ram_trace_newgame`; not verified: the sprite arguments, which the hook receives)
     */
    public fun saveMenuSlotSelDrawSprite(proc: Proc) {
        val state = proc.state as SaveMenuState
        if (state.mainSelBitfile and PostSaveMenu.MAIN_MENU_OPTION_NEW_GAME == 0) {
            hooks.startHelpPromptSprite(PROMPT_X, PROMPT_Y, PROMPT_PAL_ID, proc)
        }
    }

    /**
     * Moves the slot cursor (`sus_slot`) up ([position] < 1) or down ([position] >= 1) in
     * `SaveMenu_SaveSlotSelectLoop` or picks the destination slot after selecting a Copy source,
     * wrapping across `0..2` and skipping occupied/empty slots via [saveMenuModifySaveSlot]
     * according to `main_sel_bitfile` and `cursor_slot`; returns true if `sus_slot` changed.
     *
     * Partially ported from src/savedraw.c: SaveMenuTryMoveSaveSlotCursor. Verified (`PC-11l`,
     * `ram_trace_title_empty_wrap` `f1342..1390` and `ram_trace_title_slot_nav` `f1032..1152`,
     * `f1297..1333`, and `PC-11m` `ram_trace_title_copy_erase` `f1170`):
     * `MAIN_MENU_OPTION_NEW_GAME` (`0->1->2->0` and `0->2`), `MAIN_MENU_OPTION_RESTART` (skipping
     * empty slot 2), `MAIN_MENU_OPTION_COPY` (source move, initial source-to-empty-dest jump at
     * `f1312`, and single-empty-dest false return at `f1332`), and `MAIN_MENU_OPTION_ERASE`.
     * Unverified: `MAIN_MENU_OPTION_7`, `MAIN_MENU_OPTION_RESUME`, and
     * `MAIN_MENU_OPTION_INVALID`.
     */
    public fun saveMenuTryMoveSaveSlotCursor(state: SaveMenuState, position: Int): Boolean =
        tryMoveSaveSlotCursor(saveLib, state, position)

    /**
     * The first slot at or after [slot] (ascending slot index when [position] > 0, descending
     * otherwise), wrapping over the three slots, whose validity equals [valid]; `0xFF` when none.
     *
     * Partially ported from src/savedraw.c: SaveMenuModifySaveSlot (verified: first-iteration
     * valid-slot hit on slot 0 from `ReadLastGameSaveId` in `ram_trace_title_continue`, plus
     * slot wrap-around and invalid-slot search in `ram_trace_title_empty_wrap` and
     * `ram_trace_title_slot_nav`; not verified: downward valid-slot search skipping an invalid
     * slot from a middle index and `0xFF` result)
     */
    public fun saveMenuModifySaveSlot(slot: Int, valid: Boolean, position: Int): Int =
        modifySaveSlot(saveLib, slot, valid, position)

    /** Shared helpers and hardware / audio constants for the title main menu loop. */
    public companion object {
        /**
         * Moves `state.susSlot` across `0..2` in direction [position] (`>= 1` down, else up) and
         * skips slots not matching the active option's validity requirement via [modifySaveSlot];
         * returns true if `susSlot` changed.
         */
        public fun tryMoveSaveSlotCursor(
            saveLib: BmSaveLib,
            state: SaveMenuState,
            position: Int,
        ): Boolean {
            var wantValid = false
            val previous = state.susSlot

            when (state.mainSelBitfile) {
                PostSaveMenu.MAIN_MENU_OPTION_7,
                PostSaveMenu.MAIN_MENU_OPTION_RESTART,
                SaveMenuChoice.MAIN_MENU_OPTION_ERASE -> wantValid = true
                SaveMenuChoice.MAIN_MENU_OPTION_COPY -> {
                    if (state.cursorSlot == NO_SLOT) wantValid = true
                }
                PostSaveMenu.MAIN_MENU_OPTION_NEW_GAME -> wantValid = false
                PostSaveMenu.MAIN_MENU_OPTION_RESUME -> return false
            }

            state.susSlot = if (position >= 1) {
                if (state.susSlot == SLOT_COUNT - 1) 0 else state.susSlot + 1
            } else {
                if (state.susSlot == 0) SLOT_COUNT - 1 else state.susSlot - 1
            }

            // Post-chapter save overwrite allows selecting any slot 0..2 regardless of validity.
            if (state.mainSelBitfile == PostSaveMenu.MAIN_MENU_OPTION_INVALID) return true

            state.susSlot = modifySaveSlot(saveLib, state.susSlot, wantValid, position)
            return previous != state.susSlot
        }

        /**
         * First save slot `0..2` at or after [slot] (ascending when [position] > 0, else
         * descending) whose [BmSaveLib.isSaveValid] matches [valid], or `0xFF` when none match.
         */
        public fun modifySaveSlot(
            saveLib: BmSaveLib,
            slot: Int,
            valid: Boolean,
            position: Int,
        ): Int {
            var current = slot
            val step = if (position > 0) 1 else -1
            for (i in 0 until SLOT_COUNT) {
                if (saveLib.isSaveValid(current) == valid) return current
                current = (current + step + SLOT_COUNT) % SLOT_COUNT
            }
            return NO_SLOT
        }

        /** `A_BUTTON` (`include/gba/io_reg.h`): GBA A button mask. */
        private const val A_BUTTON = 1 shl 0

        /** `B_BUTTON` (`include/gba/io_reg.h`): GBA B button mask. */
        private const val B_BUTTON = 1 shl 1

        /** `DPAD_UP` (`include/gba/io_reg.h`): GBA D-pad Up mask. */
        private const val DPAD_UP = 1 shl 6

        /** `DPAD_DOWN` (`include/gba/io_reg.h`): GBA D-pad Down mask. */
        private const val DPAD_DOWN = 1 shl 7

        /** `SONG_SE_SYS_CURSOR_UD1` (`include/constants/songs.h`): vertical cursor move SFX. */
        private const val SONG_SE_SYS_CURSOR_UD1 = 0x66

        /** `SONG_SE_SYS_WINDOW_SELECT1` (`include/constants/songs.h`): menu confirm SFX. */
        private const val SONG_SE_SYS_WINDOW_SELECT1 = 0x6A

        /** `SONG_SE_SYS_WINDOW_CANSEL1` (`include/constants/songs.h`): menu cancel SFX. */
        private const val SONG_SE_SYS_WINDOW_CANSEL1 = 0x6B

        /** Number of chapter save slots (`0..2`). */
        private const val SLOT_COUNT = 3

        /** Sentinel slot index (`0xFF`, `(u8)-1` in C) when no slot is selected or found. */
        private const val NO_SLOT = 0xFF

        /** `position = 1` passed to `SaveMenuModifySaveSlot` for ascending slot order (`0..2`). */
        private const val SLOT_SEARCH_ASCENDING = 1

        /** Low-byte mask for `u8` struct fields (`main_select`, `scroll_cnt`, `unk_2f`). */
        private const val BYTE_MASK = 0xFF

        /** Initial BGM volume (`0xC0`) passed to `StartBgmVolumeChange` on New Game. */
        private const val BGM_VOLUME = 0xC0

        /** Target BGM volume (`0x100`, full) passed to `StartBgmVolumeChange` on New Game. */
        private const val BGM_END_VOLUME = 0x100

        /** BGM volume fade duration in frames (`0x10`) in `SameMenu_CtrlLoop`. */
        private const val BGM_DURATION = 0x10

        /** Duration in frames (`0xE` = 14) of `SaveMenuScrollSlot`. */
        private const val SCROLL_FRAMES = 0xE

        /** Target horizontal scroll travel (`0xDC` = 220 px) in `SaveMenuScrollSlot`. */
        private const val SCROLL_DISTANCE = 0xDC

        /** Quadratic ease divisor (`14 * 14 = 0xC4`) in `SaveMenuScrollSlot`. */
        private const val SCROLL_DIVISOR = 0xC4

        /** Base offset (`0x24` px, `-0x24 & 0xFF == 0xDC`) in `SaveMenuScrollSlot`. */
        private const val MENU_BASE_OFFSET = 0x24

        /** Screen X coordinate (`0xC0` = 192 px) for `StartHelpPromptSprite`. */
        private const val PROMPT_X = 0xC0

        /** Screen Y coordinate (`8` px) for `StartHelpPromptSprite`. */
        private const val PROMPT_Y = 8

        /** OBJ palette bank ID (`8`) for `StartHelpPromptSprite` (`src/savemenu.c`). */
        private const val PROMPT_PAL_ID = 8
    }
}
