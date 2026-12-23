package fe8.game.minimap

import fe8.game.RomView
import gbafe.core.math.Interpolate
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.render.BgHardware
import gbafe.render.HBlankHandler

/**
 * Minimap rotating window open/close animation and HBlank scanline driver (`IS-9c`,
 * `src/bmlib.c` + `src/minimap.c`).
 *
 * Ports `sub_80131D0`, `sub_80131F0`, `InitMinimapWindowBuffers`, `Minimap_OnHBlank`,
 * `Minimap_InitOpenAnim`, `Minimap_OpenAnim`, `Minimap_InitCloseAnim`, and `Minimap_CloseAnim`.
 */
public class MinimapAnim(
    private val engine: ProcEngine,
    private val rom: RomView,
    private val hardware: BgHardware,
    private val state: MinimapState,
    /** Callback to play a sound effect (`PlaySoundEffect`). */
    public var playSoundEffect: (songId: Int) -> Unit = {},
) : HBlankHandler {
    private val quadX = IntArray(4)
    private val quadY = IntArray(4)

    private fun sin(angle: Int): Int =
        rom.u16(SIN_LOOKUP + 2 * (angle and 0xFF)).toShort().toInt()

    private fun cos(angle: Int): Int = sin(angle + 0x40)

    /**
     * Clears a `160`-scanline window bounds table to `(left = 240, right = -1)`.
     *
     * Ported from src/bmlib.c: sub_80131D0
     */
    public fun clearWindowBounds(buf: ShortArray) {
        var i = 0
        for (y in 0 until DISPLAY_HEIGHT) {
            buf[i++] = DISPLAY_WIDTH.toShort()
            buf[i++] = (-1).toShort()
        }
    }

    /**
     * Rasterizes one polygon edge into `[buf]` (`minX`, `maxX` per scanline).
     *
     * Ported from src/bmlib.c: sub_80131F0
     */
    public fun rasterizeEdge(buf: ShortArray, x1In: Int, y1In: Int, x2In: Int, y2In: Int) {
        var x1 = x1In
        var y1 = y1In
        var x2 = x2In
        var y2 = y2In
        if (y1 > y2) {
            val tx = x2
            x2 = x1
            x1 = tx
            val ty = y2
            y2 = y1
            y1 = ty
        }
        val dy = y2 - y1
        if (dy == 0) return

        val stepX = ((x2 - x1) shl 16) / dy
        var curX = x1 shl 16

        if (y2 > DISPLAY_HEIGHT) y2 = DISPLAY_HEIGHT
        if (y1 < 0) {
            curX += stepX * -y1
            y1 = 0
        }

        while (y1 < y2) {
            var px = curX shr 16
            if (px < 0) px = 0
            if (px > DISPLAY_WIDTH) px = DISPLAY_WIDTH

            val base = y1 * 2
            if (buf[base] > px) buf[base] = px.toShort()
            if (buf[base + 1] < px) buf[base + 1] = px.toShort()
            curX += stepX
            y1++
        }
    }

    /**
     * Swaps `gMinimapFrontWinBuf` and `gMinimapBackWinBuf`.
     *
     * Ported from src/minimap.c: InitMinimapWindowBuffers
     */
    public fun swapWindowBuffers() {
        val swap = state.frontWinBufIdx
        state.frontWinBufIdx = state.backWinBufIdx
        state.backWinBufIdx = swap
    }

    /**
     * HBlank handler updating `REG_WIN0H` per scanline from `gMinimapDisplayedWinBuf`.
     *
     * Ported from src/minimap.c: Minimap_OnHBlank
     */
    override fun onHBlank(vcount: Int, io: ByteArray) {
        var nextLine = (vcount and 0xFFFF) + 1
        if (nextLine == DISPLAY_HEIGHT) {
            return
        }
        if (nextLine > DISPLAY_HEIGHT) {
            state.displayedWinBufIdx = state.frontWinBufIdx
            nextLine = 0
        }
        val buf = state.winBuf[state.displayedWinBufIdx]
        val left = buf[nextLine * 2].toInt() and 0xFF
        val right = buf[nextLine * 2 + 1].toInt() and 0xFF
        io[REG_WIN0H_OFF] = right.toByte()
        io[REG_WIN0H_OFF + 1] = left.toByte()
    }

    /**
     * Configures WIN0/blend registers and installs [onHBlank] for the opening animation.
     *
     * Ported from src/minimap.c: Minimap_InitOpenAnim
     */
    public fun initOpenAnim(@Suppress("UNUSED_PARAMETER") proc: Proc) {
        state.frontWinBufIdx = 1
        state.backWinBufIdx = 0
        state.displayedWinBufIdx = 1

        val lcd = hardware.lcd
        lcd.setWinEnable(1, 0, 0)
        lcd.setWin0Layers(1, 1, 1, 1, 1)
        lcd.setWOutLayers(0, 0, 1, 1, 1)
        lcd.setWin0Box(DISPLAY_WIDTH, 0, 0, DISPLAY_HEIGHT)

        lcd.setBlendTargetA(0, 0, 1, 1, 0)
        lcd.setBlendTargetB(1, 1, 1, 1, 1)
        lcd.setBlendBackdropB(1)
        lcd.setBlendConfig(3, 16, 0, 0)

        lcd.setWincntBit(WIN0_ENABLE_BLEND_BIT, true)
        lcd.setWincntBit(WIN1_ENABLE_BLEND_BIT, true)
        lcd.setWincntBit(WOUT_ENABLE_BLEND_BIT, true)

        state.animClock = 0
        hardware.hblank.setPrimary(this)
    }

    /**
     * Steps the rotating WIN0 open animation (`animClock` `0..16`).
     *
     * Ported from src/minimap.c: Minimap_OpenAnim
     */
    public fun openAnim(proc: Proc) {
        hardware.lcd.setBlendConfig(3, 16, 0, state.animClock / 4)
        val scale = Interpolate.interpolate(
            Interpolate.RCUBIC,
            0,
            256,
            state.animClock,
            ANIM_DURATION,
        )
        val angle = scale / 4 - 64
        renderQuadWindow(scale, angle)
        state.animClock++
        if (state.animClock > ANIM_DURATION) {
            engine.breakProc(proc)
        }
    }

    /**
     * Plays close SFX and prepares WIN0/blend registers for the closing animation.
     *
     * Ported from src/minimap.c: Minimap_InitCloseAnim
     */
    public fun initCloseAnim(@Suppress("UNUSED_PARAMETER") proc: Proc) {
        playSoundEffect(MinimapScreen.SONG_MINIMAP_CLOSE)
        val lcd = hardware.lcd
        lcd.setBlendTargetA(0, 0, 1, 1, 0)
        lcd.setBlendTargetB(1, 1, 1, 1, 1)
        lcd.setBlendConfig(3, 16, 0, 4)

        state.frontWinBufIdx = 1
        state.backWinBufIdx = 0
        state.displayedWinBufIdx = 1
        state.animClock = 0
    }

    /**
     * Steps the rotating WIN0 close animation (`animClock` `0..16`).
     *
     * Ported from src/minimap.c: Minimap_CloseAnim
     */
    public fun closeAnim(proc: Proc) {
        hardware.lcd.setBlendConfig(3, 16, 0, 4 - (state.animClock / 4))
        val scale = Interpolate.interpolate(
            Interpolate.CUBIC,
            256,
            0,
            state.animClock,
            ANIM_DURATION,
        )
        val angle = 64 - (scale / 4)
        renderQuadWindow(scale, angle)
        state.animClock++
        if (state.animClock > ANIM_DURATION) {
            engine.breakProc(proc)
        }
    }

    private fun renderQuadWindow(scale: Int, angle: Int) {
        val rx = state.xRegionRadius
        val ry = state.yRegionRadius
        quadX[0] = -rx
        quadY[0] = -ry
        quadX[1] = rx
        quadY[1] = -ry
        quadX[2] = rx
        quadY[2] = ry
        quadX[3] = -rx
        quadY[3] = ry

        val c = cos(angle)
        val s = sin(angle)
        for (i in 0..3) {
            val a1 = c * quadX[i] - s * quadY[i]
            val a2 = s * quadX[i] + c * quadY[i]
            quadX[i] = ((a1 * scale) shr 20) + CENTER_X
            quadY[i] = ((a2 * scale) shr 20) + CENTER_Y
        }

        val back = state.winBuf[state.backWinBufIdx]
        clearWindowBounds(back)
        rasterizeEdge(back, quadX[0], quadY[0], quadX[1], quadY[1])
        rasterizeEdge(back, quadX[1], quadY[1], quadX[2], quadY[2])
        rasterizeEdge(back, quadX[2], quadY[2], quadX[3], quadY[3])
        rasterizeEdge(back, quadX[3], quadY[3], quadX[0], quadY[0])
        swapWindowBuffers()
    }

    /** Constants from `src/minimap.c` and `src/bmlib.c`. */
    public companion object {
        private const val DISPLAY_WIDTH = 240
        private const val DISPLAY_HEIGHT = 160
        private const val CENTER_X = 120
        private const val CENTER_Y = 80
        private const val ANIM_DURATION = 16
        private const val REG_WIN0H_OFF = 0x40
        private const val SIN_LOOKUP = 0x080D751C
        private const val WIN0_ENABLE_BLEND_BIT = 5
        private const val WIN1_ENABLE_BLEND_BIT = 13
        private const val WOUT_ENABLE_BLEND_BIT = 21
    }
}
