package fe8.data.loader

import fe8.data.Affinity
import fe8.data.BattleAnimEntry
import fe8.data.ChapterDef
import fe8.data.ChapterMapAssets
import fe8.data.CharacterDef
import fe8.data.ClassDef
import fe8.data.EffectivenessKind
import fe8.data.EffectivenessTable
import fe8.data.GameDatabase
import fe8.data.GrowthRates
import fe8.data.ItemDef
import fe8.data.SupportEntry
import fe8.data.TerrainDef
import fe8.data.TerrainTable
import fe8.data.UnitStats
import fe8.data.VfsGameDatabaseLoader
import fe8.data.WeaponEffect
import fe8.data.WeaponRanks
import fe8.data.WeaponTriangleRule
import fe8.data.WeaponTriangleTable
import fe8.data.WeaponType
import fe8.data.WeatherType
import gba.vfs.VirtualFileSystem

/**
 * Direct ROM loader that compiles a [GameDatabase] straight from a Fire Emblem 8 USA ROM image
 * without intermediate JSON serialization.
 *
 * Isolated in `fe8.data.loader` per ADR 0017 so that ROM table addresses and binary decoding
 * never leak into `fe8.data.*`, `fe8.domain.*`, or `fe8.ui.*`.
 */
public object RomGameDatabaseLoader {
    private const val ROM_BASE = 0x08000000

    private const val ITEM_DATA_ADDR = 0x08809B10
    private const val ITEM_ENTRY_SIZE = 0x24
    private const val ITEM_COUNT = 206

    private const val CLASS_DATA_ADDR = 0x08807164
    private const val CLASS_ENTRY_SIZE = 0x54
    private const val CLASS_COUNT = 127

    private const val CHARACTER_DATA_ADDR = 0x08803D64
    private const val CHARACTER_ENTRY_SIZE = 0x34
    private const val CHARACTER_COUNT = 256
    private const val SUPPORT_SLOTS = 7

    private const val CHAPTER_DATA_ADDR = 0x088B0890
    private const val CHAPTER_ENTRY_SIZE = 0x94
    private const val CHAPTER_COUNT = 79

    private const val TERRAIN_HEAL_AMOUNT_ADDR = 0x0880C744
    private const val TERRAIN_HEALS_STATUS_ADDR = 0x0880C785
    private const val TERRAIN_COUNT = TerrainTable.TERRAIN_COUNT

    private const val WEAPON_TRIANGLE_RULES_ADDR = 0x0859BA90
    private const val EFFECTIVENESS_FLIER_ADDR = 0x088ADF2A
    private const val EFFECTIVENESS_FLIER_AND_MONSTERS_ADDR = 0x088ADEF1
    private const val EFFECTIVENESS_MONSTERS_ADDR = 0x088ADF39

    /**
     * Vanilla decomp symbolic names for combat-special items (`include/constants/items.h`).
     * Ensures raw-ROM [load] resolves the same symbolic lookups in `fe8.domain.combat.*`
     * as VFS JSON loading. Caller-supplied maps always take precedence.
     */
    private val VANILLA_ITEM_NAMES: Map<Int, String> = mapOf(
        0x10 to "SWORD_LIGHTBRAND",
        0x11 to "SWORD_RUNESWORD",
        0x35 to "BALLISTA_REGULAR",
        0x36 to "BALLISTA_LONG",
        0x37 to "BALLISTA_KILLER",
        0x3E to "ANIMA_EXCALIBUR",
        0x4B to "STAFF_HEAL",
        0x4C to "STAFF_MEND",
        0x4D to "STAFF_RECOVER",
        0x4E to "STAFF_PHYSIC",
        0x6C to "VULNERARY",
        0x6D to "ELIXIR",
        0x85 to "SWORD_SIEGLINDE",
        0x87 to "LIGHT_IVALDI",
        0x8E to "LANCE_VIDOFNIR",
        0x91 to "SWORD_AUDHULMA",
        0x92 to "LANCE_SIEGMUND",
        0x93 to "AXE_GARM",
        0x94 to "BOW_NIDHOGG",
        0xA1 to "SWORD_WINDSWORD",
        0xB5 to "MONSTER_STONE",
        0xB7 to "JUNAFRUIT",
    )

