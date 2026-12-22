package fe8.game.chapterstatus

import fe8.game.bm.UnitTable
import fe8.game.statscreen.StatScreenState
import fe8.game.ui.HelpPromptSprite
import gbafe.input.KeyStatus
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcScript

/**
 * Chapter status key handling, exit cleanup, and leader cursor focus (`src/uichapterstatus.c`):
 * [loopKeyHandler] (`ChapterStatus_LoopKeyHandler`), [onEnd] (`ChapterStatus_OnEnd`), and
 * [focusLeaderUnit] (`ChapterStatus_FocusLeaderUnit`).
 *
 * @param engine proc scheduler for `Proc_Goto`, `Proc_EndEach`, and `Proc_StartBlocking`
 * @param keys per-frame key state (`gKeyStatusPtr`)
 * @param units unit table providing deployment index, state flags, and `US_UNSELECTABLE` update
 * @param statScreenState cross-screen stat-screen state updated via `SetLastStatScreenUid`
 * @param helpPromptSprite help prompt sprite ended on exit
 * @param startChapterStatusHelpBox `StartChapterStatusHelpBox(proc)` callback
 * @param drawChapterStatusTextForUnit `DrawChapterStatusTextForUnit(unitId)` callback
 * @param statusScreenSpriteDrawScript provider returning `ProcScr_StatusScreenSpriteDraw`
 * @param adjustsFromXiScript provider returning `gProcScr_ADJUSTSFROMXI`
 * @param playSoundEffect `PlaySoundEffect(songId)` callback
 */
public class ChapterStatusInput(
    private val engine: ProcEngine,
    private val keys: KeyStatus,
    private val units: UnitTable,
    private val statScreenState: StatScreenState,
    private val helpPromptSprite: HelpPromptSprite,
    private val startChapterStatusHelpBox: (proc: Proc) -> Unit,
    private val drawChapterStatusTextForUnit: (unitId: Int) -> Unit,
    private val statusScreenSpriteDrawScript: () -> ProcScript,
    private val adjustsFromXiScript: () -> ProcScript,
    private val playSoundEffect: (songId: Int) -> Unit = {},
) {
    /**
     * Handles `R_BUTTON` (help box), `A_BUTTON` (select unit and focus on exit), `B_BUTTON`
     * (cancel exit), and `DPAD_LEFT` / `DPAD_RIGHT` (toggle `unitIndex` between `0` and `1`
     * and redraw unit strip/portrait).
     *
     * Partially ported from src/uichapterstatus.c: ChapterStatus_LoopKeyHandler (verified:
     * `R_BUTTON`, `A_BUTTON` on visible unit, `B_BUTTON`, `DPAD_LEFT`, `DPAD_RIGHT`, and idle
     * frames; unverified: `A_BUTTON` when `unit == 0` or hidden by `US_UNDER_A_ROOF | US_BIT9`)
     */
    public fun loopKeyHandler(proc: Proc) {
        val state = proc.state as ChapterStatusProcState
        val previous = state.unitIndex

        state.helpTextActive = false

        if ((keys.newKeys and R_BUTTON) != 0) {
            state.helpTextActive = true
            startChapterStatusHelpBox(proc)
            return
        } else if ((keys.newKeys and A_BUTTON) != 0) {
            val unitId = state.units[state.unitIndex]
            if (unitId != 0 && (units.state(unitId) and HIDDEN_UNIT_MASK) == 0) {
                statScreenState.setLastStatScreenUid(units.index(unitId))
                state.focusUnitOnExit = true
            }
            playSoundEffect(SONG_SE_SYS_WINDOW_SELECT1)
            engine.goto(proc, EXIT_LABEL)
            return
        } else if ((keys.newKeys and B_BUTTON) != 0) {
            engine.goto(proc, EXIT_LABEL)
            playSoundEffect(SONG_SE_SYS_WINDOW_CANSEL1)
            return
        }

        if ((keys.repeatedKeys and DPAD_LEFT) != 0 && state.unitIndex != 0) {
            state.unitIndex--
        }

        if ((keys.repeatedKeys and DPAD_RIGHT) != 0 && state.unitIndex == 0) {
            state.unitIndex++
        }

        if (state.unitIndex != previous) {
            playSoundEffect(SONG_SE_SYS_CURSOR_UD1)
            drawChapterStatusTextForUnit(state.units[state.unitIndex])
        }
    }

    /**
     * Ends `ProcScr_StatusScreenSpriteDraw` and `gProcScr_HelpPromptSpr`, and restores
     * `US_UNSELECTABLE` on `units[0]` if `restoreStateOnExit` is set.
     *
     * Partially ported from src/uichapterstatus.c: ChapterStatus_OnEnd (verified:
     * `restoreStateOnExit == false` arm; unverified: `restoreStateOnExit == true` arm)
     */
    public fun onEnd(proc: Proc) {
        val state = proc.state as ChapterStatusProcState
        engine.endEach(statusScreenSpriteDrawScript())
        helpPromptSprite.endHelpPromptSprite()
        if (state.restoreStateOnExit) {
            val leader = state.units[0]
            if (leader != 0) {
                units.setState(leader, units.state(leader) or UnitTable.US_UNSELECTABLE)
            }
        }
    }

    /**
     * Starts `gProcScr_ADJUSTSFROMXI` blocking [proc] when `focusUnitOnExit` is `true`; does
     * nothing when `false`.
     *
     * Ported from src/uichapterstatus.c: ChapterStatus_FocusLeaderUnit
     */
    public fun focusLeaderUnit(proc: Proc) {
        val state = proc.state as ChapterStatusProcState
        if (state.focusUnitOnExit) {
            engine.startBlocking(adjustsFromXiScript(), proc)
        }
    }

    /** Key masks, sound IDs, label ID, and hidden unit state mask. */
    public companion object {
        /** `A_BUTTON` (`include/hardware.h`). */
        public const val A_BUTTON: Int = 0x0001

        /** `B_BUTTON` (`include/hardware.h`). */
        public const val B_BUTTON: Int = 0x0002

        /** `DPAD_RIGHT` (`include/hardware.h`). */
        public const val DPAD_RIGHT: Int = 0x0010

        /** `DPAD_LEFT` (`include/hardware.h`). */
        public const val DPAD_LEFT: Int = 0x0020

        /** `R_BUTTON` (`include/hardware.h`). */
        public const val R_BUTTON: Int = 0x0100

        /** `SONG_SE_SYS_CURSOR_UD1` (`include/constants/songs.h`). */
        public const val SONG_SE_SYS_CURSOR_UD1: Int = 0x66

        /** `SONG_SE_SYS_WINDOW_SELECT1` (`include/constants/songs.h`). */
        public const val SONG_SE_SYS_WINDOW_SELECT1: Int = 0x6A

        /** `SONG_SE_SYS_WINDOW_CANSEL1` (`include/constants/songs.h`). */
        public const val SONG_SE_SYS_WINDOW_CANSEL1: Int = 0x6B

        private const val EXIT_LABEL = 1
        private const val US_BIT9 = 1 shl 9
        private const val HIDDEN_UNIT_MASK = UnitTable.US_UNDER_A_ROOF or US_BIT9
    }
}
