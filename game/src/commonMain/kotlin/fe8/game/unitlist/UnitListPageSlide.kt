package fe8.game.unitlist

import fe8.game.RomView
import fe8.game.ui.ItemIcon
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.render.BgHardware

/**
 * Unit list screen page-change slide transitions (`IS-5c`, `src/unitlistscreen.c`):
 * [startPageChange] (`UnitList_StartPageChange`), [sub8091D54], and [sub8091F10].
 */
public class UnitListPageSlide(
    private val engine: ProcEngine,
    private val rom: RomView,
    private val hardware: BgHardware,
    private val state: UnitListState = UnitListState(),
    private val drawnIconLookupTable: ByteArray = ByteArray(
        ItemIcon.MAX_ICON_COUNT * ItemIcon.ICON_ENTRY_SIZE,
    ),
    private val iconGfxIdLookupTable: ByteArray = ByteArray(ItemIcon.MAX_ICON_GFX_COUNT),
    /** Callbacks into `IS-5b` row, column-name, sort-label, and page-header renderers. */
    public val hooks: Hooks = Hooks(),
) {
    /** `IS-5b` rendering callbacks invoked at page-transition boundaries. */
    public class Hooks {
        /** `UnitList_PutRow(proc, unitNum, tm, page, putName)` (`IS-5b`). */
        public var putRow: (
            proc: Proc,
            unitNum: Int,
            tm: ShortArray,
            page: Int,
            putName: Boolean,
        ) -> Unit = { _, _, _, _, _ -> }

        /** `UnitList_DrawColumnNames(tm, page)` (`IS-5b`). */
        public var drawColumnNames: (tm: ShortArray, page: Int) -> Unit = { _, _ -> }

        /** `sub_8090238(key)` (`IS-5b`): draws the active sort-key label on BG2 `(21, 1)`. */
        public var drawSortKeyLabel: (key: Int) -> Unit = {}

        /** `sub_8092298(maxPages, page, drawHeaders)` (`IS-5b`). */
        public var drawPageHeaders: (maxPages: Int, page: Int, drawHeaders: Boolean) -> Unit =
            { _, _, _ -> }
    }

    /**
     * Ported from src/unitlistscreen.c: UnitList_StartPageChange
     *
     * Stages the outgoing page's rows (`gUnknown_0200D7E0`) and column names
     * (`gUnknown_0200DFE0`), saves [UnitListState.prevPage], and resets slide counters.
     */
    public fun startPageChange(proc: Proc) {
        val st = procState(proc)

        st.bg0ScratchTm.fill(0)

        val firstRow = st.yScrollOff / 16
        var row = firstRow
        while (row < firstRow + VISIBLE_ROWS && row < st.sortedUnitCount) {
            hooks.putRow(proc, row, st.bg0ScratchTm, st.page, false)
            row++
        }

        st.bg2ScratchTm.fill(0)
        hooks.drawColumnNames(st.bg2ScratchTm, st.page)

        st.unk3c = 0
        st.prevPage = st.page
        st.slideProgress = 0
    }

    /**
     * Ported from src/unitlistscreen.c: sub_8091D54
     *
     * Advances the page slide-out transition over `gUnknown_08A17B30`. Once `slideProgress >= 20`,
     * commits [UnitListState.pageTarget] to [UnitListState.page], clears the BG0/BG2 content
     * regions, resets weapon icon cache and graphics, redraws sort-key/header/scratch buffers for
     * the incoming page, resets slide counters, and breaks the repeat callback.
     * Note: the C `r4 >= 8` EWRAM overrun past `gUnknown_0200F15C[8]` is excluded; only valid
     * indices `0..7` are filled.
     */
    public fun sub8091D54(proc: Proc) {
        val st = procState(proc)

        st.slideProgress += rom.u8(ADDR_SLIDE_OUT_CURVE + st.unk3c)
        if (st.slideProgress > SLIDE_COLS) {
            st.slideProgress = SLIDE_COLS
        }
        st.unk3c++

        val bg0 = hardware.mapBuffer(0)
        val bg2 = hardware.mapBuffer(2)
        val startRow = st.yScrollOff / 8
        val endRow = startRow + VISIBLE_TILE_ROWS
        val forward = st.pageTarget > st.page

        for (i in 0 until SLIDE_COLS) {
            val srcCol = if (forward) {
                if (i + st.slideProgress > SLIDE_COLS) {
                    0
                } else {
                    i + st.slideProgress + SCRATCH_COL_START
                }
            } else {
                if (i < st.slideProgress) 0 else i - st.slideProgress + SCRATCH_COL_START
            }

            for (r4 in startRow until endRow) {
                val row = r4 and 0x1F
                val dstOff = BG0_DATA_COL_START + row * TILEMAP_STRIDE
                bg0[dstOff + i] = st.bg0ScratchTm[row * TILEMAP_STRIDE + srcCol]
            }

            for (r4 in 0 until HEADER_TILE_ROWS) {
                val dstOff = BG2_HEADER_OFFSET + r4 * TILEMAP_STRIDE
                bg2[dstOff + i] = st.bg2ScratchTm[r4 * TILEMAP_STRIDE + srcCol]
            }
        }

        hardware.enableBgSyncByMask(BG0_SYNC_BIT or BG2_SYNC_BIT)

        if (st.slideProgress < SLIDE_COLS) {
            return
        }

        st.page = st.pageTarget

        fillRect(bg2, BG2_HEADER_OFFSET, BG_CLEAR_W, BG2_CLEAR_H, 0)
        fillRect(bg0, BG0_DATA_COL_START, BG_CLEAR_W, BG0_CLEAR_H, 0)

        st.weaponIconCache.fill(0xFF)

        ItemIcon.resetIconGraphics(drawnIconLookupTable, iconGfxIdLookupTable)
        hooks.drawSortKeyLabel(st.sortKey)

        val firstRow = st.yScrollOff / 16
        var row = firstRow
        while (row < firstRow + VISIBLE_ROWS && row < st.sortedUnitCount) {
            hooks.putRow(proc, row, st.bg0ScratchTm, st.page, false)
            row++
        }

        hooks.drawColumnNames(st.bg2ScratchTm, st.page)
        hooks.drawPageHeaders(st.maxPages, st.page, false)

        st.slideProgress = 0
        st.unk3c = 0

        engine.breakProc(proc)
    }

    /**
     * Ported from src/unitlistscreen.c: sub_8091F10
     *
     * Advances the page slide-in transition over `gUnknown_08A17B36`, copying columns from
     * `gUnknown_0200D7E0` / `gUnknown_0200DFE0` into BG0/BG2, and breaks the repeat callback once
     * `slideProgress >= 20`.
     */
    public fun sub8091F10(proc: Proc) {
        val st = procState(proc)

        st.slideProgress += rom.u8(ADDR_SLIDE_IN_CURVE + st.unk3c)
        if (st.slideProgress > SLIDE_COLS) {
            st.slideProgress = SLIDE_COLS
        }
        st.unk3c++

        val bg0 = hardware.mapBuffer(0)
        val bg2 = hardware.mapBuffer(2)
        val startRow = st.yScrollOff / 8
        val endRow = startRow + VISIBLE_TILE_ROWS
        val progress = st.slideProgress

        val forward = st.pageTarget > st.prevPage
        for (r5 in 0 until progress) {
            val shiftedCol = r5 + SLIDE_IN_RIGHT_OFFSET - progress
            val dstCol = if (forward) shiftedCol else r5 + BG0_DATA_COL_START
            val srcCol = if (forward) r5 + SCRATCH_COL_START else shiftedCol
            for (r4 in startRow until endRow) {
                val row = r4 and 0x1F
                bg0[row * TILEMAP_STRIDE + dstCol] = st.bg0ScratchTm[row * TILEMAP_STRIDE + srcCol]
            }
            for (r4 in 0 until HEADER_TILE_ROWS) {
                bg2[(r4 + HEADER_START_ROW) * TILEMAP_STRIDE + dstCol] =
                    st.bg2ScratchTm[r4 * TILEMAP_STRIDE + srcCol]
            }
        }

        hardware.enableBgSyncByMask(BG0_SYNC_BIT or BG2_SYNC_BIT)

        if (st.slideProgress >= SLIDE_COLS) {
            engine.breakProc(proc)
        }
    }

    private fun procState(proc: Proc): UnitListState = (proc.state as? UnitListState) ?: state

    private fun fillRect(tm: ShortArray, at: Int, w: Int, h: Int, value: Int) {
        val shortVal = value.toShort()
        for (row in 0..h) {
            val start = at + row * TILEMAP_STRIDE
            tm.fill(shortVal, start, start + w + 1)
        }
    }

    /** Slide-curve ROM addresses and tilemap geometry constants. */
    public companion object {
        /** ROM address of `gUnknown_08A17B30` (6-step slide-out delta table). */
        private const val ADDR_SLIDE_OUT_CURVE = 0x08A17B30

        /** ROM address of `gUnknown_08A17B36` (10-step slide-in delta table). */
        private const val ADDR_SLIDE_IN_CURVE = 0x08A17B36

        private const val SLIDE_COLS = 20
        private const val VISIBLE_ROWS = 6
        private const val VISIBLE_TILE_ROWS = 12
        private const val HEADER_TILE_ROWS = 2
        private const val HEADER_START_ROW = 5
        private const val TILEMAP_STRIDE = 0x20

        private const val BG0_DATA_COL_START = 8
        private const val SCRATCH_COL_START = 8
        private const val BG2_HEADER_OFFSET = 0xA8
        private const val SLIDE_IN_RIGHT_OFFSET = 0x1C

        private const val BG_CLEAR_W = 0x16
        private const val BG2_CLEAR_H = 1
        private const val BG0_CLEAR_H = 0x1F

        private const val BG0_SYNC_BIT = 1 shl 0
        private const val BG2_SYNC_BIT = 1 shl 2
    }
}
