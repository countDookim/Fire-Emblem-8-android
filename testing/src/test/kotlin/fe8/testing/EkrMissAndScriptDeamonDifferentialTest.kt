package fe8.testing

import fe8.game.bm.EkrMissRound
import gba.core.VerifiesPort
import gbafe.anim.Anim
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential test for `BA-p10b` (`EkrMissRound`) against `ram_trace_prologue_battle_gfx`
 * (`f14730..f14785` miss/avoid and `f15035..f15085` `ProcScr_ScriptBattleDeamon`, `BA-cap1`).
 */
class EkrMissAndScriptDeamonDifferentialTest {
    private val batDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_prologue_battle_gfx",
    )

    private fun hasProc(procs: ByteBuffer, frame: Int, addr: Int): Boolean {
        val base = (frame - 1) * 0x1B00
        for (i in 0 until 64) {
            if (procs.getInt(base + i * 0x6C) == addr) return true
        }
        return false
    }

    @Test
    @VerifiesPort(
        "CheckRoundMiss",
        "GetAnimPosition",
        "GetAnimAnotherSide",
        "NewEfxAvoid",
        "EfxAvoidMain",
        "NewEkrsubAnimeEmulator",
        "EkrsubAnimeEmulatorMain",
        "ScriptBattleDeamon",
    )
    fun matchesBattleGfxMissAvoidAndScriptDeamon() {
        val procs = ByteBuffer.wrap(Files.readAllBytes(batDir.resolve("procs.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val animRound = ByteBuffer.wrap(Files.readAllBytes(batDir.resolve("animround.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)

        // Round 0 at f14730: Seth/Valter miss entry present in gAnimRoundData.
        val roundBase = (14730 - 1) * 40
        val roundTypes = ShortArray(4) { i -> animRound.getShort(roundBase + i * 2) }
        assertTrue(roundTypes.any { EkrMissRound.checkRoundMiss(it.toInt()) })
        assertTrue(EkrMissRound.checkRoundMiss(EkrMissRound.ANIM_ROUND_TAKING_MISS_CLOSE))
        assertTrue(EkrMissRound.checkRoundMiss(EkrMissRound.ANIM_ROUND_TAKING_MISS_FAR))
        assertFalse(EkrMissRound.checkRoundMiss(0))

        val animL = Anim().apply {
            state2 = 0
            xPosition = 0x50
        }
        val animR = Anim().apply {
            state2 = EkrMissRound.ANIM_BIT2_POS_RIGHT
            xPosition = 0xA0
        }
        val gAnims = arrayOf<Anim?>(animL, null, animR, null)

        assertEquals(0, EkrMissRound.getAnimPosition(animL))
        assertEquals(1, EkrMissRound.getAnimPosition(animR))
        assertSame(animR, EkrMissRound.getAnimAnotherSide(animL, gAnims))
        assertSame(animL, EkrMissRound.getAnimAnotherSide(animR, gAnims))

        // EfxAvoid starts at f14730 (DamageMoji spawned) and breaks after 0x1E (30) ticks.
        val avoidAddr = 0x085B9664
        val scriptDeamonAddr = 0x08591F18
        assertTrue(hasProc(procs, 14730, avoidAddr))
        assertFalse(hasProc(procs, 14765, avoidAddr))

        var mojiSpawned = false
        val played = mutableListOf<Triple<Int, Int, Int>>()
        val avoidEnv = object : EkrMissRound.AvoidEnv {
            override var hpBarCount: Int = 0
            override val gAnims: Array<Anim?> = gAnims
            override fun startDamageMojiEffect(anim: Anim?, hitted: Int) {
                assertSame(animL, anim)
                assertEquals(1, hitted)
                mojiSpawned = true
            }
            override fun playSeAt(songId: Int, volume: Int, x: Int) {
                played += Triple(songId, volume, x)
            }
        }
        val avoid = EkrMissRound.newEfxAvoid(animL, avoidEnv)
        assertNotNull(avoid)
        assertNull(EkrMissRound.newEfxAvoid(animL, avoidEnv))
        assertTrue(mojiSpawned)
        assertEquals(listOf(Triple(EkrMissRound.SONG_D7, 0x100, 0x50)), played)

        var broke = false
        for (tick in 1..30) {
            broke = EkrMissRound.efxAvoidMain(avoid!!)
            if (tick < 30) assertFalse(broke)
        }
        assertTrue(broke)

        // NewEkrsubAnimeEmulator / EkrsubAnimeEmulatorMain: single-sprite -> STOP (type 0).
        val scr = intArrayOf(
            (2 shl 28) or 0x00123456, // delay 2, sprite ptr
            0x80000000.toInt(), // ANIM_INS_TYPE_STOP
        )
        val emu = EkrMissRound.newEkrsubAnimeEmulator(
            x = 0x50,
            y = 0x40,
            animScr = scr,
            type = 0,
            oam2Base = 0x2100,
            oamBase = 0,
        )
        var drawn = 0
        assertFalse(EkrMissRound.ekrsubAnimeEmulatorMain(emu) { _, x, y, _, _ ->
            assertEquals(0x50, x)
            assertEquals(0x40, y)
            drawn++
        })
        assertFalse(EkrMissRound.ekrsubAnimeEmulatorMain(emu) { _, _, _, _, _ -> drawn++ })
        assertTrue(EkrMissRound.ekrsubAnimeEmulatorMain(emu))
        assertEquals(2, drawn)

        // ScriptBattleDeamon active while battle locked (f15035), gone after unlock (f15085).
        assertTrue(hasProc(procs, 15035, scriptDeamonAddr))
        assertFalse(hasProc(procs, 15085, scriptDeamonAddr))
        var lock = 1
        var reloaded = false
        var marked = 0
        val sdEnv = object : EkrMissRound.ScriptBattleEnv {
            override val gameLock: Int get() = lock
            override fun reloadBmStatus() { reloaded = true }
            override fun setEvtProcMark(mark: Int) { marked = mark }
        }
        assertFalse(EkrMissRound.scriptBattleDeamon(0, sdEnv))
        assertFalse(reloaded)
        lock = 0
        assertTrue(EkrMissRound.scriptBattleDeamon(0, sdEnv))
        assertTrue(reloaded)
        assertEquals(EkrMissRound.PROC_MARK_EVENT, marked)
    }
}
