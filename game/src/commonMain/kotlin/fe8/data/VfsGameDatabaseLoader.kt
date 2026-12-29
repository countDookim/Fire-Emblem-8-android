package fe8.data

import gba.data.JsonReader
import gba.vfs.VirtualFileSystem

/**
 * Pure-Kotlin loader compiling a [GameDatabase] from VFS JSON documents (`data/<table>.json`)
 * and optional mod patch overlays (`data/overrides/<table>.json`).
 *
 * No ROM addresses or raw GBA binary structures appear here.
 */
internal object VfsGameDatabaseLoader {
    private const val ITEMS_PATH = "data/items.json"
    private const val CLASSES_PATH = "data/classes.json"
    private const val CHARACTERS_PATH = "data/characters.json"
    private const val TERRAINS_PATH = "data/terrains.json"
    private const val CHAPTERS_PATH = "data/chapters.json"
    private const val COMBAT_TABLES_PATH = "data/combat_tables.json"

    private const val ITEMS_OVERRIDE_PATH = "data/overrides/items.json"
    private const val CLASSES_OVERRIDE_PATH = "data/overrides/classes.json"
    private const val CHARACTERS_OVERRIDE_PATH = "data/overrides/characters.json"
    private const val TERRAINS_OVERRIDE_PATH = "data/overrides/terrains.json"
    private const val CHAPTERS_OVERRIDE_PATH = "data/overrides/chapters.json"
    private const val COMBAT_TABLES_OVERRIDE_PATH = "data/overrides/combat_tables.json"

    private val RANK_ORDER = arrayOf("D", "C", "B", "A")
    private val WEAPON_RANK_NAMES = Array(WeaponType.RANK_SLOT_COUNT) {
        WeaponType.entries[it].name
    }

    /** Loads and compiles a [GameDatabase] from [vfs]. */
    fun load(vfs: VirtualFileSystem): GameDatabase {
        val combatDoc = readOptionalMergedObject(vfs, COMBAT_TABLES_PATH, COMBAT_TABLES_OVERRIDE_PATH)
        val weaponTriangle = combatDoc?.let(::parseWeaponTriangle) ?: WeaponTriangleTable.VANILLA
        val effectiveness = combatDoc?.let(::parseEffectiveness) ?: EffectivenessTable.EMPTY

        val itemEntries = readMergedEntries(vfs, ITEMS_PATH, ITEMS_OVERRIDE_PATH, keyField = "id")
        val itemIdByName = HashMap<String, Int>(itemEntries.size * 2)
        for (i in itemEntries.indices) {
            itemIdByName[itemEntries[i].reqString("id")] = i
        }
        val items = Array(itemEntries.size) { i ->
            parseItem(i, itemEntries[i], effectiveness)
        }

        val classEntries = readMergedEntries(vfs, CLASSES_PATH, CLASSES_OVERRIDE_PATH, keyField = "id")
        val classIdByName = HashMap<String, Int>(classEntries.size * 2)
        for (i in classEntries.indices) {
            classIdByName[classEntries[i].reqString("id")] = i + 1
        }
        val classesById = arrayOfNulls<ClassDef>(classEntries.size + 1)
        for (i in classEntries.indices) {
            classesById[i + 1] = parseClass(i + 1, classEntries[i], classIdByName, itemIdByName)
        }

        val charEntries = readMergedEntries(vfs, CHARACTERS_PATH, CHARACTERS_OVERRIDE_PATH, keyField = "id")
        val charIdByName = HashMap<String, Int>(charEntries.size * 2)
        for (i in charEntries.indices) {
            charIdByName[charEntries[i].reqString("id")] = i + 1
        }
        val charactersById = arrayOfNulls<CharacterDef>(charEntries.size + 1)
        for (i in charEntries.indices) {
            charactersById[i + 1] = parseCharacter(i + 1, charEntries[i], classIdByName, charIdByName)
        }

        val terrainDoc = readJsonObject(vfs, TERRAINS_PATH)
        val terrainEntries = applyEntryOverrides(
            baseEntries = terrainDoc.reqList("entries").map { it.asObject() },
            vfs = vfs,
            overridePath = TERRAINS_OVERRIDE_PATH,
            keyField = "id",
        )
        val terrains = Array(terrainEntries.size) { i -> parseTerrain(i, terrainEntries[i]) }
        val namedTerrainTables = parseTerrainTables(terrainDoc["tables"]?.asObject(), vfs)

        val chapterEntries = readMergedEntries(vfs, CHAPTERS_PATH, CHAPTERS_OVERRIDE_PATH, keyField = "index")
        val chapters = Array(chapterEntries.size) { i -> parseChapter(i, chapterEntries[i]) }

        return GameDatabase(
            items = items,
            classesById = classesById,
            charactersById = charactersById,
            terrains = terrains,
            namedTerrainTables = namedTerrainTables,
            chapters = chapters,
            weaponTriangle = weaponTriangle,
            effectiveness = effectiveness,
        )
    }

