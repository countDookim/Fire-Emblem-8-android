package fe8.game.bm

import gbafe.anim.Anim

/**
 * The HP-bar change effect of the battle animation (src/banim-efxhpbar.c): `NewEfxHpBar`,
 * `EfxHpBar_DeclineToDeath`, `EfxHpBar_MoveCameraOnEnd`, `EfxHpBar_WaitCameraMove`,
 * `ProcScr_efxHPBar`, `CheckEkrHitDone`, `CheckEkrHitNow`, and the draining blow's
 * `NewEfxHpBarResire` with `ProcScr_EfxHpBarResire` ([newEfxHpBarResire], [stepResire]).
 *
 * The `efxHPBar` proc is a [ProcEfxHpBar] value; [newEfxHpBar] returns it (the `Proc_Start`),
 * [declineToDeath], [moveCameraOnEnd], and [waitCameraMove] are its `PROC_REPEAT` callbacks
 * returning true where C calls `Proc_Break`, and [step] drives one frame of the script.
 *
 * @param env the queries and side-effect hooks outside this file.
 * @param anims `gAnims[0..3]`: left front/back, right front/back.
 * @param gaugeHp `gEkrGaugeHp[2]` (s16), shared with the HP-bar drawing.
 * @param efxHp `GetEfxHp(index)`: the `gEfxHpLut` entry, see [BanimSetup.getEfxHp].
 */
