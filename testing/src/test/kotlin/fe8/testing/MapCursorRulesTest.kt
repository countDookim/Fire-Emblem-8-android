package fe8.testing

import fe8.domain.map.CursorArea
import fe8.domain.map.CursorPolicy
import fe8.domain.map.MapCursorState
import fe8.domain.map.PlayerIntent
import fe8.domain.map.VanillaCameraPolicy
import fe8.domain.map.VanillaCursorPolicy
import fe8.domain.map.glide
import fe8.domain.map.steer
import fe8.game.Fe8Boot
import fe8.game.RomView
import fe8.game.bm.BmSt
import fe8.ui.UiAction
import fe8.ui.UiInput
import fe8.ui.UiInputTracker
import fe8.ui.map.CursorControls
import fe8.ui.map.CursorScheme
import fe8.ui.map.MapCursorController
import fe8.ui.map.VanillaCursorControls
import gba.core.sram.SaveStorage
import gba.testkit.AllocationMeter
import gba.testkit.ReferenceData
import gbafe.core.rng.RngService
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Behavior of the modern map cursor ([MapCursorState], [VanillaCursorControls],
 * [MapCursorController]) and of mod controls and rules driving the booted game. Vanilla parity
 * against mGBA is covered by the cursor differential tests.
 */
class MapCursorRulesTest {
    private val assets = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
    )

    /** A 15x10 map whose shown range is the columns up to [reach]. */
    private class Area(var reach: Int = 14) : CursorArea {
        override val width: Int = 15
        override val height: Int = 10
        override var isRangeShown: Boolean = false

        override fun isInRange(x: Int, y: Int): Boolean = x <= reach
    }

    private fun cursorAt(x: Int, y: Int) = MapCursorState().apply {
        tileX = x
        tileY = y
        previousTileX = x
        previousTileY = y
        targetX = x * 16
        targetY = y * 16
        pixelX = targetX
        pixelY = targetY
    }

    private fun MapCursorState.step(
        dx: Int,
        dy: Int,
        area: CursorArea = Area(),
        isNewPress: Boolean = true,
    ) = steer(PlayerIntent.StepCursor(dx, dy, isNewPress), area, VanillaCursorPolicy)

    @Test
    fun `every D-pad combination steps like the original table`() {
        // The offsets the game gives each right, left, up, down bit pattern.
        val dx = intArrayOf(0, 1, -1, 0, 0, 1, -1, 0, 0, 1, -1, 0, 0, 0, 0, 0)
        val dy = intArrayOf(0, 0, 0, 0, -1, -1, -1, 0, 1, 1, 1, 0, 0, 0, 0, 0)
        val tracker = UiInputTracker()
        for (bits in 0..15) {
            tracker.reset()
            val input = tracker.updateMask(bits shl 4)
            val step = VanillaCursorControls.read(input, fast = false) as PlayerIntent.StepCursor
            assertEquals(dx[bits] to dy[bits], step.dx to step.dy, "pattern $bits")
            assertTrue(step.isNewPress, "pattern $bits")
        }
    }

    @Test
    fun `a hurried cursor reads the pulsed buttons`() {
        val input = pulsedNotRepeated(UiAction.RIGHT.mask or UiAction.CANCEL.mask)
        assertTrue(VanillaCursorControls.wantsFastCursor(input))
        val fast = VanillaCursorControls.read(input, fast = true) as PlayerIntent.StepCursor
        assertEquals(1, fast.dx)
        assertFalse(fast.isNewPress)
        val slow = VanillaCursorControls.read(input, fast = false) as PlayerIntent.StepCursor
        assertEquals(0, slow.dx)
    }

    /** The third frame of holding [keys]: all of them are pulsed again and none repeats yet. */
    private fun pulsedNotRepeated(keys: Int): UiInput {
        val tracker = UiInputTracker()
        tracker.updateMask(keys)
        tracker.updateMask(keys)
        return tracker.updateMask(keys).also {
            assertEquals(keys to 0, it.pulsed to it.repeated)
        }
    }

    @Test
    fun `holding B does not hurry the cursor between half tiles`() {
        val bm = BmSt()
        val cursor = bm.cursor.apply {
            tileX = 2
            previousTileX = 2
            targetX = 32
            pixelX = 32
        }
        val controller = MapCursorController(cursor, bm, Area(), CursorScheme())
        val tracker = UiInputTracker()
        // A step at normal speed leaves the picture between two half tile lines.
        controller.update(tracker.updateMask(UiAction.RIGHT.mask), VanillaCameraPolicy)
        assertEquals(3 to 36, cursor.tileX to cursor.pixelX)
        val hurried = UiAction.RIGHT.mask or UiAction.CANCEL.mask
        controller.update(pulsedNotRepeated(hurried), VanillaCameraPolicy)
        assertEquals(3 to 40, cursor.tileX to cursor.pixelX)
        // On the half tile line B takes effect. Nothing is pulsed on this frame.
        tracker.reset()
        tracker.updateMask(hurried)
        controller.update(tracker.updateMask(hurried), VanillaCameraPolicy)
        assertEquals(3 to 48, cursor.tileX to cursor.pixelX)
    }

    @Test
    fun `a held direction stops at the range edge until pressed again`() {
        val area = Area(reach = 5).also { it.isRangeShown = true }
        val cursor = cursorAt(5, 4)
        assertFalse(cursor.step(1, 0, area, isNewPress = false))
        assertEquals(5, cursor.tileX)
        assertEquals(80, cursor.targetX)
        cursor.step(1, 0, area, isNewPress = true)
        assertEquals(6, cursor.tileX)
        // Outside the range the held direction carries on.
        cursor.step(1, 0, area, isNewPress = false)
        assertEquals(7, cursor.tileX)
        area.isRangeShown = false
        val free = cursorAt(5, 4)
        free.step(1, 0, area, isNewPress = false)
        assertEquals(6, free.tileX)
    }

    @Test
    fun `a held direction clicks on every other tile`() {
        val cursor = cursorAt(2, 2)
        val sounds = List(4) { cursor.step(1, 0) }
        assertEquals(listOf(true, false, true, false), sounds)
        assertFalse(cursor.step(0, 0))
    }

    @Test
    fun `a step off the map is dropped on that axis only`() {
        val cursor = cursorAt(14, 2)
        cursor.step(1, 1)
        assertEquals(14 to 3, cursor.tileX to cursor.tileY)
        assertEquals(224 to 48, cursor.targetX to cursor.targetY)
        assertFalse(cursorAt(14, 2).step(1, 0))
    }

    @Test
    fun `a selected tile becomes the target at once, off-map tiles are ignored`() {
        val cursor = cursorAt(2, 2)
        cursor.steer(PlayerIntent.SelectTile(9, 7), Area(), VanillaCursorPolicy)
        assertEquals(9 to 7, cursor.tileX to cursor.tileY)
        assertEquals(144 to 112, cursor.targetX to cursor.targetY)
        assertEquals(32 to 32, cursor.pixelX to cursor.pixelY)
        cursor.steer(PlayerIntent.SelectTile(15, 0), Area(), VanillaCursorPolicy)
        assertEquals(9 to 7, cursor.tileX to cursor.tileY)
    }

    @Test
    fun `the cursor picture never overshoots its tile`() {
        val cursor = cursorAt(0, 0).apply { targetX = 16 }
        val frames = List(4) {
            cursor.glide(6)
            cursor.pixelX
        }
        assertEquals(listOf(6, 12, 16, 16), frames)
    }

    @Test
    fun `the suspend state keeps the move sound flag`() {
        val bm = BmSt().also { it.gameStateBits = 0x06 }
        assertTrue(bm.cursor.moveSoundPlayed)
        val bytes = ByteArray(BmSt.SIZE)
        bm.encode(bytes, 0)
        val restored = BmSt().also { it.decode(bytes, 0) }
        assertEquals(0x06, restored.gameStateBits)
        assertTrue(restored.cursor.moveSoundPlayed)
        restored.cursor.moveSoundPlayed = false
        assertEquals(0x02, restored.gameStateBits)
    }

    private class Image(private val image: ByteArray) : SaveStorage {
        override fun load(dest: ByteArray): Boolean {
            image.copyInto(dest)
            return true
        }

        override fun store(src: ByteArray) {}
    }

    @Test
    fun `mod controls and rules drive the cursor of the booted game`() {
        val ref = ReferenceData.fromEnvironment()
        assumeTrue(ref.available && File(assets, "baserom.gba").isFile, "reference data / ROM")
        var frame = 0
        var playing = false
        var buttons = 0
        val boot = Fe8Boot(
            RomView.ofRom(File(assets, "baserom.gba").readBytes()),
            { if (playing) buttons else if (frame % 20 in 5..8) 1 else 0 },
            RngService(),
            saveStorage = Image(ref.run("ram_trace_prologue_resume").sram("s01001")),
        )
        fun idle() = boot.engine.find(boot.playerPhaseScript)?.scrCur == IDLE_POSITION
        while (!idle()) {
            boot.frame()
            check(++frame < 3000) { "the boot never reached the idle player phase" }
        }
        playing = true
        val bm = boot.loop.bmSt
        val x = if (bm.playerCursorX > 3) bm.playerCursorX - 3 else bm.playerCursorX + 3
        val y = bm.playerCursorY
        var tap: PlayerIntent? = PlayerIntent.SelectTile(x, y)
        var seen = emptyList<Int>()
        boot.cursorScheme.controls = object : CursorControls {
            override fun wantsFastCursor(input: UiInput): Boolean = false

            override fun read(input: UiInput, fast: Boolean): PlayerIntent? {
                seen = listOf(
                    input.held,
                    input.pressed,
                    input.repeated,
                    input.released,
                    input.pulsed,
                )
                return tap.also { tap = null }
            }
        }
        boot.cursorScheme.policy = object : CursorPolicy by VanillaCursorPolicy {
            override fun glideSpeed(fast: Boolean): Int = 16
        }
        val startX = bm.playerCursorDisplayX
        boot.frame()
        assertEquals(x, bm.playerCursorX)
        assertEquals(16, kotlin.math.abs(bm.playerCursorDisplayX - startX))
        repeat(3) { boot.frame() }
        assertEquals(x * 16 to y * 16, bm.playerCursorDisplayX to bm.playerCursorDisplayY)
        // The controls read the pad's held, pressed, repeated, released and pulsed buttons.
        val right = UiAction.RIGHT.mask
        buttons = right
        boot.frame()
        assertEquals(listOf(right, right, right, 0, right), seen)
        boot.frame()
        assertEquals(listOf(right, 0, 0, 0, 0), seen)
        boot.frame()
        assertEquals(listOf(right, 0, 0, 0, right), seen)
        buttons = 0
        boot.frame()
        assertEquals(listOf(0, 0, 0, right, 0), seen)
    }

    @Test
    @Tag("serial")
    fun `steering the cursor allocates nothing per frame`() {
        if (!AllocationMeter.supported) return
        val bm = BmSt()
        val controller = MapCursorController(bm.cursor, bm, Area(), CursorScheme())
        val tracker = UiInputTracker()
        var sink = 0
        var frame = 0
        val bytes = AllocationMeter.measureMin(warmup = 200, iterations = 100) {
            repeat(64) {
                val keys = if (frame++ % 32 < 16) 1 shl 4 else 1 shl 5
                val input = tracker.updateMask(keys or UiAction.CANCEL.mask)
                if (controller.update(input, VanillaCameraPolicy)) sink++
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
