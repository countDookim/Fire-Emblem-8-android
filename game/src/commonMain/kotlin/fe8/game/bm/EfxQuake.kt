package fe8.game.bm

import gbafe.anim.Anim

/**
 * Battle-animation screen quake procs (`src/banim-efxbattle.c`): `NewEfxQuake`, `efxQuake_Loop`,
 * `NewEfxHitQuake`, and `efxHitQuake_Loop`.
 *
 * Ports the normal close-range path observed in `BA-cap1` (`ram_trace_prologue_attack_gfx` and
 * `ram_trace_prologue_battle_gfx`). Dragon, arena, and far-distance terrain-mini arms remain
 * unexercised.
 */
public class EfxQuake(
    private val env: Env,
) {
    /** External battle state and display hooks touched by `efxQuake` and `efxHitQuake`. */
    public interface Env {
        /** `gEfxFarAttackExist`. */
        public val farAttackExist: Int

        /** `gEkrDistanceType`. */
        public val distanceType: Int

        /** `gEkrBgPosition`. */
        public val bgPosition: Int

        /** `gEkrXPosReal[side]`. */
        public fun xPosReal(side: Int): Int

        /** `gEkrYPosReal[side]`. */
        public fun yPosReal(side: Int): Int

        /** `gEkrBg0QuakeVec.x`. */
        public val bg0QuakeX: Int

        /** `gEkrBg0QuakeVec.y`. */
        public val bg0QuakeY: Int

        /** `SetEkrBg2QuakeVec(x, y)`. */
        public fun setBg2QuakeVec(x: Int, y: Int)

        /** `BG_SetPosition(bg, x, y)`. */
        public fun setBgPosition(bg: Int, x: Int, y: Int)

        /** `SetEkrFrontAnimPostion(side, x, y)`. */
        public fun setFrontAnimPosition(side: Int, x: Int, y: Int)

        /** `EkrGauge_Setxy323A(x, y)`. */
        public fun setGaugeOffset(x: Int, y: Int)

        /** `EkrDispUP_SetPositionSync(x, y)`. */
        public fun setDispUpPosition(x: Int, y: Int)

        /** `NewEfxQuake` vector table lookup for `kind` (s16 pairs terminated by `INT16_MAX`). */
        public fun quakeVec(kind: Int): ShortArray

        /** `NewEfxHitQuake` vector lookup for `kind` (s16 pairs terminated by `INT16_MAX`). */
        public fun hitQuakeVec(kind: Int): ShortArray

        /** `gAnims[side * 2]` (front anim for left/right). */
        public fun frontAnim(side: Int): Anim?
    }

    /** `struct ProcEfxQuake` fields used by `efxQuake` and `efxHitQuake`. */
    public class ProcEfxQuake(
        /** `vec`: pointer to `(x, y)` s16 pairs terminated by `0x7FFF`. */
        public val vec: ShortArray,
        /** `quake_ui`: non-zero when BG0, gauge, and dispUP shake alongside BG2. */
        public val quakeUi: Int,
        /** `anim_l` (+0x5C). */
        public val animL: Anim?,
        /** `anim_r` (+0x60). */
        public val animR: Anim?,
    ) {
        /** `timer` (+0x2C, s16). */
        public var timer: Int = 0
    }

    /** `gEfxQuakeExist`. */
    public var quakeExist: Int = 0
        private set

    /** `gEfxHitQuakeExist`. */
    public var hitQuakeExist: Int = 0
        private set

    /** The quake part of `EkrEfxStatusClear`: no shake is running. */
    public fun reset() {
        quakeExist = 0
        hitQuakeExist = 0
    }

    /**
     * Partially ported from src/banim-efxbattle.c: NewEfxQuake
     * (unexercised: `gEfxFarAttackExist == 1` early-return arm and kinds outside `0..3`).
     */
    public fun newEfxQuake(kind: Int): ProcEfxQuake? {
        if (env.farAttackExist == 1) return null
        quakeExist = 1
        val quakeUi = if (kind == 5 || kind == 6) 1 else 0
        return ProcEfxQuake(
            vec = env.quakeVec(kind),
            quakeUi = quakeUi,
            animL = env.frontAnim(0),
            animR = env.frontAnim(1),
        )
    }

    /**
     * Partially ported from src/banim-efxbattle.c: efxQuake_Loop
     * (unexercised: dragon-status and `EKR_DISTANCE_FAR`/`FARFAR` arms).
     *
     * Returns `true` when the vector terminator (`INT16_MAX`) is reached and `Proc_End` runs.
     */
    public fun quakeLoop(proc: ProcEfxQuake): Boolean {
        val idx = proc.timer * 2
        val qx = proc.vec[idx].toInt()
        if (qx == INT16_MAX) {
            env.setFrontAnimPosition(0, env.xPosReal(0) - env.bgPosition, env.yPosReal(0))
            env.setFrontAnimPosition(1, env.xPosReal(1) - env.bgPosition, env.yPosReal(1))
            env.setBgPosition(BG_2, 0, 0)
            quakeExist = 0
            return true
        }
        val qy = proc.vec[idx + 1].toInt()
        env.setBg2QuakeVec(qx, qy)
        proc.timer++
        env.setBgPosition(BG_2, qx, qy)
        val x1 = (env.xPosReal(0) + qx) - env.bgPosition
        val y1 = env.yPosReal(0) - qy
        val x2 = (env.xPosReal(1) + qx) - env.bgPosition
        val y2 = env.yPosReal(1) - qy
        env.setFrontAnimPosition(0, x1, y1)
        env.setFrontAnimPosition(1, x2, y2)
        return false
    }

    /**
     * Partially ported from src/banim-efxbattle.c: NewEfxHitQuake
     * (unexercised: dragon, arena, and non-close `EkrMainMini` terrain-copy arms).
     */
    public fun newEfxHitQuake(anim1: Anim, anim2: Anim, kind: Int): ProcEfxQuake? {
        if (hitQuakeExist != 0) return null
        hitQuakeExist = 1
        return ProcEfxQuake(
            vec = env.hitQuakeVec(kind),
            quakeUi = 1,
            animL = anim1,
            animR = anim2,
        )
    }

    /**
     * Partially ported from src/banim-efxbattle.c: efxHitQuake_Loop
     * (unexercised: dragon, far terrain-mini, and non-close arms).
     *
     * Returns `true` when the vector terminator (`INT16_MAX`) is reached and `Proc_End` runs.
     */
    public fun hitQuakeLoop(proc: ProcEfxQuake): Boolean {
        val idx = proc.timer * 2
        val qx = proc.vec[idx].toInt()
        if (qx == INT16_MAX) {
            env.setBg2QuakeVec(0, 0)
            env.setBgPosition(BG_2, 0, 0)
            env.setFrontAnimPosition(0, env.xPosReal(0) - env.bgPosition, env.yPosReal(0))
            env.setFrontAnimPosition(1, env.xPosReal(1) - env.bgPosition, env.yPosReal(1))
            hitQuakeExist = 0
            if (proc.quakeUi == 1) {
                env.setBgPosition(BG_0, env.bg0QuakeX, env.bg0QuakeY)
                env.setGaugeOffset(-env.bg0QuakeX, -env.bg0QuakeY)
                env.setDispUpPosition(-env.bg0QuakeX, -env.bg0QuakeY)
            }
            return true
        }
        val qy = proc.vec[idx + 1].toInt()
        env.setBg2QuakeVec(qx, qy)
        proc.timer++
        env.setBgPosition(BG_2, qx, qy)
        if (proc.quakeUi == 1) {
            val ox = qx + env.bg0QuakeX
            val oy = qy + env.bg0QuakeY
            env.setBgPosition(BG_0, ox, oy)
            env.setGaugeOffset(-ox, -oy)
            env.setDispUpPosition(-ox, -oy)
        }
        val x1 = (env.xPosReal(0) + qx) - env.bgPosition
        val y1 = env.yPosReal(0) - qy
        val x2 = (env.xPosReal(1) + qx) - env.bgPosition
        val y2 = env.yPosReal(1) - qy
        env.setFrontAnimPosition(0, x1, y1)
        env.setFrontAnimPosition(1, x2, y2)
        return false
    }

    private companion object {
        const val BG_0: Int = 0
        const val BG_2: Int = 2
        const val INT16_MAX: Int = 0x7FFF
    }
}