    /**
     * Reads [basePath]'s `entries` array from the highest-priority VFS layer that provides it,
     * then merges any `data/overrides/<table>.json` patch layers from bottom (lowest priority) to top.
     */
    private fun readMergedEntries(
        vfs: VirtualFileSystem,
        basePath: String,
        overridePath: String,
        keyField: String,
    ): List<Map<String, Any?>> {
        val baseEntries = readJsonObject(vfs, basePath).reqList("entries").map { it.asObject() }
        return applyEntryOverrides(baseEntries, vfs, overridePath, keyField)
    }

    /** Applies bottom-to-top field-level entry overrides from [overridePath] across [vfs]. */
    private fun applyEntryOverrides(
        baseEntries: List<Map<String, Any?>>,
        vfs: VirtualFileSystem,
        overridePath: String,
        keyField: String,
    ): List<Map<String, Any?>> {
        val normalized = VirtualFileSystem.normalize(overridePath)
        val patchLayers = vfs.stack.filter { it.exists(normalized) }
        if (patchLayers.isEmpty()) return baseEntries

        val mutable = ArrayList<MutableMap<String, Any?>>(baseEntries.size)
        val indexByKey = HashMap<Any, Int>(baseEntries.size * 2)
        for (i in baseEntries.indices) {
            val copy = LinkedHashMap(baseEntries[i])
            mutable.add(copy)
            val key = copy[keyField] ?: continue
            indexByKey[key] = i
        }
        for (layer in patchLayers) {
            val doc = JsonReader.parse(layer.read(normalized).decodeToString()).asObject()
            val patches = doc["entries"]?.asList() ?: continue
            for (raw in patches) {
                val patch = raw.asObject()
                val key = patch[keyField]
                    ?: throw IllegalArgumentException("$overridePath (${layer.origin}): entry missing '$keyField'")
                val existingIdx = indexByKey[key]
                if (existingIdx != null) {
                    deepMergeInto(mutable[existingIdx], patch)
                } else {
                    val copy = LinkedHashMap(patch)
                    indexByKey[key] = mutable.size
                    mutable.add(copy)
                }
            }
        }
        return mutable
    }

    /** Recursively merges nested JSON objects from [patch] into [target]. */
    private fun deepMergeInto(target: MutableMap<String, Any?>, patch: Map<String, Any?>) {
        for ((k, v) in patch) {
            val prev = target[k]
            if (prev is Map<*, *> && v is Map<*, *>) {
                val merged = LinkedHashMap<String, Any?>()
                @Suppress("UNCHECKED_CAST")
                merged.putAll(prev as Map<String, Any?>)
                @Suppress("UNCHECKED_CAST")
                deepMergeInto(merged, v as Map<String, Any?>)
                target[k] = merged
            } else {
                target[k] = v
            }
        }
    }

    private fun readJsonObject(vfs: VirtualFileSystem, path: String): Map<String, Any?> =
        JsonReader.parse(vfs.readText(path)).asObject()

