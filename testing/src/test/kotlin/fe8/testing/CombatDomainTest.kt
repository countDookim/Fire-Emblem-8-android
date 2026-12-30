package fe8.testing

import fe8.data.CharacterDef
import fe8.data.ClassDef
import fe8.data.GameDatabase
import fe8.data.GrowthRates
import fe8.data.ItemDef
import fe8.domain.Faction
import fe8.domain.GameUnit
import fe8.domain.ItemStack
import fe8.domain.UnitStateFlag
import fe8.domain.combat.CombatContext
import fe8.domain.combat.CombatHit
import fe8.domain.combat.CombatHitFlag
import fe8.domain.combat.CombatResolver
import fe8.domain.combat.CombatRng
import fe8.domain.combat.Combatant
import fe8.domain.combat.LevelUpGains
import fe8.domain.combat.SkillHook
import fe8.domain.combat.VanillaBattleFormula
import fe8.domain.combat.VanillaExpAndGrowthRules
import gba.testkit.AllocationMeter
import gba.vfs.DirectoryLayer
import gba.vfs.VirtualFileSystem
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/**
 * Unit, moddability, and zero-allocation tests for `fe8.domain.combat.*` (`MIG-1a`).
 */
class CombatDomainTest {
    private class ScriptedRng(private val values: IntArray) : CombatRng {
        var cursor: Int = 0
        var draws: Int = 0

        override fun nextRn100(): Int {
            draws++
            val v = values[cursor % values.size]
            cursor++
            return v
        }

        override fun roll1Rn(threshold: Int): Boolean = nextRn100() < threshold

        override fun roll2Rn(threshold: Int): Boolean {
            val a = nextRn100()
            val b = nextRn100()
            return ((a + b) / 2) < threshold
        }
    }

    private fun loadDb(): GameDatabase {
        val assets = System.getenv("FE8_ASSETS")
        assumeTrue(!assets.isNullOrBlank(), "FE8_ASSETS not set")
        val extracted = File(assets, "extracted")
        assumeTrue(File(extracted, "data/items.json").isFile, "extracted/data/items.json not found")
        val vfs = VirtualFileSystem().apply {
            mount(DirectoryLayer(extracted, "base"))
        }
        return GameDatabase.load(vfs)
    }

    private fun makeUnit(
        db: GameDatabase,
        unitId: Int,
        faction: Faction,
        charId: Int,
        classId: Int,
        item: ItemDef,
        hp: Int,
        pow: Int,
        skl: Int,
        spd: Int,
        def: Int,
        res: Int,
        lck: Int,
    ): GameUnit = GameUnit(unitId, faction).apply {
        this.characterId = charId
        this.classId = classId
        this.level = 1
        this.maxHp = hp
        this.currentHp = hp
        this.pow = pow
        this.skl = skl
        this.spd = spd
        this.def = def
        this.res = res
        this.lck = lck
        this.inventory[0] = ItemStack.of(item.index, item.maxUses.coerceAtLeast(1))
        check(db.characterClass(classId) != null) { "Missing class $classId" }
    }

    @Test
    fun `weapon triangle and lancereaver reverse-and-double rules match vanilla`() {
        val db = loadDb()
        val sword = db.itemByName("SWORD_IRON")!!
        val axe = db.itemByName("AXE_IRON")!!
        val lanceReaver = db.itemByName("SWORD_LANCEREAVER")!!
        val lance = db.itemByName("LANCE_IRON")!!

        val eirika = makeUnit(db, 1, Faction.BLUE, 1, 2, sword, 16, 4, 8, 9, 3, 1, 5)
        val fighter = makeUnit(db, 0x81, Faction.RED, 0x68, 0x3F, axe, 24, 6, 4, 5, 3, 0, 0)

        val resolver = CombatResolver(db)
        val ctx = CombatContext()
        val rng = ScriptedRng(intArrayOf(50))

        resolver.resolve(ctx, eirika, fighter, range = 1, rng = rng, unwind = false)
        assertEquals(15, ctx.actor.wTriangleHitBonus)
        assertEquals(1, ctx.actor.wTriangleDmgBonus)
        assertEquals(-15, ctx.target.wTriangleHitBonus)
        assertEquals(-1, ctx.target.wTriangleDmgBonus)

        // Lancereaver vs Lance flips sword disadvantage (-15/-1) and doubles to (+30/+2).
        eirika.inventory[0] = ItemStack.of(lanceReaver.index, lanceReaver.maxUses)
        fighter.inventory[0] = ItemStack.of(lance.index, lance.maxUses)
        resolver.resolve(ctx, eirika, fighter, range = 1, rng = rng, unwind = false)
        assertEquals(30, ctx.actor.wTriangleHitBonus)
        assertEquals(2, ctx.actor.wTriangleDmgBonus)
        assertEquals(-30, ctx.target.wTriangleHitBonus)
        assertEquals(-2, ctx.target.wTriangleDmgBonus)
    }

