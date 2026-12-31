package fe8.domain.combat

import fe8.data.CharacterDef
import fe8.data.ClassDef
import fe8.data.GameDatabase
import fe8.data.ItemAttribute
import fe8.data.UnitAttribute
import fe8.data.WeaponEffect
import fe8.data.WeaponRank
import fe8.data.WeaponType
import fe8.domain.Faction
import fe8.domain.GameUnit
import fe8.domain.ItemStack
import fe8.domain.UnitStateFlag
import fe8.domain.UnitStatus
import kotlin.math.abs

/**
 * Minimal RNG abstraction used by [CombatResolver] and [ExpAndGrowthRules] so combat rules remain
 * decoupled from legacy `fe8.game.*` globals and stay trivially testable.
 *
 * Spec: `src/rng.c` (`Roll1RN`, `Roll2RN`).
 */
public interface CombatRng {
    /** Rolls a 1-RN check returning `true` when `nextRn100 < threshold`. */
    public fun roll1Rn(threshold: Int): Boolean

    /** Rolls a 2-RN check returning `true` when `(rn1 + rn2) / 2 < threshold`. */
    public fun roll2Rn(threshold: Int): Boolean

    /** Rolls a 1-RN critical-hit check (defaults to [roll1Rn]). */
    public fun rollCrit1Rn(threshold: Int): Boolean = roll1Rn(threshold)

    /** Rolls a 1-RN class/weapon skill check (defaults to [roll1Rn]). */
    public fun rollSkill1Rn(threshold: Int): Boolean = roll1Rn(threshold)

    /** Returns the next raw RN value in `0..99`. */
    public fun nextRn100(): Int
}

/**
 * Optional strategy determining whether the opening melee strike triggers a Triangle Attack.
 *
 * Spec: `src/bmbattle.c` (`BattleCheckTriangleAttack`).
 */
public fun interface TriangleAttackChecker {
    /** Returns `true` when two eligible allies flank [defender] for [attacker]'s strike. */
    public fun isTriangleAttack(
        attacker: Combatant,
        defender: Combatant,
        ctx: CombatContext,
    ): Boolean
}

/**
 * Moddable strategy defining all core FE8 combat formulas.
 *
 * Custom mods can wrap or replace [VanillaBattleFormula] without touching combat resolution or UI.
 *
 * Spec: `src/bmbattle.c`.
 */
public interface BattleFormula {
    /** Computes [attacker]'s weapon-triangle bonuses against [defender]. */
    public fun computeWeaponTriangle(
        attacker: Combatant,
        defender: Combatant,
        db: GameDatabase,
    )

    /** Computes [attacker]'s base and effective stats against [defender]. */
    public fun computeUnitStats(
        attacker: Combatant,
        defender: Combatant,
        db: GameDatabase,
        ctx: CombatContext,
    )

    /** Computes final hit, crit, silencer, and special-weapon adjustments. */
    public fun computeEffectiveStats(
        attacker: Combatant,
        defender: Combatant,
        db: GameDatabase,
    )

    /**
     * Returns `true` if either combatant qualifies for a follow-up (double) attack.
     *
     * Spec: `src/bmbattle.c` (`BattleGetFollowUpOrder`).
     */
    public fun canFollowUp(actor: Combatant, target: Combatant): Boolean

    /** Returns `true` if [actor] strikes first in the follow-up round. */
    public fun actorFollowsUp(actor: Combatant, target: Combatant): Boolean
}

/**
 * Optional moddable hook invoked during combat stat calculation and hit resolution.
 *
 * Defaults are zero-overhead no-ops matching vanilla FE8.
 */
public interface SkillHook {
    /** Called after vanilla [BattleFormula.computeEffectiveStats] for both combatants. */
    public fun onAfterEffectiveStats(ctx: CombatContext) {}

    /** Called after a non-miss hit computes raw [damage], returning the adjusted damage. */
    public fun modifyDamage(
        attacker: Combatant,
        defender: Combatant,
        hit: CombatHit,
        damage: Int,
    ): Int = damage

    /** No-op default implementation. */
    public companion object {
        /** Shared vanilla no-op hook. */
        public val NONE: SkillHook = object : SkillHook {}
    }
}

/**
 * Vanilla Fire Emblem 8 combat formulas verified against `src/bmbattle.c`.
 *
 * Resolves special weapon IDs once at construction via [GameDatabase] so zero ROM IDs or magic
 * numbers appear in the rules layer.
 */
