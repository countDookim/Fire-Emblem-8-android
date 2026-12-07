package fe8.game.ui

import fe8.game.RomView
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.end
import gbafe.proc.ProcScripts.repeat
import gbafe.proc.ProcScripts.sleep
import gbafe.text.MsgStrings
import gbafe.text.Text
import gbafe.text.TextSystem

/**
 * Per-proc state of `gProcScr_YesNoChoice` (`struct YesNoChoiceProc` in `include/cgtext.h`:
 * `currentChoice` +0x2A, `x` +0x2C, `y` +0x2E).
 */
public class YesNoChoiceState {
    /** `currentChoice` (+0x2A): active selection (`1` = `TALK_CHOICE_YES`, `2` = `TALK_CHOICE_NO`). */
    public var currentChoice: Int = 0

    /** `x` (+0x2C): horizontal choice origin in pixels (`boxX + 16`). */
    public var x: Int = 0

    /** `y` (+0x2E): vertical choice origin in pixels (`boxY + line * 16`). */
    public var y: Int = 0
}

/**
 * Yes/No prompt proc (`src/cgtext.c`) used by [BoxDialogue] on `[Yes]`/`[No]` control codes:
 * draws the two choice strings from `gUnknown_08A016D8`, runs the blocking `gProcScr_YesNoChoice`
 * child proc, tracks LEFT/RIGHT/A/B input with [UiHand], plays choice SFX, and records the result
 * via `SetTalkChoiceResult`.
 *
 * @param engine proc scheduler running `gProcScr_YesNoChoice`
 * @param rom ROM view holding `gUnknown_08A016D8` choice message IDs
 * @param text text system used to render choice labels into the box line strip
 * @param messages message table decoding the choice message IDs
 * @param uiHand menu pointing-hand cursor renderer
 * @param newKeys `gKeyStatusPtr->newKeys`
 * @param clock `GetGameClock()`, passed to [UiHand.displayUiHand]
 * @param playSoundEffect `PlaySoundEffect(songId)` (`0x67`, `0x6A`, `0x6B`)
 * @param setTalkChoiceResult `SetTalkChoiceResult(result)` (`0` cancel, `1` Yes, `2` No)
 */
