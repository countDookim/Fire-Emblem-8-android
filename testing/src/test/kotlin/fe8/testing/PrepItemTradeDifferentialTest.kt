package fe8.testing

import fe8.data.loader.RomGameDatabaseLoader
import fe8.domain.GameUnit
import fe8.domain.ItemStack
import fe8.domain.prep.TradeLogic
import fe8.domain.prep.TradeOutcome
import fe8.domain.prep.TradePanel
import fe8.domain.prep.TradeRules
import fe8.domain.prep.TradeState
import fe8.game.RomView
import fe8.ui.FadeTarget
import fe8.ui.PortraitFacing
import fe8.ui.SceneRenderer
import fe8.ui.ScreenStack
import fe8.ui.ScreenTransition
import fe8.ui.TextColor
import fe8.ui.UiAction
import fe8.ui.UiAudioSink
import fe8.ui.UiContext
import fe8.ui.UiInputTracker
import fe8.ui.UiSound
import fe8.ui.WindowStyle
import fe8.ui.prep.PrepItemTradeScreen
import gba.testkit.AllocationMeter
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/**
 * Behavioral differential test for `MOD-4` (`PrepItemTradeScreen` + `TradeLogic`) over
 * `ram_trace_prep_items_trade` (`f02029` -> `f02105`) using [GbaStateCodec].
 */
