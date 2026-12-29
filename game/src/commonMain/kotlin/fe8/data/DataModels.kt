package fe8.data

/**
 * Immutable block of combat and utility stats used for character/class bases, class caps,
 * promotion gains, and carried-item stat bonuses.
 */
public class UnitStats(
    /** Maximum HP. */
    public val hp: Int = 0,
    /** Strength or Magic (`pow`). */
    public val pow: Int = 0,
    /** Skill. */
    public val skl: Int = 0,
    /** Speed. */
    public val spd: Int = 0,
    /** Defense. */
    public val def: Int = 0,
    /** Resistance. */
    public val res: Int = 0,
    /** Luck. */
    public val lck: Int = 0,
    /** Constitution (build). */
    public val con: Int = 0,
    /** Movement range in tiles. */
    public val mov: Int = 0,
) {
    /** Returns a copy with any provided field replaced. */
    public fun copy(
        hp: Int = this.hp,
        pow: Int = this.pow,
        skl: Int = this.skl,
        spd: Int = this.spd,
        def: Int = this.def,
        res: Int = this.res,
        lck: Int = this.lck,
        con: Int = this.con,
        mov: Int = this.mov,
    ): UnitStats = UnitStats(hp, pow, skl, spd, def, res, lck, con, mov)

    /** Returns true if [other] is a [UnitStats] with identical stat values. */
    override fun equals(other: Any?): Boolean =
        this === other || (other is UnitStats &&
            hp == other.hp && pow == other.pow && skl == other.skl && spd == other.spd &&
            def == other.def && res == other.res && lck == other.lck && con == other.con &&
            mov == other.mov)

    /** Returns a hash code computed from all nine stat fields. */
    override fun hashCode(): Int {
        var r = hp
        r = 31 * r + pow
        r = 31 * r + skl
        r = 31 * r + spd
        r = 31 * r + def
        r = 31 * r + res
        r = 31 * r + lck
        r = 31 * r + con
        r = 31 * r + mov
        return r
    }

    /** Formats all nine stat values for debugging. */
    override fun toString(): String =
        "UnitStats(hp=$hp, pow=$pow, skl=$skl, spd=$spd, def=$def, res=$res, " +
            "lck=$lck, con=$con, mov=$mov)"

    /** Shared defaults. */
    public companion object {
        /** All-zero stats instance (used when an item grants no stat bonuses). */
        public val ZERO: UnitStats = UnitStats()
    }
}

/**
 * Immutable percentage growth rates for the seven level-up stats.
 */
public class GrowthRates(
    /** HP growth percentage. */
    public val hp: Int = 0,
    /** Strength/Magic growth percentage. */
    public val pow: Int = 0,
    /** Skill growth percentage. */
    public val skl: Int = 0,
    /** Speed growth percentage. */
    public val spd: Int = 0,
    /** Defense growth percentage. */
    public val def: Int = 0,
    /** Resistance growth percentage. */
    public val res: Int = 0,
    /** Luck growth percentage. */
    public val lck: Int = 0,
) {
    /**
     * Returns the growth percentage for stat slot [index] in level-up order
     * (0 = hp, 1 = pow, 2 = skl, 3 = spd, 4 = def, 5 = res, 6 = lck).
     */
    public operator fun get(index: Int): Int = when (index) {
        0 -> hp
        1 -> pow
        2 -> skl
        3 -> spd
        4 -> def
        5 -> res
        6 -> lck
        else -> throw IndexOutOfBoundsException("Growth stat index out of range: $index")
    }

    /** Returns true if [other] is a [GrowthRates] with identical growth percentages. */
    override fun equals(other: Any?): Boolean =
        this === other || (other is GrowthRates &&
            hp == other.hp && pow == other.pow && skl == other.skl && spd == other.spd &&
            def == other.def && res == other.res && lck == other.lck)

    /** Returns a hash code computed from all seven growth fields. */
    override fun hashCode(): Int {
        var r = hp
        r = 31 * r + pow
        r = 31 * r + skl
        r = 31 * r + spd
        r = 31 * r + def
        r = 31 * r + res
        r = 31 * r + lck
        return r
    }

    /** Formats all seven growth percentages for debugging. */
    override fun toString(): String =
        "GrowthRates(hp=$hp, pow=$pow, skl=$skl, spd=$spd, def=$def, res=$res, lck=$lck)"

    /** Shared defaults. */
    public companion object {
        /** All-zero growth rates instance. */
        public val ZERO: GrowthRates = GrowthRates()
    }
}

