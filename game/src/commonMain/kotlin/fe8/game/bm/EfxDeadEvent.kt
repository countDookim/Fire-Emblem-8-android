package fe8.game.bm

import gbafe.anim.Anim

/**
 * Defeat-talk death event sequence (`src/banim-efxdeath.c`: `ProcScr_efxDeadEvent`,
 * `NewEfxDeadEvent`, `sub_8052DFC`, `sub_8052E7C`, `sub_8052EAC`, `sub_8052F24`, `sub_8052F84`).
 */
public object EfxDeadEvent {
    /** `EKR_DISTANCE_CLOSE`. */
    public const val EKR_DISTANCE_CLOSE: Int = 0

    /** State matching `struct ProcEfxDead` fields used by `ProcScr_efxDeadEvent`. */
    public class ProcState(
        /** `proc->anim1` (+0x5C). */
        public val anim1: Anim,
        /** `proc->anim2` (+0x60). */
        public val anim2: Anim,
        /** `proc->timer` (+0x2C, s16). */
        public var timer: Int = 0,
        /** True once `Proc_Break(proc)` is called for the current step. */
        public var broken: Boolean = false,
    )

    /** Platform hooks for [EfxDeadEvent]. */
    public interface Env {
        /** `GetAnimAnotherSide(anim)`. */
        public fun animAnotherSide(anim: Anim): Anim

        /** `GetAnimPosition(anim)` (`0` left, `1` right). */
        public fun animPosition(anim: Anim): Int

        /** `gEfxBgSemaphore == 0 && gEfxSpellAnimExists == 0`. */
        public fun isBgAndSpellIdle(): Boolean

        /** `gBanimDoneFlag[pos]`. */
        public fun isBanimDone(pos: Int): Boolean

        /** `gEkrDistanceType`. */
        public fun distanceType(): Int

        /** `gEkrInitPosReal`. */
        public fun initPosReal(): Int

        /** `gEkrDeadEventExist = value`. */
        public fun setDeadEventExist(value: Boolean)

        /** `NewEfxFarAttackWithDistance(ais, -1)`. */
        public fun startFarAttack(ais: Anim, dir: Int)

        /** `NewEkrWindowAppear(direction, duration)`. */
        public fun startWindowAppear(direction: Int, duration: Int)

        /** `NewEkrNamewinAppear(direction, duration, unk)`. */
        public fun startNamewinAppear(direction: Int, duration: Int, unk: Int)

        /** `CheckEkrWindowAppearUnexist()`. */
        public fun isWindowAppearGone(): Boolean

        /** `EnableEkrGauge()`. */
        public fun enableGauge()

        /** `AsyncEkrDispUP()`. */
        public fun asyncDispUp()

        /** Clears `gBG0TilemapBuffer`, resets BG0/BG1 positions, enables BG0 sync. */
        public fun clearAndResetBg0()

        /** `EkrGauge_Set4C50()`. */
        public fun gaugeSet4C50()

        /** `DisplayDefeatTalkForPid(gEkrPids[pos])`. */
        public fun displayDefeatTalkForPos(pos: Int)

        /** `BattleEventEngineExists()`. */
        public fun battleEventEngineExists(): Boolean

        /** `PlayDeathSoundForArena()`. */
        public fun playDeathSoundForArena()

        /** `NewEfxDead(anim1, anim2)`. */
        public fun startEfxDead(anim1: Anim, anim2: Anim)

        /** `EfxPrepareScreenFx()`. */
        public fun prepareScreenFx()

        /** `gBanimValid[pos] = valid`. */
        public fun setBanimValid(pos: Int, valid: Boolean)

        /** `BG_EnableSyncByMask(BG0_SYNC_BIT)`. */
        public fun enableBg0Sync()

        /** `DisableEkrGauge()`. */
        public fun disableGauge()

        /** `UnAsyncEkrDispUP()`. */
        public fun unAsyncDispUp()

