package fe8.game.statscreen

import fe8.game.RomView
import fe8.game.bm.BmBattle
import fe8.game.bm.ItemInfo
import fe8.game.bm.ItemMenuLine
import fe8.game.bm.StructCodec
import fe8.game.bm.UnitLoader
import fe8.game.bm.UnitTable
import gbafe.render.BgTilemap
import gbafe.text.MsgStrings
import gbafe.text.TextSystem

/**
 * Stat screen Page 1 (Items & Battle Stats) rendering (`src/statscreen.c` and `src/bmitem.c`):
 * [isItemDanceRing], [isItemDisplayUsable], and [displayPage1].
 *
 * Allocates no per-frame heap memory; reuses [StatScreenState.tmScratchA],
 * [StatScreenState.tmScratchC], [StatScreenState.text], [genericBuffer], and [highlightTsaBuf].
 */
public class StatScreenPage1(
    private val state: StatScreenState,
    private val rom: RomView,
    private val units: UnitTable,
    private val unitLoader: UnitLoader,
    private val items: ItemInfo,
    private val battle: BmBattle,
    private val leftPanel: StatScreenLeftPanel,
    private val text: TextSystem,
    private val messages: MsgStrings,
    private val itemMenuLine: ItemMenuLine,
) {
    /** Reusable `gGenericBuffer` slice (0x400 bytes) for `Tsa_StatscreenEquipmentBG` decompression. */
    private val genericBuffer = ByteArray(GENERIC_BUFFER_SIZE)

    /** Reusable buffer holding uncompressed `Tsa_StatscreenEquipedWeaponHighlight` (34 bytes). */
    private val highlightTsaBuf = ByteArray(HIGHLIGHT_TSA_BUF_SIZE)

    /** Tracks whether [highlightTsaBuf] has already been populated from [rom]. */
    private var highlightTsaLoaded = false

    /**
     * Returns whether [item] is one of the special rings / shield handled by `IsItemDanceRing`
     * (`ITEM_HOPLON_SHIELD`, `ITEM_FILLAS_MIGHT`, `ITEM_NINISS_GRACE`, `ITEM_THORS_IRE`,
     * `ITEM_SETS_LITANY`).
     *
     * Partially ported from src/bmitem.c: IsItemDanceRing (verified: false return on Vulnerary in
     * IS-cap1; unverified: true return on ITEM_HOPLON_SHIELD, ITEM_FILLAS_MIGHT,
     * ITEM_NINISS_GRACE, ITEM_THORS_IRE, ITEM_SETS_LITANY)
     */
    public fun isItemDanceRing(item: Int): Boolean =
        when (items.getItemIndex(item)) {
            ITEM_HOPLON_SHIELD,
            ITEM_FILLAS_MIGHT,
            ITEM_NINISS_GRACE,
            ITEM_THORS_IRE,
            ITEM_SETS_LITANY,
            -> true

            else -> false
        }

    /**
     * Returns whether [item] should be drawn as usable (white rather than gray) for unit
     * [unitId] on the stat screen inventory list.
     *
     * Partially ported from src/bmitem.c: IsItemDisplayUsable (verified: IA_WEAPON usable and
     * use-effect Vulnerary usable in IS-cap1; unverified: IA_STAFF, sleep/berserk status, lockpick
     * non-thief, dance ring non-refresher)
     */
    public fun isItemDisplayUsable(unitId: Int, item: Int): Boolean {
        val offset = units.unitOffset(unitId)
        val attrs = items.getItemAttributes(item)
        if ((attrs and ItemInfo.IA_WEAPON) != 0) {
            return unitLoader.canUnitUseWeapon(offset, item)
        }
        if ((attrs and ItemInfo.IA_STAFF) != 0) {
            return unitLoader.canUnitUseStaff(offset, item)
        }
        if (items.getItemUseEffect(item) != 0) {
            val status = units.statusIndex(unitId)
            if (status == UnitLoader.UNIT_STATUS_SLEEP ||
                status == UnitLoader.UNIT_STATUS_BERSERK
            ) {
                return false
            }
            val cAttrs = units.cAttributes(unitId)
            if ((cAttrs and UnitTable.CA_THIEF) == 0 &&
                items.getItemIndex(item) == ITEM_LOCKPICK
            ) {
                return false
            }
            if ((cAttrs and CA_REFRESHER) == 0 && isItemDanceRing(item)) {
                return false
            }
        }
        return true
    }

    /**
     * Draws Page 1 (Items & Battle Stats) of the stat screen into [StatScreenState.tmScratchA],
     * [StatScreenState.tmScratchC], and VRAM for [StatScreenState.unit].
     *
     * Partially ported from src/statscreen.c: DisplayPage1 (verified: equipment BG TSA, item list,
     * equipped slot 0 and slot 1 highlight + TEXT_SPECIAL_35, battle stats Atk/Hit/Crit/Avoid/Range,
     * equipment label tiles across Eirika, Seth, and Soldier 1 in IS-cap1; unverified:
     * UNIT_IS_GORGON_EGG, US_DROP_ITEM green last item, unusable gray item, and slot < 0
     * unequipped weapon)
     */
    public fun displayPage1() {
        rom.decompressInto(TSA_STATSCREEN_EQUIPMENT_BG, genericBuffer, 0)
        BgTilemap.applyTsa(
            state.tmScratchC,
            tilemapIndex(1, 11),
            genericBuffer,
            0,
            EQUIPMENT_TILE_BASE,
        )

        leftPanel.displayTexts(PAGE1_TEXT_INFO)

        val unitId = state.unit
        val bytes = units.bytes
        val offset = units.unitOffset(unitId)
        val isEgg = unitLoader.isGorgonEgg(offset)

        if (!isEgg) {
            val dropLast = (StructCodec.u32(bytes, offset + UnitLoader.OFF_STATE) and
                UnitLoader.US_DROP_ITEM) != 0
            val lastItemSlot = if (dropLast) unitLoader.getUnitItemCount(offset) - 1 else -1

            for (i in 0 until UnitLoader.UNIT_ITEM_COUNT) {
                val item = StructCodec.u16(bytes, offset + UnitLoader.OFF_ITEMS + 2 * i)
                if (item == 0) break

                val color = if (dropLast && i == lastItemSlot) {
                    TextSystem.COLOR_SYSTEM_GREEN
                } else if (isItemDisplayUsable(unitId, item)) {
                    TextSystem.COLOR_SYSTEM_WHITE
                } else {
                    COLOR_SYSTEM_GRAY
                }

                itemMenuLine.drawItemStatScreenLine(
                    state.text[StatScreenState.TEXT_ITEM0 + i],
                    item,
                    color,
                    state.tmScratchA,
                    tilemapIndex(1, 1 + i * 2),
                )
            }
        }

        val equippedSlot = battle.getUnitEquippedWeaponSlot(bytes, offset)
        var equippedItem = 0
        val classNumber = rom.u8(StructCodec.u32(bytes, offset + UnitLoader.OFF_CLASS) + 4)

        if (classNumber != UnitLoader.CLASS_GORGONEGG &&
            classNumber != UnitLoader.CLASS_GORGONEGG2 &&
            equippedSlot >= 0
        ) {
            text.putSpecialChar(
                state.tmScratchA,
                tilemapIndex(16, 1 + equippedSlot * 2),
                TextSystem.COLOR_SYSTEM_WHITE,
                TEXT_SPECIAL_35,
            )

            loadHighlightTsa()
            BgTilemap.applyTsa(
                state.tmScratchC,
                tilemapIndex(1, 2 + equippedSlot * 2),
                highlightTsaBuf,
                0,
                EQUIPMENT_TILE_BASE,
            )

            equippedItem = StructCodec.u16(bytes, offset + UnitLoader.OFF_ITEMS + 2 * equippedSlot)
        }

        text.putNumberOrBlank(
            state.tmScratchA,
            tilemapIndex(8, 13),
            TEXT_COLOR_SYSTEM_BLUE,
            if (isEgg) UNSET_STAT_NUMBER else battle.actor.battleAttack,
        )
        text.putNumberOrBlank(
            state.tmScratchA,
            tilemapIndex(8, 15),
            TEXT_COLOR_SYSTEM_BLUE,
            if (isEgg) UNSET_STAT_NUMBER else battle.actor.battleHitRate,
        )
        text.putNumberOrBlank(
            state.tmScratchA,
            tilemapIndex(15, 13),
            TEXT_COLOR_SYSTEM_BLUE,
            if (isEgg) UNSET_STAT_NUMBER else battle.actor.battleCritRate,
        )
        text.putNumberOrBlank(
            state.tmScratchA,
            tilemapIndex(15, 15),
            TEXT_COLOR_SYSTEM_BLUE,
            battle.actor.battleAvoidRate,
        )
        if (isEgg) {
            equippedItem = 0
        }

        val rangeStr = items.getItemDisplayRangeString(equippedItem, messages)
        text.textInsertDrawString(
            state.text[StatScreenState.TEXT_BSRANGE],
            RANGE_RIGHT_EDGE - text.getStringTextLen(rangeStr),
            TEXT_COLOR_SYSTEM_BLUE,
            rangeStr,
        )

        val palBase = StatScreenState.BGPAL_EQUIPMENT_LABEL shl 12
        for (k in 0 until EQUIPMENT_LABEL_TILE_COUNT) {
            state.tmScratchA[tilemapIndex(1 + k, 11)] = ((0x60 + k) or palBase).toShort()
            state.tmScratchA[tilemapIndex(1 + k, 12)] = ((0x68 + k) or palBase).toShort()
        }
    }

    private fun loadHighlightTsa() {
        if (highlightTsaLoaded) return
        for (k in 0 until HIGHLIGHT_TSA_SIZE) {
            highlightTsaBuf[k] = rom.u8(TSA_STATSCREEN_EQUIPED_WEAPON_HIGHLIGHT + k).toByte()
        }
        highlightTsaLoaded = true
    }

    /** Constants and static label table for Page 1 rendering. */
    public companion object {
        private const val TEXT_COLOR_SYSTEM_BLUE = StatScreenLeftPanel.TEXT_COLOR_SYSTEM_BLUE
        private const val TEXT_COLOR_SYSTEM_GOLD = StatScreenLeftPanel.TEXT_COLOR_SYSTEM_GOLD
        private const val COLOR_SYSTEM_GRAY = 1

        private const val MSG_4F3 = 0x04F3
        private const val MSG_4F4 = 0x04F4
        private const val MSG_4F5 = 0x04F5
        private const val MSG_500 = 0x0500
        private const val MSG_501 = 0x0501

        /** `sPage1TextInfo` (`src/statscreen.c`): label descriptors for Page 1. */
        public val PAGE1_TEXT_INFO: Array<SSTextDispInfo> = arrayOf(
            SSTextDispInfo(StatScreenState.TEXT_BSATKLABEL, tilemapIndex(2, 13), TEXT_COLOR_SYSTEM_GOLD, 6, MSG_4F3),
            SSTextDispInfo(StatScreenState.TEXT_BSHITLABEL, tilemapIndex(2, 15), TEXT_COLOR_SYSTEM_GOLD, 6, MSG_4F4),
            SSTextDispInfo(StatScreenState.TEXT_BSRANGE, tilemapIndex(9, 11), TEXT_COLOR_SYSTEM_GOLD, 6, MSG_500),
            SSTextDispInfo(StatScreenState.TEXT_BSCRTLABEL, tilemapIndex(9, 13), TEXT_COLOR_SYSTEM_GOLD, 6, MSG_501),
            SSTextDispInfo(StatScreenState.TEXT_BSAVOLABEL, tilemapIndex(9, 15), TEXT_COLOR_SYSTEM_GOLD, 6, MSG_4F5),
        )

        /** `Tsa_StatscreenEquipmentBG` (`data/data_A01CC4.s`, LZ77-compressed 16x6 TSA). */
        public const val TSA_STATSCREEN_EQUIPMENT_BG: Int = 0x08A02204

        /** `Tsa_StatscreenEquipedWeaponHighlight` (`data/data_A01CC4.s`, raw 16x1 TSA, 34 bytes). */
        public const val TSA_STATSCREEN_EQUIPED_WEAPON_HIGHLIGHT: Int = 0x08A02250

        /** `TEXT_SPECIAL_35` (`include/fontgrp.h`): the equipped weapon 'E' glyph. */
        public const val TEXT_SPECIAL_35: Int = 0x35

        private const val GENERIC_BUFFER_SIZE = 0x400
        private const val HIGHLIGHT_TSA_BUF_SIZE = 0x40
        private const val HIGHLIGHT_TSA_SIZE = 34

        private const val EQUIPMENT_TILE_BASE =
            0x40 or (StatScreenState.BGPAL_EQUIPMENT_FRAME_AND_HIGHLIGHT shl 12)
        private const val EQUIPMENT_LABEL_TILE_COUNT = 8
        private const val RANGE_RIGHT_EDGE = 55
        private const val UNSET_STAT_NUMBER = 0xFF

        private const val ITEM_LOCKPICK = UnitTable.ITEM_LOCKPICK
        private const val ITEM_HOPLON_SHIELD = 0x7C
        private const val ITEM_FILLAS_MIGHT = 0x7D
        private const val ITEM_NINISS_GRACE = 0x7E
        private const val ITEM_THORS_IRE = 0x7F
        private const val ITEM_SETS_LITANY = 0x80

        private const val CA_DANCE = 1 shl 4
        private const val CA_PLAY = 1 shl 5
        private const val CA_REFRESHER = CA_DANCE or CA_PLAY

        private fun tilemapIndex(x: Int, y: Int): Int = StatScreenLeftPanel.tilemapIndex(x, y)
    }
}
