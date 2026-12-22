package fe8.game.ui

import fe8.game.RomView
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.block
import gbafe.proc.ProcScripts.call
import gbafe.proc.ProcScripts.end
import gbafe.proc.ProcScripts.label
import gbafe.proc.ProcScripts.name
import gbafe.proc.ProcScripts.repeat
import gbafe.render.BgHardware

/**
 * Per-proc state of `ProcScr_menu_scroll` (`struct MenuScrollBarProc` at `+0x2A..0x3B` in
 * `include/prepscreen.h`).
 */
public class MenuScrollBarState {
    /** `xBase` (+0x2A, u16): horizontal base screen coordinate of the scroll bar in pixels. */
    public var xBase: Int = 0

    /** `yBase` (+0x2C, u8): vertical base screen coordinate of the scroll bar in pixels. */
    public var yBase: Int = 0

    /** `numSegments` (+0x2D, u8): number of 8px vertical container segments. */
    public var numSegments: Int = 0

    /** `currentSegment` (+0x2E, u16): current vertical scroll offset. */
    public var currentSegment: Int = 0

    /** `prevSegment` (+0x30, u16): previous-frame [currentSegment] value. */
    public var prevSegment: Int = 0

    /** `numTotalRows` (+0x32, u16): total number of rows in the scrollable list. */
    public var numTotalRows: Int = 0

    /** `numVisibleRows` (+0x34, u8): number of rows visible at once without scrolling. */
    public var numVisibleRows: Int = 0

    /** `oam2Chr` (+0x36, u16): OAM attribute 2 base character index (`chr >> 5`). */
    public var oam2Chr: Int = 0

    /** `oam2Pal` (+0x38, u16): OAM attribute 2 palette bank field (`pal << 12`). */
    public var oam2Pal: Int = 0

    /** `topArrowFrameIdx` (+0x3A, u8): top arrow animation frame counter (`>> 3` gives 0..5). */
    public var topArrowFrameIdx: Int = 0

    /**
     * `bottomArrowFrameIdx` (+0x3B, u8): bottom arrow animation frame counter (`>> 3` gives 0..5).
     */
    public var bottomArrowFrameIdx: Int = 0
}

/**
 * Menu scroll bar proc (`src/prep_menuscroll.c`) used by the unit list and prep screens.
 *
 * Manages `ProcScr_menu_scroll`, its [MenuScrollBarState] configuration (`xBase`, `yBase`,
 * `numSegments`, `currentSegment`, `numTotalRows`, `numVisibleRows`), and loading
 * `Img_MenuScrollBar` / `Pal_MenuScrollBar` into OBJ VRAM and palette memory.
 */
