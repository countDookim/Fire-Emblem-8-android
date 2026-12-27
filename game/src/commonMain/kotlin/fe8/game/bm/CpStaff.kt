package fe8.game.bm

/**
 * Enemy/ally AI staff evaluation helpers (`src/cp_staff.c`).
 *
 * Implements the staff dispatch table (`sAiStaffFuncLut`), [getAiStaffFuncIndex], [aiTryDoStaff],
 * and [aiStaffHealMendRecover] with hookable collaborators so callers can plug in battle-map
 * movement, magic-seal, and item-rank checks with zero steady-state allocation.
 */
public class CpStaff(
    /** Callback facade bridging AI staff evaluation to unit, item, and map subsystems. */
    public val hooks: Hooks = Hooks(),
) {
    /** External callbacks for `src/cp_staff.c`. */
    public class Hooks {
        /** `CanUnitUseStaff(gActiveUnit, item)`. */
        public var canUnitUseStaff: (item: Int) -> Boolean = { false }

        /** `GetItemAttributes(item)`. */
        public var itemAttributes: (item: Int) -> Int = { 0 }

        /** `GetItemRequiredExp(item)`. */
        public var itemRequiredExp: (item: Int) -> Int = { 0 }

        /** `gActiveUnit->statusIndex`. */
        public var activeUnitStatus: () -> Int = { 0 }

        /** `gActiveUnit->items[slot]`. */
        public var activeUnitItem: (slot: Int) -> Int = { 0 }

        /** `gAiDecision.actionPerformed` getter. */
        public var decisionPerformed: () -> Boolean = { false }

        /** `AiSetDecision(x, y, AI_ACTION_STAFF, targetId, itemIdx, 0, 0)`. */
        public var setStaffDecision: (x: Int, y: Int, targetId: Int, itemIdx: Int) -> Unit =
            { _, _, _, _ -> }

        /** `gAiState.unk7C` (explicit HP% heal threshold override). */
        public var aiHealThreshold: () -> Int = { 0 }

        /** `gAiState.flags & AI_FLAG_BERSERKED`. */
        public var isBerserked: () -> Boolean = { false }

        /** `gBmMapSize.x` and `gBmMapSize.y`. */
        public var mapWidth: () -> Int = { 0 }

        /** `gBmMapSize.y`. */
        public var mapHeight: () -> Int = { 0 }

        /** `gBmMapMovement[y][x]`. */
        public var movementAt: (x: Int, y: Int) -> Int = { _, _ -> 0xFF }

        /** `gBmMapUnit[y][x]`. */
        public var unitIdAt: (x: Int, y: Int) -> Int = { _, _ -> 0 }

        /** `gActiveUnitId`. */
        public var activeUnitId: () -> Int = { 0 }

        /** Whether the target unit has `AI_UNIT_FLAG_0`. */
        public var hasHealTargetFlag: (unitId: Int) -> Boolean = { false }

        /** `GetUnitCurrentHp(unit)`. */
        public var unitCurrentHp: (unitId: Int) -> Int = { 0 }

        /** `GetUnitMaxHp(unit)`. */
        public var unitMaxHp: (unitId: Int) -> Int = { 1 }

        /** `GetAiSafestAccessibleAdjacentPosition(x, y, &out)` returning packed `(x, y)` or `-1`. */
        public var safestAdjacentPos: (x: Int, y: Int) -> Int = { _, _ -> -1 }

        /** Optional dispatch override for non-Heal/Mend/Recover staff handlers. */
        public var dispatchStaff: (funcIndex: Int, itemIdx: Int, isEnemy: ((Int) -> Boolean)?) -> Unit =
            { _, _, _ -> }
    }

    /**
     * Partially ported from src/cp_staff.c: GetAiStaffFuncIndex (unexercised: `!CanUnitUseStaff`
     * and non-Mend staff entries)
     *
     * Returns the index into `sAiStaffFuncLut` for [item], or `-1` if the active unit cannot use
     * it or no AI handler is registered. Verified against `ram_trace_ai_staff` (returns `1` for
     * `ITEM_STAFF_MEND` `0x4C`).
     */
    public fun getAiStaffFuncIndex(item: Int): Int {
        if (!hooks.canUnitUseStaff(item)) return -1
        val itemId = item and 0xFF
        for (i in STAFF_FUNC_ITEM_IDS.indices) {
            if (STAFF_FUNC_ITEM_IDS[i] == itemId) return i
        }
        return -1
    }

    /**
     * Partially ported from src/cp_staff.c: AiTryDoStaff (unexercised: silenced unit return and
     * `actionPerformed != 0` wexp update)
     *
     * Scans the active unit's inventory for usable staves with required WExp `>= exp`, dispatching
     * each matching handler in `sAiStaffFuncLut`. Verified against `ram_trace_ai_staff` (24
     * calls in Ch6 Turn 1 Enemy Phase).
     */
    public fun aiTryDoStaff(isEnemy: ((Int) -> Boolean)? = null): Boolean {
        if (hooks.activeUnitStatus() == UNIT_STATUS_SILENCED) {
            return hooks.decisionPerformed()
        }
        var minExp = 0
        for (slot in 0 until UNIT_ITEM_COUNT) {
            val item = hooks.activeUnitItem(slot)
            if (item == 0) break
            if ((hooks.itemAttributes(item) and IA_STAFF) == 0) continue
            val reqExp = hooks.itemRequiredExp(item)
            if (reqExp < minExp) continue
            val funcIndex = getAiStaffFuncIndex(item)
            if (funcIndex == -1) continue
            if (funcIndex in HEAL_MEND_RECOVER_INDICES) {
                aiStaffHealMendRecover(slot, isEnemy)
            } else {
                hooks.dispatchStaff(funcIndex, slot, isEnemy)
            }
            if (hooks.decisionPerformed()) {
                minExp = reqExp
            }
        }
        return hooks.decisionPerformed()
    }

    /**
     * Partially ported from src/cp_staff.c: AiStaffHealMendRecover (unexercised: explicit
     * `aiHealThreshold != 0` override and berserked ally-enemy filter; map-prep calls
     * `sub_803C490`, `GenerateMagicSealMap(-1)`, and `MarkMovementMapEdges()` at
     * `src/cp_staff.c:175-179` are omitted and expected to be prepared by the caller)
     *
     * Searches reachable map tiles for the lowest HP-percentage eligible ally and sets an
     * `AI_ACTION_STAFF` decision when one is found. Verified against `ram_trace_ai_staff` (no
     * wounded ally in range) and `ram_trace_ai_staff_positive` (`f8146..8147`, setting decision
     * `(3, 11)` targeting `0x8F` with Mend slot `0`).
     */
    public fun aiStaffHealMendRecover(itemIdx: Int, isEnemy: ((Int) -> Boolean)? = null) {
        var lowestHpPerc = 100
        var xDecision = -1
        var yDecision = -1
        var targetId = 0
        val threshold = hooks.aiHealThreshold()
        if (threshold != 0) lowestHpPerc = threshold
        val berserked = hooks.isBerserked()
        val activeId = hooks.activeUnitId()

        for (iy in hooks.mapHeight() - 1 downTo 0) {
            for (ix in hooks.mapWidth() - 1 downTo 0) {
                if (hooks.movementAt(ix, iy) > MAP_MOVEMENT_MAX) continue
                val uid = hooks.unitIdAt(ix, iy)
                if (uid == 0 || uid == activeId) continue
                if (!berserked && isEnemy != null && isEnemy(uid)) continue
                if (threshold == 0 && !hooks.hasHealTargetFlag(uid)) continue
                val maxHp = hooks.unitMaxHp(uid)
                if (maxHp <= 0) continue
                val hpPerc = (hooks.unitCurrentHp(uid) * 100) / maxHp
                if (hpPerc <= lowestHpPerc) {
                    val pos = hooks.safestAdjacentPos(ix, iy)
                    if (pos != -1) {
                        lowestHpPerc = hpPerc
                        xDecision = pos and 0xFF
                        yDecision = (pos ushr 8) and 0xFF
                        targetId = uid
                    }
                }
            }
        }
        if (xDecision != -1) {
            hooks.setStaffDecision(xDecision, yDecision, targetId, itemIdx)
        }
    }

    /** Constants matching `src/cp_staff.c` and `include/constants/items.h`. */
    public companion object {
        /** `IA_STAFF` item attribute bit. */
        public const val IA_STAFF: Int = 0x00000004

        /** `UNIT_ITEM_COUNT`. */
        public const val UNIT_ITEM_COUNT: Int = 5

        /** `UNIT_STATUS_SILENCED`. */
        public const val UNIT_STATUS_SILENCED: Int = 3

        /** `MAP_MOVEMENT_MAX`. */
        public const val MAP_MOVEMENT_MAX: Int = 120

        /** `sAiStaffFuncLut` item IDs in table order. */
        private val STAFF_FUNC_ITEM_IDS: IntArray = intArrayOf(
            0x4B, // ITEM_STAFF_HEAL
            0x4C, // ITEM_STAFF_MEND
            0x4D, // ITEM_STAFF_RECOVER
            0x4E, // ITEM_STAFF_PHYSIC
            0x4F, // ITEM_STAFF_FORTIFY
            0x50, // ITEM_STAFF_WARP
            0x51, // ITEM_STAFF_RESCUE
            0x52, // ITEM_STAFF_RESTORE
            0x53, // ITEM_STAFF_SILENCE
            0x54, // ITEM_STAFF_SLEEP
            0x55, // ITEM_STAFF_BERSERK
            0x56, // ITEM_STAFF_BARRIER
        )

        /** Indices in `sAiStaffFuncLut` handled by [aiStaffHealMendRecover]. */
        private val HEAL_MEND_RECOVER_INDICES: IntRange = 0..2
    }
}
