package fe8.game.bm

import fe8.game.RomView
import gbafe.text.MsgStrings

/**
 * Read-only access to `gItemData` (ROM 0x08809B10, `struct ItemData`, [ENTRY_SIZE] bytes each)
 * for the item getters of `src/bmitem.c`. An item is `uses << 8 | index`.
 */
public class ItemInfo(private val rom: RomView) {

    /**
     * Ported from src/bmitem.c: GetItemData
     *
     * ROM address of `gItemData[itemIndex]`.
     */
    public fun getItemData(itemIndex: Int): Int = ITEM_DATA + itemIndex * ENTRY_SIZE

    /**
     * The body of `EquipUnitItemSlot` ([UnitActionMenu.equipUnitItemSlot], which verifies it) on
     * the unit at byte [offset] of [bytes]: moves item [itemSlot] to slot 0, shifting the slots
     * before it down by one.
     */
    internal fun equipUnitItemSlot(bytes: ByteArray, offset: Int, itemSlot: Int) {
        val at = offset + UnitLoader.OFF_ITEMS
        val item = bytes[at + 2 * itemSlot].toInt() and 0xFF or
            ((bytes[at + 2 * itemSlot + 1].toInt() and 0xFF) shl 8)

        for (i in itemSlot downTo 1) {
            bytes[at + 2 * i] = bytes[at + 2 * (i - 1)]
            bytes[at + 2 * i + 1] = bytes[at + 2 * (i - 1) + 1]
        }

        bytes[at] = item.toByte()
        bytes[at + 1] = (item shr 8).toByte()
    }

    /**
     * Transcribed from src/bmitem.c: GetItemIndex (not verified: a dropped or narrowed mask
     * survives the traced loads)
     *
     * `ITEM_INDEX(item)`: the low byte.
     */
    public fun getItemIndex(item: Int): Int = item and 0xFF

    /**
     * Ported from src/bmitem.c: GetItemDescId
     *
     * The description message ID (`descTextId`, `gItemData` offset 0x02) of [item].
     */
    public fun getItemDescId(item: Int): Int = rom.u16(getItemData(getItemIndex(item)) + 0x02)

    /**
     * Ported from src/bmitem.c: GetItemType
     *
     * The `weaponType` of [item], an `ITYPE_*` id (0 sword, 1 lance, 2 axe, 3 bow, 4 staff,
     * 5 anima, 6 light, 7 dark, 8 ballista, ...), 0xFF for no item.
     */
    public fun getItemType(item: Int): Int =
        if (item == 0) 0xFF else rom.u8(getItemData(getItemIndex(item)) + 0x07)

    /**
     * Ported from src/bmitem.c: GetItemAttributes
     *
     * The `attributes` word of [item]: its `IA_*` flags (weapon, magic, staff, unbreakable,
     * uncounterable, weapon locks ...).
     */
    public fun getItemAttributes(item: Int): Int = rom.u32(getItemData(getItemIndex(item)) + 0x08)

    /**
     * Ported from src/bmitem.c: GetItemMaxUses
     *
     * The `maxUses` of [item] (the uses of a new one), or 0xFF for unbreakable items.
     */
    public fun getItemMaxUses(item: Int): Int =
        if ((getItemAttributes(item) and IA_UNBREAKABLE) != 0) {
            0xFF
        } else {
            rom.u8(getItemData(getItemIndex(item)) + 0x14)
        }

    /**
     * Transcribed from src/bmitem.c: GetItemRequiredExp (not verified: no test checks it against a
     *   trace yet)
     *
     * The `weaponRank` of [item]: the weapon exp a unit needs to wield it (the `WPN_EXP_*` rank
     * thresholds, e.g. 31 for D, 251 for S).
     */
    public fun getItemRequiredExp(item: Int): Int = rom.u8(getItemData(getItemIndex(item)) + 0x1C)

    /**
     * Ported from src/bmitem.c: GetItemAwardedExp
     *
     * The `weaponExp` byte of [item] (`gItemData` offset 0x20): the weapon exp awarded per hit.
     */
    public fun getItemAwardedExp(item: Int): Int = rom.u8(getItemData(getItemIndex(item)) + 0x20)