/**
 * Immutable weapon experience values for the 8 ranked weapon types (sword through dark).
 *
 * Backing storage is a private primitive array for zero-allocation O(1) lookups.
 */
public class WeaponRanks(values: IntArray) {
    private val data: IntArray = values.copyOf(WeaponType.RANK_SLOT_COUNT)

    /** Returns the base weapon experience for [type], or 0 for non-ranked types. */
    public operator fun get(type: WeaponType): Int = get(type.index)

    /** Returns the base weapon experience for raw weapon type index [index], or 0 if unranked. */
    public operator fun get(index: Int): Int =
        if (index in 0 until WeaponType.RANK_SLOT_COUNT) data[index] else 0

    /** Returns true if [other] is a [WeaponRanks] with identical rank experience values. */
    override fun equals(other: Any?): Boolean =
        this === other || (other is WeaponRanks && data.contentEquals(other.data))

    /** Returns a hash code derived from the backing weapon rank array. */
    override fun hashCode(): Int = data.contentHashCode()

    /** Shared defaults. */
    public companion object {
        /** All-zero weapon ranks instance. */
        public val ZERO: WeaponRanks = WeaponRanks(IntArray(WeaponType.RANK_SLOT_COUNT))
    }
}

/**
 * Immutable 65-entry terrain-indexed signed integer table (movement cost, avoid, def, res, etc.).
 *
 * Backing storage is a private [IntArray] for zero-allocation O(1) lookups.
 */
public class TerrainTable(values: IntArray) {
    private val data: IntArray = values.copyOf()

    /** Number of terrain slots in this table (65 in vanilla FE8). */
    public val size: Int get() = data.size

    /** Returns the value for [terrainId]. */
    public operator fun get(terrainId: Int): Int = data[terrainId]

    /** Returns true if [other] is a [TerrainTable] with identical per-terrain values. */
    override fun equals(other: Any?): Boolean =
        this === other || (other is TerrainTable && data.contentEquals(other.data))

    /** Returns a hash code derived from the backing terrain table array. */
    override fun hashCode(): Int = data.contentHashCode()

    /** Shared defaults. */
    public companion object {
        /** Standard terrain count (`TERRAIN_COUNT`). */
        public const val TERRAIN_COUNT: Int = 65

        /** Empty 0-length table returned when an optional terrain table is absent. */
        public val EMPTY: TerrainTable = TerrainTable(IntArray(0))
    }
}

/**
 * One support partner definition for a [CharacterDef].
 *
 * Spec: `include/bmreliance.h`.
 */
public data class SupportEntry(
    /** Symbolic partner character ID (without `CHARACTER_` prefix). */
    public val partnerName: String,
    /** Numeric partner character ID (1-based; 0 if unresolved). */
    public val partnerId: Int,
    /** Starting support points. */
    public val baseExp: Int,
    /** Support points gained per adjacent turn. */
    public val growth: Int,
)

/**
 * One battle-animation mapping entry attached to a [ClassDef].
 *
 * Spec: `src/banim-ekrcmd.c`.
 */
public data class BattleAnimEntry(
    /** Weapon type matched by this entry, or `null` when keyed by a specific item. */
    public val weaponType: WeaponType?,
    /** Symbolic item ID matched by this entry, or `null` when keyed by [weaponType]. */
    public val itemName: String?,
    /** Resolved numeric item ID when keyed by [itemName], or 0. */
    public val itemId: Int,
    /** Battle animation index. */
    public val animId: Int,
)

/**
 * Immutable typed definition of an item or weapon (`data/items.json`).
 *
 * Spec: `include/bmitem.h`, `src/bmitem.c`.
 */