class PrepItemTradeDifferentialTest {
    private val assets = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
    )
    private val romFile = File(assets, "baserom.gba")
    private val runDir: Path = Path.of(assets.path, "reference/out/ram_trace_prep_items_trade")

    private fun assumeInputs() {
        assumeTrue(
            romFile.isFile && Files.isDirectory(runDir),
            "reference data / ROM not present",
        )
    }

    private class NoOpRenderer : SceneRenderer {
        override fun beginFrame(backdropArgb: Int) {}
        override fun drawWindow(
            tileX: Int,
            tileY: Int,
            widthTiles: Int,
            heightTiles: Int,
            style: WindowStyle,
            windowColor: Int,
        ) {}
        override fun clearContentRect(tileX: Int, tileY: Int, widthTiles: Int, heightTiles: Int) {}
        override fun drawText(
            xPx: Int,
            yPx: Int,
            text: String,
            color: TextColor,
            rightAlign: Boolean,
            maxWidthPx: Int,
        ) {}
        override fun drawNumberOrBlank(rightXpx: Int, yPx: Int, value: Int, color: TextColor) {}
        override fun drawIcon(xPx: Int, yPx: Int, iconId: Int, paletteBank: Int) {}
        override fun drawHighlightBar(xPx: Int, yPx: Int, widthPx: Int, heightPx: Int) {}
        override fun drawPortrait(
            slot: Int,
            portraitId: Int,
            centerX: Int,
            topY: Int,
            facing: PortraitFacing,
            priority: Int,
        ) {}
        override fun drawHandCursor(xPx: Int, yPx: Int, priority: Int) {}
        override fun setFade(target: FadeTarget, level: Int) {}
        override fun endFrame() {}
        override fun measureTextWidth(text: String): Int = text.length * 6
    }

    private fun tap(stack: ScreenStack, tracker: UiInputTracker, action: UiAction) {
        stack.update(tracker.updateMask(action.mask))
        stack.update(tracker.updateMask(0))
    }

    private fun tap(
        screen: PrepItemTradeScreen,
        tracker: UiInputTracker,
        context: UiContext,
        action: UiAction,
    ): ScreenTransition {
        val result = screen.update(tracker.updateMask(action.mask), context)
        screen.update(tracker.updateMask(0), context)
        return result
    }

    private class RecordingRenderer : SceneRenderer {
        val portraits = mutableListOf<String>()
        val windows = mutableListOf<String>()
        val texts = mutableListOf<String>()
        val icons = mutableListOf<String>()
        val hands = mutableListOf<String>()
        val highlights = mutableListOf<String>()

        override fun beginFrame(backdropArgb: Int) {
            portraits.clear()
            windows.clear()
            texts.clear()
            icons.clear()
            hands.clear()
            highlights.clear()
        }

        override fun drawWindow(
            tileX: Int,
            tileY: Int,
            widthTiles: Int,
            heightTiles: Int,
            style: WindowStyle,
            windowColor: Int,
        ) {
            windows += "$tileX,$tileY,$widthTiles,$heightTiles"
        }

        override fun clearContentRect(tileX: Int, tileY: Int, widthTiles: Int, heightTiles: Int) {}

        override fun drawText(
            xPx: Int,
            yPx: Int,
            text: String,
            color: TextColor,
            rightAlign: Boolean,
            maxWidthPx: Int,
        ) {
            texts += "$xPx,$yPx,$text"
        }

        override fun drawNumberOrBlank(rightXpx: Int, yPx: Int, value: Int, color: TextColor) {}

        override fun drawIcon(xPx: Int, yPx: Int, iconId: Int, paletteBank: Int) {
            icons += "$xPx,$yPx,$iconId"
        }

        override fun drawHighlightBar(xPx: Int, yPx: Int, widthPx: Int, heightPx: Int) {
            highlights += "$xPx,$yPx,$widthPx,$heightPx"
        }

        override fun drawPortrait(
            slot: Int,
            portraitId: Int,
            centerX: Int,
            topY: Int,
            facing: PortraitFacing,
            priority: Int,
        ) {
            portraits += "$slot,$portraitId,$centerX,$topY,$facing"
        }

        override fun drawHandCursor(xPx: Int, yPx: Int, priority: Int) {
            hands += "$xPx,$yPx"
        }

        override fun setFade(target: FadeTarget, level: Int) {}
        override fun endFrame() {}
        override fun measureTextWidth(text: String): Int = text.length * 6
    }

    @Test
    fun `matches mGBA item swap compaction and cursor flow via GbaStateCodec`() {
        assumeInputs()
        val romBytes = romFile.readBytes()
        val rom = RomView.ofRom(romBytes)
        val db = RomGameDatabaseLoader.load(romBytes)
        val beforeBytes = Files.readAllBytes(runDir.resolve("f02029.ewram.bin"))
        val afterBytes = Files.readAllBytes(runDir.resolve("f02105.ewram.bin"))

        val unitA = GbaStateCodec.decodeUnit(beforeBytes, unitId = 1, rom = rom)
        val unitB = GbaStateCodec.decodeUnit(beforeBytes, unitId = 3, rom = rom)
        val expectedA = GbaStateCodec.decodeUnit(afterBytes, unitId = 1, rom = rom)
        val expectedB = GbaStateCodec.decodeUnit(afterBytes, unitId = 3, rom = rom)

        val sounds = mutableListOf<UiSound>()
        val context = UiContext(audio = UiAudioSink { sounds += it })
        val stack = ScreenStack(context)
        val screen = PrepItemTradeScreen(unitA, unitB, db)
        val tracker = UiInputTracker()
        val renderer = RecordingRenderer()

        stack.push(screen)
        assertEquals(TradePanel.LEFT, screen.state.cursorPanel)
        assertEquals(0, screen.state.cursorSlot)
        assertFalse(screen.state.hasSelection)

        stack.render(renderer)
        assertEquals(2, renderer.windows.size)
        assertEquals(2, renderer.portraits.size)
        assertTrue(renderer.portraits[0].endsWith("64,-4,LEFT"))
        assertTrue(renderer.portraits[1].endsWith("174,-4,RIGHT"))
        assertEquals(1, renderer.hands.size, "only active hand before selection")
        assertEquals(unitA.inventory.count + unitB.inventory.count, renderer.icons.size)
        val leftDef = db.character(unitA.characterId)!!.id
        val rightDef = db.character(unitB.characterId)!!.id
        val expectedLeftX = (48 - renderer.measureTextWidth(leftDef)) / 2
        val expectedRightX = 192 + (48 - renderer.measureTextWidth(rightDef)) / 2
        assertTrue(
            renderer.texts.contains("$expectedLeftX,0,$leftDef"),
            "expected left unit name '$leftDef' centered at ($expectedLeftX,0), got " +
                "${renderer.texts}",
        )
        assertTrue(
            renderer.texts.contains("$expectedRightX,0,$rightDef"),
            "expected right unit name '$rightDef' centered at ($expectedRightX,0), got " +
                "${renderer.texts}",
        )

        // Press A on left slot 0 -> selects slot 0, jumps cursor to right empty slot (3).
        tap(stack, tracker, UiAction.CONFIRM)
        assertEquals(TradePanel.LEFT, screen.state.selectedPanel)
        assertEquals(0, screen.state.selectedSlot)
        assertEquals(TradePanel.RIGHT, screen.state.cursorPanel)
        assertEquals(3, screen.state.cursorSlot)
        assertEquals(UiSound.CONFIRM, sounds.last())

        // Both active and frozen cursors should now be drawn.
        stack.render(renderer)
        assertEquals(2, renderer.hands.size, "frozen + active hand during selection")

        // Press A on right empty slot -> swaps and compacts to match mGBA f02105 exactly.
        tap(stack, tracker, UiAction.CONFIRM)
        assertEquals(itemsOf(expectedA), itemsOf(unitA))
        assertEquals(itemsOf(expectedB), itemsOf(unitB))
        assertNull(screen.state.selectedPanel)
        assertEquals(TradeState.NO_SLOT, screen.state.selectedSlot)
        assertEquals(TradePanel.LEFT, screen.state.cursorPanel)
        assertEquals(0, screen.state.cursorSlot)

        // Press B -> exits cleanly via ScreenTransition.Pop.
        tap(stack, tracker, UiAction.CANCEL)
        assertTrue(stack.isEmpty)
        assertEquals(UiSound.CANCEL, sounds.last())
    }

    @Test
    fun `covers swap rejection cancel selection help box wrap and direct touch`() {
        assumeInputs()
        val romBytes = romFile.readBytes()
        val rom = RomView.ofRom(romBytes)
        val db = RomGameDatabaseLoader.load(romBytes)
        val beforeBytes = Files.readAllBytes(runDir.resolve("f02029.ewram.bin"))

        val unitA = GbaStateCodec.decodeUnit(beforeBytes, unitId = 1, rom = rom)
        val unitB = GbaStateCodec.decodeUnit(beforeBytes, unitId = 3, rom = rom)
        val initialItemsA = itemsOf(unitA)

        var rejected = 0
        val sounds = mutableListOf<UiSound>()
        val rules = object : TradeRules {
            override fun canSwap(
                unitA: GameUnit,
                slotA: Int,
                unitB: GameUnit,
                slotB: Int,
            ): Boolean = false
        }
        val context = UiContext(audio = UiAudioSink { sounds += it })
        val screen = PrepItemTradeScreen(
            unitA,
            unitB,
            db,
            rules = rules,
            onSwapRejected = { rejected++ },
        )
        val tracker = UiInputTracker()
        screen.onEnter(context)

        // Wrap UP from slot 0 on fresh press lands on last item (slot 2).
        assertEquals(ScreenTransition.None, tap(screen, tracker, context, UiAction.UP))
        assertEquals(2, screen.state.cursorSlot)
        assertEquals(UiSound.CURSOR_MOVE_VERTICAL, sounds.last())

        // Open help box with R, navigate with D-pad (never exposing trailing empty slot), close.
        tap(screen, tracker, context, UiAction.INFO)
        assertTrue(screen.state.helpBoxOpen)
        tap(screen, tracker, context, UiAction.DOWN)
        assertEquals(0, screen.state.cursorSlot, "DOWN wraps across non-empty items in help box")
        tap(screen, tracker, context, UiAction.RIGHT)
        assertEquals(TradePanel.RIGHT, screen.state.cursorPanel)
        assertEquals(0, screen.state.cursorSlot)
        tap(screen, tracker, context, UiAction.CANCEL)
        assertFalse(screen.state.helpBoxOpen)

        // Return to left panel, select slot 0, verify help box D-pad skips trailing empty slot.
        tap(screen, tracker, context, UiAction.LEFT)
        tap(screen, tracker, context, UiAction.CONFIRM)
        assertEquals(TradePanel.LEFT, screen.state.selectedPanel)
        assertEquals(0, screen.state.selectedSlot)
        assertEquals(TradePanel.RIGHT, screen.state.cursorPanel)
        assertEquals(unitB.inventory.count, screen.state.cursorSlot)

        // Attempt rejected swap, confirm inventory unchanged and ERROR played.
        tap(screen, tracker, context, UiAction.CONFIRM)
        assertEquals(1, rejected)
        assertEquals(UiSound.ERROR, sounds.last())
        assertEquals(initialItemsA, itemsOf(unitA))

        // Open help box on a non-empty slot while selection is active; DOWN stays on non-empty.
        tap(screen, tracker, context, UiAction.UP)
        val lastRightItem = unitB.inventory.count - 1
        assertEquals(lastRightItem, screen.state.cursorSlot)
        tap(screen, tracker, context, UiAction.INFO)
        assertTrue(screen.state.helpBoxOpen)
        tap(screen, tracker, context, UiAction.DOWN)
        assertEquals(0, screen.state.cursorSlot, "help box must never expose trailing empty slot")
        tap(screen, tracker, context, UiAction.INFO)
        assertFalse(screen.state.helpBoxOpen)

        // Rejected pointer tap moves both the hand cursor and the highlight bar to the tapped slot.
        val renderer = RecordingRenderer()
        screen.update(tracker.updateMask(0, pointerX = 136, pointerY = 92), context)
        assertEquals(TradePanel.RIGHT, screen.state.cursorPanel)
        assertEquals(1, screen.state.cursorSlot)
        assertEquals(2, rejected)
        screen.render(renderer, context)
        assertTrue(
            renderer.highlights.any { it.startsWith("144,88,") },
            "highlight bar must follow tapped slot (144,88), got ${renderer.highlights}",
        )

        // Cancel selection returns cursor to picked slot (0) without exiting.
        val afterCancel = tap(screen, tracker, context, UiAction.CANCEL)
        assertEquals(ScreenTransition.None, afterCancel)
        assertNull(screen.state.selectedPanel)
        assertEquals(TradePanel.LEFT, screen.state.cursorPanel)
        assertEquals(0, screen.state.cursorSlot)

        // Direct touch selects slot 0 on left panel.
        screen.update(tracker.updateMask(0, pointerX = 24, pointerY = 76), context)
        assertEquals(TradePanel.LEFT, screen.state.selectedPanel)
        assertEquals(0, screen.state.selectedSlot)
        assertEquals(TradePanel.RIGHT, screen.state.cursorPanel)
    }

    @Test
    fun `empty left inventory starts on right panel and swap from empty source jumps back`() {
        val left = GameUnit(1, fe8.domain.Faction.BLUE)
        val right = GameUnit(3, fe8.domain.Faction.BLUE)
        right.inventory[0] = ItemStack.of(1, 20)

        val state = TradeState()
        TradeLogic.reset(state, left, right)
        assertEquals(TradePanel.RIGHT, state.cursorPanel)
        assertEquals(0, state.cursorSlot)

        assertEquals(TradeOutcome.SELECTED, TradeLogic.confirm(state))
        assertEquals(TradePanel.LEFT, state.cursorPanel)
        assertEquals(0, state.cursorSlot)

        assertEquals(TradeOutcome.SWAPPED, TradeLogic.confirm(state))
        assertEquals(ItemStack.of(1, 20), left.inventory[0])
        assertTrue(right.inventory.isEmpty)
        assertEquals(TradePanel.LEFT, state.cursorPanel)
        assertEquals(0, state.cursorSlot)
    }

    @Test
    @Tag("serial")
    fun `steady-state update and render allocate 0 bytes per frame`() {
        assumeInputs()
        val romBytes = romFile.readBytes()
        val rom = RomView.ofRom(romBytes)
        val db = RomGameDatabaseLoader.load(romBytes)
        val beforeBytes = Files.readAllBytes(runDir.resolve("f02029.ewram.bin"))
        val unitA = GbaStateCodec.decodeUnit(beforeBytes, unitId = 1, rom = rom)
        val unitB = GbaStateCodec.decodeUnit(beforeBytes, unitId = 3, rom = rom)
        val stack = ScreenStack(UiContext())
        val screen = PrepItemTradeScreen(unitA, unitB, db)
        val tracker = UiInputTracker()
        val renderer = NoOpRenderer()
        stack.push(screen)

        if (AllocationMeter.supported) {
            val idle = tracker.updateMask(0)
            val allocated = AllocationMeter.measureMin(warmup = 30, iterations = 10) {
                stack.update(idle)
                stack.render(renderer)
            }
            assertEquals(0L, allocated, "PrepItemTradeScreen steady state must allocate 0 B/frame")
        }
    }

    private fun itemsOf(unit: GameUnit): List<ItemStack> =
        (0 until unit.inventory.capacity).map { unit.inventory[it] }
}
