package fe8.game.bm

import gbafe.anim.Anim

/**
 * Debuff unit-status palette flashing proc (`src/banim-efxstatusunit.c`): `NewEfxStatusUnit`,
 * `EndEfxStatusUnits`, `EfxStatusUnitFlashing`, `EfxStatusUnitMain`, and `EfxStatusUnitEnd`.
 *
 * Both combatants have `UNIT_STATUS_NONE` (`0`) across `BA-cap1`, so only the init, early-return
 * main loop, and end/restore path are verified against it; the flashing arms follow the C.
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

        /** Shows [pos]'s fighter in the greys of petrification (`EfxDecodeSplitedPalette`). */
        public fun petrifyPalette(pos: Int) {}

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

    /** `GetUnitEfxDebuff`: the status [anim]'s side flashes for, none before it has a proc. */
    public fun getUnitEfxDebuff(anim: Anim): Int =
        activeProcs[env.animPosition(anim)]?.debuff ?: UNIT_STATUS_NONE

    /**
     * `SetUnitEfxDebuff`: the status [anim]'s side flashes for from the next run on; none puts
     * the plain palette back.
     */
    public fun setUnitEfxDebuff(anim: Anim, debuff: Int) {
        val proc = activeProcs[env.animPosition(anim)] ?: return
        proc.debuff = debuff
        if (debuff == UNIT_STATUS_NONE) efxStatusUnitFlashing(anim, 0, 0, 0)
    }

    /** `DisableEfxStatusUnits`: [anim]'s side stops flashing and keeps the palette it has. */
    public fun disableEfxStatusUnits(anim: Anim) {
        activeProcs[env.animPosition(anim)]?.invalid = true
    }

    /**
     * Lets the flashing [disableEfxStatusUnits] stopped go on, as the end of a level-up does.
     *
     * Ported from src/banim-efxstatusunit.c: EnableEfxStatusUnits
     */
    public fun enableEfxStatusUnits(anim: Anim) {
        activeProcs[env.animPosition(anim)]?.invalid = false
    }

    /**
     * Transcribed from src/banim-efxstatusunit.c: EfxStatusUnitFlashing
     * (not verified: no capture holds a unit with a status).
     */
    public fun efxStatusUnitFlashing(anim: Anim, r: Int, g: Int, b: Int) {
        val pos = env.animPosition(anim)
        env.restoreUnitPalette(pos)
        env.flashPalette(pos, r, g, b)
    }

    /**
     * Partially ported from src/banim-efxstatusunit.c: EfxStatusUnitMain
     * (not ported: the map redraw of the petrify arm; the map is not shown behind the battle).
     *
     * Returns immediately when `debuff == UNIT_STATUS_NONE` or `invalid == true`. The blend rises
     * and falls with `gFrameLut_EfxStatusUnit`, which starts over.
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
        step(proc)
        when (proc.debuff) {
            UNIT_STATUS_POISON, UNIT_STATUS_SLEEP, UNIT_STATUS_SILENCED, UNIT_STATUS_BERSERK,
            UNIT_STATUS_12,
            -> efxStatusUnitFlashing(proc.anim, proc.red, proc.green, proc.blue)

            UNIT_STATUS_PETRIFY, UNIT_STATUS_13 -> env.petrifyPalette(pos)
        }
        env.enablePaletteSync()
    }

    /** `EfxAdvanceFrameLut` and the channels the status takes of the blend. */
    private fun step(proc: ProcEfxStatusUnit) {
        if (proc.timer > 0) {
            proc.timer--
            return
        }
        if (proc.frame * 2 == FRAME_LUT.size) proc.frame = 0
        val blend = FRAME_LUT[proc.frame * 2].toInt()
        proc.timer = FRAME_LUT[proc.frame * 2 + 1] - 1
        proc.frame++
        proc.red = blend
        proc.green = blend
        proc.blue = blend
        when (proc.debuff) {
            UNIT_STATUS_POISON -> proc.green = 0
            UNIT_STATUS_SLEEP -> {
                proc.red = 0
                proc.green = 0
            }
            UNIT_STATUS_BERSERK -> {
                proc.green = 0
                proc.blue = 0
            }
            // The Great Shield's mark: yellow.
            UNIT_STATUS_12 -> proc.blue = (blend + 1) shr 2
        }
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
        const val UNIT_STATUS_POISON: Int = 1
        const val UNIT_STATUS_SLEEP: Int = 2
        const val UNIT_STATUS_SILENCED: Int = 3
        const val UNIT_STATUS_BERSERK: Int = 4
        const val UNIT_STATUS_PETRIFY: Int = 11
        const val UNIT_STATUS_12: Int = 12
        const val UNIT_STATUS_13: Int = 13

        /** `gFrameLut_EfxStatusUnit`: pairs of blend (of 16) and frames. */
        val FRAME_LUT = shortArrayOf(0, 20, 4, 6, 8, 5, 12, 6, 16, 20, 12, 6, 8, 5, 4, 6)
    }
}