public class ItemDef(
    /** Numeric item index (0 = empty/none). */
    public val index: Int,
    /** Symbolic item ID (without `ITEM_` prefix). */
    public val id: String,
    /** Text ID for the item's display name. */
    public val nameTextId: Int,
    /** Text ID for the item's help description. */
    public val descTextId: Int,
    /** Text ID shown when using the item (0 = none). */
    public val useDescTextId: Int,
    /** Weapon or item category. */
    public val weaponType: WeaponType,
    /** Precomputed bitmask of [ItemAttribute] flags. */
    public val attributeMask: Int,
    /** Stat bonuses granted while carried (or [UnitStats.ZERO] if none). */
    public val statBonuses: UnitStats,
    /** Raw effectiveness class IDs (empty when the item has no class effectiveness). */
    effectiveAgainst: IntArray,
    /** Classification of effectiveness (used for flying-shield negation). */
    public val effectivenessKind: EffectivenessKind,
    /** Maximum durability stored in the definition (0 for unbreakable/non-consumable). */
    public val maxUses: Int,
    /** Base weapon might. */
    public val might: Int,
    /** Base weapon hit rate. */
    public val hit: Int,
    /** Weapon weight (compared against constitution for attack speed). */
    public val weight: Int,
    /** Base critical rate. */
    public val crit: Int,
    /** Minimum attack or use range in tiles. */
    public val minRange: Int,
    /**
     * Maximum attack or use range in tiles.
     *
     * A value of `0` with positive [minRange] indicates dynamic `max(mag / 2, 5)` range
     * (Spec: `src/bmunit.c` `GetUnitMagBy2Range`).
     */
    public val maxRange: Int,
    /** Gold cost per durability point. */
    public val costPerUse: Int,
    /** Required weapon experience to wield/use this item. */
    public val rankExp: Int,
    /** Icon sheet index. */
    public val iconId: Int,
    /** Item/staff use-effect identifier. */
    public val useEffect: Int,
    /** On-hit weapon effect. */
    public val weaponEffect: WeaponEffect,
    /** Weapon experience awarded per hit or use. */
    public val weaponExp: Int,
) {
    private val effectiveClassIds: IntArray = effectiveAgainst.copyOf()

    /** Internal raw backing array used by same-module loaders when patching overrides. */
    internal val rawEffectiveClassIds: IntArray get() = effectiveClassIds

    /** Number of class IDs this item is effective against. */
    public val effectiveAgainstCount: Int get() = effectiveClassIds.size

    /** Returns the effective target class ID at [position]. */
    public fun effectiveAgainstAt(position: Int): Int = effectiveClassIds[position]

    /** Returns true if [classId] is in this item's effectiveness list (zero allocation). */
    public fun isEffectiveAgainst(classId: Int): Boolean {
        for (i in effectiveClassIds.indices) {
            if (effectiveClassIds[i] == classId) return true
        }
        return false
    }

    /** True if this item carries [attribute]. */
    public fun hasAttribute(attribute: ItemAttribute): Boolean =
        (attributeMask and attribute.mask) != 0

    /** True if this item is an equippable weapon. */
    public val isWeapon: Boolean get() = hasAttribute(ItemAttribute.WEAPON)

    /** True if this item is magic (blocked by Silence/Magic Seal). */
    public val isMagic: Boolean get() = hasAttribute(ItemAttribute.MAGIC)

    /** True if this item is a staff. */
    public val isStaff: Boolean get() = hasAttribute(ItemAttribute.STAFF)

    /** True if this item has infinite durability. */
    public val isUnbreakable: Boolean get() = hasAttribute(ItemAttribute.UNBREAKABLE)

    /** True if this item cannot be sold in shops. */
    public val isUnsellable: Boolean get() = hasAttribute(ItemAttribute.UNSELLABLE)

    /** True if this weapon strikes twice per round. */
    public val isBrave: Boolean get() = hasAttribute(ItemAttribute.BRAVE)

    /** True if this weapon targets resistance instead of defense. */
    public val dealsMagicDamage: Boolean get() = hasAttribute(ItemAttribute.MAGIC_DAMAGE)

    /** True if this weapon cannot be countered. */
    public val isUncounterable: Boolean get() = hasAttribute(ItemAttribute.UNCOUNTERABLE)

    /** True if this weapon reverses and doubles weapon triangle bonuses. */
    public val reversesTriangle: Boolean get() = hasAttribute(ItemAttribute.REVERSE_TRIANGLE)

    /** True if carrying this item negates flier effectiveness. */
    public val negatesFlyingEffectiveness: Boolean get() = hasAttribute(ItemAttribute.NEGATE_FLYING)

    /** True if carrying this item prevents incoming critical strikes. */
    public val negatesCrit: Boolean get() = hasAttribute(ItemAttribute.NEGATE_CRIT)

    /** True if this weapon ignores target defense/resistance. */
    public val negatesDefense: Boolean get() = hasAttribute(ItemAttribute.NEGATE_DEFENSE)

    /** True if this item is sealed unless unsealed for the wielding unit. */
    public val isUnusable: Boolean get() = hasAttribute(ItemAttribute.UNUSABLE)

    /**
     * True when the item's maximum range scales dynamically as `max(mag / 2, 5)`
     * (represented by a positive [minRange] paired with `maxRange == 0`).
     *
     * Spec: `src/bmunit.c` `GetUnitMagBy2Range`.
     */
    public val isDynamicMagRange: Boolean get() = minRange > 0 && maxRange == 0

    /** True when the item affects the entire map (`minRange == 15 && maxRange == 15`). */
    public val isTotalMapRange: Boolean get() = minRange == 15 && maxRange == 15

    /**
     * Returns true if [distance] falls within this item's usable range for a wielder with [mag].
     *
     * Total-map items match every non-negative distance. Dynamic `Mag / 2` items enforce a
     * minimum maximum range of [MIN_DYNAMIC_MAG_RANGE] (`5`) tiles
     * (Spec: `src/bmunit.c` `GetUnitMagBy2Range`).
     */
    public fun coversRange(distance: Int, mag: Int = 0): Boolean = when {
        distance < 0 -> false
        isTotalMapRange -> true
        isDynamicMagRange -> {
            val effectiveMax = maxOf(mag / 2, MIN_DYNAMIC_MAG_RANGE, minRange)
            distance in minRange..effectiveMax
        }
        else -> distance in minRange..maxRange
    }

    /** Total gold value for an item with [usesLeft] durability remaining. */
    public fun costForUses(usesLeft: Int): Int =
        if (isUnbreakable) costPerUse else costPerUse * usesLeft

    /** Returns a short debug label identifying this item definition. */
    override fun toString(): String = "ItemDef(index=$index, id=$id, type=$weaponType)"

    /** Constants for [ItemDef] range semantics. */
    public companion object {
        /**
         * Minimum maximum range (in tiles) for dynamic `Mag / 2` staves.
         *
         * Spec: `src/bmunit.c` `GetUnitMagBy2Range`.
         */
        public const val MIN_DYNAMIC_MAG_RANGE: Int = 5
    }
}