public class VanillaBattleFormula(
    db: GameDatabase,
) : BattleFormula {
    private val windswordId: Int = db.itemByName("SWORD_WINDSWORD")?.index ?: -1
    private val lightbrandId: Int = db.itemByName("SWORD_LIGHTBRAND")?.index ?: -1
    private val runeswordId: Int = db.itemByName("SWORD_RUNESWORD")?.index ?: -1
    private val monsterStoneId: Int = db.itemByName("MONSTER_STONE")?.index ?: -1
    private val bishopId: Int = db.classByName("BISHOP")?.classId ?: -1
    private val bishopFId: Int = db.classByName("BISHOP_F")?.classId ?: -1

    private val sacredEffectiveIds: IntArray = intArrayOf(
        db.itemByName("SWORD_AUDHULMA")?.index ?: -1,
        db.itemByName("LANCE_VIDOFNIR")?.index ?: -1,
        db.itemByName("AXE_GARM")?.index ?: -1,
        db.itemByName("BOW_NIDHOGG")?.index ?: -1,
        db.itemByName("ANIMA_EXCALIBUR")?.index ?: -1,
        db.itemByName("LIGHT_IVALDI")?.index ?: -1,
        db.itemByName("SWORD_SIEGLINDE")?.index ?: -1,
        db.itemByName("LANCE_SIEGMUND")?.index ?: -1,
    )

    override fun computeWeaponTriangle(
        attacker: Combatant,
        defender: Combatant,
        db: GameDatabase,
    ) {
        val atkType = attacker.weaponType
        val defType = defender.weaponType
        if (atkType == null || defType == null) {
            attacker.wTriangleHitBonus = 0
            attacker.wTriangleDmgBonus = 0
            defender.wTriangleHitBonus = 0
            defender.wTriangleDmgBonus = 0
            return
        }

        var hitBonus = db.weaponTriangle.hitBonus(atkType, defType)
        var dmgBonus = db.weaponTriangle.damageBonus(atkType, defType)

        val atkReverses = attacker.hasWeaponAttribute(ItemAttribute.REVERSE_TRIANGLE)
        val defReverses = defender.hasWeaponAttribute(ItemAttribute.REVERSE_TRIANGLE)
        if (atkReverses xor defReverses) {
            hitBonus = -hitBonus * 2
            dmgBonus = -dmgBonus * 2
        }

        attacker.wTriangleHitBonus = hitBonus
        attacker.wTriangleDmgBonus = dmgBonus
        defender.wTriangleHitBonus = -hitBonus
        defender.wTriangleDmgBonus = -dmgBonus
    }

    override fun computeUnitStats(
        attacker: Combatant,
        defender: Combatant,
        db: GameDatabase,
        ctx: CombatContext,
    ) {
        computeDefense(attacker, defender)
        computeAttack(attacker, defender, db)
        computeSpeed(attacker)
        computeHitRate(attacker)
        computeAvoidRate(attacker)
        computeCritRate(attacker)
        computeDodgeRate(attacker)
        if (!ctx.isArena || ctx.hasWeather) {
            attacker.battleAttack += attacker.supportAttack
            attacker.battleDefense += attacker.supportDefense
            attacker.battleHitRate += attacker.supportHit
            attacker.battleAvoidRate += attacker.supportAvoid
            attacker.battleCritRate += attacker.supportCrit
            attacker.battleDodgeRate += attacker.supportDodge
        }
        computeWeaponRankBonuses(attacker)
        computeStatusBonuses(attacker)
    }

    override fun computeEffectiveStats(
        attacker: Combatant,
        defender: Combatant,
        db: GameDatabase,
    ) {
        // Effective Hit (clamped 0..100).
        attacker.battleEffectiveHitRate =
            (attacker.battleHitRate - defender.battleAvoidRate).coerceIn(0, 100)

        // Effective Crit (clamped >= 0, zeroed by monster stone or negate-crit items).
        var effCrit = attacker.battleCritRate - defender.battleDodgeRate
        val weaponId = attacker.weapon.itemId
        if (weaponId == monsterStoneId || effCrit < 0) {
            effCrit = 0
        }
        val defUnit = defender.sourceUnit
        if (defUnit != null) {
            for (i in 0 until defUnit.inventory.capacity) {
                val item = defUnit.inventory[i]
                if (item.isNotEmpty) {
                    val def = db.item(item.itemId)
                    if (def != null && def.negatesCrit) {
                        effCrit = 0
                        break
                    }
                }
            }
        }
        attacker.battleEffectiveCritRate = effCrit

        // Silencer / Lethality rate (uses combined UNIT_CATTRIBUTES).
        attacker.battleSilencerRate = if (!attacker.hasUnitAttribute(UnitAttribute.ASSASSIN)) {
            0
        } else {
            when {
                defender.hasUnitAttribute(UnitAttribute.NEGATE_LETHALITY) -> 0
                defender.hasUnitAttribute(UnitAttribute.BOSS) -> 25
                else -> 50
            }
        }

        // Special weapon stats (magic swords, HP-halve, defense-negate, petrify target).
        if (attacker.hasWeaponAttribute(ItemAttribute.MAGIC_DAMAGE)) {
            if (weaponId == lightbrandId || weaponId == runeswordId || weaponId == windswordId) {
                attacker.battleAttack -= attacker.pow / 2
                attacker.battleCritRate = 0
                attacker.battleEffectiveCritRate = 0
            }
        } else {
            val wDefBefore = attacker.weaponBeforeDef
            if (wDefBefore != null && wDefBefore.weaponEffect == WeaponEffect.HP_HALVE) {
                attacker.battleAttack = maxOf(1, (defender.currentHp + 1) shr 1)
                defender.battleDefense = 0
                attacker.battleCritRate = 0
                attacker.battleEffectiveCritRate = 0
            }
            if (attacker.hasWeaponAttribute(ItemAttribute.NEGATE_DEFENSE)) {
                defender.battleDefense = 0
            }
            if (defender.status == UnitStatus.PETRIFY ||
                defender.status == UnitStatus.PETRIFY_ALT
            ) {
                attacker.battleEffectiveHitRate = 100
                attacker.battleEffectiveCritRate =
                    (attacker.battleEffectiveCritRate + 30).coerceAtMost(100)
            }
        }
    }

    override fun canFollowUp(actor: Combatant, target: Combatant): Boolean {
        if (target.battleSpeed > MAX_TARGET_SPEED_FOR_FOLLOWUP) return false
        if (abs(actor.battleSpeed - target.battleSpeed) < FOLLOWUP_SPEED_THRESHOLD) return false
        val followAttacker = if (actor.battleSpeed > target.battleSpeed) actor else target
        val wDefBefore = followAttacker.weaponBeforeDef
        if (wDefBefore != null && wDefBefore.weaponEffect == WeaponEffect.HP_HALVE) return false
        if (followAttacker.weapon.itemId == monsterStoneId) return false
        return true
    }

    override fun actorFollowsUp(actor: Combatant, target: Combatant): Boolean =
        actor.battleSpeed > target.battleSpeed

    private fun computeDefense(attacker: Combatant, defender: Combatant) {
        val defWeapon = defender.weaponDef
        val defTargetsRes = defWeapon != null && (
            defWeapon.hasAttribute(ItemAttribute.MAGIC_DAMAGE) ||
                defWeapon.hasAttribute(ItemAttribute.MAGIC)
            )
        attacker.battleDefense = if (defTargetsRes) {
            attacker.terrainResistance + attacker.res
        } else {
            attacker.terrainDefense + attacker.def
        }
    }

    private fun computeAttack(attacker: Combatant, defender: Combatant, db: GameDatabase) {
        val wDef = attacker.weaponDef
        val baseMight = (wDef?.might ?: 0) + attacker.wTriangleDmgBonus
        var attack = baseMight

        val atkClass = attacker.classDef
        val defClass = defender.classDef
        if (atkClass != null && defClass != null &&
            (atkClass.classId == bishopId || atkClass.classId == bishopFId) &&
            db.isMonsterClass(defClass.classId)
        ) {
            attack = baseMight * 3
        }

        if (wDef != null && defClass != null && wDef.isEffectiveAgainst(defClass.classId)) {
            val negated = wDef.effectivenessKind.negatedByFlyingShield &&
                defenderHasFlyingShield(defender, db)
            if (!negated) {
                attack = baseMight * if (isSacredEffective(wDef.index)) 2 else 3
            }
        }

        attacker.battleAttack = if (wDef != null && wDef.index == monsterStoneId) {
            0
        } else {
            attack + attacker.pow
        }
    }

    private fun computeSpeed(attacker: Combatant) {
        val wt = attacker.weaponBeforeDef?.weight ?: 0
        val effWt = (wt - attacker.con).coerceAtLeast(0)
        attacker.battleSpeed = (attacker.spd - effWt).coerceAtLeast(0)
    }

    private fun computeHitRate(attacker: Combatant) {
        val hit = attacker.weaponDef?.hit ?: 0
        attacker.battleHitRate =
            (attacker.skl * 2) + hit + (attacker.lck / 2) + attacker.wTriangleHitBonus
    }

    private fun computeAvoidRate(attacker: Combatant) {
        attacker.battleAvoidRate =
            ((attacker.battleSpeed * 2) + attacker.terrainAvoid + attacker.lck).coerceAtLeast(0)
    }

    private fun computeCritRate(attacker: Combatant) {
        var crit = (attacker.weaponDef?.crit ?: 0) + (attacker.skl / 2)
        if (attacker.hasUnitAttribute(UnitAttribute.CRIT_BONUS)) {
            crit += 15
        }
        attacker.battleCritRate = crit
    }

    private fun computeDodgeRate(attacker: Combatant) {
        attacker.battleDodgeRate = attacker.lck
    }

    private fun computeWeaponRankBonuses(attacker: Combatant) {
        if (attacker.weapon.isEmpty) return
        val unit = attacker.sourceUnit ?: return
        val wType = attacker.weaponDef?.weaponType ?: return
        if (wType.index in 0 until WeaponType.RANK_SLOT_COUNT &&
            unit.weaponRanks[wType.index] >= WeaponRank.S.requiredExp
        ) {
            attacker.battleHitRate += 5
            attacker.battleCritRate += 5
        }
    }

    private fun computeStatusBonuses(attacker: Combatant) {
        when (attacker.status) {
            UnitStatus.ATTACK -> attacker.battleAttack += 10
            UnitStatus.DEFENSE -> attacker.battleDefense += 10
            UnitStatus.CRIT -> attacker.battleCritRate += 10
            UnitStatus.AVOID -> attacker.battleAvoidRate += 10
            else -> {}
        }
    }

    private fun isSacredEffective(itemId: Int): Boolean {
        for (id in sacredEffectiveIds) {
            if (id == itemId && id >= 0) return true
        }
        return false
    }

    private fun defenderHasFlyingShield(defender: Combatant, db: GameDatabase): Boolean {
        val unit = defender.sourceUnit ?: return false
        for (i in 0 until unit.inventory.capacity) {
            val item = unit.inventory[i]
            if (item.isNotEmpty) {
                val def = db.item(item.itemId)
                if (def != null && def.negatesFlyingEffectiveness) return true
            }
        }
        return false
    }

    /** Vanilla combat constants from `src/bmbattle.c`. */
    public companion object {
        /** Speed advantage required to perform a follow-up attack. */
        public const val FOLLOWUP_SPEED_THRESHOLD: Int = 4

        /** Target speed ceiling above which follow-ups are suppressed (vanilla quirk). */
        public const val MAX_TARGET_SPEED_FOR_FOLLOWUP: Int = 250
    }
}