        /** `EkrGauge_Clr4C50()`. */
        public fun gaugeClr4C50()
    }

    /**
     * Ported from src/banim-efxdeath.c: NewEfxDeadEvent
     *
     * Creates `ProcScr_efxDeadEvent` for [anim1]/[anim2] and sets `gEkrDeadEventExist = true`.
     */
    public fun newEfxDeadEvent(env: Env, anim1: Anim, anim2: Anim): ProcState {
        env.setDeadEventExist(true)
        return ProcState(anim1 = anim1, anim2 = anim2)
    }

    /**
     * Partially ported from src/banim-efxdeath.c: sub_8052DFC
     * (unexercised: `gEkrDistanceType != EKR_DISTANCE_CLOSE` FAR-camera return arm).
     *
     * Waits until BG/spell effects are idle and the attacker's `gBanimDoneFlag` is set, then sets
     * `timer = 7` (or `0` with `NewEfxFarAttackWithDistance` when non-close and off-center) and
     * breaks.
     */
    public fun waitAnimDone(env: Env, proc: ProcState) {
        val other = env.animAnotherSide(proc.anim1)
        val ready = env.isBgAndSpellIdle() && env.isBanimDone(env.animPosition(other))
        if (!ready) return
        proc.timer = 7
        if (env.distanceType() != EKR_DISTANCE_CLOSE &&
            env.animPosition(proc.anim1) != env.initPosReal()
        ) {
            env.startFarAttack(other, -1)
            proc.timer = 0
        }
        proc.broken = true
    }

    /**
     * Ported from src/banim-efxdeath.c: sub_8052E7C
     *
     * Waits until `++proc.timer == 8`, starts `NewEkrWindowAppear(1, 7)` and
     * `NewEkrNamewinAppear(1, 7, 0)`, and breaks.
     */
    public fun openWindows(env: Env, proc: ProcState) {
        proc.timer = (proc.timer + 1).toShort().toInt()
        if (proc.timer == 8) {
            env.startWindowAppear(1, 7)
            env.startNamewinAppear(1, 7, 0)
            proc.broken = true
        }
    }

    /**
     * Ported from src/banim-efxdeath.c: sub_8052EAC
     *
     * Waits for window transition to finish, prepares BG0/gauge state, calls
     * `DisplayDefeatTalkForPid`, and breaks.
     */
    public fun startDefeatTalk(env: Env, proc: ProcState) {
        if (!env.isWindowAppearGone()) return
        env.enableGauge()
        env.asyncDispUp()
        env.clearAndResetBg0()
        env.gaugeSet4C50()
        env.displayDefeatTalkForPos(env.animPosition(proc.anim1))
        proc.broken = true
    }

    /**
     * Ported from src/banim-efxdeath.c: sub_8052F24
     *
     * Waits for the defeat-talk battle event to finish, then triggers `NewEfxDead`, clears
     * `gBanimValid[pos]`, closes the windows, disables the gauge, and breaks.
     */
    public fun finishDefeatTalk(env: Env, proc: ProcState) {
        if (env.battleEventEngineExists()) return
        env.playDeathSoundForArena()
        env.startEfxDead(proc.anim1, proc.anim2)
        env.prepareScreenFx()
        env.setBanimValid(env.animPosition(proc.anim1), false)
        env.enableBg0Sync()
        env.startWindowAppear(0, 7)
        env.startNamewinAppear(0, 7, 0)
        env.disableGauge()
        env.unAsyncDispUp()
        env.gaugeClr4C50()
        proc.broken = true
    }

    /**
     * Ported from src/banim-efxdeath.c: sub_8052F84
     *
     * Waits for closing window transition to finish, clears `gEkrDeadEventExist = false`, and
     * breaks.
     */
    public fun waitWindowsClosed(env: Env, proc: ProcState) {
        if (!env.isWindowAppearGone()) return
        env.setDeadEventExist(false)
        proc.broken = true
    }
}

