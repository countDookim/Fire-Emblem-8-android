package fe8.game.bm

import fe8.data.GameDatabase
import fe8.domain.Faction
import fe8.domain.GameUnit
import fe8.domain.item.ItemRules

/**
 * Consumable item usability, dispatch, and execution (`src/bmitemuse.c`, `src/bmusemind.c`,
 * `src/mapanim_spellassoc.c`, `C14-item-p3`).
 */
public class ItemUse(
    private val units: UnitTable,
    private val active: ActiveUnit,
    private val items: ItemInfo,
    private val database: GameDatabase? = null,
) {
    private val scratchUnit: GameUnit = GameUnit(1, Faction.BLUE)

    private fun syncHpScratch(unitId: Int): GameUnit {
        val off = units.unitOffset(unitId)
        scratchUnit.maxHp = units.bytes[off + OFF_MAX_HP].toInt() and 0xFF
        scratchUnit.currentHp = units.bytes[off + OFF_CUR_HP].toInt() and 0xFF
        return scratchUnit
    }
    /** Battle actor/target fields touched by item effects. */
    public var actorHasItemEffectTarget: Int = 0
    /** `actorWeaponBefore`. */
    public var actorWeaponBefore: Int = 0
    /** `targetStatusOut`. */
    public var targetStatusOut: Int = -1
    /** `lastHpChange`. */
    public var lastHpChange: Int = 0

    /** Hooks to external staff/map-anim/battle subsystems outside `ItemUse`. */
    public class Hooks {
        /** `clearBg0Bg1`. */
        public var clearBg0Bg1: () -> Unit = {}
        /** `endFaceById`. */
        public var endFaceById: (slot: Int) -> Unit = {}
        /** `doUseHealStaff`. */
        public var doUseHealStaff: (unitId: Int, ranged: Boolean) -> Unit = { _, _ -> }
        /** `battleInitItemEffect`. */
        public var battleInitItemEffect: (unitId: Int, slot: Int) -> Unit = { _, _ -> }
        /** `battleApplyItemEffect`. */
        public var battleApplyItemEffect: () -> Unit = {}
        /** `beginBattleAnimations`. */
        public var beginBattleAnimations: () -> Unit = {}
        /** `execStandardHeal`. */
        public var execStandardHeal: () -> Unit = {}
        /** `setUnitStatus`. */
        public var setUnitStatus: (unitId: Int, status: Int) -> Unit = { _, _ -> }
        /** `newMapAnimEffectAnimator`. */
        public var newMapAnimEffectAnimator: (
            unitId: Int,
            sheetPtr: Int,
            palPtr: Int,
            sfxId: Int,
        ) -> Unit = { _, _, _, _ -> }
    }

    /** Replaceable hooks for subsystems outside this file. */
    public val hooks: Hooks = Hooks()

    /**
     * Partially ported from src/bmitemuse.c: CanUnitUseItem
     * (unexercised: `IA_STAFF` delegation to `CanUnitUseStaff` and non-heal items return false until captured).
     */
    public fun canUnitUseItem(unitId: Int, item: Int): Boolean {
        val db = database
        if (db != null) {
            return ItemRules.canUseItem(syncHpScratch(unitId), item and 0xFF, db)
        }
        if ((items.getItemAttributes(item) and UnitItemMenu.IA_STAFF) != 0) {
            return false
        }
        return when (items.getItemIndex(item)) {
            ITEM_VULNERARY, ITEM_ELIXIR -> canUnitUseHealItem(unitId)
            else -> false
        }
    }

    /**
     * Ported from src/bmitemuse.c: CanUnitUseHealItem
     *
     * True iff the unit's current HP is strictly below its max HP.
     */
    public fun canUnitUseHealItem(unitId: Int): Boolean =
        ItemRules.canUseHealItem(syncHpScratch(unitId))

    /**
     * Partially ported from src/bmitemuse.c: DoItemUse
     * (unexercised: non-heal staff/trap/dance-ring arms fall through to hooks/default).
     */
    public fun doItemUse(unitId: Int, item: Int) {
        hooks.clearBg0Bg1()
        hooks.endFaceById(0)
        when (items.getItemIndex(item)) {
            ITEM_STAFF_HEAL, ITEM_STAFF_MEND, ITEM_STAFF_RECOVER ->
                hooks.doUseHealStaff(unitId, false)
            ITEM_STAFF_PHYSIC ->
                hooks.doUseHealStaff(unitId, true)
            else -> setItemUseAction(unitId)
        }
    }

    /**
     * Ported from src/bmitemuse.c: SetItemUseAction
     *
     * Sets `gActionData.unitActionType = UNIT_ACTION_USE_ITEM (0x1A)`.
     */
    public fun setItemUseAction(@Suppress("UNUSED_PARAMETER") unitId: Int) {
        active.action.unitActionType = UNIT_ACTION_USE_ITEM
    }

    /**
     * Partially ported from src/bmusemind.c: ActionStaffDoorChestUseItem
     * (unexercised: only `ITEM_VULNERARY` and heal-staff arms are dispatched).
     */
    public fun actionStaffDoorChestUseItem() {
        val unitId = active.action.subjectIndex
        val slot = active.action.itemSlotIndex
        val itemId = items.getItemIndex(units.item(unitId, slot))
        actorHasItemEffectTarget = 0
        when (itemId) {
            ITEM_STAFF_HEAL, ITEM_STAFF_MEND, ITEM_STAFF_RECOVER, ITEM_STAFF_PHYSIC ->
                hooks.execStandardHeal()
            ITEM_VULNERARY ->
                execVulneraryItem(VULNERARY_HEAL_AMOUNT)
            else -> Unit
        }
    }

    /**
     * Ported from src/bmusemind.c: ExecVulneraryItem
     *
     * Heals the subject by [amount] clamped to max HP, records negative `hpChange`,
     * sets `weaponBefore = ITEM_VULNERARY`, applies the item effect, and begins animations.
     */
    public fun execVulneraryItem(amount: Int) {
        val unitId = active.action.subjectIndex
        val slot = active.action.itemSlotIndex
        hooks.battleInitItemEffect(unitId, slot)
        val off = units.unitOffset(unitId)
        val gu = syncHpScratch(unitId)
        lastHpChange = ItemRules.applyHealItem(gu, amount)
        units.bytes[off + OFF_CUR_HP] = gu.currentHp.toByte()
        actorWeaponBefore = ITEM_VULNERARY
        hooks.battleApplyItemEffect()
        hooks.beginBattleAnimations()
    }

    /**
     * Ported from src/bmusemind.c: AfterItemUse_SetTargetStatus
     *
     * Applies `gBattleTarget.statusOut` to `gActionData.targetIndex` if non-negative and resets
     * `statusOut` back to `-1`.
     */
    public fun afterItemUseSetTargetStatus() {
        if (targetStatusOut < 0) return
        hooks.setUnitStatus(active.action.targetIndex, targetStatusOut)
        targetStatusOut = -1
    }

    /**
     * Ported from src/mapanim_spellassoc.c: MapAnimCallSpellAssocVulenrary
     *
     * Spawns the Vulnerary heal effect animator on [targetUnitId] with sheet `0x089AF950`,
     * palette `0x089AFF78`, and SFX `0x89`.
     */
    public fun mapAnimCallSpellAssocVulenrary(targetUnitId: Int) {
        hooks.newMapAnimEffectAnimator(
            targetUnitId,
            VULNERARY_EFFECT_SHEET_PTR,
            VULNERARY_EFFECT_PAL_PTR,
            VULNERARY_EFFECT_SFX,
        )
    }

    /** Constants for `ItemUse`. */
    public companion object {
        /** `UNIT_ACTION_USE_ITEM`. */
        public const val UNIT_ACTION_USE_ITEM: Int = 0x1A
        /** `ITEM_STAFF_HEAL`. */
        public const val ITEM_STAFF_HEAL: Int = 0x4B
        /** `ITEM_STAFF_MEND`. */
        public const val ITEM_STAFF_MEND: Int = 0x4C
        /** `ITEM_STAFF_RECOVER`. */
        public const val ITEM_STAFF_RECOVER: Int = 0x4D
        /** `ITEM_STAFF_PHYSIC`. */
        public const val ITEM_STAFF_PHYSIC: Int = 0x4E
        /** `ITEM_VULNERARY`. */
        public const val ITEM_VULNERARY: Int = 0x6C
        /** `ITEM_ELIXIR`. */
        public const val ITEM_ELIXIR: Int = 0x6D
        /** `VULNERARY_HEAL_AMOUNT`. */
        public const val VULNERARY_HEAL_AMOUNT: Int = 10

        /** `VULNERARY_EFFECT_SHEET_PTR`. */
        public const val VULNERARY_EFFECT_SHEET_PTR: Int = 0x089AF950
        /** `VULNERARY_EFFECT_PAL_PTR`. */
        public const val VULNERARY_EFFECT_PAL_PTR: Int = 0x089AFF78
        /** `VULNERARY_EFFECT_SFX`. */
        public const val VULNERARY_EFFECT_SFX: Int = 0x89

        private const val OFF_MAX_HP: Int = 0x12
        private const val OFF_CUR_HP: Int = 0x13
    }
}