/**
 * Moddable experience and level-up growth rules.
 *
 * Spec: `src/bmbattle.c` (`GetStatIncrease`, `CheckBattleUnitLevelUp`, `GetUnitExpLevel`).
 */
public interface ExpAndGrowthRules {
    /** Computes the stat gain for a single [growthPercent] using [rng]. */
    public fun computeStatIncrease(growthPercent: Int, rng: CombatRng): Int

    /**
     * Rolls all 7 stat gains into [outGains] in vanilla order (`hp, pow, skl, spd, def, res, lck`),
     * retrying up to twice without growth boost on a zero-gain roll, then clamping to vanilla caps.
     */
    public fun rollLevelUp(
        unit: GameUnit,
        character: CharacterDef,
        classDef: ClassDef,
        rng: CombatRng,
        outGains: LevelUpGains,
    )

    /**
     * True iff [unit] may earn combat experience (`CanBattleUnitGainLevels`).
     */
    public fun canGainLevels(unit: GameUnit, isLinkArena: Boolean): Boolean

    /**
     * Returns the battle EXP earned by [actor] against [target] (`GetBattleUnitExpGain`).
     */
    public fun computeBattleExpGain(
        actor: Combatant,
        target: Combatant,
        ctx: CombatContext,
        db: GameDatabase,
        isLinkArena: Boolean = false,
        chapterModeIndex: Int = 0,
        silencerTriggered: Boolean = false,
    ): Int
}

/**
 * Vanilla FE8 growth and combat EXP rules verified against `src/bmbattle.c` and
 * `include/bmunit.h`.
 */
public object VanillaExpAndGrowthRules : ExpAndGrowthRules {
    /** Bonus percentage added to every growth rate when `ITEM_METISSTOME` boost is active. */
    public const val GROWTH_BOOST_BONUS: Int = 5

    /** Vanilla max HP cap for non-enemy units (`UNIT_MHP_MAX`). */
    public const val UNIT_MHP_MAX_DEFAULT: Int = 60

    /** Vanilla max HP cap for enemy units (`UNIT_MHP_MAX` when `FACTION_RED`). */
    public const val UNIT_MHP_MAX_ENEMY: Int = 120

    /** Vanilla Luck stat cap (`UNIT_LCK_MAX`). */
    public const val UNIT_LCK_MAX: Int = 30

    /** Sentinel EXP value indicating a unit can no longer gain EXP (`UNIT_EXP_DISABLED`). */
    public const val UNIT_EXP_DISABLED: Int = 0xFF

    /** Maximum retry attempts when all 7 initial level-up rolls return 0. */
    public const val ZERO_GAIN_REROLL_ATTEMPTS: Int = 2

    /** Easy/tutorial chapter mode ID (`chapterModeIndex == 1`). */
    public const val CHAPTER_MODE_TUTORIAL: Int = 1

