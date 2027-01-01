package fe8.ui

import gba.input.GameAction
import gba.input.InputFrame

/**
 * Semantic UI input actions mapped 1:1 to FE8's standard control buttons without exposing raw
 * hardware key registers to screens.
 *
 * Bit positions match [GameAction.bit] (0..9) for zero-allocation mask translation.
 *
 * Spec: `include/gba/io_reg.h` (`A_BUTTON`..`L_BUTTON`), `src/hardware.c` (`_UpdateKeyStatus`).
 */
public enum class UiAction(
    /** Bit position inside [UiInput] masks (`0..9`). */
    public val bit: Int,
) {
    /** Confirm / select / advance dialogue (`A`). */
    CONFIRM(0),

    /** Cancel / go back / speed up (`B`). */
    CANCEL(1),

    /** Secondary action / map toggle (`Select`). */
    SELECT(2),

    /** Pause / menu / skip (`Start`). */
    MENU(3),

    /** D-pad right. */
    RIGHT(4),

    /** D-pad left. */
    LEFT(5),

    /** D-pad up. */
    UP(6),

    /** D-pad down. */
    DOWN(7),

    /** Context help / info box (`R`). */
    INFO(8),

    /** Cycle unit / secondary toggle (`L`). */
    NEXT_UNIT(9),
    ;

    /** Bitmask representing this single action. */
    public val mask: Int get() = 1 shl bit
}

/**
 * Per-frame immutable-view semantic input snapshot consumed by [Screen.update].
 *
 * One instance is reused across frames by [UiInputTracker] so polling allocates **0 B/frame**.
 * Optional pointer fields ([pointerX], [pointerY], [pointerTapped]) allow direct-touch mods
 * without breaking deterministic button-only replays.
 *
 * Spec: `include/hardware.h` (`KeyStatusBuffer`), `src/hardware.c` (`_UpdateKeyStatus`).
 */
public class UiInput {
    /** Bitmask of [UiAction]s currently held down. */
    public var held: Int = 0
        internal set

    /** Bitmask of [UiAction]s newly pressed this frame. */
    public var pressed: Int = 0
        internal set

    /**
     * Bitmask of [UiAction]s firing this frame either from an initial press or from authentic
     * auto-repeat (delay 12 frames, interval 4 frames).
     */
    public var repeated: Int = 0
        internal set

    /** Bitmask of [UiAction]s released this frame. */
    public var released: Int = 0
        internal set

    /**
     * Bitmask of held [UiAction]s, each on every other frame: a button newly held is set, then
     * clear, then set again. The map cursor steps on these while it is hurried.
     *
     * Spec: `src/hardware.c` (`_UpdateKeyStatus`).
     */
    public var pulsed: Int = 0
        internal set

    /** Logical X coordinate (`0..239`) of a tap this frame, or `-1` when no tap occurred. */
    public var pointerX: Int = NO_POINTER
        internal set

    /** Logical Y coordinate (`0..159`) of a tap this frame, or `-1` when no tap occurred. */
    public var pointerY: Int = NO_POINTER
        internal set

    /** True when a direct pointer/touch tap fired this frame. */
    public val pointerTapped: Boolean get() = pointerX >= 0 && pointerY >= 0

    /** True if [action] is currently held down. */
    public fun isHeld(action: UiAction): Boolean = (held and action.mask) != 0

    /** True if [action] transitioned from up to down on this frame. */
    public fun isPressed(action: UiAction): Boolean = (pressed and action.mask) != 0

    /** True if [action] fired on this frame (initial press or auto-repeat tick). */
    public fun isRepeated(action: UiAction): Boolean = (repeated and action.mask) != 0

    /** True if [action] transitioned from down to up on this frame. */
    public fun isReleased(action: UiAction): Boolean = (released and action.mask) != 0

    /** True if any direction on the D-pad was pressed or repeated this frame. */
    public val hasDirectionRepeat: Boolean get() = (repeated and DIRECTION_MASK) != 0

    /**
     * Replaces the button masks with ones timed elsewhere, and drops any pointer tap. Allocates
     * nothing.
     */
    internal fun setButtons(held: Int, pressed: Int, repeated: Int, released: Int, pulsed: Int) {
        this.held = held
        this.pressed = pressed
        this.repeated = repeated
        this.released = released
        this.pulsed = pulsed
        pointerX = NO_POINTER
        pointerY = NO_POINTER
    }

