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
import gbafe.render.SpriteLayers
import gbafe.render.SpriteObject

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
    private val sprites: SpriteLayers? = null,
) {
    private val containerSprite: SpriteObject = rom.objN(SPRITE_CONTAINER)
    private val topDecalSprite: SpriteObject = rom.objN(SPRITE_TOP_DECAL)
    private val bottomDecalSprite: SpriteObject = rom.objN(SPRITE_BOTTOM_DECAL)
    private val segmentSprites: Array<SpriteObject?> = Array(9) { idx ->
        if (idx == 0) null else rom.objN(rom.u32(SEGMENT_SPRITES_ADDR + idx * 4))
    }
    private val arrowSprites: Array<SpriteObject> = Array(6) { idx ->
        rom.objN(rom.u32(ARROW_SPRITES_ADDR + idx * 4))
    }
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
     * `numTotalRows <= numVisibleRows`, otherwise draws container, active thumb segments, top and
     * bottom decals, and animated scroll arrows onto sprite layer 4.
     *
     * Ported from src/prep_menuscroll.c: MenuScroll_Loop
     */
    public fun menuScrollLoop(proc: Proc) {
        val st = proc.state as MenuScrollBarState
        val oam2 = st.oam2Chr + st.oam2Pal

        if (st.numTotalRows <= st.numVisibleRows) {
            return
        }

        val layer = sprites ?: return
        var i = 0
        while (i < st.numSegments) {
            layer.putExt(4, st.xBase + 1, st.yBase + 1 + 8 * i, containerSprite, oam2)
            i++
        }

        if (i != 0) {
            val r7 = (st.numSegments shl 0x13).toLong() and 0xFFFFFFFFL
            val curSeg = st.currentSegment and U16_MASK
            val totalRows = (st.numTotalRows and U16_MASK).toLong()
            if (totalRows > st.numVisibleRows) {
                val sp04 = r7 / totalRows
                val sp08 = (r7 * st.numVisibleRows.toLong()) / totalRows

                if (curSeg != 0) {
                    layer.putExt(
                        4,
                        st.xBase + OAM1_VFLIP + 1,
                        st.yBase - 8,
                        arrowSprites[st.topArrowFrameIdx ushr 3],
                        oam2,
                    )
                }

                val fullSegs = (sp08 ushr 0x13).toInt()
                val thumbYOff = ((sp04 * curSeg.toLong()) ushr 0x14).toInt()
                i = 0
                while (i < fullSegs) {
                    layer.putExt(
                        4,
                        st.xBase + 1,
                        st.yBase + thumbYOff + 1 + i * 8,
                        segmentSprites[8]!!,
                        oam2,
                    )
                    i++
                }

                if (((curSeg ushr 4) + st.numVisibleRows) == totalRows.toInt()) {
                    val rem = st.numSegments * 8 - (thumbYOff + i * 8)
                    if (rem in 1..8) {
                        layer.putExt(
                            4,
                            st.xBase + 1,
                            st.yBase + thumbYOff + 1 + i * 8,
                            segmentSprites[rem]!!,
                            oam2,
                        )
                    }
                } else {
                    val part = ((sp08 ushr 0x10) and 7L).toInt()
                    if (part != 0) {
                        layer.putExt(
                            4,
                            st.xBase + 1,
                            st.yBase + thumbYOff + 1 + i * 8,
                            segmentSprites[part]!!,
                            oam2,
                        )
                    }
                    layer.putExt(
                        4,
                        st.xBase + 1,
                        st.numSegments * 8 + st.yBase + 2,
                        arrowSprites[st.bottomArrowFrameIdx ushr 3],
                        oam2,
                    )
                }
            }

            layer.putExt(4, st.xBase + 1, st.yBase - 7, topDecalSprite, oam2)
            layer.putExt(4, st.xBase + 1, st.yBase + st.numSegments * 8 + 1, bottomDecalSprite, oam2)
        }

        if (st.prevSegment != st.currentSegment) {
            if (st.prevSegment > st.currentSegment) {
                st.topArrowFrameIdx += 3
            }
            if (st.prevSegment < st.currentSegment) {
                st.bottomArrowFrameIdx += 3
            }
            st.prevSegment = st.currentSegment
        }

        st.topArrowFrameIdx = (st.topArrowFrameIdx + 1) and U8_MASK
        st.bottomArrowFrameIdx = (st.bottomArrowFrameIdx + 1) and U8_MASK

        if ((st.topArrowFrameIdx ushr 3) > 5) {
            st.topArrowFrameIdx = 0
        }
        if ((st.bottomArrowFrameIdx ushr 3) > 5) {
            st.bottomArrowFrameIdx = 0
        }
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

    /**
     * Starts `ProcScr_menu_scroll`, sets its position to `([x], [y])`, loads its palette/tiles at
     * [chr] / [pal], and returns the started proc.
     *
     * Ported from src/prep_menuscroll.c: StartMenuScrollBarExt
     */
    public fun startMenuScrollBarExt(parent: Proc?, x: Int, y: Int, chr: Int, pal: Int): Proc {
        val proc = startMenuScrollBar(parent)
        val st = proc.state as MenuScrollBarState
        st.xBase = x and U16_MASK
        st.yBase = y and U8_MASK

        val palStart = (pal + OBJ_PAL_OFFSET) * COLORS_PER_BANK
        for (i in 0 until COLORS_PER_BANK) {
            hardware.palette[palStart + i] = rom.u16(PAL_MENU_SCROLL_BAR + i * 2).toShort()
        }
        hardware.enablePaletteSync()

        rom.decompressInto(IMG_MENU_SCROLL_BAR, hardware.vram, OBJ_VRAM0 + chr)
        st.oam2Chr = (chr ushr 5) and U16_MASK
        st.oam2Pal = (pal shl 12) and U16_MASK
        return proc
    }

    /**
     * Transitions the active `ProcScr_menu_scroll` to label 1 (`PROC_BLOCK`), pausing drawing.
     *
     * Ported from src/prep_menuscroll.c: LockMenuScrollBar
     */
    public fun lockMenuScrollBar() {
        engine.find(script)?.let { engine.goto(it, 1) }
    }

    /**
     * Transitions the active `ProcScr_menu_scroll` back to label 0 (`MenuScroll_Loop`).
     *
     * Ported from src/prep_menuscroll.c: UnlockMenuScrollBar
     */
    public fun unlockMenuScrollBar() {
        engine.find(script)?.let { engine.goto(it, 0) }
    }

    /**
     * Ends the active `ProcScr_menu_scroll` proc if one is running.
     *
     * Ported from src/prep_menuscroll.c: EndMenuScrollBar
     */
    public fun endMenuScrollBar() {
        engine.find(script)?.let { engine.end(it) }
    }

    /** ROM addresses and hardware constants for `MenuScrollBar`. */
    public companion object {
        /** ROM address of `Img_MenuScrollBar` (`data/data_A195B0.s`). */
        public const val IMG_MENU_SCROLL_BAR: Int = 0x08A19C0C

        /** ROM address of `Pal_MenuScrollBar` (`data/data_A195B0.s`). */
        public const val PAL_MENU_SCROLL_BAR: Int = 0x08A19CAC

        private const val SPRITE_CONTAINER = 0x08A18744
        private const val SPRITE_TOP_DECAL = 0x08A1874C
        private const val SPRITE_BOTTOM_DECAL = 0x08A18754
        private const val SEGMENT_SPRITES_ADDR = 0x08A1879C
        private const val ARROW_SPRITES_ADDR = 0x08A187F0
        private const val OAM1_VFLIP = 1 shl 13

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
