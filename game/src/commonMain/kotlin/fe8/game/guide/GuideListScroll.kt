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
import gbafe.proc.ProcScripts.sleep
import gbafe.render.BgHardware
import gbafe.text.MsgStrings
import gbafe.text.TextSystem

/**
 * Guide list refresh, scroll, BG2 palette tint, and key action decoding (`IS-8c`, `src/bmguide.c`):
 * [syncBg1] (`GuideMenuRefresh_SyncBg1`), [syncBg0Bg1] (`GuideMenuRefresh_SyncBg0Bg1`),
 * [entryRedrawUp] (`GuideEntry_RedrawUp`), [entryRedrawDown] (`GuideEntry_RedrawDown`),
 * [scrollListUp] (`sub_80CE750`), [scrollListDown] (`sub_80CE858`),
 * [tintCategoryPanel] (`sub_80CEC68`), and [getGuideAction] (`GetGuideAction`).
 */
public class GuideListScroll(
    private val engine: ProcEngine,
    private val rom: RomView,
    private val hardware: BgHardware,
    private val flags: FlagStore,
    private val keys: KeyStatus,
    private val text: TextSystem,
    private val messages: MsgStrings,
    private val state: GuideState,
    private val draw: GuideDraw,
    private val putBottomBarText: () -> Unit,
) {
    /**
     * `gProcScr_GuideCategoryRedraw` (`0x08B12B3C`).
     *
     * Transcribed from src/bmguide.c: gProcScr_GuideCategoryRedraw (not verified: data tables are
     * not in `decomp_functions.tsv`).
     */
    public val categoryRedrawScript: ProcScript = ProcScript(
        "gProcScr_GuideCategoryRedraw",
        listOf(
            name("E_guMenu1ReWrite"),
            sleep(1),
            call(ProcFunc { draw.clearGuideListArea() }),
            call(ProcFunc { syncBg1() }),
            sleep(1),
            call(ProcFunc { draw.drawInitialCategories() }),
            sleep(1),
            call(ProcFunc { draw.drawEntries() }),
            sleep(1),
            call(ProcFunc { putBottomBarText() }),
            call(ProcFunc { syncBg0Bg1() }),
            end(),
        ),
    )

    /**
     * `gProcScr_GuideEntryListRedraw_Initial` (`0x08B12B9C`).
     *
     * Transcribed from src/bmguide.c: gProcScr_GuideEntryListRedraw_Initial (not verified: data
     * tables are not in `decomp_functions.tsv`).
     */
    public val entryListRedrawInitialScript: ProcScript = ProcScript(
        "gProcScr_GuideEntryListRedraw_Initial",
        listOf(
            name("E_guMenu2ReWriteFirst"),
            sleep(1),
            call(ProcFunc { draw.clearEntryListArea() }),
            call(ProcFunc { syncBg1() }),
            sleep(1),
            call(ProcFunc { draw.drawEntries() }),
            sleep(1),
            call(ProcFunc { putBottomBarText() }),
            call(ProcFunc { syncBg1() }),
            end(),
        ),
    )

    /**
     * `gProcScr_GuideEntryListRedraw_Up` (`0x08B12BEC`).
     *
     * Transcribed from src/bmguide.c: gProcScr_GuideEntryListRedraw_Up (not verified: data tables
     * are not in `decomp_functions.tsv`).
     */
    public val entryListRedrawUpScript: ProcScript = ProcScript(
        "gProcScr_GuideEntryListRedraw_Up",
        listOf(
            name("E_guMenu2ReWriteUp"),
            sleep(1),
            call(ProcFunc { entryRedrawUp(it) }),
            call(ProcFunc { syncBg1() }),
            end(),
        ),
        newState = { GuideProcState() },
    )

    /**
     * `gProcScr_GuideEntryListRedraw_Down` (`0x08B12C14`).
     *
     * Transcribed from src/bmguide.c: gProcScr_GuideEntryListRedraw_Down (not verified: data
     * tables are not in `decomp_functions.tsv`).
     */
    public val entryListRedrawDownScript: ProcScript = ProcScript(
        "gProcScr_GuideEntryListRedraw_Down",
        listOf(
            name("E_guMenu2ReWriteDown"),
            sleep(1),
            call(ProcFunc { entryRedrawDown(it) }),
            call(ProcFunc { syncBg1() }),
            end(),
        ),
        newState = { GuideProcState() },
    )

    /**
     * Enables BG1 tilemap sync.
     *
     * Ported from src/bmguide.c: GuideMenuRefresh_SyncBg1
     */
    public fun syncBg1() {
        hardware.enableBgSyncByMask(BG1_SYNC_BIT)
    }

    /**
     * Enables BG0 and BG1 tilemap sync.
     *
     * Ported from src/bmguide.c: GuideMenuRefresh_SyncBg0Bg1
     */
    public fun syncBg0Bg1() {
        hardware.enableBgSyncByMask(BG0_SYNC_BIT or BG1_SYNC_BIT)
    }

    /**
     * Redraws the newly revealed top entry row at `(11, 5)` on BG1 after scrolling up.
     *
     * Ported from src/bmguide.c: GuideEntry_RedrawUp
     */
    public fun entryRedrawUp(proc: Proc) {
        val idx = (proc.state as GuideProcState).unk34
        val textIdx = idx % VISIBLE_ROWS
        val handle = state.entryTexts[textIdx]
        val entryAddr = GuideScreen.GUIDE_TABLE + state.entries[idx] * GuideScreen.GUIDE_ENTRY_SIZE
        val color = if (flags.checkFlag(rom.u16(entryAddr + 8))) {
            TEXT_COLOR_WHITE
        } else {
            TEXT_COLOR_GREEN
        }
        text.clearText(handle)
        text.putDrawText(
            handle,
            hardware.mapBuffer(1),
            5 * 0x20 + 11,
            color,
            0,
            messages.getStringFromIndex(rom.u16(entryAddr + 2)),
        )
    }

    /**
     * Redraws the newly revealed bottom entry row at `(11, 15)` on BG1 after scrolling down.
     *
     * Ported from src/bmguide.c: GuideEntry_RedrawDown
     */
    public fun entryRedrawDown(proc: Proc) {
        val idx = (proc.state as GuideProcState).unk34
        val textIdx = idx % VISIBLE_ROWS
        val handle = state.entryTexts[textIdx]
        val entryAddr = GuideScreen.GUIDE_TABLE + state.entries[idx] * GuideScreen.GUIDE_ENTRY_SIZE
        val color = if (flags.checkFlag(rom.u16(entryAddr + 8))) {
            TEXT_COLOR_WHITE
        } else {
            TEXT_COLOR_GREEN
        }
        text.clearText(handle)
        text.putDrawText(
            handle,
            hardware.mapBuffer(1),
            15 * 0x20 + 11,
            color,
            0,
            messages.getStringFromIndex(rom.u16(entryAddr + 2)),
        )
    }

    /**
     * Shifts visible category or entry rows down by 2 tile rows on BG1 and draws the newly
     * exposed top row [newTopIdx].
     *
     * Ported from src/bmguide.c: sub_80CE750
     */
    public fun scrollListUp(proc: Proc, newTopIdx: Int) {
        val bg1 = hardware.mapBuffer(1)
        var off = 0x1A0
        when (state.state) {
            GuideState.GUIDE_STATE_0 -> {
                for (iy in 0 until 5) {
                    for (ix in 0 until 8) {
                        bg1[ix + off + 0x42] = bg1[ix + off + 0x02]
                        bg1[ix + off + 0x62] = bg1[ix + off + 0x22]
                    }
                    off -= 0x40
                }
                draw.drawCategoryLine(newTopIdx, newTopIdx % VISIBLE_ROWS, 5)
            }
            GuideState.GUIDE_STATE_1 -> {
                for (iy in 0 until 5) {
                    for (ix in 0 until 19) {
                        bg1[ix + off + 0x4A] = bg1[ix + off + 0x0A]
                        bg1[ix + off + 0x6A] = bg1[ix + off + 0x2A]
                    }
                    off -= 0x40
                }
                val child = engine.start(entryListRedrawUpScript, proc)
                (child.state as GuideProcState).unk34 = newTopIdx
            }
        }
        hardware.enableBgSyncByMask(BG1_SYNC_BIT)
    }

    /**
     * Shifts visible category or entry rows up by 2 tile rows on BG1 and draws the newly exposed
     * bottom row [newBottomIdx].
     *
     * Ported from src/bmguide.c: sub_80CE858
     */
    public fun scrollListDown(proc: Proc, newBottomIdx: Int) {
        val bg1 = hardware.mapBuffer(1)
        var off = 0xA0
        when (state.state) {
            GuideState.GUIDE_STATE_0 -> {
                for (iy in 0 until 5) {
                    for (ix in 0 until 8) {
                        bg1[ix + off + 0x02] = bg1[ix + off + 0x42]
                        bg1[ix + off + 0x22] = bg1[ix + off + 0x62]
                    }
                    off += 0x40
                }
                draw.drawCategoryLine(newBottomIdx, newBottomIdx % VISIBLE_ROWS, 15)
            }
            GuideState.GUIDE_STATE_1 -> {
                for (iy in 0 until 5) {
                    for (ix in 0 until 19) {
                        bg1[ix + off + 0x0A] = bg1[ix + off + 0x4A]
                        bg1[ix + off + 0x2A] = bg1[ix + off + 0x6A]
                    }
                    off += 0x40
                }
                val child = engine.start(entryListRedrawDownScript, proc)
                (child.state as GuideProcState).unk34 = newBottomIdx
            }
        }
        hardware.enableBgSyncByMask(BG1_SYNC_BIT)
    }

    /**
     * Updates the palette bank bits of the 12x9 left category frame region on BG2.
     *
     * Ported from src/bmguide.c: sub_80CEC68
     */
    public fun tintCategoryPanel(palTileRef: Int) {
        val bg2 = hardware.mapBuffer(2)
        var yBase = 160
        for (iy in 0 until 12) {
            for (ix in 0 until 9) {
                bg2[yBase + ix] = (palTileRef + (bg2[yBase + ix].toInt() and 0x0FFF)).toShort()
            }
            yBase += 32
        }
    }

    /**
     * Decodes player inputs into a `GUIDE_ACTION_*` constant for the active [GuideState.state].
     *
     * Ported from src/bmguide.c: GetGuideAction
     */
    public fun getGuideAction(): Int {
        val newKeys = keys.newKeys
        when (state.state) {
            GuideState.GUIDE_STATE_0 -> {
                if ((newKeys and SELECT_BUTTON) != 0) return ACTION_SORT
                if ((newKeys and A_BUTTON) != 0) return ACTION_A_PRESS
                if ((newKeys and B_BUTTON) != 0) return ACTION_CANCEL
            }
            GuideState.GUIDE_STATE_1 -> {
                if ((newKeys and A_BUTTON) != 0) return ACTION_A_PRESS
                if ((newKeys and B_BUTTON) != 0) return ACTION_CANCEL
            }
            GuideState.GUIDE_STATE_2 -> {
                if ((newKeys and B_BUTTON) != 0) return ACTION_CANCEL
                if ((newKeys and (A_BUTTON or DPAD_RIGHT)) != 0) return ACTION_ADVANCE_TEXT
                if ((newKeys and DPAD_LEFT) != 0) return ACTION_REVERSE_TEXT
            }
        }
        if ((keys.repeatedKeys and (DPAD_UP or DPAD_DOWN)) != 0) {
            return ACTION_MOVE
        }
        return ACTION_NONE
    }

    /** `GUIDE_ACTION_*` constants matching `src/bmguide.c`. */
    public companion object {
        /** No action pressed. */
        public const val ACTION_NONE: Int = 0

        /** `GUIDE_ACTION_1`: `UP`/`DOWN` repeated navigation. */
        public const val ACTION_MOVE: Int = 1

        /** `GUIDE_ACTION_A_PRESS`: confirm / enter child state. */
        public const val ACTION_A_PRESS: Int = 2

        /** `GUIDE_ACTION_CANCEL`: `B` return / exit. */
        public const val ACTION_CANCEL: Int = 3

        /** `GUIDE_ACTION_SORT`: `SELECT` toggle topic/chapter sort mode. */
        public const val ACTION_SORT: Int = 4

        /** `GUIDE_ACTION_ADVANCE_TEXT`: `A`/`RIGHT` page forward in details. */
        public const val ACTION_ADVANCE_TEXT: Int = 5

        /** `GUIDE_ACTION_REVERSE_TEXT`: `LEFT` page backward in details. */
        public const val ACTION_REVERSE_TEXT: Int = 6

        private const val VISIBLE_ROWS = 6
        private const val TEXT_COLOR_WHITE = 0
        private const val TEXT_COLOR_GREEN = 4
        private const val BG0_SYNC_BIT = 0x01
        private const val BG1_SYNC_BIT = 0x02

        private const val A_BUTTON = 0x0001
        private const val B_BUTTON = 0x0002
        private const val SELECT_BUTTON = 0x0004
        private const val DPAD_RIGHT = 0x0010
        private const val DPAD_LEFT = 0x0020
        private const val DPAD_UP = 0x0040
        private const val DPAD_DOWN = 0x0080
    }
}
