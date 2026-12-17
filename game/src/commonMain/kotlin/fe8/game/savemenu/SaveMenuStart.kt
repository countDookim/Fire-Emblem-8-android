package fe8.game.savemenu

import fe8.game.RomView
import fe8.game.bm.PlaySt
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcScript
import gbafe.render.BgHardware

/**
 * The setup and return-to-main callbacks of the title save menu (`ProcScr_SaveMenu`,
 * `src/savemenu.c`, `PC-11a`): `StartSaveMenu`, `SaveMenu_Init`, `SaveMenu_LoadExtraMenuGraphics`,
 * `SaveMenuScrollBackToMain`, and `SaveMenu_JumpToTarget`. [SaveMenuAssembly] or the title menu
 * wiring (`PC-11`) puts them in [SaveMenuNewGame.Hooks.funcs] under their C names.
 *
 * @param engine proc scheduler starting `ProcScr_SaveMenu` and jumping between its labels
 * @param hardware display hardware (`vram`) receiving main choice OBJ graphics
 * @param rom ROM view supplying `Img_GameMainMenuObjs`
 * @param playSt persistent play state whose `textSpeed` is set by [startSaveMenu]
 * @param script `ProcScr_SaveMenu`, [SaveMenuNewGame.script]
 * @param menu post-chapter menu helper supplying [SaveMenuPostChapter.setupSaveMenuScreenLcd]
 * @param choice option bitfield builder (`InitSaveMenuChoice`)
 */
