package fe8.testing

import fe8.game.SoundWrapper
import fe8.game.bm.EfxSound
import gba.core.VerifiesPort
import gbafe.anim.Anim
import gbafe.proc.ProcEngine
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential wire test for `BA-p3e` (`src/banim-efxsound.c` + `SoundWrapper` BGM
 * override/restore) against `ram_trace_prologue_attack_gfx` and `ram_trace_prologue_battle_gfx`
 * (`BA-cap1`).
 */
class EfxBattleSoundWireTest {
    private val base: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out",
    )

    private fun readSoundSt(ewram: ByteArray): Triple<Int, Int, Int> {
        val buf = ByteBuffer.wrap(ewram).order(ByteOrder.LITTLE_ENDIAN)
        val unk2 = buf.getShort(0x24E5C + 2).toInt() and 0xFFFF
        val songId = buf.getShort(0x24E5C + 4).toInt() and 0xFFFF
        val mainBgm = buf.getInt(0x200A8)
        return Triple(unk2, songId, mainBgm)
    }

    private fun buildEfxSound(
        soundWrapper: SoundWrapper,
        initialHitSide: Int,
        factionPal: IntArray,
        sePlayed: MutableList<Pair<Int, Int>> = mutableListOf(),
    ): EfxSound = EfxSound(
        object : EfxSound.Env {
            override val isBmFlag5Set: Boolean = false
            override val isArenaBattle: Boolean = false
            override val isLinkArenaBattle: Boolean = false
            override val isHensei: Boolean = false
            override val distanceType: Int = 0
            override val initialHitSide: Int = initialHitSide
            override fun banimFactionPal(side: Int): Int = factionPal[side]
            override fun isBanimValid(side: Int): Boolean = true
            override fun banimTerrain(side: Int): Int = 0
            override fun banimCon(side: Int): Int = 9
            override fun banimIdx(side: Int): Int = 0
            override fun animPosition(anim: Anim): Int = 0
            override fun anotherSide(anim: Anim): Anim = anim
            override fun aisLayerId(anim: Anim): Int = 0
            override fun roundFlag(anim: Anim): Int = 0
            override fun isRoundCrit(anim: Anim): Boolean = false
            override fun hpLutOff(side: Int): Int = 0
            override fun efxHp(index: Int): Int = 10
            override fun lookupBanimSong(tableIndex: Int, soundType: Int, offset: Int): Int = -1
            override fun setBgmVolume(volume: Int) = soundWrapper.setBgmVolume(volume)
            override fun playSoundEffect(songId: Int) {
                sePlayed += songId to 0x100
            }
            override fun setSeVolume(volume: Int) = soundWrapper.setSeVolume(volume)
            override fun overrideBgm(songId: Int) = soundWrapper.overrideBgm(songId)
            override fun restoreBgm() = soundWrapper.restoreBgm()
            override fun makeBgmOverridePersist() = soundWrapper.makeBgmOverridePersist()
            override fun setSongPan(songId: Int, pan: Int) {}
            override fun screenToPan(x: Int): Int = 0
            override fun startSoundSeProc(songId: Int, volume: Int) {}
        },
    )

    @Test
    @VerifiesPort("EkrPlayMainBGM", "EkrRestoreBGM", "OverrideBgm", "RestoreBgm", "EfxPlaySE")
    fun matchesAttackGfxBgmOverrideAndRestore() {
        val atkDir = base.resolve("ram_trace_prologue_attack_gfx")
        val f1463 = readSoundSt(Files.readAllBytes(atkDir.resolve("f01463.ewram.bin")))
        val f1496 = readSoundSt(Files.readAllBytes(atkDir.resolve("f01496.ewram.bin")))
        val f1577 = readSoundSt(Files.readAllBytes(atkDir.resolve("f01577.ewram.bin")))
        val f1752Ewram = Files.readAllBytes(atkDir.resolve("f01752.ewram.bin"))
        val f1752SeExist = ByteBuffer.wrap(f1752Ewram).order(ByteOrder.LITTLE_ENDIAN)
            .getInt(0x200AC)
        val f1995 = readSoundSt(Files.readAllBytes(atkDir.resolve("f01995.ewram.bin")))

        val engine = ProcEngine()
        val soundWrapper = SoundWrapper(engine, sound = null, config = { 0 })
        soundWrapper.seedSoundState(
            songId = f1463.second,
            isSongPlaying = true,
            unk7 = 0,
            maxChannels = 0,
            overrideSongId = f1463.first,
        )
        val sePlayed = mutableListOf<Pair<Int, Int>>()
        val efxSound = buildEfxSound(soundWrapper, initialHitSide = 1, intArrayOf(1, 0), sePlayed)

        // Entry: map BGM active (song 9), gEkrMainBgmPlaying == 0.
        assertEquals(f1463.third, if (efxSound.mainBgmPlaying) 1 else 0)
        assertEquals(f1463.second, soundWrapper.songId)

        // EkrPlayMainBGM queues SONG_ATTACK (0x19) and moves map BGM into unk2.
        val chosen = efxSound.ekrPlayMainBgm()
        assertEquals(f1577.second, chosen)
        assertEquals(f1496.first, soundWrapper.overrideSongId)
        assertEquals(f1496.third, if (efxSound.mainBgmPlaying) 1 else 0)

        // Step delayed start proc 33 frames so SONG_ATTACK becomes active.
        repeat(33) { engine.run(engine.root(3)) }
        assertEquals(f1577.first, soundWrapper.overrideSongId)
        assertEquals(f1577.second, soundWrapper.songId)
        assertEquals(f1577.third, if (efxSound.mainBgmPlaying) 1 else 0)

        // EfxPlaySE registers gEfxSoundSeExist = 1 (matching f1752).
        efxSound.efxPlaySe(EfxSound.SONG_D2, 0x100)
        assertEquals(f1752SeExist, if (efxSound.soundSeExist) 1 else 0)
        assertEquals(1, sePlayed.size)
        efxSound.unregisterSoundSeExist()
        assertFalse(efxSound.soundSeExist)

        // EkrRestoreBGM restores song 9 and clears unk2 (matching f1995).
        efxSound.ekrRestoreBgm()
        assertEquals(f1995.first, soundWrapper.overrideSongId)
        assertEquals(f1995.second, soundWrapper.songId)
        assertTrue(soundWrapper.isSongPlaying)
    }

    @Test
    @VerifiesPort("EkrPlayMainBGM", "EkrRestoreBGM", "OverrideBgm", "RestoreBgm")
    fun matchesBattleGfxBgmOverrideAndRestore() {
        val batDir = base.resolve("ram_trace_prologue_battle_gfx")
        val f14429 = readSoundSt(Files.readAllBytes(batDir.resolve("f14429.ewram.bin")))
        val f14467 = readSoundSt(Files.readAllBytes(batDir.resolve("f14467.ewram.bin")))
        val f14648 = readSoundSt(Files.readAllBytes(batDir.resolve("f14648.ewram.bin")))
        val f15035 = readSoundSt(Files.readAllBytes(batDir.resolve("f15035.ewram.bin")))

        val engine = ProcEngine()
        val soundWrapper = SoundWrapper(engine, sound = null, config = { 0 })
        soundWrapper.seedSoundState(
            songId = f14429.second,
            isSongPlaying = true,
            unk7 = 0,
            maxChannels = 0,
            overrideSongId = f14429.first,
        )
        val efxSound = buildEfxSound(soundWrapper, initialHitSide = 1, intArrayOf(1, 0))

        val chosen = efxSound.ekrPlayMainBgm()
        assertEquals(f14648.second, chosen)
        assertEquals(f14467.first, soundWrapper.overrideSongId)
        assertEquals(f14467.third, if (efxSound.mainBgmPlaying) 1 else 0)

        repeat(33) { engine.run(engine.root(3)) }
        assertEquals(f14648.first, soundWrapper.overrideSongId)
        assertEquals(f14648.second, soundWrapper.songId)

        efxSound.ekrRestoreBgm()
        assertEquals(f15035.first, soundWrapper.overrideSongId)
        assertEquals(f15035.second, soundWrapper.songId)
    }
}
