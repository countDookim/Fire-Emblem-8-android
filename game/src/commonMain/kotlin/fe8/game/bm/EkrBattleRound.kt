package fe8.game.bm

import gbafe.anim.ANIM_BIT2_STOP
import gbafe.anim.Anim

/**
 * The idle chain of the `ekrBattle` proc from `ekrBattleMain` to the round start
 * (src/banim-ekrbattle.c): `ekrBattleMain`, `ekrBattlePrepareDragonIntro`,
 * `ekrBattleExecDragonIntro`, `ekrBattlePostEkrDragonIntro`, `ekrBattleSetFlashingEffect`,
 * `ekrBattleExecTriangleAtk` and `ekrBattleTriggerNewRoundStart`. The proc itself (script,
 * scheduling) is the caller's; [runIdle] runs the current callback once, the callback is
 * modelled by [idleCb] and the proc fields by [procTimer], [procSide], [procCounter] and
 * [procAnim].
 *
 * @property anims `gAnims[0..3]`: left front/back, right front/back; null is an empty slot.
 * @property valid `gBanimValid[2]`.
 * @property doneFlag `gBanimDoneFlag[2]`, shared with the owner of the command executor.
 * @property env the variables and queries of the callbacks before the round start; only
 *   [runIdle] on those callbacks needs it.
 * @property hooks the effects the callbacks start, not ported here.
 * @property dragonType `gEkrDragonStatusLeft/Right.type` (shared with [EkrBattleInit]).
 */