    /**
     * Vanilla decomp symbolic names for combat-special classes (`include/constants/classes.h`).
     * Ensures raw-ROM [load] resolves the same symbolic lookups in `fe8.domain.combat.*`
     * as VFS JSON loading. Caller-supplied maps always take precedence.
     */
    private val VANILLA_CLASS_NAMES: Map<Int, String> = mapOf(
        0x0B to "GENERAL",
        0x0C to "GENERAL_F",
        0x1B to "SNIPER",
        0x1C to "SNIPER_F",
        0x23 to "WYVERN_KNIGHT",
        0x24 to "WYVERN_KNIGHT_F",
        0x2B to "BISHOP",
        0x2C to "BISHOP_F",
        0x34 to "GORGONEGG2",
        0x4F to "NECROMANCER",
        0x51 to "PHANTOM",
        0x53 to "ENTOUMBED",
        0x62 to "GORGONEGG",
        0x66 to "DEMON_KING",
    )

    private fun mergeDefaults(
        defaults: Map<Int, String>,
        overrides: Map<Int, String>,
    ): Map<Int, String> = if (overrides.isEmpty()) defaults else defaults + overrides

    /**
     * Decodes all core Fire Emblem 8 tables from [rom] into an immutable [GameDatabase],
     * optionally applying VFS JSON tables and/or mod overrides from [vfs].
     *
     * When [vfs] provides all base `data/<table>.json` files, they are loaded with ROM-decoded
     * [WeaponTriangleTable] and [EffectivenessTable] defaults plus any `data/overrides/` patches.
     * When [vfs] carries only override layers (no extracted base JSON tables), patches are
     * applied directly on top of the ROM-decoded database.
     *
     * Optional name maps supply symbolic decomp IDs (without `ITEM_`, `CLASS_`, `CHARACTER_`,
     * or `TERRAIN_` prefixes); when omitted, stable hex fallback IDs are assigned.
     */
    public fun load(
        rom: ByteArray,
        vfs: VirtualFileSystem? = null,
        itemNames: Map<Int, String> = emptyMap(),
        classNames: Map<Int, String> = emptyMap(),
        characterNames: Map<Int, String> = emptyMap(),
        terrainNames: Map<Int, String> = emptyMap(),
    ): GameDatabase {
        val effectiveness = readEffectiveness(rom)
        val weaponTriangle = readWeaponTriangle(rom)
        if (vfs != null && VfsGameDatabaseLoader.hasAllBaseTables(vfs)) {
            return GameDatabase.load(
                vfs = vfs,
                defaultWeaponTriangle = weaponTriangle,
                defaultEffectiveness = effectiveness,
            )
        }

        val effectiveItemNames = mergeDefaults(VANILLA_ITEM_NAMES, itemNames)
        val effectiveClassNames = mergeDefaults(VANILLA_CLASS_NAMES, classNames)
        val items = Array(ITEM_COUNT) { i ->
            readItem(rom, i, effectiveItemNames)
        }
        val classesById = arrayOfNulls<ClassDef>(CLASS_COUNT + 1)
        for (i in 0 until CLASS_COUNT) {
            classesById[i + 1] = readClass(rom, i + 1, effectiveClassNames, effectiveItemNames)
        }
        val charactersById = arrayOfNulls<CharacterDef>(CHARACTER_COUNT + 1)
        for (i in 0 until CHARACTER_COUNT) {
            charactersById[i + 1] = readCharacter(rom, i + 1, characterNames, effectiveClassNames)
        }
        val terrains = readTerrains(rom, terrainNames)
        val chaptersByIndex = arrayOfNulls<ChapterDef>(CHAPTER_COUNT)
        for (i in 0 until CHAPTER_COUNT) {
            chaptersByIndex[i] = readChapter(rom, i)
        }

        val romDb = GameDatabase(
            items = items,
            classesById = classesById,
            charactersById = charactersById,
            terrains = terrains,
            namedTerrainTables = emptyMap(),
            chaptersByIndex = chaptersByIndex,
            weaponTriangle = weaponTriangle,
            effectiveness = effectiveness,
        )
        return if (vfs != null) VfsGameDatabaseLoader.applyOverrides(romDb, vfs) else romDb
    }

