package fe8.testing

import gba.audio.M4aBus
import gba.audio.M4aDriver
import gba.audio.M4aPitch
import gba.core.VerifiesPort
import gba.testkit.ReferenceData
import java.io.File
import java.io.FileInputStream
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * m4a pitch math against the ROM and mGBA: the generated tables equal `gScaleTable` / `gFreqTable`,
 * and every active DirectSound channel in every reference RAM dump holds
 * `SoundChannel.freq == MidiKeyToFreq(wav, max(0, ky + track.keyM), track.pitM)` (as `MPlayMain`
 * and `ply_note` store it); likewise `CgbChannel.fr` and `MidiKeyToCgbFreq` (the traces only hold
 * channels 1..3; the noise branch is a table lookup checked against the ROM).
 */
class M4aPitchTest {
    private val ref = ReferenceData.fromEnvironment()
    private val romFile = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
        "baserom.gba",
    )

    @Test
    fun `generated scale and frequency tables equal the ROM`() {
        assumeTrue(romFile.isFile, "ROM not present (run tools/setup.sh)")
        val rom = TestRom.bytes(romFile)
        for (k in 0 until 180) {
            val v = rom[SCALE_TABLE + k].toInt() and 0xFF
            assertEquals(v, M4aPitch.scaleTableEntry(k), "key $k")
        }
        for (n in 0 until 12) {
            assertEquals(u32(rom, FREQ_TABLE + 4 * n), M4aPitch.freqTableEntry(n), "n $n")
        }
        for (k in 0 until 132) {
            val v = rom[CGB_SCALE_TABLE + k].toInt() and 0xFF
            assertEquals(v, M4aPitch.cgbScaleTableEntry(k), "cgb key $k")
        }
        for (n in 0 until 12) {
            val o = CGB_FREQ_TABLE + 2 * n
            val v = (rom[o].toInt() and 0xFF) or (rom[o + 1].toInt() shl 8)
            assertEquals(v, M4aPitch.cgbFreqTableEntry(n), "cgb n $n")
        }
        for (i in 0 until 60) {
            val v = rom[NOISE_TABLE + i].toInt() and 0xFF
            assertEquals(v, M4aPitch.noiseTableEntry(i), "noise $i")
        }
    }

    @Test
    @VerifiesPort("MidiKeyToFreq")
    fun `DirectSound channel frequencies match every reference RAM dump`() {
        assumeTrue(ref.available && romFile.isFile, MISSING)
        val rom = TestRom.bytes(romFile)
        val keys = HashSet<Int>()
        var checked = 0
        var staleChecked = 0
        // midiKeyToFreq is pure in (wave freq, key, fine adjust); once a (inputs, want) tuple has
        // matched midiKeyToFreq exactly, any later occurrence with the same tuple also matches and
        // need not be recomputed. Mismatches are NEVER added to `seen` so every stale channel and
        // every potential non-stale mismatch is checked against its own directory history.
        val seen = LongPairSet()
        val iw = ByteArray(IWRAM_READ_END)
        for (dirDumps in iwramDumpsByDir) {
            var prevStepDump: DumpEntry? = null
            for (entry in dirDumps) {
                val f = entry.file
                readInto(f, iw)
                var ew: ByteArray? = null
                for (c in 0 until 12) {
                    val o = SOUND_INFO + 0x50 + c * 0x40
                    // Off, or a CGB channel.
                    if (iw[o].toInt() == 0 || iw[o + 1].toInt() and 7 != 0) continue
                    val track = u32(iw, o + 0x2C)
                    if (track == 0) continue
                    val waveAddr = u32(iw, o + 0x24)
                    if ((track ushr 24 == 2 || waveAddr ushr 24 == 2) && ew == null) {
                        ew = readEwram(f)
                    }
                    val tb: ByteArray
                    val to: Int
                    when (track ushr 24) {
                        3 -> {
                            tb = iw
                            to = track - IWRAM
                        }
                        2 -> {
                            tb = ew!!
                            to = track - EWRAM
                        }
                        else -> {
                            tb = rom
                            to = track - ROM
                        }
                    }
                    val wb: ByteArray
                    val wo: Int
                    when (waveAddr ushr 24) {
                        3 -> {
                            wb = iw
                            wo = waveAddr - IWRAM
                        }
                        2 -> {
                            wb = ew!!
                            wo = waveAddr - EWRAM
                        }
                        else -> {
                            wb = rom
                            wo = waveAddr - ROM
                        }
                    }
                    val key = maxOf(0, (iw[o + 8].toInt() and 0xFF) + tb[to + 8])
                    val waveFreq = u32(wb, wo + 4)
                    val fine = tb[to + 9].toInt() and 0xFF
                    val want = u32(iw, o + 0x20)
                    val inputs = (waveFreq.toLong() and 0xFFFFFFFFL) or (key.toLong() shl 32)
                    val outputs = (want.toLong() and 0xFFFFFFFFL) or (fine.toLong() shl 32)
                    if (!seen.contains(inputs, outputs)) {
                        val got = M4aPitch.midiKeyToFreq(waveFreq, key, fine)
                        if (want == got) {
                            seen.add(inputs, outputs)
                        } else {
                            // A channel with a newer note on its track (`pp` != 0) may keep an
                            // older pitch: `ply_note` ends with `track->flags &= 0xF0`, dropping
                            // a pitch change pending for older channels (see M4aNoteFlagsTest;
                            // ram_trace_prologue_end r06620, r06870). Verify the exact stale
                            // frequency by replaying from the previous dump in the same capture.
                            val newer = u32(iw, o + 0x30) != 0
                            assertTrue(newer, "${f.path} channel $c: want=$want got=$got (pp=0)")
                            verifyStaleChannel(rom, prevStepDump, entry, c, want, got)
                            staleChecked++
                        }
                    }
                    keys += key
                    checked++
                }
                if (entry.step != null) prevStepDump = entry
            }
        }
        assertTrue(checked > 1000 && keys.size > 20, "checked $checked channels, ${keys.size} keys")
        assertTrue(staleChecked >= 2, "expected >= 2 stale channel checks, got $staleChecked")
    }

    @Test
    @VerifiesPort("MidiKeyToCgbFreq")
    fun `CGB channel frequencies match every reference RAM dump`() {
        assumeTrue(ref.available && romFile.isFile, MISSING)
        var checked = 0
        // midiKeyToCgbFreq is pure in (channel number, key, fine adjust): see the DirectSound test.
        val seen = HashSet<Long>()
        val iw = ByteArray(IWRAM_READ_END)
        for (dirDumps in iwramDumpsByDir) {
            for (entry in dirDumps) {
                val f = entry.file
                readInto(f, iw)
                var ew: ByteArray? = null
                for (c in 0 until 4) {
                    val o = CGB_CHANS + c * 0x40
                    val track = u32(iw, o + 0x2C)
                    if (iw[o].toInt() == 0 || track == 0) continue
                    val tb: ByteArray
                    val to: Int
                    if (track ushr 24 == 3) {
                        tb = iw
                        to = track - IWRAM
                    } else {
                        val loadedEw = ew ?: readEwram(f).also { ew = it }
                        tb = loadedEw
                        to = track - EWRAM
                    }
                    val key = maxOf(0, (iw[o + 8].toInt() and 0xFF) + tb[to + 8])
                    val fine = tb[to + 9].toInt() and 0xFF
                    val want = u32(iw, o + 0x20)
                    val id = (want.toLong() and 0xFFFFFFFFL) or (key.toLong() shl 32) or
                        (fine.toLong() shl 44) or ((c + 1).toLong() shl 52)
                    if (seen.add(id)) {
                        val got = M4aPitch.midiKeyToCgbFreq(c + 1, key, fine)
                        assertEquals(want, got, "${f.path} CGB channel ${c + 1}")
                    }
                    checked++
                }
            }
        }
        assertTrue(checked > 100, "checked $checked CGB channels")
    }

    @Test
    fun `noise channel frequencies are the clamped ROM noise table entries`() {
        assumeTrue(romFile.isFile, "ROM not present (run tools/setup.sh)")
        val rom = TestRom.bytes(romFile)
        for (key in 0..127) {
            // MidiKeyToCgbFreq, chan 4: key <= 20 -> 0, else key - 21 capped at 59.
            val index = if (key <= 20) 0 else minOf(key - 21, 59)
            val want = rom[NOISE_TABLE + index].toInt() and 0xFF
            assertEquals(want, M4aPitch.midiKeyToCgbFreq(4, key, 0), "noise key $key")
        }
    }

    private fun verifyStaleChannel(
        rom: ByteArray,
        prevDump: DumpEntry?,
        curDump: DumpEntry,
        channel: Int,
        want: Int,
        got: Int,
    ) {
        val prev = prevDump
        assertNotNull(prev, "${curDump.file.path} channel $channel: no previous dump (want=$want)")
        val prevStep = prev!!.step
        val curStep = curDump.step
        assertNotNull(prevStep, "${prev.file.path}: missing manifest step")
        assertNotNull(curStep, "${curDump.file.path}: missing manifest step")
        val delta = curStep!! - prevStep!!
        assertTrue(delta >= 0, "${curDump.file.path}: step $curStep < previous $prevStep")
        val prevIw = prev.file.readBytes()
        val prevFreq = u32(prevIw, SOUND_INFO + 0x50 + channel * 0x40 + 0x20)
        if (delta <= 1) {
            assertEquals(
                prevFreq,
                want,
                "${curDump.file.path} channel $channel: stale freq $want != prev $prevFreq " +
                    "(got=$got)",
            )
            return
        }
        val prevEw = File(prev.file.path.replace(".iwram.bin", ".ewram.bin")).readBytes()
        val (_, info) = M4aRam.sound(prevIw)
        val bus = M4aBus { a ->
            val (buf, off) = mem(prevIw, prevEw, rom, a)
            buf[off].toInt() and 0xFF
        }
        val driver = M4aDriver(bus, info, info.chain())
        repeat(delta) {
            driver.frame()
            assertEquals(
                0,
                driver.sequencer.unsupported,
                "${curDump.file.path} channel $channel: unmodelled sequencer cmd during replay",
            )
        }
        val simChan = info.chans[channel]
        assertNotNull(
            simChan.prev,
            "${curDump.file.path} channel $channel: replayed channel lacks newer note",
        )
        assertEquals(
            want,
            simChan.frequency,
            "${curDump.file.path} channel $channel: stale freq $want != replayed " +
                "${simChan.frequency} from ${prev.file.name} (+$delta frames, " +
                "prevFreq=$prevFreq, got=$got)",
        )
    }

    private fun mem(iw: ByteArray, ew: ByteArray, rom: ByteArray, a: Int): Pair<ByteArray, Int> =
        when (a ushr 24) {
            3 -> iw to a - IWRAM
            2 -> ew to a - EWRAM
            else -> rom to a - ROM
        }

    private data class DumpEntry(val file: File, val step: Int?)

    /** Primitive open-addressed set of (Long, Long) pairs to avoid boxing per channel. */
    private class LongPairSet(initialCapacity: Int = 4096) {
        private var mask = initialCapacity - 1
        private var keysA = LongArray(initialCapacity)
        private var keysB = LongArray(initialCapacity)
        private var used = BooleanArray(initialCapacity)
        private var size = 0

        fun contains(a: Long, b: Long): Boolean {
            var i = mix(a, b) and mask
            while (used[i]) {
                if (keysA[i] == a && keysB[i] == b) return true
                i = (i + 1) and mask
            }
            return false
        }

        fun add(a: Long, b: Long) {
            if ((size + 1) * 2 >= keysA.size) rehash()
            var i = mix(a, b) and mask
            while (used[i]) {
                if (keysA[i] == a && keysB[i] == b) return
                i = (i + 1) and mask
            }
            used[i] = true
            keysA[i] = a
            keysB[i] = b
            size++
        }

        private fun rehash() {
            val newCap = keysA.size * 2
            val oldA = keysA
            val oldB = keysB
            val oldUsed = used
            mask = newCap - 1
            keysA = LongArray(newCap)
            keysB = LongArray(newCap)
            used = BooleanArray(newCap)
            size = 0
            for (i in oldA.indices) {
                if (oldUsed[i]) add(oldA[i], oldB[i])
            }
        }

        private fun mix(a: Long, b: Long): Int {
            var h = a xor (b * -7046029254386353131L)
            h = (h xor (h ushr 33)) * -49064778989728563L
            return (h xor (h ushr 33)).toInt()
        }
    }

    private val iwramDumpsByDir: List<List<DumpEntry>> by lazy {
        ref.root.listFiles().orEmpty()
            .filter { it.isDirectory }
            .sortedBy { it.name }
            .map { d ->
                val filesByName = HashMap<String, File>()
                for (f in d.listFiles().orEmpty()) {
                    if (f.name.endsWith(".iwram.bin")) filesByName[f.name] = f
                }
                val manifestFile = File(d, "manifest.txt")
                val entries = ArrayList<DumpEntry>(filesByName.size)
                val seenNames = HashSet<String>(filesByName.size * 2)
                if (manifestFile.isFile) {
                    manifestFile.forEachLine { raw ->
                        val line = raw.trim()
                        if (line.isNotEmpty()) {
                            val sp = line.indexOf(' ')
                            if (sp > 0) {
                                val fname = line.substring(0, sp) + ".iwram.bin"
                                val iw = filesByName[fname]
                                if (iw != null && seenNames.add(fname)) {
                                    entries.add(DumpEntry(iw, line.substring(sp + 1).toInt()))
                                }
                            }
                        }
                    }
                }
                filesByName.entries
                    .filter { seenNames.add(it.key) }
                    .sortedBy { it.key }
                    .forEach { entries.add(DumpEntry(it.value, null)) }
                entries
            }
    }

    @Test
    fun `keys above 178 clamp with full fine adjust`() {
        // Golden: key 178 / fine 255 is the cap for every larger key, whatever the fine adjust.
        val w = 0x3C000000
        assertEquals(M4aPitch.midiKeyToFreq(w, 178, 255), M4aPitch.midiKeyToFreq(w, 255, 0))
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

    private fun readEwram(iwramFile: File): ByteArray =
        File(iwramFile.path.replace(".iwram.bin", ".ewram.bin")).readBytes()

    private fun u32(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8) or
            ((b[o + 2].toInt() and 0xFF) shl 16) or ((b[o + 3].toInt() and 0xFF) shl 24)

    private companion object {
        const val MISSING = "ROM / mGBA reference data not present (run tools/setup.sh)"
        const val ROM = 0x08000000
        const val IWRAM = 0x03000000
        const val EWRAM = 0x02000000
        const val IWRAM_READ_END = 0x6610 // covers tracks, gSoundInfo, and gCgbChans
        const val SCALE_TABLE = 0x08207220 - ROM // gScaleTable
        const val FREQ_TABLE = 0x082072D4 - ROM // gFreqTable
        const val CGB_SCALE_TABLE = 0x0820731C - ROM // gCgbScaleTable
        const val CGB_FREQ_TABLE = 0x082073A0 - ROM // gCgbFreqTable
        const val NOISE_TABLE = 0x082073B8 - ROM // gNoiseTable
        const val CGB_CHANS = 0x03006510 - IWRAM // gCgbChans
        const val SOUND_INFO = 0x03005410 - IWRAM // gSoundInfo
    }
}
