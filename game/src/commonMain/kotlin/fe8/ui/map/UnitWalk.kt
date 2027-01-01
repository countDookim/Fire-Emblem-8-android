package fe8.ui.map

import fe8.domain.map.HiddenTiles
import fe8.domain.map.PlannedWalk
import fe8.domain.map.UnitPlacement
import fe8.domain.map.UnitSlots
import fe8.domain.map.finishMove
import fe8.domain.map.followWalk

/** The unit that walks, and the action its walk opens. */
public interface WalkingUnit : PlannedWalk {
    /** The unit's roster slot. */
    public val slot: Int

    /** Whether the unit has done anything with its action besides walking. */
    public val hasTakenAction: Boolean

    /** Whether something on the way stopped the walk. */
    public val isStoppedShort: Boolean

    /** Counts the walk's squares against the unit's movement. */
    public fun spendMovement()
}

/** The battle map around a walking unit. */
public interface WalkScene {
    /** The orders that walk the path arrow, or null when there is no arrow. */
    public fun pathOrders(): IntArray?

    /** Sets the walking figure off. */
    public fun startWalking(orders: IntArray)

    /** Whether the walking figure has yet to arrive. */
    public val isWalking: Boolean

    /** Starts the scripted event of arriving where the unit now stands, if any. */
    public fun startArrivalEvent()

    /** Opens the menu of what the unit can do from where it stands. */
    public fun openUnitMenu()
}

/**
 * A unit walking to the tile chosen for it: the player's picked-up unit, or one the computer
 * moves.
 *
 * Spec: `src/playerphase.c` (`PlayerPhase_DisplayUnitMovement`,
 * `PlayerPhase_WaitForUnitMovement`, `PlayerPhase_ApplyUnitMovement`).
 */
public class UnitWalk(
    private val scheme: CursorScheme,
    private val units: UnitSlots,
    private val placement: UnitPlacement,
    private val walker: WalkingUnit,
    private val hidden: HiddenTiles,
    private val scene: WalkScene,
) {
    /** Whether the unit has yet to arrive. */
    public val isWalking: Boolean get() = scene.isWalking

    /** Finds where [orders] take the unit, cutting them short at whatever it cannot see. */
    public fun plan(orders: IntArray) {
        val slot = walker.slot
        val unit = units.unitAt(slot)
        followWalk(
            orders, placement.columnOf(slot), placement.rowOf(slot),
            unit == null || scheme.range.springsTraps(unit), hidden, walker,
        )
    }

    /** Sets the unit off along the path arrow. */
    public fun start() {
        val orders = scene.pathOrders() ?: return
        plan(orders)
        scene.startWalking(orders)
    }

    /**
     * Ends the walk: stands the unit on its destination, starts the arrival's event and, unless
     * the unit was stopped on the way, opens its menu.
     */
    public fun arrive() {
        val slot = walker.slot
        placement.place(slot, walker.endX, walker.endY)
        finishMove(placement, slot)
        val hasMoved = units.unitAt(slot)?.hasMoved == true
        if (!hasMoved && !walker.hasTakenAction) walker.spendMovement()
        scene.startArrivalEvent()
        if (!walker.isStoppedShort) scene.openUnitMenu()
    }
}
