package fe8.game.opinfo

/**
 * Class-name intro proc and display-font glyph lookup (`src/opinfo.c`, `src/classdisplayfont.c`):
 * `StartClassNameIntro`, `ClassIntro_Init`, `sub_80B2DF0`, `ClassIntro_LoopIn`,
 * `ClassIntro_LoopOut`, `ClassIntro_DisableAllExceptBg1`, `ClassIntro_OnEnd`, and
 * `GetClassDisplayFontInfo`.
 */
public object ClassNameIntro {
    /** Maximum length of `letterProcsPtr[]` buffer. */
    public const val MAX_LETTERS: Int = 20

    /** State for `gProcScr_opinfoenter` (`0x08A2EF50`). */
    public class ProcState(
        /** `proc->classReelEnt`. */
        public val classReelEnt: Int,
        /** `proc->classId`. */
        public val classId: Int,
        /** `proc->classNameLength`. */
        public var classNameLength: Int = 0,
        /** `proc->timer`. */
        public var timer: Int = 0,
        /** True once `Proc_Break(proc)` is called. */
        public var broken: Boolean = false,
        /** `proc->iconProc` started at timer `60`. */
        public var iconStarted: Boolean = false,
        /** True once `Proc_Goto(proc->iconProc, 4)` ran at timer `20` in `LoopOut`. */
        public var iconGotoEnd: Boolean = false,
        /** Letter indices started in `LoopIn`. */
        public val letterStarted: BooleanArray = BooleanArray(MAX_LETTERS),
        /** Letter indices broken in `LoopOut`. */
        public val letterBroken: BooleanArray = BooleanArray(MAX_LETTERS),
    )

    /** Platform hooks for [ClassNameIntro]. */
    public interface Env {
        /** Prepares BG/OAM/palette state for the class-name intro. */
        public fun initIntroGraphics(proc: ProcState)

        /** Starts the class icon & flare FX procs at timer `60`. */
        public fun startIconAndFlare(proc: ProcState)

        /** Starts letter sub-proc at [index]. */
        public fun startLetter(proc: ProcState, index: Int)

        /** Sends `Proc_Break` to letter sub-proc at [index]. */
        public fun breakLetter(proc: ProcState, index: Int)

        /** Calls `Proc_Goto(iconProc, 4)`. */
        public fun gotoIconFadeOut(proc: ProcState)

        /** `SetDispEnable(false, true, false, false, false)`. */
        public fun enableOnlyBg1()

        /** `EndAllProcChildren(proc)`. */
        public fun endAllChildren(proc: ProcState)

        /** `SetClassReelMode(3)`. */
        public fun setClassReelMode(mode: Int)

        /** `SetBlendBrighten` + `SetBlendBackdropA(1)`. */
        public fun setBlendBrighten(coeff: Int) {}
    }

    /**
     * Ported from src/classdisplayfont.c: GetClassDisplayFontInfo
     *
     * Maps ASCII `'a'..'z'`, `'A'..'Z'`, and `'.'` to their `gClassDisplayFontData[]` index,
     * returning `-1` for unsupported characters.
     */
    public fun getClassDisplayFontInfo(ch: Char): Int {
        val code = ch.code
        if (code in 0x61..0x7A) return code - 0x47
        if (code in 0x41..0x5A) return code - 0x41
        if (code == 0x2E) return 0x34
        return -1
    }

    /**
     * Ported from src/opinfo.c: StartClassNameIntro
     *
     * Starts `gProcScr_opinfoenter` for [classReelEnt] / [classId].
     */
    public fun startClassNameIntro(classReelEnt: Int, classId: Int): ProcState =
        ProcState(classReelEnt = classReelEnt, classId = classId)

    /**
     * Ported from src/opinfo.c: ClassIntro_Init
     *
     * Resets intro timer and initializes graphics via [Env.initIntroGraphics].
     */
    public fun classIntroInit(env: Env, proc: ProcState) {
        proc.timer = 0
        env.initIntroGraphics(proc)
    }

    /**
     * Transcribed from src/opinfo.c: sub_80B2DF0
     * (not verified: marked unused in `src/opinfo.c`).
     */
    public fun brightenFadeLoop(env: Env, proc: ProcState) {
        env.setBlendBrighten(proc.timer / 2)
        proc.timer++
        if (proc.timer == 32) {
            proc.timer = 0
            proc.broken = true
        }
    }

    /**
     * Ported from src/opinfo.c: ClassIntro_LoopIn
     *
     * Spawns letter procs every 2 frames from `timer == 16`, spawns icon/flare at `timer == 60`,
     * and breaks at `timer >= 96`.
     */
    public fun classIntroLoopIn(env: Env, proc: ProcState) {
        if (proc.timer == 60) {
            proc.iconStarted = true
            env.startIconAndFlare(proc)
        }
        if (proc.timer >= 96) {
            proc.broken = true
            proc.timer = 0
            return
        }
        if (proc.timer > 15) {
            val rel = proc.timer - 0x10
            if ((rel and 1) == 0) {
                val idx = (rel / 2) + 1
                if (idx < proc.classNameLength && idx < MAX_LETTERS) {
                    proc.letterStarted[idx] = true
                    env.startLetter(proc, idx)
                }
            }
        }
        proc.timer++
    }

    /**
     * Ported from src/opinfo.c: ClassIntro_LoopOut
     *
     * Sends fade-out goto to icon at `timer == 20`, breaks letters every 3 frames,
     * and breaks at `timer >= 80`.
     */
    public fun classIntroLoopOut(env: Env, proc: ProcState) {
        if (proc.timer == 20) {
            proc.iconGotoEnd = true
            env.gotoIconFadeOut(proc)
        }
        if (proc.timer >= 80) {
            proc.broken = true
            proc.timer = 0
            return
        }
        if ((proc.timer % 3) == 0) {
            val idx = proc.timer / 3
            if (idx < proc.classNameLength && idx < MAX_LETTERS) {
                proc.letterBroken[idx] = true
                env.breakLetter(proc, idx)
            }
        }
        proc.timer++
    }

    /**
     * Ported from src/opinfo.c: ClassIntro_DisableAllExceptBg1
     *
     * Leaves only BG1 enabled while transitioning between intro and animation display.
     */
    public fun disableAllExceptBg1(env: Env) {
        env.enableOnlyBg1()
    }

    /**
     * Ported from src/opinfo.c: ClassIntro_OnEnd
     *
     * Ends all child procs and sets root `ClassReel` mode to `3`.
     */
    public fun onEnd(env: Env, proc: ProcState) {
        env.endAllChildren(proc)
        env.setClassReelMode(3)
    }
}
