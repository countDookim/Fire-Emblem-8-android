package fe8.testing

import fe8.game.bm.EfxUtils
import fe8.game.bm.EkrScreenFx
import gba.core.VerifiesPort
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential test for `BA-p9h` (`EkrScreenFx` and `EfxUtils` palette fade/split helpers)
 * against `ram_trace_prologue_attack_gfx` (`f01485.io.bin`, `f01463.pal.bin`, `f01496.pal.bin`).
 */
class EkrPanelsAndEntryPixelsDifferentialTest {
    private val assets: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
    )
    private val atkDir: Path = assets.resolve("reference/out/ram_trace_prologue_attack_gfx")

    @Test
    @VerifiesPort("EfxClearScreenFx", "sub_8051E00")
    fun matchesBattleBgOffsetsAndPrioritiesAtF1496() {
        val io = ByteBuffer.wrap(Files.readAllBytes(atkDir.resolve("f01496.io.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)

        val tileOffsets = IntArray(4)
        val mapOffsets = IntArray(4)
        val priorities = IntArray(4)
        var terrainStarted = false
        var hudPrepared = false
        val syncMasks = mutableListOf<Int>()
        var defaultColorEffects = false

        val fx = EkrScreenFx(
            object : EkrScreenFx.Env {
                override val isArenaBattle: Boolean = false
                override val distanceType: Int = 0
                override fun banimFloorFx(side: Int): Int = 0
                override val snowWeather: Int = 0
                override fun setDispMode(mode: Int, obj1d: Int) {
                    assertEquals(0, mode)
                    assertEquals(0, obj1d)
                }
                override fun setDispEnable(bg0: Int, bg1: Int, bg2: Int, bg3: Int, obj: Int) {
                    assertEquals(listOf(1, 1, 1, 1, 1), listOf(bg0, bg1, bg2, bg3, obj))
                }
                override fun setBgPosition(bg: Int, x: Int, y: Int) {
                    assertEquals(0, x)
                    assertEquals(0, y)
                }
                override fun setBgTileOffset(bg: Int, offset: Int) {
                    tileOffsets[bg] = offset
                }
                override fun setBgMapOffset(bg: Int, offset: Int) {
                    mapOffsets[bg] = offset
                }
                override fun setBgPriority(bg: Int, priority: Int) {
                    priorities[bg] = priority
                }
                override fun clearBgTilemaps012() {}
                override fun startTerrainFx(
                    terrainL: Int,
                    palL: Int,
                    chrL: Int,
                    terrainR: Int,
                    palR: Int,
                    chrR: Int,
                    distance: Int,
                    bgIndex: Int,
                    snowWeather: Int,
                ) {
                    assertEquals(4, palL)
                    assertEquals(5, palR)
                    assertEquals(640, chrL)
                    assertEquals(640, chrR)
                    assertEquals(2, bgIndex)
                    terrainStarted = true
                }
                override fun loadHudTextAndGfx() { hudPrepared = true }
                override fun enablePaletteSync() {}
                override fun enableBgSyncMask(mask: Int) { syncMasks += mask }
                override fun setDefaultColorEffects() { defaultColorEffects = true }
            },
        )

        fx.efxClearScreenFx()

        for (bg in 0..3) {
            val bgcnt = io.getShort(0x08 + bg * 2).toInt() and 0xFFFF
            val capPriority = bgcnt and 0x3
            val capTileOffset = ((bgcnt ushr 2) and 0x3) * 0x4000
            val capMapOffset = ((bgcnt ushr 8) and 0x1F) * 0x800
            assertEquals(capPriority, priorities[bg], "BG$bg priority")
            assertEquals(capTileOffset, tileOffsets[bg], "BG$bg tile offset")
            assertEquals(capMapOffset, mapOffsets[bg], "BG$bg map offset")
        }
        assertTrue(terrainStarted)
        assertTrue(hudPrepared)
        assertEquals(listOf(1, 2, 4), syncMasks)
        assertTrue(defaultColorEffects)
    }

    @Test
    @VerifiesPort("EfxPalBlackInOut")
    fun verifiesGaugePaletteCopyTablesAndBlackFadeSplit() {
        val palWatch = ByteBuffer.wrap(Files.readAllBytes(atkDir.resolve("pal.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)

        // Diff EfxPalBlackInOut directly against captured BG palette row 6 fade f1463 -> f1480.
        val row6Start = ShortArray(16) { i ->
            palWatch.getShort((1463 - 1) * 1024 + 6 * 32 + i * 2)
        }
        val row6Faded = ShortArray(16) { i ->
            palWatch.getShort((1480 - 1) * 1024 + 6 * 32 + i * 2)
        }
        val work = row6Start.copyOf()
        EfxUtils.efxPalBlackInOut(work, line = 0, length = 1, ref = 4)
        assertArrayEquals(row6Faded, work)

        val rom = ByteBuffer.wrap(Files.readAllBytes(assets.resolve("baserom.gba")))
            .order(ByteOrder.LITTLE_ENDIAN)

        // sub_8050E40 sanity check against ROM table gUnknown_08802904.
        val palTable = ShortArray(16 * 16) { i -> rom.getShort(0x802904 + i * 2) }
        val indices = shortArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 0xFF)
        val dst = ShortArray(13 * 16)
        EkrScreenFx.sub8050E40(indices, palTable, dst)
        assertEquals(palTable[0], dst[0])
        assertEquals(palTable[0x0F * 16 + 3], dst[10 * 16 + 3])
        assertEquals(0, dst[0x0C * 16])

        // sub_8051238 table selection checks.
        assertEquals(0x085B955C, EkrScreenFx.sub8051238(1, 0))
        assertEquals(0x085B9574, EkrScreenFx.sub8051238(1, 1))
        assertEquals(0x085B958C, EkrScreenFx.sub8051238(1, 2))
        assertEquals(0x085B95A4, EkrScreenFx.sub8051238(0, 0))
        assertEquals(0x085B95BC, EkrScreenFx.sub8051238(0, 1))
        assertEquals(0x085B95D4, EkrScreenFx.sub8051238(0, 2))

        // EfxSplitColor + EfxDecodeSplitedPalette round-trip cleanly.
        val split1 = ByteArray(16 * 3)
        val split2 = ByteArray(16 * 3)
        EfxUtils.efxSplitColor(row6Start, 0, split1, 16)
        EfxUtils.efxSplitColor(row6Faded, 0, split2, 16)
        val deltas = ShortArray(16 * 3) { i ->
            ((split2[i].toInt() - split1[i].toInt()) * 0x100 / 16).toShort()
        }
        val decoded0 = ShortArray(16)
        EfxUtils.efxDecodeSplitedPalette(decoded0, split1, split2, deltas, 16, ref = 0, unk = 16)
        assertArrayEquals(row6Start, decoded0)
        val decodedEnd = ShortArray(16)
        EfxUtils.efxDecodeSplitedPalette(decodedEnd, split1, split2, deltas, 16, ref = 16, unk = 16)
        assertArrayEquals(row6Faded, decodedEnd)
    }
}
