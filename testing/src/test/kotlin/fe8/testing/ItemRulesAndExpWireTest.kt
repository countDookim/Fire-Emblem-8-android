package fe8.testing

import fe8.data.GameDatabase
import fe8.data.ItemAttribute
import fe8.data.WeaponType
import fe8.data.loader.RomGameDatabaseLoader
import fe8.domain.Faction
import fe8.domain.GameUnit
import fe8.domain.ItemStack
import fe8.domain.combat.CombatContext
import fe8.domain.combat.Combatant
import fe8.domain.combat.VanillaExpAndGrowthRules
import fe8.domain.item.ItemRules
import fe8.domain.item.WeaponRank
import fe8.game.RomView
import fe8.game.bm.ActiveUnit
import fe8.game.bm.ItemInfo
import fe8.game.bm.ItemUse
import fe8.game.bm.UnitTable
import gba.testkit.AllocationMeter
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/**
 * Behavioral, wire, and zero-allocation tests for `fe8.domain.item.ItemRules` and the
 * `fe8.domain.combat.VanillaExpAndGrowthRules` battle EXP APIs (`MIG-1c`).
 */
class ItemRulesAndExpWireTest {
    private val assetsRoot: Path = Path.of(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
    )
    private val romFile: File = assetsRoot.resolve("baserom.gba").toFile()

    private fun loadDb(): GameDatabase {
        assumeTrue(romFile.isFile, "baserom.gba not present")
        return RomGameDatabaseLoader.load(romFile.readBytes())
    }

    @Test
    fun `weapon rank tiers and progress bar match vanilla thresholds`() {
        assertEquals(WeaponRank.NONE, WeaponRank.fromExp(0))
        assertEquals(WeaponRank.E, WeaponRank.fromExp(1))
        assertEquals(WeaponRank.E, WeaponRank.fromExp(30))
        assertEquals(WeaponRank.D, WeaponRank.fromExp(31))
        assertEquals(WeaponRank.D, WeaponRank.fromExp(70))
        assertEquals(WeaponRank.C, WeaponRank.fromExp(71))
        assertEquals(WeaponRank.C, WeaponRank.fromExp(120))
        assertEquals(WeaponRank.B, WeaponRank.fromExp(121))
        assertEquals(WeaponRank.B, WeaponRank.fromExp(180))
        assertEquals(WeaponRank.A, WeaponRank.fromExp(181))
        assertEquals(WeaponRank.A, WeaponRank.fromExp(250))
        assertEquals(WeaponRank.S, WeaponRank.fromExp(251))
        assertEquals(WeaponRank.S, WeaponRank.fromExp(255))

        val progress = IntArray(2)
        ItemRules.weaponExpProgress(0, progress)
        assertEquals(0, progress[0])
        assertEquals(0, progress[1])

        ItemRules.weaponExpProgress(11, progress)
        assertEquals(10, progress[0])
        assertEquals(30, progress[1])

        ItemRules.weaponExpProgress(191, progress)
        assertEquals(10, progress[0])
        assertEquals(70, progress[1])

        ItemRules.weaponExpProgress(251, progress)
        assertEquals(0, progress[0])
        assertEquals(0, progress[1])
    }

    @Test
    fun `raw rom loader resolves consumable and heal staff item symbols`() {
        val db = loadDb()
        val expected = mapOf(
            "STAFF_HEAL" to 0x4B,
            "STAFF_MEND" to 0x4C,
            "STAFF_RECOVER" to 0x4D,
            "STAFF_PHYSIC" to 0x4E,
            "VULNERARY" to 0x6C,
            "ELIXIR" to 0x6D,
            "JUNAFRUIT" to 0xB7,
        )
        for ((name, id) in expected) {
            val def = db.itemByName(name)
            assertNotNull(def, "Missing item symbol $name")
            assertEquals(id, def!!.index, "Index mismatch for $name")
        }
    }

