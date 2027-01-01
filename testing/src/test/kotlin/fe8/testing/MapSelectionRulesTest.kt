package fe8.testing

import fe8.domain.Faction
import fe8.domain.UnitStatus
import fe8.domain.map.BrowseAction
import fe8.domain.map.CommandSet
import fe8.domain.map.MapUnit
import fe8.domain.map.MoveRangePolicy
import fe8.domain.map.MoveTile
import fe8.domain.map.PlayerIntent
import fe8.domain.map.PlayerIntent.Command
import fe8.domain.map.RangeAction
import fe8.domain.map.ReachSquare
import fe8.domain.map.ReachTiles
import fe8.domain.map.Selection
import fe8.domain.map.SelectionPolicy
import fe8.domain.map.ShownRange
import fe8.domain.map.UnitSlots
import fe8.domain.map.VanillaMoveRangePolicy
import fe8.domain.map.VanillaSelectionPolicy
import fe8.domain.map.browseAction
import fe8.domain.map.nextUnitToView
import fe8.domain.map.rangeAction
import fe8.game.Fe8Boot
import fe8.game.RomView
import fe8.game.bm.MapTraps
import fe8.game.bm.MuProc
import fe8.game.bm.UnitTable
import fe8.ui.UiAction
import fe8.ui.UiInput
import fe8.ui.UiInputTracker
import fe8.ui.map.CursorControls
import fe8.ui.map.VanillaCursorControls
import gba.core.sram.SaveStorage
import gba.testkit.AllocationMeter
import gba.testkit.ReferenceData
import gbafe.core.rng.RngService
import gbafe.proc.ProcFunc
import org.junit.jupiter.api.Assertions.assertArrayEquals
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

        /** One frame with [buttons] down. */
        fun press(buttons: Int) {
            keys[0] = buttons
            boot.frame()
            keys[0] = 0
        }

        fun idle(frames: Int = 30) {
            repeat(frames) { boot.frame() }
        }

        fun tap(buttons: Int) {
            press(buttons)
            idle()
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

    private fun snapshot(unit: MapUnit?): Unit {
        checkNotNull(unit)
        return Unit(
            unit.faction, unit.hasActed, unit.hasMoved, unit.isAbsent, unit.status,
            unit.isCommandable, unit.isEgg, unit.canBeRepositioned, unit.isInBallista,
            unit.avoidsTraps,
        )
    }

    /** Points unit [id] at the ROM's `gClassData` entry of class [classId]. */
    private fun UnitTable.setClass(id: Int, classId: Int) {
        val address = CLASS_TABLE + (classId - 1) * CLASS_SIZE
        for (i in 0 until 4) {
            bytes[unitOffset(id) + CLASS_POINTER + i] = (address ushr (8 * i)).toByte()
        }
    }

    @Test
    fun `the live unit view reads every property from the unit table`() {
        val boot = game().boot
        val units = boot.units
        val phase = checkNotNull(boot.playerPhase)
        phase.hooks.canCharacterBePrepMoved = { true }
        val saved = units.bytes.copyOf()
        fun view(change: () -> kotlin.Unit = {}): Unit {
            saved.copyInto(units.bytes)
            units.setState(1, 0)
            units.setUnitStatus(1, 0)
            change()
            return snapshot(phase.mapUnit(1))
        }

        val idle = Unit()
        assertEquals(idle, view())
        assertEquals(idle.copy(hasActed = true), view { units.setState(1, US_UNSELECTABLE) })
        assertEquals(idle.copy(hasMoved = true), view { units.setState(1, US_HAS_MOVED) })
        for (bit in intArrayOf(US_HIDDEN, US_DEAD, US_BIT16)) {
            assertEquals(idle.copy(isAbsent = true), view { units.setState(1, bit) }, "$bit")
        }
        assertEquals(
            idle.copy(isInBallista = true), view { units.setState(1, US_IN_BALLISTA) },
        )
        for (status in listOf(UnitStatus.SLEEP, UnitStatus.BERSERK, UnitStatus.POISON)) {
            assertEquals(
                idle.copy(status = status), view { units.setUnitStatus(1, status.id) },
            )
        }
        // The tent's class has the attribute that takes no orders; the egg classes do not.
        assertEquals(
            idle.copy(isCommandable = false), view { units.setClass(1, CLASS_TENT) },
        )
        // A thief passes over hidden traps.
        assertEquals(idle.copy(avoidsTraps = true), view { units.setClass(1, CLASS_THIEF) })
        for (egg in intArrayOf(CLASS_GORGONEGG, CLASS_GORGONEGG2)) {
            assertEquals(idle.copy(isEgg = true), view { units.setClass(1, egg) }, "$egg")
        }
        val charId = units.charId(1)
        assertEquals(
            idle.copy(canBeRepositioned = false),
            view { phase.hooks.canCharacterBePrepMoved = { it != charId } },
        )
        saved.copyInto(units.bytes)
        assertEquals(Faction.BLUE, phase.mapUnit(1)?.faction)
        assertEquals(Faction.RED, phase.mapUnit(ENEMY)?.faction)
        assertEquals(null, phase.mapUnit(EMPTY_SLOT))
    }

    @Test
    fun `a spent unit opens the map menu and the next unit button skips it`() {
        val game = game()
        val units = game.boot.units
        units.setState(1, units.state(1) or US_UNSELECTABLE)
        game.tap(UiAction.NEXT_UNIT.mask)
        assertEquals(game.positionOf(2), game.cursor, "L skips the spent unit")

        units.setState(2, units.state(2) or US_UNSELECTABLE)
        game.tap(UiAction.CONFIRM.mask)
        assertTrue(game.hasMenu(), "the map menu is open")
        assertEquals(0, units.state(2) and US_HIDDEN, "the unit was not picked up")
    }

    /** The original controls with confirm on SELECT. */
    private object SelectConfirms : CursorControls by VanillaCursorControls {
        override fun commands(input: UiInput): CommandSet =
            if (input.isPressed(UiAction.SELECT)) {
                CommandSet.NONE + Command.CONFIRM
            } else {
                VanillaCursorControls.commands(input) - Command.CONFIRM
            }
    }

    private fun assertDroppedMidGlide(controls: CursorControls, confirm: UiAction) {
        val game = game()
        game.boot.cursorScheme.controls = controls
        val start = game.cursor
        game.press(UiAction.RIGHT.mask)
        assertTrue(game.boot.loop.bmSt.cursor.isBetweenTiles, "the cursor is gliding")
        game.press(confirm.mask)
        game.idle()
        assertEquals(start.first + 1 to start.second, game.cursor)
        assertTrue(!game.hasMenu(), "a press between tiles does nothing")

        game.tap(confirm.mask)
        assertTrue(game.hasMenu(), "the map menu is open")
    }

    @Test
    fun `a confirm between tiles does nothing`() {
        assertDroppedMidGlide(VanillaCursorControls, UiAction.CONFIRM)
    }

    @Test
    fun `a remapped confirm between tiles does nothing`() {
        assertDroppedMidGlide(SelectConfirms, UiAction.SELECT)
    }

    @Test
    fun `the forced confirm of the tutorial works with confirm on another button`() {
        val game = game()
        game.boot.cursorScheme.controls = SelectConfirms
        val phase = checkNotNull(game.boot.playerPhase)
        game.tap(UiAction.NEXT_UNIT.mask)
        game.tap(UiAction.SELECT.mask)
        fun proc() = checkNotNull(game.boot.engine.find(game.boot.playerPhaseScript))
        assertTrue(proc().idleCb === phase.rangeDisplayIdleCb, "the range shows")
        assertTrue(!game.hasMenu())

        // Forced while the cursor glides, it waits for the cursor to arrive.
        game.press(UiAction.LEFT.mask)
        phase.playPhaseForcePressAButtonInRangeDisp()
        game.boot.frame()
        assertTrue(game.boot.loop.bmSt.cursor.isBetweenTiles, "the cursor is gliding")
        assertTrue(proc().idleCb !== phase.rangeDisplayIdleCb, "the callback was swapped")
        val range = proc().scrCur
        game.boot.frame()
        assertEquals(range, proc().scrCur, "no move between tiles")

        game.idle(60)
        assertTrue(game.hasMenu(), "the unit menu is open")
        val moved = game.boot.liveActiveUnit?.action?.moveCount
        assertEquals(1, moved, "the unit walked to the cursor's tile")
    }

    /** True when a walking figure of unit [id] is on the map. */
    private fun Game.hasFigure(id: Int): Boolean {
        val address = UnitTable.BLUE_ADDRESS + boot.units.unitOffset(id)
        // A free proc slot keeps its old state.
        return boot.engine.procs.any {
            it.script != null && (it.state as? MuProc)?.unitAddress == address
        }
    }

    /** A mod that puts every unit under the player's orders. */
    private object CommandEveryone : SelectionPolicy by VanillaSelectionPolicy {
        override fun selectionOf(
            unit: MapUnit?,
            phase: Faction,
            isPreparing: Boolean,
        ): Selection = if (unit == null) Selection.EMPTY else Selection.COMMAND
    }

    @Test
    fun `a unit that only a mod commands gets its walking figure`() {
        for (id in intArrayOf(ENEMY, 2)) {
            val game = game()
            val units = game.boot.units
            // Unit 2 is the player's own, asleep.
            if (id == 2) units.setUnitStatus(2, UnitStatus.SLEEP.id)
            var pick: PlayerIntent? = PlayerIntent.SelectTile(units.xPos(id), units.yPos(id))
            game.boot.cursorScheme.controls = object : CursorControls by VanillaCursorControls {
                override fun read(input: UiInput, fast: Boolean): PlayerIntent? =
                    pick?.also { pick = null } ?: VanillaCursorControls.read(input, fast)
            }
            game.boot.cursorScheme.selection = CommandEveryone
            game.idle(60)
            assertEquals(game.positionOf(id), game.cursor)
            assertTrue(!game.hasFigure(id), "no figure before the unit is picked up")

            game.tap(UiAction.CONFIRM.mask)
            val phase = checkNotNull(game.boot.playerPhase)
            val proc = checkNotNull(game.boot.engine.find(game.boot.playerPhaseScript))
            assertTrue(proc.idleCb === phase.rangeDisplayIdleCb, "the range shows")
            assertTrue(game.hasFigure(id), "unit $id has its figure")
        }
    }

    /** Sends the cursor to unit [id] and confirms on it. */
    private fun Game.pickUp(id: Int) {
        var pick: PlayerIntent? =
            PlayerIntent.SelectTile(boot.units.xPos(id), boot.units.yPos(id))
        boot.cursorScheme.controls = object : CursorControls by VanillaCursorControls {
            override fun read(input: UiInput, fast: Boolean): PlayerIntent? =
                pick?.also { pick = null } ?: VanillaCursorControls.read(input, fast)
        }
        idle(60)
        tap(UiAction.CONFIRM.mask)
    }

    /** The range squares on screen: the map layer they are drawn on. */
    private fun Game.squares(): ShortArray = boot.ui.env.hardware.mapBuffer(2).copyOf()

    /** True when unit [id] has a standing sprite (`Unit.pMapSpriteHandle`). */
    private fun Game.hasSprite(id: Int): Boolean {
        val handle = boot.units.unitOffset(id) + UNIT_SPRITE_HANDLE
        return (0 until 4).any { boot.units.bytes[handle + it].toInt() != 0 }
    }

    @Test
    fun `closing the stat screen leads back to the range it was opened from`() {
        for (id in intArrayOf(1, ENEMY)) {
            val game = game()
            val phase = checkNotNull(game.boot.playerPhase)
            fun proc() = checkNotNull(game.boot.engine.find(game.boot.playerPhaseScript))
            game.pickUp(id)
            assertTrue(proc().idleCb === phase.rangeDisplayIdleCb, "the range shows")
            val position = proc().scrCur
            val squares = game.squares()
            assertTrue(squares.any { it.toInt() != 0 }, "squares are drawn")

            game.tap(UiAction.INFO.mask)
            game.idle(60)
            assertNotEquals(position, proc().scrCur, "the stat screen of unit $id is open")
            game.tap(UiAction.CANCEL.mask)
            game.idle(60)

            assertTrue(proc().idleCb === phase.rangeDisplayIdleCb, "the range of $id is back")
            // The player's range and a watched range are different places in the script.
            assertEquals(position, proc().scrCur, "unit $id is back where it was")
            assertArrayEquals(squares, game.squares(), "the squares of $id")
            // The picked-up unit walks; the watched one stands, so it was redrawn in place.
            assertEquals(id == 1, game.hasFigure(id), "the figure of $id")
            assertEquals(id == ENEMY, game.hasSprite(id), "the sprite of $id")
            assertEquals(US_HIDDEN, game.boot.units.state(id) and US_HIDDEN)

            game.tap(UiAction.CANCEL.mask)
            assertEquals(0, game.boot.units.state(id) and US_HIDDEN, "put down again")
        }
    }

    @Test
    fun `a second reach is swapped to on the live player phase`() {
        val game = game()
        val phase = checkNotNull(game.boot.playerPhase)
        val bm = game.boot.loop.bmSt
        var dangerZones = 0
        phase.hooks.displayDangerZone = ProcFunc { dangerZones++ }
        // Both an attack and a staff reach, which no unit of the Prologue has.
        phase.hooks.getUnitWeaponUsabilityBits = { 3 }
        fun proc() = checkNotNull(game.boot.engine.find(game.boot.playerPhaseScript))
        game.pickUp(ENEMY)
        assertTrue(proc().idleCb === phase.rangeDisplayIdleCb, "the range shows")
        val watched = proc().scrCur
        val swaps = bm.swapActionRangeCount

        game.tap(UiAction.CONFIRM.mask)
        assertTrue(proc().idleCb === phase.rangeDisplayIdleCb, "the range is back")
        assertEquals(watched, proc().scrCur, "label 11")
        assertEquals(swaps + 1, bm.swapActionRangeCount)
        assertEquals(0, dangerZones)

        bm.gameStateBits = bm.gameStateBits or BM_FLAG_3
        game.tap(UiAction.CONFIRM.mask)
        assertTrue(proc().idleCb === phase.rangeDisplayIdleCb, "the range shows")
        assertNotEquals(watched, proc().scrCur, "label 12")
        assertEquals(swaps + 2, bm.swapActionRangeCount)
        assertEquals(1, dangerZones)

        game.tap(UiAction.CANCEL.mask)
        assertEquals(0, bm.gameStateBits and BM_FLAG_3, "the combined view is left")
    }

    @Test
    fun `a mod square rule draws the range on the booted game`() {
        val game = game()
        game.boot.cursorScheme.range = object : MoveRangePolicy by VanillaMoveRangePolicy {
            override fun squareOf(tiles: ReachTiles, x: Int, y: Int): ReachSquare =
                if (tiles.canWalkTo(x, y)) ReachSquare.STRIKE else ReachSquare.NONE
        }
        game.pickUp(1)
        val banks = game.squares().map { it.toInt() and 0xF000 }.toSet()
        assertEquals(setOf(0, STRIKE_BANK), banks, "walking reach in the striking colours")
    }

    @Test
    fun `a ballista trap reaches the destination rule of the booted game`() {
        val game = game()
        var sawBallista = false
        game.boot.cursorScheme.range = object : MoveRangePolicy by VanillaMoveRangePolicy {
            override fun canEndMoveOn(unit: MapUnit, tile: MoveTile): Boolean {
                sawBallista = tile.holdsBallista
                return VanillaMoveRangePolicy.canEndMoveOn(unit, tile)
            }
        }
        var pick: PlayerIntent? = null
        game.pickUp(1)
        game.boot.cursorScheme.controls = object : CursorControls by VanillaCursorControls {
            override fun read(input: UiInput, fast: Boolean): PlayerIntent? =
                pick?.also { pick = null } ?: VanillaCursorControls.read(input, fast)
        }
        fun aim(x: Int, y: Int) {
            pick = PlayerIntent.SelectTile(x, y)
            game.idle()
            assertEquals(x to y, game.cursor)
        }
        val units = game.boot.units
        units.setState(1, units.state(1) or US_IN_BALLISTA)
        val (x, y) = game.positionOf(1)
        val traps = checkNotNull(game.boot.mapTraps)
        traps.addTrap(x - 1, y, MapTraps.TRAP_BALLISTA, 0)
        // The unit mans a second ballista, which stands away from its way.
        val ridden = traps.addTrap(0, 0, MapTraps.TRAP_BALLISTA, 0)
        units.bytes[units.unitOffset(1) + UnitTable.OFF_BALLISTA] = ridden.toByte()

        aim(x - 1, y)
        game.tap(UiAction.CONFIRM.mask)
        assertTrue(sawBallista, "the trap's tile holds a ballista")
        game.idle(60)
        assertTrue(!game.hasMenu(), "a rider cannot drive onto another ballista")

        aim(x, y - 1)
        game.press(UiAction.CONFIRM.mask)
        assertTrue(!sawBallista, "the other tile holds none")
        game.idle(90)
        assertTrue(game.hasMenu(), "the unit walked there")
        assertEquals(x to y - 1, traps.x(ridden) to traps.y(ridden), "its ballista came along")
        assertEquals(x - 1 to y, traps.x(0) to traps.y(0), "the other one stayed")
    }

    /**
     * Walks the first unit two tiles to the left in the booted game, [setUp] made once its
     * range shows.
     */
    private fun walkLeft(setUp: Game.(x: Int, y: Int) -> kotlin.Unit): Game {
        val game = game()
        game.pickUp(1)
        val (x, y) = game.positionOf(1)
        var pick: PlayerIntent? = null
        game.boot.cursorScheme.controls = object : CursorControls by VanillaCursorControls {
            override fun read(input: UiInput, fast: Boolean): PlayerIntent? =
                pick?.also { pick = null } ?: VanillaCursorControls.read(input, fast)
        }
        for (step in 1..2) {
            pick = PlayerIntent.SelectTile(x - step, y)
            game.idle()
        }
        assertEquals(x - 2 to y, game.cursor)
        game.setUp(x, y)
        game.tap(UiAction.CONFIRM.mask)
        game.idle(90)
        return game
    }

    @Test
    fun `hidden units and traps cut short a walk in the booted game`() {
        var start = 0
        fun hide(bits: Int, column: Int, classId: Int? = null): Game =
            walkLeft { x, y ->
                start = x
                boot.battleBmMap.hidden[y, x - column] = bits
                if (classId != null) boot.units.setClass(1, classId)
            }
        fun Game.walked() = start - positionOf(1).first

        val clear = walkLeft { x, _ -> start = x }
        assertEquals(2, clear.walked())
        assertTrue(clear.hasMenu(), "the unit menu is open")

        val bumped = hide(HIDDEN_UNIT, column = 2)
        assertEquals(1, bumped.walked(), "the tile before the unit")
        assertTrue(!bumped.hasMenu(), "a stopped unit gets no menu")

        val trapped = hide(HIDDEN_TRAP, column = 1)
        assertEquals(1, trapped.walked(), "the trap's tile")
        assertTrue(!trapped.hasMenu(), "a stopped unit gets no menu")

        val thief = hide(HIDDEN_TRAP, column = 1, classId = CLASS_THIEF)
        assertEquals(2, thief.walked(), "a thief passes the trap")
        assertTrue(thief.hasMenu(), "the unit menu is open")
    }

    @Test
    fun `a carried unit arrives with its carrier`() {
        val game = walkLeft { _, _ ->
            boot.units.setState(1, boot.units.state(1) or UnitTable.US_RESCUING)
            boot.units.setRescue(1, 2)
        }
        assertEquals(game.positionOf(1), game.positionOf(2))
        assertTrue(game.hasMenu(), "the unit menu is open")
    }

    @Test
    fun `mod range rules drive the booted game`() {
        val vanilla = game()
        vanilla.pickUp(1)
        val armed = vanilla.squares()

        val game = game()
        var isAllowed = false
        game.boot.cursorScheme.range = object : MoveRangePolicy by VanillaMoveRangePolicy {
            override fun showsAttackReach(unit: MapUnit, canAttack: Boolean): Boolean = false

            override fun canEndMoveOn(unit: MapUnit, tile: MoveTile): Boolean = isAllowed
        }
        game.pickUp(1)
        val moveOnly = game.squares()
        assertTrue(
            moveOnly.count { it.toInt() != 0 } < armed.count { it.toInt() != 0 },
            "no attack squares",
        )

        game.tap(UiAction.CONFIRM.mask)
        assertTrue(!game.hasMenu(), "the mod refuses the destination")
        isAllowed = true
        game.tap(UiAction.CONFIRM.mask)
        game.idle(60)
        assertTrue(game.hasMenu(), "the unit menu is open")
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

        /** The first enemy of the Prologue and an unused enemy slot. */
        const val ENEMY = 0x81
        const val EMPTY_SLOT = 0xB2

        /** `Unit.state` bits (`include/bmunit.h`). */
        const val US_HIDDEN = 1 shl 0
        const val US_UNSELECTABLE = 1 shl 1
        const val US_DEAD = 1 shl 2
        const val US_HAS_MOVED = 1 shl 6
        const val US_IN_BALLISTA = 1 shl 11
        const val US_BIT16 = 1 shl 16

        /** `BM_FLAG_3`: the enemies' reach shows together. */
        const val STRIKE_BANK = 0x5000
        const val BM_FLAG_3 = 1 shl 3

        /** `gClassData`, its entry size and `pClassData`'s offset in a unit. */
        const val CLASS_TABLE = 0x08807164
        const val CLASS_SIZE = 0x54
        const val CLASS_POINTER = 4
        const val UNIT_SPRITE_HANDLE = 0x3C

        const val CLASS_GORGONEGG2 = 0x34
        const val CLASS_GORGONEGG = 0x62
        const val CLASS_TENT = 0x79
        const val CLASS_THIEF = 0x0D

        /** `gBmMapHidden` bits. */
        const val HIDDEN_UNIT = 1 shl 0
        const val HIDDEN_TRAP = 1 shl 1
    }
}
