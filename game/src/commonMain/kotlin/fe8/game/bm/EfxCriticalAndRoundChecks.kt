package fe8.game.bm

import gbafe.anim.Anim

/**
 * Battle-animation round classification helpers (`src/banim-ekrmain.c`: `CheckRound1`,
 * `CheckRound2`, `CheckRoundCrit`) and critical-hit background effect procs
 * (`src/banim-efxhit.c`: `NewEfxPierceCritical`, `efxCriricalEffectMain`,
 * `NewEfxCriricalEffectBG`, `NewEfxCriricalEffectBGCOL`).
 */
public object EfxCriticalAndRoundChecks {
    /** `ANIM_ROUND_HIT_CLOSE`. */
    public const val ANIM_ROUND_HIT_CLOSE: Int = 0

    /** `ANIM_ROUND_CRIT_CLOSE`. */
    public const val ANIM_ROUND_CRIT_CLOSE: Int = 1

    /** `ANIM_ROUND_NONCRIT_FAR`. */
    public const val ANIM_ROUND_NONCRIT_FAR: Int = 2

    /** `ANIM_ROUND_CRIT_FAR`. */
    public const val ANIM_ROUND_CRIT_FAR: Int = 3

    /** `ANIM_ROUND_TAKING_MISS_CLOSE`. */
    public const val ANIM_ROUND_TAKING_MISS_CLOSE: Int = 4

    /** `ANIM_ROUND_TAKING_MISS_FAR`. */
    public const val ANIM_ROUND_TAKING_MISS_FAR: Int = 5

    /** `ANIM_ROUND_TAKING_HIT_CLOSE`. */
    public const val ANIM_ROUND_TAKING_HIT_CLOSE: Int = 6

    /** `ANIM_ROUND_STANDING`. */
    public const val ANIM_ROUND_STANDING: Int = 7

    /** `ANIM_ROUND_TAKING_HIT_FAR`. */
    public const val ANIM_ROUND_TAKING_HIT_FAR: Int = 8

    /** `ANIM_ROUND_MISS_CLOSE`. */
    public const val ANIM_ROUND_MISS_CLOSE: Int = 9

    /** `ANIM_ROUND_PIERCE` (`include/ekrbattle.h:281`). */
    public const val ANIM_ROUND_PIERCE: Int = 0x0200

    /** State for `ProcScr_efxCriricalEffect` / `BG` / `BGCOL`. */
    public class EffectProcState(
        /** `proc->anim`. */
        public val anim: Anim,
        /** `proc->timer` (s16). */
        public var timer: Int = 0,
        /** `proc->frame` (s16, used by BGCOL). */
        public var frame: Int = 0,
        /** True once `Proc_Break(proc)` is called. */
        public var broken: Boolean = false,
    )

    /** Platform hooks for [EfxCriticalAndRoundChecks]. */
    public interface Env {
        /** `GetAnimAnotherSide(anim)`. */
        public fun animAnotherSide(anim: Anim): Anim

        /** `GetRoundFlagByAnim(anim)`. */
        public fun roundFlagByAnim(anim: Anim): Int

        /** `SpellFx_ClearBG1Position()`. */
        public fun clearBg1Position()

        /** `NewEfxPierceCriticalEffect(anim)`. */
        public fun startPierceCriticalEffect(anim: Anim)

        /** `SpellFx_RegisterBgGfx(Img_EfxCriricalEffectBG, 0x2000)`. */
        public fun registerCriticalBgGfx(size: Int)

        /** `SpellFx_RegisterBgPal(Pal_EfxCriricalEffectBG, 0x20)`. */
        public fun registerCriticalBgPal(size: Int)

        /** `SpellFx_WriteBgMap(anim, Tsa_EfxCriricalEffectBG_L, Tsa_EfxCriricalEffectBG_R)`. */
        public fun writeCriticalBgMap(anim: Anim)

        /** `SpellFx_SetSomeColorEffect()`. */
        public fun setSomeColorEffect()

        /** Called when `efxCriricalEffectMain` spawns `BG` and `BGCOL` at tick 1. */
        public fun onStartCriticalBgAndCol(anim: Anim)
    }

