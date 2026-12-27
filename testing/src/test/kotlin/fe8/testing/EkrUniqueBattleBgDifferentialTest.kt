package fe8.testing

import fe8.game.bm.EkrBanimBg
import gba.core.VerifiesPort
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential verification for `BA-p8c` (`EkrBanimBg`: `ekrBaStart_8055FE8`, `ekrBaStart_8056024`,
 * `ekrBaStart_8056078`, `PutBanimBG`, `PutBanimBgIMG`, `PutBanimBgTSA`, `PutBanimBgPAL`,
 * `EfxChapterMapFadeOUT`) against `ram_trace_banim_left_exp_and_bg` (`BA-cap4`).
 */
class EkrUniqueBattleBgDifferentialTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_banim_left_exp_and_bg",
    )

    private val romBytes: ByteArray = Files.readAllBytes(
        Path.of(System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"), "baserom.gba"),
    )

    private class FakeEnv(
        val bg: Int,
        val rom: ByteArray,
        val bgTableAddr: Int,
    ) : EkrBanimBg.Env {
        val log = mutableListOf<String>()
        val fadeSpeeds = mutableListOf<Int>()
        var lastUnk201Fad8 = -1
        var bg0Color0 = -1
        var bgSyncMask = 0
        var palSyncCount = 0

        override fun banimBg(): Int = bg
        override fun setUnk201Fad8(value: Int) {
            lastUnk201Fad8 = value
        }

        override fun battleBgDataPtr(index: Int, offset: Int): Int {
            val fileOff = (bgTableAddr - 0x08000000) + (index * 3 + offset) * 4
            return ByteBuffer.wrap(rom, fileOff, 4).order(ByteOrder.LITTLE_ENDIAN).int
        }

        override fun lz77UnCompVram(src: Int, dst: Int) {
            log.add("img:${src.toUInt().toString(16)}->${dst.toUInt().toString(16)}")
        }

        override fun lz77UnCompWram(src: Int, dst: Int) {
            log.add("tsa:${src.toUInt().toString(16)}")
        }

        override fun cpuFastFill16(value: Int, dst: Int, size: Int) {
            log.add("fill:$value:${dst.toUInt().toString(16)}:$size")
        }

        override fun efxTmCpyBg(width: Int, height: Int, pal: Int, baseTile: Int) {
            log.add("tm:$width:$height:$pal:$baseTile")
        }

        override fun lz77UnCompPalBg6(src: Int) {
            log.add("pal:${src.toUInt().toString(16)}")
        }

        override fun setPalBg0Color0(color: Int) {
            bg0Color0 = color
        }

        override fun enableBgSync(mask: Int) {
            bgSyncMask = bgSyncMask or mask
        }

        override fun unpackChapterMapPalette() {
            log.add("unpackMapPal")
        }

        override fun efxPalBlackInOut(startPal: Int, count: Int, ref: Int) {
            assertEquals(6, startPal)
            assertEquals(10, count)
            fadeSpeeds.add(ref)
        }

        override fun enablePaletteSync() {
            palSyncCount++
        }
    }

    @Test
    @VerifiesPort(
        "ekrBaStart_8055FE8",
        "ekrBaStart_8056024",
        "ekrBaStart_8056078",
        "PutBanimBG",
        "PutBanimBgIMG",
        "PutBanimBgTSA",
        "PutBanimBgPAL",
        "EfxChapterMapFadeOUT",
    )
    fun matchesUniqueBattleBgLoadAndFadeOutSequence() {
        val calls = Files.readAllLines(runDir.resolve("calls.txt"))
        val banimBgWatch = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("banimbg.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)

        // Captured gBanimBG at f1678 is 3; PutBanimBG is called with r0 = 2 (gBanimBG - 1).
        val capturedBg = banimBgWatch.getShort(1678 * 2).toInt()
        assertEquals(3, capturedBg)
        val putCall = calls.first { it.startsWith("call_PutBanimBG_1_entry 1678 ") }.split(" ")
        val capturedBgIndex = putCall[3].toInt(16)
        assertEquals(capturedBg - 1, capturedBgIndex)

        // Extract the exact 9 fade speeds recorded for EfxChapterMapFadeOUT_1..9 (f1669..1677).
        val capturedFadeSpeeds = (1..9).map { idx ->
            val parts = calls.first {
                it.startsWith("call_EfxChapterMapFadeOUT_${idx}_entry ")
            }.split(" ")
            parts[3].toInt(16)
        }

        // Look up actual gBattleBGDataTable address from fireemblem8.nm.txt.
        val nmPath = Path.of(
            System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
            "fireemblem8.nm.txt",
        )
        val bgTableAddr = Files.readAllLines(nmPath)
            .first { it.endsWith(" gBattleBGDataTable") }
            .split(" ")[0]
            .toInt(16)

        val env = FakeEnv(bg = capturedBg, rom = romBytes, bgTableAddr = bgTableAddr)

        // 1. ekrBaStart_8055FE8 -> EfxChapterMapFadeOUT matches captured fade speeds 1..9 exactly.
        val proc = EkrBanimBg.StartingProcState()
        for (tick in 0 until 9) {
            EkrBanimBg.ekrBaStart8055FE8(env, proc)
            if (tick < 8) assertFalse(proc.broken)
        }
        assertTrue(proc.broken)
        assertEquals(0, proc.timer)
        assertEquals(capturedFadeSpeeds, env.fadeSpeeds)
        assertEquals(9, env.palSyncCount)

        // 2. ekrBaStart_8056024 -> PutBanimBG -> IMG, clear tile, TSA, PAL, sync.
        env.log.clear()
        env.fadeSpeeds.clear()
        proc.broken = false
        EkrBanimBg.ekrBaStart8056024(env, proc)
        assertTrue(proc.broken)
        assertEquals(0x6, env.lastUnk201Fad8)
        assertEquals(0, env.bg0Color0)
        assertEquals(EkrBanimBg.BG3_SYNC_BIT, env.bgSyncMask)
        assertEquals(listOf(0x10), env.fadeSpeeds)
        val imgPtr = env.battleBgDataPtr(capturedBgIndex, 0).toUInt().toString(16)
        val tsaPtr = env.battleBgDataPtr(capturedBgIndex, 1).toUInt().toString(16)
        val palPtr = env.battleBgDataPtr(capturedBgIndex, 2).toUInt().toString(16)
        assertEquals(
            listOf(
                "img:$imgPtr->6008000",
                "fill:0:600ffe0:32",
                "tsa:$tsaPtr",
                "tm:30:20:6:0",
                "pal:$palPtr",
            ),
            env.log,
        )

        // 3. ekrBaStart_8056078 fades palette in from 0x10 down to 0 over 9 ticks.
        env.fadeSpeeds.clear()
        proc.broken = false
        for (tick in 0 until 9) {
            EkrBanimBg.ekrBaStart8056078(env, proc)
            if (tick < 8) assertFalse(proc.broken)
        }
        assertTrue(proc.broken)
        assertEquals(0, proc.timer)
        assertEquals(0x10, env.fadeSpeeds.first())
        assertEquals(0, env.fadeSpeeds.last())
        assertEquals(9, env.fadeSpeeds.size)

        // 4. Direct capture check: f01775 BG0 palette color 0 is black (0).
        val pal1775 = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("f01775.pal.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0, pal1775.getShort(0).toInt())
    }
}
