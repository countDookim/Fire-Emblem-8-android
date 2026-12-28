package fe8.game.bm

/**
 * Staff usability, reach bits, heal target map-select callbacks, and staff action setup
 * (`src/bmitem.c`, `src/bmmenu.c`, `src/bmitemuse.c`, `C14-heal-p2`, `C14-heal-p3`).
 */
public class StaffMenu(
    private val units: UnitTable,
    private val active: ActiveUnit,
) {
    /** Hooks to item stats, UI windows, BG, and target selection outside this file. */
    public class Hooks {
        /** `GetItemAttributes(item)`. */
        public var getItemAttributes: (item: Int) -> Int = { 0 }

        /** `GetItemRequiredExp(item)`. */
        public var getItemRequiredExp: (item: Int) -> Int = { 0 }

        /** `GetItemType(item)`. */
        public var getItemType: (item: Int) -> Int = { 0 }

        /** `GetItemMaxRange(item)`. */
        public var getItemMaxRange: (item: Int) -> Int = { 0 }

        /** `StartUnitHpInfoWindow(proc)`. */
        public var startUnitHpInfoWindow: () -> Unit = {}

        /** `ChangeActiveUnitFacing(x, y)`. */
        public var changeActiveUnitFacing: (x: Int, y: Int) -> Unit = { _, _ -> }

        /** `RefreshUnitHpInfoWindow(targetId)`. */
        public var refreshUnitHpInfoWindow: (targetId: Int) -> Unit = {}

        /** `HideMoveRangeGraphics()`. */
        public var hideMoveRangeGraphics: () -> Unit = {}

        /** `BG_Fill(gBG2TilemapBuffer, 0); BG_EnableSyncByMask(BG2_SYNC_BIT)`. */
        public var clearAndSyncBg2: () -> Unit = {}

        /** `BmMapFill(gBmMapMovement, -1)`. */
        public var fillMovementMapNeg1: () -> Unit = {}

        /** `StartSubtitleHelp(NewTargetSelection(&gSelectInfo_Heal), GetStringFromIndex(0x874))`. */
        public var startHealTargetSelection: (msgId: Int) -> Unit = {}
    }

    /** Replaceable hooks for subsystems outside this file. */
    public val hooks: Hooks = Hooks()

    /**
     * Ported from src/bmitem.c: CanUnitUseStaff
     */
    public fun canUnitUseStaff(unitId: Int, item: Int): Boolean {
        if (item == 0) return false
        if ((hooks.getItemAttributes(item) and HealStaff.IA_STAFF) == 0) return false
        val status = units.bytes[units.unitOffset(unitId) + OFF_STATUS_INDEX].toInt() and 0x0F
        if (status == UNIT_STATUS_SLEEP || status == UNIT_STATUS_BERSERK || status == UNIT_STATUS_SILENCED) {
            return false
        }
        val reqExp = hooks.getItemRequiredExp(item)
        val unitRank = units.bytes[units.unitOffset(unitId) + OFF_RANKS + hooks.getItemType(item)].toInt() and 0xFF
        return unitRank >= reqExp
    }

    /**
     * Ported from src/bmitem.c: GetUnitStaffReachBits
     */
    public fun getUnitStaffReachBits(unitId: Int): Int {
        var range = 0
        for (slot in 0 until HealStaff.UNIT_ITEM_COUNT) {
            val item = units.item(unitId, slot)
            if (item == 0) break
            if (!canUnitUseStaff(unitId, item)) continue
            var tmp = if ((item and 0xFF) == ITEM_NIGHTMARE) {
                99
            } else {
                val maxRange = hooks.getItemMaxRange(item)
                if (maxRange == 0) 99 else maxRange
            }
            if (range < tmp) range = tmp
        }
        return when (range) {
            1 -> REACH_RANGE1
            2 -> REACH_RANGE1 or REACH_RANGE2
            99 -> REACH_MAGBY2
            else -> REACH_NONE
        }
    }

    /**
     * Ported from src/bmmenu.c: HealMapSelect_Init
     */
    public fun healMapSelectInit() {
        hooks.startUnitHpInfoWindow()
    }

    /**
     * Ported from src/bmmenu.c: HealMapSelect_SwitchIn
     */
    public fun healMapSelectSwitchIn(targetX: Int, targetY: Int, targetUid: Int) {
        hooks.changeActiveUnitFacing(targetX, targetY)
        hooks.refreshUnitHpInfoWindow(targetUid)
    }

    /**
     * Ported from src/bmitemuse.c: SetStaffUseAction
     */
    public fun setStaffUseAction() {
        hooks.hideMoveRangeGraphics()
        hooks.clearAndSyncBg2()
        active.action.unitActionType = UNIT_ACTION_STAFF
    }

    /**
     * Ported from src/bmitemuse.c: StaffSelectOnSelect
     */
    public fun staffSelectOnSelect(targetUid: Int): Int {
        active.action.targetIndex = targetUid
        setStaffUseAction()
        return TARGETSELECTION_ACTION_ENDFAST or
            TARGETSELECTION_ACTION_END or
            TARGETSELECTION_ACTION_SE_6A or
            TARGETSELECTION_ACTION_CLEARBGS
    }

    /**
     * Ported from src/bmitemuse.c: DoUseHealStaff
     */
    public fun doUseHealStaff(unitId: Int, makeTargetList: (unitId: Int) -> Unit) {
        makeTargetList(unitId)
        hooks.fillMovementMapNeg1()
        hooks.startHealTargetSelection(MSG_SELECT_HEAL_TARGET)
    }

    /** Constants for `StaffMenu`. */
    public companion object {
        /** `UNIT_STATUS_SLEEP`. */
        public const val UNIT_STATUS_SLEEP: Int = 2

        /** `UNIT_STATUS_SILENCED`. */
        public const val UNIT_STATUS_SILENCED: Int = 3

        /** `UNIT_STATUS_BERSERK`. */
        public const val UNIT_STATUS_BERSERK: Int = 4

        /** `ITEM_NIGHTMARE`. */
        public const val ITEM_NIGHTMARE: Int = 0xA6

        /** `REACH_NONE`. */
        public const val REACH_NONE: Int = 0

        /** `REACH_RANGE1`. */
        public const val REACH_RANGE1: Int = 1 shl 0

        /** `REACH_RANGE2`. */
        public const val REACH_RANGE2: Int = 1 shl 1

        /** `REACH_MAGBY2`. */
        public const val REACH_MAGBY2: Int = 1 shl 5

        /** `UNIT_ACTION_STAFF`. */
        public const val UNIT_ACTION_STAFF: Int = 0x03

        /** `TARGETSELECTION_ACTION_ENDFAST`. */
        public const val TARGETSELECTION_ACTION_ENDFAST: Int = 1 shl 0

        /** `TARGETSELECTION_ACTION_END`. */
        public const val TARGETSELECTION_ACTION_END: Int = 1 shl 1

        /** `TARGETSELECTION_ACTION_SE_6A`. */
        public const val TARGETSELECTION_ACTION_SE_6A: Int = 1 shl 2

        /** `TARGETSELECTION_ACTION_CLEARBGS`. */
        public const val TARGETSELECTION_ACTION_CLEARBGS: Int = 1 shl 4

        /** Subtitle help msg ID (`0x874`). */
        public const val MSG_SELECT_HEAL_TARGET: Int = 0x874

        private const val OFF_RANKS: Int = 0x28
        private const val OFF_STATUS_INDEX: Int = 0x30
    }
}
