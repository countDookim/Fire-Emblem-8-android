package fe8.domain.map

import fe8.domain.Faction
import fe8.domain.UnitStatus

/** A unit on the battle map, as the rules for picking one up see it. */
public interface MapUnit {
    /** The army the unit fights for. */
    public val faction: Faction

    /** Whether the unit has used up its turn. */
    public val hasActed: Boolean

    /** Whether the unit has already walked this turn. */
    public val hasMoved: Boolean

    /** Whether the unit is off the field: dead, hidden or away. */
    public val isAbsent: Boolean

    /** The unit's timed status. */
    public val status: UnitStatus

    /** Whether units of this kind ever take orders. */
    public val isCommandable: Boolean

    /** Whether the unit is a monster still in its egg. */
    public val isEgg: Boolean

    /** Whether the battle preparations let the player move this unit. */
    public val canBeRepositioned: Boolean

    /** Whether the unit is manning a ballista. */
    public val isInBallista: Boolean

    /** Whether the unit passes over hidden traps: a thief, a flyer or an assassin. */
    public val avoidsTraps: Boolean
}

/** What picking a map tile amounts to. */
public enum class Selection {
    /** Nothing stands there. */
    EMPTY,

    /** A unit of the acting army that can do nothing more. */
    SPENT,

    /** A unit the player can give orders to. */
    COMMAND,

    /** A unit whose range can be looked at only. */
    OBSERVE,

    /** A unit the battle preparations keep in place. */
    LOCKED,
}

/** Which units the player may pick up, read and jump to; mods replace it. */
public interface SelectionPolicy {
    /**
     * What confirming on [unit] (null: an empty tile) does while [phase] is acting,
     * [isPreparing] during the battle preparations.
     */
    public fun selectionOf(unit: MapUnit?, phase: Faction, isPreparing: Boolean): Selection

    /** Whether [unit]'s stats may be opened. */
    public fun canShowStats(unit: MapUnit): Boolean

    /** Whether the next-unit button may stop on [unit], one of the player's. */
    public fun canCycleTo(unit: MapUnit): Boolean

    /** Whether [unit] comes to life under a cursor that rests on it. */
    public fun wakesUnderCursor(unit: MapUnit): Boolean
}

/**
 * The original rules: only the acting army takes orders, and sleeping or berserk units can only
 * be looked at.
 *
 * Spec: `src/playerphase.c` (`GetPlayerSelectKind`, `CanShowUnitStatScreen`, `TrySetCursorOn`),
 * `src/bmudisp.c` (`IsUnitSpriteHoverEnabledAt`).
 */
public object VanillaSelectionPolicy : SelectionPolicy {
    override fun selectionOf(unit: MapUnit?, phase: Faction, isPreparing: Boolean): Selection {
        if (unit == null) return Selection.EMPTY
        if (isPreparing && !unit.canBeRepositioned) return Selection.LOCKED
        val side = if (isPreparing) Faction.BLUE else phase
        return when {
            unit.faction != side -> Selection.OBSERVE
            unit.hasActed || !unit.isCommandable -> Selection.SPENT
            isOutOfControl(unit) -> Selection.OBSERVE
            else -> Selection.COMMAND
        }
    }

    override fun canShowStats(unit: MapUnit): Boolean = !unit.isEgg

    override fun canCycleTo(unit: MapUnit): Boolean =
        !unit.isAbsent && !unit.hasActed && !isOutOfControl(unit)

    override fun wakesUnderCursor(unit: MapUnit): Boolean =
        unit.faction == Faction.BLUE && !unit.hasActed && !isOutOfControl(unit)

    private fun isOutOfControl(unit: MapUnit): Boolean =
        unit.status == UnitStatus.SLEEP || unit.status == UnitStatus.BERSERK
}

/** Looks units up by their roster slot. */
public fun interface UnitSlots {
    /**
     * The unit in slot [unitId], or null for an empty slot. The result may be reused: it is only
     * good until the next call.
     */
    public fun unitAt(unitId: Int): MapUnit?
}

/**
 * The slot the next-unit button jumps to, given the slot under the cursor (0: no unit): the next
 * player unit in roster order that [policy] accepts, wrapping around. From any other unit or an
 * empty tile the search starts at the first slot. Returns 0 when there is none.
 *
 * Spec: `src/playerphase.c` (`TrySwitchViewedUnit`).
 */
public fun nextUnitToView(unitAtCursor: Int, units: UnitSlots, policy: SelectionPolicy): Int {
    val isPlayerUnit = unitAtCursor and Faction.ID_MASK == Faction.BLUE.baseId
    val start = (if (isPlayerUnit) unitAtCursor else 0) + 1
    for (id in start until Faction.BLUE.endUnitIdExclusive) {
        val unit = units.unitAt(id)
        if (unit != null && policy.canCycleTo(unit)) return id
    }
    for (id in Faction.BLUE.firstUnitId..start) {
        val unit = units.unitAt(id)
        if (unit != null && policy.canCycleTo(unit)) return id
    }
    return 0
}
