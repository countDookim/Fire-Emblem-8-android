package fe8.testing

import gba.testkit.AllocationMeter
import gba.testkit.ReferenceData
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Zero bytes per frame while a popup stands on the full-screen battle screen through the real
 * boot (see [BattlePopupTest]).
 */
@Tag("serial")
class BattlePopupAllocationTest {
    private val ref = ReferenceData.fromEnvironment()
    private val assets = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
    )

    @Test
    fun `a popup's standing frames allocate nothing`() {
        if (!AllocationMeter.supported) return
        // One frame of a replay can carry the JVM's own work, so the least of several counts.
        val passes = List(PASSES) {
            val replay = popupFightAtIdle(ref, assets, broken = true)
            replay.runUntil { popupShown(replay) }
            LongArray(FRAMES) {
                val before = AllocationMeter.current()
                replay.step()
                AllocationMeter.current() - before
            }
        }
        val allocating = (0 until FRAMES).mapNotNull { i ->
            val bytes = passes.minOf { it[i] }
            if (bytes == 0L) null else "frame $i: $bytes B"
        }
        assertEquals(emptyList<String>(), allocating, "allocating frames")
    }

    private companion object {
        /** The frames after the icon's first on which the popup stands. */
        const val FRAMES = 108
        const val PASSES = 5
    }
}
