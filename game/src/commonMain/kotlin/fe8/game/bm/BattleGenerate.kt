package fe8.game.bm

import fe8.data.GameDatabase
import fe8.data.WeaponType
import fe8.data.loader.RomGameDatabaseLoader
import fe8.domain.Faction
import fe8.domain.GameUnit
import fe8.domain.UnitStatus
import fe8.domain.combat.BattleFormula
import fe8.domain.combat.CombatContext
import fe8.domain.combat.CombatHit
import fe8.domain.combat.CombatHitFlag
import fe8.domain.combat.CombatResolver
import fe8.domain.combat.CombatRng
import fe8.domain.combat.Combatant
import fe8.domain.combat.ExpAndGrowthRules
import fe8.domain.combat.LevelUpGains
import fe8.domain.combat.SkillHook
import fe8.domain.combat.TriangleAttackChecker
import fe8.domain.combat.VanillaBattleFormula
import fe8.domain.combat.VanillaExpAndGrowthRules
import fe8.game.RomView
import fe8.game.bm.StructCodec.put8
import fe8.game.bm.StructCodec.s8
import fe8.game.bm.StructCodec.u32
import fe8.game.bridge.LegacyEwramBridge
import gbafe.core.mechanics.Mechanics
import gbafe.core.rng.RngService
import kotlin.math.abs

/**
 * The scripted and event battle generation of `src/bmbattle.c`, `src/eventscr3.c` and
 * `src/eventscr.c`: the `gBattleHitArray` / `gActionData.scriptedBattleHits` state,
 * `SetScriptedBattle`, `BattleGenerate`, `BattleUnwindScripted` and the event-side
 * `EvtBattleGenerateReal` and `StartEventBattle` set-up, on the battle units of [battle]. A
 * scripted battle is one whose hits (who strikes, hit / miss / crit, damage) a map event dictates
 * instead of the random rolls.
 *
 * Hits are `struct BattleHit` words: `attributes` in bits 0..18, `info` in bits 19..23 and the
 * signed `hpChange` in bits 24..31. Both hit buffers are preallocated.
 *
 * Not ported: `ComputeBattleObstacleStats`, `PidStatsRecordBattleRes` / `PidStatsAddBattleAmt`
 * (save-file statistics), the light rune toggling and the staff / item effect battles. The exp
 * gain tail of `BattleGenerateRealInternal` is [battleApplyExpGains], whose level-up check is the
 * [checkBattleUnitLevelUp] (MC-17). The triangle attack neighbour scan needs [bmMap] and
 * [unitTable].
 *
 * @param battle the battle units, stats and stat computes.
 * @param rom the item and class data.
 * @param loader the unit helpers (equipped weapon).
 * @param playSt `gPlaySt` (`faction`).
 * @param rng the random number generator handed to [Mechanics.battleRolls].
 * @param mechanics the active battle roll strategy.
 * @param database optional pre-loaded [GameDatabase]; lazily decoded when [rom] is a whole ROM.
 * @param battleFormula optional moddable [BattleFormula] overriding [VanillaBattleFormula].
 * @param skillHook optional moddable [SkillHook] invoked during combat resolution.
 * @param expRules optional moddable [ExpAndGrowthRules] overriding [VanillaExpAndGrowthRules].
 */
