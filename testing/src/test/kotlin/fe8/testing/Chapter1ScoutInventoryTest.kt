package fe8.testing

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Inventory test for `C14-scout1`: records Chapter 1 fixture provenance and the ordered list
 * of unported systems first encountered in Chapter 1 using `ram_trace_ch1_unit_menu_events`
 * (`chapter1.sav`, Turn 3 Player Phase resume at `r01209`). Zero `@VerifiesPort` tags.
 *
 * First-needed `C14-*` systems in Chapter 1 (from `src/events/ch1-eventinfo.h` and `r01209`):
 * 1. `C14-item-cap` (`ITEM_VULNERARY`): Franz (7,3) is damaged (15/20 HP) with 2x Vulnerary.
 * 2. `C14-trade-cap`: Franz (7,3) is adjacent to Gilliam (7,2) for item swap/move.
 * 3. `C14-rescue-cap` / `C14-transfer-cap`: mounted Franz/Seth can rescue/drop/take/give Eirika.
 * 4. `C14-visit-cap`: Houses at (10,4) and (13,6) (`TILE_COMMAND_VISIT` verified in EP-35cap).
 * 5. `C14-seize-cap`: Gate `Seize(2,2)` immediately north of Seth (2,3).
 * 6. `C14-reinforce-cap`: `TURN` / `AREA(0,0,7,9)` enemy reinforcement trigger (`EVFLAG_TMP(11)`).
 */
class Chapter1ScoutInventoryTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_ch1_unit_menu_events",
    )

    @Test
    fun inventoriesChapter1FixtureStateAndReachableSystems() {
        val ewram = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("r01209.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val calls = Files.readAllLines(runDir.resolve("calls.txt"))

        // Chapter 1 Turn 3 Player Phase resume.
        assertEquals(1, ewram.get(0x2BCF0 + 0x0E).toInt() and 0xFF)
        assertEquals(3, ewram.getShort(0x2BCF0 + 0x10).toInt() and 0xFFFF)
        assertEquals(0, ewram.get(0x2BCF0 + 0x0F).toInt() and 0xFF)

        // BLUE[0] Seth (2,3) 25/30 HP, already moved (US_UNSELECTABLE=0x02), beside Seize(2,2).
        val seth = 0x2BE4C + 0 * 0x48
        assertEquals(2, ewram.get(seth + 0x10).toInt() and 0xFF)
        assertEquals(3, ewram.get(seth + 0x11).toInt() and 0xFF)
        assertEquals(25, ewram.get(seth + 0x13).toInt() and 0xFF)
        assertEquals(30, ewram.get(seth + 0x12).toInt() and 0xFF)

        // BLUE[1] Eirika (6,5) 16/16 HP.
        val eirika = 0x2BE4C + 1 * 0x48
        assertEquals(6, ewram.get(eirika + 0x10).toInt() and 0xFF)
        assertEquals(5, ewram.get(eirika + 0x11).toInt() and 0xFF)

        // BLUE[2] Franz (7,3) 15/20 HP with Vulnerary (0x6C) in slot 2 and adjacent to Gilliam (7,2).
        val franz = 0x2BE4C + 2 * 0x48
        assertEquals(7, ewram.get(franz + 0x10).toInt() and 0xFF)
        assertEquals(3, ewram.get(franz + 0x11).toInt() and 0xFF)
        assertEquals(15, ewram.get(franz + 0x13).toInt() and 0xFF)
        assertEquals(20, ewram.get(franz + 0x12).toInt() and 0xFF)
        assertEquals(0x6C, ewram.getShort(franz + 0x1E + 4).toInt() and 0xFF)

        val gilliam = 0x2BE4C + 3 * 0x48
        assertEquals(7, ewram.get(gilliam + 0x10).toInt() and 0xFF)
        assertEquals(2, ewram.get(gilliam + 0x11).toInt() and 0xFF)

        // EP-35cap already verified CharacterEvent and LocationEvent checks in Chapter 1.
        assertTrue(calls.any { it.contains("CheckForCharacterEvents") })
        assertTrue(calls.any { it.contains("GetAvailableTileEventCommand") })
    }
}
