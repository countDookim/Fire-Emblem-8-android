package fe8.testing

import fe8.domain.BattleMapState
import fe8.domain.map.CameraGlide
import fe8.domain.map.CameraPolicy
import fe8.domain.map.MapAxis
import fe8.domain.map.VanillaCameraPolicy
import fe8.domain.map.followCursor
import fe8.game.bm.BmSt
import fe8.game.bm.CamMove
import gba.testkit.AllocationMeter
import gbafe.proc.ProcEngine
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/**
 * Behavior of the modern camera core ([CameraPolicy], [CameraGlide], [followCursor]) and of a
 * mod policy driving the live [CamMove] proc. Vanilla parity against mGBA is covered by the
 * camera, CamMove and cursor differential tests.
 */
class CameraPolicyTest {
    /** Keeps the focus near the middle of the view and glides 4 pixels a frame. */
    private object CenteringPolicy : CameraPolicy {
        override fun leadingMargin(axis: MapAxis): Int = axis.viewPixels / 2 - 8

        override fun trailingMargin(axis: MapAxis): Int = axis.viewPixels / 2 + 8

        override fun glideStep(index: Int): Int = 4
    }

    private fun bm(policy: CameraPolicy? = null) = BmSt().also {
        it.cameraMaxX = 160
        it.cameraMaxY = 160
        if (policy != null) it.cameraPolicy = policy
    }

    /** Runs a CamMove to map tile ([x], [y]) and records the camera x after every frame. */
    private fun glide(bm: BmSt, x: Int, y: Int): List<Int> {
        val engine = ProcEngine()
        val camMove = CamMove(engine, bm)
        assertTrue(camMove.ensureCameraOntoPosition(null, x, y))
        val frames = mutableListOf<Int>()
        while (engine.find(camMove.script) != null) {
            engine.run(engine.root(CamMove.PROC_TREE_3))
            frames += bm.cameraX
            check(frames.size < 500)
        }
        return frames
    }

    @Test
    fun `vanilla glide slows down as it arrives and lands on the target`() {
        val steps = ByteArray(CameraGlide.MAX_STEPS)
        val last = CameraGlide.planSteps(VanillaCameraPolicy, 24, steps)
        assertEquals(listOf(0, 1, 1, 2, 2, 3, 3, 4, 4, 4), steps.take(last + 1).map { it.toInt() })
        assertEquals(24, (1..last).sumOf { steps[it].toInt() })
        assertEquals(0, CameraGlide.position(from = 0, to = 80, remaining = 80, total = 80))
        assertEquals(60, CameraGlide.position(from = 0, to = 80, remaining = 20, total = 80))
    }

    @Test
    fun `a glide profile that cannot cover the distance is rejected`() {
        val stuck = object : CameraPolicy by VanillaCameraPolicy {
            override fun glideStep(index: Int): Int = 0
        }
        assertThrows(IllegalStateException::class.java) {
            CameraGlide.planSteps(stuck, 16, ByteArray(CameraGlide.MAX_STEPS))
        }
    }

    @Test
    fun `a mod policy changes where the camera move goes and how fast`() {
        val vanilla = bm()
        val vanillaFrames = glide(vanilla, 14, 0)
        assertEquals(14 * 16 - 176, vanilla.cameraX)

        val modded = bm(CenteringPolicy)
        val moddedFrames = glide(modded, 14, 0)
        assertEquals(14 * 16 - 128, modded.cameraX)
        // 96 pixels at 4 a frame: one setup frame, 24 steps, one closing frame.
        assertEquals(26, moddedFrames.size)
        assertTrue(moddedFrames.zipWithNext().all { (a, b) -> b - a in 0..4 }, "$moddedFrames")
        assertTrue(vanillaFrames.zipWithNext().any { (a, b) -> b - a > 4 }, "$vanillaFrames")
    }

    @Test
    fun `cursor follow scrolls by the step under the policy margins`() {
        val vanilla = bm()
        vanilla.followCursor(vanilla.cameraPolicy, focusX = 144, focusY = 64, step = 4)
        assertEquals(0 to 0, vanilla.cameraX to vanilla.cameraY)

        val modded = bm(CenteringPolicy)
        modded.followCursor(modded.cameraPolicy, focusX = 144, focusY = 64, step = 4)
        assertEquals(4 to 0, modded.cameraX to modded.cameraY)
        assertEquals(4, modded.stepScrollOffsetX)
        assertEquals(4, modded.stepScrollDeltaX)
    }

    @Test
    fun `cursor follow finishes a scroll up to the tile boundary`() {
        val camera = BattleMapState().also {
            it.cameraMaxX = 160
            it.cameraMaxY = 160
            it.cameraX = 20
            it.stepScrollOffsetX = 4
            it.stepScrollDeltaX = 4
        }
        repeat(5) { camera.followCursor(VanillaCameraPolicy, focusX = 96, focusY = 64, step = 4) }
        assertEquals(32, camera.cameraX)
        assertEquals(0, camera.stepScrollOffsetX)
    }

    @Test
    fun `suspend state round trips without replacing the policy`() {
        val bytes = ByteArray(BmSt.SIZE)
        bm().encode(bytes, 0)
        val restored = bm(CenteringPolicy).also { it.decode(bytes, 0) }
        assertTrue(restored.cameraPolicy === CenteringPolicy)
    }

    @Test
    @Tag("serial")
    fun `camera tracking allocates nothing per frame`() {
        if (!AllocationMeter.supported) return
        val bm = bm()
        val steps = ByteArray(CameraGlide.MAX_STEPS)
        var sink = 0
        val bytes = AllocationMeter.measureMin(warmup = 200, iterations = 100) {
            for (focus in 0..400 step 8) {
                bm.cameraX = bm.followingCameraX(focus)
                bm.cameraY = bm.centeredCameraY(focus)
                bm.followCursor(bm.cameraPolicy, focus, focus, 4)
                sink += CameraGlide.planSteps(bm.cameraPolicy, focus, steps)
            }
        }
        assertTrue(sink > 0)
        assertEquals(0L, bytes)
    }
}
