package fe8.game.statscreen

import fe8.game.RomView
import fe8.game.bm.ItemInfo
import fe8.game.bm.StructCodec
import fe8.game.bm.SupportReliance
import fe8.game.bm.UnitLoader
import fe8.game.bm.UnitTable
import fe8.game.ui.HelpBox
import fe8.game.ui.HelpBoxInfo
import fe8.game.ui.HelpBoxMoveCtrl
import fe8.game.ui.HelpBoxMoveState
import fe8.game.ui.HelpBoxState
import gbafe.proc.Proc

/**
 * Stat-screen help-box graphs and entry/populate/redirect handlers (`src/statscreen.c`):
 * - Static `HelpBoxInfo` node graphs for `STATSCREEN_PAGE_0` (17 nodes, entry [helpInfoSs0Pow]),
 *   `STATSCREEN_PAGE_1` (15 nodes, entry [helpInfoSs1Item0], left-panel [helpInfoSs1CharName]),
 *   and `STATSCREEN_PAGE_2` (10 nodes, entry [helpInfoSs2Rank0]).
 * - [startStatScreenHelp], `HbPopulate_SS*`, and `HbRedirect_SS*` handlers.
 *
 * Pre-allocates all 42 [HelpBoxInfo] nodes and callback guards at construction time for zero
 * per-frame heap allocations.
 */
