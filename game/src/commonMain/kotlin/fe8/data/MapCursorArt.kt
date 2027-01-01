package fe8.data

/**
 * One 8x8 corner bracket of the map cursor, [x] and [y] pixels from the top left corner of the
 * tile it frames.
 */
public data class CursorCorner(
    /** Pixels right of the tile's left edge; negative reaches outside the tile. */
    public val x: Int,
    /** Pixels below the tile's top edge; negative reaches outside the tile. */
    public val y: Int,
    /** Whether the bracket is mirrored left to right. */
    public val flipX: Boolean = false,
    /** Whether the bracket is mirrored top to bottom. */
    public val flipY: Boolean = false,
)

/** One picture of the map cursor, drawn corner by corner in list order. */
public class CursorPicture(
    /** The brackets that make up the picture. */
    public val corners: List<CursorCorner>,
)

/**
 * The map cursor's pictures.
 *
 * Spec: `src/bm.c` (`PutMapCursor`).
 */
public class MapCursorArt(
    /** The frames the cursor pulses through, in order. */
    public val pulse: List<CursorPicture>,
    /** The wide, still picture shown over a unit that comes to life under the cursor. */
    public val overUnit: CursorPicture,
) {
    init {
        require(pulse.isNotEmpty()) { "the cursor needs at least one pulse frame" }
    }
}
