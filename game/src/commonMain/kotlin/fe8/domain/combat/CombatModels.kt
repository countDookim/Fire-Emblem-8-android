package fe8.domain.combat

import fe8.data.CharacterDef
import fe8.data.ClassDef
import fe8.data.ItemAttribute
import fe8.data.ItemDef
import fe8.data.UnitAttribute
import fe8.data.WeaponType
import fe8.domain.Faction
import fe8.domain.GameUnit
import fe8.domain.ItemStack
import fe8.domain.UnitStateFlag
import fe8.domain.UnitStatus

/**
 * Hit-entry attribute flags matching the vanilla battle round log (`BATTLE_HIT_ATTR_*`).
 *
 * Spec: `include/bmbattle.h`.
 */
public enum class CombatHitFlag(
    /** Single-bit mask in [CombatHit.attributes]. */
    public val bit: Int,
) {
    /** Critical strike (3x damage). */
    CRIT(0),

    /** Attack missed. */
    MISS(1),

    /** Follow-up (double) attack. */
    FOLLOWUP(2),

    /** Counterattack by the defender. */
    RETALIATE(3),

    /** Brave weapon consecutive hit. */
    BRAVE(4),

    /** Devil weapon backfire onto the attacker. */
    DEVIL(5),

    /** Absorbs HP equal to damage dealt (Nosferatu/Runesword). */
    HP_DRAIN(6),

    /** Inflicts poison on hit. */
    POISON(7),

    /** Petrifies the target on hit. */
    PETRIFY(8),

    /** Halves the target's remaining HP on hit. */
    HP_HALVE(9),

    /** Attacker's weapon broke on this hit. */
    WEAPON_BROKE(10),

    /** Sniper skill: guaranteed hit. */
    SURESHOT(11),

    /** Wyvern Knight skill: ignores target defense. */
    PIERCE(12),

    /** General skill: negates all damage. */
    GREAT_SHIELD(13),

    /** Assassin skill: lethal hit. */
    SILENCER(14),

    /** Triangle Attack: guaranteed hit and critical. */
    TRIANGLE_ATTACK(15),
    ;

    /** Precomputed single-bit mask (`1 shl bit`). */
    public val mask: Int = 1 shl bit
}

/**
 * One pooled round entry inside [CombatContext.hits].
 *
 * Spec: `include/bmbattle.h` (`struct BattleHit`).
 */
public class CombatHit {
    /** Bitmask of [CombatHitFlag] values. */
    public var attributes: Int = 0

    /** True on the first entry of an attacker/defender turn. */
    public var isBegin: Boolean = false

    /** True when the combat ended during this hit (e.g. unit defeated or petrified). */
    public var isFinish: Boolean = false

    /** True when this hit defeats the combat target (`BATTLE_HIT_INFO_KILLS_TARGET`). */
    public var isKillsTarget: Boolean = false

    /** True whenever the combat target is attacking (`BATTLE_HIT_INFO_RETALIATION`). */
    public var isRetaliation: Boolean = false

    /** True on the sentinel entry marking the end of the round log (`BATTLE_HIT_INFO_END`). */
    public var isEnd: Boolean = false

    /** Net HP change dealt by this hit (positive = damage). */
    public var hpChange: Int = 0

    /** Returns true if [flag] is set on this hit. */
    public fun has(flag: CombatHitFlag): Boolean = (attributes and flag.mask) != 0

    /** Sets [flag] on this hit. */
    public fun add(flag: CombatHitFlag) {
        attributes = attributes or flag.mask
    }

    /** Clears all fields for pool reuse (**0 B/frame**). */
    public fun clear() {
        attributes = 0
        isBegin = false
        isFinish = false
        isKillsTarget = false
        isRetaliation = false
        isEnd = false
        hpChange = 0
    }
}

/**
 * Mutable, pre-allocated battle snapshot of one [GameUnit] during preview or resolution.
 *
 * Spec: `include/bmbattle.h` (`struct BattleUnit`).
 */
public class Combatant {
    /** Source unit reference (never mutated until results are committed). */
    public var sourceUnit: GameUnit? = null

    /** Character definition resolved from `GameDatabase` (may be null for dummy targets). */
    public var characterDef: CharacterDef? = null

    /** Class definition resolved from `GameDatabase` (may be null for dummy targets). */
    public var classDef: ClassDef? = null

