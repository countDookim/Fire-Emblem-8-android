package fe8.game.bm

import fe8.game.RomView
import fe8.game.ui.ItemIcon
import gbafe.render.BgHardware
import gbafe.render.ColorFade

/**
 * The white flash of a weapon icon on the full-screen battle screen, shown on the side whose
 * weapon is effective against its opponent: [EfxBattlePanels] steps it, and this class does its
 * palette work.
 *
 * Spec: `src/banim-efxflashobj.c` (`efxWeaponIcon`), `src/banim-efxutils.c`.
 *
 * @param effectiveness `gBanimEffectiveness[2]`, not 0 for a side with an effective weapon.
 */
internal class BattleWeaponFlash(
    rom: RomView,
    hw: BgHardware,
    private val effectiveness: IntArray,
) {
    private val panels = EfxBattlePanels(
        rom,
        hooks = object : EfxBattlePanels.Hooks {
            override fun loadIconPalette(index: Int, dest: Int) {
                ItemIcon.loadIconPalette(hw, rom, index, dest)
            }

            override fun efxPalWhiteInOut(palLineBase: Int, line: Int, length: Int, ref: Int) {
                ColorFade.efxPalWhiteInOut(hw.palette, palLineBase + line, length, ref)
            }

            override fun enablePaletteSync() = hw.enablePaletteSync()
        },
    )

    /** `NewEfxWeaponIcon`: returns the proc's repeat step, to be run until [end]. */
    fun start(): () -> Boolean {
        val proc = panels.newEfxWeaponIcon(effectiveness[0], effectiveness[1])
        return {
            panels.sub8054F10(proc)
            false
        }
    }

    /** `EndProcEfxWeaponIcon`: puts the plain icons back; does nothing if no flash was started. */
    fun end() = panels.endProcEfxWeaponIcon()
}
