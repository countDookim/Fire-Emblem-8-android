package fe8.testing

import fe8.data.GameDatabase
import fe8.data.loader.RomGameDatabaseLoader
import fe8.domain.combat.BattleFormula
import fe8.domain.combat.CombatContext
import fe8.domain.combat.CombatHit
import fe8.domain.combat.Combatant
import fe8.domain.combat.SkillHook
import fe8.domain.combat.VanillaBattleFormula
import fe8.game.RomView
import fe8.game.bm.BattleGenerate
import fe8.game.bm.BattleStats
import fe8.game.bm.BmBattle
import fe8.game.bm.BmSt
import fe8.game.bm.PlaySt
import fe8.game.bm.UnitLoader
import fe8.game.bm.UnitTable
import gba.testkit.AllocationMeter
import gba.testkit.ReferenceData
import gbafe.core.mechanics.Mechanics
import gbafe.core.rng.RngService
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/**
 * Integration, moddability, and zero-allocation tests for `BattleGenerate` wired through
 * `fe8.domain.combat.*` (`MIG-1b`).
 */
class CombatWireTest {
    private val ref = ReferenceData.fromEnvironment()
    private val romFile = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
        "baserom.gba",
    )

    private class Rig(
        rom: RomView,
        before: ByteArray,
        beforeIw: ByteArray,
        battleFormula: BattleFormula? = null,
        skillHook: SkillHook = SkillHook.NONE,
    ) {
        val table = UnitTable(rom).also { it.loadFrom(before) }
        val playSt = PlaySt().also { it.decode(before, GPLAYST - EWRAM) }
        val bmSt = BmSt().also { it.decode(before, GBMST - EWRAM) }
        private val rows = before.rdU32(GBM_MAP_TERRAIN) - EWRAM
        private val terrainAt = { y: Int, x: Int ->
            before.rdU8(before.rdU32(rows + 4 * y) - EWRAM + x)
        }
        val rng = RngService().also {
            it.primary.load(beforeIw.rdU16(0), beforeIw.rdU16(2), beforeIw.rdU16(4))
        }
        val loader = UnitLoader(table, rom, { 0 }, rng, { false })
        val battle = BmBattle(rom, table, loader, playSt, bmSt, terrainAt)
        val gen = BattleGenerate(
            battle = battle,
            rom = rom,
            loader = loader,
            playSt = playSt,
            rng = rng,
            mechanics = Mechanics(),
            battleFormula = battleFormula,
            skillHook = skillHook,
        ).also { it.unitTable = table }
        val actorId = before.rdU8(GACTIONDATA + 0x0C)
        val targetId = before.rdU8(GACTIONDATA + 0x0D)
        val actorOff = table.unitOffset(actorId)
        val targetOff = table.unitOffset(targetId)
    }

    @Test
    fun `raw rom database loader resolves all combat special symbolic names`() {
        assumeTrue(romFile.isFile, "baserom.gba not present")
        val db = RomGameDatabaseLoader.load(romFile.readBytes())
        val items = mapOf(
            "SWORD_LIGHTBRAND" to 0x10,
            "SWORD_RUNESWORD" to 0x11,
            "BALLISTA_REGULAR" to 0x35,
            "BALLISTA_LONG" to 0x36,
            "BALLISTA_KILLER" to 0x37,
            "ANIMA_EXCALIBUR" to 0x3E,
            "SWORD_SIEGLINDE" to 0x85,
            "LIGHT_IVALDI" to 0x87,
            "LANCE_VIDOFNIR" to 0x8E,
            "SWORD_AUDHULMA" to 0x91,
            "LANCE_SIEGMUND" to 0x92,
            "AXE_GARM" to 0x93,
            "BOW_NIDHOGG" to 0x94,
            "SWORD_WINDSWORD" to 0xA1,
            "MONSTER_STONE" to 0xB5,
        )
        for ((name, id) in items) {
            val def = db.itemByName(name)
            assertNotNull(def, "Missing item symbol $name")
            assertEquals(id, def!!.index, "Index mismatch for $name")
        }
        val classes = mapOf(
            "GENERAL" to 0x0B,
            "GENERAL_F" to 0x0C,
            "SNIPER" to 0x1B,
            "SNIPER_F" to 0x1C,
            "WYVERN_KNIGHT" to 0x23,
            "WYVERN_KNIGHT_F" to 0x24,
            "BISHOP" to 0x2B,
            "BISHOP_F" to 0x2C,
            "GORGONEGG2" to 0x34,
            "NECROMANCER" to 0x4F,
            "PHANTOM" to 0x51,
            "ENTOUMBED" to 0x53,
            "GORGONEGG" to 0x62,
            "DEMON_KING" to 0x66,
        )
        for ((name, id) in classes) {
            val def = db.classByName(name)
            assertNotNull(def, "Missing class symbol $name")
            assertEquals(id, def!!.classId, "Class ID mismatch for $name")
        }
        // Every character with a non-zero defaultClassId must match its ClassDef.id.
        for (cid in 1..0xFF) {
            val c = db.character(cid) ?: continue
            if (c.defaultClassId != 0) {
                val cls = db.characterClass(c.defaultClassId)
                assertNotNull(cls, "Missing default class ${c.defaultClassId} for ${c.id}")
                assertEquals(
                    cls!!.id,
                    c.defaultClassName,
                    "defaultClassName mismatch for character ${c.id}",
                )
            }
        }
    }

    @Test
    fun `follow-up order stays true after simulation breaks a 2-use weapon`() {
        assumeTrue(ref.available && romFile.isFile, "reference data or ROM not present")
        val rom = RomView.ofRom(romFile.readBytes())
        val run = ref.run("ram_trace_prologue_attack_noanim")
        val names = run.dumps.entries.associate { it.value to it.key }
        val before = run.region(names.getValue(1823), "ewram")
        val beforeIw = run.region(names.getValue(1823), "iwram")
        val rig = Rig(rom, before, beforeIw)
        // Give actor a 2-use weapon so it breaks on the follow-up hit during simulation.
        val itemSlotOffset = rig.actorOff + 0x1E
        val ironSwordId = rig.table.bytes.rdU8(itemSlotOffset)
        rig.table.bytes[itemSlotOffset] = ironSwordId.toByte()
        rig.table.bytes[itemSlotOffset + 1] = 2.toByte()
        // Ensure actor doubles target and target survives the opening hit.
        rig.table.bytes[rig.actorOff + 0x16] = 15.toByte() // spd
        rig.table.bytes[rig.targetOff + 0x16] = 5.toByte() // spd
        rig.table.bytes[rig.targetOff + 0x12] = 60.toByte() // maxHp
        rig.table.bytes[rig.targetOff + 0x13] = 60.toByte() // curHp

        rig.gen.battleGenerateSimulation(rig.table.bytes, rig.actorOff, rig.targetOff, -1, -1, 0)
        assertEquals(0, rig.battle.actor.weapon, "2-use weapon should break during sim")
        assertEquals(1, rig.battle.actor.weaponBroke, "weaponBroke flag should be set")
        assertTrue(
            rig.gen.battleGetFollowUpOrder(),
            "follow-up order must remain true after weapon breaks in simulation",
        )
        assertTrue(rig.gen.firstStriker === rig.battle.actor, "actor must be follow-up striker")
    }

    @Test
    fun `custom BattleFormula and SkillHook alter live BattleGenerate combat cleanly`() {
        assumeTrue(ref.available && romFile.isFile, "reference data or ROM not present")
        val romBytes = romFile.readBytes()
        val rom = RomView.ofRom(romBytes)
        val db = RomGameDatabaseLoader.load(romBytes)
        val run = ref.run("ram_trace_prologue_attack_noanim")
        val names = run.dumps.entries.associate { it.value to it.key }
        val before = run.region(names.getValue(1823), "ewram")
        val beforeIw = run.region(names.getValue(1823), "iwram")

        // Vanilla baseline.
        val vanilla = Rig(rom, before.copyOf(), beforeIw.copyOf())
        vanilla.gen.battleGenerateReal(vanilla.table.bytes, vanilla.actorOff, vanilla.targetOff)
        val vanillaAtk = vanilla.battle.actor.battleAttack
        val vanillaFirstDmg = BattleGenerate.hpChange(vanilla.gen.hitArray[0])

        // Modded formula: +5 battleAttack for both sides.
        val baseFormula = VanillaBattleFormula(db)
        val bonusFormula = object : BattleFormula by baseFormula {
            override fun computeUnitStats(
                attacker: Combatant,
                defender: Combatant,
                db: GameDatabase,
                ctx: CombatContext,
            ) {
                baseFormula.computeUnitStats(attacker, defender, db, ctx)
                attacker.battleAttack += 5
            }
        }
        val modded = Rig(rom, before.copyOf(), beforeIw.copyOf(), battleFormula = bonusFormula)
        modded.gen.battleGenerateReal(modded.table.bytes, modded.actorOff, modded.targetOff)
        assertEquals(vanillaAtk + 5, modded.battle.actor.battleAttack)
        assertTrue(BattleGenerate.hpChange(modded.gen.hitArray[0]) > vanillaFirstDmg)

        // Modded skill hook: +3 flat damage on every landed hit.
        val bonusSkill = object : SkillHook {
            override fun modifyDamage(
                attacker: Combatant,
                defender: Combatant,
                hit: CombatHit,
                damage: Int,
            ): Int = damage + 3
        }
        val skilled = Rig(rom, before.copyOf(), beforeIw.copyOf(), skillHook = bonusSkill)
        skilled.gen.battleGenerateReal(skilled.table.bytes, skilled.actorOff, skilled.targetOff)
        assertEquals(vanillaAtk, skilled.battle.actor.battleAttack)
        assertEquals(vanillaFirstDmg + 3, BattleGenerate.hpChange(skilled.gen.hitArray[0]))

        // Re-running vanilla produces exact baseline again.
        val restored = Rig(rom, before.copyOf(), beforeIw.copyOf())
        restored.gen.battleGenerateReal(
            restored.table.bytes,
            restored.actorOff,
            restored.targetOff,
        )
        assertEquals(vanillaAtk, restored.battle.actor.battleAttack)
        assertEquals(vanillaFirstDmg, BattleGenerate.hpChange(restored.gen.hitArray[0]))
    }

    @Test
    @Tag("serial")
    fun `live BattleGenerate steady state allocates 0 bytes`() {
        assumeTrue(ref.available && romFile.isFile, "reference data or ROM not present")
        if (!AllocationMeter.supported) return
        val rom = RomView.ofRom(romFile.readBytes())
        val run = ref.run("ram_trace_prologue_attack_noanim")
        val names = run.dumps.entries.associate { it.value to it.key }
        val before = run.region(names.getValue(1823), "ewram")
        val beforeIw = run.region(names.getValue(1823), "iwram")
        val rig = Rig(rom, before, beforeIw)
        rig.battle.stats.config = BattleStats.CONFIG_SIMULATE
        rig.battle.initBattleUnit(rig.battle.actor, rig.table.bytes, rig.actorOff)
        rig.battle.initBattleUnit(rig.battle.target, rig.table.bytes, rig.targetOff)
        rig.battle.stats.range = 1
        rig.battle.setBattleUnitWeapon(rig.battle.actor, BmBattle.BU_ISLOT_AUTO)
        rig.battle.setBattleUnitWeapon(rig.battle.target, BmBattle.BU_ISLOT_AUTO)
        rig.battle.battleInitTargetCanCounter()
        rig.battle.battleApplyWeaponTriangleEffect(rig.battle.actor, rig.battle.target)
        val actorSnap = rig.battle.actor.bytes.copyOf()
        val targetSnap = rig.battle.target.bytes.copyOf()

        val bytes = AllocationMeter.measureMin(warmup = 30, iterations = 10) {
            actorSnap.copyInto(rig.battle.actor.bytes)
            targetSnap.copyInto(rig.battle.target.bytes)
            rig.gen.battleGenerate()
        }
        assertEquals(0L, bytes, "BattleGenerate.battleGenerate() must allocate 0 B steady state")
    }

    private companion object {
        fun ByteArray.rdU8(offset: Int): Int = this[offset].toInt() and 0xFF

        fun ByteArray.rdU16(offset: Int): Int = rdU8(offset) or (rdU8(offset + 1) shl 8)

        fun ByteArray.rdU32(offset: Int): Int =
            rdU16(offset) or (rdU16(offset + 2) shl 16)

        const val EWRAM = 0x02000000
        const val GPLAYST = 0x0202BCF0
        const val GBMST = 0x0202BCB0
        const val GBM_MAP_TERRAIN = 0x0202E4DC - EWRAM
        const val GACTIONDATA = 0x0203A958 - EWRAM
    }
}
