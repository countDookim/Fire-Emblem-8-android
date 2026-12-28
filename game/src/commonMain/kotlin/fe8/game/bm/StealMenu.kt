package fe8.game.bm

/**
 * Player thief `Steal` target selection, item menu callbacks, and action execution
 * (`src/bmitem.c`, `src/bmtarget.c`, `src/bmmenu.c`, `src/bmmind.c`, `C14-steal-p1`, `C14-steal-p2`).
 */
public class StealMenu(
    private val units: UnitTable,
    private val active: ActiveUnit,
) {
    /** Hooks to item stats, target selection, map/UI, gold, and battle-effect subsystems. */
    public class Hooks {
        /** `GetItemType(item)`. */
        public var getItemType: (item: Int) -> Int = { 0 }

        /** `GetItemCost(item)`. */
        public var getItemCost: (item: Int) -> Int = { 0 }

        /** `BmMapFill(gBmMapRange, 0)`. */
        public var clearRangeMap: () -> Unit = {}

        /** `ForEachAdjacentUnit(x, y, cb)`. */
        public var forEachAdjacentUnit: (x: Int, y: Int, cb: (unitId: Int) -> Unit) -> Unit =
            { _, _, _ -> }

        /** `AddTarget(x, y, unitId, trapId)`. */
        public var addTarget: (x: Int, y: Int, unitId: Int, trapId: Int) -> Unit =
            { _, _, _, _ -> }

        /** `ClearBg0Bg1()`. */
        public var clearBg0Bg1: () -> Unit = {}

        /** `NewTargetSelection(&gSelectInfo_Steal)`. */
        public var startStealTargetSelection: () -> Unit = {}

        /** `MenuFrozenHelpBox(menu, msgId)`. */
        public var menuFrozenHelpBox: (msgId: Int) -> Unit = {}

        /** `GetUnitItemCount(unitId)`. */
        public var getUnitItemCount: (unitId: Int) -> Int = { 0 }

        /** `UnitRemoveItem(unitId, slot)`. */
        public var unitRemoveItem: (unitId: Int, slot: Int) -> Unit = { _, _ -> }

        /** `UnitAddItem(unitId, item)`. */
        public var unitAddItem: (unitId: Int, item: Int) -> Unit = { _, _ -> }

        /** `SetPartyGoldAmount(GetPartyGoldAmount() + delta)`. */
        public var addGold: (delta: Int) -> Unit = {}

        /** `BattleInitItemEffect(actorId, -1)`. */
        public var battleInitItemEffect: (actorId: Int, itemSlot: Int) -> Unit = { _, _ -> }

        /** `InitBattleUnit(&gBattleTarget, target); gBattleTarget.weapon = item; BattleApplyMiscAction()`. */
        public var applyStealMiscAction: (targetId: Int, item: Int) -> Unit = { _, _ -> }

        /** `EndAllMus()`. */
        public var endAllMus: () -> Unit = {}

        /** `BeginMapAnimForSteal()`. */
        public var beginMapAnimForSteal: () -> Unit = {}
    }

    /** Replaceable hooks for subsystems outside this file. */
    public val hooks: Hooks = Hooks()

    /**
     * Transcribed from src/bmitem.c: IsItemStealable
     * (not verified: no tracecall entry in `ram_trace_ch8_steal`)
     */
    public fun isItemStealable(item: Int): Boolean = hooks.getItemType(item) == ITYPE_ITEM

    /**
     * Transcribed from src/bmtarget.c: AddAsTarget_IfCanStealFrom
     * (not verified: no tracecall entry in `ram_trace_ch8_steal`)
     */
    public fun addAsTargetIfCanStealFrom(targetId: Int) {
        if ((targetId and FACTION_MASK) != FACTION_RED) return
        val actorSpd = units.bytes[units.unitOffset(active.unitId) + OFF_SPD].toInt() and 0xFF
        val targetOff = units.unitOffset(targetId)
        val targetSpd = units.bytes[targetOff + OFF_SPD].toInt() and 0xFF
        if (actorSpd < targetSpd) return

        for (slot in 0 until UNIT_ITEM_COUNT) {
            val item = units.item(targetId, slot)
            if (item == 0) return
            if (!isItemStealable(item)) continue
            val x = units.bytes[targetOff + OFF_X].toInt() and 0xFF
            val y = units.bytes[targetOff + OFF_Y].toInt() and 0xFF
            hooks.addTarget(x, y, targetId, 0)
            return
        }
    }

    /**
     * Ported from src/bmtarget.c: MakeTargetListForSteal
     */
    public fun makeTargetListForSteal(unitId: Int) {
        val off = units.unitOffset(unitId)
        val x = units.bytes[off + OFF_X].toInt() and 0xFF
        val y = units.bytes[off + OFF_Y].toInt() and 0xFF
        hooks.clearRangeMap()
        hooks.forEachAdjacentUnit(x, y) { targetId ->
            addAsTargetIfCanStealFrom(targetId)
        }
    }

    /**
     * Ported from src/bmmenu.c: StealCommandEffect
     */
    public fun stealCommandEffect(availability: Int): Int {
        if (availability == MENU_DISABLED) {
            hooks.menuFrozenHelpBox(MSG_INVENTORY_FULL)
            return UnitItemMenu.MENU_ACT_SND6B
        }
        hooks.clearBg0Bg1()
        makeTargetListForSteal(active.unitId)
        hooks.startStealTargetSelection()
        return UnitItemMenu.MENU_ACT_SKIPCURSOR or
            UnitItemMenu.MENU_ACT_END or
            UnitItemMenu.MENU_ACT_SND6A
    }

    /**
     * Transcribed from src/bmmenu.c: StealItemMenuCommand_Usability
     * (not verified: no tracecall entry in `ram_trace_ch8_steal`)
     */
    public fun stealItemMenuCommandUsability(slot: Int): Int {
        val item = units.item(active.action.targetIndex, slot)
        if (item == 0) return MENU_NOTSHOWN
        return if (isItemStealable(item)) MENU_ENABLED else MENU_DISABLED
    }

    /**
     * Transcribed from src/bmmenu.c: StealItemMenuCommand_Effect
     * (not verified: no tracecall entry in `ram_trace_ch8_steal`)
     */
    public fun stealItemMenuCommandEffect(availability: Int, slot: Int): Int {
        if (availability == MENU_DISABLED) {
            hooks.menuFrozenHelpBox(MSG_CANT_STEAL_WEAPON)
            return UnitItemMenu.MENU_ACT_SND6B
        }
        active.action.itemSlotIndex = slot
        active.action.unitActionType = UNIT_ACTION_STEAL
        return UnitItemMenu.MENU_ACT_SKIPCURSOR or
            UnitItemMenu.MENU_ACT_END or
            UnitItemMenu.MENU_ACT_SND6A or
            UnitItemMenu.MENU_ACT_CLEAR
    }

    /**
     * Ported from src/bmmind.c: ActionSteal
     */
    public fun actionSteal(): Int {
        val targetId = active.action.targetIndex
        val slot = active.action.itemSlotIndex
        val tOff = units.unitOffset(targetId)
        val state = units.state(targetId)
        if ((state and US_DROP_ITEM) != 0 && slot == hooks.getUnitItemCount(targetId) - 1) {
            val cleared = state and US_DROP_ITEM.inv()
            units.bytes[tOff + 0x0C] = (cleared and 0xFF).toByte()
            units.bytes[tOff + 0x0D] = ((cleared ushr 8) and 0xFF).toByte()
            units.bytes[tOff + 0x0E] = ((cleared ushr 16) and 0xFF).toByte()
            units.bytes[tOff + 0x0F] = ((cleared ushr 24) and 0xFF).toByte()
        }

        val item = units.item(targetId, slot)
        hooks.unitRemoveItem(targetId, slot)

        if (isGoldItem(item and 0xFF)) {
            hooks.addGold(hooks.getItemCost(item))
        } else {
            hooks.unitAddItem(active.action.subjectIndex, item)
        }

        hooks.battleInitItemEffect(active.action.subjectIndex, -1)
        hooks.applyStealMiscAction(targetId, item)
        hooks.endAllMus()
        hooks.beginMapAnimForSteal()
        return 0
    }

    private fun isGoldItem(idx: Int): Boolean = idx in GOLD_ITEMS

    /** Constants for `StealMenu`. */
    public companion object {
        /** `ITYPE_ITEM`. */
        public const val ITYPE_ITEM: Int = 9

        /** `FACTION_MASK` (`0xC0`). */
        public const val FACTION_MASK: Int = 0xC0

        /** `FACTION_RED`. */
        public const val FACTION_RED: Int = 0x80

        /** `UNIT_ITEM_COUNT`. */
        public const val UNIT_ITEM_COUNT: Int = 5

        /** `MENU_ENABLED`. */
        public const val MENU_ENABLED: Int = 1

        /** `MENU_DISABLED`. */
        public const val MENU_DISABLED: Int = 2

        /** `MENU_NOTSHOWN`. */
        public const val MENU_NOTSHOWN: Int = 3

        /** `US_DROP_ITEM`. */
        public const val US_DROP_ITEM: Int = 1 shl 12

        /** `UNIT_ACTION_STEAL` (`0x06`). */
        public const val UNIT_ACTION_STEAL: Int = 0x06

        /** Help box msg ID for full inventory (`0x862`). */
        public const val MSG_INVENTORY_FULL: Int = 0x862

        /** Help box msg ID for unstealable weapon/magic/staff (`0x855`). */
        public const val MSG_CANT_STEAL_WEAPON: Int = 0x855

        private val GOLD_ITEMS: Set<Int> = setOf(
            0x77, // ITEM_1G
            0x78, // ITEM_5G
            0x79, // ITEM_10G
            0x7B, // ITEM_50G
            0x7C, // ITEM_100G
            0x7D, // ITEM_150G
            0x7E, // ITEM_200G
            0x7F, // ITEM_3000G
            0x80, // ITEM_5000G
        )

        private const val OFF_X: Int = 0x10
        private const val OFF_Y: Int = 0x11
        private const val OFF_SPD: Int = 0x16
    }
}
