package fe8.testing

import fe8.game.SoundWrapper
import fe8.game.save.BmSaveLib
import gba.core.VerifiesPort
import gba.testkit.ReferenceData
import gbafe.proc.ProcEngine
import gba.core.sram.CartSram
import java.io.File
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Differential verification for `EP-11g` against `ram_trace_bgm_proc_cancel`,
 * `ram_trace_bgm_start`, and `ram_trace_soundroom_unlock_sram` (`assets-4aefc71`, `assets-2a3e9e3`).
 */
class SoundWrapperUnlockDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()

    @Test
    @VerifiesPort("PlaySong", "StartOrChangeBgm", "StartBgm")
    fun bgmCancelStartAndPlayMatchCaptures() {
        val cancelDir = File(ref.root, "ram_trace_bgm_proc_cancel")
        val startDir = File(ref.root, "ram_trace_bgm_start")
        val cancelCalls = File(cancelDir, "calls.txt")
        val startCalls = File(startDir, "calls.txt")
        assumeTrue(cancelCalls.isFile && startCalls.isFile, "Missing EP11g capture calls.txt")

        fun parseCallArgs(callsFile: File): Map<String, List<Int>> =
            callsFile.readLines()
                .filter { it.isNotBlank() }
                .associate { line ->
                    val parts = line.trim().split(Regex("\\s+"))
                    val name = parts[0]
                    val r0 = parts[3].toLong(16).toInt()
                    val r1 = parts[4].toLong(16).toInt()
                    name to listOf(r0, r1)
                }

        fun u16Le(b: ByteArray, off: Int): Int =
            (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

        fun seedFrom(sound: SoundWrapper, ew: ByteArray) {
            sound.seedSoundState(
                songId = u16Le(ew, SOUND_ST + 0x04),
                isSongPlaying = ew[SOUND_ST + 0x06] != 0.toByte(),
                unk7 = ew[SOUND_ST + 0x07].toInt(),
                maxChannels = ew[SOUND_ST + 0x08].toInt(),
            )
        }

        fun assertMatchesExit(label: String, sound: SoundWrapper, ewExit: ByteArray) {
            assertEquals(u16Le(ewExit, SOUND_ST + 0x04), sound.songId, "$label songId")
            assertEquals(
                ewExit[SOUND_ST + 0x06] != 0.toByte(),
                sound.isSongPlaying,
                "$label isSongPlaying",
            )
            assertEquals(ewExit[SOUND_ST + 0x07].toInt(), sound.unk7, "$label unk7")
            assertEquals(ewExit[SOUND_ST + 0x08].toInt(), sound.maxChannels, "$label maxChannels")
        }

        val engine = ProcEngine()
        val sound = SoundWrapper(engine, null) { 0 }
        val unlockedSongs = mutableListOf<Int>()
        sound.onUnlockSoundRoomSong = { unlockedSongs.add(it) }

        val startArgs = parseCallArgs(startCalls)
        for (callName in listOf("StartBgm_1", "StartBgm_2")) {
            val args = checkNotNull(startArgs["call_${callName}_entry"]) { callName }
            val ewIn = File(startDir, "call_${callName}_entry.ewram.bin").readBytes()
            val ewOut = File(startDir, "call_${callName}_exit.ewram.bin").readBytes()
            seedFrom(sound, ewIn)
            sound.startBgm(args[0], if (args[1] == 0) -1 else args[1])
            assertMatchesExit("ram_trace_bgm_start/$callName", sound, ewOut)
        }

        for (callName in listOf("StartOrChangeBgm_1", "StartOrChangeBgm_2")) {
            val args = checkNotNull(startArgs["call_${callName}_entry"]) { callName }
            val ewIn = File(startDir, "call_${callName}_entry.ewram.bin").readBytes()
            val ewOut = File(startDir, "call_${callName}_exit.ewram.bin").readBytes()
            seedFrom(sound, ewIn)
            sound.startOrChangeBgm(args[0], args[1], -1)
            assertMatchesExit("ram_trace_bgm_start/$callName", sound, ewOut)
        }

        val play1Args = checkNotNull(startArgs["call_PlaySong_1_entry"])
        seedFrom(sound, File(startDir, "call_PlaySong_1_entry.ewram.bin").readBytes())
        unlockedSongs.clear()
        sound.playSong(play1Args[0], if (play1Args[1] == 0) -1 else play1Args[1])
        assertMatchesExit(
            "ram_trace_bgm_start/PlaySong_1",
            sound,
            File(startDir, "call_PlaySong_1_exit.ewram.bin").readBytes(),
        )
        assertEquals(listOf(play1Args[0]), unlockedSongs, "PlaySong unlock for 0x09")

        val cancelArgs = parseCallArgs(cancelCalls)
        unlockedSongs.clear()
        for (callName in listOf("PlaySong_1", "PlaySong_2")) {
            val args = checkNotNull(cancelArgs["call_${callName}_entry"]) { callName }
            val ewIn = File(cancelDir, "call_${callName}_entry.ewram.bin").readBytes()
            val ewOut = File(cancelDir, "call_${callName}_exit.ewram.bin").readBytes()
            seedFrom(sound, ewIn)
            sound.playSong(args[0], if (args[1] == 0) -1 else args[1])
            assertMatchesExit("ram_trace_bgm_proc_cancel/$callName", sound, ewOut)
        }
        assertEquals(
            listOf(
                cancelArgs.getValue("call_PlaySong_1_entry")[0],
                cancelArgs.getValue("call_PlaySong_2_entry")[0],
            ),
            unlockedSongs,
            "PlaySong unlocks captured songs < 128",
        )
    }

    @Test
    @VerifiesPort("UnlockSoundRoomSong")
    fun soundRoomUnlockMatchesSramCapture() {
        val dir = File(ref.root, "ram_trace_soundroom_unlock_sram")
        assumeTrue(File(dir, "calls.txt").isFile, "Missing soundroom unlock calls.txt")

        // Load SRAM before and after captured repeated calls (0x01, 0x43, 0x09).
        val sramBytes = File(dir, "s00607.sram.bin").readBytes()
        val expectedAfter = File(dir, "s01111.sram.bin").readBytes()
        val sram = CartSram().also { it.copyIn(sramBytes) }
        val saveLib = BmSaveLib(sram).also { it.sramInit() }

        // All three captured songs (0x01, 0x43, 0x09) are already unlocked in chapter1.sav.
        assertTrue(saveLib.isSoundRoomSongUnlocked(null, 0x01), "0x01 unlocked")
        assertTrue(saveLib.isSoundRoomSongUnlocked(null, 0x43), "0x43 unlocked")
        assertTrue(saveLib.isSoundRoomSongUnlocked(null, 0x09), "0x09 unlocked")
        for (song in listOf(0x01, 0x43, 0x09)) {
            saveLib.unlockSoundRoomSong(null, song)
        }
        val actualAfter = ByteArray(expectedAfter.size).also { sram.copyOut(it) }
        assertArrayEquals(expectedAfter, actualAfter, "SRAM unchanged for already-unlocked songs")

        // Verify unlocking fresh songs (incl. paired 0x54 -> 0x30) on a clean SRAM block.
        val freshLib = BmSaveLib(CartSram()).also {
            it.sramInit()
            it.eraseSoundRoomSaveData()
        }
        assertFalse(freshLib.isSoundRoomSongUnlocked(null, 0x54), "0x54 initially locked")
        freshLib.unlockSoundRoomSong(null, 0x54)
        assertTrue(freshLib.isSoundRoomSongUnlocked(null, 0x54), "0x54 now unlocked")
        assertTrue(freshLib.isSoundRoomSongUnlocked(null, 0x30), "0x54 pairs with 0x30")
        assertTrue(freshLib.loadAndVerifySoundRoomData(null), "checksum remains valid")
    }

    private companion object {
        const val SOUND_ST = 0x024E5C // gSoundSt (0x02024E5C - 0x02000000)
    }
}
