package fe8.game.statscreen

import gbafe.render.BgHardware

/**
 * Stat-bar bitmap synthesis and 4bpp VRAM tile packing (`src/statbar.c` and `src/bmlib.c`),
 * reusable across [StatScreenPage0] (`IS-1c`) and the weapon/support page (`IS-1e`).
 *
 * Pre-allocates [bitmapBuf] once so per-frame stat-bar draws allocate zero heap memory.
 */
public class StatBarGfx {
    private val bitmapBuf: ByteArray = ByteArray(TILE_PIXELS * MAX_BUF_WIDTH)

    /**
     * Packs an indexed 8-bit bitmap [src] of size [widthTiles] by [heightTiles] tiles into 4bpp
     * GBA tile data in [hardware] VRAM starting at byte offset [vramByteOffset].
     *
     * Implements `ApplyBitmap`, `ApplyBitmapLine`, and `ApplyBitmapTile`: each 8-pixel row packs
     * `src[0]` into bits `0..3` through `src[7]` into bits `28..31`, with row stride
     * `widthTiles * 8`.
     *
     * Ported from src/bmlib.c: ApplyBitmap
     */
    public fun applyBitmap(
        src: ByteArray,
        hardware: BgHardware,
        vramByteOffset: Int,
        widthTiles: Int,
        heightTiles: Int,
    ) {
        if (heightTiles <= 0 || widthTiles <= 0) return

        val rowStride = widthTiles * TILE_DIM
        val lineSize = TILE_PIXELS * widthTiles
        var srcLine = 0
        var dstLine = vramByteOffset

        for (iy in 0 until heightTiles) {
            var srcTile = srcLine
            var dstTile = dstLine
            for (ix in 0 until widthTiles) {
                var srcRow = srcTile
                var dstWord = dstTile
                for (row in 0 until TILE_DIM) {
                    var value = 0
                    for (px in (TILE_DIM - 1) downTo 0) {
                        value = (value shl 4) or (src[srcRow + px].toInt() and 0xFF)
                    }
                    hardware.vram[dstWord] = (value and 0xFF).toByte()
                    hardware.vram[dstWord + 1] = ((value ushr 8) and 0xFF).toByte()
                    hardware.vram[dstWord + 2] = ((value ushr 16) and 0xFF).toByte()
                    hardware.vram[dstWord + 3] = ((value ushr 24) and 0xFF).toByte()
                    srcRow += rowStride
                    dstWord += 4
                }
                srcTile += TILE_DIM
                dstTile += CHR_SIZE
            }
            srcLine += lineSize
            dstLine += CHR_SIZE * widthTiles
        }
    }

    /**
     * Writes sequential tilemap entries starting at [tileref] into [tm] at [at] for a
     * [widthTiles] by [heightTiles] tile rectangle (`32`-entry tilemap stride).
     *
     * Ported from src/bmlib.c: PutAppliedBitmap
     */
    public fun putAppliedBitmap(
        tm: ShortArray,
        at: Int,
        tileref: Int,
        widthTiles: Int,
        heightTiles: Int,
    ) {
        var ref = tileref
        for (iy in 0 until heightTiles) {
            for (ix in 0 until widthTiles) {
                tm[at + iy * TILEMAP_STRIDE + ix] = (ref++).toShort()
            }
        }
    }

    /**
     * Renders a horizontal stat bar into [bitmapBuf] and packs it to [hardware] VRAM at tile
     * [tile] (`32 * tile` bytes).
     *
     * Partially ported from src/statbar.c: DrawStatBar (verified: unfilled, left/right borders,
     * shadow, and filled columns across Eirika, Seth, and Soldier 1 in IS-cap1; unverified:
     * cappedLength > 0 bonus/capped columns)
     */
    public fun drawStatBar(
        hardware: BgHardware,
        tile: Int,
        padding: Int,
        bufWidth: Int,
        barWidth: Int,
        progressLength: Int,
        cappedLength: Int,
    ) {
        if (bufWidth <= 0) return
        require(bufWidth <= MAX_BUF_WIDTH) {
            "bufWidth ($bufWidth) exceeds MAX_BUF_WIDTH ($MAX_BUF_WIDTH)"
        }

        bitmapBuf.fill(0, 0, TILE_PIXELS * bufWidth)
        val stride = TILE_DIM * bufWidth

        for (i in 1 until barWidth + 1) {
            drawStatBarUnfilledCol(stride, i + padding + 1)
        }

        drawStatBarLeftBorder(stride, padding + 1)
        drawStatBarRightBorder(stride, padding + barWidth + 2)
        drawStatBarShadow(stride, padding + barWidth + 3)

        for (i in 0 until progressLength) {
            drawStatBarFilledCol(stride, i + padding + 2)
        }

        for (i in 0 until cappedLength) {
            drawStatBarCappedCol(stride, i + progressLength + padding + 2)
        }

        applyBitmap(bitmapBuf, hardware, CHR_SIZE * tile, bufWidth, 1)
    }