    @Test
    fun `stats formulas and follow-up speed threshold match bmbattle spec`() {
        val db = loadDb()
        val sword = db.itemByName("SWORD_IRON")!!
        val axe = db.itemByName("AXE_IRON")!!

        val actor = makeUnit(db, 1, Faction.BLUE, 1, 2, sword, 16, 4, 8, 9, 3, 1, 5)
        val target = makeUnit(db, 0x81, Faction.RED, 0x68, 0x3F, axe, 24, 6, 4, 5, 3, 0, 0)

        val resolver = CombatResolver(db)
        val ctx = CombatContext()
        val rng = ScriptedRng(intArrayOf(50))

        resolver.resolve(ctx, actor, target, range = 1, rng = rng, unwind = false)
        assertEquals(4 + sword.might + 1, ctx.actor.battleAttack)
        assertEquals(3, ctx.actor.battleDefense)
        assertEquals(9, ctx.actor.battleSpeed)
        assertEquals(8 * 2 + sword.hit + 5 / 2 + 15, ctx.actor.battleHitRate)
        assertEquals(9 * 2 + 5, ctx.actor.battleAvoidRate)
        assertEquals(sword.crit + 8 / 2, ctx.actor.battleCritRate)
        assertEquals(5, ctx.actor.battleDodgeRate)
        assertTrue(resolver.formula.canFollowUp(ctx.actor, ctx.target))
        assertTrue(resolver.formula.actorFollowsUp(ctx.actor, ctx.target))

        // Speed diff of 3 does not follow up.
        target.spd = actor.spd - 3
        val lightTarget = target
        resolver.resolve(ctx, actor, lightTarget, range = 1, rng = rng, unwind = false)
        val effDiff = kotlin.math.abs(ctx.actor.battleSpeed - ctx.target.battleSpeed)
        assertEquals(effDiff >= 4, resolver.formula.canFollowUp(ctx.actor, ctx.target))

        // Target speed > 250 suppresses follow-up (vanilla quirk).
        target.spd = 251
        assertFalse(
            VanillaBattleFormula(db).canFollowUp(
                Combatant().apply { battleSpeed = 260; weapon = ItemStack.of(sword.index, 1) },
                Combatant().apply { battleSpeed = 251; weapon = ItemStack.of(axe.index, 1) },
            ),
        )
    }

    @Test
    fun `round unwind handles actor retaliate follow-up KO and zero-RNG simulate`() {
        val db = loadDb()
        val sword = db.itemByName("SWORD_IRON")!!
        val axe = db.itemByName("AXE_IRON")!!

        val actor = makeUnit(db, 1, Faction.BLUE, 1, 2, sword, 20, 6, 10, 12, 5, 2, 5)
        val target = makeUnit(db, 0x81, Faction.RED, 0x68, 0x3F, axe, 30, 6, 6, 5, 2, 0, 0)

        val resolver = CombatResolver(db)
        val ctx = CombatContext()

        // Hit (rn=10) + no crit (rn=90) across 3 strikes: actor, retaliate, actor follow-up.
        val rng = ScriptedRng(intArrayOf(10, 10, 90))
        resolver.resolve(ctx, actor, target, range = 1, rng = rng, simulate = false, unwind = true)
        assertEquals(3, ctx.hitCount)
        assertTrue(ctx.hits[0].isBegin)
        assertTrue(ctx.hits[1].has(CombatHitFlag.RETALIATE))
        assertTrue(ctx.hits[2].has(CombatHitFlag.FOLLOWUP))
        assertTrue(ctx.hits[2].isEnd)
        assertEquals(9, rng.draws)

        // Simulate consumes zero RNG draws.
        val simRng = ScriptedRng(intArrayOf(99))
        resolver.resolve(ctx, actor, target, range = 1, rng = simRng, simulate = true)
        assertEquals(0, simRng.draws)

        // Lethal first hit ends combat immediately with no retaliate or follow-up.
        target.currentHp = 5
        val koRng = ScriptedRng(intArrayOf(1, 1, 99))
        resolver.resolve(ctx, actor, target, range = 1, rng = koRng, simulate = false)
        assertEquals(1, ctx.hitCount)
        assertTrue(ctx.hits[0].isFinish)
        assertTrue(ctx.hits[0].isEnd)
    }