    private fun readOptionalMergedObject(
        vfs: VirtualFileSystem,
        basePath: String,
        overridePath: String,
    ): Map<String, Any?>? {
        val base = if (vfs.resolve(basePath) != null) readJsonObject(vfs, basePath) else null
        val normalized = VirtualFileSystem.normalize(overridePath)
        val patchLayers = vfs.stack.filter { it.exists(normalized) }
        if (base == null && patchLayers.isEmpty()) return null
        val merged = LinkedHashMap<String, Any?>()
        if (base != null) merged.putAll(base)
        for (layer in patchLayers) {
            deepMergeInto(merged, JsonReader.parse(layer.read(normalized).decodeToString()).asObject())
        }
        return merged
    }

    private fun parseItem(
        index: Int,
        obj: Map<String, Any?>,
        effectiveness: EffectivenessTable,
    ): ItemDef {
        var attrMask = 0
        for (name in obj.reqList("attributes")) {
            attrMask = attrMask or ItemAttribute.fromJsonName(name as String).mask
        }
        val effectiveIds = obj["effectiveAgainst"]?.asList()?.let { list ->
            IntArray(list.size) { list[it].asInt() }
        } ?: IntArray(0)
        return ItemDef(
            index = index,
            id = obj.reqString("id"),
            nameTextId = obj.reqInt("nameText"),
            descTextId = obj.reqInt("descText"),
            useDescTextId = obj.reqInt("useDescText"),
            weaponType = WeaponType.fromName(obj.reqString("weaponType")),
            attributeMask = attrMask,
            statBonuses = obj["statBonuses"]?.asObject()?.let(::parseFullStats) ?: UnitStats.ZERO,
            effectiveAgainst = effectiveIds,
            effectivenessKind = effectiveness.classify(effectiveIds),
            maxUses = obj.reqInt("uses"),
            might = obj.reqInt("might"),
            hit = obj.reqInt("hit"),
            weight = obj.reqInt("weight"),
            crit = obj.reqInt("crit"),
            minRange = obj.reqInt("minRange"),
            maxRange = obj.reqInt("maxRange"),
            costPerUse = obj.reqInt("costPerUse"),
            rankExp = obj.reqInt("rankExp"),
            iconId = obj.reqInt("icon"),
            useEffect = obj.reqInt("useEffect"),
            weaponEffect = WeaponEffect.fromName(obj.reqString("weaponEffect")),
            weaponExp = obj.reqInt("weaponExp"),
        )
    }

    private fun parseClass(
        classId: Int,
        obj: Map<String, Any?>,
        classIdByName: Map<String, Int>,
        itemIdByName: Map<String, Int>,
    ): ClassDef {
        val promotionName = obj["promotion"] as? String
        val moveCostObj = obj.reqObject("moveCost")
        val battleAnims = obj["battleAnims"]?.asList()?.map { raw ->
            val e = raw.asObject()
            val wTypeName = e["weaponType"] as? String
            val itemName = e["item"] as? String
            BattleAnimEntry(
                weaponType = wTypeName?.let(WeaponType::fromName),
                itemName = itemName,
                itemId = itemName?.let { itemIdByName[it] ?: 0 } ?: 0,
                animId = e.reqInt("anim"),
            )
        } ?: emptyList()
        return ClassDef(
            classId = classId,
            id = obj.reqString("id"),
            nameTextId = obj.reqInt("nameText"),
            descTextId = obj.reqInt("descText"),
            promotionName = promotionName,
            promotionClassId = promotionName?.let { classIdByName[it] ?: 0 } ?: 0,
            mapSpriteId = obj.reqInt("mapSprite"),
            slowWalking = obj["slowWalking"] as? Boolean ?: false,
            defaultPortraitId = obj.reqInt("defaultPortrait"),
            sortOrder = obj.reqInt("sortOrder"),
            bases = parseFullStats(obj.reqObject("bases")),
            caps = parseFullStats(obj.reqObject("caps")),
            relativePower = obj.reqInt("relativePower"),
            growths = parseGrowths(obj.reqObject("growths")),
            promotionGains = parseFullStats(obj.reqObject("promotionGains")),
            attributeMask = parseUnitAttributes(obj.reqList("attributes")),
            baseRanks = parseWeaponRanks(obj.reqObject("baseRanks")),
            battleAnims = battleAnims,
            moveCostNormal = parseOptionalTerrainTable(moveCostObj["normal"]),
            moveCostRain = parseOptionalTerrainTable(moveCostObj["rain"]),
            moveCostSnow = parseOptionalTerrainTable(moveCostObj["snow"]),
            terrainAvoid = parseOptionalTerrainTable(obj["terrainAvoid"]),
            terrainDefense = parseOptionalTerrainTable(obj["terrainDefense"]),
            terrainResistance = parseOptionalTerrainTable(obj["terrainResistance"]),
        )
    }

