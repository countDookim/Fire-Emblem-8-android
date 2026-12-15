package fe8.game.savemenu

import fe8.game.RomView
import gbafe.core.rng.LcgRng
import gbafe.proc.Proc
import gbafe.render.BgHardware
import gbafe.render.OamBuffer
import gbafe.render.SpriteLayers
import gbafe.render.SpriteObject

/**
 * Palette cycling, suspend bookmark rotation/scaling, and drifting fog particles for the save
 * menu (`PC-4c2`: `sub_80AA7AC` in `src/savemenu.c`, `sub_80AACBC` and `sub_80AB56C` in
 * `src/savedraw.c`).
 *
 * @param hardware palette buffer (`gPaletteBuffer`) and sync flag (`EnablePaletteSync`)
 * @param oam OAM shadow buffer receiving affine matrix `3` for the suspend bookmark spin
 * @param layers sprite layer lists receiving fog particle sprites on layer `14`
 * @param slotData slot palette owner (`SaveMenuInitSlotPalette`, `SaveDrawSetDifficultSlotPalette`)
 * @param lcg secondary LCG (`gLCGRNValue` / `AdvanceGetLCGRNValue`) used to spawn particles
 * @param particles the 20 entries of `gUnknown_020007E0` owned by [SaveDrawLifecycle.particles]
 * @param sin 320-entry `gSinLookup` table (`256 + 64` signed 4.12 halfwords for `SIN` and `COS`)
 * @param cyclePalette 16-entry `Pal_08A28088` highlight palette cycle table
 * @param particleTopSprite `Sprite_08A20580` (`8x8` tile `0x1F1` drawn at or above `posY == 0x3BF`)
 * @param particleBottomSprite `Sprite_08A20578` (`8x8` tile `0x1D1` drawn below `posY == 0x3BF`)
 */
