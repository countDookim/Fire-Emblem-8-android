package fe8.ui.backend

import fe8.domain.map.ReachSquare
import fe8.ui.map.RangeSquaresCanvas
import gbafe.render.BgHardware

/**
 * [RangeSquaresCanvas] on the battle map's second background layer, blended over the map and
 * the sprites.
 *
 * A striking square drawn where the layer already holds a square takes the still picture, so
 * squares redrawn while the view scrolls do not grow again.
 *
 * Spec: `src/playerphase.c` (`MoveLimitView_OnInit`), `src/bmmap.c`
 * (`DisplayMovementViewTile`).
 */
public class BgRangeSquaresCanvas(private val hardware: BgHardware) : RangeSquaresCanvas {
    override fun open() {
        hardware.lcd.setWinEnable(0, 0, 0)
    }

    override fun setPicture(picture: ByteArray) {
        picture.copyInto(hardware.vram, PICTURE_AT)
    }

    override fun setStillPicture(picture: ByteArray) {
        picture.copyInto(hardware.vram, STILL_PICTURE_AT)
    }

    override fun drawSquare(column: Int, row: Int, square: ReachSquare) {
        val layer = hardware.mapBuffer(LAYER)
        val at = row * ENTRIES_PER_TILE_ROW + column * 2
        val first = when (square) {
            ReachSquare.NONE -> 0
            ReachSquare.WALK -> WALK_ENTRY
            ReachSquare.STRIKE ->
                if (layer[at].toInt() == 0) STRIKE_ENTRY else STILL_STRIKE_ENTRY
        }
        // The four 8x8 tiles of a square follow each other; an empty cell is all zeros.
        val step = if (square == ReachSquare.NONE) 0 else 1
        layer[at] = first.toShort()
        layer[at + 1] = (first + step).toShort()
        layer[at + HALF_ROW] = (first + step * 2).toShort()
        layer[at + HALF_ROW + 1] = (first + step * 3).toShort()
    }

    override fun present() {
        hardware.enableBgSyncByMask(LAYER_SYNC_BIT)
        val lcd = hardware.lcd
        lcd.setBgPosition(LAYER, 0, 0)
        lcd.setBlendConfig(BLEND_ALPHA, SQUARE_WEIGHT, MAP_WEIGHT, 0)
        lcd.setBlendTargetA(0, 0, 1, 0, 0)
        lcd.setBlendBackdropA(0)
        lcd.setBlendTargetB(0, 0, 0, 1, 1)
        lcd.setBlendBackdropB(1)
        hardware.initBmBgLayers(false)
    }

    override fun setColors(square: ReachSquare, cycle: ShortArray, offset: Int) {
        val first = if (square == ReachSquare.WALK) WALK_COLORS else STRIKE_COLORS
        cycle.copyInto(hardware.palette, first, offset, offset + COLORS)
        hardware.enablePaletteSync()
    }

    override fun clear() {
        hardware.fill(hardware.mapBuffer(LAYER), 0)
        hardware.enableBgSyncByMask(LAYER_SYNC_BIT)
    }

    override fun close() {
        hardware.initBmBgLayers(false)
    }

    private companion object {
        const val LAYER = 2
        const val LAYER_SYNC_BIT = 1 shl LAYER
        const val ENTRIES_PER_TILE_ROW = 0x40
        const val HALF_ROW = 0x20
        const val PICTURE_AT = 0x5000
        const val STILL_PICTURE_AT = 0x5080

        // Tile 0x280 in colour bank 4 or 5; tile 0x284 is the still picture.
        const val WALK_ENTRY = 0x4280
        const val STRIKE_ENTRY = 0x5280
        const val STILL_STRIKE_ENTRY = 0x5284
        const val WALK_COLORS = 0x40
        const val STRIKE_COLORS = 0x50
        const val COLORS = 16

        const val BLEND_ALPHA = 1
        const val SQUARE_WEIGHT = 10
        const val MAP_WEIGHT = 6
    }
}
