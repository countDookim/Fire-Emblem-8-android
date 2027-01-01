package fe8.domain.map

/** Which unit stands on a tile of the battle map. */
public fun interface TileOccupants {
    /** Roster slot of the unit on ([x], [y]); 0 for an empty tile or one off the map. */
    public fun unitIdAt(x: Int, y: Int): Int
}

/** What a frame of the hover asks of the unit figures. */
public enum class HoverChange {
    /** Nothing. */
    NONE,

    /** Swap the unit's standing sprite for its walking figure. */
    WAKE,

    /** Put the walking figure away and show the unit's standing sprite again. */
    REST,
}

/**
 * Units coming to life under a resting cursor: after [WAKE_FRAMES] frames on a unit that the
 * selection rules pick ([SelectionPolicy.wakesUnderCursor]) it wakes, and it rests again once the
 * cursor moves off.
 *
 * Spec: `src/bmudisp.c` (`UnitSpriteHoverUpdate`, `IsUnitSpriteHoverEnabledAt`).
 */
public class UnitHover(private val tiles: TileOccupants, private val units: UnitSlots) {
    /** Frames counted towards waking since the cursor last moved. */
    public var restingFrames: Int = 0

    /** Roster slot of the unit the last [HoverChange.WAKE] or [HoverChange.REST] is about. */
    public var unitId: Int = 0
        private set

    /** Starts the count over, as when the player gets the cursor back. */
    public fun reset() {
        restingFrames = 0
    }

    /** Whether the unit on ([x], [y]), if any, is one that wakes under the cursor. */
    public fun wakesAt(x: Int, y: Int, policy: SelectionPolicy): Boolean {
        val id = tiles.unitIdAt(x, y)
        if (id == 0) return false
        val unit = units.unitAt(id) ?: return false
        return policy.wakesUnderCursor(unit)
    }

    /**
     * Counts one frame of [cursor] under [policy]. The frame the cursor leaves a tile, whatever
     * unit stood there rests, unless the count reaches [WAKE_FRAMES] on the new tile that very
     * frame.
     */
    public fun update(cursor: MapCursorState, policy: SelectionPolicy): HoverChange {
        val x = cursor.tileX
        val y = cursor.tileY
        if (wakesAt(x, y, policy) && ++restingFrames == WAKE_FRAMES) {
            unitId = tiles.unitIdAt(x, y)
            return HoverChange.WAKE
        }
        if (cursor.previousTileX == x && cursor.previousTileY == y) return HoverChange.NONE
        restingFrames = 0
        val left = tiles.unitIdAt(cursor.previousTileX, cursor.previousTileY)
        if (left == 0 || units.unitAt(left) == null) return HoverChange.NONE
        unitId = left
        return HoverChange.REST
    }

    /** Timing. */
    public companion object {
        /** Frames the cursor rests on a unit before it wakes. */
        public const val WAKE_FRAMES: Int = 5
    }
}
