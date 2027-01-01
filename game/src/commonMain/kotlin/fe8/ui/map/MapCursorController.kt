package fe8.ui.map

import fe8.domain.map.CameraPolicy
import fe8.domain.map.CursorArea
import fe8.domain.map.CursorPolicy
import fe8.domain.map.MapCamera
import fe8.domain.map.MapCursorState
import fe8.domain.map.MoveRangePolicy
import fe8.domain.map.SelectionPolicy
import fe8.domain.map.VanillaCursorPolicy
import fe8.domain.map.VanillaMoveRangePolicy
import fe8.domain.map.VanillaSelectionPolicy
import fe8.domain.map.followCursor
import fe8.domain.map.glide
import fe8.domain.map.steer
import fe8.ui.UiInput

/**
 * The replaceable parts of cursor, unit selection and movement range handling. A change takes
 * effect on the next frame.
 */
public class CursorScheme {
    /** Which intents the input asks for. */
    public var controls: CursorControls = VanillaCursorControls

    /** How fast the cursor moves and how a movement range holds it. */
    public var policy: CursorPolicy = VanillaCursorPolicy

    /** Which units may be picked up, read and jumped to, and which wake under the cursor. */
    public var selection: SelectionPolicy = VanillaSelectionPolicy

    /** What a movement range shows and where a move may end. */
    public var range: MoveRangePolicy = VanillaMoveRangePolicy

    /** Which picture the cursor shows on each frame. */
    public var animation: CursorAnimation = VanillaCursorAnimation
}

/** Drives the map cursor each frame the player steers it, with the view following. */
public class MapCursorController(
    private val cursor: MapCursorState,
    private val camera: MapCamera,
    private val area: CursorArea,
    private val scheme: CursorScheme,
) {
    /**
     * Reads [input], moves the cursor and its picture, and scrolls the view after it under
     * [cameraPolicy]. Returns true when the cursor move sound should play.
     *
     * Spec: `src/playerphase.c` (`HandlePlayerCursorMovement`).
     */
    public fun update(input: UiInput, cameraPolicy: CameraPolicy): Boolean {
        val fast = scheme.controls.wantsFastCursor(input) && cursor.isHalfTileAligned
        val audible = cursor.steer(scheme.controls.read(input, fast), area, scheme.policy)
        val speed = scheme.policy.glideSpeed(fast)
        cursor.glide(speed)
        camera.followCursor(cameraPolicy, cursor.pixelX, cursor.pixelY, speed)
        return audible
    }
}
