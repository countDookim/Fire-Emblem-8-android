package fe8.game.bm

/**
 * Fog-of-war hidden-enemy bump animation helpers (`src/mu.c`, `C14-fog-p2`).
 *
 * Ports `StartMuFogBump`, `MuFogBump_Init`, `MuFogBump_ScaleLoop`, `MuFogBump_EndLoop`,
 * `MU_IsFogBumpFxActive`, and `Mu_OnStateBump`.
 */
public class MuFogBump {
    /** Active `MuFogBumpProc` state. */
    public class ProcState {
        /** Sprite animation handle (`proc->sprite_anim`). */
        public var spriteAnim: Int = 0

        /** Screen X anchor (`proc->x = x + 8`). */
        public var x: Int = 0

        /** Screen Y anchor (`proc->y = y - 4`). */
        public var y: Int = 0

        /** Frame counter (`proc->timer`). */
        public var timer: Int = 0

        /** True once `Proc_Break(proc)` has been called for the active phase. */
        public var broken: Boolean = false
    }

    /** Hooks to decompression, AP sprites, sound, affine matrix, and proc scheduler. */
    public class Hooks {
        /** `Decompress(Img_GmapSoguSprites, OBJ_VRAM0 + CHR_SIZE * OBCHR_MU_180)`. */
        public var decompressGmapSoguSprites: () -> Unit = {}

        /** `AP_Create(ApHandle_GmapSoguSprites, 2)` returning an opaque handle. */
        public var createApHandle: () -> Int = { 1 }

        /** `ap->tileBase = tileBase`. */
        public var setApTileBase: (handle: Int, tileBase: Int) -> Unit = { _, _ -> }

        /** `AP_SwitchAnimation(ap, animId)`. */
        public var switchApAnimation: (handle: Int, animId: Int) -> Unit = { _, _ -> }

        /** `PlaySoundEffect(sfxId)`. */
        public var playSoundEffect: (sfxId: Int) -> Unit = {}

        /** `SetObjAffineAuto(id, rotation, xScale, yScale)`. */
        public var setObjAffineAuto: (id: Int, rotation: Int, xScale: Int, yScale: Int) -> Unit =
            { _, _, _, _ -> }

        /** `AP_Update(handle, x, y)`. */
        public var updateAp: (handle: Int, x: Int, y: Int) -> Unit = { _, _, _ -> }

        /** `Proc_Exists(ProcScr_MuFogBump)`. */
        public var isFogBumpProcActive: () -> Boolean = { false }
    }

    /** Replaceable hooks for subsystems outside this file. */
    public val hooks: Hooks = Hooks()

    /**
     * Ported from src/mu.c: StartMuFogBump
     */
    public fun startMuFogBump(x: Int, y: Int): ProcState {
        hooks.decompressGmapSoguSprites()
        val ap = hooks.createApHandle()
        hooks.setApTileBase(ap, OBCHR_MU_180 + (OBPAL_MU_1 shl OAM2_PAL_SHIFT))
        hooks.switchApAnimation(ap, MU_FACING_LEFT)
        return ProcState().apply {
            spriteAnim = ap
            this.x = x + 8
            this.y = y - 4
        }
    }

    /**
     * Ported from src/mu.c: MuFogBump_Init
     */
    public fun muFogBumpInit(proc: ProcState) {
        hooks.playSoundEffect(SONG_77)
        proc.timer = 0
        proc.broken = false
        hooks.setObjAffineAuto(0, 0, SCALE_START, SCALE_START)
    }

    /**
     * Ported from src/mu.c: MuFogBump_ScaleLoop
     *
     * Uses `INTERPOLATE_RCUBIC` from `0x200` to `0x100` over 8 frames.
     */
    public fun muFogBumpScaleLoop(proc: ProcState) {
        val prevTimer = proc.timer
        proc.timer = prevTimer + 1
        if (prevTimer >= SCALE_FRAMES) {
            proc.broken = true
        }
        val scale = interpolateRcubic(SCALE_START, SCALE_END, proc.timer, SCALE_FRAMES)
        hooks.setObjAffineAuto(0, 0, scale, scale)
        hooks.updateAp(
            proc.spriteAnim,
            proc.x - 8,
            (proc.y - 8) or OAM0_AFFINE_ENABLE or OAM0_DOUBLESIZE,
        )
    }

    /**
     * Ported from src/mu.c: MuFogBump_EndLoop
     */
    public fun muFogBumpEndLoop(proc: ProcState) {
        val prevTimer = proc.timer
        proc.timer = prevTimer + 1
        if (prevTimer >= END_FRAMES) {
            proc.broken = true
        }
        hooks.updateAp(
            proc.spriteAnim,
            proc.x,
            proc.y or OAM0_AFFINE_ENABLE,
        )
    }

    /**
     * Ported from src/mu.c: MU_IsFogBumpFxActive
     */
    public fun isFogBumpFxActive(): Boolean = hooks.isFogBumpProcActive()

    /**
     * Ported from src/mu.c: Mu_OnStateBump
     *
     * Transitions the unit MU state to `MU_STATE_SLEEPING` once the fog bump FX ends.
     * Returns the resulting MU state.
     */
    public fun muOnStateBump(currentMuState: Int): Int =
        if (!isFogBumpFxActive()) MU_STATE_SLEEPING else currentMuState

    /**
     * Matches `Interpolate(INTERPOLATE_RCUBIC, a, b, current, total)` in `src/util.c`.
     */
    private fun interpolateRcubic(a: Int, b: Int, current: Int, total: Int): Int {
        if (total == 0) return b
        val diff = total - current
        val totalCubed = total * total * total
        return a + ((b - a) * (totalCubed - diff * diff * diff)) / totalCubed
    }

    /** Constants for `MuFogBump`. */
    public companion object {
        /** `OBCHR_MU_180`. */
        public const val OBCHR_MU_180: Int = 0x180

        /** `OBPAL_MU_1`. */
        public const val OBPAL_MU_1: Int = 1

        /** Bit shift for `OAM2_PAL(...)`. */
        public const val OAM2_PAL_SHIFT: Int = 12

        /** `MU_FACING_LEFT`. */
        public const val MU_FACING_LEFT: Int = 0

        /** `SONG_77` (fog bump SFX). */
        public const val SONG_77: Int = 0x77

        /** Starting affine scale (`0x200` = 2x). */
        public const val SCALE_START: Int = 0x200

        /** Ending affine scale (`0x100` = 1x). */
        public const val SCALE_END: Int = 0x100

        /** Duration of `MuFogBump_ScaleLoop`. */
        public const val SCALE_FRAMES: Int = 8

        /** Duration threshold of `MuFogBump_EndLoop`. */
        public const val END_FRAMES: Int = 40

        /** `OAM0_AFFINE_ENABLE`. */
        public const val OAM0_AFFINE_ENABLE: Int = 0x0100

        /** `OAM0_DOUBLESIZE`. */
        public const val OAM0_DOUBLESIZE: Int = 0x0200

        /** `MU_STATE_SLEEPING`. */
        public const val MU_STATE_SLEEPING: Int = 3

        /** `MU_STATE_BUMPING`. */
        public const val MU_STATE_BUMPING: Int = 5
    }
}
