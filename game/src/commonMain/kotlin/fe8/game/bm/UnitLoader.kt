package fe8.game.bm

import fe8.game.RomView
import gbafe.core.rng.RngService
import fe8.game.bm.StructCodec.put16
import fe8.game.bm.StructCodec.put32
import fe8.game.bm.StructCodec.put8
import fe8.game.bm.StructCodec.s8
import fe8.game.bm.StructCodec.u32
import fe8.game.bm.StructCodec.u8

/**
 * The unit loader of `src/bmunit.c` on the raw unit arrays of a [UnitTable]: [loadUnit] fills the
 * first free unit slot from a ROM `struct UnitDefinition`.
 *
 * Only part of `LoadUnit` is ported: `genMonster`, gorgon eggs, summon (`sumFlag`) positions and
 * the autolevel of bosses and of characters numbered below 0x40 (the C copies the unit into a
 * scratch slot and runs `UnitAutolevelRealistic` there) throw [UnsupportedOperationException].
 * The event-layer wrapper `LoadUnit_800F704` is [loadUnitForEvent].
 *
 * Methods taking `o` work on the unit whose `struct Unit` starts at byte offset `o` of
 * [UnitTable.bytes]; a `b` array parameter is any array with that layout.
 *
 * @param table the unit arrays that are filled.
 * @param rom the ROM holding `gCharacterData`, `gClassData`, `gItemData`, the support data and
 *     the definitions.
 * @param unsealedCharacter `gPlaySt.unk1C[weaponType]`, the character the weapon type is unsealed
 *     for (only consulted for `IA_UNUSABLE` weapons).
 * @param rng the game's random number service (`NextRN_N`, `Roll1RN`), used by autolevel.
 * @param isHardMode `gPlaySt.chapterStateBits & PLAY_FLAG_HARD`, for the promoted level bonus.
 */
