package fe8.testing

import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Inventory test for `C14-wmintro-inv` over `ram_trace_ch3_scout` (`chapter3.sav` WM intro).
 * Zero `@VerifiesPort` tags.
 *
 * Confirmed executed functions in `ram_trace_ch3_scout/calls.txt`:
 * - `AddGmPath` (3 calls: all return `0`/false, appending to `gGMData.openPaths` at `0x03005324`)
 * - `StartGMapRoute` (`0x020250F0`)
 * - `AddAndDrawGmPath` (`pathId = 2`, `unk = 0x1E`)
 * - `MapRoute_BeginRouteTransition` (`unk = 0x1E >= 2`)
 * - `MapRoute_StartTransition` (`0x020250F0`, `0x08A3E014`)
 * - `CallChapterWMIntroEvents` (`r0 = 0x02024ED4`, `r1 = 0x37`)
 * - `StartGmScroll` (`r0 = -1, r1 = -1` -> returned proc `0x020251FA`)
 * - `StartGmapAutoMu_Type0` (`r0 = 0x03007D9C`, `r1 = 3` -> returned proc `0x020258F4`)
 */
class ChapterWmIntroInventoryTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_ch3_scout",
    )

    @Test
    fun inventoriesChapter3WorldMapIntroCallsAndReturns() {
        val calls = Files.readAllLines(runDir.resolve("calls.txt"))
        assertEquals(3, calls.count { it.startsWith("call_AddGmPath_") && it.contains("_entry ") })
        assertTrue(calls.all { !it.startsWith("call_AddGmPath_") || !it.contains("_exit ") || it.split(' ')[3] == "00000000" })
        assertEquals(1, calls.count { it.startsWith("call_AddAndDrawGmPath_") && it.contains("_entry ") })
        assertEquals(1, calls.count { it.startsWith("call_MapRoute_BeginRouteTransition_") && it.contains("_entry ") })
        assertEquals(1, calls.count { it.startsWith("call_MapRoute_StartTransition_") && it.contains("_entry ") })
        assertEquals(1, calls.count { it.startsWith("call_StartGMapRoute_") && it.contains("_entry ") })
        assertEquals(1, calls.count { it.startsWith("call_CallChapterWMIntroEvents_") && it.contains("_entry ") })
        assertEquals(1, calls.count { it.startsWith("call_StartGmScroll_") && it.contains("_entry ") })
        assertEquals(1, calls.count { it.startsWith("call_StartGmapAutoMu_Type0_") && it.contains("_entry ") })
    }
}
