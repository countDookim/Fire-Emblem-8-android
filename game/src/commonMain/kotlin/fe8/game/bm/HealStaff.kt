package fe8.game.bm

/**
 * Staff menu entry and standard heal execution ported from `src/bmmenu.c`, `src/bmitem.c`, and
 * `src/bmusemind.c` (`C14-heal-p1`).
 */
public class HealStaff(
    private val units: UnitTable,
    private val active: ActiveUnit,
) {
    /** Hooks to external item/UI/battle-effect subsystems. */
    public class Hooks {
        /** `GetItemType(item)`. */
        public var getItemType: (item: Int) -> Int = { 0 }

        /** `GetItemAttributes(item)`. */
        public var getItemAttributes: (item: Int) -> Int = { 0 }

        /** `CanUnitUseItem(unitId, item)`. */
        public var canUnitUseItem: (unitId: Int, item: Int) -> Boolean = { _, _ -> false }

        /** `IsUnitMagicSealed(unitId)`. */
        public var isUnitMagicSealed: (unitId: Int) -> Boolean = { false }

        /** `GetUnitPower(unitId)`. */
        public var getUnitPower: (unitId: Int) -> Int = { 0 }

        /** `ResetIconGraphics()`. */
        public var resetIconGraphics: () -> Unit = {}

        /** `LoadIconPalettes(palId)`. */
        public var loadIconPalettes: (palId: Int) -> Unit = {}

        /** `StartStaffItemSelectMenu()`. */
        public var startStaffItemSelectMenu: () -> Unit = {}

        /** `MenuFrozenHelpBox(msgId)`. */
        public var menuFrozenHelpBox: (msgId: Int) -> Unit = {}

        /** `StartFace(slot, portraitId, x, y, disp)`. */
        public var startFace: (slot: Int, portraitId: Int, x: Int, y: Int, disp: Int) -> Unit =
            { _, _, _, _, _ -> }

        /** `GetUnitPortraitId(unitId)`. */
        public var getUnitPortraitId: (unitId: Int) -> Int = { 0 }

        /** `SetFaceBlinkControlById(slot, control)`. */
        public var setFaceBlinkControlById: (slot: Int, control: Int) -> Unit = { _, _ -> }

        /** `ForceMenuItemPanel(unitId, x, y)`. */
        public var forceMenuItemPanel: (unitId: Int, x: Int, y: Int) -> Unit = { _, _, _ -> }

        /** `BattleInitItemEffect(unitId, itemSlot)`. */
        public var battleInitItemEffect: (unitId: Int, itemSlot: Int) -> Unit = { _, _ -> }

        /** `BattleInitItemEffectTarget(targetId)`. */
        public var battleInitItemEffectTarget: (targetId: Int) -> Unit = {}

        /** `BattleApplyItemEffect()`. */
        public var battleApplyItemEffect: () -> Unit = {}

        /** `BeginBattleAnimations()`. */
        public var beginBattleAnimations: () -> Unit = {}
    }

    /** Replaceable hooks for subsystems outside this class. */
    public val hooks: Hooks = Hooks()

    /**
     * Ported from src/bmmenu.c: StaffCommandUsability
     */
    public fun staffCommandUsability(): Int {
        if ((units.state(active.unitId) and US_HAS_MOVED) != 0) {
            return MENU_NOTSHOWN
        }
        for (slot in 0 until UNIT_ITEM_COUNT) {
            val item = units.item(active.unitId, slot)
            if (item == 0) break
            if (hooks.getItemType(item) != ITYPE_STAFF) continue
            if (!hooks.canUnitUseItem(active.unitId, item)) continue
            return if (hooks.isUnitMagicSealed(active.unitId)) {
                MENU_DISABLED
            } else {
                MENU_ENABLED
            }
        }
        return MENU_NOTSHOWN
    }

    /**
     * Ported from src/bmmenu.c: StaffCommandEffect
     */
    public fun staffCommandEffect(availability: Int): Int {
        if (availability == MENU_DISABLED) {
            hooks.menuFrozenHelpBox(MSG_SILENCED_STAFF)
            return UnitItemMenu.MENU_ACT_SND6B
        }
        hooks.resetIconGraphics()
        hooks.loadIconPalettes(4)
        hooks.startStaffItemSelectMenu()
        hooks.startFace(0, hooks.getUnitPortraitId(active.unitId), 0xB0, 0x0C, 2)
        hooks.setFaceBlinkControlById(0, 5)
        hooks.forceMenuItemPanel(active.unitId, 0x0F, 0x0B)
        return UnitItemMenu.MENU_ACT_SKIPCURSOR or
            UnitItemMenu.MENU_ACT_END or
            UnitItemMenu.MENU_ACT_SND6A or
            UnitItemMenu.MENU_ACT_CLEAR
    }

    /**
     * Ported from src/bmitem.c: GetUnitItemHealAmount
     */
    public fun getUnitItemHealAmount(unitId: Int, item: Int): Int {
        var result = when (item and 0xFF) {
            ITEM_STAFF_HEAL, ITEM_STAFF_PHYSIC, ITEM_STAFF_FORTIFY,
            ITEM_VULNERARY, ITEM_VULNERARY_2,
            -> 10
            ITEM_STAFF_MEND -> 20
            ITEM_STAFF_RECOVER, ITEM_ELIXIR -> 80
            else -> 0
        }
        if ((hooks.getItemAttributes(item) and IA_STAFF) != 0) {
            result += hooks.getUnitPower(unitId)
            if (result > 80) result = 80
        }
        return result
    }

    /**
     * Ported from src/bmusemind.c: ExecStandardHeal
     *
     * Initializes battle item effect state, computes heal amount, adds clamped HP to target,
     * and returns the signed HP change (`before - after`, negative when healing).
     */
    public fun execStandardHeal(): Int {
        val subjectId = active.action.subjectIndex
        val targetId = active.action.targetIndex
        val slot = active.action.itemSlotIndex
        hooks.battleInitItemEffect(subjectId, slot)
        hooks.battleInitItemEffectTarget(targetId)
        val item = units.item(subjectId, slot)
        val amount = getUnitItemHealAmount(subjectId, item)
        val tOff = units.unitOffset(targetId)
        val beforeHp = units.bytes[tOff + OFF_CUR_HP].toInt() and 0xFF
        val maxHp = units.bytes[tOff + OFF_MAX_HP].toInt() and 0xFF
        val afterHp = (beforeHp + amount).coerceAtMost(maxHp)
        units.bytes[tOff + OFF_CUR_HP] = afterHp.toByte()
        hooks.battleApplyItemEffect()
        hooks.beginBattleAnimations()
        return beforeHp - afterHp
    }

    /** Constants for `HealStaff`. */
    public companion object {
        /** `MENU_ENABLED`. */
        public const val MENU_ENABLED: Int = 1

        /** `MENU_DISABLED`. */
        public const val MENU_DISABLED: Int = 2

        /** `MENU_NOTSHOWN`. */
        public const val MENU_NOTSHOWN: Int = 3

        /** `US_HAS_MOVED`. */
        public const val US_HAS_MOVED: Int = 0x40

        /** `UNIT_ITEM_COUNT`. */
        public const val UNIT_ITEM_COUNT: Int = 5

        /** `ITYPE_STAFF`. */
        public const val ITYPE_STAFF: Int = 4

        /** `IA_STAFF`. */
        public const val IA_STAFF: Int = 0x04

        /** `ITEM_STAFF_HEAL`. */
        public const val ITEM_STAFF_HEAL: Int = 0x4B

        /** `ITEM_STAFF_MEND`. */
        public const val ITEM_STAFF_MEND: Int = 0x4C

        /** `ITEM_STAFF_RECOVER`. */
        public const val ITEM_STAFF_RECOVER: Int = 0x4D

        /** `ITEM_STAFF_PHYSIC`. */
        public const val ITEM_STAFF_PHYSIC: Int = 0x4E

        /** `ITEM_STAFF_FORTIFY`. */
        public const val ITEM_STAFF_FORTIFY: Int = 0x4F

        /** `ITEM_VULNERARY`. */
        public const val ITEM_VULNERARY: Int = 0x6C

        /** `ITEM_ELIXIR`. */
        public const val ITEM_ELIXIR: Int = 0x6D

        /** `ITEM_VULNERARY_2`. */
        public const val ITEM_VULNERARY_2: Int = 0x7A

        /** Silenced staff error msg id. */
        public const val MSG_SILENCED_STAFF: Int = 0x851

        private const val OFF_MAX_HP: Int = 0x12
        private const val OFF_CUR_HP: Int = 0x13
    }
}
