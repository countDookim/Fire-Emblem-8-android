package fe8.game.bm

import gbafe.anim.Anim
import gbafe.core.math.Interpolate

/**
 * Melee battle animation death blink & alpha-dissolve effects (`src/banim-efxdeath.c`).
 *
 * Ports the non-dragon, non-defeat-talk path observed in `ram_trace_prologue_kill_anim`
 * (`BA-death-cap`). `NewEfxDeadEvent` and dragon-specific arms remain unported until a defeat-talk
 * or dragon death capture exists.
 */
public class EfxDeath(
    private val hooks: Hooks,
) {
    /**
     * External state and hardware hooks touched by `efxDead`, `efxDeadPika`, and `efxDeadAlpha`.
     */
    public interface Hooks {
        /** `gEkrHpBarCount` increment/decrement delta. */
        public fun addHpBarCount(delta: Int)

        /** `gEkrDeadExist` flag (1 while `efxDead` runs, 0 on end). */
        public fun setDeadExist(value: Int)

        /** `DisableEfxStatusUnits(anim1)`. */
        public fun disableEfxStatusUnits(anim: Anim)

        /** `gEfxBgSemaphore == 0 && gEfxSpellAnimExists == 0`. */
        public fun isBackgroundAndSpellIdle(): Boolean

        /** `AnimSort()`. */
        public fun animSort()

        /** `SetBlendConfig(effect, coeffA, coeffB, coeffY)`. */
        public fun setBlendConfig(effect: Int, coeffA: Int, coeffB: Int, coeffY: Int)

        /** `SetBlendTargetA(bg0, bg1, bg2, bg3, obj)`. */
        public fun setBlendTargetA(bg0: Int, bg1: Int, bg2: Int, bg3: Int, obj: Int)

        /** `SetBlendTargetB(bg0, bg1, bg2, bg3, obj)`. */
        public fun setBlendTargetB(bg0: Int, bg1: Int, bg2: Int, bg3: Int, obj: Int)

        /** `gLCDControlBuffer.bldcnt.target2_bd_on = enabled`. */
        public fun setTarget2BackdropOn(enabled: Boolean)

        /** `SetDefaultColorEffects()`. */
        public fun setDefaultColorEffects()

        /** `EfxPlaySE(SONG_D6, 0x100)` + `M4aPlayWithPostionCtrl(SONG_D6, xPos, 1)`. */
        public fun playDeadSfx(xPosition: Int)

        /** Called by `sub_8052FEC` when starting `ProcScr_efxDeadPika`. */
        public fun onStartDeadPika(anim1: Anim, anim2: Anim)

        /** Called by `sub_8053080` at frame 0x1E when starting `ProcScr_efxDeadAlpha`. */
        public fun onStartDeadAlpha(anim1: Anim, anim2: Anim)
    }

    /** `struct ProcEfxDead` fields used by `efxDead`, `efxDeadPika`, and `efxDeadAlpha`. */
    public class ProcEfxDead(
        /** `anim1` (+0x5C): front anim of the defeated unit. */
        public val anim1: Anim,
        /** `anim2` (+0x60): back anim of the defeated unit. */
        public val anim2: Anim,
    ) {
        /** `timer` (+0x2C, s16). */
        public var timer: Int = 0

        /** `terminator` (+0x2E, s16). */
        public var terminator: Int = 0
    }

    /**
     * Ported from src/banim-efxdeath.c: NewEfxDead
     *
     * Increments `gEkrHpBarCount`, sets `gEkrDeadExist = 1`, disables status flashing on [anim1],
     * and returns the initialized `ProcScr_efxDead` state.
     */
    public fun newEfxDead(anim1: Anim, anim2: Anim): ProcEfxDead {
        hooks.addHpBarCount(1)
        hooks.setDeadExist(1)
        val proc = ProcEfxDead(anim1, anim2)
        proc.timer = 0
        proc.terminator = 0
        hooks.disableEfxStatusUnits(anim1)
        return proc
    }

    /**
     * Partially ported from src/banim-efxdeath.c: sub_8052FEC
     * (unexercised: `EKRDRGON_TYPE_DRACO_ZOMBIE` and `EKRDRGON_TYPE_DEMON_KING` arms).
     *
     * Waits for BG semaphore and spell anims to clear, then spawns `efxDeadPika`, sets
     * `terminator = 0x32`, and returns `true` (`Proc_Break`).
     */
    public fun deadWaitAndStartPika(proc: ProcEfxDead): Boolean {
        if (!hooks.isBackgroundAndSpellIdle()) return false
        hooks.onStartDeadPika(proc.anim1, proc.anim2)
        proc.terminator = DEAD_TERMINATOR
        return true
    }

    /**
     * Partially ported from src/banim-efxdeath.c: sub_8053080
     * (unexercised: `CheckEkrDragonDead` and `CheckEkrDragonSkipTransfer` arms).
     *
     * Advances `timer`; at `0x1E` spawns `efxDeadAlpha`, plays `SONG_D6`, and refreshes
     * `terminator = 0x32`. When `timer == terminator`, decrements `gEkrHpBarCount`, clears
     * `gEkrDeadExist`, and returns `true` (`Proc_Break`).
     */
    public fun deadMain(proc: ProcEfxDead): Boolean {
        proc.timer = (proc.timer + 1).toShort().toInt()
        val time = proc.timer
        if (time == DEAD_ALPHA_START_TIME) {
            hooks.onStartDeadAlpha(proc.anim1, proc.anim2)
            hooks.playDeadSfx(proc.anim1.xPosition)
            proc.terminator = DEAD_TERMINATOR
            return false
        }
        if (time == proc.terminator) {
            hooks.addHpBarCount(-1)
            hooks.setDeadExist(0)
            return true
        }
        return false
    }

    /**
     * Ported from src/banim-efxdeath.c: NewEfxDeadPika
     *
     * Initializes `ProcScr_efxDeadPika`.
     */
    public fun newEfxDeadPika(anim1: Anim, anim2: Anim): ProcEfxDead =
        ProcEfxDead(anim1, anim2)

    /**
     * Ported from src/banim-efxdeath.c: EfxDeadPikaMain
     *
     * Blinks [proc.anim1] and [proc.anim2] by toggling `ANIM_BIT_HIDDEN` (`0x2`) for 6 frames on /
     * 1 frame off across 6 cycles (`terminator > 5`), returning `true` on `Proc_Break`.
     */
    public fun deadPikaMain(proc: ProcEfxDead): Boolean {
        proc.timer = (proc.timer + 1).toShort().toInt()
        if (proc.timer > PIKA_HIDE_FRAMES) {
            proc.anim1.state = proc.anim1.state and ANIM_HIDDEN.inv()
            proc.anim2.state = proc.anim2.state and ANIM_HIDDEN.inv()
            proc.timer = 0
            proc.terminator = (proc.terminator + 1).toShort().toInt()
        } else {
            proc.anim1.state = proc.anim1.state or ANIM_HIDDEN
            proc.anim2.state = proc.anim2.state or ANIM_HIDDEN
        }
        if (proc.terminator > PIKA_MAX_BLINKS) {
            proc.timer = 0
            proc.terminator = 0
            return true
        }
        return false
    }

    /**
     * Ported from src/banim-efxdeath.c: NewEfxDeadAlpha
     *
     * Moves both anim layers to priority `0xA`, re-sorts, and configures `BLDCNT`/`BLDALPHA` for
     * linear fade-out into BG2/BG3/backdrop.
     */
    public fun newEfxDeadAlpha(anim1: Anim, anim2: Anim): ProcEfxDead {
        val proc = ProcEfxDead(anim1, anim2)
        anim1.drawLayerPriority = DEAD_ALPHA_PRIORITY
        anim2.drawLayerPriority = DEAD_ALPHA_PRIORITY
        hooks.animSort()
        hooks.setBlendConfig(0, ALPHA_MAX, ALPHA_MAX, 0)
        hooks.setBlendTargetA(0, 0, 0, 0, 0)
        hooks.setBlendTargetB(0, 0, 1, 1, 0)
        hooks.setTarget2BackdropOn(true)
        return proc
    }

    /**
     * Ported from src/banim-efxdeath.c: EfxDeadAlphaMain
     *
     * Enables semi-transparency (`oamBase |= 0x400`) and linearly interpolates `EVA` from `0x10`
     * to `0` over `0x3C` frames before hiding both anims, restoring color effects, and returning
     * `true` (`Proc_Break`).
     */
    public fun deadAlphaMain(proc: ProcEfxDead): Boolean {
        proc.anim1.oamBase = proc.anim1.oamBase or OAM_SEMI_TRANSPARENT
        proc.anim2.oamBase = proc.anim2.oamBase or OAM_SEMI_TRANSPARENT
        proc.timer = (proc.timer + 1).toShort().toInt()
        if (proc.timer > ALPHA_DURATION) {
            proc.anim1.state = proc.anim1.state or ANIM_HIDDEN
            proc.anim2.state = proc.anim2.state or ANIM_HIDDEN
            proc.anim1.oamBase = proc.anim1.oamBase and OAM_SEMI_TRANSPARENT.inv()
            proc.anim2.oamBase = proc.anim2.oamBase and OAM_SEMI_TRANSPARENT.inv()
            hooks.setDefaultColorEffects()
            return true
        }
        val eva = Interpolate.interpolate(
            Interpolate.LINEAR,
            ALPHA_MAX,
            0,
            proc.timer,
            ALPHA_DURATION,
        )
        hooks.setBlendConfig(0, eva, ALPHA_MAX, 0)
        return false
    }

    private companion object {
        const val ANIM_HIDDEN: Int = 0x2
        const val OAM_SEMI_TRANSPARENT: Int = 0x400
        const val DEAD_ALPHA_START_TIME: Int = 0x1E
        const val DEAD_TERMINATOR: Int = 0x32
        const val DEAD_ALPHA_PRIORITY: Int = 0xA
        const val PIKA_HIDE_FRAMES: Int = 6
        const val PIKA_MAX_BLINKS: Int = 5
        const val ALPHA_MAX: Int = 0x10
        const val ALPHA_DURATION: Int = 0x3C
    }
}
