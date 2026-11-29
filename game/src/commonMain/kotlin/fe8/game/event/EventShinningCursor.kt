package fe8.game.event

import fe8.game.RomView
import fe8.game.bm.BmSt
import gbafe.core.math.Interpolate
import gbafe.render.BgHardware
import gbafe.render.ColorFade
import gbafe.render.OamBuffer

/**
 * Renders and animates the flashing event map cursor (`src/eventscr2.c`): draws the four
 * corner OAM sprites (`Obj_EventShinningCursor`) around the target tile and pulses `PAL_OBJ(2)`
 * (`Pal_EventCursorShinning`) towards white and back across a 32-frame cycle.
 *
 * The sprite and palette tables are read from [rom] on first use so per-frame updates allocate
 * nothing.
 */
public class EventShinningCursor(
    private val rom: RomView,
    private val bm: BmSt,
    private val hardware: BgHardware,
    private val oam: OamBuffer,
) {
    /** `Obj_EventShinningCursor` (`src/eventscr.c:4108`): 4 OAM entries framing one tile. */
    private val objData: ShortArray by lazy { rom.objN(OBJ_EVENT_SHINNING_CURSOR).data }

    /** `Pal_EventCursorShinning` (`data/data_59E8E0.s:291`): 16 BGR555 colours for `PAL_OBJ(2)`. */
    private val basePalette: ShortArray by lazy {
        rom.pal(PAL_EVENT_CURSOR_SHINNING, PALETTE_COLOR_COUNT)
    }

    /**
     * Pushes the flashing cursor OAM sprite at map tile ([x], [y]) relative to [BmSt.cameraX] /
     * [BmSt.cameraY] and updates `PAL_OBJ(2)` from [counter], returning the next counter
     * (`0..0x1F`).
     *
     * Ported from src/eventscr2.c: EventShinningCursorAdvance
     */
    public fun advance(x: Int, y: Int, counter: Int): Int {
        var nextCounter = counter and 0xFFFF
        val tmpX = (-bm.cameraX + ((x shl 20) shr 16)).toShort().toInt()
        val tmpY = (-bm.cameraY + ((y shl 20) shr 16)).toShort().toInt()
        oam.putHi((tmpX + 0x200) and 0x1FF, (tmpY + 0x100) and 0xFF, objData, CURSOR_OAM2)
        if (nextCounter <= 0xF) {
            shinningEventCursor(0x10, 0x0, nextCounter / 2)
            nextCounter++
        } else {
            shinningEventCursor(0x0, 0x10, nextCounter / 2 - 0x8)
            nextCounter++
            if (nextCounter > 0x1F) nextCounter = 0
        }
        return nextCounter
    }

    /**
     * Loads `Pal_EventCursorShinning` into `PAL_OBJ(2)`, fades it towards white by
     * `Interpolate(SQUARE, lo, hi, cur, 8)`, and requests a palette sync.
     *
     * Ported from src/eventscr2.c: ShinningEventCursor
     */
    public fun shinningEventCursor(lo: Int, hi: Int, cur: Int) {
        val amount = Interpolate.interpolate(Interpolate.SQUARE, lo, hi, cur, 8)
        basePalette.copyInto(hardware.palette, PAL_OBJ_2_OFFSET, 0, PALETTE_COLOR_COUNT)
        ColorFade.efxPalWhiteInOut(hardware.palette, PAL_OBJ_2_LINE, 1, amount)
        hardware.enablePaletteSync()
    }

    /** ROM addresses and OAM/palette layout constants for the flashing event cursor. */
    public companion object {
        /** GBA ROM address of `Obj_EventShinningCursor` (`fireemblem8.nm`). */
        public const val OBJ_EVENT_SHINNING_CURSOR: Int = 0x085921AC

        /** GBA ROM address of `Pal_EventCursorShinning` (`data/data_59E8E0.s`). */
        public const val PAL_EVENT_CURSOR_SHINNING: Int = 0x085A7EE8

        /** OAM attribute 2 for `CallARM_PushToSecondaryOAM` (palette 2, priority 2, tile 0x22). */
        public const val CURSOR_OAM2: Int = 0x2822

        /** Palette buffer line of `PAL_OBJ(2)` (`0x10 + 2`). */
        public const val PAL_OBJ_2_LINE: Int = 0x12

        /** Halfword offset of `PAL_OBJ(2)` in `gPaletteBuffer` (`0x12 * 16`). */
        public const val PAL_OBJ_2_OFFSET: Int = 0x120

        /** Colours in one 4bpp palette bank. */
        public const val PALETTE_COLOR_COUNT: Int = 0x10
    }
}
