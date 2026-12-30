package fe8.domain.combat

import fe8.data.CharacterDef
import fe8.data.GameDatabase
import fe8.data.ItemAttribute
import fe8.data.ItemDef
import fe8.data.UnitAttribute
import fe8.data.WeaponEffect
import fe8.data.WeaponType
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

    /** Returns the next raw RN value in `0..99`. */
    public fun nextRn100(): Int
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
     * Returns `true` if either combatant qualifies for a follow-up (double) attack, and writes
     * `[outFirst]` = faster combatant if non-null.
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
    private val sRankExp: Int = 251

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
        if (!ctx.isArena) {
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

        // Silencer / Lethality rate.
        val atkClass = attacker.classDef
        val defClass = defender.classDef
        attacker.battleSilencerRate = if (atkClass == null ||
            !atkClass.hasAttribute(UnitAttribute.ASSASSIN)
        ) {
            0
        } else {
            when {
                defClass != null && defClass.hasAttribute(UnitAttribute.NEGATE_LETHALITY) -> 0
                defClass != null && defClass.hasAttribute(UnitAttribute.BOSS) -> 25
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
        if (followAttacker.weapon.isEmpty) return false
        val wDefBefore = followAttacker.weaponBeforeDef
        if (wDefBefore != null && wDefBefore.weaponEffect == WeaponEffect.HP_HALVE) return false
        if (followAttacker.weapon.itemId == monsterStoneId) return false
        return true
    }

    override fun actorFollowsUp(actor: Combatant, target: Combatant): Boolean =
        actor.battleSpeed > target.battleSpeed

    private fun computeDefense(attacker: Combatant, defender: Combatant) {
        val defTargetsRes = defender.hasWeaponAttribute(ItemAttribute.MAGIC_DAMAGE) ||
            defender.hasWeaponAttribute(ItemAttribute.MAGIC)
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
        if (attacker.classDef?.hasAttribute(UnitAttribute.CRIT_BONUS) == true) {
            crit += 15
        }
        attacker.battleCritRate = crit
    }

    private fun computeDodgeRate(attacker: Combatant) {
        attacker.battleDodgeRate = attacker.lck
    }

    private fun computeWeaponRankBonuses(attacker: Combatant) {
        val unit = attacker.sourceUnit ?: return
        val wType = attacker.weaponType ?: return
        if (wType.index in 0 until WeaponType.RANK_SLOT_COUNT &&
            unit.weaponRanks[wType.index] >= sRankExp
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
     * respecting class stat caps.
     */
    public fun rollLevelUp(
        unit: GameUnit,
        character: CharacterDef,
        classDef: fe8.data.ClassDef,
        rng: CombatRng,
        outGains: LevelUpGains,
    )
}

/**
 * Vanilla FE8 growth rules verified against `src/bmbattle.c`.
 */
public object VanillaExpAndGrowthRules : ExpAndGrowthRules {
    /** Bonus percentage added to every growth rate when `GROWTH_BOOST` (Metis's Tome) is set. */
    public const val GROWTH_BOOST_BONUS: Int = 5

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
        classDef: fe8.data.ClassDef,
        rng: CombatRng,
        outGains: LevelUpGains,
    ) {
        outGains.clear()
        val boost = if (unit.hasState(UnitStateFlag.GROWTH_BOOST)) GROWTH_BOOST_BONUS else 0
        val growths = character.growths
        val caps = classDef.caps

        outGains.hp = clampedGain(unit.maxHp, caps.hp, growths.hp + boost, rng)
        outGains.pow = clampedGain(unit.pow, caps.pow, growths.pow + boost, rng)
        outGains.skl = clampedGain(unit.skl, caps.skl, growths.skl + boost, rng)
        outGains.spd = clampedGain(unit.spd, caps.spd, growths.spd + boost, rng)
        outGains.def = clampedGain(unit.def, caps.def, growths.def + boost, rng)
        outGains.res = clampedGain(unit.res, caps.res, growths.res + boost, rng)
        outGains.lck = clampedGain(unit.lck, caps.lck, growths.lck + boost, rng)
    }

    private fun clampedGain(current: Int, cap: Int, growth: Int, rng: CombatRng): Int {
        if (cap > 0 && current >= cap) return 0
        val gain = computeStatIncrease(growth, rng)
        return if (cap > 0) minOf(gain, cap - current) else gain
    }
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
) {
    private val windswordId: Int = db.itemByName("SWORD_WINDSWORD")?.index ?: -1
    private val lightbrandId: Int = db.itemByName("SWORD_LIGHTBRAND")?.index ?: -1
    private val runeswordId: Int = db.itemByName("SWORD_RUNESWORD")?.index ?: -1

    /**
     * Populates [ctx] for an engagement between [actorUnit] and [targetUnit] at [range].
     *
     * Computes weapon setup, weapon triangle, unit stats, effective stats, and (when [unwind] is
     * true) generates the round hit sequence into [ctx.hits].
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

        formula.computeWeaponTriangle(ctx.actor, ctx.target, db)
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
        val equipDef = if (weaponSlot in 0 until unit.inventory.capacity) {
            db.item(unit.inventory[weaponSlot].itemId)
        } else {
            null
        }
        val bonuses = equipDef?.statBonuses
        c.loadFromUnit(
            unit = unit,
            classDef = classDef,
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
            val stack = unit.inventory[weaponSlot]
            val def = db.item(stack.itemId)
            c.weaponSlot = weaponSlot
            c.weapon = stack
            c.weaponBefore = stack
            c.weaponDef = def
            c.weaponBeforeDef = def
            c.weaponAttributes = def?.attributeMask ?: 0
            c.weaponType = def?.weaponType
            c.canCounter = def != null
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

    private fun unwindRounds(ctx: CombatContext, rng: CombatRng) {
        val actor = ctx.actor
        val target = ctx.target
        val firstHit = ctx.nextHit() ?: return
        firstHit.isBegin = true

        val defenderDied = generateRoundHits(
            actor, target, firstHit, ctx, rng, isRetaliate = false, isFollowUp = false,
        )
        if (!defenderDied) {
            if (target.canCounter && target.weapon.isNotEmpty) {
                val retaliateHit = ctx.nextHit()
                if (retaliateHit != null) {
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
                val followHit = ctx.nextHit()
                if (followHit != null) {
                    followHit.add(CombatHitFlag.FOLLOWUP)
                    generateRoundHits(
                        fAtk, fDef, followHit, ctx, rng, isRetaliate = false, isFollowUp = true,
                    )
                }
            }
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
        val hitSuccess = if (ctx.isSimulating) {
            true
        } else {
            rng.roll2Rn(attacker.battleEffectiveHitRate)
        }
        if (!hitSuccess) {
            hit.add(CombatHitFlag.MISS)
            hit.hpChange = 0
            return false
        }

        val isCrit = if (ctx.isSimulating) {
            false
        } else {
            rng.roll1Rn(attacker.battleEffectiveCritRate)
        }

        var rawDamage = (attacker.battleAttack - defender.battleDefense).coerceAtLeast(0)
        if (isCrit) {
            hit.add(CombatHitFlag.CRIT)
            rawDamage *= 3
        }
        rawDamage = skillHook.modifyDamage(attacker, defender, hit, rawDamage).coerceAtLeast(0)
        rawDamage = rawDamage.coerceAtMost(defender.currentHp)

        hit.hpChange = rawDamage
        defender.currentHp -= rawDamage
        if (rawDamage > 0) {
            attacker.nonZeroDamage = true
        }

        val wDef = attacker.weaponBeforeDef
        if (wDef != null && wDef.weaponEffect == WeaponEffect.HP_DRAIN && rawDamage > 0) {
            hit.add(CombatHitFlag.HP_DRAIN)
            attacker.currentHp = (attacker.currentHp + rawDamage).coerceAtMost(attacker.maxHp)
        }

        if (defender.currentHp <= 0) {
            hit.isFinish = true
            return true
        }
        return false
    }

    private fun markEnd(ctx: CombatContext) {
        if (ctx.hitCount > 0) {
            ctx.hits[ctx.hitCount - 1].isEnd = true
        }
    }
}
