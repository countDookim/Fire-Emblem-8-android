package fe8.game.event

import fe8.game.bm.UnitLoader
import fe8.game.bm.UnitTable
import fe8.game.event.EventConst.EVC_ADVANCE_CONTINUE
import fe8.game.event.EventConst.EVC_ADVANCE_YIELD
import fe8.game.event.EventConst.EVC_ERROR
import fe8.game.event.EventConst.EVC_STOP_YIELD
import fe8.game.event.EventConst.EV_STATE_SKIPPING

/**
 * Game state outside the unit arrays that [EventUnitState] reaches. The defaults are "nothing":
 * no active unit, an empty map, no running death fade, and no-op effects.
 */
public interface EventUnitStateHooks {
    /** `gActiveUnit` as a unit id (as taken by [UnitTable.unitOffset]), or 0 for NULL. */
    public fun activeUnit(): Int = 0

    /** `gBmMapUnit[y][x]`: the id of the unit standing on the tile, or 0. */
    public fun unitAt(x: Int, y: Int): Int = 0

    /**
     * `GetPlayerLeaderPid`. The default 1 is a stand-in until M6-I (the leader of the save is not
     * modelled here); a caller that needs the real leader overrides it.
     */
    public fun playerLeaderPid(): Int = 1

    /** `EndAllMus`: ends every running MU (map unit, the walking sprite). */
    public fun endAllMus() {}

    /**
     * `RefreshEntityBmMaps`, `RefreshUnitSprites` and `RenderBmMap`: redraws the map and the unit
     * sprites after a unit's state changed.
     */
    public fun refreshMapAndSprites() {}

    /**
     * `HideUnitSprite`, `StartMu`, `SetAutoMuDefaultFacing` and `MU_StartDeathFade` for unit
     * [unitId] (the part of the kill that is not unit state).
     */
    public fun startUnitDeathFade(unitId: Int) {}

    /** `Proc_Find(ProcScr_MuDeathFade) != 0`: a unit's death fade is still running. */
    public fun muDeathFadeExists(): Boolean = false

    /**
     * `GetUnitLuck(unit)`: luck with the item bonuses. The default is the raw luck byte of the
     * unit record (`+0x19`; no bonus items), which [fe8.game.event.EventUnitState] cannot reach
     * the item data for.
     */
    public fun unitLuck(unitId: Int): Int? = null

    /** `ClearActiveUnit(unit)` (`src/playerphase.c`) for unit id [unitId]. */
    public fun clearActiveUnit(unitId: Int) {}

    /** Sets `gActiveUnit` to unit id [unitId]. */
    public fun setActiveUnit(unitId: Int) {}

    /** `PlaySoundEffect(song)`: plays a UI/map sound effect. */
    public fun playSoundEffect(song: Int) {}

    /** `HideMoveRangeGraphics()`: closes any active move/attack range squares. */
    public fun hideMoveRangeGraphics() {}

    /** `DisplayUnitEffectRange(unit)`: shows the move/attack range squares for [unitId]. */
    public fun displayUnitEffectRange(unitId: Int) {}
}

/**
 * The unit query and state commands of `src/eventscr.c`: `Event2E_CheckAt` (`EV_CMD_GET_PID` 0x2E,
 * active/tile character id), `Event33_CheckUnitVarious` (`EV_CMD_CHECKSTATE` 0x33),
 * `Event34_MessWithUnitState` (`EV_CMD_CHANGESTATE` 0x34) and `Event38_ChangeActiveUnit`
 * (`EV_CMD_SET_ACTIVE` 0x38) on the unit arrays of [table].
 *
 * @param state the event slots.
 * @param memory script words (the command arguments).
 * @param table the unit arrays the command reads or changes.
 * @param loader the unit loader (`UnitChangeFaction`, `ClearUnit`, `GetUnitMaxHp`).
 * @param hooks the game state around the unit arrays.
 */
