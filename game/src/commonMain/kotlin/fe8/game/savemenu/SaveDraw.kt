package fe8.game.savemenu

import fe8.game.RomView
import fe8.game.mapanim.ApProcs
import fe8.game.scene.IntConsumer
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.call
import gbafe.proc.ProcScripts.end
import gbafe.proc.ProcScripts.mark
import gbafe.proc.ProcScripts.name
import gbafe.proc.ProcScripts.repeat
import gbafe.proc.ProcScripts.setEndCb
import gbafe.render.BgHardware
import gbafe.render.BgVerticalScroll
import gbafe.render.LcdControl
import gbafe.render.OamBuffer

/**
 * Drifting fog background of the save / main menu (`SaveDraw_ScrollFogBG` in `src/savedraw.c`;
 * lifecycle, slot/banner sprites, cursor, and effects live in [SaveDrawLifecycle],
 * [SaveDrawSlots], [SaveDrawCursor], and [SaveDrawEffects]).
 *
 * The fog is background layer BG2 (`BGCHR_SAVEMENU_BGFOG`, `BGPAL_SAVEMENU_BGFOG` in
 * `include/savemenu.h`). Each frame it drifts diagonally, and each scanline gets its own
 * horizontal offset from `gSinLookup` so the fog ripples.
 */
public object SaveDraw {
    /**
     * Drift position of the fog, in 1/8 pixels on both axes.
     *
     * Ported from `struct SaveDrawProc::bg_x` and `bg_y` (u16 each in decomp).
     */
    public class Fog {
        /**
         * Horizontal position in 1/8 pixels (`bg_x`): +1 per frame, kept to 16 bits. Only the low
         * 12 bits are used for display (0..511 pixels).
         */
        public var bgX: Int = 0

        /**
         * Vertical position in 1/8 pixels (`bg_y`): +2 per frame, kept to 16 bits. Only
         * `(bgY / 8) & 0xFF` is used for display, which also seeds the sine angle.
         */
        public var bgY: Int = 0
    }

    /**
     * Moves the fog one frame: advances [fog], fills the scroll buffer's other half with one
     * horizontal offset per scanline, sets BG2's scroll in [lcd], and flips the buffer so the
     * new table is used from the next frame's HBlank handler.
     *
     * Per scanline the offset is `(sin(angle) / 0x300 + x) & 0x1FF`; `angle` starts at the
     * vertical pixel position and grows by 12 per scanline, so 160 lines cover 1908 angle
     * steps, wrapping the 256-entry table about 7.5 times (the ripple density).
     *
     * Ported from src/savedraw.c: SaveDraw_ScrollFogBG
     *
     * @param fog the persistent subpixel position state of the fog background.
     * @param scroll the per-scanline scroll buffer; register 0 is BG2's horizontal offset.
     * @param lcd receives the whole-frame BG2 position (`BG_SetPosition(BG_2, ...)`).
     * @param sin the first 256 entries of `gSinLookup` (s16, 4.12 fixed point; `SIN(a)` indexes
     *   it with `a & 0xFF`).
     */
    public fun scrollFogBg(fog: Fog, scroll: BgVerticalScroll, lcd: LcdControl, sin: ShortArray) {
        fog.bgX = (fog.bgX + 1) and UINT16_MASK
        fog.bgY = (fog.bgY + 2) and UINT16_MASK
        val pixelX = ((fog.bgX and SUBPIXEL_WRAP_MASK) shr SUBPIXEL_SHIFT).toShort().toInt()
        val bgY = (fog.bgY / SUBPIXELS_PER_PIXEL) and BYTE_MASK
        val bufferBase = scroll.bufferOffset(SCROLL_REGISTER_0, NEXT_FRAME_BUFFER)
        var scanlineAngle = bgY
        for (line in 0 until SCREEN_HEIGHT_LINES) {
            val waveOffset = sin[scanlineAngle and BYTE_MASK] / SINE_AMPLITUDE_DIVISOR
            scroll.buf[bufferBase + line] = ((waveOffset + pixelX) and SCROLL_MASK_9BIT).toShort()
            scanlineAngle += ANGLE_STEP_PER_LINE
        }
        lcd.setBgPosition(BG_LAYER_2, pixelX, bgY)
        scroll.flip()
    }

    /** GBA screen height in scanlines (`DISPLAY_HEIGHT`, include/gba/defines.h). */
    private const val SCREEN_HEIGHT_LINES = 160