/**
 * Immutable typed definition of a unit class (`data/classes.json`).
 *
 * Spec: `include/bmunit.h`.
 */
public class ClassDef(
    /** 1-based numeric class ID. */
    public val classId: Int,
    /** Symbolic class ID (without `CLASS_` prefix). */
    public val id: String,
    /** Text ID for the class name. */
    public val nameTextId: Int,
    /** Text ID for the class description. */
    public val descTextId: Int,
    /** Symbolic ID of the default promoted class, or `null` if unpromoted/final. */
    public val promotionName: String?,
    /** Resolved 1-based ID of the default promoted class, or 0 if none. */
    public val promotionClassId: Int,
    /** Standard map sprite (SMS) ID. */
    public val mapSpriteId: Int,
    /** True if the class uses the slow walking speed on the map. */
    public val slowWalking: Boolean,
    /** Default portrait ID when a character has none. */
    public val defaultPortraitId: Int,
    /** Sort order value for unit lists. */
    public val sortOrder: Int,
    /** Class base stats (hp, pow, skl, spd, def, res, con, mov). */
    public val bases: UnitStats,
    /** Class stat caps (hp, pow, skl, spd, def, res, con). */
    public val caps: UnitStats,
    /** Relative power factor used by EXP calculations. */
    public val relativePower: Int,
    /** Class growth rates (used for generic/enemy autoleveling). */
    public val growths: GrowthRates,
    /** Stat gains applied on promotion (hp, pow, skl, spd, def, res). */
    public val promotionGains: UnitStats,
    /** Precomputed bitmask of [UnitAttribute] flags. */
    public val attributeMask: Int,
    /** Base weapon ranks granted by this class. */
    public val baseRanks: WeaponRanks,
    /** Battle animation lookup entries. */
    public val battleAnims: List<BattleAnimEntry>,
    /** Movement costs in clear/normal weather. */
    public val moveCostNormal: TerrainTable,
    /** Movement costs in rain. */
    public val moveCostRain: TerrainTable,
    /** Movement costs in snow/snowstorm. */
    public val moveCostSnow: TerrainTable,
    /** Terrain avoid bonuses indexed by terrain ID. */
    public val terrainAvoid: TerrainTable,
    /** Terrain defense bonuses indexed by terrain ID. */
    public val terrainDefense: TerrainTable,
    /** Terrain resistance bonuses indexed by terrain ID. */
    public val terrainResistance: TerrainTable,
) {
    /** True if this class carries [attribute]. */
    public fun hasAttribute(attribute: UnitAttribute): Boolean =
        (attributeMask and attribute.mask) != 0

    /** True if this is a promoted class. */
    public val isPromoted: Boolean get() = hasAttribute(UnitAttribute.PROMOTED)

    /** True if this is a flying class (pegasus or wyvern). */
    public val isFlier: Boolean
        get() = hasAttribute(UnitAttribute.PEGASUS) || hasAttribute(UnitAttribute.WYVERN)

    /** True if this class is ground-mounted. */
    public val isMounted: Boolean get() = hasAttribute(UnitAttribute.MOUNTED)

    /** True if this class is flagged as a boss. */
    public val isBoss: Boolean get() = hasAttribute(UnitAttribute.BOSS)

    /** True if this class has the female attribute. */
    public val isFemale: Boolean get() = hasAttribute(UnitAttribute.FEMALE)

    /** Returns the movement cost table matching [weather]. */
    public fun moveCostTable(weather: WeatherType): TerrainTable = when (weather.moveCostSlot) {
        1 -> moveCostRain
        2 -> moveCostSnow
        else -> moveCostNormal
    }

    /** Returns the movement cost for [terrainId] under [weather], or -1 if impassable/absent. */
    public fun moveCost(terrainId: Int, weather: WeatherType = WeatherType.FINE): Int {
        val table = moveCostTable(weather)
        return if (terrainId in 0 until table.size) table[terrainId] else -1
    }

    /** Returns a short debug label identifying this class definition. */
    override fun toString(): String = "ClassDef(classId=$classId, id=$id)"
}

