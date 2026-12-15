package fe8.game.ui

import fe8.game.scene.IntSupplier
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.call
import gbafe.proc.ProcScripts.end
import gbafe.proc.ProcScripts.label
import gbafe.proc.ProcScripts.repeat
import gbafe.proc.ProcScripts.sleep

/**
 * Per-proc state of `gProcScr_HelpBoxMoveCtrl` (the `info` +0x2C and `moveKey` +0x50 fields of
 * `struct HelpBoxProc` in `include/statscreen.h`).
 */
public class HelpBoxMoveState(
    /** `info` (+0x2C): currently focused [HelpBoxInfo] node. */
    public var info: HelpBoxInfo? = null,
    /**
     * `moveKey` (+0x50): D-pad key bit (`DPAD_UP`, `DPAD_DOWN`, `DPAD_LEFT`, `DPAD_RIGHT`) that
     * moved into the current node, or `0` on initial open ([HelpBoxMoveCtrl.hbMoveCtrlOnInitBox]).
     */
    public var moveKey: Int = 0,
)

/**
 * Interactive moving help-box controller (`gProcScr_HelpBoxMoveCtrl` in `src/statscreen.c`):
 * blocks its parent proc, opens/retargets [HelpBox] on node changes, draws the pointing [UiHand]
 * at `sHbOrigin * 8 + (xDisplay, yDisplay)`, navigates D-pad adjacency links with optional
 * `redirect` callbacks, plays `SONG_SE_SYS_CURSOR_LR1`, and closes the box on B or R.
 *
 * @param engine proc scheduler running `gProcScr_HelpBoxMoveCtrl`
 * @param helpBox expanding/shrinking help box controlled by this proc
 * @param uiHand pointing-hand cursor rendered each idle frame on sprite layer 2
 * @param hooks external input, clock, SFX, and right-move guard callbacks
 */