    /** Background layer index for the drifting menu fog (`BG_2`). */
    private const val BG_LAYER_2 = 2

    /** Scroll register 0 of the buffer: BG2's horizontal offset (`REG_ADDR_BG2HOFS`). */
    private const val SCROLL_REGISTER_0 = 0

    /** `flip` argument true: the buffer half not currently shown, filled before the flip. */
    private const val NEXT_FRAME_BUFFER = 1

    /** Fog position units per screen pixel. */
    private const val SUBPIXELS_PER_PIXEL = 8

    /** Shift converting 1/8 pixels to pixels (`>> 3`); same as dividing by 8. */
    private const val SUBPIXEL_SHIFT = 3

    /** Keeps `bgX` in 0..4095, i.e. 0..511 pixels, the 9-bit scroll range (`& 0xfff`). */
    private const val SUBPIXEL_WRAP_MASK = 0xFFF

    /** Sine angle increment per scanline (`angle += 12`). */
    private const val ANGLE_STEP_PER_LINE = 12

    /**
     * Divisor turning the 4.12 sine into a pixel offset (`/ 0x300`): with a peak of 0x1000 the
     * offset ranges about -5..5 pixels (4096 / 768 = 5 1/3, truncated toward zero).
     */
    private const val SINE_AMPLITUDE_DIVISOR = 0x300

    /** Wrap of a horizontal scroll value to the hardware's 9 bits (`& 0x1ff`, 0..511). */
    private const val SCROLL_MASK_9BIT = 0x1FF

    /** Wrap to 0..255, used for the vertical pixel position and the sine index (`& 0xff`). */
    private const val BYTE_MASK = 0xFF

    /** Wrap of `bgX` / `bgY` to the decomp's u16 fields. */
    private const val UINT16_MASK = 0xFFFF
}

/**
 * Parent `SaveMenuProc` view read and updated by `SaveDraw_Init` and `SaveDraw_Loop_Main`
 * (`SAVE_MENU_PARENT(proc)` in `src/savedraw.c`). Implemented by [SaveMenuState].
 */
public interface SaveMenuParent {
    /** `sus_slot` (+0x2C, `u8`): selected save slot index (`0..2`). */
    public val susSlot: Int

    /** `sus_slot_cur` (+0x3F, `u8`): game slot of the active suspend save, or `0xFF` if none. */
    public var susSlotCur: Int

    /** `main_sel_bitfile` (+0x42, `u16`): chosen main menu option bitmask. */
    public val mainSelBitfile: Int

    /** `extra_sel_bitfile` (+0x35, `u8`): chosen extras option bitmask. */
    public val extraSelBitfile: Int

    /** `approc` (+0x60): suspend bookmark `ProcScr_ApProc` proc on tree 3, or null. */
    public var approc: Proc?
}

/**
 * Per-proc state of `ProcScr_savedraw` (`struct SaveDrawProc` past `PROC_HEADER` in
 * `include/savemenu.h`), implementing [SaveDrawParent] for [SaveDrawCursor].
 */
public class SaveDrawProc : SaveDrawParent {
    /**
     * `unk_29` (+0x29, `bool` in the decomp): non-zero while save drawing and cursor updates run;
     * cleared when the difficulty select screen opens and restored when it ends.
     */
    public var drawActive: Int = 0

    /**
     * `unk_2a` (+0x2A, `u16` in the decomp): animation frame counter incremented each active draw
     * frame by [SaveDrawEffects.updatePalettesAndBookmark]; drives highlight palette cycling,
     * difficult-slot pulsing, and fog particle acceleration cadence.
     */
    public var frameCounter: Int = 0

    /**
     * `unk_2c` (+0x2C, `u16` in the decomp): initialized to `0` in [SaveDrawLifecycle.saveDrawInit]
     * and never read elsewhere in the decomp; exact purpose unknown.
     */
    public var unk2c: Int = 0

    /**
     * `unk_2e` (+0x2E, `u16` in the decomp): initialized to `0x100` in
     * [SaveDrawLifecycle.saveDrawInit] and never read elsewhere in the decomp; exact purpose
     * unknown.
     */
    public var unk2e: Int = 0

