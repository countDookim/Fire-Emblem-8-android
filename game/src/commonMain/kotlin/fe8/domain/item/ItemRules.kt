package fe8.domain.item

import fe8.data.ClassDef
import fe8.data.GameDatabase
import fe8.data.ItemAttribute
import fe8.data.ItemDef
import fe8.data.UnitAttribute
import fe8.data.WeaponType
import fe8.domain.Faction
import fe8.domain.GameUnit
import fe8.domain.combat.Combatant

/**
 * Weapon rank tiers and their cumulative experience thresholds.
 *
 * Spec: `include/bmitem.h`, `src/bmitem.c` (`GetWeaponLevelFromExp`).
 */
public enum class WeaponRank(
    /** Numeric rank level (`0 = --` through `6 = S`). */
    public val level: Int,
    /** Minimum cumulative weapon EXP required for this tier. */
    public val minExp: Int,
    /** Display character glyph ID (`TEXT_SPECIAL_*`) used by stat/help windows. */
    public val specialCharId: Int,
) {
    /** Unranked (`--`). */
    NONE(0, 0, 0x14),

    /** Rank E. */
    E(1, 1, 0x1D),

    /** Rank D. */
    D(2, 31, 0x1C),

    /** Rank C. */
    C(3, 71, 0x1B),

    /** Rank B. */
    B(4, 121, 0x1A),

    /** Rank A. */
    A(5, 181, 0x19),

    /** Rank S (mastery; grants +5 hit/+5 crit). */
    S(6, 251, 0x18),
    ;

    /** Lookup helpers for [WeaponRank]. */
    public companion object {
        /** Maps raw cumulative weapon EXP [wexp] to its [WeaponRank] tier. */
        public fun fromExp(wexp: Int): WeaponRank = when {
            wexp < E.minExp -> NONE
            wexp < D.minExp -> E
            wexp < C.minExp -> D
            wexp < B.minExp -> C
            wexp < A.minExp -> B
            wexp < S.minExp -> A
            else -> S
        }
    }
}

/**
 * Pure Kotlin item, weapon-rank, weapon-EXP, and consumable-use rules backed by [GameDatabase]
 * and [GameUnit].
 *
 * Spec: `src/bmitem.c`, `src/bmitemuse.c`, `src/bmusemind.c`, `src/bmbattle.c`.
 */
public object ItemRules {
    /** Standard HP healed by a Vulnerary. */
    public const val VULNERARY_HEAL_AMOUNT: Int = 10

    /**
     * Writes the rank-progress bar `(currentWithinTier, tierSpan)` for raw [wexp] into [out]
     * (`out[0] = value`, `out[1] = max`) without allocating.
     *
     * Spec: `src/bmitem.c` (`GetWeaponExpProgressState`).
     */
    public fun weaponExpProgress(wexp: Int, out: IntArray) {
        when (WeaponRank.fromExp(wexp)) {
            WeaponRank.NONE, WeaponRank.S -> {
                out[0] = 0
                out[1] = 0
            }
            WeaponRank.E -> {
                out[0] = wexp - WeaponRank.E.minExp
                out[1] = WeaponRank.D.minExp - WeaponRank.E.minExp
            }
            WeaponRank.D -> {
                out[0] = wexp - WeaponRank.D.minExp
                out[1] = WeaponRank.C.minExp - WeaponRank.D.minExp
            }
            WeaponRank.C -> {
                out[0] = wexp - WeaponRank.C.minExp
                out[1] = WeaponRank.B.minExp - WeaponRank.C.minExp
            }
            WeaponRank.B -> {
                out[0] = wexp - WeaponRank.B.minExp
                out[1] = WeaponRank.A.minExp - WeaponRank.B.minExp
            }
            WeaponRank.A -> {
                out[0] = wexp - WeaponRank.A.minExp
                out[1] = WeaponRank.S.minExp - WeaponRank.A.minExp
            }
        }
    }

