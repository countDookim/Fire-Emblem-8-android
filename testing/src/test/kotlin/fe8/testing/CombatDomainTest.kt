package fe8.testing

import fe8.data.CharacterDef
import fe8.data.ClassDef
import fe8.data.GameDatabase
import fe8.data.GrowthRates
import fe8.data.ItemDef
import fe8.data.UnitAttribute
import fe8.data.WeaponType
import fe8.domain.Faction
import fe8.domain.GameUnit
import fe8.domain.ItemStack
import fe8.domain.UnitStateFlag
import fe8.domain.UnitStatus
import fe8.domain.combat.CombatContext
import fe8.domain.combat.CombatHit
import fe8.domain.combat.CombatHitFlag
import fe8.domain.combat.CombatResolver
import fe8.domain.combat.CombatRng
import fe8.domain.combat.Combatant
import fe8.domain.combat.LevelUpGains
import fe8.domain.combat.SkillHook
import fe8.domain.combat.TriangleAttackChecker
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
        assertFalse(ctx.hits[0].isRetaliation)
        assertFalse(ctx.hits[0].isEnd)
        assertTrue(ctx.hits[1].has(CombatHitFlag.RETALIATE))
        assertTrue(ctx.hits[1].isRetaliation)
        assertFalse(ctx.hits[1].isEnd)
        assertTrue(ctx.hits[2].has(CombatHitFlag.FOLLOWUP))
        assertFalse(ctx.hits[2].isRetaliation)
        assertFalse(ctx.hits[2].isEnd)
        assertTrue(ctx.hits[3].isEnd, "sentinel hit after last real hit must have isEnd=true")
        assertEquals(9, rng.draws)

        // Defender follow-up sets isRetaliation=true and FOLLOWUP (without RETALIATE attr).
        target.spd = 20
        val defFollowRng = ScriptedRng(intArrayOf(10, 10, 90))
        resolver.resolve(ctx, actor, target, range = 1, rng = defFollowRng, simulate = false)
        assertEquals(3, ctx.hitCount)
        assertTrue(ctx.hits[2].has(CombatHitFlag.FOLLOWUP))
        assertFalse(ctx.hits[2].has(CombatHitFlag.RETALIATE))
        assertTrue(ctx.hits[2].isRetaliation)
        assertTrue(ctx.hits[3].isEnd)
        target.spd = 5

        // Simulate consumes zero RNG draws.
        val simRng = ScriptedRng(intArrayOf(99))
        resolver.resolve(ctx, actor, target, range = 1, rng = simRng, simulate = true)
        assertEquals(0, simRng.draws)

        // Lethal first hit ends combat immediately with sentinel isEnd at hits[1].
        target.currentHp = 5
        val koRng = ScriptedRng(intArrayOf(1, 1, 99))
        resolver.resolve(ctx, actor, target, range = 1, rng = koRng, simulate = false)
        assertEquals(1, ctx.hitCount)
        assertTrue(ctx.hits[0].isFinish)
        assertTrue(ctx.hits[0].isKillsTarget)
        assertFalse(ctx.hits[0].isEnd)
        assertTrue(ctx.hits[1].isEnd)
        assertEquals(2, ctx.actor.wexpMultiplier, "hit (+1) and KO (+1) increment wexpMultiplier")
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
            growths = GrowthRates(
                hp = 120, pow = 50, skl = 40, spd = 10, def = 20, res = 0, lck = 95,
            ),
            attributeMask = baseChar.attributeMask,
            supports = baseChar.supports,
            visitGroup = baseChar.visitGroup,
        )
        val unit = GameUnit(1, Faction.BLUE).apply {
            maxHp = 16
            pow = cls.caps.pow // capped -> STILL rolls RN, then clamps to 0
            skl = 5
            spd = 5
            def = 5
            res = 5
            lck = 29
        }
        val gains = LevelUpGains()
        // RN draws: ALL 7 stats roll in order (hp=15->+2, pow=99->+0, skl=39->+1, spd=10->+0,
        // def=25->+0, res=0->+0, lck=90->+1).
        val rng = ScriptedRng(intArrayOf(15, 99, 39, 10, 25, 0, 90))
        VanillaExpAndGrowthRules.rollLevelUp(unit, testChar, cls, rng, gains)
        assertEquals(7, rng.draws, "All 7 stats must roll even when pow is capped")
        assertEquals(2, gains.hp)
        assertEquals(0, gains.pow)
        assertEquals(1, gains.skl)
        assertEquals(0, gains.spd)
        assertEquals(0, gains.def)
        assertEquals(0, gains.res)
        assertEquals(1, gains.lck)

        // With GROWTH_BOOST (+5%), spd=15% and RN=10 hits!
        unit.addState(UnitStateFlag.GROWTH_BOOST)
        val boostRng = ScriptedRng(intArrayOf(15, 99, 39, 10, 25, 0, 90))
        VanillaExpAndGrowthRules.rollLevelUp(unit, testChar, cls, boostRng, gains)
        assertEquals(1, gains.spd)
        assertEquals(7, boostRng.draws)

        // HP caps at 60 for BLUE and 120 for RED; Luck caps at 30.
        unit.maxHp = 59
        unit.lck = 30
        val capRng = ScriptedRng(intArrayOf(15, 99, 39, 10, 25, 0, 10))
        VanillaExpAndGrowthRules.rollLevelUp(unit, testChar, cls, capRng, gains)
        assertEquals(1, gains.hp, "BLUE HP clamps to 60")
        assertEquals(0, gains.lck, "Luck clamps to 30")

        val enemy = GameUnit(0x81, Faction.RED).apply {
            maxHp = 119
            lck = 29
        }
        val enemyCapRng = ScriptedRng(intArrayOf(15, 99, 39, 10, 25, 0, 10))
        VanillaExpAndGrowthRules.rollLevelUp(enemy, testChar, cls, enemyCapRng, gains)
        assertEquals(1, gains.hp, "RED HP clamps to 120")
        assertEquals(1, gains.lck)

        // Zero-gain reroll uses base growths WITHOUT GROWTH_BOOST and stops at first gain > 0.
        val zeroChar = CharacterDef(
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
            growths = GrowthRates(
                hp = 0, pow = 0, skl = 0, spd = 10, def = 0, res = 0, lck = 0,
            ),
            attributeMask = baseChar.attributeMask,
            supports = baseChar.supports,
            visitGroup = baseChar.visitGroup,
        )
        unit.maxHp = 20
        unit.lck = 5
        // First 7 rolls all miss (RN=99); reroll 1 uses base spd=10% (NOT 15%): RN=10 misses,
        // reroll 2 hits spd with RN=9 and breaks immediately (doesn't roll def/res/lck).
        val rerollRng = ScriptedRng(
            intArrayOf(
                99, 99, 99, 99, 99, 99, 99,
                99, 99, 99, 10, 99, 99, 99,
                99, 99, 99, 9,
            ),
        )
        VanillaExpAndGrowthRules.rollLevelUp(unit, zeroChar, cls, rerollRng, gains)
        assertEquals(1, gains.spd)
        assertEquals(18, rerollRng.draws)
    }

    @Test
    fun `Combatant includes personal baseCon, rescuing penalty, and UNIT_CATTRIBUTES`() {
        val db = loadDb()
        val sword = db.itemByName("SWORD_IRON")!!
        val gilliam = db.characterByName("GILLIAM")!!
        val knight = db.characterClass(gilliam.defaultClassId)!!
        val unit = makeUnit(
            db, 2, Faction.BLUE, gilliam.characterId, knight.classId,
            sword, 25, 9, 7, 8, 9, 3, 3,
        )
        unit.addState(UnitStateFlag.RESCUING)
        val c = Combatant()
        c.loadFromUnit(unit, knight, characterDef = gilliam)
        assertEquals(knight.bases.con + gilliam.bases.con, c.con)
        assertEquals(3, c.skl, "RESCUING halves skl")
        assertEquals(4, c.spd, "RESCUING halves spd")

        // Character-level BOSS attribute cuts Assassin Silencer rate to 25%.
        val assassinCls = db.classByName("ASSASSIN")!!
        val lyon = db.characterByName("LYON")!!
        val necromancer = db.characterClass(lyon.defaultClassId)!!
        val assassin = makeUnit(
            db, 1, Faction.BLUE, 1, assassinCls.classId,
            sword, 30, 12, 18, 20, 10, 8, 10,
        )
        val boss = makeUnit(
            db, 0x81, Faction.RED, lyon.characterId, necromancer.classId,
            sword, 40, 10, 10, 10, 10, 10, 10,
        )
        val resolver = CombatResolver(db)
        val ctx = CombatContext()
        resolver.resolve(ctx, assassin, boss, range = 1, rng = ScriptedRng(intArrayOf(50)),
            unwind = false)
        assertEquals(25, ctx.actor.battleSilencerRate)

        // Character-level NEGATE_LETHALITY zeroes Silencer rate; CRIT_BONUS adds +15 crit.
        val immuneChar = CharacterDef(
            characterId = lyon.characterId,
            id = lyon.id,
            nameTextId = lyon.nameTextId,
            descTextId = lyon.descTextId,
            defaultClassName = lyon.defaultClassName,
            defaultClassId = lyon.defaultClassId,
            portraitId = lyon.portraitId,
            miniPortraitId = lyon.miniPortraitId,
            affinity = lyon.affinity,
            sortOrder = lyon.sortOrder,
            baseLevel = lyon.baseLevel,
            bases = lyon.bases,
            baseRanks = lyon.baseRanks,
            growths = lyon.growths,
            attributeMask = UnitAttribute.NEGATE_LETHALITY.mask or UnitAttribute.CRIT_BONUS.mask,
            supports = lyon.supports,
            visitGroup = lyon.visitGroup,
        )
        val immuneCombatant = Combatant().apply {
            loadFromUnit(boss, db.characterClass(2), characterDef = immuneChar)
            weapon = ItemStack.of(sword.index, 1)
            weaponDef = sword
        }
        val formula = VanillaBattleFormula(db)
        formula.computeUnitStats(immuneCombatant, ctx.actor, db, ctx)
        assertEquals(15 + sword.crit + boss.skl / 2, immuneCombatant.battleCritRate)
        formula.computeEffectiveStats(ctx.actor, immuneCombatant, db)
        assertEquals(0, ctx.actor.battleSilencerRate)
    }

    @Test
    fun `out-of-range mage defense, S-rank suppression, and magic-sword S-rank bonus`() {
        val db = loadDb()
        val sword = db.itemByName("SWORD_IRON")!!
        val bolting = db.itemByName("ANIMA_BOLTING")!!
        val lightBrand = db.itemByName("SWORD_LIGHTBRAND")!!
        val axe = db.itemByName("AXE_IRON")!!

        val actor = makeUnit(db, 1, Faction.BLUE, 1, 2, sword, 20, 8, 10, 10, 6, 1, 5)
        actor.weaponRanks[WeaponType.SWORD.index] = 251 // S-rank sword
        val mage = makeUnit(db, 0x81, Faction.RED, 0x68, 0x3F, bolting, 25, 10, 6, 5, 4, 12, 0)
        mage.weaponRanks[WeaponType.ANIMA.index] = 251 // S-rank anima

        val resolver = CombatResolver(db)
        val ctx = CombatContext()
        val rng = ScriptedRng(intArrayOf(50))

        // At range 1, mage's Bolting (3-10) is out of range -> actor defends with Def (6), not Res.
        resolver.resolve(ctx, actor, mage, range = 1, rng = rng, unwind = false)
        assertTrue(ctx.target.weapon.isEmpty)
        assertEquals(actor.def, ctx.actor.battleDefense)
        // Mage's out-of-range S-rank bonus must be suppressed.
        assertEquals(mage.skl * 2 + mage.lck / 2, ctx.target.battleHitRate)

        // At range 2, SWORD_LIGHTBRAND switches weaponType to LIGHT but keeps SWORD S-rank bonus.
        actor.inventory[0] = ItemStack.of(lightBrand.index, lightBrand.maxUses)
        val fighter = makeUnit(db, 0x81, Faction.RED, 0x68, 0x3F, axe, 25, 6, 6, 5, 4, 0, 0)
        resolver.resolve(ctx, actor, fighter, range = 2, rng = rng, unwind = false)
        assertEquals(WeaponType.LIGHT, ctx.actor.weaponType)
        assertEquals(
            actor.skl * 2 + lightBrand.hit + actor.lck / 2 + ctx.actor.wTriangleHitBonus + 5,
            ctx.actor.battleHitRate,
        )
    }

    @Test
    fun `counter suppression, weapon break, max damage, and class skills or effects`() {
        val db = loadDb()
        val sword = db.itemByName("SWORD_IRON")!!
        val axe = db.itemByName("AXE_IRON")!!
        val ballista = db.itemByName("BALLISTA_REGULAR")!!
        val venin = db.itemByName("SWORD_VENIN")!!
        val devilAxe = db.itemByName("AXE_DEVIL")!!
        val eclipse = db.itemByName("DARK_ECLIPSE")!!
        val nosferatu = db.itemByName("DARK_NOSFERATU")!!
        val monsterStone = db.itemByName("MONSTER_STONE")!!
        val resolver = CombatResolver(db)
        val ctx = CombatContext()

        // UNCOUNTERABLE weapon suppresses target counter.
        val sniperCls = db.classByName("SNIPER")!!
        val sniper = makeUnit(
            db, 1, Faction.BLUE, 1, sniperCls.classId, ballista, 25, 8, 12, 10, 6, 4, 5,
        )
        val fighter = makeUnit(db, 0x81, Faction.RED, 0x68, 0x3F, axe, 30, 8, 6, 5, 3, 0, 0)
        resolver.resolve(ctx, sniper, fighter, range = 3, rng = ScriptedRng(intArrayOf(10, 10, 99)))
        assertFalse(ctx.target.canCounter)
        assertTrue(ctx.target.weapon.isEmpty)

        // Gorgon egg cannot counter.
        val eggCls = db.classByName("GORGONEGG")!!
        val egg = makeUnit(db, 0x82, Faction.RED, 0x68, eggCls.classId, axe, 20, 0, 0, 0, 0, 0, 0)
        val lord = makeUnit(db, 1, Faction.BLUE, 1, 2, sword, 20, 6, 10, 10, 5, 2, 5)
        resolver.resolve(ctx, lord, egg, range = 1, rng = ScriptedRng(intArrayOf(10, 10, 99)))
        assertFalse(ctx.target.canCounter)

        // Weapon break sets weaponBroke and WEAPON_BROKE flag.
        lord.inventory[0] = ItemStack.of(sword.index, 1)
        resolver.resolve(ctx, lord, fighter, range = 1, rng = ScriptedRng(intArrayOf(10, 10, 99)))
        assertTrue(ctx.actor.weaponBroke)
        assertTrue(ctx.hits[0].has(CombatHitFlag.WEAPON_BROKE))
        assertTrue(ctx.actor.weapon.isEmpty)

        // BATTLE_MAX_DAMAGE clamp (127).
        val megaHook = object : SkillHook {
            override fun modifyDamage(
                attacker: Combatant,
                defender: Combatant,
                hit: CombatHit,
                damage: Int,
            ): Int = 250
        }
        lord.inventory[0] = ItemStack.of(sword.index, 20)
        fighter.currentHp = 200
        CombatResolver(db, skillHook = megaHook).resolve(
            ctx, lord, fighter, range = 1, rng = ScriptedRng(intArrayOf(10, 10, 99)),
        )
        assertEquals(CombatResolver.BATTLE_MAX_DAMAGE, ctx.hits[0].hpChange)

        // SURE_SHOT (Sniper non-ballista, RN < level) guarantees hit even if 2RN would miss.
        sniper.inventory[0] = ItemStack.of(db.itemByName("BOW_IRON")!!.index, 20)
        sniper.level = 15
        resolver.resolve(ctx, sniper, fighter, range = 2, rng = ScriptedRng(intArrayOf(10, 99)))
        assertTrue(ctx.hits[0].has(CombatHitFlag.SURESHOT))
        assertFalse(ctx.hits[0].has(CombatHitFlag.MISS))

        // GREAT_SHIELD (General) negates damage, skipped against POISON weapon.
        val generalCls = db.classByName("GENERAL")!!
        val general = makeUnit(
            db, 0x83, Faction.RED, 0x68, generalCls.classId, axe, 40, 8, 6, 5, 10, 5, 0,
        )
        lord.level = 15
        // RN: hit(10,10), greatShield(5 < 15 -> triggers), crit(99).
        resolver.resolve(
            ctx, lord, general, range = 1, rng = ScriptedRng(intArrayOf(10, 10, 5, 99)),
        )
        assertTrue(ctx.hits[0].has(CombatHitFlag.GREAT_SHIELD))
        assertEquals(0, ctx.hits[0].hpChange)

        // Poison skips Great Shield check without consuming an extra RN (5 < 15 would proc).
        val poisonLord = makeUnit(db, 1, Faction.BLUE, 1, 2, venin, 20, 6, 0, 5, 5, 2, 5)
        poisonLord.level = 15
        val unarmedGeneral = makeUnit(
            db, 0x83, Faction.RED, 0x68, generalCls.classId, axe, 40, 8, 6, 5, 10, 5, 0,
        )
        unarmedGeneral.inventory[0] = ItemStack.EMPTY
        val poisonRng = ScriptedRng(intArrayOf(10, 10, 5, 99))
        resolver.resolve(ctx, poisonLord, unarmedGeneral, range = 1, rng = poisonRng)
        assertFalse(ctx.hits[0].has(CombatHitFlag.GREAT_SHIELD))
        assertTrue(ctx.hits[0].has(CombatHitFlag.POISON))
        assertEquals(UnitStatus.POISON, ctx.target.statusOut)
        assertEquals(3, poisonRng.draws)

        // PIERCE (Wyvern Knight) zeroes defense.
        val wkCls = db.classByName("WYVERN_KNIGHT")!!
        val wk = makeUnit(db, 1, Faction.BLUE, 1, wkCls.classId, sword, 30, 10, 10, 10, 5, 2, 5)
        wk.level = 15
        val defUnit = makeUnit(db, 0x84, Faction.RED, 0x68, 0x3F, axe, 40, 8, 6, 5, 20, 0, 0)
        // RN: hit(10,10), pierce(5 < 15 -> triggers), crit(99).
        resolver.resolve(
            ctx, wk, defUnit, range = 1, rng = ScriptedRng(intArrayOf(10, 10, 5, 99)),
        )
        assertTrue(ctx.hits[0].has(CombatHitFlag.PIERCE))
        assertEquals(ctx.actor.battleAttack, ctx.hits[0].hpChange)

        // SILENCER blocked on DEMON_KING and Ch21 NECROMANCER without consuming Silencer RN.
        val assCls = db.classByName("ASSASSIN")!!
        val ass = makeUnit(db, 1, Faction.BLUE, 1, assCls.classId, sword, 30, 10, 18, 5, 5, 2, 5)
        val dkCls = db.classByName("DEMON_KING")!!
        val dk = makeUnit(db, 0x85, Faction.RED, 0x68, dkCls.classId, axe, 80, 10, 10, 5, 5, 5, 0)
        dk.inventory[0] = ItemStack.EMPTY
        val dkRng = ScriptedRng(intArrayOf(0, 0, 0, 0))
        resolver.resolve(ctx, ass, dk, range = 1, rng = dkRng)
        assertFalse(ctx.hits[0].has(CombatHitFlag.SILENCER))
        assertTrue(ctx.hits[0].has(CombatHitFlag.CRIT))
        assertEquals(3, dkRng.draws)

        val necroCls = db.classByName("NECROMANCER")!!
        val necro = makeUnit(
            db, 0x85, Faction.RED, 0x68, necroCls.classId, axe, 80, 10, 10, 5, 5, 5, 0,
        )
        necro.inventory[0] = ItemStack.EMPTY
        ctx.chapterIndex = CombatResolver.CHAPTER_E_21
        val necroRng = ScriptedRng(intArrayOf(0, 0, 0, 0))
        resolver.resolve(ctx, ass, necro, range = 1, rng = necroRng)
        assertFalse(ctx.hits[0].has(CombatHitFlag.SILENCER))
        assertTrue(ctx.hits[0].has(CombatHitFlag.CRIT))
        assertEquals(3, necroRng.draws)
        ctx.chapterIndex = -1

        // SILENCER on General clears GREAT_SHIELD.
        ass.level = 15
        general.currentHp = 40
        // RN: hit(0,0), greatShield(0<15), crit(0), silencer(0<50).
        resolver.resolve(ctx, ass, general, range = 1, rng = ScriptedRng(intArrayOf(0)))
        assertTrue(ctx.hits[0].has(CombatHitFlag.SILENCER))
        assertFalse(ctx.hits[0].has(CombatHitFlag.GREAT_SHIELD))

        // DEVIL backfire damages attacker.
        val devilUser = makeUnit(db, 1, Faction.BLUE, 1, 2, devilAxe, 30, 10, 10, 5, 5, 2, 0)
        val devilRng = ScriptedRng(intArrayOf(0, 0, 99, 10)) // hit, no crit, devil(10 < 31)
        resolver.resolve(ctx, devilUser, fighter, range = 1, rng = devilRng)
        assertTrue(ctx.hits[0].has(CombatHitFlag.DEVIL))
        assertTrue(ctx.actor.currentHp < ctx.actor.hpInitial)

        // HP_HALVE sets flag.
        val shaman = makeUnit(db, 1, Faction.BLUE, 1, 2, eclipse, 30, 10, 10, 5, 5, 2, 5)
        resolver.resolve(ctx, shaman, fighter, range = 3, rng = ScriptedRng(intArrayOf(0, 0, 99)))
        assertTrue(ctx.hits[0].has(CombatHitFlag.HP_HALVE))

        // HP_DRAIN sets flag even on 0-damage non-miss hit.
        val drainUser = makeUnit(db, 1, Faction.BLUE, 1, 2, nosferatu, 30, 1, 10, 5, 5, 2, 5)
        val highRes = makeUnit(db, 0x86, Faction.RED, 0x68, 0x3F, axe, 30, 1, 5, 5, 5, 40, 0)
        resolver.resolve(
            ctx, drainUser, highRes, range = 1, rng = ScriptedRng(intArrayOf(0, 0, 99)),
        )
        assertEquals(0, ctx.hits[0].hpChange)
        assertTrue(ctx.hits[0].has(CombatHitFlag.HP_DRAIN))

        // PETRIFY inflicts PETRIFY status and finishes combat immediately.
        val stoneUser = makeUnit(
            db, 0x87, Faction.RED, 0x68, 0x3F, monsterStone, 30, 10, 10, 5, 5, 2, 5,
        )
        lord.currentHp = 20
        resolver.resolve(ctx, stoneUser, lord, range = 1, rng = ScriptedRng(intArrayOf(0, 0, 99)))
        assertTrue(ctx.hits[0].has(CombatHitFlag.PETRIFY))
        assertEquals(UnitStatus.PETRIFY, ctx.target.statusOut)
        assertTrue(ctx.hits[0].isFinish)
        assertEquals(1, ctx.hitCount)
    }

    @Test
    fun `unarmed slot, phantom-hit prevention, and brave weapon break`() {
        val db = loadDb()
        val sword = db.itemByName("SWORD_IRON")!!
        val axe = db.itemByName("AXE_IRON")!!
        val braveSword = db.itemByName("SWORD_BRAVE")!!
        val resolver = CombatResolver(db)
        val ctx = CombatContext()

        // Empty inventory slot must not resolve ItemDef("NONE") as a Sword.
        val armed = makeUnit(db, 1, Faction.BLUE, 1, 2, axe, 20, 6, 10, 5, 5, 2, 5)
        val unarmed = makeUnit(db, 0x81, Faction.RED, 0x68, 0x3F, sword, 30, 6, 6, 5, 2, 0, 0)
        unarmed.inventory[0] = ItemStack.EMPTY

        resolver.resolve(
            ctx,
            armed,
            unarmed,
            actorWeaponSlot = 0,
            targetWeaponSlot = 0,
            range = 1,
            rng = ScriptedRng(intArrayOf(10, 10, 99)),
        )
        assertEquals(null, ctx.target.weaponType)
        assertEquals(null, ctx.target.weaponDef)
        assertEquals(null, ctx.target.weaponBeforeDef)
        assertFalse(ctx.target.canCounter)
        assertEquals(0, ctx.actor.wTriangleHitBonus)
        assertEquals(0, ctx.actor.wTriangleDmgBonus)

        // UI preview with empty target slot also keeps weapon metadata null.
        ctx.isUiPreview = true
        resolver.resolve(
            ctx,
            armed,
            unarmed,
            actorWeaponSlot = 0,
            targetWeaponSlot = 0,
            range = 1,
            rng = ScriptedRng(intArrayOf(10)),
            simulate = true,
        )
        ctx.isUiPreview = false
        assertEquals(null, ctx.target.weaponType)
        assertEquals(null, ctx.target.weaponDef)
        assertFalse(ctx.target.canCounter)
        assertEquals(0, ctx.actor.wTriangleHitBonus)
        assertEquals(0, ctx.actor.wTriangleDmgBonus)

        // Unarmed actor vs armed target: no phantom hit, retaliation sits at hits[0].
        val targetArmed = makeUnit(db, 0x82, Faction.RED, 0x68, 0x3F, axe, 30, 6, 6, 5, 2, 0, 0)
        resolver.resolve(
            ctx,
            unarmed,
            targetArmed,
            actorWeaponSlot = 0,
            targetWeaponSlot = 0,
            range = 1,
            rng = ScriptedRng(intArrayOf(10, 10, 99)),
        )
        assertEquals(1, ctx.hitCount)
        assertTrue(ctx.hits[0].isBegin)
        assertTrue(ctx.hits[0].isRetaliation)
        assertTrue(ctx.hits[0].has(CombatHitFlag.RETALIATE))
        assertTrue(ctx.hits[1].isEnd)

        // Unarmed actor vs unarmed target: 0 hits with sentinel at hits[0].
        resolver.resolve(
            ctx,
            unarmed,
            unarmed,
            actorWeaponSlot = 0,
            targetWeaponSlot = 0,
            range = 1,
            rng = ScriptedRng(intArrayOf(10)),
        )
        assertEquals(0, ctx.hitCount)
        assertTrue(ctx.hits[0].isBegin)
        assertTrue(ctx.hits[0].isEnd)

        // 1-use Brave weapon breaks on strike 0, clears weaponDef, and does not re-flag strike 1.
        val braveUser = makeUnit(db, 1, Faction.BLUE, 1, 2, braveSword, 25, 6, 10, 5, 5, 2, 5)
        braveUser.inventory[0] = ItemStack.of(braveSword.index, 1)
        val punchingBag = makeUnit(db, 0x83, Faction.RED, 0x68, 0x3F, axe, 60, 4, 4, 5, 2, 0, 0)
        punchingBag.inventory[0] = ItemStack.EMPTY
        resolver.resolve(
            ctx,
            braveUser,
            punchingBag,
            range = 1,
            rng = ScriptedRng(intArrayOf(10, 10, 99, 10, 10, 99)),
        )
        assertEquals(2, ctx.hitCount)
        assertEquals(null, ctx.actor.weaponDef)
        assertTrue(ctx.actor.weaponBroke)
        assertTrue(ctx.actor.weapon.isEmpty)
        assertTrue(ctx.hits[0].has(CombatHitFlag.WEAPON_BROKE))
        assertFalse(ctx.hits[1].has(CombatHitFlag.WEAPON_BROKE))
        assertTrue(ctx.hits[2].isEnd)
    }

    @Test
    fun `unarmed faster unit generates no follow-up hits in unwindRounds`() {
        val db = loadDb()
        val sword = db.itemByName("SWORD_IRON")!!
        val axe = db.itemByName("AXE_IRON")!!
        val fastUnarmed = makeUnit(db, 1, Faction.BLUE, 1, 2, sword, 20, 6, 10, 20, 5, 2, 5)
        fastUnarmed.inventory[0] = ItemStack.EMPTY
        val slowArmed = makeUnit(db, 0x81, Faction.RED, 0x68, 0x3F, axe, 30, 6, 6, 5, 2, 0, 0)

        val resolver = CombatResolver(db)
        val ctx = CombatContext()
        resolver.resolve(
            ctx,
            fastUnarmed,
            slowArmed,
            actorWeaponSlot = 0,
            range = 1,
            rng = ScriptedRng(intArrayOf(10, 10, 99)),
        )
        assertTrue(resolver.formula.canFollowUp(ctx.actor, ctx.target))
        assertEquals(1, ctx.hitCount, "only slowArmed retaliation should occur")
        assertTrue(ctx.hits[0].isRetaliation)
        assertFalse(ctx.hits[0].has(CombatHitFlag.FOLLOWUP))
        assertTrue(ctx.hits[1].isEnd)
    }

    @Test
    fun `arena with weather applies support bonuses while blocking triangle attack`() {
        val db = loadDb()
        val sword = db.itemByName("SWORD_IRON")!!
        val axe = db.itemByName("AXE_IRON")!!
        val vanessa = db.characterByName("VANESSA")!!
        val pegKnight = db.classByName("PEGASUS_KNIGHT")!!
        val actor = makeUnit(
            db, 1, Faction.BLUE, vanessa.characterId, pegKnight.classId,
            sword, 20, 6, 10, 8, 5, 2, 5,
        )
        val target = makeUnit(db, 0x81, Faction.RED, 0x68, 0x3F, axe, 30, 6, 6, 8, 2, 0, 0)

        val taChecker = TriangleAttackChecker { _, _, _ -> true }
        val resolver = CombatResolver(db, triangleAttackChecker = taChecker)
        val ctx = CombatContext().apply {
            isArena = true
            hasWeather = true
            range = 1
        }
        val fighterCls = db.characterClass(target.classId)!!
        fun resetCombatants() {
            ctx.clearHits()
            ctx.actor.loadFromUnit(actor, pegKnight, vanessa)
            ctx.actor.weapon = ItemStack.of(sword.index, sword.maxUses)
            ctx.actor.weaponBefore = ctx.actor.weapon
            ctx.actor.weaponDef = sword
            ctx.actor.weaponBeforeDef = sword
            ctx.actor.weaponType = sword.weaponType
            ctx.actor.weaponAttributes = sword.attributeMask
            ctx.actor.supportAttack = 3
            ctx.actor.supportHit = 10

            ctx.target.loadFromUnit(target, fighterCls, db.character(target.characterId))
            ctx.target.weapon = ItemStack.of(axe.index, axe.maxUses)
            ctx.target.weaponBefore = ctx.target.weapon
            ctx.target.weaponDef = axe
            ctx.target.weaponBeforeDef = axe
            ctx.target.weaponType = axe.weaponType
            ctx.target.weaponAttributes = axe.attributeMask
            ctx.target.canCounter = true
        }

        val baseAtk = actor.pow + sword.might
        val baseHit = actor.skl * 2 + sword.hit + actor.lck / 2
        resetCombatants()
        resolver.resolvePrepared(ctx, ScriptedRng(intArrayOf(10, 10, 99)), unwind = true)
        assertEquals(baseAtk + 3, ctx.actor.battleAttack, "weather restores arena support atk")
        assertEquals(baseHit + 10, ctx.actor.battleHitRate, "weather restores arena support hit")
        assertFalse(
            ctx.hits[0].has(CombatHitFlag.TRIANGLE_ATTACK),
            "arena must still block Triangle Attack even with weather active",
        )

        // Control: outside arena with same unit and checker, Triangle Attack triggers.
        ctx.isArena = false
        resetCombatants()
        resolver.resolvePrepared(ctx, ScriptedRng(intArrayOf(10, 10, 99)), unwind = true)
        assertTrue(
            ctx.hits[0].has(CombatHitFlag.TRIANGLE_ATTACK),
            "control outside arena should trigger Triangle Attack",
        )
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
