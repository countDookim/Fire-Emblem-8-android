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

        /** `gBattleHitIterator->info |= flag` setter. */
        public var orBattleHitInfo: (flag: Int) -> Unit = {}

        /** `BeginMapAnimForPoisonDmg()`. */
        public var beginMapAnimForPoisonDmg: () -> Unit = {}

        /** `gPlaySt.chapterVisionRange`. */
        public var chapterVisionRange: () -> Int = { 0 }

        /** `RenderBmMapOnBg2()`. */
        public var renderBmMapOnBg2: () -> Unit = {}

        /** `CheckForWaitEvents()`. */
        public var checkForWaitEvents: () -> Boolean = { false }

        /** `RunWaitEvents()`. */
        public var runWaitEvents: () -> Unit = {}

        /** `RefreshUnitSprites()`. */
        public var refreshUnitSprites: () -> Unit = {}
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

    /**
     * Transcribed from src/bmusailment.c: RenderMapForFogFadeIfUnitDied (not verified: unit.curHP
     * is still 1 at f19764 when BeginUnitPoisonDamageAnim calls it, so RenderBmMapOnBg2 never
     * executes in ram_trace_phase_poison_decay)
     *
     * Re-renders the map onto BG2 when [unitId] has 0 HP in a fog-of-war chapter.
     */
    public fun renderMapForFogFadeIfUnitDied(unitId: Int) {
        if (units.currentHp(unitId) == 0 && hooks.chapterVisionRange() != 0) {
            hooks.renderBmMapOnBg2()
        }
    }

    /**
     * Partially ported from src/bmusailment.c: BeginUnitPoisonDamageAnim (unexercised: non-fatal
     * poison tick where clamped HP > 0)
     *
     * Prepares the item-effect battle preview for poison [damage] on [unitId], clamping actor HP
     * at 0, setting `BATTLE_HIT_INFO_FINISHES` on fatal ticks, starting the poison map animation,
     * and refreshing fog BG2 if the unit died. Verified against `ram_trace_phase_poison_decay`
     * (`f19764`, `GREEN[2]` `1 -> 0 HP`, `damage=2`, fatal).
     */
    public fun beginUnitPoisonDamageAnim(unitId: Int, damage: Int) {
        hooks.battleInitItemEffect(unitId, -1)
        val initial = hooks.battleActorHpInitial()
        var next = hooks.battleActorHp() - damage
        if (next < 0) next = 0
        hooks.setBattleActorHp(next)
        hooks.setBattleHitHpChange((initial - next).toByte().toInt())
        if (next == 0) {
            hooks.orBattleHitInfo(BATTLE_HIT_INFO_FINISHES)
        }
        hooks.battleHitTerminate()
        hooks.beginMapAnimForPoisonDmg()
        renderMapForFogFadeIfUnitDied(unitId)
    }

    /**
     * Ported from src/bmusailment.c: PoisonDamageDisplay_Display
     *
     * Hides the current poison target's map sprite and starts [beginUnitPoisonDamageAnim].
     * Verified against `ram_trace_phase_poison_decay` (`f19764`).
     */
    public fun poisonDamageDisplayDisplay(proc: Proc) {
        val idx = stateOf(proc).index
        val unitId = targets.targetUid(idx)
        val extra = targets.targetExtra(idx)
        hooks.hideUnitSprite(unitId)
        beginUnitPoisonDamageAnim(unitId, extra)
    }

    /**
     * Partially ported from src/bmusailment.c: PoisonDamageDisplay_Next (unexercised: surviving
     * non-fatal poison tick and non-empty wait events)
     *
     * Commits the current target's poison damage via [applyHazardHealing], advances `proc->unk_4C`,
     * checks wait events and refreshes unit sprites when the subject dies. Verified against
     * `ram_trace_phase_poison_decay` (`f19960`, `GREEN[2]` `1 -> 0 HP`, `index 0 -> 1`).
     */
    public fun poisonDamageDisplayNext(proc: Proc) {
        val state = stateOf(proc)
        val idx = state.index
        val unitId = targets.targetUid(idx)
        val extra = targets.targetExtra(idx)
        applyHazardHealing(proc, unitId, -extra, -1)
        state.index++
        val subject = hooks.actionSubjectIndex()
        if (units.currentHp(subject) == 0 && hooks.checkForWaitEvents()) {
            hooks.runWaitEvents()
        }
        if (units.currentHp(subject) < 1) {
            hooks.refreshUnitSprites()
        }
    }

    /** Constants for terrain-heal/poison item effects and unit struct offsets. */
    public companion object {
        /** `ITEM_VULNERARY` (include/constants/items.h). */
        public const val ITEM_VULNERARY: Int = 0x6C

        /** `BATTLE_HIT_INFO_FINISHES` (include/bmbattle.h). */
        public const val BATTLE_HIT_INFO_FINISHES: Int = 1 shl 1

        /** `struct Unit.curHP` offset. */
        private const val OFF_CUR_HP = 0x13
    }
}
