package fe8.data.loader

import fe8.data.CursorCorner
import fe8.data.CursorPicture
import fe8.data.MapCursorArt

/**
 * Direct ROM loader for [MapCursorArt], decoding the cursor's sprite objects once.
 *
 * Isolated in `fe8.data.loader` per ADR 0017.
 *
 * Spec: `src/bm.c` (`sMapCursorSpriteLut`, `sSprite_MapCursorStretched`).
 */
public object RomMapCursorArtLoader {
    private const val ROM_BASE = 0x08000000
    private const val PULSE_TABLE_ADDR = 0x0859A4C0
    private const val PULSE_FRAMES = 16
    private const val OVER_UNIT_ADDR = 0x0859A4A6

    private const val ENTRY_BYTES = 6
    private const val FLIP_X = 1 shl 12
    private const val FLIP_Y = 1 shl 13

    /** Decodes the cursor pictures of the whole ROM image [rom]. */
    public fun load(rom: ByteArray): MapCursorArt {
        // Frames of the pulse share pictures; each is decoded once.
        val decoded = HashMap<Int, CursorPicture>()
        val pulse = List(PULSE_FRAMES) { frame ->
            val entry = PULSE_TABLE_ADDR - ROM_BASE + frame * 4
            val address = u16(rom, entry) or (u16(rom, entry + 2) shl 16)
            decoded.getOrPut(address) { picture(rom, address - ROM_BASE) }
        }
        return MapCursorArt(pulse, picture(rom, OVER_UNIT_ADDR - ROM_BASE))
    }

    private fun picture(rom: ByteArray, offset: Int): CursorPicture {
        val corners = List(u16(rom, offset)) { index ->
            val entry = offset + 2 + index * ENTRY_BYTES
            val first = u16(rom, entry)
            val second = u16(rom, entry + 2)
            // Anything but a plain 8x8 bracket of the first cursor tile cannot be represented.
            check(first and 0xFF00 == 0 && second and 0xCE00 == 0 && u16(rom, entry + 4) == 0) {
                "unexpected map cursor sprite"
            }
            CursorCorner(
                x = ((second and 0x1FF) xor 0x100) - 0x100,
                y = first.toByte().toInt(),
                flipX = second and FLIP_X != 0,
                flipY = second and FLIP_Y != 0,
            )
        }
        return CursorPicture(corners)
    }

    private fun u16(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)
}
