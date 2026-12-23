package fe8.testing

import gba.testkit.ReferenceData
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Capture-window inventory (`EP12-score-inv`, zero `@VerifiesPort` tags) over
 * `ram_trace_ai_multi_score` (`EP12-score-cap`, `assets-abd7ef1`).
 *
 * Freezes `EP12-score-p3` to the 5 exercised functions: `GetUnitBattleAiPriority`,
 * `GetUnitAiPriority`, `SortAiUnitList`, `AiEquipBestConsideringDanger`, `CpPerform_EquipBest`.
 */
class AiMultiScoreInventoryTest {
    private val ref = ReferenceData.fromEnvironment()
    private val runDir = "ram_trace_ai_multi_score"

    @Test
    fun `ai ordering and danger equip calls show non-trivial priority variance`() {
        val callsFile = File(ref.root, "$runDir/calls.txt")
        assumeTrue(callsFile.isFile, "Missing $callsFile")

        val counts = mutableMapOf<String, Int>()
        val aiPriorities = mutableSetOf<Int>()
        val battlePriorities = mutableSetOf<Int>()

        for (line in callsFile.readLines()) {
            val parts = line.trim().split(' ')
            if (parts.size < 6) continue
            val label = parts[0]
            if (!label.endsWith("_exit")) continue
            val fn = label.substringBeforeLast("_exit").substringBeforeLast('_')
            counts[fn] = (counts[fn] ?: 0) + 1
            val r0 = parts[3].toLong(16).toInt()
            when (fn) {
                "call_GetUnitAiPriority" -> aiPriorities.add(r0)
                "call_GetUnitBattleAiPriority" -> battlePriorities.add(r0)
            }
        }

        assertEquals(2, counts["call_SortAiUnitList"], "SortAiUnitList called for red + green phases")
        assertEquals(27, counts["call_GetUnitAiPriority"], "24 red + 3 green units")
        assertEquals(27, counts["call_GetUnitBattleAiPriority"], "24 red + 3 green units")
        assertEquals(2, counts["call_AiEquipBestConsideringDanger"], "AiEquipBestConsideringDanger x2")
        assertEquals(2, counts["call_CpPerform_EquipBest"], "CpPerform_EquipBest x2")
        assertTrue(aiPriorities.size >= 8, "Expected >= 8 distinct AI priorities, got $aiPriorities")
        assertTrue(battlePriorities.size >= 4, "Expected >= 4 distinct battle AI priorities, got $battlePriorities")
    }
}