/**
 * Immutable typed definition of a character (`data/characters.json`).
 *
 * Spec: `include/bmunit.h`.
 */
public class CharacterDef(
    /** 1-based numeric character ID. */
    public val characterId: Int,
    /** Symbolic character ID (without `CHARACTER_` prefix). */
    public val id: String,
    /** Text ID for the character name. */
    public val nameTextId: Int,
    /** Text ID for the character description. */
    public val descTextId: Int,
    /** Symbolic default class ID, or `null` if none. */
    public val defaultClassName: String?,
    /** Resolved 1-based default class ID, or 0 if none. */
    public val defaultClassId: Int,
    /** Main portrait ID. */
    public val portraitId: Int,
    /** Mini portrait/mug ID. */
    public val miniPortraitId: Int,
    /** Support elemental affinity. */
    public val affinity: Affinity,
    /** Sort order value for unit lists. */
    public val sortOrder: Int,
    /** Starting/base level. */
    public val baseLevel: Int,
    /** Personal base stat modifiers (added to class bases). */
    public val bases: UnitStats,
    /** Personal base weapon ranks. */
    public val baseRanks: WeaponRanks,
    /** Personal stat growth rates. */
    public val growths: GrowthRates,
    /** Precomputed bitmask of [UnitAttribute] flags. */
    public val attributeMask: Int,
    /** Support partner definitions. */
    public val supports: List<SupportEntry>,
    /** Village visit dialogue group identifier. */
    public val visitGroup: Int,
) {
    /** True if this character carries [attribute]. */
    public fun hasAttribute(attribute: UnitAttribute): Boolean =
        (attributeMask and attribute.mask) != 0

    /** Returns a short debug label identifying this character definition. */
    override fun toString(): String = "CharacterDef(characterId=$characterId, id=$id)"
}

/**
 * Immutable typed definition of a terrain tile type (`data/terrains.json`).
 *
 * Spec: `src/data_terrains.c`, `src/bmmap.c`.
 */
public class TerrainDef(
    /** Numeric terrain ID (0..64). */
    public val terrainId: Int,
    /** Symbolic terrain ID (without `TERRAIN_` prefix). */
    public val id: String,
    /** Percentage of max HP healed at the start of the unit's turn. */
    public val healAmountPercent: Int,
    /** True if standing on this terrain cures status ailments at turn start. */
    public val healsStatus: Boolean,
) {
    /** Returns a short debug label identifying this terrain definition. */
    override fun toString(): String = "TerrainDef(terrainId=$terrainId, id=$id)"
}

/**
 * Asset-table indices describing a chapter's map graphics, layout, animations, and changes.
 */
public data class ChapterMapAssets(
    /** Primary tileset graphics asset ID. */
    public val obj1Id: Int,
    /** Optional secondary tileset graphics asset ID. */
    public val obj2Id: Int,
    /** Tileset palette asset ID. */
    public val paletteId: Int,
    /** Metatile/terrain configuration asset ID. */
    public val tileConfigId: Int,
    /** Main map layout asset ID. */
    public val mainLayerId: Int,
    /** Animated tile graphics asset ID. */
    public val objAnimId: Int,
    /** Animated tile palette asset ID. */
    public val paletteAnimId: Int,
    /** Map-change tiles asset ID. */
    public val changeLayerId: Int,
)

