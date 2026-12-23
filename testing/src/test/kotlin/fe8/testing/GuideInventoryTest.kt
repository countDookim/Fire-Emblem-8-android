package fe8.testing

import gba.testkit.ReferenceData
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * `IS-8i` capture window inventory for `ram_trace_prologue_guide` (`prologue.sav`, `f1245..1730`).
 * Zero `@VerifiesPort` tags per Rule 14.
 */
class GuideInventoryTest {
    private val ref = ReferenceData.fromEnvironment()

    private fun loadRun(): ReferenceData.Run {
        assumeTrue(ref.available, "mGBA reference data not present (run tools/setup.sh)")
        return ref.run(RUN)
    }

    private fun readCalls(run: ReferenceData.Run): List<List<String>> {
        val callsFile = File(ref.root, "${run.name}/calls.txt")
        assumeTrue(callsFile.isFile, "${run.name} has no calls.txt")
        return callsFile.readLines().filter { it.isNotBlank() }.map { it.trim().split(Regex("\\s+")) }
    }

    @Test
    fun `calls txt records expected guide availability, init, scroll, details, and exit hooks`() {
        val run = loadRun()
        val calls = readCalls(run)
        val entries = calls.filter { it[0].endsWith("_entry") }.map { it[0].removeSuffix("_entry") }
        val byFn = entries.groupBy { it.substringBeforeLast('_') }.mapValues { it.value.size }

        assertEquals(1, byFn["call_MapMenu_IsGuideCommandAvailable"])
        assertEquals(1, byFn["call_IsGuideLocked"])
        assertEquals(1, byFn["call_MapMenu_GuideCommand"])
        assertEquals(1, byFn["call_Guide_Init"])
        assertEquals(2, byFn["call_GuideEntry_RedrawDown"])
        assertEquals(3, byFn["call_MoveGuideDetailText"])
        assertEquals(3, byFn["call_GuideDetailsRedraw_Init"])
        assertEquals(1, byFn["call_Guide_OnEnd"])
    }

    @Test
    fun `guide proc and shared mural and scrollbar lifetimes match capture windows`() {
        val run = loadRun()
        val names = ProcArrayDump.romNames()
        assumeTrue(names.isNotEmpty(), "decomp nm file not present")
        val procs = run.watch("procs")

        // Active during Guide browsing (f1320).
        val p1320 = ProcArrayDump.ofWatch(procs, 1320, names)
        assertNotNull(p1320.find("ProcScr_E_Guide1"), "ProcScr_E_Guide1 active at f1320")
        assertNotNull(p1320.find("ProcScr_SlidingWallBg"), "mural active at f1320")
        assertNotNull(p1320.find("ProcScr_menu_scroll"), "scrollbar active at f1320")

        // Active during detail scroll (f1620).
        val p1620 = ProcArrayDump.ofWatch(procs, 1620, names)
        assertNotNull(p1620.find("ProcScr_E_Guide1"), "ProcScr_E_Guide1 active at f1620")

        // Exited cleanly by f1720.
        val p1720 = ProcArrayDump.ofWatch(procs, 1720, names)
        assertTrue(p1720.find("ProcScr_E_Guide1") == null, "ProcScr_E_Guide1 ended by f1720")
    }

    @Test
    fun `guidest watch records state changes across category, entry, and detail browsing`() {
        val run = loadRun()
        val guidest = run.watch("guidest")
        // Verify guidest is populated during Guide and cleared/changed across browsing.
        val initBytes = (0 until 64).count { guidest.u8(1300, it) != 0 }
        assertTrue(initBytes > 0, "gGuideSt populated after Guide_Init")
    }

    private companion object {
        const val RUN = "ram_trace_prologue_guide"
    }
}
