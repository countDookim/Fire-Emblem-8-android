package fe8.ui

/**
 * Semantic sound cues emitted by modern UI screens and widgets.
 *
 * Audio backends map each cue to the vanilla FE8 song ID or a mod override without leaking raw
 * song numbers into screen logic.
 */
public enum class UiSound {
    /** Cursor moved up or down inside a list. */
    CURSOR_MOVE_VERTICAL,

    /** Cursor moved left or right between panels or tabs. */
    CURSOR_MOVE_HORIZONTAL,

    /** Confirm / select action accepted. */
    CONFIRM,

    /** Cancel / back action accepted. */
    CANCEL,

    /** Invalid or disallowed action buzz. */
    ERROR,

    /** Category or page tab switched. */
    SELECT_TAB,
}

/**
 * Sink receiving semantic [UiSound] cues from screens. Screens never depend on hardware audio
 * mixers directly.
 */
public fun interface UiAudioSink {
    /** Plays the given semantic UI [sound]. Must not allocate. */
    public fun play(sound: UiSound)

    /** Default silent sink for headless unit tests. */
    public companion object {
        /** No-op audio sink. */
        public val NoOp: UiAudioSink = UiAudioSink {}
    }
}

/**
 * Lightweight per-session context passed to [Screen] lifecycle, update, and render callbacks.
 */
public class UiContext(
    /** Current window color theme index (`0..3`, matching `windowColor` option). */
    public var windowColor: Int = 0,
    /** Audio sink receiving semantic UI sound cues. */
    public val audio: UiAudioSink = UiAudioSink.NoOp,
    /** Optional pre-loaded UI asset bundle (for font metrics / theme queries). */
    public val assets: UiAssets? = null,
) {
    /** Monotonic 59.73 Hz UI frame counter incremented once per [ScreenStack.update]. */
    public var clock: Int = 0
        internal set

    /** Convenience helper playing [sound] through [audio]. */
    public fun playSound(sound: UiSound) {
        audio.play(sound)
    }
}

/**
 * Result returned by [Screen.update] describing how [ScreenStack] should transition.
 *
 * [None] and [Pop] are pre-allocated singletons so steady-state frames allocate **0 B/frame**.
 */
public sealed interface ScreenTransition {
    /** Stay on the current screen. */
    public data object None : ScreenTransition

    /** Pop the current screen and resume the one beneath it (if any). */
    public data object Pop : ScreenTransition

    /** Suspend the current screen and push [screen] on top of the stack. */
    public class Push(
        /** Screen to enter on top of the stack. */
        public val screen: Screen,
    ) : ScreenTransition

    /** Exit the current screen and replace it with [screen]. */
    public class Replace(
        /** Screen replacing the top stack entry. */
        public val screen: Screen,
    ) : ScreenTransition

    /** Exit all active screens and set [screen] as the sole root screen. */
    public class ClearAndSet(
        /** New root screen. */
        public val screen: Screen,
    ) : ScreenTransition
}

/**
 * A semantic, self-contained game screen or overlay managed by [ScreenStack].
 *
 * Implementations hold pre-allocated widgets and domain references and never touch GBA `Proc`
 * scripts, `BgHardware`, or `OamBuffer`.
 */
public interface Screen {
    /**
     * When `true`, [ScreenStack.render] renders the screen immediately beneath this one first so
     * popups, confirmation dialogs, and help boxes float transparently over live content.
     */
    public val isOverlay: Boolean get() = false

    /** Called once when this screen enters the stack. */
    public fun onEnter(context: UiContext) {}

    /** Called once when this screen is permanently removed from the stack. */
    public fun onExit(context: UiContext) {}

    /** Called when another screen is pushed on top of this screen. */
    public fun onSuspend(context: UiContext) {}

    /** Called when the screen above this one is popped and this screen becomes active again. */
    public fun onResume(context: UiContext) {}

