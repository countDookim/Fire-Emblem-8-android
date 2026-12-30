package fe8.game.guide

import fe8.game.RomView
import gbafe.core.flags.FlagStore
import gbafe.input.KeyStatus
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.call
import gbafe.proc.ProcScripts.end
import gbafe.proc.ProcScripts.name
import gbafe.proc.ProcScripts.repeat
import gbafe.proc.ProcScripts.sleep
import gbafe.render.BgHardware
import gbafe.text.MsgStrings
import gbafe.text.TextSystem

/**
 * Guide detail text wrapping/scrolling, main state machine loop, and exit cleanup (`IS-8d`,
 * `src/bmguide.c`): [getStringNextLine] (`GetStringNextLine`), [moveGuideDetailText]
 * (`MoveGuideDetailText`), [detailsRedrawInit] (`GuideDetailsRedraw_Init`), [detailsRedrawLoop]
 * (`GuideDetailsRedraw_Loop`), [guideMainLoop] (`Guide_MainLoop`), and [guideOnEnd]
 * (`Guide_OnEnd`).
 */
public class GuideDetails(
    private val engine: ProcEngine,
    private val rom: RomView,
    private val hardware: BgHardware,
    private val flags: FlagStore,
    private val keys: KeyStatus,
    private val text: TextSystem,
    private val messages: MsgStrings,
    private val state: GuideState,
    private val draw: GuideDraw,
    private val listScroll: GuideListScroll,
    private val playSoundEffect: (songId: Int) -> Unit,
    private val lockMenuScrollBar: () -> Unit,
    private val unlockMenuScrollBar: () -> Unit,
    private val endMenuScrollBar: () -> Unit,
    private val endMuralBackground: () -> Unit,
    private val drawSpritesScript: () -> ProcScript,
) {
    /**
     * `gProcScr_GuideDetailsRedraw` (`0x08B12C3C`).
     *
     * Transcribed from src/bmguide.c: gProcScr_GuideDetailsRedraw (not verified: data tables are
     * not in `decomp_functions.tsv`).
     */
    public val detailsRedrawScript: ProcScript = ProcScript(
        "gProcScr_GuideDetailsRedraw",
        listOf(
            name("E_guMess3ReWrite"),
            sleep(1),
            call(ProcFunc { detailsRedrawInit(it) }),
            repeat(ProcFunc { detailsRedrawLoop(it) }),
            end(),
        ),
        newState = { GuideProcState() },
    )

    /**
     * Advances [start] past the next `[NL]` (`0x01`) control code in [str], returning `-1` when
     * reaching `[X]` (`0x00`) or the end of [str].
     *
     * Ported from src/bmguide.c: GetStringNextLine
     */
    public fun getStringNextLine(str: ByteArray?, start: Int = 0): Int {
        if (str == null || start < 0 || start >= str.size) return -1
        var idx = start
        if (str[idx].toInt() == 0) return -1
        val widthOut = IntArray(1)
        while (idx < str.size) {
            val c = str[idx].toInt() and 0xFF
            if (c == 0) return -1
            if (c == 1) return idx + 1
            val next = text.getCharTextLen(str, idx, widthOut)
            idx = if (next > idx) next else idx + 1
        }
        return -1
    }

    /**
     * Counts wrapped lines for `gGuideTable[idx].details`, updates
     * [GuideState.detailLinesScrolled] according to [moveDirection], and draws the title + 4
     * visible lines onto BG1.
     *
     * Ported from src/bmguide.c: MoveGuideDetailText
     */
    public fun moveGuideDetailText(idx: Int, moveDirection: Int) {
        val entryAddr = GuideScreen.GUIDE_TABLE + idx * GuideScreen.GUIDE_ENTRY_SIZE
        val details = messages.getStringFromIndex(rom.u16(entryAddr + 4))

        var numLines = 1
        var cursor = 0
        while (true) {
            val next = getStringNextLine(details, cursor)
            if (next < 0) break
            numLines++
            cursor = next
        }
        state.numDetailLines = numLines

        var scrolled = state.detailLinesScrolled
        if (moveDirection != DETAILS_STAY) {
            if (numLines > DETAIL_VISIBLE_LINES) {
                scrolled = if (moveDirection == DETAILS_ADVANCE) {
                    minOf(scrolled + DETAIL_VISIBLE_LINES, numLines - DETAIL_VISIBLE_LINES)
                } else {
                    maxOf(scrolled - DETAIL_VISIBLE_LINES, 0)
                }
            }
            if (scrolled == state.detailLinesScrolled) {
                return
            }
        }

        draw.clearEntryListArea()
        state.detailLinesScrolled = scrolled

        text.clearText(state.entryTexts[0])
        val bg1 = hardware.mapBuffer(1)
        text.putDrawText(
            state.entryTexts[0],
            bg1,
            5 * 0x20 + 10,
            TEXT_COLOR_GOLD,
            2,
            messages.getStringFromIndex(rom.u16(entryAddr + 2)),
        )

        val detailText = messages.getStringFromIndex(rom.u16(entryAddr + 4))
        cursor = 0
        for (i in 0 until scrolled + DETAIL_VISIBLE_LINES) {
            if (i != 0) {
                cursor = getStringNextLine(detailText, cursor)
                if (cursor < 0) break
            }
            if (i >= scrolled) {
                val textIdx = i % 5
                val handle = state.entryTexts[1 + textIdx]
                text.clearText(handle)
                val rowOff = 11 + ((i - scrolled) % DETAIL_VISIBLE_LINES) * 0x40 + 0x100
                text.putDrawText(
                    handle,
                    bg1,
                    rowOff,
                    TEXT_COLOR_WHITE,
                    0,
                    sliceLine(detailText, cursor),
                )
            }
        }
        hardware.enableBgSyncByMask(BG1_SYNC_BIT)
    }

    /**
     * Draws the incoming wrapped detail line at BG1 row 18 before the 2-frame scroll loop.
     *
     * Ported from src/bmguide.c: GuideDetailsRedraw_Init
     */
    public fun detailsRedrawInit(proc: Proc) {
        val st = proc.state as GuideProcState
        var line = st.unk34
        val textIdx = line % 5
        val entryAddr = GuideScreen.GUIDE_TABLE +
            state.entries[state.entryIdx] * GuideScreen.GUIDE_ENTRY_SIZE
        val details = messages.getStringFromIndex(rom.u16(entryAddr + 4))
        var cursor = 0
        while (line > 0) {
            cursor = getStringNextLine(details, cursor)
            if (cursor < 0) break
            line--
        }
        val handle = state.entryTexts[1 + textIdx]
        text.clearText(handle)
        if (cursor >= 0) {
            text.putDrawText(
                handle,
                hardware.mapBuffer(1),
                18 * 0x20 + 11,
                TEXT_COLOR_WHITE,
                0,
                sliceLine(details, cursor),
            )
        }
        st.unk34 = 0
    }

    /**
     * Shifts BG1 detail lines up or down by 1 tile row per frame (2 frames total).
     *
     * Ported from src/bmguide.c: GuideDetailsRedraw_Loop
     */
    public fun detailsRedrawLoop(proc: Proc) {
        val st = proc.state as GuideProcState
        val bg1 = hardware.mapBuffer(1)
        if (st.unk38 == 0) {
            var baseA = 0x1C0
            var baseB = 0x260
            for (iy in 0 until 7) {
                for (ix in 0 until 19) {
                    bg1[baseA + 0x2A + ix] = bg1[baseA + 0x0A + ix]
                }
                baseA -= 0x20
            }
            if (st.unk34 != 0) baseB -= 0x20
            for (ix in 0 until 19) {
                bg1[baseA + 0x2A + ix] = bg1[baseB + 0x0A + ix]
            }
        } else {
            var baseA = 0x100
            var baseB = 0x220
            for (iy in 0 until 7) {
                for (ix in 0 until 19) {
                    bg1[baseA + 0x0A + ix] = bg1[baseA + 0x2A + ix]
                }
                baseA += 0x20
            }
            if (st.unk34 != 0) baseB += 0x20
            for (ix in 0 until 19) {
                bg1[baseA + 0x0A + ix] = bg1[baseB + 0x2A + ix]
            }
        }
        hardware.enableBgSyncByMask(BG1_SYNC_BIT)
        if (st.unk34 == 0) {
            st.unk34 = 1
            return
        }
        engine.breakProc(proc)
    }

    /**
     * Main state machine loop for `ProcScr_E_Guide1` across `GUIDE_STATE_0` (categories),
     * `GUIDE_STATE_1` (entries), and `GUIDE_STATE_2` (details).
     *
     * Ported from src/bmguide.c: Guide_MainLoop
     */
    public fun guideMainLoop(proc: Proc) {
        when (listScroll.getGuideAction()) {
            GuideListScroll.ACTION_A_PRESS -> {
                playSoundEffect(SONG_SE_SYS_WINDOW_SELECT1)
                state.state++
                when (state.state) {
                    GuideState.GUIDE_STATE_1 -> {
                        listScroll.tintCategoryPanel(0x2000)
                        hardware.enableBgSyncByMask(BG2_SYNC_BIT)
                    }
                    GuideState.GUIDE_STATE_2 -> {
                        state.detailLinesScrolled = 0
                        val entryIdx = state.entries[state.entryIdx]
                        val entryAddr = GuideScreen.GUIDE_TABLE + entryIdx * GuideScreen.GUIDE_ENTRY_SIZE
                        flags.setFlag(rom.u16(entryAddr + 8))
                        moveGuideDetailText(entryIdx, DETAILS_STAY)
                        lockMenuScrollBar()
                    }
                }
            }
            GuideListScroll.ACTION_ADVANCE_TEXT -> {
                moveGuideDetailText(state.entries[state.entryIdx], DETAILS_ADVANCE)
            }
            GuideListScroll.ACTION_REVERSE_TEXT -> {
                moveGuideDetailText(state.entries[state.entryIdx], DETAILS_REVERSE)
            }
            GuideListScroll.ACTION_CANCEL -> {
                playSoundEffect(SONG_SE_SYS_WINDOW_CANSEL1)
                if (state.state != GuideState.GUIDE_STATE_0) {
                    state.state--
                    when (state.state) {
                        GuideState.GUIDE_STATE_0 -> {
                            listScroll.tintCategoryPanel(0x1000)
                            hardware.enableBgSyncByMask(BG2_SYNC_BIT)
                        }
                        GuideState.GUIDE_STATE_1 -> {
                            engine.startBlocking(listScroll.entryListRedrawInitialScript, proc)
                            unlockMenuScrollBar()
                        }
                    }
                } else {
                    engine.breakProc(proc)
                }
            }
            GuideListScroll.ACTION_SORT -> {
                playSoundEffect(SONG_SE_SYS_WINDOW_SELECT1)
                state.sortMode = (state.sortMode + 1) and 1
                if (state.sortMode != GuideState.SORT_MODE_TOPIC) {
                    flags.setFlag(GuideScreen.FLAG_SORT_MODE)
                } else {
                    flags.clearFlag(GuideScreen.FLAG_SORT_MODE)
                }
                state.categoryIdx = 0
                state.categoryScroll = 0
                state.entryIdx = 0
                state.entryScroll = 0
                engine.startBlocking(listScroll.categoryRedrawScript, proc)
            }
            GuideListScroll.ACTION_MOVE -> {
                var moved = false
                val up = (keys.repeatedKeys and DPAD_UP) != 0
                when (state.state) {
                    GuideState.GUIDE_STATE_0 -> {
                        val catCount = if (state.sortMode != GuideState.SORT_MODE_TOPIC) {
                            state.numChapterCategories
                        } else {
                            state.numTopicCategories
                        }
                        if (up) {
                            if (state.categoryIdx != 0) {
                                state.categoryIdx--
                                if (state.categoryIdx - state.categoryScroll < 1 &&
                                    state.categoryScroll != 0
                                ) {
                                    state.categoryScroll--
                                    listScroll.scrollListUp(proc, state.categoryIdx - 1)
                                }
                                moved = true
                            }
                        } else {
                            if (state.categoryIdx < catCount - 1) {
                                state.categoryIdx++
                                if (state.categoryIdx - state.categoryScroll > 4 &&
                                    state.categoryIdx < catCount - 1
                                ) {
                                    state.categoryScroll++
                                    listScroll.scrollListDown(proc, state.categoryIdx + 1)
                                }
                                moved = true
                            }
                        }
                        if (!moved) return
                        engine.start(listScroll.entryListRedrawInitialScript, proc)
                        state.entryIdx = 0
                        state.entryScroll = 0
                    }
                    GuideState.GUIDE_STATE_1 -> {
                        if (up) {
                            if (state.entryIdx != 0) {
                                state.entryIdx--
                                if (state.entryIdx - state.entryScroll < 1 &&
                                    state.entryScroll != 0
                                ) {
                                    state.entryScroll--
                                    listScroll.scrollListUp(proc, state.entryIdx - 1)
                                }
                                moved = true
                            }
                        } else {
                            if (state.entryIdx < state.numEntries - 1) {
                                state.entryIdx++
                                if (state.entryIdx - state.entryScroll > 4 &&
                                    state.entryIdx < state.numEntries - 1
                                ) {
                                    state.entryScroll++
                                    listScroll.scrollListDown(proc, state.entryIdx + 1)
                                }
                                moved = true
                            }
                        }
                    }
                    GuideState.GUIDE_STATE_2 -> {
                        if (up) {
                            if (state.detailLinesScrolled != 0) {
                                state.detailLinesScrolled--
                                val child = engine.startBlocking(detailsRedrawScript, proc)
                                (child?.state as? GuideProcState)?.let { st ->
                                    st.unk34 = state.detailLinesScrolled
                                    st.unk38 = 0
                                }
                                moved = true
                            }
                        } else {
                            if (state.detailLinesScrolled < state.numDetailLines - DETAIL_VISIBLE_LINES) {
                                state.detailLinesScrolled++
                                val child = engine.startBlocking(detailsRedrawScript, proc)
                                (child?.state as? GuideProcState)?.let { st ->
                                    st.unk34 = state.detailLinesScrolled + 3
                                    st.unk38 = 1
                                }
                                moved = true
                            }
                        }
                    }
                }
                if (moved) {
                    playSoundEffect(SONG_SE_SYS_CURSOR_UD1)
                }
            }
        }
    }

    /**
     * Ends mural background, sprite child proc, and menu scrollbar on Guide exit.
     *
     * Ported from src/bmguide.c: Guide_OnEnd
     */
    public fun guideOnEnd() {
        endMuralBackground()
        engine.endEach(drawSpritesScript())
        endMenuScrollBar()
    }

    private fun sliceLine(str: ByteArray, start: Int): ByteArray {
        var end = start
        while (end < str.size && str[end].toInt() != 0 && str[end].toInt() != 1) {
            end++
        }
        val out = ByteArray(end - start + 1)
        str.copyInto(out, 0, start, end)
        return out
    }

    /** Constants for detail text paging in `src/bmguide.c`. */
    public companion object {
        /** `GUIDE_DETAILS_STAY` (0). */
        public const val DETAILS_STAY: Int = 0

        /** `GUIDE_DETAILS_ADVANCE` (1). */
        public const val DETAILS_ADVANCE: Int = 1

        /** `GUIDE_DETAILS_REVERSE` (2). */
        public const val DETAILS_REVERSE: Int = 2

        private const val DETAIL_VISIBLE_LINES = 4
        private const val TEXT_COLOR_WHITE = 0
        private const val TEXT_COLOR_GOLD = 3
        private const val BG1_SYNC_BIT = 0x02
        private const val BG2_SYNC_BIT = 0x04

        private const val DPAD_UP = 0x0040
        private const val SONG_SE_SYS_WINDOW_SELECT1 = 0x6A
        private const val SONG_SE_SYS_WINDOW_CANSEL1 = 0x6B
        private const val SONG_SE_SYS_CURSOR_UD1 = 0x67
    }
}
