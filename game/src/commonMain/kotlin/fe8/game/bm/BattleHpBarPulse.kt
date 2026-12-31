package fe8.game.bm

import fe8.game.RomView
import gbafe.render.BgHardware

/**
 * The colour pulse of the two HP bars on the full-screen battle screen: [EfxBattlePanels] steps
 * it, and this class does its palette work.
 *
 * Spec: `src/banim-efxflashunit.c` (`efxHPBarColorChange`), `src/banim-efxutils.c`.
 *
 * @param factionPal `gBanimFactionPal[2]`.
 * @param gaugeHp `gEkrGaugeHp[2]`; a bar above 80 HP is purple.
 */
internal class BattleHpBarPulse(
    private val rom: RomView,
    private val hw: BgHardware,
    factionPal: IntArray,
    gaugeHp: IntArray,
) {
    /** `gEfxSplitedColorBufA..F`: red, green and blue apart, and the steps between two rows. */
    private val channels = Array(6) { ByteArray(CHANNELS) }
    private val steps = Array(6) { ShortArray(CHANNELS) }
    private val colors = ShortArray(16)

    private val panels = EfxBattlePanels(
        rom,
        object : EfxBattlePanels.Env {
            override val factionPal: IntArray = factionPal
            override val gaugeHp: IntArray = gaugeHp
        },
        object : EfxBattlePanels.Hooks {
            override fun efxSplitColor(
                palAddr: Int,
                dst: EfxBattlePanels.SplitedColorBuf,
                length: Int,
            ) {
                for (i in 0 until length) colors[i] = rom.u16(palAddr + i * 2).toShort()
                EfxUtils.efxSplitColor(colors, 0, channels[dst.ordinal], length)
            }

            override fun sub8071574(
                src1: EfxBattlePanels.SplitedColorBuf,
                src2: EfxBattlePanels.SplitedColorBuf,
                pal: EfxBattlePanels.SplitedColorBuf,
                length: Int,
                ref: Int,
            ) {
                val from = channels[src1.ordinal]
                val to = channels[src2.ordinal]
                for (i in 0 until length * 3) {
                    steps[pal.ordinal][i] = ((to[i] - from[i]) * 0x100 / ref).toShort()
                }
            }

            override fun efxDecodeSplitedPalette(
                palBank: Int,
                src1: EfxBattlePanels.SplitedColorBuf,
                src2: EfxBattlePanels.SplitedColorBuf,
                src3: EfxBattlePanels.SplitedColorBuf,
                length: Int,
                ref: Int,
                unk: Int,
            ) {
                EfxUtils.efxDecodeSplitedPalette(
                    colors, channels[src1.ordinal], channels[src2.ordinal], steps[src3.ordinal],
                    length, ref, unk,
                )
                colors.copyInto(hw.palette, OBJ_PALETTE + palBank * 16, 0, length)
            }

            override fun cpuFastCopy(srcAddr: Int, palBank: Int, size: Int) {
                for (i in 0 until size / 2) {
                    hw.palette[OBJ_PALETTE + palBank * 16 + i] = rom.u16(srcAddr + i * 2).toShort()
                }
            }

            override fun enablePaletteSync() = hw.enablePaletteSync()
        },
    )

    /** `NewEfxHpBarColorChange`: returns the proc's repeat step, which never ends by itself. */
    fun start(): () -> Boolean {
        val proc = panels.newEfxHpBarColorChange(null)
        return {
            panels.efxHpBarColorChangeMain(proc)
            false
        }
    }

    private companion object {
        const val CHANNELS = 16 * 3
        const val OBJ_PALETTE = 0x100
    }
}
