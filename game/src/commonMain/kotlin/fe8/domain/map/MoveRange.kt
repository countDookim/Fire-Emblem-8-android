package fe8.domain.map

/** A tile a movement range might end on. */
public interface MoveTile {
    /** Whether another unit stands there. */
    public val isOccupied: Boolean

    /** Whether the movement range covers it. */
    public val isReachable: Boolean

    /** Whether the move starts there. */
    public val isStart: Boolean

    /** Whether a ballista is set up there. */
    public val holdsBallista: Boolean
}

/** What a movement range shows, where a move may end and what cuts it short; mods replace it. */
public interface MoveRangePolicy {
    /**
     * Whether [unit]'s range also marks the tiles it could strike; [canAttack] is true when it
     * carries a weapon it can use.
     */
    public fun showsAttackReach(unit: MapUnit, canAttack: Boolean): Boolean

    /** Whether [unit] may end its move on [tile]. */
    public fun canEndMoveOn(unit: MapUnit, tile: MoveTile): Boolean

    /** Whether a hidden trap on [unit]'s way stops it. */
    public fun springsTraps(unit: MapUnit): Boolean = !unit.avoidsTraps
}

/**
 * The original rules: an armed unit that has not walked yet shows its reach, and a move ends on
 * a free tile of the range. A unit in a ballista cannot drive onto another ballista.
 *
 * Spec: `src/playerphase.c` (`DisplayUnitEffectRange`, `CanMoveActiveUnitTo`).
 */
public object VanillaMoveRangePolicy : MoveRangePolicy {
    override fun showsAttackReach(unit: MapUnit, canAttack: Boolean): Boolean =
        !unit.hasMoved && canAttack

    override fun canEndMoveOn(unit: MapUnit, tile: MoveTile): Boolean = when {
        tile.isOccupied || !tile.isReachable -> false
        !unit.isInBallista || tile.isStart -> true
        else -> !tile.holdsBallista
    }
}
