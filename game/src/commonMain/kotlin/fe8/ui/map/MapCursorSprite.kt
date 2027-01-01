package fe8.ui.map

import fe8.data.CursorPicture
import fe8.data.MapCursorArt
import fe8.domain.map.MapCamera

/** Why the map cursor is on screen, which decides how it looks. */
public enum class CursorStyle {
    /** Pulsing around a tile: looking around, or choosing where a unit walks. */
    BROWSE,

    /** Wide and still, around a unit that comes to life under it. */
    OVER_UNIT,

    /** The target selection's cursor, easing from one position to the next. */
    TARGET,

    /** The target selection's cursor held still. */
    TARGET_HELD,
}

/** Shows the map cursor for the current frame. */
public fun interface MapCursorView {
    /**
     * Shows the cursor framing the tile at map pixel ([x], [y]). It has to be shown again every
     * frame it should stay on screen.
     */
    public fun show(x: Int, y: Int, style: CursorStyle)
}

/** The colour set a cursor picture is drawn in. */
public enum class CursorTint {
    /** The player's own cursor. */
    NORMAL,

    /** The cursor that picks a target. */
    TARGET,
}

/** Puts cursor pictures on the screen. */
public fun interface CursorCanvas {
    /**
     * Draws [picture] for a tile whose top left corner is at screen pixel ([screenX],
     * [screenY]).
     */
    public fun draw(picture: CursorPicture, screenX: Int, screenY: Int, tint: CursorTint)

    /** Readies [picture], so that drawing it later allocates nothing. */
    public fun prepare(picture: CursorPicture) {}
}

/** The running frame count that times the cursor. */
public fun interface FrameClock {
    /** Frames since the game started. */
    public fun frames(): Int
}

/**
 * Which picture a cursor shows; mods replace it to change how it pulses or looks. Return the same
 * [CursorPicture] instances from frame to frame: the canvas keeps a sprite for each one it sees.
 */
public fun interface CursorAnimation {
    /** The picture of [art] for a cursor of [style] on [frame]. */
    public fun picture(art: MapCursorArt, style: CursorStyle, frame: Int): CursorPicture
}

/**
 * The original cursor animation: the pulse moves on every other frame.
 *
 * Spec: `src/bm.c` (`PutMapCursor`).
 */
public object VanillaCursorAnimation : CursorAnimation {
    private const val FRAMES_PER_PICTURE = 2

    override fun picture(art: MapCursorArt, style: CursorStyle, frame: Int): CursorPicture =
        when (style) {
            CursorStyle.BROWSE, CursorStyle.TARGET ->
                art.pulse[(frame / FRAMES_PER_PICTURE) % art.pulse.size]
            CursorStyle.OVER_UNIT -> art.overUnit
            CursorStyle.TARGET_HELD -> art.pulse[0]
        }
}

/**
 * The map cursor on screen: picks its picture with the animation of [scheme], places it relative
 * to [camera] and draws it on [canvas]. [art] is loaded, and its pictures readied, the first time
 * the cursor shows.
 *
 * A [CursorStyle.TARGET] cursor shown on consecutive frames is drawn halfway between the given
 * position and where it was a frame earlier, so it glides between targets.
 *
 * Spec: `src/bm.c` (`PutMapCursor`).
 */
public class MapCursorSprite(
    art: Lazy<MapCursorArt>,
    private val camera: MapCamera,
    private val clock: FrameClock,
    private val canvas: CursorCanvas,
    private val scheme: CursorScheme = CursorScheme(),
) : MapCursorView {
    private val art: MapCursorArt by lazy {
        art.value.also { loaded ->
            loaded.pulse.forEach(canvas::prepare)
            canvas.prepare(loaded.overUnit)
        }
    }

    /** Frame the gliding cursor was last shown on. */
    public var glideFrame: Int = 0

    /** Map pixel column the gliding cursor was last drawn at. */
    public var glideX: Int = 0

    /** Map pixel row the gliding cursor was last drawn at. */
    public var glideY: Int = 0

    override fun show(x: Int, y: Int, style: CursorStyle) {
        val frame = clock.frames()
        var drawX = x
        var drawY = y
        if (style == CursorStyle.TARGET) {
            if (frame - 1 == glideFrame) {
                drawX = (drawX + glideX) shr 1
                drawY = (drawY + glideY) shr 1
            }
            glideX = drawX
            glideY = drawY
            glideFrame = frame
        }
        val tint = when (style) {
            CursorStyle.BROWSE, CursorStyle.OVER_UNIT -> CursorTint.NORMAL
            CursorStyle.TARGET, CursorStyle.TARGET_HELD -> CursorTint.TARGET
        }
        canvas.draw(
            scheme.animation.picture(art, style, frame),
            drawX - camera.cameraX,
            drawY - camera.cameraY,
            tint,
        )
    }
}