    @Test
    fun `ItemUse backed by GameDatabase matches Franz vulnerary capture`() {
        val db = loadDb()
        val runDir = assetsRoot.resolve("reference/out/ram_trace_ch1_item_use")
        assumeTrue(Files.isDirectory(runDir), "ram_trace_ch1_item_use not present")
        val rom = RomView(listOf(0x08000000 to romFile.readBytes()))
        val franzBytes = Files.readAllBytes(runDir.resolve("franz.watch.bin")).copyOfRange(0, 0x48)
        val units = UnitTable(rom)
        System.arraycopy(franzBytes, 0, units.bytes, units.unitOffset(3), 0x48)
        val active = ActiveUnit().apply {
            unitId = 3
            action.subjectIndex = 3
            action.itemSlotIndex = 2
            action.targetIndex = 3
        }
        val itemUse = ItemUse(units, active, ItemInfo(rom), db)

        assertTrue(itemUse.canUnitUseHealItem(3))
        assertTrue(itemUse.canUnitUseItem(3, 0x036C))
        assertFalse(itemUse.canUnitUseItem(3, 0x2B14))
        assertFalse(itemUse.canUnitUseItem(3, 0x1E4B)) // Heal staff

        itemUse.execVulneraryItem(ItemRules.VULNERARY_HEAL_AMOUNT)
        assertEquals(20, units.currentHp(3))
        assertEquals(-5, itemUse.lastHpChange)
        assertFalse(itemUse.canUnitUseHealItem(3))
        assertFalse(itemUse.canUnitUseItem(3, 0x036C))
    }

    @Test
    fun `updatedWeaponExp enforces eligibility single S rank and tier caps`() {
        val db = loadDb()
        val unit = GameUnit(1, Faction.BLUE).apply {
            maxHp = 20
            currentHp = 20
            weaponRanks[WeaponType.SWORD.index] = 179
            weaponRanks[WeaponType.LANCE.index] = 251
        }
        val ironSword = db.item(0x01)!!
        val unpromoted = db.characterClass(0x02)!! // Eirika Lord
        val combatant = Combatant().apply {
            loadFromUnit(unit, unpromoted, db.character(0x01))
            canCounter = true
            weapon = ItemStack.of(ironSword.index, 46)
            weaponDef = ironSword
            weaponAttributes = ironSword.attributeMask
            weaponType = WeaponType.SWORD
            wexpMultiplier = 2
        }

        // Unpromoted capped at A (181) even when award would exceed.
        assertEquals(
            WeaponRank.A.minExp,
            ItemRules.updatedWeaponExp(combatant, false, false, false),
        )
        assertTrue(
            ItemRules.hasGainedWeaponLevel(combatant, false, false, false),
        )
        assertEquals(-1, ItemRules.updatedWeaponExp(combatant, false, true, false))
        assertEquals(-1, ItemRules.updatedWeaponExp(combatant, false, false, true))

        combatant.canCounter = false
        assertEquals(-1, ItemRules.updatedWeaponExp(combatant, false, false, false))
        // Arena ignores canCounter check.
        assertEquals(
            WeaponRank.A.minExp,
            ItemRules.updatedWeaponExp(combatant, true, false, false),
        )

        // Promoted class with S in lance caps sword at S - 1 (250).
        val general = db.classByName("GENERAL")!!
        unit.weaponRanks[WeaponType.SWORD.index] = 250
        combatant.loadFromUnit(unit, general, db.character(0x01))
        combatant.canCounter = true
        combatant.weapon = ItemStack.of(ironSword.index, 46)
        combatant.weaponDef = ironSword
        combatant.weaponAttributes = ironSword.attributeMask
        combatant.weaponType = WeaponType.SWORD
        combatant.wexpMultiplier = 2
        assertEquals(250, ItemRules.updatedWeaponExp(combatant, false, false, false))

        // Magic damage / monster lock rejected outside arena.
        combatant.weaponAttributes = ironSword.attributeMask or ItemAttribute.MAGIC_DAMAGE.mask
        assertEquals(-1, ItemRules.updatedWeaponExp(combatant, false, false, false))
        combatant.weaponAttributes = ironSword.attributeMask or ItemAttribute.LOCK_3.mask
        assertEquals(-1, ItemRules.updatedWeaponExp(combatant, false, false, false))

        // Weapon break requires surviving with HP > 0.
        combatant.weaponBroke = true
        assertTrue(ItemRules.didBreakWeapon(combatant))
        combatant.currentHp = 0
        assertFalse(ItemRules.didBreakWeapon(combatant))
    }

