package fe8.testing

import gba.core.VerifiesPort
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout

/**
 * `PC-10n` against `ram_trace_newgame_easy`: the tutorial boxes that turn events open (durability
 * box `f19543..19888`, Turn1 box, objective box). The box procs are the ones of
 * [EasyTutorialBoxDialogueDifferentialTest]; its per-frame comparison is reused with the new
 * windows.
 */
@Timeout(300)
class EasyTutorialTurnBoxDifferentialTest {
    private val rig = EasyTutorialBoxDialogueDifferentialTest()

    /**
     * All overrun and mid-call frames across these windows are driven directly by the recorded
     * `gBmSt.main_loop_ended == 0` signal in `gbmst.watch.bin` inside
     * [EasyTutorialBoxDialogueDifferentialTest.window].
     */
    @Test
    @VerifiesPort(
        "gProcScr_BoxDialogue", "ProcScr_MergeBoxDialogue", "ProcScr_BoxDialogueDrawTextExt",
        "ProcScr_TalkBoxIdle", "BoxDialogueInterpreter_Main",
    )
    fun `durability box proc tree matches f19560 to f19888`() = rig.window(
        19560, 19888, 19550, scanBack = 40,
    )

    @Test
    @VerifiesPort(
        "gProcScr_BoxDialogue", "ProcScr_MergeBoxDialogue", "ProcScr_BoxDialogueDrawTextExt",
        "ProcScr_TalkBoxIdle", "BoxDialogueInterpreter_Main",
    )
    fun `turn 1 box proc tree matches f20481 to f20725`() = rig.window(
        20481, 20725, 20490, scanBack = 10,
    )

    @Test
    @VerifiesPort(
        "gProcScr_BoxDialogue", "ProcScr_MergeBoxDialogue", "ProcScr_BoxDialogueDrawTextExt",
        "ProcScr_TalkBoxIdle", "BoxDialogueInterpreter_Main",
    )
    fun `objective box proc tree matches f21741 to f22075`() = rig.window(
        21741, 22075, 21750, scanBack = 10,
    )

    /**
     * `PC-10r`: the select hint box of `TutEirikaAttack`, one page (`f26180..26243`, with
     * recorded overrun at `f26190`).
     */
    @Test
    @VerifiesPort(
        "gProcScr_BoxDialogue", "ProcScr_MergeBoxDialogue", "ProcScr_BoxDialogueDrawTextExt",
        "ProcScr_TalkBoxIdle", "BoxDialogueInterpreter_Main",
    )
    fun `turn 3 select box proc tree matches f26180 to f26243`() = rig.window(
        26180, 26243, 26190, scanBack = 10,
        minTextFrames = 20, minWaitFrames = 5,
    )
}
