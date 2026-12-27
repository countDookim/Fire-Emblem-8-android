package fe8.game.bm

import fe8.game.ui.Menu

/**
 * Gate/throne `Seize` usability and execution (`src/bmdifficulty.c`, `src/bmmenu.c`,
 * `src/bmmind.c`, `C14-seize-p1`).
 */
public class SeizeAction(
    private val units: UnitTable,
    private val active: ActiveUnit,
    private val playSt: PlaySt,
    private val visit: VisitAction,
) {
    /**
     * Ported from src/bmdifficulty.c: CanUnitSeize
     *
     * Checks whether [unitId] matches the active route's lord (`CHARACTER_EIRIKA` for modes 1/2,
     * `CHARACTER_EPHRAIM` for mode 3 or chapter index 5).
     */
    public fun canUnitSeize(unitId: Int): Boolean {
        val leaderId = if (playSt.chapterIndex == 5) {
            CHARACTER_EPHRAIM
        } else {
            when (playSt.chapterModeIndex) {
                1, 2 -> CHARACTER_EIRIKA
                3 -> CHARACTER_EPHRAIM
                else -> 0
            }
        }
        return units.charId(unitId) == leaderId
    }

    /**
     * Ported from src/bmmenu.c: UnitActionMenu_CanSeize
     *
     * Enabled iff the active unit has not moved, can seize, and stands on `TILE_COMMAND_SEIZE`.
     */
    public fun unitActionMenuCanSeize(): Int {
        val unitId = active.unitId
        if ((units.state(unitId) and US_HAS_MOVED) != 0) return Menu.MENU_NOTSHOWN
        if (!canUnitSeize(unitId)) return Menu.MENU_NOTSHOWN
        val off = units.unitOffset(unitId)
        val x = units.bytes[off + OFF_X].toInt() and 0xFF
        val y = units.bytes[off + OFF_Y].toInt() and 0xFF
        return if (visit.getAvailableTileEventCommand(x, y) == VisitAction.TILE_COMMAND_SEIZE) {
            Menu.MENU_ENABLED
        } else {
            Menu.MENU_NOTSHOWN
        }
    }

    /**
     * Ported from src/bmmenu.c: UnitActionMenu_Seize
     *
     * Sets `gActionData.unitActionType = UNIT_ACTION_SEIZE (0x11)`, marks `US_HAS_MOVED`, and
     * returns `0x17`.
     */
    public fun unitActionMenuSeize(): Int {
        active.action.unitActionType = UNIT_ACTION_SEIZE
        units.setState(active.unitId, units.state(active.unitId) or US_HAS_MOVED)
        return UnitItemMenu.MENU_ACT_SKIPCURSOR or
            UnitItemMenu.MENU_ACT_END or
            UnitItemMenu.MENU_ACT_SND6A or
            UnitItemMenu.MENU_ACT_CLEAR
    }

    /** Constants for `SeizeAction`. */
    public companion object {
        /** `CHARACTER_EIRIKA`. */
        public const val CHARACTER_EIRIKA: Int = 0x01

        /** `CHARACTER_EPHRAIM`. */
        public const val CHARACTER_EPHRAIM: Int = 0x0F

        /** `UNIT_ACTION_SEIZE`. */
        public const val UNIT_ACTION_SEIZE: Int = 0x11

        /** `US_HAS_MOVED`. */
        public const val US_HAS_MOVED: Int = 0x40

        private const val OFF_X: Int = 0x10
        private const val OFF_Y: Int = 0x11
    }
}
