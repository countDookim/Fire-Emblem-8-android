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

    /** Mutable state of `ProcScr_MapAnimEffectAnimator` (`struct ProcMapAnimator`). */
    public class EffectAnimatorState {
        /** `unit` (`+0x2C`): target unit GBA address. */
        public var unit: Int = 0

        /** `img` (`+0x50`): ROM address of compressed effect graphics. */
        public var img: Int = 0

        /** `pal` (`+0x54`): ROM address of effect palette. */
        public var pal: Int = 0

        /** `song` (`+0x58`, u16): sound effect id. */
        public var song: Int = 0
    }

    private val effectAnimatorState = EffectAnimatorState()

    /** `ProcScr_MapAnimEffectAnimator` (`src/mapanim_staffeffect.c`). */
    public val effectAnimatorScript: ProcScript = ProcScript(
        "ProcScr_MapAnimEffectAnimator",
        listOf(ProcScripts.end()),
        { effectAnimatorState },
    )

    /**
     * Ported from src/mapanim_staffeffect.c: NewMapAnimEffectAnimator
     *
     * Starts `ProcScr_MapAnimEffectAnimator` on `PROC_TREE_3` and stores [unit], [img], [pal],
     * and [song]. Verified against `ram_trace_mapanim_ranged_spell` f1829.
     */
    public fun newMapAnimEffectAnimator(unit: Int, img: Int, pal: Int, song: Int): Proc {
        val proc = procs.start(effectAnimatorScript, TREE_SHAKER)
        val state = proc.state as EffectAnimatorState
        state.unit = unit
        state.img = img
        state.pal = pal
        state.song = song and 0xFFFF
        return proc
    }

    /**
     * Actor subset of `struct MapAnimState` (`gManimSt` at `0x0203E1F0`, actor stride `0x14`).
     *
     * Holds the actor unit/MU pointers and `subjectActorId`/`targetActorId` indices referenced by
     * the spell-association callbacks.
     */
    public class ManimActors(size: Int = ACTOR_COUNT) {
        /** `actor[i].unit` (`+0x00`): GBA pointer to the actor's `struct Unit`. */
        public val units: IntArray = IntArray(size)

        /** `actor[i].mu` (`+0x08`): GBA pointer to the actor's `struct MuProc`. */
        public val mus: IntArray = IntArray(size)

        /** `subjectActorId` (`+0x58`). */
        public var subjectActorId: Int = 0

        /** `targetActorId` (`+0x59`). */
        public var targetActorId: Int = 0
    }

    /**
     * Ported from src/mapanim_spellassoc.c: MapAnimCallSpellAssocVulenrary
     *
     * Starts the Vulnerary heal map effect animator on `manim.actor[targetActorId].unit`.
     * Verified against `ram_trace_mapanim_ranged_spell` f1829.
     */
    public fun mapAnimCallSpellAssocVulenrary(manim: ManimActors): Proc =
        newMapAnimEffectAnimator(
            manim.units[manim.targetActorId],
            VULNERARY_IMG,
            VULNERARY_PAL,
            VULNERARY_SONG,
        )

    /**
     * Ported from src/mapanim_spellassoc.c: MapAnim_AnimateSubjectIdle
     *
     * Starts the subject's idle action animation on `manim.actor[subjectActorId].mu` via
     * [startActionAnim]. Verified against `ram_trace_mapanim_ranged_spell` f1799.
     */
    public fun mapAnimAnimateSubjectIdle(manim: ManimActors, startActionAnim: (Int) -> Unit) {
        startActionAnim(manim.mus[manim.subjectActorId])
    }

    /**
     * Ported from src/mapanim_spellassoc.c: MapAnim_SubjectResetAnim
     *
     * Resets the subject's facing toward the defender on `manim.actor[subjectActorId].mu` via
     * [delayedFaceDefender]. Verified against `ram_trace_mapanim_ranged_spell` f1900.
     */
    public fun mapAnimSubjectResetAnim(manim: ManimActors, delayedFaceDefender: (Int) -> Unit) {
        delayedFaceDefender(manim.mus[manim.subjectActorId])
    }

    /** Proc-tree and spell-association constants. */
    public companion object {
        /** `PROC_TREE_3`. */
        public const val TREE_SHAKER: Int = 3

        /** Number of actor slots in `struct MapAnimState`. */
        public const val ACTOR_COUNT: Int = 4

        /** `gUnknown_089AF950`: Vulnerary effect graphics ROM address. */
        public const val VULNERARY_IMG: Int = 0x089AF950

        /** `Pal_089AFF78`: Vulnerary effect palette ROM address. */
        public const val VULNERARY_PAL: Int = 0x089AFF78

        /** Vulnerary effect sound id (`0x89`). */
        public const val VULNERARY_SONG: Int = 0x89
    }
}
