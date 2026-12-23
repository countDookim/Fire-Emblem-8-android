package fe8.game.minimap

/**
 * Runtime state and preallocated scratch buffers for `gProcScr_Minimap` (`src/minimap.c`).
 *
 * Preallocates `gGenericBuffer` (`0x2000` bytes), the double-buffered HBlank window edge tables
 * (`gMinimapWinBuf[2][320]`), and the unit-dot flash palette table (`8 * 16` halfwords) so
 * minimap open/idle/close allocates `0 B/frame`.
 */
public class MinimapState {
    /** `MinimapProc.xCameraSpeed` (`+0x2C`). */
    public var xCameraSpeed: Int = 0

    /** `MinimapProc.yCameraSpeed` (`+0x30`). */
    public var yCameraSpeed: Int = 0

    /** `MinimapProc.xRegionRadius` (`+0x34`). */
    public var xRegionRadius: Int = 0

    /** `MinimapProc.yRegionRadius` (`+0x38`). */
    public var yRegionRadius: Int = 0

    /** `MinimapProc.xScreen` (`+0x3C`). */
    public var xScreen: Int = 0

    /** `MinimapProc.yScreen` (`+0x40`). */
    public var yScreen: Int = 0

    /** `MinimapProc.cameraMoved` (`+0x4A`, s16). */
    public var cameraMoved: Int = 0

    /** `MinimapProc.animClock` (`+0x4C`, s16). */
    public var animClock: Int = 0

    /** Preallocated `gGenericBuffer` (`0x2000` bytes) for tiles & flash palette staging. */
    public val genericBuffer: ByteArray = ByteArray(GENERIC_BUFFER_SIZE)

    /** Double-buffered HBlank scanline `WIN0H` bounds (`gMinimapWinBuf[2][320]`). */
    public val winBuf: Array<ShortArray> = arrayOf(ShortArray(WIN_BUF_LEN), ShortArray(WIN_BUF_LEN))

    /** Index (`0` or `1`) of `gMinimapFrontWinBuf`. */
    public var frontWinBufIdx: Int = 1

    /** Index (`0` or `1`) of `gMinimapBackWinBuf`. */
    public var backWinBufIdx: Int = 0

    /** Index (`0` or `1`) of `gMinimapDisplayedWinBuf`. */
    public var displayedWinBufIdx: Int = 1

    /** Precomputed 8-step whitened BG palette 4 table (`gMinimapObjectFlashPal`, `8 * 16` u16). */
    public val objectFlashPal: ShortArray = ShortArray(FLASH_PAL_ENTRIES)

    /** Resets proc variables before a new minimap session. */
    public fun resetProcVars() {
        xCameraSpeed = 0
        yCameraSpeed = 0
        xRegionRadius = 0
        yRegionRadius = 0
        xScreen = 0
        yScreen = 0
        cameraMoved = 0
        animClock = 0
    }

    /** Constants matching `src/minimap.c`. */
    public companion object {
        /** `gGenericBuffer` size in bytes. */
        public const val GENERIC_BUFFER_SIZE: Int = 0x2000

        /** `gMinimapWinBuf[i]` length (`160 * 2` s16 entries: left & right X per scanline). */
        public const val WIN_BUF_LEN: Int = 320

        /** `gMinimapObjectFlashPal` length (`8` palettes * `16` colors). */
        public const val FLASH_PAL_ENTRIES: Int = 8 * 16
    }
}
