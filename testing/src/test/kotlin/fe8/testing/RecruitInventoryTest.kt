package fe8.testing

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Inventory test for `C14-recruit-inv` over `ram_trace_ch2_recruit` (`C14-recruit-cap`).
 * Zero `@VerifiesPort` tags; freezes `C14-recruit-p1`.
 */
class RecruitInventoryTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_ch2_recruit",
    )

    @Test
    fun inventoriesTalkAndUnitChangeFaction() {
        val calls = Files.readAllLines(runDir.resolve("calls.txt"))
        assertEquals(5, calls.count { it.startsWith("call_TalkCommandUsability_") && it.contains("_entry ") })
        assertTrue(calls.any { it.startsWith("call_TalkCommandUsability_1_exit ") && it.contains(" 00000003 ") })
        assertTrue(calls.any { it.startsWith("call_TalkCommandUsability_5_exit ") && it.contains(" 00000001 ") })
        assertEquals(4, calls.count { it.startsWith("call_MakeTalkTargetList_") && it.contains("_entry ") })
        assertTrue(calls.any { it.startsWith("call_TalkCommandEffect_1_exit 3403 ") && it.contains(" 00000007 ") })
        assertTrue(calls.any { it.startsWith("call_TalkSupportSelection_OnInit_1_entry 3403 ") })
        assertTrue(calls.any { it.startsWith("call_TalkSupportSelection_OnChange_1_entry 3403 ") })
        assertTrue(calls.any { it.startsWith("call_TalkSelection_OnSelect_1_exit 3424 ") && it.contains(" 00000017 ") })
        assertTrue(calls.any { it.startsWith("call_ActionTalk_1_exit 3428 ") && it.contains(" 00000000 ") })
        assertTrue(calls.any { it.startsWith("call_UnitChangeFaction_1_entry 3473 ") && it.contains(" 0202DDCC 00000000 ") })

        val afterRecruit = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("after_recruit.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0, afterRecruit.getInt(0x2DDCC)) // GREEN[0] cleared
        assertTrue(afterRecruit.getInt(0x2BFFC) != 0) // BLUE[6] populated
        assertEquals(5, afterRecruit.get(0x2BFFC + 0x13).toInt() and 0xFF)
        assertEquals(15, afterRecruit.get(0x2BFFC + 0x12).toInt() and 0xFF)
    }
}
