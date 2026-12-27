package fe8.testing

import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Verifies the exact step-gating cadence recorded by `BA-cap3`
 * (`ram_trace_prologue_attack_procgate/calls.txt`): attributes every unadvanced frame in
 * `EfxHpBarDifferentialTest`, `EkrBattleEndingDifferentialTest`, and
 * `EfxBattlePanelsDifferentialTest` to measured `InBattleMainRoutine` 2-frame VBlank overruns or
 * `ekrBattleEnding_8056288` pauses.
 *
 * No `@VerifiesPort` tag: `InBattleMainRoutine` itself is ported in `BA-p9e`.
 */
class BattleAnimStepGatingDifferentialTest {
    @Test
    fun attributesAllUnadvancedBattleAnimStepsFromTraceCallLog() {
        val runDir = Path.of(
            System.getenv("FE8_ASSETS")
                ?: error("FE8_ASSETS not set"),
            "reference/out/ram_trace_prologue_attack_procgate",
        )
        val calls = Files.readAllLines(runDir.resolve("calls.txt"))

        val mainOverruns = mutableListOf<Pair<Int, Int>>()
        var lastEntry = -1
        for (line in calls) {
            val parts = line.split(' ')
            val label = parts[0]
            val frame = parts[1].toInt()
            if (label.startsWith("call_InBattleMainRoutine_")) {
                if (label.endsWith("_entry")) {
                    lastEntry = frame
                } else if (label.endsWith("_exit") && lastEntry != -1) {
                    if (frame - lastEntry != 1) {
                        mainOverruns.add(lastEntry to frame)
                    }
                    lastEntry = -1
                }
            }
        }
        assertEquals(
            listOf(1497 to 1499, 1581 to 1583, 1751 to 1753, 1788 to 1790),
            mainOverruns,
        )

        val endingEntryFrames = calls.mapNotNull { line ->
            val parts = line.split(' ')
            if (parts[0].startsWith("call_ekrBattleEnding_8056288_") && parts[0].endsWith("_entry")) {
                parts[1].toInt()
            } else {
                null
            }
        }
        // First call at f1994, paused f1995..1997, resumes f1998..2009.
        assertEquals(listOf(1994) + (1998..2009).toList(), endingEntryFrames)
    }
}
