package fe8.game.mapanim

import gbafe.core.rng.LcgRng
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts
import gbafe.render.BgHardware

/**
 * Spell-association and screen-shake effects for map animations (`src/mapanim_spellassocfx.c`).
 *
 * Currently covers the critical-hit BG0/BG1 shaker (`EP-23b`), reusing [LcgRng] and
 * [BgHardware.lcd] with a pooled state slot for zero steady-state allocation.
 */
public class MapSpellAssocFx(
    private val procs: ProcEngine,
    private val hw: BgHardware,
    private val lcg: LcgRng,
) {
    /** Mutable state of `ProcScr_MapAnimBgShaker` (`struct MAFrameShakeProc`). */
    public class ShakeState {
        /** `timer` (`+0x64`, s16): elapsed shake frames. */
        public var timer: Int = 0
    }

    private val shakeState = ShakeState()

    /** `ProcScr_MapAnimBgShaker` (`src/mapanim_spellassocfx.c:63`). */
    public val bgShakerScript: ProcScript = ProcScript(
        "ProcScr_MapAnimBgShaker",
        listOf(
            ProcScripts.call(ProcFunc { bg0ShakerInit(it) }),
            ProcScripts.repeat(ProcFunc { bg0ShakerLoop(it) }),
            ProcScripts.end(),
        ),
        { shakeState },
    )

    /**
     * Ported from src/mapanim_spellassocfx.c: NewBG0Shaker
     *
     * Starts `ProcScr_MapAnimBgShaker` on `PROC_TREE_3`. Verified against `ram_trace_mapanim_crit`
     * f1775.
     */
    public fun newBg0Shaker(): Proc = procs.start(bgShakerScript, TREE_SHAKER)

    /**
     * Ported from src/mapanim_spellassocfx.c: BG0Shaker_Init
     *
     * Resets `proc->timer` to 0. Verified against `ram_trace_mapanim_crit` f1775.
     */
    public fun bg0ShakerInit(proc: Proc) {
        (proc.state as ShakeState).timer = 0
    }

    /**
     * Ported from src/mapanim_spellassocfx.c: BG0Shaker_Loop
     *
     * Applies random `[-4, +4]` offsets from `DivRem(AdvanceGetLCGRNValue(), 9) - 4` to BG0 and
     * BG1 for 16 frames (`timer` 0..15), then resets both to `(0, 0)` and breaks. Verified
     * against `ram_trace_mapanim_crit` f1776..1792.
     */
    public fun bg0ShakerLoop(proc: Proc) {
        val state = proc.state as ShakeState
        hw.lcd.setBgPosition(0, (lcg.advance() % 9) - 4, (lcg.advance() % 9) - 4)
        hw.lcd.setBgPosition(1, (lcg.advance() % 9) - 4, (lcg.advance() % 9) - 4)
        if (state.timer++ > 15) {
            hw.lcd.setBgPosition(0, 0, 0)
            hw.lcd.setBgPosition(1, 0, 0)
            procs.breakProc(proc)
        }
    }

    /** Proc-tree constant for `ProcScr_MapAnimBgShaker`. */
    public companion object {
        /** `PROC_TREE_3`. */
        public const val TREE_SHAKER: Int = 3
    }
}
