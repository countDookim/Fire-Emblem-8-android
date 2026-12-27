package fe8.testing

import fe8.game.bm.EfxUtils
import fe8.game.bm.modDec
import gba.core.VerifiesPort
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Differential test for `BA-p7a` (`EfxUtils` tilemap/exp-bar helpers and `EkrGauge.modDec`)
 * against `ram_trace_prologue_attack_gfx` (`BA-cap1`).
 */
class BattleExpBarGraphicsDifferentialTest {
    private val assets: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
    )
    private val atkDir: Path = assets.resolve("reference/out/ram_trace_prologue_attack_gfx")

    private fun readU16s(buf: ByteBuffer, offset: Int, count: Int): ShortArray =
        ShortArray(count) { i -> buf.getShort(offset + i * 2) }

    @Test
    @VerifiesPort("ModDec")
    fun matchesGekrGaugeDecoderAtF1577() {
        val ewram = ByteBuffer.wrap(Files.readAllBytes(atkDir.resolve("f01577.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)

        val hit0 = ewram.getShort(0x3E1B8).toInt()
        val hit1 = ewram.getShort(0x3E1BA).toInt()
        val dmg0 = ewram.getShort(0x3E1BC).toInt()
        val dmg1 = ewram.getShort(0x3E1BE).toInt()
        val crt0 = ewram.getShort(0x3E1C0).toInt()
        val crt1 = ewram.getShort(0x3E1C2).toInt()

        val actual = ShortArray(18)
        modDec(hit0, actual, 0)
        modDec(dmg0, actual, 3)
        modDec(crt0, actual, 6)
        modDec(hit1, actual, 9)
        modDec(dmg1, actual, 12)
        modDec(crt1, actual, 15)

        val expected = readU16s(ewram, 0x17700, 18)
        assertArrayEquals(expected, actual)

        // Check negative sentinel (-1) arm: blank, '-', '-'.
        val neg = ShortArray(3)
        modDec(-1, neg, 0)
        assertArrayEquals(shortArrayOf(11, 10, 10), neg)
    }

    @Test
    @VerifiesPort("EfxTmCpyBG", "FillBGRect", "EkrModifyBarfx")
    fun matchesBg1ExpBarTilemapAndBg0PanelFill() {
        val rom = ByteBuffer.wrap(Files.readAllBytes(assets.resolve("baserom.gba")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val ew1940 = ByteBuffer.wrap(Files.readAllBytes(atkDir.resolve("f01940.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val ew1577 = ByteBuffer.wrap(Files.readAllBytes(atkDir.resolve("f01577.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val vram1940 = ByteBuffer.wrap(Files.readAllBytes(atkDir.resolve("f01940.vram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)

        // Tsa_EkrExpBar (0x08803524): 18x3 tilemap copied to gBG1TilemapBuffer + (17 * 32 + 6).
        val tsa = readU16s(rom, 0x803524, 18 * 3)
        val bg1 = ShortArray(32 * 32)
        EfxUtils.efxTmCpyBg(
            src = tsa,
            srcOffset = 0,
            dst = bg1,
            dstOffset = 17 * 32 + 6,
            width = 18,
            height = 3,
            pal = 1,
            chr = 0x100,
        )
        for (row in 17..19) {
            for (col in 6..23) {
                val idx = row * 32 + col
                val expectedBuf = ew1940.getShort(0x234A8 + idx * 2)
                val expectedVram = vram1940.getShort(0x6800 + idx * 2)
                assertEquals(expectedBuf, expectedVram, "f1940 BG1 VRAM mismatch at ($col,$row)")
                assertEquals(expectedBuf, bg1[idx], "EfxTmCpyBG mismatch at ($col,$row)")
            }
        }

        // FillBGRect matches gBG0TilemapBuffer solid background strips at f1577.
        val bg0 = ShortArray(32 * 32)
        EfxUtils.fillBgRect(bg0, 18 * 32 + 6, width = 8, height = 1, pal = 2, chr = 0x085)
        EfxUtils.fillBgRect(bg0, 18 * 32 + 16, width = 6, height = 1, pal = 3, chr = 0x085)
        for (col in 6..13) {
            assertEquals(ew1577.getShort(0x22CA8 + (18 * 32 + col) * 2), bg0[18 * 32 + col])
        }
        for (col in 16..21) {
            assertEquals(ew1577.getShort(0x22CA8 + (18 * 32 + col) * 2), bg0[18 * 32 + col])
        }

        // EkrModifyBarfx: check empty (0), mid (34), and full (99) bar tile sequences (13 tiles).
        val bar = ShortArray(13)
        EfxUtils.ekrModifyBarfx(bar, 0, 0)
        assertArrayEquals(
            shortArrayOf(0, 7, 7, 7, 7, 7, 7, 7, 7, 7, 7, 7, 17),
            bar,
        )
        EfxUtils.ekrModifyBarfx(bar, 0, 34)
        assertArrayEquals(
            shortArrayOf(6, 16, 16, 16, 12, 7, 7, 7, 7, 7, 7, 7, 17),
            bar,
        )
        EfxUtils.ekrModifyBarfx(bar, 0, 99)
        assertArrayEquals(
            shortArrayOf(6, 16, 16, 16, 16, 16, 16, 16, 16, 16, 16, 16, 23),
            bar,
        )
    }
}
