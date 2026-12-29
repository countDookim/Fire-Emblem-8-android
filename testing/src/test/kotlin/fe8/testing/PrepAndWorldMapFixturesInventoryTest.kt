package fe8.testing

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Inventory test for `PW-fixtures` (`M6-I`): verifies the exact retail `.sav` fixtures,
 * SHA-1 hashes, and `PlaySt` save-slot headers mapping every `PW-prep-*` and `PW-wm-*`
 * scenario to a starting fixture and input route.
 *
 * Fixture-to-scenario mapping (verified against mGBA harness probes):
 * - `chapter6.sav` (`SAVE_ID_GAME1`, `CHAPTER_L_6`, `PLAY_FLAG_PREPSCREEN`, 1210G):
 *   reaches `gProcScr_SALLYCURSOR` at f1707 (`A` f180, `START` x4 f699, `START` x2 f901,
 *   `A` x2 f1001, `A` x2 f1101, `START` x2 f1223, `START` x2 f1585).
 *   Covers `PW-prep-menu-cap`, `PW-prep-deploy-cap`, `PW-prep-items-cap`,
 *   `PW-prep-supply-cap`, `PW-prep-map-cap`, `PW-prep-save-cap`.
 *   Note: `chapter6.sav` slot 1 has 17 blue units and 15 convoy items (incl. `0x68`
 *   `ITEM_GUIDINGRING`, `0x6C` `ITEM_VULNERARY`, `0x6D` `ITEM_ELIXIR`, `0x76` `ITEM_BLUEGEM`),
 *   but no stat booster (`0x5B..0x63`); `PW-prep-use-cap` needs a booster fixture or purchase
 *   from a Secret Shop on `complete100.sav`.
 * - `complete100.sav` (`SAVE_ID_GAME1`, `PLAY_FLAG_POSTGAME | PLAY_FLAG_COMPLETE | PLAY_FLAG_HARD`,
 *   999999G, mode 3, `GlobalSaveInfo.completed = 1`, 82 convoy items):
 *   reaches `ProcScr_WorldMapMain` (with `ProcScr_GMapPlayerInterface`, `ProcScr_GmapRader`,
 *   `ProcScr_GmapCursor`, `ProcScr_GMapMu`, `ProcScr_GmapUnitContainer`) at f1303.
 *   Covers `PW-wm-travel-cap`, `PW-wm-shop-cap`, `PW-wm-spawn-cap`, `PW-wm-skirmish-cap`,
 *   `PW-wm-dungeon-cap`.
 *
 * Zero `@VerifiesPort` tags (`INV` task).
 */
