package fe8.game.bm

/**
 * Level-up fanfare proc and battle-round level-up handoff functions from
 * `src/banim-ekrlvupfan.c`, `src/banim-ekrbattle.c`, and `src/banim-ekrlvup.c`:
 * `NewEkrLvlupFan`, `EkrLvupFanMain`, `ekrBattleLvupHanlder`, `ekrBattle_ExecEkrLvup`,
 * `ekrBattle_WaitEkrLvupIdle`, and `CheckEkrLvupDone`.
 */
public object EkrLvupFan {
    /** `SONG_5B` level-up fanfare sound effect ID. */
    public const val SONG_LEVELUP_FANFARE: Int = 0x5B

    /** `EKRDRGON_TYPE_DRACO_ZOMBIE`. */
    public const val EKRDRGON_TYPE_DRACO_ZOMBIE: Int = 2

    /** `EKRDRGON_TYPE_DEMON_KING`. */
    public const val EKRDRGON_TYPE_DEMON_KING: Int = 3

    /** State for `ProcScr_ekrLvupFan` (`0x085B93A0`). */
    public class FanProcState(
        /** `proc->timer`. */
        public var timer: Int = 0,
        /** True once `Proc_Break(proc)` has been invoked. */
        public var broken: Boolean = false,
    )

    /** Callback target states for `ProcScr_ekrBattle` (`gProc_ekrBattle`). */
    public enum class BattleCallback {
        /** `ekrBattleLvupHanlder`. */
        LVUP_HANDLER,

        /** `ekrBattle_ExecEkrLvup`. */
        EXEC_EKR_LVUP,

        /** `ekrBattle_WaitEkrLvupIdle`. */
        WAIT_EKR_LVUP_IDLE,

        /** `ekrNewEkrPopup`. */
        NEW_EKR_POPUP,
    }

    /** Subset of `ProcScr_ekrBattle` state touched by the level-up handoff. */
    public class BattleProcState(
        /** `proc->timer`. */
        public var timer: Int = 0,
        /** Current idle callback (`proc->proc_idleCb`). */
        public var idleCb: BattleCallback = BattleCallback.LVUP_HANDLER,
    )

    /** Platform hooks for `EkrLvupFan` and the battle-round level-up handoff. */
    public interface Env {
        /** `gBanimExpGain[pos]`. */
        public fun banimExpGain(pos: Int): Int

        /** `gBanimExpPrevious[pos]`. */
        public fun banimExpPrevious(pos: Int): Int

        /** `GetBanimDragonStatusType()`. */
        public fun dragonStatusType(): Int = 0

        /** `Sound_SetSEVolume(vol)`. */
        public fun setSeVolume(volume: Int)

        /** `EfxPlaySE(songId, volume)`. */
        public fun efxPlaySe(songId: Int, volume: Int)

        /** `M4aPlayWithPostionCtrl(songId, x, flag)`. */
        public fun m4aPlayWithPositionCtrl(songId: Int, x: Int, flag: Int)

        /** `SpellFx_ClearBG1()`. */
        public fun spellFxClearBg1()

        /** `EkrGauge_Setup44(value)`. */
        public fun ekrGaugeSetup44(value: Int)

        /** Sets `gLCDControlBuffer.bg{0..3}cnt.priority`. */
        public fun setBgPriorities(bg0: Int, bg1: Int, bg2: Int, bg3: Int)

        /** `SetWin0Box(left, top, right, bottom)`. */
        public fun setWin0Box(left: Int, top: Int, right: Int, bottom: Int)

        /** `gAnims[index]`. */
        public fun animSlot(index: Int): Int

        /** `NewEkrLevelup(anim)`. */
        public fun newEkrLevelup(animPtr: Int)

        /** `gpProcEkrLevelup->finished`. */
        public fun isLevelupProcFinished(): Boolean

        /** `EndEkrLevelUp()`. */
        public fun endEkrLevelup()
    }

    /**
     * Ported from src/banim-ekrlvupfan.c: NewEkrLvlupFan
     *
     * Starts `ProcScr_ekrLvupFan`, resets its timer to `0`, and halves SE volume to `0x80`.
     */
    public fun newEkrLvlupFan(env: Env): FanProcState {
        env.setSeVolume(0x80)
        return FanProcState(timer = 0, broken = false)
    }

