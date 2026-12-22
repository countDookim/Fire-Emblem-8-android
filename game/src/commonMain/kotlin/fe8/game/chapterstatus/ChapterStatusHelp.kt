package fe8.game.chapterstatus

import fe8.game.ui.HelpBox
import fe8.game.ui.HelpBoxInfo
import fe8.game.ui.HelpBoxMoveCtrl
import gbafe.proc.Proc

/**
 * Chapter status help-box graph and entry (`src/uichapterstatus.c`):
 * - Pre-allocated 7-node `sHelpInfo_ChapterStatus_*` [HelpBoxInfo] graph (zero per-frame heap
 *   allocations).
 * - [startChapterStatusHelpBox] (`StartChapterStatusHelpBox`).
 *
 * @param helpBox help-box proc controller loading OBJ graphics via [HelpBox.loadHelpBoxGfx]
 * @param moveCtrl moving help-box controller started via [HelpBoxMoveCtrl.startMovingHelpBox]
 */
public class ChapterStatusHelp(
    private val helpBox: HelpBox,
    private val moveCtrl: HelpBoxMoveCtrl,
) {
    /** `sHelpInfo_ChapterStatus_Goal` (`src/uichapterstatus.c`). */
    public val helpInfoGoal: HelpBoxInfo = HelpBoxInfo(36, 68, MSG_GOAL)

    /** `sHelpInfo_ChapterStatus_TurnCount` (`src/uichapterstatus.c`). */
    public val helpInfoTurnCount: HelpBoxInfo = HelpBoxInfo(16, 116, MSG_TURN_COUNT)

    /** `sHelpInfo_ChapterStatus_Funds` (`src/uichapterstatus.c`). */
    public val helpInfoFunds: HelpBoxInfo = HelpBoxInfo(16, 132, MSG_FUNDS)

    /** `sHelpInfo_ChapterStatus_AllyUnits` (`src/uichapterstatus.c`). */
    public val helpInfoAllyUnits: HelpBoxInfo = HelpBoxInfo(20, 43, MSG_ALLY_UNITS)

    /** `sHelpInfo_ChapterStatus_EnemyUnits` (`src/uichapterstatus.c`). */
    public val helpInfoEnemyUnits: HelpBoxInfo = HelpBoxInfo(76, 43, MSG_ENEMY_UNITS)

    /** `sHelpInfo_ChapterStatus_Leader` (`src/uichapterstatus.c`). */
    public val helpInfoLeader: HelpBoxInfo = HelpBoxInfo(136, 62, MSG_LEADER)

    /** `sHelpInfo_ChapterStatus_TimePlayed` (`src/uichapterstatus.c`). */
    public val helpInfoTimePlayed: HelpBoxInfo = HelpBoxInfo(152, 127, MSG_TIME_PLAYED)

    init {
        helpInfoGoal.adjUp = helpInfoAllyUnits
        helpInfoGoal.adjDown = helpInfoTurnCount
        helpInfoGoal.adjRight = helpInfoLeader

        helpInfoTurnCount.adjUp = helpInfoGoal
        helpInfoTurnCount.adjDown = helpInfoFunds
        helpInfoTurnCount.adjRight = helpInfoTimePlayed

        helpInfoFunds.adjUp = helpInfoTurnCount
        helpInfoFunds.adjDown = helpInfoAllyUnits
        helpInfoFunds.adjRight = helpInfoTimePlayed

        helpInfoAllyUnits.adjUp = helpInfoFunds
        helpInfoAllyUnits.adjDown = helpInfoGoal
        helpInfoAllyUnits.adjRight = helpInfoEnemyUnits

        helpInfoEnemyUnits.adjUp = helpInfoFunds
        helpInfoEnemyUnits.adjDown = helpInfoGoal
        helpInfoEnemyUnits.adjLeft = helpInfoAllyUnits
        helpInfoEnemyUnits.adjRight = helpInfoLeader

        helpInfoLeader.adjUp = helpInfoTimePlayed
        helpInfoLeader.adjDown = helpInfoTimePlayed
        helpInfoLeader.adjLeft = helpInfoGoal

        helpInfoTimePlayed.adjUp = helpInfoLeader
        helpInfoTimePlayed.adjDown = helpInfoLeader
        helpInfoTimePlayed.adjLeft = helpInfoFunds
    }

    /**
     * Loads help-box OBJ graphics at tile `0x280` (`0x06015000`) and OBJ palette bank `6`, then
     * starts `gProcScr_HelpBoxMoveCtrl` blocking [proc] on `sHelpInfo_ChapterStatus_AllyUnits`.
     *
     * Ported from src/uichapterstatus.c: StartChapterStatusHelpBox
     */
    public fun startChapterStatusHelpBox(proc: Proc) {
        helpBox.loadHelpBoxGfx(
            HelpBox.OBJ_VRAM0 + HELP_BOX_CHR * HelpBox.TILE_SIZE_4BPP,
            HELP_BOX_PAL,
        )
        moveCtrl.startMovingHelpBox(helpInfoAllyUnits, proc)
    }

    /** OBJ tile/palette constants and message IDs for chapter status help boxes. */
    public companion object {
        /** OBJ tile index `0x280` passed to `LoadHelpBoxGfx(OBJ_CHR_ADDR(0x280), 6)`. */
        public const val HELP_BOX_CHR: Int = 0x280

        /** OBJ palette bank `6` passed to `LoadHelpBoxGfx(OBJ_CHR_ADDR(0x280), 6)`. */
        public const val HELP_BOX_PAL: Int = 6

        /** `MSG_6ED` (`sHelpInfo_ChapterStatus_AllyUnits`). */
        public const val MSG_ALLY_UNITS: Int = 0x06ED

        /** `MSG_6EE` (`sHelpInfo_ChapterStatus_EnemyUnits`). */
        public const val MSG_ENEMY_UNITS: Int = 0x06EE

        /** `MSG_6EF` (`sHelpInfo_ChapterStatus_Leader`). */
        public const val MSG_LEADER: Int = 0x06EF

        /** `MSG_6F0` (`sHelpInfo_ChapterStatus_TimePlayed`). */
        public const val MSG_TIME_PLAYED: Int = 0x06F0

        /** `MSG_6F1` (`sHelpInfo_ChapterStatus_Goal`). */
        public const val MSG_GOAL: Int = 0x06F1

        /** `MSG_6F2` (`sHelpInfo_ChapterStatus_TurnCount`). */
        public const val MSG_TURN_COUNT: Int = 0x06F2

        /** `MSG_6F3` (`sHelpInfo_ChapterStatus_Funds`). */
        public const val MSG_FUNDS: Int = 0x06F3
    }
}
