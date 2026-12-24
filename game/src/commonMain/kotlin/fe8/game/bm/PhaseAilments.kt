package fe8.game.bm

import gbafe.proc.Proc

/**
 * Phase-start ailment and terrain-healing helpers of `src/bmusailment.c` (`EP1b-heal`).
 *
 * Manages target iteration for `gProcScr_TerrainHealDisplay`, applying HP/status updates to
 * [units] and recording battle actor preview state through [hooks].
 */
public class PhaseAilments(
    private val units: UnitTable,
    private val targets: SelectTargets,
    private val maxHp: (id: Int) -> Int,
    /** Callbacks bridging terrain-heal display functions to map/battle subsystems. */
    public val hooks: Hooks = Hooks(),
) {
    /** Mutable state for `struct UnknownBMUSAilmentProc` (`+0x4C` target index). */
    public class State {
        /** `unk_4C`: current index into [SelectTargets]. */
        public var index: Int = 0
    }

    /** External callbacks used by the terrain-heal display functions. */
    public class Hooks {
        /** `SetUnitStatus(unit, status)` / `StartStatusHealEffect(unit, proc)`. */
        public var startStatusHealEffect: (unitId: Int, proc: Proc) -> Unit = { _, _ -> }

        /** `HideUnitSprite(unit)`. */
        public var hideUnitSprite: (unitId: Int) -> Unit = {}

        /** `ShowUnitSprite(unit)`. */
        public var showUnitSprite: (unitId: Int) -> Unit = {}

        /** `EndAllMus()`. */
        public var endAllMus: () -> Unit = {}

        /** `UnitKill(unit)` when HP drops to 0. */
        public var unitKill: (unitId: Int) -> Unit = {}

        /** `DropRescueOnDeath(proc, unit)`. */
        public var dropRescueOnDeath: (proc: Proc, unitId: Int) -> Unit = { _, _ -> }

        /** `BattleInitItemEffect(unit, -1)`. */
        public var battleInitItemEffect: (unitId: Int, itemSlot: Int) -> Unit = { _, _ -> }

        /** `BattleHitTerminate()`. */
        public var battleHitTerminate: () -> Unit = {}

        /** `BeginBattleAnimations()`. */
        public var beginBattleAnimations: () -> Unit = {}

        /** `gActionData.subjectIndex`. */
        public var actionSubjectIndex: () -> Int = { 0 }

        /** `gBattleActor.weapon` / `weaponBefore` setter. */
        public var setBattleActorWeapon: (weapon: Int) -> Unit = {}

        /** `gBattleActor.hpInitial` getter. */
        public var battleActorHpInitial: () -> Int = { 0 }

        /** `gBattleActor.unit.curHP` getter. */
        public var battleActorHp: () -> Int = { 0 }

        /** `gBattleActor.unit.curHP` setter. */
        public var setBattleActorHp: (hp: Int) -> Unit = {}

        /** `gBattleHitIterator->hpChange` setter. */
        public var setBattleHitHpChange: (hpChange: Int) -> Unit = {}
    }

    private fun stateOf(proc: Proc): State = proc.state as State

    private fun addHpClamped(unitId: Int, delta: Int) {
        val off = units.unitOffset(unitId) + OFF_CUR_HP
        var hp = (units.bytes[off].toInt() and 0xFF) + delta
        val cap = maxHp(unitId)
        if (hp > cap) hp = cap
        if (hp < 0) hp = 0
        units.bytes[off] = hp.toByte()
    }

    /**
     * Partially ported from src/bmusailment.c: ApplyHazardHealing (unexercised: `status >= 0`
     * clear and `curHP <= 0` death/drop-rescue branches)
     *
     * Applies [hp] delta (and clears status if [status] >= 0) to [unitId], killing the unit and
     * dropping any rescuee if HP reaches 0. Verified against `ram_trace_phase_terrain_heal`
     * step 1953 (Franz HP `15 -> 19`).
     */
    public fun applyHazardHealing(proc: Proc, unitId: Int, hp: Int, status: Int) {
        if (status >= 0) {
            units.setUnitStatus(unitId, status)
        }
        addHpClamped(unitId, hp)
        if (units.currentHp(unitId) <= 0) {
            hooks.unitKill(unitId)
        }
        hooks.dropRescueOnDeath(proc, unitId)
    }

    /**
     * Ported from src/bmusailment.c: BeginUnitHealAnim
     *
     * Prepares the item-effect battle preview for a terrain heal of [hp] on [unitId], setting
     * `ITEM_VULNERARY` (0x6C) as actor weapon and recording negative `hpChange`. Verified against
     * `ram_trace_phase_terrain_heal` step 1773 (`hpInitial=15`, `curHP=19`, `hpChange=-4`).
     */
    public fun beginUnitHealAnim(unitId: Int, hp: Int) {
        hooks.battleInitItemEffect(unitId, -1)
        hooks.setBattleActorWeapon(ITEM_VULNERARY)
        val initial = hooks.battleActorHpInitial()
        val max = maxHp(unitId)
        val next = (hooks.battleActorHp() + hp).coerceAtMost(max)
        hooks.setBattleActorHp(next)
        hooks.setBattleHitHpChange((initial - next).toByte().toInt())
        hooks.battleHitTerminate()
        hooks.beginBattleAnimations()
    }

    /**
     * Partially ported from src/bmusailment.c: TerrainHealDisplay_Display (unexercised:
     * `extra < 0` status-heal branch)
     *
     * Starts either the status-heal overlay (`extra < 0`) or the terrain HP-heal animation
     * (`extra >= 0`) for the current target index in [proc]. Verified against
     * `ram_trace_phase_terrain_heal` step 1773.
     */
    public fun terrainHealDisplayDisplay(proc: Proc) {
        val idx = stateOf(proc).index
        val unitId = targets.targetUid(idx)
        val extra = targets.targetExtra(idx)
        if (extra < 0) {
            hooks.startStatusHealEffect(unitId, proc)
        } else {
            hooks.hideUnitSprite(unitId)
            beginUnitHealAnim(unitId, extra)
        }
    }

    /**
     * Partially ported from src/bmusailment.c: FinishDamageDisplay (unexercised: `curHP == 0`
     * death skip)
     *
     * Ends active MUs and restores the acting unit's map sprite if its battle-actor HP is non-zero.
     */
    public fun finishDamageDisplay() {
        hooks.endAllMus()
        if (hooks.battleActorHp() != 0) {
            hooks.showUnitSprite(hooks.actionSubjectIndex())
        }
    }

    /**
     * Partially ported from src/bmusailment.c: TerrainHealDisplay_Next (unexercised: `extra < 0`
     * status-heal branch)
     *
     * Commits the current target's terrain heal to the unit struct and advances `proc->unk_4C`.
     * Verified against `ram_trace_phase_terrain_heal` step 1953 (`15 -> 19`, `index 0 -> 1`).
     */
    public fun terrainHealDisplayNext(proc: Proc) {
        val state = stateOf(proc)
        val idx = state.index
        val unitId = targets.targetUid(idx)
        val extra = targets.targetExtra(idx)
        if (extra < 0) {
            applyHazardHealing(proc, unitId, 0, 0)
        } else {
            applyHazardHealing(proc, unitId, extra, -1)
        }
        state.index++
    }

    /** Constants for terrain-heal item effects and unit struct offsets. */
    public companion object {
        /** `ITEM_VULNERARY` (include/constants/items.h). */
        public const val ITEM_VULNERARY: Int = 0x6C

        /** `struct Unit.curHP` offset. */
        private const val OFF_CUR_HP = 0x13
    }
}
