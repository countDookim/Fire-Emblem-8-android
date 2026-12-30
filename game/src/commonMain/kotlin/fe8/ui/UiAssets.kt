package fe8.ui

import fe8.data.AssetRepo
import fe8.data.PaletteData
import gba.data.Bgr555
import gba.data.IndexedImage
import gba.data.JsonReader
import gba.extract.IndexedPng
import gba.vfs.VirtualFileSystem

/**
 * Decoded FE8 window frame graphics, four color-theme palettes, and four 16-entry metatile
 * models (`ui/windowframes.json` and `ui/window_frame_0..3.png`).
 *
 * Spec: `src/uiutils.c` (`sUiFrameModelTilemapLookup`, `sUiFramePaletteLookup`).
 */
public class WindowFrameAsset(
    /** Packed 4bpp tile bytes (`32` bytes per 8×8 tile, indexed in tile order). */
    public val tiles4bpp: ByteArray,
    /** Four 16-color palettes indexed by `windowColor` (`0..3`). */
    public val palettes: Array<PaletteData>,
    /** Four 16-entry raw tile-reference models indexed by [WindowStyle.index]. */
    public val modelTilemaps: Array<IntArray>,
) {
    /** Number of 8×8 tiles in [tiles4bpp]. */
    public val tileCount: Int get() = tiles4bpp.size / BYTES_PER_TILE_4BPP

    /** Returns the palette for [windowColor], clamped safely to `0..palettes.lastIndex`. */
    public fun palette(windowColor: Int): PaletteData =
        palettes[windowColor.coerceIn(0, palettes.lastIndex)]

    /** Returns the 16-entry metatile model for [style]. */
    public fun model(style: WindowStyle): IntArray =
        modelTilemaps[style.index.coerceIn(0, modelTilemaps.lastIndex)]

    /** Constants for [WindowFrameAsset]. */
    public companion object {
        /** Bytes per 4bpp 8×8 tile. */
        public const val BYTES_PER_TILE_4BPP: Int = 32
    }
}

/**
 * Decoded variable-width bitmap font (`fonts/system.json` + `fonts/system.png`).
 *
 * Glyph pixel values are 2-bit indices `0..3` (`0` transparent, `1` mid/anti-alias,
 * `2` main stroke, `3` drop shadow/outline).
 *
 * Spec: `include/fontgrp.h` (`struct Glyph`), `src/fontgrp.c` (`DrawTextGlyph`).
 */
public class BitmapFontAsset(
    /** Square glyph cell size in pixels (`16` in vanilla FE8). */
    public val cellSize: Int,
    /** Pixel advance width for each character code `0..255`. */
    public val widths: IntArray,
    /** Raw 2bpp pixel values (`0..3`) stored as 16×16 cells in a 16-column atlas. */
    public val atlasPixels: ByteArray,
    /** Width of [atlasPixels] in pixels (`cellSize * 16` in vanilla). */
    public val atlasWidth: Int,
) {
    /** Returns the pixel advance width of character [ch]. */
    public fun charWidth(ch: Char): Int {
        val code = ch.code
        return if (code in widths.indices) widths[code] else 0
    }

    /** Returns the total rendered width in pixels of [text]. Allocations: **0 B**. */
    public fun measureWidth(text: String): Int {
        var width = 0
        for (i in 0 until text.length) {
            width += charWidth(text[i])
        }
        return width
    }

    /** Returns the 2-bit pixel value (`0..3`) at ([gx], [gy]) inside glyph [code]. */
    public fun glyphPixel(code: Int, gx: Int, gy: Int): Int {
        if (code !in 0..255 || gx !in 0 until cellSize || gy !in 0 until cellSize) return 0
        val cellX = (code and 15) * cellSize
        val cellY = (code ushr 4) * cellSize
        val offset = (cellY + gy) * atlasWidth + (cellX + gx)
        return if (offset in atlasPixels.indices) atlasPixels[offset].toInt() and 3 else 0
    }
}

/**
 * Decoded 16×16 item and UI icon sheet (`ui/icons.json` + `ui/icons.png`).
 *
 * Spec: `include/icon.h`, `src/icon.c`.
 */
