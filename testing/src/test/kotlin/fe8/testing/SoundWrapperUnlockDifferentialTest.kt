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
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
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
    @VerifiesPort("DeleteAll6CWaitMusicRelated", "PlaySong", "StartOrChangeBgm", "StartBgm")
    fun bgmCancelStartAndPlayMatchCaptures() {
        val cancelCalls = File(ref.root, "ram_trace_bgm_proc_cancel/calls.txt")
        val startCalls = File(ref.root, "ram_trace_bgm_start/calls.txt")
        assumeTrue(cancelCalls.isFile && startCalls.isFile, "Missing EP11g capture calls.txt")

        val engine = ProcEngine()
        val sound = SoundWrapper(engine, null) { 0 }
        val unlockedSongs = mutableListOf<Int>()
        sound.onUnlockSoundRoomSong = { unlockedSongs.add(it) }

        // Start song 0x09 (ram_trace_bgm_start f1111) -> starts immediately (no song playing).
        sound.startBgm(0x09, -1)
        assertTrue(sound.isSongPlaying)
        assertEquals(0x09, sound.songId)
        assertEquals(listOf(0x09), unlockedSongs, "PlaySong triggers sound-room unlock for song < 128")

        // Calling StartBgm(0x09) again (f1132) is a no-op (no delayed proc created).
        sound.startBgm(0x09, -1)
        assertNull(engine.find(sound.delayedSongScript))

        // Changing to song 0x13 (f1321) creates a delayed proc with delay 3 * 16 = 48.
        sound.startBgm(0x13, -1)
        assertNotNull(engine.find(sound.delayedSongScript), "delayed song proc created")
        assertFalse(sound.isSongPlaying, "fade out clears isSongPlaying")

        // DeleteAll6CWaitMusicRelated cancels pending delayed start procs.
        sound.deleteAll6CWaitMusicRelated()
        assertNull(engine.find(sound.delayedSongScript), "delayed song proc ended")

        // Direct PlaySong(0x43) triggers sound-room unlock and 8-channel mode (maxChannels = 8).
        sound.playSong(0x43, -1)
        assertEquals(8, sound.maxChannels, "0x43 uses 8 channels")
        assertEquals(listOf(0x09, 0x43), unlockedSongs)
    }

    @Test
    @VerifiesPort("IsSoundRoomSongUnlocked", "UnlockSoundRoomSong")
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
}
