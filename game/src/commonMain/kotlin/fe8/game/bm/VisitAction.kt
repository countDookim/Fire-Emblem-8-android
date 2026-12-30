package fe8.game.bm

import fe8.game.ui.Menu

/**
 * Tile `Visit` command and event dispatch (`src/bmmenu.c`, `src/bmmind.c`, `src/eventinfo.c`,
 * `C14-visit-p1`).
 */
public class VisitAction(
    private val units: UnitTable,
    private val active: ActiveUnit,
) {
    /** Hooks to external event/map/UI subsystems outside `VisitAction`. */
    public class Hooks {
        /** `menuFrozenHelpBox`. */
        public var menuFrozenHelpBox: (menuId: Int, msgId: Int) -> Unit = { _, _ -> }
        /** `searchAvailableTileEvent`. */
        public var searchAvailableTileEvent: (x: Int, y: Int) -> TileEventMatch? = { _, _ -> null }
        /** `isSkirmish`. */
        public var isSkirmish: () -> Boolean = { false }
        /** `setBmMapUnit`. */
        public var setBmMapUnit: (x: Int, y: Int, charId: Int) -> Unit = { _, _, _ -> }
        /** `clearActiveEventRegistry`. */
        public var clearActiveEventRegistry: () -> Unit = {}
        /** `startEventFromInfo`. */
        public var startEventFromInfo: (match: TileEventMatch, execType: Int) -> Unit = { _, _ -> }
        /** `getMapChangeIdAt`. */
        public var getMapChangeIdAt: (x: Int, y: Int) -> Int = { _, _ -> 0 }
        /** `callTileChangeEvent`. */
        public var callTileChangeEvent: (mapChangeId: Int) -> Unit = {}
    }

    /** Result of `SearchAvailableEvent` for a location event. */
    public data class TileEventMatch(
        /** `commandId`. */
        public val commandId: Int,
        /** `xPos`. */
        public val xPos: Int,
        /** `yPos`. */
        public val yPos: Int,
        /** `givenMoney`. */
        public val givenMoney: Int,
        /** `scriptPtr`. */
        public val scriptPtr: Int,
    )

    /** Replaceable hooks for subsystems outside this file. */
    public val hooks: Hooks = Hooks()

    /**
     * Ported from src/bmmenu.c: VisitCommandEffect
     *
     * Shows frozen help box `0x84C` when disabled; otherwise sets
     * `gActionData.unitActionType = UNIT_ACTION_VISIT (0x10)` and returns `0x17`.
     */
    public fun visitCommandEffect(menuId: Int, availability: Int): Int {
        if (availability == Menu.MENU_DISABLED) {
            hooks.menuFrozenHelpBox(menuId, MSG_SILENCED_CANT_VISIT)
            return UnitItemMenu.MENU_ACT_SND6B
        }
        active.action.unitActionType = UNIT_ACTION_VISIT
        return UnitItemMenu.MENU_ACT_SKIPCURSOR or
            UnitItemMenu.MENU_ACT_END or
            UnitItemMenu.MENU_ACT_SND6A or
            UnitItemMenu.MENU_ACT_CLEAR
    }

    /**
     * Ported from src/bmmind.c: ActionVisitAndSeize
     *
     * Reads the acting unit's `(x, y)` coordinates, invokes [startAvailableTileEvent], and
     * returns `0`.
     */
    public fun actionVisitAndSeize(): Int {
        val off = units.unitOffset(active.action.subjectIndex)
        val x = units.bytes[off + OFF_X].toInt() and 0xFF
        val y = units.bytes[off + OFF_Y].toInt() and 0xFF
        startAvailableTileEvent(x, y)
        return 0
    }

    /**
     * Ported from src/eventinfo.c: GetAvailableTileEventCommand
     *
     * Returns the matching tile event's `commandId` when not in a skirmish, or
     * `TILE_COMMAND_NONE (0)` otherwise.
     */
    public fun getAvailableTileEventCommand(x: Int, y: Int): Int {
        val info = hooks.searchAvailableTileEvent(x, y) ?: return TILE_COMMAND_NONE
        if (hooks.isSkirmish()) return TILE_COMMAND_NONE
        return info.commandId
    }

    /**
     * Partially ported from src/eventinfo.c: StartAvailableTileEvent
     * (unexercised: only `TILE_COMMAND_VISIT` and `TILE_COMMAND_SEIZE` arms are handled).
     */
    public fun startAvailableTileEvent(x: Int, y: Int) {
        val info = hooks.searchAvailableTileEvent(x, y) ?: return
        when (info.commandId) {
            TILE_COMMAND_VISIT -> {
                val actor = if (active.unit != 0) active.unit else active.action.subjectIndex
                hooks.setBmMapUnit(x, y, units.charId(actor))
                if (hooks.isSkirmish()) return
                hooks.clearActiveEventRegistry()
                hooks.startEventFromInfo(info, EV_EXEC_CUTSCENE)
                if (info.givenMoney == 3) {
                    hooks.callTileChangeEvent(hooks.getMapChangeIdAt(info.xPos, info.yPos))
                }
            }
            TILE_COMMAND_SEIZE -> {
                if (hooks.isSkirmish()) return
                hooks.clearActiveEventRegistry()
                hooks.startEventFromInfo(info, EV_EXEC_CUTSCENE)
                if (info.givenMoney == 3) {
                    hooks.callTileChangeEvent(hooks.getMapChangeIdAt(info.xPos, info.yPos))
                }
            }
            else -> Unit
        }
    }

    /** Constants for `VisitAction`. */
    public companion object {
        /** `UNIT_ACTION_VISIT`. */
        public const val UNIT_ACTION_VISIT: Int = 0x10
        /** `TILE_COMMAND_NONE`. */
        public const val TILE_COMMAND_NONE: Int = 0x00
        /** `TILE_COMMAND_SEIZE` (`include/eventinfo.h`). */
        public const val TILE_COMMAND_SEIZE: Int = 0x11
        /** `TILE_COMMAND_VISIT`. */
        public const val TILE_COMMAND_VISIT: Int = 0x10
        /** `EV_EXEC_CUTSCENE`. */
        public const val EV_EXEC_CUTSCENE: Int = 0x01
        /** `MSG_SILENCED_CANT_VISIT`. */
        public const val MSG_SILENCED_CANT_VISIT: Int = 0x84C

        private const val OFF_X: Int = 0x10
        private const val OFF_Y: Int = 0x11
    }
}
