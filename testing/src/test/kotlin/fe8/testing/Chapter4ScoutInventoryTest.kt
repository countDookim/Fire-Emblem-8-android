package fe8.testing

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Inventory test for `C14-scout4`: records `CHAPTER_L_4` fixture provenance and confirms chapter
 * entry state using `ram_trace_ch4_scout` (`chapter4.sav` -> WM -> `NODE_ZAHA_WOODS` ->
 * `CHAPTER_L_4`, `ch=0x04`, `15x15`, 7 blue units, 15 monster enemies). Zero `@VerifiesPort` tags.
 *
 * Scope confirmation for `C14-w`:
 * - Ch. 1–4 cover items, trade, rescue/drop/take/give, visit, seize, recruit, green phase,
 *   heal staff, shops, reinforcements, door/chest keys, and WM intros (`C14-wmintro-*`).
 * - Fog-of-war (`C14-fog-*`) first occurs in Ch. 6 (`chapter6.sav` slot 1).
 */
class Chapter4ScoutInventoryTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_ch4_scout",
    )

    @Test
    fun inventoriesChapter4FixtureStateAndUnitCounts() {
        val ewram = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("ch4_t1.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)

        assertEquals(0x04, ewram.get(0x2BCF0 + 0x0E).toInt() and 0xFF)
        assertEquals(15, ewram.getShort(0x2E4D4).toInt() and 0xFFFF)
        assertEquals(15, ewram.getShort(0x2E4D6).toInt() and 0xFFFF)

        var blueAlive = 0
        for (i in 0 until 62) {
            val o = 0x2BE4C + i * 0x48
            if (ewram.getInt(o) != 0 && (ewram.getInt(o + 0x0C) and 0x04) == 0) {
                blueAlive++
            }
        }
        var redAlive = 0
        for (i in 0 until 50) {
            val o = 0x2CFBC + i * 0x48
            if (ewram.getInt(o) != 0 && (ewram.getInt(o + 0x0C) and 0x04) == 0) {
                redAlive++
            }
        }
        assertEquals(7, blueAlive)
        assertEquals(15, redAlive)
    }
}
