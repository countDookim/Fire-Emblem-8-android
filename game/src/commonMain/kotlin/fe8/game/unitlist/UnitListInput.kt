package fe8.game.unitlist

import fe8.game.RomView
import fe8.game.bm.PlaySt
import fe8.game.bm.UnitTable
import fe8.game.statscreen.StatScreenState
import fe8.game.ui.GreenText
import fe8.game.ui.HelpBox
import fe8.game.ui.ItemIcon
import gbafe.input.KeyStatus
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.render.BgHardware
import gbafe.text.TextSystem

/**
 * Unit list screen input handling and exit cleanup (`IS-5c`, `src/unitlistscreen.c`):
 * [sub809144C], [sub80917D8], [sub8091AEC], and [unitListOnEnd] (`UnitList_OnEnd`).
 */
public class UnitListInput(
    private val engine: ProcEngine,
    private val rom: RomView,
    private val hardware: BgHardware,
    private val keys: KeyStatus,
    private val playSt: PlaySt,
    private val units: UnitTable,
    private val statScreenState: StatScreenState,
    private val greenText: GreenText,
    private val helpBox: HelpBox,
    private val text: TextSystem,
    private val state: UnitListState = UnitListState(),
    private val drawnIconLookupTable: ByteArray = ByteArray(
        ItemIcon.MAX_ICON_COUNT * ItemIcon.ICON_ENTRY_SIZE,
    ),
    private val iconGfxIdLookupTable: ByteArray = ByteArray(ItemIcon.MAX_ICON_GFX_COUNT),
    /** External and `IS-5b` callbacks. */
    public val hooks: Hooks = Hooks(),
) {
    /** Callbacks for sound playback, `IS-5b` row/sort helpers, and unported prep/solo arms. */
    public class Hooks {
        /** `PlaySoundEffect(songId)`: plays UI navigation and confirm/cancel sound effects. */
        public var playSoundEffect: (songId: Int) -> Unit = {}

        /** `SortUnitList(key, order)` (`IS-5b`): sorts `gSortedUnits` in-place. */
        public var sortUnitList: (key: Int, order: Int) -> Boolean = { _, _ -> false }

        /** `UnitList_PutRow(proc, unitNum, tm, page, putName)` (`IS-5b`). */
        public var putRow: (
            proc: Proc,
            unitNum: Int,
            tm: ShortArray,
            page: Int,
            putName: Boolean,
        ) -> Unit = { _, _, _, _, _ -> }

        /** `sub_8090238(key)` (`IS-5b`): draws the active sort-key label on BG2 `(21, 1)`. */
        public var drawSortKeyLabel: (key: Int) -> Unit = {}

        /** `sub_8090358(yScrollOff)` (`IS-5b`): updates the visible weapon-icon slot cache. */
        public var updateWeaponIconCache: (yScrollOff: Int) -> Unit = {}

        /** `UnitList_TogglePrepDeployState(proc)` (`UNITLIST_MODE_PREPMENU`, not ported). */
        public var togglePrepDeployState: (proc: Proc) -> Unit = {
            error("UnitList_TogglePrepDeployState is not ported")
        }

        /** `UnitList_ToggleSoloAnimState(unit, step)` (`UNITLIST_MODE_SOLOANIM`, not ported). */
        public var toggleSoloAnimState: (unitId: Int, step: Int) -> Unit = { _, _ ->
            error("UnitList_ToggleSoloAnimState is not ported")
        }

        /** `PrepSetLatestCharId(charId)` (`UNITLIST_MODE_PREPMENU`, not ported). */
        public var prepSetLatestCharId: (charId: Int) -> Unit = {
            error("PrepSetLatestCharId is not ported")
        }

        /** `sub_809014C()` (`UNITLIST_MODE_PREPMENU`, not ported). */
        public var sub809014C: () -> Unit = {
            error("sub_809014C is not ported")
        }
    }

    /**
     * Partially ported from src/unitlistscreen.c: sub_809144C
     *
     * Handles list-mode (`unk_29 == 0`) input: `R_BUTTON` (open stat screen), `DPAD_LEFT` /
     * `DPAD_RIGHT` (start page change), `DPAD_UP` at row 0 (enter column-header mode), and
     * `DPAD_DOWN` (advance row cursor).
     * Verified: `R_BUTTON`, `DPAD_LEFT`, `DPAD_RIGHT`, `DPAD_UP` at `unitIndex == 0`, and
     * `DPAD_DOWN` row `0 -> 1`.
     * Unverified: `L_BUTTON` speed 2, `A_BUTTON` (`MODE_FIELD` / `MODE_PREPMENU` /
     * `MODE_SOLOANIM`), `MODE_SOLOANIM` `DPAD_LEFT`/`DPAD_RIGHT`, `DPAD_UP` when `unitIndex > 0`,
     * and `> 6` row scrolling (`unk_29 == 1, 2`).
     */
    public fun sub809144C(proc: Proc) {
        val st = procState(proc)
        st.unk31 = if ((keys.heldKeys and L_BUTTON) != 0) 2 else 1

        if ((keys.newKeys and R_BUTTON) != 0) {
            engine.goto(proc, LABEL_STAT_SCREEN)
            return
        }

        if ((keys.newKeys and A_BUTTON) != 0) {
            when (st.mode) {
                UnitListState.MODE_PREPMENU -> hooks.togglePrepDeployState(proc)
                UnitListState.MODE_SOLOANIM -> {
                    val unitId = st.sortedUnits[st.unitIndex].unitId
                    hooks.toggleSoloAnimState(unitId, 1)
                    hooks.putRow(proc, st.unitIndex, hardware.mapBuffer(0), st.page, false)
                }
                UnitListState.MODE_FIELD -> {
                    val unitId = st.sortedUnits[st.unitIndex].unitId
                    statScreenState.setLastStatScreenUid(units.index(unitId))
                    hooks.playSoundEffect(SONG_SE_SYS_WINDOW_SELECT1)
                    engine.breakProc(proc)
                }
            }
            return
        }

        if ((keys.repeatedKeys and DPAD_LEFT) != 0) {
            if (st.mode == UnitListState.MODE_SOLOANIM) {
                if ((keys.newKeys and DPAD_LEFT) == 0) return
                val unitId = st.sortedUnits[st.unitIndex].unitId
                hooks.toggleSoloAnimState(unitId, -1)
                hooks.putRow(proc, st.unitIndex, hardware.mapBuffer(0), st.page, false)
                return
            }
            if (st.page < 2) return
            st.pageTarget--
            engine.goto(proc, LABEL_PAGE_CHANGE)
            st.colCursor = 0
            hooks.playSoundEffect(SONG_6F)
            return
        }

        if ((keys.repeatedKeys and DPAD_RIGHT) != 0) {
            if (st.mode == UnitListState.MODE_SOLOANIM) {
                if ((keys.newKeys and DPAD_RIGHT) == 0) return
                val unitId = st.sortedUnits[st.unitIndex].unitId
                hooks.toggleSoloAnimState(unitId, 1)
                hooks.putRow(proc, st.unitIndex, hardware.mapBuffer(0), st.page, false)
                return
            }
            if (st.page < st.maxPages) {
                st.pageTarget++
                st.colCursor = 0
                hooks.playSoundEffect(SONG_6F)
                engine.goto(proc, LABEL_PAGE_CHANGE)
            }
            return
        }

        if ((keys.repeatedKeys and DPAD_UP) != 0 ||
            ((keys.heldKeys and L_BUTTON) != 0 && (keys.newKeys2 and DPAD_UP) != 0)
        ) {
            if (st.unitIndex == 0) {
                if ((keys.newKeys and DPAD_UP) == 0) return
                hooks.playSoundEffect(SONG_SE_SYS_CURSOR_UD1)
                st.listState = UnitListState.STATE_HEADER
                return
            }

            st.unitIndex--
            hooks.playSoundEffect(SONG_SE_SYS_CURSOR_UD1)

            if (st.rowCursor < 2 && st.yScrollOff / 16 != 0) {
                if (st.rowCursor == 0) {
                    st.unitIndex++
                    st.rowCursor = 1
                }
                hooks.putRow(
                    proc,
                    st.yScrollOff / 16 - 1,
                    hardware.mapBuffer(0),
                    st.page,
                    true,
                )
                st.listState = STATE_SCROLL_UP
                st.yScrollOff -= st.unk31 * 4
                hardware.lcd.setBgPosition(0, 0, (st.yScrollOff - BG0_BASE_Y) and 0xFF)
                if (st.rowCursor == 0) {
                    st.rowCursor++
                }
                return
            }

            st.rowCursor--
            return
        }

        if ((keys.repeatedKeys and DPAD_DOWN) != 0 ||
            ((keys.heldKeys and L_BUTTON) != 0 && (keys.newKeys2 and DPAD_DOWN) != 0)
        ) {
            if (st.unitIndex < st.sortedUnitCount - 1) {
                st.unitIndex++
                hooks.playSoundEffect(SONG_SE_SYS_CURSOR_UD1)

                if (st.rowCursor == 4 && st.unitIndex != st.sortedUnitCount - 1) {
                    hooks.putRow(
                        proc,
                        VISIBLE_ROWS + st.yScrollOff / 16,
                        hardware.mapBuffer(0),
                        st.page,
                        true,
                    )
                    st.listState = STATE_SCROLL_DOWN
                    st.yScrollOff += st.unk31 * 4
                    hardware.lcd.setBgPosition(0, 0, (st.yScrollOff - BG0_BASE_Y) and 0xFF)
                    return
                }

                st.rowCursor++
            }
        }
    }

    /**
     * Partially ported from src/unitlistscreen.c: sub_80917D8
     *
     * Handles column-header mode (`unk_29 == 3`) input: `A_BUTTON` (toggle sort direction and
     * re-sort), `DPAD_DOWN` (return to list mode), and `DPAD_RIGHT` (move header column cursor).
     * Verified: `DPAD_RIGHT` (`0 -> 1`), `A_BUTTON` sort toggle in both directions, and
     * `DPAD_DOWN` -> `STATE_LIST`.
     * Unverified: `helpActive != 0` close, `DPAD_LEFT`, edge-column page turns on
     * `DPAD_LEFT`/`DPAD_RIGHT`, `R_BUTTON` help box open, and `SortUnitList` returning `false`.
     */
    public fun sub80917D8(proc: Proc) {
        val st = procState(proc)

        if (st.helpActive != 0 && (keys.newKeys and (B_BUTTON or R_BUTTON)) != 0) {
            helpBox.closeHelpBox()
            st.helpActive = 0
            return
        }

        if ((keys.newKeys and A_BUTTON) != 0 && st.helpActive == 0) {
            val prevSortKey = st.sortKey

            st.hasSorted = 1
            hooks.playSoundEffect(SONG_SE_SYS_WINDOW_SELECT1)
            st.sortKey = fieldSortKey(st.page, st.colCursor)
            st.sortDirTmp = (st.sortDirTmp + 1) and 1

            if (hooks.sortUnitList(st.sortKey, st.sortDirTmp)) {
                val bg0 = hardware.mapBuffer(0)
                var i = 0
                while (i < VISIBLE_ROWS && i < st.sortedUnitCount) {
                    hooks.putRow(proc, i, bg0, st.page, true)
                    i++
                }
                hooks.updateWeaponIconCache(st.yScrollOff)
                hardware.enableBgSyncByMask(BG0_SYNC_BIT)
            }

            st.sortDir = st.sortDirTmp
            st.sortCol = st.colCursor

            if (st.sortKey != prevSortKey) {
                hooks.drawSortKeyLabel(st.sortKey)
            }

            return
        }

        if ((keys.repeatedKeys and DPAD_DOWN) != 0 && st.helpActive == 0) {
            hooks.playSoundEffect(SONG_SE_SYS_CURSOR_UD1)
            st.sortDirTmp = 1
            st.listState = UnitListState.STATE_LIST
            return
        }

        if ((keys.repeatedKeys and DPAD_LEFT) != 0) {
            st.sortDirTmp = 1

            if (st.colCursor == 0) {
                if (st.page < 2 || st.mode == UnitListState.MODE_SOLOANIM) return
                hooks.playSoundEffect(SONG_6F)
                st.pageTarget--

                var i = MAX_HEADER_COL
                while (i > 0 && fieldXColumn(st.pageTarget, i) == 0) {
                    i--
                }
                st.colCursor = i
                engine.goto(proc, LABEL_PAGE_CHANGE)
                return
            }

            st.colCursor--
            hooks.playSoundEffect(SONG_SE_SYS_CURSOR_LR1)
            return
        }

        if ((keys.repeatedKeys and DPAD_RIGHT) != 0) {
            st.sortDirTmp = 1

            if (st.colCursor == MAX_HEADER_COL ||
                fieldXColumn(st.page, st.colCursor + 1) == 0
            ) {
                if (st.page < st.maxPages && st.mode != UnitListState.MODE_SOLOANIM) {
                    st.colCursor = 0
                    hooks.playSoundEffect(SONG_6F)
                    st.pageTarget++
                    engine.goto(proc, LABEL_PAGE_CHANGE)
                }
                return
            }

            st.colCursor++
            hooks.playSoundEffect(SONG_SE_SYS_CURSOR_LR1)
            return
        }

        if ((keys.newKeys and R_BUTTON) != 0 && st.helpActive == 0) {
            st.helpActive = 1
            helpBox.startHelpBox(
                fieldXColumn(st.page, st.colCursor),
                HELP_BOX_Y,
                fieldHelpTextId(st.page, st.colCursor),
            )
        }
    }

    /**
     * Partially ported from src/unitlistscreen.c: sub_8091AEC
     *
     * Main unit-list idle loop: handles `B_BUTTON` exit (`SetLastStatScreenUid(0)`,
     * `Proc_Break`) and dispatches `unk_29` (`0` list mode, `3` header mode, `1`/`2` row scroll).
     * Verified: `B_BUTTON` exit and `unk_29 == 0, 3` dispatch.
     * Unverified: `unk_29 == 1, 2` row scroll and `helpActive != 0` help-box retargeting.
     */
    public fun sub8091AEC(proc: Proc) {
        val st = procState(proc)
        val prevCol = st.colCursor

        if ((keys.newKeys and B_BUTTON) != 0 && st.helpActive == 0) {
            hooks.playSoundEffect(SONG_SE_SYS_WINDOW_CANSEL1)
            statScreenState.setLastStatScreenUid(0)
            engine.breakProc(proc)
            return
        }

        when (st.listState) {
            UnitListState.STATE_LIST -> sub809144C(proc)
            UnitListState.STATE_HEADER -> sub80917D8(proc)
            STATE_SCROLL_DOWN -> advanceRowScroll(st, 4 * st.unk31)
            STATE_SCROLL_UP -> advanceRowScroll(st, -(4 * st.unk31))
        }

        if (st.helpActive != 0 && prevCol != st.colCursor) {
            helpBox.startHelpBox(
                fieldXColumn(st.pageTarget, st.colCursor),
                HELP_BOX_Y,
                fieldHelpTextId(st.pageTarget, st.colCursor),
            )
        }
    }

    /**
     * Partially ported from src/unitlistscreen.c: UnitList_OnEnd
     *
     * Persists `gPlaySt.lastUnitSortType` and `gPlaySt.unk19` high nibble, ends child sprite/mural
     * and green-text procs, clears BG0..2 tilemaps, disables windows, and resets font and icon
     * graphics.
     * Verified: `UNITLIST_MODE_FIELD` exit (`page != 0`, `muralProc != null`).
     * Unverified: `UNITLIST_MODE_PREPMENU` (`PrepSetLatestCharId`, `sub_809014C`), `page == 0`,
     * and `muralProc == null`.
     */
    public fun unitListOnEnd(proc: Proc) {
        val st = procState(proc)

        if (st.mode == UnitListState.MODE_PREPMENU) {
            val unitId = st.sortedUnits[st.unitIndex].unitId
            hooks.prepSetLatestCharId(units.charId(unitId))
            hooks.sub809014C()
        }

        playSt.lastUnitSortType = ((st.sortDir shl 7) + st.sortKey) and 0xFF

        if (st.page != 0) {
            val highNibble = (st.page shl 4) and 0xF0
            playSt.unk19 = (playSt.unk19 and 0x0F) or highNibble
        }

        engine.end(st.spriteProc)
        if (st.muralProc != null) {
            engine.end(st.muralProc)
        }
        greenText.endGreenText()

        hardware.fill(hardware.mapBuffer(0), 0)
        hardware.fill(hardware.mapBuffer(1), 0)
        hardware.fill(hardware.mapBuffer(2), 0)
        hardware.enableBgSyncByMask(BG_ALL_SYNC_MASK)

        hardware.lcd.setWinEnable(0, 0, 0)
        text.resetTextFont()
        ItemIcon.resetIconGraphics(drawnIconLookupTable, iconGfxIdLookupTable)
    }

    private fun advanceRowScroll(st: UnitListState, deltaY: Int) {
        st.yScrollOff += deltaY
        hardware.lcd.setBgPosition(0, 0, (st.yScrollOff - BG0_BASE_Y) and 0xFF)
        if ((st.yScrollOff % 0x10) == 0) {
            st.listState = UnitListState.STATE_LIST
            hooks.updateWeaponIconCache(st.yScrollOff)
        }
    }

    private fun procState(proc: Proc): UnitListState = (proc.state as? UnitListState) ?: state

    private fun fieldAddr(page: Int, col: Int): Int =
        ADDR_UNIT_LIST_FIELDS + (page * FIELDS_PER_PAGE + col) * FIELD_STRUCT_BYTES

    private fun fieldSortKey(page: Int, col: Int): Int = rom.u8(fieldAddr(page, col))

    private fun fieldXColumn(page: Int, col: Int): Int = rom.u8(fieldAddr(page, col) + FIELD_X_OFF)

    private fun fieldHelpTextId(page: Int, col: Int): Int =
        rom.u32(fieldAddr(page, col) + FIELD_HELP_OFF)

    /** Hardware keys, proc labels, sound IDs, and ROM table layout constants. */
    public companion object {
        /** `A_BUTTON` (`include/gba/io_reg.h`). */
        private const val A_BUTTON = 0x0001

        /** `B_BUTTON` (`include/gba/io_reg.h`). */
        private const val B_BUTTON = 0x0002

        /** `DPAD_RIGHT` (`include/gba/io_reg.h`). */
        private const val DPAD_RIGHT = 0x0010

        /** `DPAD_LEFT` (`include/gba/io_reg.h`). */
        private const val DPAD_LEFT = 0x0020

        /** `DPAD_UP` (`include/gba/io_reg.h`). */
        private const val DPAD_UP = 0x0040

        /** `DPAD_DOWN` (`include/gba/io_reg.h`). */
        private const val DPAD_DOWN = 0x0080

        /** `R_BUTTON` (`include/gba/io_reg.h`). */
        private const val R_BUTTON = 0x0100

        /** `L_BUTTON` (`include/gba/io_reg.h`). */
        private const val L_BUTTON = 0x0200

        /** `SONG_SE_SYS_CURSOR_UD1` (`include/constants/songs.h`). */
        public const val SONG_SE_SYS_CURSOR_UD1: Int = 0x66

        /** `SONG_SE_SYS_CURSOR_LR1` (`include/constants/songs.h`). */
        public const val SONG_SE_SYS_CURSOR_LR1: Int = 0x67

        /** `SONG_SE_SYS_WINDOW_SELECT1` (`include/constants/songs.h`). */
        public const val SONG_SE_SYS_WINDOW_SELECT1: Int = 0x6A

        /** `SONG_SE_SYS_WINDOW_CANSEL1` (`include/constants/songs.h`). */
        public const val SONG_SE_SYS_WINDOW_CANSEL1: Int = 0x6B

        /** `SONG_6F` (`include/constants/songs.h`): page-switch sound effect. */
        public const val SONG_6F: Int = 0x6F

        private const val LABEL_PAGE_CHANGE = 2
        private const val LABEL_STAT_SCREEN = 3

        private const val STATE_SCROLL_DOWN = 1
        private const val STATE_SCROLL_UP = 2

        private const val VISIBLE_ROWS = 6
        private const val MAX_HEADER_COL = 8
        private const val HELP_BOX_Y = 40
        private const val BG0_BASE_Y = 56
        private const val BG0_SYNC_BIT = 1 shl 0
        private const val BG_ALL_SYNC_MASK = 0x0F

        /** ROM address of `gUnitListScreenFields`. */
        private const val ADDR_UNIT_LIST_FIELDS = 0x08A17C48
        private const val FIELDS_PER_PAGE = 9
        private const val FIELD_STRUCT_BYTES = 16
        private const val FIELD_X_OFF = 8
        private const val FIELD_HELP_OFF = 12
    }
}
