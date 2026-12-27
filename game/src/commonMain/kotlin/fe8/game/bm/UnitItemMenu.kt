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
    public val scratchB: ShortArray = ShortArray(SCRATCH_W * SCRATCH_H)

    /** Whether a submenu font override (`gItemSelectMenuFont`) is currently active. */
    public var subMenuFontActive: Boolean = false
        private set

    /** Hooks to external UI/proc subsystems outside `UnitItemMenu`. */
    public class Hooks {
        public var resetIconGraphics: () -> Unit = {}
        public var loadIconPalettes: (palId: Int) -> Unit = {}
        public var resetTextFont: () -> Unit = {}
        public var setTextFontDefault: () -> Unit = {}
        public var initSubMenuTextFont: (vramOffset: Int, tileIndex: Int, palIndex: Int) -> Unit =
            { _, _, _ -> }
        public var startOrphanMenu: (menuDefAddr: Int) -> Int = { 0 }
        public var startMenuAt: (menuDefAddr: Int, x: Int, y: Int, w: Int, h: Int, parentId: Int) -> Int =
            { _, _, _, _, _, _ -> 0 }
        public var startFace: (slot: Int, fid: Int, x: Int, y: Int, disp: Int) -> Unit =
            { _, _, _, _, _ -> }
        public var setFaceBlinkControlById: (slot: Int, control: Int) -> Unit = { _, _ -> }
        public var forceMenuItemPanel: (menuId: Int, unitId: Int, x: Int, y: Int) -> Unit =
            { _, _, _, _ -> }
        public var updateMenuItemPanel: (slot: Int) -> Unit = {}
        public var weaponSelectMenuDraw: (item: Int, xTile: Int, yTile: Int) -> Unit = { _, _, _ -> }
        public var weaponSelectMenuIsAvailable: (number: Int) -> Int = { Menu.MENU_ENABLED }
        public var canUnitUseItem: (unitId: Int, item: Int) -> Boolean = { _, _ -> false }
        public var drawItemMenuLine: (item: Int, isUsable: Boolean, xTile: Int, yTile: Int) -> Unit =
            { _, _, _, _ -> }
        public var enableBg0Sync: () -> Unit = {}
        public var copyBg0RectTo: (srcOffset: Int, dst: ShortArray, w: Int, h: Int) -> Unit =
            { _, _, _, _ -> }
        public var copyBg1RectTo: (srcOffset: Int, dst: ShortArray, w: Int, h: Int) -> Unit =
            { _, _, _, _ -> }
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

    private fun readUnitItem(unitId: Int, slot: Int): Int = units.item(unitId, slot)

    public companion object {
        public const val G_ITEM_SELECT_MENU_DEF: Int = 0x0859D184
        public const val G_ITEM_SUB_MENU_DEF: Int = 0x0859D118

        public const val MENU_ACT_SKIPCURSOR: Int = 0x01
        public const val MENU_ACT_END: Int = 0x02
        public const val MENU_ACT_SND6A: Int = 0x04
        public const val MENU_ACT_CLEAR: Int = 0x10

        public const val IA_WEAPON: Int = 0x00000001
        public const val ITYPE_DANCE: Int = 0x0B

        public const val FACE_X: Int = 0xB0
        public const val FACE_Y: Int = 0x0C
        public const val FACE_DISP: Int = 2
        public const val FACE_BLINK: Int = 5
        public const val PANEL_X: Int = 0x0F
        public const val PANEL_Y: Int = 0x0B

        public const val SCRATCH_BG_OFFSET: Int = 0x2B
        public const val SCRATCH_W: Int = 9
        public const val SCRATCH_H: Int = 19
    }
}