public class IconSheetAsset(
    /** Sheet width in pixels (`256` = 16 icons wide). */
    public val sheetWidth: Int,
    /** Sheet height in pixels. */
    public val sheetHeight: Int,
    /** Width of a single icon in pixels (`16`). */
    public val iconWidth: Int,
    /** Height of a single icon in pixels (`16`). */
    public val iconHeight: Int,
    /** Number of icons per row (`16`). */
    public val perRow: Int,
    /** Total number of icons on the sheet. */
    public val count: Int,
    /** Raw 4-bit pixel indices (`0..15`, `0` = transparent) row-major across the full sheet. */
    public val pixels: ByteArray,
    /** Two 16-color icon palette banks. */
    public val palettes: PaletteData,
) {
    /** Returns the 4-bit color index (`0..15`) at ([px], [py]) inside icon [iconId]. */
    public fun iconPixel(iconId: Int, px: Int, py: Int): Int {
        if (iconId !in 0 until count || px !in 0 until iconWidth || py !in 0 until iconHeight) {
            return 0
        }
        val baseX = (iconId % perRow) * iconWidth
        val baseY = (iconId / perRow) * iconHeight
        val offset = (baseY + py) * sheetWidth + (baseX + px)
        return if (offset in pixels.indices) pixels[offset].toInt() and 0xF else 0
    }
}

/**
 * Decoded pointing-hand cursor sprite (`ui/cursor_hand.png` + `ui/cursors.json`).
 *
 * Spec: `src/uiutils.c` (`sSprite_Hand`, `sHandHOffsetLookup`).
 */
public class HandCursorAsset(
    /** Pre-packed 4bpp 16×16 sprite tiles (`4` tiles = `128` bytes in 1D 2×2 order). */
    public val tiles4bpp: ByteArray,
    /** 16-color OBJ palette for the pointing hand. */
    public val palette: PaletteData,
    /** 32-frame horizontal bobbing offsets in pixels (`0..4` and back). */
    public val bobOffsets: IntArray = DEFAULT_BOB_OFFSETS,
) {
    /** Returns the horizontal bob offset in pixels for the given [clock] frame. */
    public fun bobOffset(clock: Int): Int = bobOffsets[clock and (bobOffsets.size - 1)]

    /** Default FE8 bobbing curve. */
    public companion object {
        /**
         * Horizontal bob offsets matching FE8's 32-frame pointing-hand oscillation (`0..4..0` px).
         *
         * Spec: `src/uiutils.c` (`sHandHOffsetLookup`).
         */
        public val DEFAULT_BOB_OFFSETS: IntArray = intArrayOf(
            0, 0, 0, 0, 0, 0, 0, 1,
            1, 2, 2, 2, 3, 3, 3, 3,
            4, 4, 4, 4, 4, 4, 4, 3,
            3, 2, 2, 2, 1, 1, 1, 1,
        )
    }
}

/**
 * Bundle of decoded UI graphics, palettes, and font metrics loaded once at startup from
 * [VirtualFileSystem] (zero ROM addresses, zero per-frame decoding).
 */