/**
 * Immutable typed definition of a chapter (`data/chapters.json`).
 *
 * Spec: `include/chapterdata.h`, `src/chapterdata.c`.
 */
public class ChapterDef(
    /** 0-based chapter index (`gPlaySt.chapterIndex`). */
    public val chapterIndex: Int,
    /** Internal debug/identifier name from the chapter table, if present. */
    public val internalName: String?,
    /** Map resource indices into the chapter asset table. */
    public val mapAssets: ChapterMapAssets,
    /** Starting fog-of-war vision range (0 = no fog). */
    public val initialFogLevel: Int,
    /** True if the chapter uses a battle preparations screen. */
    public val hasPrepScreen: Boolean,
    /** Chapter title banner graphic ID. */
    public val titleGraphicId: Int,
    /** Starting camera tile column. */
    public val initialCameraX: Int,
    /** Starting camera tile row. */
    public val initialCameraY: Int,
    /** Initial weather condition. */
    public val initialWeather: WeatherType,
    /** Battle background tileset index. */
    public val battleTileSet: Int,
    /** Enemy level reduction in Easy mode. */
    public val easyModeLevelMalus: Int,
    /** Enemy level bonus in Difficult/Hard mode. */
    public val difficultModeLevelBonus: Int,
    /** Enemy level reduction in Normal mode. */
    public val normalModeLevelMalus: Int,
    /** Starting HP of cracked walls on the map. */
    public val mapCrackedWallHealth: Int,
    /** Text ID for the chapter title. */
    public val titleTextId: Int,
    /** Event data asset ID for this chapter. */
    public val mapEventDataId: Int,
    /** World map event index triggered around this chapter. */
    public val worldMapEventId: Int,
    /** Preparations screen layout number. */
    public val prepScreenNumber: Int,
    /** World map merchant tile X coordinate. */
    public val merchantPosX: Int,
    /** World map merchant tile Y coordinate. */
    public val merchantPosY: Int,
    /** Remaining enemy threshold that switches player-phase music to the victory theme. */
    public val victorySongEnemyThreshold: Int,
    /** True if the chapter intro fades to black instead of cross-fading. */
    public val fadeToBlack: Boolean,
    /** Text ID for the objective line on the chapter status screen. */
    public val statusObjectiveTextId: Int,
    /** Text ID for the short objective window on the map. */
    public val goalWindowTextId: Int,
    /** Objective window mode/data type identifier. */
    public val goalWindowDataType: Int,
    /** Target turn count for defend/survive objective windows. */
    public val goalWindowEndTurnNumber: Int,
    /** Character ID that must be protected (for defend objectives). */
    public val protectCharacterId: Int,
    /** Destination tile X coordinate (for arrive/escape objectives). */
    public val destPosX: Int,
    /** Destination tile Y coordinate (for arrive/escape objectives). */
    public val destPosY: Int,
    bgmIds: IntArray,
    tacticsNormal: IntArray,
    tacticsHard: IntArray,
    expNormal: IntArray,
    expHard: IntArray,
    private val fundsGoldNormal: Long,
    private val fundsGoldHard: Long,
) {
    private val bgmTable: IntArray = bgmIds.copyOf(BGM_SLOTS)
    private val tacticsTurnsNormal: IntArray = tacticsNormal.copyOf(RANK_COUNT)
    private val tacticsTurnsHard: IntArray = tacticsHard.copyOf(RANK_COUNT)
    private val expThresholdsNormal: IntArray = expNormal.copyOf(RANK_COUNT)
    private val expThresholdsHard: IntArray = expHard.copyOf(RANK_COUNT)

    /** Internal raw backing arrays used by same-module loaders when applying overrides. */
    internal val rawBgmIds: IntArray get() = bgmTable
    internal val rawTacticsNormal: IntArray get() = tacticsTurnsNormal
    internal val rawTacticsHard: IntArray get() = tacticsTurnsHard
    internal val rawExpNormal: IntArray get() = expThresholdsNormal
    internal val rawExpHard: IntArray get() = expThresholdsHard
    internal val rawFundsGoldNormal: Long get() = fundsGoldNormal
    internal val rawFundsGoldHard: Long get() = fundsGoldHard

    /** Returns the song ID configured for [slot], or [NO_BGM] if no song is assigned. */
    public fun bgmId(slot: MapBgmSlot): Int = bgmTable[slot.index]

    /** Returns true if a song is assigned for [slot]. */
    public fun hasBgm(slot: MapBgmSlot): Boolean = bgmTable[slot.index] != NO_BGM

    /**
     * Returns the turn limit for tactics [rank] (`0 = D .. 3 = A`).
     */
    public fun tacticsTurnLimit(rank: Int, hard: Boolean): Int {
        require(rank in 0 until RANK_COUNT) { "Rank index out of range: $rank" }
        return if (hard) tacticsTurnsHard[rank] else tacticsTurnsNormal[rank]
    }

    /**
     * Returns the experience threshold for experience [rank] (`0 = D .. 3 = A`).
     */
    public fun expRankThreshold(rank: Int, hard: Boolean): Int {
        require(rank in 0 until RANK_COUNT) { "Rank index out of range: $rank" }
        return if (hard) expThresholdsHard[rank] else expThresholdsNormal[rank]
    }

    /** Returns the gold value threshold for the funds ranking. */
    public fun fundsRankGold(hard: Boolean): Long =
        if (hard) fundsGoldHard else fundsGoldNormal

    /** Returns a short debug label identifying this chapter definition. */
    override fun toString(): String = "ChapterDef(index=$chapterIndex, name=$internalName)"

    /** Table dimension and sentinel constants for [ChapterDef]. */
    public companion object {
        /** Number of `MAP_BGM_*` music slots per chapter. */
        public const val BGM_SLOTS: Int = MapBgmSlot.COUNT

        /** Primitive sentinel returned by [bgmId] when no song is configured for a slot. */
        public const val NO_BGM: Int = -1

        /** Number of ranking tiers (`D`, `C`, `B`, `A`). */
        public const val RANK_COUNT: Int = 4
    }
}

