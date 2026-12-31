package fe8.game.bm

import fe8.game.RomView
import gbafe.anim.AnimRenderer
import gbafe.render.BgHardware

/**
 * What the battle gauge changes while an HP bar runs: the HP digits and bars, which reach sprite
 * memory in the VBlank after the frame that changed them, and the sprite list of the HP figure
 * drawn double height.
 *
 * Spec: `src/banim-ekrgauge.c` (`ekrGaugeMain`), `src/banim-efxutils.c`.
 */
internal class BattleRunningGauge(
    private val rom: RomView,
    private val hw: BgHardware,
) {
    /** The HP figure drawn double height, which [reset] makes from the ROM's sprite list. */
    val largeFigure = ByteArray(LARGE_FIGURE_ENTRIES * SPRITE_ENTRY_BYTES)

    /** The HP digits and bars waiting for their VBlank (`RegisterDataMove`). */
    private val digits = ByteArray(4 * TILE_BYTES)
    private val bars = ByteArray(4 * HP_BAR_ROW_BYTES)
    private val barTiles = ShortArray(12)
    private var digitsStaged = false
    private var barsStaged = false

    /** Drops what waits from a former battle and makes [largeFigure]. */
    fun reset() {
        digitsStaged = false
        barsStaged = false
        makeLargeFigure()
    }

    /** The two digits of the left side's HP, then of the right side's. */
    fun stageDigits(d0: Int, d1: Int, d2: Int, d3: Int) {
        stageDigit(0, d0)
        stageDigit(1, d1)
        stageDigit(2, d2)
        stageDigit(3, d3)
        digitsStaged = true
    }

    /** `sub_8071068` + `sub_8050E40`: HP bar row [row] (left and right, upper then lower). */
    fun stageHpBarRow(row: Int, hp: Int, max: Int) {
        EfxUtils.sub8071068(barTiles, 0, hp, max)
        val start = row * HP_BAR_ROW_BYTES
        for (i in 0 until HP_BAR_TILES) {
            val tile = barTiles[i].toInt() and 0xFFFF
            val source = if (tile == 0xFF) 0xF else tile
            copyTile(GFX_HP_BAR + source * TILE_BYTES, bars, start + i * TILE_BYTES)
        }
        bars.fill(0, start + 12 * TILE_BYTES, start + 13 * TILE_BYTES)
        barsStaged = true
    }

    /** The VBlank copy of what was staged since the last one. */
    fun syncTiles() {
        if (digitsStaged) {
            val pair = 2 * TILE_BYTES
            digits.copyInto(hw.vram, FIGURE_LEFT_VRAM, 0, pair)
            digits.copyInto(hw.vram, FIGURE_RIGHT_VRAM, pair)
            digitsStaged = false
        }
        if (barsStaged) {
            bars.copyInto(hw.vram, HP_BAR_VRAM)
            barsStaged = false
        }
    }

    private fun stageDigit(slot: Int, digit: Int) {
        copyTile(GFX_DIGITS + digit * TILE_BYTES, digits, slot * TILE_BYTES)
    }

    private fun copyTile(source: Int, to: ByteArray, at: Int) {
        for (i in 0 until TILE_BYTES) to[at + i] = rom.u8(source + i).toByte()
    }

    /** `BanimUpdateSpriteRotScale(gUnknown_085B940C, ..., 0x100, 0x80)`, as bytes to draw from. */
    private fun makeLargeFigure() {
        val source = List(2) {
            val at = SPRITES_FIGURE + it * SPRITE_ENTRY_BYTES
            AnimRenderer.SpriteEntry(
                header = rom.u32(at),
                word1 = rom.u16(at + 4).toShort(),
                word2 = rom.u16(at + 6).toShort(),
                word3 = rom.u16(at + 8).toShort(),
                word4 = rom.u16(at + 10).toShort(),
            )
        }
        val scaled = EfxUtils.banimUpdateSpriteRotScale(source, FIGURE_SCALE_X, FIGURE_SCALE_Y)
        largeFigure.fill(0)
        scaled.forEachIndexed { index, entry ->
            var at = index * SPRITE_ENTRY_BYTES
            fun put(value: Int) {
                largeFigure[at++] = value.toByte()
                largeFigure[at++] = (value shr 8).toByte()
            }
            put(entry.header)
            put(entry.header ushr 16)
            put(entry.word1.toInt())
            put(entry.word2.toInt())
            put(entry.word3.toInt())
            put(entry.word4.toInt())
        }
    }

    private companion object {
        const val TILE_BYTES = 0x20

        /** OBJ tiles 0x180, 0x1CE and 0x1EE. */
        const val HP_BAR_VRAM = 0x13000
        const val FIGURE_LEFT_VRAM = 0x139C0
        const val FIGURE_RIGHT_VRAM = 0x13DC0
        const val HP_BAR_ROW_BYTES = 0x200
        const val HP_BAR_TILES = 11

        const val GFX_DIGITS = 0x088026E4
        const val GFX_HP_BAR = 0x08802904

        /** `gUnknown_085B940C`: the sprite list of one side's HP figure. */
        const val SPRITES_FIGURE = 0x085B940C
        const val FIGURE_SCALE_X = 0x100
        const val FIGURE_SCALE_Y = 0x80

        /** Four matrices, one object and the end of the list. */
        const val LARGE_FIGURE_ENTRIES = 6
        const val SPRITE_ENTRY_BYTES = 12
    }
}