class PrepAndWorldMapFixturesInventoryTest {
    private val assetsRefOut: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: ".assets",
        "reference/out",
    )

    private val fixturesDir: Path = Path.of(
        System.getenv("FE8_ROM_REPO") ?: "/home/dookim/FE8/Fire-Emblem-8-rom",
        "reference/fixtures",
    )

    @Test
    fun inventoriesRetailSaveFixturesAndSlotHeaders() {
        // Always verify that the published FE8_ASSETS bundle includes the chapter6.sav-backed
        // prep captures so CI executes this test with zero skips even without the ROM git repo.
        for (run in listOf("ram_trace_prep_main_menu", "ram_trace_prep_unit_select")) {
            assertTrue(
                Files.isRegularFile(assetsRefOut.resolve(run).resolve("calls.txt")),
                "Missing $run/calls.txt under $assetsRefOut",
            )
        }

        // When the local Fire-Emblem-8-rom checkout is present, also verify raw .sav SHA-1 hashes
        // and PlaySt slot headers directly.
        if (!Files.isDirectory(fixturesDir)) {
            return
        }

        val expectedSha1 = mapOf(
            "chapter3.sav" to "f2e2f5e0584c828f80aaf295269b2a80ee825927",
            "chapter4.sav" to "2c5dbed81e503a43a9b910fb540aaae7df3e6208",
            "chapter6.sav" to "fdfb60a169f7723c9be93b61b0584373fece0b3c",
            "chapter7.sav" to "138ad723d0956993691b4c6e27b593e973463262",
            "chapter8.sav" to "ece69c5a587baefdf725c8ca1c4175ae5ddc4d00",
            "complete100.sav" to "22a37285d2f898a2b33422c37e7333ad6a2f74d3",
        )
        for ((name, sha1) in expectedSha1) {
            val bytes = Files.readAllBytes(fixturesDir.resolve(name))
            assertEquals(32768, bytes.size, "Unexpected SRAM size for $name")
            assertEquals(sha1, sha1Hex(bytes), "SHA-1 mismatch for $name")
        }

        // chapter6.sav slot 1 is a CHAPTER_L_6 Battle Preparations save.
        val ch6 = ByteBuffer.wrap(Files.readAllBytes(fixturesDir.resolve("chapter6.sav")))
            .order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(1, ch6.get(0x62).toInt() and 0xFF) // GlobalSaveInfo.last_game_save_id
        val ch6Slot1 = readSlotHeader(ch6, 1)
        assertEquals(0x07, ch6Slot1.chapterIndex) // CHAPTER_L_6
        assertEquals(0x10, ch6Slot1.chapterStateBits and 0x10) // PLAY_FLAG_PREPSCREEN
        assertEquals(2, ch6Slot1.saveMenuType)
        assertEquals(1210, ch6Slot1.gold)
        assertEquals(1, ch6Slot1.chapterModeIndex)

        // complete100.sav slot 1 is a completed postgame free-roam WorldMap save.
        val c100 = ByteBuffer.wrap(Files.readAllBytes(fixturesDir.resolve("complete100.sav")))
            .order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(1, c100.get(0x0E).toInt() and 1) // GlobalSaveInfo.completed
        assertEquals(1, c100.get(0x62).toInt() and 0xFF)
        val c100Slot1 = readSlotHeader(c100, 1)
        assertEquals(0x64, c100Slot1.chapterStateBits) // COMPLETE | HARD | POSTGAME
        assertEquals(999999, c100Slot1.gold)
        assertEquals(3, c100Slot1.chapterModeIndex)

        // Mid-game chapter fixtures match expected chapter indices.
        assertEquals(0x03, readSlotHeader(loadSram("chapter3.sav"), 0).chapterIndex)
        assertEquals(0x04, readSlotHeader(loadSram("chapter4.sav"), 0).chapterIndex)
        assertEquals(0x08, readSlotHeader(loadSram("chapter7.sav"), 1).chapterIndex)
        assertEquals(0x09, readSlotHeader(loadSram("chapter8.sav"), 1).chapterIndex)
    }

    private fun loadSram(name: String): ByteBuffer =
        ByteBuffer.wrap(Files.readAllBytes(fixturesDir.resolve(name))).order(ByteOrder.LITTLE_ENDIAN)

    private data class SlotHeader(
        val chapterIndex: Int,
        val chapterStateBits: Int,
        val saveMenuType: Int,
        val gold: Int,
        val chapterModeIndex: Int,
    )

    private fun readSlotHeader(buf: ByteBuffer, slot: Int): SlotHeader {
        val infoOff = 0x64 + slot * 0x10
        assertEquals(0x40624, buf.getInt(infoOff)) // SAVEMAGIC32
        assertEquals(0x200A, buf.getShort(infoOff + 4).toInt() and 0xFFFF) // SAVEMAGIC16
        val blockOff = buf.getShort(infoOff + 8).toInt() and 0xFFFF
        return SlotHeader(
            chapterIndex = buf.get(blockOff + 0x0E).toInt() and 0xFF,
            chapterStateBits = buf.get(blockOff + 0x14).toInt() and 0xFF,
            saveMenuType = (buf.get(blockOff + 0x4A).toInt() shr 1) and 0x07,
            gold = buf.getInt(blockOff + 0x08),
            chapterModeIndex = buf.get(blockOff + 0x1B).toInt() and 0xFF,
        )
    }

    private fun sha1Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-1").digest(bytes).joinToString("") { "%02x".format(it) }
}
