package fe8.testing

import gba.testkit.AllocationMeter
import gba.testkit.ReferenceData
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Zero bytes per frame in the ranged fight of `ram_trace_banim_far_attack` through the real boot
 * (see [BattleRangedFightTest]), on every frame but those that start a script or effects: while
 * the view pans, the javelin flies, the struck side's platform shakes and the screen stands.
 */
@Tag("serial")
class BattleRangedFightAllocationTest {
    private val ref = ReferenceData.fromEnvironment()
    private val assets = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
    )

    @Test
    fun `a ranged fight's steady frames allocate nothing`() {
        if (!AllocationMeter.supported) return
        // One frame of a replay can carry the JVM's own work, so the least of several counts.
        val passes = List(PASSES) {
            val replay = rangedFightAtIdle(ref, assets, LAST_STEADY)
            replay.runUntil { replay.captureFrame == RANGED_FIRST_FRAME - RANGED_LEAD - 1 }
            LongArray(LAST_STEADY - RANGED_FIRST_FRAME + 1) {
                val before = AllocationMeter.current()
                replay.step()
                AllocationMeter.current() - before
            }
        }
        val allocating = (RANGED_FIRST_FRAME..LAST_STEADY).filter { it !in EVENTS }
            .mapNotNull { frame ->
                val bytes = passes.minOf { it[frame - RANGED_FIRST_FRAME] }
                if (bytes == 0L) null else "frame $frame: $bytes B"
            }
        assertEquals(emptyList<String>(), allocating, "allocating frames")
    }

    private companion object {
        /**
         * The frames of the capture that allocate: the battle's start, the throw's script and its
         * effects, the first step of the HP bar and the start of the pan back.
         */
        val EVENTS = setOf(1575, 1607, 1631, 1632, 1633, 1636, 1669, 1670)

        /** The last frame before the screen closes. */
        const val LAST_STEADY = 1828
        const val PASSES = 5
    }
}
