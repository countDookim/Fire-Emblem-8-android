package fe8.game.ui

import fe8.game.bm.ItemInfo
import gbafe.text.MsgStrings
import gbafe.text.Text
import gbafe.text.TextSystem

/**
 * Weapon and staff extended header drawing for [HelpBox] (`src/helpbox.c`): draws the two-row
 * weapon label/stat header (`DrawHelpBoxWeaponLabels`, `DrawHelpBoxWeaponStats`) or one-row
 * staff header (`DrawHelpBoxStaffLabels`) into `gHelpBoxSt.text[0..1]` (`texts`).
 *
 * Attach to a [HelpBox] instance via [wireExtInfo], which preserves any existing
 * `HB_EXTINFO_SAVEINFO` hook handlers.
 *
 * @param items item data reader for type, rank, range, and combat stats
 * @param messages message table for header labels and display strings
 * @param text text system managing the active help-box sprite font and strips
 */
public class HelpBoxExtInfo(
    private val items: ItemInfo,
    private val messages: MsgStrings,
    private val text: TextSystem,
) {
    /**
     * Ported from src/helpbox.c: DrawHelpBoxWeaponLabels
     *
     * Draws the weapon type name (`MSG_505`..`MSG_50F`), `MSG_500`, and `MSG_502` on `texts[0]`,
     * and `MSG_503`, `MSG_4F4`, and `MSG_501` on `texts[1]` in color [TEXT_COLOR_LABEL], returning
     * `2` (number of pretext header lines).
     */
    public fun drawHelpBoxWeaponLabels(texts: List<Text>, item: Int): Int {
        text.textInsertDrawString(
            texts[0], LABEL_COL0_X, TEXT_COLOR_LABEL,
            items.getWeaponTypeDisplayString(items.getItemType(item), messages),
        )
        text.textInsertDrawString(
            texts[0], LABEL_COL1_X, TEXT_COLOR_LABEL, messages.getStringFromIndex(MSG_LABEL_RNG),
        )
        text.textInsertDrawString(
            texts[0], LABEL_COL2_X, TEXT_COLOR_LABEL, messages.getStringFromIndex(MSG_LABEL_WT),
        )

        text.textInsertDrawString(
            texts[1], LABEL_COL0_X, TEXT_COLOR_LABEL, messages.getStringFromIndex(MSG_LABEL_MT),
        )
        text.textInsertDrawString(
            texts[1], LABEL_COL1_X, TEXT_COLOR_LABEL, messages.getStringFromIndex(MSG_LABEL_HIT),
        )
        text.textInsertDrawString(
            texts[1], LABEL_COL2_X, TEXT_COLOR_LABEL, messages.getStringFromIndex(MSG_LABEL_CRIT),
        )

        return WEAPON_PRETEXT_LINES
    }

    /**
     * Ported from src/helpbox.c: DrawHelpBoxWeaponStats
     *
     * Draws [item]'s rank string (`MSG_52C`..`MSG_533`), range string (`MSG_522`..`MSG_52B`), and
     * weight on `texts[0]`, and might, hit, and crit on `texts[1]` in color [TEXT_COLOR_STAT].
     * (The `255`/`-1` blank-stat branch of `Text_InsertDrawNumberOrBlank` is not exercised by the
     * captured weapons.)
     */
    public fun drawHelpBoxWeaponStats(texts: List<Text>, item: Int) {
        text.textInsertDrawString(
            texts[0], WEAPON_RANK_X, TEXT_COLOR_STAT,
            items.getItemDisplayRankString(item, messages),
        )
        text.textInsertDrawString(
            texts[0], WEAPON_RNG_X, TEXT_COLOR_STAT,
            items.getItemDisplayRangeString(item, messages),
        )
        textInsertDrawNumberOrBlank(
            texts[0], WEAPON_RIGHT_STAT_X, TEXT_COLOR_STAT, items.getItemWeight(item),
        )

        textInsertDrawNumberOrBlank(
            texts[1], WEAPON_MT_X, TEXT_COLOR_STAT, items.getItemMight(item),
        )
        textInsertDrawNumberOrBlank(
            texts[1], WEAPON_HIT_X, TEXT_COLOR_STAT, items.getItemHit(item),
        )
        textInsertDrawNumberOrBlank(
            texts[1], WEAPON_RIGHT_STAT_X, TEXT_COLOR_STAT, items.getItemCrit(item),
        )
    }

    /**
     * Transcribed from src/helpbox.c: DrawHelpBoxStaffLabels (not verified: HB_EXTINFO_STAFF
     * uncaptured in IS-cap1)
     *
     * Draws `MSG_509`, [item]'s rank string, `MSG_500`, and [item]'s range string onto `texts[0]`,
     * returning `1` (number of pretext header lines).
     */
    public fun drawHelpBoxStaffLabels(texts: List<Text>, item: Int): Int {
        text.textInsertDrawString(
            texts[0], LABEL_COL0_X, TEXT_COLOR_LABEL, messages.getStringFromIndex(MSG_LABEL_STAFF),
        )
        text.textInsertDrawString(
            texts[0], STAFF_RANK_X, TEXT_COLOR_STAT,
            items.getItemDisplayRankString(item, messages),
        )
        text.textInsertDrawString(
            texts[0], STAFF_RNG_LABEL_X, TEXT_COLOR_LABEL,
            messages.getStringFromIndex(MSG_LABEL_RNG),
        )
        text.textInsertDrawString(
            texts[0], STAFF_RNG_X, TEXT_COLOR_STAT,
            items.getItemDisplayRangeString(item, messages),
        )
        return STAFF_PRETEXT_LINES
    }

    /**
     * Wires [HelpBox.Hooks.itemInfoKind], [HelpBox.Hooks.getItemDescId],
     * [HelpBox.Hooks.stringTextLen], [HelpBox.Hooks.drawExtInfoLabels], and
     * [HelpBox.Hooks.drawExtInfoStats] on [helpBox] for `HB_EXTINFO_WEAPON` and
     * `HB_EXTINFO_STAFF`, delegating any other label/stat kind (such as `HB_EXTINFO_SAVEINFO`) to
     * the previously installed callbacks.
     */
    public fun wireExtInfo(helpBox: HelpBox) {
        helpBox.hooks.itemInfoKind = { item ->
            helpBox.getHelpBoxItemInfoKind(item, items::getItemAttributes)
        }
        helpBox.hooks.getItemDescId = items::getItemDescId
        helpBox.hooks.stringTextLen = { msgId ->
            text.getStringTextLen(messages.getStringFromIndex(msgId))
        }
        val prevLabels = helpBox.hooks.drawExtInfoLabels
        helpBox.hooks.drawExtInfoLabels = { kind, item ->
            when (kind) {
                HelpBox.HB_EXTINFO_WEAPON -> drawHelpBoxWeaponLabels(helpBox.texts, item)
                HelpBox.HB_EXTINFO_STAFF -> drawHelpBoxStaffLabels(helpBox.texts, item)
                else -> prevLabels(kind, item)
            }
        }
        val prevStats = helpBox.hooks.drawExtInfoStats
        helpBox.hooks.drawExtInfoStats = { kind, item ->
            if (kind == HelpBox.HB_EXTINFO_WEAPON) {
                drawHelpBoxWeaponStats(helpBox.texts, item)
            } else {
                prevStats(kind, item)
            }
        }
    }

    /** `Text_InsertDrawNumberOrBlank` (`src/fontgrp.c`) for stat numbers and `MSG_535` blanks. */
    private fun textInsertDrawNumberOrBlank(strip: Text, x: Int, color: Int, n: Int) {
        text.setCursor(strip, x)
        text.setColor(strip, color)
        if (n == BLANK_STAT_U8 || n == BLANK_STAT_S8) {
            text.setCursor(strip, text.getCursor(strip) - BLANK_CURSOR_SHIFT_PX)
            text.drawString(strip, messages.getStringFromIndex(MSG_BLANK_STAT))
            return
        }
        text.drawNumber(strip, n)
    }

    private companion object {
        const val WEAPON_PRETEXT_LINES = 2
        const val STAFF_PRETEXT_LINES = 1

        const val TEXT_COLOR_STAT = 7
        const val TEXT_COLOR_LABEL = 8

        const val LABEL_COL0_X = 0
        const val LABEL_COL1_X = 47
        const val LABEL_COL2_X = 97

        const val WEAPON_RANK_X = 32
        const val WEAPON_RNG_X = 67
        const val WEAPON_MT_X = 32
        const val WEAPON_HIT_X = 81
        const val WEAPON_RIGHT_STAT_X = 129

        const val STAFF_RANK_X = 30
        const val STAFF_RNG_LABEL_X = 48
        const val STAFF_RNG_X = 70

        const val MSG_LABEL_HIT = 0x4F4
        const val MSG_LABEL_RNG = 0x500
        const val MSG_LABEL_CRIT = 0x501
        const val MSG_LABEL_WT = 0x502
        const val MSG_LABEL_MT = 0x503
        const val MSG_LABEL_STAFF = 0x509
        const val MSG_BLANK_STAT = 0x535

        const val BLANK_STAT_U8 = 255
        const val BLANK_STAT_S8 = -1
        const val BLANK_CURSOR_SHIFT_PX = 8
    }
}