    private fun parseCharacter(
        characterId: Int,
        obj: Map<String, Any?>,
        classIdByName: Map<String, Int>,
        charIdByName: Map<String, Int>,
    ): CharacterDef {
        val defaultClassName = obj["defaultClass"] as? String
        val supports = obj["supports"]?.asList()?.map { raw ->
            val e = raw.asObject()
            val partnerName = e.reqString("partner")
            SupportEntry(
                partnerName = partnerName,
                partnerId = charIdByName[partnerName] ?: 0,
                baseExp = e.reqInt("baseExp"),
                growth = e.reqInt("growth"),
            )
        } ?: emptyList()
        return CharacterDef(
            characterId = characterId,
            id = obj.reqString("id"),
            nameTextId = obj.reqInt("nameText"),
            descTextId = obj.reqInt("descText"),
            defaultClassName = defaultClassName,
            defaultClassId = defaultClassName?.let { classIdByName[it] ?: 0 } ?: 0,
            portraitId = obj.reqInt("portrait"),
            miniPortraitId = obj.reqInt("miniPortrait"),
            affinity = Affinity.fromName(obj.reqString("affinity")),
            sortOrder = obj.reqInt("sortOrder"),
            baseLevel = obj.reqInt("level"),
            bases = parseFullStats(obj.reqObject("bases")),
            baseRanks = parseWeaponRanks(obj.reqObject("baseRanks")),
            growths = parseGrowths(obj.reqObject("growths")),
            attributeMask = parseUnitAttributes(obj.reqList("attributes")),
            supports = supports,
            visitGroup = obj.reqInt("visitGroup"),
        )
    }

    private fun parseTerrain(terrainId: Int, obj: Map<String, Any?>): TerrainDef = TerrainDef(
        terrainId = terrainId,
        id = obj.reqString("id"),
        healAmountPercent = obj.reqInt("healAmount"),
        healsStatus = obj["healsStatus"] as? Boolean ?: false,
    )

    private fun parseTerrainTables(
        tablesObj: Map<String, Any?>?,
        vfs: VirtualFileSystem,
    ): Map<String, TerrainTable> {
        val out = LinkedHashMap<String, TerrainTable>()
        if (tablesObj != null) {
            for ((name, raw) in tablesObj) {
                out[name] = parseOptionalTerrainTable(raw)
            }
        }
        val normalized = VirtualFileSystem.normalize(TERRAINS_OVERRIDE_PATH)
        for (layer in vfs.stack) {
            if (!layer.exists(normalized)) continue
            val doc = JsonReader.parse(layer.read(normalized).decodeToString()).asObject()
            val overrideTables = doc["tables"]?.asObject() ?: continue
            for ((name, raw) in overrideTables) {
                out[name] = parseOptionalTerrainTable(raw)
            }
        }
        return out
    }

