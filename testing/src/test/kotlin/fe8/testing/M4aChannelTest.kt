package fe8.testing

import gba.audio.M4aChannel
import gba.audio.M4aTrack
import gba.core.VerifiesPort
import gba.testkit.ReferenceData
import java.io.File
import java.io.FileInputStream
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Channel volumes against every reference RAM dump: for each active DirectSound or CGB channel that
 * heads its track's channel chain (`track->chan`) on a track with no pending flag, `ChnVolSetAsm`
 * from the dumped inputs reproduces the dumped `rightVolume`/`leftVolume`.
 *
 * Only the head channel is checked: `ply_note` clears all `MPT_FLG_*CHG` bits after starting a
 * note, so older (releasing) channels keep the volume from before a `VOL` change in that tick.
 */
class M4aChannelTest {
    private val ref = ReferenceData.fromEnvironment()

    @Test
    @VerifiesPort("ChnVolSetAsm")
    fun `head channel volumes match the reference RAM dumps`() {
        assumeTrue(ref.available, "mGBA reference data not present (run tools/setup.sh)")
        var direct = 0
        var cgb = 0
        val seen = HashSet<Long>()
        val iw = ByteArray(IWRAM_READ_END)
        for (d in ref.root.listFiles().orEmpty()) {
            if (!d.isDirectory) continue
            for (f in d.listFiles().orEmpty()) {
                if (!f.name.endsWith(".iwram.bin")) continue
                readInto(f, iw)
                var ew: ByteArray? = null
                for (group in 0..1) {
                    val base = if (group == 0) DIRECT_CHANS else CGB_CHANS
                    val count = if (group == 0) 12 else 4
                    for (c in 0 until count) {
                        val o = base - IWRAM + c * CHANNEL_SIZE
                        val trackAddress = u32(iw, o + 0x2C)
                        if (iw[o].toInt() == 0 || trackAddress == 0) continue
                        val tb: ByteArray
                        val to: Int
                        if (trackAddress ushr 24 == 3) {
                            tb = iw
                            to = trackAddress - IWRAM
                        } else {
                            val loadedEw = ew ?: File(
                                f.path.replace(".iwram.bin", ".ewram.bin"),
                            ).readBytes().also { ew = it }
                            tb = loadedEw
                            to = trackAddress - EWRAM
                        }
                        if (tb[to].toInt() and 0x0F != 0 || u32(tb, to + 0x20) != o + IWRAM) {
                            continue
                        }
                        val volMR = tb[to + 0x10].toInt() and 0xFF
                        val volML = tb[to + 0x11].toInt() and 0xFF
                        val velocity = iw[o + 0x12].toInt() and 0xFF
                        val rhythmPan = iw[o + 0x14].toInt()
                        val wantR = iw[o + 2].toInt() and 0xFF
                        val wantL = iw[o + 3].toInt() and 0xFF
                        // volSet is a pure function of (rhythmPan, velocity, volMR, volML) on a
                        // fresh channel, so a case whose inputs and wanted volumes were all seen
                        // before cannot differ: still counted below, recomputation is skipped.
                        val key = (volMR.toLong() shl 40) or
                            (volML.toLong() shl 32) or
                            (velocity.toLong() shl 24) or
                            ((rhythmPan and 0xFF).toLong() shl 16) or
                            (wantR.toLong() shl 8) or
                            wantL.toLong()
                        if (seen.add(key)) {
                            val track = M4aTrack().apply {
                                this.volMR = volMR
                                this.volML = volML
                            }
                            val chan = M4aChannel().apply {
                                this.velocity = velocity
                                this.rhythmPan = rhythmPan
                            }
                            chan.volSet(track)
                            assertEquals(wantR, chan.rightVolume, "${f.path} $o right")
                            assertEquals(wantL, chan.leftVolume, "${f.path} $o left")
                        }
                        if (base == DIRECT_CHANS) direct++ else cgb++
                    }
                }
            }
        }
        assertTrue(direct > 10_000 && cgb > 100, "checked $direct DirectSound, $cgb CGB channels")
    }

    private fun readInto(file: File, dst: ByteArray) {
        FileInputStream(file).use { input ->
            var off = 0
            while (off < dst.size) {
                val n = input.read(dst, off, dst.size - off)
                if (n <= 0) break
                off += n
            }
        }
    }

    private fun u32(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8) or
            ((b[o + 2].toInt() and 0xFF) shl 16) or ((b[o + 3].toInt() and 0xFF) shl 24)

    private companion object {
        const val IWRAM = 0x03000000
        const val EWRAM = 0x02000000
        const val IWRAM_READ_END = 0x6610 // covers tracks, gSoundInfo.chans, and gCgbChans
        const val CHANNEL_SIZE = 0x40
        const val DIRECT_CHANS = 0x03005460 // gSoundInfo.chans (gSoundInfo + 0x50)
        const val CGB_CHANS = 0x03006510 // gCgbChans
    }
}