    private fun readEffectiveness(rom: ByteArray): EffectivenessTable {
        val flierList = readByteList(rom, EFFECTIVENESS_FLIER_ADDR)
        val flierAndMonstersList = readByteList(rom, EFFECTIVENESS_FLIER_AND_MONSTERS_ADDR)
        val monsterList = readByteList(rom, EFFECTIVENESS_MONSTERS_ADDR)
        return EffectivenessTable(
            monsterClasses = monsterList,
            flierClasses = flierList,
            flierAndMonsterClasses = flierAndMonstersList,
            maxClassId = CLASS_COUNT.coerceAtLeast(255),
        )
    }

    private fun readItem(rom: ByteArray, index: Int, itemNames: Map<Int, String>): ItemDef {
        val o = offset(ITEM_DATA_ADDR) + index * ITEM_ENTRY_SIZE
        val range = u8(rom, o + 0x19)
        val effPtr = u32(rom, o + 0x10)
        val effIds = if (effPtr == 0) IntArray(0) else readByteList(rom, effPtr)
        val effKind = when (effPtr) {
            0 -> EffectivenessKind.NONE
            EFFECTIVENESS_FLIER_ADDR -> EffectivenessKind.FLIER
            EFFECTIVENESS_FLIER_AND_MONSTERS_ADDR -> EffectivenessKind.FLIER_AND_MONSTERS
            EFFECTIVENESS_MONSTERS_ADDR -> EffectivenessKind.MONSTERS
            else -> EffectivenessKind.OTHER
        }
        val bonusesPtr = u32(rom, o + 0x0C)
        val bonuses = if (bonusesPtr == 0) {
            UnitStats.ZERO
        } else {
            val bo = offset(bonusesPtr)
            UnitStats(
                hp = s8(rom, bo + 0),
                pow = s8(rom, bo + 1),
                skl = s8(rom, bo + 2),
                spd = s8(rom, bo + 3),
                def = s8(rom, bo + 4),
                res = s8(rom, bo + 5),
                lck = s8(rom, bo + 6),
                mov = s8(rom, bo + 7),
                con = s8(rom, bo + 8),
            )
        }
        return ItemDef(
            index = index,
            id = itemNames[index] ?: "ITEM_${hex2(index)}",
            nameTextId = u16(rom, o + 0x00),
            descTextId = u16(rom, o + 0x02),
            useDescTextId = u16(rom, o + 0x04),
            weaponType = WeaponType.fromIndex(u8(rom, o + 0x07))
                ?: error("Unknown weapon type at item $index: ${u8(rom, o + 0x07)}"),
            attributeMask = u32(rom, o + 0x08),
            statBonuses = bonuses,
            effectiveAgainst = effIds,
            effectivenessKind = effKind,
            maxUses = u8(rom, o + 0x14),
            might = u8(rom, o + 0x15),
            hit = u8(rom, o + 0x16),
            weight = u8(rom, o + 0x17),
            crit = u8(rom, o + 0x18),
            minRange = range ushr 4,
            maxRange = range and 0xF,
            costPerUse = u16(rom, o + 0x1A),
            rankExp = u8(rom, o + 0x1C),
            iconId = u8(rom, o + 0x1D),
            useEffect = u8(rom, o + 0x1E),
            weaponEffect = WeaponEffect.fromIndex(u8(rom, o + 0x1F))
                ?: error("Unknown weapon effect at item $index: ${u8(rom, o + 0x1F)}"),
            weaponExp = u8(rom, o + 0x20),
        )
    }

