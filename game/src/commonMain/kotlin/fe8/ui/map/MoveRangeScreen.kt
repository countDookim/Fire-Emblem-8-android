package fe8.ui.map

import fe8.domain.Faction
import fe8.domain.map.CommandSet
import fe8.domain.map.CursorArea
import fe8.domain.map.MapCursorState
import fe8.domain.map.MapUnit
import fe8.domain.map.MoveTile
import fe8.domain.map.RangeAction
import fe8.domain.map.Selection
import fe8.domain.map.ShownRange
import fe8.domain.map.TileOccupants
import fe8.domain.map.UnitSlots
import fe8.domain.map.rangeAction

/** The tiles marked as in reach, and the squares drawn over them. */
public interface RangeSquares {
    /** Whether the unit carries a weapon it can use. */
    public val canAttack: Boolean

    /** Marks the tiles the unit can still walk to. */
    public fun markMovement()

    /** Forgets the tiles marked as in striking reach. */
    public fun clearAttackReach()

    /** Marks the tiles the unit could strike after its move. */
    public fun markAttackReach()

    /** Draws the squares over the marked tiles, in attack colours too [withAttackReach]. */
    public fun show(withAttackReach: Boolean)

    /** Takes the squares off the map. */
    public fun hide()

    /** Changes which kind of reach a unit that has two shows next. */
    public fun swapReach()

    /** Leaves the view of all enemies' reach together. */
    public fun closeCombinedReach()
}

/** The unit whose range is on screen: picked up to move, or only looked at. */
public interface RangeUnit {
    /** The unit's roster slot, or 0 when the enemies' combined range shows. */
    public val slot: Int

    /** Map column of the tile the move starts on. */
    public val startX: Int

    /** Map row of the tile the move starts on. */
    public val startY: Int

    /** What the unit amounts to for the player; only asked when there is a unit. */
    public val selection: Selection

    /** Whether there are both an attack range and a staff range to switch between. */
    public val hasBothRanges: Boolean

    /** Scrolls to the tile the move starts on. */
    public fun lookAtStart()

    /** Scrolls to the tile the move starts on and puts the cursor there. */
    public fun returnCursorToStart()

    /** Shows the unit's standing sprite again once it is put down. */
    public fun reveal()

    /** Counts the unit among those on the map again, so a redraw includes it. */
    public fun putOnMap()

    /** Takes the picked-up unit off the map once more. */
    public fun liftFromMap()

    /** Hides the standing sprite, for a unit about to get its walking figure. */
    public fun hideSprite()
}

/** The sounds of a range on screen. */
public enum class RangeSound(
    /** The sound's number in the game's song table. */
    public val song: Int,
) {
    /** A unit was picked up where the cursor is. */
    PICK_UP(0x69),

    /** A unit's range was opened only to look at it. */
    WATCH(0x68),

    /** The range was put away, or the cursor sent back. */
    CANCEL(0x6B),

    /** The request cannot be done. */
    REFUSE(0x6C),
}

/** The battle map around the range. */
public interface RangeScene {
    /** Whether a scripted event is playing. */
    public val isEventRunning: Boolean

    /** Starts the scripted event of choosing the cursor's tile, if any, and says whether. */
    public fun startDestinationEvent(): Boolean

    /** Whether a ballista is set up on the tile ([x], [y]). */
    public fun holdsBallista(x: Int, y: Int): Boolean

    /** Whether the cursor slows at the edge of the movement range. */
    public fun holdCursorInRange(isHeld: Boolean)

    /** Starts the path arrow, [fromUnit] when the cursor is on the unit. */
    public fun startPath(fromUnit: Boolean)

    /** Extends the path arrow to the cursor. */
    public fun followPath()

    /** Draws the cursor for this frame. */
    public fun showCursor()

    /** Puts the walking figures away. */
    public fun endWalkingFigures()

    /** Plays [sound]. */
    public fun play(sound: RangeSound)

    /** Opens the stats of the unit in roster slot [slot]. */
    public fun openStats(slot: Int)

    /** Brings the units on the map and their sprites up to date. */
    public fun refreshUnits()

    /** Redraws the whole map, after another screen has used its graphics. */
    public fun redraw()
}

/** Where a frame of the range screen leaves the player. */
public enum class RangeExit {
    /** The range stays on screen. */
    STAY,

    /** The unit walks to the cursor. */
    WALK,

    /** The range is gone and the player looks around the map again. */
    CLOSED,

    /** A stat screen is opening; [MoveRangeScreen.resume] follows it. */
    STATS,

    /** The range has to be opened again with its other kind of reach. */
    SWAPPED,
}

/** What to open again once a stat screen over a range is closed. */
public enum class RangeReturn {
    /** The unit's range, ready to move. */
    MOVE,

    /** The range of a unit that is only looked at. */
    WATCH,

    /** The enemies' combined range. */
    COMBINED,
}

/**
 * A movement range on screen: opening it, what the buttons do while it shows, and coming back
 * to it from a stat screen.
 *
 * Spec: `src/playerphase.c` (`PlayerPhase_InitUnitMovementSelect`,
 * `DisplayActiveUnitEffectRange`, `PlayerPhase_RangeDisplayIdle`,
 * `PlayerPhase_ResumeRangeDisplay`).
 */
