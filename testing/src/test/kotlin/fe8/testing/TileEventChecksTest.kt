package fe8.testing

import fe8.game.RomView
import fe8.game.bm.ChapterData
import fe8.game.event.EventInfo
import fe8.game.event.EventInfoHooks
import fe8.game.event.EventInfos
import fe8.game.flags.Fe8EventFlags
import fe8.game.bm.PlaySt
import fe8.game.event.ScriptMemory
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * The tile entries of the chapters' location lists, read from the ROM: villages, chests, doors
 * and shops, which the unit menu asks about after every move.
 *
 * Spec: `src/eventinfo.c`, `src/events/ch2-eventinfo.h` to `ch4-eventinfo.h`.
 */
class TileEventChecksTest {
    private val assets = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
    )

    private fun infos(chapter: Int, memberCardSlot: Int = -1): EventInfos {
        val romFile = File(assets, "baserom.gba")
        assumeTrue(romFile.isFile, "ROM")
        val rom = romFile.readBytes()
        val chapters = ChapterData(RomView.ofRom(rom))
        val memory = ScriptMemory { a ->
            val o = a - RomView.ROM_BASE
            (rom[o].toInt() and 0xFF) or ((rom[o + 1].toInt() and 0xFF) shl 8)
        }
        val hooks = object : EventInfoHooks {
            override fun chapterEventGroup(chapter: Int): Int =
                chapters.getChapterEventDataPointer(chapter)

            override fun activeUnitItemSlot(itemIndex: Int): Int = memberCardSlot
        }
        val playSt = PlaySt().apply { chapterIndex = chapter }
        return EventInfos(memory, Fe8EventFlags.create(), playSt, hooks)
    }

    private fun commands(chapter: Int, vararg tiles: Pair<Int, Int>): List<Int> {
        val infos = infos(chapter)
        return tiles.map { (x, y) -> infos.getAvailableTileEventCommand(x, y) }
    }

    @Test
    fun `chapter 2 has its village doors, the tiles above them and the armory`() {
        assertEquals(
            listOf(VISIT, ABOVE_VILLAGE, VISIT, ARMORY, NONE),
            commands(2, 4 to 2, 4 to 1, 1 to 12, 5 to 7, 10 to 3),
        )
    }

    @Test
    fun `chapter 3 has its chests, doors and the throne`() {
        assertEquals(
            listOf(CHEST, CHEST, DOOR, DOOR, SEIZE, NONE),
            commands(3, 6 to 3, 6 to 12, 6 to 10, 2 to 3, 14 to 1, 7 to 7),
        )
    }

    @Test
    fun `chapter 4 has its village doors`() {
        assertEquals(listOf(VISIT, VISIT, NONE), commands(4, 1 to 11, 8 to 2, 0 to 0))
    }

    @Test
    fun `a secret shop is only there for the member card`() {
        // One shop entry (command, list, then x, y and tile command) and the end of the list.
        val words = intArrayOf(SHOP_ENTRY, LIST, 3 or (4 shl 8) or (SECRET shl 16), 0)
        fun command(cardSlot: Int): Int {
            val memory = ScriptMemory { a ->
                if (a >= words.size * 4) 0 else (words[a / 4] ushr (a % 4 * 8)) and 0xFFFF
            }
            val hooks = object : EventInfoHooks {
                override fun activeUnitItemSlot(itemIndex: Int): Int = cardSlot
            }
            val infos = EventInfos(memory, Fe8EventFlags.create(), PlaySt(), hooks)
            val info = EventInfo()
            info.listScript = 0
            info.xPos = 3
            info.yPos = 4
            return if (infos.searchAvailableEvent(info) == null) NONE else info.commandId
        }
        assertEquals(listOf(NONE, SECRET), listOf(command(-1), command(0)))
    }

    private companion object {
        const val NONE = 0
        const val VISIT = 0x10
        const val SEIZE = 0x11
        const val DOOR = 0x12
        const val CHEST = 0x14
        const val ARMORY = 0x16
        const val SECRET = 0x18
        const val ABOVE_VILLAGE = 0x20
        const val LIST = 0x08000000

        /** `EVT_LIST_CMD_SHOP` with no flag. */
        const val SHOP_ENTRY = 0x0A
    }
}
