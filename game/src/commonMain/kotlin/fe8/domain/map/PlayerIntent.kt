package fe8.domain.map

/**
 * Something the player wants to do on the battle map, independent of the input device that asked
 * for it. Control schemes produce these; the map rules decide what they are allowed to do.
 */
public sealed interface PlayerIntent {
    /** Move the cursor by one tile, or by none when both offsets are 0. */
    public data class StepCursor(
        /** Columns to move: -1 (left), 0 or 1 (right). */
        public val dx: Int,
        /** Rows to move: -1 (up), 0 or 1 (down). */
        public val dy: Int,
        /** True when the direction was pressed this frame, false while it is only held. */
        public val isNewPress: Boolean,
    ) : PlayerIntent

    /** Send the cursor straight to a map tile, as a tap on that tile would. */
    public data class SelectTile(
        /** Map column of the tile. */
        public val x: Int,
        /** Map row of the tile. */
        public val y: Int,
    ) : PlayerIntent
}
