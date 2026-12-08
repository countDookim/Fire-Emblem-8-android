package fe8.game.statscreen

import fe8.game.RomView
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
import gbafe.render.BgHardware
import gbafe.render.OamBuffer
import gbafe.render.SpriteLayers
import gbafe.render.SpriteObject

/**
 * Per-proc state for stat-screen page-name and page-number sprite controllers
 * (`struct StatScreenPageNameProc` in `include/statscreen.h`).
 *
 * `IS-1h` uses [pageNum] and [yScale] for `gProcScr_SSPageNameCtrl`; `IS-1j` will add the
 * `PageNumCtrl` cursor/timer fields here.
 */
public class StatScreenPageNameState {
    /** `pageNum` (u8, +0x36): page index currently displayed by `gProcScr_SSPageNameCtrl`. */
    public var pageNum: Int = 0

    /**
     * `yScale` (s16, +0x38): vertical scale numerator (`1..PAGENAME_SCALE_TIME`, `6 == 1.0x`)
     * for `PageNameCtrl_AnimOut` / `PageNameCtrl_AnimIn`.
     */
    public var yScale: Int = 0
}

/**
 * Stat-screen chrome controllers (`src/statscreen.c`), starting with page-name animation
 * ([pageNameCtrlScript], [displayPageNameSprite], [pageNameCtrlOnInit], [pageNameCtrlOnIdle],
 * [pageNameCtrlAnimOut], [pageNameCtrlAnimIn]).
 *
 * Pre-loads `sSprite_PageNameBack`, `sPageNameSpriteLut`, and `sPageNameChrOffsetLut` from
 * [rom] on first use and performs zero per-frame heap allocations.
 */
public class StatScreenChrome(
    private val engine: ProcEngine,
    private val rom: RomView,
    private val hardware: BgHardware,
    private val oam: OamBuffer,
    private val layers: SpriteLayers,
    private val state: StatScreenState,
    private val gameClock: () -> Int,
) {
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

        val colorId = (gameClock() / PAL_CYCLE_DIVISOR) % PAL_CYCLE_COLORS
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

        private const val PAGE_COUNT = StatScreenState.PAGE_MAX
        private const val PAL_CYCLE_COLORS = 16
        private const val PAL_CYCLE_DIVISOR = 4
        private const val U16_BYTES = 2
        private const val PTR_BYTES = 4
        private const val U8_MASK = 0xFF

        private const val BACK_X = 111
        private const val BACK_Y = 1
        private const val BACK_OAM2 = 0x4293 + 0xC00

        private const val NAME_X = 114
        private const val NAME_Y = 0
        private const val NAME_OAM2_BASE = 0x3240 + 0xC00

        private const val AFFINE_IDENTITY_SCALE = 0x100
        private const val COS_ZERO = 0x1000
        private const val AFFINE_PA_SHIFT = 16
    }
}