public class MoveRangeScreen(
    private val scheme: CursorScheme,
    private val cursor: MapCursorState,
    private val area: CursorArea,
    private val tiles: TileOccupants,
    private val units: UnitSlots,
    private val range: RangeUnit,
    private val squares: RangeSquares,
    private val scene: RangeScene,
) {
    /** The range's unit; like [units]' answers, only good until the next look up. */
    private val rangeUnit: MapUnit? get() = units.unitAt(range.slot)

    private val cursorTile = object : MoveTile {
        override val isOccupied: Boolean get() = tiles.unitIdAt(cursor.tileX, cursor.tileY) != 0
        override val isReachable: Boolean get() = area.isInRange(cursor.tileX, cursor.tileY)
        override val isStart: Boolean
            get() = cursor.tileX == range.startX && cursor.tileY == range.startY
        override val holdsBallista: Boolean
            get() = scene.holdsBallista(cursor.tileX, cursor.tileY)
    }

    private val shown = object : ShownRange {
        override val unit: MapUnit? get() = rangeUnit
        override val selection: Selection get() = range.selection
        override val hasBothRanges: Boolean get() = range.hasBothRanges
        override val canStopAtCursor: Boolean
            get() {
                val mover = rangeUnit ?: return false
                return scheme.range.canEndMoveOn(mover, cursorTile)
            }

        override fun startDestinationEvent(): Boolean = scene.startDestinationEvent()
    }

    /** Marks what the unit can reach and draws the squares over it. */
    public fun showRange() {
        val unit = rangeUnit ?: return
        squares.markMovement()
        val showsAttack = scheme.range.showsAttackReach(unit, squares.canAttack)
        // A unit that has walked keeps its marks unless a mod shows its reach all the same.
        if (showsAttack || !unit.hasMoved) squares.clearAttackReach()
        if (showsAttack) squares.markAttackReach()
        squares.show(showsAttack)
    }

    /** Opens the range of a picked-up unit, with the path arrow. */
    public fun openForMove() {
        scene.holdCursorInRange(true)
        showRange()
        val isOnUnit = cursorTile.isStart
        scene.startPath(isOnUnit)
        if (isOnUnit) scene.play(RangeSound.PICK_UP)
    }

    /** Opens the range of a unit that only is looked at. */
    public fun openToWatch() {
        scene.play(RangeSound.WATCH)
        scene.holdCursorInRange(false)
        showRange()
    }

    /**
     * One frame with the range on screen, after the cursor has moved: does what [commands] ask
     * for, then draws the path and the cursor. Nothing more is drawn once the unit walks off,
     * the range closes or a stat screen opens; a frame that swaps reaches still draws both.
     */
    public fun update(commands: CommandSet): RangeExit {
        var exit = RangeExit.STAY
        when (rangeAction(commands, shown)) {
            RangeAction.REFUSE -> scene.play(RangeSound.REFUSE)
            RangeAction.MOVE -> {
                range.lookAtStart()
                squares.hide()
                return RangeExit.WALK
            }
            RangeAction.CANCEL -> {
                close()
                return RangeExit.CLOSED
            }
            RangeAction.UNIT_STATS -> if (openStats()) return RangeExit.STATS
            RangeAction.RETURN_TO_START -> if (range.slot != 0) {
                range.returnCursorToStart()
                scene.play(RangeSound.CANCEL)
            }
            RangeAction.SWAP_RANGES -> {
                squares.swapReach()
                squares.hide()
                exit = RangeExit.SWAPPED
            }
            RangeAction.DESTINATION_EVENT, RangeAction.NONE -> Unit
        }
        if (range.slot != 0 && range.selection == Selection.COMMAND) scene.followPath()
        scene.showCursor()
        return exit
    }

    /** Puts the range away and the unit back where it stood. */
    private fun close() {
        val unit = rangeUnit
        if (unit != null) {
            val isOwn = unit.faction == Faction.BLUE
            scene.endWalkingFigures()
            range.reveal()
            if (isOwn) range.returnCursorToStart()
        }
        squares.closeCombinedReach()
        squares.hide()
        scene.refreshUnits()
        scene.play(RangeSound.CANCEL)
    }

    /**
     * Opens the stats of the unit under the cursor, the range's own unit on the tile it starts
     * from, unless an event plays. True when the stat screen took over.
     */
    private fun openStats(): Boolean {
        if (scene.isEventRunning) return false
        val slot = if (cursorTile.isStart) {
            range.slot
        } else {
            tiles.unitIdAt(cursor.tileX, cursor.tileY)
        }
        val unit = units.unitAt(slot) ?: return false
        if (!scheme.selection.canShowStats(unit)) return false
        scene.endWalkingFigures()
        scene.openStats(slot)
        return true
    }

    /**
     * Redraws the map after a stat screen opened from the range, and says which range to open
     * again. The unit is on the map while it is drawn, so that its sprite is there.
     */
    public fun resume(): RangeReturn {
        if (range.slot == 0) {
            scene.redraw()
            return RangeReturn.COMBINED
        }
        range.putOnMap()
        scene.redraw()
        range.liftFromMap()
        val selection = range.selection
        if (selection == Selection.OBSERVE) return RangeReturn.WATCH
        if (selection == Selection.COMMAND) range.hideSprite()
        return RangeReturn.MOVE
    }
}
