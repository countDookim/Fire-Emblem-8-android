package fe8.game.bm

/**
 * Rescue, Drop, and unit-menu target selection callbacks (`src/bmunit.c`, `src/bmmenu.c`,
 * `src/bmtarget.c`, `src/bmmind.c`, `C14-rescue-p1` & `C14-rescue-p2`).
 */
public class RescueActions(
    private val units: UnitTable,
    private val active: ActiveUnit,
    private val playSt: PlaySt = PlaySt(),
) {
    /** Hooks to external UI/proc/target/sprite subsystems outside `RescueActions`. */
    public class Hooks {
        /** `ClearBg0Bg1`. */
        public var clearBg0Bg1: () -> Unit = {}

        /** `MakeRescueTargetList(unitId)`. */
        public var makeRescueTargetList: (unitId: Int) -> Unit = {}

        /** `MakeDropTargetList(unitId)`. */
        public var makeDropTargetList: (unitId: Int) -> Unit = {}

        /** `NewTargetSelection(selectInfoAddr)`. */
        public var newTargetSelection: (selectInfoAddr: Int) -> Unit = {}

        /** `StartSubtitleHelp(msgId)`. */
        public var startSubtitleHelp: (msgId: Int) -> Unit = {}

        /** `ChangeActiveUnitFacing(tx, ty)`. */
        public var changeActiveUnitFacing: (tx: Int, ty: Int) -> Unit = { _, _ -> }

        /** `DrawUnitInfoWindow(unitId)`. */
        public var drawUnitInfoWindow: (unitId: Int) -> Unit = {}

        /** `RefreshEntityBmMaps()`. */
        public var refreshEntityBmMaps: () -> Unit = {}

        /** `RefreshUnitSprites()`. */
        public var refreshUnitSprites: () -> Unit = {}

        /** `BackToUnitMenu_RestartMenu()`. */
        public var startUnitActionMenu: () -> Unit = {}

        /** `TryRemoveUnitFromBallista(unitId)`. */
        public var tryRemoveUnitFromBallista: (unitId: Int) -> Unit = {}

        /** `Make6CKOIDO(targetId, facing, mode)`. */
        public var make6CKoido: (targetId: Int, facing: Int, mode: Int) -> Unit = { _, _, _ -> }

        /** `HideUnitSprite(unitId)`. */
        public var hideUnitSprite: (unitId: Int) -> Unit = {}

        /** `UnitFinalizeMovement(unitId)`. */
        public var unitFinalizeMovement: (unitId: Int) -> Unit = {}

        /** `GetUnitAid(unitId)`. */
        public var getUnitAid: (unitId: Int) -> Int = { 0 }

        /** `GetUnitCon(unitId)`. */
        public var getUnitCon: (unitId: Int) -> Int = { 0 }

        /** `AreUnitsAllied(a, b)`. */
        public var areUnitsAllied: (unitA: Int, unitB: Int) -> Boolean = { _, _ -> false }

        /** `IsPositionHiddenByUnit(x, y)`. */
        public var isHiddenByUnit: (x: Int, y: Int) -> Boolean = { _, _ -> false }

        /** `TryAddDropTarget(x, y)`. */
        public var addDropTarget: (x: Int, y: Int) -> Unit = { _, _ -> }

        /** `CanUnitCrossTerrain(unitId, x, y)`. */
        public var canCrossTerrain: (unitId: Int, x: Int, y: Int) -> Boolean = { _, _, _ -> false }

        /** `GetBmMapUnitAt(x, y)`. */
        public var getBmMapUnitAt: (x: Int, y: Int) -> Int = { _, _ -> 0 }

        /** `EndTargetSelection(proc)`. */
        public var endTargetSelection: () -> Unit = {}

        /** `BG_Fill(gBG2TilemapBuffer, 0)`. */
        public var fillBg2Zero: () -> Unit = {}

        /** `BG_EnableSyncByMask(BG2_SYNC_BIT)`. */
        public var enableBg2Sync: () -> Unit = {}

        /** `ResetTextFont()`. */
        public var resetTextFont: () -> Unit = {}

        /** `HideMoveRangeGraphics()`. */
        public var hideMoveRangeGraphics: () -> Unit = {}

        /** `EnsureCameraOntoPosition(StartSemiCenteredOrphanMenu(...), x, y)`. */
        public var ensureCameraOntoUnitMenu: (x: Int, y: Int) -> Unit = { _, _ -> }

        /** `GetSomeFacingDirection(xFrom, yFrom, xTo, yTo)`. */
        public var getSomeFacingDirection: (xFrom: Int, yFrom: Int, xTo: Int, yTo: Int) -> Int =
            { _, _, _, _ -> 0 }

        /** `SetAutoMuMoveScript([MOVE_CMD_BUMP, MOVE_CMD_HALT])`. */
        public var setBumpMoveScript: () -> Unit = {}

        /** `Proc_StartBlocking(sProcScr_AfterDropAction, proc)`. */
        public var startAfterDropAction: (targetId: Int) -> Unit = {}
    }

    /** Replaceable hooks for subsystems outside this file. */
    public val hooks: Hooks = Hooks()

    /**
     * Ported from src/bmunit.c: CanUnitRescue
     *
     * True iff [actorId]'s Aid is at least [targetId]'s Con.
     */
    public fun canUnitRescue(actorId: Int, targetId: Int): Boolean =
        hooks.getUnitAid(actorId) >= hooks.getUnitCon(targetId)

    /**
     * Ported from src/bmunit.c: UnitRescue
     *
     * Sets `US_RESCUING` on actor, `US_RESCUED | US_HIDDEN` on target, links both `rescue`
     * bytes, and moves target's coordinates onto the actor.
     */
    public fun unitRescue(actorId: Int, targetId: Int) {
        val aOff = units.unitOffset(actorId)
        val tOff = units.unitOffset(targetId)
        units.setState(actorId, units.state(actorId) or US_RESCUING)
        units.setState(targetId, units.state(targetId) or US_RESCUED or US_HIDDEN)
        units.bytes[aOff + OFF_RESCUE] = (targetId and 0xFF).toByte()
        units.bytes[tOff + OFF_RESCUE] = (actorId and 0xFF).toByte()
        units.bytes[tOff + OFF_X] = units.bytes[aOff + OFF_X]
        units.bytes[tOff + OFF_Y] = units.bytes[aOff + OFF_Y]
    }

    /**
     * Ported from src/bmmenu.c: RescueEffect
     */
    public fun rescueEffect(): Int {
        hooks.makeRescueTargetList(active.unitId)
        hooks.newTargetSelection(G_SELECT_INFO_RESCUE)
        return UnitItemMenu.MENU_ACT_SKIPCURSOR or
            UnitItemMenu.MENU_ACT_END or
            UnitItemMenu.MENU_ACT_SND6A
    }

    /**
     * Ported from src/bmmenu.c: RescueSelection_OnConstruction
     */
    public fun rescueSelectionOnConstruction() {
        hooks.startSubtitleHelp(MSG_RESCUE_SUBTITLE_HELP)
    }

    /**
     * Ported from src/bmmenu.c: RescueSelection_OnChange
     */
    public fun rescueSelectionOnChange(targetUnitId: Int, targetX: Int, targetY: Int): Int {
        hooks.changeActiveUnitFacing(targetX, targetY)
        hooks.drawUnitInfoWindow(targetUnitId)
        return 0
    }

    /**
     * Ported from src/bmmenu.c: RescueSelection_OnSelect
     */
    public fun rescueSelectionOnSelect(targetUnitId: Int): Int {
        active.action.unitActionType = UNIT_ACTION_RESCUE
        active.action.targetIndex = targetUnitId
        return UnitItemMenu.MENU_ACT_SKIPCURSOR or
            UnitItemMenu.MENU_ACT_END or
            UnitItemMenu.MENU_ACT_SND6A or
            UnitItemMenu.MENU_ACT_CLEAR
    }

    /**
     * Transcribed from src/bmmenu.c: GenericSelection_BackToUM
     * (not verified: not exercised in `ram_trace_ch1_rescue_drop`).
     */
    public fun genericSelectionBackToUm(): Int {
        hooks.endTargetSelection()
        hooks.fillBg2Zero()
        hooks.enableBg2Sync()
        hooks.resetTextFont()
        hooks.hideMoveRangeGraphics()
        val off = units.unitOffset(active.unitId)
        val x = units.bytes[off + OFF_X].toInt() and 0xFF
        val y = units.bytes[off + OFF_Y].toInt() and 0xFF
        hooks.ensureCameraOntoUnitMenu(x, y)
        return UnitItemMenu.MENU_ACT_SKIPCURSOR or
            UnitItemMenu.MENU_ACT_SND6B or
            UnitItemMenu.MENU_ACT_CLEAR
    }

    /**
     * Transcribed from src/bmmenu.c: BackToUnitMenu_RestartMenu
     * (not verified: not exercised in `ram_trace_ch1_rescue_drop`).
     */
    public fun backToUnitMenuRestartMenu() {
        hooks.startUnitActionMenu()
    }

    /**
     * Ported from src/bmtarget.c: TryAddToDropTargetList
     */
    public fun tryAddToDropTargetList(actorId: Int, x: Int, y: Int) {
        if (hooks.getBmMapUnitAt(x, y) != 0) return
        if (!hooks.canCrossTerrain(actorId, x, y)) return
        hooks.addDropTarget(x, y)
    }

    /**
     * Ported from src/bmtarget.c: MakeDropTargetList
     */
    public fun makeDropTargetList(actorId: Int) {
        val rescueeId = units.bytes[units.unitOffset(actorId) + OFF_RESCUE].toInt() and 0xFF
        val off = units.unitOffset(actorId)
        val x = units.bytes[off + OFF_X].toInt() and 0xFF
        val y = units.bytes[off + OFF_Y].toInt() and 0xFF
        tryAddToDropTargetList(rescueeId, x - 1, y)
        tryAddToDropTargetList(rescueeId, x + 1, y)
        tryAddToDropTargetList(rescueeId, x, y - 1)
        tryAddToDropTargetList(rescueeId, x, y + 1)
    }

    /**
     * Ported from src/bmmenu.c: DropEffect
     */
    public fun dropEffect(): Int {
        hooks.makeDropTargetList(active.unitId)
        hooks.newTargetSelection(G_SELECT_INFO_DROP)
        return UnitItemMenu.MENU_ACT_SKIPCURSOR or
            UnitItemMenu.MENU_ACT_END or
            UnitItemMenu.MENU_ACT_SND6A or
            UnitItemMenu.MENU_ACT_CLEAR
    }

    /**
     * Ported from src/bmmenu.c: DropSelection_OnConstruction
     */
    public fun dropSelectionOnConstruction() {
        hooks.startSubtitleHelp(MSG_DROP_SUBTITLE_HELP)
    }

    /**
     * Ported from src/bmmenu.c: DropSelection_OnSelect
     */
    public fun dropSelectionOnSelect(targetX: Int, targetY: Int): Int {
        active.action.unitActionType = UNIT_ACTION_DROP
        active.action.targetIndex = units.bytes[units.unitOffset(active.unitId) + OFF_RESCUE].toInt() and 0xFF
        active.action.xOther = targetX
        active.action.yOther = targetY
        return UnitItemMenu.MENU_ACT_SKIPCURSOR or
            UnitItemMenu.MENU_ACT_END or
            UnitItemMenu.MENU_ACT_SND6A or
            UnitItemMenu.MENU_ACT_CLEAR
    }

    /**
     * Ported from src/bmunit.c: UnitDrop
     */
    public fun unitDrop(actorId: Int, xTarget: Int, yTarget: Int) {
        val aOff = units.unitOffset(actorId)
        val targetId = units.bytes[aOff + OFF_RESCUE].toInt() and 0xFF
        val tOff = units.unitOffset(targetId)
        units.setState(actorId, units.state(actorId) and (US_RESCUING or US_RESCUED).inv())
        var tState = units.state(targetId) and (US_RESCUING or US_RESCUED or US_HIDDEN).inv()
        if ((targetId and 0xC0) == (playSt.faction and 0xC0)) {
            tState = tState or US_UNSELECTABLE
        }
        units.setState(targetId, tState)
        units.bytes[aOff + OFF_RESCUE] = 0
        units.bytes[tOff + OFF_RESCUE] = 0
        units.bytes[tOff + OFF_X] = (xTarget and 0xFF).toByte()
        units.bytes[tOff + OFF_Y] = (yTarget and 0xFF).toByte()
    }

    /**
     * Ported from src/bmmind.c: ActionRescue
     */
    public fun actionRescue(): Int {
        val subjectId = active.action.subjectIndex
        val targetId = active.action.targetIndex
        val sOff = units.unitOffset(subjectId)
        val tOff = units.unitOffset(targetId)
        val facing = hooks.getSomeFacingDirection(
            units.bytes[sOff + OFF_X].toInt() and 0xFF,
            units.bytes[sOff + OFF_Y].toInt() and 0xFF,
            units.bytes[tOff + OFF_X].toInt() and 0xFF,
            units.bytes[tOff + OFF_Y].toInt() and 0xFF,
        )
        hooks.tryRemoveUnitFromBallista(targetId)
        hooks.make6CKoido(targetId, facing, 0)
        unitRescue(subjectId, targetId)
        hooks.hideUnitSprite(targetId)
        return 0
    }

    /**
     * Partially ported from src/bmmind.c: ActionDrop
     * (unexercised: hidden-unit bump script and `sProcScr_AfterDropAction` delegated to hooks).
     */
    public fun actionDrop(): Int {
        val subjectId = active.action.subjectIndex
        val targetId = active.action.targetIndex
        val dx = active.action.xOther
        val dy = active.action.yOther
        if (hooks.isHiddenByUnit(dx, dy)) {
            hooks.setBumpMoveScript()
            return 0
        }
        val tOff = units.unitOffset(targetId)
        val facing = hooks.getSomeFacingDirection(
            dx,
            dy,
            units.bytes[tOff + OFF_X].toInt() and 0xFF,
            units.bytes[tOff + OFF_Y].toInt() and 0xFF,
        )
        hooks.unitFinalizeMovement(subjectId)
        hooks.make6CKoido(targetId, facing, 2)
        unitDrop(subjectId, dx, dy)
        hooks.startAfterDropAction(targetId)
        return 0
    }

    /** Constants for `RescueActions`. */
    public companion object {
        /** `US_HIDDEN`. */
        public const val US_HIDDEN: Int = 0x01

        /** `US_UNSELECTABLE`. */
        public const val US_UNSELECTABLE: Int = 0x02

        /** `US_RESCUING`. */
        public const val US_RESCUING: Int = 0x10

        /** `US_RESCUED`. */
        public const val US_RESCUED: Int = 0x20

        /** `UNIT_ACTION_RESCUE`. */
        public const val UNIT_ACTION_RESCUE: Int = 0x09

        /** `UNIT_ACTION_DROP`. */
        public const val UNIT_ACTION_DROP: Int = 0x0A

        /** `gSelectInfo_Rescue`. */
        public const val G_SELECT_INFO_RESCUE: Int = 0x0859D2B8

        /** `gSelectInfo_Drop`. */
        public const val G_SELECT_INFO_DROP: Int = 0x0859D2D8

        /** Rescue subtitle help message id. */
        public const val MSG_RESCUE_SUBTITLE_HELP: Int = 0x875

        /** Drop subtitle help message id. */
        public const val MSG_DROP_SUBTITLE_HELP: Int = 0x876

        private const val OFF_X: Int = 0x10
        private const val OFF_Y: Int = 0x11
        private const val OFF_RESCUE: Int = 0x1B
    }
}
