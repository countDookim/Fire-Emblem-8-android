package fe8.game.bm

import fe8.game.RomView
import fe8.game.ui.ItemIcon
import gbafe.render.BgHardware
import gbafe.text.MsgStrings
import gbafe.text.Text
import gbafe.text.TextSystem

/**
 * The item row of the item menus (`DrawItemMenuLine`, src/bmitem.c): icon, name and uses, as in
 * the weapon list of the unit action menu ([UnitActionMenu.weaponSelectMenuDraw]). The sibling
 * rows `DrawItemMenuLineLong` (uses / max uses) and `DrawItemMenuLineNoColor` are not ported.
 *
 * [drawnIconLookupTable] and [iconGfxIdLookupTable] are the RAM tables the icon drawing keeps
 * (`DrawnIconLookupTable`, `IconGFXIDLookupTable`, see [ItemIcon]); [hardware] and [rom] receive
 * the icon tiles it loads.
 */
public class ItemMenuLine(
    private val text: TextSystem,
    private val items: ItemInfo,
    private val messages: MsgStrings,
    private val hardware: BgHardware,
    private val rom: RomView,
    private val drawnIconLookupTable: ByteArray,
    private val iconGfxIdLookupTable: ByteArray,
) {
    /**
     * Ported from src/bmitem.c: DrawItemMenuLine
     *
     * Draws the name of [item] into [row] (`TEXT_COLOR_SYSTEM_WHITE`, or `TEXT_COLOR_SYSTEM_GRAY`
     * when it is not [isUsable]) and puts it at tile [at] + 2 of the tilemap [tm], the uses
     * (`TEXT_COLOR_SYSTEM_BLUE`, or gray; two dashes for an item with unlimited uses) ending at
     * [at] + 11, and the 2x2 icon at [at]. The gray rows are (not verified: the captured weapon
     * list has only usable rows).
     */
    public fun drawItemMenuLine(row: Text, item: Int, isUsable: Boolean, tm: ShortArray, at: Int) {
        text.setParams(row, 0, if (isUsable) COLOR_WHITE else COLOR_GRAY)
        text.drawString(row, items.getItemName(item, messages))

        text.putText(row, tm, at + 2)

        text.putNumberOrBlank(
            tm, at + 11, if (isUsable) COLOR_BLUE else COLOR_GRAY, items.getItemUses(item),
        )

        ItemIcon.drawIcon(
            tm, at, items.getItemIconId(item), ICON_PALETTE_BASE, drawnIconLookupTable,
            iconGfxIdLookupTable, hardware, rom,
        )
    }

    /**
     * Partially ported from src/bmitem.c: DrawItemStatScreenLine (verified: TEXT_COLOR_SYSTEM_WHITE
     * items across Eirika, Seth, and Soldier 1 in IS-cap1; unverified: TEXT_COLOR_SYSTEM_GRAY and
     * TEXT_COLOR_SYSTEM_GREEN colors).
     */
    public fun drawItemStatScreenLine(row: Text, item: Int, nameColor: Int, tm: ShortArray, at: Int) {
        text.clearText(row)
        text.setColor(row, nameColor)
        text.drawString(row, items.getItemName(item, messages))

        val slashColor = if (nameColor == COLOR_GRAY) COLOR_GRAY else COLOR_WHITE
        text.putSpecialChar(tm, at + 12, slashColor, SPECIAL_SLASH)

        val numColor = if (nameColor != COLOR_GRAY) COLOR_BLUE else COLOR_GRAY
        text.putNumberOrBlank(tm, at + 11, numColor, items.getItemUses(item))
        text.putNumberOrBlank(tm, at + 14, numColor, items.getItemMaxUses(item))

        text.putText(row, tm, at + 2)

        ItemIcon.drawIcon(
            tm, at, items.getItemIconId(item), ICON_PALETTE_BASE, drawnIconLookupTable,
            iconGfxIdLookupTable, hardware, rom,
        )
    }

    private companion object {
        /** `TEXT_COLOR_SYSTEM_WHITE` (`TEXT_COLOR_0123`). */
        const val COLOR_WHITE = 0

        /** `TEXT_COLOR_SYSTEM_GRAY` (`TEXT_COLOR_0456`). */
        const val COLOR_GRAY = 1

        /** `TEXT_COLOR_SYSTEM_BLUE` (`TEXT_COLOR_0789`). */
        const val COLOR_BLUE = 2

        /** `TEXT_SPECIAL_SLASH` (`include/fontgrp.h`). */
        const val SPECIAL_SLASH = 0x16

        /** The `DrawIcon` palette argument of the decomp: bank 4 (`BGPAL_ICONS`) in bits 12-15. */
        const val ICON_PALETTE_BASE = 0x4000
    }
}
