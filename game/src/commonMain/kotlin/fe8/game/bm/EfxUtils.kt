package fe8.game.bm

/**
 * Tilemap and bar-fill helper utilities for battle animations (`src/banim-efxutils.c`).
 */
public object EfxUtils {
    private val BARFX_TILE_CONF_1 = intArrayOf(0, 1, 2, 3, 4, 5, 6)
    private val BARFX_TILE_CONF_2 = intArrayOf(8, 9, 10, 11, 12, 13, 14, 15, 16)
    private val BARFX_TILE_CONF_3 = intArrayOf(18, 19, 20, 21, 22, 23)

    private val ANIM_SPRITE_ROT_SCALE_POS_X = intArrayOf(
        0x08, 0x10, 0x20, 0x40,
        0x10, 0x20, 0x20, 0x40,
        0x08, 0x08, 0x10, 0x20,
        -1, -1, -1, -1,
    )

    private val ANIM_SPRITE_ROT_SCALE_POS_Y = intArrayOf(
        0x08, 0x10, 0x20, 0x40,
        0x08, 0x08, 0x10, 0x20,
        0x10, 0x20, 0x20, 0x40,
        -1, -1, -1, -1,
    )

    /**
     * Returns the pixel width for an `AnimSpriteData` OAM header word.
     *
     * Ported from src/banim-efxutils.c: GetAnimSpriteRotScaleX
     */
    public fun getAnimSpriteRotScaleX(header: Int): Int {
        val shape = header ushr 30
        val size = (header and 0xC000) ushr 12
        return ANIM_SPRITE_ROT_SCALE_POS_X[shape + size]
    }

    /**
     * Returns the pixel height for an `AnimSpriteData` OAM header word.
     *
     * Ported from src/banim-efxutils.c: GetAnimSpriteRotScaleY
     */
    public fun getAnimSpriteRotScaleY(header: Int): Int {
        val shape = header ushr 30
        val size = (header and 0xC000) ushr 12
        return ANIM_SPRITE_ROT_SCALE_POS_Y[shape + size]
    }

    /**
     * Rewrites `src` `AnimSpriteData` into 4 affine-flipped matrix headers followed by
     * rot/scale-adjusted object entries (`x`, `y` are 8.8 fixed-point scale factors) into the
     * caller-provided flat [out] buffer (`5` ints per entry: `header, word1, word2, word3, word4`),
     * matching C's static `gUnknown_0201FADC` buffer with `0 B/frame` allocations.
     *
     * Returns the number of entries written.
     *
     * Ported from src/banim-efxutils.c: BanimUpdateSpriteRotScale
     */
    public fun banimUpdateSpriteRotScaleInto(
        src: List<gbafe.anim.AnimRenderer.SpriteEntry>,
        xScale: Int,
        yScale: Int,
        out: IntArray,
    ): Int {
        val sx = xScale.toShort().toInt()
        val sy = yScale.toShort().toInt()
        // `ObjAffineSet` without rotation puts the scales into the matrix as they are.
        val pa = sx
        val pd = sy
        val affHdr = 0xFFFF0004.toInt()
        var idx = 0
        fun write(h: Int, w1: Int, w2: Int, w3: Int, w4: Int) {
            val base = idx * 5
            out[base] = h
            out[base + 1] = w1
            out[base + 2] = w2
            out[base + 3] = w3
            out[base + 4] = w4
            idx += 1
        }
        write(affHdr, pa, 0, 0, pd)
        write(affHdr, -pa, 0, 0, pd)
        write(affHdr, pa, 0, 0, -pd)
        write(affHdr, -pa, 0, 0, -pd)

        for (scr in src) {
            if (scr.header == 1) {
                write(1, scr.word1.toInt(), scr.word2.toInt(), scr.word3.toInt(), 0)
                break
            }
            val h = scr.header
            var v = (-(h and 0x10000000) shr 31) and 0x02000000
            if ((h and 0x20000000) != 0) v += 0x04000000
            val newHeader = (h and 0x3E000000.inv()) + 0x100 + v

            val hx = (getAnimSpriteRotScaleX(h) shl 16) shr 17
            val ox = scr.word2.toInt()
            val newX = ox - (hx - (hx shl 8) / sx) - (ox - (ox shl 8) / sx)

            val hy = (getAnimSpriteRotScaleY(h) shl 16) shr 17
            val oy = scr.word3.toInt()
            val newY = oy - (hy - (hy shl 8) / sy) - (oy - (oy shl 8) / sy)

            write(newHeader, scr.word1.toInt(), newX, newY, 0)
        }
        return idx
    }

    /**
     * Convenience allocating wrapper around [banimUpdateSpriteRotScaleInto] for tests/setup.
     *
     * Ported from src/banim-efxutils.c: BanimUpdateSpriteRotScale
     */
    public fun banimUpdateSpriteRotScale(
        src: List<gbafe.anim.AnimRenderer.SpriteEntry>,
        xScale: Int,
        yScale: Int,
    ): List<gbafe.anim.AnimRenderer.SpriteEntry> {
        val buf = IntArray((src.size + 4) * 5)
        val count = banimUpdateSpriteRotScaleInto(src, xScale, yScale, buf)
        return List(count) { i ->
            val b = i * 5
            gbafe.anim.AnimRenderer.SpriteEntry(
                header = buf[b],
                word1 = buf[b + 1].toShort(),
                word2 = buf[b + 2].toShort(),
                word3 = buf[b + 3].toShort(),
                word4 = buf[b + 4].toShort(),
            )
        }
    }