    /**
     * Ported from src/bmitem.c: GetWeaponLevelFromExp
     *
     * Maps a unit's raw weapon exp [wexp] to its weapon rank level (`WPN_LEVEL_0`..`WPN_LEVEL_S`).
     * Thresholds `WPN_LEVEL_E` and `WPN_LEVEL_A` are verified against prologue traces;
     * thresholds 0, D, C, B, S are unexercised in prologue captures.
     */
    public fun getWeaponLevelFromExp(wexp: Int): Int {
        if (wexp < WPN_EXP_E) return WPN_LEVEL_0
        if (wexp < WPN_EXP_D) return WPN_LEVEL_E
        if (wexp < WPN_EXP_C) return WPN_LEVEL_D
        if (wexp < WPN_EXP_B) return WPN_LEVEL_C
        if (wexp < WPN_EXP_A) return WPN_LEVEL_B
        if (wexp < WPN_EXP_S) return WPN_LEVEL_A
        return WPN_LEVEL_S
    }

    /**
     * Transcribed from src/bmitem.c: GetItemStatBonuses (not verified: no test checks it against a
     *   trace yet)
     *
     * The `pStatBonuses` pointer of [item], a `struct ItemStatBonuses` (s8 hp, pow, skl, spd,
     * def, res, lck, mov, con) the item grants while carried; 0 for none.
     */
    public fun getItemStatBonuses(item: Int): Int = rom.u32(getItemData(getItemIndex(item)) + 0x0C)

    /**
     * Transcribed from src/bmitem.c: GetItemHpBonus (not verified: no test checks it against a
     *   trace yet)
     *
     * The (signed) `hpBonus` (first byte of the stat bonus record) of [item], 0 for no item or
     * no stat bonuses.
     */
    public fun getItemHpBonus(item: Int): Int {
        if (item == 0) return 0
        val bonuses = getItemStatBonuses(item)
        return if (bonuses != 0) rom.u8(bonuses).toByte().toInt() else 0
    }

    /**
     * Ported from src/bmitem.c: GetItemMight
     *
     * The `might` of [item]: the weapon's base damage.
     */
    public fun getItemMight(item: Int): Int = rom.u8(getItemData(getItemIndex(item)) + 0x15)

    /**
     * Ported from src/bmitem.c: GetItemHit
     *
     * The `hit` of [item]: the weapon's base accuracy.
     */
    public fun getItemHit(item: Int): Int = rom.u8(getItemData(getItemIndex(item)) + 0x16)

    /**
     * Transcribed from src/bmitem.c: GetItemWeight (not verified: no trace output depends
     *   on it)
     *
     * The `weight` of [item]; weight beyond the wielder's Con slows the attack speed.
     */
    public fun getItemWeight(item: Int): Int = rom.u8(getItemData(getItemIndex(item)) + 0x17)

    /**
     * Ported from src/bmitem.c: GetItemCrit
     *
     * The `crit` of [item]: the weapon's base critical chance.
     */
    public fun getItemCrit(item: Int): Int = rom.u8(getItemData(getItemIndex(item)) + 0x18)

    /**
     * Ported from src/bmitem.c: GetItemEncodedRange (inline)
     *
     * The `encodedRange` byte of [item]: the minimum range in the high nibble and the maximum in
     * the low nibble.
     */
    public fun getItemEncodedRange(item: Int): Int =
        rom.u8(getItemData(getItemIndex(item)) + 0x19)

    /**
     * Ported from src/bmitem.c: GetItemMinRange
     *
     * The minimum range of [item] (the high nibble of `encodedRange`).
     */
    public fun getItemMinRange(item: Int): Int = rom.u8(getItemData(getItemIndex(item)) + 0x19) shr 4