public class UiAssets(
    /** Bordered window frame tiles, palettes, and metatile models. */
    public val windowFrame: WindowFrameAsset,
    /** Variable-width system UI font. */
    public val systemFont: BitmapFontAsset,
    /** Variable-width dialogue font (optional). */
    public val talkFont: BitmapFontAsset? = null,
    /** 16×16 item and UI icon sheet. */
    public val icons: IconSheetAsset,
    /** Pointing-hand cursor sprite and bobbing table. */
    public val handCursor: HandCursorAsset,
    /** Optional [AssetRepo] for lazy one-time portrait face decoding. */
    public val assetRepo: AssetRepo? = null,
    /** Optional special big-number & dash glyph font (`fonts/special.json` + `special.png`). */
    public val specialFont: BitmapFontAsset? = null,
) {
    /** Loaders and tile-packing helpers for [UiAssets]. */
    public companion object {
        /** Loads all standard extracted UI assets from [vfs] (plus optional [assetRepo]). */
        public fun load(
            vfs: VirtualFileSystem,
            assetRepo: AssetRepo? = null,
        ): UiAssets {
            val windowFrame = loadWindowFrames(vfs)
            val systemFont = loadBitmapFont(vfs, "fonts/system.json", "fonts/system.png")
            val talkFont = if (vfs.resolve("fonts/talk.json") != null) {
                loadBitmapFont(vfs, "fonts/talk.json", "fonts/talk.png")
            } else {
                null
            }
            val icons = loadIcons(vfs)
            val handCursor = loadHandCursor(vfs)
            val specialFont = if (vfs.resolve("fonts/special.json") != null) {
                loadBitmapFont(vfs, "fonts/special.json", "fonts/special.png")
            } else {
                null
            }
            return UiAssets(
                windowFrame,
                systemFont,
                talkFont,
                icons,
                handCursor,
                assetRepo,
                specialFont,
            )
        }

        private fun loadWindowFrames(vfs: VirtualFileSystem): WindowFrameAsset {
            val doc = JsonReader.parse(vfs.readText("ui/windowframes.json")).asObject()
            val colorsList = doc["colors"].asList()
            val palettes = Array(colorsList.size) { idx ->
                val entry = colorsList[idx].asObject()
                val imgName = entry["image"] as String
                val png = IndexedPng.read(vfs.read("ui/$imgName"))
                PaletteData(png.palette.copyOf(16))
            }
            val firstEntry = colorsList[0].asObject()
            val firstPng = IndexedPng.read(vfs.read("ui/${firstEntry["image"] as String}"))
            val tiles = packImageTo4bppTiles(firstPng.image)

            val rawModels = doc["modelTilemaps"].asList()
            val models = Array(rawModels.size) { style ->
                val entries = rawModels[style].asList()
                IntArray(entries.size) { i -> (entries[i] as Number).toInt() }
            }
            return WindowFrameAsset(tiles, palettes, models)
        }

        private fun loadBitmapFont(
            vfs: VirtualFileSystem,
            jsonPath: String,
            pngPath: String,
        ): BitmapFontAsset {
            val doc = JsonReader.parse(vfs.readText(jsonPath)).asObject()
            val cell = (doc["cell"] as Number).toInt()
            val widths = IntArray(256)
            for (rawGlyph in doc["glyphs"].asList()) {
                val g = rawGlyph.asObject()
                val code = (g["code"] as Number).toInt()
                if (code in widths.indices) {
                    widths[code] = (g["width"] as Number).toInt()
                }
            }
            val png = IndexedPng.read(vfs.read(pngPath))
            return BitmapFontAsset(cell, widths, png.image.pixels.copyOf(), png.image.width)
        }

        private fun loadIcons(vfs: VirtualFileSystem): IconSheetAsset {
            val doc = JsonReader.parse(vfs.readText("ui/icons.json")).asObject()
            val imgName = doc["image"] as String
            val iconWidth = (doc["iconWidth"] as Number).toInt()
            val iconHeight = (doc["iconHeight"] as Number).toInt()
            val perRow = (doc["perRow"] as Number).toInt()
            val count = (doc["count"] as Number).toInt()
            val png = IndexedPng.read(vfs.read("ui/$imgName"))
            return IconSheetAsset(
                sheetWidth = png.image.width,
                sheetHeight = png.image.height,
                iconWidth = iconWidth,
                iconHeight = iconHeight,
                perRow = perRow,
                count = count,
                pixels = png.image.pixels.copyOf(),
                palettes = PaletteData(png.palette.copyOf(32)),
            )
        }

        private fun loadHandCursor(vfs: VirtualFileSystem): HandCursorAsset {
            val doc = JsonReader.parse(vfs.readText("ui/cursors.json")).asObject()
            val rawPalettes = doc["palettes"].asList()
            val pal0Raw = rawPalettes[0].asList()
            val argb = IntArray(16) { i ->
                val bgr = (pal0Raw[i] as Number).toInt()
                Bgr555.toArgb(bgr)
            }
            val png = IndexedPng.read(vfs.read("ui/cursor_hand.png"))
            val tiles = packImageTo4bppTiles(png.image)
            return HandCursorAsset(tiles, PaletteData(argb))
        }

        /**
         * Packs a row-major indexed image (dimensions divisible by 8) into sequential 4bpp 8×8
         * tiles (`32` bytes per tile, low nibble = left pixel).
         */
        public fun packImageTo4bppTiles(image: IndexedImage): ByteArray {
            val tilesX = image.width / 8
            val tilesY = image.height / 8
            val out = ByteArray(tilesX * tilesY * 32)
            var outOffset = 0
            for (ty in 0 until tilesY) {
                for (tx in 0 until tilesX) {
                    val baseX = tx * 8
                    val baseY = ty * 8
                    for (py in 0 until 8) {
                        val rowOffset = (baseY + py) * image.width + baseX
                        for (px in 0 until 8 step 2) {
                            val left = image.pixels[rowOffset + px].toInt() and 0xF
                            val right = image.pixels[rowOffset + px + 1].toInt() and 0xF
                            out[outOffset++] = (left or (right shl 4)).toByte()
                        }
                    }
                }
            }
            return out
        }

        @Suppress("UNCHECKED_CAST")
        private fun Any?.asObject(): Map<String, Any?> =
            this as? Map<String, Any?> ?: throw IllegalArgumentException("Expected JSON object")

        @Suppress("UNCHECKED_CAST")
        private fun Any?.asList(): List<Any?> =
            this as? List<Any?> ?: throw IllegalArgumentException("Expected JSON array")
    }
}