/**
 * One directed matchup rule in the weapon triangle.
 *
 * Spec: `src/bmbattle.c` (`sWeaponTriangleRules`).
 */
public data class WeaponTriangleRule(
    /** Attacker's weapon type. */
    public val attackerType: WeaponType,
    /** Defender's weapon type. */
    public val defenderType: WeaponType,
    /** Hit bonus (or penalty if negative) applied to the attacker. */
    public val hitBonus: Int,
    /** Damage bonus (or penalty if negative) applied to the attacker. */
    public val damageBonus: Int,
)

/**
 * Compiled weapon-triangle matchup table offering O(1), zero-allocation lookups.
 *
 * Spec: `src/bmbattle.c` (`sWeaponTriangleRules`).
 */
public class WeaponTriangleTable(
    /** Ordered list of matchup rules that compiled this table. */
    public val rules: List<WeaponTriangleRule>,
) {
    private val hitMatrix = IntArray(WeaponType.COUNT * WeaponType.COUNT)
    private val dmgMatrix = IntArray(WeaponType.COUNT * WeaponType.COUNT)

    init {
        for (rule in rules) {
            val idx = rule.attackerType.index * WeaponType.COUNT + rule.defenderType.index
            hitMatrix[idx] = rule.hitBonus
            dmgMatrix[idx] = rule.damageBonus
        }
    }

    /** Hit bonus for [attacker] facing [defender] (0 if neutral). */
    public fun hitBonus(attacker: WeaponType, defender: WeaponType): Int =
        hitBonus(attacker.index, defender.index)

    /** Hit bonus for raw weapon type indices [attackerIndex] vs [defenderIndex] (0 if neutral). */
    public fun hitBonus(attackerIndex: Int, defenderIndex: Int): Int {
        if (attackerIndex !in 0 until WeaponType.COUNT ||
            defenderIndex !in 0 until WeaponType.COUNT
        ) {
            return 0
        }
        return hitMatrix[attackerIndex * WeaponType.COUNT + defenderIndex]
    }

    /** Damage bonus for [attacker] facing [defender] (0 if neutral). */
    public fun damageBonus(attacker: WeaponType, defender: WeaponType): Int =
        damageBonus(attacker.index, defender.index)

    /** Damage bonus for weapon indices [attackerIndex] vs [defenderIndex] (0 if neutral). */
    public fun damageBonus(attackerIndex: Int, defenderIndex: Int): Int {
        if (attackerIndex !in 0 until WeaponType.COUNT ||
            defenderIndex !in 0 until WeaponType.COUNT
        ) {
            return 0
        }
        return dmgMatrix[attackerIndex * WeaponType.COUNT + defenderIndex]
    }

    /** Standard Fire Emblem weapon and magic triangle defaults. */
    public companion object {
        /** Vanilla Fire Emblem 8 physical and magic triangle rules (±15 hit, ±1 damage). */
        public val VANILLA: WeaponTriangleTable = WeaponTriangleTable(
            listOf(
                WeaponTriangleRule(WeaponType.SWORD, WeaponType.LANCE, -15, -1),
                WeaponTriangleRule(WeaponType.SWORD, WeaponType.AXE, +15, +1),
                WeaponTriangleRule(WeaponType.LANCE, WeaponType.AXE, -15, -1),
                WeaponTriangleRule(WeaponType.LANCE, WeaponType.SWORD, +15, +1),
                WeaponTriangleRule(WeaponType.AXE, WeaponType.SWORD, -15, -1),
                WeaponTriangleRule(WeaponType.AXE, WeaponType.LANCE, +15, +1),
                WeaponTriangleRule(WeaponType.ANIMA, WeaponType.DARK, -15, -1),
                WeaponTriangleRule(WeaponType.ANIMA, WeaponType.LIGHT, +15, +1),
                WeaponTriangleRule(WeaponType.LIGHT, WeaponType.ANIMA, -15, -1),
                WeaponTriangleRule(WeaponType.LIGHT, WeaponType.DARK, +15, +1),
                WeaponTriangleRule(WeaponType.DARK, WeaponType.LIGHT, -15, -1),
                WeaponTriangleRule(WeaponType.DARK, WeaponType.ANIMA, +15, +1),
            ),
        )
    }
}