    /**
     * Transcribed from src/bmitem.c: GetItemMaxRange (not verified: a mask narrowed to
     *   3 bits survives the traced weapons)
     *
     * The maximum range of [item] (the low nibble of `encodedRange`; an encoded range of 0x10
     * is shown as "1-mag/2", a range that scales with the unit's magic).
     */
    public fun getItemMaxRange(item: Int): Int = rom.u8(getItemData(getItemIndex(item)) + 0x19) and 0xF

    /**
     * Transcribed from src/bmitem.c: GetItemWeaponEffect (not verified: no trace output depends
     *   on it)
     *
     * The `weaponEffectId` of [item]: a `WPN_EFFECT_*` id (0 none, 1 poison, 2 HP drain,
     * 3 HP halve, 4 devil, 5 petrify).
     */
    public fun getItemWeaponEffect(item: Int): Int = rom.u8(getItemData(getItemIndex(item)) + 0x1F)

    /**
     * Transcribed from src/bmitem.c: GetItemUseEffect (not verified: every usable item in
     *   `ram_trace_prologue_clear` f3803..3872 and `CpAiFlagsDifferentialTest` has `useEffectId`
     *   0, so a constant-0 implementation survives)
     *
     * The `useEffectId` of [item] (`gItemData` offset 0x1E): 0 for weapons and non-usable items,
     * 1..5 for healing staves, 0x21 for `ITEM_VULNERARY`, 0x22 for `ITEM_ELIXIR`, etc.
     */
    public fun getItemUseEffect(item: Int): Int = rom.u8(getItemData(getItemIndex(item)) + 0x1E)

    /**
     * Transcribed from src/bmitem.c: GetItemEffectiveness (not verified: no trace output depends
     *   on it)
     *
     * The `pEffectiveness` pointer of [item]: a list of class ids (ending in 0) the weapon is
     * effective against; 0 for none.
     */
    public fun getItemEffectiveness(item: Int): Int = rom.u32(getItemData(getItemIndex(item)) + 0x10)

    /**
     * Transcribed from src/bmitem.c: GetItemPowBonus (not verified: the traced weapons have no
     *   stat bonuses, so a wrong field offset survives)
     *
     * The (signed) `powBonus` (Str / Mag) of [item], 0 for no item or no stat bonuses.
     */
    public fun getItemPowBonus(item: Int): Int = statBonus(item, 1)

    /**
     * Transcribed from src/bmitem.c: GetItemSklBonus (not verified: see [getItemPowBonus])
     *
     * The (signed) `sklBonus` (Skl) of [item].
     */
    public fun getItemSklBonus(item: Int): Int = statBonus(item, 2)

    /**
     * Transcribed from src/bmitem.c: GetItemSpdBonus (not verified: see [getItemPowBonus])
     *
     * The (signed) `spdBonus` (Spd) of [item].
     */
    public fun getItemSpdBonus(item: Int): Int = statBonus(item, 3)

    /**
     * Transcribed from src/bmitem.c: GetItemDefBonus (not verified: see [getItemPowBonus])
     *
     * The (signed) `defBonus` (Def) of [item].
     */
    public fun getItemDefBonus(item: Int): Int = statBonus(item, 4)

    /**
     * Transcribed from src/bmitem.c: GetItemResBonus (not verified: see [getItemPowBonus])
     *
     * The (signed) `resBonus` (Res) of [item].
     */
    public fun getItemResBonus(item: Int): Int = statBonus(item, 5)

    /**
     * Transcribed from src/bmitem.c: GetItemLckBonus (not verified: see [getItemPowBonus])
     *
     * The (signed) `lckBonus` (Lck) of [item].
     */
    public fun getItemLckBonus(item: Int): Int = statBonus(item, 6)

    /**
     * The signed stat bonus at byte [field] (`ItemStatBonuses`: 1 pow, 2 skl, 3 spd, 4 def,
     * 5 res, 6 lck) of the item's `pStatBonuses` record, 0 for no item or no record.
     */
    private fun statBonus(item: Int, field: Int): Int {
        if (item == 0) return 0
        val bonuses = getItemStatBonuses(item)
        return if (bonuses != 0) rom.u8(bonuses + field).toByte().toInt() else 0
    }

