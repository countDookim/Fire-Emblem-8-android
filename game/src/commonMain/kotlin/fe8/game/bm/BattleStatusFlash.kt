package fe8.game.bm

import gbafe.anim.Anim
import gbafe.render.BgHardware
import gbafe.render.ColorFade

/**
 * The status colours of the fighters on the full-screen battle screen: a poisoned, sleeping,
 * silenced or berserk fighter pulses in its colour, a petrified one is grey, and a Great Shield
 * leaves its user pulsing yellow. [EfxStatusUnit] steps it, and this class does its palette work.
 *
 * Spec: `src/banim-efxstatusunit.c`, `src/banim-efxutils.c`, `src/banim-ekrbattleintro.c`
 * (petrified fighters are grey before and after the fight).
 *
 * @param statusOf the `UNIT_STATUS_*` of the unit on a side as the fight starts.
 * @param plain `gpEfxUnitPaletteBackup`: each side's fighter palette.
 */
internal class BattleStatusFlash(
    private val hw: BgHardware,
    private val statusOf: (Int) -> Int,
    private val plain: Array<ShortArray>,
) {
    private val units = EfxStatusUnit(
        object : EfxStatusUnit.Env {
            override fun animPosition(anim: Anim): Int = position(anim)
            override fun unitStatusIndex(pos: Int): Int = statusOf(pos)
            override val debugMode: Int = 0

            /** The greys are worked out when they are shown, so nothing is kept. */
            override fun initSplitPalette(pos: Int) = Unit

            override fun restoreUnitPalette(pos: Int) {
                plain[pos].copyInto(hw.palette, row(pos) * 16)
            }

            override fun flashPalette(pos: Int, r: Int, g: Int, b: Int) {
                ColorFade.efxPalFlashingInOut(hw.palette, row(pos), 1, r, g, b)
            }

            override fun petrifyPalette(pos: Int) = grey(pos)

            override fun enablePaletteSync() = hw.enablePaletteSync()
        },
    )

    /** `NewEfxStatusUnit`: returns the proc's repeat step, which ends with [end]. */
    fun start(anim: Anim): () -> Boolean {
        val proc = units.newEfxStatusUnit(anim)
        val side = position(anim)
        return {
            val ended = units.activeProcs[side] !== proc
            if (!ended) units.efxStatusUnitMain(proc)
            ended
        }
    }

    /** `GetUnitEfxDebuff`. */
    fun debuff(anim: Anim): Int = units.getUnitEfxDebuff(anim)

    /** `SetUnitEfxDebuff`. */
    fun setDebuff(anim: Anim, value: Int) = units.setUnitEfxDebuff(anim, value)

    /** `DisableEfxStatusUnits`, for a fighter that dies. */
    fun disable(anim: Anim) = units.disableEfxStatusUnits(anim)

    /** `EnableEfxStatusUnits`. */
    fun enable(anim: Anim) = units.enableEfxStatusUnits(anim)

    /** `EndEfxStatusUnits` of both sides, to be called when the fight is over. */
    fun end() {
        for (side in 0..1) {
            val proc = units.activeProcs[side] ?: continue
            units.endEfxStatusUnits(proc.anim)
            tintPetrified(side)
        }
    }

    /** Drops the procs of an earlier fight. */
    fun reset() {
        units.activeProcs.fill(null)
    }

    /** `EfxPalModifyPetrifyEffect` on [side]'s fighter when its unit is petrified. */
    fun tintPetrified(side: Int) {
        val status = statusOf(side)
        if (status != STATUS_PETRIFY && status != STATUS_13) return
        grey(side)
        hw.enablePaletteSync()
    }

    /** `EfxSplitColorPetrify` of [side]'s plain palette into its fighter's row. */
    private fun grey(side: Int) {
        val first = row(side) * 16
        for (i in 0 until 16) {
            val color = plain[side][i].toInt()
            val light = (color and 0x1F) * 3 + (color shr 5 and 0x1F) * 6 + (color shr 10 and 0x1F)
            val level = light / 10
            hw.palette[first + i] = (level or (level shl 5) or (level shl 10)).toShort()
        }
    }

    /** The palette row of [side]'s fighter: `PAL_OBJ(0x7)` or `PAL_OBJ(0x9)`. */
    private fun row(side: Int): Int = FIGHTER_ROW + side * 2

    private fun position(anim: Anim): Int = if (anim.state2 and POS_RIGHT == 0) 0 else 1

    private companion object {
        const val FIGHTER_ROW = 0x17
        const val POS_RIGHT = 1 shl 9
        const val STATUS_PETRIFY = 11
        const val STATUS_13 = 13
    }
}
