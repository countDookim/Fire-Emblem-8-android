package fe8.game.unitlist

import gbafe.proc.Proc
import gbafe.text.Text

/**
 * One entry in `gSortedUnitsBuf` (`struct SortedUnitEnt` in `include/unitlistscreen.h`,
 * 12 bytes): unit reference plus cached UI battle stats and available support count.
 */
public class SortedUnitEnt {
    /** `unit`: unit ID (`GetUnit` ID, `0` when unset). */
    public var unitId: Int = 0

    /** `battleAttack` (s16, +0x04): cached UI attack (`-1` when weapon has no attack). */
    public var battleAttack: Int = 0

    /** `battleHitRate` (s16, +0x06): cached UI hit rate (`-1` when weapon has no hit). */
    public var battleHitRate: Int = 0

    /** `battleAvoidRate` (s16, +0x08): cached UI avoid rate. */
    public var battleAvoidRate: Int = 0

    /** `supportCount` (u8, +0x0A): count of currently available supports (`CanUnitSupportNow`). */
    public var supportCount: Int = 0
}

/**
 * Mutable state of the unit list screen (`struct UnitListScreenProc` and the EWRAM globals of
 * `src/unitlistscreen.c` and `src/prep_utils.c`: `gSortedUnitsBuf`, `gSortedUnits`,
 * `gUnknown_0200D7E0`, `gUnknown_0200DFE0`, `gUnknown_0200E060`, `gUnknown_0200E098`,
 * `gUnknown_0200E140`, `gUnknown_0200E148`, `gUnknown_0200E150`, `gUnknown_0200F158`,
 * `gUnknown_0200F15C`, and `gUnknown_02013460`). All arrays and [Text] handles are pre-allocated
 * once.
 */
public class UnitListState {
    /** `unk_29` (u8, +0x29): screen sub-state (`0` list, `3` header, `4` stat screen). */
    public var listState: Int = 0

    /** `unk_2a` (u8, +0x2A): whether the player has sorted during this session. */
    public var hasSorted: Int = 0

    /** `helpActive` (u8, +0x2B): non-zero while a help box is open. */
    public var helpActive: Int = 0

    /** `unk_2c` (u8, +0x2C): visible row cursor (`0..5`). */
    public var rowCursor: Int = 0

    /** `unk_2d` (u8, +0x2D): column header cursor (`0..7`). */
    public var colCursor: Int = 0

    /** `unk_2e` (u8, +0x2E): maximum page index (`>= 6`, increases if `supportCount > 3`). */
    public var maxPages: Int = 0

    /** `page` (u8, +0x2F): active page (`0..maxPages`). */
    public var page: Int = 0

    /** `unk_30` (u8, +0x30): selected index into [sortedUnits]. */
    public var unitIndex: Int = 0

    /** `unk_31` (u8, +0x31): column count / sort flag initialized to `1`. */
    public var unk31: Int = 0

    /** `unk_32` (u8, +0x32): active sort key (`UNITLIST_SORTKEY_*`). */
    public var sortKey: Int = 0

    /** `unk_33` (u8, +0x33): pending sort direction (`0` ascending, `1` descending). */
    public var sortDirTmp: Int = 0

    /** `unk_34` (u8, +0x34): active sort direction (`0` ascending, `1` descending). */
    public var sortDir: Int = 0

    /** `unk_35` (u8, +0x35): column index of the active sort key. */
    public var sortCol: Int = 0

    /** `pageTarget` (u8, +0x36): target page during page-change slide transitions. */
    public var pageTarget: Int = 0

    /** `unk_37` (u8, +0x37): previous page index saved on page-change completion. */
    public var prevPage: Int = 0

    /** `unk_38` (u8, +0x38): slide progress counter during page transitions. */
    public var slideProgress: Int = 0

    /** `mode` (u8, +0x39): entry mode (`MODE_FIELD`, `MODE_PREPMENU`, etc.). */
    public var mode: Int = 0

    /** `allyCount` (u8, +0x3A): prep deployment cap. */
    public var allyCount: Int = 0

    /** `deployedCount` (u8, +0x3B): number of currently deployed blue units. */
    public var deployedCount: Int = 0

    /** `unk_3c` (u16, +0x3C): cleared on display setup. */
    public var unk3c: Int = 0

    /** `unk_3e` (u16, +0x3E): vertical pixel scroll offset (`row * 16`). */
    public var yScrollOff: Int = 0

    /**
     * `pSpriteProc` (+0x40 in RAM; note `include/unitlistscreen.h` comment mistakenly says 0x44):
     * child `ProcScr_bmview` proc.
     */
    public var spriteProc: Proc? = null

    /**
     * `pMuralProc` (+0x44 in RAM; note `include/unitlistscreen.h` comment mistakenly says 0x48):
     * `ProcScr_SlidingWallBg` proc started on tree 0.
     */
    public var muralProc: Proc? = null

    /** `gSortedUnitsBuf[0x40]`: pre-allocated backing entries for scanned units. */
    public val sortedUnitsBuf: Array<SortedUnitEnt> = Array(MAX_UNITS) { SortedUnitEnt() }

    /** `gSortedUnits[0x40]`: pointers (references) into [sortedUnitsBuf] reordered by sorting. */
    public val sortedUnits: Array<SortedUnitEnt> = Array(MAX_UNITS) { sortedUnitsBuf[it] }