    @Test
    fun `custom SkillHook modifies combat damage cleanly and disabling restores vanilla`() {
        val db = loadDb()
        val sword = db.itemByName("SWORD_IRON")!!
        val axe = db.itemByName("AXE_IRON")!!
        val actor = makeUnit(db, 1, Faction.BLUE, 1, 2, sword, 20, 6, 10, 8, 5, 2, 5)
        val target = makeUnit(db, 0x81, Faction.RED, 0x68, 0x3F, axe, 30, 6, 6, 8, 2, 0, 0)

        val ctx = CombatContext()
        val vanilla = CombatResolver(db)
        vanilla.resolve(ctx, actor, target, range = 1, rng = ScriptedRng(intArrayOf(0, 0, 99)))
        val vanillaDmg = ctx.hits[0].hpChange

        val bonusHook = object : SkillHook {
            override fun modifyDamage(
                attacker: Combatant,
                defender: Combatant,
                hit: CombatHit,
                damage: Int,
            ): Int = damage + 7
        }
        val modded = CombatResolver(db, skillHook = bonusHook)
        modded.resolve(ctx, actor, target, range = 1, rng = ScriptedRng(intArrayOf(0, 0, 99)))
        assertEquals(vanillaDmg + 7, ctx.hits[0].hpChange)

        // Re-running with vanilla restores exact original damage.
        vanilla.resolve(ctx, actor, target, range = 1, rng = ScriptedRng(intArrayOf(0, 0, 99)))
        assertEquals(vanillaDmg, ctx.hits[0].hpChange)
    }

    @Test
    fun `ExpAndGrowthRules respects RNG order, over-100 growths, caps, and GROWTH_BOOST`() {
        val db = loadDb()
        val cls: ClassDef = db.characterClass(2)!!
        val baseChar: CharacterDef = db.character(1)!!
        val testChar = CharacterDef(
            characterId = baseChar.characterId,
            id = baseChar.id,
            nameTextId = baseChar.nameTextId,
            descTextId = baseChar.descTextId,
            defaultClassName = baseChar.defaultClassName,
            defaultClassId = baseChar.defaultClassId,
            portraitId = baseChar.portraitId,
            miniPortraitId = baseChar.miniPortraitId,
            affinity = baseChar.affinity,
            sortOrder = baseChar.sortOrder,
            baseLevel = 1,
            bases = baseChar.bases,
            baseRanks = baseChar.baseRanks,
            growths = GrowthRates(hp = 120, pow = 50, skl = 40, spd = 10, def = 20, res = 0, lck = 95),
            attributeMask = baseChar.attributeMask,
            supports = baseChar.supports,
            visitGroup = baseChar.visitGroup,
        )
        val unit = GameUnit(1, Faction.BLUE).apply {
            maxHp = 16
            pow = cls.caps.pow // capped -> 0 gain
            skl = 5
            spd = 5
            def = 5
            res = 5
            lck = 5
        }
        val gains = LevelUpGains()
        // RN draws: hp(15<20->+1+1=2), pow(capped->0 draws), skl(39<40->1), spd(10<10 false->0),
        // def(25->0), res(0->0), lck(90<95->1).
        val rng = ScriptedRng(intArrayOf(15, 39, 10, 25, 0, 90))
        VanillaExpAndGrowthRules.rollLevelUp(unit, testChar, cls, rng, gains)
        assertEquals(2, gains.hp)
        assertEquals(0, gains.pow)
        assertEquals(1, gains.skl)
        assertEquals(0, gains.spd)
        assertEquals(0, gains.def)
        assertEquals(0, gains.res)
        assertEquals(1, gains.lck)

        // With GROWTH_BOOST (+5%), spd=15% and RN=10 hits!
        unit.addState(UnitStateFlag.GROWTH_BOOST)
        val boostRng = ScriptedRng(intArrayOf(15, 39, 10, 25, 0, 90))
        VanillaExpAndGrowthRules.rollLevelUp(unit, testChar, cls, boostRng, gains)
        assertEquals(1, gains.spd)
    }

    @Test
    @Tag("serial")
    fun `CombatResolver steady state allocates 0 bytes`() {
        val db = loadDb()
        val sword = db.itemByName("SWORD_IRON")!!
        val axe = db.itemByName("AXE_IRON")!!
        val actor = makeUnit(db, 1, Faction.BLUE, 1, 2, sword, 20, 6, 10, 12, 5, 2, 5)
        val target = makeUnit(db, 0x81, Faction.RED, 0x68, 0x3F, axe, 30, 6, 6, 5, 2, 0, 0)
        val resolver = CombatResolver(db)
        val ctx = CombatContext()
        val rng = ScriptedRng(intArrayOf(10, 10, 90))

        if (AllocationMeter.supported) {
            val bytes = AllocationMeter.measureMin(warmup = 30, iterations = 20) {
                resolver.resolve(ctx, actor, target, range = 1, rng = rng, simulate = false)
            }
            assertEquals(0L, bytes, "CombatResolver.resolve must allocate 0 B steady-state")
        }
    }
}
