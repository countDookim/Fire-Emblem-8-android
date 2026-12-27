package fe8.game.bm

/**
 * Pre-battle quote panel hide/restore state machine and window-appear existence checks
 * (`src/banim-ekrbattle.c`, `src/banim-ekrbattleintro.c`).
 */
public class EkrBattleQuote(
    private val env: Env,
) {
    /** External battle, UI, and event-engine hooks required by [EkrBattleQuote]. */
    public interface Env {
        /** `gEkrInitialHitSide` (`0` = left, `1` = right). */
        public val initialHitSide: Int

        /** `gEkrPids[side]`. */
        public fun pid(side: Int): Int

        /** `gEkrBg0QuakeVec.x`. */
        public val bg0QuakeX: Int

        /** `gEkrBg0QuakeVec.y`. */
        public val bg0QuakeY: Int

        /** `gEkrWindowAppearExist`. */
        public val windowAppearExist: Boolean

        /** `gEkrNamewinAppearExist`. */
        public val namewinAppearExist: Boolean

        /** `BattleEventEngineExists()`. */
        public val battleEventEngineExists: Boolean

        /** `EnableEkrGauge()`. */
        public fun enableEkrGauge()

        /** `DisableEkrGauge()`. */
        public fun disableEkrGauge()

        /** `AsyncEkrDispUP()`. */
        public fun asyncEkrDispUp()

        /** `UnAsyncEkrDispUP()`. */
        public fun unAsyncEkrDispUp()

        /** `CpuFastFill(0, gBG0TilemapBuffer, 0x800)`. */
        public fun clearBg0Tilemap()

        /** `BG_SetPosition(bg, x, y)`. */
        public fun setBgPosition(bg: Int, x: Int, y: Int)

        /** `BG_EnableSyncByMask(BG0_SYNC_BIT)`. */
        public fun enableBg0Sync()

        /** `EkrGauge_Set4C50()`. */
        public fun setGauge4C50()

        /** `EkrGauge_Clr4C50()`. */
        public fun clrGauge4C50()

        /** `CallBattleQuoteEventsIfAny(pidA, pidB)`. */
        public fun callBattleQuoteEventsIfAny(pidA: Int, pidB: Int)

        /** `EfxPrepareScreenFx()`. */
        public fun prepareScreenFx()

        /** `NewEkrWindowAppear(type, duration)`. */
        public fun newEkrWindowAppear(type: Int, duration: Int)

        /** `NewEkrNamewinAppear(type, duration, delay)`. */
        public fun newEkrNamewinAppear(type: Int, duration: Int, delay: Int)
    }

    /** Idle state of the pre-battle quote sequence. */
    public enum class State {
        /** `ekrBattle_HandlePreEventMaybe`. */
        HANDLE_PRE_EVENT,

        /** `ekrBattleWaitPreEvent`. */
        WAIT_PRE_EVENT,

        /** `ekrBattle_8050134`. */
        WAIT_WINDOW_RESTORE,

        /** `ekrBattlePrepareDragonIntro`. */
        PREPARE_DRAGON_INTRO,
    }

    /** Current state callback. */
    public var state: State = State.HANDLE_PRE_EVENT

    /** `proc->is_quote`. */
    public var isQuote: Boolean = false

    /** `proc->timer`. */
    public var timer: Int = 0

    /**
     * `CheckEkrWindowAppearUnexist`: returns `true` when `gEkrWindowAppearExist == false`.
     *
     * Ported from src/banim-ekrbattleintro.c: CheckEkrWindowAppearUnexist
     */
    public fun checkEkrWindowAppearUnexist(): Boolean = !env.windowAppearExist

    /**
     * `CheckEkrNamewinAppearUnexist`: returns `true` when `gEkrNamewinAppearExist == false`.
     *
     * Ported from src/banim-ekrbattleintro.c: CheckEkrNamewinAppearUnexist
     */
    public fun checkEkrNamewinAppearUnexist(): Boolean = !env.namewinAppearExist

    /**
     * Waits for the window slide-out to finish, hides gauge/HUD, fires battle-quote events if
     * `isQuote` is set, and advances to `ekrBattleWaitPreEvent`.
     *
     * Ported from src/banim-ekrbattle.c: ekrBattle_HandlePreEventMaybe
     */
    public fun handlePreEventMaybe() {
        if (!checkEkrWindowAppearUnexist()) return
        env.enableEkrGauge()
        env.asyncEkrDispUp()
        env.clearBg0Tilemap()
        env.setBgPosition(0, env.bg0QuakeX, env.bg0QuakeY)
        env.setBgPosition(1, 0, 0)
        env.enableBg0Sync()
        env.setGauge4C50()

        if (isQuote) {
            if (env.initialHitSide == 0) {
                env.callBattleQuoteEventsIfAny(env.pid(0), env.pid(1))
            } else {
                env.callBattleQuoteEventsIfAny(env.pid(1), env.pid(0))
            }
            isQuote = false
        }
        state = State.WAIT_PRE_EVENT
    }

    /**
     * Waits until `ProcScr_BattleEventEngine` ends, then restores battle HUD panels and starts
     * window slide-in.
     *
     * Ported from src/banim-ekrbattle.c: ekrBattleWaitPreEvent
     */
    public fun waitPreEvent() {
        if (env.battleEventEngineExists) return
        env.prepareScreenFx()
        env.enableBg0Sync()
        env.newEkrWindowAppear(0, 7)
        env.newEkrNamewinAppear(0, 7, 0)
        env.disableEkrGauge()
        env.unAsyncEkrDispUp()
        env.clrGauge4C50()
        state = State.WAIT_WINDOW_RESTORE
    }

    /**
     * Waits for `ekrWindowAppear` slide-in to complete, resets `timer`, and transitions to
     * `ekrBattlePrepareDragonIntro`.
     *
     * Ported from src/banim-ekrbattle.c: ekrBattle_8050134
     */
    public fun waitWindowRestore() {
        if (!checkEkrWindowAppearUnexist()) return
        state = State.PREPARE_DRAGON_INTRO
        timer = 0
    }
}
