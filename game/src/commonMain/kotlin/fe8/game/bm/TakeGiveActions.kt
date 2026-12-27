package fe8.game.bm

/**
 * Unit rescue transfer (`Take` and `Give`) handlers ported from `src/bmunit.c` and `src/bmmenu.c`
 * (`C14-transfer-p1` & `C14-transfer-p2`).
 */
public class TakeGiveActions(
    private val units: UnitTable,
    private val active: ActiveUnit,
    private val rescue: RescueActions,
) {
    /** Hooks to external target-selection, UI, facing, and transfer-sprite subsystems. */
    public class Hooks {
        /** `MakeTakeTargetList(unitId)`. */
        public var makeTakeTargetList: (unitId: Int) -> Unit = {}

        /** `MakeGiveTargetList(unitId)`. */
        public var makeGiveTargetList: (unitId: Int) -> Unit = {}

        /** `NewTargetSelection(selectInfoAddr)`. */
        public var newTargetSelection: (selectInfoAddr: Int) -> Unit = {}

        /** `RefreshUnitTakeRescueInfoWindows()`. */
        public var refreshUnitTakeRescueInfoWindows: () -> Unit = {}

        /** `StartUnitGiveInfoWindows()`. */
        public var startUnitGiveInfoWindows: () -> Unit = {}

        /** `StartSubtitleHelp(msgId)`. */
        public var startSubtitleHelp: (msgId: Int) -> Unit = {}

        /** `ChangeActiveUnitFacing(tx, ty)`. */
        public var changeActiveUnitFacing: (tx: Int, ty: Int) -> Unit = { _, _ -> }

        /** `RefreshUnitTakeInfoWindows(unitId)`. */
        public var refreshUnitTakeInfoWindows: (unitId: Int) -> Unit = {}

        /** `UnitFinalizeMovement(unitId)`. */
        public var unitFinalizeMovement: (unitId: Int) -> Unit = {}

        /** `MakeUnitRescueTransferGraphics(fromId, toId)`. */
        public var makeUnitRescueTransferGraphics: (fromId: Int, toId: Int) -> Unit = { _, _ -> }
    }

    /** Replaceable hooks for subsystems outside this class. */
    public val hooks: Hooks = Hooks()

    /**
     * Ported from src/bmunit.c: UnitGive
     *
     * Transfers the unit currently rescued by [actorId] to [targetId] via `UnitDrop` + `UnitRescue`.
     */
    public fun unitGive(actorId: Int, targetId: Int) {
        val actorOff = units.unitOffset(actorId)
        val rescueeId = units.bytes[actorOff + OFF_RESCUE].toInt() and 0xFF
        rescue.unitDrop(actorId, 0, 0)
        rescue.unitRescue(targetId, rescueeId)
    }

    /**
     * Ported from src/bmmenu.c: TakeEffect
     */
    public fun takeEffect(): Int {
        hooks.makeTakeTargetList(active.unitId)
        hooks.newTargetSelection(G_SELECT_INFO_TAKE)
        return UnitItemMenu.MENU_ACT_SKIPCURSOR or
            UnitItemMenu.MENU_ACT_END or
            UnitItemMenu.MENU_ACT_SND6A
    }

    /**
     * Ported from src/bmmenu.c: TakeSelection_OnInit
     */
    public fun takeSelectionOnInit() {
        hooks.refreshUnitTakeRescueInfoWindows()
        hooks.startSubtitleHelp(MSG_TAKE_SUBTITLE_HELP)
    }

    /**
     * Ported from src/bmmenu.c: TakeSelection_OnChange
     */
    public fun takeSelectionOnChange(targetId: Int, tx: Int, ty: Int) {
        hooks.changeActiveUnitFacing(tx, ty)
        hooks.refreshUnitTakeInfoWindows(targetId)
    }

    /**
     * Ported from src/bmmenu.c: TakeSelection_OnSelect
     */
    public fun takeSelectionOnSelect(targetId: Int): Int {
        active.action.unitActionType = UNIT_ACTION_TAKE
        active.action.targetIndex = targetId
        hooks.unitFinalizeMovement(targetId)
        hooks.makeUnitRescueTransferGraphics(targetId, active.action.subjectIndex)
        unitGive(targetId, active.action.subjectIndex)
        return UnitItemMenu.MENU_ACT_SKIPCURSOR or
            UnitItemMenu.MENU_ACT_END or
            UnitItemMenu.MENU_ACT_SND6A or
            UnitItemMenu.MENU_ACT_CLEAR
    }

    /**
     * Ported from src/bmmenu.c: GiveEffect
     */
    public fun giveEffect(): Int {
        hooks.makeGiveTargetList(active.unitId)
        hooks.newTargetSelection(G_SELECT_INFO_GIVE)
        return UnitItemMenu.MENU_ACT_SKIPCURSOR or
            UnitItemMenu.MENU_ACT_END or
            UnitItemMenu.MENU_ACT_SND6A
    }

    /**
     * Ported from src/bmmenu.c: GiveSelection_OnInit
     */
    public fun giveSelectionOnInit() {
        hooks.startUnitGiveInfoWindows()
        hooks.startSubtitleHelp(MSG_GIVE_SUBTITLE_HELP)
    }

    /**
     * Ported from src/bmmenu.c: GiveSelection_OnSelect
     */
    public fun giveSelectionOnSelect(targetId: Int): Int {
        active.action.unitActionType = UNIT_ACTION_GIVE
        active.action.targetIndex = targetId
        hooks.unitFinalizeMovement(active.action.subjectIndex)
        hooks.makeUnitRescueTransferGraphics(active.action.subjectIndex, targetId)
        unitGive(active.action.subjectIndex, targetId)
        return UnitItemMenu.MENU_ACT_SKIPCURSOR or
            UnitItemMenu.MENU_ACT_END or
            UnitItemMenu.MENU_ACT_SND6A or
            UnitItemMenu.MENU_ACT_CLEAR
    }

    /** Constants for `TakeGiveActions`. */
    public companion object {
        /** `UNIT_ACTION_TAKE`. */
        public const val UNIT_ACTION_TAKE: Int = 0x0B

        /** `UNIT_ACTION_GIVE`. */
        public const val UNIT_ACTION_GIVE: Int = 0x0C

        /** `gSelectInfo_Take`. */
        public const val G_SELECT_INFO_TAKE: Int = 0x0859D2F8

        /** `gSelectInfo_Give`. */
        public const val G_SELECT_INFO_GIVE: Int = 0x0859D318

        /** Subtitle help msg id for `Take`. */
        public const val MSG_TAKE_SUBTITLE_HELP: Int = 0x86A

        /** Subtitle help msg id for `Give`. */
        public const val MSG_GIVE_SUBTITLE_HELP: Int = 0x86B

        private const val OFF_RESCUE: Int = 0x1B
    }
}