    /**
     * Updates palette bank and tile offset of a [width] x [height] rectangle in a 32-wide tilemap.
     *
     * Transcribed from src/banim-efxutils.c: sub_8070D04 (not verified: BG tilemap not diffed
     * at per-call granularity in BA-cap1)
     */
    public fun sub8070D04(
        tm: ShortArray,
        offset: Int,
        width: Int,
        height: Int,
        pal: Int,
        chr: Int,
    ) {
        var idx = offset
        for (y in 0 until height) {
            for (x in 0 until width) {
                var tileRef = tm[idx].toInt() and 0xFFFF
                if (pal != -1) tileRef = (tileRef and 0x0FFF) or ((pal and 0xF) shl 12)
                if (chr != -1) tileRef = (tileRef + chr) and 0xFFFF
                tm[idx++] = tileRef.toShort()
            }
            idx += 0x20 - width
        }
    }

    /**
     * Fills a [width] x [height] rectangle in a 32-wide tilemap with `TILEREF(chr, pal)`.
     *
     * Ported from src/banim-efxutils.c: FillBGRect
     */
    public fun fillBgRect(
        tm: ShortArray,
        offset: Int,
        width: Int,
        height: Int,
        pal: Int,
        chr: Int,
    ) {
        val value = (((pal and 0xF) shl 12) or (chr and 0x0FFF)).toShort()
        var idx = offset
        for (y in 0 until height) {
            for (x in 0 until width) {
                tm[idx++] = value
            }
            idx += 0x20 - width
        }
    }

    /**
     * Copies a [width] x [height] tilemap rectangle into a 32-wide BG tilemap buffer.
     *
     * Ported from src/banim-efxutils.c: EfxTmCpyBG
     */
    public fun efxTmCpyBg(
        src: ShortArray,
        srcOffset: Int,
        dst: ShortArray,
        dstOffset: Int,
        width: Int,
        height: Int,
        pal: Int,
        chr: Int,
    ) {
        efxTmCpyExt(src, srcOffset, -1, dst, dstOffset, 32, width, height, pal, chr)
    }

    /** `EfxTmCpyExt`: generalized strided tilemap copy adding optional [pal] and [chr] offsets. */
    public fun efxTmCpyExt(
        src: ShortArray,
        srcOffset: Int,
        srcWidth: Int,
        dst: ShortArray,
        dstOffset: Int,
        dstWidth: Int,
        width: Int,
        height: Int,
        pal: Int,
        chr: Int,
    ) {
        var s = srcOffset
        var d = dstOffset
        for (y in 0 until height) {
            for (x in 0 until width) {
                var v = src[s++].toInt() and 0xFFFF
                if (pal != -1) v = (v + (pal shl 12)) and 0xFFFF
                if (chr != -1) v = (v + chr) and 0xFFFF
                dst[d++] = v.toShort()
            }
            if (srcWidth != -1) s += srcWidth - width
            if (dstWidth != -1) d += dstWidth - width
        }
    }

    /**
     * Builds the 11-tile HP bar segment indices for `[arg1, arg2]` (`0..44`).
     *
     * Transcribed from src/banim-efxutils.c: sub_8071068 (not verified: HP bar tile strip
     * built by separate draw path in BA-cap1)
     */
    public fun sub8071068(tm: ShortArray, offset: Int, arg1: Int, arg2: Int) {
        if (arg2 == 0) return
        var idx = offset
        var flag = 0
        var i = 0
        while (i <= 40) {
            val next = i + 4
            when {
                arg2 <= i -> {
                    if (flag == 0) {
                        flag = 1
                        tm[idx++] = 0x0E
                    } else {
                        tm[idx++] = 0xFF
                    }
                }
                arg2 == i + 1 -> {
                    flag = 1
                    if (arg1 <= i) tm[idx++] = 0x0D
                    else if (arg1 == i + 1) tm[idx++] = 0x0C
                }
                arg2 == i + 2 -> {
                    flag = 1
                    when {
                        arg1 <= i -> tm[idx++] = 0x0B
                        arg1 == i + 1 -> tm[idx++] = 0x0A
                        arg1 == i + 2 -> tm[idx++] = 0x09
                    }
                }
                arg2 == i + 3 -> {
                    flag = 1
                    when {
                        arg1 <= i -> tm[idx++] = 0x08
                        arg1 == i + 1 -> tm[idx++] = 0x07
                        arg1 == i + 2 -> tm[idx++] = 0x06
                        arg1 == i + 3 -> tm[idx++] = 0x05
                    }
                }
                arg2 >= next -> {
                    when {
                        arg1 <= i -> tm[idx++] = 0x04
                        arg1 == i + 1 -> tm[idx++] = 0x03
                        arg1 == i + 2 -> tm[idx++] = 0x02
                        arg1 == i + 3 -> tm[idx++] = 0x01
                        arg1 >= next -> tm[idx++] = 0x00
                    }
                }
            }
            i = next
        }
    }

