package fe8.ui.map

import fe8.domain.map.PlayerIntent
import fe8.ui.UiAction
import fe8.ui.UiInput

/** Turns input into map intents; mods replace it for other control schemes, such as touch. */
public interface CursorControls {
    /** Whether the player is hurrying the cursor. */
    public fun wantsFastCursor(input: UiInput): Boolean

    /**
     * What the player asks for this frame, or null for nothing. [fast] is true when the cursor
     * really moves fast this frame. Called once per frame, so it should not allocate while idle.
     */
    public fun read(input: UiInput, fast: Boolean): PlayerIntent?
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

    override fun wantsFastCursor(input: UiInput): Boolean = input.held and UiAction.CANCEL.mask != 0

    override fun read(input: UiInput, fast: Boolean): PlayerIntent {
        val source = if (fast) input.pulsed else input.repeated
        val directions = source and UiInput.DIRECTION_MASK
        var dx = axis(directions, RIGHT, LEFT)
        var dy = axis(directions, DOWN, UP)
        if (both(directions, RIGHT or LEFT) || both(directions, UP or DOWN)) {
            dx = 0
            dy = 0
        }
        val isNewPress = directions == (input.pressed and UiInput.DIRECTION_MASK)
        return steps[(if (isNewPress) 9 else 0) + (dy + 1) * 3 + (dx + 1)]
    }

    private fun axis(held: Int, positive: Int, negative: Int): Int = when {
        held and positive != 0 -> 1
        held and negative != 0 -> -1
        else -> 0
    }

    private fun both(held: Int, pair: Int): Boolean = held and pair == pair
}
