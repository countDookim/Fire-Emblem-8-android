package fe8.data

import gba.vfs.VirtualFileSystem

/**
 * Immutable, compiled repository of Fire Emblem 8 gameplay definitions decoded once at load
 * from the imported ROM or VFS JSON tables (plus optional mod overrides).
 *
 * All indexed lookups are O(1) array reads with **0 B/frame** steady-state allocations.
 * Name lookups are backed by load-time hash maps for mod authors and cross-referencing.
 *
 * Spec: `include/bmitem.h`, `include/bmunit.h`, `include/chapterdata.h`, `src/data_terrains.c`,
 * `src/bmbattle.c`.
 */
public class GameDatabase(
    items: Array<ItemDef>,
    classesById: Array<ClassDef?>,
    charactersById: Array<CharacterDef?>,
    terrains: Array<TerrainDef>,
    private val namedTerrainTables: Map<String, TerrainTable>,
    chaptersByIndex: Array<ChapterDef?>,
    /** Compiled weapon-triangle matchup table. */
    public val weaponTriangle: WeaponTriangleTable = WeaponTriangleTable.VANILLA,
    /** Compiled effectiveness metadata (monster classes and flier-shield groups). */
    public val effectiveness: EffectivenessTable = EffectivenessTable.EMPTY,
) {
    private val itemsByIndex: Array<ItemDef> = items.copyOf()
    private val itemByNameMap: Map<String, ItemDef> = itemsByIndex.associateBy { it.id }

    private val classesTable: Array<ClassDef?> = classesById.copyOf()
    private val classByNameMap: Map<String, ClassDef> =
        classesTable.filterNotNull().associateBy { it.id }

    private val charactersTable: Array<CharacterDef?> = charactersById.copyOf()
    private val characterByNameMap: Map<String, CharacterDef> =
        charactersTable.filterNotNull().associateBy { it.id }

    private val terrainsByIndex: Array<TerrainDef> = terrains.copyOf()
    private val terrainByNameMap: Map<String, TerrainDef> = terrainsByIndex.associateBy { it.id }

    private val chaptersTable: Array<ChapterDef?> = chaptersByIndex.copyOf()
    private val loadedChapterCount: Int = chaptersTable.count { it != null }

    /** Number of item definitions (valid indices are `0 until itemCount`). */
    public val itemCount: Int get() = itemsByIndex.size

    /** Highest valid 1-based class ID (array length is `maxClassId + 1`). */
    public val maxClassId: Int get() = (classesTable.size - 1).coerceAtLeast(0)

    /** Number of non-null class definitions loaded. */
    public val classCount: Int get() = classByNameMap.size

    /** Highest valid 1-based character ID (array length is `maxCharacterId + 1`). */
    public val maxCharacterId: Int get() = (charactersTable.size - 1).coerceAtLeast(0)

    /** Number of non-null character definitions loaded. */
    public val characterCount: Int get() = characterByNameMap.size

    /** Number of terrain definitions (valid indices are `0 until terrainCount`). */
    public val terrainCount: Int get() = terrainsByIndex.size

    /** Highest valid 0-based chapter index (array length is `maxChapterIndex + 1`). */
    public val maxChapterIndex: Int get() = (chaptersTable.size - 1).coerceAtLeast(0)

    /** Number of non-null chapter definitions loaded. */
    public val chapterCount: Int get() = loadedChapterCount

    /** Names of all auxiliary terrain tables loaded from `data/terrains.json`. */
    public val terrainTableNames: Set<String> get() = namedTerrainTables.keys

    /** Returns the [ItemDef] for plain numeric [itemId], or `null` if out of range. */
    public fun item(itemId: Int): ItemDef? =
        if (itemId in itemsByIndex.indices) itemsByIndex[itemId] else null

    /** Returns the [ItemDef] for symbolic [name] (without `ITEM_` prefix), or `null`. */
    public fun itemByName(name: String): ItemDef? = itemByNameMap[name]

    /** Returns the [ClassDef] for 1-based [classId], or `null` for 0 or out of range. */
    public fun characterClass(classId: Int): ClassDef? =
        if (classId in 1 until classesTable.size) classesTable[classId] else null

    /** Returns the [ClassDef] for symbolic [name] (without `CLASS_` prefix), or `null`. */
    public fun classByName(name: String): ClassDef? = classByNameMap[name]

    /** Returns the [CharacterDef] for 1-based [characterId], or `null` for 0 or out of range. */
    public fun character(characterId: Int): CharacterDef? =
        if (characterId in 1 until charactersTable.size) charactersTable[characterId] else null

    /** Returns the [CharacterDef] for symbolic [name] (without `CHARACTER_` prefix), or `null`. */
    public fun characterByName(name: String): CharacterDef? = characterByNameMap[name]

    /** Returns the [TerrainDef] for numeric [terrainId], or `null` if out of range. */
    public fun terrain(terrainId: Int): TerrainDef? =
        if (terrainId in terrainsByIndex.indices) terrainsByIndex[terrainId] else null

    /** Returns the [TerrainDef] for symbolic [name] (without `TERRAIN_` prefix), or `null`. */
    public fun terrainByName(name: String): TerrainDef? = terrainByNameMap[name]

    /** Returns the auxiliary 65-entry [TerrainTable] named [symbol], or `null` if absent. */
    public fun terrainTable(symbol: String): TerrainTable? = namedTerrainTables[symbol]

    /** Returns the [ChapterDef] for 0-based [chapterIndex], or `null` if absent or out of range. */
    public fun chapter(chapterIndex: Int): ChapterDef? =
        if (chapterIndex in chaptersTable.indices) chaptersTable[chapterIndex] else null

    /**
     * Returns true if [itemId] is effective against [targetClassId].
     *
     * Note: flying-shield negation ([ItemAttribute.NEGATE_FLYING]) is checked by combat rules
     * using [ItemDef.effectivenessKind] (`negatedByFlyingShield`).
     */
    public fun isEffectiveAgainst(itemId: Int, targetClassId: Int): Boolean {
        if (targetClassId <= 0) return false
        val def = item(itemId) ?: return false
        return def.isEffectiveAgainst(targetClassId)
    }

    /** Returns true if [classId] is treated as a monster class (for Bishop Slayer). */
    public fun isMonsterClass(classId: Int): Boolean = effectiveness.isMonsterClass(classId)

    /**
     * Convenience lookup returning the movement cost for [classId] on [terrainId] under [weather],
     * or `-1` if the class or terrain is out of range.
     */
    public fun moveCost(
        classId: Int,
        terrainId: Int,
        weather: WeatherType = WeatherType.FINE,
    ): Int = characterClass(classId)?.moveCost(terrainId, weather) ?: -1

    /** Internal raw table accessors used by same-module loaders when applying overlays. */
    internal val rawItems: Array<ItemDef> get() = itemsByIndex
    internal val rawClasses: Array<ClassDef?> get() = classesTable
    internal val rawCharacters: Array<CharacterDef?> get() = charactersTable
    internal val rawTerrains: Array<TerrainDef> get() = terrainsByIndex
    internal val rawTerrainTables: Map<String, TerrainTable> get() = namedTerrainTables
    internal val rawChapters: Array<ChapterDef?> get() = chaptersTable

    /** Loaders for [GameDatabase]. */
    public companion object {
        /**
         * Loads and compiles a [GameDatabase] from [vfs] (`data/` tables plus any optional
         * mod override files under `data/overrides/`).
         *
         * When `data/combat_tables.json` is absent, [defaultWeaponTriangle] and
         * [defaultEffectiveness] supply the baseline combat metadata (used by
         * `RomGameDatabaseLoader` to pass ROM-decoded defaults without embedding game data).
         */
        public fun load(
            vfs: VirtualFileSystem,
            defaultWeaponTriangle: WeaponTriangleTable = WeaponTriangleTable.VANILLA,
            defaultEffectiveness: EffectivenessTable = EffectivenessTable.EMPTY,
        ): GameDatabase = VfsGameDatabaseLoader.load(
            vfs = vfs,
            defaultWeaponTriangle = defaultWeaponTriangle,
            defaultEffectiveness = defaultEffectiveness,
        )
    }
}
