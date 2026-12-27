package fe8.testing

import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Shared step-gating reader backed by `BA-cap3` (`ram_trace_prologue_attack_procgate/calls.txt`).
 *
 * Derives (a) `InBattleMainRoutine` 2-frame VBlank overrun frames and (b)
 * `ekrBattleEnding_8056288` pause frames directly from the recorded hardware tracecall log.
 */
internal object BattleAnimStepGating {
    private val calls: List<String> by lazy {
        val runDir = Path.of(
            System.getenv("FE8_ASSETS")
                ?: error("FE8_ASSETS not set"),
            "reference/out/ram_trace_prologue_attack_procgate",
        )
        Files.readAllLines(runDir.resolve("calls.txt"))
    }

    /** `(entryFrame, exitFrame)` pairs where `InBattleMainRoutine` spanned more than one frame. */
    fun mainOverruns(): List<Pair<Int, Int>> {
        val overruns = mutableListOf<Pair<Int, Int>>()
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
                        overruns.add(lastEntry to frame)
                    }
                    lastEntry = -1
                }
            }
        }
        return overruns
    }

    /** The skipped frames (`entry + 1`) corresponding to each `InBattleMainRoutine` overrun. */
    fun mainOverrunFrames(): Set<Int> = mainOverruns().map { it.first + 1 }.toSet()

    /** Frames on which `ekrBattleEnding_8056288` was entered. */
    fun endingEntryFrames(): List<Int> = calls.mapNotNull { line ->
        val parts = line.split(' ')
        val isEndingEntry = parts[0].startsWith("call_ekrBattleEnding_8056288_") &&
            parts[0].endsWith("_entry")
        if (isEndingEntry) parts[1].toInt() else null
    }

    /** Frames inside `ekrBattleEnding_8056288`'s active range that had no entry call. */
    fun endingPauseFrames(): Set<Int> {
        val entries = endingEntryFrames()
        if (entries.isEmpty()) return emptySet()
        val entrySet = entries.toSet()
        return (entries.first()..entries.last()).filter { it !in entrySet }.toSet()
    }
}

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
        assertEquals(
            listOf(1497 to 1499, 1581 to 1583, 1751 to 1753, 1788 to 1790),
            BattleAnimStepGating.mainOverruns(),
        )
        assertEquals(setOf(1498, 1582, 1752, 1789), BattleAnimStepGating.mainOverrunFrames())
        // First call at f1994, paused f1995..1997, resumes f1998..2009.
        assertEquals(listOf(1994) + (1998..2009).toList(), BattleAnimStepGating.endingEntryFrames())
        assertEquals(setOf(1995, 1996, 1997), BattleAnimStepGating.endingPauseFrames())
    }
}
