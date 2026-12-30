package fe8.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class UiKitTest {
    @Test
    fun `input tracker detects edges and applies 12-4 auto-repeat timing`() {
        val tracker = UiInputTracker(repeatDelay = 12, repeatInterval = 4)

        // Frame 0: initial press triggers pressed + repeated + held.
        val down = tracker.updateMask(UiAction.DOWN.mask)
        assertTrue(down.isHeld(UiAction.DOWN))
        assertTrue(down.isPressed(UiAction.DOWN))
        assertTrue(down.isRepeated(UiAction.DOWN))
        assertFalse(down.isReleased(UiAction.DOWN))
        assertTrue(down.hasDirectionRepeat)

        // Next 11 frames: held only, no repeat yet.
        for (i in 0 until 11) {
            val f = tracker.updateMask(UiAction.DOWN.mask)
            assertTrue(f.isHeld(UiAction.DOWN))
            assertFalse(f.isPressed(UiAction.DOWN))
            assertFalse(f.isRepeated(UiAction.DOWN))
        }

        // Frame 12: first repeat fires.
        assertTrue(tracker.updateMask(UiAction.DOWN.mask).isRepeated(UiAction.DOWN))

        // Next 3 frames quiet, 4th frame repeats again.
        for (i in 0 until 3) {
            assertFalse(tracker.updateMask(UiAction.DOWN.mask).isRepeated(UiAction.DOWN))
        }
        assertTrue(tracker.updateMask(UiAction.DOWN.mask).isRepeated(UiAction.DOWN))

        // Release sets released mask cleanly and clears held/repeated.
        val up = tracker.updateMask(0)
        assertFalse(up.isHeld(UiAction.DOWN))
        assertTrue(up.isReleased(UiAction.DOWN))
        assertFalse(up.isRepeated(UiAction.DOWN))
    }

    @Test
    fun `input tracker exposes optional pointer tap coordinates`() {
        val tracker = UiInputTracker()
        val tap = tracker.updateMask(0, pointerX = 64, pointerY = 92)
        assertTrue(tap.pointerTapped)
        assertEquals(64, tap.pointerX)
        assertEquals(92, tap.pointerY)

        val idle = tracker.updateMask(0)
        assertFalse(idle.pointerTapped)
        assertEquals(UiInput.NO_POINTER, idle.pointerX)
    }

    @Test
    fun `screen stack manages lifecycle transitions and overlay render order`() {
        val events = mutableListOf<String>()
        val rendered = mutableListOf<String>()

        class RecordingScreen(
            val id: String,
            override val isOverlay: Boolean = false,
            var next: ScreenTransition = ScreenTransition.None,
        ) : Screen {
            override fun onEnter(context: UiContext) { events += "$id:enter" }
            override fun onExit(context: UiContext) { events += "$id:exit" }
            override fun onSuspend(context: UiContext) { events += "$id:suspend" }
            override fun onResume(context: UiContext) { events += "$id:resume" }
            override fun update(input: UiInput, context: UiContext): ScreenTransition {
                val out = next
                next = ScreenTransition.None
                return out
            }
            override fun render(renderer: SceneRenderer, context: UiContext) {
                rendered += id
            }
        }

        val stack = ScreenStack()
        val base = RecordingScreen("base")
        val dialog = RecordingScreen("dialog", isOverlay = true)
        val full = RecordingScreen("full")

        stack.push(base)
        assertEquals(1, stack.depth)
        assertSame(base, stack.top)

        base.next = ScreenTransition.Push(dialog)
        stack.update(UiInput())
        assertEquals(2, stack.depth)
        assertEquals(listOf("base:enter", "base:suspend", "dialog:enter"), events)

        // Overlay renders base first, then dialog on top.
        rendered.clear()
        stack.render(NoOpSceneRenderer)
        assertEquals(listOf("base", "dialog"), rendered)

        // Popping dialog resumes base.
        dialog.next = ScreenTransition.Pop
        stack.update(UiInput())
        assertSame(base, stack.top)
        assertEquals(listOf("base:enter", "base:suspend", "dialog:enter", "dialog:exit", "base:resume"), events)

        // Non-overlay replaces render root cleanly.
        base.next = ScreenTransition.Push(full)
        stack.update(UiInput())
        rendered.clear()
        stack.render(NoOpSceneRenderer)
        assertEquals(listOf("full"), rendered)
        assertEquals(2, stack.context.clock - 1) // 3 updates total
    }

    @Test
    fun `hand cursor glides smoothly, snaps after hide, bobs, and supports frozen mode`() {
        val cursor = HandCursor()
        cursor.moveTo(x = 100, y = 40, clock = 10)
        assertEquals(100, cursor.smoothX)
        assertEquals(40, cursor.smoothY)

        // Consecutive frame glides halfway from 100 -> 140 => 120.
        cursor.moveTo(x = 140, y = 60, clock = 11)
        assertEquals(120, cursor.smoothX)
        assertEquals(50, cursor.smoothY)
        val bob11 = HandCursorAsset.DEFAULT_BOB_OFFSETS[11]
        assertEquals(120 + bob11 - HandCursor.ACTIVE_OFFSET_X, cursor.drawnX(11))

        // Skipping a clock frame snaps directly to the target.
        cursor.moveTo(x = 200, y = 80, clock = 15)
        assertEquals(200, cursor.smoothX)
        assertEquals(80, cursor.smoothY)

        // Hide resets smoothing.
        cursor.hide()
        assertFalse(cursor.visible)
        cursor.moveTo(x = 30, y = 20, clock = 16)
        assertEquals(30, cursor.smoothX)

        // Frozen hand sits motionless at targetX - 12.
        cursor.showFrozen(x = 50, y = 72)
        assertTrue(cursor.frozen)
        assertEquals(50 - HandCursor.FROZEN_OFFSET_X, cursor.drawnX(0))
        assertEquals(50 - HandCursor.FROZEN_OFFSET_X, cursor.drawnX(16))
        assertEquals(72, cursor.drawnY())
    }

    @Test
    fun `screen fade steps between 0 and 16 and honors tick interval`() {
        val fade = ScreenFade()
        fade.startFadeOut(FadeTarget.BLACK, stepPerTick = 4, tickInterval = 2)
        assertEquals(0, fade.level)
        assertTrue(fade.isFadingOut)

        fade.step() // interval tick 1
        assertEquals(0, fade.level)
        fade.step() // interval tick 2 -> +4
        assertEquals(4, fade.level)

        repeat(6) { fade.step() }
        assertEquals(16, fade.level)
        assertTrue(fade.isDone)
        assertEquals(FadeTarget.BLACK, fade.target)

        fade.startFadeIn(FadeTarget.WHITE, stepPerTick = 8, tickInterval = 1)
        assertEquals(16, fade.level)
        fade.step()
        assertEquals(8, fade.level)
        fade.step()
        assertEquals(0, fade.level)
        assertTrue(fade.isDone)
        assertEquals(FadeTarget.NONE, fade.target)
    }

    @Test
    fun `window and item list support bounds checking and hit-testing`() {
        val window = UiWindow(tileX = 1, tileY = 8, widthTiles = 14, heightTiles = 12)
        assertTrue(window.containsPixel(8, 64))
        assertTrue(window.containsPixel(119, 159))
        assertFalse(window.containsPixel(7, 64))
        assertFalse(window.containsPixel(120, 159))

        val list = ItemList(xPx = 16, yPx = 72, widthPx = 92, maxRows = 5, rowHeightPx = 16)
        list.setRow(0, itemId = 1, name = "A", uses = 40, iconId = 0, usable = true)
        list.setRow(1, itemId = 2, name = "B", uses = 20, iconId = 1, usable = false)
        assertEquals(2, list.count)
        assertEquals(0, list.hitTestRow(20, 76))
        assertEquals(1, list.hitTestRow(80, 92))
        assertEquals(-1, list.hitTestRow(20, 108, allowEmptySlot = false))
        assertEquals(2, list.hitTestRow(20, 108, allowEmptySlot = true))

        list.setSelectedIndex(1)
        assertFalse(list.row(0).selected)
        assertTrue(list.row(1).selected)
        list.clear()
        assertEquals(0, list.count)
        assertTrue(list.row(0).isEmpty)
    }

    private object NoOpSceneRenderer : SceneRenderer {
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
}