public class StatScreenHelp(
    private val state: StatScreenState,
    private val helpBox: HelpBox,
    private val moveCtrl: HelpBoxMoveCtrl,
    private val rom: RomView,
    private val units: UnitTable,
    private val itemInfo: ItemInfo = ItemInfo(rom),
    private val supportReliance: SupportReliance? = null,
) {
    private val populateCharacterFn: (HelpBoxState) -> Unit = ::hbPopulateSsCharacter
    private val populateClassFn: (HelpBoxState) -> Unit = ::hbPopulateSsClass
    private val populatePowerFn: (HelpBoxState) -> Unit = ::hbPopulateSsPower
    private val populateStatusFn: (HelpBoxState) -> Unit = ::hbPopulateSsStatus
    private val populateItemFn: (HelpBoxState) -> Unit = ::hbPopulateSsItem
    private val redirectItemFn: (HelpBoxMoveState) -> Unit = ::hbRedirectSsItem
    private val populateWExpFn: (HelpBoxState) -> Unit = ::hbPopulateSsWExp
    private val redirectSupportsFn: (HelpBoxMoveState) -> Unit = ::hbRedirectSsSupports

    private val canMoveRightGuard: (HelpBoxInfo) -> Boolean = { info ->
        !(info === helpInfoSs1CharName && units.item(state.unit, 0) == 0)
    }

    // Page 0 (`STATSCREEN_PAGE_0`, 17 nodes: `sHelpInfo_Char`..`sHelpInfo_Ss0Status`)
    private val helpInfoChar = HelpBoxInfo(24, 80, 0, populateCharacterFn)
    private val helpInfoClass = HelpBoxInfo(6, 104, MSG_6E8, populateClassFn)
    private val helpInfoLevel = HelpBoxInfo(6, 120, MSG_542)
    private val helpInfoExp = HelpBoxInfo(38, 120, MSG_543)
    private val helpInfoHp = HelpBoxInfo(6, 136, MSG_544)

    /** `gHelpInfo_Ss0Pow` (`src/statscreen.c`): initial Page 0 help node. */
    public val helpInfoSs0Pow: HelpBoxInfo = HelpBoxInfo(102, 24, MSG_546, populatePowerFn)

    private val helpInfoSs0Skl = HelpBoxInfo(105, 40, MSG_548)
    private val helpInfoSs0Spd = HelpBoxInfo(102, 56, MSG_549)
    private val helpInfoSs0Lck = HelpBoxInfo(102, 72, MSG_54A)
    private val helpInfoSs0Def = HelpBoxInfo(102, 88, MSG_54B)
    private val helpInfoSs0Res = HelpBoxInfo(102, 104, MSG_54C)
    private val helpInfoSs0Mov = HelpBoxInfo(166, 24, MSG_54D)
    private val helpInfoSs0Con = HelpBoxInfo(166, 40, MSG_54E)
    private val helpInfoSs0Aid = HelpBoxInfo(166, 56, MSG_54F)
    private val helpInfoSs0Traveler = HelpBoxInfo(166, 72, MSG_550)
    private val helpInfoSs0Affinity = HelpBoxInfo(166, 88, MSG_551)
    private val helpInfoSs0Status = HelpBoxInfo(166, 104, 0, populateStatusFn)

    // Page 1 (`STATSCREEN_PAGE_1`, 15 nodes: `gHelpInfo_Ss1CharName`..`sHelpInfo_08A00E9C`)
    /** `gHelpInfo_Ss1CharName` (`src/statscreen.c`): Page 1 left-panel character node. */
    public val helpInfoSs1CharName: HelpBoxInfo = HelpBoxInfo(24, 80, 0, populateCharacterFn)

    private val helpInfo08A00D30 = HelpBoxInfo(6, 104, MSG_6E8, populateClassFn)
    private val helpInfo08A00D4C = HelpBoxInfo(6, 120, MSG_542)
    private val helpInfo08A00D68 = HelpBoxInfo(38, 120, MSG_543)
    private val helpInfo08A00D84 = HelpBoxInfo(6, 136, MSG_544)

    /** `gHelpInfo_Ss1Item0` (`src/statscreen.c`): initial Page 1 help node. */
    public val helpInfoSs1Item0: HelpBoxInfo = HelpBoxInfo(104, 24, 0, populateItemFn)

    private val helpInfo08A00DBC = HelpBoxInfo(104, 40, 1, populateItemFn)
    private val helpInfo08A00DD8 = HelpBoxInfo(104, 56, 2, populateItemFn)
    private val helpInfo08A00DF4 = HelpBoxInfo(104, 72, 3, populateItemFn)
    private val helpInfo08A00E10 = HelpBoxInfo(104, 88, 4, populateItemFn)
    private val helpInfo08A00E2C = HelpBoxInfo(118, 120, MSG_55C)
    private val helpInfo08A00E48 = HelpBoxInfo(118, 136, MSG_55D)
    private val helpInfo08A00E64 = HelpBoxInfo(174, 104, MSG_55E)
    private val helpInfo08A00E80 = HelpBoxInfo(174, 120, MSG_55F)
    private val helpInfo08A00E9C = HelpBoxInfo(174, 136, MSG_560)

    // Page 2 (`STATSCREEN_PAGE_2`, 10 nodes: `sHelpInfo_08A00EB8`..`sHelpInfo_08A00FB4`)
    private val helpInfo08A00EB8 = HelpBoxInfo(24, 80, 0, populateCharacterFn)
    private val helpInfo08A00ED4 = HelpBoxInfo(6, 104, MSG_6E8, populateClassFn)
    private val helpInfo08A00EF0 = HelpBoxInfo(6, 120, MSG_542)
    private val helpInfo08A00F0C = HelpBoxInfo(38, 120, MSG_543)
    private val helpInfo08A00F28 = HelpBoxInfo(6, 136, MSG_544)

    /** `gHelpInfo_Ss2Rank0` (`src/statscreen.c`): initial Page 2 help node. */
    public val helpInfoSs2Rank0: HelpBoxInfo = HelpBoxInfo(104, 24, 0, populateWExpFn)

    private val helpInfo08A00F60 = HelpBoxInfo(104, 40, 1, populateWExpFn)
    private val helpInfo08A00F7C = HelpBoxInfo(168, 24, 2, populateWExpFn)
    private val helpInfo08A00F98 = HelpBoxInfo(168, 40, 3, populateWExpFn)
    private val helpInfo08A00FB4 = HelpBoxInfo(128, 64, MSG_569)

    init {
        linkPage0()
        linkPage1()
        linkPage2()
        wireMoveCtrl()
    }

    /**
     * Wires [HelpBoxMoveCtrl.Hooks.canMoveRight] with the `TryRelocateHbRight` guard for
     * [helpInfoSs1CharName] when `units.item(state.unit, 0) == 0`.
     */
    public fun wireMoveCtrl() {
        moveCtrl.hooks.canMoveRight = canMoveRightGuard
    }

    /**
     * Loads default help-box OBJ graphics/palette, initializes [StatScreenState.help] for
     * [pageId] when `null`, and starts [moveCtrl] blocking [proc].
     *
     * Partially ported from src/statscreen.c: StartStatScreenHelp
     * (verified in `IS-cap1` Windows A & B for `PAGE_0` and `PAGE_1` with `state.help == null`;
     * unverified: `PAGE_2` and non-null `state.help` reuse).
     */
    public fun startStatScreenHelp(pageId: Int, proc: Proc) {
        helpBox.loadHelpBoxGfx(0, -1)
        if (state.help == null) {
            when (pageId) {
                StatScreenState.PAGE_0 -> state.help = helpInfoSs0Pow
                StatScreenState.PAGE_1 -> state.help = helpInfoSs1Item0
                StatScreenState.PAGE_2 -> state.help = helpInfoSs2Rank0
            }
        }
        moveCtrl.startMovingHelpBox(state.help!!, proc)
    }

    /**
     * Populates [hb]'s `item` and `msgId` from `units.item(state.unit, hb.info!!.msgId)` and
     * [ItemInfo.getItemDescId].
     *
     * Ported from src/statscreen.c: HbPopulate_SSItem
     */
    public fun hbPopulateSsItem(hb: HelpBoxState) {
        val item = units.item(state.unit, hb.info!!.msgId)
        hb.item = item
        hb.msgId = itemInfo.getItemDescId(item)
    }

    /**
     * Populates [hb]'s `msgId` (`MSG_552..MSG_55B`) from `units.statusIndex(state.unit)`.
     *
     * Partially ported from src/statscreen.c: HbPopulate_SSStatus
     * (verified in `IS-cap1` Window A `f1686` for `UNIT_STATUS_NONE -> MSG_552`; unverified:
     * non-zero `UNIT_STATUS_*` cases `1..8`, `11`, `13`).
     */
    public fun hbPopulateSsStatus(hb: HelpBoxState) {
        hb.msgId = when (units.statusIndex(state.unit)) {
            UNIT_STATUS_NONE -> MSG_552
            UNIT_STATUS_POISON -> MSG_553
            UNIT_STATUS_SLEEP -> MSG_554
            UNIT_STATUS_SILENCED -> MSG_556
            UNIT_STATUS_BERSERK -> MSG_555
            UNIT_STATUS_ATTACK -> MSG_558
            UNIT_STATUS_DEFENSE -> MSG_559
            UNIT_STATUS_CRIT -> MSG_55A
            UNIT_STATUS_AVOID -> MSG_55B
            UNIT_STATUS_PETRIFY, UNIT_STATUS_13 -> MSG_557
            else -> return
        }
    }

    /**
     * Sets [hb]'s `msgId` to `MSG_547` when `units.unitHasMagicRank(state.unit)` is true, else
     * `MSG_546`.
     *
     * Partially ported from src/statscreen.c: HbPopulate_SSPower
     * (verified in `IS-cap1` Window A `f1566` for non-magic `MSG_546`; unverified: magic
     * `MSG_547` branch).
     */
    public fun hbPopulateSsPower(hb: HelpBoxState) {
        hb.msgId = if (units.unitHasMagicRank(state.unit)) MSG_547 else MSG_546
    }

    /**
     * Relocates [ms] away from empty Page 1 item slots: left to [helpInfoSs1CharName] when slot 0
     * is empty, or up/down according to `ms.moveKey` when `ms.info!!.msgId` slot is empty.
     *
     * Partially ported from src/statscreen.c: HbRedirect_SSItem
     * (verified in `IS-cap1` Window B `f1826..1886` for non-empty slots `0..2`; unverified:
     * empty-slot relocation branches).
     */
    public fun hbRedirectSsItem(ms: HelpBoxMoveState) {
        if (units.item(state.unit, 0) == 0) {
            moveCtrl.tryRelocateHbLeft(ms)
        }
        if (units.item(state.unit, ms.info!!.msgId) == 0) {
            if (ms.moveKey == 0 ||
                ms.moveKey == HelpBoxMoveCtrl.DPAD_RIGHT ||
                ms.moveKey == HelpBoxMoveCtrl.DPAD_UP
            ) {
                moveCtrl.tryRelocateHbUp(ms)
            } else if (ms.moveKey == HelpBoxMoveCtrl.DPAD_DOWN) {
                moveCtrl.tryRelocateHbDown(ms)
            }
        }
    }

    /**
     * Populates [hb]'s `msgId` from `RANK_MSG_LUT` (`MSG_561..MSG_568`) using `hb.info!!.msgId`
     * and whether `units.unitHasMagicRank(state.unit)` holds.
     *
     * Transcribed from src/statscreen.c: HbPopulate_SSWExp
     * (not verified: Page 2 help uncaptured in IS-cap1)
     */
    public fun hbPopulateSsWExp(hb: HelpBoxState) {
        val idx = hb.info!!.msgId + if (units.unitHasMagicRank(state.unit)) MAGIC_RANK_OFFSET else 0
        hb.msgId = RANK_MSG_LUT[idx]
    }

    /**
     * Populates [hb]'s `msgId` from `pCharacterData->descTextId`, or `MSG_6BE` when zero.
     *
     * Partially ported from src/statscreen.c: HbPopulate_SSCharacter
     * (verified in `IS-cap1` Window A `f1596` for non-zero `descTextId`; unverified: zero
     * `MSG_6BE` fallback).
     */
    public fun hbPopulateSsCharacter(hb: HelpBoxState) {
        val unitOff = units.unitOffset(state.unit)
        val charPtr = StructCodec.u32(units.bytes, unitOff + UnitLoader.OFF_CHARACTER)
        val descId = rom.u16(charPtr + OFF_DESC_TEXT_ID)
        hb.msgId = if (descId != 0) descId else MSG_6BE
    }

    /**
     * Populates [hb]'s `msgId` from `pClassData->descTextId`.
     *
     * Ported from src/statscreen.c: HbPopulate_SSClass
     */
    public fun hbPopulateSsClass(hb: HelpBoxState) {
        val unitOff = units.unitOffset(state.unit)
        val classPtr = StructCodec.u32(units.bytes, unitOff + UnitTable.OFF_CLASS)
        hb.msgId = rom.u16(classPtr + OFF_DESC_TEXT_ID)
    }

    /**
     * Skips the Page 2 supports help node when the displayed unit's total support level is `0`,
     * relocating down on `DPAD_DOWN` or up otherwise.
     *
     * Transcribed from src/statscreen.c: HbRedirect_SSSupports
     * (not verified: Page 2 help uncaptured in IS-cap1)
     */
    public fun hbRedirectSsSupports(ms: HelpBoxMoveState) {
        if ((supportReliance?.getUnitTotalSupportLevel(state.unit) ?: 0) == 0) {
            if (ms.moveKey == HelpBoxMoveCtrl.DPAD_DOWN) {
                moveCtrl.tryRelocateHbDown(ms)
            } else {
                moveCtrl.tryRelocateHbUp(ms)
            }
        }
    }

    private fun linkPage0() {
        link(helpInfoChar, null, helpInfoClass, null, helpInfoSs0Lck)
        link(helpInfoClass, helpInfoChar, helpInfoLevel, null, helpInfoSs0Res)
        link(helpInfoLevel, helpInfoClass, helpInfoHp, null, helpInfoExp)
        link(helpInfoExp, helpInfoClass, helpInfoHp, helpInfoLevel, helpInfoSs0Res)
        link(helpInfoHp, helpInfoLevel, null, null, helpInfoSs0Res)

        link(helpInfoSs0Pow, null, helpInfoSs0Skl, helpInfoChar, helpInfoSs0Mov)
        link(helpInfoSs0Skl, helpInfoSs0Pow, helpInfoSs0Spd, helpInfoChar, helpInfoSs0Con)
        link(helpInfoSs0Spd, helpInfoSs0Skl, helpInfoSs0Lck, helpInfoChar, helpInfoSs0Aid)
        link(helpInfoSs0Lck, helpInfoSs0Spd, helpInfoSs0Def, helpInfoChar, helpInfoSs0Traveler)
        link(helpInfoSs0Def, helpInfoSs0Lck, helpInfoSs0Res, helpInfoChar, helpInfoSs0Affinity)
        link(helpInfoSs0Res, helpInfoSs0Def, null, helpInfoClass, helpInfoSs0Status)

        link(helpInfoSs0Mov, null, helpInfoSs0Con, helpInfoSs0Pow, null)
        link(helpInfoSs0Con, helpInfoSs0Mov, helpInfoSs0Aid, helpInfoSs0Skl, null)
        link(helpInfoSs0Aid, helpInfoSs0Con, helpInfoSs0Traveler, helpInfoSs0Spd, null)
        link(
            helpInfoSs0Traveler, helpInfoSs0Aid, helpInfoSs0Affinity,
            helpInfoSs0Lck, null,
        )
        link(helpInfoSs0Affinity, helpInfoSs0Traveler, helpInfoSs0Status, helpInfoSs0Def, null)
        link(helpInfoSs0Status, helpInfoSs0Affinity, null, helpInfoSs0Res, null)
    }

    private fun linkPage1() {
        link(helpInfoSs1CharName, null, helpInfo08A00D30, null, helpInfo08A00DF4)
        link(helpInfo08A00D30, helpInfoSs1CharName, helpInfo08A00D4C, null, helpInfo08A00E2C)
        link(helpInfo08A00D4C, helpInfo08A00D30, helpInfo08A00D84, null, helpInfo08A00D68)
        link(
            helpInfo08A00D68, helpInfo08A00D30, helpInfo08A00D84,
            helpInfo08A00D4C, helpInfo08A00E2C,
        )
        link(helpInfo08A00D84, helpInfo08A00D4C, null, null, helpInfo08A00E48)

        link(
            helpInfoSs1Item0, null, helpInfo08A00DBC,
            helpInfoSs1CharName, null, redirectItemFn,
        )
        link(
            helpInfo08A00DBC, helpInfoSs1Item0, helpInfo08A00DD8,
            helpInfoSs1CharName, null, redirectItemFn,
        )
        link(
            helpInfo08A00DD8, helpInfo08A00DBC, helpInfo08A00DF4,
            helpInfoSs1CharName, null, redirectItemFn,
        )
        link(
            helpInfo08A00DF4, helpInfo08A00DD8, helpInfo08A00E10,
            helpInfoSs1CharName, null, redirectItemFn,
        )
        link(
            helpInfo08A00E10, helpInfo08A00DF4, helpInfo08A00E2C,
            helpInfoSs1CharName, helpInfo08A00E64, redirectItemFn,
        )

        link(
            helpInfo08A00E2C, helpInfo08A00E10, helpInfo08A00E48,
            helpInfo08A00D68, helpInfo08A00E80,
        )
        link(helpInfo08A00E48, helpInfo08A00E2C, null, helpInfo08A00D84, helpInfo08A00E9C)
        link(helpInfo08A00E64, helpInfo08A00E10, helpInfo08A00E80, helpInfo08A00E2C, null)
        link(helpInfo08A00E80, helpInfo08A00E64, helpInfo08A00E9C, helpInfo08A00E2C, null)
        link(helpInfo08A00E9C, helpInfo08A00E80, null, helpInfo08A00E48, null)
    }

    private fun linkPage2() {
        link(helpInfo08A00EB8, null, helpInfo08A00ED4, null, helpInfo08A00FB4)
        link(helpInfo08A00ED4, helpInfo08A00EB8, helpInfo08A00EF0, null, helpInfo08A00FB4)
        link(helpInfo08A00EF0, helpInfo08A00ED4, helpInfo08A00F28, null, helpInfo08A00F0C)
        link(
            helpInfo08A00F0C, helpInfo08A00ED4, helpInfo08A00F28,
            helpInfo08A00EF0, helpInfo08A00FB4,
        )
        link(helpInfo08A00F28, helpInfo08A00EF0, null, null, helpInfo08A00FB4)

        link(helpInfoSs2Rank0, null, helpInfo08A00F60, helpInfo08A00EB8, helpInfo08A00F7C)
        link(
            helpInfo08A00F60, helpInfoSs2Rank0, helpInfo08A00FB4,
            helpInfo08A00EB8, helpInfo08A00F98,
        )
        link(helpInfo08A00F7C, null, helpInfo08A00F98, helpInfoSs2Rank0, null)
        link(helpInfo08A00F98, helpInfo08A00F7C, helpInfo08A00FB4, helpInfo08A00F60, null)
        link(
            helpInfo08A00FB4, helpInfo08A00F60, helpInfo08A00EB8,
            helpInfo08A00EB8, null, redirectSupportsFn,
        )
    }

    private fun link(
        node: HelpBoxInfo,
        up: HelpBoxInfo?,
        down: HelpBoxInfo?,
        left: HelpBoxInfo?,
        right: HelpBoxInfo?,
        redirect: ((HelpBoxMoveState) -> Unit)? = null,
    ) {
        node.adjUp = up
        node.adjDown = down
        node.adjLeft = left
        node.adjRight = right
        node.redirect = redirect
    }

    private companion object {
        const val OFF_DESC_TEXT_ID = 0x02
        const val MAGIC_RANK_OFFSET = 4

        const val UNIT_STATUS_NONE = 0
        const val UNIT_STATUS_POISON = 1
        const val UNIT_STATUS_SLEEP = 2
        const val UNIT_STATUS_SILENCED = 3
        const val UNIT_STATUS_BERSERK = 4
        const val UNIT_STATUS_ATTACK = 5
        const val UNIT_STATUS_DEFENSE = 6
        const val UNIT_STATUS_CRIT = 7
        const val UNIT_STATUS_AVOID = 8
        const val UNIT_STATUS_PETRIFY = 11
        const val UNIT_STATUS_13 = 13

        const val MSG_542 = 0x542
        const val MSG_543 = 0x543
        const val MSG_544 = 0x544
        const val MSG_546 = 0x546
        const val MSG_547 = 0x547
        const val MSG_548 = 0x548
        const val MSG_549 = 0x549
        const val MSG_54A = 0x54A
        const val MSG_54B = 0x54B
        const val MSG_54C = 0x54C
        const val MSG_54D = 0x54D
        const val MSG_54E = 0x54E
        const val MSG_54F = 0x54F
        const val MSG_550 = 0x550
        const val MSG_551 = 0x551
        const val MSG_552 = 0x552
        const val MSG_553 = 0x553
        const val MSG_554 = 0x554
        const val MSG_555 = 0x555
        const val MSG_556 = 0x556
        const val MSG_557 = 0x557
        const val MSG_558 = 0x558
        const val MSG_559 = 0x559
        const val MSG_55A = 0x55A
        const val MSG_55B = 0x55B
        const val MSG_55C = 0x55C
        const val MSG_55D = 0x55D
        const val MSG_55E = 0x55E
        const val MSG_55F = 0x55F
        const val MSG_560 = 0x560
        const val MSG_569 = 0x569
        const val MSG_6BE = 0x6BE
        const val MSG_6E8 = 0x6E8

        val RANK_MSG_LUT = intArrayOf(
            0x561, 0x562, 0x563, 0x564,
            0x565, 0x566, 0x567, 0x568,
        )
    }
}
