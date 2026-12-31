package fe8.domain.map

/**
 * The scrolling state of the battle map view: where it is, how far it may go, and the progress
 * of a tile-by-tile scroll that follows the cursor.
 */
public interface MapCamera {
    /** Map pixel shown at the left edge of the view. */
    public var cameraX: Int

    /** Map pixel shown at the top edge of the view. */
    public var cameraY: Int

    /** Largest [cameraX] that still keeps the view on the map. */
    public val cameraMaxX: Int

    /** Largest [cameraY] that still keeps the view on the map. */
    public val cameraMaxY: Int

    /** Horizontal position within a tile (0..15) of a cursor scroll still in progress. */
    public var stepScrollOffsetX: Int

    /** Vertical position within a tile (0..15) of a cursor scroll still in progress. */
    public var stepScrollOffsetY: Int

    /** Signed horizontal pixels per frame of the last cursor scroll. */
    public var stepScrollDeltaX: Int

    /** Signed vertical pixels per frame of the last cursor scroll. */
    public var stepScrollDeltaY: Int
}

/**
 * Advances the view by one frame while the player steers the cursor: scrolls [step] pixels on
 * each axis whose cursor pixel ([focusX], [focusY]) has left the margins of [policy], and
 * otherwise finishes an earlier scroll up to the next tile boundary.
 *
 * Spec: `src/bm.c` (`HandleMoveCameraWithMapCursor`).
 */
public fun MapCamera.followCursor(policy: CameraPolicy, focusX: Int, focusY: Int, step: Int) {
    var scrolled = false
    val left = policy.leadingMargin(MapAxis.HORIZONTAL)
    val right = policy.trailingMargin(MapAxis.HORIZONTAL)
    val top = policy.leadingMargin(MapAxis.VERTICAL)
    val bottom = policy.trailingMargin(MapAxis.VERTICAL)

    if (cameraX + left > focusX) {
        if (focusX - left < 0) {
            cameraX = 0
        } else {
            scrolled = true
            cameraX -= step
            stepScrollDeltaX = -step
            stepScrollOffsetX = cameraX and (TILE_PIXELS - 1)
        }
    }
    if (cameraX + right < focusX) {
        if (focusX - right > cameraMaxX) {
            cameraX = cameraMaxX
        } else {
            scrolled = true
            cameraX += step
            stepScrollDeltaX = step
            stepScrollOffsetX = cameraX and (TILE_PIXELS - 1)
        }
    }
    if (cameraY + top > focusY) {
        if (focusY - top < 0) {
            cameraY = 0
        } else {
            scrolled = true
            cameraY -= step
            stepScrollDeltaY = -step
            stepScrollOffsetY = cameraY and (TILE_PIXELS - 1)
        }
    }
    if (cameraY + bottom < focusY) {
        if (focusY - bottom > cameraMaxY) {
            cameraY = cameraMaxY
        } else {
            scrolled = true
            cameraY += step
            stepScrollDeltaY = step
            stepScrollOffsetY = cameraY and (TILE_PIXELS - 1)
        }
    }
    if (scrolled) return
    if (stepScrollOffsetX != 0) {
        stepScrollOffsetX = (stepScrollOffsetX + stepScrollDeltaX) and (TILE_PIXELS - 1)
        cameraX += stepScrollDeltaX
    }
    if (stepScrollOffsetY != 0) {
        stepScrollOffsetY = (stepScrollOffsetY + stepScrollDeltaY) and (TILE_PIXELS - 1)
        cameraY += stepScrollDeltaY
    }
}