public class SaveDrawEffects(
    private val hardware: BgHardware,
    private val oam: OamBuffer,
    private val layers: SpriteLayers,
    private val slotData: SaveSlotData,
    private val lcg: LcgRng,
    private val particles: Array<SaveDrawParticle>,
    private val sin: ShortArray,
    private val cyclePalette: ShortArray,
    private val particleTopSprite: SpriteObject,
    private val particleBottomSprite: SpriteObject,
) {
    /**
     * Creates a [SaveDrawEffects] loading `gSinLookup`, `Pal_08A28088`, `Sprite_08A20580`, and
     * `Sprite_08A20578` from [rom].
     *
     * @param hardware palette buffer (`gPaletteBuffer`) and sync flag (`EnablePaletteSync`)
     * @param oam OAM shadow buffer receiving affine matrix `3` for the suspend bookmark spin
     * @param layers sprite layer lists receiving fog particle sprites on layer `14`
     * @param slotData slot palette owner (`SaveMenuInitSlotPalette`,
     *   `SaveDrawSetDifficultSlotPalette`)
     * @param lcg secondary LCG (`gLCGRNValue` / `AdvanceGetLCGRNValue`) used to spawn particles
     * @param particles the 20 entries of `gUnknown_020007E0` owned by [SaveDrawLifecycle.particles]
     * @param rom ROM view holding `gSinLookup`, `Pal_08A28088`, and the particle sprite objects
     */
    public constructor(
        hardware: BgHardware,
        oam: OamBuffer,
        layers: SpriteLayers,
        slotData: SaveSlotData,
        lcg: LcgRng,
        particles: Array<SaveDrawParticle>,
        rom: RomView,
    ) : this(
        hardware = hardware,
        oam = oam,
        layers = layers,
        slotData = slotData,
        lcg = lcg,
        particles = particles,
        sin = rom.pal(SIN_LOOKUP_ADDRESS, SIN_LOOKUP_SIZE),
        cyclePalette = rom.pal(PAL_CYCLE_ADDRESS, PAL_CYCLE_COLORS),
        particleTopSprite = rom.objN(SPRITE_PARTICLE_TOP_ADDRESS),
        particleBottomSprite = rom.objN(SPRITE_PARTICLE_BOTTOM_ADDRESS),
    )

    /**
     * Cycles the cursor highlight color (OBJ palette bank `1`, color `1` at `0x111`) and the
     * selected [slot]'s palette highlight color (`slot * 0x20 + 0x1A1`,
     * `PAL_OBJ_COLOR(10 + slot * 2, 1)`) across the 16 colors of `Pal_08A28088` using
     * `(frameCounter & 0x3F) >> 2`, and requests palette sync (`sub_80AA7AC` in the decomp).
     *
     * Verified across all 16 palette steps on slot `b = 0` in `PC-cap1`; non-zero slot strides
     * `b * 0x20` for slots `1..2` are unexercised in `PC-cap1` because `susSlot` remains `0`.
     *
     * Ported from src/savemenu.c: sub_80AA7AC
     */
    public fun cycleHighlightColor(frameCounter: Int, slot: Int) {
        val offset = (frameCounter and PAL_CYCLE_MASK) ushr PAL_CYCLE_SHIFT
        val color = cyclePalette[offset]
        hardware.palette[PAL_CURSOR_COLOR_OFFSET] = color
        hardware.palette[slot * SLOT_PALETTE_STRIDE + PAL_SLOT_BASE_COLOR_OFFSET] = color
        hardware.enablePaletteSync()
    }

    /**
     * Updates save slot palettes on slot changes, pulses difficult slot palettes, spins/shrinks
     * OAM affine matrix `3` while the suspend bookmark (`susSlotCur != 0xFF`) dismisses
     * (`unk44 != 0x100`), hides the bookmark once `unk44 < 0x10`, runs [cycleHighlightColor], and
     * increments [SaveDrawProc.frameCounter] (`sub_80AACBC` in the decomp).
     *
     * Partially ported from src/savedraw.c: sub_80AACBC. Verified (`PC-11h`, title continue run
     * `f1050..1213`, plus the `PC-cap1` frames): `sus_slot_cur != 0xFF` with `unk_44 != 0x100`
     * (the 16-per-frame spin and OAM affine matrix 3), the `unk_44 < 0x10` hide,
     * [cycleHighlightColor] and `unk_2a++`. Unverified: the `unk_3c != sus_slot` slot-change
     * branch (no captured run changes the slot there) and `SaveDrawSetDifficultSlotPalette` for a
     * hard-mode slot.
     */
    public fun updatePalettesAndBookmark(proc: Proc) {
        val state = proc.state as SaveDrawProc
        val menu = checkNotNull(proc.parent?.state as? SaveDrawSlotsParent) {
            "SaveDrawProc requires a SaveDrawSlotsParent parent"
        }

        if (state.lastSelectedSlot != menu.susSlot) {
            slotData.saveMenuInitSlotPalette(menu.susSlot)
            state.lastSelectedSlot = menu.susSlot and BYTE_MASK
        }

        slotData.saveDrawSetDifficultSlotPalette(state.frameCounter, state.lastSelectedSlot)
        hardware.enablePaletteSync()

        if (menu.susSlotCur != NO_SUSPEND_SLOT) {
            val angleScale = menu.bookmarkAngleScale and UINT16_MASK
            if (angleScale != REST_ANGLE_SCALE) {
                if (angleScale < MIN_SPIN_ANGLE_SCALE) {
                    menu.susSlotCur = NO_SUSPEND_SLOT
                } else {
                    val cosVal = sin[COS_TABLE_OFFSET + (angleScale and BYTE_MASK)].toInt()
                    val sinVal = sin[angleScale and BYTE_MASK].toInt()
                    oam.setObjAffine(
                        BOOKMARK_AFFINE_INDEX,
                        (cosVal * AFFINE_NUMERATOR_SCALE) / angleScale,
                        (-sinVal * AFFINE_NUMERATOR_SCALE) / angleScale,
                        (sinVal * AFFINE_NUMERATOR_SCALE) / angleScale,
                        (cosVal * AFFINE_NUMERATOR_SCALE) / angleScale,
                    )
                }
                menu.bookmarkAngleScale = (angleScale - SPIN_STEP) and UINT16_MASK
            }
        }

        cycleHighlightColor(state.frameCounter, state.lastSelectedSlot)
        state.frameCounter = (state.frameCounter + 1) and UINT16_MASK
    }

    /**
     * Advances and draws the 20 background fog particles (`gUnknown_020007E0[0..19]`) on sprite
     * layer `14` using the post-increment [frameCounter] (`SaveDrawProc.unk_2a`), and spawns new
     * particles via `AdvanceGetLCGRNValue()` while fewer than `19` remain active (`sub_80AB56C` in
     * the decomp).
     *
     * Transcribed from src/savedraw.c: sub_80AB56C (not verified: the bottom deactivation check
     * unk_04 > 0xB3F is never taken and unk_0a += unk_0d is unobservable because unk_0d stays 0
     * across PC-cap1; active drawing/clipping, velocity/acceleration updates, horizontal/top
     * deactivation, LCG spawning up to 19 particles, and layer 14 OAM output match PC-cap1)
     */
    public fun updateParticles(frameCounter: Int) {
        var activeCount = 0

        for (i in particles.indices) {
            val particle = particles[i]
            if (particle.active != 0) {
                if ((particle.posX + PARTICLE_X_DRAW_BIAS).toUInt() <= PARTICLE_X_DRAW_MAX) {
                    val x = (particle.posX / PARTICLE_SUBPIXELS) and OAM1_X_MASK
                    val y = (particle.posY / PARTICLE_SUBPIXELS) and OAM0_Y_MASK
                    val sprite = if (particle.posY <= PARTICLE_Y_TOP_MAX) {
                        particleTopSprite
                    } else {
                        particleBottomSprite
                    }
                    layers.putExt(PARTICLE_SPRITE_LAYER, x, y, sprite, PARTICLE_OAM2)
                }

                particle.posX += particle.velX
                particle.posY += particle.velY

                if ((frameCounter and PARTICLE_ACCEL_MASK) == 0) {
                    particle.velX = (particle.velX + particle.accelX).toShort().toInt()
                    particle.velY = (particle.velY + particle.accelY).toShort().toInt()
                }

                val outOfBounds =
                    (particle.posX + PARTICLE_X_OOB_BIAS).toUInt() > PARTICLE_X_OOB_MAX ||
                        particle.posY < PARTICLE_Y_MIN ||
                        particle.posY > PARTICLE_Y_MAX
                if (outOfBounds) {
                    particle.active = 0
                } else {
                    activeCount++
                }
            }
        }

        if (activeCount < PARTICLE_MAX_SPAWN_COUNT) {
            for (i in particles.indices) {
                val particle = particles[i]
                if (particle.active == 0 && lcg.advance() % SPAWN_CHANCE_MOD == 0) {
                    val coarseX = (lcg.advance() % SPAWN_X_COARSE_MOD - SPAWN_X_COARSE_BIAS) *
                        SPAWN_X_COARSE_STEP
                    val fineX = lcg.advance() % SPAWN_X_FINE_MOD
                    particle.posX = (coarseX + fineX) * PARTICLE_SUBPIXELS
                    particle.posY = SPAWN_Y
                    particle.velX = lcg.advance() % SPAWN_VX_MOD + SPAWN_VX_BASE
                    particle.velY = SPAWN_VY_BASE - (lcg.advance() % SPAWN_VY_MOD)
                    particle.accelX = lcg.advance() % SPAWN_AX_MOD + SPAWN_AX_BASE
                    particle.accelY = 0
                    particle.active = 1
                }
            }
        }
    }

    /** ROM addresses and particle/palette constants from `src/savedraw.c` and `src/savemenu.c`. */
    public companion object {
        /** ROM address of `gSinLookup` (`data/trig_rodata.s`). */
        public const val SIN_LOOKUP_ADDRESS: Int = 0x080D751C

        /** Number of entries in `gSinLookup` (`256 + 64` for `SIN` and `COS`). */
        public const val SIN_LOOKUP_SIZE: Int = 320

        /** ROM address of `Pal_08A28088` (16-color highlight cycle palette). */
        public const val PAL_CYCLE_ADDRESS: Int = 0x08A28088

        /** Number of halfword colors in `Pal_08A28088`. */
        public const val PAL_CYCLE_COLORS: Int = 16

        /** ROM address of `Sprite_08A20578` (`8x8` tile `0x1D1` lower fog particle). */
        public const val SPRITE_PARTICLE_BOTTOM_ADDRESS: Int = 0x08A20578

        /** ROM address of `Sprite_08A20580` (`8x8` tile `0x1F1` upper fog particle). */
        public const val SPRITE_PARTICLE_TOP_ADDRESS: Int = 0x08A20580

        /** Sprite layer used by `PutSpriteExt(0xe, ...)` in `sub_80AB56C`. */
        public const val PARTICLE_SPRITE_LAYER: Int = 14

        /** `OAM2_PAL(3)` passed as `oam2` in `sub_80AB56C` (OBJ palette bank 3). */
        public const val PARTICLE_OAM2: Int = 0x3000

        /** `gPaletteBuffer` index of the cursor highlight color (`PAL_OBJ_COLOR(1, 1)`). */
        public const val PAL_CURSOR_COLOR_OFFSET: Int = 0x111

        /** `gPaletteBuffer` base index of slot 0's cycled color (`PAL_OBJ_COLOR(10, 1)`). */
        public const val PAL_SLOT_BASE_COLOR_OFFSET: Int = 0x1A1

        /** Halfword stride in `gPaletteBuffer` between save slots (`0x20` = 2 palette banks). */
        public const val SLOT_PALETTE_STRIDE: Int = 0x20

        /** Wraps `frameCounter` to a 64-frame palette cycle (`& 0x3F`). */
        private const val PAL_CYCLE_MASK = 0x3F

        /** Divides the 64-frame counter by 4 (`>> 2`) to hold each color for 4 frames. */
        private const val PAL_CYCLE_SHIFT = 2

        /** `sus_slot_cur` sentinel (`0xFF`) when no suspend bookmark is active. */
        private const val NO_SUSPEND_SLOT = 0xFF

        /** `SaveMenuProc::unk_44` resting value (`0x100`), meaning no bookmark dismissal spin. */
        private const val REST_ANGLE_SCALE = 0x100

        /** Below `0x10`, the shrinking bookmark spin ends and clears `sus_slot_cur` to `0xFF`. */
        private const val MIN_SPIN_ANGLE_SCALE = 0x10

        /** Per-frame decrement of `unk_44` during suspend bookmark dismissal spin. */
        private const val SPIN_STEP = 16

        /** OAM affine matrix `3` (`OAM1_AFFINE_ID(3)` on `Sprite_08A20588`). */
        private const val BOOKMARK_AFFINE_INDEX = 3

        /** Quarter-turn (`64` entries) offset into `gSinLookup` implementing `COS(a)`. */
        private const val COS_TABLE_OFFSET = 0x40

        /** Numerator scale (`16`, turning 4.12 trig by `angleScale` into 8.8 OAM affine matrix). */
        private const val AFFINE_NUMERATOR_SCALE = 16

        /** Low-byte mask (`u8`) for `sus_slot` and trig table indices. */
        private const val BYTE_MASK = 0xFF

        /** 16-bit wrap mask (`u16`) for `unk_2a` and `unk_44`. */
        private const val UINT16_MASK = 0xFFFF

        /** `1/12`-pixel fixed-point units per screen pixel. */
        private const val PARTICLE_SUBPIXELS = 12

        /** Left bias (`0xC0 = 16 * 12`) so particles entering at `x = -16` still draw. */
        private const val PARTICLE_X_DRAW_BIAS = 0xC0

        /** Unsigned X draw ceiling (`0xC5F + 1 = 264 * 12`, i.e. visible range `-16..247` px). */
        private const val PARTICLE_X_DRAW_MAX = 0xC5Fu

        /** Upper-half screen Y threshold (`0x3BF = 80 * 12 - 1`) selecting `Sprite_08A20580`. */
        private const val PARTICLE_Y_TOP_MAX = 0x3BF

        /** Acceleration cadence mask (`(frameCounter & 3) == 0` applies accel every 4 frames). */
        private const val PARTICLE_ACCEL_MASK = 3

        /** Left out-of-bounds bias (`0x5A0 = 120 * 12`) allowing `-120 px` off-screen margin. */
        private const val PARTICLE_X_OOB_BIAS = 0x5A0

        /** Unsigned X out-of-bounds ceiling (`0x167F + 1 = 480 * 12`, i.e. `-120..359` px). */
        private const val PARTICLE_X_OOB_MAX = 0x167Fu

        /** Upper out-of-bounds Y threshold (`-0x3C0 = -80 * 12` px). */
        private const val PARTICLE_Y_MIN = -0x3C0

        /** Lower out-of-bounds Y threshold (`0xB3F + 1 = 240 * 12` px). */
        private const val PARTICLE_Y_MAX = 0xB3F

        /** Active particle cap (`19` = `0x13`); spawning pauses once 19+ of 20 slots are active. */
        private const val PARTICLE_MAX_SPAWN_COUNT = 0x13

        /** `OAM1_X` 9-bit mask (`include/ctc.h`). */
        private const val OAM1_X_MASK = 0x1FF

        /** `OAM0_Y` 8-bit mask (`include/ctc.h`). */
        private const val OAM0_Y_MASK = 0xFF

        /** `DivRem(..., 0xB) == 0` spawn probability (`1 in 11` per inactive particle slot). */
        private const val SPAWN_CHANCE_MOD = 0xB

        /** Coarse X bucket count (`17`, centered by subtracting `8` to span `-8..8`). */
        private const val SPAWN_X_COARSE_MOD = 0x11

        /** Centering bias for coarse X buckets (`-8..8`). */
        private const val SPAWN_X_COARSE_BIAS = 8

        /** Coarse X bucket width (`30` px = `0x1E`). */
        private const val SPAWN_X_COARSE_STEP = 0x1E

        /** Fine X jitter modulo (`0..30` px within a coarse bucket). */
        private const val SPAWN_X_FINE_MOD = 0x1F

        /** Initial spawn Y (`0x780 = 160 * 12`, `DISPLAY_HEIGHT` bottom edge of the screen). */
        private const val SPAWN_Y = 0x780

        /** Horizontal spawn velocity range (`0..6` added to [SPAWN_VX_BASE]). */
        private const val SPAWN_VX_MOD = 7

        /** Minimum horizontal spawn velocity (`6` = `0.5` px/frame rightward). */
        private const val SPAWN_VX_BASE = 6

        /** Base vertical spawn velocity (`-24` = `-2.0` px/frame upward). */
        private const val SPAWN_VY_BASE = -0x18

        /** Upward spawn velocity jitter (`0..24` subtracted from [SPAWN_VY_BASE]). */
        private const val SPAWN_VY_MOD = 0x19

        /** Horizontal acceleration range (`0..2` added to [SPAWN_AX_BASE]). */
        private const val SPAWN_AX_MOD = 3

        /** Minimum horizontal acceleration (`+1` `1/12`-px/frame per 4-frame tick). */
        private const val SPAWN_AX_BASE = 1
    }
}
