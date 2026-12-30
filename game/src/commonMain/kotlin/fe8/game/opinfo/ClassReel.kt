package fe8.game.opinfo

/**
 * Root Class Reel lifecycle (`src/opinfo.c`): `StartClassReel`, `SetClassReelMode`,
 * `GetClassReelEntry`, `ClassReel_Init`, `ClassReel_ButtonPress_GoToTitle`, `sub_80B2904`,
 * `ClassReel_FadeOutBGM`, and `ClassReel_OnEnd`.
 */
public object ClassReel {
    /** `A_BUTTON | B_BUTTON | START_BUTTON` mask that aborts the Class Reel. */
    public const val EXIT_KEY_MASK: Int = (1 shl 0) or (1 shl 1) or (1 shl 3)

    /** `GAME_ACTION_EVENT_RETURN` (`GameControl.GAME_ACTION_EVENT_RETURN`). */
    public const val GAME_ACTION_EVENT_RETURN: Int = 0

    /** `GAME_ACTION_CLASS_REEL` (`GameControl.GAME_ACTION_CLASS_REEL`). */
    public const val GAME_ACTION_CLASS_REEL: Int = 1

    /** Proc label jumped to when the reel finishes naturally. */
    public const val LABEL_FADE_OUT: Int = 4

    /** Proc label jumped to when the player presses A/B/START. */
    public const val LABEL_END: Int = 5

    /** State for `gProcScr_opinfo` (`0x08A2EEF0`). */
    public class ProcState(
        /** `proc->classSet`. */
        public var classSet: Int = 0,
        /** `proc->index`. */
        public var index: Int = 0,
        /** `proc->mode` (`1` = wait, `2` = start intro, `3` = start anim display). */
        public var mode: Int = 0,
        /** `proc->unk_32`. */
        public var unk32: Int = 0,
        /** `proc->unk_38`. */
        public var unk38: Int = 0,
        /** `proc->unk_3c`. */
        public var unk3c: Int = 0,
        /** Active entry pointer (`0` when end of set). */
        public var classReelEnt: Int = 0,
        /** Last proc label jumped to (`-1` if none). */
        public var gotoLabel: Int = -1,
    )

    /** Platform hooks for [ClassReel]. */
    public interface Env {
        /** `gKeyStatusPtr->heldKeys`. */
        public fun heldKeys(): Int

        /** Looks up `GetClassReelEntry(classSet, index)` (`0` at sentinel). */
        public fun classReelEntryPtr(classSet: Int, index: Int): Int

        /** Returns the active `gProcScr_opinfo` state, if running. */
        public fun findClassReelProc(): ProcState?

        /** `SetupBackgrounds(NULL)`. */
        public fun setupBackgrounds()

        /** `NewEfxAnimeDrvProc()`. */
        public fun newEfxAnimeDrvProc()

        /** `EndEfxAnimeDrvProc()`. */
        public fun endEfxAnimeDrvProc()

        /** `ResetClassReelSpell()`. */
        public fun resetClassReelSpell()

        /** `SetDispEnable(false, false, false, false, false)`. */
        public fun disableAllDisplay()

        /** Resets BG0..BG3 positions to `(0, 0)`. */
        public fun resetBgPositions()

        /** Ends active `BmFadeIN`/`BmFadeOUT` procs. */
        public fun endFadeProcs()

        /** `EndAllProcChildren(proc)`. */
        public fun endAllChildren(proc: ProcState)

        /** `Sound_FadeOutBGM(speed)`. */
        public fun fadeOutBgm(speed: Int)

        /** `SetNextGameActionId(actionId)`. */
        public fun setNextGameActionId(actionId: Int)

        /** `StartClassNameIntro(proc, ent)`. */
        public fun startClassNameIntro(proc: ProcState, entPtr: Int)

        /** `StartClassAnimDisplay(proc, ent)`. */
        public fun startClassAnimDisplay(proc: ProcState, entPtr: Int)

