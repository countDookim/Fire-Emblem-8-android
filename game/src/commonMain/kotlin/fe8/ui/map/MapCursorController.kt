package fe8.ui.map

import fe8.domain.map.CameraPolicy
import fe8.domain.map.CursorArea
import fe8.domain.map.CursorPolicy
import fe8.domain.map.MapCamera
import fe8.domain.map.MapCursorState
import fe8.domain.map.VanillaCursorPolicy
import fe8.domain.map.apply
import fe8.domain.map.followCursor
import fe8.domain.map.glide

/** The replaceable parts of cursor handling. A change takes effect on the next frame. */
public class CursorScheme {
    /** Which intents the input asks for. */
    public var controls: CursorControls = VanillaCursorControls

    /** How fast the cursor moves and how a movement range holds it. */
    public var policy: CursorPolicy = VanillaCursorPolicy
}

/** Drives the map cursor each frame the player steers it, with the view following. */
public class MapCursorController(
    private val cursor: MapCursorState,
    private val camera: MapCamera,
    private val area: CursorArea,
    private val scheme: CursorScheme,
) {
    /**
     * Reads [pad], moves the cursor and its picture, and scrolls the view after it under
     * [cameraPolicy]. Returns true when the cursor move sound should play.
     *
     * Spec: `src/playerphase.c` (`HandlePlayerCursorMovement`).
     */
    public fun update(pad: CursorPad, cameraPolicy: CameraPolicy): Boolean {
        val fast = scheme.controls.wantsFastCursor(pad) && cursor.isHalfTileAligned
        val audible = cursor.apply(scheme.controls.read(pad, fast), area, scheme.policy)
        val speed = scheme.policy.glideSpeed(fast)
        cursor.glide(speed)
        camera.followCursor(cameraPolicy, cursor.pixelX, cursor.pixelY, speed)
        return audible
    }
}