public class BattleGenerate(
    private val battle: BmBattle,
    private val rom: RomView,
    private val loader: UnitLoader,
    private val playSt: PlaySt,
    private val rng: RngService,
    private val mechanics: Mechanics,
    private val database: GameDatabase? = null,
    private val battleFormula: BattleFormula? = null,
    private val skillHook: SkillHook = SkillHook.NONE,
    private val expRules: ExpAndGrowthRules = VanillaExpAndGrowthRules,
) {
    private val items = ItemInfo(rom)

    private val resolvedDb: GameDatabase? by lazy {
        database ?: if (rom.isWholeRom) RomGameDatabaseLoader.load(rom.wholeRomBytes()) else null
    }

    private val resolvedFormula: BattleFormula? by lazy {
        battleFormula ?: resolvedDb?.let { VanillaBattleFormula(it) }
    }

    private val triangleChecker = TriangleAttackChecker { _, _, _ ->
        battleCheckTriangleAttack(battle.actor, battle.target)
    }

    private val combatResolver: CombatResolver? by lazy {
        val db = resolvedDb ?: return@lazy null
        val formula = resolvedFormula ?: return@lazy null
        CombatResolver(db, formula, skillHook, triangleChecker)
    }

    private val combatCtx: CombatContext = CombatContext(BATTLE_HIT_MAX)
    private val levelUpGains: LevelUpGains = LevelUpGains()
    private val supportBonusBuf: IntArray = IntArray(6)
    private val actorUnitsByFaction: Array<GameUnit> = Array(Faction.COUNT) {
        val faction = Faction.entries[it]
        GameUnit(faction.firstUnitId, faction)
    }
    private val targetUnitsByFaction: Array<GameUnit> = Array(Faction.COUNT) {
        val faction = Faction.entries[it]
        GameUnit(faction.firstUnitId, faction)
    }
    private val capUnitsByFaction: Array<GameUnit> = Array(Faction.COUNT) {
        val faction = Faction.entries[it]
        GameUnit(faction.firstUnitId, faction)
    }
    private val expActorCombatant: Combatant = Combatant()
    private val expTargetCombatant: Combatant = Combatant()

    private fun syncExpCombatant(
        unit: BattleUnit,
        unitsByFaction: Array<GameUnit>,
        out: Combatant,
        db: GameDatabase,
    ): GameUnit {
        val b = unit.bytes
        val faction = Faction.fromBaseId(s8(b, OFF_INDEX) and 0xC0) ?: Faction.BLUE
        val gu = unitsByFaction[faction.factionId]
        LegacyEwramBridge.syncUnitFromBytes(b, 0, rom, gu)
        if (u32(b, OFF_CHARACTER) == 0) {
            val classPtr = u32(b, OFF_CLASS)
            if (classPtr != 0) {
                gu.classId = LegacyEwramBridge.resolveDefinitionId(rom, classPtr)
            }
            gu.level = s8(b, OFF_LEVEL)
            gu.exp = StructCodec.u8(b, OFF_EXP)
            gu.maxHp = s8(b, OFF_MAX_HP)
            gu.currentHp = s8(b, OFF_CUR_HP)
        }
        val charDef = db.character(gu.characterId)
        val classDef = db.characterClass(gu.classId)
        out.loadFromUnit(gu, classDef, charDef)
        out.nonZeroDamage = unit.nonZeroDamage != 0
        return gu
    }

    private val combatRng: CombatRng = object : CombatRng {
        override fun roll1Rn(threshold: Int): Boolean {
            if ((battle.stats.config and BattleStats.CONFIG_SIMULATE) != 0) return false
            return mechanics.battleRolls.skill(rng, threshold)
        }

        override fun roll2Rn(threshold: Int): Boolean {
            if ((battle.stats.config and BattleStats.CONFIG_SIMULATE) != 0) return true
            return mechanics.battleRolls.hit(rng, threshold)
        }

        override fun rollCrit1Rn(threshold: Int): Boolean {
            if ((battle.stats.config and BattleStats.CONFIG_SIMULATE) != 0) return false
            return mechanics.battleRolls.crit(rng, threshold)
        }

        override fun rollSkill1Rn(threshold: Int): Boolean = roll1Rn(threshold)

        override fun nextRn100(): Int = rng.next100()
    }

    /**
     * Unconditional RNG adapter for level-up growth rolls (`GetStatIncrease`), which always
     * draw from the primary RNG regardless of `BATTLE_CONFIG_SIMULATE` or battle-roll mods.
     */
    private val levelUpRng: CombatRng = object : CombatRng {
        override fun roll1Rn(threshold: Int): Boolean = rng.roll1(threshold)

        override fun roll2Rn(threshold: Int): Boolean = rng.roll2(threshold)

        override fun nextRn100(): Int = rng.next100()
    }

    /** `gBattleHitArray`: [BATTLE_HIT_MAX] hits plus room for the terminating hit. */
    public val hitArray: IntArray = IntArray(BATTLE_HIT_MAX + 1)

    /** `gBattleHitIterator`, as an index into [hitArray]. */
    public var hitIterator: Int = 0
        private set

    /** `gActionData.script_hits`: the buffer the event queue is turned into. */
    public val scriptHits: IntArray = IntArray(BATTLE_HIT_MAX + 1)

    /**
     * `ItemBackupEvtBattle` (eventscr3.c): the actor's first item, saved while an event battle
     * swaps in another weapon (the `item` argument of `StartEventBattle`), or [ITEM_BACKUP_NONE].
     * [startEventBattle] resets it; the swap is not ported.
     */
    public var itemBackupEvtBattle: Int = ITEM_BACKUP_NONE

    /** `gActionData.scriptedBattleHits`: the hits to unwind, or `null`. */
    public var scriptedBattleHits: IntArray? = null
        private set

    /**
     * Ported from src/bmbattle.c: SetScriptedBattle
     *
     * Makes the next real battle replay [hits] (terminated by a hit with the END info), or
     * generate its own for `null`.
     *
     * Verified on the FIGHT_SCRIPT command of the Easy tutorial's `TutEirikaAttack` in
     * `ram_trace_newgame_easy` (f26308): the stored pointer is `script_hits`, and the unwind of
     * the player's attack at f27634 replays it.
     */
    public fun setScriptedBattle(hits: IntArray?) {
        scriptedBattleHits = hits
    }

    /**
     * Ported from src/bmbattle.c: CheckBattleUnitLevelUp
     * Ported from src/bmbattle.c: GetStatIncrease
     * Ported from src/bmbattle.c: CheckBattleUnitStatCaps
     *
     * When [unit] can gain levels and has 100 exp: takes the 100 exp, adds a level (at the
     * maximum level, 10 for `CA_MAXLEVEL10` else 20, the leftover exp leaves `expGain` and the
     * exp is disabled), rolls the seven stat gains from the character's growths (plus 5 with
     * `US_GROWTH_BOOST`) in the order HP, Pow, Skl, Spd, Def, Res, Lck, re-rolls up to twice
     * until one gain is non-zero when all seven were 0, and caps the gains by
     * `CheckBattleUnitStatCaps` against the unit table's unit (the battle unit's own copy
     * without [unitTable]).
     *
     * Verified on the level-up of `ram_trace_prologue_levelup` (Eirika 1 -> 2 at f6054): level,
     * exp, `expGain`, the gains and the RNG state. Not seen: the maximum level branches, a
     * growth boost, the all-zero re-roll and a stat reaching its cap.
     */
    public fun checkBattleUnitLevelUp(unit: BattleUnit) {
        if (!canBattleUnitGainLevels(unit) || unit.exp < 100) return
        val db = checkNotNull(resolvedDb) {
            "GameDatabase required for checkBattleUnitLevelUp"
        }
        val b = unit.bytes
        unit.exp -= 100
        val level = b[OFF_LEVEL] + 1
        b[OFF_LEVEL] = level.toByte()
        if ((cAttributes(unit) and CA_MAXLEVEL10) != 0) {
            if (level == 10) {
                unit.expGain -= unit.exp
                unit.exp = UNIT_EXP_DISABLED
            }
        } else if (level == 20) {
            unit.expGain -= unit.exp
            unit.exp = UNIT_EXP_DISABLED
        }
        val table = unitTable
        val capBytes: ByteArray
        val capAt: Int
        if (table != null) {
            capBytes = table.bytes
            capAt = table.unitOffset(s8(b, OFF_INDEX))
        } else {
            capBytes = b
            capAt = 0
        }
        val capFaction = Faction.fromBaseId(s8(capBytes, capAt + OFF_INDEX) and 0xC0)
            ?: Faction.BLUE
        val capUnit = capUnitsByFaction[capFaction.factionId]
        LegacyEwramBridge.syncUnitFromBytes(capBytes, capAt, rom, capUnit)
        // Growth boost flag lives on the battle unit snapshot (`US_GROWTH_BOOST`).
        capUnit.stateMask = u32(b, OFF_STATE)
        val characterDef = checkNotNull(db.character(capUnit.characterId)) {
            "Missing character definition ${capUnit.characterId}"
        }
        val classDef = checkNotNull(db.characterClass(capUnit.classId)) {
            "Missing class definition ${capUnit.classId}"
        }
        expRules.rollLevelUp(
            unit = capUnit,
            character = characterDef,
            classDef = classDef,
            rng = levelUpRng,
            outGains = levelUpGains,
        )
        unit.changeHP = levelUpGains.hp
        unit.changePow = levelUpGains.pow
        unit.changeSkl = levelUpGains.skl
        unit.changeSpd = levelUpGains.spd
        unit.changeDef = levelUpGains.def
        unit.changeRes = levelUpGains.res
        unit.changeLck = levelUpGains.lck
    }

    /**
     * Ported from src/bmbattle.c: BattleApplyExpGains
     *
     * Unless both units are player units or the map is an extra (link / skirmish) map, sets
     * each unit's [BattleUnit.expGain], adds it to the unit's exp and runs the level-up check.
     */
    public fun battleApplyExpGains() {
        val actor = battle.actor
        val target = battle.target
        if (unitFaction(actor) == FACTION_BLUE && unitFaction(target) == FACTION_BLUE) return
        if ((playSt.chapterStateBits and PLAY_FLAG_EXTRA_MAP) != 0) return
        actor.expGain = getBattleUnitExpGain(actor, target)
        target.expGain = getBattleUnitExpGain(target, actor)
        actor.exp += actor.expGain
        target.exp += target.expGain
        checkBattleUnitLevelUp(actor)
        checkBattleUnitLevelUp(target)
    }

    /** `UNIT_FACTION`: the army bits of the unit's index. */
    private fun unitFaction(unit: BattleUnit): Int = unit.bytes[OFF_INDEX].toInt() and 0xC0

    /** `unit->exp` (u8, `UNIT_EXP_DISABLED` is 0xFF). */
    private var BattleUnit.exp: Int
        get() = bytes[OFF_EXP].toInt() and 0xFF
        set(value) {
            bytes[OFF_EXP] = value.toByte()
        }

    /** `UNIT_CATTRIBUTES`: the `CA_*` flags of the unit's character and class combined. */
    private fun cAttributes(unit: BattleUnit): Int =
        rom.u32(u32(unit.bytes, OFF_CHARACTER) + 0x28) or rom.u32(u32(unit.bytes, OFF_CLASS) + 0x28)

    /** `unit->pClassData->classRelativePower` (s8). */
    private fun relativePower(classAddr: Int): Int = rom.u8(classAddr + 0x1A).toByte().toInt()

    /**
     * Ported from src/bmbattle.c: CanBattleUnitGainLevels
     *
     * Whether the unit can gain exp: always in a link arena, else only a player unit whose exp
     * is not disabled.
     */
    public fun canBattleUnitGainLevels(unit: BattleUnit): Boolean {
        val db = resolvedDb
        if (db != null) {
            val gu = syncExpCombatant(unit, actorUnitsByFaction, expActorCombatant, db)
            return expRules.canGainLevels(gu, battle.isLinkArena)
        }
        if (battle.isLinkArena) return true
        if (unit.exp == UNIT_EXP_DISABLED) return false
        return unitFaction(unit) == FACTION_BLUE
    }

    /**
     * Ported from src/bmbattle.c: GetUnitExpLevel
     *
     * The level, plus 20 for a promoted class.
     */
    public fun getUnitExpLevel(unit: BattleUnit): Int {
        val db = resolvedDb
        if (db != null) {
            syncExpCombatant(unit, actorUnitsByFaction, expActorCombatant, db)
            return VanillaExpAndGrowthRules.expLevel(expActorCombatant)
        }
        val level = unit.bytes[OFF_LEVEL].toInt()
        return if ((cAttributes(unit) and CA_PROMOTED) != 0) level + 20 else level
    }

    /**
     * Ported from src/bmbattle.c: GetUnitRoundExp
     *
     * The exp for taking part: 31 less the level lead over [target] (floored at 0), divided by
     * the actor class's relative power.
     */
    public fun getUnitRoundExp(actor: BattleUnit, target: BattleUnit): Int {
        val db = resolvedDb
        if (db != null) {
            syncExpCombatant(actor, actorUnitsByFaction, expActorCombatant, db)
            syncExpCombatant(target, targetUnitsByFaction, expTargetCombatant, db)
            return VanillaExpAndGrowthRules.roundExp(expActorCombatant, expTargetCombatant)
        }
        var expLevel = 31 - (getUnitExpLevel(actor) - getUnitExpLevel(target))
        if (expLevel < 0) expLevel = 0
        return expLevel / relativePower(u32(actor.bytes, OFF_CLASS))
    }

    /**
     * Ported from src/bmbattle.c: GetUnitPowerLevel
     *
     * Level times the class's relative power, plus 20 times the promotion class's for a
     * promoted unit.
     */
    public fun getUnitPowerLevel(unit: BattleUnit): Int {
        val db = resolvedDb
        if (db != null) {
            syncExpCombatant(unit, actorUnitsByFaction, expActorCombatant, db)
            return VanillaExpAndGrowthRules.powerLevel(expActorCombatant, db)
        }
        val classAddr = u32(unit.bytes, OFF_CLASS)
        var result = unit.bytes[OFF_LEVEL] * relativePower(classAddr)
        val promotion = rom.u8(classAddr + 0x05)
        if ((cAttributes(unit) and CA_PROMOTED) != 0 && promotion != 0) {
            result += 20 * relativePower(loader.classData(promotion))
        }
        return result
    }

    /**
     * Ported from src/bmbattle.c: GetUnitClassKillExpBonus
     *
     * The kill bonus of the target: 20 for a thief, 40 for a boss, 40 for the `ENTOUMBED` class.
     */
    public fun getUnitClassKillExpBonus(target: BattleUnit): Int {
        val db = resolvedDb
        if (db != null) {
            syncExpCombatant(target, targetUnitsByFaction, expTargetCombatant, db)
            return VanillaExpAndGrowthRules.classKillExpBonus(expTargetCombatant, db)
        }
        var result = 0
        val attributes = cAttributes(target)
        if ((attributes and CA_THIEF) != 0) result += 20
        if ((attributes and CA_BOSS) != 0) result += 40
        if (rom.u8(u32(target.bytes, OFF_CLASS) + 0x04) == CLASS_ENTOUMBED) result += 40
        return result
    }

    /**
     * Transcribed from src/bmbattle.c: GetUnitExpMultiplier
     *   (not verified: no assassin in the captures, and the kill bonus it multiplies is 0 there)
     *
     * 2 for an assassin when a hit of the battle was a Silencer kill, else 1.
     */
    public fun getUnitExpMultiplier(actor: BattleUnit): Int {
        val db = resolvedDb
        if (db != null) {
            syncExpCombatant(actor, actorUnitsByFaction, expActorCombatant, db)
            return VanillaExpAndGrowthRules.expMultiplier(expActorCombatant, hasSilencerHit())
        }
        if ((cAttributes(actor) and CA_ASSASSIN) == 0) return 1
        return if (hasSilencerHit()) 2 else 1
    }

    private fun hasSilencerHit(): Boolean {
        for (i in 0 until BATTLE_HIT_MAX) {
            if ((attributes(hitArray[i]) and ATTR_SILENCER) != 0) return true
        }
        return false
    }

    /**
     * Ported from src/bmbattle.c: GetUnitKillExpBonus
     *
     * 0 unless [target] died, else 20 plus the power level lead of the target (half the actor's
     * level counts against it in the prologue chapters), the class kill bonus, times the
     * multiplier; never negative.
     */
    public fun getUnitKillExpBonus(actor: BattleUnit, target: BattleUnit): Int {
        val db = resolvedDb
        if (db != null) {
            syncExpCombatant(actor, actorUnitsByFaction, expActorCombatant, db)
            syncExpCombatant(target, targetUnitsByFaction, expTargetCombatant, db)
            return VanillaExpAndGrowthRules.killExpBonus(
                actor = expActorCombatant,
                target = expTargetCombatant,
                db = db,
                isLinkArena = battle.isLinkArena,
                chapterModeIndex = playSt.chapterModeIndex,
                silencerTriggered = hasSilencerHit(),
            )
        }
        if (target.bytes[OFF_CUR_HP].toInt() == 0) {
            var result = 20
            if (battle.isLinkArena || playSt.chapterModeIndex != 1) {
                result = getUnitPowerLevel(target) + 20 - getUnitPowerLevel(actor)
            } else {
                val targetPower = getUnitPowerLevel(target)
                val actorPower = getUnitPowerLevel(actor)
                result += if (targetPower <= actorPower) {
                    targetPower - actorPower / 2
                } else {
                    targetPower - actorPower
                }
            }
            result += getUnitClassKillExpBonus(target)
            result *= getUnitExpMultiplier(actor)
            return if (result < 0) 0 else result
        }
        return 0
    }

    /**
     * Ported from src/bmbattle.c: ModifyUnitSpecialExp
     *
     * Overrides [exp]: 50 for killing a Gorgon egg (0 for hitting one), 0 for killing the demon
     * king, 0 for a phantom actor. Returns the new value.
     */
    public fun modifyUnitSpecialExp(actor: BattleUnit, target: BattleUnit, exp: Int): Int {
        val db = resolvedDb
        if (db != null) {
            syncExpCombatant(actor, actorUnitsByFaction, expActorCombatant, db)
            syncExpCombatant(target, targetUnitsByFaction, expTargetCombatant, db)
            return VanillaExpAndGrowthRules.modifySpecialExp(
                expActorCombatant,
                expTargetCombatant,
                exp,
                db,
            )
        }
        var result = exp
        val targetClass = rom.u8(u32(target.bytes, OFF_CLASS) + 0x04)
        if (targetClass == CLASS_GORGONEGG || targetClass == CLASS_GORGONEGG2) {
            result = if (target.bytes[OFF_CUR_HP].toInt() == 0) 50 else 0
        }
        if (targetClass == CLASS_DEMON_KING && target.bytes[OFF_CUR_HP].toInt() == 0) result = 0
        if (rom.u8(u32(actor.bytes, OFF_CLASS) + 0x04) == CLASS_PHANTOM) result = 0
        return result
    }

    /**
     * Ported from src/bmbattle.c: GetBattleUnitExpGain
     *
     * The exp [actor] earns: 0 when it cannot gain levels, is dead or fights a lethality-immune
     * unit, 1 when it dealt no damage, else the round exp plus the kill bonus clamped to 1..100
     * and adjusted by [modifyUnitSpecialExp].
     */
    public fun getBattleUnitExpGain(actor: BattleUnit, target: BattleUnit): Int {
        val db = resolvedDb
        if (db != null) {
            syncExpCombatant(actor, actorUnitsByFaction, expActorCombatant, db)
            syncExpCombatant(target, targetUnitsByFaction, expTargetCombatant, db)
            return expRules.computeBattleExpGain(
                actor = expActorCombatant,
                target = expTargetCombatant,
                ctx = combatCtx,
                db = db,
                isLinkArena = battle.isLinkArena,
                chapterModeIndex = playSt.chapterModeIndex,
                silencerTriggered = hasSilencerHit(),
            )
        }
        if (!canBattleUnitGainLevels(actor) || actor.bytes[OFF_CUR_HP].toInt() == 0 ||
            (cAttributes(target) and CA_NEGATE_LETHALITY) != 0
        ) {
            return 0
        }
        if (actor.nonZeroDamage == 0) return 1
        var result = getUnitRoundExp(actor, target) + getUnitKillExpBonus(actor, target)
        if (result > 100) result = 100
        if (result < 1) result = 1
        return modifyUnitSpecialExp(actor, target, result)
    }

    /** `gBmMapUnit`, set by the boot; without it no triangle attack is found. */
    public var bmMap: BmMap? = null

    /** The unit table `GetUnit` reads, set by the boot; without it no triangle attack is found. */
    public var unitTable: UnitTable? = null

    /**
     * Transcribed from src/bmbattle.c: BattleCheckTriangleAttack
     *   (not verified: no capture has a triangle attack)
     *
     * Whether two units of the attacker's army stand next to the [defender] (4 neighbours through
     * `gBmMapUnit`), awake, not petrified, not a female wyvern knight and with a triangle attack
     * class attribute the attacker also has. The C also stores the first two in
     * `gBattleStats.taUnitA/B`, which only the battle animation reads (M6-H): not kept here.
     * Neighbours off the map count as empty.
     */
    private fun battleCheckTriangleAttack(attacker: BattleUnit, defender: BattleUnit): Boolean {
        val map = bmMap ?: return false
        val table = unitTable ?: return false
        val triangleAttackAttr = CA_TRIANGLEATTACK_ANY and cAttributes(attacker)
        val x = defender.unitX
        val y = defender.unitY
        val faction = unitFaction(attacker)
        var count = 0
        for (i in 0 until 4) {
            val nx = x + TA_DX[i]
            val ny = y + TA_DY[i]
            if (nx < 0 || ny < 0 || nx >= map.sizeX || ny >= map.sizeY) continue
            val uId = map.unit[ny, nx]
            if (uId == 0) continue
            val offset = table.unitOffset(uId)
            if (offset < 0) continue
            if ((uId and 0xC0) != faction) continue
            val status = table.bytes[offset + OFF_STATUS].toInt() and 0xF
            if (status == STATUS_SLEEP || status == STATUS_PETRIFY || status == STATUS_13) continue
            val classAddr = u32(table.bytes, offset + OFF_CLASS)
            if (rom.u8(classAddr + 4) == CLASS_WYVERN_KNIGHT_F) continue
            val attrs = rom.u32(u32(table.bytes, offset + OFF_CHARACTER) + 0x28) or
                rom.u32(classAddr + 0x28)
            if ((attrs and triangleAttackAttr) != 0) count++
        }
        return count >= 2
    }

    /** `BattleGetBattleUnitOrder` / `BattleGetFollowUpOrder` out parameter `outAttacker`. */
    private var orderAttacker: BattleUnit = battle.actor

    /** The `buFirst` that [battleGetFollowUpOrder] sets: the unit that strikes first. */
    public val firstStriker: BattleUnit get() = orderAttacker

    /** `BattleGetBattleUnitOrder` / `BattleGetFollowUpOrder` out parameter `outDefender`. */
    private var orderDefender: BattleUnit = battle.target

    /**
     * Ported from src/bmbattle.c: ClearBattleHits
     *
     * Zeroes the [BATTLE_HIT_MAX] hits of [hitArray] and rewinds the iterator.
     */
    public fun clearBattleHits() {
        for (i in 0 until BATTLE_HIT_MAX) hitArray[i] = 0
        hitIterator = 0
    }

    /**
     * Ported from src/eventscr.c: GenerateScriptBattleHitFormEventQueue
     *
     * Turns the event queue (`gEventSlotQueue`, 4-byte entries at [queueOff] of [queue]: side,
     * hp change, attributes as a u16) into hits in [scriptHits], at most [count] of them
     * (`gEventSlots[0xD]`) or up to an entry starting with 0xFF, and terminates them with an END
     * hit. Side 1 marks a strike by the target (`BATTLE_HIT_INFO_RETALIATION`), the first hit
     * gets BEGIN. Returns [scriptHits]. Unlike the C, at most [BATTLE_HIT_MAX] hits are read.
     */
    public fun generateScriptBattleHitFormEventQueue(
        count: Int,
        queue: ByteArray,
        queueOff: Int,
    ): IntArray {
        var i = 0
        while (i < count && i < BATTLE_HIT_MAX && StructCodec.u8(queue, queueOff + 4 * i) != 0xFF) {
            val side = StructCodec.u8(queue, queueOff + 4 * i)
            var info = if (i == 0) INFO_BEGIN else 0
            if (side == 1) info = info or INFO_RETALIATION
            scriptHits[i] = hit(
                StructCodec.u16(queue, queueOff + 4 * i + 2), info,
                StructCodec.u8(queue, queueOff + 4 * i + 1),
            )
            i++
        }
        scriptHits[i] = (scriptHits[i] and (0x1F shl 19).inv()) or (INFO_END shl 19)
        return scriptHits
    }

    /**
     * Ported from src/bmbattle.c: BattleGenerateRealInternal
     *
     * Initialises the battle units from the units at [actorOff] / [targetOff] of [src], generates
     * the battle and fixes up the target's counter and equipped weapon. For a target that is a
     * unit (`index != 0`) the exp gains follow: they are [battleApplyExpGains], and
     * [pidStatsRecordBattleRes] and [pidStatsAddBattleAmt] record the battle statistics.
     */
    public fun battleGenerateRealInternal(src: ByteArray, actorOff: Int, targetOff: Int) {
        generateCommon(src, actorOff, targetOff)
        battle.battleUnitTargetCheckCanCounter(battle.target)
        battleUnitTargetSetEquippedWeapon(battle.target)
        if ((battle.target.bytes[OFF_INDEX].toInt() and 0xFF) != 0) {
            battleApplyExpGains()
            pidStatsRecordBattleRes()
            pidStatsAddBattleAmt(src, actorOff)
            pidStatsAddBattleAmt(src, targetOff)
        }
    }

    // `BattlePrintDebugUnitInfo` and `BattlePrintDebugHitInfo` (bmbattle.c), which the C calls
    // after the hits, have no counterpart: in the retail ROM the first is a bare return and the
    // second only reads the hit array to its end marker (no store, no call), so they change
    // nothing (`BattleDebugPrintsAreNoOpsTest`).

    /**
     * `DisableAllLightRunes` (bmtrick.c) before the terrain bonuses. Wired in `Fe8Boot` to
     * `MapTraps`; default is a no-op for unconfigured unit tests.
     */
    public var disableAllLightRunes: () -> Unit = {}

    /**
     * `EnableAllLightRunes` (bmtrick.c) after the hits. Wired in `Fe8Boot` to `MapTraps`; default
     * is a no-op for unconfigured unit tests.
     */
    public var enableAllLightRunes: () -> Unit = {}

    /**
     * Records win/loss for the battle result (`PidStatsRecordBattleRes`, `bmsave-bwl.c`).
     * Wired in `Fe8Boot` to `PidStats`; default is a no-op for unconfigured unit tests.
     */
    public var pidStatsRecordBattleRes: () -> Unit = {}

    /**
     * Records the battle count for a combatant (`PidStatsAddBattleAmt`, `bmsave-bwl.c`).
     * Wired in `Fe8Boot` to `PidStats`; default is a no-op for unconfigured unit tests.
     */
    public var pidStatsAddBattleAmt: (src: ByteArray, offset: Int) -> Unit = { _, _ -> }

    /**
     * Ported from src/bmbattle.c: BattleGenerateReal
     *
     * Sets the real battle config, then [battleGenerateRealInternal].
     */
    public fun battleGenerateReal(src: ByteArray, actorOff: Int, targetOff: Int) {
        battle.stats.config = BattleStats.CONFIG_REAL
        battleGenerateRealInternal(src, actorOff, targetOff)
    }

    /**
     * Ported from src/eventscr3.c: EvtBattleGenerateRealInternal
     *
     * [battleGenerateRealInternal] as the event engine runs it: no exp gains. Needs
     * `stats.config` set by the caller.
     */
    public fun evtBattleGenerateRealInternal(src: ByteArray, actorOff: Int, targetOff: Int) {
        generateCommon(src, actorOff, targetOff)
        battle.battleUnitTargetCheckCanCounter(battle.target)
        battleUnitTargetSetEquippedWeapon(battle.target)
    }

    /**
     * Ported from src/eventscr3.c: EvtBattleGenerateReal
     *
     * Sets the real battle config, then [evtBattleGenerateRealInternal].
     */
    public fun evtBattleGenerateReal(src: ByteArray, actorOff: Int, targetOff: Int) {
        battle.stats.config = BattleStats.CONFIG_REAL
        evtBattleGenerateRealInternal(src, actorOff, targetOff)
    }

    /**
     * Transcribed from src/eventscr3.c: EvtBattleGenerateBallistaReal
     *   (not verified: no ballista in the trace)
     *
     * Sets the real ballista battle config, then [evtBattleGenerateRealInternal].
     */
    public fun evtBattleGenerateBallistaReal(src: ByteArray, actorOff: Int, targetOff: Int) {
        battle.stats.config = BattleStats.CONFIG_REAL or BattleStats.CONFIG_BALLISTA
        evtBattleGenerateRealInternal(src, actorOff, targetOff)
    }

    /**
     * Transcribed from src/eventscr3.c: StartEventBattle
     *   (not verified: the weapon / exp reset is covered by the Prologue battle, the rest of the
     *   function is not ported)
     *
     * The plain weapon battle of the event engine: stores [hits] as the scripted battle, runs
     * [evtBattleGenerateReal] (or the ballista variant) and resets both battle units' weapons to
     * the unit's equipped weapon and their exp gain to 0. Staff and item-effect battles, the
     * `item` argument and the animation start are not ported.
     */
    public fun startEventBattle(
        src: ByteArray,
        actorOff: Int,
        targetOff: Int,
        isBallista: Boolean,
        hits: IntArray?,
    ) {
        check(items.getItemType(StructCodec.u16(src, actorOff + OFF_ITEMS)) != ITYPE_STAFF) {
            "staff battles are not ported"
        }
        scriptedBattleHits = hits
        if (isBallista) {
            evtBattleGenerateBallistaReal(src, actorOff, targetOff)
        } else {
            evtBattleGenerateReal(src, actorOff, targetOff)
        }
        val actorWeapon = loader.getUnitEquippedWeapon(src, actorOff)
        battle.actor.weaponBefore = actorWeapon
        battle.actor.weapon = actorWeapon
        val targetWeapon = loader.getUnitEquippedWeapon(src, targetOff)
        battle.target.weaponBefore = targetWeapon
        battle.target.weapon = targetWeapon
        battle.actor.expGain = 0
        battle.target.expGain = 0
        itemBackupEvtBattle = ITEM_BACKUP_NONE
    }

    /**
     * Ported from src/eventscr3.c: EventBattleReloadBmStatus
     *
     * Ends an event battle: copies the battle units' HP into the units of [table], drops the
     * scripted hits, restores the actor's first item from [itemBackupEvtBattle], clears
     * `US_UNSELECTABLE` on both units and, for a map-animation battle, hides and kills the units
     * left at 0 HP. [aiRefreshMap], [refreshEntityBmMaps] and [refreshUnitSprites] stand for
     * `AiRefreshMap`, `RefreshEntityBmMaps` and `RefreshUnitSprites`, which are separate systems.
     */
    public fun eventBattleReloadBmStatus(
        table: UnitTable,
        aiRefreshMap: () -> Unit,
        refreshEntityBmMaps: () -> Unit,
        refreshUnitSprites: () -> Unit,
    ) {
        val tableBytes = table.bytes
        val actorOffset = table.unitOffset(s8(battle.actor.bytes, OFF_INDEX))
        val targetOffset = table.unitOffset(s8(battle.target.bytes, OFF_INDEX))
        put8(
            tableBytes,
            actorOffset + OFF_CUR_HP,
            StructCodec.u8(battle.actor.bytes, OFF_CUR_HP),
        )
        put8(
            tableBytes,
            targetOffset + OFF_CUR_HP,
            StructCodec.u8(battle.target.bytes, OFF_CUR_HP),
        )
        scriptedBattleHits = null
        aiRefreshMap()
        if (itemBackupEvtBattle != ITEM_BACKUP_NONE) {
            StructCodec.put16(tableBytes, actorOffset + OFF_ITEMS, itemBackupEvtBattle)
        }
        for (offset in intArrayOf(actorOffset, targetOffset)) {
            val state = u32(tableBytes, offset + OFF_STATE) and US_UNSELECTABLE.inv()
            StructCodec.put32(tableBytes, offset + OFF_STATE, state)
        }
        if ((battle.stats.config and BattleStats.CONFIG_MAPANIMS) != 0) {
            for (offset in intArrayOf(actorOffset, targetOffset)) {
                if (StructCodec.u8(tableBytes, offset + OFF_CUR_HP) == 0) {
                    val state = u32(tableBytes, offset + OFF_STATE) or US_HIDDEN or US_DEAD
                    StructCodec.put32(tableBytes, offset + OFF_STATE, state)
                }
            }
        }
        refreshEntityBmMaps()
        refreshUnitSprites()
    }

    /**
     * Ported from src/bmbattle.c: BattleGenerate
     *
     * Computes both battle units' stats, then unwinds the scripted hits when a real battle has
     * them, else the random hits ([battleUnwind]). The obstacle battle (`target == NULL`) is not
     * ported.
     */
    public fun battleGenerate() {
        val db = checkNotNull(resolvedDb) { "GameDatabase required for battleGenerate" }
        val resolver = checkNotNull(combatResolver) {
            "CombatResolver required for battleGenerate"
        }
        val scripted = (battle.stats.config and BattleStats.CONFIG_REAL) != 0 &&
            scriptedBattleHits != null

        combatCtx.range = battle.stats.range
        combatCtx.isSimulating = (battle.stats.config and BattleStats.CONFIG_SIMULATE) != 0
        combatCtx.isArena = (battle.stats.config and BattleStats.CONFIG_ARENA) != 0
        combatCtx.hasWeather = playSt.chapterWeatherId != 0
        combatCtx.isUiPreview = (battle.stats.config and BattleStats.CONFIG_BIT2) != 0
        combatCtx.chapterIndex = playSt.chapterIndex
        combatCtx.activeFaction = Faction.fromBaseId(playSt.faction)
        combatCtx.clearHits()

        syncBattleUnitToCombatant(battle.actor, actorUnitsByFaction, combatCtx.actor, db)
        syncBattleUnitToCombatant(battle.target, targetUnitsByFaction, combatCtx.target, db)

        resolver.resolvePrepared(combatCtx, combatRng, unwind = !scripted)

        syncCombatantToBattleUnit(combatCtx.actor, battle.actor)
        syncCombatantToBattleUnit(combatCtx.target, battle.target)

        if (scripted) {
            battleUnwindScripted()
        } else {
            syncHitsFromContext()
        }
    }

    /**
     * Ported from src/bmbattle.c: BattleGetFollowUpOrder
     *
     * Delegates follow-up eligibility and turn order to the active [BattleFormula].
     */
    public fun battleGetFollowUpOrder(): Boolean {
        val db = checkNotNull(resolvedDb) { "GameDatabase required for battleGetFollowUpOrder" }
        val formula = checkNotNull(resolvedFormula) {
            "BattleFormula required for battleGetFollowUpOrder"
        }
        syncBattleUnitToCombatant(battle.actor, actorUnitsByFaction, combatCtx.actor, db)
        syncBattleUnitToCombatant(battle.target, targetUnitsByFaction, combatCtx.target, db)
        combatCtx.actor.battleSpeed = battle.actor.battleSpeed
        combatCtx.target.battleSpeed = battle.target.battleSpeed
        if (!formula.canFollowUp(combatCtx.actor, combatCtx.target)) return false
        if (formula.actorFollowsUp(combatCtx.actor, combatCtx.target)) {
            orderAttacker = battle.actor
            orderDefender = battle.target
        } else {
            orderAttacker = battle.target
            orderDefender = battle.actor
        }
        return true
    }

    private fun syncBattleUnitToCombatant(
        bu: BattleUnit,
        unitPool: Array<GameUnit>,
        c: Combatant,
        db: GameDatabase,
    ) {
        c.clear()
        val faction = Faction.fromBaseId(s8(bu.bytes, OFF_INDEX) and 0xC0) ?: Faction.BLUE
        val unit = unitPool[faction.factionId]
        LegacyEwramBridge.syncUnitFromBytes(bu.bytes, 0, rom, unit)
        c.sourceUnit = unit
        c.characterDef = db.character(unit.characterId)
        c.classDef = db.characterClass(unit.classId)
        c.maxHp = s8(bu.bytes, OFF_MAX_HP)
        c.hpInitial = bu.hpInitial
        c.currentHp = s8(bu.bytes, OFF_CUR_HP)
        c.pow = s8(bu.bytes, OFF_POW)
        c.skl = s8(bu.bytes, OFF_SKL)
        c.spd = s8(bu.bytes, OFF_SPD)
        c.def = s8(bu.bytes, OFF_DEF)
        c.res = s8(bu.bytes, OFF_RES)
        c.lck = s8(bu.bytes, OFF_LCK)
        // BattleUnit stores full computed Con in OFF_CON_BONUS (initBattleUnit already summed it).
        c.con = s8(bu.bytes, OFF_CON_BONUS)
        c.levelPrevious = bu.levelPrevious
        c.expPrevious = bu.expPrevious
        c.status = unit.status
        c.statusOut = if (bu.statusOut < 0) null else UnitStatus.fromId(bu.statusOut)
        c.stateMask = unit.stateMask
        c.terrainId = bu.terrainId
        c.terrainAvoid = bu.terrainAvoid
        c.terrainDefense = bu.terrainDefense
        c.terrainResistance = bu.terrainResistance

        val weapon = LegacyEwramBridge.decodeItem16(bu.weapon)
        val weaponBefore = LegacyEwramBridge.decodeItem16(bu.weaponBefore)
        c.weaponSlot = if (bu.weaponSlotIndex == 0xFF) -1 else bu.weaponSlotIndex
        c.weapon = weapon
        c.weaponBefore = weaponBefore
        c.weaponDef = if (weapon.isNotEmpty) db.item(weapon.itemId) else null
        c.weaponBeforeDef = if (weaponBefore.isNotEmpty) db.item(weaponBefore.itemId) else null
        c.weaponAttributes = bu.weaponAttributes
        c.weaponType = WeaponType.fromIndex(bu.weaponType)
        c.canCounter = bu.canCounter != 0
        c.wTriangleHitBonus = bu.wTriangleHitBonus
        c.wTriangleDmgBonus = bu.wTriangleDmgBonus

        c.nonZeroDamage = bu.nonZeroDamage != 0
        c.weaponBroke = bu.weaponBroke != 0
        c.wexpMultiplier = bu.wexpMultiplier
        c.expGain = bu.expGain

        if (!combatCtx.isArena || combatCtx.hasWeather) {
            battle.getUnitSupportBonuses(bu.bytes, 0, supportBonusBuf)
            c.supportAttack = supportBonusBuf[0]
            c.supportDefense = supportBonusBuf[1]
            c.supportHit = supportBonusBuf[2]
            c.supportAvoid = supportBonusBuf[3]
            c.supportCrit = supportBonusBuf[4]
            c.supportDodge = supportBonusBuf[5]
        }
    }

    private fun syncCombatantToBattleUnit(c: Combatant, bu: BattleUnit) {
        put8(bu.bytes, OFF_CUR_HP, c.currentHp)
        StructCodec.put32(bu.bytes, OFF_STATE, c.stateMask)
        bu.weapon = LegacyEwramBridge.encodeItem16(c.weapon)
        bu.weaponAttributes = c.weaponAttributes
        bu.weaponType = c.weaponType?.index ?: 0xFF
        bu.wTriangleHitBonus = c.wTriangleHitBonus
        bu.wTriangleDmgBonus = c.wTriangleDmgBonus
        bu.battleAttack = c.battleAttack
        bu.battleDefense = c.battleDefense
        bu.battleSpeed = c.battleSpeed
        bu.battleHitRate = c.battleHitRate
        bu.battleAvoidRate = c.battleAvoidRate
        bu.battleCritRate = c.battleCritRate
        bu.battleDodgeRate = c.battleDodgeRate
        bu.battleEffectiveHitRate = c.battleEffectiveHitRate
        bu.battleEffectiveCritRate = c.battleEffectiveCritRate
        bu.battleSilencerRate = c.battleSilencerRate
        bu.nonZeroDamage = if (c.nonZeroDamage) 1 else 0
        bu.weaponBroke = if (c.weaponBroke) 1 else 0
        bu.wexpMultiplier = c.wexpMultiplier
        bu.expGain = c.expGain
        bu.statusOut = c.statusOut?.id ?: -1
    }

    private fun syncHitsFromContext() {
        clearBattleHits()
        val count = combatCtx.hitCount
        for (i in 0 until count) {
            hitArray[i] = packCombatHit(combatCtx.hits[i])
        }
        if (count < combatCtx.hits.size) {
            hitArray[count] = packCombatHit(combatCtx.hits[count])
        }
        hitIterator = count
        battle.stats.damage = combatCtx.lastDamage
        battle.stats.attack = combatCtx.lastAttack
        battle.stats.defense = combatCtx.lastDefense
        battle.stats.hitRate = combatCtx.lastHitRate
        battle.stats.critRate = combatCtx.lastCritRate
        battle.stats.silencerRate = combatCtx.lastSilencerRate
    }

    private fun packCombatHit(hit: CombatHit): Int {
        var attrs = 0
        val mask = hit.attributes
        if ((mask and CombatHitFlag.CRIT.mask) != 0) attrs = attrs or ATTR_CRIT
        if ((mask and CombatHitFlag.MISS.mask) != 0) attrs = attrs or ATTR_MISS
        if ((mask and CombatHitFlag.FOLLOWUP.mask) != 0) attrs = attrs or ATTR_FOLLOWUP
        if ((mask and CombatHitFlag.RETALIATE.mask) != 0) attrs = attrs or ATTR_RETALIATE
        if ((mask and CombatHitFlag.BRAVE.mask) != 0) attrs = attrs or ATTR_BRAVE
        if ((mask and CombatHitFlag.DEVIL.mask) != 0) attrs = attrs or ATTR_DEVIL
        if ((mask and CombatHitFlag.HP_DRAIN.mask) != 0) attrs = attrs or ATTR_HPSTEAL
        if ((mask and CombatHitFlag.POISON.mask) != 0) attrs = attrs or ATTR_POISON
        if ((mask and CombatHitFlag.PETRIFY.mask) != 0) attrs = attrs or ATTR_PETRIFY
        if ((mask and CombatHitFlag.HP_HALVE.mask) != 0) attrs = attrs or ATTR_HPHALVE
        if ((mask and CombatHitFlag.SURESHOT.mask) != 0) attrs = attrs or ATTR_SURESHOT
        if ((mask and CombatHitFlag.PIERCE.mask) != 0) attrs = attrs or ATTR_PIERCE
        if ((mask and CombatHitFlag.GREAT_SHIELD.mask) != 0) attrs = attrs or ATTR_GREATSHLD
        if ((mask and CombatHitFlag.SILENCER.mask) != 0) attrs = attrs or ATTR_SILENCER
        if ((mask and CombatHitFlag.TRIANGLE_ATTACK.mask) != 0) attrs = attrs or ATTR_TATTACK

        var info = 0
        if (hit.isBegin) info = info or INFO_BEGIN
        if (hit.isFinish) info = info or INFO_FINISHES
        if (hit.isKillsTarget) info = info or INFO_KILLS_TARGET
        if (hit.isRetaliation) info = info or INFO_RETALIATION
        if (hit.isEnd) info = info or INFO_END
        return hit(attrs, info, hit.hpChange)
    }

    /**
     * Ported from src/bmbattle.c: BattleGenerateHitScriptedDamage
     *
     * Sets `stats.damage` for the scripted hit under the iterator: 0 for a miss; otherwise the
     * hit's `hpChange` as a fixed damage, or when that is 0 attack minus defense (tripled for a
     * crit); capped to 0..[BATTLE_MAX_DAMAGE]. Marks [unit] (the striker) as having dealt damage
     * when the result is not 0.
     */
    public fun battleGenerateHitScriptedDamage(unit: BattleUnit) {
        val stats = battle.stats
        stats.damage = 0
        val currentHit = hitArray[hitIterator]
        if ((attributes(currentHit) and ATTR_MISS) == 0) {
            if (hpChange(currentHit) == 0) {
                stats.damage = stats.attack - stats.defense
                if ((attributes(currentHit) and ATTR_CRIT) != 0) stats.damage = 3 * stats.damage
            } else {
                stats.damage = hpChange(currentHit)
            }
            if (stats.damage > BATTLE_MAX_DAMAGE) stats.damage = BATTLE_MAX_DAMAGE
            if (stats.damage < 0) stats.damage = 0
            if (stats.damage != 0) unit.nonZeroDamage = 1
        }
    }

    /**
     * Ported from src/bmbattle.c: BattleUnwindScripted
     *
     * Copies [scriptedBattleHits] into [hitArray] up to and including the END hit, then replays
     * every hit on the battle units (stats, damage, effects) until the END hit or a hit that ends
     * the battle: a unit reaching 0 HP (FINISHES, plus KILLS_TARGET when the target died) or a
     * petrified defender (FINISHES). That hit gets a new END hit after it, and the striker one
     * more `wexpMultiplier`. Clears [scriptedBattleHits] afterwards.
     */
    public fun battleUnwindScripted() {
        val sourceHits = checkNotNull(scriptedBattleHits)
        var i = 0
        while ((info(sourceHits[i]) and INFO_END) == 0) {
            hitArray[i] = sourceHits[i]
            i++
        }
        hitArray[i] = sourceHits[i]

        val actor = battle.actor
        val target = battle.target
        hitIterator = 0
        while ((info(hitArray[hitIterator]) and INFO_END) == 0) {
            val attacker: BattleUnit
            val defender: BattleUnit
            if ((info(hitArray[hitIterator]) and INFO_RETALIATION) != 0) {
                attacker = target
                defender = actor
            } else {
                attacker = actor
                defender = target
            }

            battleUpdateBattleStats(attacker, defender)
            battleGenerateHitScriptedDamage(attacker)
            battleGenerateHitEffects(attacker, defender)

            if (curHp(attacker) == 0 || curHp(defender) == 0) {
                attacker.wexpMultiplier++
                addInfo(hitIterator, INFO_FINISHES)
                if (curHp(target) == 0) addInfo(hitIterator, INFO_KILLS_TARGET)
                setInfo(hitIterator + 1, INFO_END)
                break
            }

            if (defender.unitStatusIndex == STATUS_PETRIFY ||
                defender.unitStatusIndex == STATUS_13 ||
                defender.statusOut == STATUS_PETRIFY ||
                defender.statusOut == STATUS_13
            ) {
                attacker.wexpMultiplier++
                addInfo(hitIterator, INFO_FINISHES)
                setInfo(hitIterator + 1, INFO_END)
                break
            }
            hitIterator++
        }
        scriptedBattleHits = null
    }

    /**
     * Ported from src/bmbattle.c: BattleUpdateBattleStats
     *
     * Loads the attacker's attack, hit, crit and silencer rates and the defender's defense into
     * `stats`.
     */
    public fun battleUpdateBattleStats(attacker: BattleUnit, defender: BattleUnit) {
        val stats = battle.stats
        stats.attack = attacker.battleAttack
        stats.defense = defender.battleDefense
        stats.hitRate = attacker.battleEffectiveHitRate
        stats.critRate = attacker.battleEffectiveCritRate
        stats.silencerRate = attacker.battleSilencerRate
    }

    /**
     * Ported from src/bmbattle.c: BattleGenerateHitEffects
     *
     * Applies the hit under the iterator (not a miss): the weapon's effect (poison, HP halve,
     * devil, HP drain, petrify; poison, halve and petrify do not work on `CLASS_DEMON_KING`), the
     * damage to the defender (or to the attacker for a devil weapon), the damage recorded in the
     * hit's `hpChange` for the animation, and the weapon's use.
     */
    public fun battleGenerateHitEffects(attacker: BattleUnit, defender: BattleUnit) {
        val stats = battle.stats
        val hitIndex = hitIterator
        attacker.wexpMultiplier++
        val effect = items.getItemWeaponEffect(attacker.weapon)
        // `CLASS_DEMON_KING` is immune to the poison, HP-halve and petrify weapon effects.
        val isDemonKing = rom.u8(u32(defender.bytes, OFF_CLASS) + 4) == CLASS_DEMON_KING

        if ((attributes(hitArray[hitIndex]) and ATTR_MISS) == 0) {
            if (!isDemonKing) {
                when (effect) {
                    WPN_EFFECT_POISON -> {
                        defender.statusOut = STATUS_POISON
                        addAttributes(hitIndex, ATTR_POISON)
                        // A petrified defender is no longer petrified once poisoned, so it
                        // is made selectable (not grayed out) again.
                        if (defender.unitStatusIndex == STATUS_PETRIFY ||
                            defender.unitStatusIndex == STATUS_13
                        ) {
                            val state = u32(defender.bytes, OFF_STATE) and US_UNSELECTABLE.inv()
                            StructCodec.put32(defender.bytes, OFF_STATE, state)
                        }
                    }
                    WPN_EFFECT_HPHALVE -> addAttributes(hitIndex, ATTR_HPHALVE)
                }
            }

            // A devil weapon rolls against 31 - luck; on success it hurts the attacker instead.
            if (effect == WPN_EFFECT_DEVIL &&
                battleRoll1Rn(31 - s8(attacker.bytes, OFF_LCK), false, crit = false)
            ) {
                addAttributes(hitIndex, ATTR_DEVIL)
                setCurHp(attacker, maxOf(curHp(attacker) - stats.damage, 0))
            } else {
                if (stats.damage > curHp(defender)) stats.damage = curHp(defender)
                setCurHp(defender, maxOf(curHp(defender) - stats.damage, 0))
            }

            if (effect == WPN_EFFECT_HPDRAIN) {
                if (s8(attacker.bytes, OFF_MAX_HP) < curHp(attacker) + stats.damage) {
                    setCurHp(attacker, s8(attacker.bytes, OFF_MAX_HP))
                } else {
                    setCurHp(attacker, curHp(attacker) + stats.damage)
                }
                addAttributes(hitIndex, ATTR_HPSTEAL)
            }

            if (!isDemonKing && effect == WPN_EFFECT_PETRIFY) {
                // A petrify hit on a unit of the army whose phase it is gives status 13, any
                // other target gets plain petrify; no change in other (non-army) phases.
                val faction = playSt.faction
                if (faction == UnitLoader.FACTION_BLUE || faction == UnitLoader.FACTION_RED ||
                    faction == UnitLoader.FACTION_GREEN
                ) {
                    val sameSide = (s8(defender.bytes, OFF_INDEX) and 0xC0) == faction
                    defender.statusOut = if (sameSide) STATUS_13 else STATUS_PETRIFY
                }
                addAttributes(hitIndex, ATTR_PETRIFY)
            }
        }

        // Record the damage dealt in the hit's `hpChange` (bits 24..31).
        hitArray[hitIndex] = (hitArray[hitIndex] and 0x00FFFFFF) or (stats.damage shl 24)

        // The weapon loses a use on a hit, and on a miss only for uncounterable or magic weapons.
        if ((attributes(hitArray[hitIndex]) and ATTR_MISS) == 0 ||
            (attacker.weaponAttributes and
                (ItemInfo.IA_UNCOUNTERABLE or ItemInfo.IA_MAGIC)) != 0
        ) {
            attacker.weapon = getItemAfterUse(attacker.weapon)
            if (attacker.weapon == 0) attacker.weaponBroke = 1
        }
    }

    /**
     * Ported from src/bmbattle.c: BattleUnitTargetSetEquippedWeapon
     *
     * Gives a unit without a pre-battle weapon (it could not counter) its equipped weapon, so the
     * battle animation can still show it. The C's fallback to a usable staff for units with a
     * magic rank needs `CanUnitUseStaff` and is not ported.
     */
    public fun battleUnitTargetSetEquippedWeapon(unit: BattleUnit) {
        if (unit.weaponBefore != 0) return
        unit.weaponBefore = loader.getUnitEquippedWeapon(unit.bytes, 0)
    }

    /**
     * Ported from src/bmbattle.c: BattleGenerateSimulation
     *
     * Generates the battle of the forecast (no rolls: a hit always lands, a crit and every skill
     * never happens) for the units at [actorOff] / [targetOff] of [src], with the actor
     * standing on ([x], [y]), or on its own tile when both are negative, and striking with item
     * slot [actorWpnSlot].
     */
    public fun battleGenerateSimulation(
        src: ByteArray,
        actorOff: Int,
        targetOff: Int,
        x: Int,
        y: Int,
        actorWpnSlot: Int,
    ) {
        var px = x
        var py = y
        if (px < 0 && py < 0) {
            px = s8(src, actorOff + OFF_X_POS)
            py = s8(src, actorOff + OFF_Y_POS)
        }
        battle.stats.config = BattleStats.CONFIG_SIMULATE
        battleGenerateSimulationInternal(src, actorOff, targetOff, px, py, actorWpnSlot)
    }

    /**
     * Ported from src/bmbattle.c: BattleGenerateSimulationInternal
     *
     * The body of [battleGenerateSimulation] (`stats.config` already set): like the real battle
     * set-up, but with the actor moved to ([x], [y]) before the range is measured, and its
     * weapon from [actorWpnSlot]. The light runes are toggled off and on around the hits as in
     * the C ([disableAllLightRunes], [enableAllLightRunes]).
     * (Not verified: a position other than the actor's own, as the AI passes, is in no capture.)
     */
    public fun battleGenerateSimulationInternal(
        src: ByteArray,
        actorOff: Int,
        targetOff: Int,
        x: Int,
        y: Int,
        actorWpnSlot: Int,
    ) {
        battle.initBattleUnit(battle.actor, src, actorOff)
        battle.initBattleUnit(battle.target, src, targetOff)
        battle.actor.setUnitPos(x, y)
        generateRest(actorWpnSlot)
    }

    /**
     * The shared part of the real battle generators: copies both units in, sets the range, the
     * weapons (ballista or auto slot), counter, weapon triangle and terrain bonuses, then
     * [battleGenerate] for the hits.
     */
    private fun generateCommon(src: ByteArray, actorOff: Int, targetOff: Int) {
        val actor = battle.actor
        val target = battle.target
        battle.initBattleUnit(actor, src, actorOff)
        battle.initBattleUnit(target, src, targetOff)
        generateRest(BmBattle.BU_ISLOT_AUTO)
    }

    /**
     * The part of the battle set-up after the units are initialised (and, for a simulation,
     * moved): range, weapons ([actorWpnSlot] for the actor unless ballista), counter, weapon
     * triangle, terrain bonuses, then [battleGenerate].
     */
    private fun generateRest(actorWpnSlot: Int) {
        val actor = battle.actor
        val target = battle.target
        battle.stats.range = abs(actor.unitX - target.unitX) + abs(actor.unitY - target.unitY)
        if ((battle.stats.config and BattleStats.CONFIG_BALLISTA) != 0) {
            battle.setBattleUnitWeaponBallista(actor)
        } else {
            battle.setBattleUnitWeapon(actor, actorWpnSlot)
        }
        battle.setBattleUnitWeapon(target, BmBattle.BU_ISLOT_AUTO)
        battle.battleInitTargetCanCounter()
        battle.battleApplyWeaponTriangleEffect(actor, target)
        disableAllLightRunes()
        battle.setBattleUnitTerrainBonusesAuto(actor)
        battle.setBattleUnitTerrainBonusesAuto(target)
        battleGenerate()
        enableAllLightRunes()
    }

    /**
     * Ported from src/bmbattle.c: BattleRoll1RN
     *
     * A single random roll that succeeds with probability [threshold] percent; [simResult] in a
     * simulated (forecast) battle. [crit] selects the crit roll of the active
     * [Mechanics.battleRolls] (the C's `Roll1RN` for the crit rate), else its skill roll.
     */
    private fun battleRoll1Rn(threshold: Int, simResult: Boolean, crit: Boolean): Boolean {
        if ((battle.stats.config and BattleStats.CONFIG_SIMULATE) != 0) return simResult
        val rolls = mechanics.battleRolls
        return if (crit) rolls.crit(rng, threshold) else rolls.skill(rng, threshold)
    }

    /**
     * `uses << 8 | itemId` after one use (`src/bmitem.c: GetItemAfterUse`).
     */
    private fun getItemAfterUse(item: Int): Int {
        if ((items.getItemAttributes(item) and ItemInfo.IA_UNBREAKABLE) != 0) return item
        val used = item - (1 shl 8)
        return if (used < (1 shl 8)) 0 else used
    }

    /** The current HP of [unit] (signed byte). */
    private fun curHp(unit: BattleUnit): Int = s8(unit.bytes, OFF_CUR_HP)

    /** Stores [hp] as the current HP of [unit]. */
    private fun setCurHp(unit: BattleUnit, hp: Int) = put8(unit.bytes, OFF_CUR_HP, hp)

    /** ORs [bits] (`ATTR_*`) into the attribute bits of the hit at [index]. */
    private fun addAttributes(index: Int, bits: Int) {
        hitArray[index] = hitArray[index] or bits
    }

    /** ORs [bits] (`INFO_*`) into the info field of the hit at [index]. */
    private fun addInfo(index: Int, bits: Int) {
        hitArray[index] = hitArray[index] or (bits shl 19)
    }

    /** Replaces the info field of the hit at [index] with [bits] (`INFO_*`). */
    private fun setInfo(index: Int, bits: Int) {
        hitArray[index] = (hitArray[index] and (0x1F shl 19).inv()) or (bits shl 19)
    }

    /** `struct BattleHit` field helpers and constants. */
    public companion object {
        /** `BATTLE_HIT_MAX`. */
        public const val BATTLE_HIT_MAX: Int = 7

        /** `BATTLE_MAX_DAMAGE`. */
        public const val BATTLE_MAX_DAMAGE: Int = 127

        /** `BATTLE_HIT_INFO_BEGIN`: the first hit of the battle. */
        public const val INFO_BEGIN: Int = 1 shl 0

        /** `BATTLE_HIT_INFO_FINISHES`: this hit ends the battle (kill or petrify). */
        public const val INFO_FINISHES: Int = 1 shl 1

        /** `BATTLE_HIT_INFO_KILLS_TARGET`: this hit leaves the target at 0 HP. */
        public const val INFO_KILLS_TARGET: Int = 1 shl 2

        /** `BATTLE_HIT_INFO_RETALIATION`: the target strikes the actor (a counter-attack). */
        public const val INFO_RETALIATION: Int = 1 shl 3

        /** `BATTLE_HIT_INFO_END`: the terminating entry; it is not a hit. */
        public const val INFO_END: Int = 1 shl 4

        /** `BATTLE_HIT_ATTR_CRIT`: the hit is a critical hit (triple damage). */
        public const val ATTR_CRIT: Int = 1 shl 0

        /** `BATTLE_HIT_ATTR_MISS`: the strike misses. */
        public const val ATTR_MISS: Int = 1 shl 1

        /** Packs a hit word. */
        public fun hit(attributes: Int, info: Int, hpChange: Int): Int =
            (attributes and 0x7FFFF) or ((info and 0x1F) shl 19) or (hpChange shl 24)

        /** The `attributes` bit field (bits 0..18) of hit word [w]. */
        public fun attributes(w: Int): Int = w and 0x7FFFF

        /** The `info` bit field (bits 19..23) of hit word [w]. */
        public fun info(w: Int): Int = (w ushr 19) and 0x1F

        /** The signed `hpChange` (bits 24..31) of hit word [w]. */
        public fun hpChange(w: Int): Int = w shr 24

        /** `BATTLE_FOLLOWUP_SPEED_THRESHOLD`: the speed lead for a second strike. */
        public const val BATTLE_FOLLOWUP_SPEED_THRESHOLD: Int = 4

        private const val ATTR_FOLLOWUP = 1 shl 2
        private const val ATTR_RETALIATE = 1 shl 3
        private const val ATTR_BRAVE = 1 shl 4
        private const val ATTR_TATTACK = 1 shl 10
        private const val ATTR_SILENCER = 1 shl 11
        private const val ATTR_SURESHOT = 1 shl 14
        private const val ATTR_GREATSHLD = 1 shl 15
        private const val ATTR_PIERCE = 1 shl 16
        private const val CA_TRIANGLEATTACK_ANY = (1 shl 21) or (1 shl 22)
        private const val OFF_CHARACTER = 0x00
        private const val OFF_LEVEL = 0x08
        private const val OFF_EXP = 0x09
        private const val FACTION_BLUE = 0x00
        private const val UNIT_EXP_DISABLED = 0xFF
        private const val PLAY_FLAG_EXTRA_MAP = 1 shl 7
        private const val CA_THIEF = 1 shl 3
        private const val CA_PROMOTED = 1 shl 8
        private const val CA_MAXLEVEL10 = 1 shl 19
        private const val CA_BOSS = 1 shl 15
        private const val CA_NEGATE_LETHALITY = 1 shl 24
        private const val CA_ASSASSIN = 1 shl 25
        private const val CLASS_GORGONEGG2 = 0x34
        private const val CLASS_PHANTOM = 0x51
        private const val CLASS_ENTOUMBED = 0x53
        private const val CLASS_GORGONEGG = 0x62
        private const val CLASS_WYVERN_KNIGHT_F = 0x24
        // More `BATTLE_HIT_ATTR_*` bits, set by the weapon effects of the hit.
        /** `BATTLE_HIT_ATTR_POISON`: the hit poisons the target. */
        public const val ATTR_POISON: Int = 1 shl 6
        private const val ATTR_DEVIL = 1 shl 7
        private const val ATTR_HPSTEAL = 1 shl 8
        private const val ATTR_HPHALVE = 1 shl 9
        private const val ATTR_PETRIFY = 1 shl 13
        // `WPN_EFFECT_*` (`ItemData` 0x1F `weaponEffectId`) and `UNIT_STATUS_*` ids;
        // `UNIT_STATUS_13` has no decomp name and is treated like petrify.
        private const val WPN_EFFECT_POISON = 1
        private const val WPN_EFFECT_HPDRAIN = 2
        private const val WPN_EFFECT_HPHALVE = 3
        private const val WPN_EFFECT_DEVIL = 4
        private const val WPN_EFFECT_PETRIFY = 5
        private const val STATUS_POISON = 1
        private const val STATUS_PETRIFY = 11
        private const val STATUS_13 = 13
        private const val ITYPE_STAFF = 4
        private const val CLASS_DEMON_KING = 0x66
        // `US_*` unit state bits.
        private const val US_HIDDEN = 1 shl 0
        private const val US_UNSELECTABLE = 1 shl 1
        private const val US_DEAD = 1 shl 2
        private const val ITEM_BACKUP_NONE = 0xFFFF // the C's "no item saved" literal
        // `struct Unit` field offsets (include/bmunit.h).
        private const val OFF_CLASS = 0x04
        private const val OFF_STATUS = 0x30
        private const val STATUS_SLEEP = 2
        private val TA_DX = intArrayOf(-1, 0, 1, 0)
        private val TA_DY = intArrayOf(0, -1, 0, 1)
        private const val OFF_X_POS = 0x10
        private const val OFF_Y_POS = 0x11
        private const val OFF_INDEX = 0x0B
        private const val OFF_STATE = 0x0C
        private const val OFF_MAX_HP = 0x12
        private const val OFF_CUR_HP = 0x13
        private const val OFF_POW = 0x14
        private const val OFF_SKL = 0x15
        private const val OFF_SPD = 0x16
        private const val OFF_DEF = 0x17
        private const val OFF_RES = 0x18
        private const val OFF_LCK = 0x19
        private const val OFF_CON_BONUS = 0x1A
        private const val OFF_ITEMS = 0x1E
    }
}
