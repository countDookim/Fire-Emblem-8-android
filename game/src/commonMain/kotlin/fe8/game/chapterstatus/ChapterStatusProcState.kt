package fe8.game.chapterstatus

import gbafe.text.Font
import gbafe.text.Text

/**
 * Per-proc state of `gProcScr_ChapterStatusScreen` (`struct ChapterStatusProc` in
 * `include/uichapterstatus.h`, `0x29..0x65`). All buffers are pre-allocated once.
 */
public class ChapterStatusProcState {
    /** `restoreStateOnExit` (u8, +0x29): restores `US_UNSELECTABLE` on `units[0]` on exit. */
    public var restoreStateOnExit: Boolean = false

    /** `focusUnitOnExit` (u8, +0x2A): focuses the map cursor on the selected unit on exit. */
    public var focusUnitOnExit: Boolean = false

    /** `timesCompleted` (u8, +0x2B): global completion count from `GetGlobalCompletionCount`. */
    public var timesCompleted: Int = 0

    /** `numObjectiveTextLines` (u8, +0x2C): 1 or 2 objective text lines. */
    public var numObjectiveTextLines: Int = 0

    /** `unk_2d` (u8, +0x2D): initialized to 0 and unreferenced. */
    public var unk2d: Int = 0

    /** `unitIndex` (u8, +0x2E): active faction index (`0` = player leader, `1` = enemy boss). */
    public var unitIndex: Int = 0

    /** `unitIndexPrev` (u8, +0x2F): previous [unitIndex] tracked by the selector glow update. */
    public var unitIndexPrev: Int = 0

    /** `numAllyUnits` (u8, +0x30): available blue unit count. */
    public var numAllyUnits: Int = 0

    /** `numEnemyUnits` (u8, +0x31): available red unit count. */
    public var numEnemyUnits: Int = 0

    /** `units[2]` (+0x34): deployment indices (`0` when null) of leader and enemy boss. */
    public val units: IntArray = IntArray(2)

    /** `unk_3c` (u16, +0x3C): initialized to 0 and unreferenced. */
    public var unk3c: Int = 0

    /** `helpTextActive` (u8, +0x3E): whether the chapter-status help box is open. */
    public var helpTextActive: Boolean = false

    /** `unk_3f` (u8, +0x3F): `0` on field status screen, `1` when entered from prep screen. */
    public var unk3f: Int = 0

    /** `timer` (u8, +0x40): frame counter for faction-selector palette glow. */
    public var timer: Int = 0

    /** `unk_64` (u16, +0x64): initialized to 0 in `StatusScreenSpriteDraw_Init`. */
    public var unk64: Int = 0
}

/**
 * Shared text and font state for chapter status unit text strips (`struct StatusScreenSt` in
 * `include/uichapterstatus.h`, `gStatusScreenSt` at `0x02004BBC`, and `gChapterStatusText[2]`).
 */
public class ChapterStatusFontState {
    /** `gStatusScreenSt.th` (+0x00): sprite text handle for unit name, level, and HP. */
    public val th: Text = Text()

    /** `gStatusScreenSt.font` (+0x08): OBJ sprite font rooted at `OBJ_CHR_ADDR(0x3C0)`. */
    public val font: Font = Font()

    /** `gChapterStatusText[2]`: pre-allocated objective text handles. */
    public val objectiveText: Array<Text> = Array(2) { Text() }
}
