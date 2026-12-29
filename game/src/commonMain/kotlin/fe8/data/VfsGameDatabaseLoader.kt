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

    private const val RAW_NO_BGM = 0xFFFF

    private val RANK_ORDER = arrayOf("D", "C", "B", "A")
    private val WEAPON_RANK_NAMES = Array(WeaponType.RANK_SLOT_COUNT) {
        WeaponType.entries[it].name
    }

    /** Returns true when all five base `data/<table>.json` files exist in [vfs]. */
    fun hasAllBaseTables(vfs: VirtualFileSystem): Boolean =
        vfs.resolve(ITEMS_PATH) != null &&
            vfs.resolve(CLASSES_PATH) != null &&
            vfs.resolve(CHARACTERS_PATH) != null &&
            vfs.resolve(TERRAINS_PATH) != null &&
            vfs.resolve(CHAPTERS_PATH) != null

    /**
     * Loads and compiles a [GameDatabase] from [vfs], using [defaultWeaponTriangle] and
     * [defaultEffectiveness] whenever `data/combat_tables.json` does not override them.
     */
    fun load(
        vfs: VirtualFileSystem,
        defaultWeaponTriangle: WeaponTriangleTable = WeaponTriangleTable.VANILLA,
        defaultEffectiveness: EffectivenessTable = EffectivenessTable.EMPTY,
    ): GameDatabase {
        val combatDoc = readOptionalMergedObject(
            vfs,
            COMBAT_TABLES_PATH,
            COMBAT_TABLES_OVERRIDE_PATH,
        )
        val weaponTriangle = combatDoc?.let {
            parseWeaponTriangle(it, defaultWeaponTriangle)
        } ?: defaultWeaponTriangle
        val effectiveness = combatDoc?.let {
            parseEffectiveness(it, defaultEffectiveness)
        } ?: defaultEffectiveness

        val itemEntries = readMergedEntries(
            vfs,
            ITEMS_PATH,
            ITEMS_OVERRIDE_PATH,
            keyField = "id",
        )
        val itemIdByName = HashMap<String, Int>(itemEntries.size * 2)
        for (i in itemEntries.indices) {
            itemIdByName[itemEntries[i].reqString("id")] = i
        }
        val items = Array(itemEntries.size) { i ->
            parseItem(i, itemEntries[i], effectiveness)
        }

        val classEntries = readMergedEntries(
            vfs,
            CLASSES_PATH,
            CLASSES_OVERRIDE_PATH,
            keyField = "id",
        )
        val classIdByName = HashMap<String, Int>(classEntries.size * 2)
        for (i in classEntries.indices) {
            classIdByName[classEntries[i].reqString("id")] = i + 1
        }
        val classesById = arrayOfNulls<ClassDef>(classEntries.size + 1)
        for (i in classEntries.indices) {
            classesById[i + 1] = parseClass(i + 1, classEntries[i], classIdByName, itemIdByName)
        }

        val charEntries = readMergedEntries(
            vfs,
            CHARACTERS_PATH,
            CHARACTERS_OVERRIDE_PATH,
            keyField = "id",
        )
        val charIdByName = HashMap<String, Int>(charEntries.size * 2)
        for (i in charEntries.indices) {
            charIdByName[charEntries[i].reqString("id")] = i + 1
        }
        val charactersById = arrayOfNulls<CharacterDef>(charEntries.size + 1)
        for (i in charEntries.indices) {
            charactersById[i + 1] = parseCharacter(
                i + 1,
                charEntries[i],
                classIdByName,
                charIdByName,
            )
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

        val chapterEntries = readMergedEntries(
            vfs,
            CHAPTERS_PATH,
            CHAPTERS_OVERRIDE_PATH,
            keyField = "index",
        )
        val chaptersByIndex = buildSparseChapters(
            chapterEntries.mapIndexed { i, entry -> parseChapter(i, entry) },
        )

        return GameDatabase(
            items = items,
            classesById = classesById,
            charactersById = charactersById,
            terrains = terrains,
            namedTerrainTables = namedTerrainTables,
            chaptersByIndex = chaptersByIndex,
            weaponTriangle = weaponTriangle,
            effectiveness = effectiveness,
        )
    }

    /**
     * Applies any `data/combat_tables.json` and `data/overrides/<table>.json` layers present in
     * [vfs] directly onto [base] (used when loading from a raw ROM without extracted JSONs).
     */
    fun applyOverrides(base: GameDatabase, vfs: VirtualFileSystem): GameDatabase {
        val combatDoc = readOptionalMergedObject(
            vfs,
            COMBAT_TABLES_PATH,
            COMBAT_TABLES_OVERRIDE_PATH,
        )
        val itemPatches = readMergedPatchList(vfs, ITEMS_OVERRIDE_PATH, "id", "index")
        val classPatches = readMergedPatchList(vfs, CLASSES_OVERRIDE_PATH, "id", "classId")
        val charPatches = readMergedPatchList(vfs, CHARACTERS_OVERRIDE_PATH, "id", "characterId")
        val terrainPatches = readMergedPatchList(vfs, TERRAINS_OVERRIDE_PATH, "id", "terrainId")
        val chapterPatches = readMergedPatchList(vfs, CHAPTERS_OVERRIDE_PATH, "index", null)
        val overrideTerrainTables = readOverrideTerrainTables(vfs)

        if (combatDoc == null && itemPatches.isEmpty() && classPatches.isEmpty() &&
            charPatches.isEmpty() && terrainPatches.isEmpty() && chapterPatches.isEmpty() &&
            overrideTerrainTables.isEmpty()
        ) {
            return base
        }

        val weaponTriangle = combatDoc?.let {
            parseWeaponTriangle(it, base.weaponTriangle)
        } ?: base.weaponTriangle
        val effectiveness = combatDoc?.let {
            parseEffectiveness(it, base.effectiveness)
        } ?: base.effectiveness

        val items = applyItemPatches(base.rawItems, itemPatches, effectiveness)
        val itemIdByName = HashMap<String, Int>(items.size * 2)
        for (item in items) itemIdByName[item.id] = item.index

        val classes = applyClassPatches(base.rawClasses, classPatches, itemIdByName)
        val classIdByName = HashMap<String, Int>(classes.size * 2)
        for (cl in classes) if (cl != null) classIdByName[cl.id] = cl.classId

        val characters = applyCharacterPatches(base.rawCharacters, charPatches, classIdByName)
        val terrains = applyTerrainPatches(base.rawTerrains, terrainPatches)
        val namedTerrainTables = if (overrideTerrainTables.isEmpty()) {
            base.rawTerrainTables
        } else {
            LinkedHashMap(base.rawTerrainTables).apply { putAll(overrideTerrainTables) }
        }
        val chapters = applyChapterPatches(base.rawChapters, chapterPatches)

        return GameDatabase(
            items = items,
            classesById = classes,
            charactersById = characters,
            terrains = terrains,
            namedTerrainTables = namedTerrainTables,
            chaptersByIndex = chapters,
            weaponTriangle = weaponTriangle,
            effectiveness = effectiveness,
        )
    }

    private fun buildSparseChapters(parsed: List<ChapterDef>): Array<ChapterDef?> {
        var maxIdx = -1
        for (ch in parsed) {
            require(ch.chapterIndex >= 0) {
                "Chapter index must be non-negative: ${ch.chapterIndex}"
            }
            if (ch.chapterIndex > maxIdx) maxIdx = ch.chapterIndex
        }
        val result = arrayOfNulls<ChapterDef>(maxIdx + 1)
        for (ch in parsed) {
            result[ch.chapterIndex] = ch
        }
        return result
    }

    /**
     * Reads [basePath]'s `entries` array from the highest-priority VFS layer that provides it,
     * then merges any `data/overrides/<table>.json` patch layers bottom-to-top.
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
                val key = patch[keyField] ?: throw IllegalArgumentException(
                    "$overridePath (${layer.origin}): entry missing '$keyField'",
                )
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

    /** Reads and deep-merges override-only entries keyed by [primaryKey] or [numericKey]. */
    private fun readMergedPatchList(
        vfs: VirtualFileSystem,
        overridePath: String,
        primaryKey: String,
        numericKey: String?,
    ): List<Map<String, Any?>> {
        val normalized = VirtualFileSystem.normalize(overridePath)
        val patchLayers = vfs.stack.filter { it.exists(normalized) }
        if (patchLayers.isEmpty()) return emptyList()
        val merged = ArrayList<MutableMap<String, Any?>>()
        val indexByKey = HashMap<Any, Int>()
        for (layer in patchLayers) {
            val doc = JsonReader.parse(layer.read(normalized).decodeToString()).asObject()
            val patches = doc["entries"]?.asList() ?: continue
            for (raw in patches) {
                val patch = raw.asObject()
                val key = patch[primaryKey] ?: numericKey?.let { patch[it] }
                    ?: throw IllegalArgumentException(
                        "$overridePath (${layer.origin}): entry missing '$primaryKey'",
                    )
                val existingIdx = indexByKey[key]
                if (existingIdx != null) {
                    deepMergeInto(merged[existingIdx], patch)
                } else {
                    val copy = LinkedHashMap(patch)
                    indexByKey[key] = merged.size
                    merged.add(copy)
                }
            }
        }
        return merged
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
            val doc = JsonReader.parse(layer.read(normalized).decodeToString()).asObject()
            deepMergeInto(merged, doc)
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
        val effKind = (obj["effectivenessKind"] as? String)?.let(EffectivenessKind::fromName)
            ?: effectiveness.classify(effectiveIds)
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
            effectivenessKind = effKind,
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

    private fun patchItem(
        base: ItemDef,
        patch: Map<String, Any?>,
        effectiveness: EffectivenessTable,
    ): ItemDef {
        val attrMask = patch["attributes"]?.asList()?.let { list ->
            var mask = 0
            for (name in list) mask = mask or ItemAttribute.fromJsonName(name as String).mask
            mask
        } ?: base.attributeMask
        val effectiveIds = patch["effectiveAgainst"]?.asList()?.let { list ->
            IntArray(list.size) { list[it].asInt() }
        } ?: base.rawEffectiveClassIds
        val effKind = (patch["effectivenessKind"] as? String)?.let(EffectivenessKind::fromName)
            ?: if ("effectiveAgainst" in patch) {
                effectiveness.classify(effectiveIds)
            } else {
                base.effectivenessKind
            }
        val statBonuses = patch["statBonuses"]?.asObject()?.let {
            mergeStats(base.statBonuses, it)
        } ?: base.statBonuses
        return ItemDef(
            index = base.index,
            id = patch["id"] as? String ?: base.id,
            nameTextId = patch["nameText"]?.asInt() ?: base.nameTextId,
            descTextId = patch["descText"]?.asInt() ?: base.descTextId,
            useDescTextId = patch["useDescText"]?.asInt() ?: base.useDescTextId,
            weaponType = (patch["weaponType"] as? String)?.let(WeaponType::fromName)
                ?: base.weaponType,
            attributeMask = attrMask,
            statBonuses = statBonuses,
            effectiveAgainst = effectiveIds,
            effectivenessKind = effKind,
            maxUses = patch["uses"]?.asInt() ?: base.maxUses,
            might = patch["might"]?.asInt() ?: base.might,
            hit = patch["hit"]?.asInt() ?: base.hit,
            weight = patch["weight"]?.asInt() ?: base.weight,
            crit = patch["crit"]?.asInt() ?: base.crit,
            minRange = patch["minRange"]?.asInt() ?: base.minRange,
            maxRange = patch["maxRange"]?.asInt() ?: base.maxRange,
            costPerUse = patch["costPerUse"]?.asInt() ?: base.costPerUse,
            rankExp = patch["rankExp"]?.asInt() ?: base.rankExp,
            iconId = patch["icon"]?.asInt() ?: base.iconId,
            useEffect = patch["useEffect"]?.asInt() ?: base.useEffect,
            weaponEffect = (patch["weaponEffect"] as? String)?.let(WeaponEffect::fromName)
                ?: base.weaponEffect,
            weaponExp = patch["weaponExp"]?.asInt() ?: base.weaponExp,
        )
    }

    private fun applyItemPatches(
        baseItems: Array<ItemDef>,
        patches: List<Map<String, Any?>>,
        effectiveness: EffectivenessTable,
    ): Array<ItemDef> {
        if (patches.isEmpty()) return baseItems
        val list = baseItems.toMutableList()
        val indexByName = HashMap<String, Int>(list.size * 2)
        for (i in list.indices) indexByName[list[i].id] = i
        for (patch in patches) {
            val targetIdx = (patch["id"] as? String)?.let { indexByName[it] }
                ?: patch["index"]?.asInt()
            if (targetIdx != null && targetIdx in list.indices) {
                val updated = patchItem(list[targetIdx], patch, effectiveness)
                list[targetIdx] = updated
                indexByName[updated.id] = targetIdx
            } else {
                val newIdx = list.size
                val added = parseItem(newIdx, patch, effectiveness)
                list.add(added)
                indexByName[added.id] = newIdx
            }
        }
        return list.toTypedArray()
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

    private fun patchClass(
        base: ClassDef,
        patch: Map<String, Any?>,
        classIdByName: Map<String, Int>,
        itemIdByName: Map<String, Int>,
    ): ClassDef {
        val promoName = if ("promotion" in patch) {
            patch["promotion"] as? String
        } else {
            base.promotionName
        }
        val promoId = if ("promotion" in patch) {
            promoName?.let { classIdByName[it] ?: 0 } ?: 0
        } else {
            base.promotionClassId
        }
        val moveObj = patch["moveCost"]?.asObject()
        val battleAnims = patch["battleAnims"]?.asList()?.map { raw ->
            val e = raw.asObject()
            val wTypeName = e["weaponType"] as? String
            val itemName = e["item"] as? String
            BattleAnimEntry(
                weaponType = wTypeName?.let(WeaponType::fromName),
                itemName = itemName,
                itemId = itemName?.let { itemIdByName[it] ?: 0 } ?: 0,
                animId = e.reqInt("anim"),
            )
        } ?: base.battleAnims
        return ClassDef(
            classId = base.classId,
            id = patch["id"] as? String ?: base.id,
            nameTextId = patch["nameText"]?.asInt() ?: base.nameTextId,
            descTextId = patch["descText"]?.asInt() ?: base.descTextId,
            promotionName = promoName,
            promotionClassId = promoId,
            mapSpriteId = patch["mapSprite"]?.asInt() ?: base.mapSpriteId,
            slowWalking = patch["slowWalking"] as? Boolean ?: base.slowWalking,
            defaultPortraitId = patch["defaultPortrait"]?.asInt() ?: base.defaultPortraitId,
            sortOrder = patch["sortOrder"]?.asInt() ?: base.sortOrder,
            bases = patch["bases"]?.asObject()?.let { mergeStats(base.bases, it) } ?: base.bases,
            caps = patch["caps"]?.asObject()?.let { mergeStats(base.caps, it) } ?: base.caps,
            relativePower = patch["relativePower"]?.asInt() ?: base.relativePower,
            growths = patch["growths"]?.asObject()?.let { mergeGrowths(base.growths, it) }
                ?: base.growths,
            promotionGains = patch["promotionGains"]?.asObject()?.let {
                mergeStats(base.promotionGains, it)
            } ?: base.promotionGains,
            attributeMask = patch["attributes"]?.asList()?.let(::parseUnitAttributes)
                ?: base.attributeMask,
            baseRanks = patch["baseRanks"]?.asObject()?.let {
                mergeWeaponRanks(base.baseRanks, it)
            } ?: base.baseRanks,
            battleAnims = battleAnims,
            moveCostNormal = moveObj?.get("normal")?.let(::parseOptionalTerrainTable)
                ?: base.moveCostNormal,
            moveCostRain = moveObj?.get("rain")?.let(::parseOptionalTerrainTable)
                ?: base.moveCostRain,
            moveCostSnow = moveObj?.get("snow")?.let(::parseOptionalTerrainTable)
                ?: base.moveCostSnow,
            terrainAvoid = patch["terrainAvoid"]?.let(::parseOptionalTerrainTable)
                ?: base.terrainAvoid,
            terrainDefense = patch["terrainDefense"]?.let(::parseOptionalTerrainTable)
                ?: base.terrainDefense,
            terrainResistance = patch["terrainResistance"]?.let(::parseOptionalTerrainTable)
                ?: base.terrainResistance,
        )
    }

    private fun applyClassPatches(
        baseClasses: Array<ClassDef?>,
        patches: List<Map<String, Any?>>,
        itemIdByName: Map<String, Int>,
    ): Array<ClassDef?> {
        if (patches.isEmpty()) return baseClasses
        val list = baseClasses.toMutableList()
        val idByName = HashMap<String, Int>(list.size * 2)
        for (cl in list) if (cl != null) idByName[cl.id] = cl.classId
        for (patch in patches) {
            val targetId = (patch["id"] as? String)?.let { idByName[it] }
                ?: patch["classId"]?.asInt()
            if (targetId != null && targetId in 1 until list.size && list[targetId] != null) {
                val updated = patchClass(list[targetId]!!, patch, idByName, itemIdByName)
                list[targetId] = updated
                idByName[updated.id] = targetId
            } else {
                val newId = targetId?.also {
                    require(it > 0) { "Class ID must be positive: $it" }
                } ?: list.size
                while (list.size <= newId) list.add(null)
                val added = parseClass(newId, patch, idByName, itemIdByName)
                list[newId] = added
                idByName[added.id] = newId
            }
        }
        return list.toTypedArray()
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

    private fun patchCharacter(
        base: CharacterDef,
        patch: Map<String, Any?>,
        classIdByName: Map<String, Int>,
        charIdByName: Map<String, Int>,
    ): CharacterDef {
        val defaultClassName = if ("defaultClass" in patch) {
            patch["defaultClass"] as? String
        } else {
            base.defaultClassName
        }
        val defaultClassId = if ("defaultClass" in patch) {
            defaultClassName?.let { classIdByName[it] ?: 0 } ?: 0
        } else {
            base.defaultClassId
        }
        val supports = patch["supports"]?.asList()?.map { raw ->
            val e = raw.asObject()
            val partnerName = e.reqString("partner")
            SupportEntry(
                partnerName = partnerName,
                partnerId = charIdByName[partnerName] ?: 0,
                baseExp = e.reqInt("baseExp"),
                growth = e.reqInt("growth"),
            )
        } ?: base.supports
        return CharacterDef(
            characterId = base.characterId,
            id = patch["id"] as? String ?: base.id,
            nameTextId = patch["nameText"]?.asInt() ?: base.nameTextId,
            descTextId = patch["descText"]?.asInt() ?: base.descTextId,
            defaultClassName = defaultClassName,
            defaultClassId = defaultClassId,
            portraitId = patch["portrait"]?.asInt() ?: base.portraitId,
            miniPortraitId = patch["miniPortrait"]?.asInt() ?: base.miniPortraitId,
            affinity = (patch["affinity"] as? String)?.let(Affinity::fromName) ?: base.affinity,
            sortOrder = patch["sortOrder"]?.asInt() ?: base.sortOrder,
            baseLevel = patch["level"]?.asInt() ?: base.baseLevel,
            bases = patch["bases"]?.asObject()?.let { mergeStats(base.bases, it) } ?: base.bases,
            baseRanks = patch["baseRanks"]?.asObject()?.let {
                mergeWeaponRanks(base.baseRanks, it)
            } ?: base.baseRanks,
            growths = patch["growths"]?.asObject()?.let { mergeGrowths(base.growths, it) }
                ?: base.growths,
            attributeMask = patch["attributes"]?.asList()?.let(::parseUnitAttributes)
                ?: base.attributeMask,
            supports = supports,
            visitGroup = patch["visitGroup"]?.asInt() ?: base.visitGroup,
        )
    }

    private fun applyCharacterPatches(
        baseChars: Array<CharacterDef?>,
        patches: List<Map<String, Any?>>,
        classIdByName: Map<String, Int>,
    ): Array<CharacterDef?> {
        if (patches.isEmpty()) return baseChars
        val list = baseChars.toMutableList()
        val idByName = HashMap<String, Int>(list.size * 2)
        for (ch in list) if (ch != null) idByName[ch.id] = ch.characterId
        for (patch in patches) {
            val targetId = (patch["id"] as? String)?.let { idByName[it] }
                ?: patch["characterId"]?.asInt()
            if (targetId != null && targetId in 1 until list.size && list[targetId] != null) {
                val updated = patchCharacter(list[targetId]!!, patch, classIdByName, idByName)
                list[targetId] = updated
                idByName[updated.id] = targetId
            } else {
                val newId = targetId?.also {
                    require(it > 0) { "Character ID must be positive: $it" }
                } ?: list.size
                while (list.size <= newId) list.add(null)
                val added = parseCharacter(newId, patch, classIdByName, idByName)
                list[newId] = added
                idByName[added.id] = newId
            }
        }
        return list.toTypedArray()
    }

    private fun parseTerrain(terrainId: Int, obj: Map<String, Any?>): TerrainDef = TerrainDef(
        terrainId = terrainId,
        id = obj.reqString("id"),
        healAmountPercent = obj.reqInt("healAmount"),
        healsStatus = obj["healsStatus"] as? Boolean ?: false,
    )

    private fun applyTerrainPatches(
        baseTerrains: Array<TerrainDef>,
        patches: List<Map<String, Any?>>,
    ): Array<TerrainDef> {
        if (patches.isEmpty()) return baseTerrains
        val list = baseTerrains.toMutableList()
        val idxByName = HashMap<String, Int>(list.size * 2)
        for (t in list) idxByName[t.id] = t.terrainId
        for (patch in patches) {
            val targetIdx = (patch["id"] as? String)?.let { idxByName[it] }
                ?: patch["terrainId"]?.asInt()
            if (targetIdx != null && targetIdx in list.indices) {
                val prev = list[targetIdx]
                val updated = TerrainDef(
                    terrainId = prev.terrainId,
                    id = patch["id"] as? String ?: prev.id,
                    healAmountPercent = patch["healAmount"]?.asInt() ?: prev.healAmountPercent,
                    healsStatus = patch["healsStatus"] as? Boolean ?: prev.healsStatus,
                )
                list[targetIdx] = updated
                idxByName[updated.id] = targetIdx
            } else {
                val newIdx = list.size
                val added = parseTerrain(newIdx, patch)
                list.add(added)
                idxByName[added.id] = newIdx
            }
        }
        return list.toTypedArray()
    }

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
        out.putAll(readOverrideTerrainTables(vfs))
        return out
    }

    private fun readOverrideTerrainTables(vfs: VirtualFileSystem): Map<String, TerrainTable> {
        val out = LinkedHashMap<String, TerrainTable>()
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
        val bgmList = obj["mapBgmIds"]?.asList()
        val bgmIds = IntArray(ChapterDef.BGM_SLOTS) { i ->
            val raw = if (bgmList != null && i < bgmList.size) bgmList[i].asInt() else RAW_NO_BGM
            normalizeBgm(raw)
        }
        val tacticsNormal = IntArray(ChapterDef.RANK_COUNT) { r ->
            obj["turnsForTacticsRank${RANK_ORDER[r]}InEliwoodStory"]
                ?.asList()?.getOrNull(0)?.asInt() ?: 0
        }
        val tacticsHard = IntArray(ChapterDef.RANK_COUNT) { r ->
            obj["turnsForTacticsRank${RANK_ORDER[r]}InEliwoodStory"]
                ?.asList()?.getOrNull(1)?.asInt() ?: 0
        }
        val expNormal = IntArray(ChapterDef.RANK_COUNT) { r ->
            obj["gainedExpForExpRank${RANK_ORDER[r]}InEliwoodStory"]
                ?.asList()?.getOrNull(0)?.asInt() ?: 0
        }
        val expHard = IntArray(ChapterDef.RANK_COUNT) { r ->
            obj["gainedExpForExpRank${RANK_ORDER[r]}InEliwoodStory"]
                ?.asList()?.getOrNull(1)?.asInt() ?: 0
        }
        val funds = obj["goldForFundsRankInEliwoodStory"]?.asList()
        val wallHealth = (obj["mapCrackedWallHealth"] ?: obj["mapCrackedWallHeath"])?.asInt() ?: 0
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
            mapCrackedWallHealth = wallHealth,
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
            fundsGoldNormal = funds?.getOrNull(0)?.asLong() ?: 0L,
            fundsGoldHard = funds?.getOrNull(1)?.asLong() ?: 0L,
        )
    }

    private fun patchChapter(base: ChapterDef, patch: Map<String, Any?>): ChapterDef {
        val m = patch["map"]?.asObject()
        val mapAssets = if (m != null) {
            ChapterMapAssets(
                obj1Id = m["obj1Id"]?.asInt() ?: base.mapAssets.obj1Id,
                obj2Id = m["obj2Id"]?.asInt() ?: base.mapAssets.obj2Id,
                paletteId = m["paletteId"]?.asInt() ?: base.mapAssets.paletteId,
                tileConfigId = m["tileConfigId"]?.asInt() ?: base.mapAssets.tileConfigId,
                mainLayerId = m["mainLayerId"]?.asInt() ?: base.mapAssets.mainLayerId,
                objAnimId = m["objAnimId"]?.asInt() ?: base.mapAssets.objAnimId,
                paletteAnimId = m["paletteAnimId"]?.asInt() ?: base.mapAssets.paletteAnimId,
                changeLayerId = m["changeLayerId"]?.asInt() ?: base.mapAssets.changeLayerId,
            )
        } else {
            base.mapAssets
        }
        val bgmList = patch["mapBgmIds"]?.asList()
        val bgmIds = if (bgmList != null) {
            IntArray(ChapterDef.BGM_SLOTS) { i ->
                if (i < bgmList.size) normalizeBgm(bgmList[i].asInt()) else base.rawBgmIds[i]
            }
        } else {
            base.rawBgmIds
        }
        val wallHealth = (patch["mapCrackedWallHealth"] ?: patch["mapCrackedWallHeath"])?.asInt()
            ?: base.mapCrackedWallHealth
        val tacticsNormal = IntArray(ChapterDef.RANK_COUNT) { r ->
            patch["turnsForTacticsRank${RANK_ORDER[r]}InEliwoodStory"]
                ?.asList()?.getOrNull(0)?.asInt() ?: base.rawTacticsNormal[r]
        }
        val tacticsHard = IntArray(ChapterDef.RANK_COUNT) { r ->
            patch["turnsForTacticsRank${RANK_ORDER[r]}InEliwoodStory"]
                ?.asList()?.getOrNull(1)?.asInt() ?: base.rawTacticsHard[r]
        }
        val expNormal = IntArray(ChapterDef.RANK_COUNT) { r ->
            patch["gainedExpForExpRank${RANK_ORDER[r]}InEliwoodStory"]
                ?.asList()?.getOrNull(0)?.asInt() ?: base.rawExpNormal[r]
        }
        val expHard = IntArray(ChapterDef.RANK_COUNT) { r ->
            patch["gainedExpForExpRank${RANK_ORDER[r]}InEliwoodStory"]
                ?.asList()?.getOrNull(1)?.asInt() ?: base.rawExpHard[r]
        }
        val funds = patch["goldForFundsRankInEliwoodStory"]?.asList()
        return ChapterDef(
            chapterIndex = base.chapterIndex,
            internalName = if ("internalName" in patch) {
                patch["internalName"] as? String
            } else {
                base.internalName
            },
            mapAssets = mapAssets,
            initialFogLevel = patch["initialFogLevel"]?.asInt() ?: base.initialFogLevel,
            hasPrepScreen = patch["hasPrepScreen"]?.let { it.asInt() != 0 } ?: base.hasPrepScreen,
            titleGraphicId = patch["chapTitleId"]?.asInt() ?: base.titleGraphicId,
            initialCameraX = patch["initialPosX"]?.asInt() ?: base.initialCameraX,
            initialCameraY = patch["initialPosY"]?.asInt() ?: base.initialCameraY,
            initialWeather = patch["initialWeather"]?.let { WeatherType.fromId(it.asInt()) }
                ?: base.initialWeather,
            battleTileSet = patch["battleTileSet"]?.asInt() ?: base.battleTileSet,
            easyModeLevelMalus = patch["easyModeLevelMalus"]?.asInt() ?: base.easyModeLevelMalus,
            difficultModeLevelBonus = patch["difficultModeLevelBonus"]?.asInt()
                ?: base.difficultModeLevelBonus,
            normalModeLevelMalus = patch["normalModeLevelMalus"]?.asInt()
                ?: base.normalModeLevelMalus,
            mapCrackedWallHealth = wallHealth,
            titleTextId = patch["chapTitleTextId"]?.asInt() ?: base.titleTextId,
            mapEventDataId = patch["mapEventDataId"]?.asInt() ?: base.mapEventDataId,
            worldMapEventId = patch["gmapEventId"]?.asInt() ?: base.worldMapEventId,
            prepScreenNumber = patch["prepScreenNumber"]?.asInt() ?: base.prepScreenNumber,
            merchantPosX = patch["merchantPosX"]?.asInt() ?: base.merchantPosX,
            merchantPosY = patch["merchantPosY"]?.asInt() ?: base.merchantPosY,
            victorySongEnemyThreshold = patch["victorySongEnemyThreshold"]
                ?.asInt()?.toByte()?.toInt() ?: base.victorySongEnemyThreshold,
            fadeToBlack = patch["fadeToBlack"]?.let { it.asInt() != 0 } ?: base.fadeToBlack,
            statusObjectiveTextId = patch["statusObjectiveTextId"]?.asInt()
                ?: base.statusObjectiveTextId,
            goalWindowTextId = patch["goalWindowTextId"]?.asInt() ?: base.goalWindowTextId,
            goalWindowDataType = patch["goalWindowDataType"]?.asInt() ?: base.goalWindowDataType,
            goalWindowEndTurnNumber = patch["goalWindowEndTurnNumber"]?.asInt()
                ?: base.goalWindowEndTurnNumber,
            protectCharacterId = patch["protectCharacterIndex"]?.asInt() ?: base.protectCharacterId,
            destPosX = patch["destPosX"]?.asInt() ?: base.destPosX,
            destPosY = patch["destPosY"]?.asInt() ?: base.destPosY,
            bgmIds = bgmIds,
            tacticsNormal = tacticsNormal,
            tacticsHard = tacticsHard,
            expNormal = expNormal,
            expHard = expHard,
            fundsGoldNormal = funds?.getOrNull(0)?.asLong() ?: base.rawFundsGoldNormal,
            fundsGoldHard = funds?.getOrNull(1)?.asLong() ?: base.rawFundsGoldHard,
        )
    }

    private fun applyChapterPatches(
        baseChapters: Array<ChapterDef?>,
        patches: List<Map<String, Any?>>,
    ): Array<ChapterDef?> {
        if (patches.isEmpty()) return baseChapters
        var maxIdx = baseChapters.size - 1
        for (patch in patches) {
            val idx = patch.reqInt("index")
            require(idx >= 0) { "Chapter index must be non-negative: $idx" }
            if (idx > maxIdx) maxIdx = idx
        }
        val result = baseChapters.copyOf(maxIdx + 1)
        for (patch in patches) {
            val idx = patch.reqInt("index")
            val existing = result[idx]
            result[idx] = if (existing != null) {
                patchChapter(existing, patch)
            } else {
                parseChapter(idx, patch)
            }
        }
        return result
    }

    private fun parseWeaponTriangle(
        doc: Map<String, Any?>,
        fallback: WeaponTriangleTable,
    ): WeaponTriangleTable {
        val rawRules = doc["weaponTriangle"]?.asList() ?: return fallback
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

    private fun parseEffectiveness(
        doc: Map<String, Any?>,
        fallback: EffectivenessTable,
    ): EffectivenessTable {
        val eff = doc["effectiveness"]?.asObject() ?: return fallback
        fun intArrayOr(key: String, default: IntArray): IntArray =
            eff[key]?.asList()?.let { list ->
                IntArray(list.size) { list[it].asInt() }
            } ?: default
        val monsters = intArrayOr("monsters", fallback.rawMonsterClassIds)
        val flier = intArrayOr("flier", fallback.rawFlierClassIds)
        val flierAndMonsters = intArrayOr("flierAndMonsters", fallback.rawFlierAndMonsterClassIds)
        val maxFromLists = maxOf(
            monsters.maxOrNull() ?: 0,
            flier.maxOrNull() ?: 0,
            flierAndMonsters.maxOrNull() ?: 0,
        )
        return EffectivenessTable(
            monsterClasses = monsters,
            flierClasses = flier,
            flierAndMonsterClasses = flierAndMonsters,
            maxClassId = maxOf(fallback.maxTrackedClassId, maxFromLists, 255),
        )
    }

    private fun normalizeBgm(raw: Int): Int =
        if (raw == RAW_NO_BGM || raw < 0) ChapterDef.NO_BGM else raw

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

    private fun mergeStats(base: UnitStats, patch: Map<String, Any?>): UnitStats = UnitStats(
        hp = patch["hp"]?.asInt() ?: base.hp,
        pow = patch["pow"]?.asInt() ?: base.pow,
        skl = patch["skl"]?.asInt() ?: base.skl,
        spd = patch["spd"]?.asInt() ?: base.spd,
        def = patch["def"]?.asInt() ?: base.def,
        res = patch["res"]?.asInt() ?: base.res,
        lck = patch["lck"]?.asInt() ?: base.lck,
        con = patch["con"]?.asInt() ?: base.con,
        mov = patch["mov"]?.asInt() ?: base.mov,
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

    private fun mergeGrowths(base: GrowthRates, patch: Map<String, Any?>): GrowthRates =
        GrowthRates(
            hp = patch["hp"]?.asInt() ?: base.hp,
            pow = patch["pow"]?.asInt() ?: base.pow,
            skl = patch["skl"]?.asInt() ?: base.skl,
            spd = patch["spd"]?.asInt() ?: base.spd,
            def = patch["def"]?.asInt() ?: base.def,
            res = patch["res"]?.asInt() ?: base.res,
            lck = patch["lck"]?.asInt() ?: base.lck,
        )

    private fun parseWeaponRanks(obj: Map<String, Any?>): WeaponRanks {
        val values = IntArray(WeaponType.RANK_SLOT_COUNT) { i ->
            obj[WEAPON_RANK_NAMES[i]]?.asInt() ?: 0
        }
        return WeaponRanks(values)
    }

    private fun mergeWeaponRanks(base: WeaponRanks, patch: Map<String, Any?>): WeaponRanks {
        val values = IntArray(WeaponType.RANK_SLOT_COUNT) { i ->
            patch[WEAPON_RANK_NAMES[i]]?.asInt() ?: base[i]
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
        this as? Map<String, Any?>
            ?: throw IllegalArgumentException("Expected JSON object, got $this")

    @Suppress("UNCHECKED_CAST")
    private fun Any?.asList(): List<Any?> =
        this as? List<Any?>
            ?: throw IllegalArgumentException("Expected JSON array, got $this")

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
