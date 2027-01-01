package fe8.game.bm

import fe8.game.RomView
import gbafe.render.BgHardware

/**
 * The terrain platform under each side of the full-screen battle screen, on BG2.
 *
 * The two platforms are composed on a strip wider than the screen, so a ranged fight can pan over
 * them ([scroll]). While a ranged blow shakes one side, that side's platform is drawn with sprites
 * instead ([lift] until [restore]), so the other one stands still.
 *
 * Spec: `src/banim-ekrmainmini.c` (`NewEkrTerrainfx`, `EkrTerrainfx_PutTiles`, `BanimCopyBgTM`),
 * `src/banim-efxbattle.c` (`sub_8053618`, `NewEfxHitQuake`).
 *
 * @param prep the values of the battle: the distance and each side's ground.
 */
internal class BattlePlatforms(
    private val rom: RomView,
    private val hw: BgHardware,
    private val prep: BanimPrepare,
) {
    /** `gTmA_Banim`: where the two platform tilemaps are composed. */
    private val strip = ShortArray(0x800)

    /** Work area for one LZ77 unpack of a ground's tiles. */
    private val scratch = ByteArray(0x2000)

    /**
     * `NewEkrTerrainfx` for the BG platforms (`bg_index` 2): each side's ground tiles and colours,
     * and the platforms seen from [viewSide] (0 left, 1 right).
     */
    fun load(viewSide: Int) {
        val half = if (isNear()) 0 else GROUND_BYTES
        for (side in 0..1) {
            val floor = prep.floorfx[side]
            if (floor == -1) continue
            val entry = TERRAIN_TABLE + floor * TERRAIN_ENTRY_SIZE
            rom.decompressInto(rom.u32(entry + 12), scratch, 0)
            scratch.copyInto(hw.vram, tileAddress(side), half, half + GROUND_BYTES)
            copyPalette(rom.u32(entry + 16), 4 + side)
        }
        put(viewSide)
    }

    /**
     * `EkrTerrainfx_PutTiles`: composes the platforms again and shows them from [viewSide],
     * placed by the distance of the fight.
     */
    fun put(viewSide: Int) {
        strip.fill(0)
        val distance = prep.distanceType
        val leftView = viewSide != 1
        var offsetA = 0
        var offsetB = 0
        var offsetC = 0
        when (distance) {
            BanimInit.EKR_DISTANCE_CLOSE, BanimInit.EKR_DISTANCE_PROMOTION -> {
                offsetA = 33
                offsetB = 48
            }
            BanimInit.EKR_DISTANCE_FAR -> {
                offsetA = 29
                offsetB = 48
                if (leftView) offsetC = -4
            }
            BanimInit.EKR_DISTANCE_FARFAR -> {
                offsetA = 3
                offsetB = 48
                if (leftView) offsetC = -30
            }
            else -> {
                if (prep.floorfx[0] != -1) {
                    offsetA = 39
                    offsetB = 3
                }
                if (prep.floorfx[1] != -1) {
                    offsetA = 3
                    offsetB = 42
                }
            }
        }
        for (side in 0..1) {
            if (prep.floorfx[side] == -1) continue
            val tsa = rom.u32(TSA_PLATFORMS + (distance * 2 + side) * 4)
            val start = ORIGIN + if (side == 0) offsetA else offsetB
            val attributes = ((4 + side) shl 12) + PLATFORM_CHR
            for (row in 0 until ROWS) {
                for (column in 0 until COLUMNS) {
                    strip[start + row * STRIDE + column] =
                        (rom.u16(tsa + (row * COLUMNS + column) * 2) + attributes).toShort()
                }
            }
        }
        show(ORIGIN + offsetC - VIEW)
    }

    /** `sub_8053618`: shows the platforms [x] dots along, as the view's pan does. */
    fun scroll(x: Int) {
        hw.lcd.setBgPosition(2, x and 7, 0)
        show(ORIGIN - VIEW + (x shr 3))
    }

    /**
     * `NewEfxHitQuake` of a ranged fight: takes [side]'s platform off BG2 and puts its tiles and
     * colours where the sprite that stands in for it looks for them. [x] is the view's position.
     */
    fun lift(side: Int, x: Int) {
        val floor = prep.floorfx[side]
        if (floor != -1) {
            hw.vram.copyInto(
                hw.vram, SPRITE_TILES, tileAddress(side), tileAddress(side) + GROUND_BYTES,
            )
            copyPalette(rom.u32(TERRAIN_TABLE + floor * TERRAIN_ENTRY_SIZE + 16), SPRITE_BANK)
        }
        // `BanimCopyBgTM` with the empty tilemap.
        val offset = when {
            side != 0 -> 48
            prep.distanceType == BanimInit.EKR_DISTANCE_FAR -> 29
            else -> 3
        }
        for (row in 0 until ROWS) {
            for (column in 0 until COLUMNS) {
                strip[ORIGIN + offset + row * STRIDE + column] =
                    rom.u16(EMPTY_TSA + (row * COLUMNS + column) * 2).toShort()
            }
        }
        scroll(x)
    }

    /** The first frame of the shake: the rows of [side]'s platform on screen are blanked. */
    fun clearRows(side: Int) {
        val bg2 = hw.mapBuffer(2)
        for (row in 0 until ROWS) {
            val start = FIRST_ROW + row * 32 + side * COLUMNS
            bg2.fill(0, start, start + COLUMNS)
        }
        hw.enableBgSyncByMask(1 shl 2)
    }

    private fun show(first: Int) {
        val bg2 = hw.mapBuffer(2)
        for (row in 0 until 20) {
            for (column in 0 until 32) bg2[row * 32 + column] = strip[first + row * STRIDE + column]
        }
        hw.enableBgSyncByMask(1 shl 2)
    }

    private fun isNear(): Boolean = prep.distanceType == BanimInit.EKR_DISTANCE_CLOSE ||
        prep.distanceType == BanimInit.EKR_DISTANCE_PROMOTION

    private fun tileAddress(side: Int): Int =
        (if (side == 0) PLATFORM_CHR + 0x40 else PLATFORM_CHR) * TILE_BYTES

    private fun copyPalette(src: Int, bank: Int) {
        for (i in 0 until 16) hw.palette[bank * 16 + i] = rom.u16(src + i * 2).toShort()
        hw.enablePaletteSync()
    }

    private companion object {
        const val TILE_BYTES = 0x20
        const val PLATFORM_CHR = 640
        const val GROUND_BYTES = 0x800

        /** OBJ tile 0xC0 and OBJ palette bank 3, the sprite platform's. */
        const val SPRITE_TILES = 0x11800
        const val SPRITE_BANK = 16 + 3

        const val ORIGIN = 0x35A
        const val VIEW = 0x2B5
        const val STRIDE = 0x42
        const val COLUMNS = 15
        const val ROWS = 5

        /** Where the platforms start in the BG2 buffer. */
        const val FIRST_ROW = 0x160

        const val TERRAIN_TABLE = 0x08EE0008
        const val TERRAIN_ENTRY_SIZE = 24
        const val TSA_PLATFORMS = 0x085B9D6C

        /** `gUnknown_080DAF60`. */
        const val EMPTY_TSA = 0x080DAF60
    }
}
