package fe8.domain.map

/** Edge length of one square map tile in map pixels. */
public const val TILE_PIXELS: Int = 16

/** A scroll axis of the battle map view. */
public enum class MapAxis(
    /** How many map pixels the vanilla view shows along this axis. */
    public val viewPixels: Int,
) {
    /** Left to right across the map. */
    HORIZONTAL(240),

    /** Top to bottom across the map. */
    VERTICAL(160),
}

/**
 * How the battle map camera tracks what the player should be looking at. A "camera" value is the
 * map pixel shown at the left or top edge of the view along one [MapAxis].
 *
 * A mod changes the feel by implementing this interface: the two margins alone reshape the
 * dead zone used by every tracking behavior, and each other member can be overridden on its own.
 * Implementations must not allocate, because they run every frame while the map scrolls.
 * Implement the interface directly: an object delegating to [VanillaCameraPolicy] with `by`
 * would keep using the vanilla margins inside the delegated [follow].
 *
 * Spec: `src/bm.c` (`GetCameraAdjustedX`, `GetCameraCenteredX`, `StoreAdjustedCameraPositions`,
 * `CamMove_OnInit`).
 */
public interface CameraPolicy {
    /** A focus closer than this to the camera edge scrolls the view back towards the origin. */
    public fun leadingMargin(axis: MapAxis): Int

    /** A focus farther than this from the camera edge scrolls the view away from the origin. */
    public fun trailingMargin(axis: MapAxis): Int

    /**
     * The camera that keeps map pixel [focus] inside the margins with the least scrolling from
     * [camera], limited to `0..cameraMax`. Returns [camera] unchanged when [focus] already fits.
     */
    public fun follow(axis: MapAxis, camera: Int, focus: Int, cameraMax: Int): Int {
        var result = camera
        val leading = leadingMargin(axis)
        val trailing = trailingMargin(axis)
        if (camera + leading > focus) result = (focus - leading).coerceAtLeast(0)
        if (camera + trailing < focus) {
            result = if (focus - trailing > cameraMax) cameraMax else focus - trailing
        }
        return result
    }

    /**
     * The camera that puts map pixel [focus] in the middle of the view, limited to
     * `0..cameraMax` and rounded down to a whole tile. Used when a map is first shown.
     */
    public fun center(axis: MapAxis, focus: Int, cameraMax: Int): Int {
        var result = focus - axis.viewPixels / 2
        if (result < 0) result = 0
        if (result > cameraMax) result = cameraMax
        return result and (TILE_PIXELS - 1).inv()
    }

    /**
     * The first visible tile of a scripted shot of [tile] on a map [mapTiles] long. Vanilla
     * keeps 7 tiles before the subject horizontally and 5 vertically; its far-edge clamp tests
     * only the tiles after the subject, so maps narrower than the view yield a negative result.
     */
    public fun frameTile(axis: MapAxis, tile: Int, mapTiles: Int): Int {
        val horizontal = axis == MapAxis.HORIZONTAL
        val before = if (horizontal) 7 else 5
        val after = if (horizontal) 8 else 4
        val span = axis.viewPixels / TILE_PIXELS
        var first = tile - before
        if (first < 0) first = 0
        if (first + after > mapTiles - 1) first = mapTiles - span
        return first
    }

    /**
     * Pixels covered by step [index] (1 and up) of a scripted camera glide, counted from the
     * arrival end, so small early values make the camera slow down as it arrives. Vanilla
     * ramps 1, 1, 2, 2 and so on up to 8. Values are limited to `0..127`, and the whole glide
     * has to fit in [CameraGlide.MAX_STEPS] steps.
     */
    public fun glideStep(index: Int): Int = minOf(index + 1, 16) / 2
}

/** The unmodded FE8 camera: scrolls within 3 tiles of a side and 2 of the top or bottom. */
public object VanillaCameraPolicy : CameraPolicy {
    override fun leadingMargin(axis: MapAxis): Int =
        if (axis == MapAxis.HORIZONTAL) 3 * TILE_PIXELS else 2 * TILE_PIXELS

    override fun trailingMargin(axis: MapAxis): Int =
        if (axis == MapAxis.HORIZONTAL) 11 * TILE_PIXELS else 7 * TILE_PIXELS
}