public class EkrBattleRound(
    private val anims: Array<Anim?>,
    private val valid: BooleanArray,
    private val doneFlag: IntArray,
    private val env: Env? = null,
    private val hooks: Hooks? = null,
    private val dragonType: IntArray = IntArray(2),
) {
    /**
     * Variables and queries the callbacks before the round start read outside the battle
     * animation code. [banimLinkArenaFlag] (`GetBanimLinkArenaFlag`) and [triangleUnitPresent]
     * (`gpEkrTriangleUnits[0] != NULL`) are stand-ins the caller supplies.
     */
    public interface Env {
        /** `gEkrInitialHitSide`. */
        public val initialHitSide: Int

        /** `gEkrInitPosReal`. */
        public val initPosReal: Int

        /** `GetBanimLinkArenaFlag` (stand-in). */
        public val banimLinkArenaFlag: Int

        /** `gpEkrTriangleUnits[0] != NULL` (stand-in). */
        public val triangleUnitPresent: Boolean

        /** `gBattleStats.config & BATTLE_CONFIG_REFRESH`. */
        public val battleConfigRefresh: Boolean

        /** `gEkrDistanceType`. */
        public val distanceType: Int

        /** `gKeyStatusPtr->heldKeys & B_BUTTON` (stand-in: the input is not ported). */
        public val bButtonHeld: Boolean

        /** `GetBattleAnimArenaFlag() != 0` (stand-in). */
        public val battleAnimArenaFlag: Boolean

        /** `gEkrHpBarCount`. */
        public val hpBarCount: Int

        /** `gEkrDeadEventExist`. */
        public val deadEventExist: Int

        /** `CheckEkrNamewinAppearUnexist()` (stand-in). */
        public val namewinAppearUnexist: Boolean

        /** `CheckEkrDragonDead(gAnims[0])` (stand-in). */
        public val dragonDead: Boolean

        /** `gBanimExpGain[2]`. */
        public val banimExpGain: IntArray

        /** `gCtrlC01Blocking`; `ekrBattle_80503EC` writes it (shared with the executor). */
        public var ctrlC01Blocking: Int

        /** `gBanimExpPrevious[2]`; default: both 0. */
        public val banimExpPrevious: IntArray get() = IntArray(2)

        /** `GetBanimDragonStatusType()` (stand-in); default: 0 (no dragon status). */
        public val banimDragonStatusType: Int get() = 0

        /** `CheckEkrPopupEnded()` (stand-in); default: ended. */
        public val popupEnded: Boolean get() = true

        /** `gEkrDebugModeMaybe`; default: 0. */
        public val debugMode: Int get() = 0
    }

    /** Effects `ekrBattleSetFlashingEffect` starts; their procs are not ported. */
    public interface Hooks {
        /** `NewEfxStatusUnit(anim)`. */
        public fun newEfxStatusUnit(anim: Anim)

        /** `NewEfxFarAttackWithDistance(anim, arg)` (default: nothing). */
        public fun newEfxFarAttackWithDistance(anim: Anim, arg: Int) {}

        /** `NewEfxWeaponIcon(gBanimEffectiveness[0], gBanimEffectiveness[1])`. */
        public fun newEfxWeaponIcon()

        /** `DisableEfxStatusUnits(anim)`. */
        public fun disableEfxStatusUnits(anim: Anim)

        /** `NewEfxHpBarColorChange(anim)`. */
        public fun newEfxHpBarColorChange(anim: Anim)

        /**
         * The window, BG, DMA and palette calls of `ekrBattleExecExpGain` (default: nothing).
         * [expValue] is the experience the bar shows (`gBanimExpPrevious` of the side that
         * gained), [dragonPriority] the BG priority arm (draco zombie / demon king).
         */
        public fun drawExpBar(expValue: Int, dragonPriority: Boolean) {}

        /** `SetWin0Box(left, top, right, bottom)` (default: nothing). */
        public fun setWin0Box(left: Int, top: Int, right: Int, bottom: Int) {}

        /** `EfxPlaySE(SONG_74, 0x100)` and `M4aPlayWithPostionCtrl(SONG_74, 0x78, 0)`. */
        public fun startExpBarSong() {}

        /** `DoM4aSongNumStop(SONG_74)`. */
        public fun stopExpBarSong() {}

        /**
         * The bar redraw of `ekrBattleWaitExpBarIdle` (`EkrModifyBarfx`, `CpuFastSet`,
         * `RegisterDataMove`); [exp] is `proc->timer` before the increment; the hook does the
         * `DivRem(timer, 100)` split.
         */
        public fun drawExpBarValue(exp: Int) {}

        /**
         * `SpellFx_ClearBG1`, `EkrGauge_Setup44(0)` and the BG priority writes of
         * `ekrBattleLvupHanlder` (default: nothing); [dragonPriority] selects the draco zombie /
         * demon king priority order.
         */
        public fun clearLvupBg(dragonPriority: Boolean) {}

        /** `NewEkrLvlupFan()` (default: nothing). */
        public fun newEkrLvlupFan() {}

        /** `NewEkrLevelup(anim)` (default: nothing). */
        public fun newEkrLevelup(anim: Anim) {}

        /** `CheckEkrLvupDone()` (default: done). */
        public fun checkEkrLvupDone(): Boolean = true

        /** `EndEkrLevelUp()` (default: nothing). */
        public fun endEkrLevelUp() {}

        /** `NewEkrPopup()`; the popup content is not ported (default: nothing). */
        public fun newEkrPopup() {}

        /** `DeleteAnimsOnPopup()` (default: nothing). */
        public fun deleteAnimsOnPopup() {}

        /** `EndProcEfxWeaponIcon()` (default: nothing). */
        public fun endProcEfxWeaponIcon() {}

        /** `EndEfxHPBarColorChange()` (default: nothing). */
        public fun endEfxHpBarColorChange() {}

        /** `NewEkrNamewinAppear(a, b, c)` (default: nothing). */
        public fun newEkrNamewinAppear(a: Int, b: Int, c: Int) {}

        /** `EkrRestoreBGM()` (default: nothing). */
        public fun ekrRestoreBgm() {}
    }

    /** The `proc_idleCb` values this part of the proc moves between. */
    public enum class IdleCb {
        /** `ekrBattleMain`. */
        MAIN,

        /** `ekrBattlePrepareDragonIntro`. */
        PREPARE_DRAGON_INTRO,

        /** `ekrBattleExecDragonIntro`. */
        EXEC_DRAGON_INTRO,

        /** `ekrBattlePostEkrDragonIntro`. */
        POST_DRAGON_INTRO,

        /** `ekrBattle_8050290`. */
        WAIT_8050290,

        /** `ekrBattleSetFlashingEffect`. */
        SET_FLASHING_EFFECT,

        /** `ekrBattleExecTriangleAtk`. */
        EXEC_TRIANGLE_ATK,

        /** `ekrBattleTriggerNewRoundStart`. */
        TRIGGER_NEW_ROUND_START,

        /** `ekrBattle_80503EC`. */
        ROUND_START_80503EC,

        /** `ekrBattle_StartPromotion`. */
        START_PROMOTION,

        /** `ekrBattleInRoundIdle`. */
        IN_ROUND_IDLE,

        /** `ekrBattleOnBattleEnd`. */
        ON_BATTLE_END,

        /** `ekrBattle_8050600`. */
        BATTLE_END_8050600,

        /** `ekrBattle_WaitForPostBattleAct`. */
        WAIT_FOR_POST_BATTLE_ACT,

        /** `ekrBattleExecExpGain`. */
        EXEC_EXP_GAIN,

        /** `ekrBattle_80508F0`. */
        EXP_80508F0,

        /** `ekrBattle_8050940`. */
        EXP_8050940,

        /** `ekrBattleWaitExpBarIdle`. */
        WAIT_EXP_BAR_IDLE,

        /** `ekrBattlePostExpBarIdle`. */
        POST_EXP_BAR_IDLE,

        /** `ekrBattle_8050AB8`. */
        EXP_8050AB8,

        /** `ekrBattleLvupHanlder`. */
        LVUP_HANDLER,

        /** `ekrBattle_ExecEkrLvup`. */
        EXEC_EKR_LVUP,

        /** `ekrBattle_WaitEkrLvupIdle`. */
        WAIT_EKR_LVUP_IDLE,

        /** `ekrNewEkrPopup`. */
        NEW_EKR_POPUP,

        /** `ekrBattle_WaitForPopup`. */
        WAIT_FOR_POPUP,

        /** `ekrBattle_PostPopup`. */
        POST_POPUP,

        /** `ekrBattle_TriggerDragonStatusFinished`. */
        TRIGGER_DRAGON_STATUS_FINISHED,

        /** `ekrBattle_PostDragonStatusEffect`. */
        POST_DRAGON_STATUS_EFFECT,

        /** `nullsub_69`. */
        NULLSUB_69,
    }

    /** `ProcEkrBattle.speedup` (0x29). */
    public var procSpeedup: Boolean = false

    /** `ProcEkrBattle.timer` (0x2C). */
    public var procTimer: Int = 0

    /** `ProcEkrBattle.side` (0x44). */
    public var procSide: Int = 0

    /** `ProcEkrBattle.counter` (0x48). */
    public var procCounter: Int = 0

    /** `ProcEkrBattle.is_quote` (0x54). */
    public var procIsQuote: Int = 0

    /** `ProcEkrBattle.unk58` (0x58). */
    public var procUnk58: Int = 0

    /** `ProcEkrBattle.anim` (0x5C). */
    public var procAnim: Anim? = null

    /** `ProcEkrBattle.proc_idleCb`. */
    public var idleCb: IdleCb = IdleCb.MAIN

    /** Runs the current idle callback once, as one proc run of the `ekrBattle` repeat step. */
    public fun runIdle() {
        when (idleCb) {
            IdleCb.MAIN -> main()
            IdleCb.PREPARE_DRAGON_INTRO -> prepareDragonIntro()
            IdleCb.EXEC_DRAGON_INTRO -> execDragonIntro()
            IdleCb.POST_DRAGON_INTRO -> postDragonIntro()
            IdleCb.WAIT_8050290 -> wait8050290()
            IdleCb.SET_FLASHING_EFFECT -> setFlashingEffect()
            IdleCb.EXEC_TRIANGLE_ATK -> execTriangleAtk()
            IdleCb.TRIGGER_NEW_ROUND_START -> triggerNewRoundStart()
            IdleCb.ROUND_START_80503EC -> roundStart80503EC()
            IdleCb.START_PROMOTION -> startPromotion()
            IdleCb.IN_ROUND_IDLE -> inRoundIdle()
            IdleCb.ON_BATTLE_END -> onBattleEnd()
            IdleCb.BATTLE_END_8050600 -> battleEnd8050600()
            IdleCb.WAIT_FOR_POST_BATTLE_ACT -> waitForPostBattleAct()
            IdleCb.EXEC_EXP_GAIN -> execExpGain()
            IdleCb.EXP_80508F0 -> exp80508F0()
            IdleCb.EXP_8050940 -> exp8050940()
            IdleCb.WAIT_EXP_BAR_IDLE -> waitExpBarIdle()
            IdleCb.POST_EXP_BAR_IDLE -> postExpBarIdle()
            IdleCb.EXP_8050AB8 -> exp8050AB8()
            IdleCb.LVUP_HANDLER -> lvupHandler()
            IdleCb.EXEC_EKR_LVUP -> execEkrLvup()
            IdleCb.WAIT_EKR_LVUP_IDLE -> waitEkrLvupIdle()
            IdleCb.NEW_EKR_POPUP -> newEkrPopup()
            IdleCb.WAIT_FOR_POPUP -> waitForPopup()
            IdleCb.POST_POPUP -> postPopup()
            IdleCb.TRIGGER_DRAGON_STATUS_FINISHED -> triggerDragonStatusFinished()
            IdleCb.POST_DRAGON_STATUS_EFFECT -> postDragonStatusEffect()
            IdleCb.NULLSUB_69 -> Unit
        }
    }

    /**
     * Ported from src/banim-ekrbattle.c: ekrBattleMain
     *
     * Verified (`ram_trace_prologue_attack` f1497..f1499, timer gate and the dragon intro
     * hand-over) for the arm without quote and pre-event. The quote arm
     * (`NewEkrWindowAppear`, `NewEkrNamewinAppear`, `ekrBattle_HandlePreEventMaybe`) is not
     * ported and throws.
     */
    public fun main() {
        if (++procTimer == 0x1F) {
            if (env().banimLinkArenaFlag != 1 && (procIsQuote == 1 || procUnk58 == 1)) {
                TODO("ekrBattleMain: quote arm (BA-p4c follow-up, needs the scripted window)")
            } else {
                idleCb = IdleCb.PREPARE_DRAGON_INTRO
                procTimer = 0
            }
        }
    }

    /** Ported from src/banim-ekrbattle.c: ekrBattlePrepareDragonIntro */
    public fun prepareDragonIntro() {
        procSide = env().initialHitSide
        procCounter = 0
        idleCb = IdleCb.EXEC_DRAGON_INTRO
    }

    /**
     * Ported from src/banim-ekrbattle.c: ekrBattleExecDragonIntro
     *
     * Verified for the anims without a dragon status (types 0) at counter 0, 1, 2. The draco
     * zombie, demon king and Myrrh arms start procs that are not ported and throw.
     */
    public fun execDragonIntro() {
        if (procCounter == 2) {
            idleCb = IdleCb.POST_DRAGON_INTRO
            return
        }

        val left = procSide == POS_L
        val anim = anims[(if (left) POS_L else POS_R) * 2]!!
        procAnim = anim
        val type = dragonType[if (anim.state2 and STATE2_POS_RIGHT != 0) 1 else 0]
        if (type != 0) TODO("ekrBattleExecDragonIntro: dragon arms (type $type) not ported")
        procSide = if (left) POS_R else POS_L

        procCounter++
    }

    /**
     * Ported from src/banim-ekrbattle.c: ekrBattlePostEkrDragonIntro
     *
     * Verified for `gEkrInitialHitSide == gEkrInitPosReal`. When the other side strikes first,
     * the view pans over (`NewEfxFarAttackWithDistance`, which does nothing for adjacent
     * fighters) and waits in `ekrBattle_8050290`.
     */
    public fun postDragonIntro() {
        val env = env()
        if (env.initialHitSide != env.initPosReal) {
            startFarAttack()
            procTimer = 0
            idleCb = IdleCb.WAIT_8050290
        } else {
            idleCb = IdleCb.SET_FLASHING_EFFECT
        }
    }

    /** Ported from src/banim-ekrbattle.c: ekrBattle_8050290 */
    public fun wait8050290() {
        if (++procTimer == 8) idleCb = IdleCb.SET_FLASHING_EFFECT
    }

    /** `NewEfxFarAttackWithDistance`: nothing unless the fighters are apart. */
    private fun startFarAttack() {
        val distance = env().distanceType
        if (distance == DISTANCE_FAR || distance == DISTANCE_FARFAR) {
            val anim = anims[env().initPosReal * 2] ?: return
            hooks?.newEfxFarAttackWithDistance(anim, -1)
        }
    }

    /**
     * Ported from src/banim-ekrbattle.c: ekrBattleSetFlashingEffect
     *
     * Verified for the no-refresh arm (`ram_trace_prologue_attack`: only the idle callback and
     * timer are visible; the effect starts go to [Hooks]). Transcribed only: the refresh arm.
     */
    public fun setFlashingEffect() {
        val hooks = checkNotNull(hooks) { "hooks required" }
        hooks.newEfxStatusUnit(anims[0]!!)
        hooks.newEfxStatusUnit(anims[2]!!)
        hooks.newEfxWeaponIcon()

        if (env().battleConfigRefresh) hooks.disableEfxStatusUnits(anims[0]!!)

        hooks.newEfxHpBarColorChange(anims[0]!!)
        idleCb = IdleCb.EXEC_TRIANGLE_ATK
    }

    /**
     * Ported from src/banim-ekrbattle.c: ekrBattleExecTriangleAtk
     *
     * Verified for the inactive arm (no triangle attack); the active arm
     * (`NewEkrTriangle`, `ekrBattleWaitTriangleIdle`) is not ported and throws.
     */
    public fun execTriangleAtk() {
        if (env().triangleUnitPresent) {
            TODO("ekrBattleExecTriangleAtk: triangle arm not ported")
        } else {
            idleCb = IdleCb.TRIGGER_NEW_ROUND_START
        }
    }

    private fun env(): Env = checkNotNull(env) { "env required" }

    /**
     * Ported from src/banim-ekrbattle.c: ekrBattleTriggerNewRoundStart
     *
     * Counts [procTimer] up to 0x1E, then queues NEW_ROUND_START and STOP on the anims of both
     * valid sides, clears `gBanimDoneFlag` and hands over to `ekrBattle_80503EC` (not ported here;
     * the idle chain after it is BA-p4d). Verified against `ram_trace_prologue_attack` f1507..f1537
     * (timer gate, state3 of the queued round, the done flag reset, the idle callback), with both
     * sides valid. Transcribed only: the `gBanimValid` false arms, and the STOP bit (it is not
     * visible in the dumps; the test asserts it from the decomp).
     */
    public fun triggerNewRoundStart() {
        if (++procTimer <= 0x1E) return

        if (valid[0]) startRound(anims[0]!!, anims[1]!!)
        if (valid[1]) startRound(anims[2]!!, anims[3]!!)

        doneFlag[0] = 0
        doneFlag[1] = 0
        idleCb = IdleCb.ROUND_START_80503EC
    }

    /** Ported from src/banim-ekrbattle.c: ekrBattle_80503EC */
    public fun roundStart80503EC() {
        env().ctrlC01Blocking = 0
        idleCb = IdleCb.START_PROMOTION
    }

    /**
     * Ported from src/banim-ekrbattle.c: ekrBattle_StartPromotion
     *
     * Verified for the non-promotion arm; the promotion arm (`NewEkrClassChg`) throws.
     */
    public fun startPromotion() {
        if (env().distanceType == DISTANCE_PROMOTION) {
            TODO("ekrBattle_StartPromotion: promotion arm not ported")
        } else {
            procSpeedup = false
            idleCb = IdleCb.IN_ROUND_IDLE
        }
    }

    /**
     * Ported from src/banim-ekrbattle.c: ekrBattleInRoundIdle
     *
     * Verified for `EKR_DISTANCE_CLOSE` without arena: the wait path and the `done == 2` exit
     * to `ekrBattleOnBattleEnd`. Transcribed only: the `FAR`/`FARFAR` cases (same code),
     * `MONOCOMBAT` and `PROMOTION`, and the `B_BUTTON` speedup (the key stand-in is never
     * held in the capture). The arena arm throws.
     */
    public fun inRoundIdle() {
        val env = env()
        var ret = false
        if (env.bButtonHeld) procSpeedup = true

        when (env.distanceType) {
            DISTANCE_CLOSE, DISTANCE_FAR, DISTANCE_FARFAR -> {
                if (doneFlag[0] + doneFlag[1] == 2) {
                    if (!env.battleAnimArenaFlag) {
                        ret = true
                    } else {
                        TODO("ekrBattleInRoundIdle: arena arm not ported")
                    }
                }
            }
            DISTANCE_MONOCOMBAT -> if (doneFlag[0] + doneFlag[1] == 1) ret = true
            DISTANCE_PROMOTION -> ret = true
        }

        if (ret) idleCb = IdleCb.ON_BATTLE_END
    }

    /** Ported from src/banim-ekrbattle.c: ekrBattleOnBattleEnd */
    public fun onBattleEnd() {
        procSpeedup = false
        idleCb = IdleCb.BATTLE_END_8050600
    }

    /**
     * Ported from src/banim-ekrbattle.c: ekrBattle_8050600
     *
     * Verified for the arm that falls through to `ekrBattle_WaitForPostBattleAct` with no
     * far attack (dragon not dead, `pos == gEkrInitPosReal` or no speedup); the three wait
     * returns are Transcribed. In a ranged fight the view pans back to the side that gains the
     * experience.
     */
    public fun battleEnd8050600() {
        val env = env()
        if (env.hpBarCount != 0) return
        if (env.deadEventExist != 0) return
        if (!env.namewinAppearUnexist) return

        procTimer = 0
        idleCb = IdleCb.WAIT_FOR_POST_BATTLE_ACT

        if (env.dragonDead) return

        val pos = if (env.banimExpGain[POS_L] != 0) POS_L else POS_R
        if (pos != env.initPosReal) procSpeedup = true

        if (procSpeedup) startFarAttack()
    }

    /**
     * Ported from src/banim-ekrbattle.c: ekrBattle_WaitForPostBattleAct
     *
     * Verified (`ram_trace_prologue_attack` f1831..f1860) for the arm to `ekrBattleExecExpGain`
     * (not link arena, gains not opposite); the `ekrNewEkrPopup` arm is Transcribed.
     */
    public fun waitForPostBattleAct() {
        if (++procTimer < 0x1E) return

        val env = env()
        idleCb = if (env.banimLinkArenaFlag != 1 &&
            env.banimExpGain[POS_L] != -env.banimExpGain[POS_R]
        ) {
            IdleCb.EXEC_EXP_GAIN
        } else {
            IdleCb.NEW_EKR_POPUP
        }
    }

    /**
     * Ported from src/banim-ekrbattle.c: ekrBattleExecExpGain
     *
     * Control state only: the draw, window and palette calls go to [Hooks.drawExpBar] (their
     * effects are in VRAM/IO, not in the dumps). Verified (f1861) for the default priority arm
     * with no gain on the left; the other arms are Transcribed.
     */
    public fun execExpGain() {
        val env = env()
        val side = if (env.banimExpGain[POS_L] != 0) POS_L else POS_R
        val type = env.banimDragonStatusType
        hooks?.drawExpBar(
            env.banimExpPrevious[side],
            type == DRAGON_DRACO_ZOMBIE || type == DRAGON_DEMON_KING,
        )
        procTimer = 0
        idleCb = IdleCb.EXP_80508F0
    }

    /** `ProcEkrBattle.end` (0x2E). */
    public var procEnd: Int = 0

    /**
     * Ported from src/banim-ekrbattle.c: ekrBattle_80508F0
     *
     * Verified (`ram_trace_prologue_attack`, timer and callback); the window box goes to
     * [Hooks.setWin0Box].
     */
    public fun exp80508F0() {
        if (++procTimer > 12) {
            procTimer = 0
            idleCb = IdleCb.EXP_8050940
        } else {
            hooks?.setWin0Box(0, -108 - procTimer, 240, procTimer - 108)
        }
    }

    /**
     * Ported from src/banim-ekrbattle.c: ekrBattle_8050940
     *
     * Verified for the `gBanimExpGain[R]` arm (left gain 0); the `gain[L]` arm and the
     * neither-gain fall-through are Transcribed. The songs go to [Hooks].
     */
    public fun exp8050940() {
        if (++procTimer > 10) {
            val env = env()
            if (env.banimExpGain[POS_L] != 0) {
                procTimer = env.banimExpPrevious[POS_L]
                procEnd = env.banimExpPrevious[POS_L] + env.banimExpGain[POS_L]
            } else if (env.banimExpGain[POS_R] != 0) {
                procTimer = env.banimExpPrevious[POS_R]
                procEnd = env.banimExpPrevious[POS_R] + env.banimExpGain[POS_R]
            }
            idleCb = IdleCb.WAIT_EXP_BAR_IDLE
            hooks?.startExpBarSong()
        }
    }

    /**
     * Ported from src/banim-ekrbattle.c: ekrBattleWaitExpBarIdle
     *
     * Control state only; the redraw (including the `DivRem(timer, 100)` wrap) goes to
     * [Hooks.drawExpBarValue] with the raw timer. Verified for values below 100.
     */
    public fun waitExpBarIdle() {
        hooks?.drawExpBarValue(procTimer)
        if (++procTimer > procEnd) {
            procTimer = 0
            idleCb = IdleCb.POST_EXP_BAR_IDLE
        }
    }

    /** Ported from src/banim-ekrbattle.c: ekrBattlePostExpBarIdle */
    public fun postExpBarIdle() {
        if (procTimer == 0) hooks?.stopExpBarSong()
        if (++procTimer > 30) {
            procTimer = 0
            idleCb = IdleCb.EXP_8050AB8
        }
    }

    /** Ported from src/banim-ekrbattle.c: ekrBattle_8050AB8 */
    public fun exp8050AB8() {
        if (++procTimer > 12) {
            procTimer = 0
            idleCb = IdleCb.LVUP_HANDLER
        } else {
            hooks?.setWin0Box(0, procTimer - 120, 240, -96 - procTimer)
        }
    }

    /** `gEkrBattleEndFlag`. */
    public var battleEndFlag: Int = 0

    /**
     * Ported from src/banim-ekrbattle.c: ekrBattleLvupHanlder
     *
     * Verified (`ram_trace_prologue_attack` f1941..f1982) for the exp-gain-on-the-right,
     * `c < 100` arm with the default priority arm, and for the fanfare and hand-over of
     * `c >= 100` against `ram_trace_prologue_levelup_anim`. Transcribed only: the `gain[L] != 0`
     * sum and the dragon priority arm (a [Hooks.clearLvupBg] argument).
     */
    public fun lvupHandler() {
        val env = env()
        if (++procTimer == 0x18 && lvupSum(env) >= 100) hooks?.newEkrLvlupFan()

        if (procTimer <= 0x28) return

        val type = env.banimDragonStatusType
        hooks?.clearLvupBg(type == DRAGON_DRACO_ZOMBIE || type == DRAGON_DEMON_KING)
        hooks?.setWin0Box(0, 0, 0xF0, 0xA0)

        idleCb = if (lvupSum(env) >= 100) IdleCb.EXEC_EKR_LVUP else IdleCb.NEW_EKR_POPUP
    }

    private fun lvupSum(env: Env): Int {
        val side = if (env.banimExpGain[POS_L] != 0) POS_L else POS_R
        return env.banimExpPrevious[side] + env.banimExpGain[side]
    }

    /**
     * Ported from src/banim-ekrbattle.c: ekrBattle_ExecEkrLvup
     *
     * Verified for the right side; the left one is Transcribed.
     */
    public fun execEkrLvup() {
        val side = if (env().banimExpGain[POS_L] != 0) POS_L else POS_R
        hooks?.newEkrLevelup(anims[side * 2]!!)
        idleCb = IdleCb.WAIT_EKR_LVUP_IDLE
    }

    /** Ported from src/banim-ekrbattle.c: ekrBattle_WaitEkrLvupIdle */
    public fun waitEkrLvupIdle() {
        if (hooks?.checkEkrLvupDone() == false) return
        hooks?.endEkrLevelUp()
        idleCb = IdleCb.NEW_EKR_POPUP
    }

    /**
     * Ported from src/banim-ekrbattle.c: ekrNewEkrPopup
     *
     * Control state only; `NewEkrPopup` (the popup content, BA-i7) goes to [Hooks.newEkrPopup].
     */
    public fun newEkrPopup() {
        hooks?.newEkrPopup()
        idleCb = IdleCb.WAIT_FOR_POPUP
    }

    /**
     * Ported from src/banim-ekrbattle.c: ekrBattle_WaitForPopup
     *
     * Verified for the ended arm; the wait-return arm is Transcribed.
     */
    public fun waitForPopup() {
        if (!env().popupEnded) return
        hooks?.deleteAnimsOnPopup()
        idleCb = IdleCb.POST_POPUP
    }

    /** Ported from src/banim-ekrbattle.c: ekrBattle_PostPopup */
    public fun postPopup() {
        hooks?.endProcEfxWeaponIcon()
        hooks?.endEfxHpBarColorChange()
        procSide = env().initialHitSide
        procCounter = 0
        idleCb = IdleCb.TRIGGER_DRAGON_STATUS_FINISHED
    }

    /**
     * Ported from src/banim-ekrbattle.c: ekrBattle_TriggerDragonStatusFinished
     *
     * Verified for anims without a dragon status (default arms, counter 0, 1, 2); the
     * demon king, draco zombie and Myrrh arms throw.
     */
    public fun triggerDragonStatusFinished() {
        if (procCounter == 2) {
            idleCb = IdleCb.POST_DRAGON_STATUS_EFFECT
            return
        }

        val left = procSide == POS_L
        val anim = anims[(if (left) POS_L else POS_R) * 2]!!
        procAnim = anim
        val type = dragonType[if (anim.state2 and STATE2_POS_RIGHT != 0) 1 else 0]
        if (type != 0) {
            TODO("ekrBattle_TriggerDragonStatusFinished: dragon arms (type $type) not ported")
        }
        procSide = if (left) POS_R else POS_L

        procCounter++
    }

    /**
     * Ported from src/banim-ekrbattle.c: ekrBattle_PostDragonStatusEffect
     *
     * Verified for `gEkrDebugModeMaybe == 0`; the debug arm (no namewin or BGM restore) is
     * Transcribed. The namewin proc and the BGM restore go to [Hooks].
     */
    public fun postDragonStatusEffect() {
        val env = env()
        battleEndFlag = 1
        if (env.debugMode == 0) {
            hooks?.newEkrNamewinAppear(2, 7, 0)
            hooks?.ekrRestoreBgm()
        }
        idleCb = IdleCb.NULLSUB_69
    }

    private fun startRound(front: Anim, back: Anim) {
        for (anim in arrayOf(front, back)) {
            anim.state3 = BIT3_NEW_ROUND_START
            anim.state2 = anim.state2 or ANIM_BIT2_STOP
        }
    }

    private companion object {
        const val BIT3_NEW_ROUND_START = 1 shl 15
        const val DISTANCE_CLOSE = 0
        const val DISTANCE_FAR = 1
        const val DISTANCE_FARFAR = 2
        const val DISTANCE_MONOCOMBAT = 3
        const val DISTANCE_PROMOTION = 4
        const val DRAGON_DRACO_ZOMBIE = 1
        const val DRAGON_DEMON_KING = 2
        const val POS_L = 0
        const val POS_R = 1
        const val STATE2_POS_RIGHT = 1 shl 9
    }
}