    /**
     * Renders a stat bar with padding `2` to VRAM tile [tile] and writes its tilemap entries into
     * [tm] at [at] starting at `tileBase + (tile and 0x3FF)`.
     *
     * Ported from src/statbar.c: DrawStatBarGfx
     */
    public fun drawStatBarGfx(
        hardware: BgHardware,
        tile: Int,
        bufWidth: Int,
        tm: ShortArray,
        at: Int,
        tileBase: Int,
        barWidth: Int,
        progressLength: Int,
        cappedLength: Int,
    ) {
        drawStatBar(hardware, tile, DEFAULT_PADDING, bufWidth, barWidth, progressLength, cappedLength)
        putAppliedBitmap(tm, at, tileBase + (tile and 0x3FF), bufWidth, 1)
    }

    private fun drawStatBarLeftBorder(stride: Int, col: Int) {
        bitmapBuf[0 * stride + col] = COLOR_BORDER
        bitmapBuf[1 * stride + col] = COLOR_BORDER
        bitmapBuf[2 * stride + col] = COLOR_BORDER
        bitmapBuf[3 * stride + col] = COLOR_BORDER
    }

    private fun drawStatBarShadow(stride: Int, col: Int) {
        bitmapBuf[1 * stride + col] = COLOR_BORDER
        bitmapBuf[2 * stride + col] = COLOR_BORDER
        bitmapBuf[3 * stride + col] = COLOR_BORDER
        bitmapBuf[4 * stride + col] = COLOR_BORDER
    }

    private fun drawStatBarRightBorder(stride: Int, col: Int) {
        bitmapBuf[0 * stride + col] = COLOR_BORDER
        bitmapBuf[1 * stride + col] = COLOR_BORDER
        bitmapBuf[2 * stride + col] = COLOR_BORDER
        bitmapBuf[3 * stride + col] = COLOR_BORDER
        bitmapBuf[4 * stride + col] = COLOR_BORDER
    }

    private fun drawStatBarUnfilledCol(stride: Int, col: Int) {
        bitmapBuf[0 * stride + col] = COLOR_BORDER
        bitmapBuf[1 * stride + col] = COLOR_UNFILLED_TOP
        bitmapBuf[2 * stride + col] = COLOR_UNFILLED_BOT
        bitmapBuf[3 * stride + col] = COLOR_BORDER
        bitmapBuf[4 * stride + col] = COLOR_BORDER
    }

    private fun drawStatBarFilledCol(stride: Int, col: Int) {
        bitmapBuf[1 * stride + col] = COLOR_FILLED_TOP
        bitmapBuf[2 * stride + col] = COLOR_FILLED_BOT
    }

    private fun drawStatBarCappedCol(stride: Int, col: Int) {
        bitmapBuf[1 * stride + col] = COLOR_CAPPED_TOP
        bitmapBuf[2 * stride + col] = COLOR_CAPPED_BOT
    }

    /** Constants for stat-bar bitmap packing and tile geometry. */
    public companion object {
        /** Maximum supported bar width in 8x8 tiles for pre-allocated [bitmapBuf]. */
        public const val MAX_BUF_WIDTH: Int = 16

        private const val TILE_DIM = 8
        private const val TILE_PIXELS = TILE_DIM * TILE_DIM
        private const val CHR_SIZE = 0x20
        private const val TILEMAP_STRIDE = 32
        private const val DEFAULT_PADDING = 2

        private const val COLOR_FILLED_TOP: Byte = 1
        private const val COLOR_UNFILLED_BOT: Byte = 3
        private const val COLOR_BORDER: Byte = 4
        private const val COLOR_FILLED_BOT: Byte = 5
        private const val COLOR_CAPPED_BOT: Byte = 12
        private const val COLOR_CAPPED_TOP: Byte = 13
        private const val COLOR_UNFILLED_TOP: Byte = 14
    }
}
