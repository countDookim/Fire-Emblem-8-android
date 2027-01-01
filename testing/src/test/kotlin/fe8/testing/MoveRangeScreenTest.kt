package fe8.testing

import fe8.domain.Faction
import fe8.domain.UnitStatus
import fe8.domain.map.CommandSet
import fe8.domain.map.CursorArea
import fe8.domain.map.MapCursorState
import fe8.domain.map.MapUnit
import fe8.domain.map.MoveTile
import fe8.domain.map.PlayerIntent.Command
import fe8.domain.map.Selection
import fe8.domain.map.TileOccupants
import fe8.domain.map.UnitSlots
import fe8.domain.map.VanillaMoveRangePolicy
import fe8.ui.map.CursorScheme
import fe8.ui.map.MoveRangeScreen
import fe8.ui.map.RangeExit
import fe8.ui.map.RangeReturn
import fe8.ui.map.RangeScene
import fe8.ui.map.RangeSound
import fe8.ui.map.RangeSquares
import fe8.ui.map.RangeUnit
import gba.testkit.AllocationMeter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/**
 * [MoveRangeScreen] against a recording battle map: what opening a range, the buttons on it and
 * the return from a stat screen ask of the map, in order. Vanilla parity against mGBA is covered
 * by the player phase differential tests, and the booted game by `MapSelectionRulesTest`.
 */
class MoveRangeScreenTest {
    private data class Unit(
        override var faction: Faction = Faction.BLUE,
        override var hasActed: Boolean = false,
        override var hasMoved: Boolean = false,
        override var isAbsent: Boolean = false,
        override var status: UnitStatus = UnitStatus.NONE,
        override var isCommandable: Boolean = true,
        override var isEgg: Boolean = false,
        override var canBeRepositioned: Boolean = true,
        override var isInBallista: Boolean = false,
        override var avoidsTraps: Boolean = false,
    ) : MapUnit

    private data class Tile(
        override var isOccupied: Boolean = false,
        override var isReachable: Boolean = true,
        override var isStart: Boolean = false,
        override var holdsBallista: Boolean = false,
    ) : MoveTile

    /** Records what the screen asks of the map, in order. */
    private class Map : RangeUnit, RangeSquares, RangeScene {
        val calls = ArrayList<String>()
        var isRecording = true
        private inline fun log(call: () -> String) {
            if (isRecording) calls += call()
        }

        fun take(): List<String> = calls.toList().also { calls.clear() }

        /** The range's unit, or null for the combined range. */
        var unit: Unit? = Unit()
        var unitAtCursor: Unit? = null
        var isReachable = true
        var hasBallista = false
        val cursor = MapCursorState().apply {
            tileX = CURSOR
            tileY = CURSOR
        }

        /** Whether the cursor is on the tile the move starts on. */
        var isAtStart = false

        val area = object : CursorArea {
            override val width: Int get() = 10
            override val height: Int get() = 10
            override val isRangeShown: Boolean get() = true
            override fun isInRange(x: Int, y: Int): Boolean = isReachable
        }
        val tiles = TileOccupants { _, _ -> if (unitAtCursor == null) 0 else OTHER }
        val units = UnitSlots {
            when (it) {
                PICKED -> unit
                OTHER -> unitAtCursor
                else -> null
            }
        }

        override val slot: Int get() = if (unit == null) 0 else PICKED
        override val startX: Int get() = if (isAtStart) CURSOR else 0
        override val startY: Int get() = startX
        override var selection = Selection.COMMAND
        override var hasBothRanges = false
        override var canAttack = true
        override var isEventRunning = false

