package gba.input

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TouchOverlayVisibilityTest {
    @Test
    fun `starts hidden when a gamepad is already connected and visible otherwise`() {
        assertFalse(TouchOverlayVisibility(gamepadConnected = true).visible)
        assertTrue(TouchOverlayVisibility(gamepadConnected = false).visible)
    }

    @Test
    fun `connecting a gamepad hides overlay and disconnecting the last one shows it`() {
        val state = TouchOverlayVisibility(gamepadConnected = false)
        assertTrue(state.onGamepadPresenceChanged(connected = true))
        assertFalse(state.visible)
        assertFalse(state.onGamepadPresenceChanged(connected = true))

        assertTrue(state.onGamepadPresenceChanged(connected = false))
        assertTrue(state.visible)
        assertFalse(state.onGamepadPresenceChanged(connected = false))
    }

    @Test
    fun `tapping while hidden reveals overlay without forwarding that gesture`() {
        val state = TouchOverlayVisibility(gamepadConnected = true)
        assertFalse(state.onTouchDown())
        assertTrue(state.visible)
        assertFalse(state.shouldForwardTouch())

        state.onTouchEnd()
        assertTrue(state.onTouchDown())
        assertTrue(state.shouldForwardTouch())
    }

    @Test
    fun `hardware input hides overlay again even after touch revealed it`() {
        val state = TouchOverlayVisibility(gamepadConnected = true)
        assertFalse(state.onTouchDown())
        state.onTouchEnd()
        assertTrue(state.visible)

        assertTrue(state.onHardwareInput())
        assertFalse(state.visible)
        assertFalse(state.shouldForwardTouch())
        assertFalse(state.onHardwareInput())
    }
}