public class YesNoChoice(
    private val engine: ProcEngine,
    private val rom: RomView,
    private val text: TextSystem,
    private val messages: MsgStrings,
    private val uiHand: UiHand,
    private val newKeys: () -> Int,
    private val clock: () -> Int,
    private val playSoundEffect: (songId: Int) -> Unit = {},
    private val setTalkChoiceResult: (result: Int) -> Unit = {},
) {
    private val defaultChoiceTextIds: IntArray by lazy {
        IntArray(CHOICE_COUNT) { i -> rom.u32(G_UNKNOWN_08A016D8 + i * 4) }
    }

    private val loopKeyHandlerFn = ProcFunc { yesNoChoiceLoopKeyHandler(it) }

    /**
     * `gProcScr_YesNoChoice` (`0x08A01EC4`): waits 8 frames, polls input via
     * [yesNoChoiceLoopKeyHandler], sleeps 5 frames, then ends to unblock its parent.
     *
     * Ported from src/cgtext.c: gProcScr_YesNoChoice
     */
    public val script: ProcScript = ProcScript(
        "gProcScr_YesNoChoice",
        listOf(
            sleep(OPEN_WAIT_FRAMES),
            repeat(loopKeyHandlerFn),
            sleep(CLOSE_WAIT_FRAMES),
            end(),
        ),
        newState = { YesNoChoiceState() },
    )

    /**
     * Draws the two choice labels (at pen offsets 16 and 56 with color [color]) into [th] and
     * starts `gProcScr_YesNoChoice` blocking [parent] with initial selection [defaultChoice] at
     * `([x] + 16, [y])`.
     *
     * Ported from src/cgtext.c: StartYesNoChoice
     */
    public fun startYesNoChoice(
        th: Text,
        x: Int,
        y: Int,
        color: Int,
        defaultChoice: Int,
        parent: Proc,
        choiceTextIds: IntArray = defaultChoiceTextIds,
    ) {
        text.textInsertDrawString(th, YES_TEXT_X, color, messages.getStringFromIndex(choiceTextIds[0]))
        text.textInsertDrawString(th, NO_TEXT_X, color, messages.getStringFromIndex(choiceTextIds[1]))
        val proc = engine.startBlocking(script, parent)!!
        val state = proc.state as YesNoChoiceState
        state.currentChoice = defaultChoice
        state.x = x + BOX_TEXT_MARGIN_X
        state.y = y
    }

    /**
     * Per-frame key handler for `gProcScr_YesNoChoice`: handles B (cancel, result 0, SFX `0x6B`),
     * A (confirm `currentChoice`, SFX `0x6A`), and LEFT/RIGHT cursor movement (SFX `0x67`), and
     * draws the pointing hand on sprite layer 2. Allocates nothing per frame.
     *
     * Ported from src/cgtext.c: YesNoChoice_Loop_KeyHandler
     */
    public fun yesNoChoiceLoopKeyHandler(proc: Proc) {
        val state = proc.state as YesNoChoiceState
        val keys = newKeys()
        if (keys and KEY_B != 0) {
            playSoundEffect(SONG_SE_SYS_WINDOW_CANSEL1)
            setTalkChoiceResult(TALK_CHOICE_CANCEL)
            engine.breakProc(proc)
            return
        }
        if (keys and KEY_A != 0) {
            playSoundEffect(SONG_SE_SYS_WINDOW_SELECT1)
            setTalkChoiceResult(state.currentChoice)
            engine.breakProc(proc)
            return
        }
        if (keys and KEY_DPAD_LEFT != 0 && state.currentChoice == TALK_CHOICE_NO) {
            playSoundEffect(SONG_SE_SYS_CURSOR_LR1)
            state.currentChoice = TALK_CHOICE_YES
        }
        if (keys and KEY_DPAD_RIGHT != 0 && state.currentChoice == TALK_CHOICE_YES) {
            playSoundEffect(SONG_SE_SYS_CURSOR_LR1)
            state.currentChoice = TALK_CHOICE_NO
        }
        uiHand.displayUiHand(
            state.x + (state.currentChoice - 1) * CHOICE_STEP_X - HAND_OFFSET_X,
            state.y,
            clock(),
        )
    }

    private companion object {
        /** ROM address of `gUnknown_08A016D8`: two `u32` message IDs (`0x0843`, `0x0844`). */
        const val G_UNKNOWN_08A016D8 = 0x08A016D8
        const val CHOICE_COUNT = 2

        /** `PROC_SLEEP(8)` before input polling and `PROC_SLEEP(5)` after selection. */
        const val OPEN_WAIT_FRAMES = 8
        const val CLOSE_WAIT_FRAMES = 5

        /** Option text X offsets inside the text strip and hand anchor geometry. */
        const val YES_TEXT_X = 16
        const val NO_TEXT_X = 56
        const val BOX_TEXT_MARGIN_X = 16
        const val CHOICE_STEP_X = 40
        const val HAND_OFFSET_X = 4

        /** `TALK_CHOICE_*` result codes (`include/scene.h`). */
        const val TALK_CHOICE_CANCEL = 0
        const val TALK_CHOICE_YES = 1
        const val TALK_CHOICE_NO = 2

        /** GBA key bitmasks (`include/hardware.h`). */
        const val KEY_A = 0x0001
        const val KEY_B = 0x0002
        const val KEY_DPAD_RIGHT = 0x0010
        const val KEY_DPAD_LEFT = 0x0020

        /** Choice SFX IDs (`include/constants/songs.h`). */
        const val SONG_SE_SYS_CURSOR_LR1 = 0x67
        const val SONG_SE_SYS_WINDOW_SELECT1 = 0x6A
        const val SONG_SE_SYS_WINDOW_CANSEL1 = 0x6B
    }
}