        override fun lookAtStart() = log { "lookAtStart" }
        override fun returnCursorToStart() = log { "returnCursorToStart" }
        override fun reveal() = log { "reveal" }
        override fun putOnMap() = log { "putOnMap" }
        override fun liftFromMap() = log { "liftFromMap" }
        override fun hideSprite() = log { "hideSprite" }
        override fun markMovement() = log { "markMovement" }
        override fun clearAttackReach() = log { "clearAttackReach" }
        override fun markAttackReach() = log { "markAttackReach" }
        override fun show(withAttackReach: Boolean) = log { "show $withAttackReach" }
        override fun hide() = log { "hide" }
        override fun swapReach() = log { "swapReach" }
        override fun closeCombinedReach() = log { "closeCombinedReach" }
        override fun startDestinationEvent(): Boolean = false
        override fun holdCursorInRange(isHeld: Boolean) = log { "holdCursorInRange $isHeld" }
        override fun startPath(fromUnit: Boolean) = log { "startPath $fromUnit" }
        override fun followPath() = log { "followPath" }
        override fun showCursor() = log { "showCursor" }
        override fun endWalkingFigures() = log { "endWalkingFigures" }
        override fun play(sound: RangeSound) = log { "play $sound" }
        override fun openStats(slot: Int) = log { "openStats $slot" }
        override fun holdsBallista(x: Int, y: Int): Boolean = hasBallista
        override fun refreshUnits() = log { "refreshUnits" }
        override fun redraw() = log { "redraw" }
    }

    private val scheme = CursorScheme()
    private val map = Map()
    private val screen = MoveRangeScreen(
        scheme, map.cursor, map.area, map.tiles, map.units, map, map, map,
    )

    private fun press(command: Command): RangeExit = screen.update(CommandSet.NONE + command)

    @Test
    fun `an armed unit that has not walked shows its reach`() {
        screen.showRange()
        assertEquals(
            listOf("markMovement", "clearAttackReach", "markAttackReach", "show true"), map.take(),
        )
        map.canAttack = false
        screen.showRange()
        assertEquals(listOf("markMovement", "clearAttackReach", "show false"), map.take())
        map.canAttack = true
        map.unit = Unit(hasMoved = true)
        screen.showRange()
        assertEquals(listOf("markMovement", "show false"), map.take())
        map.unit = null
        screen.showRange()
        assertEquals(emptyList<String>(), map.take())
    }

    @Test
    fun `opening to move starts the path and opening to watch does not`() {
        val shown = listOf("markMovement", "clearAttackReach", "markAttackReach", "show true")
        map.isAtStart = true
        screen.openForMove()
        assertEquals(
            listOf("holdCursorInRange true") + shown + listOf("startPath true", "play PICK_UP"),
            map.take(),
        )
        map.isAtStart = false
        screen.openForMove()
        assertEquals(
            listOf("holdCursorInRange true") + shown + "startPath false", map.take(),
        )
        screen.openToWatch()
        assertEquals(listOf("play WATCH", "holdCursorInRange false") + shown, map.take())
    }

    @Test
    fun `a confirm walks the unit only where the move may end`() {
        assertEquals(RangeExit.WALK, press(Command.CONFIRM))
        assertEquals(listOf("lookAtStart", "hide"), map.take())

        val refused = listOf("play REFUSE", "followPath", "showCursor")
        map.unitAtCursor = Unit()
        assertEquals(RangeExit.STAY, press(Command.CONFIRM))
        assertEquals(refused, map.take())
        map.unitAtCursor = null
        map.isReachable = false
        assertEquals(RangeExit.STAY, press(Command.CONFIRM))
        assertEquals(refused, map.take())
    }

    @Test
    fun `a unit in a ballista cannot drive onto another one`() {
        val rider = Unit(isInBallista = true)
        fun canEnd(unit: MapUnit, tile: Tile) = VanillaMoveRangePolicy.canEndMoveOn(unit, tile)
        assertEquals(false, canEnd(rider, Tile(holdsBallista = true)))
        assertEquals(true, canEnd(rider, Tile(holdsBallista = true, isStart = true)))
        assertEquals(true, canEnd(rider, Tile()))
        assertEquals(true, canEnd(Unit(), Tile(holdsBallista = true)))
    }