    /**
     * Returns the first inventory slot on [unit] carrying [itemId], or `-1` if absent.
     *
     * Spec: `src/bmitem.c` (`GetUnitItemSlot`).
     */
    public fun findItemSlot(unit: GameUnit, itemId: Int): Int {
        for (i in 0 until unit.inventory.capacity) {
            val stack = unit.inventory[i]
            if (stack.isNotEmpty && stack.itemId == itemId) return i
        }
        return -1
    }

    /**
     * True iff [unit] is damaged (`currentHp != maxHp`) and may use a healing consumable.
     *
     * Spec: `src/bmitemuse.c` (`CanUnitUseHealItem`).
     */
    public fun canUseHealItem(unit: GameUnit): Boolean = unit.currentHp != unit.maxHp

    /**
     * Returns whether [unit] can use consumable item [itemId] via the Use menu.
     *
     * Staves are handled by the staff menu and return `false` here; non-healing consumables
     * return `false` until those item families are migrated.
     *
     * Spec: `src/bmitemuse.c` (`CanUnitUseItem`).
     */
    public fun canUseItem(unit: GameUnit, itemId: Int, db: GameDatabase): Boolean {
        val def = db.item(itemId) ?: return false
        if (def.isStaff) return false
        val vulneraryId = db.itemByName("VULNERARY")?.index ?: -1
        val elixirId = db.itemByName("ELIXIR")?.index ?: -1
        return when (def.index) {
            vulneraryId, elixirId -> canUseHealItem(unit)
            else -> false
        }
    }

    /**
     * Heals [unit] by up to [amount] HP (clamped to `maxHp`) and returns the vanilla signed
     * `hpChange` (`oldHp - newHp`, negative when HP increased).
     *
     * Spec: `src/bmusemind.c` (`ExecVulneraryItem`).
     */
    public fun applyHealItem(unit: GameUnit, amount: Int): Int {
        val oldHp = unit.currentHp
        val newHp = (oldHp + amount).coerceAtMost(unit.maxHp)
        unit.currentHp = newHp
        return oldHp - newHp
    }

    /**
     * True iff [range] falls within [itemDef]'s usable range for a wielder with [mag].
     *
     * Spec: `src/bmitem.c` (`IsItemCoveringRange`).
     */
    public fun isCoveringRange(itemDef: ItemDef, range: Int, mag: Int = 0): Boolean =
        itemDef.coversRange(range, mag)

    /**
     * True iff [itemDef] is effective against [target] (respecting flying-shield negation).
     *
     * Spec: `src/bmitem.c` (`IsItemEffectiveAgainst`).
     */
    public fun isItemEffectiveAgainst(
        itemDef: ItemDef,
        target: GameUnit,
        targetClass: ClassDef?,
        db: GameDatabase,
    ): Boolean {
        val classId = targetClass?.classId ?: return false
        if (!itemDef.isEffectiveAgainst(classId)) return false
        if (!itemDef.effectivenessKind.negatedByFlyingShield) return true
        for (i in 0 until target.inventory.capacity) {
            val stack = target.inventory[i]
            if (stack.isNotEmpty) {
                val def = db.item(stack.itemId)
                if (def != null && def.negatesFlyingEffectiveness) return false
            }
        }
        return true
    }

    /**
     * True iff [actorClass] grants Slayer effectiveness against [targetClass]
     * (Bishop / Bishop F vs monster classes).
     *
     * Spec: `src/bmitem.c` (`IsUnitEffectiveAgainst`).
     */
    public fun isUnitEffectiveAgainst(
        actorClass: ClassDef?,
        targetClass: ClassDef?,
        db: GameDatabase,
    ): Boolean {
        val actorId = actorClass?.classId ?: return false
        val targetId = targetClass?.classId ?: return false
        val bishopId = db.classByName("BISHOP")?.classId ?: -1
        val bishopFId = db.classByName("BISHOP_F")?.classId ?: -1
        if (actorId != bishopId && actorId != bishopFId) return false
        return db.isMonsterClass(targetId)
    }

