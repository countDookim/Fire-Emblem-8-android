package fe8.game.unitlist

import fe8.game.RomView
import fe8.game.bm.BmBattle
import fe8.game.bm.ItemInfo
import fe8.game.bm.StructCodec
import fe8.game.bm.UnitLoader
import fe8.game.bm.UnitTable
import fe8.game.ui.ItemIcon
import gbafe.proc.Proc
import gbafe.render.BgHardware
import gbafe.text.MsgStrings
import gbafe.text.TextSystem

/**
 * One column descriptor entry in `gUnitListScreenFields` (`0x08A17C48`, 16 bytes in ROM).
 */
public class UnitListScreenField(
    /** `sortKey` (u8, +0x00): `UNITLIST_SORTKEY_*` identifier for sorting by this column. */
    public val sortKey: Int,
    /** `labelString` (int, +0x04): message ID for the column label (`0` when icon or empty). */
    public val labelString: Int,
    /** `xColumn` (u8, +0x08): pixel X coordinate of the column header (`0` ends a page's row). */
    public val xColumn: Int,
    /** `helpTextId` (u32, +0x0C): help box message ID for this column. */
    public val helpTextId: Int,
)

/**
 * Unit-list row rendering, column headers, page indicator, sort-key label, and equipped weapon
 * icon cache (`IS-5b`, `src/unitlistscreen.c`): [sub8090238], [sub8090324], [sub8090358],
 * [drawColumnNames], [sub8092298], and [putRow].
 *
 * All scratch buffers and helper arrays are pre-allocated; no heap allocations occur during row
 * drawing or icon cache scans.
 */
