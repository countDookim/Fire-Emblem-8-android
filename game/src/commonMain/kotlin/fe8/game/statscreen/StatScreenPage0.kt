package fe8.game.statscreen

import fe8.game.RomView
import fe8.game.bm.BmBattle
import fe8.game.bm.StructCodec
import fe8.game.bm.SupportReliance
import fe8.game.bm.UnitLoader
import fe8.game.bm.UnitTable
import fe8.game.ui.ItemIcon
import gbafe.render.BgHardware
import gbafe.text.MsgStrings
import gbafe.text.TextSystem

/**
 * Stat screen Page 0 (Personal Data) rendering (`src/statscreen.c` and `src/bmunit.c`):
 * [getUnitAidIconId], [getUnitRescueName], [getUnitStatusName], [drawStatWithBar], and
 * [displayPage0].
 *
 * Allocates no per-frame heap memory; reuses [StatScreenState.tmScratchA],
 * [StatScreenState.tmScratchC], [StatScreenState.text], [statBarGfx], and caller-supplied icon
 * lookup tables.
 */
public class StatScreenPage0(
    private val state: StatScreenState,
    private val hardware: BgHardware,
    private val rom: RomView,
    private val units: UnitTable,
    private val battle: BmBattle,
    private val reliance: SupportReliance,
    private val leftPanel: StatScreenLeftPanel,
    private val text: TextSystem,
    private val messages: MsgStrings,
    private val statBarGfx: StatBarGfx = StatBarGfx(),
    private val drawnIconLookupTable: ByteArray =
        ByteArray(ItemIcon.MAX_ICON_COUNT * ItemIcon.ICON_ENTRY_SIZE),
    private val iconGfxIdLookupTable: ByteArray = ByteArray(ItemIcon.MAX_ICON_GFX_COUNT),
) {
    /**
     * Returns the mount aid icon index for class/character [attributes], or `-1` if unmounted.
     *
     * Partially ported from src/bmunit.c: GetUnitAidIconId (verified: CA_MOUNTED -> 0x81 on Seth
     * and -1 on Eirika/Soldier 1; unverified: CA_PEGASUS -> 0x82 and CA_WYVERN -> 0x83)
     */
    public fun getUnitAidIconId(attributes: Int): Int {
        if ((attributes and CA_MOUNTED) != 0) return ICON_MOUNTED
        if ((attributes and CA_PEGASUS) != 0) return ICON_PEGASUS
        if ((attributes and CA_WYVERN) != 0) return ICON_WYVERN
        return -1
    }

    /**
     * Returns the name string of the unit rescued by unit [unitId], or `MSG_536` when rescuing no
     * unit.
     *
     * Partially ported from src/bmunit.c: GetUnitRescueName (verified: rescue == 0 -> MSG_536;
     * unverified: rescue != 0 rescued unit name)
     */
    public fun getUnitRescueName(unitId: Int): ByteArray {
        val rescueId = units.rescue(unitId)
        if (rescueId == 0) return messages.getStringFromIndex(STATUS_NAME_TEXT_IDS[UNIT_STATUS_NONE])
        val rescueOffset = units.unitOffset(rescueId)
        val charPtr = StructCodec.u32(units.bytes, rescueOffset + UnitLoader.OFF_CHARACTER)
        return messages.getStringFromIndex(rom.u16(charPtr))
    }

    /**
     * Returns the status name string from `sStatusNameTextIdLookup` for unit [unitId]'s current
     * `statusIndex`.
     *
     * Partially ported from src/bmunit.c: GetUnitStatusName (verified: UNIT_STATUS_NONE ->
     * MSG_536; unverified: non-normal status indices)
     */
    public fun getUnitStatusName(unitId: Int): ByteArray {
        val statusIndex = units.statusIndex(unitId)
        return messages.getStringFromIndex(STATUS_NAME_TEXT_IDS[statusIndex])
    }

    /**
     * Draws stat number [base], optional green `+` bonus (`total - base`), and stat bar [num]
     * (`0..7`) at tilemap coordinate ([x], [y]) across `gUiTmScratchA` and `gUiTmScratchC`.
     *
     * Partially ported from src/statscreen.c: DrawStatWithBar (verified: non-capped/non-bonus
     * stats across Eirika, Seth, Soldier 1 in IS-cap1; unverified: base == max green color,
     * diff != 0 bonus, total > 30 clamp)
     */
    public fun drawStatWithBar(
        num: Int,
        x: Int,
        y: Int,
        base: Int,
        total: Int,
        max: Int,
    ) {
        var clampedTotal = total
        var diff = clampedTotal - base

        text.putNumberOrBlank(
            state.tmScratchA,
            tilemapIndex(x, y),
            if (base == max) TextSystem.COLOR_SYSTEM_GREEN else TEXT_COLOR_SYSTEM_BLUE,
            base,
        )

        text.putNumberBonus(diff, state.tmScratchA, tilemapIndex(x + 1, y))

        if (clampedTotal > MAX_BAR_STAT) {
            clampedTotal = MAX_BAR_STAT
            diff = clampedTotal - base
        }

        statBarGfx.drawStatBarGfx(
            hardware = hardware,
            tile = STAT_BAR_BASE_TILE + num * STAT_BAR_BUF_WIDTH,
            bufWidth = STAT_BAR_BUF_WIDTH,
            tm = state.tmScratchC,
            at = tilemapIndex(x - 2, y + 1),
            tileBase = StatScreenState.BGPAL_6 shl 12,
            barWidth = max * STAT_BAR_PIXEL_SCALE / MAX_BAR_STAT,
            progressLength = base * STAT_BAR_PIXEL_SCALE / MAX_BAR_STAT,
            cappedLength = diff * STAT_BAR_PIXEL_SCALE / MAX_BAR_STAT,
        )
    }

    /**
     * Draws Page 0 (Personal Data) of the stat screen into [StatScreenState.tmScratchA],
     * [StatScreenState.tmScratchC], and VRAM for [StatScreenState.unit].
     *
     * Partially ported from src/statscreen.c: DisplayPage0 (verified: physical Str label, 8 stat
     * bars, Aid number/icon, empty Rescue/Status, Affinity icon, DisplayBwl across Eirika, Seth,
     * Soldier 1 in IS-cap1; unverified: UnitHasMagicRank Mag label, US_RESCUING skl/spd halving,
     * non-normal status and UNIT_STATUS_RECOVER branches)
     */
    public fun displayPage0() {
        leftPanel.displayTexts(PAGE0_TEXT_INFO)

        val unitId = state.unit
        val bytes = units.bytes
        val offset = units.unitOffset(unitId)
        val classPtr = StructCodec.u32(bytes, offset + UnitTable.OFF_CLASS)
        val unitState = StructCodec.u32(bytes, offset + UnitLoader.OFF_STATE)
        val isRescuing = (unitState and UnitTable.US_RESCUING) != 0
        val tmA = state.tmScratchA

        // Str / Mag label
        val powLabelMsg = if (units.unitHasMagicRank(unitId)) MSG_4FF else MSG_4FE
        text.putDrawText(
            state.text[StatScreenState.TEXT_POWLABEL],
            tmA,
            tilemapIndex(1, 1),
            TEXT_COLOR_SYSTEM_GOLD,
            0,
            messages.getStringFromIndex(powLabelMsg),
        )

        // Str / Mag
        drawStatWithBar(
            num = 0,
            x = 5,
            y = 1,
            base = StructCodec.s8(bytes, offset + OFF_POW),
            total = battle.getUnitPower(bytes, offset),
            max = rom.u8(classPtr + CLASS_OFF_MAX_POW).toByte().toInt(),
        )

        // Skl
        val rawSkl = StructCodec.s8(bytes, offset + OFF_SKL)
        val maxSkl = rom.u8(classPtr + CLASS_OFF_MAX_SKL).toByte().toInt()
        drawStatWithBar(
            num = 1,
            x = 5,
            y = 3,
            base = if (isRescuing) rawSkl / 2 else rawSkl,
            total = battle.getUnitSkill(bytes, offset),
            max = if (isRescuing) maxSkl / 2 else maxSkl,
        )

        // Spd
        val rawSpd = StructCodec.s8(bytes, offset + OFF_SPD)
        val maxSpd = rom.u8(classPtr + CLASS_OFF_MAX_SPD).toByte().toInt()
        drawStatWithBar(
            num = 2,
            x = 5,
            y = 5,
            base = if (isRescuing) rawSpd / 2 else rawSpd,
            total = battle.getUnitSpeed(bytes, offset),
            max = if (isRescuing) maxSpd / 2 else maxSpd,
        )

        // Lck
        drawStatWithBar(
            num = 3,
            x = 5,
            y = 7,
            base = StructCodec.s8(bytes, offset + OFF_LCK),
            total = battle.getUnitLuck(bytes, offset),
            max = UNIT_LCK_MAX,
        )

        // Def
        drawStatWithBar(
            num = 4,
            x = 5,
            y = 9,
            base = StructCodec.s8(bytes, offset + OFF_DEF),
            total = battle.getUnitDefense(bytes, offset),
            max = rom.u8(classPtr + CLASS_OFF_MAX_DEF).toByte().toInt(),
        )

        // Res
        drawStatWithBar(
            num = 5,
            x = 5,
            y = 11,
            base = StructCodec.s8(bytes, offset + OFF_RES),
            total = battle.getUnitResistance(bytes, offset),
            max = rom.u8(classPtr + CLASS_OFF_MAX_RES).toByte().toInt(),
        )

        // Mov
        drawStatWithBar(
            num = 6,
            x = 13,
            y = 1,
            base = battle.unitMovBase(bytes, offset),
            total = battle.unitMov(bytes, offset),
            max = UNIT_MOV_MAX,
        )

        // Con
        drawStatWithBar(
            num = 7,
            x = 13,
            y = 3,
            base = battle.unitConBase(bytes, offset),
            total = battle.unitCon(bytes, offset),
            max = rom.u8(classPtr + CLASS_OFF_MAX_CON).toByte().toInt(),
        )

        // Aid value and mount icon
        text.putNumberOrBlank(
            tmA,
            tilemapIndex(13, 5),
            TEXT_COLOR_SYSTEM_BLUE,
            units.getUnitAid(unitId),
        )
        ItemIcon.drawIcon(
            tmA,
            tilemapIndex(14, 5),
            getUnitAidIconId(units.cAttributes(unitId)),
            ITEM_ICON_PAL,
            drawnIconLookupTable,
            iconGfxIdLookupTable,
            hardware,
            rom,
        )

        // Rescue name
        text.textInsertDrawString(
            state.text[StatScreenState.TEXT_RESCUENAME],
            24,
            TEXT_COLOR_SYSTEM_BLUE,
            getUnitRescueName(unitId),
        )

        // Status name and remaining turns
        val statusIndex = units.statusIndex(unitId)
        val statusDuration = StructCodec.u8(bytes, offset + UnitTable.OFF_STATUS) ushr 4
        if (statusIndex != UNIT_STATUS_RECOVER) {
            val statusX = if (statusIndex == UNIT_STATUS_NONE) 24 else 22
            text.textInsertDrawString(
                state.text[StatScreenState.TEXT_STATUS],
                statusX,
                TEXT_COLOR_SYSTEM_BLUE,
                getUnitStatusName(unitId),
            )
            if (statusIndex != UNIT_STATUS_NONE) {
                text.putNumberSmall(tmA, tilemapIndex(16, 11), 0, statusDuration)
            }
        } else {
            text.textInsertDrawString(
                state.text[StatScreenState.TEXT_STATUS],
                22,
                TEXT_COLOR_SYSTEM_BLUE,
                messages.getStringFromIndex(STATUS_NAME_TEXT_IDS[UNIT_STATUS_NONE]),
            )
        }

        // Affinity icon
        ItemIcon.drawIcon(
            tmA,
            tilemapIndex(12, 9),
            reliance.getUnitAffinityIcon(unitId),
            ITEM_ICON_PAL,
            drawnIconLookupTable,
            iconGfxIdLookupTable,
            hardware,
            rom,
        )

        leftPanel.displayBwl()
    }

    /** Constants and static label table for Page 0 rendering. */
    public companion object {
        private const val TEXT_COLOR_SYSTEM_BLUE = StatScreenLeftPanel.TEXT_COLOR_SYSTEM_BLUE
        private const val TEXT_COLOR_SYSTEM_GOLD = StatScreenLeftPanel.TEXT_COLOR_SYSTEM_GOLD

        /** `OAM2_PAL(STATSCREEN_BGPAL_EXTICONS)` (`0x5000`). */
        public const val ITEM_ICON_PAL: Int = StatScreenState.BGPAL_EXTICONS shl 12

        private const val MSG_4EC = 0x04EC
        private const val MSG_4ED = 0x04ED
        private const val MSG_4EE = 0x04EE
        private const val MSG_4EF = 0x04EF
        private const val MSG_4F0 = 0x04F0
        private const val MSG_4F1 = 0x04F1
        private const val MSG_4F6 = 0x04F6
        private const val MSG_4F7 = 0x04F7
        private const val MSG_4F8 = 0x04F8
        private const val MSG_4F9 = 0x04F9
        private const val MSG_4FA = 0x04FA
        private const val MSG_4FE = 0x04FE
        private const val MSG_4FF = 0x04FF

        /** `sPage0TextInfo` (`src/statscreen.c`): label descriptors for Page 0. */
        public val PAGE0_TEXT_INFO: Array<SSTextDispInfo> = arrayOf(
            SSTextDispInfo(StatScreenState.TEXT_SKLLABEL, tilemapIndex(1, 3), TEXT_COLOR_SYSTEM_GOLD, 0, MSG_4EC),
            SSTextDispInfo(StatScreenState.TEXT_SPDLABEL, tilemapIndex(1, 5), TEXT_COLOR_SYSTEM_GOLD, 0, MSG_4ED),
            SSTextDispInfo(StatScreenState.TEXT_LCKLABEL, tilemapIndex(1, 7), TEXT_COLOR_SYSTEM_GOLD, 0, MSG_4EE),
            SSTextDispInfo(StatScreenState.TEXT_DEFLABEL, tilemapIndex(1, 9), TEXT_COLOR_SYSTEM_GOLD, 0, MSG_4EF),
            SSTextDispInfo(StatScreenState.TEXT_RESLABEL, tilemapIndex(1, 11), TEXT_COLOR_SYSTEM_GOLD, 0, MSG_4F0),
            SSTextDispInfo(StatScreenState.TEXT_MOVLABEL, tilemapIndex(9, 1), TEXT_COLOR_SYSTEM_GOLD, 0, MSG_4F6),
            SSTextDispInfo(StatScreenState.TEXT_CONLABEL, tilemapIndex(9, 3), TEXT_COLOR_SYSTEM_GOLD, 0, MSG_4F7),
            SSTextDispInfo(StatScreenState.TEXT_AIDLABEL, tilemapIndex(9, 5), TEXT_COLOR_SYSTEM_GOLD, 0, MSG_4F8),
            SSTextDispInfo(StatScreenState.TEXT_RESCUENAME, tilemapIndex(9, 7), TEXT_COLOR_SYSTEM_GOLD, 0, MSG_4F9),
            SSTextDispInfo(StatScreenState.TEXT_AFFINLABEL, tilemapIndex(9, 9), TEXT_COLOR_SYSTEM_GOLD, 0, MSG_4F1),
            SSTextDispInfo(StatScreenState.TEXT_STATUS, tilemapIndex(9, 11), TEXT_COLOR_SYSTEM_GOLD, 0, MSG_4FA),
        )

        /** `sStatusNameTextIdLookup` (`src/bmunit.c`). */
        private val STATUS_NAME_TEXT_IDS = intArrayOf(
            0x0536, // UNIT_STATUS_NONE
            0x0514, // UNIT_STATUS_POISON
            0x0515, // UNIT_STATUS_SLEEP
            0x0516, // UNIT_STATUS_SILENCED
            0x0517, // UNIT_STATUS_BERSERK
            0x051B, // UNIT_STATUS_ATTACK
            0x051C, // UNIT_STATUS_DEFENSE
            0x051D, // UNIT_STATUS_CRIT
            0x051E, // UNIT_STATUS_AVOID
            0x0518, // UNIT_STATUS_SICK
            0x0519, // UNIT_STATUS_RECOVER
            0x051A, // UNIT_STATUS_PETRIFY
            0x0000, // UNIT_STATUS_12
            0x051A, // UNIT_STATUS_13
        )

        private const val UNIT_STATUS_NONE = 0
        private const val UNIT_STATUS_RECOVER = 10

        private const val CA_MOUNTED = 1 shl 10
        private const val CA_WYVERN = 1 shl 11
        private const val CA_PEGASUS = 1 shl 12

        private const val ICON_MOUNTED = 0x81
        private const val ICON_PEGASUS = 0x82
        private const val ICON_WYVERN = 0x83

        private const val OFF_POW = 0x14
        private const val OFF_SKL = 0x15
        private const val OFF_SPD = 0x16
        private const val OFF_DEF = 0x17
        private const val OFF_RES = 0x18
        private const val OFF_LCK = 0x19

        private const val CLASS_OFF_MAX_POW = 0x14
        private const val CLASS_OFF_MAX_SKL = 0x15
        private const val CLASS_OFF_MAX_SPD = 0x16
        private const val CLASS_OFF_MAX_DEF = 0x17
        private const val CLASS_OFF_MAX_RES = 0x18
        private const val CLASS_OFF_MAX_CON = 0x19

        private const val UNIT_LCK_MAX = 30
        private const val UNIT_MOV_MAX = 15

        private const val STAT_BAR_BASE_TILE = 0x401
        private const val STAT_BAR_BUF_WIDTH = 6
        private const val STAT_BAR_PIXEL_SCALE = 41
        private const val MAX_BAR_STAT = 30

        private fun tilemapIndex(x: Int, y: Int): Int = StatScreenLeftPanel.tilemapIndex(x, y)
    }
}