    /**
     * Ported from src/banim-ekrmain.c: CheckRound1
     *
     * True for defender/standing round types (`TAKING_HIT_CLOSE`, `STANDING`, `TAKING_HIT_FAR`).
     */
    public fun checkRound1(type: Int): Boolean = when (type) {
        ANIM_ROUND_TAKING_HIT_CLOSE,
        ANIM_ROUND_STANDING,
        ANIM_ROUND_TAKING_HIT_FAR,
        -> true
        else -> false
    }

    /**
     * Ported from src/banim-ekrmain.c: CheckRound2
     *
     * True for attacking round types (`HIT_CLOSE`, `CRIT_CLOSE`, `NONCRIT_FAR`, `CRIT_FAR`,
     * `MISS_CLOSE`).
     */
    public fun checkRound2(type: Int): Boolean = when (type) {
        ANIM_ROUND_HIT_CLOSE,
        ANIM_ROUND_CRIT_CLOSE,
        ANIM_ROUND_NONCRIT_FAR,
        ANIM_ROUND_CRIT_FAR,
        ANIM_ROUND_MISS_CLOSE,
        -> true
        else -> false
    }

    /**
     * Ported from src/banim-ekrmain.c: CheckRoundCrit
     *
     * True when `anim.currentRoundType` is `ANIM_ROUND_CRIT_CLOSE` or `ANIM_ROUND_CRIT_FAR`.
     */
    public fun checkRoundCrit(anim: Anim): Boolean =
        anim.currentRoundType == ANIM_ROUND_CRIT_CLOSE ||
            anim.currentRoundType == ANIM_ROUND_CRIT_FAR

    /**
     * Partially ported from src/banim-efxhit.c: NewEfxPierceCritical
     * (unexercised: `ANIM_ROUND_PIERCE` arm in `ram_trace_banim_left_exp_and_bg`).
     *
     * Starts `ProcScr_efxPierceCriticalEffect` when `ANIM_ROUND_PIERCE` is set on the opposite
     * side's round flags, otherwise clears BG1 position and starts `ProcScr_efxCriricalEffect`.
     */
    public fun newEfxPierceCritical(env: Env, anim: Anim): EffectProcState? {
        val other = env.animAnotherSide(anim)
        return if ((env.roundFlagByAnim(other) and ANIM_ROUND_PIERCE) != 0) {
            env.startPierceCriticalEffect(anim)
            null
        } else {
            env.clearBg1Position()
            EffectProcState(anim = anim, timer = 0)
        }
    }

    /**
     * Ported from src/banim-efxhit.c: efxCriricalEffectMain
     *
     * At tick 1 starts `BG` and `BGCOL`; at tick `0x11` (`17`) breaks the proc.
     */
    public fun efxCriricalEffectMain(env: Env, proc: EffectProcState) {
        val time = ++proc.timer
        if (time == 1) {
            env.onStartCriticalBgAndCol(proc.anim)
            return
        }
        if (time == 0x11) {
            proc.broken = true
        }
    }

    /**
     * Ported from src/banim-efxhit.c: NewEfxCriricalEffectBG
     *
     * Registers BG1 critical GFX/palette/TSA and enables the blend color effect.
     */
    public fun newEfxCriricalEffectBg(env: Env, anim: Anim): EffectProcState {
        env.registerCriticalBgGfx(0x2000)
        env.registerCriticalBgPal(0x20)
        env.writeCriticalBgMap(anim)
        env.setSomeColorEffect()
        return EffectProcState(anim = anim, timer = 0)
    }

    /**
     * Ported from src/banim-efxhit.c: NewEfxCriricalEffectBGCOL
     *
     * Creates the BG palette-cycling proc (`0..0xF`, 1 tick each, terminated by `-1`).
     */
    public fun newEfxCriricalEffectBgCol(anim: Anim): EffectProcState =
        EffectProcState(anim = anim, timer = 0, frame = 0)

    /** Frame config LUT for `NewEfxCriricalEffectBGCOL` (`0..0xF` at 1 tick each, `-1` end). */
    public val CRITICAL_BGCOL_FRAMES: IntArray = IntArray(33) { idx ->
        when {
            idx == 32 -> -1
            idx % 2 == 0 -> idx / 2
            else -> 1
        }
    }
}

