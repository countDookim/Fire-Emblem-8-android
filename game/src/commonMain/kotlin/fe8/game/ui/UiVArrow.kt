package fe8.game.ui

import fe8.game.RomView
import gbafe.render.BgHardware
import gbafe.render.SpriteLayers
import gbafe.render.SpriteObject

/**
 * Vertical spinning arrow graphics helper (`src/bmshop.c`): [unpackUiVArrowGfx] and
 * [displayUiVArrow].
 */
public object UiVArrow {
    /** ROM address of `Img_SpinningArrow`. */
    public const val IMG_SPINNING_ARROW: Int = 0x08A1C704

    /** ROM address of `Pal_SpinningArrow`. */
    public const val PAL_SPINNING_ARROW: Int = 0x08A1A084

    /** ROM address of `gObject_16x8`. */
    public const val OBJECT_16X8: Int = 0x08590F7C

    private const val OBJ_VRAM0 = 0x10000
    private const val CHR_SIZE = 32
    private const val OBJ_PAL_OFFSET = 0x10
    private const val COLORS_PER_BANK = 16
    private const val OAM1_VFLIP = 1 shl 13

    /**
     * Decompresses `Img_SpinningArrow` into OBJ VRAM at `OBJ_VRAM0 + chr * 32` and loads
     * `Pal_SpinningArrow` into OBJ palette bank [pal] (`pal + 0x10` in `gPaletteBuffer`).
     *
     * Ported from src/bmshop.c: UnpackUiVArrowGfx
     */
    public fun unpackUiVArrowGfx(hardware: BgHardware, rom: RomView, chr: Int, pal: Int) {
        rom.decompressInto(IMG_SPINNING_ARROW, hardware.vram, OBJ_VRAM0 + (chr and 0x3FF) * CHR_SIZE)
        val palStart = (pal + OBJ_PAL_OFFSET) * COLORS_PER_BANK
        for (i in 0 until COLORS_PER_BANK) {
            hardware.palette[palStart + i] = rom.u16(PAL_SPINNING_ARROW + i * 2).toShort()
        }
        hardware.enablePaletteSync()
    }

    /**
     * Draws an animated vertical spinning arrow on sprite layer 2 at `([x], [y])`, vertically
     * flipped when [flipEn] is `0`, cycling every 8 frames over 40 frames (`((clock % 40) / 8) * 2`).
     *
     * Ported from src/bmshop.c: DisplayUiVArrow
     */
    public fun displayUiVArrow(
        sprites: SpriteLayers,
        object16x8: SpriteObject,
        x: Int,
        y: Int,
        oam2Base: Int,
        flipEn: Int,
        clock: Int,
    ) {
        val offset = ((clock % 40) / 8) * 2
        val xAttr = if (flipEn == 0) x or OAM1_VFLIP else x
        sprites.putExt(2, xAttr, y, object16x8, oam2Base + offset)
    }
}
