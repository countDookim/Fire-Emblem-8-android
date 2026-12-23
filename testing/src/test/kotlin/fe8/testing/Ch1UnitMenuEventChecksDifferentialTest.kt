package fe8.testing

import fe8.game.RomView
import fe8.game.bm.ChapterData
import fe8.game.bm.PlaySt
import fe8.game.event.EventInfo
import fe8.game.event.EventInfoHooks
import fe8.game.event.EventInfos
import fe8.game.event.ScriptMemory
import fe8.game.flags.Fe8EventFlags
import gba.core.VerifiesPort
import gba.testkit.ReferenceData
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Differential verification for Chapter 1 unit-menu event checks (`EP-35b`) against
 * `ram_trace_ch1_unit_menu_events` (`EP-35cap`, `assets-b298845`).
 */
class Ch1UnitMenuEventChecksDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val assetsDir = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
    )
    private val runDir = "ram_trace_ch1_unit_menu_events"

    private data class TraceCall(
        val label: String,
        val step: Int,
        val r0: Int,
        val r1: Int,
    )

    private fun readCalls(): Map<String, TraceCall> {
        val file = File(ref.root, "$runDir/calls.txt")
        assumeTrue(file.isFile) { "Missing $file" }
        val out = mutableMapOf<String, TraceCall>()
        for (line in file.readLines()) {
            val parts = line.trim().split(' ')
            if (parts.size < 6) continue
            out[parts[0]] = TraceCall(
                label = parts[0],
                step = parts[1].toInt(),
                r0 = parts[3].toLong(16).toInt(),
                r1 = parts[4].toLong(16).toInt(),
            )
        }
        return out
    }

    private fun buildEventInfos(rom: ByteArray, iwram: ByteArray, chapterIndex: Int = 1): EventInfos {
        val chapters = ChapterData(RomView.ofRom(rom))
        val memory = ScriptMemory { a ->
            val o = a - 0x08000000
            (rom[o].toInt() and 0xFF) or ((rom[o + 1].toInt() and 0xFF) shl 8)
        }
        val flags = Fe8EventFlags.create()
        val bytes = ByteArray(EventTrace.FLAGS_SIZE) { iwram[0x5250 + it] }
        flags.copyIn(bytes)
        val playSt = PlaySt().apply { this.chapterIndex = chapterIndex }
        val hooks = object : EventInfoHooks {
            override fun chapterEventGroup(chapter: Int): Int =
                chapters.getChapterEventDataPointer(chapter)
        }
        return EventInfos(memory, flags, playSt, hooks)
    }

    private fun readU32(bytes: ByteArray, off: Int): Int =
        (bytes[off].toInt() and 0xFF) or
            ((bytes[off + 1].toInt() and 0xFF) shl 8) or
            ((bytes[off + 2].toInt() and 0xFF) shl 16) or
            ((bytes[off + 3].toInt() and 0xFF) shl 24)

    @Test
    @VerifiesPort("EvCheck03_CHAR", "CheckForCharacterEvents")
    fun characterEventChecksMatchCapture() {
        val romFile = File(assetsDir, "baserom.gba")
        assumeTrue(romFile.isFile) { "Missing $romFile" }
        val rom = romFile.readBytes()
        val calls = readCalls()
        val entry = calls.getValue("call_CheckForCharacterEvents_1_entry")
        val exit = calls.getValue("call_CheckForCharacterEvents_1_exit")
        val iwram = File(ref.root, "$runDir/${entry.label}.iwram.bin").readBytes()
        val eventInfos = buildEventInfos(rom, iwram)

        val actual = if (eventInfos.checkForCharacterEvents(entry.r0, entry.r1)) 1 else 0
        assertEquals(exit.r0, actual, "CheckForCharacterEvents(${entry.r0}, ${entry.r1})")

        // Verify individual EvCheck03_CHAR calls against the Chapter 1 character event list.
        val group = ChapterData(RomView.ofRom(rom)).getChapterEventDataPointer(1)
        val listBase = readU32(rom, group + 4 - 0x08000000)
        for (i in 0 until 3) {
            val info = EventInfo().apply {
                listScript = listBase + i * 16
                pidA = entry.r0
                pidB = entry.r1
            }
            val expectedRet = calls.getValue("call_EvCheck03_CHAR_${i + 1}_exit").r0
            assertEquals(expectedRet, eventInfos.evCheck03Char(info), "EvCheck03_CHAR #${i + 1}")
        }
    }

    @Test
    @VerifiesPort("EvCheck05_LOCA", "GetAvailableTileEventCommand")
    fun locationEventChecksMatchCapture() {
        val romFile = File(assetsDir, "baserom.gba")
        assumeTrue(romFile.isFile) { "Missing $romFile" }
        val rom = romFile.readBytes()
        val calls = readCalls()
        val group = ChapterData(RomView.ofRom(rom)).getChapterEventDataPointer(1)
        val listBase = readU32(rom, group + 8 - 0x08000000)

        // Check calls #1 (step 1294, (7,4) -> 0), #5 (step 1369, (10,4) -> 0x10), #10 (step 1432, (8,4) -> 0).
        val tileCalls = listOf(
            "call_GetAvailableTileEventCommand_1" to listOf(1, 2, 3),
            "call_GetAvailableTileEventCommand_5" to listOf(13, 14),
            "call_GetAvailableTileEventCommand_10" to listOf(23, 24, 25),
        )
        for ((prefix, evIndices) in tileCalls) {
            val entry = calls.getValue("${prefix}_entry")
            val exit = calls.getValue("${prefix}_exit")
            val iwram = File(ref.root, "$runDir/${entry.label}.iwram.bin").readBytes()
            val eventInfos = buildEventInfos(rom, iwram)

            val actualCmd = eventInfos.getAvailableTileEventCommand(entry.r0, entry.r1)
            assertEquals(exit.r0, actualCmd, "$prefix (${entry.r0}, ${entry.r1})")

            evIndices.forEachIndexed { listIdx, callNum ->
                val info = EventInfo().apply {
                    listScript = listBase + listIdx * 12
                    xPos = entry.r0
                    yPos = entry.r1
                    givenMoney = 0x55
                }
                val expectedRet = calls.getValue("call_EvCheck05_LOCA_${callNum}_exit").r0
                assertEquals(expectedRet, eventInfos.evCheck05Loca(info), "EvCheck05_LOCA #$callNum")
                assertEquals(0, info.givenMoney, "EvCheck05_LOCA #$callNum clears givenMoney")
            }
        }
    }
}