    override fun canGainLevels(unit: GameUnit, isLinkArena: Boolean): Boolean {
        if (isLinkArena) return true
        if (unit.exp == UNIT_EXP_DISABLED) return false
        return unit.faction == Faction.BLUE
    }

    /**
     * Returns [unit]'s effective level for round EXP (`level + 20` if promoted).
     *
     * Spec: `src/bmbattle.c` (`GetUnitExpLevel`).
     */
    public fun expLevel(unit: Combatant): Int {
        val level = unit.sourceUnit?.level ?: unit.levelPrevious
        return if (unit.hasUnitAttribute(UnitAttribute.PROMOTED)) level + 20 else level
    }

    /**
     * Returns EXP granted for participating in combat against [target].
     *
     * Spec: `src/bmbattle.c` (`GetUnitRoundExp`).
     */
    public fun roundExp(actor: Combatant, target: Combatant): Int {
        val actorClass = actor.classDef ?: return 0
        val relPow = actorClass.relativePower
        if (relPow == 0) return 0
        val expLevel = (31 - (expLevel(actor) - expLevel(target))).coerceAtLeast(0)
        return expLevel / relPow
    }

    /**
     * Returns [unit]'s power level used in kill EXP calculations.
     *
     * Spec: `src/bmbattle.c` (`GetUnitPowerLevel`).
     */
    public fun powerLevel(unit: Combatant, db: GameDatabase): Int {
        val classDef = unit.classDef ?: return 0
        val level = unit.sourceUnit?.level ?: unit.levelPrevious
        var result = level * classDef.relativePower
        val promoId = classDef.promotionClassId
        if (unit.hasUnitAttribute(UnitAttribute.PROMOTED) && promoId != 0) {
            val promoDef = db.characterClass(promoId)
            if (promoDef != null) {
                result += 20 * promoDef.relativePower
            }
        }
        return result
    }

    /**
     * Returns flat kill EXP bonus granted by defeating [target] (Thief/Boss/Entombed).
     *
     * Spec: `src/bmbattle.c` (`GetUnitClassKillExpBonus`).
     */
    public fun classKillExpBonus(target: Combatant, db: GameDatabase): Int {
        var result = 0
        if (target.hasUnitAttribute(UnitAttribute.THIEF)) result += 20
        if (target.hasUnitAttribute(UnitAttribute.BOSS)) result += 40
        val entombedId = db.classByName("ENTOUMBED")?.classId ?: -1
        if (target.classDef?.classId == entombedId) result += 40
        return result
    }

    /**
     * Returns the EXP multiplier for [actor] (`2` when an Assassin lands a Silencer, else `1`).
     *
     * Spec: `src/bmbattle.c` (`GetUnitExpMultiplier`).
     */
    public fun expMultiplier(actor: Combatant, silencerTriggered: Boolean): Int {
        if (!actor.hasUnitAttribute(UnitAttribute.ASSASSIN)) return 1
        return if (silencerTriggered) 2 else 1
    }

    /**
     * Returns kill EXP bonus earned by [actor] when [target] is defeated (`0` if target survives).
     *
     * Spec: `src/bmbattle.c` (`GetUnitKillExpBonus`).
     */
    public fun killExpBonus(
        actor: Combatant,
        target: Combatant,
        db: GameDatabase,
        isLinkArena: Boolean = false,
        chapterModeIndex: Int = 0,
        silencerTriggered: Boolean = false,
    ): Int {
        if (target.currentHp != 0) return 0
        val targetPower = powerLevel(target, db)
        val actorPower = powerLevel(actor, db)
        var result = 20
        result += if (isLinkArena || chapterModeIndex != CHAPTER_MODE_TUTORIAL) {
            targetPower - actorPower
        } else if (targetPower <= actorPower) {
            targetPower - actorPower / 2
        } else {
            targetPower - actorPower
        }
        result += classKillExpBonus(target, db)
        result *= expMultiplier(actor, silencerTriggered)
        return result.coerceAtLeast(0)
    }

    /**
     * Applies class-specific EXP overrides (`CLASS_GORGONEGG`, `CLASS_GORGONEGG2`,
     * `CLASS_DEMON_KING`, `CLASS_PHANTOM`).
     *
     * Spec: `src/bmbattle.c` (`ModifyUnitSpecialExp`).
     */
    public fun modifySpecialExp(
        actor: Combatant,
        target: Combatant,
        exp: Int,
        db: GameDatabase,
    ): Int {
        var result = exp
        val targetClassId = target.classDef?.classId ?: -1
        val gorgonEggId = db.classByName("GORGONEGG")?.classId ?: -1
        val gorgonEgg2Id = db.classByName("GORGONEGG2")?.classId ?: -1
        val demonKingId = db.classByName("DEMON_KING")?.classId ?: -1
        val phantomId = db.classByName("PHANTOM")?.classId ?: -1
        if (targetClassId == gorgonEggId || targetClassId == gorgonEgg2Id) {
            result = if (target.currentHp == 0) 50 else 0
        }
        if (targetClassId == demonKingId && target.currentHp == 0) {
            result = 0
        }
        if (actor.classDef?.classId == phantomId) {
            result = 0
        }
        return result
    }

    override fun computeBattleExpGain(
        actor: Combatant,
        target: Combatant,
        ctx: CombatContext,
        db: GameDatabase,
        isLinkArena: Boolean,
        chapterModeIndex: Int,
        silencerTriggered: Boolean,
    ): Int {
        val unit = actor.sourceUnit ?: return 0
        if (!canGainLevels(unit, isLinkArena) ||
            actor.currentHp == 0 ||
            target.hasUnitAttribute(UnitAttribute.NEGATE_LETHALITY)
        ) {
            return 0
        }
        if (!actor.nonZeroDamage) return 1
        val raw = roundExp(actor, target) + killExpBonus(
            actor = actor,
            target = target,
            db = db,
            isLinkArena = isLinkArena,
            chapterModeIndex = chapterModeIndex,
            silencerTriggered = silencerTriggered,
        )
        return modifySpecialExp(actor, target, raw.coerceIn(1, 100), db)
    }

    override fun computeStatIncrease(growthPercent: Int, rng: CombatRng): Int {
        var result = 0
        var remaining = growthPercent
        while (remaining > 100) {
            result++
            remaining -= 100
        }
        if (rng.roll1Rn(remaining)) {
            result++
        }
        return result
    }