    /**
     * `unk_30` (+0x30, `u16` in the decomp): initialized to `0` in [SaveDrawLifecycle.saveDrawInit]
     * and never read elsewhere in the decomp; exact purpose unknown.
     */
    public var unk30: Int = 0

    /**
     * `unk_32` (+0x32, `s8` in the decomp): initialized to `0` in [SaveDrawLifecycle.saveDrawInit]
     * and never read elsewhere in the decomp; exact purpose unknown.
     */
    public var unk32: Int = 0

    /**
     * `unk_33` (+0x33, `u8` in the decomp): active option bitmask (`extra_sel_bitfile` when
     * `MAIN_MENU_OPTION_EXTRAS` is active, otherwise `main_sel_bitfile` while `< 0x100`) recorded
     * in `SaveDraw_Loop_Main`; not read elsewhere in the decomp.
     */
    public var selectedOptionBitfile: Int = 0

    /**
     * `unk_34` (+0x34, `ProcPtr` in the decomp): child `gProcScr_SaveDrawCursor` proc started by
     * [SaveDrawLifecycle.saveDrawInit].
     */
    public override var drawCursorProc: Proc? = null

    /**
     * `unk_38` (+0x38, `u8` in the decomp): untouched by [SaveDrawLifecycle.saveDrawInit] and
     * unused elsewhere in the decomp; exact purpose unknown.
     */
    public var unk38: Int = 0

    /**
     * `unk_39` (+0x39, `u8` in the decomp): initialized to `0` in [SaveDrawLifecycle.saveDrawInit]
     * and never read elsewhere in the decomp; exact purpose unknown.
     */
    public var unk39: Int = 0

    /**
     * `unk_3a` (+0x3A, `u8` in the decomp): initialized to `0` in [SaveDrawLifecycle.saveDrawInit]
     * and never read elsewhere in the decomp; exact purpose unknown.
     */
    public var unk3a: Int = 0

    /**
     * `unk_3b` (+0x3B, `u8` in the decomp): initialized to `40` in
     * [SaveDrawLifecycle.saveDrawInit] and never read elsewhere in the decomp; exact purpose
     * unknown.
     */
    public var unk3b: Int = 0

    /**
     * `unk_3c` (+0x3C, `u8` in the decomp): last `SaveMenuProc::sus_slot` index (`0..2`) seen by
     * [SaveDrawEffects.updatePalettesAndBookmark]; triggers `SaveMenuInitSlotPalette` on change and
     * selects which slot's highlight palette cycles.
     */
    public var lastSelectedSlot: Int = 0

    /** `bg_x` / `bg_y` (+0x3E, +0x40, `u16` each in the decomp): fog background drift state. */
    public val fog: SaveDraw.Fog = SaveDraw.Fog()

    override val cursorDrawActive: Int
        get() = drawActive
}

/**
 * One particle entry of `gUnknown_020007E0[0x14]` (`struct Unknown020007E0` in
 * `include/savemenu.h`), reset by [SaveDrawLifecycle.resetParticles] (`sub_80AB548`) and stepped
 * by [SaveDrawEffects.updateParticles] (`sub_80AB56C`).
 */
public class SaveDrawParticle {
    /** `unk_00` (+0x00, `u32` in the decomp): fixed-point horizontal position (`1/12` pixel). */
    public var posX: Int = 0

    /** `unk_04` (+0x04, `int` in the decomp): fixed-point vertical position (`1/12` pixel). */
    public var posY: Int = 0

    /**
     * `unk_08` (+0x08, `s16` in the decomp): horizontal velocity (`1/12` pixels per frame).
     */
    public var velX: Int = 0

    /**
     * `unk_0a` (+0x0A, `s16` in the decomp): vertical velocity (`1/12` pixels per frame).
     */
    public var velY: Int = 0

    /**
     * `unk_0c` (+0x0C, `s8` in the decomp): horizontal acceleration applied every 4th frame
     * (untouched by [SaveDrawLifecycle.resetParticles]).
     */
    public var accelX: Int = 0

    /**
     * `unk_0d` (+0x0D, `s8` in the decomp): vertical acceleration applied every 4th frame; cleared
     * on spawn and untouched by [SaveDrawLifecycle.resetParticles].
     */
    public var accelY: Int = 0

    /** `unk_0e` (+0x0E, `s8` in the decomp): active flag (`0` = inactive, `1` = active). */
    public var active: Int = 0
}

