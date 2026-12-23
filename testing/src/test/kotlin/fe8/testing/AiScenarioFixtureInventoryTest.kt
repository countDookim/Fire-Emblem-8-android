package fe8.testing

import fe8.game.RomView
import fe8.game.bm.ChapterData
import gba.testkit.ReferenceData
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Capture-window fixture inventory (`EP-12`, zero `@VerifiesPort` tags): maps every `EP12-*` AI
 * scenario to reachable retail chapters and checks which ones are already covered by existing
 * `.sav` fixtures (`prologue.sav`, `chapter1.sav`, `chapter2.sav`, `chapter6.sav`,
 * `complete100.sav`) vs requiring mid/late-game save acquisition.
 */
class AiScenarioFixtureInventoryTest {
    private val ref = ReferenceData.fromEnvironment()
    private val assetsDir = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
    )

    private fun isRom(addr: Int): Boolean = addr in 0x08000000 until 0x09000000

    @Test
    fun `ballista trap chapters are discoverable from ROM chapter event headers`() {
        val romFile = File(assetsDir, "baserom.gba")
        assumeTrue(romFile.isFile, "Missing $romFile")
        val rom = RomView.ofRom(romFile.readBytes())
        val chapters = ChapterData(rom)

        val ballistaChapters = mutableListOf<Int>()
        for (ch in 0 until ChapterData.CHAPTER_COUNT) {
            val evPtr = chapters.getChapterEventDataPointer(ch)
            if (!isRom(evPtr)) continue
            val trapsPtr = rom.u32(evPtr + 0x20)
            if (!isRom(trapsPtr)) continue
            var p = trapsPtr
            for (i in 0 until 40) {
                val type = rom.u8(p)
                if (type == 0) break
                if (type in 1..5) {
                    ballistaChapters.add(ch)
                    break
                }
                p += 6
            }
        }
        assertEquals(listOf(8, 11, 13, 18, 31, 50, 54), ballistaChapters, "ROM ballista trap chapters")
    }

    @Test
    fun `chapter6 fixture holds staff, elixir heal, venom poison, and multi-weapon AI enemies`() {
        val ewFile = File(ref.root, "ram_trace_ch6_phase_start/f01770.ewram.bin")
        assumeTrue(ewFile.isFile, "Missing ram_trace_ch6_phase_start/f01770.ewram.bin")
        val ew = ewFile.readBytes()

        var foundMend = false
        var foundElixir = false
        var foundVeninClaw = false
        var multiWeaponCount = 0

        for (i in 0 until 50) {
            val off = 0x02CFBC + i * 0x48
            val pChar = (ew[off].toInt() and 0xFF) or
                ((ew[off + 1].toInt() and 0xFF) shl 8) or
                ((ew[off + 2].toInt() and 0xFF) shl 16) or
                ((ew[off + 3].toInt() and 0xFF) shl 24)
            if (pChar == 0) continue

            val items = IntArray(5) { j -> ew[off + 0x1E + j * 2].toInt() and 0xFF }
                .filter { it != 0 }
            if (0x4C in items) foundMend = true
            if (0x6D in items) foundElixir = true
            if (0xAF in items) foundVeninClaw = true
            if (items.size >= 2) multiWeaponCount++
        }

        assertTrue(foundMend, "EP12-staff-cap: Ch6 has enemy with ITEM_STAFF_MEND (0x4C)")
        assertTrue(foundElixir, "EP12-heal-cap: Ch6 has enemy with ITEM_ELIXIR (0x6D)")
        assertTrue(foundVeninClaw, "EP1b-poison-cap: Ch6 has enemy Bael with ITEM_MONSTER_VENINCLW (0xAF)")
        assertTrue(multiWeaponCount >= 4, "EP12-score-cap: Ch6 has >= 4 multi-item/weapon enemies")
    }
}
