package fe8.game.bm

import gbafe.anim.Anim

/**
 * Debuff unit-status palette flashing proc (`src/banim-efxstatusunit.c`): `NewEfxStatusUnit`,
 * `EndEfxStatusUnits`, `EfxStatusUnitFlashing`, `EfxStatusUnitMain`, and `EfxStatusUnitEnd`.
 *
 * Both combatants have `UNIT_STATUS_NONE` (`0`) across `BA-cap1`, so only the init, early-return
 * main loop, and end/restore path are verified.
 */
public class EfxStatusUnit(
    private val env: Env,
) {
    /** External unit-status and palette hooks used by `ProcScr_efxStatusUnit`. */
    public interface Env {
        /** `GetAnimPosition(anim)` (`0` = left, `1` = right). */
        public fun animPosition(anim: Anim): Int

        /** `gpEkrBattleUnit[pos]->unit.statusIndex`. */
        public fun unitStatusIndex(pos: Int): Int

        /** `gEkrDebugModeMaybe`. */
        public val debugMode: Int

        /** Precompute split/petrify fade components for [pos] (`EfxSplitColor*`, `sub_8071574`). */
        public fun initSplitPalette(pos: Int)

        /** Restore `gpEfxUnitPaletteBackup[pos]` to `PAL_COLOR(0x17/0x19, 0)`. */
        public fun restoreUnitPalette(pos: Int)

        /** `EfxPalFlashingInOut(&PAL_COLOR(0, 0), palBank, 1, r, g, b)`. */
        public fun flashPalette(pos: Int, r: Int, g: Int, b: Int) {}

        /** `EnablePaletteSync()`. */
        public fun enablePaletteSync()
    }

    /** `struct ProcEfxStatusUnit` fields used by the status-flash lifecycle. */
    public class ProcEfxStatusUnit(
        /** `anim` (+0x5C). */
        public val anim: Anim,
        /** `debuff` (+0x2B): `Unit::statusIndex`. */
        public var debuff: Int,
    ) {
        /** `invalid` (+0x29): suppresses flashing while death fade runs. */
        public var invalid: Boolean = false

        /** `timer` (+0x2C, s16). */
        public var timer: Int = 0

        /** `frame` (+0x2E, s16). */
        public var frame: Int = 0

        /** `debuf_bak` (+0x2A). */
        public var debuffBackup: Int = 0

        /** `red` (+0x30). */
        public var red: Int = 0

        /** `green` (+0x32). */
        public var green: Int = 0

        /** `blue` (+0x34). */
        public var blue: Int = 0
    }

    /** `gpProcEfxStatusUnits[2]`: live proc handles for left and right combatants. */
    public val activeProcs: Array<ProcEfxStatusUnit?> = arrayOfNulls(2)

    /**
     * Partially ported from src/banim-efxstatusunit.c: NewEfxStatusUnit
     * (unexercised: `gEkrDebugModeMaybe == 1` arm).
     */
    public fun newEfxStatusUnit(anim: Anim): ProcEfxStatusUnit {
        val pos = env.animPosition(anim)
        val debuff = if (env.debugMode == 1) UNIT_STATUS_NONE else env.unitStatusIndex(pos)
        val proc = ProcEfxStatusUnit(anim, debuff)
        activeProcs[pos] = proc
        env.initSplitPalette(pos)
        return proc
    }

    /**
     * Ported from src/banim-efxstatusunit.c: EndEfxStatusUnits
     *
     * Calls [efxStatusUnitEnd] and clears `gpProcEfxStatusUnits[pos]` if active.
     */
    public fun endEfxStatusUnits(anim: Anim) {
        val pos = env.animPosition(anim)
        val proc = activeProcs[pos] ?: return
        efxStatusUnitEnd(proc)
        activeProcs[pos] = null
    }

    /**
     * Transcribed from src/banim-efxstatusunit.c: EfxStatusUnitFlashing
     * (not verified: both combatants have `UNIT_STATUS_NONE` in `BA-cap1`).
     */
    public fun efxStatusUnitFlashing(anim: Anim, r: Int, g: Int, b: Int) {
        val pos = env.animPosition(anim)
        env.restoreUnitPalette(pos)
        env.flashPalette(pos, r, g, b)
    }

    /**
     * Partially ported from src/banim-efxstatusunit.c: EfxStatusUnitMain
     * (unexercised: non-`UNIT_STATUS_NONE` debuff arms).
     *
     * Returns immediately when `debuff == UNIT_STATUS_NONE` or `invalid == true`.
     */
    public fun efxStatusUnitMain(proc: ProcEfxStatusUnit) {
        val pos = env.animPosition(proc.anim)
        val current = activeProcs[pos]?.debuff ?: return
        if (current == UNIT_STATUS_NONE || proc.invalid) return
        if (proc.debuff != proc.debuffBackup) {
            proc.timer = 0
            proc.frame = 0
            proc.debuffBackup = proc.debuff
        }
        env.enablePaletteSync()
    }

    /**
     * Ported from src/banim-efxstatusunit.c: EfxStatusUnitEnd
     *
     * Restores the backed-up combatant palette and schedules palette sync.
     */
    public fun efxStatusUnitEnd(proc: ProcEfxStatusUnit) {
        env.restoreUnitPalette(env.animPosition(proc.anim))
        env.enablePaletteSync()
    }

    private companion object {
        const val UNIT_STATUS_NONE: Int = 0
    }
}