    @Test
    fun `battle exp rules handle tutorial mode silencer and special classes`() {
        val db = loadDb()
        val ctx = CombatContext()
        val eirikaDef = db.character(0x01)!!
        val eirikaClass = db.characterClass(0x02)!!
        val bishop = db.classByName("BISHOP")!!
        val gorgonEgg = db.classByName("GORGONEGG")!!
        val demonKing = db.classByName("DEMON_KING")!!
        val phantom = db.classByName("PHANTOM")!!

        val actorUnit = GameUnit(1, Faction.BLUE).apply {
            characterId = 1
            classId = eirikaClass.classId
            level = 5
            exp = 0
            maxHp = 20
            currentHp = 20
        }
        val targetUnit = GameUnit(0x81, Faction.RED).apply {
            characterId = 0x68
            classId = eirikaClass.classId
            level = 1
            maxHp = 20
            currentHp = 0
        }
        val actor = Combatant().apply {
            loadFromUnit(actorUnit, eirikaClass, eirikaDef)
            nonZeroDamage = true
        }
        val target = Combatant().apply {
            loadFromUnit(targetUnit, eirikaClass, db.character(0x68))
        }

        // Normal vs tutorial kill EXP (tutorial halves actor power when target <= actor).
        val normalKill = VanillaExpAndGrowthRules.killExpBonus(
            actor, target, db, isLinkArena = false, chapterModeIndex = 0,
        )
        val tutorialKill = VanillaExpAndGrowthRules.killExpBonus(
            actor, target, db, isLinkArena = false, chapterModeIndex = 1,
        )
        assertTrue(tutorialKill > normalKill)

        // Special class overrides.
        target.loadFromUnit(targetUnit, gorgonEgg, db.character(0x68))
        assertEquals(
            50,
            VanillaExpAndGrowthRules.modifySpecialExp(actor, target, 12, db),
        )
        target.currentHp = 5
        assertEquals(
            0,
            VanillaExpAndGrowthRules.modifySpecialExp(actor, target, 12, db),
        )
        target.currentHp = 0
        target.loadFromUnit(targetUnit, demonKing, db.character(0x68))
        assertEquals(
            0,
            VanillaExpAndGrowthRules.modifySpecialExp(actor, target, 80, db),
        )
        actor.loadFromUnit(actorUnit, phantom, eirikaDef)
        target.loadFromUnit(targetUnit, eirikaClass, db.character(0x68))
        assertEquals(
            0,
            VanillaExpAndGrowthRules.modifySpecialExp(actor, target, 40, db),
        )

        // Zero damage grants exactly 1 EXP when eligible.
        actor.loadFromUnit(actorUnit, bishop, eirikaDef)
        actor.nonZeroDamage = false
        assertEquals(
            1,
            VanillaExpAndGrowthRules.computeBattleExpGain(actor, target, ctx, db),
        )

        // Assassin silencer doubles kill EXP bonus.
        val assassin = db.characterClass(0x17)!!
        actor.loadFromUnit(actorUnit, assassin, eirikaDef)
        actor.nonZeroDamage = true
        assertEquals(1, VanillaExpAndGrowthRules.expMultiplier(actor, false))
        assertEquals(2, VanillaExpAndGrowthRules.expMultiplier(actor, true))
    }

    @Test
    @Tag("serial")
    fun `item and exp domain rules allocate zero bytes in steady state`() {
        val db = loadDb()
        if (!AllocationMeter.supported) return
        val ctx = CombatContext()
        val unit = GameUnit(1, Faction.BLUE).apply {
            characterId = 1
            classId = 2
            level = 5
            exp = 10
            maxHp = 20
            currentHp = 15
            weaponRanks[WeaponType.SWORD.index] = 10
        }
        val enemy = GameUnit(0x81, Faction.RED).apply {
            characterId = 0x68
            classId = 0x3D
            level = 2
            maxHp = 20
            currentHp = 0
        }
        val sword = db.item(0x01)!!
        val actor = Combatant().apply {
            loadFromUnit(unit, db.characterClass(2), db.character(1))
            canCounter = true
            weapon = ItemStack.of(sword.index, 46)
            weaponDef = sword
            weaponAttributes = sword.attributeMask
            weaponType = WeaponType.SWORD
            wexpMultiplier = 2
            nonZeroDamage = true
        }
        val target = Combatant().apply {
            loadFromUnit(enemy, db.characterClass(0x3D), db.character(0x68))
        }
        val progress = IntArray(2)

        val bytes = AllocationMeter.measureMin(warmup = 30, iterations = 20) {
            ItemRules.weaponExpProgress(42, progress)
            ItemRules.updatedWeaponExp(actor, false, false, false)
            ItemRules.canUseHealItem(unit)
            VanillaExpAndGrowthRules.computeBattleExpGain(actor, target, ctx, db)
        }
        assertEquals(0L, bytes, "ItemRules + ExpRules allocated $bytes bytes")
    }
}
