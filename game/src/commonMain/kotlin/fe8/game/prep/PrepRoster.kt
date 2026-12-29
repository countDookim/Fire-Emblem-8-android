package fe8.game.prep

/**
 * Minimal unit-table access surface used by Battle Preparations roster management.
 * Keeps `PrepRoster` zero-allocation and decoupled from raw EWRAM layout.
 */
public interface PrepUnitAccess {
    /** Returns `true` if `unitId` (1..63) refers to a valid unit (`UNIT_IS_VALID`). */
    public fun isValid(unitId: Int): Boolean

    /** Returns `unit->state` bitfield for `unitId`. */
    public fun state(unitId: Int): Int

    /** Sets `unit->state` bitfield for `unitId`. */
    public fun setState(unitId: Int, value: Int)

    /** Returns `UNIT_CHAR_ID(unit)` for `unitId`. */
    public fun charId(unitId: Int): Int

    /** Returns `UNIT_CATTRIBUTES(unit)` for `unitId`. */
    public fun attributes(unitId: Int): Int
}

/**
 * Mutable counter state corresponding to the `cur_counter` / `max_counter` / `unit_count`
 * fields of `struct ProcAtMenu` updated by [PrepRoster.prepAutoCapDeployUnits].
 */
public class PrepAutoCapState(
    /** Current count of deployed units (`proc->cur_counter`). */
    public var curCounter: Int = 0,
    /** Maximum deployable units allowed (`proc->max_counter`). */
    public var maxCounter: Int = 0,
    /** Total roster units inspected (`proc->unit_count`). */
    public var unitCount: Int = 0,
)

/**
 * Battle Preparations unit roster list and deployment cap logic.
 *
 * Mirrors `gPrepUnitList` (`0x020121CC`) and the roster functions in `src/prepscreen.c`.
 * Uses unit indices (`1..63`) instead of raw pointers (`0` denotes an empty slot).
 */