    private fun parseChapter(fallbackIndex: Int, obj: Map<String, Any?>): ChapterDef {
        val map = obj.reqObject("map")
        val bgmList = obj.reqList("mapBgmIds")
        val bgmIds = IntArray(ChapterDef.BGM_SLOTS) { i ->
            if (i < bgmList.size) bgmList[i].asInt() else 0xFFFF
        }
        val tacticsNormal = IntArray(ChapterDef.RANK_COUNT) { r ->
            obj.reqList("turnsForTacticsRank${RANK_ORDER[r]}InEliwoodStory")[0].asInt()
        }
        val tacticsHard = IntArray(ChapterDef.RANK_COUNT) { r ->
            obj.reqList("turnsForTacticsRank${RANK_ORDER[r]}InEliwoodStory")[1].asInt()
        }
        val expNormal = IntArray(ChapterDef.RANK_COUNT) { r ->
            obj.reqList("gainedExpForExpRank${RANK_ORDER[r]}InEliwoodStory")[0].asInt()
        }
        val expHard = IntArray(ChapterDef.RANK_COUNT) { r ->
            obj.reqList("gainedExpForExpRank${RANK_ORDER[r]}InEliwoodStory")[1].asInt()
        }
        val funds = obj.reqList("goldForFundsRankInEliwoodStory")
        return ChapterDef(
            chapterIndex = obj["index"]?.asInt() ?: fallbackIndex,
            internalName = obj["internalName"] as? String,
            mapAssets = ChapterMapAssets(
                obj1Id = map.reqInt("obj1Id"),
                obj2Id = map.reqInt("obj2Id"),
                paletteId = map.reqInt("paletteId"),
                tileConfigId = map.reqInt("tileConfigId"),
                mainLayerId = map.reqInt("mainLayerId"),
                objAnimId = map.reqInt("objAnimId"),
                paletteAnimId = map.reqInt("paletteAnimId"),
                changeLayerId = map.reqInt("changeLayerId"),
            ),
            initialFogLevel = obj.reqInt("initialFogLevel"),
            hasPrepScreen = obj.reqInt("hasPrepScreen") != 0,
            titleGraphicId = obj.reqInt("chapTitleId"),
            initialCameraX = obj.reqInt("initialPosX"),
            initialCameraY = obj.reqInt("initialPosY"),
            initialWeather = WeatherType.fromId(obj.reqInt("initialWeather")),
            battleTileSet = obj.reqInt("battleTileSet"),
            easyModeLevelMalus = obj.reqInt("easyModeLevelMalus"),
            difficultModeLevelBonus = obj.reqInt("difficultModeLevelBonus"),
            normalModeLevelMalus = obj.reqInt("normalModeLevelMalus"),
            mapCrackedWallHealth = obj.reqInt("mapCrackedWallHeath"),
            titleTextId = obj.reqInt("chapTitleTextId"),
            mapEventDataId = obj.reqInt("mapEventDataId"),
            worldMapEventId = obj.reqInt("gmapEventId"),
            prepScreenNumber = obj.reqInt("prepScreenNumber"),
            merchantPosX = obj.reqInt("merchantPosX"),
            merchantPosY = obj.reqInt("merchantPosY"),
            victorySongEnemyThreshold = obj.reqInt("victorySongEnemyThreshold").toByte().toInt(),
            fadeToBlack = obj.reqInt("fadeToBlack") != 0,
            statusObjectiveTextId = obj.reqInt("statusObjectiveTextId"),
            goalWindowTextId = obj.reqInt("goalWindowTextId"),
            goalWindowDataType = obj.reqInt("goalWindowDataType"),
            goalWindowEndTurnNumber = obj.reqInt("goalWindowEndTurnNumber"),
            protectCharacterId = obj.reqInt("protectCharacterIndex"),
            destPosX = obj.reqInt("destPosX"),
            destPosY = obj.reqInt("destPosY"),
            bgmIds = bgmIds,
            tacticsNormal = tacticsNormal,
            tacticsHard = tacticsHard,
            expNormal = expNormal,
            expHard = expHard,
            fundsGoldNormal = funds[0].asLong(),
            fundsGoldHard = funds[1].asLong(),
        )
    }

    private fun parseWeaponTriangle(doc: Map<String, Any?>): WeaponTriangleTable {
        val rawRules = doc["weaponTriangle"]?.asList() ?: return WeaponTriangleTable.VANILLA
        val rules = rawRules.map { raw ->
            val r = raw.asObject()
            WeaponTriangleRule(
                attackerType = WeaponType.fromName(r.reqString("attacker")),
                defenderType = WeaponType.fromName(r.reqString("defender")),
                hitBonus = r.reqInt("hitBonus"),
                damageBonus = r.reqInt("damageBonus"),
            )
        }
        return WeaponTriangleTable(rules)
    }

