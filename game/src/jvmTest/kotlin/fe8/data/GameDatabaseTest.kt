package fe8.data

import fe8.data.loader.RomGameDatabaseLoader
import fe8.game.RomView
import fe8.game.bm.BattleUnit
import fe8.game.bm.BmBattle
import fe8.game.bm.BmSt
import fe8.game.bm.ChapterData
import fe8.game.bm.ItemInfo
import fe8.game.bm.PlaySt
import fe8.game.bm.UnitLoader
import fe8.game.bm.UnitTable
import gbafe.core.rng.RngService
import gba.vfs.DirectoryLayer
import gba.vfs.VfsLayer
import gba.vfs.VirtualFileSystem
import java.io.File
import java.lang.management.ManagementFactory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Behavioral, parity, override, and zero-allocation tests for [GameDatabase],
 * [VfsGameDatabaseLoader], and [RomGameDatabaseLoader].
 */
class GameDatabaseTest {

    private fun assetsDir(): File =
        File(System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets")

    private fun loadRomBytes(): ByteArray {
        val file = File(assetsDir(), "baserom.gba")
        assumeTrue(file.isFile, "FE8_ASSETS baserom.gba not present")
        return file.readBytes()
    }

    private fun baseVfs(): VirtualFileSystem {
        val extracted = File(assetsDir(), "extracted")
        assumeTrue(File(extracted, "data/items.json").isFile, "FE8_ASSETS extracted/data not present")
        return VirtualFileSystem().apply {
            mount(DirectoryLayer(extracted, "base"))
        }
    }

    private class MemoryLayer(
        override val origin: String,
        private val files: Map<String, String>,
    ) : VfsLayer {
        override fun exists(path: String): Boolean = path in files
        override fun read(path: String): ByteArray = files.getValue(path).encodeToByteArray()
        override fun list(dir: String): List<String> =
            files.keys.filter { it.startsWith(dir) }.sorted()
    }

    @Test
    fun `rom database matches legacy ItemInfo across all items`() {
        val romBytes = loadRomBytes()
        val romView = RomView.ofRom(romBytes)
        val legacyItems = ItemInfo(romView)
        val db = RomGameDatabaseLoader.load(romBytes)

        assertEquals(206, db.itemCount)
        assertNull(db.item(-1))
        assertNull(db.item(206))

        for (id in 0 until db.itemCount) {
            val def = checkNotNull(db.item(id))
            val packed = (5 shl 8) or id
            assertEquals(id, def.index)
            assertEquals(legacyItems.getItemType(packed), def.weaponType.index, "type $id")
            assertEquals(legacyItems.getItemAttributes(packed), def.attributeMask, "attrs $id")
            assertEquals(legacyItems.getItemMaxUses(packed), def.effectiveMaxUses, "maxUses $id")
            assertEquals(legacyItems.getItemMight(packed), def.might, "might $id")
            assertEquals(legacyItems.getItemHit(packed), def.hit, "hit $id")
            assertEquals(legacyItems.getItemWeight(packed), def.weight, "weight $id")
            assertEquals(legacyItems.getItemCrit(packed), def.crit, "crit $id")
            assertEquals(legacyItems.getItemMinRange(packed), def.minRange, "minRange $id")
            assertEquals(legacyItems.getItemMaxRange(packed), def.maxRange, "maxRange $id")
            assertEquals(legacyItems.getItemEncodedRange(packed), def.encodedRange, "range $id")
            assertEquals(legacyItems.getItemRequiredExp(packed), def.rankExp, "rankExp $id")
            assertEquals(legacyItems.getItemAwardedExp(packed), def.weaponExp, "weaponExp $id")
            assertEquals(legacyItems.getItemIconId(packed), def.iconId, "icon $id")
            assertEquals(legacyItems.getItemUseEffect(packed), def.useEffect, "useEffect $id")
            assertEquals(legacyItems.getItemWeaponEffect(packed), def.weaponEffect.index, "wfx $id")
            assertEquals(legacyItems.getItemDescId(packed), def.descTextId, "desc $id")
            assertEquals(legacyItems.getItemCost(packed), def.costForUses(5), "cost $id")
            assertEquals(legacyItems.getItemHpBonus(packed), def.statBonuses.hp, "hpBonus $id")
            assertEquals(legacyItems.getItemPowBonus(packed), def.statBonuses.pow, "powBonus $id")
            assertEquals(legacyItems.getItemSklBonus(packed), def.statBonuses.skl, "sklBonus $id")
            assertEquals(legacyItems.getItemSpdBonus(packed), def.statBonuses.spd, "spdBonus $id")
            assertEquals(legacyItems.getItemDefBonus(packed), def.statBonuses.def, "defBonus $id")
            assertEquals(legacyItems.getItemResBonus(packed), def.statBonuses.res, "resBonus $id")
            assertEquals(legacyItems.getItemLckBonus(packed), def.statBonuses.lck, "lckBonus $id")
            // Packed item word lookup resolves low byte identically.
            assertEquals(def.index, checkNotNull(db.item(packed)).index)
        }
    }

    @Test
    fun `rom database matches legacy ChapterData across all chapters`() {
        val romBytes = loadRomBytes()
        val romView = RomView.ofRom(romBytes)
        val legacyChapters = ChapterData(romView)
        val db = RomGameDatabaseLoader.load(romBytes)

        assertEquals(ChapterData.CHAPTER_COUNT, db.chapterCount)
        assertNull(db.chapter(-1))
        assertNull(db.chapter(ChapterData.CHAPTER_COUNT))

        for (i in 0 until db.chapterCount) {
            val ch = checkNotNull(db.chapter(i))
            assertEquals(i, ch.chapterIndex)
            assertEquals(legacyChapters.obj1Id(i), ch.mapAssets.obj1Id, "obj1 $i")
            assertEquals(legacyChapters.obj2Id(i), ch.mapAssets.obj2Id, "obj2 $i")
            assertEquals(legacyChapters.paletteId(i), ch.mapAssets.paletteId, "pal $i")
            assertEquals(legacyChapters.tileConfigId(i), ch.mapAssets.tileConfigId, "cfg $i")
            assertEquals(legacyChapters.mainLayerId(i), ch.mapAssets.mainLayerId, "main $i")
            assertEquals(legacyChapters.objAnimId(i), ch.mapAssets.objAnimId, "objAnim $i")
            assertEquals(legacyChapters.paletteAnimId(i), ch.mapAssets.paletteAnimId, "palAnim $i")
            assertEquals(legacyChapters.changeLayerId(i), ch.mapAssets.changeLayerId, "change $i")
            assertEquals(legacyChapters.mapEventDataId(i), ch.mapEventDataId, "event $i")
            assertEquals(legacyChapters.initialFogLevel(i), ch.initialFogLevel, "fog $i")
            assertEquals(legacyChapters.chapTitleId(i), ch.titleGraphicId, "title $i")
            assertEquals(legacyChapters.initialPosX(i), ch.initialCameraX, "posX $i")
            assertEquals(legacyChapters.initialPosY(i), ch.initialCameraY, "posY $i")
            assertEquals(legacyChapters.initialWeather(i), ch.initialWeather.id, "weather $i")
            assertEquals(legacyChapters.fadeToBlack(i) != 0, ch.fadeToBlack, "fade $i")
            assertEquals(legacyChapters.statusObjectiveTextId(i), ch.statusObjectiveTextId, "obj $i")
            assertEquals(
                legacyChapters.victorySongEnemyThreshold(i),
                ch.victorySongEnemyThreshold,
                "victory $i",
            )
            for (slot in 0 until ChapterDef.BGM_SLOTS) {
                assertEquals(legacyChapters.mapBgmId(i, slot), ch.bgmId(slot), "bgm $i/$slot")
            }
            for (rank in 0 until ChapterDef.RANK_COUNT) {
                for (hard in listOf(false, true)) {
                    assertEquals(
                        legacyChapters.turnsForTacticsRank(i, rank, hard),
                        ch.tacticsTurnLimit(rank, hard),
                        "tactics $i/$rank/$hard",
                    )
                    assertEquals(
                        legacyChapters.gainedExpForExpRank(i, rank, hard),
                        ch.expRankThreshold(rank, hard),
                        "exp $i/$rank/$hard",
                    )
                }
            }
            for (hard in listOf(false, true)) {
                assertEquals(
                    legacyChapters.goldForFundsRank(i, hard).toLong() and 0xFFFFFFFFL,
                    ch.fundsRankGold(hard),
                    "funds $i/$hard",
                )
            }
        }
    }

    @Test
    fun `rom database matches raw character and class table layout`() {
        val romBytes = loadRomBytes()
        val rom = RomView.ofRom(romBytes)
        val db = RomGameDatabaseLoader.load(romBytes)

        assertEquals(256, db.characterCount)
        assertEquals(127, db.classCount)
        assertNull(db.character(0))
        assertNull(db.characterClass(0))

        for (charId in 1..256) {
            val ch = checkNotNull(db.character(charId))
            val addr = UnitLoader.CHARACTER_DATA + (charId - 1) * UnitLoader.CHARACTER_DATA_SIZE
            assertEquals(rom.u16(addr), ch.nameTextId)
            assertEquals(rom.u8(addr + 5), ch.defaultClassId)
            assertEquals(rom.u16(addr + 6), ch.portraitId)
            assertEquals(rom.u8(addr + 9), ch.affinity.index)
            assertEquals(rom.u8(addr + 0x0B).toByte().toInt(), ch.baseLevel)
            assertEquals(rom.u8(addr + 0x0C).toByte().toInt(), ch.bases.hp)
            assertEquals(rom.u8(addr + 0x13).toByte().toInt(), ch.bases.con)
            assertEquals(rom.u8(addr + 0x1C), ch.growths.hp)
            assertEquals(rom.u32(addr + 0x28), ch.attributeMask)
        }

        for (classId in 1..127) {
            val cl = checkNotNull(db.characterClass(classId))
            val addr = UnitLoader.CLASS_DATA + (classId - 1) * UnitLoader.CLASS_DATA_SIZE
            assertEquals(rom.u16(addr), cl.nameTextId)
            assertEquals(rom.u8(addr + 5), cl.promotionClassId)
            assertEquals(rom.u8(addr + 6), cl.mapSpriteId)
            assertEquals(rom.u8(addr + 0x0B).toByte().toInt(), cl.bases.hp)
            assertEquals(rom.u8(addr + 0x12).toByte().toInt(), cl.bases.mov)
            assertEquals(rom.u8(addr + 0x13).toByte().toInt(), cl.caps.hp)
            assertEquals(rom.u8(addr + 0x1B).toByte().toInt(), cl.growths.hp)
            assertEquals(rom.u8(addr + 0x22).toByte().toInt(), cl.promotionGains.hp)
            assertEquals(rom.u32(addr + 0x28), cl.attributeMask)
        }
    }

    @Test
    fun `vfs database matches rom database across all tables`() {
        val romBytes = loadRomBytes()
        val romDb = RomGameDatabaseLoader.load(romBytes)
        val vfsDb = GameDatabase.load(baseVfs())

        assertEquals(romDb.itemCount, vfsDb.itemCount)
        assertEquals(romDb.classCount, vfsDb.classCount)
        assertEquals(romDb.characterCount, vfsDb.characterCount)
        assertEquals(romDb.terrainCount, vfsDb.terrainCount)
        assertEquals(romDb.chapterCount, vfsDb.chapterCount)
        assertTrue(vfsDb.terrainTableNames.isNotEmpty())

        for (i in 0 until romDb.itemCount) {
            val a = checkNotNull(romDb.item(i))
            val b = checkNotNull(vfsDb.item(i))
            assertEquals(a.nameTextId, b.nameTextId, "item $i nameText")
            assertEquals(a.weaponType, b.weaponType, "item $i weaponType")
            assertEquals(a.attributeMask, b.attributeMask, "item $i attrs")
            assertEquals(a.statBonuses, b.statBonuses, "item $i statBonuses")
            assertEquals(a.effectiveAgainstCount, b.effectiveAgainstCount, "item $i effCount")
            for (k in 0 until a.effectiveAgainstCount) {
                assertEquals(a.effectiveAgainstAt(k), b.effectiveAgainstAt(k), "item $i eff[$k]")
            }
            assertEquals(a.maxUses, b.maxUses, "item $i maxUses")
            assertEquals(a.might, b.might, "item $i might")
            assertEquals(a.hit, b.hit, "item $i hit")
            assertEquals(a.weight, b.weight, "item $i weight")
            assertEquals(a.crit, b.crit, "item $i crit")
            assertEquals(a.minRange, b.minRange, "item $i minRange")
            assertEquals(a.maxRange, b.maxRange, "item $i maxRange")
            assertEquals(a.costPerUse, b.costPerUse, "item $i cost")
            assertEquals(a.rankExp, b.rankExp, "item $i rankExp")
            assertEquals(a.iconId, b.iconId, "item $i icon")
            assertEquals(a.useEffect, b.useEffect, "item $i useEffect")
            assertEquals(a.weaponEffect, b.weaponEffect, "item $i weaponEffect")
            assertEquals(a.weaponExp, b.weaponExp, "item $i weaponExp")
        }

        for (id in 1..romDb.maxClassId) {
            val a = checkNotNull(romDb.characterClass(id))
            val b = checkNotNull(vfsDb.characterClass(id))
            assertEquals(a.promotionClassId, b.promotionClassId, "class $id promo")
            assertEquals(a.bases, b.bases, "class $id bases")
            assertEquals(a.caps, b.caps, "class $id caps")
            assertEquals(a.growths, b.growths, "class $id growths")
            assertEquals(a.promotionGains, b.promotionGains, "class $id promoGains")
            assertEquals(a.attributeMask, b.attributeMask, "class $id attrs")
            assertEquals(a.baseRanks, b.baseRanks, "class $id ranks")
            assertEquals(a.moveCostNormal, b.moveCostNormal, "class $id moveNormal")
            assertEquals(a.moveCostRain, b.moveCostRain, "class $id moveRain")
            assertEquals(a.moveCostSnow, b.moveCostSnow, "class $id moveSnow")
            assertEquals(a.terrainAvoid, b.terrainAvoid, "class $id avoid")
            assertEquals(a.terrainDefense, b.terrainDefense, "class $id def")
            assertEquals(a.terrainResistance, b.terrainResistance, "class $id res")
            assertEquals(a.battleAnims.size, b.battleAnims.size, "class $id banims")
            for (k in a.battleAnims.indices) {
                assertEquals(a.battleAnims[k].weaponType, b.battleAnims[k].weaponType)
                assertEquals(a.battleAnims[k].itemId, b.battleAnims[k].itemId)
                assertEquals(a.battleAnims[k].animId, b.battleAnims[k].animId)
            }
        }

        for (id in 1..romDb.maxCharacterId) {
            val a = checkNotNull(romDb.character(id))
            val b = checkNotNull(vfsDb.character(id))
            assertEquals(a.defaultClassId, b.defaultClassId, "char $id defaultClass")
            assertEquals(a.portraitId, b.portraitId, "char $id portrait")
            assertEquals(a.affinity, b.affinity, "char $id affinity")
            assertEquals(a.baseLevel, b.baseLevel, "char $id level")
            assertEquals(a.bases, b.bases, "char $id bases")
            assertEquals(a.baseRanks, b.baseRanks, "char $id ranks")
            assertEquals(a.growths, b.growths, "char $id growths")
            assertEquals(a.attributeMask, b.attributeMask, "char $id attrs")
            assertEquals(a.supports.size, b.supports.size, "char $id supports")
            for (k in a.supports.indices) {
                assertEquals(a.supports[k].partnerId, b.supports[k].partnerId)
                assertEquals(a.supports[k].baseExp, b.supports[k].baseExp)
                assertEquals(a.supports[k].growth, b.supports[k].growth)
            }
        }

        for (t in 0 until romDb.terrainCount) {
            val a = checkNotNull(romDb.terrain(t))
            val b = checkNotNull(vfsDb.terrain(t))
            assertEquals(a.healAmountPercent, b.healAmountPercent, "terrain $t heal")
            assertEquals(a.healsStatus, b.healsStatus, "terrain $t curesStatus")
        }

        for (c in 0 until romDb.chapterCount) {
            val a = checkNotNull(romDb.chapter(c))
            val b = checkNotNull(vfsDb.chapter(c))
            assertEquals(a.internalName, b.internalName, "chapter $c name")
            assertEquals(a.mapAssets, b.mapAssets, "chapter $c map")
            assertEquals(a.initialFogLevel, b.initialFogLevel, "chapter $c fog")
            assertEquals(a.hasPrepScreen, b.hasPrepScreen, "chapter $c prep")
            assertEquals(a.victorySongEnemyThreshold, b.victorySongEnemyThreshold, "chapter $c vic")
            assertEquals(a.fadeToBlack, b.fadeToBlack, "chapter $c fade")
            assertEquals(a.fundsRankGold(false), b.fundsRankGold(false), "chapter $c fundsN")
            assertEquals(a.fundsRankGold(true), b.fundsRankGold(true), "chapter $c fundsH")
        }
    }

    @Test
    fun `weapon triangle matches legacy BmBattle and effectiveness classifies properly`() {
        val romBytes = loadRomBytes()
        val romView = RomView.ofRom(romBytes)
        val table = UnitTable(romView)
        val loader = UnitLoader(table, romView, { 0 }, RngService(), { false })
        val battle = BmBattle(romView, table, loader, PlaySt(), BmSt()) { _, _ -> 0 }
        val db = RomGameDatabaseLoader.load(romBytes)

        assertEquals(WeaponTriangleTable.VANILLA.rules, db.weaponTriangle.rules)
        val attacker = BattleUnit()
        val defender = BattleUnit()
        for (a in WeaponType.entries) {
            for (d in WeaponType.entries) {
                attacker.weaponType = a.index
                attacker.weaponAttributes = 0
                attacker.wTriangleHitBonus = 0
                attacker.wTriangleDmgBonus = 0
                defender.weaponType = d.index
                defender.weaponAttributes = 0
                defender.wTriangleHitBonus = 0
                defender.wTriangleDmgBonus = 0
                battle.battleApplyWeaponTriangleEffect(attacker, defender)
                assertEquals(
                    attacker.wTriangleHitBonus,
                    db.weaponTriangle.hitBonus(a, d),
                    "hit $a vs $d",
                )
                assertEquals(
                    attacker.wTriangleDmgBonus,
                    db.weaponTriangle.damageBonus(a, d),
                    "dmg $a vs $d",
                )
            }
        }

        assertTrue(db.effectiveness.monsterClassCount > 0)
        val flierItems = (0 until db.itemCount).mapNotNull(db::item)
            .filter { it.effectivenessKind == EffectivenessKind.FLIER }
        val flierMonsterItems = (0 until db.itemCount).mapNotNull(db::item)
            .filter { it.effectivenessKind == EffectivenessKind.FLIER_AND_MONSTERS }
        val monsterItems = (0 until db.itemCount).mapNotNull(db::item)
            .filter { it.effectivenessKind == EffectivenessKind.MONSTERS }
        assertTrue(flierItems.isNotEmpty(), "expected flier-effective items")
        assertTrue(flierMonsterItems.isNotEmpty(), "expected flier+monster items")
        assertTrue(monsterItems.isNotEmpty(), "expected monster-effective items")
        assertTrue(flierItems.first().effectivenessKind.negatedByFlyingShield)
        assertTrue(flierMonsterItems.first().effectivenessKind.negatedByFlyingShield)
        assertFalse(monsterItems.first().effectivenessKind.negatedByFlyingShield)
    }

    @Test
    fun `vfs overrides modify item, class, and combat rules and disabling restores vanilla`() {
        val vanillaDb = GameDatabase.load(baseVfs())
        val ironSword = checkNotNull(vanillaDb.itemByName("SWORD_IRON"))
        val eirikaLord = checkNotNull(vanillaDb.classByName("EIRIKA_LORD"))

        val modLayer1 = MemoryLayer(
            origin = "mod:test.balance@1.0.0",
            files = mapOf(
                "data/overrides/items.json" to """
                    {"entries": [{"id": "SWORD_IRON", "might": 12, "hit": 95}]}
                """.trimIndent(),
                "data/overrides/classes.json" to """
                    {"entries": [{"id": "EIRIKA_LORD", "bases": {"hp": 25}, "caps": {"spd": 24}}]}
                """.trimIndent(),
                "data/overrides/combat_tables.json" to """
                    {"weaponTriangle": [
                        {"attacker": "SWORD", "defender": "AXE", "hitBonus": 25, "damageBonus": 3}
                    ]}
                """.trimIndent(),
            ),
        )
        val modLayer2 = MemoryLayer(
            origin = "mod:test.patch2@1.0.0",
            files = mapOf(
                "data/overrides/items.json" to """
                    {"entries": [{"id": "SWORD_IRON", "might": 15}]}
                """.trimIndent(),
            ),
        )

        val moddedVfs = baseVfs().apply {
            mount(modLayer1)
            mount(modLayer2)
        }
        val moddedDb = GameDatabase.load(moddedVfs)

        val modSword = checkNotNull(moddedDb.itemByName("SWORD_IRON"))
        assertEquals(15, modSword.might) // layer 2 overrides layer 1
        assertEquals(95, modSword.hit) // layer 1 preserved
        assertEquals(ironSword.weight, modSword.weight) // untouched vanilla field preserved

        val modClass = checkNotNull(moddedDb.classByName("EIRIKA_LORD"))
        assertEquals(25, modClass.bases.hp) // nested field patched
        assertEquals(eirikaLord.bases.pow, modClass.bases.pow) // sibling nested field preserved
        assertEquals(24, modClass.caps.spd)
        assertEquals(eirikaLord.caps.skl, modClass.caps.skl)

        assertEquals(25, moddedDb.weaponTriangle.hitBonus(WeaponType.SWORD, WeaponType.AXE))
        assertEquals(3, moddedDb.weaponTriangle.damageBonus(WeaponType.SWORD, WeaponType.AXE))
        assertEquals(0, moddedDb.weaponTriangle.hitBonus(WeaponType.LANCE, WeaponType.SWORD))

        // Reloading without mod layers restores exact vanilla values.
        val restoredDb = GameDatabase.load(baseVfs())
        val restoredSword = checkNotNull(restoredDb.itemByName("SWORD_IRON"))
        val restoredClass = checkNotNull(restoredDb.classByName("EIRIKA_LORD"))
        assertEquals(ironSword.might, restoredSword.might)
        assertEquals(ironSword.hit, restoredSword.hit)
        assertEquals(eirikaLord.bases, restoredClass.bases)
        assertEquals(eirikaLord.caps, restoredClass.caps)
        assertEquals(15, restoredDb.weaponTriangle.hitBonus(WeaponType.SWORD, WeaponType.AXE))
        assertEquals(1, restoredDb.weaponTriangle.damageBonus(WeaponType.SWORD, WeaponType.AXE))
    }

    @Test
    fun `weapon rank thresholds and steady database reads allocate zero bytes`() {
        assertEquals(WeaponRank.NONE, WeaponRank.fromExp(0))
        assertEquals(WeaponRank.E, WeaponRank.fromExp(1))
        assertEquals(WeaponRank.E, WeaponRank.fromExp(30))
        assertEquals(WeaponRank.D, WeaponRank.fromExp(31))
        assertEquals(WeaponRank.C, WeaponRank.fromExp(71))
        assertEquals(WeaponRank.B, WeaponRank.fromExp(121))
        assertEquals(WeaponRank.A, WeaponRank.fromExp(181))
        assertEquals(WeaponRank.S, WeaponRank.fromExp(251))
        assertEquals(WeaponRank.S, WeaponRank.fromExp(300))

        val db = GameDatabase.load(baseVfs())
        val threadBean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        @Suppress("DEPRECATION")
        val tid = Thread.currentThread().id
        var acc = 0
        // Warm up JIT and caches.
        repeat(100) {
            acc += db.item(1)!!.might +
                db.characterClass(1)!!.bases.hp +
                db.character(1)!!.growths.spd +
                db.terrain(1)!!.healAmountPercent +
                db.chapter(0)!!.bgmId(0) +
                db.weaponTriangle.hitBonus(WeaponType.SWORD, WeaponType.AXE) +
                db.moveCost(1, 1, WeatherType.FINE)
        }
        val before = threadBean.getThreadAllocatedBytes(tid)
        repeat(1000) {
            acc += db.item(1)!!.might +
                db.characterClass(1)!!.bases.hp +
                db.character(1)!!.growths.spd +
                db.terrain(1)!!.healAmountPercent +
                db.chapter(0)!!.bgmId(0) +
                db.weaponTriangle.hitBonus(WeaponType.SWORD, WeaponType.AXE) +
                db.moveCost(1, 1, WeatherType.FINE)
        }
        val after = threadBean.getThreadAllocatedBytes(tid)
        assertTrue(acc != 0)
        assertEquals(0L, after - before, "Steady-state GameDatabase reads must allocate 0 bytes")
        assertNotNull(db.characterClass(1))
    }
}