    /** Current combat snapshot of the unit's base stats. */
    public var maxHp: Int = 0

    /** Remaining HP at the start of combat (`hpInitial`). */
    public var hpInitial: Int = 0

    /** Mutable HP tracked during round simulation. */
    public var currentHp: Int = 0

    /** Strength or Magic stat (including carried-item bonuses). */
    public var pow: Int = 0

    /** Skill stat (including carried-item bonuses). */
    public var skl: Int = 0

    /** Speed stat (including carried-item bonuses). */
    public var spd: Int = 0

    /** Defense stat (including carried-item bonuses). */
    public var def: Int = 0

    /** Resistance stat (including carried-item and barrier bonuses). */
    public var res: Int = 0

    /** Luck stat (including carried-item bonuses). */
    public var lck: Int = 0

    /** Effective constitution used for weapon weight mitigation. */
    public var con: Int = 0

    /** Level before combat. */
    public var levelPrevious: Int = 0

    /** Experience before combat. */
    public var expPrevious: Int = 0

    /** Active status ailment at combat start. */
    public var status: UnitStatus = UnitStatus.NONE

    /** Status inflicted during combat (`null` when unchanged). */
    public var statusOut: UnitStatus? = null

    /** Bitmask of unit state flags copied from [sourceUnit]. */
    public var stateMask: Int = 0

    /** Terrain ID beneath this unit. */
    public var terrainId: Int = 0

    /** Avoid bonus granted by terrain. */
    public var terrainAvoid: Int = 0

    /** Defense bonus granted by terrain. */
    public var terrainDefense: Int = 0

    /** Resistance bonus granted by terrain. */
    public var terrainResistance: Int = 0

    /** Inventory slot index of the equipped weapon (`-1` if none/special). */
    public var weaponSlot: Int = -1

    /** Active weapon stack (becomes [ItemStack.EMPTY] if out of range or unable to counter). */
    public var weapon: ItemStack = ItemStack.EMPTY

    /** Weapon stack at the start of combat (before break or range suppression). */
    public var weaponBefore: ItemStack = ItemStack.EMPTY

    /** Definition of [weapon], or `null` when unarmed/out of range. */
    public var weaponDef: ItemDef? = null

    /** Definition of [weaponBefore], or `null` when unarmed. */
    public var weaponBeforeDef: ItemDef? = null

    /** Effective weapon attribute bitmask (may drop `MAGIC_DAMAGE` at 1-range for magic swords). */
    public var weaponAttributes: Int = 0

    /** Effective weapon type (may switch to magic type at 2-range for magic swords). */
    public var weaponType: WeaponType? = null

    /** Whether this combatant can counterattack. */
    public var canCounter: Boolean = false

    /** Weapon-triangle hit bonus (negative when disadvantaged). */
    public var wTriangleHitBonus: Int = 0

    /** Weapon-triangle damage bonus (negative when disadvantaged). */
    public var wTriangleDmgBonus: Int = 0

    /** Computed attack power before target defense. */
    public var battleAttack: Int = 0

    /** Computed effective defense (Def or Res depending on opponent weapon). */
    public var battleDefense: Int = 0

    /** Computed attack speed (`spd - max(0, wt - con)`). */
    public var battleSpeed: Int = 0

    /** Computed base hit rate before target avoid. */
    public var battleHitRate: Int = 0

    /** Computed avoid rate. */
    public var battleAvoidRate: Int = 0

    /** Computed base critical rate before target dodge. */
    public var battleCritRate: Int = 0

    /** Computed critical evade (dodge) rate. */
    public var battleDodgeRate: Int = 0

    /** Final hit percentage clamped to `0..100`. */
    public var battleEffectiveHitRate: Int = 0

    /** Final critical percentage clamped to `0..100`. */
    public var battleEffectiveCritRate: Int = 0

    /** Lethality/Silencer proc percentage (`0`, `25`, or `50`). */
    public var battleSilencerRate: Int = 0

    /** True if this combatant dealt at least 1 damage during combat. */
    public var nonZeroDamage: Boolean = false

    /** True if this combatant's weapon broke during combat. */
    public var weaponBroke: Boolean = false

    /** Weapon EXP multiplier accumulated during combat. */
    public var wexpMultiplier: Int = 0

    /** Experience gained from this combat. */
    public var expGain: Int = 0

    /** Support attack bonus. */
    public var supportAttack: Int = 0

