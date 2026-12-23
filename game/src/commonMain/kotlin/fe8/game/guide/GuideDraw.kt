package fe8.game.guide

import fe8.game.RomView
import gbafe.core.flags.FlagStore
import gbafe.render.BgHardware
import gbafe.text.MsgStrings
import gbafe.text.TextSystem

/**
 * Guide category and entry list drawing helpers (`IS-8b`, `src/bmguide.c`):
 * [drawCategoryLine] (`sub_80CE1C0`), [drawInitialCategories] (`sub_80CE248`),
 * [clearGuideListArea] (`sub_80CE28C`), [drawEntries] (`sub_80CE414`), and
 * [clearEntryListArea] (`GuideEntry_DrawInitial`).
 */
public class GuideDraw(
    private val rom: RomView,
    private val hardware: BgHardware,
    private val flags: FlagStore,
    private val text: TextSystem,
    private val messages: MsgStrings,
    private val state: GuideState,
) {
    /**
     * Clears and draws a single category row on BG1 at `(2, y)`.
     *
     * Ported from src/bmguide.c: sub_80CE1C0
     */
    public fun drawCategoryLine(strIndex: Int, textIndex: Int, y: Int) {
        val handle = state.categoryTexts[textIndex]
        text.clearText(handle)
        val msgId = if (state.sortMode != GuideState.SORT_MODE_TOPIC) {
            rom.u32(GuideScreen.TEXT_IDS_CATEGORIES_CHAPTER + state.chapterCategories[strIndex] * 4)
        } else {
            rom.u16(GuideScreen.TEXT_IDS_CATEGORIES_TOPIC + state.topicCategories[strIndex] * 2)
        }
        text.putDrawText(
            handle,
            hardware.mapBuffer(1),
            y * 0x20 + 2,
            TEXT_COLOR_WHITE,
            0,
            messages.getStringFromIndex(msgId),
        )
    }

    /**
     * Draws up to 6 visible category rows on BG1 starting at row 5.
     *
     * Ported from src/bmguide.c: sub_80CE248
     */
    public fun drawInitialCategories() {
        val count = if (state.sortMode != GuideState.SORT_MODE_TOPIC) {
            state.numChapterCategories
        } else {
            state.numTopicCategories
        }
        for (i in 0 until VISIBLE_ROWS) {
            if (i < count) {
                drawCategoryLine(i, i, i * 2 + ROW_Y_BASE)
            }
        }
    }

    /**
     * Clears the 12x28 category/entry region of BG1 and the 2x28 bottom bar region of BG0.
     *
     * Ported from src/bmguide.c: sub_80CE28C
     */
    public fun clearGuideListArea() {
        val bg1 = hardware.mapBuffer(1)
        var yBase = 160
        for (iy in 0 until 12) {
            for (ix in 0 until 28) {
                bg1[yBase + 1 + ix] = 0
            }
            yBase += 0x20
        }
        val bg0 = hardware.mapBuffer(0)
        for (ix in 0 until 28) {
            bg0[0x241 + ix] = 0
            bg0[0x241 + ix + 0x20] = 0
        }
    }

    /**
     * Collects unlocked entries for the active category into [GuideState.entries] and draws up to
     * 6 visible entries on BG1 starting at `(11, 5)` (green if unread, white if read).
     *
     * Ported from src/bmguide.c: sub_80CE414
     */
    public fun drawEntries() {
        var idx = 0
        var entryIdx = 0
        var addr = GuideScreen.GUIDE_TABLE
        while (rom.u8(addr) != GuideScreen.SENTINEL_TITLE) {
            val displayFlag = rom.u16(addr + 6)
            if (flags.checkFlag(displayFlag)) {
                val matches = if (state.sortMode != GuideState.SORT_MODE_TOPIC) {
                    rom.u8(addr + 1) == state.chapterCategories[state.categoryIdx]
                } else {
                    rom.u8(addr) == state.topicCategories[state.categoryIdx]
                }
                if (matches && idx < GuideState.MAX_ENTRIES) {
                    state.entries[idx] = entryIdx
                    idx++
                }
            }
            entryIdx++
            addr += GuideScreen.GUIDE_ENTRY_SIZE
        }
        state.numEntries = idx

        var remaining = idx
        var srcIdx = state.entryScroll
        var textSlot = state.entryScroll
        var y = ROW_Y_BASE
        val bg1 = hardware.mapBuffer(1)
        var row = 0
        while (row < VISIBLE_ROWS && remaining != 0) {
            val slot = textSlot % VISIBLE_ROWS
            val handle = state.entryTexts[slot]
            text.clearText(handle)
            val entryAddr = GuideScreen.GUIDE_TABLE + state.entries[srcIdx] * GuideScreen.GUIDE_ENTRY_SIZE
            val readFlag = rom.u16(entryAddr + 8)
            val color = if (!flags.checkFlag(readFlag)) TEXT_COLOR_GREEN else TEXT_COLOR_WHITE
            val itemNameId = rom.u16(entryAddr + 2)
            text.putDrawText(
                handle,
                bg1,
                y * 0x20 + 11,
                color,
                0,
                messages.getStringFromIndex(itemNameId),
            )
            y += 2
            textSlot++
            remaining--
            srcIdx++
            row++
        }
    }

    /**
     * Clears the 12x19 entry-list region of BG1 (`x = 10..28`, `y = 5..16`).
     *
     * Ported from src/bmguide.c: GuideEntry_DrawInitial
     */
    public fun clearEntryListArea() {
        val bg1 = hardware.mapBuffer(1)
        var base = 160
        for (iy in 0 until 12) {
            for (ix in 0 until 19) {
                bg1[base + 10 + ix] = 0
            }
            base += 0x20
        }
    }

    private companion object {
        const val VISIBLE_ROWS = 6
        const val ROW_Y_BASE = 5
        const val TEXT_COLOR_WHITE = 0
        const val TEXT_COLOR_GREEN = 4
    }
}