    /** `gUnknown_0200F158` (u8): number of valid entries populated in [sortedUnits]. */
    public var sortedUnitCount: Int = 0

    /** `gUnknown_0200F15C[8]`: equipped weapon icon cache across visible rows. */
    public val weaponIconCache: IntArray = IntArray(WEAPON_ICON_CACHE_SIZE)

    /** `gUnknown_02013460[0x10]`: row-highlight glow palette colors populated by `sub_8097FDC`. */
    public val rowGlowColors: ShortArray = ShortArray(ROW_GLOW_COLOR_COUNT)

    /** `gUnknown_0200E060[7]`: text handles for visible row unit names. */
    public val rowNameTexts: Array<Text> = Array(ROW_TEXT_COUNT) { Text() }

    /** `gUnknown_0200E098[7][3]`: double-buffered/stat column text handles per visible row. */
    public val rowColTexts: Array<Array<Text>> =
        Array(ROW_TEXT_COUNT) { Array(ROW_COL_TEXT_COUNT) { Text() } }

    /** `gUnknown_0200E140`: header label text handle for the Name column (`0x4E5`). */
    public val titleNameText: Text = Text()

    /** `gUnknown_0200E148`: header text handle for page columns. */
    public val headerText: Text = Text()

    /** `gUnknown_0200E150`: sort-key label text handle (`sub_8090238`). */
    public val sortLabelText: Text = Text()

    /** `gUnknown_0200D7E0[0x20][0x20]`: staging BG0 tilemap buffer for page transitions. */
    public val bg0ScratchTm: ShortArray = ShortArray(BG_TM_SCRATCH_SIZE)

    /** `gUnknown_0200DFE0[2][0x20]`: staging BG2 header tilemap buffer for page transitions. */
    public val bg2ScratchTm: ShortArray = ShortArray(HEADER_TM_SCRATCH_SIZE)

    /** Resets all proc-headered fields (`+0x29..+0x47`) when starting a fresh proc. */
    public fun resetProcFields() {
        listState = 0
        hasSorted = 0
        helpActive = 0
        rowCursor = 0
        colCursor = 0
        maxPages = 0
        page = 0
        unitIndex = 0
        unk31 = 0
        sortKey = 0
        sortDirTmp = 0
        sortDir = 0
        sortCol = 0
        pageTarget = 0
        prevPage = 0
        slideProgress = 0
        mode = 0
        allyCount = 0
        deployedCount = 0
        unk3c = 0
        yScrollOff = 0
        spriteProc = null
        muralProc = null
    }

    /** Mode constants, page constants, sub-state values, and array capacities. */
    public companion object {
        /** `UNITLIST_MODE_FIELD`. */
        public const val MODE_FIELD: Int = 0

        /** `UNITLIST_MODE_PREPMENU`. */
        public const val MODE_PREPMENU: Int = 1

        /** `UNITLIST_MODE_SOLOANIM`. */
        public const val MODE_SOLOANIM: Int = 3

        /** `UNITLIST_MODE_4`. */
        public const val MODE_4: Int = 4

        /** `UNITLIST_MODE_WORLDMAP`. */
        public const val MODE_WORLDMAP: Int = 5

        /** `UNITLIST_PAGE_SOLOANIM`. */
        public const val PAGE_SOLOANIM: Int = 0

        /** `UNITLIST_PAGE_1`. */
        public const val PAGE_1: Int = 1

        /** `UNITLIST_PAGE_2`. */
        public const val PAGE_2: Int = 2

        /** `UNITLIST_PAGE_3`. */
        public const val PAGE_3: Int = 3

        /** `UNITLIST_PAGE_4`. */
        public const val PAGE_4: Int = 4

        /** `UNITLIST_PAGE_WEXP`. */
        public const val PAGE_WEXP: Int = 5

        /** `UNITLIST_PAGE_SUPPORT`. */
        public const val PAGE_SUPPORT: Int = 6

        /** `unk_29` list navigation state. */
        public const val STATE_LIST: Int = 0

        /** `unk_29` column-header cursor state. */
        public const val STATE_HEADER: Int = 3

        /** `unk_29` StatScreen return flag. */
        public const val STATE_STAT_SCREEN: Int = 4

        /** Capacity of `gSortedUnitsBuf` and `gSortedUnits`. */
        public const val MAX_UNITS: Int = 0x40

        /** Capacity of `gUnknown_0200F15C`. */
        public const val WEAPON_ICON_CACHE_SIZE: Int = 8

        /** Color count of `gUnknown_02013460` populated by `sub_8097FDC`. */
        public const val ROW_GLOW_COLOR_COUNT: Int = 0x10

        /** Number of row text handle groups (`gUnknown_0200E060` / `gUnknown_0200E098`). */
        public const val ROW_TEXT_COUNT: Int = 7

        /** Number of column text handles per row in `gUnknown_0200E098`. */
        public const val ROW_COL_TEXT_COUNT: Int = 3

        /** Entry count of `gUnknown_0200D7E0` (32x32 halfwords). */
        public const val BG_TM_SCRATCH_SIZE: Int = 0x20 * 0x20

        /** Entry count of `gUnknown_0200DFE0` (2x32 halfwords). */
        public const val HEADER_TM_SCRATCH_SIZE: Int = 2 * 0x20
    }
}