    /** Support defense bonus. */
    public var supportDefense: Int = 0

    /** Support hit bonus. */
    public var supportHit: Int = 0

    /** Support avoid bonus. */
    public var supportAvoid: Int = 0

    /** Support critical bonus. */
    public var supportCrit: Int = 0

    /** Support dodge bonus. */
    public var supportDodge: Int = 0

    /** True if [attribute] is set on this combatant's effective [weaponAttributes]. */
    public fun hasWeaponAttribute(attribute: ItemAttribute): Boolean =
        (weaponAttributes and attribute.mask) != 0

    /**
     * True if [attribute] is set on either [characterDef] or [classDef]
     * (`UNIT_CATTRIBUTES`).
     *
     * Spec: `include/bmunit.h`.
     */
    public fun hasUnitAttribute(attribute: UnitAttribute): Boolean {
        val mask = (characterDef?.attributeMask ?: 0) or (classDef?.attributeMask ?: 0)
        return (mask and attribute.mask) != 0
    }

    /** True if this combatant's [stateMask] contains [flag]. */
    public fun hasState(flag: UnitStateFlag): Boolean = (stateMask and flag.mask) != 0

    /**
     * Copies unit stats and resets all transient combat fields (**0 B/frame**).
     *
     * Applies the rescuing penalty (halved Skl/Spd before weapon bonuses) and sums class +
     * character base constitution with `conBonus`.
     *
     * Spec: `include/bmunit.h`, `src/bmunit.c`.
     */
    public fun loadFromUnit(
        unit: GameUnit,
        classDef: ClassDef?,
        characterDef: CharacterDef? = null,
        equippedBonusHp: Int = 0,
        equippedBonusPow: Int = 0,
        equippedBonusSkl: Int = 0,
        equippedBonusSpd: Int = 0,
        equippedBonusDef: Int = 0,
        equippedBonusRes: Int = 0,
        equippedBonusLck: Int = 0,
    ) {
        clear()
        sourceUnit = unit
        this.characterDef = characterDef
        this.classDef = classDef
        val rescuing = unit.hasState(UnitStateFlag.RESCUING)
        maxHp = unit.maxHp + equippedBonusHp
        hpInitial = unit.currentHp
        currentHp = unit.currentHp
        pow = unit.pow + equippedBonusPow
        skl = (if (rescuing) unit.skl / 2 else unit.skl) + equippedBonusSkl
        spd = (if (rescuing) unit.spd / 2 else unit.spd) + equippedBonusSpd
        def = unit.def + equippedBonusDef
        res = unit.res + equippedBonusRes + unit.barrierDuration
        lck = unit.lck + equippedBonusLck
        con = (classDef?.bases?.con ?: 0) + (characterDef?.bases?.con ?: 0) + unit.conBonus
        levelPrevious = unit.level
        expPrevious = unit.exp
        status = unit.status
        stateMask = unit.stateMask
    }

    /** Resets all fields so this instance can be reused with zero allocations. */
    public fun clear() {
        sourceUnit = null
        characterDef = null
        classDef = null
        maxHp = 0
        hpInitial = 0
        currentHp = 0
        pow = 0
        skl = 0
        spd = 0
        def = 0
        res = 0
        lck = 0
        con = 0
        levelPrevious = 0
        expPrevious = 0
        status = UnitStatus.NONE
        statusOut = null
        stateMask = 0
        terrainId = 0
        terrainAvoid = 0
        terrainDefense = 0
        terrainResistance = 0
        weaponSlot = -1
        weapon = ItemStack.EMPTY
        weaponBefore = ItemStack.EMPTY
        weaponDef = null
        weaponBeforeDef = null
        weaponAttributes = 0
        weaponType = null
        canCounter = false
        wTriangleHitBonus = 0
        wTriangleDmgBonus = 0
        battleAttack = 0
        battleDefense = 0
        battleSpeed = 0
        battleHitRate = 0
        battleAvoidRate = 0
        battleCritRate = 0
        battleDodgeRate = 0
        battleEffectiveHitRate = 0
        battleEffectiveCritRate = 0
        battleSilencerRate = 0
        nonZeroDamage = false
        weaponBroke = false
        wexpMultiplier = 0
        expGain = 0
        supportAttack = 0
        supportDefense = 0
        supportHit = 0
        supportAvoid = 0
        supportCrit = 0
        supportDodge = 0
    }
}