    private fun readClass(
        rom: ByteArray,
        classId: Int,
        classNames: Map<Int, String>,
        itemNames: Map<Int, String>,
    ): ClassDef {
        val o = offset(CLASS_DATA_ADDR) + (classId - 1) * CLASS_ENTRY_SIZE
        val promotionId = u8(rom, o + 0x05)
        return ClassDef(
            classId = classId,
            id = classNames[classId] ?: "CLASS_${hex2(classId)}",
            nameTextId = u16(rom, o + 0x00),
            descTextId = u16(rom, o + 0x02),
            promotionName = if (promotionId == 0) {
                null
            } else {
                classNames[promotionId] ?: "CLASS_${hex2(promotionId)}"
            },
            promotionClassId = promotionId,
            mapSpriteId = u8(rom, o + 0x06),
            slowWalking = u8(rom, o + 0x07) != 0,
            defaultPortraitId = u16(rom, o + 0x08),
            sortOrder = u8(rom, o + 0x0A),
            bases = UnitStats(
                hp = s8(rom, o + 0x0B),
                pow = s8(rom, o + 0x0C),
                skl = s8(rom, o + 0x0D),
                spd = s8(rom, o + 0x0E),
                def = s8(rom, o + 0x0F),
                res = s8(rom, o + 0x10),
                con = s8(rom, o + 0x11),
                mov = s8(rom, o + 0x12),
            ),
            caps = UnitStats(
                hp = s8(rom, o + 0x13),
                pow = s8(rom, o + 0x14),
                skl = s8(rom, o + 0x15),
                spd = s8(rom, o + 0x16),
                def = s8(rom, o + 0x17),
                res = s8(rom, o + 0x18),
                con = s8(rom, o + 0x19),
            ),
            relativePower = s8(rom, o + 0x1A),
            growths = GrowthRates(
                hp = s8(rom, o + 0x1B),
                pow = s8(rom, o + 0x1C),
                skl = s8(rom, o + 0x1D),
                spd = s8(rom, o + 0x1E),
                def = s8(rom, o + 0x1F),
                res = s8(rom, o + 0x20),
                lck = s8(rom, o + 0x21),
            ),
            promotionGains = UnitStats(
                hp = u8(rom, o + 0x22),
                pow = u8(rom, o + 0x23),
                skl = u8(rom, o + 0x24),
                spd = u8(rom, o + 0x25),
                def = u8(rom, o + 0x26),
                res = u8(rom, o + 0x27),
            ),
            attributeMask = u32(rom, o + 0x28),
            baseRanks = WeaponRanks(
                IntArray(WeaponType.RANK_SLOT_COUNT) { k -> u8(rom, o + 0x2C + k) },
            ),
            battleAnims = readBattleAnims(rom, u32(rom, o + 0x34), itemNames),
            moveCostNormal = readTerrainTable(rom, u32(rom, o + 0x38)),
            moveCostRain = readTerrainTable(rom, u32(rom, o + 0x3C)),
            moveCostSnow = readTerrainTable(rom, u32(rom, o + 0x40)),
            terrainAvoid = readTerrainTable(rom, u32(rom, o + 0x44)),
            terrainDefense = readTerrainTable(rom, u32(rom, o + 0x48)),
            terrainResistance = readTerrainTable(rom, u32(rom, o + 0x4C)),
        )
    }

    private fun readCharacter(
        rom: ByteArray,
        charId: Int,
        characterNames: Map<Int, String>,
        classNames: Map<Int, String>,
    ): CharacterDef {
        val o = offset(CHARACTER_DATA_ADDR) + (charId - 1) * CHARACTER_ENTRY_SIZE
        val defaultClassId = u8(rom, o + 0x05)
        val affinityId = u8(rom, o + 0x09)
        return CharacterDef(
            characterId = charId,
            id = characterNames[charId] ?: "CHARACTER_${hex2(charId)}",
            nameTextId = u16(rom, o + 0x00),
            descTextId = u16(rom, o + 0x02),
            defaultClassName = if (defaultClassId == 0) {
                null
            } else {
                classNames[defaultClassId] ?: "CLASS_${hex2(defaultClassId)}"
            },
            defaultClassId = defaultClassId,
            portraitId = u16(rom, o + 0x06),
            miniPortraitId = u8(rom, o + 0x08),
            affinity = Affinity.fromIndex(affinityId)
                ?: error("Unknown affinity at character $charId: $affinityId"),
            sortOrder = u8(rom, o + 0x0A),
            baseLevel = s8(rom, o + 0x0B),
            bases = UnitStats(
                hp = s8(rom, o + 0x0C),
                pow = s8(rom, o + 0x0D),
                skl = s8(rom, o + 0x0E),
                spd = s8(rom, o + 0x0F),
                def = s8(rom, o + 0x10),
                res = s8(rom, o + 0x11),
                lck = s8(rom, o + 0x12),
                con = s8(rom, o + 0x13),
            ),
            baseRanks = WeaponRanks(
                IntArray(WeaponType.RANK_SLOT_COUNT) { k -> u8(rom, o + 0x14 + k) },
            ),
            growths = GrowthRates(
                hp = u8(rom, o + 0x1C),
                pow = u8(rom, o + 0x1D),
                skl = u8(rom, o + 0x1E),
                spd = u8(rom, o + 0x1F),
                def = u8(rom, o + 0x20),
                res = u8(rom, o + 0x21),
                lck = u8(rom, o + 0x22),
            ),
            attributeMask = u32(rom, o + 0x28),
            supports = readSupports(rom, u32(rom, o + 0x2C), characterNames),
            visitGroup = u8(rom, o + 0x30),
        )
    }

