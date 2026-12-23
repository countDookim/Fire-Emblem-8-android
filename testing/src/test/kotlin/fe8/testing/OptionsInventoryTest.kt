package fe8.testing

import gba.testkit.ReferenceData
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * `IS-7i` capture window inventory for `ram_trace_prologue_options` (`prologue.sav`,
 * `f1245..1865`). Zero `@VerifiesPort` tags per Rule 14.
 */
class OptionsInventoryTest {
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
    fun `calls txt records expected options entry, option change, scroll, window color, and exit hooks`() {
        val run = loadRun()
        val calls = readCalls(run)
        val entries = calls.filter { it[0].endsWith("_entry") }.map { it[0].removeSuffix("_entry") }
        val byFn = entries.groupBy { it.substringBeforeLast('_') }.mapValues { it.value.size }

        assertEquals(2, byFn["call_MapMenu_OptionsCommand"], "OptionsCommand called twice (open + reopen)")
        assertEquals(2, byFn["call_Config_Init"], "Config_Init called twice")
        assertEquals(2, byFn["call_ConfigSprites_Init"], "ConfigSprites_Init called twice")
        assertEquals(6, byFn["call_GenericOptionChangeHandler"], "4 text speed + 2 window color changes")
        assertEquals(6, byFn["call_SetGameOption"], "6 SetGameOption calls")
        assertEquals(7, byFn["call_PutGameOptionRow"], "rows 6..12 redrawn during scroll")
        assertEquals(2, byFn["call_WindowColorOptionChangeHandler"], "window color 0->1->2")
        assertEquals(2, byFn["call_Config_HandleExit"], "two B exits")
    }

    @Test
    fun `gPlaySt config records textSpeed and windowColor mutations and persists across reopen`() {
        val run = loadRun()
        val playSt = run.watch("gplayst")

        // gPlaySt.config is at +0x40 (byte 0: textSpeed bits 5..6; byte 1: windowColor bits 2..3).
        assertEquals(1, (playSt.u8(1290, 0x40) shr 5) and 3, "initial textSpeed == 1")
        assertEquals(0, (playSt.u8(1290, 0x41) shr 2) and 3, "initial windowColor == 0")

        // After f1355 -> 2, f1370 -> 1, f1385 -> 2, f1400 -> 3.
        assertEquals(2, (playSt.u8(1356, 0x40) shr 5) and 3, "f1356 textSpeed == 2")
        assertEquals(1, (playSt.u8(1371, 0x40) shr 5) and 3, "f1371 textSpeed == 1")
        assertEquals(2, (playSt.u8(1386, 0x40) shr 5) and 3, "f1386 textSpeed == 2")
        assertEquals(3, (playSt.u8(1401, 0x40) shr 5) and 3, "f1401 textSpeed == 3")

        // WindowColor changes: f1505 -> 1, f1525 -> 2.
        assertEquals(1, (playSt.u8(1506, 0x41) shr 2) and 3, "f1506 windowColor == 1")
        assertEquals(2, (playSt.u8(1526, 0x41) shr 2) and 3, "f1526 windowColor == 2")

        // Persisted after exit, reopen, and StatScreen/HelpBox consumer.
        assertEquals(3, (playSt.u8(1865, 0x40) shr 5) and 3, "f1865 persisted textSpeed == 3")
        assertEquals(2, (playSt.u8(1865, 0x41) shr 2) and 3, "f1865 persisted windowColor == 2")
    }

    @Test
    fun `window color updates BG palette bank 1 live and persists into StatScreen and HelpBox`() {
        val run = loadRun()
        val palBuf = run.watch("palbuf")
        val pal = run.watch("pal")

        // BG palette bank 1 is at offset 0x20 (32 bytes = 16 colors).
        val color0 = (0 until 16).map { palBuf.u16(1495, 0x20 + it * 2) }
        val color1 = (0 until 16).map { palBuf.u16(1510, 0x20 + it * 2) }
        val color2 = (0 until 16).map { palBuf.u16(1530, 0x20 + it * 2) }

        assertNotEquals(color0, color1, "windowColor 0 -> 1 updates gPaletteBuffer bank 1")
        assertNotEquals(color1, color2, "windowColor 1 -> 2 updates gPaletteBuffer bank 1")

        // Hardware PAL RAM bank 1 mirrors gPaletteBuffer after VBlank sync.
        val hwColor2 = (0 until 16).map { pal.u16(1531, 0x20 + it * 2) }
        assertEquals(color2, hwColor2, "f1531 HW PLTT[1] matches windowColor 2")

        // Reopen (f1660) keeps windowColor 2 frame palette.
        val reopenColor2 = (0 until 16).map { palBuf.u16(1660, 0x20 + it * 2) }
        assertEquals(color2, reopenColor2, "f1660 reopened Options keeps windowColor 2")
    }

    @Test
    fun `config proc and child mural and scroll bar lifetimes match capture windows`() {
        val run = loadRun()
        val names = ProcArrayDump.romNames()
        assumeTrue(names.isNotEmpty(), "decomp nm file not present")
        val procs = run.watch("procs")

        // Active during first Options visit (f1325).
        val p1325 = ProcArrayDump.ofWatch(procs, 1325, names)
        assertNotNull(p1325.find("ProcScr_Config_Field"), "Config proc active at f1325")
        assertNotNull(p1325.find("ProcScr_SlidingWallBg"), "Mural proc active at f1325")
        assertNotNull(p1325.find("ProcScr_menu_scroll"), "MenuScroll proc active at f1325")

        // Gone after exit (f1590).
        val p1590 = ProcArrayDump.ofWatch(procs, 1590, names)
        assertTrue(p1590.find("ProcScr_Config_Field") == null, "Config proc ended by f1590")

        // Active again on reopen (f1660).
        val p1660 = ProcArrayDump.ofWatch(procs, 1660, names)
        assertNotNull(p1660.find("ProcScr_Config_Field"), "Config proc active at f1660")

        // Consumer window: StatScreen & HelpBox active at f1800.
        val p1800 = ProcArrayDump.ofWatch(procs, 1800, names)
        assertNotNull(p1800.find("gProcScr_StatScreen"), "StatScreen active at f1800")
        assertNotNull(p1800.find("gProcScr_HelpBox"), "HelpBox active at f1800")
    }

    private companion object {
        const val RUN = "ram_trace_prologue_options"
    }
}
