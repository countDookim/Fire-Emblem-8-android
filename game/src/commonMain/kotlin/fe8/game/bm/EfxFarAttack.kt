package fe8.game.bm

import gbafe.anim.Anim
import gbafe.core.math.Interpolate

/**
 * Ranged (`FAR` / `FARFAR`) camera-pan effect (`src/banim-efxbattle.c`: `gProc_efxFarAttack`,
 * `NewEfxFarAttackWithDistance`, `sub_80534AC`, `sub_80534E4`, `sub_8053514`, `sub_8053584`).
 */
public object EfxFarAttack {
    /** `EKR_DISTANCE_FAR`. */
    public const val EKR_DISTANCE_FAR: Int = 1

    /** `EKR_DISTANCE_FARFAR`. */
    public const val EKR_DISTANCE_FARFAR: Int = 2

    /** `POS_L`. */
    public const val POS_L: Int = 0

    /** `POS_R`. */
    public const val POS_R: Int = 1

    /** State matching `struct ProcEfxFarAttack`. */
    public class ProcState(
        /** `proc->pos`. */
        public val pos: Int,
        /** `proc->timer`. */
        public var timer: Int = 0,
        /** `proc->unk_2e` (first-half tick count). */
        public var half1Ticks: Int = 5,
        /** `proc->terminator` (second-half tick count). */
        public var half2Ticks: Int = 5,
        /** `proc->unk_32` (start X offset). */
        public var startX: Int = 0,
        /** `proc->unk_34` (midpoint X offset for half 1). */
        public var mid1X: Int = 0,
        /** `proc->unk_36` (midpoint X offset for half 2). */
        public var mid2X: Int = 0,
        /** `proc->unk_38` (end X offset). */
        public var endX: Int = 0,
        /** True once `Proc_Break(proc)` is called for the active step. */
        public var broken: Boolean = false,
    )

    /** Platform hooks for [EfxFarAttack]. */
    public interface Env {
        /** `gEkrDistanceType`. */
        public fun distanceType(): Int

        /** `GetAnimPosition(anim)` (`POS_L = 0`, `POS_R = 1`). */
        public fun animPosition(anim: Anim): Int

        /** `gAnims[0..3]`. */
        public fun anim(index: Int): Anim?

        /** `gEkrXPosReal[0..1]`. */
        public fun ekrXPosReal(side: Int): Int

        /** `gEkrBgPosition = value`. */
        public fun setBgPosition(value: Int)

        /** `gEfxFarAttackExist = value`. */
        public fun setFarAttackExist(value: Boolean)

        /** `gEkrInitPosReal = value`. */
        public fun setInitPosReal(value: Int)

        /** `EkrDragonTmCpyExt(x, 0)`. */
        public fun copyDragonTm(x: Int)

        /** `sub_8053618(x)`. */
        public fun updateBgPositions(x: Int)

        /** `GetBattleAnimArenaFlag() != 0`. */
        public fun isArena(): Boolean = false

        /** `sub_805B034(x)`. */
        public fun updateArenaPos(x: Int) {}
    }