    private fun parseEffectiveness(doc: Map<String, Any?>): EffectivenessTable {
        val eff = doc["effectiveness"]?.asObject() ?: return EffectivenessTable.EMPTY
        fun intArrayOf(key: String): IntArray =
            eff[key]?.asList()?.let { list -> IntArray(list.size) { list[it].asInt() } } ?: IntArray(0)
        return EffectivenessTable(
            monsterClasses = intArrayOf("monsters"),
            flierClasses = intArrayOf("flier"),
            flierAndMonsterClasses = intArrayOf("flierAndMonsters"),
        )
    }

    private fun parseUnitAttributes(list: List<Any?>): Int {
        var mask = 0
        for (raw in list) {
            mask = mask or UnitAttribute.fromJsonName(raw as String).mask
        }
        return mask
    }

    private fun parseFullStats(obj: Map<String, Any?>): UnitStats = UnitStats(
        hp = obj["hp"]?.asInt() ?: 0,
        pow = obj["pow"]?.asInt() ?: 0,
        skl = obj["skl"]?.asInt() ?: 0,
        spd = obj["spd"]?.asInt() ?: 0,
        def = obj["def"]?.asInt() ?: 0,
        res = obj["res"]?.asInt() ?: 0,
        lck = obj["lck"]?.asInt() ?: 0,
        con = obj["con"]?.asInt() ?: 0,
        mov = obj["mov"]?.asInt() ?: 0,
    )

    private fun parseGrowths(obj: Map<String, Any?>): GrowthRates = GrowthRates(
        hp = obj["hp"]?.asInt() ?: 0,
        pow = obj["pow"]?.asInt() ?: 0,
        skl = obj["skl"]?.asInt() ?: 0,
        spd = obj["spd"]?.asInt() ?: 0,
        def = obj["def"]?.asInt() ?: 0,
        res = obj["res"]?.asInt() ?: 0,
        lck = obj["lck"]?.asInt() ?: 0,
    )

    private fun parseWeaponRanks(obj: Map<String, Any?>): WeaponRanks {
        val values = IntArray(WeaponType.RANK_SLOT_COUNT) { i ->
            obj[WEAPON_RANK_NAMES[i]]?.asInt() ?: 0
        }
        return WeaponRanks(values)
    }

    private fun parseOptionalTerrainTable(raw: Any?): TerrainTable {
        if (raw == null) return TerrainTable.EMPTY
        val list = raw.asList()
        return TerrainTable(IntArray(list.size) { list[it].asInt() })
    }

    @Suppress("UNCHECKED_CAST")
    private fun Any?.asObject(): Map<String, Any?> =
        this as? Map<String, Any?> ?: throw IllegalArgumentException("Expected JSON object, got $this")

    @Suppress("UNCHECKED_CAST")
    private fun Any?.asList(): List<Any?> =
        this as? List<Any?> ?: throw IllegalArgumentException("Expected JSON array, got $this")

    private fun Any?.asInt(): Int = when (this) {
        is Long -> toInt()
        is Int -> this
        is Double -> toInt()
        else -> throw IllegalArgumentException("Expected integer, got $this")
    }

    private fun Any?.asLong(): Long = when (this) {
        is Long -> this
        is Int -> toLong()
        is Double -> toLong()
        else -> throw IllegalArgumentException("Expected integer, got $this")
    }

    private fun Map<String, Any?>.reqString(key: String): String =
        this[key] as? String ?: throw IllegalArgumentException("Missing string field '$key'")

    private fun Map<String, Any?>.reqInt(key: String): Int =
        this[key].asInt()

    private fun Map<String, Any?>.reqObject(key: String): Map<String, Any?> =
        this[key].asObject()

    private fun Map<String, Any?>.reqList(key: String): List<Any?> =
        this[key].asList()
}
