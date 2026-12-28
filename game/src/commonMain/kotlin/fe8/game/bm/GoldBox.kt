package fe8.game.bm

/**
 * Shop gold box UI helpers (`src/bmshop.c`, `C14-shop-p2`).
 *
 * Ports `StartUiGoldBox`, `InitGoldBoxText`, `ClearGoldBoxTextTm2Line`, `DisplayGoldBoxText`,
 * and `GoldBox_OnLoop`.
 */
public class GoldBox(
    private val playSt: PlaySt,
) {
    /** Active `GoldBox` proc state. */
    public class ProcState {
        /** Screen X coordinate (`proc->goldbox_x = 0xAC`). */
        public var goldboxX: Int = 0

        /** Screen Y coordinate (`proc->goldbox_y = 0x2D`). */
        public var goldboxY: Int = 0

        /** OAM2 attribute word (`OBJ_PALETTE(OBJPAL_SHOP_GOLDBOX) + OBJ_CHAR(OBJCHR_SHOP_GOLDBOX)`). */
        public var goldboxOam2: Int = 0
    }

    /** Hooks to decompression, palette, text, BG sync, and OAM subsystems. */
    public class Hooks {
        /** `Decompress(Img_ShopGoldBox, OBJ_CHR_ADDR(OBJCHR_SHOP_GOLDBOX))`. */
        public var decompressGoldBoxGfx: () -> Unit = {}

        /** `ApplyPalette(gUiFramePaletteA, 0x10 + OBJPAL_SHOP_GOLDBOX)`. */
        public var applyGoldBoxPalette: (palIndex: Int) -> Unit = {}

        /** `SetTextFont(0)` + `InitSystemTextFont()`. */
        public var resetSystemTextFont: () -> Unit = {}

        /** `InitText(&gText_GoldBox, 1)`. */
        public var initGoldBoxTextHandle: () -> Unit = {}

        /** `PutSpecialChar(tmIndex, TEXT_COLOR_SYSTEM_GOLD, TEXT_SPECIAL_G)`. */
        public var putGoldGlyph: (tmIndex: Int, color: Int, specialChar: Int) -> Unit = { _, _, _ -> }

        /** `PutNumber(tmIndex, color, value)`. */
        public var putNumber: (tmIndex: Int, color: Int, value: Int) -> Unit = { _, _, _ -> }

        /** `BG_EnableSyncByMask(BG0_SYNC_BIT)`. */
        public var enableBg0Sync: () -> Unit = {}

        /** `CallARM_PushToSecondaryOAM(x, y, Sprite_ShopGoldBox, oam2)`. */
        public var pushGoldBoxOam: (x: Int, y: Int, oam2: Int) -> Unit = { _, _, _ -> }
    }

    /** Replaceable hooks for subsystems outside this file. */
    public val hooks: Hooks = Hooks()

    /**
     * Ported from src/bmshop.c: StartUiGoldBox
     */
    public fun startUiGoldBox(bg0Tilemap: ShortArray): ProcState {
        hooks.decompressGoldBoxGfx()
        val proc = ProcState().apply {
            goldboxX = GOLDBOX_X
            goldboxY = GOLDBOX_Y
            goldboxOam2 = (OBJPAL_SHOP_GOLDBOX shl 12) + OBJCHR_SHOP_GOLDBOX
        }
        hooks.applyGoldBoxPalette(0x10 + OBJPAL_SHOP_GOLDBOX)
        initGoldBoxText(TM_ROW_6 + 28)
        displayGoldBoxText(bg0Tilemap, TM_ROW_6 + 27)
        return proc
    }

    /**
     * Ported from src/bmshop.c: InitGoldBoxText
     */
    public fun initGoldBoxText(tmIndex: Int) {
        hooks.resetSystemTextFont()
        hooks.initGoldBoxTextHandle()
        hooks.putGoldGlyph(tmIndex, TEXT_COLOR_SYSTEM_GOLD, TEXT_SPECIAL_G)
    }

    /**
     * Ported from src/bmshop.c: ClearGoldBoxTextTm2Line
     *
     * Clears [cols] two-row tilemap entries walking leftward from [tmIndex].
     */
    public fun clearGoldBoxTextTm2Line(bg0Tilemap: ShortArray, tmIndex: Int, cols: Int) {
        var idx = tmIndex
        var rem = cols
        while (rem > 0) {
            bg0Tilemap[idx] = 0
            bg0Tilemap[idx + 0x20] = 0
            idx--
            rem--
        }
    }

    /**
     * Ported from src/bmshop.c: DisplayGoldBoxText
     */
    public fun displayGoldBoxText(bg0Tilemap: ShortArray, tmIndex: Int) {
        hooks.resetSystemTextFont()
        clearGoldBoxTextTm2Line(bg0Tilemap, tmIndex, CLEAR_COLS)
        hooks.putNumber(tmIndex, TEXT_COLOR_SYSTEM_BLUE, playSt.partyGoldAmount)
        hooks.enableBg0Sync()
    }

    /**
     * Ported from src/bmshop.c: GoldBox_OnLoop
     */
    public fun goldBoxOnLoop(proc: ProcState) {
        hooks.pushGoldBoxOam(proc.goldboxX, proc.goldboxY, proc.goldboxOam2)
    }

    /** Constants for `GoldBox`. */
    public companion object {
        /** Default screen X (`0xAC`). */
        public const val GOLDBOX_X: Int = 0xAC

        /** Default screen Y (`0x2D`). */
        public const val GOLDBOX_Y: Int = 0x2D

        /** `OBJPAL_SHOP_GOLDBOX` (object palette 4). */
        public const val OBJPAL_SHOP_GOLDBOX: Int = 4

        /** `OBJCHR_SHOP_GOLDBOX` (`0x4C00 / 0x20 = 0x260`). */
        public const val OBJCHR_SHOP_GOLDBOX: Int = 0x4C00 / 0x20

        /** `TEXT_COLOR_SYSTEM_BLUE`. */
        public const val TEXT_COLOR_SYSTEM_BLUE: Int = 2

        /** `TEXT_COLOR_SYSTEM_GOLD`. */
        public const val TEXT_COLOR_SYSTEM_GOLD: Int = 3

        /** `TEXT_SPECIAL_G`. */
        public const val TEXT_SPECIAL_G: Int = 0x1E

        /** `SHOP_TEXT_LINES + 1` (5 + 1 = 6 columns cleared). */
        public const val CLEAR_COLS: Int = 6

        private const val TM_ROW_6: Int = 6 * 0x20
    }
}
