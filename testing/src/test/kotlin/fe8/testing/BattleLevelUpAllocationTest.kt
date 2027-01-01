package fe8.testing

import gba.testkit.AllocationMeter
import gba.testkit.ReferenceData
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Zero bytes per frame while a level-up plays on the full-screen battle screen through the real
 * boot (see [BattleLevelUpScreenTest]), on every frame but those that start something.
 */
@Tag("serial")
class BattleLevelUpAllocationTest {
    private val ref = ReferenceData.fromEnvironment()
    private val assets = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
    )

    @Test
    fun `a level-up's steady frames allocate nothing`() {
        if (!AllocationMeter.supported) return
        // One frame of a replay can carry the JVM's own work, so the least of several counts.
        val passes = List(PASSES) {
            val replay = levelUpFightAtIdle(ref, assets)
            val boot = replay.game
            replay.runUntil {
                boot.battleAnim?.animPool?.slots
                    ?.any { it.state != 0 && it.pScrStart == LEVEL_UP_LETTERS } == true
            }
            LongArray(LAST_COUNT) {
                val before = AllocationMeter.current()
                replay.step()
                AllocationMeter.current() - before
            }
        }
        // The first step is the level-up's second run.
        val allocating = (2..LAST_COUNT).mapNotNull { count ->
            val bytes = passes.minOf { it[count - 2] }
            if (bytes == 0L || count in EVENTS) null else "count $count: $bytes B"
        }
        assertEquals(emptyList<String>(), allocating, "allocating frames")
    }

    private companion object {
        /**
         * The counts that allocate: the letters' end and the burst, the colour cycle's second
         * part, the last pictures, the screen's setup, the panel's load, the arrows' palettes,
         * the new level, each stat's arrows and, 15 counts after, its `+n`.
         */
        val EVENTS = setOf(
            25, 51, 59, 84, 86, 110, 134, 155, 170, 175, 190, 195, 210, 215, 230,
        )

        /** The frames up to the teardown. */
        const val LAST_COUNT = 355
        const val PASSES = 5
    }
}