    /**
     * Ported from src/banim-ekrlvupfan.c: EkrLvupFanMain
     *
     * Plays `SONG_5B` at timer `0x10` and restores SE volume to `0x100` then breaks at `0x74`.
     */
    public fun ekrLvupFanMain(env: Env, proc: FanProcState) {
        val timer = ++proc.timer
        if (timer == 0x10) {
            env.efxPlaySe(SONG_LEVELUP_FANFARE, 0x100)
            env.m4aPlayWithPositionCtrl(SONG_LEVELUP_FANFARE, 0x78, 0)
        } else if (timer == 0x74) {
            env.setSeVolume(0x100)
            proc.broken = true
        }
    }

    /**
     * Partially ported from src/banim-ekrbattle.c: ekrBattleLvupHanlder
     * (unexercised: `gBanimExpGain[POS_L] != 0`, `c < 100`, and dragon-status BG priority arms).
     *
     * Triggers `NewEkrLvlupFan` at timer `0x18` when total exp reaches `>= 100`, then clears BG1,
     * hides gauge, sets BG priorities and WIN0 box at timer `0x29`, and dispatches level-up.
     */
    public fun ekrBattleLvupHandler(
        env: Env,
        proc: BattleProcState,
        onNewFanfare: () -> Unit,
    ) {
        if (++proc.timer == 0x18) {
            val totalExp = if (env.banimExpGain(0) != 0) {
                env.banimExpPrevious(0) + env.banimExpGain(0)
            } else {
                env.banimExpPrevious(1) + env.banimExpGain(1)
            }
            if (totalExp >= 100) {
                onNewFanfare()
            }
        }

        if (proc.timer <= 0x28) return

        env.spellFxClearBg1()
        env.ekrGaugeSetup44(0)

        when (env.dragonStatusType()) {
            EKRDRGON_TYPE_DRACO_ZOMBIE, EKRDRGON_TYPE_DEMON_KING ->
                env.setBgPriorities(0, 1, 3, 2)
            else ->
                env.setBgPriorities(0, 1, 2, 3)
        }

        env.setWin0Box(0, 0, 0xF0, 0xA0)

        val totalExp = if (env.banimExpGain(0) != 0) {
            env.banimExpPrevious(0) + env.banimExpGain(0)
        } else {
            env.banimExpPrevious(1) + env.banimExpGain(1)
        }
        proc.idleCb = if (totalExp >= 100) {
            BattleCallback.EXEC_EKR_LVUP
        } else {
            BattleCallback.NEW_EKR_POPUP
        }
    }

    /**
     * Partially ported from src/banim-ekrbattle.c: ekrBattle_ExecEkrLvup
     * (unexercised: `gBanimExpGain[POS_L] != 0` arm).
     *
     * Picks the leveling unit's front anim, starts `NewEkrLevelup`, and transitions to wait state.
     */
    public fun ekrBattleExecEkrLvup(env: Env, proc: BattleProcState) {
        val animPtr = if (env.banimExpGain(0) != 0) {
            env.animSlot(0)
        } else {
            env.animSlot(2)
        }
        env.newEkrLevelup(animPtr)
        proc.idleCb = BattleCallback.WAIT_EKR_LVUP_IDLE
    }

    /**
     * Ported from src/banim-ekrbattle.c: ekrBattle_WaitEkrLvupIdle
     *
     * Once `CheckEkrLvupDone` returns `true`, ends the level-up proc and transitions to popup.
     */
    public fun ekrBattleWaitEkrLvupIdle(env: Env, proc: BattleProcState) {
        if (checkEkrLvupDone(env)) {
            env.endEkrLevelup()
            proc.idleCb = BattleCallback.NEW_EKR_POPUP
        }
    }

    /**
     * Ported from src/banim-ekrlvup.c: CheckEkrLvupDone
     *
     * Returns whether `gpProcEkrLevelup->finished == true`.
     */
    public fun checkEkrLvupDone(env: Env): Boolean = env.isLevelupProcFinished()
}