public class HelpBoxMoveCtrl(
    private val engine: ProcEngine,
    private val helpBox: HelpBox,
    private val uiHand: UiHand,
    /** External input, clock, SFX, and navigation guard callbacks. */
    public val hooks: Hooks = Hooks(),
) {
    /** External callbacks read by [HelpBoxMoveCtrl]. */
    public class Hooks(
        /** `gKeyStatusPtr->newKeys`: bitmask of buttons newly pressed this frame. */
        public var newKeys: () -> Int = { 0 },
        /** `gKeyStatusPtr->repeatedKeys`: bitmask of newly pressed or auto-repeated buttons. */
        public var repeatedKeys: () -> Int = { 0 },
        /** `GetGameClock()`: frame counter passed to [UiHand.displayUiHand]. */
        public var gameClock: () -> Int = { 0 },
        /** `PlaySoundEffect(songId)`: called with [SONG_SE_SYS_CURSOR_LR1] on box relocation. */
        public var playSoundEffect: (songId: Int) -> Unit = {},
        /**
         * Extra guard for [tryRelocateHbRight] alongside `info.adjRight != null`. In
         * `src/statscreen.c` this encodes `!(info == &gHelpInfo_Ss1CharName &&
         * !gStatScreen.unit->items[0])`, injected by `StatScreenHelp` without coupling
         * `fe8.game.ui` to `StatScreen`.
         */
        public var canMoveRight: (info: HelpBoxInfo) -> Boolean = { true },
        /** Unboxed `gKeyStatusPtr->newKeys` source; when set, read instead of [newKeys]. */
        public var newKeysSource: IntSupplier? = null,
        /** Unboxed `gKeyStatusPtr->repeatedKeys` source; when set, read instead of [repeatedKeys]. */
        public var repeatedKeysSource: IntSupplier? = null,
        /** Unboxed `GetGameClock()` source; when set, read instead of [gameClock]. */
        public var clockSource: IntSupplier? = null,
    )

    private fun readNewKeys(): Int {
        val source = hooks.newKeysSource
        return if (source != null) source() else hooks.newKeys()
    }

    private fun readRepeatedKeys(): Int {
        val source = hooks.repeatedKeysSource
        return if (source != null) source() else hooks.repeatedKeys()
    }

    private fun now(): Int {
        val source = hooks.clockSource
        return if (source != null) source() else hooks.gameClock()
    }

    private val onInitBoxFn = ProcFunc { hbMoveCtrlOnInitBox(it) }
    private val onIdleFn = ProcFunc { hbMoveCtrlOnIdle(it) }
    private val closeHelpBoxFn = ProcFunc { helpBox.closeHelpBox() }

    /**
     * `gProcScr_HelpBoxMoveCtrl`: sleeps 1 frame, initializes/retargets the box at label 0, loops
     * in [hbMoveCtrlOnIdle] until B/R breaks it, closes [HelpBox], and ends to unblock parent.
     *
     * Transcribed from src/statscreen.c: gProcScr_HelpBoxMoveCtrl (not verified: the procs watch
     * cannot tag a script; per-frame `scrCur` and parent unblock match `IS-cap1` Windows A & B)
     */
    public val script: ProcScript = ProcScript(
        "gProcScr_HelpBoxMoveCtrl",
        listOf(
            sleep(1),
            label(0),
            call(onInitBoxFn),
            repeat(onIdleFn),
            call(closeHelpBoxFn),
            end(),
        ),
        newState = { HelpBoxMoveState() },
    )

    /**
     * Resets `moveKey` to `0`, invokes `state.info.redirect` if present, and opens or retargets
     * [helpBox] via [HelpBox.startHelpBoxExt] with `noHelpSprite = false`.
     *
     * Ported from src/statscreen.c: HbMoveCtrl_OnInitBox
     */
    public fun hbMoveCtrlOnInitBox(proc: Proc) {
        val state = proc.state as HelpBoxMoveState
        state.moveKey = 0
        state.info?.redirect?.invoke(state)
        helpBox.startHelpBoxExt(state.info!!, noHelpSprite = false)
    }

    /**
     * Displays the pointing [uiHand] at `sHbOrigin * 8 + (xDisplay, yDisplay)`, processes D-pad
     * navigation via the D-pad relocation helpers, exits the proc via `Proc_Break` on
     * `B_BUTTON | R_BUTTON`, or plays [SONG_SE_SYS_CURSOR_LR1] and jumps to label 0 when moved.
     *
     * Partially ported from src/statscreen.c: HbMoveCtrl_OnIdle
     * (verified in `IS-cap1` Windows A & B: `DisplayUiHand` with zero `sHbOrigin`, all four D-pad
     * relocations, `SONG_SE_SYS_CURSOR_LR1`, `Proc_Goto(proc, 0)`, and `B_BUTTON` close via
     * `Proc_Break`, and in `IS-help-cap` Context B2: `DisplayUiHand` with non-zero
     * `sHbOrigin = (20, 0)` +160 px shift; unverified: `R_BUTTON` close and `sHbOrigin.y != 0`).
     */
    public fun hbMoveCtrlOnIdle(proc: Proc) {
        val state = proc.state as HelpBoxMoveState
        val info = state.info!!
        uiHand.displayUiHand(
            helpBox.originX * TILE_SIZE_PX + info.xDisplay,
            helpBox.originY * TILE_SIZE_PX + info.yDisplay,
            now(),
        )
        var boxMoved = false
        val repeated = readRepeatedKeys()
        if ((repeated and DPAD_UP) != 0) boxMoved = boxMoved or tryRelocateHbUp(proc)
        if ((repeated and DPAD_DOWN) != 0) boxMoved = boxMoved or tryRelocateHbDown(proc)
        if ((repeated and DPAD_LEFT) != 0) boxMoved = boxMoved or tryRelocateHbLeft(proc)
        if ((repeated and DPAD_RIGHT) != 0) boxMoved = boxMoved or tryRelocateHbRight(proc)

        if ((readNewKeys() and (B_BUTTON or R_BUTTON)) != 0) {
            engine.breakProc(proc)
            return
        }

        if (boxMoved) {
            hooks.playSoundEffect(SONG_SE_SYS_CURSOR_LR1)
            engine.goto(proc, 0)
        }
    }

    /**
     * Resets `sHbOrigin` (`HelpBox.originX`/`originY`) to `(0, 0)` and starts [script] blocking
     * [parent] focused on [info].
     *
     * Ported from src/statscreen.c: StartMovingHelpBox
     */
    public fun startMovingHelpBox(info: HelpBoxInfo, parent: Proc): Proc {
        val proc = engine.startBlocking(script, parent)!!
        helpBox.originX = 0
        helpBox.originY = 0
        (proc.state as HelpBoxMoveState).info = info
        return proc
    }

    /**
     * Sets `sHbOrigin` (`HelpBox.originX`/`originY`) to `([x], [y])` and starts [script] blocking
     * [parent] focused on [info].
     *
     * Partially ported from src/statscreen.c: StartMovingHelpBoxExt
     * (verified in `IS-help-cap` Contexts B1 & B2 for `x = 0` and `x = 20`, `y = 0`; unverified:
     * `y != 0`).
     */
    public fun startMovingHelpBoxExt(info: HelpBoxInfo, parent: Proc, x: Int, y: Int): Proc {
        val proc = engine.startBlocking(script, parent)!!
        helpBox.originX = x
        helpBox.originY = y
        (proc.state as HelpBoxMoveState).info = info
        return proc
    }

    /**
     * Moves [state] to `adjUp` if non-null, sets `moveKey = DPAD_UP`, invokes `redirect` if
     * present, and returns `true`; returns `false` if `adjUp` is null.
     *
     * Partially ported from src/statscreen.c: TryRelocateHbUp
     * (verified in `IS-cap1` Window A `f1715`: `adjUp != null` without `redirect`; unverified:
     * `adjUp == null` and non-null `redirect`).
     */
    public fun tryRelocateHbUp(state: HelpBoxMoveState): Boolean =
        tryRelocate(state, state.info?.adjUp, DPAD_UP)

    /**
     * Moves [proc]'s [HelpBoxMoveState] to `adjUp` (`TryRelocateHbUp`).
     *
     * Partially ported from src/statscreen.c: TryRelocateHbUp
     * (verified in `IS-cap1` Window A `f1715`: `adjUp != null` without `redirect`; unverified:
     * `adjUp == null` and non-null `redirect`).
     */
    public fun tryRelocateHbUp(proc: Proc): Boolean =
        tryRelocateHbUp(proc.state as HelpBoxMoveState)

    /**
     * Moves [state] to `adjDown` if non-null, sets `moveKey = DPAD_DOWN`, invokes `redirect` if
     * present, and returns `true`; returns `false` if `adjDown` is null.
     *
     * Partially ported from src/statscreen.c: TryRelocateHbDown
     * (verified in `IS-cap1` Window A `f1625` without `redirect` and Window B `f1855`/`f1885` with
     * `redirect`; unverified: `adjDown == null`).
     */
    public fun tryRelocateHbDown(state: HelpBoxMoveState): Boolean =
        tryRelocate(state, state.info?.adjDown, DPAD_DOWN)

    /**
     * Moves [proc]'s [HelpBoxMoveState] to `adjDown` (`TryRelocateHbDown`).
     *
     * Partially ported from src/statscreen.c: TryRelocateHbDown
     * (verified in `IS-cap1` Window A `f1625` without `redirect` and Window B `f1855`/`f1885` with
     * `redirect`; unverified: `adjDown == null`).
     */
    public fun tryRelocateHbDown(proc: Proc): Boolean =
        tryRelocateHbDown(proc.state as HelpBoxMoveState)

    /**
     * Moves [state] to `adjLeft` if non-null, sets `moveKey = DPAD_LEFT`, invokes `redirect` if
     * present, and returns `true`; returns `false` if `adjLeft` is null.
     *
     * Partially ported from src/statscreen.c: TryRelocateHbLeft
     * (verified in `IS-cap1` Window A `f1595`/`f1745`: `adjLeft != null` without `redirect`;
     * unverified: `adjLeft == null` and non-null `redirect`).
     */
    public fun tryRelocateHbLeft(state: HelpBoxMoveState): Boolean =
        tryRelocate(state, state.info?.adjLeft, DPAD_LEFT)

    /**
     * Moves [proc]'s [HelpBoxMoveState] to `adjLeft` (`TryRelocateHbLeft`).
     *
     * Partially ported from src/statscreen.c: TryRelocateHbLeft
     * (verified in `IS-cap1` Window A `f1595`/`f1745`: `adjLeft != null` without `redirect`;
     * unverified: `adjLeft == null` and non-null `redirect`).
     */
    public fun tryRelocateHbLeft(proc: Proc): Boolean =
        tryRelocateHbLeft(proc.state as HelpBoxMoveState)

    /**
     * Moves [state] to `adjRight` if `adjRight != null` and [Hooks.canMoveRight] returns `true`,
     * sets `moveKey = DPAD_RIGHT`, invokes `redirect` if present, and returns `true`; otherwise
     * returns `false`.
     *
     * Partially ported from src/statscreen.c: TryRelocateHbRight
     * (verified in `IS-cap1` Window A `f1655`/`f1685`: `adjRight != null` and `canMoveRight`
     * `true` without `redirect`; unverified: `adjRight == null`, `canMoveRight` `false` guard, and
     * non-null `redirect`).
     */
    public fun tryRelocateHbRight(state: HelpBoxMoveState): Boolean {
        val info = state.info ?: return false
        val next = info.adjRight ?: return false
        if (!hooks.canMoveRight(info)) return false
        return tryRelocate(state, next, DPAD_RIGHT)
    }

    /**
     * Moves [proc]'s [HelpBoxMoveState] to `adjRight` (`TryRelocateHbRight`).
     *
     * Partially ported from src/statscreen.c: TryRelocateHbRight
     * (verified in `IS-cap1` Window A `f1655`/`f1685`: `adjRight != null` and `canMoveRight`
     * `true` without `redirect`; unverified: `adjRight == null`, `canMoveRight` `false` guard, and
     * non-null `redirect`).
     */
    public fun tryRelocateHbRight(proc: Proc): Boolean =
        tryRelocateHbRight(proc.state as HelpBoxMoveState)

    private fun tryRelocate(
        state: HelpBoxMoveState,
        next: HelpBoxInfo?,
        moveKey: Int,
    ): Boolean {
        if (next == null) return false
        state.info = next
        state.moveKey = moveKey
        next.redirect?.invoke(state)
        return true
    }

    /** GBA key masks, tile factor, and cursor SFX constants for [HelpBoxMoveCtrl]. */
    public companion object {
        /** `B_BUTTON` (`include/hardware.h`). */
        public const val B_BUTTON: Int = 0x0002

        /** `DPAD_RIGHT` (`include/hardware.h`). */
        public const val DPAD_RIGHT: Int = 0x0010

        /** `DPAD_LEFT` (`include/hardware.h`). */
        public const val DPAD_LEFT: Int = 0x0020

        /** `DPAD_UP` (`include/hardware.h`). */
        public const val DPAD_UP: Int = 0x0040

        /** `DPAD_DOWN` (`include/hardware.h`). */
        public const val DPAD_DOWN: Int = 0x0080

        /** `R_BUTTON` (`include/hardware.h`). */
        public const val R_BUTTON: Int = 0x0100

        /** `SONG_SE_SYS_CURSOR_LR1` (`include/constants/songs.h`). */
        public const val SONG_SE_SYS_CURSOR_LR1: Int = 0x67

        private const val TILE_SIZE_PX = 8
    }
}