    /**
     * Partially ported from src/banim-efxbattle.c: NewEfxFarAttackWithDistance
     * (unexercised: `EKR_DISTANCE_FARFAR` and `arg != -1` arms in `ram_trace_banim_far_attack`).
     *
     * Starts `gProc_efxFarAttack` for `FAR`/`FARFAR` distances, initializes `gEkrBgPosition` and
     * sets `gEfxFarAttackExist = true`.
     */
    public fun newEfxFarAttackWithDistance(env: Env, anim: Anim, arg: Int): ProcState? {
        val dist = env.distanceType()
        if (dist != EKR_DISTANCE_FAR && dist != EKR_DISTANCE_FARFAR) {
            return null
        }
        val half1: Int
        val half2: Int
        if (arg != -1) {
            half1 = arg shr 1
            half2 = arg - half1
        } else if (dist == EKR_DISTANCE_FAR) {
            half1 = 5
            half2 = 5
        } else {
            half1 = 7
            half2 = 7
        }
        val span = if (dist == EKR_DISTANCE_FAR) 0x20 else 0xF0
        val pos = env.animPosition(anim)
        val startX: Int
        val mid1X: Int
        val mid2X: Int
        val endX: Int
        if (pos == POS_L) {
            startX = -span
            mid1X = (-span) shr 1
            mid2X = (-span) shr 1
            endX = 0
        } else {
            startX = 0
            mid1X = (-span) shr 1
            mid2X = (-span) shr 1
            endX = -span
        }
        env.setBgPosition(startX)
        env.setFarAttackExist(true)
        return ProcState(
            pos = pos,
            timer = 0,
            half1Ticks = half1,
            half2Ticks = half2,
            startX = startX,
            mid1X = mid1X,
            mid2X = mid2X,
            endX = endX,
        )
    }

    /**
     * Ported from src/banim-efxbattle.c: sub_80534AC
     *
     * Shifts all four `gAnims[0..3]` `xPosition` values by `-x` relative to `gEkrXPosReal`.
     */
    public fun applyOffset(env: Env, x: Int) {
        val negX = -x
        val leftBase = env.ekrXPosReal(0)
        val rightBase = env.ekrXPosReal(1)
        env.anim(0)?.xPosition = negX + leftBase
        env.anim(1)?.xPosition = negX + leftBase
        env.anim(2)?.xPosition = negX + rightBase
        env.anim(3)?.xPosition = negX + rightBase
    }

    /**
     * Ported from src/banim-efxbattle.c: sub_80534E4
     *
     * Applies the initial `startX` offset, updates BG positions, resets `timer = 0`, and breaks.
     */
    public fun initOffset(env: Env, proc: ProcState) {
        applyOffset(env, proc.startX)
        env.copyDragonTm(proc.startX)
        env.updateBgPositions(proc.startX)
        proc.timer = 0
        proc.broken = true
    }

    /**
     * Partially ported from src/banim-efxbattle.c: sub_8053514
     * (unexercised: arena `sub_805B034` arm).
     *
     * First half of the camera pan (`INTERPOLATE_SQUARE` from `startX` to `mid1X`).
     */
    public fun panHalf1(env: Env, proc: ProcState) {
        val ret = Interpolate.interpolate(
            Interpolate.SQUARE,
            proc.startX,
            proc.mid1X,
            proc.timer,
            proc.half1Ticks,
        )
        env.setBgPosition(ret)
        applyOffset(env, ret)
        env.copyDragonTm(ret)
        env.updateBgPositions(ret)
        if (env.isArena()) {
            env.updateArenaPos(ret)
        }
        proc.timer++
        if (proc.timer > proc.half1Ticks) {
            proc.timer = 1
            proc.broken = true
        }
    }

    /**
     * Partially ported from src/banim-efxbattle.c: sub_8053584
     * (unexercised: arena `sub_805B034` arm).
     *
     * Second half of the camera pan (`INTERPOLATE_RSQUARE` from `mid2X` to `endX`), flipping
     * `gEkrInitPosReal` and clearing `gEfxFarAttackExist` when done.
     */
    public fun panHalf2(env: Env, proc: ProcState) {
        val ret = Interpolate.interpolate(
            Interpolate.RSQUARE,
            proc.mid2X,
            proc.endX,
            proc.timer,
            proc.half2Ticks,
        )
        env.setBgPosition(ret)
        applyOffset(env, ret)
        env.copyDragonTm(ret)
        env.updateBgPositions(ret)
        if (env.isArena()) {
            env.updateArenaPos(ret)
        }
        proc.timer++
        if (proc.timer > proc.half2Ticks) {
            env.setInitPosReal(if (proc.pos == POS_L) POS_R else POS_L)
            env.setFarAttackExist(false)
            proc.broken = true
        }
    }
}
