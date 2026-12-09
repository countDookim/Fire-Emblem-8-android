package fe8.game.statscreen

import fe8.game.RomView
import fe8.game.bm.UnitTable
import fe8.game.scene.IntSupplier
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.call
import gbafe.proc.ProcScripts.end
import gbafe.proc.ProcScripts.goto
import gbafe.proc.ProcScripts.label
import gbafe.proc.ProcScripts.repeat
import gbafe.proc.ProcScripts.sleep
import gbafe.proc.ProcScripts.yield
import gbafe.render.BgHardware
import gbafe.render.LcdControl
import gbafe.render.OamBuffer
import gbafe.render.SpriteLayers
import gbafe.render.SpriteObject

/**
 * Per-proc state for stat-screen page-name and page-number sprite controllers
 * (`struct StatScreenPageNameProc` in `include/statscreen.h`).
 *
 * Uses [xLeftCursor], [xRightCursor], [animTimerLeft], [animTimerRight], [animSpeedLeft], and
 * [animSpeedRight] for `gProcScr_SSPageNumCtrl`, and [pageNum] and [yScale] for
 * `gProcScr_SSPageNameCtrl`.
 */
public class StatScreenPageNameState {
    /** `xLeftCursor` (s16, +0x2A): screen X of the left page-arrow cursor. */
    public var xLeftCursor: Int = 0

    /** `xRightCursor` (s16, +0x2C): screen X of the right page-arrow cursor. */
    public var xRightCursor: Int = 0

    /** `animTimerLeft` (u16, +0x2E): animation frame accumulator for the left arrow. */
    public var animTimerLeft: Int = 0

    /** `animTimerRight` (u16, +0x30): animation frame accumulator for the right arrow. */
    public var animTimerRight: Int = 0

    /** `animSpeedLeft` (s16, +0x32): per-frame increment for [animTimerLeft]. */
    public var animSpeedLeft: Int = 0

    /** `animSpeedRight` (s16, +0x34): per-frame increment for [animTimerRight]. */
    public var animSpeedRight: Int = 0

    /** `pageNum` (u8, +0x36): page index currently displayed by `gProcScr_SSPageNameCtrl`. */
    public var pageNum: Int = 0

    /**
     * `yScale` (s16, +0x38): vertical scale numerator (`1..PAGENAME_SCALE_TIME`, `6 == 1.0x`)
     * for `PageNameCtrl_AnimOut` / `PageNameCtrl_AnimIn`.
     */
    public var yScale: Int = 0
}

/**
 * Stat-screen chrome controllers (`src/statscreen.c`), covering page-name animation
 * ([pageNameCtrlScript], [displayPageNameSprite], [pageNameCtrlOnInit], [pageNameCtrlOnIdle],
 * [pageNameCtrlAnimOut], [pageNameCtrlAnimIn]), page-number / indicator sprites
 * ([pageNumCtrlScript], [pageNumCtrlOnInit], [pageNumCtrlCheckSlide], [pageNumCtrlUpdateArrows],
 * [pageNumCtrlUpdatePageNum], [pageNumCtrlDisplayMuPlatform], [pageNumCtrlDisplayBlinkIcons]),
 * glow alpha blending ([glowBlendCtrlScript], [glowBlendCtrlOnInit], [glowBlendCtrlOnLoop],
 * [startGlowBlendCtrl], [endGlowBlendCtrl]), and BG vertical offset syncing ([bgOffCtrlScript],
 * [bgOffCtrlOnLoop]).
 *
 * Pre-loads `sSprite_PageNameBack`, `sPageNameSpriteLut`, `sPageNameChrOffsetLut`, and the
 * shared `gObject_*` sprite shapes from [rom] on first use and performs zero per-frame heap
 * allocations.
 */
