package fe8.testing

import fe8.game.RomView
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
import org.junit.jupiter.api.Assumptions.assumeTrue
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

    /** An [EfxSound.Env] that does nothing, for a unit of weight 9 on plains. */
    private fun quietEnv(): EfxSound.Env {
        val engine = ProcEngine()
        return envOf(SoundWrapper(engine, sound = null, config = { 0 }))
    }

    private fun envOf(
        soundWrapper: SoundWrapper,
        initialHitSide: Int = 0,
        factionPal: IntArray = IntArray(2),
        sePlayed: MutableList<Pair<Int, Int>> = mutableListOf(),
    ): EfxSound.Env = object : EfxSound.Env {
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
        override fun animSoundLocation(anim: Anim): Int = 0
        override fun setSongPan(songId: Int, pan: Int) {}
        override fun screenToPan(x: Int): Int = 0
        override fun startSoundSeProc(songId: Int, volume: Int) {}
    }

    private fun buildEfxSound(
        soundWrapper: SoundWrapper,
        initialHitSide: Int,
        factionPal: IntArray,
        sePlayed: MutableList<Pair<Int, Int>> = mutableListOf(),
    ): EfxSound = EfxSound(envOf(soundWrapper, initialHitSide, factionPal, sePlayed))

    /**
     * A table of the fighters' sound commands: the songs are written from
     * `src/banim-efxsound.c: EfxPlaySEwithCmdCtrl` and `src/banim-main.c`, and those of the
     * terrain tables are read from the ROM at the addresses of the decomp's symbols. The unit
     * stands on plains (sound type 0) and weighs 9 (weight class 2).
     */
    @Test
    fun `every fighter sound command plays the game's song`() {
        val assets = base.parent.parent
        val rom = RomView.ofRom(Files.readAllBytes(assets.resolve("baserom.gba")))
        assumeTrue(ProcArrayDump.romNames().isNotEmpty(), "decomp nm file")
        val symbols = ProcArrayDump.romNames().entries.associate { it.value to it.key }
        fun fromTable(table: Int, offset: Int): Int {
            val address = symbols.getValue("gBanimSongTable$table")
            return rom.u16(rom.u32(address) + offset * 2)
        }

        var side = 0
        var banim = 0
        var otherBanim = 0
        var layer = 0
        val played = ArrayList<Int>()
        val sound = EfxSound(
            object : EfxSound.Env by quietEnv() {
                override fun banimIdx(side: Int): Int = if (side == 0) banim else otherBanim
                override fun animPosition(anim: Anim): Int = side
                override fun aisLayerId(anim: Anim): Int = layer
                override fun lookupBanimSong(tableIndex: Int, soundType: Int, offset: Int): Int =
                    EfxSound.lookupBanimSong(rom, tableIndex, soundType, offset)
                override fun playSoundEffect(songId: Int) {
                    played += songId
                }
            },
        )
        val anim = Anim()

        /** The song [command] starts, -1 for none. */
        fun play(command: Int): Int {
            sound.unregisterSoundSeExist()
            played.clear()
            val song = sound.playCommandSound(anim, command)
            assertEquals(if (song == -1) emptyList() else listOf(song), played, "cmd $command")
            return song
        }

        for (at in 0..1) {
            side = at
            banim = 0
            otherBanim = 0
            val weighed = side + 4
            val expected = linkedMapOf(
                25 to 0xD1,
                27 to fromTable(1, weighed),
                28 to fromTable(2, weighed),
                29 to fromTable(3, weighed),
                30 to fromTable(4, weighed),
                34 to 0xC9, 35 to 0xC8, 36 to 0xCA,
                37 to 0x262 + side,
                40 to 0xF6, 41 to 0x141, 42 to 0x142,
                43 to 0x266 + side,
                47 to 0x2F8,
                51 to 0xE7,
                52 to fromTable(1, weighed),
                53 to 0x264 + side,
                54 to 0xCE, 55 to 0xCF, 56 to 0xCB, 58 to 0x2D3,
                59 to -1,
                60 to 0x262 + side,
                62 to 0xF1, 63 to 0x136, 64 to 0x117, 65 to 0xEB, 66 to 0xEA,
                67 to 0x2CF, 68 to 0x2D0, 69 to 0x2D1, 70 to 0x2D2,
                72 to 0xED, 73 to 0x135, 74 to 0x134,
                75 to 0x2DD, 76 to 0x2DE, 77 to 0x2DF, 79 to 0x2F7,
                80 to -1,
                86 to 0x325, 87 to 0x326, 88 to 0x327,
                89 to fromTable(5, weighed),
                90 to 0x32A, 91 to 0x32B, 92 to 0x32C,
                93 to fromTable(6, weighed),
                94 to 0x32E, 95 to 0x332, 96 to 0x3B7, 97 to 0x32F, 98 to 0x330,
                99 to 0x331, 100 to 0x320, 101 to 0x321,
                102 to fromTable(7, weighed),
                103 to fromTable(8, weighed),
                104 to 0x3C0, 106 to 0x3C2, 107 to 0x3C3, 108 to 0x3C4,
                109 to fromTable(1, side),
                110 to fromTable(1, side + 2),
                111 to fromTable(1, side + 4),
                112 to fromTable(1, side + 6),
                115 to 0x322, 116 to 0x37D, 117 to 0x329, 118 to 0x37A, 119 to 0x37B,
                120 to 0x2E4, 121 to 0x37C, 122 to 0x37F, 123 to 0xDE,
            )
            for ((command, song) in expected) {
                assertEquals(song, play(command), "side $side cmd $command")
            }

            // Command 52 has its own entry against the animations 0xBC..0xBF.
            for (foe in 0xBC..0xBF) {
                if (side == 0) otherBanim = foe else banim = foe
                assertEquals(fromTable(1, side + 4), play(52), "cmd 52 against $foe")
            }
            // The mages' critical cast is silent; their neighbours in the table are heard.
            for ((own, song) in listOf(0x6A to -1, 0x6B to -1, 0x94 to -1, 0x6C to 0x2F8)) {
                if (side == 0) banim = own else otherBanim = own
                assertEquals(song, play(47), "cmd 47 of animation $own")
            }
        }
        layer = 1
        assertEquals(-1, play(47), "the front layer is silent")
        assertEquals(-1, play(54), "the front layer is silent")
    }

    /**
     * Over `TERRAIN_BRIDGE_14` a fighter whose picture has left its side of the screen takes the
     * water sounds (type 2) instead of the bridge's (type 5).
     */
    @Test
    fun `a fighter that leaves its bridge sounds as over the water`() {
        var side = 0
        var location = 0
        var terrain = 0x14
        var soundType = -1
        var pan = 0
        val sound = EfxSound(
            object : EfxSound.Env by quietEnv() {
                override fun animPosition(anim: Anim): Int = side
                override fun banimTerrain(side: Int): Int = terrain
                override fun animSoundLocation(anim: Anim): Int = location
                override fun setSongPan(songId: Int, value: Int) {
                    pan = value
                }
                override fun lookupBanimSong(tableIndex: Int, type: Int, offset: Int): Int {
                    soundType = type
                    return 0x100
                }
            },
        )

        /** The terrain sound type of a step by a fighter of [at] whose picture is at [x]. */
        fun typeAt(at: Int, x: Int): Int {
            side = at
            val anim = Anim()
            anim.xPosition = x - location
            sound.efxPlaySeWithCmdCtrl(anim, 27)
            return soundType
        }

        location = 8
        assertEquals(5, typeAt(0, 0x58), "left fighter at its edge")
        assertEquals(2, typeAt(0, 0x59), "left fighter past it")
        assertEquals(5, typeAt(1, 0x98), "right fighter at its edge")
        assertEquals(2, typeAt(1, 0x97), "right fighter past it")
        // The pan is that of the picture's middle, here x 0x97.
        assertEquals(0x78 - (0xF0 - 0x97) * (0xF0 - 0x97) / 0x78, pan)
        terrain = 0x13
        assertEquals(5, typeAt(1, 0x40), "a bridge of the other kind has no water arm")
    }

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
