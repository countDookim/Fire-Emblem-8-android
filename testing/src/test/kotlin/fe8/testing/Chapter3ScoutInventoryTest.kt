package fe8.testing

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Inventory test for `C14-scout3`: records Chapter 3 fixture provenance and the ordered list
 * of unported systems first encountered in Chapter 3 using `ram_trace_ch3_scout`
 * (`chapter3.sav` -> World Map -> Borgo Ridge -> Chapter 3 Turn 1 Player Phase).
 * Zero `@VerifiesPort` tags.
 *
 * First-needed `C14-*` systems in Chapter 3 (`ch=0x03`, `17x16`):
 * 1. `C14-wmintro-cap`: World Map intro (`AddGmPath`, `StartGMapRoute`, `AddAndDrawGmPath`,
 *    `MapRoute_BeginRouteTransition`, `MapRoute_StartTransition`, `CallChapterWMIntroEvents`,
 *    `StartGmScroll`, `StartGmapAutoMu_Type0` — all 8 captured in `calls.txt`).
 * 2. `C14-key-cap`: RED[8] `id=137` at `(5,9)` drops `ITEM_DOORKEY (0x6A)`,
 *    RED[9] `id=138` at `(7,11)` drops `ITEM_CHESTKEY (0x69)`.
 * 3. `C14-seize-cap`: Boss `id=129` on gate `(14,1)`.
 */
class Chapter3ScoutInventoryTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_ch3_scout",
    )

    @Test
    fun inventoriesChapter3FixtureStateAndWorldMapIntroCalls() {
        val ewram = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("ch3_t1.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)

        assertEquals(0x03, ewram.get(0x2BCF0 + 0x0E).toInt() and 0xFF)
        assertEquals(1, ewram.getShort(0x2BCF0 + 0x10).toInt() and 0xFFFF)
        assertEquals(0, ewram.get(0x2BCF0 + 0x0F).toInt() and 0xFF)
        assertEquals(17, ewram.getShort(0x2E4D4).toInt() and 0xFFFF)
        assertEquals(16, ewram.getShort(0x2E4D6).toInt() and 0xFFFF)

        // Key-dropping enemies: RED[8] holds ITEM_DOORKEY (0x6A), RED[9] holds ITEM_CHESTKEY (0x69).
        val red8 = 0x2CFBC + 8 * 0x48
        assertEquals(137, ewram.get(red8 + 0x0B).toInt() and 0xFF)
        assertEquals(5, ewram.get(red8 + 0x10).toInt() and 0xFF)
        assertEquals(9, ewram.get(red8 + 0x11).toInt() and 0xFF)
        assertEquals(0x6A, ewram.getShort(red8 + 0x20).toInt() and 0xFF)

        val red9 = 0x2CFBC + 9 * 0x48
        assertEquals(138, ewram.get(red9 + 0x0B).toInt() and 0xFF)
        assertEquals(7, ewram.get(red9 + 0x10).toInt() and 0xFF)
        assertEquals(11, ewram.get(red9 + 0x11).toInt() and 0xFF)
        assertEquals(0x69, ewram.getShort(red9 + 0x20).toInt() and 0xFF)

        // Boss id=129 at (14,1).
        val red0 = 0x2CFBC
        assertEquals(129, ewram.get(red0 + 0x0B).toInt() and 0xFF)
        assertEquals(14, ewram.get(red0 + 0x10).toInt() and 0xFF)
        assertEquals(1, ewram.get(red0 + 0x11).toInt() and 0xFF)

        // Verify all 8 World Map intro functions fired in calls.txt.
        val callLines = Files.readAllLines(runDir.resolve("calls.txt"))
        val called = callLines.map { it.substringBefore(' ').substringBeforeLast('_').substringBeforeLast('_') }.toSet()
        val expected = setOf(
            "call_AddGmPath",
            "call_StartGMapRoute",
            "call_AddAndDrawGmPath",
            "call_MapRoute_BeginRouteTransition",
            "call_MapRoute_StartTransition",
            "call_CallChapterWMIntroEvents",
            "call_StartGmScroll",
            "call_StartGmapAutoMu_Type0",
        )
        assertTrue(called.containsAll(expected), "Missing WM intro calls: ${expected - called}")
    }
}