        /** `sub_8009A84(0)` + `EndActiveClassReelBgColorProc()`. */
        public fun cleanupReelResources()
    }

    /**
     * Ported from src/opinfo.c: StartClassReel
     *
     * Starts `gProcScr_opinfo` for [classSet] in [ProcState].
     */
    public fun startClassReel(classSet: Int): ProcState = ProcState(classSet = classSet)

    /**
     * Ported from src/opinfo.c: SetClassReelMode
     *
     * Updates `proc->mode` on the active `gProcScr_opinfo` instance if present.
     */
    public fun setClassReelMode(env: Env, mode: Int) {
        env.findClassReelProc()?.mode = mode
    }

    /**
     * Ported from src/opinfo.c: GetClassReelEntry
     *
     * Looks up the `ClassReelEnt*` pointer for `[classSet, index]` (`0` at end of table).
     */
    public fun getClassReelEntry(env: Env, classSet: Int, index: Int): Int =
        env.classReelEntryPtr(classSet, index)

    /**
     * Ported from src/opinfo.c: ClassReel_Init
     *
     * Initializes backgrounds, mini-anim driver, display enable bits, BG scroll, and mode `2`.
     */
    public fun classReelInit(env: Env, proc: ProcState) {
        env.setupBackgrounds()
        env.newEfxAnimeDrvProc()
        env.resetClassReelSpell()
        proc.unk38 = 0
        proc.unk3c = 0
        env.disableAllDisplay()
        env.resetBgPositions()
        proc.index = 0
        proc.mode = 2
        proc.unk32 = 0
    }

    /**
     * Transcribed from src/opinfo.c: ClassReel_ButtonPress_GoToTitle
     * (not verified: `ram_trace_title_idle_reel` exits via `ClassReel_FadeOutBGM`, not button).
     *
     * Ends fades/children, fades BGM at speed `1`, blanks display, sets return action, jumps to `5`.
     */
    public fun buttonPressGoToTitle(env: Env, proc: ProcState) {
        env.endFadeProcs()
        env.endAllChildren(proc)
        env.fadeOutBgm(1)
        env.disableAllDisplay()
        env.setNextGameActionId(GAME_ACTION_EVENT_RETURN)
        proc.gotoLabel = LABEL_END
    }

    /**
     * Ported from src/opinfo.c: sub_80B2904
     *
     * Main state machine for `gProcScr_opinfo`: mode `2` starts intro (or finishes at sentinel),
     * mode `3` starts anim display, mode `1` polls A/B/START exit keys.
     */
    public fun loop(env: Env, proc: ProcState) {
        when (proc.mode) {
            2 -> {
                val ent = getClassReelEntry(env, proc.classSet, proc.index)
                proc.classReelEnt = ent
                if (ent == 0) {
                    env.setNextGameActionId(GAME_ACTION_CLASS_REEL)
                    proc.gotoLabel = LABEL_FADE_OUT
                } else {
                    proc.index++
                    proc.mode = 1
                    env.startClassNameIntro(proc, ent)
                }
            }
            3 -> {
                env.startClassAnimDisplay(proc, proc.classReelEnt)
                proc.mode = 1
            }
            1 -> {
                if ((env.heldKeys() and EXIT_KEY_MASK) != 0) {
                    buttonPressGoToTitle(env, proc)
                }
            }
        }
    }

    /**
     * Ported from src/opinfo.c: ClassReel_FadeOutBGM
     *
     * Fades BGM out at speed `3`.
     */
    public fun fadeOutBgm(env: Env) {
        env.fadeOutBgm(3)
    }

    /**
     * Ported from src/opinfo.c: ClassReel_OnEnd
     *
     * Ends children, stops `EfxAnimeDrv`, and cleans up reel resources.
     */
    public fun onEnd(env: Env, proc: ProcState) {
        env.endAllChildren(proc)
        env.endEfxAnimeDrvProc()
        env.cleanupReelResources()
    }
}