    /**
     * Computes [combatant]'s post-battle cumulative weapon EXP in its active weapon type, or
     * `-1` if no weapon EXP can be earned.
     *
     * Enforces vanilla eligibility (player army, alive, non-extra/link map, able to counter and
     * wielding a non-magic-damage, non-monster weapon/staff outside the arena), the single-S-rank
     * cap (excluding class starting S ranks), and tier ceilings (S promoted, C max-level-10, A
     * otherwise).
     *
     * Spec: `src/bmbattle.c` (`GetBattleUnitUpdatedWeaponExp`).
     */
    public fun updatedWeaponExp(
        combatant: Combatant,
        isArena: Boolean,
        isExtraMap: Boolean,
        isLinkArena: Boolean,
    ): Int {
        val unit = combatant.sourceUnit ?: return -1
        if (unit.faction != Faction.BLUE) return -1
        if (combatant.currentHp == 0) return -1
        if (isExtraMap || isLinkArena) return -1
        if (!isArena) {
            if (!combatant.canCounter) return -1
            val reqMask = ItemAttribute.WEAPON.mask or ItemAttribute.STAFF.mask
            if ((combatant.weaponAttributes and reqMask) == 0) return -1
            val forbiddenMask = ItemAttribute.MAGIC_DAMAGE.mask or ItemAttribute.LOCK_3.mask
            if ((combatant.weaponAttributes and forbiddenMask) != 0) return -1
        }
        val wType = combatant.weaponType ?: return -1
        if (wType.index !in 0 until WeaponType.RANK_SLOT_COUNT) return -1

        val awarded = combatant.weaponDef?.weaponExp ?: 0
        var result = unit.weaponRanks[wType.index] + awarded * combatant.wexpMultiplier
        val cls = combatant.classDef
        for (i in 0 until WeaponType.RANK_SLOT_COUNT) {
            if (i == wType.index) continue
            if (cls != null && cls.baseRanks[i] == WeaponRank.S.minExp) continue
            if (unit.weaponRanks[i] < WeaponRank.S.minExp) continue
            if (result >= WeaponRank.S.minExp) result = WeaponRank.S.minExp - 1
            break
        }
        result = when {
            combatant.hasUnitAttribute(UnitAttribute.PROMOTED) ->
                result.coerceAtMost(WeaponRank.S.minExp)
            combatant.hasUnitAttribute(UnitAttribute.MAX_LEVEL_10) ->
                result.coerceAtMost(WeaponRank.C.minExp)
            else -> result.coerceAtMost(WeaponRank.A.minExp)
        }
        return result
    }

    /**
     * True iff [combatant] earned enough weapon EXP to advance to a higher [WeaponRank].
     *
     * Spec: `src/bmbattle.c` (`HasBattleUnitGainedWeaponLevel`).
     */
    public fun hasGainedWeaponLevel(
        combatant: Combatant,
        isArena: Boolean,
        isExtraMap: Boolean,
        isLinkArena: Boolean,
    ): Boolean {
        val unit = combatant.sourceUnit ?: return false
        val wType = combatant.weaponType ?: return false
        if (wType.index !in 0 until WeaponType.RANK_SLOT_COUNT) return false
        val oldExp = unit.weaponRanks[wType.index]
        val newExp = updatedWeaponExp(combatant, isArena, isExtraMap, isLinkArena)
        if (newExp < 0) return false
        return WeaponRank.fromExp(oldExp) != WeaponRank.fromExp(newExp)
    }

    /**
     * True iff [combatant] survived the battle (`currentHp > 0`) and broke its weapon.
     *
     * Spec: `src/bmbattle.c` (`DidBattleUnitBreakWeapon`).
     */
    public fun didBreakWeapon(combatant: Combatant): Boolean =
        combatant.currentHp > 0 && combatant.weaponBroke
}
