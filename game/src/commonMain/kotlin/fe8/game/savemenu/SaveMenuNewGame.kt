package fe8.game.savemenu

import fe8.game.save.BmSaveLib
import fe8.game.save.NewGameRam
import gbafe.proc.Proc
import gbafe.proc.ProcArgFunc
import gbafe.proc.ProcBoolFunc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.block
import gbafe.proc.ProcScripts.call
import gbafe.proc.ProcScripts.callArg
import gbafe.proc.ProcScripts.end
import gbafe.proc.ProcScripts.goto
import gbafe.proc.ProcScripts.label
import gbafe.proc.ProcScripts.name
import gbafe.proc.ProcScripts.repeat
import gbafe.proc.ProcScripts.sleep
import gbafe.proc.ProcScripts.whileTrue
import gbafe.proc.ProcScripts.yield
import gbafe.render.ArchivedPaletteFade
import gbafe.render.BgHardware

/**
 * The main-menu / new-game side of `ProcScr_SaveMenu` (`src/savemenu.c`): holds the full save-menu
 * proc script along with the callbacks that launch the difficulty select screen, reload the save
 * menu after returning from it, initialize a new-game save slot for the chosen difficulty, and
 * fade out into the prologue. Callbacks belonging to other save-menu states (`SaveMenu_Init`,
 * main menu loop, slot select, extra screens) run through [Hooks]; [SaveMenuAssembly.wireNewGame]
 * connects them.
 */