    /** Clears all button masks and pointer state without allocating. */
    public fun clear() {
        held = 0
        pressed = 0
        repeated = 0
        released = 0
        pulsed = 0
        pointerX = NO_POINTER
        pointerY = NO_POINTER
    }

    /** Constants for [UiInput]. */
    public companion object {
        /** Sentinel indicating no pointer tap is active on this frame. */
        public const val NO_POINTER: Int = -1

        /** Bitmask matching the four directional actions (`RIGHT`, `LEFT`, `UP`, `DOWN`). */
        public val DIRECTION_MASK: Int =
            UiAction.RIGHT.mask or UiAction.LEFT.mask or UiAction.UP.mask or UiAction.DOWN.mask
    }
}

/**
 * Stateful, zero-allocation tracker that converts raw button bitmasks or [InputFrame] snapshots
 * into [UiInput] frames with authentic FE8 auto-repeat timing.
 *
 * Spec: `src/hardware.c` (`ResetKeyStatus`, `_UpdateKeyStatus`): initial repeat delay of
 * [DEFAULT_REPEAT_DELAY] (12) frames, then repeating every [DEFAULT_REPEAT_INTERVAL] (4) frames
 * while the same non-zero button combination remains held.
 */
public class UiInputTracker(
    /** Frames before a held button triggers its first repeat event. */
    public val repeatDelay: Int = DEFAULT_REPEAT_DELAY,
    /** Frames between subsequent repeat events while held. */
    public val repeatInterval: Int = DEFAULT_REPEAT_INTERVAL,
) {
    /** Reusable per-frame input snapshot updated in place by [update]. */
    public val current: UiInput = UiInput()

    private var prevHeld: Int = 0
    private var repeatTimer: Int = repeatDelay

    /**
     * Advances [current] from the low 10 action bits of [frame], optionally attaching a direct
     * touch tap at ([pointerX], [pointerY]).
     */
    public fun update(
        frame: InputFrame,
        pointerX: Int = UiInput.NO_POINTER,
        pointerY: Int = UiInput.NO_POINTER,
    ): UiInput = updateMask((frame.held and ACTION_MASK_LONG).toInt(), pointerX, pointerY)

    /**
     * Advances [current] from a raw 10-bit [UiAction] bitmask, optionally attaching a direct
     * touch tap at ([pointerX], [pointerY]). Allocates nothing.
     */
    public fun updateMask(
        heldMask: Int,
        pointerX: Int = UiInput.NO_POINTER,
        pointerY: Int = UiInput.NO_POINTER,
    ): UiInput {
        val cleanHeld = heldMask and ACTION_MASK
        val pressed = cleanHeld and prevHeld.inv()
        val released = prevHeld and cleanHeld.inv()

        var repeated = pressed
        if (cleanHeld != 0) {
            if (cleanHeld != prevHeld) {
                repeatTimer = repeatDelay
            } else {
                repeatTimer--
                if (repeatTimer <= 0) {
                    repeated = cleanHeld
                    repeatTimer = repeatInterval
                }
            }
        } else {
            repeatTimer = repeatDelay
        }

        prevHeld = cleanHeld
        current.held = cleanHeld
        current.pressed = pressed
        current.repeated = repeated
        current.released = released
        current.pulsed = (current.pulsed xor cleanHeld) and cleanHeld
        current.pointerX = pointerX
        current.pointerY = pointerY
        return current
    }

    /** Resets held state and repeat timer without allocating. */
    public fun reset() {
        prevHeld = 0
        repeatTimer = repeatDelay
        current.clear()
    }

    /** Default FE8 auto-repeat constants. */
    public companion object {
        /** Frames before the first repeat tick (`KeyStatusBuffer.repeatDelay`). */
        public const val DEFAULT_REPEAT_DELAY: Int = 12

        /** Frames between subsequent repeat ticks (`KeyStatusBuffer.repeatInterval`). */
        public const val DEFAULT_REPEAT_INTERVAL: Int = 4

        private const val ACTION_MASK: Int = 0x3FF
        private const val ACTION_MASK_LONG: Long = 0x3FFL
    }
}
