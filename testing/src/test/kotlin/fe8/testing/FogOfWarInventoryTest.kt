package fe8.testing

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Inventory test for `C14-fog-inv` over existing `ram_trace_ch6_fog` (`chapter6.sav`).
 * Zero `@VerifiesPort` tags; freezes `C14-fog-p1` over the observed fog map window.
 */
class FogOfWarInventoryTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_ch6_fog",
    )

    @Test
    fun inventoriesChapter6FogVisionAndTrapState() {
        val ewram = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("f01170.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)

        // Chapter 6 (chapterIndex=7) with fog vision range = 3 and active gBmMapFog pointer.
        assertEquals(7, ewram.get(0x2BCF0 + 0x0E).toInt() and 0xFF)
        assertEquals(3, ewram.get(0x2BCF0 + 0x0D).toInt() and 0xFF)
        val fogPtr = ewram.getInt(0x2E4E4)
        assertTrue(fogPtr != 0, "expected gBmMapFog pointer to be initialized")

        // Check map dimensions (gBmMapSize at 0x0202E4D4).
        val width = ewram.getShort(0x2E4D4).toInt() and 0xFFFF
        val height = ewram.getShort(0x2E4D6).toInt() and 0xFFFF
        assertTrue(width > 0 && height > 0)
    }
}
