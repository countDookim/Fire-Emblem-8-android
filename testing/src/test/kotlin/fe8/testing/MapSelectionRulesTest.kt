package fe8.testing

import fe8.domain.Faction
import fe8.domain.UnitStatus
import fe8.domain.map.BrowseAction
import fe8.domain.map.CommandSet
import fe8.domain.map.MapUnit
import fe8.domain.map.PlayerIntent.Command
import fe8.domain.map.RangeAction
import fe8.domain.map.Selection
import fe8.domain.map.SelectionPolicy
import fe8.domain.map.ShownRange
import fe8.domain.map.UnitSlots
import fe8.domain.map.VanillaSelectionPolicy
import fe8.domain.map.browseAction
import fe8.domain.map.nextUnitToView
import fe8.domain.map.rangeAction
import fe8.game.Fe8Boot
import fe8.game.RomView
import fe8.ui.UiAction
import fe8.ui.UiInput
import fe8.ui.UiInputTracker
import fe8.ui.map.CursorControls
import fe8.ui.map.VanillaCursorControls
import gba.core.sram.SaveStorage
import gba.testkit.AllocationMeter
import gba.testkit.ReferenceData
import gbafe.core.rng.RngService
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Rules for picking units up on the map ([VanillaSelectionPolicy], [browseAction],
 * [rangeAction], [nextUnitToView]) and mod rules driving the booted game. Vanilla parity against
 * mGBA is covered by the player phase differential tests.
 */