public class SaveMenuNewGame(
    private val engine: ProcEngine,
    private val hardware: BgHardware,
    private val saveLib: BmSaveLib,
    private val ram: NewGameRam,
    private val fade: ArchivedPaletteFade,
    /** Callbacks connecting the rest of `ProcScr_SaveMenu`, the difficulty screen, and audio. */
    public val hooks: Hooks = Hooks(),
) {
    /** External callbacks wired by [SaveMenuAssembly.wireNewGame] or tests. */
    public class Hooks(
        /**
         * `StartBgmVolumeChange(volumeInit, volumeEnd, duration, parent)` (`include/soundwrapper.h`),
         * called by [saveMenuNewGame] to fade the title BGM out.
         */
        public var startBgmVolumeChange: (Int, Int, Int, Int) -> Unit = { _, _, _, _ -> },
        /**
         * `NewNewGameDifficultySelect(proc)` (`src/difficultymenu.c`); wired to
         * [DifficultyMenu.newNewGameDifficultySelect].
         */
        public var newNewGameDifficultySelect: ProcFunc = ProcFunc { },
        /**
         * Graphics reload portion of `SaveMenu_ReloadScreenFormDifficulty` (`ResetTextFont`
         * through `SaveMenuInitSlotPalette`); wired by [SaveMenuAssembly.wireNewGame].
         */
        public var reloadScreenGraphics: ProcFunc = ProcFunc { },
        /** `PostSaveMenuHandler(proc)` (`src/savemenu.c`); wired to [SaveMenuPostChapter.hooks]. */
        public var postSaveMenuHandler: ProcFunc = ProcFunc { },
        /** `SaveMenu_SaveSlotSelectLoop(proc)` (`src/savemenu.c`); wired to [SaveMenuSelectLoop]. */
        public var saveSlotSelectLoop: ProcFunc = ProcFunc { },
        /** Other `PROC_CALL` / `PROC_REPEAT` functions of `ProcScr_SaveMenu` by C name; default no-op. */
        public val funcs: MutableMap<String, ProcFunc> = HashMap(),
        /** `PROC_WHILE` predicates of `ProcScr_SaveMenu` by C name; default false. */
        public val conds: MutableMap<String, ProcBoolFunc> = HashMap(),
    )

    /** Wraps a `PROC_CALL` or `PROC_REPEAT` entry in [Hooks.funcs] by its decomp C symbol name. */
    private fun hookFunc(cName: String) = ProcFunc { proc -> hooks.funcs[cName]?.invoke(proc) }

    /** Wraps a `PROC_WHILE` entry in [Hooks.conds] by its decomp C symbol name. */
    private fun hookCond(cName: String) =
        ProcBoolFunc { proc -> hooks.conds[cName]?.invoke(proc) ?: false }

    /** Emits `PROC_CALL_ARG(NewFadeIn, speed)` for `ProcScr_SaveMenu`. */
    private fun fadeIn(speed: Int) = callArg(
        ProcArgFunc { fadeSpeed, proc -> fade.newFadeIn(fadeSpeed, proc); true },
        speed,
    )

    /** Emits `PROC_CALL_ARG(NewFadeOut, speed)` for `ProcScr_SaveMenu`. */
    private fun fadeOut(speed: Int) = callArg(
        ProcArgFunc { fadeSpeed, proc -> fade.newFadeOut(fadeSpeed, proc); true },
        speed,
    )

    /**
     * `ProcScr_SaveMenu` (`src/savemenu.c`). Command indices match the ROM script (labels and
     * `PROC_NAME` count as commands). Callbacks owned by other save-menu modules go through [Hooks].
     */
    public val script: ProcScript = ProcScript(
        "ProcScr_SaveMenu",
        listOf(
            name("savemenu"),
            label(PL_INIT),
            yield(),
            call(hookFunc("SaveMenu_Init")),
            yield(),
            call(hookFunc("SaveMenu_InitScreen")),
            call(hookFunc("SaveMenu_LoadExtraMenuGraphics")),
            yield(),
            fadeIn(FADE_SPEED_DEFAULT),
            whileTrue(ProcBoolFunc { fade.exists() }),
            yield(),
            whileTrue(hookCond("MusicProc4Exists")),
            call(hookFunc("SaveMenu_JumpToTarget")),
            label(PL_MAIN_LOOP),
            repeat(hookFunc("SameMenu_CtrlLoop")),
            goto(PL_EXIT),
            label(PL_DIFFICULTY_SEL),
            call(ProcFunc { saveMenuResetLcdFormDifficulty(it) }),
            fadeOut(FADE_SPEED_DEFAULT),
            whileTrue(ProcBoolFunc { fade.fadeOutExists() }),
            call(ProcFunc { hardware.lcd.setDispEnable(0, 0, 0, 0, 0) }), // DisableAllGfx
            call(ProcFunc { hooks.newNewGameDifficultySelect.invoke(it) }),
            yield(),
            call(ProcFunc { saveMenuReloadScreenFormDifficulty(it) }),
            call(ProcFunc { saveMenuResetLcdFormDifficulty(it) }),
            fadeIn(FADE_SPEED_DEFAULT),
            whileTrue(ProcBoolFunc { fade.exists() }),
            call(ProcFunc { saveMenuPostDifficultHandler(it) }),
            label(PL_SAVE_SLOT_SEL),
            call(hookFunc("SaveMenuSlotSelDrawSprite")),
            yield(),
            repeat(ProcFunc { hooks.saveSlotSelectLoop.invoke(it) }),
            goto(PL_EXIT),
            label(PL_EXEC_MISC_OPTION),
            sleep(5),
            call(hookFunc("_ExecSaveMenuMiscOption")),
            goto(PL_SAVE_SLOT_SEL),
            label(PL_SLOT_SELECTED),
            sleep(1),
            call(hookFunc("SaveMenuRegisterSlotSelected")),
            sleep(1),
            repeat(hookFunc("SaveMenuWaitSlotBoxScrolling")),
            goto(PL_SAVE_SLOT_SEL),
            label(PL_SCROLL_SLOT),
            repeat(hookFunc("SaveMenuScrollSlot")),
            goto(PL_SAVE_SLOT_SEL),
            label(PL_BACK_TO_MAIN),
            call(hookFunc("SaveMenu_EndHelpPromptSprite")),
            repeat(hookFunc("SaveMenuScrollBackToMain")),
            goto(PL_MAIN_LOOP),
            label(PL_8),
            repeat(hookFunc("sub_80A9A68")),
            label(PL_9),
            repeat(hookFunc("sub_80A9AB0")),
            label(PL_12),
            call(hookFunc("sub_80A9A08")),
            repeat(hookFunc("sub_80A9AF4")),
            label(PL_13),
            repeat(hookFunc("sub_80A9B44")),
            label(PL_10),
            repeat(hookFunc("sub_80A9B90")),
            label(PL_POST_BONUS_CLAIM),
            call(hookFunc("SaveMenuStartBonusClaim")),
            yield(),
            repeat(hookFunc("sub_80A9E1C")),
            label(PL_EXEC_EXTRA_MISC_OPTION),
            fadeOut(FADE_SPEED_DEFAULT),
            whileTrue(ProcBoolFunc { fade.fadeOutExists() }),
            whileTrue(hookCond("IsMusicProc2Running")),
            call(hookFunc("SaveMenuStartExtraMiscScreen")),
            yield(),
            call(hookFunc("SaveMenu_Init")),
            yield(),
            call(hookFunc("SaveMenu_InitScreen")),
            call(hookFunc("SaveMenu_LoadExtraMenuGraphics")),
            yield(),
            fadeIn(FADE_SPEED_DEFAULT),
            whileTrue(ProcBoolFunc { fade.exists() }),
            whileTrue(hookCond("IsMusicProc2Running")),
            call(hookFunc("SaveMenuPostExtraMiscScreen")),
            label(PL_BLOCKING),
            block(),
            label(PL_NEW_GAME),
            fadeOut(FADE_SPEED_FAST),
            whileTrue(ProcBoolFunc { fade.fadeOutExists() }),
            goto(PL_EXIT),
            label(PL_EXIT_FADE),
            fadeOut(FADE_SPEED_DEFAULT),
            whileTrue(ProcBoolFunc { fade.fadeOutExists() }),
            label(PL_EXIT),
            yield(),
            call(ProcFunc { hooks.postSaveMenuHandler.invoke(it) }),
            yield(),
            end(),
        ),
        newState = { SaveMenuState() },
    )

    /**
     * Jumps the save menu to its new-game exit (`PL_SAVEMENU_NEW_GAME`: fast fade-out, then
     * `PostSaveMenuHandler`) and fades the title BGM out.
     *
     * Ported from src/savemenu.c: SaveMenu_NewGame (verified: the jump to the label at f1174, and
     * the script position at the `SaveMenu_NewGame` call dumps of the title continue run
     * `f1176` and resume run `f1063` (`PC-11j`); not verified: the `StartBgmVolumeChange`
     * arguments, music is not in the dumps)
     */
    public fun saveMenuNewGame(proc: Proc) {
        engine.goto(proc, PL_NEW_GAME)
        hooks.startBgmVolumeChange(BGM_VOLUME, 0, BGM_DURATION, 0)
    }

    /**
     * Writes a new game to the selected slot (`SaveMenuProc::sus_slot`): difficulty `0` is normal
     * without tutorial, `1` is normal with tutorial, `2` is hard with tutorial (`CHAPTER_MODE_COMMON`).
     * A cancelled choice (`3`) leaves the C locals uninitialised; the menu never writes then, so
     * `else -> return` is a defensive Kotlin guard.
     *
     * Ported from src/savemenu.c: SaveMenuWriteNewGame
     */
    public fun saveMenuWriteNewGame(proc: Proc) {
        val state = proc.state as SaveMenuState
        val isTutorial: Int
        val isDifficult: Boolean
        when (state.difficulty) {
            0 -> { isTutorial = 0; isDifficult = false }
            1 -> { isTutorial = 1; isDifficult = false }
            2 -> { isTutorial = 1; isDifficult = true }
            else -> return
        }
        saveLib.writeNewGameSave(ram, state.susSlot, isDifficult, CHAPTER_MODE_COMMON, isTutorial)
    }

    /**
     * Clears the scroll counter and disables WIN0, WIN1, and the object window while configuring
     * WIN0 to enable all layers and the outside region to disable all layers, preparing LCD
     * window state before/after entering the difficulty select screen.
     *
     * Ported from src/savemenu.c: SaveMenu_ResetLcdFormDifficulty
     */
    public fun saveMenuResetLcdFormDifficulty(proc: Proc) {
        (proc.state as SaveMenuState).scrollCnt = 0
        hardware.lcd.setWinEnable(0, 0, 0)
        hardware.lcd.setWin0Layers(1, 1, 1, 1, 1)
        hardware.lcd.setWOutLayers(0, 0, 0, 0, 0)
    }

    /**
     * Rebuilds the save menu screen after returning from the difficulty select screen: clears BG0
     * and BG1, reloads save-menu graphics and slot palettes, unblocks the save-draw procs, and
     * (unless the difficulty choice was cancelled) points the menu at slot select with the slot
     * panel horizontal offset (`unk_2f = 0xDC`).
     *
     * Ported from src/savemenu.c: SaveMenu_ReloadScreenFormDifficulty
     */
    public fun saveMenuReloadScreenFormDifficulty(proc: Proc) {
        val state = proc.state as SaveMenuState
        // Clear difficulty description/panel layers before reloading save menu graphics.
        hardware.fill(hardware.mapBuffer(BG0), 0)
        hardware.fill(hardware.mapBuffer(BG1), 0)
        hooks.reloadScreenGraphics.invoke(proc)
        engine.unblockEachMarked(SaveDrawLifecycle.PROC_MARK_SAVEDRAW)
        engine.unblockEachMarked(PROC_MARK_D)
        hardware.enableBgSyncByMask(BG_SYNC_BG0_BG1)
        if (state.difficulty != DIFFICULTY_CANCEL) {
            // Confirming a difficulty proceeds to picking which save slot receives the new game.
            state.jumpLabel = PL_SAVE_SLOT_SEL
            state.menuXOffset = MENU_X_OFFSET
        }
        hardware.enablePaletteSync()
    }

    /**
     * Routes the save menu after returning from difficulty select: returns to the main menu loop
     * (`PL_SAVEMENU_MAIN_LOOP`) if cancelled (`difficulty == 3`), otherwise advances to save-slot
     * selection (`PL_SAVEMENU_SAVE_SLOT_SEL`).
     *
     * Ported from src/savemenu.c: SaveMenu_PostDifficultHandler
     */
    public fun saveMenuPostDifficultHandler(proc: Proc) {
        val state = proc.state as SaveMenuState
        val label = if (state.difficulty == DIFFICULTY_CANCEL) PL_MAIN_LOOP else PL_SAVE_SLOT_SEL
        engine.goto(proc, label)
    }

    /** `PL_SAVEMENU_*` labels (`include/savemenu.h`) and constants of `src/savemenu.c`. */
    public companion object {
        /** `PL_SAVEMENU_INIT` (`include/savemenu.h`): initial screen setup and fade-in. */
        public const val PL_INIT: Int = 0

        /** `PL_SAVEMENU_DIFFICULTY_SEL` (`include/savemenu.h`): new-game difficulty selection screen. */
        public const val PL_DIFFICULTY_SEL: Int = 1

        /** `PL_SAVEMENU_MAIN_LOOP` (`include/savemenu.h`): main save menu option loop. */
        public const val PL_MAIN_LOOP: Int = 2

        /** `PL_SAVEMENU_SCROLL_SLOT` (`include/savemenu.h`): scroll from main menu into slot select. */
        public const val PL_SCROLL_SLOT: Int = 3

        /** `PL_SAVEMENU_BACK_TO_MAIN` (`include/savemenu.h`): scroll back from slot select to main menu. */
        public const val PL_BACK_TO_MAIN: Int = 4

        /** `PL_SAVEMENU_SAVE_SLOT_SEL` (`include/savemenu.h`): save-slot selection loop. */
        public const val PL_SAVE_SLOT_SEL: Int = 5

        /** `PL_SAVEMENU_SLOT_SELECTED` (`include/savemenu.h`): slot action executed, wait for slot scroll. */
        public const val PL_SLOT_SELECTED: Int = 6

        /** `PL_SAVEMENU_EXEC_MISC_OPTION` (`include/savemenu.h`): execute miscellaneous slot option. */
        public const val PL_EXEC_MISC_OPTION: Int = 7

        /** `PL_SAVEMENU_8` (`include/savemenu.h`): unnamed label in decomp (`sub_80A9A68`, Extras menu loop/entry). */
        public const val PL_8: Int = 8

        /** `PL_SAVEMENU_9` (`include/savemenu.h`): unnamed label in decomp (`sub_80A9AB0`, Extras sub-state). */
        public const val PL_9: Int = 9

        /** `PL_SAVEMENU_10` (`include/savemenu.h`): unnamed label in decomp (`sub_80A9B90`, Extras sub-state). */
        public const val PL_10: Int = 10

        /** `PL_SAVEMENU_POST_BONUS_CLAIM` (`include/savemenu.h`): launch and wait for bonus claim menu. */
        public const val PL_POST_BONUS_CLAIM: Int = 11

        /** `PL_SAVEMENU_12` (`include/savemenu.h`): unnamed label in decomp (`sub_80A9A08`/`sub_80A9AF4`). */
        public const val PL_12: Int = 12

        /** `PL_SAVEMENU_13` (`include/savemenu.h`): unnamed label in decomp (`sub_80A9B44`). */
        public const val PL_13: Int = 13

        /** `PL_SAVEMENU_EXEC_EXTRA_MISC_OPTION` (`include/savemenu.h`): run an Extras screen and reload. */
        public const val PL_EXEC_EXTRA_MISC_OPTION: Int = 14

        /** `PL_SAVEMENU_EXIT` (`include/savemenu.h`): run `PostSaveMenuHandler` and terminate. */
        public const val PL_EXIT: Int = 15

        /** `PL_SAVEMENU_EXIT_FADE` (`include/savemenu.h`): 8-frame fade-out before exit. */
        public const val PL_EXIT_FADE: Int = 17

        /** `PL_SAVEMENU_NEW_GAME` (`include/savemenu.h`): 4-frame fade-out when launching a chapter/new game. */
        public const val PL_NEW_GAME: Int = 18

        /** `PL_SAVEMENU_BLOCKING` (`include/savemenu.h`): parked blocked state in `ProcScr_SaveMenu`. */
        public const val PL_BLOCKING: Int = 21

        /** `PROC_MARK_D` (`include/proc.h`): proc mark unblocked on return from difficulty select. */
        private const val PROC_MARK_D = 13

        /** Sentinel difficulty value (`3`) written on B-cancel in `DifficultySelect_Loop_KeyHandler`. */
        private const val DIFFICULTY_CANCEL = 3

        /** `SaveMenuProc::unk_2f` horizontal offset (`0xDC` px) positioning the save-slot panel on screen. */
        private const val MENU_X_OFFSET = 0xDC

        /** `CHAPTER_MODE_COMMON` (`include/types.h`): initial chapter mode passed to `WriteNewGameSave`. */
        private const val CHAPTER_MODE_COMMON = 1

        /** `BG0_SYNC_BIT | BG1_SYNC_BIT` (`include/hardware.h`). */
        private const val BG_SYNC_BG0_BG1 = 3

        private const val BG0 = 0
        private const val BG1 = 1
        private const val FADE_SPEED_DEFAULT = 8
        private const val FADE_SPEED_FAST = 4

        /** Initial BGM volume (`0xC0`) passed to `StartBgmVolumeChange` when starting a game. */
        private const val BGM_VOLUME = 0xC0

        /** BGM fade duration in frames (`0x10`) passed to `StartBgmVolumeChange`. */
        private const val BGM_DURATION = 0x10
    }
}