    /**
     * Ported from src/bmitem.c: GetItemUses
     *
     * The uses left of [item] (the high byte), 0xFF for an unbreakable item (that branch is
     * not verified: the captured weapon breaks).
     */
    public fun getItemUses(item: Int): Int =
        if ((getItemAttributes(item) and IA_UNBREAKABLE) != 0) 0xFF else (item shr 8) and 0xFF

    /**
     * Transcribed from src/bmitem.c: GetItemCost (not verified: the unbreakable branch
     *   does not occur in the PC-3d capture, only the uses factor is checked)
     *
     * The gold value of [item]: `costPerUse` for an unbreakable item, else `costPerUse` times its
     * uses left.
     */
    public fun getItemCost(item: Int): Int {
        val costPerUse = rom.u16(getItemData(getItemIndex(item)) + 0x1A)
        return if ((getItemAttributes(item) and IA_UNBREAKABLE) != 0) {
            costPerUse
        } else {
            costPerUse * getItemUses(item)
        }
    }

    /**
     * Ported from src/bmitem.c: GetItemIconId
     *
     * The `iconId` of [item]: its icon in the item icon sheet, -1 for no item.
     */
    public fun getItemIconId(item: Int): Int =
        if (item == 0) -1 else rom.u8(getItemData(getItemIndex(item)) + 0x1D)

    /**
     * Ported from src/bmitem.c: GetItemName
     *
     * A fresh 0-terminated copy of the name of [item] after `StrInsertTact`
     * ([MsgStrings.strInsertTact]); the `[Tact]` code (0x80 0x20) is replaced by the 0-terminated
     * [tactician] (the original reads the save's name; item names have no such code).
     */
    public fun getItemName(
        item: Int,
        messages: MsgStrings,
        tactician: ByteArray = byteArrayOf(0),
    ): ByteArray {
        messages.getStringFromIndex(rom.u16(getItemData(getItemIndex(item))))
        val result = messages.strInsertTact(tactician)
        var end = 0
        while (result[end].toInt() != 0) end++
        return result.copyOf(end + 1)
    }

    /**
     * Ported from src/bmitem.c: GetItemNameWithArticle
     *
     * The name of [item] with "a "/"an " in front ("an" before a vowel; a fresh 0-terminated
     * array, the original inserts into its shared buffer); "Some " for the Junafruit and no
     * article for the items of `NO_ARTICLE`. [capitalize] selects the capitalized forms.
     */
    public fun getItemNameWithArticle(item: Int, capitalize: Boolean, messages: MsgStrings): ByteArray {
        val name = getItemName(item, messages)
        val index = getItemIndex(item)
        if (index in NO_ARTICLE) return name
        val article = when {
            index == ITEM_JUNAFRUIT -> if (capitalize) "Some " else "some "
            name[0].toInt().toChar() in "AEIOUaeiou" -> if (capitalize) "An " else "an "
            else -> if (capitalize) "A " else "a "
        }
        return article.encodeToByteArray() + name
    }

    /**
     * Partially ported from src/bmitem.c: GetWeaponTypeDisplayString (verified: `ITYPE_SWORD`
     * and `ITYPE_LANCE` -> `MSG_505` and `MSG_506` in `HelpBoxWeaponFieldsDifferentialTest`;
     * unverified: `ITYPE_AXE`..`ITYPE_DRAGN` `MSG_507`..`MSG_50F`).
     *
     * Returns the shared [messages] buffer containing the display string for weapon type
     * [wpnType] (`0..10`).
     */
    public fun getWeaponTypeDisplayString(wpnType: Int, messages: MsgStrings): ByteArray =
        messages.getStringFromIndex(WTYPE_TEXT_IDS[wpnType])

