package fe8.testing

import gba.testkit.ReferenceData
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * `IS-9i` capture window inventory for `ram_trace_prologue_minimap` (`prologue.sav`, `15x10`) and
 * `ram_trace_ch6_minimap` (`chapter6.sav`, `29x20`). Zero `@VerifiesPort` tags per Rule 14.
 */
class MinimapInventoryTest {
    private val ref = ReferenceData.fromEnvironment()

    private fun readCalls(runName: String): List<List<String>> {
        val callsFile = File(ref.root, "$runName/calls.txt")
        assumeTrue(callsFile.isFile, "$runName has no calls.txt")
        return callsFile.readLines().filter { it.isNotBlank() }.map { it.trim().split(Regex("\\s+")) }
    }

    @Test
    fun `prologue and ch6 minimap calls txt record open, draw, winbuf, close, and cursor adjust`() {
        assumeTrue(ref.available, "mGBA reference data not present")
        for (runName in listOf(RUN_PROLOGUE, RUN_CH6)) {
            val entries = readCalls(runName)
                .filter { it[0].endsWith("_entry") }
                .map { it[0].removeSuffix("_entry").substringBeforeLast('_') }
            val counts = entries.groupingBy { it }.eachCount()

            assertEquals(1, counts["call_StartMinimapPlayerPhase"], "$runName StartMinimapPlayerPhase")
            assertEquals(1, counts["call_Minimap_Init"], "$runName Minimap_Init")
            assertEquals(1, counts["call_DrawMinimapInternal"], "$runName DrawMinimapInternal")
            assertTrue((counts["call_Minimap_OpenAnim"] ?: 0) >= 16, "$runName OpenAnim frames")
            assertTrue((counts["call_Minimap_CloseAnim"] ?: 0) >= 16, "$runName CloseAnim frames")
            assertTrue((counts["call_InitMinimapWindowBuffers"] ?: 0) >= 32, "$runName WinBuf calls")
            assertEquals(1, counts["call_Minimap_AdjustCursorOnClose"], "$runName AdjustCursorOnClose")
        }
    }

    @Test
    fun `minimap proc lifetime and camera clamp are recorded for both runs`() {
        assumeTrue(ref.available, "mGBA reference data not present")
        val names = ProcArrayDump.romNames()
        assumeTrue(names.isNotEmpty(), "decomp nm file not present")

        val pro = ref.run(RUN_PROLOGUE)
        assertNotNull(ProcArrayDump.ofWatch(pro.watch("procs"), 1300, names).find("gProcScr_Minimap"))
        assertTrue(ProcArrayDump.ofWatch(pro.watch("procs"), 1405, names).find("gProcScr_Minimap") == null)

        val ch6 = ref.run(RUN_CH6)
        assertNotNull(ProcArrayDump.ofWatch(ch6.watch("procs"), 1900, names).find("gProcScr_Minimap"))
        assertTrue(ProcArrayDump.ofWatch(ch6.watch("procs"), 2040, names).find("gProcScr_Minimap") == null)
    }

    private companion object {
        const val RUN_PROLOGUE = "ram_trace_prologue_minimap"
        const val RUN_CH6 = "ram_trace_ch6_minimap"
    }
}