    private fun readTerrains(rom: ByteArray, terrainNames: Map<Int, String>): Array<TerrainDef> {
        val healBase = offset(TERRAIN_HEAL_AMOUNT_ADDR)
        val statusBase = offset(TERRAIN_HEALS_STATUS_ADDR)
        return Array(TERRAIN_COUNT) { id ->
            TerrainDef(
                terrainId = id,
                id = terrainNames[id] ?: "TERRAIN_${hex2(id)}",
                healAmountPercent = s8(rom, healBase + id),
                healsStatus = s8(rom, statusBase + id) != 0,
            )
        }
    }

    private fun readChapter(rom: ByteArray, index: Int): ChapterDef {
        val o = offset(CHAPTER_DATA_ADDR) + index * CHAPTER_ENTRY_SIZE
        val namePtr = u32(rom, o + 0x00)
        val levels = u16(rom, o + 0x14)
        val bgmIds = IntArray(ChapterDef.BGM_SLOTS) { slot ->
            val raw = u16(rom, o + 0x16 + 2 * slot)
            if (raw == 0xFFFF) ChapterDef.NO_BGM else raw
        }
        // Tactics ranks in ROM order: A (0x2D), B (0x31), C (0x35), D (0x39).
        val tacticsOffsets = intArrayOf(0x39, 0x35, 0x31, 0x2D)
        val expOffsets = intArrayOf(0x56, 0x4E, 0x46, 0x3E)
        val tacticsNormal = IntArray(4) { r -> u8(rom, o + tacticsOffsets[r]) }
        val tacticsHard = IntArray(4) { r -> u8(rom, o + tacticsOffsets[r] + 1) }
        val expNormal = IntArray(4) { r -> u16(rom, o + expOffsets[r]) }
        val expHard = IntArray(4) { r -> u16(rom, o + expOffsets[r] + 2) }
        return ChapterDef(
            chapterIndex = index,
            internalName = if (namePtr == 0) null else readCString(rom, offset(namePtr)),
            mapAssets = ChapterMapAssets(
                obj1Id = u8(rom, o + 0x04),
                obj2Id = u8(rom, o + 0x05),
                paletteId = u8(rom, o + 0x06),
                tileConfigId = u8(rom, o + 0x07),
                mainLayerId = u8(rom, o + 0x08),
                objAnimId = u8(rom, o + 0x09),
                paletteAnimId = u8(rom, o + 0x0A),
                changeLayerId = u8(rom, o + 0x0B),
            ),
            initialFogLevel = u8(rom, o + 0x0C),
            hasPrepScreen = u8(rom, o + 0x0D) != 0,
            titleGraphicId = u8(rom, o + 0x0E),
            initialCameraX = u8(rom, o + 0x10),
            initialCameraY = u8(rom, o + 0x11),
            initialWeather = WeatherType.fromId(u8(rom, o + 0x12)),
            battleTileSet = u8(rom, o + 0x13),
            easyModeLevelMalus = levels and 0xF,
            difficultModeLevelBonus = (levels ushr 4) and 0xF,
            normalModeLevelMalus = (levels ushr 8) and 0xF,
            mapCrackedWallHealth = u8(rom, o + 0x2C),
            titleTextId = u16(rom, o + 0x70),
            mapEventDataId = u8(rom, o + 0x74),
            worldMapEventId = u8(rom, o + 0x75),
            prepScreenNumber = u8(rom, o + 0x80),
            merchantPosX = u8(rom, o + 0x82),
            merchantPosY = u8(rom, o + 0x84),
            victorySongEnemyThreshold = s8(rom, o + 0x86),
            fadeToBlack = u8(rom, o + 0x87) != 0,
            statusObjectiveTextId = u16(rom, o + 0x88),
            goalWindowTextId = u16(rom, o + 0x8A),
            goalWindowDataType = u8(rom, o + 0x8C),
            goalWindowEndTurnNumber = u8(rom, o + 0x8D),
            protectCharacterId = u8(rom, o + 0x8E),
            destPosX = u8(rom, o + 0x8F),
            destPosY = u8(rom, o + 0x90),
            bgmIds = bgmIds,
            tacticsNormal = tacticsNormal,
            tacticsHard = tacticsHard,
            expNormal = expNormal,
            expHard = expHard,
            fundsGoldNormal = u32(rom, o + 0x60).toLong() and 0xFFFFFFFFL,
            fundsGoldHard = u32(rom, o + 0x64).toLong() and 0xFFFFFFFFL,
        )
    }

