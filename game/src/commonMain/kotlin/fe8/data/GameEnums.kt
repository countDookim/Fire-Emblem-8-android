package fe8.data

/**
 * Weapon or item category (`ITYPE_*` in the game specification).
 *
 * Spec: `include/bmitem.h`.
 */
public enum class WeaponType(
    /** Numeric index matching the vanilla table order (0..12). */
    public val index: Int,
) {
    /** Swords (`ITYPE_SWORD`). */
    SWORD(0),

    /** Lances (`ITYPE_LANCE`). */
    LANCE(1),

    /** Axes (`ITYPE_AXE`). */
    AXE(2),

    /** Bows (`ITYPE_BOW`). */
    BOW(3),

    /** Staves (`ITYPE_STAFF`). */
    STAFF(4),

    /** Anima magic (`ITYPE_ANIMA`). */
    ANIMA(5),

    /** Light magic (`ITYPE_LIGHT`). */
    LIGHT(6),

    /** Dark magic (`ITYPE_DARK`). */
    DARK(7),

    /** Ballistae (`ITYPE_BLLST`). */
    BALLISTA(8),

    /** Consumables and miscellaneous items (`ITYPE_ITEM`). */
    ITEM(9),

    /** Dragonstones (`ITYPE_DRAGN`). */
    DRAGONSTONE(10),

    /** Monster weapons (`ITYPE_MONSTER`). */
    MONSTER(11),

    /** Dance/play rings (`ITYPE_DANCE`). */
    DANCE(12),
    ;

    /** Lookup helpers for [WeaponType]. */
    public companion object {
        /** Number of weapon rank slots stored per unit/class/character (sword through dark). */
        public const val RANK_SLOT_COUNT: Int = 8

        /** Total number of [WeaponType] entries. */
        public const val COUNT: Int = 13

        private val byIndex: Array<WeaponType> = entries.toTypedArray()
        private val byName: Map<String, WeaponType> = entries.associateBy { it.name }

        /** Returns the [WeaponType] for vanilla [index], or `null` if out of range. */
        public fun fromIndex(index: Int): WeaponType? =
            if (index in byIndex.indices) byIndex[index] else null

        /** Returns the [WeaponType] matching JSON [name], throwing if unknown. */
        public fun fromName(name: String): WeaponType =
            byName[name] ?: throw IllegalArgumentException("Unknown weapon type: $name")
    }
}

/**
 * Weapon rank tier mapped from raw weapon experience (`WPN_LEVEL_*` / `WPN_EXP_*`).
 *
 * Spec: `src/bmitem.c`.
 */
public enum class WeaponRank(
    /** Numeric rank level (0 = none, 1 = E .. 6 = S). */
    public val level: Int,
    /** Minimum weapon experience required to reach this rank. */
    public val requiredExp: Int,
) {
    /** No rank (`--`). */
    NONE(0, 0),

    /** Rank E. */
    E(1, 1),

    /** Rank D. */
    D(2, 31),

    /** Rank C. */
    C(3, 71),

    /** Rank B. */
    B(4, 121),

    /** Rank A. */
    A(5, 181),

    /** Rank S. */
    S(6, 251),
    ;

    /** Rank threshold helpers. */
    public companion object {
        /** Maps raw weapon experience [wexp] to its corresponding [WeaponRank]. */
        public fun fromExp(wexp: Int): WeaponRank = when {
            wexp < E.requiredExp -> NONE
            wexp < D.requiredExp -> E
            wexp < C.requiredExp -> D
            wexp < B.requiredExp -> C
            wexp < A.requiredExp -> B
            wexp < S.requiredExp -> A
            else -> S
        }
    }
}

/**
 * Item capability and restriction flags (`IA_*`).
 *
 * Spec: `include/bmitem.h`.
 */