    /**
     * Partially ported from src/bmitem.c: GetItemDisplayRankString (verified: `WPN_EXP_D` and
     * `WPN_EXP_A` -> `MSG_52E` and `MSG_531` in `HelpBoxWeaponFieldsDifferentialTest`;
     * unverified: `WPN_LEVEL_0`/`E`/`C`/`B`/`S` and the `IA_LOCK_ANY` + `WPN_LEVEL_0` ->
     * `MSG_533` branch).
     *
     * Returns the shared [messages] buffer containing the weapon rank display string for [item]
     * (`MSG_52C`..`MSG_532`, or `MSG_533` when `IA_LOCK_ANY` is set at `WPN_LEVEL_0`).
     */
    public fun getItemDisplayRankString(item: Int, messages: MsgStrings): ByteArray {
        val requiredExp = getItemRequiredExp(item)
        val level = getWeaponLevelFromExp(requiredExp)
        val index = if ((getItemAttributes(item) and IA_LOCK_ANY) != 0 && level == WPN_LEVEL_0) {
            RANK_PRF_INDEX
        } else {
            level
        }
        return messages.getStringFromIndex(RANK_TEXT_IDS[index])
    }

    /**
     * Partially ported from src/bmitem.c: GetItemDisplayRangeString (verified: encoded range
     * `0x11` -> `MSG_523` in `HelpBoxWeaponFieldsDifferentialTest`; unverified: `0x10`, `0x12`,
     * `0x13`, `0x22`, `0x23`, `0x3A`, `0x3F`, `0xFF`, and default `MSG_52B`).
     *
     * Returns the shared [messages] buffer containing the display range string for [item]
     * (`MSG_522`..`MSG_52B`).
     */
    public fun getItemDisplayRangeString(item: Int, messages: MsgStrings): ByteArray {
        val msgId = when (getItemEncodedRange(item)) {
            RANGE_1_TO_MAG_HALF -> MSG_RANGE_MAG_HALF
            RANGE_1 -> MSG_RANGE_1
            RANGE_1_2 -> MSG_RANGE_1_2
            RANGE_1_3 -> MSG_RANGE_1_3
            RANGE_2 -> MSG_RANGE_2
            RANGE_2_3 -> MSG_RANGE_2_3
            RANGE_3_10 -> MSG_RANGE_3_10
            RANGE_3_15 -> MSG_RANGE_3_15
            RANGE_TOTAL -> MSG_RANGE_TOTAL
            else -> MSG_RANGE_NONE
        }
        return messages.getStringFromIndex(msgId)
    }

    /**
     * Partially ported from src/bmitem.c: GetDisplayRankStringFromExp (verified: WPN_LEVEL_0 -> 0x14
     * and WPN_LEVEL_E -> 0x1D on Eirika in IS-cap1; unverified: WPN_LEVEL_D..S).
     *
     * Returns the special-character ID (`TEXT_SPECIAL_*`) for the weapon rank corresponding to
     * [wexp].
     */
    public fun getDisplayRankStringFromExp(wexp: Int): Int =
        RANK_SPECIAL_CHAR_LOOKUP[getWeaponLevelFromExp(wexp)]

    /**
     * Partially ported from src/bmitem.c: GetWeaponExpProgressState (verified: WPN_LEVEL_0 (0, 0)
     * and WPN_LEVEL_E (0, 30) on Eirika in IS-cap1; unverified: WPN_LEVEL_D..S).
     *
     * Writes the current rank progress `(value, max)` for [wexp] into [out] (`out[0] = value`,
     * `out[1] = max`) without allocating.
     */
    public fun getWeaponExpProgressState(wexp: Int, out: IntArray) {
        when (getWeaponLevelFromExp(wexp)) {
            WPN_LEVEL_0, WPN_LEVEL_S -> {
                out[0] = 0
                out[1] = 0
            }
            WPN_LEVEL_E -> {
                out[0] = wexp - WPN_EXP_E
                out[1] = WPN_EXP_D - WPN_EXP_E
            }
            WPN_LEVEL_D -> {
                out[0] = wexp - WPN_EXP_D
                out[1] = WPN_EXP_C - WPN_EXP_D
            }
            WPN_LEVEL_C -> {
                out[0] = wexp - WPN_EXP_C
                out[1] = WPN_EXP_B - WPN_EXP_C
            }
            WPN_LEVEL_B -> {
                out[0] = wexp - WPN_EXP_B
                out[1] = WPN_EXP_A - WPN_EXP_B
            }
            WPN_LEVEL_A -> {
                out[0] = wexp - WPN_EXP_A
                out[1] = WPN_EXP_S - WPN_EXP_A
            }
        }
    }

