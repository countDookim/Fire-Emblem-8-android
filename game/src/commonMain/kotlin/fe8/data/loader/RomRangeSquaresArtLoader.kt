package fe8.data.loader

import fe8.data.RangeSquaresArt

/**
 * Direct ROM loader for [RangeSquaresArt].
 *
 * Isolated in `fe8.data.loader` per ADR 0017.
 *
 * Spec: `src/playerphase.c` (`gOpenLimitViewImgLut`, `MoveLimitView_OnLoop`).
 */
public object RomRangeSquaresArtLoader {
    private const val ROM_BASE = 0x08000000
    private const val OPENING_ADDR = 0x08A02C34
    private const val GROWN_ADDR = 0x08A02EB4
    private const val MOVE_CYCLE_ADDR = 0x08A02F34
    private const val ATTACK_CYCLE_ADDR = 0x08A02F94
    private const val STAFF_CYCLE_ADDR = 0x08A02FF4

    private const val OPENING_PICTURES = 6
    private const val PICTURE_BYTES = 0x80
    private const val CYCLE_COLORS = 48

    /** Decodes the range squares of the whole ROM image [rom]. */
    public fun load(rom: ByteArray): RangeSquaresArt = RangeSquaresArt(
        opening = List(OPENING_PICTURES) { picture(rom, OPENING_ADDR + it * PICTURE_BYTES) },
        grown = picture(rom, GROWN_ADDR),
        moveCycle = cycle(rom, MOVE_CYCLE_ADDR),
        attackCycle = cycle(rom, ATTACK_CYCLE_ADDR),
        staffCycle = cycle(rom, STAFF_CYCLE_ADDR),
    )

    private fun picture(rom: ByteArray, address: Int): ByteArray =
        rom.copyOfRange(address - ROM_BASE, address - ROM_BASE + PICTURE_BYTES)

    private fun cycle(rom: ByteArray, address: Int): ShortArray = ShortArray(CYCLE_COLORS) {
        val at = address - ROM_BASE + it * 2
        ((rom[at].toInt() and 0xFF) or ((rom[at + 1].toInt() and 0xFF) shl 8)).toShort()
    }
}
