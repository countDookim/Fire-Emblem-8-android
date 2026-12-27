package fe8.testing

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Inventory test for `C14-scout2`: records Chapter 2 fixture provenance and the ordered list
 * of unported systems first encountered in Chapter 2 using `ram_trace_ch2_scroll`
 * (`chapter2.sav`, Turn 1 Player Phase at `f01200`). Zero `@VerifiesPort` tags.
 *
 * First-needed `C14-*` systems in Chapter 2 (from `src/events/ch2-eventinfo.h` and `f01200`):
 * 1. `C14-green-cap`: GREEN[0] Ross (10,5, 5/15 HP) and GREEN[1] Garcia (10,4, 28/28 HP).
 * 2. `C14-heal-cap`: BLUE[5] Moulder (3,3) carries Heal staff (`ITEM_STAFF_HEAL = 0x4B`).
 * 3. `C14-recruit-cap`: `CHAR` Eirika -> Ross (`EVFLAG_TMP(7)`), Ross -> Garcia (`EVFLAG_TMP(8)`).
 * 4. `C14-visit-cap`: Villages at (4,2), (7,2), (1,12) (gate-close map change).
 * 5. `C14-shop-cap`: Armory at (5,7) with 5000 party gold.
 */
class Chapter2ScoutInventoryTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_ch2_scroll",
    )

    @Test
    fun inventoriesChapter2FixtureStateAndReachableSystems() {
        val ewram = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("f01200.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)

        // Chapter 2 Turn 1 Player Phase with 5000 gold.
        assertEquals(2, ewram.get(0x2BCF0 + 0x0E).toInt() and 0xFF)
        assertEquals(1, ewram.getShort(0x2BCF0 + 0x10).toInt() and 0xFFFF)
        assertEquals(0, ewram.get(0x2BCF0 + 0x0F).toInt() and 0xFF)
        assertEquals(5000, ewram.getInt(0x2BCF0 + 0x08))

        // BLUE[5] Moulder (3,3) with Heal staff (0x4B).
        val moulder = 0x2BE4C + 5 * 0x48
        assertEquals(3, ewram.get(moulder + 0x10).toInt() and 0xFF)
        assertEquals(3, ewram.get(moulder + 0x11).toInt() and 0xFF)
        assertEquals(0x4B, ewram.getShort(moulder + 0x1E).toInt() and 0xFF)

        // GREEN[0] Ross (10,5) 5/15 HP and GREEN[1] Garcia (10,4) 28/28 HP.
        val green0 = 0x2DDCC + 0 * 0x48
        assertEquals(10, ewram.get(green0 + 0x10).toInt() and 0xFF)
        assertEquals(5, ewram.get(green0 + 0x11).toInt() and 0xFF)
        assertEquals(5, ewram.get(green0 + 0x13).toInt() and 0xFF)
        assertEquals(15, ewram.get(green0 + 0x12).toInt() and 0xFF)

        val green1 = 0x2DDCC + 1 * 0x48
        assertEquals(10, ewram.get(green1 + 0x10).toInt() and 0xFF)
        assertEquals(4, ewram.get(green1 + 0x11).toInt() and 0xFF)
        assertEquals(28, ewram.get(green1 + 0x13).toInt() and 0xFF)
        assertEquals(28, ewram.get(green1 + 0x12).toInt() and 0xFF)
    }
}
