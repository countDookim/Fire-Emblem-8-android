package fe8.game.bm

import fe8.game.RomView
import gbafe.render.BgHardware

/**
 * The experience bar of the full-screen battle screen: a panel on BG1 that a window opens over
 * the HP bars, filling from the unit's old experience to the new one and closing again. The
 * gauge's sprites move behind it while it is up.
 *
 * [EkrBattleRound] keeps the timing; this class draws. Like the HP digits, a new value reaches
 * video memory in the VBlank after the frame that made it ([syncTiles]).
 *
 * Spec: `src/banim-ekrbattle.c` (`ekrBattleExecExpGain` to `ekrBattleLvupHanlder`).
 *
 * @param setGaugePriority `EkrGauge_Setup44`.
 */
internal class BattleExpBar(
    private val rom: RomView,
    private val hw: BgHardware,
    private val setGaugePriority: (Int) -> Unit,
) {
    private val barfx = ShortArray(BAR_TILES)

    /** The bar and digit tiles waiting for their VBlank (`RegisterDataMove`). */
    private val tiles = ByteArray((BAR_TILES + 2) * TILE_BYTES)
    private var staged = false

    /**
     * Loads the panel showing [exp], behind a window that is still shut, and puts BG1 in front.
     */
    fun show(exp: Int) {
        hw.lcd.setBgPosition(1, 0, 0)
        hw.lcd.setWinEnable(1, 0, 0)
        hw.lcd.setWin0Box(0, CLOSED_Y, SCREEN_WIDTH, CLOSED_Y)
        hw.lcd.setWin0Layers(1, 1, 1, 1, 1)
        hw.lcd.setWOutLayers(1, 0, 1, 1, 1)
        hw.lcd.setWincntBit(WIN0_BLEND_BIT, false)
        hw.lcd.setWincntBit(WOUT_BLEND_BIT, false)

        for (i in 0 until FRAME_BYTES) hw.vram[FRAME_VRAM + i] = rom.u8(IMG_EXP_BAR + i).toByte()
        val map = hw.mapBuffer(1)
        for (row in 0 until PANEL_HEIGHT) {
            for (column in 0 until PANEL_WIDTH) {
                val entry = rom.u16(TSA_EXP_BAR + (row * PANEL_WIDTH + column) * 2)
                map[PANEL_AT + row * 32 + column] =
                    (entry + (PANEL_PAL shl 12) + PANEL_CHR).toShort()
            }
        }
        for (i in 0 until 16) {
            hw.palette[PANEL_PAL * 16 + i] = rom.u16(PAL_EXP_BAR + i * 2).toShort()
        }
        hw.enableBgSyncByMask(1 shl 1)
        hw.enablePaletteSync()
        setPriorities(bg0 = 1, bg1 = 0)
        setGaugePriority(1)
        setValue(exp)
    }

    /** Stages the bar and the two digits of [exp]; 100 and up wraps round. */
    fun setValue(exp: Int) {
        val value = exp % 100
        EfxUtils.ekrModifyBarfx(barfx, 0, value)
        for (i in 0 until BAR_TILES) copyTile(IMG_EXP_BAR_CHANGE, barfx[i].toInt(), i)
        val tens = value / 10
        copyTile(IMG_BAR_DIGITS, if (tens == 0) BLANK_DIGIT else tens, BAR_TILES)
        copyTile(IMG_BAR_DIGITS, value % 10, BAR_TILES + 1)
        staged = true
    }

    /** The VBlank copy of the value staged since the last one. */
    fun syncTiles() {
        if (!staged) return
        tiles.copyInto(hw.vram, BAR_VRAM)
        staged = false
    }

    /** Takes the panel off BG1 once the window has closed, and puts the gauge back in front. */
    fun hide() {
        hw.fill(hw.mapBuffer(1), 0)
        hw.enableBgSyncByMask(1 shl 1)
        setGaugePriority(0)
        setPriorities(bg0 = 0, bg1 = 1)
    }

    private fun setPriorities(bg0: Int, bg1: Int) {
        hw.lcd.bgCnt[0] = (hw.lcd.bgCnt[0] and 3.inv()) or bg0
        hw.lcd.bgCnt[1] = (hw.lcd.bgCnt[1] and 3.inv()) or bg1
    }

    private fun copyTile(sheet: Int, tile: Int, to: Int) {
        val from = sheet + tile * TILE_BYTES
        for (i in 0 until TILE_BYTES) tiles[to * TILE_BYTES + i] = rom.u8(from + i).toByte()
    }

    private companion object {
        const val TILE_BYTES = 0x20
        const val SCREEN_WIDTH = 240

        /** The middle of the window, where it opens and shuts. */
        const val CLOSED_Y = 0x94

        const val WIN0_BLEND_BIT = 5
        const val WOUT_BLEND_BIT = 21

        /** BG tile 0x100 holds the frame, tile 0x10D the 13 bar tiles and the two digits. */
        const val FRAME_VRAM = 0x2000
        const val FRAME_BYTES = 0x300
        const val BAR_VRAM = 0x21A0
        const val BAR_TILES = 13
        const val BLANK_DIGIT = 10

        /** The 18x3 panel at column 6, row 17. */
        const val PANEL_AT = 17 * 32 + 6
        const val PANEL_WIDTH = 18
        const val PANEL_HEIGHT = 3
        const val PANEL_PAL = 1
        const val PANEL_CHR = 0x100

        const val IMG_EXP_BAR = 0x08802D44
        const val IMG_EXP_BAR_CHANGE = 0x088030C4
        const val IMG_BAR_DIGITS = 0x088033C4
        const val TSA_EXP_BAR = 0x08803524
        const val PAL_EXP_BAR = 0x08803590
    }
}
