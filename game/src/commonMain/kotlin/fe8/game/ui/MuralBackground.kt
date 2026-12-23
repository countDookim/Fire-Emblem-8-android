package fe8.game.ui

import fe8.game.RomView
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.call
import gbafe.proc.ProcScripts.end
import gbafe.proc.ProcScripts.repeat
import gbafe.render.BgHardware

/**
 * Per-proc state of `ProcScr_SlidingWallBg` (`struct MuralBackgroundProc`,
 * `src/mural_background.c`).
 */
public class MuralBackgroundState {
    /** `offset` (+0x4C, s16): quarter-pixel horizontal scroll counter for BG3. */
    public var offset: Int = 0
}

/**
 * Scrolling mural background (`src/mural_background.c`) used by info screens such as the unit
 * list and chapter status screens.
 *
 * Loads `Img_CommGameBgScreen` into BG3 character data, writes 2 palette banks from
 * `Pal_CommGameBgScreenInShop`, populates the visible 32x20 portion (`0x280` entries) of
 * `gBG3TilemapBuffer` with sequential tile indices, and starts `ProcScr_SlidingWallBg` to
 * advance `BG3HOFS` by 1 pixel every 4 frames.
 */
public class MuralBackground(
    private val engine: ProcEngine,
    private val rom: RomView,
    private val hardware: BgHardware,
) {
    /**
     * Proc script for the scrolling mural background (`ProcScr_SlidingWallBg` at `0x08A006E4`).
     *
     * Transcribed from src/mural_background.c: ProcScr_SlidingWallBg (not verified: script
     * command order is verified via StartMuralBackground and BackgroundSlide_Init/Loop against the
     * procs watch in UnitListSharedHelpersDifferentialTest, and data tables are not in
     * decomp_functions.tsv)
     */
    public val script: ProcScript = ProcScript(
        "ProcScr_SlidingWallBg",
        listOf(
            call(ProcFunc { backgroundSlideInit(it) }),
            repeat(ProcFunc { backgroundSlideLoop(it) }),
            end(),
        ),
        newState = { MuralBackgroundState() },
    )

    /**
     * Resets the mural horizontal scroll counter (`offset = 0`) on [proc].
     *
     * Ported from src/mural_background.c: BackgroundSlide_Init
     */
    public fun backgroundSlideInit(proc: Proc) {
        (proc.state as MuralBackgroundState).offset = 0
    }

    /**
     * Advances the quarter-pixel scroll counter on [proc] and sets BG3 horizontal scroll to
     * `offset / 4` (`BG_SetPosition(3, offset / 4, 0)` and `REG_BG3HOFS = offset / 4`).
     *
     * Ported from src/mural_background.c: BackgroundSlide_Loop
     */
    public fun backgroundSlideLoop(proc: Proc) {
        val state = proc.state as MuralBackgroundState
        state.offset = (state.offset + 1).toShort().toInt()
        hardware.lcd.setBgPosition(BG_3, state.offset / 4, 0)
    }

    /**
     * Loads `Img_CommGameBgScreen` into BG3 VRAM at [vramOffset] (or `GetBackgroundTileDataOffset(3)`
     * when `0`), loads 2 palette banks from `Pal_CommGameBgScreenInShop` starting at [pal] (or
     * bank `0xE` when `< 0`), fills the first `0x280` entries of `gBG3TilemapBuffer`, and starts
     * `ProcScr_SlidingWallBg` on `PROC_TREE_VSYNC` (`parent == null`) or as a child of [parent].
     *
     * Ported from src/mural_background.c: StartMuralBackground
     */
    public fun startMuralBackground(
        parent: Proc? = null,
        vramOffset: Int = 0,
        pal: Int = -1,
    ): Proc {
        val bg3TileBase = hardware.tileDataOffset(BG_3)
        val dstOffset = if (vramOffset == 0) bg3TileBase else vramOffset
        val palBank = if (pal < 0) DEFAULT_PAL_BANK else pal

        val palCount = MURAL_PAL_COUNT * COLORS_PER_BANK
        val dstPalStart = palBank * COLORS_PER_BANK
        for (i in 0 until palCount) {
            hardware.palette[dstPalStart + i] = rom.u16(PAL_COMM_GAME_BG_IN_SHOP + 2 * i).toShort()
        }
        hardware.enablePaletteSync()

        rom.decompressInto(IMG_COMM_GAME_BG_SCREEN, hardware.vram, dstOffset)

        val tileRef = (((dstOffset - bg3TileBase) / CHR_SIZE) and TILE_MASK) +
            ((palBank and PAL_BANK_MASK) shl 12)
        val tm = hardware.mapBuffer(BG_3)
        for (i in 0 until TILEMAP_ENTRY_COUNT) {
            tm[i] = (i + tileRef).toShort()
        }

        return if (parent != null) {
            engine.start(script, parent)
        } else {
            engine.start(script, PROC_TREE_VSYNC)
        }
    }

    /**
     * Loads `Img_CommGameBgScreen` into BG3 VRAM at [vramOffset] (or `GetBackgroundTileDataOffset(3)`
     * when `0`), loads 2 palette banks starting at `Pal_CommGameBgScreenInShop + palOffset * 0x10`
     * into BG palettes `0xE..0xF`, fills rows `0 until a` with pal `0xE`, `a until a + b` with
     * pal `0xF`, and `(a + b) until 20` with pal `0xE` in `gBG3TilemapBuffer`, and starts
     * `ProcScr_SlidingWallBg`.
     *
     * Partially ported from src/mural_background.c: StartMuralBackgroundExt (the third loop for
     * `(a + b) < 20` is unexercised in `ram_trace_prologue_options`).
     */
    public fun startMuralBackgroundExt(
        parent: Proc? = null,
        a: Int,
        b: Int,
        palOffset: Int,
        vramOffset: Int = 0,
    ): Proc {
        val bg3TileBase = hardware.tileDataOffset(BG_3)
        val dstOffset = if (vramOffset == 0) bg3TileBase else vramOffset

        val palCount = MURAL_PAL_COUNT * COLORS_PER_BANK
        val dstPalStart = DEFAULT_PAL_BANK * COLORS_PER_BANK
        val srcPalStart = PAL_COMM_GAME_BG_IN_SHOP + palOffset * 0x10 * 2
        for (i in 0 until palCount) {
            hardware.palette[dstPalStart + i] = rom.u16(srcPalStart + 2 * i).toShort()
        }
        hardware.enablePaletteSync()

        rom.decompressInto(IMG_COMM_GAME_BG_SCREEN, hardware.vram, dstOffset)

        val baseChr = ((dstOffset - bg3TileBase) / CHR_SIZE) and TILE_MASK
        val tm = hardware.mapBuffer(BG_3)
        var i = 0
        val tilerefE = baseChr + (DEFAULT_PAL_BANK shl 12)
        while (i < a * 0x20) {
            tm[i] = (i + tilerefE).toShort()
            i++
        }
        val tilerefF = baseChr + ((DEFAULT_PAL_BANK + 1) shl 12)
        while (i < (a + b) * 0x20) {
            tm[i] = (i + tilerefF).toShort()
            i++
        }
        while (i < TILEMAP_ENTRY_COUNT) {
            tm[i] = (i + tilerefE).toShort()
            i++
        }

        return if (parent != null) {
            engine.start(script, parent)
        } else {
            engine.start(script, PROC_TREE_VSYNC)
        }
    }

    /**
     * Ends every active `ProcScr_SlidingWallBg` proc (`Proc_EndEach(ProcScr_SlidingWallBg)`).
     *
     * Ported from src/mural_background.c: EndMuralBackground
     */
    public fun endMuralBackground() {
        engine.endEach(script)
    }

    /** ROM addresses and hardware constants for `MuralBackground`. */
    public companion object {
        /** ROM address of `Img_CommGameBgScreen`. */
        public const val IMG_COMM_GAME_BG_SCREEN: Int = 0x08B12DB4

        /** ROM address of `Pal_CommGameBgScreenInShop`. */
        public const val PAL_COMM_GAME_BG_IN_SHOP: Int = 0x08B1754C

        private const val BG_3 = 3
        private const val PROC_TREE_VSYNC = 0
        private const val DEFAULT_PAL_BANK = 0xE
        private const val MURAL_PAL_COUNT = 2
        private const val COLORS_PER_BANK = 16
        private const val CHR_SIZE = 0x20
        private const val TILE_MASK = 0xFFF
        private const val PAL_BANK_MASK = 0xF
        private const val TILEMAP_ENTRY_COUNT = 0x280
    }
}
