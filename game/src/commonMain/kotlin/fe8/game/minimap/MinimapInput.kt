package fe8.game.minimap

import fe8.game.bm.BmMap
import fe8.game.bm.BmSt
import gbafe.input.KeyStatus
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.render.BgHardware
import gbafe.render.SpriteObject

/**
 * Minimap input, camera scrolling, display positioning, viewport corners, and close cursor update
 * (`IS-9d`, `src/minimap.c`).
 *
 * Ports `Minimap_PutViewport`, `Minimap_AdjustDisplay`, `Minimap_HandleMoveInput`,
 * `Minimap_AdjustCursorOnClose`, and `Minimap_Main`.
 */
public class MinimapInput(
    private val engine: ProcEngine,
    private val hardware: BgHardware,
    private val map: BmMap,
    private val bmSt: BmSt,
    private val keys: KeyStatus,
    private val state: MinimapState,
    /** Callbacks into palette flash (`IS-9e`), cursor camera update, and OAM submission. */
    public val hooks: Hooks = Hooks(),
) {
    /** External hooks used by [MinimapInput]. */
    public class Hooks {
        /** `Minimap_ApplyFlashPalette()` (`IS-9e`). */
        public var applyFlashPalette: () -> Unit = {}

        /** `Minimap_ApplyViewportFlashColor()` (`IS-9e`). */
        public var applyViewportFlashColor: () -> Unit = {}

        /** `SetCursorMapPosition(x, y)` called on close when the camera moved. */
        public var setCursorMapPosition: (x: Int, y: Int) -> Unit = { _, _ -> }

        /** `CallARM_PushToSecondaryOAM(x, y, viewportSprite, 0)`. */
        public var pushViewportOam: (x: Int, y: Int, sprite: SpriteObject) -> Unit = { _, _, _ -> }
    }

    /**
     * Pushes the 4 corner 8x8 viewport bracket sprites to secondary OAM.
     *
     * Ported from src/minimap.c: Minimap_PutViewport
     */
    public fun putViewport(@Suppress("UNUSED_PARAMETER") proc: Proc) {
        val xScreen = state.xScreen + bmSt.cameraX / 4
        val yScreen = state.yScreen + bmSt.cameraY / 4
        hooks.pushViewportOam(xScreen, yScreen, VIEWPORT_SPRITE)
    }

    /**
     * Centers the minimap on BG0/BG1 (or scrolls vertically for maps taller than `144` px scaled).
     *
     * Ported from src/minimap.c: Minimap_AdjustDisplay
     */
    public fun adjustDisplay(@Suppress("UNUSED_PARAMETER") proc: Proc) {
        val x = (DISPLAY_WIDTH - map.sizeX * 4) shr 1
        var y = (DISPLAY_HEIGHT - map.sizeY * 4) shr 1
        if (map.sizeY * 4 > DISPLAY_HEIGHT - 16) {
            val span = map.sizeY * 4 - DISPLAY_HEIGHT + 16
            y = if (bmSt.cameraMaxY != 0) {
                ((bmSt.cameraY shl 16) / bmSt.cameraMaxY) * span / 0x10000
            } else {
                0
            }
            y = 8 - y
        }
        state.xScreen = x
        state.yScreen = y
        hardware.lcd.bgHofs[0] = -x
        hardware.lcd.bgVofs[0] = -y
        hardware.lcd.bgHofs[1] = -x
        hardware.lcd.bgVofs[1] = -y
    }

    /**
     * Moves `gBmSt.camera` in 8-pixel steps from held D-pad keys, clamped to `[0, cameraMax]`.
     *
     * Ported from src/minimap.c: Minimap_HandleMoveInput
     */
    public fun handleMoveInput(@Suppress("UNUSED_PARAMETER") proc: Proc) {
        var x = bmSt.cameraX
        var y = bmSt.cameraY
        if ((x % 16) == 0 && (y % 16) == 0) {
            state.xCameraSpeed = 0
            state.yCameraSpeed = 0
            val held = keys.heldKeys
            if ((held and DPAD_LEFT) != 0) {
                state.xCameraSpeed = -8
                state.cameraMoved = 1
            }
            if ((held and DPAD_RIGHT) != 0) {
                state.xCameraSpeed = 8
                state.cameraMoved = 1
            }
            if ((held and DPAD_UP) != 0) {
                state.yCameraSpeed = -8
                state.cameraMoved = 1
            }
            if ((held and DPAD_DOWN) != 0) {
                state.yCameraSpeed = 8
                state.cameraMoved = 1
            }
        }
        x = (x + state.xCameraSpeed).coerceIn(0, bmSt.cameraMaxX.coerceAtLeast(0))
        y = (y + state.yCameraSpeed).coerceIn(0, bmSt.cameraMaxY.coerceAtLeast(0))
        bmSt.cameraX = x
        bmSt.cameraY = y
    }

    /**
     * Moves the map cursor to the camera center if the user scrolled, and clears HBlank.
     *
     * Ported from src/minimap.c: Minimap_AdjustCursorOnClose
     */
    public fun adjustCursorOnClose(@Suppress("UNUSED_PARAMETER") proc: Proc) {
        if (state.cameraMoved != 0) {
            val cx = bmSt.cameraX / 16 + 7
            val cy = bmSt.cameraY / 16 + 5
            hooks.setCursorMapPosition(cx, cy)
        }
        hardware.hblank.setPrimary(null)
    }

    /**
     * Per-frame idle loop: updates flashes, display, viewport, D-pad scroll, L/R transparency
     * blend, and B/START exit.
     *
     * Ported from src/minimap.c: Minimap_Main
     */
    public fun main(proc: Proc) {
        hooks.applyFlashPalette()
        hooks.applyViewportFlashColor()
        adjustDisplay(proc)
        putViewport(proc)
        handleMoveInput(proc)

        val lcd = hardware.lcd
        if ((keys.heldKeys and (R_BUTTON or L_BUTTON)) != 0) {
            lcd.setBlendTargetA(0, 1, 0, 0, 0)
            lcd.setBlendTargetB(0, 0, 1, 1, 1)
            lcd.setBlendConfig(1, 8, 8, 0)
        } else {
            lcd.setBlendTargetA(0, 0, 1, 1, 0)
            lcd.setBlendTargetB(1, 1, 1, 1, 1)
            lcd.setBlendConfig(3, 16, 0, 4)
        }

        if ((bmSt.cameraX and 0xF) == 0 &&
            (bmSt.cameraY and 0xF) == 0 &&
            (keys.newKeys and (B_BUTTON or KeyStatus.START_BUTTON)) != 0
        ) {
            engine.breakProc(proc)
        }
    }

    /** Constants and viewport corner OAM composition data (`src/minimap.c`). */
    public companion object {
        private const val DISPLAY_WIDTH = 240
        private const val DISPLAY_HEIGHT = 160
        /** GBA `B_BUTTON` bit mask. */
        public const val B_BUTTON: Int = 1 shl 1

        /** GBA `DPAD_RIGHT` bit mask. */
        public const val DPAD_RIGHT: Int = 1 shl 4

        /** GBA `DPAD_LEFT` bit mask. */
        public const val DPAD_LEFT: Int = 1 shl 5

        /** GBA `DPAD_UP` bit mask. */
        public const val DPAD_UP: Int = 1 shl 6

        /** GBA `DPAD_DOWN` bit mask. */
        public const val DPAD_DOWN: Int = 1 shl 7

        /** GBA `R_BUTTON` bit mask. */
        public const val R_BUTTON: Int = 1 shl 8

        /** GBA `L_BUTTON` bit mask. */
        public const val L_BUTTON: Int = 1 shl 9

        /** 4-entry 8x8 corner bracket sprite (`OAM2_CHR(0x28)`). */
        public val VIEWPORT_SPRITE: SpriteObject = SpriteObject(
            0x08A1FFD0,
            shortArrayOf(
                4,
                0x00FF, 0x01FF, 0x0028,
                0x00FF, 0x1035, 0x0028,
                0x0021, 0x21FF, 0x0028,
                0x0021, 0x3035, 0x0028,
            ),
        )
    }
}
