package fe8.domain

/**
 * Top-level live game state container aggregating the unit roster, party campaign state, supply
 * convoy, battle-map runtime state, and currently active unit selection.
 *
 * Pre-allocated once per session so gameplay ticks, trades, combat, and screens run at
 * **0 B/frame** with zero EWRAM offset leakage.
 */
public class GameSession(
    /** Pre-allocated pool of all 137 unit slots across all four factions. */
    public val roster: UnitRoster = UnitRoster(),
    /** Persistent campaign, chapter, gold, ranking, and options state. */
    public val party: PartyState = PartyState(),
    /** Shared 100-slot supply convoy storage. */
    public val convoy: Convoy = Convoy(),
    /** Transient map-screen camera, cursor, lock, and per-move action state. */
    public val mapState: BattleMapState = BattleMapState(),
) {
    /** Roster unit ID of the currently acting unit (`0` when none is selected). */
    public var activeUnitId: Int = 0

    /** Starting tile X coordinate of the active unit's current move. */
    public var activeMoveOriginX: Int = 0

    /** Starting tile Y coordinate of the active unit's current move. */
    public var activeMoveOriginY: Int = 0

    /** Returns the currently active [GameUnit], or `null` if [activeUnitId] is `0` or invalid. */
    public fun activeUnit(): GameUnit? {
        if (activeUnitId == 0) return null
        val u = roster.unit(activeUnitId) ?: return null
        return if (u.isValid) u else null
    }

    /** Selects [unit] as active and records its current tile position as the move origin. */
    public fun beginActiveUnit(unit: GameUnit) {
        activeUnitId = unit.unitId
        activeMoveOriginX = unit.x
        activeMoveOriginY = unit.y
    }

    /** Clears the active unit selection and resets its recorded move origin. */
    public fun clearActiveUnit() {
        activeUnitId = 0
        activeMoveOriginX = 0
        activeMoveOriginY = 0
    }

    /**
     * Convenience wrapper checking whether the convoy is accessible for the current chapter state.
     *
     * Spec: `src/bmcontainer.c` (`HasConvoyAccess`).
     */
    public fun hasConvoyAccess(
        isOnWorldMap: Boolean = false,
        nextUnclearedChapter: Int = -1,
    ): Boolean = Convoy.hasAccess(
        chapterIndex = party.chapterIndex,
        isOnWorldMap = isOnWorldMap,
        nextUnclearedChapter = nextUnclearedChapter,
    )

    /** Resets all session models to a clean empty state without allocating. */
    public fun reset() {
        roster.clearAll()
        party.clear()
        convoy.clear()
        mapState.clearAll()
        clearActiveUnit()
    }
}