class MapSelectionRulesTest {
    private val assets = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
    )

    private class Unit(
        override var faction: Faction = Faction.BLUE,
        override var hasActed: Boolean = false,
        override var hasMoved: Boolean = false,
        override var isAbsent: Boolean = false,
        override var status: UnitStatus = UnitStatus.NONE,
        override var isCommandable: Boolean = true,
        override var isEgg: Boolean = false,
        override var canBeRepositioned: Boolean = true,
    ) : MapUnit

    private class Range(
        override var unit: MapUnit? = Unit(),
        override var selection: Selection = Selection.COMMAND,
        override var hasBothRanges: Boolean = false,
        override var canStopAtCursor: Boolean = true,
        var hasEvent: Boolean = false,
    ) : ShownRange {
        var eventsAsked = 0

        override fun startDestinationEvent(): Boolean {
            eventsAsked++
            return hasEvent
        }
    }

    private fun commands(vararg commands: Command) =
        commands.fold(CommandSet.NONE) { set, command -> set + command }

    private fun select(unit: MapUnit?, phase: Faction = Faction.BLUE, preparing: Boolean = false) =
        VanillaSelectionPolicy.selectionOf(unit, phase, preparing)

    @Test
    fun `a unit is commanded, spent, observed or locked by the original rules`() {
        assertEquals(Selection.EMPTY, select(null))
        assertEquals(Selection.COMMAND, select(Unit()))
        assertEquals(Selection.OBSERVE, select(Unit(faction = Faction.RED)))
        assertEquals(Selection.COMMAND, select(Unit(faction = Faction.RED), Faction.RED))
        assertEquals(Selection.SPENT, select(Unit(hasActed = true)))
        assertEquals(Selection.SPENT, select(Unit(isCommandable = false)))
        assertEquals(Selection.COMMAND, select(Unit(status = UnitStatus.POISON)))
        assertEquals(Selection.OBSERVE, select(Unit(status = UnitStatus.SLEEP)))
        assertEquals(Selection.OBSERVE, select(Unit(status = UnitStatus.BERSERK)))
        // A spent sleeper counts as spent.
        assertEquals(
            Selection.SPENT, select(Unit(hasActed = true, status = UnitStatus.SLEEP)),
        )
        // While preparing, the player's side moves whatever the phase says.
        assertEquals(Selection.COMMAND, select(Unit(), Faction.RED, preparing = true))
        assertEquals(
            Selection.LOCKED, select(Unit(canBeRepositioned = false), preparing = true),
        )
        assertEquals(Selection.COMMAND, select(Unit(canBeRepositioned = false)))
    }

    @Test
    fun `the next unit is the next one that can still act, wrapping around`() {
        val units = mutableMapOf(
            1 to Unit(),
            2 to Unit(hasActed = true),
            3 to Unit(status = UnitStatus.SLEEP),
            4 to Unit(isAbsent = true),
            5 to Unit(),
            7 to Unit(status = UnitStatus.BERSERK),
            62 to Unit(),
        )
        val slots = UnitSlots { units[it] }
        fun next(from: Int) = nextUnitToView(from, slots, VanillaSelectionPolicy)
        assertEquals(5, next(1))
        assertEquals(62, next(5))
        assertEquals(1, next(62))
        assertEquals(1, next(0))
        // From an enemy or a green unit the search starts over.
        assertEquals(1, next(0x85))
        assertEquals(1, next(0x41))
        units.keys.retainAll(setOf(5))
        assertEquals(5, next(5))
        units.clear()
        assertEquals(0, next(5))
    }

    private fun browse(
        commands: CommandSet,
        hovered: MapUnit? = Unit(),
        preparing: Boolean = false,
        fading: Boolean = false,
    ) = browseAction(
        commands, hovered, Faction.BLUE, preparing, fading, VanillaSelectionPolicy,
    )

    @Test
    fun `browsing takes one action from the buttons in the original order`() {
        val all = commands(*Command.entries.toTypedArray())
        assertEquals(BrowseAction.NEXT_UNIT, browse(all, fading = true))
        assertEquals(
            BrowseAction.NONE, browse(all - Command.NEXT_UNIT, fading = true),
        )
        assertEquals(BrowseAction.UNIT_STATS, browse(all - Command.NEXT_UNIT))
        // With nothing to inspect, confirm goes through.
        val inspectAndConfirm = commands(Command.INSPECT, Command.CONFIRM)
        assertEquals(BrowseAction.MAP_MENU, browse(inspectAndConfirm, hovered = null))
        assertEquals(
            BrowseAction.TAKE_COMMAND, browse(inspectAndConfirm, hovered = Unit(isEgg = true)),
        )
        val confirmAndOverview = commands(Command.CONFIRM, Command.OVERVIEW)
        assertEquals(BrowseAction.TAKE_COMMAND, browse(confirmAndOverview))
        assertEquals(
            BrowseAction.MAP_MENU, browse(confirmAndOverview, Unit(hasActed = true)),
        )
        assertEquals(
            BrowseAction.SHOW_RANGE, browse(confirmAndOverview, Unit(faction = Faction.RED)),
        )
        val locked = Unit(canBeRepositioned = false)
        assertEquals(
            BrowseAction.OVERVIEW, browse(confirmAndOverview, locked, preparing = true),
        )
        assertEquals(
            BrowseAction.NONE, browse(commands(Command.CONFIRM), locked, preparing = true),
        )
        assertEquals(BrowseAction.OVERVIEW, browse(commands(Command.OVERVIEW)))
        assertEquals(BrowseAction.NONE, browse(commands(Command.CANCEL)))
        assertEquals(BrowseAction.NONE, browse(CommandSet.NONE))
    }

    @Test
    fun `a confirm on a range walks the unit, swaps, cancels or refuses`() {
        val confirm = commands(Command.CONFIRM)
        assertEquals(RangeAction.MOVE, rangeAction(confirm, Range()))
        assertEquals(RangeAction.REFUSE, rangeAction(confirm, Range(canStopAtCursor = false)))
        val event = Range(hasEvent = true, canStopAtCursor = false)
        assertEquals(RangeAction.DESTINATION_EVENT, rangeAction(confirm, event))
        val enemy = Range(selection = Selection.OBSERVE)
        assertEquals(RangeAction.CANCEL, rangeAction(confirm, enemy))
        enemy.hasBothRanges = true
        assertEquals(RangeAction.SWAP_RANGES, rangeAction(confirm, enemy))
        // A unit that has walked moves on although it takes no new orders.
        assertEquals(
            RangeAction.MOVE,
            rangeAction(confirm, Range(Unit(hasMoved = true), Selection.SPENT)),
        )
        val combined = Range(unit = null)
        assertEquals(RangeAction.CANCEL, rangeAction(confirm, combined))
        combined.hasBothRanges = true
        assertEquals(RangeAction.SWAP_RANGES, rangeAction(confirm, combined))
        assertEquals(0, combined.eventsAsked)
    }

    @Test
    fun `other presses on a range only override a confirm that would walk`() {
        val all = commands(*Command.entries.toTypedArray())
        assertEquals(RangeAction.CANCEL, rangeAction(all, Range()))
        assertEquals(RangeAction.REFUSE, rangeAction(all, Range(Unit(hasMoved = true))))
        assertEquals(RangeAction.UNIT_STATS, rangeAction(all - Command.CANCEL, Range()))
        assertEquals(
            RangeAction.RETURN_TO_START,
            rangeAction(all - Command.CANCEL - Command.INSPECT, Range()),
        )
        assertEquals(RangeAction.REFUSE, rangeAction(all, Range(canStopAtCursor = false)))
        assertEquals(RangeAction.DESTINATION_EVENT, rangeAction(all, Range(hasEvent = true)))
        val idle = Range()
        assertEquals(RangeAction.NONE, rangeAction(CommandSet.NONE, idle))
        assertEquals(RangeAction.NONE, rangeAction(commands(Command.OVERVIEW), idle))
        assertEquals(0, idle.eventsAsked)
    }

    @Test
    fun `the original buttons give the commands, and Select blocks the overview`() {
        fun press(vararg actions: UiAction): CommandSet {
            val keys = actions.fold(0) { mask, action -> mask or action.mask }
            return VanillaCursorControls.commands(UiInputTracker().updateMask(keys))
        }
        val buttons = listOf(
            UiAction.CONFIRM to Command.CONFIRM,
            UiAction.CANCEL to Command.CANCEL,
            UiAction.NEXT_UNIT to Command.NEXT_UNIT,
            UiAction.INFO to Command.INSPECT,
            UiAction.MENU to Command.OVERVIEW,
        )
        for ((button, command) in buttons) {
            val set = press(button)
            assertEquals(listOf(command), Command.entries.filter { it in set }, "$button")
        }
        assertEquals(CommandSet.NONE, press(UiAction.MENU, UiAction.SELECT))
        val tracker = UiInputTracker()
        tracker.updateMask(UiAction.CONFIRM.mask)
        assertEquals(
            CommandSet.NONE,
            VanillaCursorControls.commands(tracker.updateMask(UiAction.CONFIRM.mask)),
        )
    }

    private class Image(private val image: ByteArray) : SaveStorage {
        override fun load(dest: ByteArray): Boolean {
            image.copyInto(dest)
            return true
        }

        override fun store(src: ByteArray) {}
    }

    /** The booted game at the idle player phase of the resumed Prologue. */
    private class Game(val boot: Fe8Boot, private val keys: IntArray) {
        val cursor: Pair<Int, Int>
            get() = boot.loop.bmSt.playerCursorX to boot.loop.bmSt.playerCursorY

        fun tap(buttons: Int) {
            keys[0] = buttons
            boot.frame()
            keys[0] = 0
            repeat(30) { boot.frame() }
        }

        fun positionOf(unit: Int): Pair<Int, Int> = boot.units.xPos(unit) to boot.units.yPos(unit)

        fun hasMenu(): Boolean = boot.engine.procs.any { it.script?.name == "sProc_Menu" }
    }

    private fun game(): Game {
        val ref = ReferenceData.fromEnvironment()
        assumeTrue(ref.available && File(assets, "baserom.gba").isFile, "reference data / ROM")
        var frame = 0
        var playing = false
        val keys = IntArray(1)
        val boot = Fe8Boot(
            RomView.ofRom(File(assets, "baserom.gba").readBytes()),
            { if (playing) keys[0] else if (frame % 20 in 5..8) 1 else 0 },
            RngService(),
            saveStorage = Image(ref.run("ram_trace_prologue_resume").sram("s01001")),
        )
        while (boot.engine.find(boot.playerPhaseScript)?.scrCur != IDLE_POSITION) {
            boot.frame()
            check(++frame < 3000) { "the boot never reached the idle player phase" }
        }
        playing = true
        return Game(boot, keys)
    }

    @Test
    fun `mod selection rules and buttons drive the booted game`() {
        val game = game()
        val start = game.cursor
        game.tap(UiAction.NEXT_UNIT.mask)
        val next = game.cursor
        assertNotEquals(start, next)
        assertEquals(game.positionOf(1), next, "from an empty tile L jumps to the first unit")

        val scheme = game.boot.cursorScheme
        scheme.selection = object : SelectionPolicy by VanillaSelectionPolicy {
            override fun canCycleTo(unit: MapUnit): Boolean = false
        }
        game.tap(UiAction.NEXT_UNIT.mask)
        assertEquals(next, game.cursor, "a mod rule holds the cursor")

        // A mod puts the next unit on SELECT.
        scheme.selection = VanillaSelectionPolicy
        scheme.controls = object : CursorControls by VanillaCursorControls {
            override fun commands(input: UiInput): CommandSet =
                if (input.isPressed(UiAction.SELECT)) {
                    CommandSet.NONE + Command.NEXT_UNIT
                } else {
                    VanillaCursorControls.commands(input)
                }
        }
        game.tap(UiAction.SELECT.mask)
        assertEquals(game.positionOf(2), game.cursor)

        // A mod rule spends every unit, so confirm opens the map menu instead of selecting.
        scheme.selection = object : SelectionPolicy by VanillaSelectionPolicy {
            override fun selectionOf(
                unit: MapUnit?,
                phase: Faction,
                isPreparing: Boolean,
            ): Selection = Selection.SPENT
        }
        assertTrue(!game.hasMenu())
        game.tap(UiAction.CONFIRM.mask)
        assertTrue(game.hasMenu(), "the map menu is open")
    }

    @Test
    @Tag("serial")
    fun `reading commands and applying the rules allocates nothing`() {
        if (!AllocationMeter.supported) return
        val tracker = UiInputTracker()
        val unit = Unit()
        val range = Range(unit)
        val slots = UnitSlots { if (it == 5) unit else null }
        var sink = 0
        var frame = 0
        val bytes = AllocationMeter.measureMin(warmup = 200, iterations = 100) {
            repeat(64) {
                val keys = 1 shl (frame++ % 10)
                val commands = VanillaCursorControls.commands(tracker.updateMask(keys))
                sink += browseAction(
                    commands, unit, Faction.BLUE, false, false, VanillaSelectionPolicy,
                ).ordinal
                sink += rangeAction(commands, range).ordinal
                sink += nextUnitToView(frame % 8, slots, VanillaSelectionPolicy)
            }
        }
        assertTrue(sink > 0)
        assertEquals(0L, bytes)
    }

    private companion object {
        /** The idle command of the player phase script. */
        const val IDLE_POSITION = 16
    }
}