public class EventUnitState(
    private val state: EventState,
    private val memory: ScriptMemory,
    private val table: UnitTable,
    private val loader: UnitLoader,
    private val hooks: EventUnitStateHooks,
) {
    /** `gLoadedUnitBuffer` saved by `EVSUBCMD_SHOW_ATTACK_RANGE` and restored on hide. */
    private var loadedUnitBuffer: Int = 0

    /** Registers 0x2E, 0x31, 0x33, 0x34 and 0x38 on [engine]. */
    public fun registerOn(engine: EventEngine) {
        engine.register(0x2E, event2eCheckAt)
        engine.register(0x31, event31DisplayEffectRange)
        engine.register(0x33, event33CheckUnitVarious)
        engine.register(0x34, event34MessWithUnitState)
        engine.register(0x38, event38ChangeActiveUnit)
    }

    /**
     * Gets the character id (`pCharacterData->number`) of the unit at `(x, y)` (sub 0, `CHECK_AT`)
     * or the active unit (sub 1, `CHECK_ACTIVE`), storing it (or 0 if none) in slot C.
     *
     * Partially ported from src/eventscr.c: Event2E_CheckAt
     *
     * Verified: sub 1 (`CHECK_ACTIVE`) with `CHARACTER_EIRIKA` (PID 1) in `Tutorial0` /
     * `EventScr_Tutorial_Exec0` at `f18542` of `ram_trace_newgame_easy`
     * (`EasyTutorialCommandsDifferentialTest`), and with `CHARACTER_SETH` (PID 2) leading to the
     * `BNE` wrong-unit fail branch at `f18597` and `f22222` of `ram_trace_easy_wrong_unit_select`
     * (`EasyTutorialWrongUnitSelectDifferentialTest`). Sub 0 (`CHECK_AT`) and `activeUnit == 0`
     * remain unverified (no capture test runs them).
     */
    public val event2eCheckAt: EventHandler = EventHandler { proc ->
        val cur = proc.pEventCurrent
        val arg = memory.u16(cur + 2)
        val unit = when (memory.u16(cur) and 0xF) {
            SUB_CHECK_AT -> hooks.unitAt(arg and 0xFF, (arg ushr 8) and 0xFF)
            SUB_CHECK_ACTIVE -> hooks.activeUnit()
            else -> 0
        }
        state.slots[0xC] = if (unit != 0 && table.isValid(unit)) table.charId(unit) else 0
        EVC_ADVANCE_CONTINUE
    }

    /**
     * Shows or hides the active unit's movement/attack range squares (`EVSUBCMD_SHOW_ATTACK_RANGE`
     * 0 / `EVSUBCMD_HIDE_ATTACK_RANGE` 1).
     *
     * Transcribed from src/eventscr.c: Event31_DisplayEffectRange (not verified: subcommand 1
     * and standalone `Event31_DisplayEffectRange` differential checks are not isolated from
     * `Tutorial0`/`Tutorial4`/`TutorialA`)
     */
    public val event31DisplayEffectRange: EventHandler = EventHandler { proc ->
        if (proc.evStateBits and EV_STATE_SKIPPING != 0) {
            return@EventHandler EVC_ADVANCE_CONTINUE
        }
        val cur = proc.pEventCurrent
        when (memory.u16(cur) and 0xF) {
            SUB_SHOW_ATTACK_RANGE -> {
                val unit = getUnitStructFromEventParameter(memory.u16(cur + 2).toShort().toInt())
                if (unit < 0) return@EventHandler EVC_ERROR
                hooks.playSoundEffect(SONG_68)
                loadedUnitBuffer = hooks.activeUnit()
                hooks.setActiveUnit(unit)
                hooks.hideMoveRangeGraphics()
                hooks.displayUnitEffectRange(unit)
            }
            SUB_HIDE_ATTACK_RANGE -> {
                hooks.hideMoveRangeGraphics()
                if (loadedUnitBuffer != 0) {
                    hooks.setActiveUnit(loadedUnitBuffer)
                    loadedUnitBuffer = 0
                }
            }
        }
        EVC_ADVANCE_YIELD
    }

    /**
     * Partially ported from src/eventscr.c: Event33_CheckUnitVarious
     *
     * The unit checks (`CHECK_EXISTS`, `_STATUS`, `_ALIVE`, `_DEPLOYED`, `_ACTIVEID`,
     * `_ALLEGIANCE`, `_COORDS`, `_CLASS`, `_LUCK`): store a fact about the unit named by the event
     * character parameter in slot C; a missing unit is an error except for EXISTS and ALIVE.
     * Verified by `Chapter1OpeningWireTest` (PC-6): `CHECK_ALIVE` of the unit in slot 2 at the end
     * of the Chapter 1 opening (`EventScr_MoveUnitS2ToLeader`: the branch it takes, and so the
     * units, equal `f25510` of PC-cap1). Transcribed (not verified: no capture window runs
     * them): the other subcodes.
     */
    public val event33CheckUnitVarious: EventHandler = EventHandler { proc ->
        val cur = proc.pEventCurrent
        val unit = getUnitStructFromEventParameter(memory.u16(cur + 2).toShort().toInt())
        val missing = unit < 0
        when (memory.u16(cur) and 0xF) {
            CHECK_EXISTS -> state.slots[0xC] = if (missing) 0 else 1
            CHECK_STATUS -> {
                if (missing) return@EventHandler EVC_ERROR
                state.slots[0xC] = table.characterByte(unit, CHAR_VISIT_GROUP)
            }
            CHECK_ALIVE -> state.slots[0xC] =
                if (missing || (table.state(unit) and US_DEAD) != 0) 0 else 1
            CHECK_DEPLOYED -> {
                if (missing) return@EventHandler EVC_ERROR
                val notDeployed = (table.state(unit) and US_NOT_DEPLOYED) != 0
                state.slots[0xC] = if (notDeployed || table.xPos(unit) < 0) 0 else 1
            }
            CHECK_ACTIVEID -> {
                if (missing) return@EventHandler EVC_ERROR
                val active = hooks.activeUnit()
                val pid = memory.u16(cur + 2).toShort().toInt()
                state.slots[0xC] = if (active != 0 && table.charId(active) == pid) 1 else 0
            }
            CHECK_ALLEGIANCE -> {
                if (missing) return@EventHandler EVC_ERROR
                state.slots[0xC] = when (table.index(unit) and 0xC0) {
                    0x00 -> 0
                    0x80 -> 2
                    else -> 1
                }
            }
            CHECK_COORDS -> {
                if (missing) return@EventHandler EVC_ERROR
                state.slots[0xC] =
                    (table.xPos(unit) and 0xFFFF) or ((table.yPos(unit) and 0xFFFF) shl 16)
            }
            CHECK_CLASS -> {
                if (missing) return@EventHandler EVC_ERROR
                state.slots[0xC] = table.classId(unit)
            }
            CHECK_LUCK -> {
                if (missing) return@EventHandler EVC_ERROR
                state.slots[0xC] = hooks.unitLuck(unit)
                    ?: table.bytes[table.unitOffset(unit) + OFF_LUCK].toInt()
            }
        }
        EVC_ADVANCE_CONTINUE
    }

    /**
     * Partially ported from src/eventscr.c: Event34_MessWithUnitState
     *
     * Verified: KILL and DISA_IF by Chapter1ScriptCoreDifferentialTest on PC-cap1 (`f15526`:
     * unit at the tile of slot B hidden; `f15558`: unit cleared once the death fade is gone) and
     * DISA with no unit at the tile (`f13103`: continues, unit arrays unchanged). Every other
     * subcode is Transcribed (not verified: no PC-cap1 window runs it). The death fade itself
     * (`MU_StartDeathFade`, `PalFade`) is [EventUnitStateHooks], not compared there;
     * `Chapter1MoveUnitKillDifferentialTest` runs it per frame `f15526..15558` with the real
     * `StartMu`,
     * `MU_StartDeathFade` and `StartMuHitFlash` (only the palette, blend and sound hooks are
     * stand-ins). That the KILL yield (rather than continue) matters is not verified: the next
     * command is DISA_IF, which parks at the same cursor either way.
     *
     * The subcodes: REMU (hide and make unavailable), REVEAL (undo REMU), CUSA/CUSN/CUSE (move
     * the unit to the player, ally or enemy faction), SET_HP (HP from slot 1, dead at 0),
     * SET_ENDTURN (unselectable, as after ending its turn), 0x7 (`EVSUBCMD_3427`: has moved),
     * SET_STATE (deploy or undeploy from slot 1), 0x9 (`EVSUBCMD_3529`: no unit change, only the
     * map and sprite refresh), CLEA (hide all player units and drop cutscene-loaded ones), CLEN
     * and CLEE (remove every ally / enemy unit), KILL (hide and play the death fade), DISA_IF
     * (DISA once no death fade runs) and DISA (remove the unit at once). With the unit missing
     * (id < 0) KILL, DISA_IF and DISA continue, CLEA/CLEN/CLEE do not need a unit and every
     * other subcode is an error. `UnitChangeFaction` is partial in [UnitLoader] (`gActiveUnit` is
     * not updated), the MU parts of KILL are [EventUnitStateHooks].
     *
     * EventVmDifferentialTest also compares the unit arrays for subcodes 5 (SET_HP), 10 (CLEA)
     * and 15 (DISA) in 8 windows of `ram_trace_prologue`; it is not a credit for those subcodes
     * (see its comments). For CLEA only the unit state words are
     * compared with `US_HIDDEN` masked out, which hides its main effect (hiding the units), so
     * its hide / clear-bits loop is unverified.
     */
    public val event34MessWithUnitState: EventHandler = EventHandler { proc ->
        val cur = proc.pEventCurrent
        val subcmd = memory.u16(cur) and 0xF
        val unit = getUnitStructFromEventParameter(memory.u16(cur + 2).toShort().toInt())
        val missing = unit < 0
        when (subcmd) {
            SUB_CLEA, SUB_CLEN, SUB_CLEE -> {}
            SUB_KILL, SUB_DISA_IF, SUB_DISA -> if (missing) return@EventHandler EVC_ADVANCE_CONTINUE
            else -> if (missing) return@EventHandler EVC_ERROR
        }
        when (subcmd) {
            SUB_REMU -> setBits(unit, US_HIDDEN or US_BIT16 or US_BIT26)
            SUB_REVEAL -> clearBits(unit, US_HIDDEN or US_BIT16 or US_BIT26)
            SUB_CUSA, SUB_CUSN, SUB_CUSE -> loader.unitChangeFaction(unit, FACTIONS[subcmd - 2])
            SUB_SET_HP -> setUnitHp(unit, state.slots[1])
            SUB_SET_ENDTURN -> setBits(unit, US_UNSELECTABLE)
            SUB_HAS_MOVED -> setBits(unit, US_HAS_MOVED)
            SUB_SET_STATE -> setDeployed(unit, state.slots[1])
            SUB_CLEA -> hideAllAllies()
            SUB_CLEN -> clearFaction(0x41, 0x80)
            SUB_CLEE -> clearFaction(0x81, 0xC0)
            SUB_KILL -> {
                if ((proc.evStateBits and EV_STATE_SKIPPING) == 0) {
                    setBits(unit, US_HIDDEN)
                    hooks.startUnitDeathFade(unit)
                    return@EventHandler EVC_ADVANCE_YIELD
                }
                return@EventHandler EVC_ADVANCE_CONTINUE
            }
            SUB_DISA_IF, SUB_DISA -> {
                if (subcmd == SUB_DISA_IF && hooks.muDeathFadeExists()) {
                    return@EventHandler EVC_STOP_YIELD
                }
                loader.clearUnit(table.unitOffset(unit))
            }
        }
        hooks.refreshMapAndSprites()
        EVC_ADVANCE_CONTINUE
    }

    /**
     * Ported from src/eventscr.c: Event38_ChangeActiveUnit
     *
     * Resolves the event character parameter to a unit id, returning `EVC_ERROR` when missing, or
     * calling [EventUnitStateHooks.clearActiveUnit] and [EventUnitStateHooks.setActiveUnit] before
     * continuing.
     *
     * Verified at `f18605`, `f22230`, and `f26565` of `ram_trace_easy_wrong_unit_select` and live
     * `Fe8Boot` wiring (`EasyTutorialWrongUnitSelectDifferentialTest`); the missing-unit
     * `EVC_ERROR` branch is unit-tested only (not reached by the capture).
     */
    public val event38ChangeActiveUnit: EventHandler = EventHandler { proc ->
        val cur = proc.pEventCurrent
        val unit = getUnitStructFromEventParameter(memory.u16(cur + 2).toShort().toInt())
        if (unit < 0) return@EventHandler EVC_ERROR
        hooks.clearActiveUnit(unit)
        hooks.setActiveUnit(unit)
        EVC_ADVANCE_CONTINUE
    }

    /**
     * Ported from src/eventscr_utils.c: GetUnitStructFromEventParameter
     *
     * The id of the unit that event character parameter [pid] names (the leader for 0, the
     * active unit for -1, the unit at the tile in slot 0xB for -2, the character of slot 2 for
     * -3), or -1 for NULL.
     *
     * Differences from C: for -2 the result is -1 when `table.unitOffset(id) < 0`, whereas C
     * `GetUnit` accepts any non-zero map id. Pid 0 uses the stand-in (M6-I)
     * [EventUnitStateHooks.playerLeaderPid]. Verification: `pid > 0` (`MoveUnitDifferentialTest`)
     * and `-3` (`CHAR_EVT_SLOT2`, `ram_trace_easy_wrong_unit_select` in
     * `EasyTutorialWrongUnitSelectDifferentialTest`) are verified; `-2`, `-1`, `0`, and `< -3`
     * remain unverified by captures.
     */
    public fun getUnitStructFromEventParameter(pid: Int): Int {
        if (pid < -3) return -1
        var charId = pid
        when (pid) {
            -3 -> charId = state.slots[2] and 0xFFFF
            -2 -> {
                val slot = state.slots[0xB]
                val id = hooks.unitAt(slot and 0xFFFF, slot ushr 16)
                return if (id != 0 && table.unitOffset(id) >= 0) id else -1
            }
            -1 -> return hooks.activeUnit().let { if (it != 0) it else -1 }
            0 -> charId = hooks.playerLeaderPid()
        }
        return table.getUnitFromCharId(charId)
    }

    /** Sets [bits] in the state word of unit [id]. */
    private fun setBits(id: Int, bits: Int) = table.setState(id, table.state(id) or bits)

    /** Clears [bits] in the state word of unit [id]. */
    private fun clearBits(id: Int, bits: Int) = table.setState(id, table.state(id) and bits.inv())

    /**
     * `SetUnitHp` (current HP set to [value] and capped at the unit's maximum HP) plus the dead
     * flag of subcode SET_HP when [value] is 0.
     */
    private fun setUnitHp(id: Int, value: Int) {
        val o = table.unitOffset(id)
        var hp = value.toByte().toInt()
        val max = loader.getUnitMaxHp(o)
        if (hp > max) hp = max
        table.bytes[o + OFF_CUR_HP] = hp.toByte()
        if (value == 0) setBits(id, US_DEAD)
    }

    /** SET_STATE: 1 deploys the unit, 0 undeploys it, -1 restores it from `US_BIT21`. */
    private fun setDeployed(id: Int, value: Int) {
        when (value) {
            1 -> clearBits(id, US_NOT_DEPLOYED)
            0 -> setBits(id, US_NOT_DEPLOYED)
            -1 -> if ((table.state(id) and US_BIT21) != 0) {
                setBits(id, US_NOT_DEPLOYED)
            } else {
                clearBits(id, US_NOT_DEPLOYED)
            }
        }
    }

    /** The decomp's `UNIT_IS_VALID`: whether [id] names a unit that exists and is in use. */
    private fun valid(id: Int): Boolean = table.unitOffset(id) >= 0 && table.isValid(id)

    /**
     * The CLEA loop plus `ClearCutsceneUnits`: hides every valid player unit and makes it
     * selectable and free of rescue state, then drops the units that were loaded for a cutscene.
     */
    private fun hideAllAllies() {
        hooks.endAllMus()
        for (id in 1 until 0x40) {
            if (!valid(id)) continue
            setBits(id, US_HIDDEN)
            clearBits(id, US_UNSELECTABLE or US_RESCUING or US_RESCUED)
        }
        clearCutsceneUnits()
    }

    /**
     * Ported from src/bmunit.c: ClearCutsceneUnits
     *
     * Clears the player units with `US_BIT22` that are alive; the dead ones lose the bit. The
     * unit load (`LoadUnit_800F704`) sets `US_BIT22` on a player unit it newly creates, or finds
     * dead, when the load parameter is 2 (summon), and clears it otherwise.
     * Verification: partial. A break of the `US_DEAD` branch (always clearing the unit) survives
     * the differential test, so that branch is not checked against the game.
     */
    private fun clearCutsceneUnits() {
        for (id in 1 until 0x40) {
            if (!valid(id)) continue
            val s = table.state(id)
            if ((s and US_BIT22) == 0) continue
            if ((s and US_DEAD) != 0) {
                clearBits(id, US_BIT22)
            } else {
                loader.clearUnit(table.unitOffset(id))
            }
        }
    }

    /**
     * The CLEN / CLEE loops: clears every valid unit with id in [first] until [end] (the ally
     * ids 0x41..0x7F and the enemy ids 0x81..0xBF).
     */
    private fun clearFaction(first: Int, end: Int) {
        hooks.endAllMus()
        for (id in first until end) {
            if (valid(id)) loader.clearUnit(table.unitOffset(id))
        }
    }

    private companion object {
        // Sub-commands of Event2E (`EVSUBCMD_CHECK_AT`, `EVSUBCMD_CHECK_ACTIVE`).
        const val SUB_CHECK_AT = 0
        const val SUB_CHECK_ACTIVE = 1

        // Sub-commands of Event31 (`EVSUBCMD_SHOW_ATTACK_RANGE`, `EVSUBCMD_HIDE_ATTACK_RANGE`).
        const val SUB_SHOW_ATTACK_RANGE = 0
        const val SUB_HIDE_ATTACK_RANGE = 1
        const val SONG_68 = 0x68

        // Sub-commands of Event33 (`EVSUBCMD_CHECK_*`).
        const val CHECK_EXISTS = 0
        const val CHECK_STATUS = 1
        const val CHECK_ALIVE = 2
        const val CHECK_DEPLOYED = 3
        const val CHECK_ACTIVEID = 4
        const val CHECK_ALLEGIANCE = 5
        const val CHECK_COORDS = 6
        const val CHECK_CLASS = 7
        const val CHECK_LUCK = 8

        /** `visit_group` of `CharacterData`. */
        const val CHAR_VISIT_GROUP = 0x30

        /** `lck` of `struct Unit`. */
        const val OFF_LUCK = 0x19

        // Sub-command nibbles of the command word (`EVSUBCMD_*`).
        const val SUB_REMU = 0x0
        const val SUB_REVEAL = 0x1
        const val SUB_CUSA = 0x2
        const val SUB_CUSN = 0x3
        const val SUB_CUSE = 0x4
        const val SUB_SET_HP = 0x5
        const val SUB_SET_ENDTURN = 0x6
        const val SUB_HAS_MOVED = 0x7
        const val SUB_SET_STATE = 0x8
        const val SUB_CLEA = 0xA
        const val SUB_CLEN = 0xB
        const val SUB_CLEE = 0xC
        const val SUB_KILL = 0xD
        const val SUB_DISA_IF = 0xE
        const val SUB_DISA = 0xF

        /** `allegianceLookup`: blue, green, red. */
        val FACTIONS = intArrayOf(0x00, 0x40, 0x80)

        /** Offset of the current HP byte in a unit record. */
        const val OFF_CUR_HP = 0x13

        // Unit state bits (`US_*` in bmunit.h); the decomp names the numbered ones by bit only.
        // US_BIT16 is part of `US_UNAVAILABLE`; US_BIT21 and US_BIT26 have no documented meaning.
        const val US_HIDDEN = 1 shl 0
        const val US_UNSELECTABLE = 1 shl 1
        const val US_DEAD = 1 shl 2
        const val US_NOT_DEPLOYED = 1 shl 3
        const val US_RESCUING = 1 shl 4
        const val US_RESCUED = 1 shl 5
        const val US_HAS_MOVED = 1 shl 6
        const val US_BIT16 = 1 shl 16
        const val US_BIT21 = 1 shl 21
        const val US_BIT22 = 1 shl 22
        const val US_BIT26 = 1 shl 26
    }
}