    /** Advances this screen by one 59.73 Hz logic tick using [input]. Must allocate 0 B in steady state. */
    public fun update(input: UiInput, context: UiContext): ScreenTransition

    /** Draws this screen using [renderer]. Must allocate 0 B in steady state. */
    public fun render(renderer: SceneRenderer, context: UiContext)
}

/**
 * Fixed-capacity stack of [Screen] instances managing lifecycle transitions, overlay rendering,
 * and steady-state zero-allocation updates.
 */
public class ScreenStack(
    /** Shared [UiContext] forwarded to every screen callback. */
    public val context: UiContext = UiContext(),
    /** Maximum number of simultaneously stacked screens. */
    public val maxDepth: Int = DEFAULT_MAX_DEPTH,
) {
    private val stack = arrayOfNulls<Screen>(maxDepth)
    private var count: Int = 0

    /** Number of active screens on the stack. */
    public val depth: Int get() = count

    /** True when no screen is currently mounted. */
    public val isEmpty: Boolean get() = count == 0

    /** The active top-most screen, or `null` when empty. */
    public val top: Screen? get() = if (count > 0) stack[count - 1] else null

    /** Pushes [screen] onto the stack, suspending the previous top screen if present. */
    public fun push(screen: Screen) {
        check(count < maxDepth) { "ScreenStack overflow (maxDepth=$maxDepth)" }
        if (count > 0) stack[count - 1]?.onSuspend(context)
        stack[count++] = screen
        screen.onEnter(context)
    }

    /** Pops the top screen and resumes the screen beneath it. Returns the removed screen, or `null`. */
    public fun pop(): Screen? {
        if (count == 0) return null
        val removed = stack[--count]
        stack[count] = null
        removed?.onExit(context)
        if (count > 0) {
            stack[count - 1]?.onResume(context)
        }
        return removed
    }

    /** Exits the current top screen and mounts [screen] in its place. */
    public fun replace(screen: Screen) {
        if (count == 0) {
            push(screen)
            return
        }
        val removed = stack[count - 1]
        stack[count - 1] = null
        removed?.onExit(context)
        stack[count - 1] = screen
        screen.onEnter(context)
    }

    /** Exits every screen on the stack from top to bottom. */
    public fun clear() {
        while (count > 0) {
            val removed = stack[--count]
            stack[count] = null
            removed?.onExit(context)
        }
    }

    /** Exits every active screen and mounts [screen] as the sole root screen. */
    public fun clearAndSet(screen: Screen) {
        clear()
        push(screen)
    }

    /**
     * Advances the active clock and updates the top-most screen, applying any returned
     * [ScreenTransition]. Allocates **0 B/frame** when returning [ScreenTransition.None].
     */
    public fun update(input: UiInput) {
        context.clock++
        val active = top ?: return
        when (val transition = active.update(input, context)) {
            ScreenTransition.None -> Unit
            ScreenTransition.Pop -> pop()
            is ScreenTransition.Push -> push(transition.screen)
            is ScreenTransition.Replace -> replace(transition.screen)
            is ScreenTransition.ClearAndSet -> clearAndSet(transition.screen)
        }
    }

    /**
     * Renders the visible slice of the stack from the deepest non-overlay screen up to [top]
     * inside a single [SceneRenderer.beginFrame] / [SceneRenderer.endFrame] pair.
     */
    public fun render(
        renderer: SceneRenderer,
        backdropArgb: Int = SceneRenderer.DEFAULT_BACKDROP_ARGB,
    ) {
        renderer.beginFrame(backdropArgb)
        if (count > 0) {
            var start = count - 1
            while (start > 0 && stack[start]?.isOverlay == true) {
                start--
            }
            for (i in start until count) {
                stack[i]?.render(renderer, context)
            }
        }
        renderer.endFrame()
    }

    /** Constants for [ScreenStack]. */
    public companion object {
        /** Default maximum number of stacked screens. */
        public const val DEFAULT_MAX_DEPTH: Int = 16
    }
}
