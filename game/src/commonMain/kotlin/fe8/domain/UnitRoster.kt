package fe8.domain

/**
 * Pre-allocated pool of all 137 [GameUnit] slots across the four factions (62 blue, 20 green,
 * 50 red, 5 purple) with O(1) ID lookup and **0 B/frame** steady-state traversal.
 *
 * Spec: `include/bmunit.h`, `src/bmunit.c` (`InitUnits`, `GetUnit`, `GetFreeUnit`,
 * `CountAvailableBlueUnits`, `CountRedUnits`, `CountGreenUnits`, `ClearTemporaryUnits`).
 */
public class UnitRoster {
    /** Pre-allocated blue player slots (`0x01..0x3E`). */
    private val blueUnits: Array<GameUnit> = Array(Faction.BLUE.capacity) { slot ->
        GameUnit(Faction.BLUE.unitIdForSlot(slot), Faction.BLUE)
    }

    /** Pre-allocated green ally NPC slots (`0x41..0x54`). */
    private val greenUnits: Array<GameUnit> = Array(Faction.GREEN.capacity) { slot ->
        GameUnit(Faction.GREEN.unitIdForSlot(slot), Faction.GREEN)
    }

    /** Pre-allocated red enemy slots (`0x81..0xB2`). */
    private val redUnits: Array<GameUnit> = Array(Faction.RED.capacity) { slot ->
        GameUnit(Faction.RED.unitIdForSlot(slot), Faction.RED)
    }

    /** Pre-allocated purple Link Arena slots (`0xC1..0xC5`). */
    private val purpleUnits: Array<GameUnit> = Array(Faction.PURPLE.capacity) { slot ->
        GameUnit(Faction.PURPLE.unitIdForSlot(slot), Faction.PURPLE)
    }

    private val byId: Array<GameUnit?> = arrayOfNulls<GameUnit>(MAX_LOOKUP_ID).also { table ->
        for (u in blueUnits) table[u.unitId] = u
        for (u in greenUnits) table[u.unitId] = u
        for (u in redUnits) table[u.unitId] = u
        for (u in purpleUnits) table[u.unitId] = u
    }

    /** Returns the [GameUnit] slot for raw [unitId] (masked to `0..255`), or `null` if invalid. */
    public fun unit(unitId: Int): GameUnit? = byId[unitId and 0xFF]

    /**
     * Returns the [GameUnit] slot at 0-based [slot] inside [faction], or `null` if out of range.
     */
    public fun unitAt(faction: Faction, slot: Int): GameUnit? {
        val pool = poolFor(faction)
        return if (slot in pool.indices) pool[slot] else null
    }

    /**
     * Returns the first empty (`!isValid`) slot in [faction], or `null` if the pool is full.
     *
     * Spec: `src/bmunit.c` (`GetFreeUnit`).
     */
    public fun allocate(faction: Faction): GameUnit? {
        val pool = poolFor(faction)
        for (i in pool.indices) {
            if (!pool[i].isValid) return pool[i]
        }
        return null
    }

    /** Clears every unit across all four factions (matching `InitUnits`). */
    public fun clearAll() {
        for (i in blueUnits.indices) blueUnits[i].clear()
        for (i in greenUnits.indices) greenUnits[i].clear()
        for (i in redUnits.indices) redUnits[i].clear()
        for (i in purpleUnits.indices) purpleUnits[i].clear()
    }

    /**
     * Marks every valid blue unit [UnitStateFlag.HIDDEN], clears blue phantoms matching
     * [isPhantom], and clears all green and red units.
     *
     * Spec: `src/bmunit.c` (`ClearTemporaryUnits`).
     */
    public fun clearTemporaryUnits(isPhantom: (GameUnit) -> Boolean = { false }) {
        for (i in blueUnits.indices) {
            val u = blueUnits[i]
            if (!u.isValid) continue
            u.addState(UnitStateFlag.HIDDEN)
            if (isPhantom(u)) u.clear()
        }
        for (i in redUnits.indices) {
            if (redUnits[i].isValid) redUnits[i].clear()
        }
        for (i in greenUnits.indices) {
            if (greenUnits[i].isValid) greenUnits[i].clear()
        }
    }

