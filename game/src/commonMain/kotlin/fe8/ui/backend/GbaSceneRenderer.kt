package fe8.ui.backend

import fe8.data.AssetRepo
import fe8.data.PaletteData
import fe8.ui.BitmapFontAsset
import fe8.ui.FadeTarget
import fe8.ui.PortraitFacing
import fe8.ui.SceneRenderer
import fe8.ui.TextColor
import fe8.ui.UiAssets
import fe8.ui.WindowStyle
import gba.data.Bgr555
import gba.render.Camera
import gba.render.Effects
import gba.render.FrameBuffer
import gba.render.RenderState
import gba.render.SoftwareRenderer
import gba.render.SpriteBatch
import gba.render.TileLayer
import gba.render.TileSheets

/**
 * [SceneRenderer] implementation backed directly by the shared semantic [RenderState] and
 * [TileSheets] pipeline consumed by both [SoftwareRenderer] (JVM/tests) and the Android OpenGL
 * ES 3.0 GPU backend (`GpuFrame`).
 *
 * Lives in `fe8.ui.backend` so screens in `fe8.ui.*` stay completely free of PPU/VRAM concepts.
 * Every buffer, portrait cache slot, and digit formatting array is pre-allocated at construction
 * so steady-state frames allocate **0 B/frame**.
 *
 * Spec: `src/uiutils.c` (`DrawUiFrame2`, `DisplayUiHand`), `src/fontgrp.c` (`DrawTextGlyph`),
 * `src/face.c` (`StartFace2`).
 */
