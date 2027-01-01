package fe8.ui.map

import fe8.domain.map.PlayerIntent
import fe8.ui.UiAction
import fe8.ui.UiInput

/**
 * The buttons the map cursor reads in one frame, as [UiAction] masks. One instance is reused, so
 * reading input allocates nothing.
 */
public class CursorPad {
    /** Buttons held down. */
    public var held: Int = 0
        private set

    /** Buttons that went down this frame. */
    public var pressed: Int = 0
        private set

    /** [pressed], plus the held buttons on auto-repeat frames. */
    public var repeated: Int = 0
        private set

    /** Held buttons, each on every other frame: the fast cursor steps on these. */
    public var pulsed: Int = 0
        private set

    /** Replaces the frame's masks. */
    public fun set(held: Int, pressed: Int, repeated: Int, pulsed: Int) {
        this.held = held
        this.pressed = pressed
        this.repeated = repeated
        this.pulsed = pulsed
    }
}

/** Turns input into map intents; mods replace it for other control schemes, such as touch. */
public interface CursorControls {
    /** Whether the player is hurrying the cursor. */
    public fun wantsFastCursor(pad: CursorPad): Boolean

    /**
     * What the player asks for this frame, or null for nothing. [fast] is true when the cursor
     * really moves fast this frame. Called once per frame, so it should not allocate while idle.
     */
    public fun read(pad: CursorPad, fast: Boolean): PlayerIntent?
}

/**
 * The original buttons: the D-pad steps the cursor with auto-repeat, and holding B hurries it.
 * Opposite directions held together cancel the whole step.
 *
 * Spec: `src/playerphase.c` (`HandlePlayerCursorMovement`), `src/bm.c`
 * (`HandleMapCursorInput`).
 */
public object VanillaCursorControls : CursorControls {
    private val RIGHT = UiAction.RIGHT.mask
    private val LEFT = UiAction.LEFT.mask
    private val UP = UiAction.UP.mask
    private val DOWN = UiAction.DOWN.mask

    /** Every step, held and new, made once so that reading allocates nothing. */
    private val steps: Array<PlayerIntent.StepCursor> = Array(18) { i ->
        PlayerIntent.StepCursor(dx = i % 3 - 1, dy = i / 3 % 3 - 1, isNewPress = i >= 9)
    }

    override fun wantsFastCursor(pad: CursorPad): Boolean = pad.held and UiAction.CANCEL.mask != 0

    override fun read(pad: CursorPad, fast: Boolean): PlayerIntent {
        val source = if (fast) pad.pulsed else pad.repeated
        val directions = source and UiInput.DIRECTION_MASK
        var dx = axis(directions, RIGHT, LEFT)
        var dy = axis(directions, DOWN, UP)
        if (both(directions, RIGHT or LEFT) || both(directions, UP or DOWN)) {
            dx = 0
            dy = 0
        }
        val isNewPress = directions == (pad.pressed and UiInput.DIRECTION_MASK)
        return steps[(if (isNewPress) 9 else 0) + (dy + 1) * 3 + (dx + 1)]
    }

    private fun axis(held: Int, positive: Int, negative: Int): Int = when {
        held and positive != 0 -> 1
        held and negative != 0 -> -1
        else -> 0
    }

    private fun both(held: Int, pair: Int): Boolean = held and pair == pair
}