public class MenuScrollBar(
    private val engine: ProcEngine,
    private val rom: RomView,
    private val hardware: BgHardware,
) {
    private val initFunc = ProcFunc { menuScrollInit(it) }
    private val loopFunc = ProcFunc { menuScrollLoop(it) }

    /**
     * Proc script for the menu scroll bar (`ProcScr_menu_scroll` at `0x08A18808`).
     *
     * Transcribed from src/prep_menuscroll.c: ProcScr_menu_scroll (not verified: procs watch
     * confirms `menu_scroll` name, `MenuScroll_Init` setup, and `MenuScroll_Loop` repeat at
     * `scrCur = 4`, while label 1 `PROC_BLOCK` via `LockMenuScrollBar` is unexercised and data
     * tables are not in `decomp_functions.tsv`)
     */
    public val script: ProcScript = ProcScript(
        "ProcScr_menu_scroll",
        listOf(
            name("menu_scroll"),
            call(initFunc),
            label(0),
            repeat(loopFunc),
            label(1),
            block(),
            end(),
        ),
        newState = { MenuScrollBarState() },
    )

    /**
     * Initializes [MenuScrollBarState] fields to zero and sets default OAM2 attributes
     * (`oam2Chr = 0x390`, `oam2Pal = 0x1000`).
     *
     * Ported from src/prep_menuscroll.c: MenuScroll_Init
     */
    public fun menuScrollInit(proc: Proc) {
        val st = proc.state as MenuScrollBarState
        st.xBase = 0
        st.yBase = 0
        st.numSegments = 0
        st.currentSegment = 0
        st.numTotalRows = st.currentSegment
        st.numVisibleRows = 0
        st.prevSegment = st.currentSegment
        st.oam2Chr = DEFAULT_OAM2_CHR
        st.oam2Pal = DEFAULT_OAM2_PAL
        st.topArrowFrameIdx = 0
        st.bottomArrowFrameIdx = 0
    }

    /**
     * Per-frame scroll bar update on [proc]; returns early without drawing OAM when
     * `numTotalRows <= numVisibleRows`.
     *
     * Partially ported from src/prep_menuscroll.c: MenuScroll_Loop
     *
     * Verified: `numTotalRows <= numVisibleRows` early return (`numTotalRows = 2 <= 6` in
     * `ram_trace_prologue_unit_list`).
     * Unverified: `numTotalRows > numVisibleRows` container, bar segment, decal, and arrow OAM
     * draw (excluded).
     */
    public fun menuScrollLoop(proc: Proc) {
        val st = proc.state as MenuScrollBarState
        if (st.numTotalRows <= st.numVisibleRows) {
            return
        }
        error("MenuScroll_Loop bar/arrow sprite draw is not ported (IS-5f)")
    }

    /**
     * Starts `ProcScr_menu_scroll` as a child of [parent] (or on `PROC_TREE_VSYNC` when [parent]
     * is `null`).
     *
     * Ported from src/prep_menuscroll.c: StartMenuScrollBar
     */
    public fun startMenuScrollBar(parent: Proc?): Proc = if (parent != null) {
        engine.start(script, parent)
    } else {
        engine.start(script, PROC_TREE_VSYNC)
    }

    /**
     * Sets the active `ProcScr_menu_scroll` screen position to `([x], [y])`.
     *
     * Ported from src/prep_menuscroll.c: PutMenuScrollBarAt
     */
    public fun putMenuScrollBarAt(x: Int, y: Int) {
        val proc = engine.find(script) ?: return
        val st = proc.state as MenuScrollBarState
        st.xBase = x and U16_MASK
        st.yBase = y and U8_MASK
    }

    /**
     * Updates the active `ProcScr_menu_scroll` segment count, current segment, total rows, and
     * visible rows.
     *
     * Ported from src/prep_menuscroll.c: UpdateMenuScrollBarConfig
     */
    public fun updateMenuScrollBarConfig(
        segments: Int,
        currentSegment: Int,
        totalRows: Int,
        visibleRows: Int,
    ) {
        val proc = engine.find(script) ?: return
        val st = proc.state as MenuScrollBarState
        st.numSegments = segments and U8_MASK
        st.currentSegment = currentSegment and U16_MASK
        st.numTotalRows = totalRows and U16_MASK
        st.numVisibleRows = visibleRows and U8_MASK
    }

    /**
     * Loads `Pal_MenuScrollBar` into OBJ palette bank [pal] (`pal + 0x10` in `gPaletteBuffer`),
     * decompresses `Img_MenuScrollBar` into OBJ VRAM at `0x06010000 + [chr]`, and updates
     * `oam2Chr` (`chr >> 5`) and `oam2Pal` (`pal << 12`) on the active `ProcScr_menu_scroll`.
     *
     * Ported from src/prep_menuscroll.c: InitMenuScrollBarImg
     */
    public fun initMenuScrollBarImg(chr: Int, pal: Int) {
        val palStart = (pal + OBJ_PAL_OFFSET) * COLORS_PER_BANK
        for (i in 0 until COLORS_PER_BANK) {
            hardware.palette[palStart + i] = rom.u16(PAL_MENU_SCROLL_BAR + i * 2).toShort()
        }
        hardware.enablePaletteSync()

        rom.decompressInto(IMG_MENU_SCROLL_BAR, hardware.vram, OBJ_VRAM0 + chr)

        val proc = engine.find(script) ?: return
        val st = proc.state as MenuScrollBarState
        st.oam2Chr = (chr ushr 5) and U16_MASK
        st.oam2Pal = (pal shl 12) and U16_MASK
    }

    /** ROM addresses and hardware constants for `MenuScrollBar`. */
    public companion object {
        /** ROM address of `Img_MenuScrollBar` (`data/data_A195B0.s`). */
        public const val IMG_MENU_SCROLL_BAR: Int = 0x08A19C0C

        /** ROM address of `Pal_MenuScrollBar` (`data/data_A195B0.s`). */
        public const val PAL_MENU_SCROLL_BAR: Int = 0x08A19CAC

        private const val PROC_TREE_VSYNC = 0
        private const val OBJ_VRAM0 = 0x10000
        private const val OBJ_PAL_OFFSET = 0x10
        private const val COLORS_PER_BANK = 16
        private const val DEFAULT_OAM2_CHR = 0x390
        private const val DEFAULT_OAM2_PAL = 0x1000
        private const val U8_MASK = 0xFF
        private const val U16_MASK = 0xFFFF
    }
}
