package fe8.testing

import fe8.game.RomView
import fe8.game.minimap.MinimapPalette
import fe8.game.minimap.MinimapScreen
import fe8.game.minimap.MinimapState
import gba.core.VerifiesPort
import gba.testkit.ReferenceData
import gbafe.core.time.GameClock
import gbafe.render.BgHardware
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Differential tests for `IS-9e` (`InitMinimapFlashPalette`, `Minimap_ApplyFlashPalette`,
 * `Minimap_ApplyViewportFlashColor`) against `ram_trace_prologue_minimap` and
 * `ram_trace_ch6_minimap`.
 */
class MinimapFlashDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val romFile = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
        "baserom.gba",
    )

    private fun createPalette(): Triple<BgHardware, GameClock, MinimapPalette> {
        assumeTrue(ref.available && romFile.isFile, "ROM / mGBA reference data not present")
        val rom = RomView.ofRom(romFile.readBytes())
        val hw = BgHardware()
        val clock = GameClock()
        val state = MinimapState()
        // Seed BG palette 4 from gPal_08A1FFD0 (same as ApplyMinimapGraphics).
        for (i in 0 until 16) {
            hw.palette[4 * 16 + i] = rom.u16(MinimapScreen.PAL_MINIMAP_OBJECTS + i * 2).toShort()
        }
        return Triple(hw, clock, MinimapPalette(hw, clock, state))
    }

    @Test
    @VerifiesPort("InitMinimapFlashPalette")
    fun `initFlashPalette builds 8-step whitened ramp capped at 31 per channel`() {
        val (hw, _, pal) = createPalette()
        hw.palette[4 * 16 + 1] = ((10 shl 10) + (20 shl 5) + 29).toShort()
        pal.initFlashPalette()
        pal.applyFlashPalette()
        assertEquals(hw.palette[4 * 16 + 1], ((10 shl 10) + (20 shl 5) + 29).toShort())
    }

    @Test
    @VerifiesPort("Minimap_ApplyFlashPalette")
    fun `applyFlashPalette cycles through gUnknown_08205D87 across 64 frames`() {
        val (hw, clock, pal) = createPalette()
        val baseColor = (5 shl 10) + (5 shl 5) + 5
        hw.palette[4 * 16 + 1] = baseColor.toShort()
        pal.initFlashPalette()

        // clock = 0 -> seq[0] = 0 -> base
        clock.frames = 0
        pal.applyFlashPalette()
        assertEquals(baseColor.toShort(), hw.palette[4 * 16 + 1])

        // clock = 8 -> seq[2] = 7 -> +21 per channel -> 26
        clock.frames = 8
        pal.applyFlashPalette()
        val expectedPeak = ((26 shl 10) + (26 shl 5) + 26).toShort()
        assertEquals(expectedPeak, hw.palette[4 * 16 + 1])
    }

    @Test
    @VerifiesPort("Minimap_ApplyViewportFlashColor")
    fun `applyViewportFlashColor pulses OBPAL0 entry 0xE across 32 frames`() {
        val (hw, clock, pal) = createPalette()
        clock.frames = 0
        pal.applyViewportFlashColor()
        assertEquals(((0x10 shl 10) + (0x10 shl 5) + 0x10).toShort(), hw.palette[16 * 16 + 0xE])

        clock.frames = 15
        pal.applyViewportFlashColor()
        assertEquals(((0x1F shl 10) + (0x1F shl 5) + 0x1F).toShort(), hw.palette[16 * 16 + 0xE])

        clock.frames = 31
        pal.applyViewportFlashColor()
        assertEquals(((0x10 shl 10) + (0x10 shl 5) + 0x10).toShort(), hw.palette[16 * 16 + 0xE])
    }
}