public enum class ItemAttribute(
    /** Bit position matching the vanilla attribute mask. */
    public val bit: Int,
    /** JSON attribute name used in `data/items.json`. */
    public val jsonName: String,
) {
    /** Standard equippable weapon. */
    WEAPON(0, "weapon"),

    /** Magic weapon blocked by Silence and Magic Seal. */
    MAGIC(1, "magic"),

    /** Healing or utility staff. */
    STAFF(2, "staff"),

    /** Does not consume durability. */
    UNBREAKABLE(3, "unbreakable"),

    /** Cannot be sold to shops. */
    UNSELLABLE(4, "unsellable"),

    /** Strikes twice per attack round. */
    BRAVE(5, "brave"),

    /** Deals damage against resistance instead of defense. */
    MAGIC_DAMAGE(6, "magic_damage"),

    /** Cannot be countered when attacking. */
    UNCOUNTERABLE(7, "uncounterable"),

    /** Reverses and doubles the weapon triangle effect. */
    REVERSE_TRIANGLE(8, "reverse_triangle"),

    /** Restores durability of another item (Hammerne staff). */
    HAMMERNE(9, "hammerne"),

    /** Monster weapon lock (`CA_LOCK_3`). */
    LOCK_3(10, "lock_3"),

    /** Character/class lock 1 (`CA_LOCK_1`, e.g., Eirika/Lord). */
    LOCK_1(11, "lock_1"),

    /** Character/class lock 2 (`CA_LOCK_2`, e.g., Ephraim/Lord). */
    LOCK_2(12, "lock_2"),

    /** Character/class lock 0 (`CA_LOCK_0`). */
    LOCK_0(13, "lock_0"),

    /** Negates flier effectiveness while carried. */
    NEGATE_FLYING(14, "negate_flying"),

    /** Prevents incoming critical strikes while held. */
    NEGATE_CRIT(15, "negate_crit"),

    /** Sealed/unusable unless unsealed for the wielding character. */
    UNUSABLE(16, "unusable"),

    /** Ignores target defense/resistance. */
    NEGATE_DEFENSE(17, "negate_defense"),

    /** Character/class lock 4 (`CA_LOCK_4`). */
    LOCK_4(18, "lock_4"),

    /** Character/class lock 5 (`CA_LOCK_5`). */
    LOCK_5(19, "lock_5"),

    /** Character/class lock 6 (`CA_LOCK_6`). */
    LOCK_6(20, "lock_6"),

    /** Character/class lock 7 (`CA_LOCK_7`). */
    LOCK_7(21, "lock_7"),
    ;

    /** Precomputed single-bit mask (`1 shl bit`). */
    public val mask: Int = 1 shl bit

    /** Lookup helpers for [ItemAttribute]. */
    public companion object {
        /** Mask covering any lock or seal attribute. */
        public val LOCK_ANY_MASK: Int =
            LOCK_0.mask or LOCK_1.mask or LOCK_2.mask or LOCK_3.mask or
                LOCK_4.mask or LOCK_5.mask or LOCK_6.mask or LOCK_7.mask or UNUSABLE.mask

        private val byJsonName: Map<String, ItemAttribute> = entries.associateBy { it.jsonName }

        /** Returns the [ItemAttribute] for JSON [name], throwing if unknown. */
        public fun fromJsonName(name: String): ItemAttribute =
            byJsonName[name] ?: throw IllegalArgumentException("Unknown item attribute: $name")
    }
}

/**
 * On-hit special weapon effect (`WPN_EFFECT_*`).
 *
 * Spec: `include/bmitem.h`.
 */
public enum class WeaponEffect(
    /** Numeric index matching the vanilla table order. */
    public val index: Int,
) {
    /** No special on-hit effect. */
    NONE(0),

    /** Inflicts Poison on hit. */
    POISON(1),

    /** Restores HP equal to damage dealt. */
    HP_DRAIN(2),

    /** Halves target's remaining HP. */
    HP_HALVE(3),

    /** Chance to backfire against the wielder. */
    DEVIL(4),

    /** Inflicts Petrify on hit. */
    PETRIFY(5),
    ;

    /** Lookup helpers for [WeaponEffect]. */
    public companion object {
        private val byIndex: Array<WeaponEffect> = entries.toTypedArray()
        private val byName: Map<String, WeaponEffect> = entries.associateBy { it.name }

        /** Returns the [WeaponEffect] for vanilla [index], or `null` if out of range. */
        public fun fromIndex(index: Int): WeaponEffect? =
            if (index in byIndex.indices) byIndex[index] else null

        /** Returns the [WeaponEffect] matching JSON [name], throwing if unknown. */
        public fun fromName(name: String): WeaponEffect =
            byName[name] ?: throw IllegalArgumentException("Unknown weapon effect: $name")
    }
}

/**
 * Support elemental affinity (`UNIT_AFFIN_*`).
 *
 * Spec: `include/bmunit.h`.
 */
public enum class Affinity(
    /** Numeric index matching the vanilla table order. */
    public val index: Int,
) {
    /** No affinity. */
    NONE(0),

    /** Fire affinity. */
    FIRE(1),

    /** Thunder affinity. */
    THUNDER(2),

    /** Wind affinity. */
    WIND(3),

    /** Ice affinity. */
    ICE(4),

    /** Dark affinity. */
    DARK(5),

    /** Light affinity. */
    LIGHT(6),

    /** Anima affinity. */
    ANIMA(7),
    ;

    /** Lookup helpers for [Affinity]. */
    public companion object {
        private val byIndex: Array<Affinity> = entries.toTypedArray()
        private val byName: Map<String, Affinity> = entries.associateBy { it.name }

        /** Returns the [Affinity] for vanilla [index], or `null` if out of range. */
        public fun fromIndex(index: Int): Affinity? =
            if (index in byIndex.indices) byIndex[index] else null

        /** Returns the [Affinity] matching JSON [name], throwing if unknown. */
        public fun fromName(name: String): Affinity =
            byName[name] ?: throw IllegalArgumentException("Unknown affinity: $name")
    }
}