public class UnitLoader(
    private val table: UnitTable,
    private val rom: RomView,
    private val unsealedCharacter: (weaponType: Int) -> Int,
    private val rng: RngService,
    private val isHardMode: () -> Boolean,
) {
    private val items = ItemInfo(rom)
    private val flood = MovementFlood(rom)

    /**
     * `MuCtr_StartDefinedMove(unit, redas, count, flags)` for unit-array index `id` and the REDA
     * words at ROM address `redas`. Must be wired before a walking load (the default throws).
     */
    public var startDefinedMove: (id: Int, redas: Int, count: Int, flags: Int) -> Unit =
        { _, _, _, _ ->
            throw UnsupportedOperationException("LoadUnit_800F704: StartDefinedMove not wired")
        }

    /**
     * The signed level count `LoadUnit_800F704` passes to `UnitApplyBonusLevels` for red
     * characters from 0x3C on: the chapter's `difficultModeLevelBonus`, or minus its
     * `easyModeLevelMalus` / `normalModeLevelMalus`, by `config.controller` and `PLAY_FLAG_HARD`.
     * The default throws [UnsupportedOperationException].
     */
    public var chapterLevelBonus: () -> Int = {
        throw UnsupportedOperationException("LoadUnit_800F704: chapter level bonus not wired")
    }

    /**
     * The `gBmMap*` pools: `gBmMapUnit | gBmMapOther | gBmMapHidden` for the free-tile shortcut of
     * `AiGetUnitClosestValidPosition`, the map size, and `gBmMapRange` / `gBmMapMovement` that its
     * floods overwrite. Must be set before a load can reach the search (it throws otherwise).
     */
    public var bmMap: BmMap? = null

    /** `gPlaySt.chapterWeatherId`, which picks the class movement cost table of the search. */
    public var weatherId: () -> Int = { 0 }

    /**
     * The free-tile test of `AiGetUnitClosestValidPosition` (src/cp_utility.c): true where tile
     * ([x], [y]) holds a unit, an "other" entity or a hidden marker. True everywhere while
     * [bmMap] is unset.
     */
    private fun occupied(x: Int, y: Int): Boolean {
        val m = bmMap ?: return true
        return (m.unit[y, x] or m.other[y, x] or m.hidden[y, x]) != 0
    }

    /**
     * Ported from src/bmunit.c: LoadUnit
     *
     * partial: `genMonster`, gorgon eggs, and autolevel of bosses and characters below 0x40 throw
     * [UnsupportedOperationException].
     *
     * Loads the `struct UnitDefinition` at ROM address [defAddress] into a free slot of its
     * allegiance. [terrainAt] is `gBmMapTerrain[y][x]`. Returns the new unit's id, or 0 where the
     * C returns NULL (no free slot, or an allegiance other than 0 blue, 1 green, 2 red).
     */
    public fun loadUnit(defAddress: Int, terrainAt: (x: Int, y: Int) -> Int): Int =
        loadUnit(UnitDef(rom, defAddress), terrainAt)

    /** [loadUnit] for a definition value (e.g. an entry of the event `gLoadUnitBuffer`). */
    public fun loadUnit(def: UnitDef, terrainAt: (x: Int, y: Int) -> Int): Int {
        if (def.genMonster) {
            throw UnsupportedOperationException("LoadUnit: genMonster is not ported")
        }
        val id = when (def.allegiance) {
            0 -> getFreeBlueUnit()
            2 -> getFreeUnit(FACTION_RED)
            1 -> getFreeUnit(FACTION_GREEN)
            else -> 0
        }
        if (id == 0) return 0
        val o = table.unitOffset(id)
        clearUnit(o)
        unitInitFromDefinition(o, def)
        unitLoadStatsFromChracter(o)
        unitHideIfUnderRoof(o, terrainAt)
        if (isGorgonEgg(o)) {
            throw UnsupportedOperationException("LoadUnit: gorgon eggs are not ported")
        }
        if (def.autolevel) {
            if ((s8(table.bytes, o + OFF_INDEX) and 0xC0) == FACTION_BLUE) {
                unitAutolevelRealistic(o)
                unitAutolevelWExp(o, def)
            } else {
                val number = rom.u8(u32(table.bytes, o + OFF_CHARACTER) + 4)
                if ((cAttributes(o) and CA_BOSS) != 0 || number < 0x40) {
                    throw UnsupportedOperationException(
                        "LoadUnit: autolevel of bosses/characters < 0x40 " +
                            "(UnitAutolevelRealistic on a scratch unit) is not ported",
                    )
                }
                unitAutolevel(o)
                unitAutolevelWExp(o, def)
                // SetUnitLeaderCharId
                put8(table.bytes, o + OFF_SUPPORTS + 6, def.leaderCharIndex)
            }
        }
        fixROMUnitStructPtr(o)
        unitLoadSupports(o)
        if (def.itemDrop) {
            put32(table.bytes, o + OFF_STATE, u32(table.bytes, o + OFF_STATE) or US_DROP_ITEM)
        }
        unitCheckStatCaps(o)
        put8(table.bytes, o + OFF_CUR_HP, getUnitMaxHp(o))
        return id
    }

    /** `UNIT_CATTRIBUTES`: the character's and the class's `CA_*` attribute words ORed. */
    private fun cAttributes(o: Int): Int =
        rom.u32(u32(table.bytes, o + OFF_CHARACTER) + 0x28) or
            rom.u32(u32(table.bytes, o + OFF_CLASS) + 0x28)

    /**
     * Transcribed from src/bmunit.c: UnitAutolevelRealistic (not verified: no blue autolevel unit
     *   is loaded in the traced runs)
     * Transcribed from src/bmbattle.c: CheckBattleUnitLevelUp, CanBattleUnitGainLevels (not
     *   verified: no blue autolevel unit is loaded in the traced runs)
     * CheckBattleUnitStatCaps
     * Transcribed from src/bmbattle.c: UpdateUnitFromBattle (not verified: no blue autolevel unit
     *   is loaded in the traced runs)
     *
     * partial: works on the unit bytes without a `BattleUnit`; `gBmSt.gameStateBits & 0x40` is
     * taken as clear; of `UpdateUnitFromBattle` only level, exp, the stat changes and
     * `UnitCheckStatCaps` apply (curHP, state, items are unchanged, there is no status, weapon
     * exp or `expGain`).
     *
     * Replays the unit's levels above its character's base level as real level-ups: sets its level
     * back to the base level, then per level gives it 100 exp and rolls each stat growth (with
     * the stat caps) and applies the result. Used for blue autolevel units.
     */
    internal fun unitAutolevelRealistic(o: Int) {
        val b = table.bytes
        val ch = u32(b, o + OFF_CHARACTER)
        val cl = u32(b, o + OFF_CLASS)
        var levelsLeft = s8(b, o + OFF_LEVEL) - rom.s8(ch + 0x0B)
        if (levelsLeft == 0) return
        put8(b, o + OFF_LEVEL, s8(b, o + OFF_LEVEL) - levelsLeft)
        val change = IntArray(7)
        while (levelsLeft > 0) {
            levelsLeft--
            // InitBattleUnit: the changes start at 0.
            change.fill(0)
            var exp = u8(b, o + OFF_EXP) + 100
            var level = s8(b, o + OFF_LEVEL)
            // CanBattleUnitGainLevels: exp is not disabled and the unit is blue.
            val canGain = exp != UNIT_EXP_DISABLED &&
                (s8(b, o + OFF_INDEX) and 0xC0) == FACTION_BLUE
            if (canGain && exp >= 100) {
                exp -= 100
                level++
                if ((cAttributes(o) and CA_MAXLEVEL10) != 0) {
                    if (level == 10) exp = UNIT_EXP_DISABLED
                } else if (level == 20) {
                    exp = UNIT_EXP_DISABLED
                }
                val bonus = if ((u32(b, o + OFF_STATE) and US_GROWTH_BOOST) != 0) 5 else 0
                var total = 0
                for (i in 0 until 7) {
                    change[i] = getStatIncrease(rom.u8(ch + 0x1C + i) + bonus)
                    total += change[i]
                }
                if (total == 0) {
                    for (pass in 0 until 2) {
                        var gained = false
                        for (i in 0 until 7) {
                            change[i] = getStatIncrease(rom.u8(ch + 0x1C + i))
                            if (change[i] != 0) {
                                gained = true
                                break
                            }
                        }
                        if (gained) break
                    }
                }
                // CheckBattleUnitStatCaps
                val red = (s8(b, o + OFF_INDEX) and 0xC0) == FACTION_RED
                for (i in 0 until 7) {
                    val at = if (i == 0) OFF_MAX_HP else 0x13 + i
                    val max = when (i) {
                        0 -> if (red) 120 else 60
                        6 -> 30
                        else -> rom.s8(cl + 0x13 + i)
                    }
                    if (s8(b, o + at) + change[i] > max) change[i] = max - s8(b, o + at)
                }
            }
            // UpdateUnitFromBattle
            put8(b, o + OFF_LEVEL, level)
            put8(b, o + OFF_EXP, exp)
            for (i in 0 until 7) {
                val at = if (i == 0) OFF_MAX_HP else 0x13 + i
                put8(b, o + at, s8(b, o + at) + change[i])
            }
            unitCheckStatCaps(o)
        }
    }

    /**
     * Ported from src/bmunit.c: UnitAutolevel
     * Ported from src/bmdifficulty.c: GetCurrentPromotedLevelBonus
     *
     * Raises the stats of the unit at [o] by its class growths for `level - 1` levels. A promoted
     * class first gets `GetCurrentPromotedLevelBonus` levels (9, or 19 in hard mode) on top.
     */
    internal fun unitAutolevel(o: Int) {
        if ((cAttributes(o) and CA_PROMOTED) != 0) {
            unitAutolevelCore(o, if (isHardMode()) 19 else 9)
        }
        unitAutolevelCore(o, s8(table.bytes, o + OFF_LEVEL) - 1)
    }

    /**
     * Transcribed from src/bmunit.c: UnitApplyBonusLevels (not verified: the traced runs return at
     *   once (level count 0))
     *
     * Raises ([levelCount] > 0) or lowers (< 0) the stats of the unit at [o] by that many levels
     * unless it is a gorgon egg, caps them and heals the unit.
     */
    internal fun unitApplyBonusLevels(o: Int, levelCount: Int) {
        if (levelCount == 0 || isGorgonEgg(o)) return
        if (levelCount > 0) {
            unitAutolevelCore(o, levelCount)
        } else {
            unitAutolevelPenalty(o, -levelCount)
        }
        unitCheckStatCaps(o)
        put8(table.bytes, o + OFF_CUR_HP, getUnitMaxHp(o))
    }

    /**
     * Transcribed from src/bmunit.c: UnitAutolevelPenalty (not verified: the traced runs return at
     *   once (level count 0))
     *
     * Lowers the unit at [o] by [levelCount] levels: resets its stats to character plus class
     * bases and autolevels them again at (level - [levelCount]), if that is above the base level.
     * Does nothing for a unit at or below its base level.
     */
    internal fun unitAutolevelPenalty(o: Int, levelCount: Int) {
        val b = table.bytes
        val level = s8(b, o + OFF_LEVEL)
        val ch = u32(b, o + OFF_CHARACTER)
        val baseLevel = rom.s8(ch + 0x0B)
        if (levelCount == 0 || level <= baseLevel) return
        val reduced = level - levelCount
        val cl = u32(b, o + OFF_CLASS)
        put8(b, o + OFF_MAX_HP, rom.s8(ch + 0x0C) + rom.s8(cl + 0x0B))
        put8(b, o + 0x14, rom.s8(ch + 0x0D) + rom.s8(cl + 0x0C))
        put8(b, o + 0x15, rom.s8(ch + 0x0E) + rom.s8(cl + 0x0D))
        put8(b, o + 0x16, rom.s8(ch + 0x0F) + rom.s8(cl + 0x0E))
        put8(b, o + 0x17, rom.s8(ch + 0x10) + rom.s8(cl + 0x0F))
        put8(b, o + 0x18, rom.s8(ch + 0x11) + rom.s8(cl + 0x10))
        put8(b, o + 0x19, rom.s8(ch + 0x12))
        if (reduced > baseLevel) {
            put8(b, o + OFF_LEVEL, reduced)
            unitAutolevel(o)
            put8(b, o + OFF_LEVEL, level)
        }
    }

    /**
     * Ported from src/bmunit.c: UnitAutolevelCore
     *
     * Adds [levelCount] levels of autoleveled growth to the stats of the unit at [o].
     */
    internal fun unitAutolevelCore(o: Int, levelCount: Int) {
        if (levelCount == 0) return
        val b = table.bytes
        val cl = u32(b, o + OFF_CLASS)
        // maxHP (0x12), pow..lck (0x14..0x19): class growths at 0x1B.. in the same order.
        for (i in 0 until 7) {
            val growth = rom.u8(cl + 0x1B + i).toByte().toInt()
            val at = o + (if (i == 0) OFF_MAX_HP else 0x13 + i)
            put8(b, at, s8(b, at) + getAutoleveledStatIncrease(growth, levelCount))
        }
    }

    /**
     * Ported from src/bmbattle.c: GetAutoleveledStatIncrease
     *
     * The stat gain of [levelCount] levels of [growth], with +-1/8 of random spread.
     */
    internal fun getAutoleveledStatIncrease(growth: Int, levelCount: Int): Int {
        val total = growth * levelCount
        return getStatIncrease(total + (rng.nextN(total / 4) - total / 8))
    }

    /**
     * Ported from src/bmbattle.c: GetStatIncrease
     *
     * One point per full 100 of [growth], plus one more with the remainder as percent chance.
     */
    internal fun getStatIncrease(growth: Int): Int {
        var result = 0
        var g = growth
        while (g > 100) {
            result++
            g -= 100
        }
        if (rng.roll1(g)) result++
        return result
    }

    /**
     * Transcribed from src/bmunit.c: UnitAutolevelWExp (not verified: no test checks it against a
     *   trace yet)
     * Transcribed from src/bmitem.c: CanUnitUseStaff (not verified: no test checks it against a
     *   trace yet)
     *
     * For an autoleveled [def]: for each weapon or staff in the inventory of the unit at [o] that
     * it cannot use yet (and that has no lock attribute), sets the rank of that weapon type to the
     * item's required rank, or leaves it 0 if the unit had no rank in that type.
     */
    internal fun unitAutolevelWExp(o: Int, def: UnitDef) {
        if (!def.autolevel) return
        val b = table.bytes
        var i = 0
        while (i < getUnitItemCount(o)) {
            var item = unitItem(o, i)
            i++
            val ia = items.getItemAttributes(item)
            if ((ia and (ItemInfo.IA_WEAPON or ItemInfo.IA_STAFF)) == 0) continue
            if ((ia and ItemInfo.IA_WEAPON) != 0 && canUnitUseWeapon(o, item)) continue
            if ((ia and ItemInfo.IA_STAFF) != 0 && canUnitUseStaff(o, item)) continue
            if ((ia and ItemInfo.IA_LOCK_ANY) != 0) continue
            val wType = items.getItemType(item)
            if (u8(b, o + OFF_RANKS + wType) == 0) item = 0
            put8(b, o + OFF_RANKS + wType, items.getItemRequiredExp(item))
        }
    }

    /**
     * Transcribed from src/bmunit.c: GetUnitItemCount (not verified: no test checks it against a
     *   trace yet)
     *
     * The inventory length of the unit at [o]: the index of its last non-empty slot plus one.
     */
    internal fun getUnitItemCount(o: Int): Int {
        for (i in UNIT_ITEM_COUNT - 1 downTo 0) {
            if (unitItem(o, i) != 0) return i + 1
        }
        return 0
    }

    /**
     * Transcribed from src/bmitem.c: CanUnitUseStaff (not verified: no test checks it against a
     *   trace yet)
     *
     * Whether the unit at [o] can use [item] as a staff: not asleep, berserk or silenced, with
     * enough staff rank.
     */
    internal fun canUnitUseStaff(o: Int, item: Int): Boolean {
        if (item == 0) return false
        if ((items.getItemAttributes(item) and ItemInfo.IA_STAFF) == 0) return false
        val status = u8(table.bytes, o + OFF_STATUS) and 0xF
        if (status == UNIT_STATUS_SLEEP || status == UNIT_STATUS_BERSERK ||
            status == UNIT_STATUS_SILENCED
        ) {
            return false
        }
        val rank = u8(table.bytes, o + OFF_RANKS + items.getItemType(item))
        return rank >= items.getItemRequiredExp(item)
    }

    /**
     * Transcribed from src/bmunit.c: GetUnitMaxHp (not verified: no test checks it against a trace
     *   yet)
     *
     * `maxHP` of the unit at [o] plus the HP bonus of its equipped weapon (the effective maximum
     * HP).
     */
    public fun getUnitMaxHp(o: Int): Int = getUnitMaxHp(table.bytes, o)

    /** [getUnitMaxHp] for the unit at byte offset [o] of [b] (a unit array or a `BattleUnit`). */
    public fun getUnitMaxHp(b: ByteArray, o: Int): Int =
        s8(b, o + OFF_MAX_HP) + items.getItemHpBonus(getUnitEquippedWeapon(b, o))

    /**
     * Ported from src/bmunit.c: GetUnitCurrentHp
     *
     * Returns the current HP of the unit at offset [o]. If `curHP` exceeds [getUnitMaxHp], it is
     * clamped to the maximum and written back to the unit struct.
     *
     * Exercised: `curHP <= maxHP` return path on dumped units in `ram_trace_prologue_clear`
     *   (`f4181..4274` and `f4894`).
     * Unexercised: `curHP > maxHP` clamping branch (clamping `curHP` down to `maxHP`).
     */
    public fun getUnitCurrentHp(o: Int): Int = getUnitCurrentHp(table.bytes, o)

    /**
     * Ported from src/bmunit.c: GetUnitCurrentHp
     *
     * [getUnitCurrentHp] for the unit at byte offset [o] of [b] (a unit array or a `BattleUnit`).
     */
    public fun getUnitCurrentHp(b: ByteArray, o: Int): Int {
        val maxHp = getUnitMaxHp(b, o)
        var curHp = s8(b, o + OFF_CUR_HP)
        if (curHp > maxHp) {
            curHp = maxHp
            b[o + OFF_CUR_HP] = curHp.toByte()
        }
        return curHp
    }

    /**
     * Ported from src/bmunit.c: GetUnitCurrentHp
     *
     * [getUnitCurrentHp] for unit id [unit].
     */
    public fun getUnitCurrentHpById(unit: Int): Int = getUnitCurrentHp(table.unitOffset(unit))

    /**
     * Ported from src/bmunit.c: SetUnitStatus
     *
     * Sets status [status] on the unit at offset [o].
     *
     * Exercised in captures: status == 0 clearing in [refreshAllies] at chapter win (`f4894`).
     * Unexercised in captures: status != 0 application (no non-zero status is applied in
     *   Prologue captures).
     */
    public fun setUnitStatus(o: Int, status: Int) {
        UnitTable.setUnitStatus(table.bytes, o, status)
    }

    /**
     * Ported from src/bmunit.c: SetUnitStatus
     *
     * Sets status [status] on the unit at byte offset [o] of [b].
     *
     * Exercised in captures: status == 0 clearing in [refreshAllies] at chapter win (`f4894`).
     * Unexercised in captures: status != 0 application (no non-zero status is applied in
     *   Prologue captures).
     */
    public fun setUnitStatus(b: ByteArray, o: Int, status: Int) {
        UnitTable.setUnitStatus(b, o, status)
    }

    /**
     * Transcribed from src/bmunit.c: SetUnitStatusExt (not verified: no Prologue capture applies
     * non-zero duration status via SetUnitStatusExt)
     *
     * Sets status [status] and duration [duration] on the unit at offset [o].
     */
    public fun setUnitStatusExt(o: Int, status: Int, duration: Int) {
        UnitTable.setUnitStatusExt(table.bytes, o, status, duration)
    }

    /**
     * Transcribed from src/bmunit.c: SetUnitStatusExt (not verified: no Prologue capture applies
     * non-zero duration status via SetUnitStatusExt)
     *
     * Sets status [status] and duration [duration] on the unit at byte offset [o] of [b].
     */
    public fun setUnitStatusExt(b: ByteArray, o: Int, status: Int, duration: Int) {
        UnitTable.setUnitStatusExt(b, o, status, duration)
    }

    /**
     * Transcribed from src/bmitem.c: GetUnitEquippedWeapon (not verified: no test checks it against
     *   a trace yet)
     *
     * The first item of the unit at [o] it can use as a weapon, or 0.
     */
    internal fun getUnitEquippedWeapon(o: Int): Int = getUnitEquippedWeapon(table.bytes, o)

    /** [getUnitEquippedWeapon] for the unit at byte offset [o] of [b]. */
    internal fun getUnitEquippedWeapon(b: ByteArray, o: Int): Int {
        for (i in 0 until UNIT_ITEM_COUNT) {
            val item = StructCodec.u16(b, o + OFF_ITEMS + 2 * i)
            if (canUnitUseWeapon(b, o, item)) return item
        }
        return 0
    }

    /**
     * Ported from src/bmunit.c: GetUnitPortraitId
     *
     * The portrait id of unit [unit]: its character's, except that portrait 0x4A is replaced by
     * 0x46 in chapter 0x22 (the decomp has a TODO naming 0x4A as Lyon's); with no character
     * portrait, its class's default, else 0. [chapterIndex] is `gPlaySt.chapterIndex`.
     */
    public fun getUnitPortraitId(unit: Int, chapterIndex: Int): Int {
        val o = table.unitOffset(unit)
        val character = StructCodec.u32(table.bytes, o + OFF_CHARACTER)
        val portrait = rom.u16(character + 6)

        if (portrait != 0) {
            if (chapterIndex == 0x22 && portrait == 0x4A) return 0x46

            return portrait
        }

        val classDefault = rom.u16(StructCodec.u32(table.bytes, o + OFF_CLASS) + 8)
        if (classDefault != 0) return classDefault

        return 0
    }

    /**
     * Transcribed from src/bmitem.c: CanUnitUseWeapon (not verified: no test checks it against a
     *   trace yet)
     * Transcribed from src/bmitem.c: IsItemUnsealedForUnit (not verified: no test checks it against
     *   a trace yet)
     *
     * Whether the unit at [o] can wield [item]: a weapon, with the unit's character or class
     * carrying every lock attribute the item has (a monster-locked item needs only that one and
     * skips the rank check), the item unsealed for the character where `IA_UNUSABLE`, not
     * silenced for magic, and with enough weapon rank.
     */
    internal fun canUnitUseWeapon(o: Int, item: Int): Boolean =
        canUnitUseWeapon(table.bytes, o, item)

    /** [canUnitUseWeapon] for the unit at byte offset [o] of [b]. */
    internal fun canUnitUseWeapon(b: ByteArray, o: Int, item: Int): Boolean {
        if (item == 0) return false
        val ia = items.getItemAttributes(item)
        if ((ia and ItemInfo.IA_WEAPON) == 0) return false
        val ch = u32(b, o + OFF_CHARACTER)
        val ca = rom.u32(ch + 0x28) or rom.u32(u32(b, o + OFF_CLASS) + 0x28)
        if ((ia and ItemInfo.IA_LOCK_ANY) != 0) {
            if ((ia and ItemInfo.IA_LOCK_1) != 0 && (ca and CA_LOCK_1) == 0) return false
            if ((ia and ItemInfo.IA_LOCK_4) != 0 && (ca and CA_LOCK_4) == 0) return false
            if ((ia and ItemInfo.IA_LOCK_5) != 0 && (ca and CA_LOCK_5) == 0) return false
            if ((ia and ItemInfo.IA_LOCK_6) != 0 && (ca and CA_LOCK_6) == 0) return false
            if ((ia and ItemInfo.IA_LOCK_7) != 0 && (ca and CA_LOCK_7) == 0) return false
            if ((ia and ItemInfo.IA_LOCK_2) != 0 && (ca and CA_LOCK_2) == 0) return false
            if ((ia and ItemInfo.IA_LOCK_3) != 0) return (ca and CA_LOCK_3) != 0
            if ((ia and ItemInfo.IA_UNUSABLE) != 0 &&
                unsealedCharacter(items.getItemType(item)) != rom.u8(ch + 4)
            ) {
                return false
            }
        }
        if ((u8(b, o + OFF_STATUS) and 0xF) == UNIT_STATUS_SILENCED &&
            (ia and ItemInfo.IA_MAGIC) != 0
        ) {
            return false
        }
        val rank = u8(b, o + OFF_RANKS + items.getItemType(item))
        return rank >= items.getItemRequiredExp(item)
    }

    /**
     * Ported from src/bmunit.c: UnitAddItem
     *
     * Puts [item] into the first empty slot of the unit at [o]; false if the inventory is full.
     */
    internal fun unitAddItem(o: Int, item: Int): Boolean {
        for (i in 0 until UNIT_ITEM_COUNT) {
            if (unitItem(o, i) == 0) {
                put16(table.bytes, o + OFF_ITEMS + 2 * i, item)
                return true
            }
        }
        return false
    }

    private fun unitItem(o: Int, slot: Int): Int =
        StructCodec.u16(table.bytes, o + OFF_ITEMS + 2 * slot)

    /**
     * Partially ported from src/eventscr.c: LoadUnit_800F704 (verified: new red-unit load in Ch1 W1
     *   with real Chapter 1 terrain, def.x/def.y position overwrite, b = 1 forwarding, and
     *   chapterLevelBonus call with Ch1 Normal bonus 0; not verified: existing blue-unit reload /
     *   US_BIT22 / final-position bit-0 clear, UnitChangeFaction, and non-zero chapterLevelBonus)
     *
     * partial: the event engine's unit load. Finds the definition's character among the blue
     * units (moving it to the definition's faction if that is not blue), loads a new unit
     * otherwise, and sets its state bits and position. [b] are the move flags (bit 0 is cleared
     * when an existing blue unit already stands at its target), [quiet] the silent-load flag,
     * [d] the `load_unit2` flag (sets or clears `US_BIT22` of blue units). Not ported (throw
     * [UnsupportedOperationException]): `sumFlag` definitions, a non-zero terrain under a [b] bit
     * 0 target (`AiGetUnitClosestValidPosition`), and units rescuing or in a ballista
     * (`UnitFinalizeMovement`). The `gActiveUnit` update of `UnitChangeFaction`, and the
     * `RefreshEntityBmMaps` / `RefreshUnitSprites` after the move, are left to the caller. Returns
     * the unit's id.
     */
    public fun loadUnitForEvent(
        defAddress: Int,
        b: Int,
        quiet: Boolean,
        d: Boolean,
        terrainAt: (x: Int, y: Int) -> Int,
    ): Int = loadUnitForEvent(UnitDef(rom, defAddress), b, quiet, d, terrainAt)

    /** [loadUnitForEvent] for a definition value (e.g. an entry of `gLoadUnitBuffer`). */
    public fun loadUnitForEvent(
        def: UnitDef,
        b: Int,
        quiet: Boolean,
        d: Boolean,
        terrainAt: (x: Int, y: Int) -> Int,
    ): Int {
        var flags = b
        var id = getUnitFromCharIdAndFaction(def.charIndex, FACTION_BLUE)
        if (def.allegiance != 0 && id >= 0) {
            val faction = if (def.allegiance == 1) FACTION_GREEN else FACTION_RED
            unitChangeFaction(id, faction)
            id = table.getUnitFromCharId(def.charIndex)
        }
        if (id < 0) {
            id = loadUnit(def, terrainAt)
            if (id == 0) throw NullPointerException("LoadUnit_800F704: no free unit slot")
            if (d && def.allegiance == 0) table.setState(id, table.state(id) or US_BIT22)
        } else if (def.allegiance == 0) {
            var state = table.state(id) and US_UNSELECTABLE.inv()
            state = if (d) {
                if ((state and US_DEAD) != 0) state or US_BIT22 else state
            } else {
                state and US_BIT22.inv()
            }
            table.setState(id, state)
            val o = table.unitOffset(id)
            val finalPos = finalPositionOf(def)
            val x = finalPos and 0xFF
            val y = finalPos ushr 8
            if (s8(table.bytes, o + OFF_X) == x && s8(table.bytes, o + OFF_Y) == y) {
                flags = flags and 1.inv()
            }
        }
        val o = table.unitOffset(id)
        put8(table.bytes, o + OFF_X, def.x)
        put8(table.bytes, o + OFF_Y, def.y)
        val number = rom.u8(u32(table.bytes, o + OFF_CHARACTER) + 4)
        if (def.allegiance == 2 && number >= 0x3C) {
            unitApplyBonusLevels(o, chapterLevelBonus())
        }
        moveLoadedUnit(id, def, flags, quiet, terrainAt)
        return id
    }

    /**
     * The last REDA of [def], the final target of its walk. Its `x` is bits 0-5 and `y` bits 6-11
     * of the first word of the 8-byte entry (`struct REDA` in include/muctrl.h).
     */
    private fun lastReda(def: UnitDef): Int = rom.u32(def.redas + 8 * (def.redaCount - 1))

    /**
     * Partially ported from src/eventscr.c: sub_800F8A8 (verified: non-quiet REDA walk start via
     *   MuCtr_StartDefinedMove with flags in Ch1 W1; not verified: sumFlag bit 1, redaCount == 0
     *   MoveUnit_, quiet == true, and US_UNDER_A_ROOF MoveUnitExt)
     * Transcribed from src/muctrl.c: MoveUnit_, MoveUnitExt (not verified: W1 uses REDA walks via
     *   MuCtr_StartDefinedMove, never reaching the immediate-move branch)
     *
     * The placement step of the event unit load: `sub_800F8A8` (src/eventscr.c) with `MoveUnit_` /
     * `MoveUnitExt` (src/muctrl.c) for the unit [id], without `RefreshEntityBmMaps` and
     * `RefreshUnitSprites`. Starts the REDA walk where the C does (a definition with REDAs, not
     * [quiet], not under a roof), else puts the unit at its final tile (moved to the closest free
     * tile if [flagsIn] bit 0 is set and the target is occupied) and un-hides it unless it is
     * under a roof. `sumFlag` (flag 2), and rescuing or ballista units, throw
     * [UnsupportedOperationException].
     */
    private fun moveLoadedUnit(
        id: Int,
        def: UnitDef,
        flagsIn: Int,
        quiet: Boolean,
        terrainAt: (x: Int, y: Int) -> Int,
    ) {
        var flags = flagsIn
        if (def.sumFlag) flags = flags or 2
        val o = table.unitOffset(id)
        val b = table.bytes
        if (def.redaCount != 0 && !quiet && (u32(b, o + OFF_STATE) and US_UNDER_A_ROOF) == 0) {
            startDefinedMove(id, def.redas, def.redaCount, flags)
            return
        }
        var x = def.x
        var y = def.y
        if (def.redaCount != 0) {
            x = lastReda(def) and 0x3F
            y = (lastReda(def) shr 6) and 0x3F
        }
        if ((flags and 2) != 0) {
            throw UnsupportedOperationException("AdjustNewUnitPosition: flags & 2 not ported")
        }
        if ((flags and 1) != 0 && terrainAt(x, y) != 0 && occupied(x, y)) {
            val pos = closestValidPosition(o, x, y, terrainAt)
            // As the C (muctrl.c): a failed search leaves out->x = -1 and out->y untouched.
            if (pos >= 0) {
                x = pos and 0xFF
                y = pos ushr 8
            } else {
                x = -1
            }
        }
        put8(b, o + OFF_X, x)
        put8(b, o + OFF_Y, y)
        val state = u32(b, o + OFF_STATE)
        if ((state and (US_RESCUING or US_IN_BALLISTA)) != 0) {
            throw UnsupportedOperationException("UnitFinalizeMovement: rescue/ballista not ported")
        }
        if ((state and US_UNDER_A_ROOF) == 0) put32(b, o + OFF_STATE, state and US_HIDDEN.inv())
    }

    /**
     * Transcribed from src/cp_utility.c: AiGetUnitClosestValidPosition (not verified: no reference
     * trace exercises the occupied case)
     *
     * The search for the free tile closest to ([x], [y]) that the unit at unit-array offset [o]
     * can walk to from its current position. The two movement maps are flood fills of the unit's
     * class cost table (`GenerateExtendedMovementMapOnRange`, `GenerateUnitExtendedMovementMap`,
     * both with movement 124 and no unit blocking, as the ARM `MapFloodCore`). They are written
     * into [BmMap.range] and [BmMap.movement] like the C (which leaves them overwritten), so the
     * two spare rows above and below the map and the `width + 2` stride match the C pools; a unit
     * may stand on a spare row (e.g. at the start of a walk-in). Columns outside the map are never
     * entered. Returns `x or (y shl 8)`, or -1 where nothing was found (the C leaves `out->x`
     * at -1 and returns 0; no exception). A null [bmMap] is a wiring error and throws
     * [IllegalStateException].
     *
     * Deviation: the ARM `MapFloodCoreStep` has no bounds check (it relies on terrain-0 cost and
     * the pool's row aliasing, which [BmMap.Pool] models). Here a flood whose start x lies
     * outside 0 until width reaches nothing, where the C floods from the wrapped tile (this flow
     * has units at x = 19 / 20 on the 15-wide Prologue map).
     *
     * Unmodelled: `GetUnitMovementCost` returns `Unk_TerrainTable_0880BC18` for a unit with
     * `US_IN_BALLISTA`; here the class table is used (a loading unit in a ballista throws later in
     * [moveLoadedUnit] anyway).
     */
    internal fun closestValidPosition(
        o: Int,
        x: Int,
        y: Int,
        terrainAt: (x: Int, y: Int) -> Int,
    ): Int {
        val map = checkNotNull(bmMap) { "UnitLoader.bmMap is not wired" }
        val w = map.sizeX
        val h = map.sizeY
        val cl = u32(table.bytes, o + OFF_CLASS)
        val costs = rom.u32(cl + 0x38 + 4 * movCostTableIndex())
        floodMovement(map, map.range, x, y, costs, terrainAt)
        floodMovement(
            map, map.movement, s8(table.bytes, o + OFF_X), s8(table.bytes, o + OFF_Y), costs,
            terrainAt,
        )
        var best = 124
        var out = -1
        for (iy in h - 1 downTo 0) {
            for (ix in w - 1 downTo 0) {
                if (map.movement[iy, ix] > MAP_MOVEMENT_MAX) continue
                if (occupied(ix, iy)) continue
                if (map.range[iy, ix] > best) continue
                best = map.range[iy, ix]
                out = ix or (iy shl 8)
            }
        }
        return out
    }

    /**
     * `GetUnitMovementCost(unit)` for the unit at unit-array offset [o]: the ROM address of the
     * class cost table for the chapter weather (the ballista table is not modelled).
     */
    internal fun unitMovementCost(o: Int): Int =
        rom.u32(u32(table.bytes, o + OFF_CLASS) + 0x38 + 4 * movCostTableIndex())

    /** `unit->pClassData->pMovCostTable[0]` for the unit at offset [o]. */
    internal fun classMovementCost0(o: Int): Int = rom.u32(u32(table.bytes, o + OFF_CLASS) + 0x38)

    /** [occupied] for tests: whether tile ([x], [y]) holds a unit, other or hidden marker. */
    internal fun isOccupied(x: Int, y: Int): Boolean = occupied(x, y)

    /** The `pMovCostTable` slot `GetUnitMovementCost` picks for the weather (rain 1, snow 2). */
    private fun movCostTableIndex(): Int = when (weatherId()) {
        WEATHER_RAIN -> 1
        WEATHER_SNOW, WEATHER_SNOWSTORM -> 2
        else -> 0
    }

    /**
     * `GenerateMovementMap` with movement 124 and no unit id (src/bmidoten.c, asm/arm.s
     * MapFloodCoreStep) into [pool]: the cheapest cost to each tile (0xFF = not reached), rows
     * `-2 until height + 2`. A reusable frontier revisits tiles when a cheaper path is found;
     * the resulting minima match the repeated relaxation of every tile without per-call allocation.
     */
    internal fun floodMovement(
        map: BmMap,
        pool: BmMap.Pool,
        x0: Int,
        y0: Int,
        costTable: Int,
        terrainAt: (x: Int, y: Int) -> Int,
    ) = flood.flood(map, pool, x0, y0, MAP_MOVEMENT_EXTENDED, 0, costTable, terrainAt)

    /**
     * Transcribed from src/bmunit.c: GetUnitFromCharIdAndFaction (not verified: no test checks it
     *   against a trace yet)
     *
     * The id of the first valid unit of [faction] whose character is [charId], or -1.
     */
    internal fun getUnitFromCharIdAndFaction(charId: Int, faction: Int): Int {
        for (i in faction + 1 until faction + 0x40) {
            if (table.unitOffset(i) >= 0 && table.isValid(i) && table.charId(i) == charId) return i
        }
        return -1
    }

    /**
     * Transcribed from src/bmunit.c: UnitChangeFaction, CopyUnit (not verified: no test checks it
     *   against a trace yet)
     *
     * partial: `gActiveUnit` is not updated. Copies unit [id] into a free slot of [faction] (the
     * slot keeps its own `index`), clears the old slot, re-arms exp for a blue unit below the
     * level cap, clears `US_DROP_ITEM` and points the rescued or rescuing partner at the new id.
     */
    internal fun unitChangeFaction(id: Int, faction: Int) {
        val newId = getFreeUnit(faction)
        if (newId == 0) throw NullPointerException("UnitChangeFaction: no free unit slot")
        val from = table.unitOffset(id)
        val to = table.unitOffset(newId)
        val b = table.bytes
        val index = b[to + OFF_INDEX]
        b.copyInto(b, to, from, from + UnitTable.UNIT_SIZE)
        b[to + OFF_INDEX] = index
        clearUnit(from)
        if (u8(b, to + OFF_EXP) == 0xFF) {
            val blue = faction == FACTION_BLUE && s8(b, to + OFF_LEVEL) != UNIT_LEVEL_MAX
            put8(b, to + OFF_EXP, if (blue) 0 else 0xFF)
        }
        put32(b, to + OFF_STATE, u32(b, to + OFF_STATE) and US_DROP_ITEM.inv())
        val rescue = u8(b, to + OFF_RESCUE)
        if (rescue != 0) b[table.unitOffset(rescue) + OFF_RESCUE] = b[to + OFF_INDEX]
    }

    /**
     * Ported from src/bmunit.c: ClearUnit
     *
     * Zeroes the unit at byte offset [o] of the unit arrays but keeps its `index`.
     */
    internal fun clearUnit(o: Int) {
        UnitTable.clearUnit(table.bytes, o)
    }

    /**
     * Ported from src/bmunit.c: GetFreeUnit
     *
     * partial: ids without a unit slot (the C dereferences NULL there) end the search.
     *
     * The id of the first unit of [faction] (0x00, 0x40 or 0x80) without a character, or 0.
     */
    internal fun getFreeUnit(faction: Int): Int {
        for (i in faction + 1 until faction + 0x40) {
            val o = table.unitOffset(i)
            if (o < 0) return 0
            if (u32(table.bytes, o + OFF_CHARACTER) == 0) return i
        }
        return 0
    }

    /**
     * Ported from src/bmunit.c: GetFreeBlueUnit
     *
     * The id of the first free blue unit, or 0. The C also calls `GetPlayerLeaderPid` and
     * discards the result ("useless but required to produce matching asm"); that is omitted.
     */
    internal fun getFreeBlueUnit(): Int = getFreeUnit(0)

    /**
     * Ported from src/bmunit.c: UnitInitFromDefinition
     *
     * partial: gorgon eggs throw [UnsupportedOperationException].
     *
     * Sets the character and class pointers (the character's default class when the definition's
     * class is 0), the level, the position and the inventory from [def] for the unit at [o], then
     * stores the AI bytes.
     */
    internal fun unitInitFromDefinition(o: Int, def: UnitDef) {
        val b = table.bytes
        val character = characterData(def.charIndex)
        put32(b, o + OFF_CHARACTER, character)
        val classData = if (def.classIndex != 0) {
            classData(def.classIndex)
        } else {
            classData(rom.u8(character + 5))
        }
        put32(b, o + OFF_CLASS, classData)
        put8(b, o + OFF_LEVEL, def.level)
        genUnitDefinitionFinalPosition(def, o)
        if (isGorgonEgg(o)) {
            throw UnsupportedOperationException("UnitInitFromDefinition: gorgon eggs not ported")
        }
        var i = 0
        while (i < 4 && def.items[i] != 0) {
            unitAddItem(o, items.makeNewItem(def.items[i]))
            i++
        }
        charStoreAI(o, def)
    }

    /**
     * Transcribed from src/muctrl.c: GenUnitDefinitionFinalPosition (not verified: LoadUnit_800F704
     *   immediately overwrites xPos/yPos with def.x/def.y and no Chapter 1 tile is TERRAIN_ROOF,
     *   so writing (0, 0) survives PC-cap1 W1 and RamTraceNewgameBm)
     *
     * partial: called with `findNearest == FALSE`. With `redaCount != 0` the position is the last
     * REDA's x/y (`AdjustNewUnitPosition` with flags 0 does nothing); a `sumFlag` definition
     * (flags & 2, a random free neighbouring tile) throws [UnsupportedOperationException].
     * Otherwise the definition's own x/y; both are written to the unit at [o].
     */
    internal fun genUnitDefinitionFinalPosition(def: UnitDef, o: Int) {
        val pos = finalPositionOf(def)
        put8(table.bytes, o + OFF_X, pos and 0xFF)
        put8(table.bytes, o + OFF_Y, pos ushr 8)
    }

    /** Computes `GenUnitDefinitionFinalPosition(def, &x, &y, FALSE)` as `x or (y shl 8)`. */
    private fun finalPositionOf(def: UnitDef): Int {
        var x = def.x
        var y = def.y
        if (def.redaCount != 0) {
            if (def.sumFlag) {
                throw UnsupportedOperationException(
                    "GenUnitDefinitionFinalPosition: sumFlag (AdjustNewUnitPosition) not ported",
                )
            }
            val reda = lastReda(def)
            x = reda and 0x3F
            y = (reda shr 6) and 0x3F
        }
        return (x and 0xFF) or ((y and 0xFF) shl 8)
    }

    /**
     * Transcribed from src/cp_utility.c: CharStoreAI (not verified: every traced definition has
     * zero AI bytes, so a skipped or wrong store survives)
     *
     * Copies the definition's AI bytes into `ai1`, `ai2` and `ai_config` of the unit at [o].
     */
    internal fun charStoreAI(o: Int, def: UnitDef) {
        val b = table.bytes
        put8(b, o + OFF_AI1, def.ai[0])
        put8(b, o + OFF_AI2, def.ai[1])
        var config = u8(b, o + OFF_AI_CONFIG) or (u8(b, o + OFF_AI_CONFIG + 1) shl 8)
        config = config and AI_HEAL_THRESHOLD_MASK.inv()
        config = config or def.ai[2]
        config = config or (def.ai[3] shl 8)
        put16(b, o + OFF_AI_CONFIG, config)
    }

    /**
     * Ported from src/bmunit.c: UnitLoadStatsFromChracter
     *
     * Sets the stats (character base plus class base; luck from the character only), a zero con
     * bonus, the weapon ranks (class ranks, overridden by non-zero character ranks) and the exp
     * (0 for a blue unit below the level cap, else disabled) of the unit at [o] from its
     * character and class (already stored in the unit).
     */
    internal fun unitLoadStatsFromChracter(o: Int) {
        val b = table.bytes
        val ch = u32(b, o + OFF_CHARACTER)
        val cl = u32(b, o + OFF_CLASS)
        put8(b, o + OFF_MAX_HP, rom.s8(ch + 0x0C) + rom.s8(cl + 0x0B))
        put8(b, o + 0x14, rom.s8(ch + 0x0D) + rom.s8(cl + 0x0C))
        put8(b, o + 0x15, rom.s8(ch + 0x0E) + rom.s8(cl + 0x0D))
        put8(b, o + 0x16, rom.s8(ch + 0x0F) + rom.s8(cl + 0x0E))
        put8(b, o + 0x17, rom.s8(ch + 0x10) + rom.s8(cl + 0x0F))
        put8(b, o + 0x18, rom.s8(ch + 0x11) + rom.s8(cl + 0x10))
        put8(b, o + 0x19, rom.s8(ch + 0x12))
        put8(b, o + OFF_CON_BONUS, 0)
        for (i in 0 until 8) {
            put8(b, o + OFF_RANKS + i, rom.u8(cl + 0x2C + i))
            val charRank = rom.u8(ch + 0x14 + i)
            if (charRank != 0) put8(b, o + OFF_RANKS + i, charRank)
        }
        val blue = (s8(b, o + OFF_INDEX) and 0xC0) == FACTION_BLUE
        put8(b, o + OFF_EXP, if (blue && s8(b, o + OFF_LEVEL) != UNIT_LEVEL_MAX) 0 else 0xFF)
    }

    /**
     * Transcribed from src/bmtrick.c: UnitHideIfUnderRoof (not verified: no test checks it against
     *   a trace yet)
     *
     * Marks the unit at [o] hidden and under a roof where [terrainAt] (`gBmMapTerrain[y][x]`) is
     * `TERRAIN_ROOF` at its position.
     */
    internal fun unitHideIfUnderRoof(o: Int, terrainAt: (x: Int, y: Int) -> Int) {
        val b = table.bytes
        if (terrainAt(s8(b, o + OFF_X), s8(b, o + OFF_Y)) == TERRAIN_ROOF) {
            put32(b, o + OFF_STATE, u32(b, o + OFF_STATE) or US_HIDDEN or US_UNDER_A_ROOF)
        }
    }

    /**
     * Transcribed from src/bmunit.c: FixROMUnitStructPtr (not verified: no traced unit has
     * `CA_BIT_23`, so a broken repoint survives)
     *
     * Where the combined character and class attributes have `CA_BIT_23`, repoints the unit at
     * [o] to the character data one entry before the one its `number` names.
     */
    internal fun fixROMUnitStructPtr(o: Int) {
        val b = table.bytes
        val ch = u32(b, o + OFF_CHARACTER)
        val attributes = rom.u32(ch + 0x28) or rom.u32(u32(b, o + OFF_CLASS) + 0x28)
        if ((attributes and CA_BIT_23) != 0) {
            put32(b, o + OFF_CHARACTER, characterData(rom.u8(ch + 4) - 1))
        }
    }

    /**
     * Ported from src/bmunit.c: UnitLoadSupports
     *
     * Ported from src/bmreliance.c: GetUnitSupporterCount, GetUnitSupporterInitialExp (inlined:
     * `pSupportData->supportCount` and `->supportExpBase[i]`, no support data meaning none).
     *
     * Fills `supports[]` of the unit at [o] with the initial support exp of its character.
     */
    internal fun unitLoadSupports(o: Int) {
        val b = table.bytes
        val support = rom.u32(u32(b, o + OFF_CHARACTER) + 0x2C)
        if (support == 0) return
        val count = rom.u8(support + 0x15)
        for (i in 0 until count) {
            put8(b, o + OFF_SUPPORTS + i, rom.u8(support + 0x07 + i))
        }
    }

    /**
     * Transcribed from src/bmunit.c: UnitCheckStatCaps (not verified: no test checks it against a
     *   trace yet)
     *
     * Clamps the unit at [o]: max HP to 60 (120 for a red unit), pow/skl/spd/def/res to the class
     * maxima, luck to 30, and the con and mov bonuses so that con and mov stay within the class
     * maximum con and 15 (`UNIT_*_MAX` in include/bmunit.h).
     */
    internal fun unitCheckStatCaps(o: Int) {
        val b = table.bytes
        val ch = u32(b, o + OFF_CHARACTER)
        val cl = u32(b, o + OFF_CLASS)
        val red = (s8(b, o + OFF_INDEX) and 0xC0) == FACTION_RED
        fun cap(off: Int, max: Int) {
            if (s8(b, o + off) > max) put8(b, o + off, max)
        }
        cap(OFF_MAX_HP, if (red) 120 else 60)
        cap(0x14, rom.s8(cl + 0x14))
        cap(0x15, rom.s8(cl + 0x15))
        cap(0x16, rom.s8(cl + 0x16))
        cap(0x17, rom.s8(cl + 0x17))
        cap(0x18, rom.s8(cl + 0x18))
        cap(0x19, 30)
        cap(OFF_CON_BONUS, rom.s8(cl + 0x19) - (rom.s8(cl + 0x11) + rom.s8(ch + 0x13)))
        cap(OFF_MOV_BONUS, 15 - rom.s8(cl + 0x12))
    }

    /** `UNIT_IS_GORGON_EGG`: the unit at [o] is of a gorgon egg class (0x62 or 0x34). */
    internal fun isGorgonEgg(o: Int): Boolean {
        val number = rom.u8(u32(table.bytes, o + OFF_CLASS) + 4)
        return number == CLASS_GORGONEGG || number == CLASS_GORGONEGG2
    }

    /** The signed byte at ROM address [at]. */
    private fun RomView.s8(at: Int): Int = u8(at).toByte().toInt()

    /**
     * Ported from src/bmunit.c: GetCharacterData
     *
     * ROM address of `gCharacterData[charId - 1]`, or 0 (NULL) where [charId] < 1.
     */
    internal fun characterData(charId: Int): Int = characterDataAt(charId)

    /**
     * Ported from src/bmunit.c: GetClassData
     *
     * ROM address of `gClassData[classId - 1]`, or 0 (NULL) where [classId] < 1.
     */
    internal fun classData(classId: Int): Int = classDataAt(classId)

    /**
     * A `struct UnitDefinition` (20 bytes), decoded from ROM or copied with changes.
     *
     * @property charIndex character id (`gCharacterData` index plus one).
     * @property classIndex class id, or 0 to use the character's default class.
     * @property leaderCharIndex character id stored as the leader of an autoleveled non-player
     *     unit.
     * @property autolevel whether the unit is levelled to [level] from its bases.
     * @property allegiance 0 blue, 1 green, 2 red.
     * @property level starting level.
     * @property x `xPosition`, the starting tile column.
     * @property y `yPosition`, the starting tile row.
     * @property genMonster whether class, level and items are generated (random monster).
     * @property itemDrop whether the unit drops its last item when defeated.
     * @property sumFlag whether the unit is placed on a random free tile next to the target
     *     (summons).
     * @property redaCount number of REDA move entries (0 for none).
     * @property redas ROM address of the REDA list (0 for none).
     * @property items `items[4]`, item ids with 0 meaning end of list.
     * @property ai `ai[4]`: the two AI script ids, then the low and high byte of the AI config.
     */
    public data class UnitDef(
        val charIndex: Int,
        val classIndex: Int,
        val leaderCharIndex: Int,
        val autolevel: Boolean,
        val allegiance: Int,
        val level: Int,
        val x: Int,
        val y: Int,
        val genMonster: Boolean,
        val itemDrop: Boolean,
        val sumFlag: Boolean,
        val redaCount: Int,
        val redas: Int,
        val items: IntArray,
        val ai: IntArray,
    ) {
        /** Decodes the definition at [address] of [rom]. */
        public constructor(rom: RomView, address: Int) : this(
            charIndex = rom.u8(address),
            classIndex = rom.u8(address + 1),
            leaderCharIndex = rom.u8(address + 2),
            autolevel = (rom.u8(address + 3) and 1) != 0,
            allegiance = (rom.u8(address + 3) shr 1) and 3,
            level = rom.u8(address + 3) shr 3,
            x = rom.u16(address + 4) and 0x3F,
            y = (rom.u16(address + 4) shr 6) and 0x3F,
            genMonster = (rom.u16(address + 4) and (1 shl 12)) != 0,
            itemDrop = (rom.u16(address + 4) and (1 shl 13)) != 0,
            sumFlag = (rom.u16(address + 4) and (1 shl 14)) != 0,
            redaCount = rom.u8(address + 7),
            redas = rom.u32(address + 8),
            items = IntArray(4) { rom.u8(address + 12 + it) },
            ai = IntArray(4) { rom.u8(address + 16 + it) },
        )
    }

    internal companion object {
        /** [characterData] without a loader instance (the save reader needs it too). */
        fun characterDataAt(charId: Int): Int =
            if (charId < 1) 0 else CHARACTER_DATA + (charId - 1) * CHARACTER_DATA_SIZE

        /** [classData] without a loader instance. */
        fun classDataAt(classId: Int): Int =
            if (classId < 1) 0 else CLASS_DATA + (classId - 1) * CLASS_DATA_SIZE

        const val MAP_MOVEMENT_MAX = 120
        const val WEATHER_RAIN = 4
        const val WEATHER_SNOW = 1
        const val WEATHER_SNOWSTORM = 2
        const val MAP_MOVEMENT_EXTENDED = 124
        const val CHARACTER_DATA = 0x08803D64
        const val CHARACTER_DATA_SIZE = 0x34
        const val CLASS_DATA = 0x08807164
        const val CLASS_DATA_SIZE = 0x54

        const val FACTION_BLUE = 0x00
        const val FACTION_GREEN = 0x40
        const val FACTION_RED = 0x80
        const val UNIT_LEVEL_MAX = 20
        const val TERRAIN_ROOF = 0x22
        const val US_HIDDEN = 1 shl 0
        const val US_UNSELECTABLE = 1 shl 1
        const val US_DEAD = 1 shl 2
        const val US_RESCUING = 1 shl 4
        const val US_IN_BALLISTA = 1 shl 11
        const val US_BIT22 = 1 shl 22
        const val US_UNDER_A_ROOF = 1 shl 7
        const val US_DROP_ITEM = 1 shl 12
        const val CA_BIT_23 = 1 shl 23
        const val CA_LOCK_1 = 1 shl 16
        const val CA_LOCK_2 = 1 shl 17
        const val CA_LOCK_3 = 1 shl 18
        const val CA_LOCK_4 = 1 shl 28
        const val CA_LOCK_5 = 1 shl 29
        const val CA_LOCK_6 = 1 shl 30
        const val CA_LOCK_7 = 1 shl 31
        const val UNIT_STATUS_SLEEP = 2
        const val UNIT_STATUS_SILENCED = 3
        const val UNIT_STATUS_BERSERK = 4
        const val CA_PROMOTED = 1 shl 8
        const val CA_BOSS = 1 shl 15
        const val CA_MAXLEVEL10 = 1 shl 19
        const val US_GROWTH_BOOST = 1 shl 13
        const val UNIT_EXP_DISABLED = 0xFF
        const val UNIT_ITEM_COUNT = 5
        const val CLASS_GORGONEGG = 0x62
        const val CLASS_GORGONEGG2 = 0x34
        const val AI_HEAL_THRESHOLD_MASK = 0x7

        const val OFF_CHARACTER = 0x00
        const val OFF_CLASS = 0x04
        const val OFF_LEVEL = 0x08
        const val OFF_EXP = 0x09
        const val OFF_INDEX = 0x0B
        const val OFF_STATE = 0x0C
        const val OFF_X = 0x10
        const val OFF_Y = 0x11
        const val OFF_MAX_HP = 0x12
        const val OFF_CUR_HP = 0x13
        const val OFF_ITEMS = 0x1E
        const val OFF_STATUS = 0x30
        const val OFF_RESCUE = 0x1B
        const val OFF_CON_BONUS = 0x1A
        const val OFF_MOV_BONUS = 0x1D
        const val OFF_RANKS = 0x28
        const val OFF_SUPPORTS = 0x32
        const val OFF_AI_CONFIG = 0x40
        const val OFF_AI1 = 0x42
        const val OFF_AI2 = 0x44
    }
}
