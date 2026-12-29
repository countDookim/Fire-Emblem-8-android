package fe8.domain

import fe8.data.WeaponType

/**
 * Pure Kotlin mutable state for one active or rostered unit.
 *
 * Pre-allocated inside [UnitRoster] so every turn, combat update, trade, and movement executes
 * with **0 B/frame** steady-state allocations and zero raw EWRAM offsets.
 *
 * Note: non-blue leader character IDs are stored in the dedicated [leaderCharId] property instead
 * of aliasing the last support slot.
 *
 * Spec: `include/bmunit.h`, `src/bmunit.c`.
 */
public class GameUnit(
    /** Immutable roster slot ID (`faction.baseId + 1 + slot`). */
    public val unitId: Int,
    /** Immutable faction owning this roster slot. */
    public val faction: Faction,
) {
    /** Character definition ID (1-based; `0` means this slot is empty/unused). */
    public var characterId: Int = 0

    /** Class definition ID (1-based; `0` when unset). */
    public var classId: Int = 0

    /** Current level (1..20, or 1..10 for trainee/special classes). */
    public var level: Int = 0

    /** Current experience (0..99, or `EXP_DISABLED` = 255). */
    public var exp: Int = 0

    /** AI runtime flags (`AI_UNIT_FLAG_*`). */
    public var aiFlags: Int = 0

    /** Bitmask of [UnitStateFlag] values. */
    public var stateMask: Int = 0

    /** Map column coordinate in tiles. */
    public var x: Int = 0

    /** Map row coordinate in tiles. */
    public var y: Int = 0

    /** Maximum HP before equipped-weapon bonuses. */
    public var maxHp: Int = 0

    /** Current remaining HP. */
    public var currentHp: Int = 0

    /** Strength or Magic stat before equipped-weapon bonuses. */
    public var pow: Int = 0

    /** Skill stat before equipped-weapon bonuses. */
    public var skl: Int = 0

    /** Speed stat before equipped-weapon bonuses. */
    public var spd: Int = 0

    /** Defense stat before equipped-weapon bonuses. */
    public var def: Int = 0

    /** Resistance stat before equipped-weapon and barrier bonuses. */
    public var res: Int = 0

    /** Luck stat before equipped-weapon bonuses. */
    public var lck: Int = 0

    /** Permanent constitution bonus (`ITEM_BOOSTER_CON`). */
    public var conBonus: Int = 0

    /** Permanent movement bonus (Boots). */
    public var movBonus: Int = 0

    /** Unit ID of the rescuer or rescued partner (`0` if none). */
    public var rescueUnitId: Int = 0

    /** Index of the ballista trap currently occupied (`0` if none). */
    public var ballistaIndex: Int = 0

    /** Unit's fixed-capacity item inventory (5 slots in vanilla). */
    public val inventory: Inventory = Inventory()

    /** Weapon experience values indexed by [WeaponType.index] (0..7). */
    public val weaponRanks: IntArray = IntArray(WeaponType.RANK_SLOT_COUNT)

    /** Active timed status effect. */
    public var status: UnitStatus = UnitStatus.NONE

    /** Remaining turns for [status] (0 when [UnitStatus.NONE]). */
    public var statusDuration: Int = 0

    /** Remaining torch fog-vision bonus turns/tiles. */
    public var torchDuration: Int = 0

    /** Remaining barrier resistance bonus turns/points. */
    public var barrierDuration: Int = 0

    /** Support points for each support partner slot (0..6). */
    public val supports: IntArray = IntArray(SUPPORT_SLOT_COUNT)

    /** Bitmask of support unlock flags. */
    public var supportBits: Int = 0

    /** Leader character ID for green/red/purple squad units (`0` for blue units). */
    public var leaderCharId: Int = 0

    /** AI behavior configuration bitmask. */
    public var aiConfig: Int = 0

    /** Primary AI script index. */
    public var aiPrimary: Int = 0

    /** Program counter inside the primary AI script. */
    public var aiPrimaryPc: Int = 0

    /** Secondary AI script index. */
    public var aiSecondary: Int = 0

    /** Program counter inside the secondary AI script. */
    public var aiSecondaryPc: Int = 0

    /** General-purpose AI turn/wait counter. */
    public var aiCounter: Int = 0

    /** True when this slot holds a character (`characterId != 0`). */
    public val isValid: Boolean get() = characterId != 0

    /**
     * Arena opponent tier (`0..7`), stored in bits 17..19 of [stateMask] (`UNIT_ARENA_LEVEL`).
     *
     * Spec: `include/bmunit.h:501`.
     */
    public var arenaLevel: Int
        get() = (stateMask ushr UnitStateFlag.ARENA_LEVEL_SHIFT) and
            UnitStateFlag.ARENA_LEVEL_VALUE_MASK
        set(value) {
            require(value in 0..UnitStateFlag.ARENA_LEVEL_VALUE_MASK) {
                "Arena level out of range: $value (0..${UnitStateFlag.ARENA_LEVEL_VALUE_MASK})"
            }
            stateMask = (stateMask and UnitStateFlag.ARENA_LEVEL_MASK.inv()) or
                (value shl UnitStateFlag.ARENA_LEVEL_SHIFT)
        }

    /** True when [UnitStateFlag.DEAD] is set. */
    public val isDead: Boolean get() = hasState(UnitStateFlag.DEAD)

    /** True when [UnitStateFlag.HIDDEN] is set. */
    public val isHidden: Boolean get() = hasState(UnitStateFlag.HIDDEN)

    /** True when [UnitStateFlag.NOT_DEPLOYED] is set. */
    public val isNotDeployed: Boolean get() = hasState(UnitStateFlag.NOT_DEPLOYED)

    /** True when [UnitStateFlag.HAS_MOVED] is set. */
    public val hasMoved: Boolean get() = hasState(UnitStateFlag.HAS_MOVED)

    /** True when [UnitStateFlag.RESCUING] is set. */
    public val isRescuing: Boolean get() = hasState(UnitStateFlag.RESCUING)

    /** True when [UnitStateFlag.RESCUED] is set. */
    public val isRescued: Boolean get() = hasState(UnitStateFlag.RESCUED)

    /** True when [UnitStateFlag.IN_BALLISTA] is set. */
    public val isInBallista: Boolean get() = hasState(UnitStateFlag.IN_BALLISTA)

    /** True when [UnitStateFlag.DROP_ITEM] is set. */
    public val dropsItem: Boolean get() = hasState(UnitStateFlag.DROP_ITEM)

    /**
     * True when this unit is valid and none of [UnitStateFlag.UNAVAILABLE_MASK]
     * (`DEAD`, `NOT_DEPLOYED`, `AWAY`) are set.
     */
    public val isAvailable: Boolean
        get() = isValid && (stateMask and UnitStateFlag.UNAVAILABLE_MASK) == 0

    /** Returns true if [flag] is set in [stateMask]. */
    public fun hasState(flag: UnitStateFlag): Boolean = (stateMask and flag.mask) != 0

    /** Sets [flag] in [stateMask]. */
    public fun addState(flag: UnitStateFlag) {
        stateMask = stateMask or flag.mask
    }

    /** Clears [flag] from [stateMask]. */
    public fun removeState(flag: UnitStateFlag) {
        stateMask = stateMask and flag.mask.inv()
    }

    /** Updates this unit's map tile position. */
    public fun setPosition(x: Int, y: Int) {
        this.x = x
        this.y = y
    }

    /**
     * Sets [currentHp], clamped above by [effectiveMaxHp] (pass weapon-boosted `GetUnitMaxHp`
     * when available).
     *
     * Spec: `src/bmunit.c:331` (`SetUnitHp`).
     */
    public fun setHp(value: Int, effectiveMaxHp: Int = maxHp) {
        currentHp = if (value > effectiveMaxHp) effectiveMaxHp else value
    }

    /**
     * Adds [amount] to [currentHp], clamped to `0..effectiveMaxHp` (pass weapon-boosted
     * `GetUnitMaxHp` when available).
     *
     * Spec: `src/bmunit.c:339` (`AddUnitHp`).
     */
    public fun addHp(amount: Int, effectiveMaxHp: Int = maxHp) {
        val next = currentHp + amount
        currentHp = when {
            next > effectiveMaxHp -> effectiveMaxHp
            next < 0 -> 0
            else -> next
        }
    }

    /**
     * Applies [newStatus] with FE8's default duration (`0` for [UnitStatus.NONE],
     * [UnitStatus.DEFAULT_DURATION] = 5 otherwise).
     *
     * Spec: `src/bmunit.c` (`SetUnitStatus`).
     */
    public fun applyStatus(newStatus: UnitStatus) {
        if (newStatus == UnitStatus.NONE) {
            status = UnitStatus.NONE
            statusDuration = 0
        } else {
            status = newStatus
            statusDuration = UnitStatus.DEFAULT_DURATION
        }
    }

    /** Sets [newStatus] and an explicit turn [duration]. */
    public fun applyStatus(newStatus: UnitStatus, duration: Int) {
        status = newStatus
        statusDuration = duration
    }

    /**
     * Computes this unit's fog-of-war sight range.
     *
     * Spec: `src/bmunit.c` (`GetUnitFogViewRange`).
     */
    public fun fogViewRange(chapterVisionRange: Int, isThief: Boolean): Int {
        var range = chapterVisionRange
        if (isThief) range += THIEF_FOG_BONUS
        return range + torchDuration
    }

    /**
     * Updates this unit's own state/validity on defeat: permanent non-phantom player units are
     * marked `DEAD | HIDDEN` so they remain in the roster; all other units (and phantoms) are
     * cleared completely.
     *
     * Note: reciprocal support clearing (`InitUnitsupports`) for defeated non-phantom `BLUE`
     * units requires roster access and must be performed by the support/roster layer.
     *
     * Spec: `src/bmunit.c:958` (`UnitKill`), `src/bmreliance.c:161` (`InitUnitsupports`).
     */
    public fun removeFromPlay(isPhantom: Boolean = false) {
        if (faction == Faction.BLUE && !isPhantom) {
            stateMask = stateMask or UnitStateFlag.DEAD.mask or UnitStateFlag.HIDDEN.mask
        } else {
            clear()
        }
    }

    /** Zeroes every mutable field while keeping immutable [unitId] and [faction]. */
    public fun clear() {
        characterId = 0
        classId = 0
        level = 0
        exp = 0
        aiFlags = 0
        stateMask = 0
        x = 0
        y = 0
        maxHp = 0
        currentHp = 0
        pow = 0
        skl = 0
        spd = 0
        def = 0
        res = 0
        lck = 0
        conBonus = 0
        movBonus = 0
        rescueUnitId = 0
        ballistaIndex = 0
        inventory.clear()
        weaponRanks.fill(0)
        status = UnitStatus.NONE
        statusDuration = 0
        torchDuration = 0
        barrierDuration = 0
        supports.fill(0)
        supportBits = 0
        leaderCharId = 0
        aiConfig = 0
        aiPrimary = 0
        aiPrimaryPc = 0
        aiSecondary = 0
        aiSecondaryPc = 0
        aiCounter = 0
    }

    /**
     * Copies all mutable gameplay fields from [other] into this slot while preserving this slot's
     * immutable [unitId] and [faction].
     *
     * Spec: `src/bmunit.c` (`CopyUnit`).
     */
    public fun copyFrom(other: GameUnit) {
        characterId = other.characterId
        classId = other.classId
        level = other.level
        exp = other.exp
        aiFlags = other.aiFlags
        stateMask = other.stateMask
        x = other.x
        y = other.y
        maxHp = other.maxHp
        currentHp = other.currentHp
        pow = other.pow
        skl = other.skl
        spd = other.spd
        def = other.def
        res = other.res
        lck = other.lck
        conBonus = other.conBonus
        movBonus = other.movBonus
        rescueUnitId = other.rescueUnitId
        ballistaIndex = other.ballistaIndex
        inventory.copyFrom(other.inventory)
        other.weaponRanks.copyInto(weaponRanks)
        status = other.status
        statusDuration = other.statusDuration
        torchDuration = other.torchDuration
        barrierDuration = other.barrierDuration
        other.supports.copyInto(supports)
        supportBits = other.supportBits
        leaderCharId = other.leaderCharId
        aiConfig = other.aiConfig
        aiPrimary = other.aiPrimary
        aiPrimaryPc = other.aiPrimaryPc
        aiSecondary = other.aiSecondary
        aiSecondaryPc = other.aiSecondaryPc
        aiCounter = other.aiCounter
    }

    /** Shared unit constants. */
    public companion object {
        /** Number of support experience slots per unit (`UNIT_SUPPORT_MAX_COUNT`). */
        public const val SUPPORT_SLOT_COUNT: Int = 7

        /** Sentinel stored in [exp] when a unit cannot gain experience (`UNIT_EXP_DISABLED`). */
        public const val EXP_DISABLED: Int = 0xFF

        /** Extra fog-of-war sight tiles granted to units with the thief attribute. */
        public const val THIEF_FOG_BONUS: Int = 5
    }
}