    /**
     * Iterates over every valid unit in [faction] with zero allocations when callers use
     * non-escaping lambdas.
     */
    public inline fun forEachValid(faction: Faction, action: (GameUnit) -> Unit) {
        for (slot in 0 until faction.capacity) {
            val u = unitAt(faction, slot) ?: continue
            if (u.isValid) action(u)
        }
    }

    /**
     * Iterates over every valid unit across all factions (`BLUE`, `GREEN`, `RED`, `PURPLE`).
     */
    public inline fun forEachValid(action: (GameUnit) -> Unit) {
        forEachValid(Faction.BLUE, action)
        forEachValid(Faction.GREEN, action)
        forEachValid(Faction.RED, action)
        forEachValid(Faction.PURPLE, action)
    }

    /**
     * Finds the first valid unit with [characterId] across all factions, or `null`.
     *
     * Spec: `src/bmunit.c` (`GetUnitFromCharId`).
     */
    public fun findByCharacterId(characterId: Int): GameUnit? {
        if (characterId == 0) return null
        findByCharacterId(characterId, Faction.BLUE)?.let { return it }
        findByCharacterId(characterId, Faction.GREEN)?.let { return it }
        findByCharacterId(characterId, Faction.RED)?.let { return it }
        return findByCharacterId(characterId, Faction.PURPLE)
    }

    /**
     * Finds the first valid unit with [characterId] inside [faction], or `null`.
     *
     * Spec: `src/bmunit.c` (`GetUnitFromCharIdAndFaction`).
     */
    public fun findByCharacterId(characterId: Int, faction: Faction): GameUnit? {
        if (characterId == 0) return null
        val pool = poolFor(faction)
        for (i in pool.indices) {
            val u = pool[i]
            if (u.isValid && u.characterId == characterId) return u
        }
        return null
    }

    /**
     * Counts valid blue units that are not dead, not undeployed, and not flagged `AWAY`.
     *
     * Spec: `src/bmunit.c` (`CountAvailableBlueUnits`).
     */
    public fun countAvailableBlueUnits(): Int {
        var count = 0
        for (i in blueUnits.indices) {
            if (blueUnits[i].isAvailable) count++
        }
        return count
    }

    /**
     * Counts valid units in [faction] whose [GameUnit.stateMask] contains none of [excludedMask].
     *
     * Spec: `src/bmphase.c` (`CountUnitsInState`).
     */
    public fun countInState(faction: Faction, excludedMask: Int): Int {
        val pool = poolFor(faction)
        var count = 0
        for (i in pool.indices) {
            val u = pool[i]
            if (u.isValid && (u.stateMask and excludedMask) == 0) count++
        }
        return count
    }

    /**
     * Counts valid living (`!isDead`) units in [faction].
     *
     * Spec: `src/bmunit.c` (`CountRedUnits`, `CountGreenUnits`).
     */
    public fun countLiving(faction: Faction): Int = countInState(faction, UnitStateFlag.DEAD.mask)

    /** Returns true if at least one valid living enemy unit exists in [Faction.RED]. */
    public fun areAnyEnemiesAlive(): Boolean {
        for (i in redUnits.indices) {
            val u = redUnits[i]
            if (u.isValid && !u.isDead) return true
        }
        return false
    }

    /**
     * Returns the first valid blue unit satisfying [isSupplyUnit], or `null` if none exists.
     *
     * Spec: `src/bmcontainer.c` (`GetSupplyUnit`).
     */
    public fun findSupplyUnit(isSupplyUnit: (GameUnit) -> Boolean): GameUnit? {
        for (i in blueUnits.indices) {
            val u = blueUnits[i]
            if (u.isValid && isSupplyUnit(u)) return u
        }
        return null
    }

    private fun poolFor(faction: Faction): Array<GameUnit> = when (faction) {
        Faction.BLUE -> blueUnits
        Faction.GREEN -> greenUnits
        Faction.RED -> redUnits
        Faction.PURPLE -> purpleUnits
    }

    /** Roster constants. */
    public companion object {
        /** Total pre-allocated unit slots across all four factions (137). */
        public const val TOTAL_CAPACITY: Int = 62 + 20 + 50 + 5

        /** Size of the direct unit-ID lookup array (`0..255`). */
        public const val MAX_LOOKUP_ID: Int = 0x100
    }
}
