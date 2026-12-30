package gba.input

/**
 * Decides whether the on-screen touch buttons should be shown or hidden as hardware gamepads
 * connect, disconnect, or send input, and as the player touches the screen.
 *
 * Platform-free so the transitions are testable on the JVM. The Android shell feeds gamepad
 * connection state, active hardware input events, and touch gestures here, and reads [visible]
 * to decide whether to draw the overlay.
 *
 * @param gamepadConnected Whether at least one physical gamepad is connected at startup.
 */
public class TouchOverlayVisibility(gamepadConnected: Boolean = false) {
    /** Whether the on-screen buttons should currently be drawn and accept button presses. */
    public var visible: Boolean = !gamepadConnected
        private set

    /**
     * True while a touch gesture that woke the overlay is still held down, so the wake-up tap
     * does not accidentally press a button underneath until the finger lifts.
     */
    private var wakingGesture: Boolean = false

    /**
     * A physical gamepad was connected or disconnected; [connected] is whether at least one
     * gamepad is now present. Connecting hides the overlay; disconnecting the last one shows it.
     *
     * @return `true` if [visible] changed.
     */
    public fun onGamepadPresenceChanged(connected: Boolean): Boolean {
        val next = !connected
        if (visible == next) return false
        visible = next
        wakingGesture = false
        return true
    }

    /**
     * Active hardware input (a mapped button press or an off-centre stick/hat move) arrived.
     * Hides the overlay so on-screen controls stay out of the way while using a controller or
     * keyboard.
     *
     * @return `true` if [visible] changed (from visible to hidden).
     */
    public fun onHardwareInput(): Boolean {
        if (!visible) return false
        visible = false
        wakingGesture = false
        return true
    }

    /**
     * The first finger touched the screen (`ACTION_DOWN`). If the overlay was hidden, reveals it
     * and suppresses button input for this gesture so the wake-up tap does not press a GBA button.
     *
     * @return `true` if touch input for this press should be forwarded to [TouchButtons], or
     *   `false` if this press only revealed the overlay.
     */
    public fun onTouchDown(): Boolean {
        if (!visible) {
            visible = true
            wakingGesture = true
            return false
        }
        wakingGesture = false
        return true
    }

    /**
     * Whether an ongoing touch gesture (moves and secondary pointers) should be forwarded to
     * [TouchButtons]. Returns `false` while hidden or during a wake-up tap.
     */
    public fun shouldForwardTouch(): Boolean = visible && !wakingGesture

    /**
     * The touch gesture ended (`ACTION_UP` of the last finger or `ACTION_CANCEL`), ending any
     * wake-up suppression so the next touch presses buttons normally.
     */
    public fun onTouchEnd() {
        wakingGesture = false
    }
}