/**
 * Character and class capability flags (`CA_*`).
 *
 * Spec: `include/bmunit.h`.
 */
public enum class UnitAttribute(
    /** Bit position matching the vanilla attribute mask. */
    public val bit: Int,
    /** JSON attribute name used in `data/characters.json` and `data/classes.json`. */
    public val jsonName: String,
) {
    /** Uses mounted rescue aid formula (`25 - con` or `20 - con`). */
    MOUNTED_AID(0, "mounted_aid"),

    /** Can move again after non-combat actions. */
    CANTO(1, "canto"),

    /** Can use the Steal command. */
    STEAL(2, "steal"),

    /** Thief utility (lockpick, fog vision bonus, chests/doors). */
    THIEF(3, "thief"),

    /** Can refresh allies with Dance. */
    DANCE(4, "dance"),

    /** Can refresh allies with Play. */
    PLAY(5, "play"),

    /** Grants +15% critical hit bonus. */
    CRIT_BONUS(6, "crit_bonus"),

    /** Can operate ballistae. */
    BALLISTAE(7, "ballistae"),

    /** Promoted class tier. */
    PROMOTED(8, "promoted"),

    /** Acts as supply convoy access point. */
    SUPPLY(9, "supply"),

    /** Ground-mounted unit. */
    MOUNTED(10, "mounted"),

    /** Wyvern-riding flier. */
    WYVERN(11, "wyvern"),

    /** Pegasus-riding flier. */
    PEGASUS(12, "pegasus"),

    /** Lord character/class. */
    LORD(13, "lord"),

    /** Female unit (affects aid formula and pronouns/animations). */
    FEMALE(14, "female"),

    /** Boss unit flag. */
    BOSS(15, "boss"),

    /** Unlocks items with [ItemAttribute.LOCK_1]. */
    LOCK_1(16, "lock_1"),

    /** Unlocks items with [ItemAttribute.LOCK_2]. */
    LOCK_2(17, "lock_2"),

    /** Unlocks items with [ItemAttribute.LOCK_3] (monster weapons). */
    LOCK_3(18, "lock_3"),

    /** Level cap is 10 instead of 20. */
    MAX_LEVEL_10(19, "max_level_10"),

    /** Cannot be selected by the player. */
    UNSELECTABLE(20, "unselectable"),

    /** Participates in the Pegasus triangle attack. */
    TRIANGLE_ATTACK_PEGASI(21, "triangle_attack_pegasi"),

    /** Participates in the Armor triangle attack. */
    TRIANGLE_ATTACK_ARMORS(22, "triangle_attack_armors"),

    /** Reserved vanilla attribute bit 23. */
    BIT_23(23, "bit_23"),

    /** Immune to Assassin Lethality. */
    NEGATE_LETHALITY(24, "negate_lethality"),

    /** Assassin class (enables Lethality). */
    ASSASSIN(25, "assassin"),

    /** Blocks nearby magic casting. */
    MAGIC_SEAL(26, "magic_seal"),

    /** Can use the Summon command. */
    SUMMON(27, "summon"),

    /** Unlocks items with [ItemAttribute.LOCK_4]. */
    LOCK_4(28, "lock_4"),

    /** Unlocks items with [ItemAttribute.LOCK_5]. */
    LOCK_5(29, "lock_5"),

    /** Unlocks items with [ItemAttribute.LOCK_6]. */
    LOCK_6(30, "lock_6"),

    /** Unlocks items with [ItemAttribute.LOCK_7]. */
    LOCK_7(31, "lock_7"),
    ;

    /** Precomputed single-bit mask (`1 shl bit`). */
    public val mask: Int = 1 shl bit

    /** Lookup helpers for [UnitAttribute]. */
    public companion object {
        private val byJsonName: Map<String, UnitAttribute> = entries.associateBy { it.jsonName }

        /** Returns the [UnitAttribute] for JSON [name], throwing if unknown. */
        public fun fromJsonName(name: String): UnitAttribute =
            byJsonName[name] ?: throw IllegalArgumentException("Unknown unit attribute: $name")
    }
}

/**
 * Map weather condition affecting movement cost tables and visual effects (`WEATHER_*`).
 *
 * Spec: `include/bmmap.h`, `src/bmunit.c`.
 */