    override fun rollLevelUp(
        unit: GameUnit,
        character: CharacterDef,
        classDef: ClassDef,
        rng: CombatRng,
        outGains: LevelUpGains,
    ) {
        outGains.clear()
        val boost = if (unit.hasState(UnitStateFlag.GROWTH_BOOST)) GROWTH_BOOST_BONUS else 0
        val growths = character.growths
        val caps = classDef.caps

        // Always roll all 7 stats first so RNG draws stay exact even when a stat is capped.
        outGains.hp = computeStatIncrease(growths.hp + boost, rng)
        outGains.pow = computeStatIncrease(growths.pow + boost, rng)
        outGains.skl = computeStatIncrease(growths.skl + boost, rng)
        outGains.spd = computeStatIncrease(growths.spd + boost, rng)
        outGains.def = computeStatIncrease(growths.def + boost, rng)
        outGains.res = computeStatIncrease(growths.res + boost, rng)
        outGains.lck = computeStatIncrease(growths.lck + boost, rng)

        // Vanilla zero-gain reroll: up to 2 passes without growthBoost, breaking on first > 0.
        if (outGains.total == 0) {
            for (attempt in 0 until ZERO_GAIN_REROLL_ATTEMPTS) {
                outGains.hp = computeStatIncrease(growths.hp, rng)
                if (outGains.hp != 0) break
                outGains.pow = computeStatIncrease(growths.pow, rng)
                if (outGains.pow != 0) break
                outGains.skl = computeStatIncrease(growths.skl, rng)
                if (outGains.skl != 0) break
                outGains.spd = computeStatIncrease(growths.spd, rng)
                if (outGains.spd != 0) break
                outGains.def = computeStatIncrease(growths.def, rng)
                if (outGains.def != 0) break
                outGains.res = computeStatIncrease(growths.res, rng)
                if (outGains.res != 0) break
                outGains.lck = computeStatIncrease(growths.lck, rng)
                if (outGains.lck != 0) break
            }
        }

        // Clamp after rolling (CheckBattleUnitStatCaps).
        val hpCap = if (unit.faction == Faction.RED) UNIT_MHP_MAX_ENEMY else UNIT_MHP_MAX_DEFAULT
        outGains.hp = clampGain(unit.maxHp, hpCap, outGains.hp)
        outGains.pow = clampGain(unit.pow, caps.pow, outGains.pow)
        outGains.skl = clampGain(unit.skl, caps.skl, outGains.skl)
        outGains.spd = clampGain(unit.spd, caps.spd, outGains.spd)
        outGains.def = clampGain(unit.def, caps.def, outGains.def)
        outGains.res = clampGain(unit.res, caps.res, outGains.res)
        outGains.lck = clampGain(unit.lck, UNIT_LCK_MAX, outGains.lck)
    }

    private fun clampGain(current: Int, cap: Int, gain: Int): Int =
        if (current + gain > cap) (cap - current).coerceAtLeast(0) else gain
}

/**
 * Resolves a complete battle preview or round log using modern [GameDatabase], [GameUnit],
 * [BattleFormula], and [SkillHook] abstractions (**0 B/frame** steady state).
 *
 * Spec: `src/bmbattle.c` (`BattleGenerate`, `BattleUnwind`, `BattleGenerateRoundHits`).
 */
