package fe8.game.unitlist

import fe8.game.prep.PrepRoster
import fe8.game.prep.PrepUnitAccess

/**
 * Host callbacks for [PrepUnitListMode] (`UNITLIST_MODE_PREPMENU` helpers in
 * `src/unitlistscreen.c`).
 */
public interface PrepUnitListModeHooks {
    /** Returns `true` when running inside Link Arena (`CheckInLinkArena`). */
    public fun checkInLinkArena(): Boolean = false

    /** Returns the chapter deployable ally limit (`GetChapterAllyUnitCount`). */
    public fun getChapterAllyUnitCount(): Int = 10

    /** Opens a prep error help box (`StartPrepErrorHelpbox`). */
    public fun startPrepErrorHelpbox(x: Int, y: Int, msgId: Int) {}

    /** Returns whether a unit may be deployed in link arena (`CanUnitBeDeployedLinkArena`). */
    public fun canUnitBeDeployedLinkArena(unitId: Int): Boolean = true

    /** Returns whether a unit has usable weapons in link arena (`sub_8097E38`). */
    public fun hasUsableWeaponLinkArena(unitId: Int): Boolean = true

    /** Starts the prep unit list proc on `PROC_TREE_3` (non-blocking) or blocking [hasParent]. */
    public fun startPrepUnitListProc(hasParent: Boolean) {}

    /** Deploys `unitId` inside the unit list (`UnitList_DeployUnit`). */
    public fun deployUnit(state: UnitListState, unitId: Int) {}

    /** Undeploys `unitId` inside the unit list (`UnitList_UndeployUnit`). */
    public fun undeployUnit(state: UnitListState, unitId: Int) {}
}

/**
 * Preparations-menu mode entry and deploy-toggle helpers from `src/unitlistscreen.c`
 * (`StartUnitListScreenPrepMenu`, `UnitList_TogglePrepDeployState`).
 */
public class PrepUnitListMode(
    /** Unit table access for inspecting `unit->state` bits. */
    public val units: PrepUnitAccess,
    /** Host callbacks for proc launch, chapter limits, error help boxes, and deploy/undeploy. */
    public val hooks: PrepUnitListModeHooks = object : PrepUnitListModeHooks {},
) {
    /**
     * Partially ported from `src/unitlistscreen.c: StartUnitListScreenPrepMenu`
     * (unexercised: `parent == NULL` and `CheckInLinkArena()` arms).
     *
     * Launches `ProcScr_UnitListScreen_PrepMenu`, sets [UnitListState.mode] to
     * [UnitListState.MODE_PREPMENU], assigns [UnitListState.allyCount] to `5` in Link Arena
     * or `GetChapterAllyUnitCount()` otherwise, and zeroes [UnitListState.deployedCount].
     */
    public fun startUnitListScreenPrepMenu(state: UnitListState, hasParent: Boolean) {
        hooks.startPrepUnitListProc(hasParent)
        state.mode = UnitListState.MODE_PREPMENU
        state.allyCount = if (hooks.checkInLinkArena()) 5 else hooks.getChapterAllyUnitCount()
        state.deployedCount = 0
    }

    /**
     * Partially ported from `src/unitlistscreen.c: UnitList_TogglePrepDeployState`
     * (unexercised: `US_BIT25`, `US_NOT_DEPLOYED`, and `CheckInLinkArena()` arms).
     *
     * Toggles the deployment state of [unitId] at row `cursorRow` (`proc->unk_2c`).
     */
    public fun togglePrepDeployState(state: UnitListState, unitId: Int, cursorRow: Int) {
        val unitState = units.state(unitId)
        val helpY = cursorRow * 16 + 56
        if ((unitState and US_BIT25) != 0) {
            hooks.startPrepErrorHelpbox(0, helpY, 0xC52)
            return
        }
        if ((unitState and PrepRoster.US_NOT_DEPLOYED) != 0) {
            if (hooks.checkInLinkArena() && !hooks.canUnitBeDeployedLinkArena(unitId)) {
                hooks.startPrepErrorHelpbox(0, helpY, 0x88A)
                return
            }
            if (hooks.checkInLinkArena() && !hooks.hasUsableWeaponLinkArena(unitId)) {
                hooks.startPrepErrorHelpbox(0, helpY, 0x889)
                return
            }
            hooks.deployUnit(state, unitId)
            return
        }
        hooks.undeployUnit(state, unitId)
    }

    /** Constants matching `include/bmunit.h`. */
    public companion object {
        /** Unit state bit `US_BIT25` (cannot take part in chapter). */
        public const val US_BIT25: Int = 1 shl 25
    }
}