public class SaveMenuStart(
    private val engine: ProcEngine,
    private val hardware: BgHardware,
    private val rom: RomView,
    private val playSt: PlaySt,
    private val script: ProcScript,
    private val menu: SaveMenuPostChapter,
    private val choice: SaveMenuChoice,
    /** Callbacks for the parts owned by other tasks. */
    public val hooks: Hooks = Hooks(),
) {
    /** Parts of the setup owned by other tasks. */
    public class Hooks(
        /**
         * `SaveMenuGetValidMenuAmt(MAIN_MENU_OPTION_EXTRAS, proc)` (`src/difficultymenu.c`):
         * returns the index of [PostSaveMenu.MAIN_MENU_OPTION_EXTRAS] in `main_options` (the
         * count of active main menu options before `MAIN_MENU_OPTION_EXTRAS`); defaults to `0` as
         * a stand-in until the Extras return path is ported.
         */
        public var getValidMenuAmt: (SaveMenuState) -> Int = { 0 },
    )

    /**
     * Starts `ProcScr_SaveMenu` blocking [parent], sets [SaveMenuState.mainSelBitfile] to
     * [PostSaveMenu.MAIN_MENU_OPTION_EXIT] (`0x100`, so backing out returns to the title screen),
     * clears [SaveMenuState.extraSelBitfile], and sets [PlaySt.textSpeed] to [TEXT_SPEED_FAST] (`2`).
     *
     * Ported from src/savemenu.c: StartSaveMenu (verified: the blocked parent, `main_sel_bitfile`,
     * `extra_sel_bitfile` and the text speed at f921 of `ram_trace_title_continue`)
     */
    public fun startSaveMenu(parent: Proc): Proc? {
        val proc = engine.startBlocking(script, parent) ?: return null
        val state = proc.state as SaveMenuState
        state.mainSelBitfile = START_SEL_BITFILE
        state.extraSelBitfile = 0
        playSt.textSpeed = TEXT_SPEED_FAST
        return proc
    }

    /**
     * Rebuilds the screen state: resets the help text state, sets up the backgrounds from
     * `gBgConfig_SaveMenu`, hides every layer, mode 0, BG priorities 0..3 and the blend setup.
     *
     * Ported from src/savemenu.c: SaveMenu_Init
     */
    public fun saveMenuInit() {
        menu.setupSaveMenuScreenLcd()
    }

    /**
     * Loads the Extras / main choice object graphics, builds the option lists and picks the
     * entry the menu starts on: the Extras entry when [SaveMenuState.mainSelBitfile] is
     * [PostSaveMenu.MAIN_MENU_OPTION_EXTRAS], else the first main option at the main loop.
     * [SaveMenuState.menuXOffset] (`unk_2f` in the decomp) follows the target label (`0` on
     * [SaveMenuNewGame.PL_MAIN_LOOP], `0xDC` on [SaveMenuNewGame.PL_SAVE_SLOT_SEL]).
     *
     * Partially ported from src/savemenu.c: SaveMenu_LoadExtraMenuGraphics (verified: the
     * fresh-start branch (`main_sel_bitfile` 0x100) and the main loop label at f943 of the title
     * runs; not verified: the Extras return branch, whose valid-amount query is a [Hooks]
     * stand-in, and the slot select label's `unk_2f`)
     */
    public fun saveMenuLoadExtraMenuGraphics(proc: Proc) {
        val state = proc.state as SaveMenuState
        loadMainChoiceGraphics()
        choice.initSaveMenuChoice(state)

        if (state.mainSelBitfile == PostSaveMenu.MAIN_MENU_OPTION_EXTRAS) {
            state.mainSelect = hooks.getValidMenuAmt(state)
        } else {
            state.jumpLabel = SaveMenuNewGame.PL_MAIN_LOOP
            state.susSlot = 0
            state.mainSelect = 0
            state.extraSelect = 0
            state.extrasXOffset = 0
            state.mainSelBitfile =
                SaveMenuChoice.saveMenuGetBitfile(state.mainOptions, state.mainSelect)
        }

        if (state.jumpLabel == SaveMenuNewGame.PL_MAIN_LOOP) state.menuXOffset = 0
        if (state.jumpLabel == SaveMenuNewGame.PL_SAVE_SLOT_SEL) state.menuXOffset = MENU_X_OFFSET
    }

    /** Decompresses `Img_GameMainMenuObjs` to the main choice string tiles. */
    private fun loadMainChoiceGraphics() {
        rom.decompressInto(
            IMG_GAME_MAIN_MENU_OBJS, hardware.vram, OBJ_VRAM_OFFSET + CHOICE_STR_OFFSET,
        )
    }

    /**
     * One frame of the slide back from the slot select to the main list (B on the slot select):
     * sets [SaveMenuState.jumpLabel] to [SaveMenuNewGame.PL_BACK_TO_MAIN], advances
     * [SaveMenuState.scrollCnt] (`scroll_cnt`), moves [SaveMenuState.menuXOffset] (`unk_2f` in
     * the decomp) from `0xDC` back toward `0` on a 14-frame quadratic ease (`14^2 = 0xC4`), and
     * at frame 14 reloads the main choice graphics and ends the repeat.
     *
     * Ported from src/savemenu.c: SaveMenuScrollBackToMain
     */
    public fun saveMenuScrollBackToMain(proc: Proc) {
        val state = proc.state as SaveMenuState
        state.jumpLabel = SaveMenuNewGame.PL_BACK_TO_MAIN
        state.scrollCnt = (state.scrollCnt + 1) and BYTE_MASK
        // `unk` in the decomp: remaining frames until the 14-frame ease settles at 0.
        val remainingFrames = SCROLL_FRAMES - state.scrollCnt
        state.menuXOffset =
            (remainingFrames * MENU_X_OFFSET * remainingFrames / SCROLL_DIVISOR) and BYTE_MASK
        if (state.scrollCnt == SCROLL_FRAMES) {
            loadMainChoiceGraphics()
            engine.breakProc(proc)
        }
    }

    /**
     * Jumps the script to the label in [SaveMenuState.jumpLabel] (`jump_label`).
     *
     * Ported from src/savemenu.c: SaveMenu_JumpToTarget
     */
    public fun saveMenuJumpToTarget(proc: Proc) {
        engine.goto(proc, (proc.state as SaveMenuState).jumpLabel)
    }

    private companion object {
        /** `MAIN_MENU_OPTION_EXIT` (`0x100`): initial `proc->main_sel_bitfile` set by `StartSaveMenu`. */
        const val START_SEL_BITFILE = PostSaveMenu.MAIN_MENU_OPTION_EXIT

        /** Fast text speed (`2`, two chars/frame) configured for title save menu help boxes. */
        const val TEXT_SPEED_FAST = 2

        /** `Img_GameMainMenuObjs` (ROM). */
        const val IMG_GAME_MAIN_MENU_OBJS = SaveMenuScreen.IMG_GAME_MAIN_MENU_OBJS

        /** Base byte offset of OBJ VRAM (`OBJ_VRAM0`) inside `hardware.vram`. */
        const val OBJ_VRAM_OFFSET = 0x10000

        /** Byte size of one 4bpp GBA tile (`TILE_SIZE_4BPP`). */
        const val TILE_SIZE_4BPP = 0x20

        /** `OBJCHR_SAVEMENU_MAINCHOICE_STR` (`0x200` tiles of `0x20` bytes). */
        const val CHOICE_STR_OFFSET = SaveMenuScreen.OBJCHR_SAVEMENU_MAINCHOICE_STR * TILE_SIZE_4BPP

        /** Horizontal menu offset `unk_2f` (`0xDC`) positioning the save-slot panel on screen. */
        const val MENU_X_OFFSET = 0xDC

        /** Duration in frames (`0xE` = 14) of the slide back from slot select to main menu. */
        const val SCROLL_FRAMES = 0xE

        /** Quadratic ease divisor (`14 * 14 = 0xC4`) in `SaveMenuScrollBackToMain`. */
        const val SCROLL_DIVISOR = 0xC4

        /** Low-byte mask for `u8` struct fields (`scroll_cnt`, `unk_2f`). */
        const val BYTE_MASK = 0xFF
    }
}