public class CombatResolver(
    /** Loaded game definitions database. */
    public val db: GameDatabase,
    /** Moddable battle formula implementation (defaults to [VanillaBattleFormula]). */
    public val formula: BattleFormula = VanillaBattleFormula(db),
    /** Optional moddable skill hook (defaults to [SkillHook.NONE]). */
    public val skillHook: SkillHook = SkillHook.NONE,
    /** Optional Triangle Attack adjacency checker (defaults to disabled). */
    public val triangleAttackChecker: TriangleAttackChecker? = null,
) {
    private val windswordId: Int = db.itemByName("SWORD_WINDSWORD")?.index ?: -1
    private val lightbrandId: Int = db.itemByName("SWORD_LIGHTBRAND")?.index ?: -1
    private val runeswordId: Int = db.itemByName("SWORD_RUNESWORD")?.index ?: -1
    private val monsterStoneId: Int = db.itemByName("MONSTER_STONE")?.index ?: -1
    private val ballistaRegularId: Int = db.itemByName("BALLISTA_REGULAR")?.index ?: -1
    private val ballistaLongId: Int = db.itemByName("BALLISTA_LONG")?.index ?: -1
    private val ballistaKillerId: Int = db.itemByName("BALLISTA_KILLER")?.index ?: -1
    private val sniperId: Int = db.classByName("SNIPER")?.classId ?: -1
    private val sniperFId: Int = db.classByName("SNIPER_F")?.classId ?: -1
    private val wyvernKnightId: Int = db.classByName("WYVERN_KNIGHT")?.classId ?: -1
    private val wyvernKnightFId: Int = db.classByName("WYVERN_KNIGHT_F")?.classId ?: -1
    private val generalId: Int = db.classByName("GENERAL")?.classId ?: -1
    private val generalFId: Int = db.classByName("GENERAL_F")?.classId ?: -1
    private val gorgonEggId: Int = db.classByName("GORGONEGG")?.classId ?: -1
    private val gorgonEgg2Id: Int = db.classByName("GORGONEGG2")?.classId ?: -1
    private val demonKingId: Int = db.classByName("DEMON_KING")?.classId ?: -1
    private val necromancerId: Int = db.classByName("NECROMANCER")?.classId ?: -1

    /**
     * Populates [ctx] for an engagement between [actorUnit] and [targetUnit] at [range].
     *
     * Computes weapon setup, counter eligibility, weapon triangle, unit stats, effective stats,
     * and (when [unwind] is true) generates the round hit sequence into [ctx.hits].
     */
    public fun resolve(
        ctx: CombatContext,
        actorUnit: GameUnit,
        targetUnit: GameUnit,
        range: Int,
        actorWeaponSlot: Int = firstEquippedWeaponSlot(actorUnit),
        targetWeaponSlot: Int = firstEquippedWeaponSlot(targetUnit),
        actorTerrainId: Int = 0,
        targetTerrainId: Int = 0,
        rng: CombatRng,
        simulate: Boolean = false,
        unwind: Boolean = true,
    ) {
        ctx.range = range
        ctx.isSimulating = simulate
        ctx.clearHits()

        loadCombatant(ctx.actor, actorUnit, actorWeaponSlot, actorTerrainId, ctx)
        loadCombatant(ctx.target, targetUnit, targetWeaponSlot, targetTerrainId, ctx)
        initTargetCanCounter(ctx)

        formula.computeWeaponTriangle(ctx.actor, ctx.target, db)
        resolvePrepared(ctx, rng, unwind)
    }

    /**
     * Computes stats, effective stats, optional [skillHook] adjustments, and (when [unwind] is
     * `true`) round hits for a [CombatContext] whose combatants, terrain, weapon setup, and
     * weapon-triangle bonuses have already been populated.
     */
    public fun resolvePrepared(
        ctx: CombatContext,
        rng: CombatRng,
        unwind: Boolean = true,
    ) {
        formula.computeUnitStats(ctx.actor, ctx.target, db, ctx)
        formula.computeUnitStats(ctx.target, ctx.actor, db, ctx)
        formula.computeEffectiveStats(ctx.actor, ctx.target, db)
        formula.computeEffectiveStats(ctx.target, ctx.actor, db)
        skillHook.onAfterEffectiveStats(ctx)

        if (unwind) {
            unwindRounds(ctx, rng)
        }
    }

    /** Returns the first usable equipped weapon slot in [unit]'s inventory, or `-1`. */
    public fun firstEquippedWeaponSlot(unit: GameUnit): Int {
        for (i in 0 until unit.inventory.capacity) {
            val item = unit.inventory[i]
            if (item.isNotEmpty) {
                val def = db.item(item.itemId)
                if (def != null && def.isWeapon) return i
            }
        }
        return -1
    }

    private fun loadCombatant(
        c: Combatant,
        unit: GameUnit,
        weaponSlot: Int,
        terrainId: Int,
        ctx: CombatContext,
    ) {
        val classDef = db.characterClass(unit.classId)
        val characterDef = db.character(unit.characterId)
        val equipStack = if (weaponSlot in 0 until unit.inventory.capacity) {
            unit.inventory[weaponSlot]
        } else {
            ItemStack.EMPTY
        }
        val equipDef = if (equipStack.isNotEmpty) db.item(equipStack.itemId) else null
        val bonuses = equipDef?.statBonuses
        c.loadFromUnit(
            unit = unit,
            classDef = classDef,
            characterDef = characterDef,
            equippedBonusHp = bonuses?.hp ?: 0,
            equippedBonusPow = bonuses?.pow ?: 0,
            equippedBonusSkl = bonuses?.skl ?: 0,
            equippedBonusSpd = bonuses?.spd ?: 0,
            equippedBonusDef = bonuses?.def ?: 0,
            equippedBonusRes = bonuses?.res ?: 0,
            equippedBonusLck = bonuses?.lck ?: 0,
        )

        c.terrainId = terrainId
        if (classDef != null) {
            if (terrainId in 0 until classDef.terrainAvoid.size) {
                c.terrainAvoid = classDef.terrainAvoid[terrainId]
            }
            if (terrainId in 0 until classDef.terrainDefense.size) {
                c.terrainDefense = classDef.terrainDefense[terrainId]
            }
            if (terrainId in 0 until classDef.terrainResistance.size) {
                c.terrainResistance = classDef.terrainResistance[terrainId]
            }
        }

        if (weaponSlot in 0 until unit.inventory.capacity) {
            c.weaponSlot = weaponSlot
            c.weapon = equipStack
            c.weaponBefore = equipStack
            c.weaponDef = equipDef
            c.weaponBeforeDef = equipDef
            c.weaponAttributes = equipDef?.attributeMask ?: 0
            c.weaponType = equipDef?.weaponType
            c.canCounter = equipDef != null
        }

        if (!ctx.isUiPreview && c.weaponDef != null) {
            if (c.hasWeaponAttribute(ItemAttribute.MAGIC_DAMAGE)) {
                when (c.weapon.itemId) {
                    windswordId -> {
                        if (ctx.range == 2) {
                            c.weaponType = WeaponType.ANIMA
                        } else {
                            c.weaponAttributes =
                                c.weaponAttributes and ItemAttribute.MAGIC_DAMAGE.mask.inv()
                        }
                    }
                    lightbrandId -> {
                        if (ctx.range == 2) {
                            c.weaponType = WeaponType.LIGHT
                        } else {
                            c.weaponAttributes =
                                c.weaponAttributes and ItemAttribute.MAGIC_DAMAGE.mask.inv()
                        }
                    }
                    runeswordId -> c.weaponType = WeaponType.DARK
                }
            }
            val inRange = c.weaponDef?.coversRange(ctx.range, c.pow) == true
            if (!inRange) {
                c.weapon = ItemStack.EMPTY
                c.weaponDef = null
                c.canCounter = false
            }
            if (c.status == UnitStatus.SLEEP ||
                c.status == UnitStatus.PETRIFY ||
                c.status == UnitStatus.PETRIFY_ALT
            ) {
                c.weapon = ItemStack.EMPTY
                c.weaponDef = null
                c.canCounter = false
            }
        }
    }

    private fun initTargetCanCounter(ctx: CombatContext) {
        val actor = ctx.actor
        val target = ctx.target
        val targetClassId = target.classDef?.classId ?: -1
        val isGorgonEgg = targetClassId == gorgonEggId || targetClassId == gorgonEgg2Id
        val uncounterable =
            ((actor.weaponAttributes or target.weaponAttributes) and
                ItemAttribute.UNCOUNTERABLE.mask) != 0
        val berserkBlueVsBlue = actor.status == UnitStatus.BERSERK &&
            actor.sourceUnit?.faction == Faction.BLUE &&
            target.sourceUnit?.faction == Faction.BLUE
        if (isGorgonEgg || uncounterable || berserkBlueVsBlue) {
            target.weapon = ItemStack.EMPTY
            target.weaponDef = null
            target.canCounter = false
        }
    }

    private fun unwindRounds(ctx: CombatContext, rng: CombatRng) {
        val actor = ctx.actor
        val target = ctx.target

        val defenderDied = if (actor.weapon.isNotEmpty) {
            val firstHit = ctx.nextHit() ?: return
            firstHit.isBegin = true
            generateRoundHits(
                actor, target, firstHit, ctx, rng, isRetaliate = false, isFollowUp = false,
            )
        } else {
            false
        }
        if (!defenderDied) {
            if (target.canCounter && target.weapon.isNotEmpty) {
                val retaliateHit = ctx.nextHit()
                if (retaliateHit != null) {
                    if (ctx.hitCount == 1) retaliateHit.isBegin = true
                    retaliateHit.add(CombatHitFlag.RETALIATE)
                    val actorDied = generateRoundHits(
                        target, actor, retaliateHit, ctx, rng,
                        isRetaliate = true, isFollowUp = false,
                    )
                    if (actorDied) {
                        markEnd(ctx)
                        return
                    }
                }
            }
            if (formula.canFollowUp(actor, target)) {
                val fAtk = if (formula.actorFollowsUp(actor, target)) actor else target
                val fDef = if (fAtk === actor) target else actor
                if (fAtk.weapon.isNotEmpty) {
                    val followHit = ctx.nextHit()
                    if (followHit != null) {
                        if (ctx.hitCount == 1) followHit.isBegin = true
                        followHit.add(CombatHitFlag.FOLLOWUP)
                        generateRoundHits(
                            fAtk, fDef, followHit, ctx, rng, isRetaliate = false, isFollowUp = true,
                        )
                    }
                }
            }
        }
        if (ctx.hitCount == 0 && ctx.hits.isNotEmpty()) {
            ctx.hits[0].isBegin = true
        }
        markEnd(ctx)
    }

    private fun generateRoundHits(
        attacker: Combatant,
        defender: Combatant,
        seedHit: CombatHit,
        ctx: CombatContext,
        rng: CombatRng,
        isRetaliate: Boolean,
        isFollowUp: Boolean,
    ): Boolean {
        if (attacker.weapon.isEmpty) return false
        val isBrave = attacker.hasWeaponAttribute(ItemAttribute.BRAVE)
        val strikes = if (isBrave) 2 else 1
        var currentHit: CombatHit? = seedHit
        for (i in 0 until strikes) {
            val hit = currentHit ?: break
            if (isBrave) hit.add(CombatHitFlag.BRAVE)
            if (isRetaliate) hit.add(CombatHitFlag.RETALIATE)
            if (isFollowUp) hit.add(CombatHitFlag.FOLLOWUP)
            val ko = resolveSingleHit(attacker, defender, hit, ctx, rng)
            if (ko) return true
            if (i + 1 < strikes) {
                currentHit = ctx.nextHit()
            }
        }
        return false
    }

    private fun resolveSingleHit(
        attacker: Combatant,
        defender: Combatant,
        hit: CombatHit,
        ctx: CombatContext,
        rng: CombatRng,
    ): Boolean {
        if (attacker === ctx.target) {
            hit.isRetaliation = true
        }

        var effAttack = attacker.battleAttack
        var effDefense = defender.battleDefense
        var effHitRate = attacker.battleEffectiveHitRate
        var effCritRate = attacker.battleEffectiveCritRate
        val effSilencerRate = attacker.battleSilencerRate

        // Triangle Attack (opening melee strike only, non-berserk, non-arena).
        if (ctx.range == 1 &&
            hit.isBegin &&
            attacker.status != UnitStatus.BERSERK &&
            !ctx.isArena &&
            (attacker.hasUnitAttribute(UnitAttribute.TRIANGLE_ATTACK_PEGASI) ||
                attacker.hasUnitAttribute(UnitAttribute.TRIANGLE_ATTACK_ARMORS)) &&
            triangleAttackChecker?.isTriangleAttack(attacker, defender, ctx) == true
        ) {
            hit.add(CombatHitFlag.TRIANGLE_ATTACK)
            effHitRate = 100
            effCritRate = 100
        }

        ctx.lastDamage = 0
        ctx.lastAttack = effAttack
        ctx.lastDefense = effDefense
        ctx.lastHitRate = effHitRate
        ctx.lastCritRate = effCritRate
        ctx.lastSilencerRate = effSilencerRate

        // SureShot (Sniper class skill, non-ballista).
        checkSureShot(attacker, hit, ctx, rng)

        val hitSuccess = if (hit.has(CombatHitFlag.SURESHOT) || ctx.isSimulating) {
            true
        } else {
            rng.roll2Rn(effHitRate)
        }

        var rawDamage = 0
        if (!hitSuccess) {
            hit.add(CombatHitFlag.MISS)
        } else {
            checkGreatShield(attacker, defender, hit, ctx, rng)
            if (!hit.has(CombatHitFlag.GREAT_SHIELD)) {
                checkPierce(attacker, hit, ctx, rng)
            }
            if (hit.has(CombatHitFlag.PIERCE)) {
                effDefense = 0
            }

            rawDamage = effAttack - effDefense
            if (hit.has(CombatHitFlag.GREAT_SHIELD)) {
                rawDamage = 0
            }

            val isCrit = if (ctx.isSimulating) {
                false
            } else {
                rng.rollCrit1Rn(effCritRate)
            }
            if (isCrit) {
                if (checkSilencer(attacker, defender, ctx, rng)) {
                    hit.add(CombatHitFlag.SILENCER)
                    rawDamage = BATTLE_MAX_DAMAGE
                    hit.attributes = hit.attributes and CombatHitFlag.GREAT_SHIELD.mask.inv()
                } else {
                    hit.add(CombatHitFlag.CRIT)
                    rawDamage *= 3
                }
            }

            rawDamage = skillHook.modifyDamage(attacker, defender, hit, rawDamage)
            rawDamage = rawDamage.coerceIn(0, BATTLE_MAX_DAMAGE)

            if (attacker.weapon.itemId == monsterStoneId) {
                rawDamage = 0
            }
            if (rawDamage != 0) {
                attacker.nonZeroDamage = true
            }
        }

        // BattleGenerateHitEffects
        attacker.wexpMultiplier++
        if (!hit.has(CombatHitFlag.MISS)) {
            val wEffect = attacker.weaponDef?.weaponEffect ?: WeaponEffect.NONE
            val defenderClassId = defender.classDef?.classId ?: -1
            if (defenderClassId != demonKingId) {
                when (wEffect) {
                    WeaponEffect.POISON -> {
                        defender.statusOut = UnitStatus.POISON
                        hit.add(CombatHitFlag.POISON)
                        if (defender.status == UnitStatus.PETRIFY ||
                            defender.status == UnitStatus.PETRIFY_ALT
                        ) {
                            defender.stateMask =
                                defender.stateMask and UnitStateFlag.UNSELECTABLE.mask.inv()
                        }
                    }
                    WeaponEffect.HP_HALVE -> hit.add(CombatHitFlag.HP_HALVE)
                    else -> {}
                }
            }

            val devilBackfire = wEffect == WeaponEffect.DEVIL &&
                !ctx.isSimulating &&
                rng.rollSkill1Rn(31 - attacker.lck)
            if (devilBackfire) {
                hit.add(CombatHitFlag.DEVIL)
                attacker.currentHp = (attacker.currentHp - rawDamage).coerceAtLeast(0)
            } else {
                rawDamage = rawDamage.coerceAtMost(defender.currentHp)
                defender.currentHp = (defender.currentHp - rawDamage).coerceAtLeast(0)
            }

            if (wEffect == WeaponEffect.HP_DRAIN) {
                attacker.currentHp = (attacker.currentHp + rawDamage).coerceAtMost(attacker.maxHp)
                hit.add(CombatHitFlag.HP_DRAIN)
            }

            if (defenderClassId != demonKingId && wEffect == WeaponEffect.PETRIFY) {
                val activeFaction = ctx.activeFaction ?: ctx.actor.sourceUnit?.faction
                defender.statusOut = if (activeFaction != null &&
                    defender.sourceUnit?.faction == activeFaction
                ) {
                    UnitStatus.PETRIFY_ALT
                } else {
                    UnitStatus.PETRIFY
                }
                hit.add(CombatHitFlag.PETRIFY)
            }
        }

        ctx.lastDamage = rawDamage
        hit.hpChange = rawDamage

        if (!hit.has(CombatHitFlag.MISS) ||
            attacker.hasWeaponAttribute(ItemAttribute.UNCOUNTERABLE) ||
            attacker.hasWeaponAttribute(ItemAttribute.MAGIC)
        ) {
            if (attacker.weapon.isNotEmpty) {
                val unbreakable = attacker.weaponDef?.isUnbreakable == true
                attacker.weapon = attacker.weapon.decrementUses(unbreakable)
                if (attacker.weapon.isEmpty) {
                    attacker.weaponDef = null
                    attacker.weaponBroke = true
                    hit.add(CombatHitFlag.WEAPON_BROKE)
                }
            }
        }

        if (attacker.currentHp == 0 || defender.currentHp == 0) {
            attacker.wexpMultiplier++
            hit.isFinish = true
            if (ctx.target.currentHp == 0) {
                hit.isKillsTarget = true
            }
            return true
        }
        if (defender.statusOut == UnitStatus.PETRIFY ||
            defender.statusOut == UnitStatus.PETRIFY_ALT
        ) {
            hit.isFinish = true
            return true
        }
        return false
    }

    private fun checkSureShot(
        attacker: Combatant,
        hit: CombatHit,
        ctx: CombatContext,
        rng: CombatRng,
    ) {
        if (hasSkillFlag(hit) || ctx.isSimulating) return
        val classId = attacker.classDef?.classId ?: return
        if (classId != sniperId && classId != sniperFId) return
        val itemId = attacker.weapon.itemId
        if (itemId == ballistaRegularId || itemId == ballistaLongId || itemId == ballistaKillerId) {
            return
        }
        if (rng.rollSkill1Rn(attacker.levelPrevious)) {
            hit.add(CombatHitFlag.SURESHOT)
        }
    }

    private fun checkPierce(
        attacker: Combatant,
        hit: CombatHit,
        ctx: CombatContext,
        rng: CombatRng,
    ) {
        if (hasSkillFlag(hit) || ctx.isSimulating) return
        val classId = attacker.classDef?.classId ?: return
        if (classId != wyvernKnightId && classId != wyvernKnightFId) return
        if (rng.rollSkill1Rn(attacker.levelPrevious)) {
            hit.add(CombatHitFlag.PIERCE)
        }
    }

    private fun checkGreatShield(
        attacker: Combatant,
        defender: Combatant,
        hit: CombatHit,
        ctx: CombatContext,
        rng: CombatRng,
    ) {
        if (hit.has(CombatHitFlag.MISS) || hasSkillFlag(hit) || ctx.isSimulating) return
        if (attacker.weaponDef?.weaponEffect == WeaponEffect.POISON) return
        val classId = defender.classDef?.classId ?: return
        if (classId != generalId && classId != generalFId) return
        if (rng.rollSkill1Rn(attacker.levelPrevious)) {
            hit.add(CombatHitFlag.GREAT_SHIELD)
        }
    }

    private fun checkSilencer(
        attacker: Combatant,
        defender: Combatant,
        ctx: CombatContext,
        rng: CombatRng,
    ): Boolean {
        val defClassId = defender.classDef?.classId ?: -1
        if (defClassId == demonKingId) return false
        if (defClassId == necromancerId &&
            (ctx.chapterIndex == CHAPTER_E_21 || ctx.chapterIndex == CHAPTER_I_21)
        ) {
            return false
        }
        return rng.rollSkill1Rn(attacker.battleSilencerRate)
    }

    private fun hasSkillFlag(hit: CombatHit): Boolean =
        hit.has(CombatHitFlag.SURESHOT) ||
            hit.has(CombatHitFlag.PIERCE) ||
            hit.has(CombatHitFlag.GREAT_SHIELD)

    private fun markEnd(ctx: CombatContext) {
        if (ctx.hitCount < ctx.hits.size) {
            ctx.hits[ctx.hitCount].isEnd = true
        } else if (ctx.hits.isNotEmpty()) {
            ctx.hits[ctx.hits.lastIndex].isEnd = true
        }
    }

    /** Vanilla combat resolution constants from `include/bmbattle.h` and `chapters.h`. */
    public companion object {
        /** Maximum damage dealt by a single hit (`BATTLE_MAX_DAMAGE`). */
        public const val BATTLE_MAX_DAMAGE: Int = 127

        /** Eirika-route Chapter 21 index (`CHAPTER_E_21`). */
        public const val CHAPTER_E_21: Int = 0x15

        /** Ephraim-route Chapter 21 index (`CHAPTER_I_21`). */
        public const val CHAPTER_I_21: Int = 0x22
    }
}
