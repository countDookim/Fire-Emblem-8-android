package fe8.game.bm

/**
 * Dispatcher wiring full-screen melee battle animations (`EkrBattleMainLoop`, `EkrBanimBg`,
 * `EkrLvupFan`, `EkrLevelUpInit`, `EkrLevelUpMain`, `EfxLevelUpScroll`, `EkrLevelUpFinish`).
 * Whether a battle is shown this way at all, or as a map animation, is the caller's question
 * ([BanimPrepare.prepareBattleGraphicsMaybe]).
 *
 * Pre-allocates no per-frame objects during [stepFrame] so steady-state battle animation frames
 * stay at `0 B/frame`.
 */
public class MeleeBattleAnimationDispatcher(
    private val mainLoop: EkrBattleMainLoop,
    private val onUniqueBgRequested: (bgIndex: Int) -> Unit,
    private val onLevelUpStarted: () -> Unit,
) {
    /** Active animation mode chosen at battle start. */
    public enum class Mode {
        /** No active battle animation. */
        IDLE,

        /** Full-screen melee animation. */
        FULL_SCREEN,
    }

    /** Currently active dispatch mode. */
    public var mode: Mode = Mode.IDLE
        private set

    /** True when the current full-screen battle uses a unique background (`gBanimBG != 0`). */
    public var usingUniqueBg: Boolean = false
        private set

    /**
     * Opens the full-screen battle, asking for the unique background when [banimBg]
     * (`gBanimBG`) names one, that is when it is not 0.
     */
    public fun beginBattle(banimBg: Int = 0) {
        mode = Mode.FULL_SCREEN
        usingUniqueBg = (banimBg != 0)
        mainLoop.beginAnimsOnBattleAnimations()
        if (usingUniqueBg) {
            onUniqueBgRequested(banimBg - 1)
        }
    }

    /** Advances one battle frame with zero heap allocations. */
    public fun stepFrame() {
        if (mode == Mode.FULL_SCREEN) {
            mainLoop.inBattleMainRoutine()
        }
    }

    /** Triggers the level-up fanfare and panel sequence when exp reaches `>= 100`. */
    public fun maybeStartLevelUp(expPrevious: Int, expGain: Int): Boolean {
        if (mode != Mode.FULL_SCREEN) return false
        if (expPrevious + expGain < 100) return false
        onLevelUpStarted()
        return true
    }

    /** Completes the active battle and returns to [Mode.IDLE]. */
    public fun endBattle() {
        if (mode == Mode.FULL_SCREEN) {
            mainLoop.ekrMainEndExec()
        }
        mode = Mode.IDLE
        usingUniqueBg = false
    }

    /** `PLAY_ANIMCONF_*` constants matching `include/types.h`. */
    public companion object {
        /** `PLAY_ANIMCONF_ON`. */
        public const val PLAY_ANIMCONF_ON: Int = 0

        /** `PLAY_ANIMCONF_OFF`. */
        public const val PLAY_ANIMCONF_OFF: Int = 1

        /** `PLAY_ANIMCONF_SOLO_ANIM`. */
        public const val PLAY_ANIMCONF_SOLO_ANIM: Int = 2

        /** `PLAY_ANIMCONF_ON_UNIQUE_BG`. */
        public const val PLAY_ANIMCONF_ON_UNIQUE_BG: Int = 3
    }
}
