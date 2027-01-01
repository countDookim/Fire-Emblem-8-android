package fe8.domain.map

/**
 * The battle map cursor: the tile it points at and the picture of it, which glides after the
 * tile. Map pixels are counted from the map's top left corner.
 */
public class MapCursorState {
    /** Column of the tile the cursor points at. */
    public var tileX: Int = 0

    /** Row of the tile the cursor points at. */
    public var tileY: Int = 0

    /** Column before the last cursor update; differs from [tileX] right after a move. */
    public var previousTileX: Int = 0

    /** Row before the last cursor update; differs from [tileY] right after a move. */
    public var previousTileY: Int = 0

    /** Map pixel column the cursor picture is gliding to. */
    public var targetX: Int = 0

    /** Map pixel row the cursor picture is gliding to. */
    public var targetY: Int = 0

    /** Map pixel column the cursor picture is drawn at. */
    public var pixelX: Int = 0

    /** Map pixel row the cursor picture is drawn at. */
    public var pixelY: Int = 0

    /**
     * True right after a move that made the move sound. The next update stays silent, so a held
     * direction clicks on every other tile.
     */
    public var moveSoundPlayed: Boolean = false

    /** Whether the picture is still on its way from one tile to another. */
    public val isBetweenTiles: Boolean
        get() = ((pixelX or pixelY) and (TILE_PIXELS - 1)) != 0

    /** Whether the picture is on a tile or half tile line, where its speed may change. */
    public val isHalfTileAligned: Boolean
        get() = ((pixelX or pixelY) and (TILE_PIXELS / 2 - 1)) == 0
}

/** The part of the battle map the cursor moves over. */
public interface CursorArea {
    /** Map width in tiles. */
    public val width: Int

    /** Map height in tiles. */
    public val height: Int

    /** Whether a unit's movement range is on screen. */
    public val isRangeShown: Boolean

    /**
     * Whether the shown range reaches the tile ([x], [y]), which may be one step off the map.
     * Only asked while [isRangeShown].
     */
    public fun isInRange(x: Int, y: Int): Boolean
}

/** How the cursor moves; mods replace it to change its speed or how a range holds it. */
public interface CursorPolicy {
    /** Map pixels the cursor picture travels per frame; [fast] while the player hurries it. */
    public fun glideSpeed(fast: Boolean): Int

    /**
     * Whether a step that would leave the shown movement range is refused. [isNewPress] tells a
     * fresh press from a held direction.
     */
    public fun stopsAtRangeEdge(isNewPress: Boolean): Boolean
}

/**
 * The original cursor: 4 pixels a frame, 8 when hurried, and a held direction stops at the edge
 * of the movement range until it is pressed again.
 *
 * Spec: `src/bm.c` (`HandleMapCursorInput`), `src/playerphase.c`
 * (`HandlePlayerCursorMovement`).
 */
public object VanillaCursorPolicy : CursorPolicy {
    private const val WALK_SPEED = 4
    private const val FAST_SPEED = 8

    override fun glideSpeed(fast: Boolean): Int = if (fast) FAST_SPEED else WALK_SPEED

    override fun stopsAtRangeEdge(isNewPress: Boolean): Boolean = !isNewPress
}

/**
 * Applies one frame's [intent] (null: the player asked for nothing) to the cursor. A step off the
 * map is ignored on that axis, and a selected tile off the map is ignored altogether.
 *
 * Returns true when the cursor move sound should play.
 *
 * Spec: `src/bm.c` (`HandleMapCursorInput`).
 */
public fun MapCursorState.steer(
    intent: PlayerIntent?,
    area: CursorArea,
    policy: CursorPolicy,
): Boolean {
    var x = tileX
    var y = tileY
    when (intent) {
        is PlayerIntent.StepCursor -> {
            x += intent.dx
            y += intent.dy
            if (area.isRangeShown && policy.stopsAtRangeEdge(intent.isNewPress) &&
                area.isInRange(tileX, tileY) && !area.isInRange(x, y)
            ) {
                return false
            }
        }
        is PlayerIntent.SelectTile -> {
            if (intent.x in 0 until area.width && intent.y in 0 until area.height) {
                x = intent.x
                y = intent.y
            }
        }
        is PlayerIntent.Command, null -> Unit
    }
    if (x in 0 until area.width) {
        targetX += (x - tileX) * TILE_PIXELS
        previousTileX = tileX
        tileX = x
    }
    if (y in 0 until area.height) {
        targetY += (y - tileY) * TILE_PIXELS
        previousTileY = tileY
        tileY = y
    }
    val audible = !moveSoundPlayed && (tileX != previousTileX || tileY != previousTileY)
    moveSoundPlayed = audible
    return audible
}

/**
 * Moves the cursor picture up to [speed] map pixels per axis towards its target tile.
 *
 * Spec: `src/bm.c` (`HandleMoveMapCursor`).
 */
public fun MapCursorState.glide(speed: Int) {
    pixelX = approach(pixelX, targetX, speed)
    pixelY = approach(pixelY, targetY, speed)
}

private fun approach(from: Int, to: Int, speed: Int): Int = when {
    from < to -> minOf(from + speed, to)
    from > to -> maxOf(from - speed, to)
    else -> from
}