    @Test
    fun `cancel puts the range away and sends back the cursor of the player's unit only`() {
        val closed = listOf(
            "closeCombinedReach", "hide", "refreshUnits", "play CANCEL",
        )
        assertEquals(RangeExit.CLOSED, press(Command.CANCEL))
        assertEquals(
            listOf("endWalkingFigures", "reveal", "returnCursorToStart") + closed, map.take(),
        )
        map.unit = Unit(faction = Faction.RED)
        assertEquals(RangeExit.CLOSED, press(Command.CANCEL))
        assertEquals(listOf("endWalkingFigures", "reveal") + closed, map.take())
        map.unit = null
        assertEquals(RangeExit.CLOSED, press(Command.CANCEL))
        assertEquals(closed, map.take())
    }

    @Test
    fun `inspect opens the unit under the cursor, the range's own unit on its start`() {
        val stayed = listOf("followPath", "showCursor")
        assertEquals(RangeExit.STAY, press(Command.INSPECT), "an empty tile")
        assertEquals(stayed, map.take())

        map.unitAtCursor = Unit(faction = Faction.RED)
        assertEquals(RangeExit.STATS, press(Command.INSPECT))
        assertEquals(listOf("endWalkingFigures", "openStats $OTHER"), map.take())

        map.unitAtCursor = null
        map.isAtStart = true
        assertEquals(RangeExit.STATS, press(Command.INSPECT))
        assertEquals(listOf("endWalkingFigures", "openStats $PICKED"), map.take())

        map.isEventRunning = true
        assertEquals(RangeExit.STAY, press(Command.INSPECT))
        assertEquals(stayed, map.take())
        map.isEventRunning = false
        map.unit = Unit(isEgg = true)
        assertEquals(RangeExit.STAY, press(Command.INSPECT))
        assertEquals(stayed, map.take())
    }

    @Test
    fun `next unit sends the cursor back and a second reach is swapped to`() {
        assertEquals(RangeExit.STAY, press(Command.NEXT_UNIT))
        assertEquals(
            listOf("returnCursorToStart", "play CANCEL", "followPath", "showCursor"), map.take(),
        )
        // The frame that swaps still draws the cursor (`ACT_SWAP_RANGES` breaks, no return).
        val swapped = listOf("swapReach", "hide", "showCursor")
        map.selection = Selection.OBSERVE
        map.hasBothRanges = true
        assertEquals(RangeExit.SWAPPED, press(Command.CONFIRM))
        assertEquals(swapped, map.take())
        map.unit = null
        assertEquals(RangeExit.SWAPPED, press(Command.CONFIRM))
        assertEquals(swapped, map.take())

        // The combined range has no unit to go back to and no path.
        assertEquals(RangeExit.STAY, press(Command.NEXT_UNIT))
        assertEquals(listOf("showCursor"), map.take())
    }

    @Test
    fun `closing the stat screen redraws with the unit on the map and reopens its range`() {
        val redrawn = listOf("putOnMap", "redraw", "liftFromMap")
        assertEquals(RangeReturn.MOVE, screen.resume())
        assertEquals(redrawn + "hideSprite", map.take())
        map.selection = Selection.OBSERVE
        assertEquals(RangeReturn.WATCH, screen.resume())
        assertEquals(redrawn, map.take())
        map.selection = Selection.SPENT
        assertEquals(RangeReturn.MOVE, screen.resume())
        assertEquals(redrawn, map.take())
        map.unit = null
        assertEquals(RangeReturn.COMBINED, screen.resume())
        assertEquals(listOf("redraw"), map.take())
    }

    @Test
    @Tag("serial")
    fun `a frame of an open range allocates nothing`() {
        if (!AllocationMeter.supported) return
        map.isRecording = false
        var sink = 0
        val bytes = AllocationMeter.measureMin(warmup = 200, iterations = 100) {
            repeat(64) {
                sink += screen.update(CommandSet.NONE).ordinal
                sink += screen.update(CommandSet.NONE + Command.NEXT_UNIT).ordinal
            }
        }
        assertEquals(0, sink)
        assertEquals(0L, bytes)
    }

    private companion object {
        /** Roster slots of the range's unit and of another one. */
        const val PICKED = 1
        const val OTHER = 2

        /** Column and row of the cursor. */
        const val CURSOR = 3
    }
}