public class UnitListPages(
    private val rom: RomView,
    private val hardware: BgHardware,
    private val units: UnitTable,
    private val unitLoader: UnitLoader,
    private val battle: BmBattle,
    private val text: TextSystem,
    private val messages: MsgStrings,
    private val state: UnitListState,
    private val items: ItemInfo = ItemInfo(rom),
    private val drawnIconLookupTable: ByteArray = ByteArray(
        ItemIcon.MAX_ICON_COUNT * ItemIcon.ICON_ENTRY_SIZE,
    ),
    private val iconGfxIdLookupTable: ByteArray = ByteArray(ItemIcon.MAX_ICON_GFX_COUNT),
) {
    /** Pre-allocated scratch buffer for [sub8090358] (`displayIcons[8]`). */
    private val displayIcons = IntArray(UnitListState.WEAPON_ICON_CACHE_SIZE)

    /** Pre-allocated empty tactician buffer passed to [ItemInfo.getItemName]. */
    private val emptyTactician = byteArrayOf(0)

    /** Optional `CanUnitSupportNow(unitId, num)` check used on Support pages (`6..9`). */
    public var canUnitSupportNow: (unitId: Int, num: Int) -> Boolean = { _, _ -> false }

    /**
     * Partially ported from src/unitlistscreen.c: sub_8090238
     *
     * Clears the sort-key label area at BG2 `(21, 1)` and draws `MSG_4FD` followed by the label
     * matching [key] in [FIELDS] (or the weapon-type icon for `UNITLIST_PAGE_WEXP`), then enables
     * BG2 sync.
     * Verified: `UNITLIST_SORTKEY_1` and `UNITLIST_SORTKEY_7`.
     */
    public fun sub8090238(key: Int) {
        val bg2 = hardware.mapBuffer(BG_2)
        fillRect(bg2, tilemapIndex(SORT_LABEL_X, SORT_LABEL_Y), SORT_LABEL_CLEAR_W, 1, 0)

        val labelText = state.sortLabelText
        text.clearText(labelText)

        for (i in 0 until FIELD_PAGE_COUNT) {
            for (j in 0 until FIELD_COL_COUNT) {
                val field = FIELDS[i][j]
                if (field.sortKey == key) {
                    text.setCursor(labelText, 0)
                    text.setColor(labelText, TextSystem.COLOR_SYSTEM_WHITE)
                    text.drawString(labelText, messages.getStringFromIndex(MSG_SORT_PREFIX))

                    if (i == UnitListState.PAGE_WEXP && j != 0) {
                        text.putText(labelText, bg2, tilemapIndex(SORT_LABEL_X, SORT_LABEL_Y))
                        ItemIcon.drawIcon(
                            bg2,
                            tilemapIndex(SORT_LABEL_ICON_X, SORT_LABEL_Y),
                            j + WEXP_ICON_BASE - 1,
                            AFFINITY_ICON_PAL_BASE,
                            drawnIconLookupTable,
                            iconGfxIdLookupTable,
                            hardware,
                            rom,
                        )
                    } else {
                        text.setCursor(labelText, text.getCursor(labelText) + SORT_LABEL_GAP_PX)
                        text.drawString(labelText, messages.getStringFromIndex(field.labelString))
                        text.putText(labelText, bg2, tilemapIndex(SORT_LABEL_X, SORT_LABEL_Y))
                    }
                    break
                }
            }
        }

        hardware.enableBgSyncByMask(BG2_SYNC_BIT)
    }

    /**
     * Ported from src/unitlistscreen.c: sub_8090324
     *
     * Records [itemIconId] into the first empty (`0xFF`) slot of [UnitListState.weaponIconCache]
     * (`gUnknown_0200F15C`), returning early if it is already cached.
     */
    public fun sub8090324(itemIconId: Int) {
        val cache = state.weaponIconCache
        for (i in 0 until UnitListState.WEAPON_ICON_CACHE_SIZE) {
            if (cache[i] == itemIconId) return
        }

        for (i in 0 until UnitListState.WEAPON_ICON_CACHE_SIZE) {
            if (cache[i] == EMPTY_ICON_SLOT) {
                cache[i] = itemIconId
                return
            }
        }
    }

    /**
     * Ported from src/unitlistscreen.c: sub_8090358
     *
     * Collects the equipped weapon icon IDs for the visible window around [yScrollOff] and frees
     * any cached icon in [UnitListState.weaponIconCache] that is no longer in use via
     * [ItemIcon.clearIconGfx].
     */
    public fun sub8090358(yScrollOff: Int) {
        var offset = (yScrollOff and 0xFFFF) / ROW_HEIGHT_PX
        displayIcons.fill(EMPTY_ICON_SLOT)

        if (offset > 0) {
            offset--
        }

        var i = 0
        while (i < UnitListState.WEAPON_ICON_CACHE_SIZE && i + offset < state.sortedUnitCount) {
            val unitOffset = units.unitOffset(state.sortedUnits[offset + i].unitId)
            val weapon = unitLoader.getUnitEquippedWeapon(units.bytes, unitOffset)
            if (weapon != 0) {
                displayIcons[i] = items.getItemIconId(weapon)
            }
            i++
        }

        val cache = state.weaponIconCache
        for (slot in 0 until UnitListState.WEAPON_ICON_CACHE_SIZE) {
            val cached = cache[slot]
            if (cached != EMPTY_ICON_SLOT) {
                var iconInUse = false
                for (j in 0 until UnitListState.WEAPON_ICON_CACHE_SIZE) {
                    if (displayIcons[j] == cached) {
                        iconInUse = true
                    }
                }

                if (!iconInUse) {
                    ItemIcon.clearIconGfx(drawnIconLookupTable, iconGfxIdLookupTable, cached)
                    cache[slot] = EMPTY_ICON_SLOT
                }
            }
        }
    }

    /**
     * Partially ported from src/unitlistscreen.c: UnitList_DrawColumnNames
     *
     * Clears the column header strip in [tm] starting at [tmOffset] + 9, draws the column labels
     * (or weapon type icons for `UNITLIST_PAGE_WEXP`) for [page] into [UnitListState.headerText]
     * (`gUnknown_0200E148`), places the text at [tmOffset] + 8, and enables BG2 sync.
     * Excluded: `UNITLIST_PAGE_SOLOANIM`.
     */
    public fun drawColumnNames(tm: ShortArray, page: Int, tmOffset: Int = 0) {
        fillRect(tm, tmOffset + HEADER_CLEAR_COL, HEADER_CLEAR_W, 1, 0)
        val headerText = state.headerText
        text.clearText(headerText)

        if (page == UnitListState.PAGE_WEXP) {
            for (i in 0 until WEXP_TYPE_COUNT) {
                ItemIcon.drawIcon(
                    tm,
                    tmOffset + HEADER_CLEAR_COL + 2 * i,
                    i + WEXP_ICON_BASE,
                    AFFINITY_ICON_PAL_BASE,
                    drawnIconLookupTable,
                    iconGfxIdLookupTable,
                    hardware,
                    rom,
                )
            }
        } else {
            val fields = FIELDS[page]
            var i = 1
            while (i < FIELD_COL_COUNT && fields[i].xColumn != 0) {
                text.setCursor(headerText, fields[i].xColumn - HEADER_X_BASE)
                text.setColor(headerText, TextSystem.COLOR_SYSTEM_WHITE)
                text.drawString(headerText, messages.getStringFromIndex(fields[i].labelString))
                i++
            }
            text.putText(headerText, tm, tmOffset + HEADER_TEXT_COL)
        }

        hardware.enableBgSyncByMask(BG2_SYNC_BIT)
    }

    /**
     * Ported from src/unitlistscreen.c: sub_8092298
     *
     * Draws the `page/maxPages` indicator on BG2 at `(26..28, 3)` when [page] is not
     * `UNITLIST_PAGE_SOLOANIM` (that skip is unexercised in Prologue), optionally redraws the
     * BG2 column headers at `(0, 5)` when [drawColumnNames] is true, and enables BG2 sync.
     */
    public fun sub8092298(maxPages: Int, page: Int, drawColumnNames: Boolean) {
        val bg2 = hardware.mapBuffer(BG_2)
        if (page != UnitListState.PAGE_SOLOANIM) {
            text.putNumber(
                bg2,
                tilemapIndex(PAGE_NUM_X, PAGE_NUM_Y),
                TextSystem.COLOR_SYSTEM_BLUE,
                page,
            )
            text.putSpecialChar(
                bg2,
                tilemapIndex(PAGE_SLASH_X, PAGE_NUM_Y),
                TextSystem.COLOR_SYSTEM_WHITE,
                SPECIAL_SLASH,
            )
            text.putNumber(
                bg2,
                tilemapIndex(MAX_PAGES_X, PAGE_NUM_Y),
                TextSystem.COLOR_SYSTEM_BLUE,
                maxPages,
            )
        }

        if (drawColumnNames) {
            drawColumnNames(bg2, page, tilemapIndex(0, HEADER_ROW_Y))
        }

        hardware.enableBgSyncByMask(BG2_SYNC_BIT)
    }

    /**
     * Partially ported from src/unitlistscreen.c: UnitList_PutRow
     *
     * Draws row [unitNum] from [UnitListState.sortedUnits] onto tilemap [tm] for [page]
     * (`PAGE_1`..`PAGE_4`, `PAGE_WEXP`, and `PAGE_SUPPORT`), optionally drawing the unit's name at
     * column 3 when [putName] is true, and enables BG0 sync.
     * Excluded: `UNITLIST_PAGE_SOLOANIM`, `US_NOT_DEPLOYED` gray unit name,
     * `UNITLIST_MODE_PREPMENU` force-deploy green name, and capped-stat green color.
     */
    public fun putRow(
        proc: Proc,
        unitNum: Int,
        tm: ShortArray,
        page: Int,
        putName: Boolean,
    ) {
        val row = unitNum % UnitListState.ROW_TEXT_COUNT
        val y = (unitNum * 2) and 0x1F
        val rowBase = y * TM_STRIDE
        val ent = state.sortedUnits[unitNum]
        val unitId = ent.unitId
        val offset = units.unitOffset(unitId)
        val charPtr = StructCodec.u32(units.bytes, offset + UnitLoader.OFF_CHARACTER)
        val classPtr = StructCodec.u32(units.bytes, offset + UnitTable.OFF_CLASS)

        if (putName) {
            val nameText = state.rowNameTexts[row]
            text.clearText(nameText)
            text.setCursor(nameText, 0)
            text.setColor(nameText, TextSystem.COLOR_SYSTEM_WHITE)
            text.drawString(nameText, messages.getStringFromIndex(rom.u16(charPtr)))
            text.putText(nameText, tm, rowBase + ROW_NAME_COL)
        }

        val colText0 = state.rowColTexts[row][0]
        val colText1 = state.rowColTexts[row][1]
        text.clearText(colText0)
        text.clearText(colText1)

        fillRect(tm, rowBase + ROW_COLS_START, ROW_COLS_CLEAR_W, 1, 0)

        when (page) {
            UnitListState.PAGE_1 -> {
                text.putDrawText(
                    colText0,
                    tm,
                    rowBase + ROW_COLS_START,
                    TextSystem.COLOR_SYSTEM_WHITE,
                    CLASS_NAME_X,
                    messages.getStringFromIndex(rom.u16(classPtr)),
                )
                text.putNumberOrBlank(
                    tm,
                    rowBase + PAGE1_LEVEL_COL,
                    TextSystem.COLOR_SYSTEM_BLUE,
                    StructCodec.s8(units.bytes, offset + UnitLoader.OFF_LEVEL),
                )
                text.putNumberOrBlank(
                    tm,
                    rowBase + PAGE1_EXP_COL,
                    TextSystem.COLOR_SYSTEM_BLUE,
                    StructCodec.u8(units.bytes, offset + UnitLoader.OFF_EXP),
                )
                text.putNumberOrBlank(
                    tm,
                    rowBase + PAGE1_CUR_HP_COL,
                    TextSystem.COLOR_SYSTEM_BLUE,
                    unitLoader.getUnitCurrentHp(units.bytes, offset),
                )
                text.putSpecialChar(
                    tm,
                    rowBase + PAGE1_HP_SLASH_COL,
                    TextSystem.COLOR_SYSTEM_WHITE,
                    SPECIAL_SLASH,
                )
                text.putNumberOrBlank(
                    tm,
                    rowBase + PAGE1_MAX_HP_COL,
                    TextSystem.COLOR_SYSTEM_BLUE,
                    unitLoader.getUnitMaxHp(units.bytes, offset),
                )
            }

            UnitListState.PAGE_2 -> {
                text.putNumberOrBlank(
                    tm,
                    rowBase + PAGE2_POW_COL,
                    TextSystem.COLOR_SYSTEM_BLUE,
                    battle.getUnitPower(units.bytes, offset),
                )
                text.putNumberOrBlank(
                    tm,
                    rowBase + PAGE2_SKL_COL,
                    TextSystem.COLOR_SYSTEM_BLUE,
                    battle.getUnitSkill(units.bytes, offset),
                )
                text.putNumberOrBlank(
                    tm,
                    rowBase + PAGE2_SPD_COL,
                    TextSystem.COLOR_SYSTEM_BLUE,
                    battle.getUnitSpeed(units.bytes, offset),
                )
                text.putNumberOrBlank(
                    tm,
                    rowBase + PAGE2_LCK_COL,
                    TextSystem.COLOR_SYSTEM_BLUE,
                    battle.getUnitLuck(units.bytes, offset),
                )
                text.putNumberOrBlank(
                    tm,
                    rowBase + PAGE2_DEF_COL,
                    TextSystem.COLOR_SYSTEM_BLUE,
                    battle.getUnitDefense(units.bytes, offset),
                )
                text.putNumberOrBlank(
                    tm,
                    rowBase + PAGE2_RES_COL,
                    TextSystem.COLOR_SYSTEM_BLUE,
                    battle.getUnitResistance(units.bytes, offset),
                )

                val icon = battle.supportReliance.getUnitAffinityIcon(units.bytes, offset)
                if (icon == -1) {
                    text.putSpecialChar(
                        tm,
                        rowBase + PAGE2_AFFIN_COL,
                        TextSystem.COLOR_SYSTEM_BLUE,
                        SPECIAL_DASH,
                    )
                } else {
                    ItemIcon.drawIcon(
                        tm,
                        rowBase + PAGE2_AFFIN_COL,
                        icon,
                        AFFINITY_ICON_PAL_BASE,
                        drawnIconLookupTable,
                        iconGfxIdLookupTable,
                        hardware,
                        rom,
                    )
                }
            }

            UnitListState.PAGE_3 -> {
                val weapon = unitLoader.getUnitEquippedWeapon(units.bytes, offset)
                if (weapon == 0) {
                    text.putDrawText(
                        colText0,
                        tm,
                        rowBase + PAGE3_WEAPON_NAME_COL,
                        TextSystem.COLOR_SYSTEM_WHITE,
                        0,
                        messages.getStringFromIndex(MSG_NO_WEAPON),
                    )
                } else {
                    val itemName = items.getItemName(weapon, messages, emptyTactician)
                    text.putDrawText(
                        colText0,
                        tm,
                        rowBase + PAGE3_WEAPON_NAME_COL,
                        TextSystem.COLOR_SYSTEM_WHITE,
                        0,
                        itemName,
                    )
                    val iconId = items.getItemIconId(weapon)
                    ItemIcon.drawIcon(
                        tm,
                        rowBase + ROW_COLS_START,
                        iconId,
                        WEAPON_ICON_PAL_BASE,
                        drawnIconLookupTable,
                        iconGfxIdLookupTable,
                        hardware,
                        rom,
                    )
                    sub8090324(iconId)
                }

                text.putNumberOrBlank(
                    tm,
                    rowBase + PAGE3_ATK_COL,
                    TextSystem.COLOR_SYSTEM_BLUE,
                    ent.battleAttack,
                )
                text.putNumberOrBlank(
                    tm,
                    rowBase + PAGE3_HIT_COL,
                    TextSystem.COLOR_SYSTEM_BLUE,
                    ent.battleHitRate,
                )
                text.putNumberOrBlank(
                    tm,
                    rowBase + PAGE3_AVO_COL,
                    TextSystem.COLOR_SYSTEM_BLUE,
                    ent.battleAvoidRate,
                )
            }

            UnitListState.PAGE_4 -> {
                val rescueId = units.rescue(unitId)
                val rescueName = if ((units.state(unitId) and US_RESCUING) != 0 && rescueId != 0) {
                    val rescueOff = units.unitOffset(rescueId)
                    val rescueCharPtr = StructCodec.u32(
                        units.bytes,
                        rescueOff + UnitLoader.OFF_CHARACTER,
                    )
                    messages.getStringFromIndex(rom.u16(rescueCharPtr))
                } else {
                    messages.getStringFromIndex(MSG_NONE)
                }
                text.putDrawText(
                    colText1,
                    tm,
                    rowBase + PAGE4_RESCUE_COL,
                    TextSystem.COLOR_SYSTEM_WHITE,
                    2,
                    rescueName,
                )
                text.putNumberOrBlank(
                    tm,
                    rowBase + PAGE4_MOV_COL,
                    TextSystem.COLOR_SYSTEM_BLUE,
                    battle.unitMov(units.bytes, offset),
                )
                text.putNumberOrBlank(
                    tm,
                    rowBase + PAGE4_CON_COL,
                    TextSystem.COLOR_SYSTEM_BLUE,
                    battle.unitCon(units.bytes, offset),
                )
                text.putNumberOrBlank(
                    tm,
                    rowBase + PAGE4_AID_COL,
                    TextSystem.COLOR_SYSTEM_BLUE,
                    units.getUnitAid(unitId),
                )
                val statusIdx = units.statusIndex(unitId)
                val rawStatusTextId = if (statusIdx in STATUS_NAME_TEXT_IDS.indices) {
                    STATUS_NAME_TEXT_IDS[statusIdx]
                } else {
                    0
                }
                val statusTextId = if (rawStatusTextId != 0) rawStatusTextId else MSG_NONE
                text.putDrawText(
                    colText0,
                    tm,
                    rowBase + PAGE4_STATUS_COL,
                    TextSystem.COLOR_SYSTEM_WHITE,
                    2,
                    messages.getStringFromIndex(statusTextId),
                )
            }

            UnitListState.PAGE_WEXP -> {
                for (i in 0 until WEXP_TYPE_COUNT) {
                    val wexp = StructCodec.u8(units.bytes, offset + UnitLoader.OFF_RANKS + i)
                    val level = items.getWeaponLevelFromExp(wexp)
                    val color = if (level == ItemInfo.WPN_LEVEL_S) {
                        TextSystem.COLOR_SYSTEM_GREEN
                    } else {
                        TextSystem.COLOR_SYSTEM_BLUE
                    }
                    text.putSpecialChar(
                        tm,
                        rowBase + PAGE_WEXP_START_COL + 2 * i,
                        color,
                        items.getDisplayRankStringFromExp(wexp),
                    )
                }
            }

            else -> {
                val supportStart = (page - UnitListState.PAGE_SUPPORT) * SUPPORTS_PER_PAGE
                var supportPassed = 0
                var num = 0
                val supportCount = battle.supportReliance.getUnitSupporterCount(unitId)
                val colText2 = state.rowColTexts[row][2]
                text.clearText(colText2)

                var i = 0
                while (i < supportCount && num < SUPPORTS_PER_PAGE) {
                    if (canUnitSupportNow(unitId, i)) {
                        if (supportPassed >= supportStart) {
                            val otherOff = battle.supportReliance.getUnitSupporterUnit(unitId, i)
                            if (otherOff >= 0) {
                                val otherCharPtr = StructCodec.u32(
                                    units.bytes,
                                    otherOff + UnitLoader.OFF_CHARACTER,
                                )
                                val otherState = StructCodec.u32(
                                    units.bytes,
                                    otherOff + UnitLoader.OFF_STATE,
                                )
                                val nameColor =
                                    if ((otherState and US_NOT_DEPLOYED) == 0) {
                                        TextSystem.COLOR_SYSTEM_WHITE
                                    } else {
                                        COLOR_SYSTEM_GRAY
                                    }
                                text.putDrawText(
                                    state.rowColTexts[row][num],
                                    tm,
                                    rowBase + PAGE_SUPPORT_START_COL + num * SUPPORT_COL_STRIDE,
                                    nameColor,
                                    0,
                                    messages.getStringFromIndex(rom.u16(otherCharPtr)),
                                )
                                num++
                            }
                        } else {
                            supportPassed++
                        }
                    }
                    i++
                }

                while (num < SUPPORTS_PER_PAGE) {
                    text.putDrawText(
                        state.rowColTexts[row][num],
                        tm,
                        rowBase + PAGE_SUPPORT_START_COL + num * SUPPORT_COL_STRIDE,
                        TextSystem.COLOR_SYSTEM_WHITE,
                        0,
                        messages.getStringFromIndex(MSG_NONE),
                    )
                    num++
                }
            }
        }

        hardware.enableBgSyncByMask(BG0_SYNC_BIT)
    }

    private fun tilemapIndex(x: Int, y: Int): Int = y * TM_STRIDE + x

    private fun fillRect(tm: ShortArray, at: Int, w: Int, h: Int, value: Int) {
        // TmFillRect (asm/arm.s) counts both dimensions inclusively (w + 1 columns, h + 1 rows).
        val shortVal = value.toShort()
        for (row in 0..h) {
            val start = at + row * TM_STRIDE
            tm.fill(shortVal, start, start + w + 1)
        }
    }

    /** `gUnitListScreenFields` (`0x08A17C48`) and layout constants. */
    public companion object {
        /** ROM address of `gUnitListScreenFields`. */
        public const val FIELDS_ROM_ADDR: Int = 0x08A17C48

        /** Number of page rows in [FIELDS]. */
        public const val FIELD_PAGE_COUNT: Int = 10

        /** Number of column entries per page row in [FIELDS]. */
        public const val FIELD_COL_COUNT: Int = 9

        /** Byte stride of one `struct UnitListScreenField` in ROM. */
        public const val FIELD_ENTRY_BYTES: Int = 16

        private const val BG_2 = 2
        private const val BG0_SYNC_BIT = 1 shl 0
        private const val BG2_SYNC_BIT = 1 shl 2
        private const val TM_STRIDE = 32
        private const val ROW_HEIGHT_PX = 16
        private const val EMPTY_ICON_SLOT = 0xFF
        private const val SPECIAL_DASH = 0x14
        private const val SPECIAL_SLASH = 0x16
        private const val WEXP_TYPE_COUNT = 8
        private const val WEXP_ICON_BASE = 112
        private const val SUPPORTS_PER_PAGE = 3
        private const val US_NOT_DEPLOYED = 1 shl 3
        private const val US_RESCUING = 1 shl 4
        private const val COLOR_SYSTEM_GRAY = 1
        private const val MSG_NONE = 0x536
        private const val MSG_NO_WEAPON = 0x537

        private const val SORT_LABEL_X = 21
        private const val SORT_LABEL_ICON_X = 25
        private const val SORT_LABEL_Y = 1
        private const val SORT_LABEL_CLEAR_W = 4
        private const val SORT_LABEL_GAP_PX = 4
        private const val MSG_SORT_PREFIX = 0x4FD

        private const val HEADER_CLEAR_COL = 9
        private const val HEADER_CLEAR_W = 19
        private const val HEADER_TEXT_COL = 8
        private const val HEADER_X_BASE = 64
        private const val HEADER_ROW_Y = 5

        private const val PAGE_NUM_X = 26
        private const val PAGE_SLASH_X = 27
        private const val MAX_PAGES_X = 28
        private const val PAGE_NUM_Y = 3

        private const val ROW_NAME_COL = 3
        private const val ROW_COLS_START = 8
        private const val ROW_COLS_CLEAR_W = 0x18
        private const val CLASS_NAME_X = 4

        private const val PAGE1_LEVEL_COL = 17
        private const val PAGE1_EXP_COL = 20
        private const val PAGE1_CUR_HP_COL = 23
        private const val PAGE1_HP_SLASH_COL = 24
        private const val PAGE1_MAX_HP_COL = 26

        private const val PAGE2_POW_COL = 9
        private const val PAGE2_SKL_COL = 12
        private const val PAGE2_SPD_COL = 15
        private const val PAGE2_LCK_COL = 18
        private const val PAGE2_DEF_COL = 21
        private const val PAGE2_RES_COL = 24
        private const val PAGE2_AFFIN_COL = 26
        private const val AFFINITY_ICON_PAL_BASE = 5 shl 12

        private const val PAGE3_WEAPON_NAME_COL = 10
        private const val PAGE3_ATK_COL = 18
        private const val PAGE3_HIT_COL = 22
        private const val PAGE3_AVO_COL = 26
        private const val WEAPON_ICON_PAL_BASE = 4 shl 12

        private const val PAGE4_MOV_COL = 10
        private const val PAGE4_CON_COL = 13
        private const val PAGE4_AID_COL = 16
        private const val PAGE4_RESCUE_COL = 17
        private const val PAGE4_STATUS_COL = 23

        private const val PAGE_WEXP_START_COL = 10

        private const val PAGE_SUPPORT_START_COL = 9
        private const val SUPPORT_COL_STRIDE = 6

        private val STATUS_NAME_TEXT_IDS = intArrayOf(
            MSG_NONE, // UNIT_STATUS_NONE
            0x514,    // UNIT_STATUS_POISON
            0x515,    // UNIT_STATUS_SLEEP
            0x516,    // UNIT_STATUS_SILENCED
            0x517,    // UNIT_STATUS_BERSERK
            0x51B,    // UNIT_STATUS_ATTACK
            0x51C,    // UNIT_STATUS_DEFENSE
            0x51D,    // UNIT_STATUS_CRIT
            0x51E,    // UNIT_STATUS_AVOID
            0x518,    // UNIT_STATUS_SICK
            0x519,    // UNIT_STATUS_RECOVER
            0x51A,    // UNIT_STATUS_PETRIFY
            0,        // UNIT_STATUS_12
            0x51A,    // UNIT_STATUS_13
        )

        private val EMPTY_FIELD = UnitListScreenField(0, 0, 0, 0)

        private fun supportPageFields(): Array<UnitListScreenField> = arrayOf(
            UnitListScreenField(UnitListSort.SORTKEY_1, 0x4E5, 20, 0x6E7),
            UnitListScreenField(31, 0x4FB, 74, 0x56A),
            EMPTY_FIELD,
            EMPTY_FIELD,
            EMPTY_FIELD,
            EMPTY_FIELD,
            EMPTY_FIELD,
            EMPTY_FIELD,
            EMPTY_FIELD,
        )

        /**
         * Column descriptor table (`gUnitListScreenFields[10][9]`, ROM `0x08A17C48`).
         */
        public val FIELDS: Array<Array<UnitListScreenField>> = arrayOf(
            // UNITLIST_PAGE_SOLOANIM (0)
            arrayOf(
                UnitListScreenField(UnitListSort.SORTKEY_1, 0x4E5, 20, 0x6E7),
                UnitListScreenField(2, 0x4E6, 64, 0x6E8),
                UnitListScreenField(14, 0x4F2, 136, 0x6EB),
                UnitListScreenField(32, 0x4FC, 192, 0x6F4),
                EMPTY_FIELD,
                EMPTY_FIELD,
                EMPTY_FIELD,
                EMPTY_FIELD,
                EMPTY_FIELD,
            ),
            // UNITLIST_PAGE_1 (1)
            arrayOf(
                UnitListScreenField(UnitListSort.SORTKEY_1, 0x4E5, 20, 0x6E7),
                UnitListScreenField(2, 0x4E6, 68, 0x6E8),
                UnitListScreenField(3, 0x4E7, 129, 0x542),
                UnitListScreenField(4, 0x4E8, 152, 0x543),
                UnitListScreenField(5, 0x4E9, 176, 0x544),
                UnitListScreenField(6, 0x4EA, 196, 0x6E9),
                EMPTY_FIELD,
                EMPTY_FIELD,
                EMPTY_FIELD,
            ),
            // UNITLIST_PAGE_2 (2)
            arrayOf(
                UnitListScreenField(UnitListSort.SORTKEY_1, 0x4E5, 20, 0x6E7),
                UnitListScreenField(UnitListSort.SORTKEY_7, 0x4EB, 64, 0x6EA),
                UnitListScreenField(8, 0x4EC, 91, 0x548),
                UnitListScreenField(9, 0x4ED, 113, 0x549),
                UnitListScreenField(10, 0x4EE, 136, 0x54A),
                UnitListScreenField(11, 0x4EF, 161, 0x54B),
                UnitListScreenField(12, 0x4F0, 184, 0x54C),
                UnitListScreenField(13, 0x4F1, 203, 0x551),
                EMPTY_FIELD,
            ),
            // UNITLIST_PAGE_3 (3)
            arrayOf(
                UnitListScreenField(UnitListSort.SORTKEY_1, 0x4E5, 20, 0x6E7),
                UnitListScreenField(14, 0x4F2, 80, 0x6EB),
                UnitListScreenField(15, 0x4F3, 135, 0x55C),
                UnitListScreenField(16, 0x4F4, 166, 0x55D),
                UnitListScreenField(17, 0x4F5, 200, 0x560),
                EMPTY_FIELD,
                EMPTY_FIELD,
                EMPTY_FIELD,
                EMPTY_FIELD,
            ),
            // UNITLIST_PAGE_4 (4)
            arrayOf(
                UnitListScreenField(UnitListSort.SORTKEY_1, 0x4E5, 20, 0x6E7),
                UnitListScreenField(18, 0x4F6, 68, 0x54D),
                UnitListScreenField(19, 0x4F7, 96, 0x54E),
                UnitListScreenField(20, 0x4F8, 123, 0x54F),
                UnitListScreenField(22, 0x4F9, 140, 0x550),
                UnitListScreenField(21, 0x4FA, 188, 0x6EC),
                EMPTY_FIELD,
                EMPTY_FIELD,
                EMPTY_FIELD,
            ),
            // UNITLIST_PAGE_WEXP (5)
            arrayOf(
                UnitListScreenField(UnitListSort.SORTKEY_1, 0x4E5, 20, 0x6E7),
                UnitListScreenField(23, 0, 76, 0x561),
                UnitListScreenField(24, 0, 92, 0x562),
                UnitListScreenField(25, 0, 108, 0x563),
                UnitListScreenField(26, 0, 124, 0x564),
                UnitListScreenField(27, 0, 140, 0x568),
                UnitListScreenField(28, 0, 156, 0x565),
                UnitListScreenField(29, 0, 172, 0x566),
                UnitListScreenField(30, 0, 188, 0x567),
            ),
            // UNITLIST_PAGE_SUPPORT + 0..3 (6..9)
            supportPageFields(),
            supportPageFields(),
            supportPageFields(),
            supportPageFields(),
        )
    }
}