    /**
     * Writes the 13-tile battle EXP bar fill row into [tm] at [offset] for fill amount [arg]
     * (`0..99`).
     *
     * Ported from src/banim-efxutils.c: EkrModifyBarfx
     */
    public fun ekrModifyBarfx(tm: ShortArray, offset: Int, arg: Int) {
        var idx = offset
        tm[idx++] = (if (arg > 5) 6 else BARFX_TILE_CONF_1[arg]).toShort()

        var i = 0
        while (i <= 0x57) {
            tm[idx++] = when {
                arg >= i + 0x0E -> 0x10
                arg >= i + 0x06 -> BARFX_TILE_CONF_2[arg - (i + 0x06)]
                else -> 0x07
            }.toShort()
            i += 8
        }

        tm[idx] = when {
            arg > 0x62 -> 0x17
            arg > 0x5D -> BARFX_TILE_CONF_3[arg - 0x5E]
            else -> 0x11
        }.toShort()
    }

    /**
     * Blends [length] 16-color palette rows starting at [line] towards white by [ref] (`0..16`).
     *
     * Ported from src/banim-efxutils.c: EfxPalWhiteInOut
     */
    public fun efxPalWhiteInOut(palBuf: ShortArray, line: Int, length: Int, ref: Int) {
        val scaledRef = (ref * 0x20) / 0x10
        for (i in line * 0x10 until (line + length) * 0x10) {
            val c = palBuf[i].toInt() and 0xFFFF
            var r = c and 0x1F
            var g = (c ushr 5) and 0x1F
            var b = (c ushr 10) and 0x1F
            r += ((0x1F - r) * scaledRef) shr 5
            g += ((0x1F - g) * scaledRef) shr 5
            b += ((0x1F - b) * scaledRef) shr 5
            palBuf[i] = (r or (g shl 5) or (b shl 10)).toShort()
        }
    }

    /**
     * Darkens [length] 16-color palette rows starting at [line] by fade step [ref] (`0..16`).
     *
     * Ported from src/banim-efxutils.c: EfxPalBlackInOut
     */
    public fun efxPalBlackInOut(palBuf: ShortArray, line: Int, length: Int, ref: Int) {
        val scaledRef = (ref * 0x20) / 0x10
        for (i in line until line + length) {
            val base = i * 0x10
            for (j in 0 until 0x10) {
                val c = palBuf[base + j].toInt() and 0xFFFF
                var r = c and 0x1F
                var g = (c ushr 5) and 0x1F
                var b = (c ushr 10) and 0x1F
                r -= (r * scaledRef) shr 5
                g -= (g * scaledRef) shr 5
                b -= (b * scaledRef) shr 5
                palBuf[base + j] = (r or (g shl 5) or (b shl 10)).toShort()
            }
        }
    }

    /**
     * Splits [length] BGR555 colors into separate R, G, B byte triplets in [dst].
     *
     * Transcribed from src/banim-efxutils.c: EfxSplitColor (not verified: intermediate split
     * buffers not directly diffed in BA-cap1)
     */
    public fun efxSplitColor(pal: ShortArray, palOffset: Int, dst: ByteArray, length: Int) {
        var d = 0
        for (i in 0 until length) {
            val c = pal[palOffset + i].toInt() and 0xFFFF
            dst[d++] = (c and 0x1F).toByte()
            dst[d++] = ((c ushr 5) and 0x1F).toByte()
            dst[d++] = ((c ushr 10) and 0x1F).toByte()
        }
    }

    /**
     * Reconstructs [length] BGR555 colors from split base bytes [src1], target bytes [src2],
     * and fixed-point step deltas [src3] at blend position [ref] (snapping to [src2] when
     * `ref == unk`).
     *
     * Transcribed from src/banim-efxutils.c: EfxDecodeSplitedPalette (not verified: intermediate
     * split buffers not directly diffed in BA-cap1)
     */
    public fun efxDecodeSplitedPalette(
        dst: ShortArray,
        src1: ByteArray,
        src2: ByteArray,
        src3: ShortArray,
        length: Int,
        ref: Int,
        unk: Int,
    ) {
        var idx = 0
        for (i in 0 until length) {
            val r: Int
            val g: Int
            val b: Int
            if (ref != unk) {
                r = ((src3[idx].toInt() * ref) shr 8) + src1[idx].toInt()
                g = ((src3[idx + 1].toInt() * ref) shr 8) + src1[idx + 1].toInt()
                b = ((src3[idx + 2].toInt() * ref) shr 8) + src1[idx + 2].toInt()
            } else {
                r = src2[idx].toInt()
                g = src2[idx + 1].toInt()
                b = src2[idx + 2].toInt()
            }
            idx += 3
            dst[i] = ((r and 0x1F) or ((g and 0x1F) shl 5) or ((b and 0x1F) shl 10)).toShort()
        }
    }
}