public enum class WeatherType(
    /** Numeric weather ID matching the vanilla chapter table. */
    public val id: Int,
    /** Movement-cost table slot: 0 = normal, 1 = rain, 2 = snow. */
    public val moveCostSlot: Int,
) {
    /** Clear weather. */
    FINE(0, 0),

    /** Light snow. */
    SNOW(1, 2),

    /** Heavy snowstorm. */
    SNOWSTORM(2, 2),

    /** Night lighting. */
    NIGHT(3, 0),

    /** Rain. */
    RAIN(4, 1),

    /** Flames/embers. */
    FLAMES(5, 0),

    /** Sandstorm. */
    SANDSTORM(6, 0),

    /** Drifting clouds. */
    CLOUDS(7, 0),
    ;

    /** Lookup helpers for [WeatherType]. */
    public companion object {
        private val byId: Array<WeatherType> = entries.toTypedArray()

        /** Returns the [WeatherType] for numeric [id], defaulting to [FINE] if unknown. */
        public fun fromId(id: Int): WeatherType =
            if (id in byId.indices) byId[id] else FINE
    }
}

/**
 * Classification of an item's effectiveness list so combat rules know whether
 * [ItemAttribute.NEGATE_FLYING] cancels the effectiveness bonus.
 *
 * Spec: `src/bmitem.c`.
 */
public enum class EffectivenessKind {
    /** Weapon has no class effectiveness. */
    NONE,

    /** Effective against flying classes (negated by [ItemAttribute.NEGATE_FLYING]). */
    FLIER,

    /** Effective against flying and monster classes (negated by [ItemAttribute.NEGATE_FLYING]). */
    FLIER_AND_MONSTERS,

    /** Effective against monster classes. */
    MONSTERS,

    /** Effective against another group of classes (armor, horse, dragon, swordsman, custom). */
    OTHER,
    ;

    /** True when carrying an item with [ItemAttribute.NEGATE_FLYING] cancels this effectiveness. */
    public val negatedByFlyingShield: Boolean
        get() = this == FLIER || this == FLIER_AND_MONSTERS

    /** Lookup helpers for [EffectivenessKind]. */
    public companion object {
        private val byName: Map<String, EffectivenessKind> = entries.associateBy { it.name }

        /** Returns the [EffectivenessKind] matching JSON [name], throwing if unknown. */
        public fun fromName(name: String): EffectivenessKind =
            byName[name] ?: throw IllegalArgumentException("Unknown effectiveness kind: $name")
    }
}

/**
 * Chapter map music slots (`MAP_BGM_*`).
 *
 * Spec: `include/chapterdata.h`.
 */
public enum class MapBgmSlot(
    /** Numeric slot index matching the vanilla chapter table order (0..10). */
    public val index: Int,
) {
    /** Player phase theme (`MAP_BGM_BLUE`). */
    BLUE(0),

    /** Enemy phase theme (`MAP_BGM_RED`). */
    RED(1),

    /** Ally/NPC phase theme (`MAP_BGM_GREEN`). */
    GREEN(2),

    /** Alternate player phase slot (`MAP_BGM_BLUE_HECTOR`). */
    BLUE_HECTOR(3),

    /** Alternate enemy phase slot (`MAP_BGM_RED_HECTOR`). */
    RED_HECTOR(4),

    /** Alternate ally/NPC phase slot (`MAP_BGM_GREEN_HECTOR`). */
    GREEN_HECTOR(5),

    /** Victory/late-chapter player and ally theme (`MAP_BGM_BLUE_GREEN_ALT`). */
    BLUE_GREEN_ALT(6),

    /** Victory/late-chapter enemy theme (`MAP_BGM_RED_ALT`). */
    RED_ALT(7),

    /** Alternate prologue theme slot (`MAP_BGM_PROLOGUE_LYN`). */
    PROLOGUE_LYN(8),

    /** Opening/prologue map theme (`MAP_BGM_PROLOGUE`). */
    PROLOGUE(9),

    /** Alternate opening theme slot (`MAP_BGM_PROLOGUE_HECTOR`). */
    PROLOGUE_HECTOR(10),
    ;

    /** Lookup helpers for [MapBgmSlot]. */
    public companion object {
        /** Total number of [MapBgmSlot] entries. */
        public const val COUNT: Int = 11

        private val byIndex: Array<MapBgmSlot> = entries.toTypedArray()

        /** Returns the [MapBgmSlot] for numeric [index], or `null` if out of range. */
        public fun fromIndex(index: Int): MapBgmSlot? =
            if (index in byIndex.indices) byIndex[index] else null
    }
}
