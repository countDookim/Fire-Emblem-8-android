package fe8.game.statscreen

import fe8.game.RomView
import fe8.game.scene.PortraitData
import gbafe.proc.Proc
import gbafe.render.BgHardware
import gbafe.render.BgTilemap

/**
 * 80x72 BG portrait and class-card renderer (`src/face.c`): [shouldFaceBeRaised],
 * [putFace80x72Standard], [putFace80x72Raised], [putFace80x72Core], and [putFace80x72].
 *
 * Pre-allocates [standardTsaBuf] and [raisedTsaBuf] once so per-frame portrait draws perform
 * zero heap allocations.
 */
public class StatScreenFace(
    private val rom: RomView,
    /** Callback invoked by [putFace80x72] to end any active `gProcScr_08591204` face-blink proc. */
    public var endFaceBlinkProc: () -> Unit = {},
) {
    /** Pre-allocated buffer for `gUnknown_085A0838` (raw 10x9 standard portrait TSA, 0xB8 bytes). */
    private val standardTsaBuf = ByteArray(TSA_BYTES)
    private var standardTsaLoaded = false

    /** Pre-allocated buffer for `gUnknown_085A08F0` (raw 10x9 raised portrait TSA, 0xB8 bytes). */
    private val raisedTsaBuf = ByteArray(TSA_BYTES)
    private var raisedTsaLoaded = false

    /**
     * Returns whether portrait [fid] uses the raised 80x72 layout (`FID_LUTE`, `FID_AMELIA`,
     * `FID_EWAN`, `FID_DOZLA`, `FID_MYRRH`).
     *
     * Partially ported from src/face.c: ShouldFaceBeRaised (verified: false return on Eirika and
     * Seth in IS-cap1; unverified: true return on FID_LUTE/FID_AMELIA/FID_EWAN/FID_DOZLA/FID_MYRRH)
     */
    public fun shouldFaceBeRaised(fid: Int): Boolean =
        when (fid) {
            FID_LUTE, FID_AMELIA, FID_EWAN, FID_DOZLA, FID_MYRRH -> true
            else -> false
        }

    /**
     * Applies the standard 80x72 portrait TSA (`gUnknown_085A0838`) to [tm] at [at] with
     * [tileref], then writes the 4x2 mouth tilemap entries at `([xMouth] - 1, [yMouth])`.
     *
     * Ported from src/face.c: PutFace80x72_Standard
     */
    public fun putFace80x72Standard(
        tm: ShortArray,
        at: Int,
        tileref: Int,
        xMouth: Int,
        yMouth: Int,
    ) {
        ensureStandardTsaLoaded()
        BgTilemap.applyTsa(tm, at, standardTsaBuf, 0, tileref and 0xFFFF)
        writeMouthTiles(tm, at, tileref, xMouth - 1, yMouth)
    }

    /**
     * Applies the raised 80x72 portrait TSA (`gUnknown_085A08F0`) to [tm] at [at] with [tileref],
     * then writes the 4x2 mouth tilemap entries at `([xMouth] - 1, [yMouth] - 1)`.
     *
     * Transcribed from src/face.c: PutFace80x72_Raised (not verified: no raised-face portrait in
     * IS-cap1)
     */
    public fun putFace80x72Raised(
        tm: ShortArray,
        at: Int,
        tileref: Int,
        xMouth: Int,
        yMouth: Int,
    ) {
        ensureRaisedTsaLoaded()
        BgTilemap.applyTsa(tm, at, raisedTsaBuf, 0, tileref and 0xFFFF)
        writeMouthTiles(tm, at, tileref, xMouth - 1, yMouth - 1)
    }

    /**
     * Loads portrait or class-card graphics and palette for [fid] into [hardware] VRAM at tile
     * [chr] and palette bank [pal], and writes the 10x9 tilemap entries into [tm] at [at].
     *
     * Partially ported from src/face.c: PutFace80x72_Core (verified: standard portrait on
     * Eirika/Seth and class card imgCard on Soldier 1 in IS-cap1; unverified: fid == 0 early
     * return and ShouldFaceBeRaised == true)
     */
    public fun putFace80x72Core(
        hardware: BgHardware,
        rom: RomView,
        statBarGfx: StatBarGfx,
        tm: ShortArray,
        at: Int,
        fid: Int,
        chr: Int,
        pal: Int,
    ) {
        if (fid == 0) return

        val infoAddr = PortraitData.of(fid)
        val img = rom.u32(infoAddr + OFF_IMG)
        val palAddr = rom.u32(infoAddr + OFF_PAL)
        val imgCard = rom.u32(infoAddr + OFF_IMG_CARD)
        val xMouth = rom.u8(infoAddr + OFF_X_MOUTH)
        val yMouth = rom.u8(infoAddr + OFF_Y_MOUTH)

        applyPalette(hardware, rom, palAddr, pal)

        val tileref = (pal shl 12) + (chr and 0x3FF)
        if (img != 0) {
            rom.decompressInto(img, hardware.vram, chr * TILE_SIZE_4BPP)
            applyPalette(hardware, rom, palAddr, pal)

            if (shouldFaceBeRaised(fid)) {
                putFace80x72Raised(tm, at, tileref, xMouth, yMouth)
            } else {
                putFace80x72Standard(tm, at, tileref, xMouth, yMouth)
            }

            for (i in 0 until CLEAR_CORNER_ROWS) {
                tm[at + i * TM_STRIDE + 0] = 0
                tm[at + i * TM_STRIDE + 9] = 0
            }
        } else {
            rom.decompressInto(imgCard, hardware.vram, chr * TILE_SIZE_4BPP)
            statBarGfx.putAppliedBitmap(tm, at, tileref, CARD_WIDTH_TILES, CARD_HEIGHT_TILES)
        }
    }

    /**
     * Ends any active `gProcScr_08591204` face-blink proc and draws the 80x72 portrait or class
     * card for [fid] via [putFace80x72Core].
     *
     * Ported from src/face.c: PutFace80x72
     */
    public fun putFace80x72(
        @Suppress("UNUSED_PARAMETER") proc: Proc,
        hardware: BgHardware,
        rom: RomView,
        statBarGfx: StatBarGfx,
        tm: ShortArray,
        at: Int,
        fid: Int,
        tileId: Int,
        palId: Int,
    ) {
        endFaceBlinkProc()
        putFace80x72Core(hardware, rom, statBarGfx, tm, at, fid, tileId, palId)
    }

    private fun ensureStandardTsaLoaded() {
        if (standardTsaLoaded) return
        for (i in 0 until TSA_BYTES) {
            standardTsaBuf[i] = rom.u8(TSA_FACE_80X72_STANDARD + i).toByte()
        }
        standardTsaLoaded = true
    }

    private fun ensureRaisedTsaLoaded() {
        if (raisedTsaLoaded) return
        for (i in 0 until TSA_BYTES) {
            raisedTsaBuf[i] = rom.u8(TSA_FACE_80X72_RAISED + i).toByte()
        }
        raisedTsaLoaded = true
    }

    private fun writeMouthTiles(tm: ShortArray, at: Int, tileref: Int, x: Int, y: Int) {
        val row0 = at + y * TM_STRIDE + x
        val row1 = row0 + TM_STRIDE
        for (col in 0 until MOUTH_WIDTH_TILES) {
            tm[row0 + col] = (tileref + MOUTH_TILE_OFFSET + col).toShort()
            tm[row1 + col] = (tileref + TM_STRIDE + MOUTH_TILE_OFFSET + col).toShort()
        }
    }

    private fun applyPalette(hardware: BgHardware, rom: RomView, palAddr: Int, bankId: Int) {
        val dstStart = bankId * PALETTE_COLORS
        for (i in 0 until PALETTE_COLORS) {
            hardware.palette[dstStart + i] = rom.u16(palAddr + 2 * i).toShort()
        }
        hardware.enablePaletteSync()
    }

    /** ROM addresses, portrait IDs, and struct/tilemap constants for 80x72 portrait rendering. */
    public companion object {
        /** ROM address of `gUnknown_085A0838` (uncompressed 10x9 standard portrait TSA). */
        public const val TSA_FACE_80X72_STANDARD: Int = 0x085A0838

        /** ROM address of `gUnknown_085A08F0` (uncompressed 10x9 raised portrait TSA). */
        public const val TSA_FACE_80X72_RAISED: Int = 0x085A08F0

        /** `FID_LUTE` (`include/constants/faces.h`). */
        public const val FID_LUTE: Int = 0x10

        /** `FID_AMELIA` (`include/constants/faces.h`). */
        public const val FID_AMELIA: Int = 0x19

        /** `FID_EWAN` (`include/constants/faces.h`). */
        public const val FID_EWAN: Int = 0x21

        /** `FID_DOZLA` (`include/constants/faces.h`). */
        public const val FID_DOZLA: Int = 0x23

        /** `FID_MYRRH` (`include/constants/faces.h`). */
        public const val FID_MYRRH: Int = 0x26

        private const val TSA_BYTES = 0xB8
        private const val TILE_SIZE_4BPP = 0x20
        private const val PALETTE_COLORS = 16
        private const val TM_STRIDE = 32
        private const val MOUTH_TILE_OFFSET = 0x1C
        private const val MOUTH_WIDTH_TILES = 4
        private const val CLEAR_CORNER_ROWS = 5
        private const val CARD_WIDTH_TILES = 10
        private const val CARD_HEIGHT_TILES = 9

        private const val OFF_IMG = 0x00
        private const val OFF_PAL = 0x08
        private const val OFF_IMG_CARD = 0x10
        private const val OFF_X_MOUTH = 0x14
        private const val OFF_Y_MOUTH = 0x15
    }
}