/**
 * Shared combat resolution context holding both combatants and a pre-allocated hit log.
 *
 * Spec: `include/bmbattle.h` (`struct BattleStats`, `gBattleHitArray`).
 */
public class CombatContext(
    /** Maximum number of hit entries retained in [hits]. */
    public val maxHits: Int = DEFAULT_MAX_HITS,
) {
    /** Initiating unit. */
    public val actor: Combatant = Combatant()

    /** Defending unit. */
    public val target: Combatant = Combatant()

    /** Engagement distance in tiles (1 for melee, 2+ for ranged). */
    public var range: Int = 1

    /** True during forecast simulation (does not consume RNG). */
    public var isSimulating: Boolean = false

    /**
     * True during arena battles (suppresses support bonuses unless [hasWeather], and Triangle
     * Attack).
     */
    public var isArena: Boolean = false

    /** True when chapter weather is active (re-enables support bonuses inside arena battles). */
    public var hasWeather: Boolean = false

    /** True during stat-screen / forecast UI previews (`BATTLE_CONFIG_BIT2`). */
    public var isUiPreview: Boolean = false

    /** Current chapter index used for chapter-specific rules (e.g. Ch21 Necromancer silencer). */
    public var chapterIndex: Int = -1

    /** Active turn faction used for Petrify status selection (`null` uses actor's faction). */
    public var activeFaction: Faction? = null

    /** Pre-allocated hit log pool (**0 B/frame**). */
    public val hits: Array<CombatHit> = Array(maxHits) { CombatHit() }

    /** Damage computed on the most recently resolved hit (`gBattleStats.damage`). */
    public var lastDamage: Int = 0

    /** Attacker's attack stat on the most recently resolved hit (`gBattleStats.attack`). */
    public var lastAttack: Int = 0

    /** Defender's defense stat on the most recently resolved hit (`gBattleStats.defense`). */
    public var lastDefense: Int = 0

    /** Attacker's effective hit rate on the most recently resolved hit (`gBattleStats.hitRate`). */
    public var lastHitRate: Int = 0

    /** Attacker's effective crit rate on the latest resolved hit (`gBattleStats.critRate`). */
    public var lastCritRate: Int = 0

    /** Attacker's silencer rate on the most recently resolved hit (`gBattleStats.silencerRate`). */
    public var lastSilencerRate: Int = 0

    /**
     * Number of real hit entries populated in `hits[0 until hitCount]`.
     *
     * When `hitCount < maxHits`, the terminating sentinel entry sits at `hits[hitCount]` with
     * [CombatHit.isEnd] set to `true`.
     */
    public var hitCount: Int = 0

    /** Clears populated hit entries (including the trailing sentinel) and resets [hitCount]. */
    public fun clearHits() {
        val end = (hitCount + 1).coerceAtMost(hits.size)
        for (i in 0 until end) {
            hits[i].clear()
        }
        hitCount = 0
        lastDamage = 0
        lastAttack = 0
        lastDefense = 0
        lastHitRate = 0
        lastCritRate = 0
        lastSilencerRate = 0
    }

    /** Returns the next available [CombatHit] entry, or `null` if the pool is full. */
    public fun nextHit(): CombatHit? {
        if (hitCount >= hits.size) return null
        return hits[hitCount++]
    }

    /** Constants for [CombatContext]. */
    public companion object {
        /** Vanilla `BATTLE_HIT_MAX` size. */
        public const val DEFAULT_MAX_HITS: Int = 7
    }
}

/**
 * Pre-allocated container for the seven stat increases rolled on level-up.
 *
 * Spec: `src/bmbattle.c` (`CheckBattleUnitLevelUp`).
 */
public class LevelUpGains {
    /** HP gain. */
    public var hp: Int = 0

    /** Strength/Magic gain. */
    public var pow: Int = 0

    /** Skill gain. */
    public var skl: Int = 0

    /** Speed gain. */
    public var spd: Int = 0

    /** Defense gain. */
    public var def: Int = 0

    /** Resistance gain. */
    public var res: Int = 0

    /** Luck gain. */
    public var lck: Int = 0

    /** Total number of stats that increased. */
    public val total: Int
        get() = hp + pow + skl + spd + def + res + lck

    /** Zeroes all stat gains for reuse. */
    public fun clear() {
        hp = 0
        pow = 0
        skl = 0
        spd = 0
        def = 0
        res = 0
        lck = 0
    }
}
