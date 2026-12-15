package fe8.game.bm

import fe8.game.ui.HelpBox
import fe8.game.ui.HelpBoxInfo
import fe8.game.ui.HelpBoxMoveCtrl
import fe8.game.ui.HelpBoxState
import gbafe.proc.Proc

/**
 * Battle-forecast help-box nodes and callbacks (`src/bksel.c`, `src/statscreen.c`):
 * - Pre-allocated `gHelpInfo_Mbp*` (`frameKind = 1`) and `gHelpInfo_Cbp*` (`frameKind = 2`)
 *   [HelpBoxInfo] graphs (zero per-frame heap allocations).
 * - [startBattleForecastHelpBox] (`StartBattleForecastHelpBox`), [getBkselHelpBoxMsg]
 *   (`GetBkselHelpBoxMsg`), [hbPopulateBkselWTriEffA] (`HbPopulate_BkselWTriEffA`), and
 *   [hbPopulateBkselWTriEffB] (`HbPopulate_BkselWTriEffB`).
 *
 * @param forecast battle forecast controller holding `gProcScr_BKSEL` and [BattleForecast.State]
 * @param battle battle unit state providing `actor.wTriangleHitBonus` and
 *   `target.wTriangleHitBonus`
 * @param helpBox help-box proc controller used to load default OBJ graphics via
 *   [HelpBox.loadHelpBoxGfx]
 * @param moveCtrl moving help-box controller started via [HelpBoxMoveCtrl.startMovingHelpBoxExt]
 */
