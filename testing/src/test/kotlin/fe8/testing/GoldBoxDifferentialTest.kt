package fe8.testing

import fe8.game.bm.GoldBox
import fe8.game.bm.PlaySt
import gba.core.VerifiesPort
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential test for `C14-shop-p2` (`GoldBox.kt`) against `ram_trace_ch2_map_shop_sell`.
 */
class GoldBoxDifferentialTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_ch2_map_shop_sell",
    )

    @Test
    @VerifiesPort(
        "StartUiGoldBox",
        "InitGoldBoxText",
        "ClearGoldBoxTextTm2Line",
        "DisplayGoldBoxText",
        "GoldBox_OnLoop",
    )
    fun matchesCapturedGoldBoxInitTextClearDisplayAndOamLoop() {
        val entryEwram = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("shop_entry.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val capturedGold = entryEwram.getInt(0x2BCF0 + 0x08)
        assertEquals(5000, capturedGold)

        // Verify all 5 GoldBox functions ran in calls.txt.
        val callLines = Files.readAllLines(runDir.resolve("calls.txt"))
        val called = callLines.map { it.substringBefore(' ').substringBeforeLast('_').substringBeforeLast('_') }.toSet()
        for (name in listOf(
            "call_StartUiGoldBox",
            "call_InitGoldBoxText",
            "call_ClearGoldBoxTextTm2Line",
            "call_DisplayGoldBoxText",
            "call_GoldBox_OnLoop",
        )) {
            assertTrue(name in called, "Missing $name in calls.txt")
        }

        val playSt = PlaySt().apply { partyGoldAmount = capturedGold }
        val goldBox = GoldBox(playSt)
        val bg0 = ShortArray(0x400) { 0x1234 }

        var decompressed = false
        var appliedPal = -1
        var fontResets = 0
        var initTextCalls = 0
        var glyphArgs = Triple(-1, -1, -1)
        var numberArgs = Triple(-1, -1, -1)
        var bg0Synced = false
        var pushedOam = Triple(-1, -1, -1)

        goldBox.hooks.decompressGoldBoxGfx = { decompressed = true }
        goldBox.hooks.applyGoldBoxPalette = { appliedPal = it }
        goldBox.hooks.resetSystemTextFont = { fontResets++ }
        goldBox.hooks.initGoldBoxTextHandle = { initTextCalls++ }
        goldBox.hooks.putGoldGlyph = { tm, col, ch -> glyphArgs = Triple(tm, col, ch) }
        goldBox.hooks.putNumber = { tm, col, valOut -> numberArgs = Triple(tm, col, valOut) }
        goldBox.hooks.enableBg0Sync = { bg0Synced = true }
        goldBox.hooks.pushGoldBoxOam = { x, y, oam2 -> pushedOam = Triple(x, y, oam2) }

        val proc = goldBox.startUiGoldBox(bg0)
        assertTrue(decompressed)
        assertEquals(GoldBox.GOLDBOX_X, proc.goldboxX)
        assertEquals(GoldBox.GOLDBOX_Y, proc.goldboxY)
        assertEquals((GoldBox.OBJPAL_SHOP_GOLDBOX shl 12) + GoldBox.OBJCHR_SHOP_GOLDBOX, proc.goldboxOam2)
        assertEquals(0x10 + GoldBox.OBJPAL_SHOP_GOLDBOX, appliedPal)
        assertEquals(2, fontResets)
        assertEquals(1, initTextCalls)
        assertEquals(Triple(6 * 0x20 + 28, GoldBox.TEXT_COLOR_SYSTEM_GOLD, GoldBox.TEXT_SPECIAL_G), glyphArgs)
        assertEquals(Triple(6 * 0x20 + 27, GoldBox.TEXT_COLOR_SYSTEM_BLUE, capturedGold), numberArgs)
        assertTrue(bg0Synced)

        // Verify 6 two-row columns cleared walking left from (27,6).
        for (c in 22..27) {
            assertEquals(0.toShort(), bg0[6 * 0x20 + c])
            assertEquals(0.toShort(), bg0[7 * 0x20 + c])
        }
        assertEquals(0x1234.toShort(), bg0[6 * 0x20 + 21])
        assertEquals(0x1234.toShort(), bg0[6 * 0x20 + 28])

        goldBox.goldBoxOnLoop(proc)
        assertEquals(Triple(proc.goldboxX, proc.goldboxY, proc.goldboxOam2), pushedOam)
    }
}