public class PrepRoster(
    /** Returns `true` when running inside Link Arena (`CheckInLinkArena`). */
    public val checkInLinkArena: () -> Boolean = { false },
    /** Returns `true` when the active chapter is a story battle map (`BATTLEMAP_KIND_STORY`). */
    public val isStoryBattleMap: () -> Boolean = { true },
    /** Returns `true` when [Int] character ID is force-deployed (`IsCharacterForceDeployed_`). */
    public val isForceDeployedChar: (Int) -> Boolean = { false },
    /** Returns `true` when the world map base menu flag (`gGMData.state.bits.state_0`) is set. */
    public val isWorldMapBaseMenu: () -> Boolean = { false },
    /** Reads the world map base menu character ID (`GetGMapBaseMenuPid`). */
    public val getGMapBaseMenuPid: () -> Int = { 0 },
    /** Writes the world map base menu character ID (`SetGMapBaseMenuPid`). */
    public val setGMapBaseMenuPid: (Int) -> Unit = {},
) {
    private val unitIds: IntArray = IntArray(MAX_PREP_UNITS)
    private var maxNum: Int = 0

    /**
     * Latest character ID selected on the preparations unit screen (`gPrepUnitList.latest_pid`).
     */
    public var latestPid: Int = 0

    /**
     * Partially ported from `src/prepscreen.c: PrepGetLatestCharId`
     * (unexercised: `gGMData.state.bits.state_0 != 0` arm).
     *
     * Returns `GetGMapBaseMenuPid()` when `gGMData.state.bits.state_0` is set, otherwise
     * `gPrepUnitList.latest_pid`.
     */
    public fun prepGetLatestCharId(): Int =
        if (isWorldMapBaseMenu()) getGMapBaseMenuPid() else latestPid

    /**
     * Partially ported from `src/prepscreen.c: PrepSetLatestCharId`
     * (unexercised: `gGMData.state.bits.state_0 != 0` arm).
     *
     * Sets `GetGMapBaseMenuPid()` target when `gGMData.state.bits.state_0` is set, otherwise
     * updates `gPrepUnitList.latest_pid`.
     */
    public fun prepSetLatestCharId(value: Int) {
        if (isWorldMapBaseMenu()) {
            setGMapBaseMenuPid(value)
        } else {
            latestPid = value
        }
    }

    /**
     * Transcribed from `src/prepscreen.c: PrepGetDeployedUnitAmt`
     * (not verified: only called in `src/uiconfig.c` and `src/prep_sallycursor.c`,
     * not in `ram_trace_prep_main_menu`).
     *
     * Counts deployed units in `gPrepUnitList` up to [maxDeployCount], setting `US_NOT_DEPLOYED`
     * on any excess deployed units. Returns the signed 8-bit deployed count.
     */
    public fun prepGetDeployedUnitAmt(units: PrepUnitAccess, maxDeployCount: Int): Int {
        var count = 0
        val amount = prepGetUnitAmount()
        for (i in 0 until amount) {
            val unitId = getUnitFromPrepList(i)
            val unitState = units.state(unitId)
            if ((unitState and US_NOT_DEPLOYED) != 0) continue
            if (count >= maxDeployCount) {
                units.setState(unitId, unitState or US_NOT_DEPLOYED)
            } else {
                count++
            }
        }
        return count.toByte().toInt()
    }

    /**
     * Ported from `src/prepscreen.c: GetUnitFromPrepList`.
     *
     * Returns the unit index stored at [index] in `gPrepUnitList.units`.
     */
    public fun getUnitFromPrepList(index: Int): Int = unitIds[index]

    /**
     * Ported from `src/prepscreen.c: RegisterPrepUnitList`.
     *
     * Writes [unitId] into `gPrepUnitList.units[index]`.
     */
    public fun registerPrepUnitList(index: Int, unitId: Int) {
        unitIds[index] = unitId
    }

    /**
     * Ported from `src/prepscreen.c: PrepGetUnitAmount`.
     *
     * Returns `gPrepUnitList.max_num`.
     */
    public fun prepGetUnitAmount(): Int = maxNum

    /**
     * Ported from `src/prepscreen.c: PrepSetUnitAmount`.
     *
     * Sets `gPrepUnitList.max_num` to [value].
     */
    public fun prepSetUnitAmount(value: Int) {
        maxNum = value
    }

    /**
     * Partially ported from `src/prepscreen.c: IsCharacterForceDeployed`
     * (unexercised: Link Arena and non-story battle map arms).
     *
     * Returns `false` in Link Arena or non-story battle maps; otherwise delegates to
     * `IsCharacterForceDeployed_(charId)`.
     */
    public fun isCharacterForceDeployed(charId: Int): Boolean {
        if (checkInLinkArena()) return false
        if (!isStoryBattleMap()) return false
        return isForceDeployedChar(charId)
    }

    /**
     * Transcribed from `src/prepscreen.c: CalcForceDeployedUnitCounts`
     * (not verified: only called in `Prep_ShowDeployableTiles` and
     * `InitPrepScreenCursorPosition` else-arm in `src/prep_sallycursor.c`,
     * not in `ram_trace_prep_main_menu`).
     *
     * Counts valid player units (`1..0x3F`) that are not dead (`US_DEAD`), not `US_BIT16`,
     * and force-deployed per [isCharacterForceDeployed].
     */
    public fun calcForceDeployedUnitCounts(units: PrepUnitAccess): Int {
        var count = 0
        for (i in 1 until 0x40) {
            if (!units.isValid(i)) continue
            if ((units.state(i) and (US_DEAD or US_BIT16)) != 0) continue
            if (isCharacterForceDeployed(units.charId(i))) count++
        }
        return count
    }

    /**
     * Partially ported from `src/prepscreen.c: IsUnitInCurrentRoster`
     * (unexercised: `CA_SUPPLY` arm).
     *
     * Returns `false` if the unit is dead (`US_DEAD`), hidden/out-of-party (`US_BIT16`), or a
     * supply convoy unit (`CA_SUPPLY`, also writing `US_NOT_DEPLOYED`); otherwise returns `true`.
     */
    public fun isUnitInCurrentRoster(units: PrepUnitAccess, unitId: Int): Boolean {
        if ((units.state(unitId) and (US_DEAD or US_BIT16)) != 0) return false
        if ((units.attributes(unitId) and CA_SUPPLY) != 0) {
            units.setState(unitId, US_NOT_DEPLOYED)
            return false
        }
        return true
    }

    /**
     * Ported from `src/prepscreen.c: MakePrepUnitList`.
     *
     * Populates `gPrepUnitList` with valid player units (`1..63`) passing [isUnitInCurrentRoster]
     * and updates `gPrepUnitList.max_num`.
     */
    public fun makePrepUnitList(units: PrepUnitAccess) {
        var cur = 0
        for (i in 1 until 64) {
            if (!units.isValid(i)) continue
            if (isUnitInCurrentRoster(units, i)) {
                registerPrepUnitList(cur, i)
                cur++
            }
        }
        prepSetUnitAmount(cur)
    }

    /**
     * Partially ported from `src/prepscreen.c: PrepAutoCapDeployUnits`
     * (unexercised: over-cap `state = US_NOT_DEPLOYED` write and `unitCount < maxCounter` clamp).
     *
     * Counts deployed units in `gPrepUnitList` up to [PrepAutoCapState.maxCounter], capping any
     * excess by assigning `unit->state = US_NOT_DEPLOYED` (matching vanilla's exact `=` write).
     * Clamps `maxCounter` down to `unitCount` when fewer units are available.
     */
    public fun prepAutoCapDeployUnits(units: PrepUnitAccess, state: PrepAutoCapState) {
        state.curCounter = 0
        state.unitCount = 0
        val amount = prepGetUnitAmount()
        for (i in 0 until amount) {
            val unitId = getUnitFromPrepList(i)
            val unitState = units.state(unitId)
            if ((unitState and US_NOT_DEPLOYED) == 0) {
                if (state.curCounter >= state.maxCounter) {
                    units.setState(unitId, US_NOT_DEPLOYED)
                } else {
                    state.curCounter++
                }
            }
            state.unitCount++
        }
        if (state.unitCount < state.maxCounter) {
            state.maxCounter = state.unitCount
        }
    }

    /** Unit-list capacity and state/attribute bit constants. */
    public companion object {
        /** Maximum number of unit slots in `gPrepUnitList.units`. */
        public const val MAX_PREP_UNITS: Int = 0x40

        /** `US_DEAD` bit of `Unit.state`. */
        public const val US_DEAD: Int = 1 shl 2

        /** `US_NOT_DEPLOYED` bit of `Unit.state`. */
        public const val US_NOT_DEPLOYED: Int = 1 shl 3

        /** `US_BIT16` (unit hidden/out-of-party) bit of `Unit.state`. */
        public const val US_BIT16: Int = 1 shl 16

        /** `CA_SUPPLY` bit (`0x200`) of unit character/class attributes. */
        public const val CA_SUPPLY: Int = 0x200
    }
}
