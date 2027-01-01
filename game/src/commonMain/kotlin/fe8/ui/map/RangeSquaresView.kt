package fe8.ui.map

import fe8.data.RangeSquaresArt
import fe8.data.RangeTint
import fe8.domain.map.ReachSquare
import fe8.domain.map.ReachTiles

/** Which kinds of square are coloured, and how. */
public data class RangeShading(
    /** Whether the squares of tiles in walking reach shimmer in the movement colours. */
    public val walk: Boolean,
    /** The colours of the squares of tiles in striking reach, or null to leave them be. */
    public val strike: RangeTint? = null,
)

/** The layer over the battle map that holds the range squares. */
public interface RangeSquaresCanvas {
    /** Readies the layer before the squares are drawn. */
    public fun open()

    /** Sets the picture of the squares that open and shimmer. */
    public fun setPicture(picture: ByteArray)

    /** Sets the picture of the squares that only ever show grown. */
    public fun setStillPicture(picture: ByteArray)

    /** Draws [square] over the tile in cell ([column], [row]) of the layer. */
    public fun drawSquare(column: Int, row: Int, square: ReachSquare)

    /** Puts the freshly drawn layer on screen, see-through over the map. */
    public fun present()

    /** Colours the squares of kind [square] with sixteen colours of [cycle], from [offset]. */
    public fun setColors(square: ReachSquare, cycle: ShortArray, offset: Int)

    /** Removes every square. */
    public fun clear()

    /** Gives the screen's layers back to the map. */
    public fun close()
}

/**
 * The movement, attack and staff range squares over the battle map. They grow into place over
 * the first frames and their colours slide along a cycle; [art] is loaded the first time they
 * show. [update] allocates nothing.
 *
 * Spec: `src/playerphase.c` (`DisplayMoveRangeGraphics`, `MoveLimitView_OnInit`,
 * `MoveLimitView_OnLoop`, `MoveLimitViewChange_OnLoop`), `src/bmmap.c`
 * (`DisplayMovementViewTile`).
 */
public class RangeSquaresView(
    art: Lazy<RangeSquaresArt>,
    private val tiles: ReachTiles,
    private val canvas: RangeSquaresCanvas,
    private val clock: FrameClock,
    private val scheme: CursorScheme = CursorScheme(),
) {
    private val art: RangeSquaresArt by art

    /** The colouring on screen, or null while no squares show. */
    public var shading: RangeShading? = null
        private set

    /** How many frames of growing have passed since the squares appeared. */
    public var openingFrame: Int = 0
        private set

    /** Whether the squares are still growing. */
    public val isOpening: Boolean
        get() = shading != null && openingFrame <= art.opening.size

    /**
     * Draws squares over the window of tiles whose top left one is ([column], [row]). The first
     * call opens them in [shading]; a call while they show draws them again, grown, and keeps
     * the colouring they have.
     */
    public fun show(shading: RangeShading, column: Int, row: Int) {
        if (this.shading == null) {
            this.shading = shading
            openingFrame = 0
        } else {
            canvas.setPicture(art.grown)
        }
        canvas.setStillPicture(art.grown)
        canvas.open()
        for (cellRow in 0 until WINDOW_ROWS) {
            for (cellColumn in 0 until WINDOW_COLUMNS) {
                drawTile(column + cellColumn, row + cellRow, cellColumn, cellRow)
            }
        }
        canvas.present()
    }

    /** Draws the square of map tile ([x], [y]) in cell ([column], [row]) of the layer. */
    public fun drawTile(x: Int, y: Int, column: Int, row: Int) {
        canvas.drawSquare(column, row, scheme.range.squareOf(tiles, x, y))
    }

    /** One frame with the squares up: slides the colours and, at first, grows the squares. */
    public fun update() {
        val shading = shading ?: return
        val offset = (clock.frames() / FRAMES_PER_STEP and (CYCLE_STEPS - 1)) * COLORS_PER_STEP
        if (shading.walk) {
            canvas.setColors(ReachSquare.WALK, art.cycle(RangeTint.MOVE), offset)
        }
        shading.strike?.let { canvas.setColors(ReachSquare.STRIKE, art.cycle(it), offset) }
        if (openingFrame < art.opening.size) canvas.setPicture(art.opening[openingFrame])
        if (openingFrame <= art.opening.size) openingFrame++
    }

    /**
     * Takes the squares away. Only squares shown in the movement colours are wiped; a staff or
     * attack range on its own leaves its squares on the layer for whoever draws there next.
     */
    public fun hide() {
        val shading = shading ?: return
        if (shading.walk || shading.strike == RangeTint.MOVE) canvas.clear()
        canvas.close()
        this.shading = null
    }

    private companion object {
        const val WINDOW_COLUMNS = 15
        const val WINDOW_ROWS = 10
        const val FRAMES_PER_STEP = 4
        const val CYCLE_STEPS = 16
        const val COLORS_PER_STEP = 2
    }
}
