package fe8.game.statscreen

import fe8.game.RomView
import fe8.game.bm.ItemInfo
import fe8.game.bm.StructCodec
import fe8.game.bm.SupportReliance
import fe8.game.bm.UnitLoader
import fe8.game.bm.UnitTable
import fe8.game.ui.ItemIcon
import gbafe.render.BgHardware
import gbafe.text.MsgStrings
import gbafe.text.TextSystem

/**
 * Stat screen Page 2 (Weapon Levels & Supports) rendering (`src/statscreen.c`):
 * [displayWeaponExp], [displaySupportList], and [displayPage2].
 *
 * Allocates no per-frame heap memory; reuses [wexpProgress], [StatScreenState.tmScratchA],
 * [StatScreenState.tmScratchC], [StatScreenState.text], [statBarGfx], and caller-supplied icon
 * lookup tables.
 */
public class StatScreenPage2(
    private val state: StatScreenState,
    private val hardware: BgHardware,
    private val rom: RomView,
    private val units: UnitTable,
    private val items: ItemInfo,
    private val reliance: SupportReliance,
    private val text: TextSystem,
    private val messages: MsgStrings,
    private val statBarGfx: StatBarGfx = StatBarGfx(),
    private val drawnIconLookupTable: ByteArray =
        ByteArray(ItemIcon.MAX_ICON_COUNT * ItemIcon.ICON_ENTRY_SIZE),
    private val iconGfxIdLookupTable: ByteArray = ByteArray(ItemIcon.MAX_ICON_GFX_COUNT),
) {
    private val wexpProgress: IntArray = IntArray(2)

    /**
     * Draws weapon-type icon [wtype], weapon rank special character, and progress bar [num]
     * (`0..3`) at tilemap coordinate ([x], [y]) across `gUiTmScratchA`, `gUiTmScratchC`, and VRAM.
     *
     * Partially ported from src/statscreen.c: DisplayWeaponExp (verified: physical Sword E and
     * Lance/Axe/Bow -- bars on Eirika in IS-cap1; unverified: WPN_EXP_S green rank color and
     * non-zero progress bar fill).
     */
    public fun displayWeaponExp(num: Int, x: Int, y: Int, wtype: Int) {
        val offset = units.unitOffset(state.unit)
        val wexp = StructCodec.u8(units.bytes, offset + OFF_RANKS + wtype)

        ItemIcon.drawIcon(
            state.tmScratchA,
            tilemapIndex(x, y),
            WTYPE_ICON_BASE + wtype,
            ITEM_ICON_PAL,
            drawnIconLookupTable,
            iconGfxIdLookupTable,
            hardware,
            rom,
        )

        val color = if (wexp >= ItemInfo.WPN_EXP_S) {
            TextSystem.COLOR_SYSTEM_GREEN
        } else {
            TEXT_COLOR_SYSTEM_BLUE
        }

        text.putSpecialChar(
            state.tmScratchA,
            tilemapIndex(x + 4, y),
            color,
            items.getDisplayRankStringFromExp(wexp),
        )

        items.getWeaponExpProgressState(wexp, wexpProgress)

        val filled = (wexpProgress[0] * WEXP_BAR_WIDTH_PX) / (wexpProgress[1] - 1)

        statBarGfx.drawStatBarGfx(
            hardware = hardware,
            tile = STAT_BAR_BASE_TILE + num * WEXP_BAR_TILE_STRIDE,
            bufWidth = WEXP_BAR_BUF_WIDTH,
            tm = state.tmScratchC,
            at = tilemapIndex(x + 2, y + 1),
            tileBase = StatScreenState.BGPAL_6 shl 12,
            barWidth = WEXP_BAR_WIDTH_PX,
            progressLength = filled,
            cappedLength = 0,
        )
    }

    /**
     * Draws active supports (level > 0) for [StatScreenState.unit] into `gUiTmScratchA`:
     * affinity icon, partner name, and support rank special character.
     *
     * Partially ported from src/statscreen.c: DisplaySupportList (verified: empty active support
     * list loop on Eirika in IS-cap1; unverified: level > 0 icon/name/rank drawing and
     * MAX_SIMULTANEOUS_SUPPORT_COUNT green color).
     */
    public fun displaySupportList() {
        var yTile = 6
        var lineNum = 0
        val unitId = state.unit

        val textColor =
            if (reliance.getUnitTotalSupportLevel(unitId) ==
                SupportReliance.MAX_SIMULTANEOUS_SUPPORT_COUNT
            ) {
                TextSystem.COLOR_SYSTEM_GREEN
            } else {
                TextSystem.COLOR_SYSTEM_WHITE
            }

        val supportAmt = reliance.getUnitSupporterCount(unitId)
        for (supportId in 0 until supportAmt) {
            val level = reliance.getUnitSupportLevel(unitId, supportId)

            if (level != 0) {
                val pid = reliance.getUnitSupporterCharacter(unitId, supportId)

                ItemIcon.drawIcon(
                    state.tmScratchA,
                    tilemapIndex(4, yTile),
                    reliance.getCharacterAffinityIcon(pid),
                    ITEM_ICON_PAL,
                    drawnIconLookupTable,
                    iconGfxIdLookupTable,
                    hardware,
                    rom,
                )

                text.putDrawText(
                    state.text[StatScreenState.TEXT_SUPPORT0 + lineNum],
                    state.tmScratchA,
                    tilemapIndex(7, yTile),
                    textColor,
                    0,
                    messages.getStringFromIndex(rom.u16(UnitLoader.characterDataAt(pid))),
                )

                var rankColor = TEXT_COLOR_SYSTEM_BLUE
                if (level == SupportReliance.SUPPORT_LEVEL_A) {
                    rankColor = TextSystem.COLOR_SYSTEM_GREEN
                }
                if (textColor == TextSystem.COLOR_SYSTEM_GREEN) {
                    rankColor = TextSystem.COLOR_SYSTEM_GREEN
                }

                text.putSpecialChar(
                    state.tmScratchA,
                    tilemapIndex(13, yTile),
                    rankColor,
                    reliance.getSupportLevelUiChar(level),
                )

                yTile += 2
                lineNum++
            }
        }
    }

    /**
     * Draws Page 2 (Weapon Levels & Supports) into [StatScreenState.tmScratchA],
     * [StatScreenState.tmScratchC], and VRAM for [StatScreenState.unit].
     *
     * Partially ported from src/statscreen.c: DisplayPage2 (verified: physical weapon branch
     * Sword/Lance/Axe/Bow + DisplaySupportList on Eirika in IS-cap1; unverified: UnitHasMagicRank
     * Anima/Light/Dark/Staff branch).
     */
    public fun displayPage2() {
        if (units.unitHasMagicRank(state.unit)) {
            displayWeaponExp(0, 1, 1, ITYPE_ANIMA)
            displayWeaponExp(1, 1, 3, ITYPE_LIGHT)
            displayWeaponExp(2, 9, 1, ITYPE_DARK)
            displayWeaponExp(3, 9, 3, ITYPE_STAFF)
        } else {
            displayWeaponExp(0, 1, 1, ITYPE_SWORD)
            displayWeaponExp(1, 1, 3, ITYPE_LANCE)
            displayWeaponExp(2, 9, 1, ITYPE_AXE)
            displayWeaponExp(3, 9, 3, ITYPE_BOW)
        }

        displaySupportList()
    }

    /** Tilemap, icon, weapon-type, and stat-bar constants for Page 2 rendering. */
    public companion object {
        private const val TEXT_COLOR_SYSTEM_BLUE = StatScreenLeftPanel.TEXT_COLOR_SYSTEM_BLUE

        /** `OAM2_PAL(STATSCREEN_BGPAL_EXTICONS)` (`0x5000`). */
        public const val ITEM_ICON_PAL: Int = StatScreenState.BGPAL_EXTICONS shl 12

        private const val WTYPE_ICON_BASE = 0x70
        private const val STAT_BAR_BASE_TILE = 0x401
        private const val WEXP_BAR_TILE_STRIDE = 6
        private const val WEXP_BAR_BUF_WIDTH = 5
        private const val WEXP_BAR_WIDTH_PX = 0x22
        private const val OFF_RANKS = UnitLoader.OFF_RANKS

        private const val ITYPE_SWORD = 0
        private const val ITYPE_LANCE = 1
        private const val ITYPE_AXE = 2
        private const val ITYPE_BOW = 3
        private const val ITYPE_STAFF = 4
        private const val ITYPE_ANIMA = 5
        private const val ITYPE_LIGHT = 6
        private const val ITYPE_DARK = 7

        private fun tilemapIndex(x: Int, y: Int): Int = StatScreenLeftPanel.tilemapIndex(x, y)
    }
}