public class EfxHpBar(
    private val env: Env,
    private val anims: Array<Anim?>,
    private val gaugeHp: IntArray,
    private val efxHp: (Int) -> Int,
) {
    /**
     * Queries and arms [EfxHpBar] does not port.
     *
     * Stand-in: [roundFlag] (`GetRoundFlagByAnim`, reads `gAnimRoundData`).
     */
    public interface Env {
        /** `GetRoundFlagByAnim(anim)`: the `ANIM_ROUND_*` flag bits of the anim's round. */
        public fun roundFlag(anim: Anim): Int

        /** `GetBanimLinkArenaFlag()`. */
        public fun isLinkArena(): Boolean = false

        /** `gEkrPids[side]`. */
        public fun ekrPid(side: Int): Int = 0

        /** `CheckBattleDefeatTalk(pid)`. */
        public fun checkBattleDefeatTalk(pid: Int): Boolean = false

        /** `NewEfxDeadEvent(animFront, animBack)`. */
        public fun newEfxDeadEvent(animFront: Anim, animBack: Anim): Unit = Unit

        /** `PlayDeathSoundForArena()`. */
        public fun playDeathSoundForArena(): Unit = Unit

        /** `NewEfxDead(animFront, animBack)`. */
        public fun newEfxDead(animFront: Anim, animBack: Anim): Unit = Unit

        /** `gBanimValid[side] = valid`. */
        public fun setBanimValid(side: Int, valid: Boolean): Unit = Unit

        /** The `proc->next == 0` arm of `EfxHpBar_DeclineToDeath`. */
        public fun onDeath(proc: ProcEfxHpBar, animFront: Anim, animBack: Anim): Unit {
            val posF = if (animFront.state2 and POS_RIGHT == 0) 0 else 1
            val side = if ((proc.animMainThis ?: animFront).state2 and POS_RIGHT == 0) 0 else 1
            val hasDefeatTalk = if (isLinkArena()) false else checkBattleDefeatTalk(ekrPid(posF))
            if (hasDefeatTalk) {
                newEfxDeadEvent(animFront, animBack)
            } else {
                playDeathSoundForArena()
                newEfxDead(animFront, animBack)
                setBanimValid(side, false)
            }
        }

        /** `CheckRound2(GetAnimNextRoundType(GetAnimAnotherSide(proc->anim_this))) == 1`. */
        public fun nextRoundIsRound2(proc: ProcEfxHpBar): Boolean

        /** `gEkrDistanceType`. */
        public fun distanceType(): Int = EKR_DISTANCE_CLOSE

        /** The tick of each step of a drained bar, heard at the drainer's [xPosition]. */
        public fun playDrainSe(xPosition: Int): Unit = Unit

        /** `NewEfxFarAttackWithDistance(anim, -1)`. */
        public fun newEfxFarAttackWithDistance(anim: Anim, distance: Int): Unit = Unit

        /** The `timer == cur - 4` arm of `EfxHpBar_WaitCameraMove` (`BG_EnableSyncByMask`). */
        public fun onCameraSync(proc: ProcEfxHpBar): Unit =
            throw UnsupportedOperationException("not ported: EfxHpBar camera sync arm")
    }

    /** `struct ProcEfxHpBar` (efxbattle.h): the fields the HP-bar steps use. */
    public class ProcEfxHpBar {
        /** `anim_this` (0x64): the anim that created the bar. */
        public var animThis: Anim? = null

        /** `anim_main_other` (0x5C). */
        public var animMainOther: Anim? = null

        /** `anim_main_this` (0x60): the front anim of the side taking the hit. */
        public var animMainThis: Anim? = null

        /** `timer` (0x2C, s16): counts to 2 between HP steps. */
        public var timer: Int = 0

        /** `cur` (0x2E, s16): the HP shown now. */
        public var cur: Int = 0

        /** `diff` (0x48): -1 or +1 per step. */
        public var diff: Int = 0

        /** `this` (0x4C): the HP before the hit. */
        public var thisHp: Int = 0

        /** `next` (0x50): the HP after the hit. */
        public var next: Int = 0

        /** `timer2` (0x54): counts up to 0x1E. */
        public var timer2: Int = 0

        /** `finished` (0x58). */
        public var finished: Boolean = false

        /** `death` (0x29): a drained bar's struck side reached 0. */
        public var death: Boolean = false

        /**
         * `proc_scrCur` as a command index of `ProcScr_efxHPBar` (0 = name, 1 = decline, 2 =
         * move camera, 3 = wait camera, 4 = end), counted past the running command the way the
         * dumps show it: 2 while the decline callback runs, 3 move camera, 4 wait camera.
         */
        public var scrCur: Int = 2

        /** `Proc_Break` was called: the script moves on at the start of the next frame. */
        public var broken: Boolean = false
    }

    /** `gEkrHpBarCount`: 1 while an HP-bar proc lives. */
    public var hpBarCount: Int = 0

    /** `gEfxBgSemaphore`. */
    public var bgSemaphore: Int = 0

    /** `gEfxSpellAnimExists`. */
    public var spellAnimExists: Int = 0

    /** `gEfxHpLutOff[2]` (s16): per side, the `gEfxHpLut` round the bar is at. */
    public val hpLutOff: IntArray = IntArray(2)

    /** `gEkrHitNow[2]` (s16): 1 per side while its bar runs. */
    public val hitNow: IntArray = IntArray(2)

    private fun position(anim: Anim): Int = if (anim.state2 and POS_RIGHT == 0) 0 else 1

    /**
     * Ported from src/banim-efxhpbar.c: CheckEkrHitDone
     *
     * True when no HP bar and no spell animation is running.
     */
    public fun checkEkrHitDone(): Boolean = hpBarCount == 0 && spellAnimExists == 0

    /**
     * Ported from src/banim-efxhpbar.c: CheckEkrHitNow
     *
     * `gEkrHitNow[pos]`.
     */
    public fun checkEkrHitNow(pos: Int): Int = hitNow[pos]

    /**
     * Ported from src/banim-efxhpbar.c: NewEfxHpBar
     *
     * Starts the HP-bar proc for the hit [anim] deals. Returns null for the early return (the
     * round has the GREAT_SHIELD flag or a bar already runs); that arm is Transcribed only, the
     * capture never reaches it.
     */
    public fun newEfxHpBar(anim: Anim): ProcEfxHpBar? {
        if ((GREAT_SHIELD and env.roundFlag(anim)) != 0 || hpBarCount != 0) return null
        hpBarCount = 1
        val proc = ProcEfxHpBar()
        proc.animThis = anim
        val left = position(anim) == 0
        proc.animMainOther = anims[if (left) 2 else 0]
        proc.animMainThis = anims[if (left) 0 else 2]
        val side = position(proc.animMainThis!!)
        val offThis = hpLutOff[side]
        val offNext = offThis + 1
        proc.thisHp = efxHp(offThis * 2 + side)
        proc.next = efxHp(offNext * 2 + side)
        proc.diff = if (proc.thisHp > proc.next) -1 else 1
        proc.timer = 0
        proc.cur = proc.thisHp
        proc.timer2 = 0
        proc.finished = false
        hitNow[side] = 1
        return proc
    }

    /**
     * Partially ported from src/banim-efxhpbar.c: EfxHpBar_DeclineToDeath
     * (unexercised: GetBanimLinkArenaFlag() == true)
     *
     * One run of the bar's repeat callback. Returns true where C calls `Proc_Break`. Both the
     * non-death arm (`ram_trace_prologue_attack`) and death arm (`ram_trace_prologue_levelup_anim`:
     * `NewEfxDead` and `NewEfxDeadEvent`) are verified.
     */
    public fun declineToDeath(proc: ProcEfxHpBar): Boolean {
        val side = position(proc.animMainThis!!)
        if (!proc.finished) {
            proc.timer += 1
            if (proc.timer == 2) {
                proc.timer = 0
                proc.cur += proc.diff
                gaugeHp[side] += proc.diff
                if (proc.cur == proc.next) proc.finished = true
            }
        }
        if (proc.timer2 == 0x1E && proc.finished) {
            hpLutOff[side] += 1
            hitNow[side] = 0
            if (proc.next == 0) {
                val animF = anims[side * 2] ?: proc.animMainThis!!
                val animB = anims[side * 2 + 1] ?: animF
                env.onDeath(proc, animF, animB)
            }
            return true
        }
        proc.timer2 += 1
        if (proc.timer2 >= 0x1E) proc.timer2 = 0x1E
        return false
    }

    /**
     * Partially ported from src/banim-efxhpbar.c: EfxHpBar_MoveCameraOnEnd
     * (unexercised: CheckRound2 == 1 / NewEfxFarAttackWithDistance arms)
     *
     * Once no background effect and no spell animation run, sets `timer = 0`, `cur = 1` and
     * returns true (`Proc_Break`); false while it waits. If [Env.nextRoundIsRound2] is true,
     * sets `cur = 16` (`CLOSE`/`FAR`/`MONOCOMBAT`/`PROMOTION`) or `20` (`FARFAR`) and invokes
     * [Env.newEfxFarAttackWithDistance] with `gAnims[position(anim_this) * 2]`.
     */
    public fun moveCameraOnEnd(proc: ProcEfxHpBar): Boolean {
        if (bgSemaphore == 0 && spellAnimExists == 0) {
            proc.timer = 0
            proc.cur = 1
            if (env.nextRoundIsRound2(proc)) {
                when (env.distanceType()) {
                    EKR_DISTANCE_CLOSE,
                    EKR_DISTANCE_FAR,
                    EKR_DISTANCE_MONOCOMBAT,
                    EKR_DISTANCE_PROMOTION,
                    -> {
                        proc.cur = 16
                        val base = proc.animThis ?: proc.animMainThis!!
                        val target = anims[position(base) * 2] ?: base
                        env.newEfxFarAttackWithDistance(target, -1)
                    }
                    EKR_DISTANCE_FARFAR -> {
                        proc.cur = 20
                        val base = proc.animThis ?: proc.animMainThis!!
                        val target = anims[position(base) * 2] ?: base
                        env.newEfxFarAttackWithDistance(target, -1)
                    }
                }
            }
            return true
        }
        return false
    }

    /**
     * Ported from src/banim-efxhpbar.c: EfxHpBar_WaitCameraMove
     *
     * Counts `timer` up; at `cur` the bar count drops and it returns true (`Proc_Break`). The
     * `timer == cur - 4` arm is Transcribed only ([Env.onCameraSync]).
     */
    public fun waitCameraMove(proc: ProcEfxHpBar): Boolean {
        proc.timer += 1
        if (proc.timer == proc.cur - 4) {
            env.onCameraSync(proc)
        } else if (proc.timer == proc.cur) {
            hpBarCount -= 1
            return true
        }
        return false
    }

    /**
     * Mirrors `src/banim-efxhpbar.c: ProcScr_efxHPBar`.
     *
     * One frame of the proc script: a pending `Proc_Break` first moves
     * [ProcEfxHpBar.scrCur] to the next command, then the current `PROC_REPEAT` callback runs.
     * Returns false when the proc ends (the script reached `PROC_END`).
     */
    public fun step(proc: ProcEfxHpBar): Boolean {
        if (proc.broken) {
            proc.scrCur += 1
            proc.broken = false
        }
        proc.broken = when (proc.scrCur) {
            2 -> declineToDeath(proc)
            3 -> moveCameraOnEnd(proc)
            4 -> waitCameraMove(proc)
            else -> return false
        }
        return true
    }

    /**
     * Ported from src/banim-efxhpbar.c: NewEfxHpBarResire
     *
     * Starts the bar of an HP-draining blow on the struck fighter [anim]: its HP runs down, then
     * the other side's runs up, and only then is a death shown. Returns null while a bar already
     * runs. Drive it with [stepResire].
     */
    public fun newEfxHpBarResire(anim: Anim): ProcEfxHpBar? {
        if (hpBarCount != 0) return null
        hpBarCount = 1
        val left = position(anim) == 0
        val proc = ProcEfxHpBar()
        proc.animThis = anims[if (left) 2 else 0]
        proc.animMainOther = anims[if (left) 2 else 0]
        proc.animMainThis = anims[if (left) 0 else 2]
        val side = position(proc.animMainThis!!)
        loadStep(proc, side)
        hitNow[side] = 1
        proc.scrCur = RESIRE_WAIT_STRUCK
        return proc
    }

    /**
     * Mirrors `src/banim-efxhpbar.c: ProcScr_EfxHpBarResire`, one frame per call. Returns false
     * when the proc ends.
     */
    public fun stepResire(proc: ProcEfxHpBar): Boolean {
        if (proc.broken) {
            proc.scrCur += 1
            proc.broken = false
        }
        proc.broken = when (proc.scrCur) {
            RESIRE_WAIT_STRUCK -> resireWaitOnStruckSide(proc)
            RESIRE_SET_OTHER -> resireSetOtherSide(proc)
            RESIRE_DECLINE -> resireDeclineToDeath(proc)
            RESIRE_MOVE_CAMERA -> moveCameraOnEnd(proc)
            RESIRE_WAIT_CAMERA -> waitCameraMove(proc)
            else -> return false
        }
        return true
    }

    /** `EfxHpBarResire_WaitOnCurrentSide`: the struck side's bar. */
    private fun resireWaitOnStruckSide(proc: ProcEfxHpBar): Boolean {
        val side = position(proc.animMainThis!!)
        stepBar(proc, side, frames = 2)
        if (proc.timer2 == RESIRE_STRUCK_FRAMES && proc.finished) {
            hpLutOff[side] += 1
            hitNow[side] = 0
            if (proc.next == 0) proc.death = true
            proc.timer = 0
            proc.cur = RESIRE_PAUSE_FRAMES
            return true
        }
        if (proc.timer2 < RESIRE_STRUCK_FRAMES) proc.timer2 += 1
        return false
    }

    /** `EfxHpBarResire_SetAnotherSide`: after a pause, the drainer's step. */
    private fun resireSetOtherSide(proc: ProcEfxHpBar): Boolean {
        proc.timer += 1
        if (proc.timer <= proc.cur) return false
        val side = position(proc.animMainOther!!)
        loadStep(proc, side)
        proc.finished = proc.thisHp == proc.next
        hitNow[side] = 2
        return true
    }

    /** `EfxHpBarResire_DeclineToDeath`: the drainer's bar, then the struck side's death. */
    private fun resireDeclineToDeath(proc: ProcEfxHpBar): Boolean {
        val struck = position(proc.animMainThis!!)
        val side = position(proc.animMainOther!!)
        if (stepBar(proc, side, frames = 4)) {
            env.playDrainSe((anims[side * 2] ?: proc.animMainOther!!).xPosition)
        }
        if (proc.timer2 == 0x1E && proc.finished) {
            hpLutOff[side] += 1
            hitNow[side] = 0
            if (proc.death) {
                val animF = anims[struck * 2] ?: proc.animMainThis!!
                val animB = anims[struck * 2 + 1] ?: animF
                env.onDeath(proc, animF, animB)
            }
            return true
        }
        if (proc.timer2 < 0x1E) proc.timer2 += 1
        return false
    }

    /** Loads [side]'s next HP step into [proc] and restarts its counters. */
    private fun loadStep(proc: ProcEfxHpBar, side: Int) {
        val off = hpLutOff[side]
        proc.thisHp = efxHp(off * 2 + side)
        proc.next = efxHp((off + 1) * 2 + side)
        proc.diff = if (proc.thisHp > proc.next) -1 else 1
        proc.timer = 0
        proc.cur = proc.thisHp
        proc.timer2 = 0
        proc.finished = false
    }

    /** Moves [side]'s gauge one HP every [frames] frames; true on the frames it moves. */
    private fun stepBar(proc: ProcEfxHpBar, side: Int, frames: Int): Boolean {
        if (proc.finished) return false
        proc.timer += 1
        if (proc.timer != frames) return false
        proc.timer = 0
        proc.cur += proc.diff
        gaugeHp[side] += proc.diff
        if (proc.cur == proc.next) proc.finished = true
        return true
    }

    /** Constants for [EfxHpBar]. */
    public companion object {
        private const val POS_RIGHT: Int = 1 shl 9
        private const val GREAT_SHIELD: Int = 0x0400
        private const val RESIRE_WAIT_STRUCK: Int = 0
        private const val RESIRE_SET_OTHER: Int = 1
        private const val RESIRE_DECLINE: Int = 2
        private const val RESIRE_MOVE_CAMERA: Int = 3
        private const val RESIRE_WAIT_CAMERA: Int = 4
        private const val RESIRE_STRUCK_FRAMES: Int = 0x54
        private const val RESIRE_PAUSE_FRAMES: Int = 10

        /** `EKR_DISTANCE_CLOSE`. */
        public const val EKR_DISTANCE_CLOSE: Int = 0

        /** `EKR_DISTANCE_FAR`. */
        public const val EKR_DISTANCE_FAR: Int = 1

        /** `EKR_DISTANCE_FARFAR`. */
        public const val EKR_DISTANCE_FARFAR: Int = 2

        /** `EKR_DISTANCE_MONOCOMBAT`. */
        public const val EKR_DISTANCE_MONOCOMBAT: Int = 3

        /** `EKR_DISTANCE_PROMOTION`. */
        public const val EKR_DISTANCE_PROMOTION: Int = 4
    }
}