public class BattleForecastHelp(
    private val forecast: BattleForecast,
    private val battle: BmBattle,
    private val helpBox: HelpBox,
    private val moveCtrl: HelpBoxMoveCtrl,
) {
    private val populateWTriEffAFn: (HelpBoxState) -> Unit = ::hbPopulateBkselWTriEffA
    private val populateWTriEffBFn: (HelpBoxState) -> Unit = ::hbPopulateBkselWTriEffB

    // Simple/Modern mode (`gHelpInfo_Mbp*`, `src/statscreen.c`)

    /** `sHelpInfo_08A00FD0` (`src/statscreen.c`): actor weapon-triangle / effectiveness node. */
    public val helpInfoMbpWTriEffA: HelpBoxInfo = HelpBoxInfo(8, 8, 0, populateWTriEffAFn)

    /** `gHelpInfo_MbpHp` (`src/statscreen.c`): initial standard-forecast HP help node. */
    public val helpInfoMbpHp: HelpBoxInfo = HelpBoxInfo(28, 24, MSG_544)

    /** `sHelpInfo_08A01008` (`src/statscreen.c`): standard-forecast `MSG_571` node. */
    public val helpInfoMbpMt: HelpBoxInfo = HelpBoxInfo(28, 40, MSG_571)

    /** `sHelpInfo_08A01024` (`src/statscreen.c`): standard-forecast `MSG_55D` node. */
    public val helpInfoMbpHit: HelpBoxInfo = HelpBoxInfo(28, 56, MSG_55D)

    /** `sHelpInfo_08A01040` (`src/statscreen.c`): standard-forecast `MSG_55F` node. */
    public val helpInfoMbpCrt: HelpBoxInfo = HelpBoxInfo(28, 72, MSG_55F)

    /** `sHelpInfo_08A0105C` (`src/statscreen.c`): target weapon-triangle / effectiveness node. */
    public val helpInfoMbpWTriEffB: HelpBoxInfo = HelpBoxInfo(56, 88, 0, populateWTriEffBFn)

    // Detailed/Classic mode (`gHelpInfo_Cbp*`, `src/statscreen.c`; `frameKind = 2` uncaptured)

    /** `sHelpInfo_08A01078` (`src/statscreen.c`, unverified: `frameKind = 2` uncaptured). */
    public val helpInfoCbpWTriEffA: HelpBoxInfo = HelpBoxInfo(8, 8, 0, populateWTriEffAFn)

    /** `gHelpInfo_CbpHp` (`src/statscreen.c`, unverified: `frameKind = 2` uncaptured). */
    public val helpInfoCbpHp: HelpBoxInfo = HelpBoxInfo(28, 24, MSG_544)

    private val helpInfoCbp08A010B0: HelpBoxInfo = HelpBoxInfo(28, 40, MSG_55C)
    private val helpInfoCbp08A010CC: HelpBoxInfo = HelpBoxInfo(28, 56, MSG_573)
    private val helpInfoCbp08A010E8: HelpBoxInfo = HelpBoxInfo(28, 72, MSG_55D)
    private val helpInfoCbp08A01104: HelpBoxInfo = HelpBoxInfo(28, 88, MSG_55F)
    private val helpInfoCbp08A01120: HelpBoxInfo = HelpBoxInfo(28, 104, MSG_572)

    /** `sHelpInfo_08A0113C` (`src/statscreen.c`, unverified: `frameKind = 2` uncaptured). */
    public val helpInfoCbpWTriEffB: HelpBoxInfo = HelpBoxInfo(56, 120, 0, populateWTriEffBFn)

    init {
        linkMbp()
        linkCbp()
    }

    /**
     * Opens the moving help box on `gHelpInfo_MbpHp` (`frameKind == 1`) or `gHelpInfo_CbpHp`
     * (`frameKind == 2`) with tile origin `(x, 0)` (`x = 0` for `side < 0`, `20` otherwise) after
     * loading default help-box graphics. Returns `0` immediately when `gProcScr_BKSEL` is absent or
     * `needContentUpdate != 0`.
     *
     * Partially ported from src/bksel.c: StartBattleForecastHelpBox
     * (verified in `ram_trace_prologue_help_contexts` Contexts B1 & B2 for `frameKind = 1` with
     * `side = -1` -> `x = 0` and `side = +1` -> `x = 20`; unverified: `proc == NULL`,
     * `needContentUpdate != 0`, and `frameKind = 2`).
     */
    public fun startBattleForecastHelpBox(parent: Proc, target: Int = 0): Int {
        val proc = forecast.find() ?: return 0
        val state = proc.state as BattleForecast.State
        if (state.needContentUpdate != 0) return 0

        val x = if (state.side < 0) 0 else RIGHT_PANEL_ORIGIN_X
        helpBox.loadHelpBoxGfx(0, -1)

        when (state.frameKind) {
            FRAME_KIND_STANDARD -> moveCtrl.startMovingHelpBoxExt(helpInfoMbpHp, parent, x, 0)
            FRAME_KIND_EXTENDED -> moveCtrl.startMovingHelpBoxExt(helpInfoCbpHp, parent, x, 0)
        }
        return 0
    }

    /**
     * Resolves the weapon-triangle / effectiveness message ID (`0x056B..0x0570`) from `wt`
     * (`wTriangleHitBonus`) and `isEffective`.
     *
     * Partially ported from src/bksel.c: GetBkselHelpBoxMsg
     * (verified in `ram_trace_prologue_help_contexts` Contexts B1 & B2 for `wt > 0` (`0x056D`)
     * and `wt < 0` (`0x056F`) with `isEffective = 0`; unverified: `wt == 0` and
     * `isEffective != 0`).
     */
    public fun getBkselHelpBoxMsg(wt: Int, isEffective: Int): Int {
        var idx = if (isEffective != 0) EFFECTIVE_LUT_OFFSET else 0
        if (wt < 0) idx += 2
        if (wt > 0) idx += 1
        return WTRI_EFF_MSG_LUT[idx]
    }

    /**
     * Populates [hb]'s `msgId` for the actor weapon-triangle / effectiveness node from
     * `battle.actor.wTriangleHitBonus` and `BKSEL.isEffectiveA`.
     *
     * Ported from src/bksel.c: HbPopulate_BkselWTriEffA
     */
    public fun hbPopulateBkselWTriEffA(hb: HelpBoxState) {
        val state = forecast.find()!!.state as BattleForecast.State
        hb.msgId = getBkselHelpBoxMsg(battle.actor.wTriangleHitBonus, state.isEffectiveA)
    }

    /**
     * Populates [hb]'s `msgId` for the target weapon-triangle / effectiveness node from
     * `battle.target.wTriangleHitBonus` and `BKSEL.isEffectiveB`.
     *
     * Ported from src/bksel.c: HbPopulate_BkselWTriEffB
     */
    public fun hbPopulateBkselWTriEffB(hb: HelpBoxState) {
        val state = forecast.find()!!.state as BattleForecast.State
        hb.msgId = getBkselHelpBoxMsg(battle.target.wTriangleHitBonus, state.isEffectiveB)
    }

    private fun linkMbp() {
        link(helpInfoMbpWTriEffA, up = null, down = helpInfoMbpHp)
        link(helpInfoMbpHp, up = helpInfoMbpWTriEffA, down = helpInfoMbpMt)
        link(helpInfoMbpMt, up = helpInfoMbpHp, down = helpInfoMbpHit)
        link(helpInfoMbpHit, up = helpInfoMbpMt, down = helpInfoMbpCrt)
        link(helpInfoMbpCrt, up = helpInfoMbpHit, down = helpInfoMbpWTriEffB)
        link(helpInfoMbpWTriEffB, up = helpInfoMbpCrt, down = null)
    }

    private fun linkCbp() {
        link(helpInfoCbpWTriEffA, up = null, down = helpInfoCbpHp)
        link(helpInfoCbpHp, up = helpInfoCbpWTriEffA, down = helpInfoCbp08A010B0)
        link(helpInfoCbp08A010B0, up = helpInfoCbpHp, down = helpInfoCbp08A010CC)
        link(helpInfoCbp08A010CC, up = helpInfoCbp08A010B0, down = helpInfoCbp08A010E8)
        link(helpInfoCbp08A010E8, up = helpInfoCbp08A010CC, down = helpInfoCbp08A01104)
        link(helpInfoCbp08A01104, up = helpInfoCbp08A010E8, down = helpInfoCbp08A01120)
        link(helpInfoCbp08A01120, up = helpInfoCbp08A01104, down = helpInfoCbpWTriEffB)
        link(helpInfoCbpWTriEffB, up = helpInfoCbp08A01120, down = null)
    }

    private fun link(node: HelpBoxInfo, up: HelpBoxInfo?, down: HelpBoxInfo?) {
        node.adjUp = up
        node.adjDown = down
    }

    private companion object {
        const val RIGHT_PANEL_ORIGIN_X = 20
        const val FRAME_KIND_STANDARD = 1
        const val FRAME_KIND_EXTENDED = 2
        const val EFFECTIVE_LUT_OFFSET = 3

        const val MSG_544 = 0x544
        const val MSG_55C = 0x55C
        const val MSG_55D = 0x55D
        const val MSG_55F = 0x55F
        const val MSG_571 = 0x571
        const val MSG_572 = 0x572
        const val MSG_573 = 0x573

        val WTRI_EFF_MSG_LUT = intArrayOf(
            0x56B, 0x56D, 0x56F, 0x56C, 0x56E, 0x570,
        )
    }
}
