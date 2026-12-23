package fe8.game.minimap

import gbafe.core.time.GameClock
import gbafe.render.BgHardware

/**
 * Minimap unit-dot and viewport corner flash palette routines (`IS-9e`, `src/minimap.c`).
 *
 * Ports `InitMinimapFlashPalette`, `Minimap_ApplyFlashPalette`, and
 * `Minimap_ApplyViewportFlashColor`.
 */
public class MinimapPalette(
    private val hardware: BgHardware,
    private val gameClock: GameClock,
    private val state: MinimapState,
) {
    /**
     * Precomputes the 8-step whitened BG palette 4 ramp in [MinimapState.objectFlashPal].
     *
     * Ported from src/minimap.c: InitMinimapFlashPalette
     */
    public fun initFlashPalette() {
        val dst = state.objectFlashPal
        val pal = hardware.palette
        for (colorNum in 1 until 16) {
            val color = pal[BG_PAL_4_OFFSET + colorNum].toInt() and 0xFFFF
            var r = color and 0x1F
            var g = (color ushr 5) and 0x1F
            var b = (color ushr 10) and 0x1F
            for (palNum in 0 until 8) {
                dst[colorNum + palNum * 16] = ((b shl 10) + (g shl 5) + r).toShort()
                r = (r + 3).coerceAtMost(31)
                g = (g + 3).coerceAtMost(31)
                b = (b + 3).coerceAtMost(31)
            }
        }
    }

    /**
     * Copies the current 64-frame-cycle flash step into BG palette 4.
     *
     * Ported from src/minimap.c: Minimap_ApplyFlashPalette
     */
    public fun applyFlashPalette() {
        val step = (gameClock.frames.toInt() ushr 2) % FLASH_SEQ.size
        val idx = FLASH_SEQ[step]
        val srcBase = idx * 16
        val dst = hardware.palette
        val src = state.objectFlashPal
        for (i in 0 until 16) {
            dst[BG_PAL_4_OFFSET + i] = src[srcBase + i]
        }
        hardware.enablePaletteSync()
    }

    /**
     * Pulses `OBPAL_OFFSET(0) + 0xE` across a 32-frame triangle ramp (`0x10..0x1F..0x10`).
     *
     * Ported from src/minimap.c: Minimap_ApplyViewportFlashColor
     */
    public fun applyViewportFlashColor() {
        val tmp = gameClock.frames.toInt() and 0x1F
        val c = VIEWPORT_FLASH_SEQ[tmp] + 0x10
        hardware.palette[OBJ_PAL_0_OFFSET + 0xE] = ((c shl 10) + (c shl 5) + c).toShort()
        hardware.enablePaletteSync()
    }

    /** Flash lookup tables and palette offsets from `src/minimap.c`. */
    public companion object {
        private const val BG_PAL_4_OFFSET = 4 * 16
        private const val OBJ_PAL_0_OFFSET = 16 * 16

        private val FLASH_SEQ = intArrayOf(
            0, 4, 7, 6,
            5, 4, 3, 2,
            2, 1, 1, 1,
            0, 0, 0, 0,
        )

        private val VIEWPORT_FLASH_SEQ = intArrayOf(
            0x00, 0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07,
            0x08, 0x09, 0x0A, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F,
            0x0F, 0x0E, 0x0D, 0x0C, 0x0B, 0x0A, 0x09, 0x08,
            0x07, 0x06, 0x05, 0x04, 0x03, 0x02, 0x01, 0x00,
        )
    }
}