/**
 * Lifecycle owner for `ProcScr_savedraw` (`src/savedraw.c`, `PC-4b`): starts and tears down
 * the save background proc, its child `gProcScr_SaveDrawCursor`, the suspend bookmark
 * `ProcScr_ApProc`, the HBlank [BgVerticalScroll] handler on `REG_BG2HOFS`, and the fog particle
 * array `gUnknown_020007E0`.
 *
 * @param engine proc scheduler running `ProcScr_savedraw`
 * @param hardware display hardware holding `hblank` and `lcd`
 * @param scroll per-scanline vertical scroll buffer (`gpBgVerticalScrollSt`)
 * @param oam OAM shadow buffer whose affine matrices `0..3` are initialized
 * @param cursor save menu cursor proc owner (`StartSaveDrawCursor`)
 * @param apProcs animation proc pool (`APProc_Create` for the suspend bookmark)
 * @param sin 256-entry `gSinLookup` table passed to [SaveDraw.scrollFogBg]
 * @param hooks optional `PC-4c1`/`PC-4c2` loop override
 */
public class SaveDrawLifecycle(
    private val engine: ProcEngine,
    private val hardware: BgHardware,
    private val scroll: BgVerticalScroll,
    private val oam: OamBuffer,
    private val cursor: SaveDrawCursor,
    private val apProcs: ApProcs,
    private val sin: ShortArray,
    public val hooks: Hooks = Hooks(),
) {
    /**
     * Creates a [SaveDrawLifecycle] loading the 256-entry `gSinLookup` sine table from [rom].
     */
    public constructor(
        engine: ProcEngine,
        hardware: BgHardware,
        scroll: BgVerticalScroll,
        oam: OamBuffer,
        cursor: SaveDrawCursor,
        apProcs: ApProcs,
        rom: RomView,
        hooks: Hooks = Hooks(),
    ) : this(
        engine,
        hardware,
        scroll,
        oam,
        cursor,
        apProcs,
        rom.pal(SIN_LOOKUP_ADDRESS, SIN_TABLE_SIZE),
        hooks,
    )

    /**
     * Callbacks for `SaveDraw_Loop_Main` (`PC-4c1` / `PC-4c2`), wired via [wireLoopMain].
     */
    public class Hooks(
        /**
         * `SaveDraw_Loop_Main` (`PC-4c1` / `PC-4c2`): callers can wire [SaveDrawSlots.loopMain]
         * and [SaveDrawEffects] via [wireLoopMain]. When null, [SaveDrawLifecycle] runs
         * [scrollFogBg] each frame so BG2 fog ripples and scrolls via HBlank.
         */
        public var loopMain: ProcFunc? = null,
    )

    /**
     * `gUnknown_020007E0[0x14]`: the 20 save background fog particles reset by [resetParticles].
     */
    public val particles: Array<SaveDrawParticle> = Array(PARTICLE_COUNT) { SaveDrawParticle() }

    /**
     * `ProcScr_savedraw` (`src/savedraw.c:679`): marks `PROC_MARK_SAVEDRAW`, registers
     * [saveDrawOnEnd], calls [saveDrawInit], and repeats [saveDrawLoopMain].
     *
     * Transcribed from src/savedraw.c: ProcScr_savedraw (not verified: script order and mark are
     * checked against the procs watch in SaveDrawLifecycleDifferentialTest, which cannot tag a
     * data array)
     */
    public val script: ProcScript = ProcScript(
        "ProcScr_savedraw",
        listOf(
            name("savedraw"),
            mark(PROC_MARK_SAVEDRAW),
            setEndCb(ProcFunc { saveDrawOnEnd() }),
            call(ProcFunc { saveDrawInit(it) }),
            repeat(ProcFunc { saveDrawLoopMain(it) }),
            end(),
        ),
        newState = { SaveDrawProc() },
    )

    /**
     * Starts `ProcScr_savedraw` as a child of [parent] (`SaveMenuProc`).
     *
     * Ported from src/savedraw.c: StartSaveDraw
     */
    public fun startSaveDraw(parent: Proc): Proc = engine.start(script, parent)

    /**
     * Initializes [SaveDrawProc], sets OAM affine matrices `0..3` to identity, starts the child
     * cursor proc and (when `susSlotCur != 0xFF`) the suspend bookmark `ProcScr_ApProc` on tree 3,
     * configures [BgVerticalScroll] for `REG_BG2HOFS`, runs the first fog scroll step, enables
     * HBlank scrolling, and clears [particles] via [resetParticles].
     *
     * Transcribed from src/savedraw.c: SaveDraw_Init (not verified: the `susSlotCur == 0xFF`
     * branch is unexercised in PC-cap1 where `susSlotCur == 0`, `SetObjAffine(0..3)` writes
     * identity over an already-identity OAM matrix buffer from `SaveMenu_InitScreen`, and
     * `sub_8014EF4(0)` masks already-zeroed `mode[0]`; `SaveDrawProc` fields, child cursor and
     * AP proc creation, `StartBgVerticalScroll`/`SetBgVerticalScrollPosition`,
     * `SaveDraw_ScrollFogBG`, `scrollEnabled = true`, and `sub_80AB548` match `r09459`)
     */
    public fun saveDrawInit(proc: Proc) {
        val state = proc.state as SaveDrawProc
        val menuParent = checkNotNull(proc.parent?.state as? SaveMenuParent) {
            "SaveDrawProc requires a SaveMenuParent parent"
        }

        state.drawActive = 1
        state.unk2c = 0
        state.unk2e = INITIAL_UNK_2E
        state.unk3a = 0
        state.unk3b = INITIAL_UNK_3B
        state.unk30 = 0
        state.unk32 = 0

        for (i in 0 until AFFINE_COUNT) {
            oam.setObjAffine(i, AFFINE_IDENTITY, 0, 0, AFFINE_IDENTITY)
        }

        state.frameCounter = 0
        state.drawCursorProc = cursor.startSaveDrawCursor(proc)
        state.unk39 = 0

        if (menuParent.susSlotCur == NO_SUSPEND_SLOT) {
            menuParent.approc = null
        } else {
            menuParent.approc = apProcs.create(
                SUSPEND_BOOKMARK_AP_ADDR,
                SUSPEND_BOOKMARK_X,
                menuParent.susSlotCur * SUSPEND_BOOKMARK_Y_STEP + SUSPEND_BOOKMARK_Y_BASE,
                SUSPEND_BOOKMARK_TILE_BASE,
                SUSPEND_BOOKMARK_ROT_SCALE_INDEX,
                SUSPEND_BOOKMARK_OBJ_LAYER,
            )
        }

        state.lastSelectedSlot = menuParent.susSlot and BYTE_MASK
        state.fog.bgY = 0
        state.fog.bgX = 0

        scroll.start(hardware.hblank)
        scroll.setPosition(SCROLL_REGISTER_0, REG_BG2HOFS)
        // Ensure register 0 uses scanline table mode rather than additive/masked scroll mode.
        scroll.sub8014EF4(SCROLL_REGISTER_0)

        SaveDraw.scrollFogBg(state.fog, scroll, hardware.lcd, sin)
        scroll.scrollEnabled = true

        resetParticles()
    }

    /**
     * Ends the HBlank vertical scroll when `ProcScr_savedraw` terminates (`SaveDraw_OnEnd`).
     *
     * Ported from src/savedraw.c: SaveDraw_OnEnd
     */
    public fun saveDrawOnEnd() {
        scroll.end(hardware.hblank)
    }

    /**
     * Resets all 20 entries of [particles] (`gUnknown_020007E0[0..19]`), leaving
     * [SaveDrawParticle.accelX] (`unk_0c`) and [SaveDrawParticle.accelY] (`unk_0d`) untouched.
     *
     * Ported from src/savedraw.c: sub_80AB548
     */
    public fun resetParticles() {
        for (i in 0 until PARTICLE_COUNT) {
            val particle = particles[i]
            particle.active = 0
            particle.posY = INITIAL_PARTICLE_POS
            particle.posX = INITIAL_PARTICLE_POS
            particle.velY = 0
            particle.velX = 0
        }
    }

    /**
     * Advances the BG2 fog background one frame for `proc` (`SaveDraw_ScrollFogBG`).
     */
    public fun scrollFogBg(proc: Proc) {
        SaveDraw.scrollFogBg((proc.state as SaveDrawProc).fog, scroll, hardware.lcd, sin)
    }

    /**
     * Wires [slots] (`PC-4c1`) and [effects] (`PC-4c2`) together with [scrollFogBg] into
     * [Hooks.loopMain] without per-frame allocations.
     */
    public fun wireLoopMain(slots: SaveDrawSlots, effects: SaveDrawEffects) {
        val paletteCycle: (Proc) -> Unit = effects::updatePalettesAndBookmark
        val scrollFog: (Proc) -> Unit = ::scrollFogBg
        val particles = IntConsumer { effects.updateParticles(it) }
        hooks.loopMain = ProcFunc { proc ->
            slots.loopMain(proc, paletteCycle, scrollFog, particles)
        }
    }

    /**
     * Dispatches the per-frame `SaveDraw_Loop_Main` body: runs [Hooks.loopMain] when wired, or
     * falls back to scrolling the BG2 fog alone when only lifecycle is active.
     */
    private fun saveDrawLoopMain(proc: Proc) {
        val custom = hooks.loopMain
        if (custom != null) {
            custom.invoke(proc)
        } else {
            scrollFogBg(proc)
        }
    }

    /** ROM addresses, proc mark, and particle constants from `src/savedraw.c` and `proc.h`. */
    public companion object {
        /** `PROC_MARK_SAVEDRAW` (`include/proc.h`). */
        public const val PROC_MARK_SAVEDRAW: Int = 12

        /** I/O register offset of `REG_ADDR_BG2HOFS` (`0x04000018`). */
        public const val REG_BG2HOFS: Int = 0x18

        /** Number of fog particle entries in `gUnknown_020007E0`. */
        public const val PARTICLE_COUNT: Int = 20

        /** ROM address of `gUnknown_08A280A8` (suspend bookmark AP definition). */
        public const val SUSPEND_BOOKMARK_AP_ADDR: Int = 0x08A280A8

        /** Initial X coordinate passed to `APProc_Create` in `SaveDraw_Init` (off-screen). */
        public const val SUSPEND_BOOKMARK_X: Int = 320

        /** Base vertical coordinate passed to `APProc_Create` in `SaveDraw_Init`. */
        public const val SUSPEND_BOOKMARK_Y_BASE: Int = 48

        /** Vertical step per slot passed to `APProc_Create` in `SaveDraw_Init`. */
        public const val SUSPEND_BOOKMARK_Y_STEP: Int = 32

        /**
         * `tileBase` (`OAM2_PAL(3) | OAM2_CHR(0x140)`) passed to `APProc_Create` in
         * `SaveDraw_Init`.
         */
        public const val SUSPEND_BOOKMARK_TILE_BASE: Int = 0x3140

        /** `objLayer` passed to `APProc_Create` in `SaveDraw_Init` (behind layer 4 slots). */
        public const val SUSPEND_BOOKMARK_OBJ_LAYER: Int = 4

        /** ROM address of `gSinLookup` (`data/trig_rodata.s`). */
        public const val SIN_LOOKUP_ADDRESS: Int = 0x080D751C

        /** Number of entries needed from `gSinLookup` for `SIN(a)` (`0..255`). */
        private const val SIN_TABLE_SIZE = 256

        /** Scroll buffer slot 0, bound to `REG_BG2HOFS`. */
        private const val SCROLL_REGISTER_0 = 0

        /** Initial value of `SaveDrawProc.unk_2e` in `SaveDraw_Init`. */
        private const val INITIAL_UNK_2E = 0x100

        /** Initial value of `SaveDrawProc.unk_3b` in `SaveDraw_Init`. */
        private const val INITIAL_UNK_3B = 40

        /** Number of OAM affine matrices (`0..3`) reset to identity in `SaveDraw_Init`. */
        private const val AFFINE_COUNT = 4

        /** Fixed-point 1.0 (`0x100`, 8.8) diagonal entry for an identity OAM affine matrix. */
        private const val AFFINE_IDENTITY = 0x100

        /** `sus_slot_cur` sentinel (`0xFF`) when no suspend save exists. */
        private const val NO_SUSPEND_SLOT = 0xFF

        /** `rotScaleIndex` (`0`) passed to `APProc_Create` for the suspend bookmark. */
        private const val SUSPEND_BOOKMARK_ROT_SCALE_INDEX = 0

        /** Initial `posX` / `posY` (`0xA0`) written by `sub_80AB548` when clearing particles. */
        private const val INITIAL_PARTICLE_POS = 0xA0

        /** Low-byte mask (`u8`) for `sus_slot` / byte-sized fields. */
        private const val BYTE_MASK = 0xFF
    }
}