    /**
     * Ported from src/bmitem.c: MakeNewItem
     *
     * A fresh item word for [item]: full uses in the high byte (0 for unbreakable items, which
     * do not count uses) and its index in the low byte.
     */
    public fun makeNewItem(item: Int): Int {
        var uses = getItemMaxUses(item)
        if ((getItemAttributes(item) and IA_UNBREAKABLE) != 0) uses = 0
        return (uses shl 8) + getItemIndex(item)
    }

    /** Constants and tables for item data, weapon rank levels, and item attributes. */
    public companion object {
        /** WPN_LEVEL_0 (rank --). */
        public const val WPN_LEVEL_0: Int = 0

        /** WPN_LEVEL_E. */
        public const val WPN_LEVEL_E: Int = 1

        /** WPN_LEVEL_D. */
        public const val WPN_LEVEL_D: Int = 2

        /** WPN_LEVEL_C. */
        public const val WPN_LEVEL_C: Int = 3

        /** WPN_LEVEL_B. */
        public const val WPN_LEVEL_B: Int = 4

        /** WPN_LEVEL_A. */
        public const val WPN_LEVEL_A: Int = 5

        /** WPN_LEVEL_S. */
        public const val WPN_LEVEL_S: Int = 6

        /** WPN_EXP_0 (threshold for --). */
        public const val WPN_EXP_0: Int = 0

        /** WPN_EXP_E (threshold for E). */
        public const val WPN_EXP_E: Int = 1

        /** WPN_EXP_D (threshold for D). */
        public const val WPN_EXP_D: Int = 31

        /** WPN_EXP_C (threshold for C). */
        public const val WPN_EXP_C: Int = 71

        /** WPN_EXP_B (threshold for B). */
        public const val WPN_EXP_B: Int = 121

        /** WPN_EXP_A (threshold for A). */
        public const val WPN_EXP_A: Int = 181

        /** WPN_EXP_S (threshold for S). */
        public const val WPN_EXP_S: Int = 251

        /** `gItemData`. */
        internal const val ITEM_DATA: Int = 0x08809B10

        /** `sizeof(struct ItemData)`. */
        internal const val ENTRY_SIZE: Int = 0x24

        /** `ITEM_JUNAFRUIT`. */
        internal const val ITEM_JUNAFRUIT: Int = 0xB7

        /**
         * Items for which `GetItemNameWithArticle` adds no article: the named legendary weapons
         * (`ITEM_LANCE_REGINLEIF`, `ITEM_ANIMA_FIMBULVETR`, `ITEM_ANIMA_AIRCALIBUR`,
         * `ITEM_DARK_FENRIR`, `ITEM_SWORD_SIEGLINDE`, `ITEM_LANCE_SIEGMUND`, `ITEM_DARK_NAGLFAR`,
         * `ITEM_SWORD_AUDHULMA`, `ITEM_LANCE_VIDOFNIR`, `ITEM_AXE_GARM`, `ITEM_BOW_NIDHOGG`,
         * `ITEM_ANIMA_EXCALIBUR`, `ITEM_LIGHT_IVALDI`, `ITEM_DARK_GLEIPNIR`, `ITEM_STAFF_LATONA`),
         * `ITEM_GOLD`, `ITEM_METISSTOME` and the gold-amount items.
         */
        private val NO_ARTICLE: Set<Int> = setOf(
            0x78, 0x3C, 0xB6, 0x49, 0x85, 0x92, 0x8F, 0x91, 0x8E, 0x93, 0x94, 0x3E, 0x87, 0x4A,
            0x8C, 0x77, 0x89, 0x9A, 0x9B, 0x9C, 0x9D, 0x9E, 0xB8, 0xB9, 0x9F, 0xA0,
        )

        // `IA_*` item attribute bits (include/bmitem.h). `IA_MAGIC`: a magic weapon, refused while
        // the user is silenced or magic-sealed; `IA_MAGICDAMAGE`: hits against resistance;
        // `IA_NEGATE_*`: held in the inventory to cancel flier effectiveness / enemy crits, or
        // (`_DEFENSE`) set on a weapon that ignores defense. `IA_LOCK_n`: usable only by units
        // whose character or class has `CA_LOCK_n` (`IA_LOCK_3` is the monster lock;
        // `CanUnitUseWeapon` does not test `IA_LOCK_0`); `IA_UNUSABLE` additionally needs the
        // item to be unsealed for the unit.
        internal const val IA_WEAPON: Int = 1 shl 0
        internal const val IA_MAGIC: Int = 1 shl 1
        internal const val IA_MAGICDAMAGE: Int = 1 shl 6
        internal const val IA_UNCOUNTERABLE: Int = 1 shl 7
        internal const val IA_REVERTTRIANGLE: Int = 1 shl 8
        internal const val IA_NEGATE_FLYING: Int = 1 shl 14
        internal const val IA_NEGATE_CRIT: Int = 1 shl 15
        internal const val IA_NEGATE_DEFENSE: Int = 1 shl 17
        internal const val IA_STAFF: Int = 1 shl 2
        internal const val IA_UNBREAKABLE: Int = 1 shl 3
        internal const val IA_BRAVE: Int = 1 shl 5
        internal const val IA_LOCK_3: Int = 1 shl 10
        internal const val IA_LOCK_1: Int = 1 shl 11
        internal const val IA_LOCK_2: Int = 1 shl 12
        internal const val IA_LOCK_0: Int = 1 shl 13
        internal const val IA_UNUSABLE: Int = 1 shl 16
        internal const val IA_LOCK_4: Int = 1 shl 18
        internal const val IA_LOCK_5: Int = 1 shl 19
        internal const val IA_LOCK_6: Int = 1 shl 20
        internal const val IA_LOCK_7: Int = 1 shl 21
        private const val RANK_PRF_INDEX = 7
        private const val RANGE_1_TO_MAG_HALF = 0x10
        private const val RANGE_1 = 0x11
        private const val RANGE_1_2 = 0x12
        private const val RANGE_1_3 = 0x13
        private const val RANGE_2 = 0x22
        private const val RANGE_2_3 = 0x23
        private const val RANGE_3_10 = 0x3A
        private const val RANGE_3_15 = 0x3F
        private const val RANGE_TOTAL = 0xFF
        private const val MSG_RANGE_MAG_HALF = 0x522
        private const val MSG_RANGE_1 = 0x523
        private const val MSG_RANGE_1_2 = 0x524
        private const val MSG_RANGE_1_3 = 0x525
        private const val MSG_RANGE_2 = 0x526
        private const val MSG_RANGE_2_3 = 0x527
        private const val MSG_RANGE_3_10 = 0x528
        private const val MSG_RANGE_3_15 = 0x529
        private const val MSG_RANGE_TOTAL = 0x52A
        private const val MSG_RANGE_NONE = 0x52B

        private val WTYPE_TEXT_IDS = intArrayOf(
            0x505, 0x506, 0x507, 0x508, 0x509, 0x50A, 0x50B, 0x50C, 0x50D, 0x50E, 0x50F,
        )

        private val RANK_TEXT_IDS = intArrayOf(
            0x52C, 0x52D, 0x52E, 0x52F, 0x530, 0x531, 0x532, 0x533,
        )

        private val RANK_SPECIAL_CHAR_LOOKUP = intArrayOf(
            0x14, 0x1D, 0x1C, 0x1B, 0x1A, 0x19, 0x18,
        )

        internal const val IA_LOCK_ANY: Int =
            IA_LOCK_0 or IA_LOCK_1 or IA_LOCK_2 or IA_LOCK_3 or IA_LOCK_4 or IA_LOCK_5 or
                IA_LOCK_6 or IA_LOCK_7 or IA_UNUSABLE
    }
}