    private fun readWeaponTriangle(rom: ByteArray): WeaponTriangleTable {
        val rules = ArrayList<WeaponTriangleRule>()
        var o = offset(WEAPON_TRIANGLE_RULES_ADDR)
        while (s8(rom, o) >= 0) {
            val attacker = WeaponType.fromIndex(u8(rom, o))
                ?: error("Unknown weapon triangle attacker type: ${u8(rom, o)}")
            val defender = WeaponType.fromIndex(u8(rom, o + 1))
                ?: error("Unknown weapon triangle defender type: ${u8(rom, o + 1)}")
            rules += WeaponTriangleRule(
                attackerType = attacker,
                defenderType = defender,
                hitBonus = s8(rom, o + 2),
                damageBonus = s8(rom, o + 3),
            )
            o += 4
        }
        return WeaponTriangleTable(rules)
    }

    private fun readSupports(
        rom: ByteArray,
        ptr: Int,
        characterNames: Map<Int, String>,
    ): List<SupportEntry> {
        if (ptr == 0) return emptyList()
        val o = offset(ptr)
        val count = u8(rom, o + 3 * SUPPORT_SLOTS)
        return List(count) { k ->
            val partnerId = u8(rom, o + k)
            SupportEntry(
                partnerName = characterNames[partnerId] ?: "CHARACTER_${hex2(partnerId)}",
                partnerId = partnerId,
                baseExp = u8(rom, o + SUPPORT_SLOTS + k),
                growth = u8(rom, o + 2 * SUPPORT_SLOTS + k),
            )
        }
    }

    private fun readBattleAnims(
        rom: ByteArray,
        ptr: Int,
        itemNames: Map<Int, String>,
    ): List<BattleAnimEntry> {
        if (ptr == 0) return emptyList()
        val out = ArrayList<BattleAnimEntry>()
        var o = offset(ptr)
        while (true) {
            val wtype = u16(rom, o)
            if (wtype == 0) break
            val animId = u16(rom, o + 2)
            out += if (wtype >= 0x100) {
                BattleAnimEntry(
                    weaponType = WeaponType.fromIndex(wtype - 0x100),
                    itemName = null,
                    itemId = 0,
                    animId = animId,
                )
            } else {
                BattleAnimEntry(
                    weaponType = null,
                    itemName = itemNames[wtype] ?: "ITEM_${hex2(wtype)}",
                    itemId = wtype,
                    animId = animId,
                )
            }
            o += 4
        }
        return out
    }

    private fun readTerrainTable(rom: ByteArray, ptr: Int): TerrainTable {
        if (ptr == 0) return TerrainTable.EMPTY
        val o = offset(ptr)
        return TerrainTable(IntArray(TERRAIN_COUNT) { k -> s8(rom, o + k) })
    }

    private fun readByteList(rom: ByteArray, addr: Int): IntArray {
        var o = offset(addr)
        var count = 0
        while (rom[o + count].toInt() != 0) count++
        return IntArray(count) { k -> u8(rom, o + k) }
    }

    private fun readCString(rom: ByteArray, start: Int): String {
        var end = start
        while (rom[end].toInt() != 0) end++
        val chars = CharArray(end - start) { (rom[start + it].toInt() and 0xFF).toChar() }
        return chars.concatToString()
    }

    private fun offset(addr: Int): Int {
        require(addr ushr 25 == ROM_BASE ushr 25) {
            "Not a ROM address: 0x${addr.toUInt().toString(16)}"
        }
        return addr - ROM_BASE
    }

    private fun s8(b: ByteArray, o: Int): Int = b[o].toInt()
    private fun u8(b: ByteArray, o: Int): Int = b[o].toInt() and 0xFF
    private fun u16(b: ByteArray, o: Int): Int = u8(b, o) or (u8(b, o + 1) shl 8)
    private fun u32(b: ByteArray, o: Int): Int = u16(b, o) or (u16(b, o + 2) shl 16)
    private fun hex2(v: Int): String = v.toUInt().toString(16).uppercase().padStart(2, '0')
}