/**
 * Compiled effectiveness metadata providing O(1), zero-allocation checks for
 * monster classes (Bishop Slayer) and flier-shield-negated effectiveness groups.
 *
 * Spec: `src/bmitem.c` (`IsItemEffectiveAgainst`, `IsUnitEffectiveAgainst`).
 */
public class EffectivenessTable(
    monsterClasses: IntArray,
    flierClasses: IntArray = IntArray(0),
    flierAndMonsterClasses: IntArray = IntArray(0),
    maxClassId: Int = 255,
) {
    private val monsterFlags = BooleanArray(maxClassId + 1).apply {
        for (id in monsterClasses) if (id in indices) this[id] = true
    }
    private val monsterClassIds: IntArray = monsterClasses.copyOf()
    private val flierClassIds: IntArray = flierClasses.copyOf()
    private val flierAndMonsterClassIds: IntArray = flierAndMonsterClasses.copyOf()

    /** Internal raw backing arrays used by same-module loaders when merging overrides. */
    internal val rawMonsterClassIds: IntArray get() = monsterClassIds
    internal val rawFlierClassIds: IntArray get() = flierClassIds
    internal val rawFlierAndMonsterClassIds: IntArray get() = flierAndMonsterClassIds
    internal val maxTrackedClassId: Int get() = monsterFlags.size - 1

    /** Number of monster class IDs registered (used for Bishop Slayer). */
    public val monsterClassCount: Int get() = monsterClassIds.size

    /** Returns true if [classId] is treated as a monster class for Slayer effectiveness. */
    public fun isMonsterClass(classId: Int): Boolean =
        classId in monsterFlags.indices && monsterFlags[classId]

    /**
     * Classifies an item's effectiveness class list [classIds] into an [EffectivenessKind]
     * so combat rules know when [ItemAttribute.NEGATE_FLYING] cancels it.
     */
    public fun classify(classIds: IntArray): EffectivenessKind = when {
        classIds.isEmpty() -> EffectivenessKind.NONE
        flierClassIds.isNotEmpty() && classIds.contentEquals(flierClassIds) ->
            EffectivenessKind.FLIER
        flierAndMonsterClassIds.isNotEmpty() && classIds.contentEquals(flierAndMonsterClassIds) ->
            EffectivenessKind.FLIER_AND_MONSTERS
        monsterClassIds.isNotEmpty() && classIds.contentEquals(monsterClassIds) ->
            EffectivenessKind.MONSTERS
        else -> EffectivenessKind.OTHER
    }

    /** Shared defaults. */
    public companion object {
        /** Empty effectiveness metadata instance (used when no combat metadata is loaded). */
        public val EMPTY: EffectivenessTable = EffectivenessTable(IntArray(0))
    }
}
