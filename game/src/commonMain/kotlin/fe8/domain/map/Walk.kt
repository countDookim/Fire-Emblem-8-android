package fe8.domain.map

/** The orders a walking figure follows, one for each step of its walk. */
public object WalkOrder {
    /** One tile to the left. */
    public const val LEFT: Int = 0

    /** One tile to the right. */
    public const val RIGHT: Int = 1

    /** One tile down. */
    public const val DOWN: Int = 2

    /** One tile up. */
    public const val UP: Int = 3

    /** The walk ends here. */
    public const val HALT: Int = 4

    /** The walker runs into someone it did not see. */
    public const val BUMP: Int = 10
}

/** What a walker cannot see coming. */
public interface HiddenTiles {
    /** Whether a trap is hidden on the tile ([x], [y]). */
    public fun hidesTrap(x: Int, y: Int): Boolean

    /** Whether a unit out of sight stands on the tile ([x], [y]). */
    public fun hidesUnit(x: Int, y: Int): Boolean
}

/** Where the walk a unit is about to take leads. */
public interface PlannedWalk {
    /** Map column of the tile the walk ends on. */
    public var endX: Int

    /** Map row of the tile the walk ends on. */
    public var endY: Int

    /** Records that something on the way stops the unit. */
    public fun stopShort()
}

/**
 * Follows [orders] from the tile ([startX], [startY]) and records in [walk] where they lead. A
 * hidden trap stops a walker that [springsTraps] on the trap's tile; a hidden unit stops anyone
 * on the tile before it. The orders of a stopped walk are cut to match.
 *
 * Spec: `src/bmidoten.c` (`UnitApplyWorkingMovementScript`).
 */
public fun followWalk(
    orders: IntArray,
    startX: Int,
    startY: Int,
    springsTraps: Boolean,
    hidden: HiddenTiles,
    walk: PlannedWalk,
) {
    var x = startX
    var y = startY
    var step = 0
    while (true) {
        walk.endX = x
        walk.endY = y
        when (orders[step]) {
            WalkOrder.UP -> y--
            WalkOrder.DOWN -> y++
            WalkOrder.LEFT -> x--
            WalkOrder.RIGHT -> x++
        }
        if (springsTraps && hidden.hidesTrap(x, y)) {
            orders[step + 1] = WalkOrder.HALT
            walk.endX = x
            walk.endY = y
            walk.stopShort()
            return
        }
        if (hidden.hidesUnit(x, y)) {
            orders[step] = WalkOrder.BUMP
            orders[step + 1] = WalkOrder.HALT
            walk.stopShort()
            return
        }
        if (orders[step] == WalkOrder.HALT) return
        step++
    }
}

/** The units and ballistae on the map, as finishing a move places them. */
public interface UnitPlacement {
    /** Map column the unit in roster slot [slot] stands on. */
    public fun columnOf(slot: Int): Int

    /** Map row the unit in roster slot [slot] stands on. */
    public fun rowOf(slot: Int): Int

    /** The roster slot of the unit that [slot] carries, or 0. */
    public fun carriedBy(slot: Int): Int

    /** Whether the unit in [slot] is manning a ballista. */
    public fun isRidingBallista(slot: Int): Boolean

    /** Stands the unit in [slot] on the tile ([x], [y]). */
    public fun place(slot: Int, x: Int, y: Int)

    /** Sets the ballista that [slot] is manning up on the tile ([x], [y]). */
    public fun placeBallista(slot: Int, x: Int, y: Int)
}

/**
 * Brings along what the unit in [slot] takes with it once it stands on a new tile: the unit it
 * carries and the ballista it mans.
 *
 * Spec: `src/bmunit.c` (`UnitFinalizeMovement`).
 */
public fun finishMove(units: UnitPlacement, slot: Int) {
    val x = units.columnOf(slot)
    val y = units.rowOf(slot)
    val carried = units.carriedBy(slot)
    if (carried != 0) units.place(carried, x, y)
    if (units.isRidingBallista(slot)) units.placeBallista(slot, x, y)
}