public class GbaSceneRenderer(
    /** Pre-loaded UI assets (window frames, bitmap font, icons, hand cursor). */
    public val assets: UiAssets,
    /** Optional portrait repository used to populate portrait slots on first display. */
    private val portraitRepo: AssetRepo? = assets.assetRepo,
) : SceneRenderer {
    /** Semantic render state populated each frame (directly consumable by `GpuFrame`). */
    public val renderState: RenderState = RenderState()

    /** Tile sheets: 0 = window frame, 1 = UI canvas, 2 = OBJ sprites, 3 = highlight bars. */
    public val tileSheets: TileSheets = TileSheets()

    /** Reusable 240×160 output framebuffer populated by [renderToFrameBuffer]. */
    public val frameBuffer: FrameBuffer = FrameBuffer(
        SceneRenderer.SCREEN_WIDTH,
        SceneRenderer.SCREEN_HEIGHT,
    )

    private val softwareRenderer = SoftwareRenderer(renderState, tileSheets, frameBuffer)
    private val camera = Camera(SceneRenderer.SCREEN_WIDTH, SceneRenderer.SCREEN_HEIGHT)

    /** BG0 30×20 dynamic 4bpp canvas (`600` tiles × `32` bytes). */
    private val canvasTiles = ByteArray(CANVAS_TILES_WIDE * CANVAS_TILES_HIGH * TILE_BYTES_4BPP)

    /** BG2 30×20 dynamic 4bpp highlight layer (`600` tiles × `32` bytes). */
    private val highlightTiles = ByteArray(CANVAS_TILES_WIDE * CANVAS_TILES_HIGH * TILE_BYTES_4BPP)

    /** OBJ 1D tile sheet: hand cursor (4 tiles) + 4 cached portrait slots (80 tiles each). */
    private val objTiles = ByteArray(TOTAL_OBJ_TILES * TILE_BYTES_4BPP)

    /** Cached portrait ID currently stored in each slot (`0` = empty). */
    private val cachedPortraitIds = IntArray(MAX_PORTRAIT_SLOTS)

    /** Cached BGR555 16-color palettes for each portrait slot. */
    private val cachedPortraitPalettes = Array(MAX_PORTRAIT_SLOTS) { ShortArray(16) }

    /** Pre-converted BGR555 window-frame palettes for themes `0..3`. */
    private val windowPalettesBgr: Array<ShortArray> =
        Array(assets.windowFrame.palettes.size) { i ->
            paletteToBgr555(assets.windowFrame.palettes[i])
        }

    /** Pre-converted BGR555 icon palettes (`0..1`). */
    private val iconPalette0Bgr: ShortArray = paletteBankToBgr555(assets.icons.palettes, bank = 0)
    private val iconPalette1Bgr: ShortArray = paletteBankToBgr555(assets.icons.palettes, bank = 1)

    /** Pre-converted BGR555 hand-cursor OBJ palette. */
    private val handPaletteBgr: ShortArray = paletteToBgr555(assets.handCursor.palette)

    /** Scratch buffer for allocation-free integer formatting in [drawNumberOrBlank]. */
    private val digitBuffer = CharArray(MAX_DIGITS)

    private var backdropBgr: Short = Bgr555.fromArgb(SceneRenderer.DEFAULT_BACKDROP_ARGB).toShort()
    private var activeWindowColor: Int = 0

    init {
        tileSheets[SHEET_WINDOW] = assets.windowFrame.tiles4bpp
        tileSheets[SHEET_CANVAS] = canvasTiles
        tileSheets[SHEET_OBJ] = objTiles
        tileSheets[SHEET_HIGHLIGHT] = highlightTiles

        // Copy the 16×16 hand cursor into OBJ tiles 0..3 once.
        val handSrc = assets.handCursor.tiles4bpp
        val handLen = minOf(handSrc.size, HAND_TILES * TILE_BYTES_4BPP)
        handSrc.copyInto(objTiles, destinationOffset = 0, startIndex = 0, endIndex = handLen)

        renderState.sprites.mapping1d = true
    }

    /** Registers a pre-decoded portrait directly into cache [slot] (useful for tests/mods). */
    public fun preloadPortrait(slot: Int, portraitId: Int, decoded: AssetRepo.DecodedFace) {
        if (slot !in 0 until MAX_PORTRAIT_SLOTS) return
        packPortraitIntoSlot(slot, portraitId, decoded)
    }

    /** Clears all cached portrait slots so the next draw reloads from [portraitRepo]. */
    public fun clearPortraitCache() {
        cachedPortraitIds.fill(0)
        for (i in 0 until MAX_PORTRAIT_SLOTS) {
            cachedPortraitPalettes[i].fill(0)
        }
    }

    override fun beginFrame(backdropArgb: Int) {
        backdropBgr = Bgr555.fromArgb(backdropArgb).toShort()
        activeWindowColor = 0

        renderState.reset()
        renderState.sprites.mapping1d = true
        canvasTiles.fill(0)
        highlightTiles.fill(0)

        // BG0: foreground text and icons (priority 0, in front of highlights and windows).
        val bg0 = renderState.layers[BG_CONTENT]
        bg0.enabled = true
        bg0.priority = PRIORITY_CONTENT
        bg0.sheet = SHEET_CANVAS
        bg0.widthTiles = 32
        bg0.heightTiles = 32
        for (ty in 0 until CANVAS_TILES_HIGH) {
            val rowBase = ty * CANVAS_TILES_WIDE
            for (tx in 0 until CANVAS_TILES_WIDE) {
                bg0.setEntry(tx, ty, rowBase + tx)
            }
        }

        // BG2: dedicated highlight bar layer (priority 1, behind text and in front of windows).
        val bg2 = renderState.layers[BG_HIGHLIGHT]
        bg2.enabled = true
        bg2.priority = PRIORITY_HIGHLIGHT
        bg2.sheet = SHEET_HIGHLIGHT
        bg2.widthTiles = 32
        bg2.heightTiles = 32
        val hlPalBits = BG_PAL_HIGHLIGHT shl TileLayer.PALETTE_SHIFT
        for (ty in 0 until CANVAS_TILES_HIGH) {
            val rowBase = ty * CANVAS_TILES_WIDE
            for (tx in 0 until CANVAS_TILES_WIDE) {
                bg2.setEntry(tx, ty, hlPalBits or (rowBase + tx))
            }
        }

        // BG1: bordered UI window frames (priority 2, behind highlights and content).
        val bg1 = renderState.layers[BG_WINDOW]
        bg1.enabled = true
        bg1.priority = PRIORITY_WINDOW
        bg1.sheet = SHEET_WINDOW
        bg1.widthTiles = 32
        bg1.heightTiles = 32

        loadBasePalettes()
    }

    override fun drawWindow(
        tileX: Int,
        tileY: Int,
        widthTiles: Int,
        heightTiles: Int,
        style: WindowStyle,
        windowColor: Int,
    ) {
        if (widthTiles < 2 || heightTiles < 2) return
        val clampedColor = windowColor.coerceIn(0, windowPalettesBgr.lastIndex)
        if (clampedColor != activeWindowColor) {
            activeWindowColor = clampedColor
            windowPalettesBgr[clampedColor].copyInto(renderState.palettes.bg, BG_PAL_WINDOW * 16)
        }

        // Occlude underlying content/highlights inside the new window rect (matching DrawUiFrame2).
        if (style != WindowStyle.NO_TOP_BORDER) {
            clearContentRect(tileX, tileY, widthTiles, heightTiles)
        } else if (heightTiles > 1) {
            clearContentRect(tileX, tileY + 1, widthTiles, heightTiles - 1)
        }

        val model = assets.windowFrame.model(style)
        val bg1 = renderState.layers[BG_WINDOW]
        val xMax = tileX + widthTiles - 1
        val yMax = tileY + heightTiles - 1

        // Fill interior + left/right borders in 2-tile vertical steps (matching DrawUiFrame2).
        if (style != WindowStyle.NO_TOP_BORDER) {
            var iy = tileY + 1
            while (iy < yMax) {
                val hasNextRow = iy + 1 < yMax
                var ix = tileX + 1
                while (ix < xMax) {
                    val hasNextCol = ix + 1 < xMax
                    setBg1(bg1, ix, iy, model[6])
                    if (hasNextCol) setBg1(bg1, ix + 1, iy, model[6])
                    if (hasNextRow) {
                        setBg1(bg1, ix, iy + 1, model[9])
                        if (hasNextCol) setBg1(bg1, ix + 1, iy + 1, model[10])
                    }
                    ix += 2
                }
                setBg1(bg1, tileX, iy, model[8])
                setBg1(bg1, xMax, iy, model[7])
                if (hasNextRow) {
                    setBg1(bg1, tileX, iy + 1, model[8])
                    setBg1(bg1, xMax, iy + 1, model[11])
                }
                iy += 2
            }

            // Top and bottom borders.
            var ix = tileX + 1
            while (ix < xMax) {
                val hasNextCol = ix + 1 < xMax
                setBg1(bg1, ix, tileY, model[2])
                setBg1(bg1, ix, yMax, model[13])
                if (hasNextCol) {
                    setBg1(bg1, ix + 1, tileY, model[2])
                    setBg1(bg1, ix + 1, yMax, model[14])
                }
                ix += 2
            }

            // Corners and top-left inner bevel.
            setBg1(bg1, tileX, tileY, model[0])
            if (xMax > tileX + 1) setBg1(bg1, tileX + 1, tileY, model[1])
            setBg1(bg1, xMax, tileY, model[3])
            if (yMax > tileY + 1) {
                setBg1(bg1, tileX, tileY + 1, model[4])
                if (xMax > tileX + 1) setBg1(bg1, tileX + 1, tileY + 1, model[5])
            }
            setBg1(bg1, tileX, yMax, model[12])
            setBg1(bg1, xMax, yMax, model[15])
        } else {
            // NO_TOP_BORDER (style 3) leaves row tileY untouched.
            var iy = tileY + 1
            while (iy < yMax) {
                val firstRow = (iy == tileY + 1)
                val hasNextRow = iy + 1 < yMax
                var ix = tileX + 1
                while (ix < xMax) {
                    val hasNextCol = ix + 1 < xMax
                    setBg1(bg1, ix, iy, if (firstRow) model[5] else model[9])
                    if (hasNextCol) setBg1(bg1, ix + 1, iy, if (firstRow) model[6] else model[10])
                    if (hasNextRow) {
                        setBg1(bg1, ix, iy + 1, model[9])
                        if (hasNextCol) setBg1(bg1, ix + 1, iy + 1, model[10])
                    }
                    ix += 2
                }
                setBg1(bg1, tileX, iy, if (firstRow) model[4] else model[8])
                setBg1(bg1, xMax, iy, if (firstRow) model[7] else model[11])
                if (hasNextRow) {
                    setBg1(bg1, tileX, iy + 1, model[8])
                    setBg1(bg1, xMax, iy + 1, model[11])
                }
                iy += 2
            }
            var ix = tileX + 1
            while (ix < xMax) {
                val hasNextCol = ix + 1 < xMax
                setBg1(bg1, ix, yMax, model[13])
                if (hasNextCol) setBg1(bg1, ix + 1, yMax, model[14])
                ix += 2
            }
            setBg1(bg1, tileX, yMax, model[12])
            setBg1(bg1, xMax, yMax, model[15])
        }
    }

    override fun clearContentRect(tileX: Int, tileY: Int, widthTiles: Int, heightTiles: Int) {
        val x0 = tileX.coerceAtLeast(0)
        val y0 = tileY.coerceAtLeast(0)
        val x1 = (tileX + widthTiles).coerceAtMost(CANVAS_TILES_WIDE)
        val y1 = (tileY + heightTiles).coerceAtMost(CANVAS_TILES_HIGH)
        val bg0 = renderState.layers[BG_CONTENT]
        for (ty in y0 until y1) {
            for (tx in x0 until x1) {
                val tileIndex = ty * CANVAS_TILES_WIDE + tx
                val byteStart = tileIndex * TILE_BYTES_4BPP
                canvasTiles.fill(0, byteStart, byteStart + TILE_BYTES_4BPP)
                highlightTiles.fill(0, byteStart, byteStart + TILE_BYTES_4BPP)
                bg0.setEntry(tx, ty, tileIndex)
            }
        }
    }

    override fun drawText(
        xPx: Int,
        yPx: Int,
        text: String,
        color: TextColor,
        rightAlign: Boolean,
        maxWidthPx: Int,
    ) {
        val font = assets.systemFont
        val textWidth = if (rightAlign) font.measureWidth(text) else 0
        var penX = if (rightAlign) xPx - textWidth else xPx
        val limitX = if (maxWidthPx > 0) penX + maxWidthPx else SceneRenderer.SCREEN_WIDTH
        val palBank = textPaletteBank(color)
        val colorOffset = textColorOffset(color)
        val cell = font.cellSize

        for (i in 0 until text.length) {
            val ch = text[i]
            val code = ch.code
            val advance = font.charWidth(ch)
            if (penX + advance > limitX && maxWidthPx > 0) break
            if (code in 0..255) {
                val drawWidth = minOf(cell, if (advance > 0) advance + 1 else cell)
                for (gy in 0 until cell) {
                    val dstY = yPx + gy
                    if (dstY !in 0 until SceneRenderer.SCREEN_HEIGHT) continue
                    for (gx in 0 until drawWidth) {
                        val pxVal = font.glyphPixel(code, gx, gy)
                        if (pxVal == 0) continue
                        val dstX = penX + gx
                        if (dstX !in 0 until SceneRenderer.SCREEN_WIDTH) continue
                        setCanvasPixel(dstX, dstY, colorOffset + pxVal, palBank)
                    }
                }
            }
            penX += advance
        }
    }

    override fun drawNumberOrBlank(rightXpx: Int, yPx: Int, value: Int, color: TextColor) {
        val palBank = textPaletteBank(color)
        val colorOffset = textColorOffset(color)
        val special = assets.specialFont
        if (value < 0 || value == 0xFF) {
            if (special != null) {
                val dashW = special.widths[TEXT_SPECIAL_DASH]
                drawGlyph(
                    special,
                    TEXT_SPECIAL_DASH,
                    rightXpx - dashW * 2,
                    yPx,
                    palBank,
                    colorOffset,
                )
                drawGlyph(
                    special,
                    TEXT_SPECIAL_DASH,
                    rightXpx - dashW,
                    yPx,
                    palBank,
                    colorOffset,
                )
            } else {
                val sys = assets.systemFont
                val dashCode = '-'.code
                val dashW = sys.widths[dashCode]
                drawGlyph(sys, dashCode, rightXpx - dashW * 2, yPx, palBank, colorOffset)
                drawGlyph(sys, dashCode, rightXpx - dashW, yPx, palBank, colorOffset)
            }
            return
        }

        val len = formatNonNegativeInt(value, digitBuffer)
        if (special != null) {
            var width = 0
            for (i in 0 until len) {
                width += special.widths[TEXT_SPECIAL_BIGNUM_0 + (digitBuffer[i] - '0')]
            }
            var penX = rightXpx - width
            for (i in 0 until len) {
                val code = TEXT_SPECIAL_BIGNUM_0 + (digitBuffer[i] - '0')
                drawGlyph(special, code, penX, yPx, palBank, colorOffset)
                penX += special.widths[code]
            }
        } else {
            val sys = assets.systemFont
            var width = 0
            for (i in 0 until len) {
                width += sys.charWidth(digitBuffer[i])
            }
            var penX = rightXpx - width
            for (i in 0 until len) {
                val ch = digitBuffer[i]
                drawGlyph(sys, ch.code, penX, yPx, palBank, colorOffset)
                penX += sys.charWidth(ch)
            }
        }
    }

    private fun drawGlyph(
        font: BitmapFontAsset,
        code: Int,
        penX: Int,
        yPx: Int,
        palBank: Int,
        colorOffset: Int,
    ) {
        val cell = font.cellSize
        val advance = font.widths[code]
        val drawWidth = minOf(cell, if (advance > 0) advance + 1 else cell)
        for (gy in 0 until cell) {
            val dstY = yPx + gy
            if (dstY !in 0 until SceneRenderer.SCREEN_HEIGHT) continue
            for (gx in 0 until drawWidth) {
                val pxVal = font.glyphPixel(code, gx, gy)
                if (pxVal == 0) continue
                val dstX = penX + gx
                if (dstX !in 0 until SceneRenderer.SCREEN_WIDTH) continue
                setCanvasPixel(dstX, dstY, colorOffset + pxVal, palBank)
            }
        }
    }

    override fun drawIcon(xPx: Int, yPx: Int, iconId: Int, paletteBank: Int) {
        val icons = assets.icons
        if (iconId !in 0 until icons.count) return
        val palBank = BG_PAL_ICON_0 + (paletteBank and 1)
        for (py in 0 until icons.iconHeight) {
            val dstY = yPx + py
            if (dstY !in 0 until SceneRenderer.SCREEN_HEIGHT) continue
            for (px in 0 until icons.iconWidth) {
                val idx = icons.iconPixel(iconId, px, py)
                if (idx == 0) continue
                val dstX = xPx + px
                if (dstX !in 0 until SceneRenderer.SCREEN_WIDTH) continue
                setCanvasPixel(dstX, dstY, idx, palBank)
            }
        }
    }

    override fun drawHighlightBar(xPx: Int, yPx: Int, widthPx: Int, heightPx: Int) {
        val x0 = xPx.coerceAtLeast(0)
        val y0 = yPx.coerceAtLeast(0)
        val x1 = (xPx + widthPx).coerceAtMost(SceneRenderer.SCREEN_WIDTH)
        val y1 = (yPx + heightPx).coerceAtMost(SceneRenderer.SCREEN_HEIGHT)
        for (y in y0 until y1) {
            val ty = y ushr 3
            val py = y and 7
            val rowTileBase = ty * CANVAS_TILES_WIDE
            for (x in x0 until x1) {
                val tx = x ushr 3
                val px = x and 7
                val tileIndex = rowTileBase + tx
                val byteOffset = tileIndex * TILE_BYTES_4BPP + py * 4 + (px ushr 1)
                val existing = highlightTiles[byteOffset].toInt() and 0xFF
                val updated = if ((px and 1) == 0) {
                    (existing and 0xF0) or HIGHLIGHT_COLOR_SLOT
                } else {
                    (existing and 0x0F) or (HIGHLIGHT_COLOR_SLOT shl 4)
                }
                highlightTiles[byteOffset] = updated.toByte()
            }
        }
    }

    override fun drawPortrait(
        slot: Int,
        portraitId: Int,
        centerX: Int,
        topY: Int,
        facing: PortraitFacing,
        priority: Int,
    ) {
        if (slot !in 0 until MAX_PORTRAIT_SLOTS || portraitId <= 0) return
        if (cachedPortraitIds[slot] != portraitId) {
            val decoded = portraitRepo?.decodePortraitFace(portraitId) ?: return
            packPortraitIntoSlot(slot, portraitId, decoded)
        }
        val objPal = OBJ_PAL_PORTRAIT_BASE + slot
        cachedPortraitPalettes[slot].copyInto(renderState.palettes.obj, objPal * 16)

        val baseTile = PORTRAIT_TILE_BASE + slot * PORTRAIT_TILES_PER_SLOT
        val leftX = centerX - (PORTRAIT_WIDTH / 2)
        val hflip = (facing == PortraitFacing.LEFT)
        val flipFlag = if (hflip) SpriteBatch.HFLIP else 0
        val prio = priority.coerceIn(0, 3)

        // Top 64×64 section (tiles 0..63 in 1D mode).
        renderState.sprites.add(
            x = leftX,
            y = topY,
            width = 64,
            height = 64,
            sheet = SHEET_OBJ,
            tile = baseTile,
            palette = objPal,
            priority = prio,
            flags = flipFlag,
        )
        // Bottom 64×16 section as two 32×16 wide sprites (swap sides when horizontally flipped).
        val bottomY = topY + 64
        renderState.sprites.add(
            x = if (hflip) leftX + 32 else leftX,
            y = bottomY,
            width = 32,
            height = 16,
            sheet = SHEET_OBJ,
            tile = baseTile + 64,
            palette = objPal,
            priority = prio,
            flags = flipFlag,
        )
        renderState.sprites.add(
            x = if (hflip) leftX else leftX + 32,
            y = bottomY,
            width = 32,
            height = 16,
            sheet = SHEET_OBJ,
            tile = baseTile + 72,
            palette = objPal,
            priority = prio,
            flags = flipFlag,
        )
    }

    override fun drawHandCursor(xPx: Int, yPx: Int, priority: Int) {
        renderState.sprites.add(
            x = xPx,
            y = yPx,
            width = 16,
            height = 16,
            sheet = SHEET_OBJ,
            tile = 0,
            palette = OBJ_PAL_HAND,
            priority = priority.coerceIn(0, 3),
        )
    }

    override fun setFade(target: FadeTarget, level: Int) {
        val fx = renderState.effects
        val clamped = level.coerceIn(0, 16)
        when {
            target == FadeTarget.NONE || clamped == 0 -> {
                fx.blendMode = Effects.BLEND_NONE
                fx.blendTop = 0
                fx.evy = 0
            }
            target == FadeTarget.BLACK -> {
                fx.blendMode = Effects.BLEND_DARKEN
                fx.blendTop = ALL_LAYERS_MASK
                fx.evy = clamped
            }
            target == FadeTarget.WHITE -> {
                fx.blendMode = Effects.BLEND_BRIGHTEN
                fx.blendTop = ALL_LAYERS_MASK
                fx.evy = clamped
            }
        }
    }

    override fun endFrame() {
        // Frame state is complete and ready for either SoftwareRenderer or GpuFrame.
    }

    override fun measureTextWidth(text: String): Int = assets.systemFont.measureWidth(text)

    /** Composes the current [renderState] into [frameBuffer] using the software backend (0 B). */
    public fun renderToFrameBuffer(): FrameBuffer {
        softwareRenderer.render(camera)
        return frameBuffer
    }

    private fun loadBasePalettes() {
        val bg = renderState.palettes.bg
        bg[0] = backdropBgr

        // Bank 1: window frame (theme 0 default).
        windowPalettesBgr[0].copyInto(bg, BG_PAL_WINDOW * 16)
        // Banks 2..3: item icon palettes.
        iconPalette0Bgr.copyInto(bg, BG_PAL_ICON_0 * 16)
        iconPalette1Bgr.copyInto(bg, BG_PAL_ICON_1 * 16)
        // Bank 4: shared system text palette (WHITE/GRAY/BLUE/GOLD/GREEN packed into slots 1..15).
        val textBase = BG_PAL_TEXT * 16
        bg[textBase] = 0
        setTextTriplet(bg, textBase + 1, mid = 0x5AD6, body = 0x7FFF, shadow = 0x1084) // WHITE
        setTextTriplet(bg, textBase + 4, mid = 0x3DEF, body = 0x56B5, shadow = 0x1084) // GRAY
        setTextTriplet(bg, textBase + 7, mid = 0x7E4C, body = 0x7F30, shadow = 0x1084) // BLUE
        setTextTriplet(bg, textBase + 10, mid = 0x2F5F, body = 0x37DF, shadow = 0x1084) // GOLD
        setTextTriplet(bg, textBase + 13, mid = 0x278C, body = 0x43F0, shadow = 0x1084) // GREEN
        // Bank 5: dark ink text for light/parchment boxes.
        val blackBase = BG_PAL_TEXT_BLACK * 16
        bg[blackBase] = 0
        setTextTriplet(bg, blackBase + 1, mid = 0x294A, body = 0x1084, shadow = 0x6739) // BLACK
        // Bank 6: dedicated highlight bar layer palette.
        bg[BG_PAL_HIGHLIGHT * 16 + HIGHLIGHT_COLOR_SLOT] = HIGHLIGHT_BGR555

        // OBJ palette 0: hand cursor.
        handPaletteBgr.copyInto(renderState.palettes.obj, OBJ_PAL_HAND * 16)
    }

    private fun setTextTriplet(bg: ShortArray, slot: Int, mid: Int, body: Int, shadow: Int) {
        bg[slot] = mid.toShort()
        bg[slot + 1] = body.toShort()
        bg[slot + 2] = shadow.toShort()
    }

    private fun textPaletteBank(color: TextColor): Int =
        if (color == TextColor.BLACK) BG_PAL_TEXT_BLACK else BG_PAL_TEXT

    private fun textColorOffset(color: TextColor): Int =
        if (color == TextColor.BLACK) 0 else color.index * 3

    private fun setBg1(layer: TileLayer, tx: Int, ty: Int, entry: Int) {
        if (tx in 0 until CANVAS_TILES_WIDE && ty in 0 until CANVAS_TILES_HIGH) {
            layer.setEntry(tx, ty, entry)
        }
    }

    private fun setCanvasPixel(x: Int, y: Int, colorIndex: Int, palBank: Int) {
        val tx = x ushr 3
        val ty = y ushr 3
        val px = x and 7
        val py = y and 7
        val tileIndex = ty * CANVAS_TILES_WIDE + tx
        val byteOffset = tileIndex * TILE_BYTES_4BPP + py * 4 + (px ushr 1)
        val existing = canvasTiles[byteOffset].toInt() and 0xFF
        val updated = if ((px and 1) == 0) {
            (existing and 0xF0) or (colorIndex and 0xF)
        } else {
            (existing and 0x0F) or ((colorIndex and 0xF) shl 4)
        }
        canvasTiles[byteOffset] = updated.toByte()
        renderState.layers[BG_CONTENT].setEntry(
            tx,
            ty,
            ((palBank and 0xF) shl TileLayer.PALETTE_SHIFT) or tileIndex,
        )
    }

    private fun packPortraitIntoSlot(slot: Int, portraitId: Int, decoded: AssetRepo.DecodedFace) {
        val img = decoded.image
        val baseTileOffset = (PORTRAIT_TILE_BASE + slot * PORTRAIT_TILES_PER_SLOT) * TILE_BYTES_4BPP
        objTiles.fill(0, baseTileOffset, baseTileOffset + PORTRAIT_TILES_PER_SLOT * TILE_BYTES_4BPP)

        // Top 64×64 block: tile rows 0..7, tile cols 0..7 -> tiles 0..63.
        for (ty in 0 until 8) {
            for (tx in 0 until 8) {
                val dst = baseTileOffset + (ty * 8 + tx) * TILE_BYTES_4BPP
                packTile8x8(img.pixels, img.width, tx * 8, ty * 8, dst)
            }
        }
        // Bottom-left 32×16 block: tile rows 8..9, tile cols 0..3 -> tiles 64..71.
        for (ty in 0 until 2) {
            for (tx in 0 until 4) {
                packTile8x8(
                    img.pixels,
                    img.width,
                    tx * 8,
                    64 + ty * 8,
                    baseTileOffset + (64 + ty * 4 + tx) * TILE_BYTES_4BPP,
                )
            }
        }
        // Bottom-right 32×16 block: tile rows 8..9, tile cols 4..7 -> tiles 72..79.
        for (ty in 0 until 2) {
            for (tx in 0 until 4) {
                packTile8x8(
                    img.pixels,
                    img.width,
                    32 + tx * 8,
                    64 + ty * 8,
                    baseTileOffset + (72 + ty * 4 + tx) * TILE_BYTES_4BPP,
                )
            }
        }

        val dstPal = cachedPortraitPalettes[slot]
        val pal = decoded.palette
        for (i in 0 until 16) {
            dstPal[i] = if (i < pal.size) Bgr555.fromArgb(pal.color(i)).toShort() else 0
        }
        cachedPortraitIds[slot] = portraitId
    }

    private fun packTile8x8(
        src: ByteArray,
        srcWidth: Int,
        srcX: Int,
        srcY: Int,
        dstOffset: Int,
    ) {
        val srcHeight = if (srcWidth > 0) src.size / srcWidth else 0
        var out = dstOffset
        for (py in 0 until 8) {
            val sy = srcY + py
            for (px in 0 until 8 step 2) {
                val sx = srcX + px
                val left = if (sy in 0 until srcHeight && sx in 0 until srcWidth) {
                    src[sy * srcWidth + sx].toInt() and 0xF
                } else {
                    0
                }
                val right = if (sy in 0 until srcHeight && (sx + 1) in 0 until srcWidth) {
                    src[sy * srcWidth + sx + 1].toInt() and 0xF
                } else {
                    0
                }
                objTiles[out++] = (left or (right shl 4)).toByte()
            }
        }
    }

    private fun paletteToBgr555(palette: PaletteData): ShortArray = ShortArray(16) { i ->
        if (i < palette.size) Bgr555.fromArgb(palette.color(i)).toShort() else 0
    }

    private fun paletteBankToBgr555(palette: PaletteData, bank: Int): ShortArray =
        ShortArray(16) { i ->
            val idx = bank * 16 + i
            if (idx < palette.size) Bgr555.fromArgb(palette.color(idx)).toShort() else 0
        }

    private fun formatNonNegativeInt(value: Int, out: CharArray): Int {
        if (value == 0) {
            out[0] = '0'
            return 1
        }
        var v = value
        var count = 0
        while (v > 0 && count < out.size) {
            out[count++] = ('0'.code + (v % 10)).toChar()
            v /= 10
        }
        // Reverse in place.
        var l = 0
        var r = count - 1
        while (l < r) {
            val tmp = out[l]
            out[l] = out[r]
            out[r] = tmp
            l++
            r--
        }
        return count
    }

    /** Constants for [GbaSceneRenderer]. */
    public companion object {
        /** Tile sheet ID holding window frame graphics. */
        public const val SHEET_WINDOW: Int = 0

        /** Tile sheet ID holding the 30×20 dynamic UI canvas. */
        public const val SHEET_CANVAS: Int = 1

        /** Tile sheet ID holding OBJ sprites (hand cursor + cached portrait slots). */
        public const val SHEET_OBJ: Int = 2

        /** Tile sheet ID holding the 30×20 highlight bar overlay. */
        public const val SHEET_HIGHLIGHT: Int = 3

        /** Maximum reusable portrait slots cached simultaneously. */
        public const val MAX_PORTRAIT_SLOTS: Int = 4

        /** Logical width of cached neutral portraits in pixels. */
        public const val PORTRAIT_WIDTH: Int = 64

        /** Logical height of cached neutral portraits in pixels. */
        public const val PORTRAIT_HEIGHT: Int = 80

        private const val TILE_BYTES_4BPP: Int = 32
        private const val CANVAS_TILES_WIDE: Int = 30
        private const val CANVAS_TILES_HIGH: Int = 20

        private const val BG_CONTENT: Int = 0
        private const val BG_WINDOW: Int = 1
        private const val BG_HIGHLIGHT: Int = 2
        private const val PRIORITY_CONTENT: Int = 0
        private const val PRIORITY_HIGHLIGHT: Int = 1
        private const val PRIORITY_WINDOW: Int = 2

        private const val BG_PAL_WINDOW: Int = 1
        private const val BG_PAL_ICON_0: Int = 2
        private const val BG_PAL_ICON_1: Int = 3
        private const val BG_PAL_TEXT: Int = 4
        private const val BG_PAL_TEXT_BLACK: Int = 5
        private const val BG_PAL_HIGHLIGHT: Int = 6

        private const val OBJ_PAL_HAND: Int = 0
        private const val OBJ_PAL_PORTRAIT_BASE: Int = 1

        private const val TEXT_SPECIAL_BIGNUM_0: Int = 0x00
        private const val TEXT_SPECIAL_DASH: Int = 0x14

        private const val HAND_TILES: Int = 4
        private const val PORTRAIT_TILE_BASE: Int = HAND_TILES
        private const val PORTRAIT_TILES_PER_SLOT: Int = 80
        private const val TOTAL_OBJ_TILES: Int =
            HAND_TILES + MAX_PORTRAIT_SLOTS * PORTRAIT_TILES_PER_SLOT

        private const val HIGHLIGHT_COLOR_SLOT: Int = 1
        private const val HIGHLIGHT_BGR555: Short = 0x5248.toShort() // Subtle slate-blue hover bar
        private const val ALL_LAYERS_MASK: Int = 0x3F
        private const val MAX_DIGITS: Int = 10
    }
}