public class StatScreenChrome(
    private val engine: ProcEngine,
    private val rom: RomView,
    private val hardware: BgHardware,
    private val oam: OamBuffer,
    private val layers: SpriteLayers,
    private val state: StatScreenState,
    private val gameClock: () -> Int,
    private val units: UnitTable? = null,
    private val updateStatArrowSprites: (x: Int, y: Int, isDown: Boolean) -> Unit =
        { _, _, _ -> },
    private val lcd: LcdControl? = null,
) {
    private val lcdControl: LcdControl get() = lcd ?: hardware.lcd

    /** Unboxed clock source; when set, read instead of [gameClock] to avoid per-frame boxing. */
    public var clockSource: IntSupplier? = null

    private fun now(): Int {
        val source = clockSource
        return if (source != null) source() else gameClock()
    }
    private val pageNameBackSprite: SpriteObject by lazy(LazyThreadSafetyMode.NONE) {
        rom.objN(SPRITE_PAGE_NAME_BACK)
    }

    private val pageNameSprites: Array<SpriteObject> by lazy(LazyThreadSafetyMode.NONE) {
        Array(PAGE_COUNT) { pageId ->
            rom.objN(rom.u32(PAGE_NAME_SPRITE_LUT + pageId * PTR_BYTES))
        }
    }

    private val pageNameChrOffsets: IntArray by lazy(LazyThreadSafetyMode.NONE) {
        IntArray(PAGE_COUNT) { pageId ->
            rom.u16(PAGE_NAME_CHR_OFFSET_LUT + pageId * U16_BYTES)
        }
    }

    private val object8x8: SpriteObject by lazy(LazyThreadSafetyMode.NONE) {
        rom.objN(G_OBJECT_8X8)
    }

    private val object8x16: SpriteObject by lazy(LazyThreadSafetyMode.NONE) {
        rom.objN(G_OBJECT_8X16)
    }

    private val object32x16: SpriteObject by lazy(LazyThreadSafetyMode.NONE) {
        rom.objN(G_OBJECT_32X16)
    }

    private val object8x16HFlipped: SpriteObject by lazy(LazyThreadSafetyMode.NONE) {
        rom.objN(G_OBJECT_8X16_HFLIPPED)
    }

    /**
     * Page-name sprite animation proc script (`gProcScr_SSPageNameCtrl` at `0x08A00938` in
     * `src/statscreen.c`): initializes affine slot 8 and `pageNum`, loops idle display until
     * `pageSlideKey != 0`, scales vertically out to 0, sleeps 1 frame, scales the new page back
     * in, and returns to label 0.
     *
     * Transcribed from src/statscreen.c: gProcScr_SSPageNameCtrl (not verified: script command
     * order is checked against the procs watch in `StatScreenPageNameDifferentialTest`, which
     * cannot tag a script)
     */
    public val pageNameCtrlScript: ProcScript = ProcScript(
        "gProcScr_SSPageNameCtrl",
        listOf(
            call(ProcFunc { pageNameCtrlOnInit(it) }),
            label(0),
            repeat(ProcFunc { pageNameCtrlOnIdle(it) }),
            repeat(ProcFunc { pageNameCtrlAnimOut(it) }),
            sleep(1),
            repeat(ProcFunc { pageNameCtrlAnimIn(it) }),
            goto(0),
            end(),
        ),
        newState = { StatScreenPageNameState() },
    )

    /**
     * Submits the page-name backdrop (`sSprite_PageNameBack`) and label (`sPageNameSpriteLut`)
     * sprites to layer 4 offset by `gStatScreen.xDispOff` / `gStatScreen.yDispOff`, writes the
     * clock-cycled highlight color from `gUnknown_08A027FC[pageId]` to `PAL_OBJ(3) + 0xE`, and
     * enables palette sync.
     *
     * Ported from src/statscreen.c: DisplayPageNameSprite
     */
    public fun displayPageNameSprite(pageId: Int) {
        layers.put(
            LAYER_PAGE_NAME,
            BACK_X + state.xDispOff,
            BACK_Y + state.yDispOff,
            pageNameBackSprite,
            BACK_OAM2,
        )
        layers.put(
            LAYER_PAGE_NAME,
            NAME_X + state.xDispOff,
            NAME_Y + state.yDispOff,
            pageNameSprites[pageId],
            NAME_OAM2_BASE + pageNameChrOffsets[pageId],
        )

        val colorId = (now() / PAL_CYCLE_DIVISOR) % PAL_CYCLE_COLORS
        val palColor = rom.u16(
            PAL_PAGE_NAME_CYCLE + (pageId * PAL_CYCLE_COLORS + colorId) * U16_BYTES,
        )
        hardware.palette[PAL_PAGE_NAME_INDEX] = palColor.toShort()
        hardware.enablePaletteSync()
    }

    /**
     * Sets OAM affine matrix slot 8 to identity (`pa = 0x100, pb = 0, pc = 0, pd = 0x100`) and
     * initializes [StatScreenPageNameState.pageNum] from `gStatScreen.page`.
     *
     * Ported from src/statscreen.c: PageNameCtrl_OnInit
     */
    public fun pageNameCtrlOnInit(proc: Proc) {
        oam.setObjAffine(
            AFFINE_SLOT,
            AFFINE_IDENTITY_SCALE,
            0,
            0,
            AFFINE_IDENTITY_SCALE,
        )
        (proc.state as StatScreenPageNameState).pageNum = state.page and U8_MASK
    }

    /**
     * Draws the current `pageNum` sprite each frame; if `gStatScreen.pageSlideKey != 0`, sets
     * `yScale = PAGENAME_SCALE_TIME - 1` (`5`) and breaks to begin [pageNameCtrlAnimOut],
     * otherwise keeps `pageNum` synced to `gStatScreen.page`.
     *
     * Ported from src/statscreen.c: PageNameCtrl_OnIdle
     */
    public fun pageNameCtrlOnIdle(proc: Proc) {
        val ps = proc.state as StatScreenPageNameState
        displayPageNameSprite(ps.pageNum)
        if (state.pageSlideKey != 0) {
            ps.yScale = PAGENAME_SCALE_TIME - 1
            engine.breakProc(proc)
            return
        }
        ps.pageNum = state.page and U8_MASK
    }

    /**
     * Updates OAM affine matrix slot 8 vertical scale for the outgoing page (`yScale` 5 down to 1),
     * draws `ps.pageNum`, decrements `yScale`, and resets `yScale = 1` before breaking when it
     * reaches 0.
     *
     * Ported from src/statscreen.c: PageNameCtrl_AnimOut
     */
    public fun pageNameCtrlAnimOut(proc: Proc) {
        val ps = proc.state as StatScreenPageNameState
        setPageNameYScaleAffine(ps.yScale)
        displayPageNameSprite(ps.pageNum)
        ps.yScale = (ps.yScale - 1).toShort().toInt()
        if (ps.yScale == 0) {
            ps.yScale = 1
            engine.breakProc(proc)
        }
    }

    /**
     * Updates OAM affine matrix slot 8 vertical scale for the incoming page (`yScale` 1 up to 6),
     * draws `gStatScreen.page`, increments `yScale`, and sets `pageNum = gStatScreen.page` before
     * breaking once `yScale > PAGENAME_SCALE_TIME`.
     *
     * Ported from src/statscreen.c: PageNameCtrl_AnimIn
     */
    public fun pageNameCtrlAnimIn(proc: Proc) {
        val ps = proc.state as StatScreenPageNameState
        setPageNameYScaleAffine(ps.yScale)
        displayPageNameSprite(state.page)
        ps.yScale = (ps.yScale + 1).toShort().toInt()
        if (ps.yScale > PAGENAME_SCALE_TIME) {
            ps.pageNum = state.page and U8_MASK
            engine.breakProc(proc)
        }
    }

    private fun setPageNameYScaleAffine(yScale: Int) {
        val yDiv = (yScale * AFFINE_IDENTITY_SCALE) / PAGENAME_SCALE_TIME
        oam.setObjAffine(
            AFFINE_SLOT,
            AFFINE_IDENTITY_SCALE,
            0,
            0,
            (COS_ZERO * AFFINE_PA_SHIFT) / yDiv,
        )
    }

    /**
     * Stat-screen page-number and indicator sprite proc script (`gProcScr_SSPageNumCtrl` in
     * `src/statscreen.c`): initializes cursor positions and timers, yields one frame, then on each
     * frame checks slide kickback, updates arrow animations, draws the `page/pageAmt` counter,
     * draws the MU platform, and draws rescue/rescued blink icons before looping.
     *
     * Transcribed from src/statscreen.c: gProcScr_SSPageNumCtrl (not verified: script command
     * order is checked against the procs watch in `StatScreenPageNumDifferentialTest`, which
     * cannot tag a script)
     */
    public val pageNumCtrlScript: ProcScript = ProcScript(
        "gProcScr_SSPageNumCtrl",
        listOf(
            call(ProcFunc { pageNumCtrlOnInit(it) }),
            label(0),
            yield(),
            call(ProcFunc { pageNumCtrlCheckSlide(it) }),
            call(ProcFunc { pageNumCtrlUpdateArrows(it) }),
            call(ProcFunc { pageNumCtrlUpdatePageNum(it) }),
            call(ProcFunc { pageNumCtrlDisplayMuPlatform(it) }),
            call(ProcFunc { pageNumCtrlDisplayBlinkIcons(it) }),
            goto(0),
            end(),
        ),
        newState = { StatScreenPageNameState() },
    )

    /**
     * Initializes the left/right page arrow cursor X positions, zeroes both animation timers, and
     * sets both animation speeds to [PAGENUM_ANIMSPEED].
     *
     * Ported from src/statscreen.c: PageNumCtrl_OnInit
     */
    public fun pageNumCtrlOnInit(proc: Proc) {
        val ps = proc.state as StatScreenPageNameState
        ps.xLeftCursor = PAGENUM_LEFTARROW_X
        ps.xRightCursor = PAGENUM_RIGHTARROW_X
        ps.animTimerRight = 0
        ps.animTimerLeft = 0
        ps.animSpeedRight = PAGENUM_ANIMSPEED
        ps.animSpeedLeft = PAGENUM_ANIMSPEED
    }

    /**
     * Reacts to `gStatScreen.pageSlideKey` by kicking the corresponding arrow outward by
     * [PAGENUM_SELECT_XOFF] and boosting its animation speed to [PAGENUM_SELECT_ANIMSPEED], then
     * clears `gStatScreen.pageSlideKey`.
     *
     * Ported from src/statscreen.c: PageNumCtrl_CheckSlide
     */
    public fun pageNumCtrlCheckSlide(proc: Proc) {
        val ps = proc.state as StatScreenPageNameState
        if (state.pageSlideKey and DPAD_LEFT != 0) {
            ps.animSpeedLeft = PAGENUM_SELECT_ANIMSPEED
            ps.xLeftCursor = PAGENUM_LEFTARROW_X - PAGENUM_SELECT_XOFF
        }
        if (state.pageSlideKey and DPAD_RIGHT != 0) {
            ps.animSpeedRight = PAGENUM_SELECT_ANIMSPEED
            ps.xRightCursor = PAGENUM_RIGHTARROW_X + PAGENUM_SELECT_XOFF
        }
        state.pageSlideKey = 0
    }

    /**
     * Advances the left and right page-arrow animation timers, decays boosted speeds toward
     * [PAGENUM_ANIMSPEED], nudges displaced cursors back toward rest every 4th game-clock tick,
     * and submits both arrow sprites on layer 0.
     *
     * Ported from src/statscreen.c: PageNumCtrl_UpdateArrows
     */
    public fun pageNumCtrlUpdateArrows(proc: Proc) {
        val ps = proc.state as StatScreenPageNameState
        val baseref = ARROW_CHR_BASE + (StatScreenState.OBJPAL_4 shl 12) + (1 shl 10)

        ps.animTimerLeft = (ps.animTimerLeft + ps.animSpeedLeft) and U16_MASK
        ps.animTimerRight = (ps.animTimerRight + ps.animSpeedRight) and U16_MASK

        if (ps.animSpeedLeft > PAGENUM_ANIMSPEED) {
            ps.animSpeedLeft--
        }
        if (ps.animSpeedRight > PAGENUM_ANIMSPEED) {
            ps.animSpeedRight--
        }

        if ((now() % ARROW_NUDGE_PERIOD) == 0) {
            if (ps.xLeftCursor < PAGENUM_LEFTARROW_X) {
                ps.xLeftCursor++
            }
            if (ps.xRightCursor > PAGENUM_RIGHTARROW_X) {
                ps.xRightCursor--
            }
        }

        val leftTile = baseref + ARROW_TILE_OFFSET + ((ps.animTimerLeft shr 5) % ARROW_FRAME_COUNT)
        layers.put(
            LAYER_ARROWS,
            state.xDispOff + ps.xLeftCursor,
            state.yDispOff + PAGENUM_LEFTARROW_Y,
            object8x16,
            leftTile,
        )

        val rightTile =
            baseref + ARROW_TILE_OFFSET + ((ps.animTimerRight shr 5) % ARROW_FRAME_COUNT)
        layers.put(
            LAYER_ARROWS,
            state.xDispOff + ps.xRightCursor,
            state.yDispOff + PAGENUM_RIGHTARROW_Y,
            object8x16HFlipped,
            rightTile,
        )
    }

    /**
     * Submits the `page + 1`, slash, and `pageAmt` 8x8 sprites on layer 2 at
     * ([PAGENUM_DISPLAY_X], [PAGENUM_DISPLAY_Y]) offset by `gStatScreen.xDispOff` / `yDispOff`.
     *
     * Ported from src/statscreen.c: PageNumCtrl_UpdatePageNum
     */
    public fun pageNumCtrlUpdatePageNum(@Suppress("UNUSED_PARAMETER") proc: Proc) {
        val baseOam2 = PAGENUM_CHR + (StatScreenState.OBJPAL_4 shl 12) + (3 shl 10)
        val xBase = state.xDispOff + PAGENUM_DISPLAY_X
        val y = state.yDispOff + PAGENUM_DISPLAY_Y

        layers.put(
            LAYER_PAGE_NUM,
            xBase + PAGENUM_AMT_X_OFF,
            y,
            object8x8,
            baseOam2 + state.pageAmt,
        )
        layers.put(LAYER_PAGE_NUM, xBase + PAGENUM_SLASH_X_OFF, y, object8x8, baseOam2)
        layers.put(LAYER_PAGE_NUM, xBase, y, object8x8, baseOam2 + state.page + 1)
    }

    /**
     * Submits the 32x16 map-unit platform sprite on layer 11 at `(64 + xDispOff, 131 + yDispOff)`.
     *
     * Ported from src/statscreen.c: PageNumCtrl_DisplayMuPlatform
     */
    public fun pageNumCtrlDisplayMuPlatform(@Suppress("UNUSED_PARAMETER") proc: Proc) {
        layers.put(
            LAYER_MU_PLATFORM,
            state.xDispOff + MU_PLATFORM_X,
            state.yDispOff + MU_PLATFORM_Y,
            object32x16,
            MU_PLATFORM_OAM2,
        )
    }

    /**
     * Displays stat-boost arrows and rescue/rescued blink icons on layer 4 when not in transition.
     *
     * Partially ported from src/statscreen.c: PageNumCtrl_DisplayBlinkIcons (verified:
     * non-rescuing/non-rescued guards emit no layer 4 blink icon against hardware OAM in IS-cap1;
     * unverified: US_RESCUING/US_RESCUED true branches unexercised in IS-cap1)
     */
    public fun pageNumCtrlDisplayBlinkIcons(@Suppress("UNUSED_PARAMETER") proc: Proc) {
        val displayIcon = (now() % BLINK_PERIOD) < BLINK_ON_FRAMES
        val unitTable = units
        val unitId = state.unit
        if (!state.inTransition && unitTable != null && unitId != 0) {
            val unitState = unitTable.state(unitId)
            val rescuePal = PALID_LUT[unitTable.rescue(unitId) shr 6] and 0xF
            val oam2 = BLINK_ICON_CHR + (rescuePal shl 12) + (2 shl 10)
            if (
                state.page == StatScreenState.PAGE_0 &&
                (unitState and UnitTable.US_RESCUING) != 0
            ) {
                updateStatArrowSprites(120, 40, true)
                updateStatArrowSprites(120, 56, true)
                if (displayIcon) {
                    layers.put(LAYER_PAGE_NAME, 184, 78, object8x8, oam2)
                }
            }
            if ((unitState and UnitTable.US_RESCUED) != 0) {
                if (displayIcon) {
                    layers.put(LAYER_PAGE_NAME, 10, 86, object8x8, oam2)
                }
            }
        }
    }

    /**
     * Stat-screen glow blend proc script (`gProcScr_SSGlowyBlendCtrl` at `0x08A00844` in
     * `src/statscreen.c`): yields one frame, initializes BG1-to-BG3 alpha blending via
     * [glowBlendCtrlOnInit], and loops [glowBlendCtrlOnLoop] to pulse EVA between `0` and `8`.
     *
     * Transcribed from src/statscreen.c: gProcScr_SSGlowyBlendCtrl (not verified: script command
     * order is checked against the procs watch in `StatScreenGlowAndBgOffDifferentialTest`,
     * which cannot tag a script)
     */
    public val glowBlendCtrlScript: ProcScript = ProcScript(
        "gProcScr_SSGlowyBlendCtrl",
        listOf(
            yield(),
            call(ProcFunc { glowBlendCtrlOnInit(it) }),
            repeat(ProcFunc { glowBlendCtrlOnLoop(it) }),
            end(),
        ),
        newState = { StatScreenEffectState() },
    )

    /**
     * Stat-screen BG vertical offset proc script (`gProcScr_SSBgOffsetCtrl` at `0x08A009C8` in
     * `src/statscreen.c`): repeats [bgOffCtrlOnLoop] each frame until ended.
     *
     * Transcribed from src/statscreen.c: gProcScr_SSBgOffsetCtrl (not verified: script command
     * order is checked against the procs watch in `StatScreenGlowAndBgOffDifferentialTest`,
     * which cannot tag a script)
     */
    public val bgOffCtrlScript: ProcScript = ProcScript(
        "gProcScr_SSBgOffsetCtrl",
        listOf(
            repeat(ProcFunc { bgOffCtrlOnLoop(it) }),
            end(),
        ),
    )

    /**
     * Enables all display layers (`BG0..3` and `OBJ`), resets glow [StatScreenEffectState.timer]
     * and [StatScreenEffectState.blendDirection] to `0`, and configures alpha blending from
     * `BG1` (target A) to `BG3` (target B) with initial `(EVA = 0, EVB = 0x10)`.
     *
     * Ported from src/statscreen.c: GlowBlendCtrl_OnInit
     */
    public fun glowBlendCtrlOnInit(proc: Proc) {
        val eff = proc.state as StatScreenEffectState
        lcdControl.setDispEnable(1, 1, 1, 1, 1)
        eff.timer = 0
        eff.blendDirection = 0
        lcdControl.setBlendConfig(BLEND_EFFECT_ALPHA, eff.timer, BLEND_MAX, 0)
        lcdControl.setBlendTargetA(0, 1, 0, 0, 0)
        lcdControl.setBlendTargetB(0, 0, 0, 1, 0)
    }

    /**
     * Advances the glow blend triangle wave (`timer` `0 -> 0x40 -> 0`) and updates alpha blend
     * coefficients `(timer ushr 3, 0x10)`.
     *
     * Ported from src/statscreen.c: GlowBlendCtrl_OnLoop
     */
    public fun glowBlendCtrlOnLoop(proc: Proc) {
        val eff = proc.state as StatScreenEffectState
        if (eff.blendDirection == 0) {
            if (++eff.timer >= GLOW_TIMER_MAX) {
                eff.blendDirection++
            }
        } else {
            if (--eff.timer <= 0) {
                eff.blendDirection = 0
            }
        }
        lcdControl.setBlendConfig(BLEND_EFFECT_ALPHA, eff.timer ushr 3, BLEND_MAX, 0)
    }

    /**
     * Starts [glowBlendCtrlScript] on root proc tree `PROC_TREE_3`.
     *
     * Ported from src/statscreen.c: StartGlowBlendCtrl
     */
    public fun startGlowBlendCtrl() {
        engine.start(glowBlendCtrlScript, PROC_TREE_3)
    }

    /**
     * Ends every active [glowBlendCtrlScript] proc and disables `BG1` in `DISPCNT` so the halo
     * layer does not bleed during unit slides.
     *
     * Ported from src/statscreen.c: EndGlowBlendCtrl
     */
    public fun endGlowBlendCtrl(@Suppress("UNUSED_PARAMETER") proc: Proc? = null) {
        engine.endEach(glowBlendCtrlScript)
        lcdControl.setDispEnable(1, 0, 1, 1, 1)
    }

    /**
     * Syncs `BG0VOFS` and `BG2VOFS` to `(-gStatScreen.yDispOff) and 0xFF` each frame so the
     * stat-screen text and box layers track vertical unit-slide offsets.
     *
     * Ported from src/statscreen.c: BgOffCtrl_OnLoop
     */
    public fun bgOffCtrlOnLoop(@Suppress("UNUSED_PARAMETER") proc: Proc) {
        val yBg = (-state.yDispOff) and U8_MASK
        lcdControl.setBgPosition(0, 0, yBg)
        lcdControl.setBgPosition(2, 0, yBg)
    }

    /** ROM addresses, OAM/palette constants, and animation parameters for stat-screen chrome. */
    public companion object {
        /** ROM address of `sSprite_Page0Name` (`src/statscreen.c`). */
        public const val SPRITE_PAGE_0_NAME: Int = 0x08A008BC

        /** ROM address of `sSprite_Page1Name` (`src/statscreen.c`). */
        public const val SPRITE_PAGE_1_NAME: Int = 0x08A008D0

        /** ROM address of `sSprite_Page2Name` (`src/statscreen.c`). */
        public const val SPRITE_PAGE_2_NAME: Int = 0x08A008DE

        /** ROM address of `sSprite_PageNameBack` (`src/statscreen.c`). */
        public const val SPRITE_PAGE_NAME_BACK: Int = 0x08A008FE

        /** ROM address of `sPageNameSpriteLut` (`src/statscreen.c`). */
        public const val PAGE_NAME_SPRITE_LUT: Int = 0x08A00924

        /** ROM address of `sPageNameChrOffsetLut` (`src/statscreen.c`). */
        public const val PAGE_NAME_CHR_OFFSET_LUT: Int = 0x08A00930

        /** ROM address of `gUnknown_08A027FC` (3 pages x 16 u16 cycle colors). */
        public const val PAL_PAGE_NAME_CYCLE: Int = 0x08A027FC

        /** `PAGENAME_SCALE_TIME` (`src/statscreen.c`): frames for page-name scale in/out. */
        public const val PAGENAME_SCALE_TIME: Int = 6

        /** Sprite layer used by `DisplayPageNameSprite` (`PutSprite(4, ...)`). */
        public const val LAYER_PAGE_NAME: Int = 4

        /** OAM affine matrix slot reserved for page-name scaling (`OAM1_AFFINE_ID(8)`). */
        public const val AFFINE_SLOT: Int = 8

        /** `gPaletteBuffer` index for `PAL_OBJ(3) + 0xE` (`(0x10 + 3) * 16 + 0xE = 0x13E`). */
        public const val PAL_PAGE_NAME_INDEX: Int = (0x10 + 3) * 16 + 0xE

        /** `PAGENUM_LEFTARROW_X` (`src/statscreen.c`): neutral X coordinate of the left arrow. */
        public const val PAGENUM_LEFTARROW_X: Int = 103

        /** `PAGENUM_LEFTARROW_Y` (`src/statscreen.c`): neutral Y coordinate of the left arrow. */
        public const val PAGENUM_LEFTARROW_Y: Int = 3

        /** `PAGENUM_RIGHTARROW_X` (`src/statscreen.c`): neutral X coordinate of the right arrow. */
        public const val PAGENUM_RIGHTARROW_X: Int = 217

        /** `PAGENUM_RIGHTARROW_Y` (`src/statscreen.c`): neutral Y coordinate of the right arrow. */
        public const val PAGENUM_RIGHTARROW_Y: Int = 3

        /** `PAGENUM_SELECT_XOFF` (`src/statscreen.c`): horizontal kickback on page slide. */
        public const val PAGENUM_SELECT_XOFF: Int = 6

        /** `PAGENUM_ANIMSPEED` (`src/statscreen.c`): idle arrow animation speed. */
        public const val PAGENUM_ANIMSPEED: Int = 4

        /** `PAGENUM_SELECT_ANIMSPEED` (`src/statscreen.c`): boosted arrow speed on page slide. */
        public const val PAGENUM_SELECT_ANIMSPEED: Int = 31

        /** `PAGENUM_DISPLAY_X` (`src/statscreen.c`): base X coordinate of the page counter. */
        public const val PAGENUM_DISPLAY_X: Int = 215

        /** `PAGENUM_DISPLAY_Y` (`src/statscreen.c`): base Y coordinate of the page counter. */
        public const val PAGENUM_DISPLAY_Y: Int = 17

        /** ROM address of `gObject_8x8` (`src/ctc.c`). */
        public const val G_OBJECT_8X8: Int = 0x08590F44

        /** ROM address of `gObject_8x16` (`src/ctc.c`). */
        public const val G_OBJECT_8X16: Int = 0x08590F64

        /** ROM address of `gObject_32x16` (`src/ctc.c`). */
        public const val G_OBJECT_32X16: Int = 0x08590F8C

        /** ROM address of `gObject_8x16_HFlipped` (`src/ctc.c`). */
        public const val G_OBJECT_8X16_HFLIPPED: Int = 0x08590FB4

        /** Palette bank LUT indexed by `unit.rescue shr 6` in `PageNumCtrl_DisplayBlinkIcons`. */
        public val PALID_LUT: IntArray = intArrayOf(0xC, 0xE, 0xD)

        private const val PAGE_COUNT = StatScreenState.PAGE_MAX
        private const val PAL_CYCLE_COLORS = 16
        private const val PAL_CYCLE_DIVISOR = 4
        private const val U16_BYTES = 2
        private const val PTR_BYTES = 4
        private const val U8_MASK = 0xFF
        private const val U16_MASK = 0xFFFF

        private const val DPAD_RIGHT = 0x0010
        private const val DPAD_LEFT = 0x0020

        /** Sprite layer used by `PageNumCtrl_UpdateArrows` (`PutSprite(0, ...)`). */
        public const val LAYER_ARROWS: Int = 0

        /** Sprite layer used by `PageNumCtrl_UpdatePageNum` (`PutSprite(2, ...)`). */
        public const val LAYER_PAGE_NUM: Int = 2

        /** Sprite layer used by `PageNumCtrl_DisplayMuPlatform` (`PutSprite(11, ...)`). */
        public const val LAYER_MU_PLATFORM: Int = 11

        private const val ARROW_CHR_BASE = 0x240
        private const val ARROW_TILE_OFFSET = 0x5A
        private const val ARROW_FRAME_COUNT = 6
        private const val ARROW_NUDGE_PERIOD = 4

        private const val PAGENUM_CHR = 0x289
        private const val PAGENUM_AMT_X_OFF = 13
        private const val PAGENUM_SLASH_X_OFF = 7

        private const val MU_PLATFORM_X = 64
        private const val MU_PLATFORM_Y = 131
        private const val MU_PLATFORM_OAM2 = 0x28F + (StatScreenState.OBJPAL_4 shl 12) + (3 shl 10)

        private const val BLINK_PERIOD = 32
        private const val BLINK_ON_FRAMES = 20
        private const val BLINK_ICON_CHR = 3

        private const val BACK_X = 111
        private const val BACK_Y = 1
        private const val BACK_OAM2 = 0x4293 + 0xC00

        private const val NAME_X = 114
        private const val NAME_Y = 0
        private const val NAME_OAM2_BASE = 0x3240 + 0xC00

        private const val AFFINE_IDENTITY_SCALE = 0x100
        private const val COS_ZERO = 0x1000
        private const val AFFINE_PA_SHIFT = 16

        private const val PROC_TREE_3 = 3
        private const val BLEND_EFFECT_ALPHA = 1
        private const val BLEND_MAX = 0x10
        private const val GLOW_TIMER_MAX = 0x40
    }
}
