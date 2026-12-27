package fe8.game.opinfo

/**
 * Class showcase animation & stat-bar display procs (`src/opinfo.c`): `StartClassAnimDisplay`,
 * `ClassInfoDisplay_Init`, `ClassInfoDisplay_LoopWindowIn`, `ClassInfoDisplay_ExecScript`,
 * `ClassInfoDisplay_LoopScript`, `ClassInfoDisplay_OnEnd`, `StartClassStatsDisplay`, and
 * `ClassStatsDisplay_Loop`.
 */
public object ClassInfoDisplay {
    /** `CLASS_REEL_OP_END`. */
    public const val OP_END: Int = 0

    /** `CLASS_REEL_OP_HIT_CLOSE`. */
    public const val OP_HIT_CLOSE: Int = 1

    /** `CLASS_REEL_OP_CRIT_CLOSE`. */
    public const val OP_CRIT_CLOSE: Int = 2

    /** `CLASS_REEL_OP_RETURN_TO_STANDING`. */
    public const val OP_RETURN_TO_STANDING: Int = 3

    /** `CLASS_REEL_OP_HIT_FAR`. */
    public const val OP_HIT_FAR: Int = 4

    /** `CLASS_REEL_OP_DODGE`. */
    public const val OP_DODGE: Int = 5

    /** `CLASS_REEL_OP_WAIT_FRAMES`. */
    public const val OP_WAIT_FRAMES: Int = 6

    /** `CLASS_REEL_OP_ROUND_END`. */
    public const val OP_ROUND_END: Int = 7

    /** `CLASS_REEL_OP_RETURN_TO_STANDING_ALT`. */
    public const val OP_RETURN_TO_STANDING_ALT: Int = 8

    /** `ANIM_ROUND_HIT_CLOSE`. */
    public const val ANIM_ROUND_HIT_CLOSE: Int = 0

    /** `ANIM_ROUND_CRIT_CLOSE`. */
    public const val ANIM_ROUND_CRIT_CLOSE: Int = 1

    /** `ANIM_ROUND_NONCRIT_FAR`. */
    public const val ANIM_ROUND_NONCRIT_FAR: Int = 2

    /** `ANIM_ROUND_TAKING_MISS_CLOSE`. */
    public const val ANIM_ROUND_TAKING_MISS_CLOSE: Int = 7

    /** One script instruction in `ClassInfoDisplay`'s showcase script. */
    public data class ScriptStep(
        /** Opcode (`OP_*`). */
        public val opCode: Int,
        /** Extra operand (frame count for `OP_WAIT_FRAMES`). */
        public val extra: Int = 0,
    )

    /** State for `gProcScr_ClassInfoDisplay` (`0x08A2F088`). */
    public class DisplayProcState(
        /** `proc->classReelEnt`. */
        public val classReelEnt: Int,
        /** Showcase script words. */
        public val script: List<ScriptStep>,
        /** Current index inside [script]. */
        public var scriptIndex: Int = 0,
        /** `proc->unk_2a` (window height half / wait timer). */
        public var unk2a: Int = 0,
        /** `proc->unk_46` (unit X position, clamps at `180`). */
        public var unk46: Int = 240,
        /** `proc->stats[6]`. */
        public val stats: IntArray = IntArray(6),
        /** Last proc label jumped to (`-1` if none). */
        public var gotoLabel: Int = -1,
        /** True once `Proc_Break(proc)` is called. */
        public var broken: Boolean = false,
    )

    /** State for `gProcScr_opinfogaugedraw` (`0x08A2F138`). */
    public class StatsProcState(
        /** Parent showcase display state. */
        public val display: DisplayProcState,
    )

    /** Platform hooks for [ClassInfoDisplay]. */
    public interface Env {
        /** Initializes BG, terrain FX, mini anim, and palette for the showcase window. */
        public fun initShowcaseResources(proc: DisplayProcState)

        /** `SetWin0Box(0, top, 240, bottom)`. */
        public fun setWin0Box(top: Int, bottom: Int)

        /** `EkrMainMini_SetAnimPosition` + `EkrTerrainfx_SetPosition`. */
        public fun setAnimAndTerrainPos(x: Int)

        /** `EkrMainMini_UpdateAnim` with the given `roundType`. */
        public fun updateMiniAnimRound(roundType: Int)

        /** `EkrMainMini_EndBlock`. */
        public fun endMiniAnimBlock()

        /** `EkrMainMini_CheckBlocking`. */
        public fun isMiniAnimBlocking(): Boolean

        /** Cleans up HBlank, talk, bg color, terrain FX, spell, mini anim, and stats child. */
        public fun teardownShowcaseResources()

        /** `SetClassReelMode(2)`. */
        public fun setClassReelMode(mode: Int)

        /** Emits one gauge pip sprite (`pipLevel` in `1..4`) at `(x, y)`. */
        public fun putGaugePip(x: Int, y: Int, pipLevel: Int)
    }

