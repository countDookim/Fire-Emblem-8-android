package fe8.game.bm

import fe8.game.ui.Menu

/**
 * Unit `Item` menu (`gItemSelectMenuDef`) and item submenu (`gItemSubMenuDef`) callbacks
 * from `src/bmmenu.c` (`C14-item-p1`).
 */
public class UnitItemMenu(
    private val units: UnitTable,
    private val active: ActiveUnit,
    private val items: ItemInfo,
    private val loader: UnitLoader,
    private val chapterIndex: Int = 0,
) {
    /** Tilemap scratch buffers (`gUiTmScratchA` / `gUiTmScratchB`, 9x19 tiles = 171 entries). */
    public val scratchA: ShortArray = ShortArray(SCRATCH_W * SCRATCH_H)
    /** `scratchB`. */
    public val scratchB: ShortArray = ShortArray(SCRATCH_W * SCRATCH_H)

    /** Whether a submenu font override (`gItemSelectMenuFont`) is currently active. */
    public var subMenuFontActive: Boolean = false
        private set

    /** Hooks to external UI/proc subsystems outside `UnitItemMenu`. */
    public class Hooks {
        /** `resetIconGraphics`. */
        public var resetIconGraphics: () -> Unit = {}
        /** `loadIconPalettes`. */
        public var loadIconPalettes: (palId: Int) -> Unit = {}
        /** `resetTextFont`. */
        public var resetTextFont: () -> Unit = {}
        /** `setTextFontDefault`. */
        public var setTextFontDefault: () -> Unit = {}
        /** `initSubMenuTextFont`. */
        public var initSubMenuTextFont: (vramOffset: Int, tileIndex: Int, palIndex: Int) -> Unit =
            { _, _, _ -> }
        /** `startOrphanMenu`. */
        public var startOrphanMenu: (menuDefAddr: Int) -> Int = { 0 }
        /** `startMenuAt`. */
        public var startMenuAt: (menuDefAddr: Int, x: Int, y: Int, w: Int, h: Int, parentId: Int) -> Int =
            { _, _, _, _, _, _ -> 0 }
        /** `startFace`. */
        public var startFace: (slot: Int, fid: Int, x: Int, y: Int, disp: Int) -> Unit =
            { _, _, _, _, _ -> }
        /** `setFaceBlinkControlById`. */
        public var setFaceBlinkControlById: (slot: Int, control: Int) -> Unit = { _, _ -> }
        /** `forceMenuItemPanel`. */
        public var forceMenuItemPanel: (menuId: Int, unitId: Int, x: Int, y: Int) -> Unit =
            { _, _, _, _ -> }
        /** `updateMenuItemPanel`. */
        public var updateMenuItemPanel: (slot: Int) -> Unit = {}
        /** `weaponSelectMenuDraw`. */
        public var weaponSelectMenuDraw: (item: Int, xTile: Int, yTile: Int) -> Unit = { _, _, _ -> }
        /** `weaponSelectMenuIsAvailable`. */
        public var weaponSelectMenuIsAvailable: (number: Int) -> Int = { Menu.MENU_ENABLED }
        /** `canUnitUseItem`. */
        public var canUnitUseItem: (unitId: Int, item: Int) -> Boolean = { _, _ -> false }
        /** `drawItemMenuLine`. */
        public var drawItemMenuLine: (item: Int, isUsable: Boolean, xTile: Int, yTile: Int) -> Unit =
            { _, _, _, _ -> }
        /** `enableBg0Sync`. */
        public var enableBg0Sync: () -> Unit = {}
        /** `copyBg0RectTo`. */
        public var copyBg0RectTo: (srcOffset: Int, dst: ShortArray, w: Int, h: Int) -> Unit =
            { _, _, _, _ -> }
        /** `copyBg1RectTo`. */
        public var copyBg1RectTo: (srcOffset: Int, dst: ShortArray, w: Int, h: Int) -> Unit =
            { _, _, _, _ -> }
        /** `copyToBg0Rect`. */
        public var copyToBg0Rect: (src: ShortArray, dstOffset: Int, w: Int, h: Int) -> Unit =
            { _, _, _, _ -> }
        /** `copyToBg1Rect`. */
        public var copyToBg1Rect: (src: ShortArray, dstOffset: Int, w: Int, h: Int) -> Unit =
            { _, _, _, _ -> }
        /** `enableBg0Bg1Sync`. */
        public var enableBg0Bg1Sync: () -> Unit = {}
        /** `clearBg0Bg1`. */
        public var clearBg0Bg1: () -> Unit = {}
        /** `fillBg0Zero`. */
        public var fillBg0Zero: () -> Unit = {}
        /** `endAllMenus`. */
        public var endAllMenus: () -> Unit = {}
        /** `canUnitUseWeapon`. */
        public var canUnitUseWeapon: (unitId: Int, item: Int) -> Boolean = { _, _ -> false }
        /** `getItemCantUseMsgid`. */
        public var getItemCantUseMsgid: (unitId: Int, item: Int) -> Int = { _, _ -> 0 }
        /** `menuFrozenHelpBox`. */
        public var menuFrozenHelpBox: (menuId: Int, msgId: Int) -> Unit = { _, _ -> }
        /** `doItemUse`. */
        public var doItemUse: (unitId: Int, item: Int) -> Unit = { _, _ -> }
        /** `playSfx`. */
        public var playSfx: (songId: Int) -> Unit = {}
        /** `reopenItemSelectMenu`. */
        public var reopenItemSelectMenu: (menuId: Int) -> Int = { Menu.MENU_ENABLED }
        /** `afterDiscardItem`. */
        public var afterDiscardItem: (menuId: Int) -> Unit = {}
        /** `setMenuItemCurrent` (`proc->itemCurrent = index`). */
        public var setMenuItemCurrent: (menuId: Int, index: Int) -> Unit = { _, _ -> }
        /** `unitRemoveItem`. */
        public var unitRemoveItem: (unitId: Int, slot: Int) -> Unit = { _, _ -> }
    }

    /** Replaceable hooks for UI/proc/render operations. */
    public val hooks: Hooks = Hooks()

    /**
     * Ported from src/bmmenu.c: ItemCommandEffect
     *
     * Opens `gItemSelectMenuDef`, starts the active unit's face portrait at `(0xB0, 0x0C)` with
     * blink control `5`, and attaches `MenuItemPanel` at `(0x0F, 0x0B)`.
     */
    public fun itemCommandEffect(availability: Int): Int {
        if (availability != Menu.MENU_ENABLED) {
            return 0
        }
        hooks.resetIconGraphics()
        hooks.loadIconPalettes(4)
        hooks.resetTextFont()
        val procId = hooks.startOrphanMenu(G_ITEM_SELECT_MENU_DEF)
        val unitId = active.unitId
        val fid = loader.getUnitPortraitId(unitId, chapterIndex)
        hooks.startFace(0, fid, FACE_X, FACE_Y, FACE_DISP)
        hooks.setFaceBlinkControlById(0, FACE_BLINK)
        hooks.forceMenuItemPanel(procId, unitId, PANEL_X, PANEL_Y)
        return MENU_ACT_SKIPCURSOR or MENU_ACT_END or MENU_ACT_SND6A or MENU_ACT_CLEAR
    }

    /**
     * Ported from src/bmmenu.c: ItemSelectMenu_TextDraw
     *
     * Draws one row of `gItemSelectMenuDef`: weapons delegate to `WeaponSelectMenu_Draw`;
     * dance rings always render dimmed; other items render usable iff `CanUnitUseItem`.
     */
    public fun itemSelectMenuTextDraw(itemNumber: Int, xTile: Int, yTile: Int): Int {
        val unitId = active.unitId
        val item = readUnitItem(unitId, itemNumber)
        if ((items.getItemAttributes(item) and IA_WEAPON) != 0) {
            hooks.weaponSelectMenuDraw(item, xTile, yTile)
            return 0
        }
        val isUsable = if (items.getItemType(item) == ITYPE_DANCE) {
            false
        } else {
            hooks.canUnitUseItem(unitId, item)
        }
        hooks.drawItemMenuLine(item, isUsable, xTile, yTile)
        hooks.enableBg0Sync()
        return 0
    }

    /**
     * Ported from src/bmmenu.c: ItemSelectMenu_Usability
     *
     * Returns `MENU_NOTSHOWN` for an empty slot, else `MENU_ENABLED` if `CanUnitUseItem` holds,
     * else `MENU_DISABLED`. Preserves vanilla's ignored `WeaponSelectMenu_IsAvailable` call.
     */
    public fun itemSelectMenuUsability(number: Int): Int {
        val unitId = active.unitId
        val item = readUnitItem(unitId, number)
        if (item == 0) {
            return Menu.MENU_NOTSHOWN
        }
        if ((items.getItemAttributes(item) and IA_WEAPON) != 0) {
            hooks.weaponSelectMenuIsAvailable(number)
        }
        return if (hooks.canUnitUseItem(unitId, item)) Menu.MENU_ENABLED else Menu.MENU_DISABLED
    }

    /**
     * Ported from src/bmmenu.c: ItemSelectMenu_Effect
     *
     * Records `gActionData.itemSlotIndex`, snapshots the BG0/BG1 region via [sub80234AC],
     * and opens `gItemSubMenuDef` at `(xTile + 9, yTile - 1, w = 7, h = 0)`.
     */
    public fun itemSelectMenuEffect(
        itemNumber: Int,
        xTile: Int,
        yTile: Int,
        parentMenuId: Int,
    ): Int {
        active.action.itemSlotIndex = itemNumber
        val rx = xTile + 9
        val ry = yTile - 1
        sub80234AC(rx, ry)
        hooks.startMenuAt(G_ITEM_SUB_MENU_DEF, rx, ry, 7, 0, parentMenuId)
        return MENU_ACT_SND6A
    }

    /**
     * Ported from src/bmmenu.c: Menu_SwitchIn
     *
     * Refreshes the side item panel for the newly focused slot [itemNumber].
     */
    public fun menuSwitchIn(itemNumber: Int): Int {
        hooks.updateMenuItemPanel(itemNumber)
        return 0
    }

    /**
     * Ported from src/bmmenu.c: Menu_SwitchOut_DoNothing
     *
     * No-op switch-out callback used by `gItemSelectMenuDef`.
     */
    public fun menuSwitchOutDoNothing(): Int = 0

    /**
     * Ported from src/bmmenu.c: sub_80234AC
     *
     * Switches to the submenu text font (`VRAM + 0x4000`, tile `0x200`) and snapshots the
     * `9x19` tilemap rectangle at buffer offset `0x2B` into [scratchA] and [scratchB].
     */
    public fun sub80234AC(@Suppress("UNUSED_PARAMETER") x: Int, @Suppress("UNUSED_PARAMETER") y: Int) {
        subMenuFontActive = true
        hooks.initSubMenuTextFont(0x4000, 0x200, 0)
        hooks.copyBg0RectTo(SCRATCH_BG_OFFSET, scratchA, SCRATCH_W, SCRATCH_H)
        hooks.copyBg1RectTo(SCRATCH_BG_OFFSET, scratchB, SCRATCH_W, SCRATCH_H)
    }

    /**
     * Ported from src/bmmenu.c: ItemSubMenuEnd
     *
     * Restores the default text font when the item submenu closes.
     */
    public fun itemSubMenuEnd() {
        subMenuFontActive = false
        hooks.setTextFontDefault()
    }

    /**
     * Ported from src/bmmenu.c: ItemSubMenu_IsUseAvailable
     *
     * Hides `Use` for non-usable/staff/dance items and unusable weapons; otherwise enables iff
     * `CanUnitUseItem`.
     */
    public fun itemSubMenuIsUseAvailable(): Int {
        val unitId = active.unitId
        val item = readUnitItem(unitId, active.action.itemSlotIndex)
        if (items.getItemUseEffect(item) == 0) return Menu.MENU_NOTSHOWN
        val type = items.getItemType(item)
        if (type == ITYPE_STAFF || type == ITYPE_DANCE) return Menu.MENU_NOTSHOWN
        if ((items.getItemAttributes(item) and IA_WEAPON) != 0 &&
            !hooks.canUnitUseWeapon(unitId, item)
        ) {
            return Menu.MENU_NOTSHOWN
        }
        return if (hooks.canUnitUseItem(unitId, item)) Menu.MENU_ENABLED else Menu.MENU_DISABLED
    }

    /**
     * Ported from src/bmmenu.c: ItemSubMenu_IsEquipAvailable
     *
     * Shown only for weapons (`IA_WEAPON`); enabled iff `CanUnitUseWeapon`.
     */
    public fun itemSubMenuIsEquipAvailable(): Int {
        val unitId = active.unitId
        val item = readUnitItem(unitId, active.action.itemSlotIndex)
        if ((items.getItemAttributes(item) and IA_WEAPON) == 0) return Menu.MENU_NOTSHOWN
        return if (hooks.canUnitUseWeapon(unitId, item)) Menu.MENU_ENABLED else Menu.MENU_DISABLED
    }

    /**
     * Ported from src/bmmenu.c: ItemSubMenu_IsDiscardAvailable
     *
     * Disabled for `IA_UNSELLABLE` items, otherwise enabled.
     */
    public fun itemSubMenuIsDiscardAvailable(): Int {
        val item = readUnitItem(active.unitId, active.action.itemSlotIndex)
        return if ((items.getItemAttributes(item) and IA_UNSELLABLE) != 0) {
            Menu.MENU_DISABLED
        } else {
            Menu.MENU_ENABLED
        }
    }

    /**
     * Ported from src/bmmenu.c: ItemSubMenu_UseItem
     *
     * Shows a frozen help box on disabled rows; otherwise clears BG0/BG1, invokes `DoItemUse`,
     * plays `SONG_SE_SYS_WINDOW_SELECT1`, resets font, closes menus, and returns `0x21`.
     */
    public fun itemSubMenuUseItem(menuId: Int, availability: Int): Int {
        val unitId = active.unitId
        val item = readUnitItem(unitId, active.action.itemSlotIndex)
        if (availability == Menu.MENU_DISABLED) {
            hooks.menuFrozenHelpBox(menuId, hooks.getItemCantUseMsgid(unitId, item))
            return MENU_ACT_SND6B
        }
        hooks.clearBg0Bg1()
        hooks.doItemUse(unitId, item)
        hooks.playSfx(SONG_SE_SYS_WINDOW_SELECT1)
        subMenuFontActive = false
        hooks.setTextFontDefault()
        hooks.resetTextFont()
        hooks.endAllMenus()
        return MENU_ACT_SKIPCURSOR or MENU_ACT_ENDFACE
    }

    /**
     * Ported from src/bmmenu.c: ItemSubMenu_EquipItem
     *
     * Shows msg `0x84D` on disabled rows; otherwise moves the selected slot to index 0 via
     * `EquipUnitItemSlot` and reopens `gItemSelectMenuDef`.
     */
    public fun itemSubMenuEquipItem(menuId: Int, availability: Int): Int {
        if (availability == Menu.MENU_DISABLED) {
            hooks.menuFrozenHelpBox(menuId, MSG_CANT_EQUIP)
            return MENU_ACT_SND6B
        }
        items.equipUnitItemSlot(units.bytes, units.unitOffset(active.unitId), active.action.itemSlotIndex)
        return hooks.reopenItemSelectMenu(menuId)
    }

    /**
     * Transcribed from src/bmmenu.c: ItemSubMenu_DiscardItem
     * (not verified: no item-discard capture yet).
     *
     * Shows msg `0x84F` on disabled rows; otherwise opens the Yes/No confirmation submenu at
     * `(xTile + 3, yTile, w = 5, h = 0)`, sets `proc->itemCurrent = 1`, and returns
     * `MENU_ACT_SND6A | MENU_ACT_DOOM (0x44)`.
     */
    public fun itemSubMenuDiscardItem(
        menuId: Int,
        availability: Int,
        xTile: Int,
        yTile: Int,
    ): Int {
        if (availability == Menu.MENU_DISABLED) {
            hooks.menuFrozenHelpBox(menuId, MSG_CANT_DISCARD)
            return MENU_ACT_SND6B
        }
        val confirmProc = hooks.startMenuAt(
            G_ITEM_DISCARD_CONFIRM_MENU_DEF,
            xTile + 3,
            yTile,
            5,
            0,
            menuId,
        )
        hooks.setMenuItemCurrent(confirmProc, 1)
        return MENU_ACT_SND6A or MENU_ACT_DOOM
    }

    /**
     * Transcribed from src/bmmenu.c: MenuCommand_SelectYes
     * (not verified: no item-discard capture yet).
     *
     * Removes the selected item, clears BG0 when removing a non-zero slot, and delegates to
     * `sub_80235A8` via [Hooks.afterDiscardItem].
     */
    public fun menuCommandSelectYes(menuId: Int): Int {
        val slot = active.action.itemSlotIndex
        hooks.unitRemoveItem(active.unitId, slot)
        if (slot != 0) {
            hooks.fillBg0Zero()
        }
        hooks.afterDiscardItem(menuId)
        return MENU_ACT_SKIPCURSOR
    }

    /**
     * Transcribed from src/bmmenu.c: MenuCommand_SelectNo
     * (not verified: no item-discard capture yet).
     *
     * Restores the default font and the `9x19` BG0/BG1 snapshot saved by [sub80234AC].
     */
    public fun menuCommandSelectNo(): Int {
        subMenuFontActive = false
        hooks.setTextFontDefault()
        hooks.copyToBg0Rect(scratchA, SCRATCH_BG_OFFSET, SCRATCH_W, SCRATCH_H)
        hooks.copyToBg1Rect(scratchB, SCRATCH_BG_OFFSET, SCRATCH_W, SCRATCH_H)
        hooks.enableBg0Bg1Sync()
        return MENU_ACT_SKIPCURSOR or MENU_ACT_END or MENU_ACT_SND6B
    }

    private fun readUnitItem(unitId: Int, slot: Int): Int = units.item(unitId, slot)

    /** Constants for `UnitItemMenu`. */
    public companion object {
        /** `G_ITEM_SELECT_MENU_DEF`. */
        public const val G_ITEM_SELECT_MENU_DEF: Int = 0x0859D184
        /** `G_ITEM_SUB_MENU_DEF`. */
        public const val G_ITEM_SUB_MENU_DEF: Int = 0x0859D118
        /** `G_ITEM_DISCARD_CONFIRM_MENU_DEF`. */
        public const val G_ITEM_DISCARD_CONFIRM_MENU_DEF: Int = 0x0859D13C

        /** `MENU_ACT_SKIPCURSOR`. */
        public const val MENU_ACT_SKIPCURSOR: Int = 0x01
        /** `MENU_ACT_END`. */
        public const val MENU_ACT_END: Int = 0x02
        /** `MENU_ACT_SND6A`. */
        public const val MENU_ACT_SND6A: Int = 0x04
        /** `MENU_ACT_SND6B`. */
        public const val MENU_ACT_SND6B: Int = 0x08
        /** `MENU_ACT_CLEAR`. */
        public const val MENU_ACT_CLEAR: Int = 0x10
        /** `MENU_ACT_ENDFACE`. */
        public const val MENU_ACT_ENDFACE: Int = 0x20
        /** `MENU_ACT_DOOM`. */
        public const val MENU_ACT_DOOM: Int = 0x40

        /** `IA_WEAPON`. */
        public const val IA_WEAPON: Int = 0x00000001
        /** `IA_STAFF`. */
        public const val IA_STAFF: Int = 0x00000004
        /** `IA_UNSELLABLE`. */
        public const val IA_UNSELLABLE: Int = 0x00000010
        /** `ITYPE_STAFF`. */
        public const val ITYPE_STAFF: Int = 0x04
        /** `ITYPE_DANCE`. */
        public const val ITYPE_DANCE: Int = 0x0B

        /** `SONG_SE_SYS_WINDOW_SELECT1`. */
        public const val SONG_SE_SYS_WINDOW_SELECT1: Int = 0x6A
        /** `MSG_CANT_EQUIP`. */
        public const val MSG_CANT_EQUIP: Int = 0x84D
        /** `MSG_CANT_DISCARD`. */
        public const val MSG_CANT_DISCARD: Int = 0x84F

        /** `FACE_X`. */
        public const val FACE_X: Int = 0xB0
        /** `FACE_Y`. */
        public const val FACE_Y: Int = 0x0C
        /** `FACE_DISP`. */
        public const val FACE_DISP: Int = 2
        /** `FACE_BLINK`. */
        public const val FACE_BLINK: Int = 5
        /** `PANEL_X`. */
        public const val PANEL_X: Int = 0x0F
        /** `PANEL_Y`. */
        public const val PANEL_Y: Int = 0x0B

        /** `SCRATCH_BG_OFFSET`. */
        public const val SCRATCH_BG_OFFSET: Int = 0x2B
        /** `SCRATCH_W`. */
        public const val SCRATCH_W: Int = 9
        /** `SCRATCH_H`. */
        public const val SCRATCH_H: Int = 19
    }
}