    /**
     * Ported from src/opinfo.c: StartClassAnimDisplay
     *
     * Starts `gProcScr_ClassInfoDisplay` for [classReelEnt] and [script].
     */
    public fun startClassAnimDisplay(
        classReelEnt: Int,
        script: List<ScriptStep>,
        stats: IntArray = IntArray(6),
    ): DisplayProcState = DisplayProcState(
        classReelEnt = classReelEnt,
        script = script,
        stats = stats,
    )

    /**
     * Ported from src/opinfo.c: ClassInfoDisplay_Init
     *
     * Resets window/X state and initializes showcase resources.
     */
    public fun init(env: Env, proc: DisplayProcState) {
        proc.unk2a = 0
        proc.unk46 = 240
        env.initShowcaseResources(proc)
    }

    /**
     * Ported from src/opinfo.c: ClassInfoDisplay_LoopWindowIn
     *
     * Expands WIN0 vertically from scanline `80` to `0..160` while sliding unit X down to `180`.
     */
    public fun loopWindowIn(env: Env, proc: DisplayProcState) {
        val step = ((80 - proc.unk2a) / 14).inv()
        proc.unk46 += step
        if (proc.unk46 < 180) {
            proc.unk46 = 180
        }
        env.setWin0Box(80 - proc.unk2a, 80 + proc.unk2a)
        if (proc.unk2a == 80) {
            proc.unk46 = 180
            proc.unk2a = 0
            proc.broken = true
        } else {
            proc.unk2a += 4
        }
        env.setAnimAndTerrainPos(proc.unk46)
    }

    /**
     * Ported from src/opinfo.c: ClassInfoDisplay_ExecScript
     *
     * Dispatches the current showcase script opcode and resets `proc->unk_2a = 0`.
     */
    public fun execScript(env: Env, proc: DisplayProcState) {
        when (proc.script[proc.scriptIndex].opCode) {
            OP_END -> proc.gotoLabel = 10
            OP_HIT_CLOSE -> env.updateMiniAnimRound(ANIM_ROUND_HIT_CLOSE)
            OP_CRIT_CLOSE -> env.updateMiniAnimRound(ANIM_ROUND_CRIT_CLOSE)
            OP_RETURN_TO_STANDING, OP_RETURN_TO_STANDING_ALT -> env.endMiniAnimBlock()
            OP_HIT_FAR -> env.updateMiniAnimRound(ANIM_ROUND_NONCRIT_FAR)
            OP_DODGE -> env.updateMiniAnimRound(ANIM_ROUND_TAKING_MISS_CLOSE)
        }
        proc.unk2a = 0
    }

    /**
     * Ported from src/opinfo.c: ClassInfoDisplay_LoopScript
     *
     * Advances the script pointer after instant ops, wait-frame completion, or block release.
     */
    public fun loopScript(env: Env, proc: DisplayProcState) {
        val step = proc.script[proc.scriptIndex]
        when (step.opCode) {
            OP_HIT_CLOSE,
            OP_CRIT_CLOSE,
            OP_RETURN_TO_STANDING,
            OP_HIT_FAR,
            OP_DODGE,
            OP_RETURN_TO_STANDING_ALT,
            -> {
                proc.scriptIndex++
                proc.broken = true
            }
            OP_WAIT_FRAMES -> {
                proc.unk2a++
                if (proc.unk2a >= step.extra) {
                    proc.scriptIndex++
                    proc.broken = true
                }
            }
            OP_ROUND_END -> {
                if (env.isMiniAnimBlocking()) {
                    proc.scriptIndex++
                    proc.broken = true
                }
            }
        }
    }

    /**
     * Ported from src/opinfo.c: ClassInfoDisplay_OnEnd
     *
     * Tears down showcase resources and switches root `ClassReel` back to mode `2`.
     */
    public fun onEnd(env: Env) {
        env.teardownShowcaseResources()
        env.setClassReelMode(2)
    }

    /**
     * Ported from src/opinfo.c: StartClassStatsDisplay
     *
     * Starts `gProcScr_opinfogaugedraw` attached to [display].
     */
    public fun startClassStatsDisplay(display: DisplayProcState): StatsProcState =
        StatsProcState(display = display)

    /**
     * Partially ported from src/opinfo.c: ClassStatsDisplay_Loop
     * (unexercised/omitted: class-name glyph sprite loop).
     *
     * Draws 6 clamped stat bars (max `30`), emitting 4-unit full pips plus any `1..3` remainder.
     */
    public fun statsDisplayLoop(env: Env, proc: StatsProcState) {
        for (i in 0 until 6) {
            val raw = proc.display.stats[i]
            val value = if (raw >= 30) 30 else raw
            val fullCount = value shr 2
            for (x in 0 until fullCount) {
                env.putGaugePip(x * 8 + 48, i * 16 + 16, 4)
            }
            val rem = value and 3
            if (rem != 0) {
                env.putGaugePip(fullCount * 8 + 48, i * 16 + 16, rem)
            }
        }
    }
}
