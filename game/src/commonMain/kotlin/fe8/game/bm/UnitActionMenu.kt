package fe8.game.bm

import fe8.game.RomView
import fe8.game.bm.StructCodec.u16
import fe8.game.scene.IntConsumer
import fe8.game.scene.IntSupplier
import fe8.game.ui.Menu
import fe8.game.ui.UiFrame
import gbafe.proc.Proc
import gbafe.render.BgHardware
import gbafe.text.Text

/**
 * The unit action menu's item callbacks of src/bmmenu.c (the items of `gUnitActionMenuItems`,
 * src/menu_def.c) for the Prologue: the availability of the Attack (`AttackCommandUsability`),
 * Item (`ItemCommandUsability`), usability A commands (`ArenaCommandUsability`,
 * `ArmoryCommandUsability`, `AttackBallistaCommandUsability`, `ChestCommandUsability`,
 * `DanceCommandUsability`, `DoorCommandUsability`, `DropUsability`), usability B commands
 * (`ExitCommandUsability`, `GiveUsability`, `ItemSubMenu_IsTradeAvailable`,
 * `PickCommandUsability`, `PlayCommandUsability`, `RescueUsability`, `RideCommandUsability`),
 * usability C commands (`SecretShopCommandUsability`, `StaffCommandUsability`,
 * `StealCommandUsability`, `SummonCommandUsability`, `SupplyUsability`,
 * `SupportCommandUsability`, `TakeUsability`), usability D commands (`TalkCommandUsability`,
 * `UnitActionMenu_CanSeize`, `VendorCommandUsability`, `VisitCommandUsability`,
 * `YobimaCommandUsability`), and the effect of Wait (`EffectWait`).
 * [install] registers them in [Menu.callbacks] under the ROM addresses the `MenuItemDef`s
 * hold, together with a stand-in for the availability callback of any other command (none is left;
 * see [Hooks.unportedUsability]).
 *
 * It also holds the weapon select menu the Attack command opens (`gWeaponSelectMenuDef`): its
 * start, its availability, draw and switch-in callbacks, and its choice and cancel
 * ([weaponSelectMenuSelected], [itemMenuButtonBPressed]). The target selection a choice starts
 * is [Hooks.startAttackTargetSelection] (`NewTargetSelection`, [TargetSelection]).
 *
 * The unit acting is [active] (`gActiveUnit`, `gActionData`); unit fields are read from
 * [units]. The weapon rows are drawn with [Hooks.drawItemMenuLine] ([ItemMenuLine]).
 */
public class UnitActionMenu(
    private val units: UnitTable,
    private val active: ActiveUnit,
    private val items: ItemInfo,
    private val loader: UnitLoader,
    /** `gBmMapMovement` and `gBmMapRange`, which the range squares shown with the menu read. */
    private val map: BmMap,
    /** The weapon reach lookups of src/bmitem.c and the standing reach range of the unit. */
    private val range: AttackRange,
    /** The BG tilemaps that [weaponSelectMenuSelected] and [itemMenuButtonBPressed] clear. */
    private val hardware: BgHardware,
    /** The battle map state (`gBmSt`). */
    private val bmSt: BmSt = BmSt(),
    /** The play state (`gPlaySt`). */
    private val playSt: PlaySt = PlaySt(),
    /** The convoy (`gConvoyItemArray`), whose `HasConvoyAccess` the Supply command asks. */
    public val convoy: BmContainer = BmContainer(playSt = playSt),
) {
    /** `StartFace(slot, fid, x, y, disp)`. */
    public fun interface FaceStarter {
        /** Starts portrait [fid] in face slot [slot] at pixel ([x], [y]) with bits [disp]. */
        public fun start(slot: Int, fid: Int, x: Int, y: Int, disp: Int)
    }

    /** `SetFaceBlinkControlById(slot, control)`. */
    public fun interface BlinkSetter {
        /** Sets the blink kind [control] of the face in [slot]. */
        public fun set(slot: Int, control: Int)
    }

    /** `ForceMenuItemPanel(menu, unit, x, y)`. */
    public fun interface PanelStarter {
        /** Starts the panel as a child of [menu] for the unit with id [unit] at tile ([x], [y]). */
        public fun start(menu: Proc, unit: Int, x: Int, y: Int)
    }

    /**
     * Services outside the ported file: functions of other C files, and the branches of this
     * menu that the Prologue captures never reach.
     */
    public class Hooks {
        /**
         * `MakeTargetListForWeapon(unit, item)` then `GetSelectTargetCount()`
         * ([AttackTargets.makeTargetListForWeapon], [SelectTargets.getSelectTargetCount]): the
         * number of targets of [item] for the unit with id `unit`. The game wires it to them; a
         * test may answer without a map.
         */
        public var weaponTargetCount: (unit: Int, item: Int) -> Int = { _, _ ->
            error("MakeTargetListForWeapon is not ported")
        }

        /**
         * `IsPositionMagicSealed(x, y)` (bmunit.c, not ported): whether an enemy magic-sealing
         * unit reaches the tile.
         */
        public var isPositionMagicSealed: (x: Int, y: Int) -> Boolean = { _, _ -> false }

        /**
         * The availability (`MENU_ENABLED`, `MENU_DISABLED` or `MENU_NOTSHOWN`) of the unit menu
         * items whose `isAvailable` callbacks are not ported (every item but the ported ones and
         * Wait, whose callback is `MenuAlwaysEnabled`), given the `MenuItemDef` address and the
         * item number. With EP-33 every callback of `gUnitActionMenuItems` is ported, so
         * [install] never routes an item here; it stays for a menu def with other callbacks.
         */
        public var unportedUsability: (itemDef: Int, number: Int) -> Int = { _, _ ->
            error("unit menu item availability is not ported")
        }

        /**
         * `MakeDropTargetList(unit)` then `GetSelectTargetCount()` (src/bmtarget.c): the number
         * of valid adjacent tiles to drop the rescued unit.
         * Stand-in until EP-34a ports drop target lists.
         */
        public var dropTargetCount: (unit: Int) -> Int = { _ -> 0 }

        /**
         * `MakeTargetListForRefresh(unit)` then `GetSelectTargetCount()` (src/bmtarget.c): the
         * number of adjacent allies that can be danced or played for.
         * Stand-in until M6-H ports target lists for refresh.
         */
        public var refreshTargetCount: (unit: Int) -> Int = { _ -> 0 }

        /**
         * `CanUnitUseItem(unit, item)` (src/bmitemuse.c): whether the unit can use [item].
         * Wired in `PlayerPhaseWiring` to [ItemUse.canUnitUseItem].
         */
        public var canUnitUseItem: (unit: Int, item: Int) -> Boolean = { _, _ -> false }

        /**
         * `MakeTargetListForDoorAndBridges(unit, TERRAIN_DOOR)` then `GetSelectTargetCount()`
         * (src/bmtarget.c): the number of adjacent doors to open.
         * Wired in `PlayerPhaseWiring` to the live map terrain grid.
         */
        public var doorTargetCount: (unit: Int) -> Int = { _ -> 0 }

        /**
         * `CanUnitUseChestKeyItem(unit)` (src/bmitemuse.c): whether [unit] stands on a closed
         * chest. Wired in `PlayerPhaseWiring` to [DoorAndChestKey.canUnitUseChestKeyItem].
         */
        public var canUnitUseChestKeyItem: (unit: Int) -> Boolean = { _ -> false }

        /**
         * `GetAvailableTileEventCommand(x, y)`
         * ([fe8.game.event.EventInfos.getAvailableTileEventCommand]): the tile event command at
         * tile ([x], [y]), or 0 if none.
         */
        public var getAvailableTileEventCommand: (x: Int, y: Int) -> Int = { _, _ -> 0 }

        /**
         * `ArenaIsUnitAllowed(unit)` (src/bmarena.c): whether the unit may enter an arena.
         * Stand-in until M6-H ports arena checks.
         */
        public var arenaIsUnitAllowed: (unit: Int) -> Boolean = { _ -> false }

        /**
         * Usability of the ballista attack for a unit in a ballista: `GetTrapAt`, `IsBallista`,
         * `MakeTargetListForWeapon` and `GetBallistaItemUses`.
         * Stand-in until EP-12 ports ballista traps.
         */
        public var ballistaAttackUsability: (unit: Int, x: Int, y: Int) -> Int = { _, _, _ ->
            Menu.MENU_NOTSHOWN
        }

        /**
         * `MakeRescueTargetList(unit)` then `GetSelectTargetCount()` (src/bmtarget.c): the number
         * of adjacent units [unit] can rescue.
         * The game wires [MenuTargets.makeRescueTargetList] (EP-34a).
         */
        public var rescueTargetCount: (unit: Int) -> Int = { _ -> 0 }

        /**
         * `MakeGiveTargetList(unit)` then `GetSelectTargetCount()` (src/bmtarget.c): the number
         * of adjacent allies that can take the rescued unit from [unit].
         * Stand-in until EP-34a ports give target lists.
         */
        public var giveTargetCount: (unit: Int) -> Int = { _ -> 0 }

        /**
         * `MakeTradeTargetList(unit)` then `GetSelectTargetCount()` (src/bmtarget.c): the number
         * of adjacent allies [unit] can trade with.
         * The game wires [MenuTargets.makeTradeTargetList] (EP-34b).
         */
        public var tradeTargetCount: (unit: Int) -> Int = { _ -> 0 }

        /**
         * `MakeTargetListForPick(unit)` then `GetSelectTargetCount()` (src/bmtarget.c): the
         * number of adjacent locked doors and chests [unit] can pick.
         * Stand-in until M6-H ports pick target lists.
         */
        public var pickTargetCount: (unit: Int) -> Int = { _ -> 0 }

        /**
         * `GetTrapAt(x, y)` (src/bmtrick.c) then `trap->type`: the type of the trap at tile
         * ([x], [y]), or -1 if there is none.
         * The game wires `MapTraps.getTrapAt` (Transcribed, EP-36) in `Fe8Boot`.
         */
        public var trapTypeAt: (x: Int, y: Int) -> Int = { _, _ -> -1 }

        /**
         * `MakeTakeTargetList(unit)` then `GetSelectTargetCount()` (src/bmtarget.c): the number
         * of adjacent allies [unit] can take a rescued unit from.
         * The game wires [MenuTargets.makeTakeTargetList] (EP-34a).
         */
        public var takeTargetCount: (unit: Int) -> Int = { _ -> 0 }

        /**
         * `MakeTargetListForSupport(unit)` then `GetSelectTargetCount()` (src/bmtarget.c): the
         * number of adjacent allies [unit] can support with.
         * The game wires [MenuTargets.makeTargetListForSupport] (EP-34b).
         */
        public var supportTargetCount: (unit: Int) -> Int = { _ -> 0 }

        /**
         * `MakeTalkTargetList(unit)` then `GetSelectTargetCount()` (src/bmtarget.c): the number
         * of units [unit] can talk to.
         * The game wires [MenuTargets.makeTalkTargetList] (EP-34b).
         */
        public var talkTargetCount: (unit: Int) -> Int = { _ -> 0 }

        /**
         * `MakeTargetListForSteal(unit)` then `GetSelectTargetCount()` (src/bmtarget.c): the
         * number of adjacent enemies [unit] can steal from.
         * Wired in `PlayerPhaseWiring` to [StealMenu.makeTargetListForSteal].
         */
        public var stealTargetCount: (unit: Int) -> Int = { _ -> 0 }

        /**
         * `MakeTargetListForSummon(unit)` then `GetSelectTargetCount()` (src/bmtarget.c): the
         * number of tiles [unit] can summon on.
         * Stand-in until M6-H ports summon target lists.
         */
        public var summonTargetCount: (unit: Int) -> Int = { _ -> 0 }

        /**
         * `IsAdjacentForSupply(pid)` (src/bmmenu.c): whether the character [pid] stands on a
         * tile next to the active unit.
         * Stand-in until M6-H ports the convoy command.
         */
        public var isAdjacentForSupply: (pid: Int) -> Boolean = { _ -> false }

        /** `ResetIconGraphics`; the game wires [fe8.game.ui.ItemIcon.resetIconGraphics]. */
        public var resetIconGraphics: () -> Unit = {}

        /** `LoadIconPalettes(palId)`; the game wires [fe8.game.ui.ItemIcon.loadIconPalette]. */
        public var loadIconPalettes: IntConsumer = IntConsumer {}

        /** `gPlaySt.chapterIndex`, which `GetUnitPortraitId` reads. */
        public var chapterIndex: IntSupplier = IntSupplier { 0 }

        /** `StartFace(slot, fid, x, y, disp)` ([fe8.game.scene.TalkFace.startFace]). */
        public var startFace: FaceStarter = FaceStarter { _, _, _, _, _ -> }

        /**
         * `SetFaceBlinkControlById(slot, control)`
         * ([fe8.game.scene.TalkFace.setFaceBlinkControlById]).
         */
        public var setFaceBlinkControlById: BlinkSetter = BlinkSetter { _, _ -> }

        /**
         * `ForceMenuItemPanel(proc, unit, 0xF, 0xB)` ([MenuItemPanel.forceMenuItemPanel]): the item
         * panel at tile (15, 11), beside the weapon list, a child of the menu proc, for the unit
         * with id `unit`.
         */
        public var forceMenuItemPanel: PanelStarter = PanelStarter { _, _, _, _ -> }

        /**
         * `UpdateMenuItemPanel(slot)` ([MenuItemPanel.updateMenuItemPanel]): shows item slot `slot`
         * in the panel.
         */
        public var updateMenuItemPanel: IntConsumer = IntConsumer {}

        /**
         * `DrawItemMenuLine(text, item, isUsable, gBG0TilemapBuffer + offset)`: the icon, name
         * and uses of one weapon row ([ItemMenuLine.drawItemMenuLine]).
         */
        public var drawItemMenuLine: ItemLineDrawer = ItemLineDrawer { _, _, _, _ -> }

        /**
         * `MakeTargetListForWeapon(unit, item)` ([AttackTargets.makeTargetListForWeapon]): the
         * target list of the equipped weapon, for the unit with id `unit`.
         */
        public var makeTargetListForWeapon: (unit: Int, item: Int) -> Unit = { _, _ ->
            error("MakeTargetListForWeapon is not ported")
        }

        /**
         * `NewTargetSelection(&gSelectInfo_Attack)`: starts the cursor that picks the attack
         * target. The game wires [TargetSelection.newTargetSelection] with the attack select
         * handlers (`AttackMapSelect_*`, [AttackMapSelect]); the default does nothing.
         */
        public var startAttackTargetSelection: () -> Unit = {}

        /**
         * `ResetTextFont()` ([gbafe.text.TextSystem.resetTextFont]): resets the active font's
         * tile counter and special-character state before the unit menu's text is drawn again.
         * The default does nothing; the game wires it to the text system.
         */
        public var resetTextFont: () -> Unit = {}

        /**
         * `gBmSt.cursorTarget.x - gBmSt.camera.x`: the cursor's screen x in pixels, which
         * decides the side the unit menu reopens on (`ItemMenu_ButtonBPressed`).
         */
        public var cursorScreenX: () -> Int = { 0 }

        /**
         * `DisplayMoveRangeGraphics(flags)` with `LIMITVIEW_*` flags; the game wires
         * [RangeSquaresProc].
         */
        public var displayMoveRangeGraphics: IntConsumer = IntConsumer {}

        /** `HideMoveRangeGraphics()`; the game wires [RangeSquaresProc]. */
        public var hideMoveRangeGraphics: () -> Unit = {}

        /**
         * `MenuFrozenHelpBox(menu, 0x858)`: the help box of message 0x858 (no ballista ammo left)
         * that a disabled (`MENU_DISABLED`) Attack opens (not verified: no capture has it; not
         * ported).
         */
        public var ballistaAmmoHelp: () -> Unit = { error("MenuFrozenHelpBox is not ported") }

        /**
         * `StartUnitBallistaSelect(menu, menuItem)`: opens the ballista range menu
         * (`gBallistaRangeMenuDef`) when the unit is in a ballista (not verified: no capture has
         * a ballista unit; not ported). Returns the menu actions (`MENU_ACT_*`).
         */
        public var startUnitBallistaSelect: () -> Int = {
            error("StartUnitBallistaSelect is not ported")
        }

        /** `StartItemHelpBox(x, y, item)` ([fe8.game.ui.HelpBox.startItemHelpBox]). */
        public var startItemHelpBox: (x: Int, y: Int, item: Int) -> Unit = { _, _, _ -> }

        /** `ItemCommandEffect` (`M6-H`, [UnitItemMenu.itemCommandEffect]). */
        public var onItemCommand: ((menu: Menu.MenuProc, item: Menu.MenuItemProc) -> Int)? = null

        /** `TradeCommandEffect` (`M6-H`, [TradeMenu.tradeCommandEffect]). */
        public var onTradeCommand: ((menu: Menu.MenuProc, item: Menu.MenuItemProc) -> Int)? = null

        /** `RescueEffect` (`M6-H`, [RescueActions.rescueEffect]). */
        public var onRescueCommand: ((menu: Menu.MenuProc, item: Menu.MenuItemProc) -> Int)? = null

        /** `DropEffect` (`M6-H`, [RescueActions.dropEffect]). */
        public var onDropCommand: ((menu: Menu.MenuProc, item: Menu.MenuItemProc) -> Int)? = null

        /** `TakeEffect` (`M6-H`, [TakeGiveActions.takeEffect]). */
        public var onTakeCommand: ((menu: Menu.MenuProc, item: Menu.MenuItemProc) -> Int)? = null

        /** `GiveEffect` (`M6-H`, [TakeGiveActions.giveEffect]). */
        public var onGiveCommand: ((menu: Menu.MenuProc, item: Menu.MenuItemProc) -> Int)? = null

        /** `UnitActionMenu_Seize` (`M6-H`, [SeizeAction.unitActionMenuSeize]). */
        public var onSeizeCommand: ((menu: Menu.MenuProc, item: Menu.MenuItemProc) -> Int)? = null

        /** `VisitCommandEffect` (`M6-H`, [VisitAction.visitCommandEffect]). */
        public var onVisitCommand: ((menu: Menu.MenuProc, item: Menu.MenuItemProc) -> Int)? = null

        /** `StaffCommandEffect` (`M6-H`, [HealStaff.staffCommandEffect]). */
        public var onStaffCommand: ((menu: Menu.MenuProc, item: Menu.MenuItemProc) -> Int)? = null

        /** `StaffCommandRange` (`M6-H`). */
        public var onStaffRange: ((menu: Menu.MenuProc, item: Menu.MenuItemProc) -> Int)? = null

        /** `HideMoveRangeGraphicsWrapper2` (`M6-H`). */
        public var onHideStaffRange: ((menu: Menu.MenuProc, item: Menu.MenuItemProc) -> Int)? = null

        /** `TalkCommandEffect` (`M6-H`, [TalkRecruit.talkCommandEffect]). */
        public var onTalkCommand: ((menu: Menu.MenuProc, item: Menu.MenuItemProc) -> Int)? = null

        /** `DoorCommandEffect` (`M6-H`, [DoorAndChestKey.doorCommandEffect]). */
        public var onDoorCommand: ((menu: Menu.MenuProc, item: Menu.MenuItemProc) -> Int)? = null

        /** `ChestCommandEffect` (`M6-H`, [DoorAndChestKey.chestCommandEffect]). */
        public var onChestCommand: ((menu: Menu.MenuProc, item: Menu.MenuItemProc) -> Int)? = null

        /** `ArmoryCommandEffect` (`M6-H`, [MapShop.armoryCommandEffect]). */
        public var onArmoryCommand: ((menu: Menu.MenuProc, item: Menu.MenuItemProc) -> Int)? = null

        /** `VendorCommandEffect` (`M6-H`). */
        public var onVendorCommand: ((menu: Menu.MenuProc, item: Menu.MenuItemProc) -> Int)? = null

        /** `StealCommandEffect` (`M6-H`, [StealMenu.stealCommandEffect]). */
        public var onStealCommand: ((menu: Menu.MenuProc, item: Menu.MenuItemProc) -> Int)? = null
    }

    /** Draws one weapon row of the weapon select menu: [Hooks.drawItemMenuLine]. */
    public fun interface ItemLineDrawer {
        /**
         * Draws [item] (usable or not, [isUsable]) with [text] at tile offset [tilemapOffset] of
         * the BG 0 tilemap.
         */
        public fun draw(text: Text, item: Int, isUsable: Boolean, tilemapOffset: Int)
    }

    /** Services outside the ported file. */
    public val hooks: Hooks = Hooks()

    private lateinit var menus: Menu

    /** The ROM holding `gSummonConfig`, set by [install]. */
    private var summonConfigRom: RomView? = null

    /**
     * Registers the callbacks of the unit action menu and the weapon select menu in [menu]:
     * the real ones of this class, and for every `isAvailable` callback of
     * `gUnitActionMenuItems` that is not `MenuAlwaysEnabled` one that answers
     * [Hooks.unportedUsability]. The ported callbacks are registered after those, so they take
     * precedence.
     */
    public fun install(menu: Menu, rom: RomView) {
        menus = menu
        summonConfigRom = rom
        // `MenuDef.menuItems` (+0x08); the list ends at an item whose `isAvailable` (+0x0C) is 0.
        val itemDefs = rom.u32(Menu.UNIT_ACTION_MENU_DEF + 8)
        var i = 0
        while (rom.u32(itemDefs + ITEM_DEF_SIZE * i + 0xC) != 0) {
            val usability = rom.u32(itemDefs + ITEM_DEF_SIZE * i + 0xC)
            if (usability != Menu.MENU_ALWAYS_ENABLED) {
                menu.callbacks[usability] = Menu.MenuFunc { _, _, itemDef, number ->
                    hooks.unportedUsability(itemDef, number)
                }
            }
            i++
        }
        menu.callbacks[ATTACK_COMMAND_USABILITY] =
            Menu.MenuFunc { _, _, itemDef, number -> attackCommandUsability(itemDef, number) }
        menu.callbacks[ITEM_COMMAND_USABILITY] =
            Menu.MenuFunc { _, _, itemDef, number -> itemCommandUsability(itemDef, number) }
        menu.callbacks[ARENA_COMMAND_USABILITY] =
            Menu.MenuFunc { _, _, itemDef, number -> arenaCommandUsability(itemDef, number) }
        menu.callbacks[ARMORY_COMMAND_USABILITY] =
            Menu.MenuFunc { _, _, itemDef, number -> armoryCommandUsability(itemDef, number) }
        menu.callbacks[ATTACK_BALLISTA_COMMAND_USABILITY] =
            Menu.MenuFunc { _, _, itemDef, number ->
                attackBallistaCommandUsability(itemDef, number)
            }
        menu.callbacks[CHEST_COMMAND_USABILITY] =
            Menu.MenuFunc { _, _, itemDef, number -> chestCommandUsability(itemDef, number) }
        menu.callbacks[DANCE_COMMAND_USABILITY] =
            Menu.MenuFunc { _, _, itemDef, number -> danceCommandUsability(itemDef, number) }
        menu.callbacks[DOOR_COMMAND_USABILITY] =
            Menu.MenuFunc { _, _, itemDef, number -> doorCommandUsability(itemDef, number) }
        menu.callbacks[DROP_USABILITY] =
            Menu.MenuFunc { _, _, itemDef, number -> dropUsability(itemDef, number) }
        menu.callbacks[EXIT_COMMAND_USABILITY] =
            Menu.MenuFunc { _, _, itemDef, number -> exitCommandUsability(itemDef, number) }
        menu.callbacks[GIVE_USABILITY] =
            Menu.MenuFunc { _, _, itemDef, number -> giveUsability(itemDef, number) }
        menu.callbacks[ITEM_SUB_MENU_IS_TRADE_AVAILABLE] =
            Menu.MenuFunc { _, _, itemDef, number ->
                itemSubMenuIsTradeAvailable(itemDef, number)
            }
        menu.callbacks[PICK_COMMAND_USABILITY] =
            Menu.MenuFunc { _, _, itemDef, number -> pickCommandUsability(itemDef, number) }
        menu.callbacks[PLAY_COMMAND_USABILITY] =
            Menu.MenuFunc { _, _, itemDef, number -> playCommandUsability(itemDef, number) }
        menu.callbacks[RESCUE_USABILITY] =
            Menu.MenuFunc { _, _, itemDef, number -> rescueUsability(itemDef, number) }
        menu.callbacks[RIDE_COMMAND_USABILITY] =
            Menu.MenuFunc { _, _, itemDef, number -> rideCommandUsability(itemDef, number) }
        menu.callbacks[SECRET_SHOP_COMMAND_USABILITY] =
            Menu.MenuFunc { _, _, itemDef, number ->
                secretShopCommandUsability(itemDef, number)
            }
        menu.callbacks[STAFF_COMMAND_USABILITY] =
            Menu.MenuFunc { _, _, itemDef, number -> staffCommandUsability(itemDef, number) }
        menu.callbacks[STEAL_COMMAND_USABILITY] =
            Menu.MenuFunc { _, _, itemDef, number -> stealCommandUsability(itemDef, number) }
        menu.callbacks[SUMMON_COMMAND_USABILITY] =
            Menu.MenuFunc { _, _, itemDef, number -> summonCommandUsability(itemDef, number) }
        menu.callbacks[SUPPLY_USABILITY] =
            Menu.MenuFunc { _, _, itemDef, number -> supplyUsability(itemDef, number) }
        menu.callbacks[SUPPORT_COMMAND_USABILITY] =
            Menu.MenuFunc { _, _, itemDef, number -> supportCommandUsability(itemDef, number) }
        menu.callbacks[TAKE_USABILITY] =
            Menu.MenuFunc { _, _, itemDef, number -> takeUsability(itemDef, number) }
        menu.callbacks[UNIT_ACTION_MENU_CAN_SEIZE] =
            Menu.MenuFunc { _, _, itemDef, number -> unitActionMenuCanSeize(itemDef, number) }
        menu.callbacks[VENDOR_COMMAND_USABILITY] =
            Menu.MenuFunc { _, _, itemDef, number -> vendorCommandUsability(itemDef, number) }
        menu.callbacks[TALK_COMMAND_USABILITY] =
            Menu.MenuFunc { _, _, itemDef, number -> talkCommandUsability(itemDef, number) }
        menu.callbacks[VISIT_COMMAND_USABILITY] =
            Menu.MenuFunc { _, _, itemDef, number -> visitCommandUsability(itemDef, number) }
        menu.callbacks[YOBIMA_COMMAND_USABILITY] =
            Menu.MenuFunc { _, _, itemDef, number -> yobimaCommandUsability(itemDef, number) }
        menu.callbacks[EFFECT_WAIT] = Menu.MenuFunc { m, item, _, _ -> effectWait(m!!, item!!) }
        menu.callbacks[UNIT_ACTION_MENU_ATTACK] =
            Menu.MenuFunc { m, item, _, _ -> unitActionMenuAttack(m!!, item!!) }
        menu.callbacks[DISPLAY_UNIT_STANDING_ATTACK_RANGE] =
            Menu.MenuFunc { m, item, _, _ -> displayUnitStandingAttackRange(m!!, item!!) }
        menu.callbacks[HIDE_MOVE_RANGE_GRAPHICS_WRAPPER] =
            Menu.MenuFunc { m, item, _, _ -> hideMoveRangeGraphicsWrapper(m!!, item!!) }
        menu.callbacks[WEAPON_SELECT_MENU_IS_AVAILABLE] =
            Menu.MenuFunc { _, _, itemDef, number -> weaponSelectMenuIsAvailable(itemDef, number) }
        menu.callbacks[WEAPON_SELECT_MENU_DRAW] =
            Menu.MenuFunc { m, item, _, _ -> weaponSelectMenuDraw(m!!, item!!) }
        menu.callbacks[WEAPON_SELECT_MENU_SWITCH_IN] =
            Menu.MenuFunc { m, item, _, _ -> weaponSelectMenuSwitchIn(m!!, item!!) }
        menu.callbacks[WEAPON_SELECT_MENU_SELECTED] =
            Menu.MenuFunc { m, item, _, _ -> weaponSelectMenuSelected(m!!, item!!) }
        menu.callbacks[BALLISTA_RANGE_MENU_SWITCH_OUT] =
            Menu.MenuFunc { m, item, _, _ -> ballistaRangeMenuSwitchOut(m!!, item!!) }
        menu.callbacks[ITEM_MENU_BUTTON_B_PRESSED] =
            Menu.MenuFunc { m, item, _, _ -> itemMenuButtonBPressed(m!!, item!!) }
        menu.callbacks[CONVOY_MENU_HELP_BOX] =
            Menu.MenuFunc { m, item, _, _ -> convoyMenuHelpBox(m!!, item!!) }
        hooks.onItemCommand?.let { cb ->
            menu.callbacks[ITEM_COMMAND_EFFECT] = Menu.MenuFunc { m, item, _, _ -> cb(m!!, item!!) }
        }
        hooks.onTradeCommand?.let { cb ->
            menu.callbacks[TRADE_COMMAND_EFFECT] = Menu.MenuFunc { m, item, _, _ -> cb(m!!, item!!) }
        }
        hooks.onRescueCommand?.let { cb ->
            menu.callbacks[RESCUE_EFFECT] = Menu.MenuFunc { m, item, _, _ -> cb(m!!, item!!) }
        }
        hooks.onDropCommand?.let { cb ->
            menu.callbacks[DROP_EFFECT] = Menu.MenuFunc { m, item, _, _ -> cb(m!!, item!!) }
        }
        hooks.onTakeCommand?.let { cb ->
            menu.callbacks[TAKE_EFFECT] = Menu.MenuFunc { m, item, _, _ -> cb(m!!, item!!) }
        }
        hooks.onGiveCommand?.let { cb ->
            menu.callbacks[GIVE_EFFECT] = Menu.MenuFunc { m, item, _, _ -> cb(m!!, item!!) }
        }
        hooks.onSeizeCommand?.let { cb ->
            menu.callbacks[UNIT_ACTION_MENU_SEIZE] = Menu.MenuFunc { m, item, _, _ -> cb(m!!, item!!) }
        }
        hooks.onVisitCommand?.let { cb ->
            menu.callbacks[VISIT_COMMAND_EFFECT] = Menu.MenuFunc { m, item, _, _ -> cb(m!!, item!!) }
        }
        hooks.onStaffCommand?.let { cb ->
            menu.callbacks[STAFF_COMMAND_EFFECT] = Menu.MenuFunc { m, item, _, _ -> cb(m!!, item!!) }
        }
        hooks.onStaffRange?.let { cb ->
            menu.callbacks[STAFF_COMMAND_RANGE] = Menu.MenuFunc { m, item, _, _ -> cb(m!!, item!!) }
        }
        hooks.onHideStaffRange?.let { cb ->
            menu.callbacks[HIDE_MOVE_RANGE_GRAPHICS_WRAPPER_2] =
                Menu.MenuFunc { m, item, _, _ -> cb(m!!, item!!) }
        }
        hooks.onTalkCommand?.let { cb ->
            menu.callbacks[TALK_COMMAND_EFFECT] = Menu.MenuFunc { m, item, _, _ -> cb(m!!, item!!) }
        }
        hooks.onDoorCommand?.let { cb ->
            menu.callbacks[DOOR_COMMAND_EFFECT] = Menu.MenuFunc { m, item, _, _ -> cb(m!!, item!!) }
        }
        hooks.onChestCommand?.let { cb ->
            menu.callbacks[CHEST_COMMAND_EFFECT] = Menu.MenuFunc { m, item, _, _ -> cb(m!!, item!!) }
        }
        hooks.onArmoryCommand?.let { cb ->
            menu.callbacks[ARMORY_COMMAND_EFFECT] = Menu.MenuFunc { m, item, _, _ -> cb(m!!, item!!) }
        }
        hooks.onVendorCommand?.let { cb ->
            menu.callbacks[VENDOR_COMMAND_EFFECT] = Menu.MenuFunc { m, item, _, _ -> cb(m!!, item!!) }
        }
        hooks.onStealCommand?.let { cb ->
            menu.callbacks[STEAL_COMMAND_EFFECT] = Menu.MenuFunc { m, item, _, _ -> cb(m!!, item!!) }
        }
    }

    /**
     * Ported from src/bmmenu.c: EffectWait
     *
     * Chooses the Wait command: sets `gActionData.unitActionType` to `UNIT_ACTION_WAIT` and
     * returns `MENU_ACT_SKIPCURSOR | MENU_ACT_END | MENU_ACT_SND6A | MENU_ACT_CLEAR` (keep the
     * cursor, end the menu, play the select sound, clear the menu BGs).
     */
    public fun effectWait(menu: Menu.MenuProc, menuItem: Menu.MenuItemProc): Int {
        active.action.unitActionType = UNIT_ACTION_WAIT

        return Menu.MENU_ACT_SKIPCURSOR or Menu.MENU_ACT_END or Menu.MENU_ACT_SND6A or
            Menu.MENU_ACT_CLEAR
    }

    /**
     * Ported from src/bmmenu.c: ItemCommandUsability
     *
     * The Item command is `MENU_NOTSHOWN` once the unit has moved (`US_HAS_MOVED`), for a
     * `CLASS_PHANTOM`, or when its first item slot is empty; else `MENU_ENABLED`. The moved
     * and Phantom branches are (not verified: the captured unit has neither).
     */
    public fun itemCommandUsability(def: Int, number: Int): Int {
        val o = units.unitOffset(active.unit)

        if (units.state(active.unit) and US_HAS_MOVED != 0) return Menu.MENU_NOTSHOWN

        if (units.classId(active.unit) == CLASS_PHANTOM) return Menu.MENU_NOTSHOWN

        if (u16(units.bytes, o + OFF_ITEMS) == 0) return Menu.MENU_NOTSHOWN

        return Menu.MENU_ENABLED
    }

    /**
     * Ported from src/bmmenu.c: AttackCommandUsability
     *
     * The Attack command is `MENU_ENABLED` when the unit has not moved (`US_HAS_MOVED`), is not
     * in a ballista (`US_IN_BALLISTA`, whose command is `AttackBallistaCommandUsability`), and
     * has a weapon it can use now ([canUnitUseWeaponNow]) with at least one target in reach
     * ([Hooks.weaponTargetCount]); else `MENU_NOTSHOWN`. The moved and ballista branches are
     * (not verified: the captured unit has neither).
     */
    public fun attackCommandUsability(def: Int, number: Int): Int {
        val o = units.unitOffset(active.unit)

        if (units.state(active.unit) and US_HAS_MOVED != 0) return Menu.MENU_NOTSHOWN

        if (units.state(active.unit) and US_IN_BALLISTA != 0) return Menu.MENU_NOTSHOWN

        for (i in 0 until UnitLoader.UNIT_ITEM_COUNT) {
            val item = u16(units.bytes, o + OFF_ITEMS + 2 * i)

            if (item == 0) break

            if (items.getItemAttributes(item) and ItemInfo.IA_WEAPON == 0) continue

            if (!canUnitUseWeaponNow(o, item)) continue

            if (hooks.weaponTargetCount(active.unit, item) == 0) continue

            return Menu.MENU_ENABLED
        }

        return Menu.MENU_NOTSHOWN
    }

    /**
     * Ported from src/bmmenu.c: DropUsability
     *
     * The Drop command is `MENU_NOTSHOWN` if the unit has moved (`US_HAS_MOVED`), is not
     * rescuing another unit (`US_RESCUING`), or has no adjacent valid drop target tile
     * ([Hooks.dropTargetCount]). Otherwise returns `MENU_ENABLED`.
     * At f4181, the active unit has not moved and is not rescuing, returning `MENU_NOTSHOWN` on
     * `US_RESCUING`. The moved and rescuing branches are unexercised at f4181.
     */
    public fun dropUsability(def: Int, number: Int): Int {
        if (units.state(active.unit) and US_HAS_MOVED != 0) return Menu.MENU_NOTSHOWN

        if (units.state(active.unit) and UnitTable.US_RESCUING == 0) return Menu.MENU_NOTSHOWN

        if (hooks.dropTargetCount(active.unit) == 0) return Menu.MENU_NOTSHOWN

        return Menu.MENU_ENABLED
    }

    /**
     * Ported from src/bmmenu.c: DanceCommandUsability
     *
     * The Dance command is `MENU_NOTSHOWN` if the unit lacks the `CA_DANCE` character or class
     * attribute. Otherwise sets `gBmSt.um_tmp_item` to `ITEM_DANCE` and delegates to [sub80230F0].
     * At f4181, the active unit lacks `CA_DANCE`, returning `MENU_NOTSHOWN`. The `CA_DANCE` branch
     * and [sub80230F0] are unexercised at f4181.
     */
    public fun danceCommandUsability(def: Int, number: Int): Int {
        if (units.cAttributes(active.unit) and CA_DANCE == 0) return Menu.MENU_NOTSHOWN

        bmSt.umTmpItem = ITEM_DANCE

        return sub80230F0(def)
    }

    /**
     * Transcribed from src/bmmenu.c: sub_80230F0 (not verified: no dancer or bard at f4181)
     *
     * Common usability check for Play and Dance: `MENU_NOTSHOWN` if the unit has moved
     * (`US_HAS_MOVED`), `MENU_ENABLED` if an adjacent refreshed target exists
     * ([Hooks.refreshTargetCount]) or if the unit carries a usable dance/ring item
     * (`ITYPE_DANCE`, [Hooks.canUnitUseItem]), else `MENU_NOTSHOWN`.
     */
    internal fun sub80230F0(def: Int): Int {
        if (units.state(active.unit) and US_HAS_MOVED != 0) return Menu.MENU_NOTSHOWN

        if (hooks.refreshTargetCount(active.unit) != 0) return Menu.MENU_ENABLED

        val o = units.unitOffset(active.unit)
        for (i in 0 until UnitLoader.UNIT_ITEM_COUNT) {
            val item = u16(units.bytes, o + OFF_ITEMS + 2 * i)
            if (item == 0) break

            if (items.getItemType(item) != ITYPE_DANCE) continue

            if (!hooks.canUnitUseItem(active.unit, item)) continue

            return Menu.MENU_ENABLED
        }

        return Menu.MENU_NOTSHOWN
    }

    /**
     * Ported from src/bmmenu.c: DoorCommandUsability
     *
     * The Door command is `MENU_NOTSHOWN` if the unit has moved (`US_HAS_MOVED`) or lacks a
     * key item usable on a door ([UnitTable.getUnitKeyItemSlotForTerrain]), or if no door target
     * is adjacent ([Hooks.doorTargetCount]). Otherwise returns `MENU_ENABLED`.
     * At f4181, the active unit has not moved and holds no door key or lockpick, returning
     * `MENU_NOTSHOWN` from the key check. The moved and positive key/target branches are
     * unexercised at f4181.
     */
    public fun doorCommandUsability(def: Int, number: Int): Int {
        if (units.state(active.unit) and US_HAS_MOVED != 0) return Menu.MENU_NOTSHOWN

        if (units.getUnitKeyItemSlotForTerrain(active.unit, UnitTable.TERRAIN_DOOR) < 0) {
            return Menu.MENU_NOTSHOWN
        }

        return if (hooks.doorTargetCount(active.unit) != 0) {
            Menu.MENU_ENABLED
        } else {
            Menu.MENU_NOTSHOWN
        }
    }

    /**
     * Ported from src/bmmenu.c: ChestCommandUsability
     *
     * The Chest command is `MENU_NOTSHOWN` if the unit has moved (`US_HAS_MOVED`) or lacks a
     * key item usable on a chest ([UnitTable.getUnitKeyItemSlotForTerrain]), or if the unit
     * cannot use a chest key at its tile ([Hooks.canUnitUseChestKeyItem]). Otherwise returns
     * `MENU_ENABLED`.
     * At f4181, the active unit has not moved and holds no chest key or lockpick, returning
     * `MENU_NOTSHOWN` from the key check. The moved and positive key/tile branches are
     * unexercised at f4181.
     */
    public fun chestCommandUsability(def: Int, number: Int): Int {
        if (units.state(active.unit) and US_HAS_MOVED != 0) return Menu.MENU_NOTSHOWN

        if (units.getUnitKeyItemSlotForTerrain(active.unit, UnitTable.TERRAIN_CHEST_FULL) < 0) {
            return Menu.MENU_NOTSHOWN
        }

        return if (hooks.canUnitUseChestKeyItem(active.unit)) {
            Menu.MENU_ENABLED
        } else {
            Menu.MENU_NOTSHOWN
        }
    }

    /**
     * Ported from src/bmmenu.c: ArmoryCommandUsability
     *
     * The Armory command is `MENU_NOTSHOWN` for a phantom (`CLASS_PHANTOM`), when the unit has
     * moved (`US_HAS_MOVED`), or when the current tile lacks an armory event command
     * (`TILE_COMMAND_ARMORY`, [Hooks.getAvailableTileEventCommand]). Otherwise returns
     * `MENU_ENABLED`.
     * At f4181, the active unit has not moved, is not a phantom, and tile (8,6) has no tile event,
     * returning `MENU_NOTSHOWN` from the tile event check. The moved, phantom and armory branches
     * are unexercised at f4181.
     */
    public fun armoryCommandUsability(def: Int, number: Int): Int {
        if (units.classId(active.unit) == CLASS_PHANTOM) return Menu.MENU_NOTSHOWN

        if (units.state(active.unit) and US_HAS_MOVED != 0) return Menu.MENU_NOTSHOWN

        return if (hooks.getAvailableTileEventCommand(
                units.xPos(active.unit),
                units.yPos(active.unit),
            ) == TILE_COMMAND_ARMORY
        ) {
            Menu.MENU_ENABLED
        } else {
            Menu.MENU_NOTSHOWN
        }
    }

    /**
     * Ported from src/bmmenu.c: ArenaCommandUsability
     *
     * The Arena command is `MENU_NOTSHOWN` for a phantom (`CLASS_PHANTOM`), when the unit has
     * moved (`US_HAS_MOVED`), or when the tile terrain is not an arena (`TERRAIN_ARENA_REGULAR`).
     * If on an arena tile, returns `MENU_ENABLED` if the unit is allowed to fight
     * ([Hooks.arenaIsUnitAllowed]), else `MENU_DISABLED`.
     * At f4181, the active unit has not moved, is not a phantom, and tile (8,6) is plains,
     * returning `MENU_NOTSHOWN` from the terrain check. The moved, phantom and arena branches are
     * unexercised at f4181.
     */
    public fun arenaCommandUsability(def: Int, number: Int): Int {
        if (units.classId(active.unit) == CLASS_PHANTOM) return Menu.MENU_NOTSHOWN

        if (units.state(active.unit) and US_HAS_MOVED != 0) return Menu.MENU_NOTSHOWN

        val terrain = map.terrain[units.yPos(active.unit), units.xPos(active.unit)]
        if (terrain != TERRAIN_ARENA_REGULAR) {
            return Menu.MENU_NOTSHOWN
        }

        return if (hooks.arenaIsUnitAllowed(active.unit)) {
            Menu.MENU_ENABLED
        } else {
            Menu.MENU_DISABLED
        }
    }

    /**
     * Ported from src/bmmenu.c: AttackBallistaCommandUsability
     *
     * The Ballista Attack command is `MENU_NOTSHOWN` if the unit is not riding a ballista
     * (`US_IN_BALLISTA`). If riding a ballista, delegates to [Hooks.ballistaAttackUsability]:
     * checking the trap at the unit's tile, building the weapon target list for the ballista item,
     * and returning `MENU_DISABLED` if ammo is exhausted or `MENU_ENABLED` if targets exist.
     * At f4181, the active unit is not riding a ballista (`US_IN_BALLISTA` is clear), returning
     * `MENU_NOTSHOWN`. The in-ballista branch is unexercised at f4181.
     */
    public fun attackBallistaCommandUsability(def: Int, number: Int): Int {
        if (units.state(active.unit) and US_IN_BALLISTA == 0) return Menu.MENU_NOTSHOWN

        return hooks.ballistaAttackUsability(
            active.unit,
            units.xPos(active.unit),
            units.yPos(active.unit),
        )
    }

    /**
     * Ported from src/bmmenu.c: RescueUsability
     *
     * The Rescue command is `MENU_NOTSHOWN` if the unit has moved (`US_HAS_MOVED`), is in a
     * ballista (`US_IN_BALLISTA`) or is already rescuing (`US_RESCUING`), or if no unit can be
     * rescued ([Hooks.rescueTargetCount]). Otherwise `MENU_ENABLED`.
     * At f4181 the active unit has not moved, is in no ballista and rescues no one, so the
     * answer is `MENU_NOTSHOWN` from the empty target list. The moved, ballista and rescuing
     * branches and a non-empty target list are unexercised at f4181.
     */
    public fun rescueUsability(def: Int, number: Int): Int {
        val state = units.state(active.unit)
        if (state and US_HAS_MOVED != 0) return Menu.MENU_NOTSHOWN

        if (state and (UnitTable.US_IN_BALLISTA or UnitTable.US_RESCUING) != 0) {
            return Menu.MENU_NOTSHOWN
        }

        if (hooks.rescueTargetCount(active.unit) == 0) return Menu.MENU_NOTSHOWN

        return Menu.MENU_ENABLED
    }

    /**
     * Ported from src/bmmenu.c: GiveUsability
     *
     * The Give command is `MENU_NOTSHOWN` if the unit has moved (`US_HAS_MOVED`), has taken the
     * Take action this move (`BM_TAKEN_ACTION_TAKE` of `gBmSt.taken_action`), is not rescuing
     * (`US_RESCUING`), or no unit can receive the rescued one ([Hooks.giveTargetCount]).
     * Otherwise `MENU_ENABLED`.
     * At f4181 the unit has not moved and has not taken, and is not rescuing, so the answer is
     * `MENU_NOTSHOWN` from the `US_RESCUING` check. The moved, taken and target list branches are
     * unexercised at f4181.
     */
    public fun giveUsability(def: Int, number: Int): Int {
        val state = units.state(active.unit)
        if (state and US_HAS_MOVED != 0) return Menu.MENU_NOTSHOWN

        if (bmSt.takenAction and BM_TAKEN_ACTION_TAKE != 0) return Menu.MENU_NOTSHOWN

        if (state and UnitTable.US_RESCUING == 0) return Menu.MENU_NOTSHOWN

        if (hooks.giveTargetCount(active.unit) == 0) return Menu.MENU_NOTSHOWN

        return Menu.MENU_ENABLED
    }

    /**
     * Ported from src/bmmenu.c: ItemSubMenu_IsTradeAvailable
     *
     * The Trade command is `MENU_NOTSHOWN` if the unit has moved (`US_HAS_MOVED`), has traded
     * this move (`BM_TAKEN_ACTION_TRADE`), has `CA_SUPPLY`, or has no trade partner
     * ([Hooks.tradeTargetCount]). Otherwise `MENU_ENABLED`.
     * At f4181 the unit has not moved or traded and lacks `CA_SUPPLY`, so the answer is
     * `MENU_NOTSHOWN` from the empty target list. The moved, traded and `CA_SUPPLY` branches and
     * a non-empty target list are unexercised at f4181.
     */
    public fun itemSubMenuIsTradeAvailable(def: Int, number: Int): Int {
        if (units.state(active.unit) and US_HAS_MOVED != 0) return Menu.MENU_NOTSHOWN

        if (bmSt.takenAction and BM_TAKEN_ACTION_TRADE != 0) return Menu.MENU_NOTSHOWN

        if (units.cAttributes(active.unit) and CA_SUPPLY != 0) return Menu.MENU_NOTSHOWN

        if (hooks.tradeTargetCount(active.unit) == 0) return Menu.MENU_NOTSHOWN

        return Menu.MENU_ENABLED
    }

    /**
     * Ported from src/bmmenu.c: PickCommandUsability
     *
     * The Pick command is `MENU_NOTSHOWN` if the unit has moved (`US_HAS_MOVED`), is not a
     * `CLASS_ROGUE`, or has no pick target ([Hooks.pickTargetCount]). Otherwise `MENU_ENABLED`.
     * At f4181 the unit has not moved and is not a `CLASS_ROGUE`, so the answer is
     * `MENU_NOTSHOWN` from the class check. The moved and target list branches are unexercised
     * at f4181.
     */
    public fun pickCommandUsability(def: Int, number: Int): Int {
        if (units.state(active.unit) and US_HAS_MOVED != 0) return Menu.MENU_NOTSHOWN

        if (units.classId(active.unit) != CLASS_ROGUE) return Menu.MENU_NOTSHOWN

        return if (hooks.pickTargetCount(active.unit) != 0) {
            Menu.MENU_ENABLED
        } else {
            Menu.MENU_NOTSHOWN
        }
    }

    /**
     * Ported from src/bmmenu.c: PlayCommandUsability
     *
     * The Play command is `MENU_NOTSHOWN` if the unit lacks `CA_PLAY`. Otherwise sets
     * `gBmSt.um_tmp_item` to `ITEM_UNK_CD` and delegates to [sub80230F0].
     * At f4181 the active unit lacks `CA_PLAY`, so the answer is `MENU_NOTSHOWN`. The `CA_PLAY`
     * branch and [sub80230F0] are unexercised at f4181.
     */
    public fun playCommandUsability(def: Int, number: Int): Int {
        if (units.cAttributes(active.unit) and CA_PLAY == 0) return Menu.MENU_NOTSHOWN

        bmSt.umTmpItem = ITEM_UNK_CD

        return sub80230F0(def)
    }

    /**
     * Ported from src/bmmenu.c: RideCommandUsability
     *
     * The Ride command is `MENU_NOTSHOWN` if the unit lacks `CA_BALLISTAE`, is rescuing,
     * rescued or already in a ballista (`US_RESCUING`, `US_RESCUED`, `US_IN_BALLISTA`), has
     * used a ballista this move (`BM_TAKEN_ACTION_BALLISTA`), or stands on no trap or on a
     * trap that is not a ballista ([Hooks.trapTypeAt] against `TRAP_BALLISTA`). Otherwise
     * `MENU_ENABLED`.
     * At f4181 the active unit lacks `CA_BALLISTAE`, so the answer is `MENU_NOTSHOWN`. Every
     * later branch is unexercised at f4181.
     */
    public fun rideCommandUsability(def: Int, number: Int): Int {
        if (units.cAttributes(active.unit) and CA_BALLISTAE == 0) return Menu.MENU_NOTSHOWN

        val busy = UnitTable.US_RESCUING or UnitTable.US_RESCUED or UnitTable.US_IN_BALLISTA
        if (units.state(active.unit) and busy != 0) return Menu.MENU_NOTSHOWN

        if (bmSt.takenAction and BM_TAKEN_ACTION_BALLISTA != 0) return Menu.MENU_NOTSHOWN

        val type = hooks.trapTypeAt(units.xPos(active.unit), units.yPos(active.unit))
        return if (type == MapTraps.TRAP_BALLISTA) Menu.MENU_ENABLED else Menu.MENU_NOTSHOWN
    }

    /**
     * Ported from src/bmmenu.c: ExitCommandUsability
     *
     * The Exit command is `MENU_NOTSHOWN` if the unit is not in a ballista (`US_IN_BALLISTA`) or
     * has used a ballista this move (`BM_TAKEN_ACTION_BALLISTA`). Otherwise `MENU_ENABLED`.
     * At f4181 the active unit is not in a ballista, so the answer is `MENU_NOTSHOWN`. The
     * in-ballista branches are unexercised at f4181.
     */
    public fun exitCommandUsability(def: Int, number: Int): Int {
        if (units.state(active.unit) and UnitTable.US_IN_BALLISTA == 0) return Menu.MENU_NOTSHOWN

        if (bmSt.takenAction and BM_TAKEN_ACTION_BALLISTA != 0) return Menu.MENU_NOTSHOWN

        return Menu.MENU_ENABLED
    }

    /**
     * Ported from src/bmmenu.c: TakeUsability
     *
     * The Take command is `MENU_NOTSHOWN` if the unit has moved (`US_HAS_MOVED`), has taken
     * this move (`BM_TAKEN_ACTION_TAKE`), is rescuing (`US_RESCUING`), or no unit can be taken
     * from ([Hooks.takeTargetCount]). Otherwise `MENU_ENABLED`.
     * At f4181 the unit has not moved, taken or rescued, so the answer is `MENU_NOTSHOWN` from
     * the empty target list. The moved, taken and rescuing branches and a non-empty target list
     * are unexercised at f4181.
     */
    public fun takeUsability(def: Int, number: Int): Int {
        val state = units.state(active.unit)
        if (state and US_HAS_MOVED != 0) return Menu.MENU_NOTSHOWN

        if (bmSt.takenAction and BM_TAKEN_ACTION_TAKE != 0) return Menu.MENU_NOTSHOWN

        if (state and UnitTable.US_RESCUING != 0) return Menu.MENU_NOTSHOWN

        if (hooks.takeTargetCount(active.unit) == 0) return Menu.MENU_NOTSHOWN

        return Menu.MENU_ENABLED
    }

    /**
     * Ported from src/bmmenu.c: SupportCommandUsability
     *
     * The Support command is `MENU_NOTSHOWN` if the unit has moved (`US_HAS_MOVED`), has no
     * support target ([Hooks.supportTargetCount]) or has a talk target
     * ([Hooks.talkTargetCount]). Otherwise `MENU_DISABLED` while silenced
     * (`UNIT_STATUS_SILENCED`) and `MENU_ENABLED` if not.
     * At f4181 the unit has not moved and has no support target, so the answer is
     * `MENU_NOTSHOWN`. The moved, talk and status branches are unexercised at f4181.
     */
    public fun supportCommandUsability(def: Int, number: Int): Int {
        if (units.state(active.unit) and US_HAS_MOVED != 0) return Menu.MENU_NOTSHOWN

        if (hooks.supportTargetCount(active.unit) == 0) return Menu.MENU_NOTSHOWN

        if (hooks.talkTargetCount(active.unit) != 0) return Menu.MENU_NOTSHOWN

        return if (units.statusIndex(active.unit) == UnitLoader.UNIT_STATUS_SILENCED) {
            Menu.MENU_DISABLED
        } else {
            Menu.MENU_ENABLED
        }
    }

    /**
     * Ported from src/bmmenu.c: SupplyUsability
     *
     * The Supply command is `MENU_NOTSHOWN` without convoy access ([BmContainer.hasConvoyAccess])
     * and for a `CLASS_PHANTOM`. Otherwise it is `MENU_ENABLED` if the unit is the lord of the
     * route (`CHARACTER_EIRIKA`, or `CHARACTER_EPHRAIM` for `CHAPTER_MODE_EPHRAIM`) or that lord
     * stands adjacent ([Hooks.isAdjacentForSupply]), else `MENU_NOTSHOWN`.
     * At f4181 the convoy cannot be accessed, so the answer is `MENU_NOTSHOWN`. Every later
     * branch is unexercised at f4181.
     */
    public fun supplyUsability(def: Int, number: Int): Int {
        if (!convoy.hasConvoyAccess()) return Menu.MENU_NOTSHOWN

        if (units.classId(active.unit) == CLASS_PHANTOM) return Menu.MENU_NOTSHOWN

        val pid = if (playSt.chapterModeIndex == CHAPTER_MODE_EPHRAIM) {
            CHARACTER_EPHRAIM
        } else {
            CHARACTER_EIRIKA
        }

        if (units.charId(active.unit) == pid) return Menu.MENU_ENABLED

        return if (hooks.isAdjacentForSupply(pid)) Menu.MENU_ENABLED else Menu.MENU_NOTSHOWN
    }

    /**
     * Ported from src/bmmenu.c: SummonCommandUsability
     *
     * The Summon command is `MENU_NOTSHOWN` if the unit lacks `CA_SUMMON`, has moved
     * (`US_HAS_MOVED`), has no summon tile ([Hooks.summonTargetCount]) or its character is not a
     * summoner of `gSummonConfig`. It then looks for the summoned character among the unit ids
     * after `FACTION_BLUE` up to `FACTION_GREEN` (as the decomp loops): none gives
     * `MENU_ENABLED`; one with `US_UNAVAILABLE` has that state cleared and gives `MENU_ENABLED`;
     * any other gives `MENU_NOTSHOWN`.
     * At f4181 the active unit lacks `CA_SUMMON`, so the answer is `MENU_NOTSHOWN`. Every later
     * branch is unexercised at f4181.
     */
    public fun summonCommandUsability(def: Int, number: Int): Int {
        if (units.cAttributes(active.unit) and CA_SUMMON == 0) return Menu.MENU_NOTSHOWN

        if (units.state(active.unit) and US_HAS_MOVED != 0) return Menu.MENU_NOTSHOWN

        if (hooks.summonTargetCount(active.unit) == 0) return Menu.MENU_NOTSHOWN

        val rom = summonConfigRom!!
        val charId = units.charId(active.unit)
        var summonerId = -1
        for (a in 0 until SUMMON_CONFIG_SUMMONERS) {
            if (charId == rom.u8(SUMMON_CONFIG + 2 * a)) {
                summonerId = a
                break
            }
        }

        if (summonerId == -1) return Menu.MENU_NOTSHOWN

        val summoned = rom.u8(SUMMON_CONFIG + 2 * summonerId + 1)
        for (i in FACTION_BLUE + 1 until FACTION_GREEN) {
            if (!units.isValid(i)) continue

            if (units.charId(i) != summoned) continue

            if (units.state(i) and UnitTable.US_UNAVAILABLE != 0) {
                units.setState(i, units.state(i) and UnitTable.US_UNAVAILABLE.inv())
                return Menu.MENU_ENABLED
            }

            return Menu.MENU_NOTSHOWN
        }

        return Menu.MENU_ENABLED
    }

    /**
     * Ported from src/bmmenu.c: StealCommandUsability
     *
     * The Steal command is `MENU_NOTSHOWN` if the unit lacks `CA_STEAL`, has moved
     * (`US_HAS_MOVED`) or has no steal target ([Hooks.stealTargetCount]). Otherwise
     * `MENU_DISABLED` with a full inventory and `MENU_ENABLED` if not.
     * At f4181 the active unit lacks `CA_STEAL`, so the answer is `MENU_NOTSHOWN`. Every later
     * branch is unexercised at f4181.
     */
    public fun stealCommandUsability(def: Int, number: Int): Int {
        if (units.cAttributes(active.unit) and CA_STEAL == 0) return Menu.MENU_NOTSHOWN

        if (units.state(active.unit) and US_HAS_MOVED != 0) return Menu.MENU_NOTSHOWN

        if (hooks.stealTargetCount(active.unit) == 0) return Menu.MENU_NOTSHOWN

        if (loader.getUnitItemCount(units.unitOffset(active.unit)) == UnitLoader.UNIT_ITEM_COUNT) {
            return Menu.MENU_DISABLED
        }

        return Menu.MENU_ENABLED
    }

    /**
     * Ported from src/bmmenu.c: StaffCommandUsability
     *
     * The Staff command is `MENU_NOTSHOWN` if the unit has moved (`US_HAS_MOVED`) or holds no
     * staff (`ITYPE_STAFF`) it can use ([Hooks.canUnitUseItem]). With one, it is `MENU_DISABLED`
     * while magic sealed (`IsUnitMagicSealed`) and `MENU_ENABLED` if not.
     * At f4181 the active unit has not moved and holds no staff, so the answer is
     * `MENU_NOTSHOWN`. The moved and staff branches are unexercised at f4181.
     */
    public fun staffCommandUsability(def: Int, number: Int): Int {
        if (units.state(active.unit) and US_HAS_MOVED != 0) return Menu.MENU_NOTSHOWN

        val o = units.unitOffset(active.unit)
        for (i in 0 until UnitLoader.UNIT_ITEM_COUNT) {
            val item = u16(units.bytes, o + OFF_ITEMS + 2 * i)
            if (item == 0) break

            if (items.getItemType(item) != ITYPE_STAFF) continue

            if (!hooks.canUnitUseItem(active.unit, item)) continue

            return if (isUnitMagicSealed(o)) Menu.MENU_DISABLED else Menu.MENU_ENABLED
        }

        return Menu.MENU_NOTSHOWN
    }

    /**
     * Ported from src/bmmenu.c: SecretShopCommandUsability
     *
     * The Secret Shop command is `MENU_NOTSHOWN` for a `CLASS_PHANTOM`, when the unit has moved
     * (`US_HAS_MOVED`), or when the tile lacks a secret shop event command
     * (`TILE_COMMAND_SECRET`, [Hooks.getAvailableTileEventCommand]). Otherwise `MENU_ENABLED`.
     * At f4181 the active unit has not moved, is not a phantom, and its tile has no tile event,
     * so the answer is `MENU_NOTSHOWN`. The moved, phantom and secret shop branches are
     * unexercised at f4181.
     */
    public fun secretShopCommandUsability(def: Int, number: Int): Int {
        if (units.classId(active.unit) == CLASS_PHANTOM) return Menu.MENU_NOTSHOWN

        if (units.state(active.unit) and US_HAS_MOVED != 0) return Menu.MENU_NOTSHOWN

        val command = hooks.getAvailableTileEventCommand(
            units.xPos(active.unit),
            units.yPos(active.unit),
        )
        return if (command == TILE_COMMAND_SECRET) Menu.MENU_ENABLED else Menu.MENU_NOTSHOWN
    }

    /**
     * Ported from src/bmmenu.c: VendorCommandUsability
     *
     * The Vendor command is `MENU_NOTSHOWN` for a `CLASS_PHANTOM`, when the unit has moved
     * (`US_HAS_MOVED`), or when the tile lacks a vendor event command (`TILE_COMMAND_VENDOR`,
     * [Hooks.getAvailableTileEventCommand]). Otherwise `MENU_ENABLED`.
     * At f4181 the active unit has not moved, is not a phantom, and its tile has no tile event,
     * so the answer is `MENU_NOTSHOWN`. The moved, phantom and vendor branches are unexercised
     * at f4181.
     */
    public fun vendorCommandUsability(def: Int, number: Int): Int {
        if (units.classId(active.unit) == CLASS_PHANTOM) return Menu.MENU_NOTSHOWN

        if (units.state(active.unit) and US_HAS_MOVED != 0) return Menu.MENU_NOTSHOWN

        val command = hooks.getAvailableTileEventCommand(
            units.xPos(active.unit),
            units.yPos(active.unit),
        )
        return if (command == TILE_COMMAND_VENDOR) Menu.MENU_ENABLED else Menu.MENU_NOTSHOWN
    }

    /**
     * Ported from src/bmmenu.c: TalkCommandUsability
     *
     * The Talk command is `MENU_NOTSHOWN` if the unit has moved (`US_HAS_MOVED`) or has no talk
     * target ([Hooks.talkTargetCount]). Otherwise `MENU_DISABLED` while silenced
     * (`UNIT_STATUS_SILENCED`) and `MENU_ENABLED` if not.
     * At f4181 the unit has not moved and has no talk target, so the answer is `MENU_NOTSHOWN`.
     * The moved and status branches are unexercised at f4181.
     */
    public fun talkCommandUsability(def: Int, number: Int): Int {
        if (units.state(active.unit) and US_HAS_MOVED != 0) return Menu.MENU_NOTSHOWN

        if (hooks.talkTargetCount(active.unit) == 0) return Menu.MENU_NOTSHOWN

        return if (units.statusIndex(active.unit) == UnitLoader.UNIT_STATUS_SILENCED) {
            Menu.MENU_DISABLED
        } else {
            Menu.MENU_ENABLED
        }
    }

    /**
     * Ported from src/bmmenu.c: UnitActionMenu_CanSeize
     *
     * The Seize command is `MENU_NOTSHOWN` if the unit has moved (`US_HAS_MOVED`), cannot seize
     * ([PlaySt.canUnitSeize]) or its tile lacks a seize event command (`TILE_COMMAND_SEIZE`,
     * [Hooks.getAvailableTileEventCommand]). Otherwise `MENU_ENABLED`.
     * At f4181 the active unit has not moved and its tile has no tile event, so the answer is
     * `MENU_NOTSHOWN`. The moved, non-lord and seize branches are unexercised at f4181.
     */
    public fun unitActionMenuCanSeize(def: Int, number: Int): Int {
        if (units.state(active.unit) and US_HAS_MOVED != 0) return Menu.MENU_NOTSHOWN

        if (!playSt.canUnitSeize(units.charId(active.unit))) return Menu.MENU_NOTSHOWN

        val command = hooks.getAvailableTileEventCommand(
            units.xPos(active.unit),
            units.yPos(active.unit),
        )
        return if (command == TILE_COMMAND_SEIZE) Menu.MENU_ENABLED else Menu.MENU_NOTSHOWN
    }

    /**
     * Ported from src/bmmenu.c: VisitCommandUsability
     *
     * The Visit command is `MENU_NOTSHOWN` for a `CLASS_PHANTOM`, when the unit has moved
     * (`US_HAS_MOVED`), when the tile terrain is not a house, inn, ruined village or village
     * (`TERRAIN_HOUSE`, `TERRAIN_INN`, `TERRAIN_RUINS_VILLAGE`, `TERRAIN_VILLAGE_REGULAR`), or
     * when the tile lacks a visit event command (`TILE_COMMAND_VISIT`,
     * [Hooks.getAvailableTileEventCommand]). Otherwise `MENU_DISABLED` while magic sealed
     * (`IsUnitMagicSealed`) and `MENU_ENABLED` if not.
     * At f4181 the active unit has not moved, is not a phantom, and its tile is plains, so the
     * answer is `MENU_NOTSHOWN` from the terrain check. The moved, phantom, village terrain and
     * visit branches are unexercised at f4181.
     */
    public fun visitCommandUsability(def: Int, number: Int): Int {
        if (units.classId(active.unit) == CLASS_PHANTOM) return Menu.MENU_NOTSHOWN

        if (units.state(active.unit) and US_HAS_MOVED != 0) return Menu.MENU_NOTSHOWN

        val x = units.xPos(active.unit)
        val y = units.yPos(active.unit)
        when (map.terrain[y, x]) {
            TERRAIN_HOUSE, TERRAIN_INN, TERRAIN_RUINS_VILLAGE, TERRAIN_VILLAGE_REGULAR -> Unit
            else -> return Menu.MENU_NOTSHOWN
        }

        if (hooks.getAvailableTileEventCommand(x, y) != TILE_COMMAND_VISIT) {
            return Menu.MENU_NOTSHOWN
        }

        return if (isUnitMagicSealed(units.unitOffset(active.unit))) {
            Menu.MENU_DISABLED
        } else {
            Menu.MENU_ENABLED
        }
    }

    /**
     * Ported from src/bmmenu.c: YobimaCommandUsability
     *
     * The Yobima command is `MENU_NOTSHOWN` if the unit is not a `CLASS_DEMON_KING`, has moved
     * (`US_HAS_MOVED`), or more than `YOBIMA_UNIT_LIMIT` valid units exist among the ids after
     * `FACTION_RED` up to `FACTION_PURPLE`. Otherwise `MENU_ENABLED`.
     * At f4181 the active unit is not a `CLASS_DEMON_KING`, so the answer is `MENU_NOTSHOWN`.
     * Every later branch is unexercised at f4181.
     */
    public fun yobimaCommandUsability(def: Int, number: Int): Int {
        if (units.classId(active.unit) != CLASS_DEMON_KING) return Menu.MENU_NOTSHOWN

        if (units.state(active.unit) and US_HAS_MOVED != 0) return Menu.MENU_NOTSHOWN

        var count = 0
        for (i in FACTION_RED + 1 until FACTION_PURPLE) {
            if (!units.isValid(i)) continue

            if (count > YOBIMA_UNIT_LIMIT) return Menu.MENU_NOTSHOWN

            count++
        }

        return Menu.MENU_ENABLED
    }

    /**
     * Ported from src/bmmenu.c: UnitActionMenu_Attack
     *
     * Chooses the Attack command: resets the icon graphics, loads the item icon palettes at
     * palette 4 (`BGPAL_ICONS`) and opens the weapon select menu ([startUnitWeaponSelect]). The
     * `MENU_DISABLED` and in-ballista branches are (not verified: no capture has them;
     * [Hooks.ballistaAmmoHelp], [Hooks.startUnitBallistaSelect]).
     */
    public fun unitActionMenuAttack(menu: Menu.MenuProc, menuItem: Menu.MenuItemProc): Int {
        if (menuItem.availability == Menu.MENU_DISABLED) {
            hooks.ballistaAmmoHelp()
            return Menu.MENU_ACT_SND6B
        }

        hooks.resetIconGraphics()

        hooks.loadIconPalettes.invoke(ICON_PALETTE_ID)

        if (units.state(active.unit) and US_IN_BALLISTA != 0) {
            return hooks.startUnitBallistaSelect()
        }

        return startUnitWeaponSelect(menu, menuItem)
    }

    /** Placeholders for the `NULL` menu and item that `sub_8022E54` passes. */
    private val noMenu = Menu.MenuProc()
    private val noItem = Menu.MenuItemProc().also { it.availability = Menu.MENU_ENABLED }

    /**
     * Ported from src/bmmenu.c: sub_8022E54
     *
     * `UnitActionMenu_Attack(NULL, NULL)`: what the cancel proc of the attack target selection
     * (`gProcScr_0859B630`) runs to reopen the weapon list. The original reads the `NULL` item's
     * `availability` from the BIOS area at address 0 (not reproduced: the item counts as
     * `MENU_ENABLED`, so the `MENU_DISABLED` branch is not taken).
     */
    public fun unitActionMenuAttackFromProc() {
        unitActionMenuAttack(noMenu, noItem)
    }

    /**
     * Ported from src/bmmenu.c: StartUnitWeaponSelect
     *
     * Opens the weapon list: starts `gWeaponSelectMenuDef` as an orphan menu, the unit's face
     * at pixel (0xB0, 0xC) (not for a `CLASS_PHANTOM`) and the item panel
     * ([Hooks.startFace], [Hooks.forceMenuItemPanel]), then [subEventInfo80832C4]. Returns
     * `MENU_ACT_SKIPCURSOR | MENU_ACT_END | MENU_ACT_SND6A | MENU_ACT_CLEAR`, which ends the
     * unit menu.
     */
    public fun startUnitWeaponSelect(menu: Menu.MenuProc, menuItem: Menu.MenuItemProc): Int {
        val proc = menus.startOrphanMenu(Menu.WEAPON_SELECT_MENU_DEF)

        if (units.classId(active.unit) != CLASS_PHANTOM) {
            hooks.startFace.start(
                0, loader.getUnitPortraitId(active.unit, hooks.chapterIndex()), FACE_X, FACE_Y,
                FACE_DISP_KIND,
            )
            hooks.setFaceBlinkControlById.set(0, FACE_BLINK_CONTROL)
        }

        hooks.forceMenuItemPanel.start(proc, active.unit, PANEL_X, PANEL_Y)

        subEventInfo80832C4()

        return Menu.MENU_ACT_SKIPCURSOR or Menu.MENU_ACT_END or Menu.MENU_ACT_SND6A or
            Menu.MENU_ACT_CLEAR
    }

    /**
     * Transcribed from src/eventinfo.c: sub_80832C4 (not verified: it returns 0 and writes
     * nothing, so no capture can show it). Its game meaning is unknown.
     */
    private fun subEventInfo80832C4(): Int = 0

    /**
     * Ported from src/bmmenu.c: DisplayUnitStandingAttackRange
     *
     * Switch-in (cursor on) of the Attack command: clears `gBmMapMovement` to -1 and
     * `gBmMapRange` to 0, adds the standing reach of all the unit's weapons (`slot` -1 of
     * `GetUnitWeaponReachBits`) to the range, and shows the squares (`LIMITVIEW_BLUE` and
     * `LIMITVIEW_RED`, the C literal 3). The in-ballista range (1 to 10 tiles) is (not
     * verified: no ballista unit).
     */
    public fun displayUnitStandingAttackRange(
        menu: Menu.MenuProc,
        menuItem: Menu.MenuItemProc,
    ): Int {
        map.bmMapFill(map.movement, -1)
        map.bmMapFill(map.range, 0)

        if (units.state(active.unit) and US_IN_BALLISTA != 0) {
            range.mapAddInBoundedRange(units.xPos(active.unit), units.yPos(active.unit), 1, 10)
        } else {
            val reach = range.getUnitWeaponReachBits(units.unitOffset(active.unit), -1)
            range.generateUnitStandingReachRange(active.unit, reach)
        }

        hooks.displayMoveRangeGraphics.invoke(
            RangeSquaresProc.LIMITVIEW_BLUE or RangeSquaresProc.LIMITVIEW_RED,
        )

        return 0
    }

    /**
     * Ported from src/bmmenu.c: HideMoveRangeGraphicsWrapper
     *
     * Switch-out (cursor off) of the Attack command: hides the range squares.
     */
    public fun hideMoveRangeGraphicsWrapper(
        menu: Menu.MenuProc,
        menuItem: Menu.MenuItemProc,
    ): Int {
        hooks.hideMoveRangeGraphics()
        return 0
    }

    /**
     * Ported from src/bmmenu.c: WeaponSelectMenu_IsAvailable
     *
     * Item slot [number] of the unit is `MENU_ENABLED` when it is a weapon (`IA_WEAPON`) the
     * unit can wield ([UnitLoader.canUnitUseWeapon], not the magic-seal test of
     * [canUnitUseWeaponNow]) with at least one target in reach ([Hooks.weaponTargetCount]); else
     * `MENU_NOTSHOWN`. The weapon list is built from this answer, once per slot. The captured
     * slots show only that a non-weapon is not shown: the unusable-weapon and no-target answers
     * are (not verified: no captured slot has a weapon that fails them).
     */
    public fun weaponSelectMenuIsAvailable(def: Int, number: Int): Int {
        val o = units.unitOffset(active.unit)
        val item = u16(units.bytes, o + OFF_ITEMS + 2 * number)

        if (items.getItemAttributes(item) and ItemInfo.IA_WEAPON == 0) return Menu.MENU_NOTSHOWN

        if (!loader.canUnitUseWeapon(o, item)) return Menu.MENU_NOTSHOWN

        if (hooks.weaponTargetCount(active.unit, item) == 0) return Menu.MENU_NOTSHOWN

        return Menu.MENU_ENABLED
    }

    /**
     * Partially ported from src/bmmenu.c: WeaponSelectMenu_Draw (verified: `isUsable == true`
     * row via `ItemMenuLine` and BG0/VRAM in `ram_trace_newgame_easy` `f22530..22559` by
     * `EasyTutorialMenuOverrideDifferentialTest`; not verified: `isUsable == false` gray row)
     *
     * Draws the weapon row of [menuItem]: the item in slot `itemNumber`, gray when the unit
     * cannot wield it ([UnitLoader.canUnitUseWeapon]), at the row's tile of the BG 0 tilemap.
     */
    public fun weaponSelectMenuDraw(menu: Menu.MenuProc, menuItem: Menu.MenuItemProc): Int {
        val o = units.unitOffset(active.unit)
        val item = u16(units.bytes, o + OFF_ITEMS + 2 * menuItem.itemNumber)

        val isUsable = loader.canUnitUseWeapon(o, item)

        hooks.drawItemMenuLine.draw(
            menuItem.text, item, isUsable, menuItem.yTile * TILEMAP_WIDTH + menuItem.xTile,
        )

        return 0
    }

    /**
     * Ported from src/bmmenu.c: WeaponSelectMenu_SwitchIn
     *
     * Switch-in (cursor on) of a weapon row: shows its slot in the item panel
     * ([Hooks.updateMenuItemPanel]) and the squares of that weapon's reach alone
     * (`LIMITVIEW_RED`, the C literal 2).
     */
    public fun weaponSelectMenuSwitchIn(menu: Menu.MenuProc, menuItem: Menu.MenuItemProc): Int {
        hooks.updateMenuItemPanel.invoke(menuItem.itemNumber)

        map.bmMapFill(map.movement, -1)
        map.bmMapFill(map.range, 0)

        val reach = range.getUnitWeaponReachBits(
            units.unitOffset(active.unit), menuItem.itemNumber,
        )
        range.generateUnitStandingReachRange(active.unit, reach)

        hooks.displayMoveRangeGraphics.invoke(RangeSquaresProc.LIMITVIEW_RED)

        return 0
    }

    /**
     * Ported from src/bmmenu.c: WeaponSelectMenu_Selected
     *
     * Chooses the weapon in the row's slot: it becomes the unit's first item
     * ([equipUnitItemSlot]), `gActionData.itemSlotIndex` is 0, BG 0 and 1 are cleared
     * ([UiFrame.clearBg0Bg1]), the target list of the weapon is made, the target selection
     * starts ([Hooks.startAttackTargetSelection]) and `sub_80832C8` runs. Returns
     * `MENU_ACT_SKIPCURSOR | MENU_ACT_END | MENU_ACT_SND6A | MENU_ACT_ENDFACE` (end the menu
     * and the unit's face; the menu BGs were cleared above).
     */
    public fun weaponSelectMenuSelected(menu: Menu.MenuProc, menuItem: Menu.MenuItemProc): Int {
        equipUnitItemSlot(active.unit, menuItem.itemNumber)
        active.action.itemSlotIndex = 0

        UiFrame.clearBg0Bg1(hardware)

        hooks.makeTargetListForWeapon(active.unit, units.item(active.unit, 0))

        hooks.startAttackTargetSelection()

        subEventInfo80832C8()

        return Menu.MENU_ACT_SKIPCURSOR or Menu.MENU_ACT_END or Menu.MENU_ACT_SND6A or
            Menu.MENU_ACT_ENDFACE
    }

    /**
     * Transcribed from src/eventinfo.c: sub_80832C8 (not verified: it returns 0 and writes
     * nothing, so no capture can show it). Its game meaning is unknown.
     */
    private fun subEventInfo80832C8(): Int = 0

    /**
     * Ported from src/bmitem.c: EquipUnitItemSlot
     *
     * Moves item [itemSlot] of unit [unit] to slot 0, shifting the slots before it down by one.
     */
    public fun equipUnitItemSlot(unit: Int, itemSlot: Int) {
        items.equipUnitItemSlot(units.bytes, units.unitOffset(unit), itemSlot)
    }

    /**
     * Ported from src/bmmenu.c: BallistaRangeMenu_SwitchOut
     *
     * Switch-out (cursor off) of a weapon row: hides the range squares unless the menu is ending
     * (the choice keeps them for the target selection). The decomp (named for the ballista
     * range menu, which shares this callback) tests `menu->state & US_DEAD`, which is bit 2,
     * the same bit as `MENU_STATE_ENDING`.
     */
    public fun ballistaRangeMenuSwitchOut(menu: Menu.MenuProc, menuItem: Menu.MenuItemProc): Int {
        if (menu.state and Menu.MENU_STATE_ENDING == 0) {
            hooks.hideMoveRangeGraphics()
        }

        return 0
    }

    /**
     * Ported from src/bmmenu.c: ItemMenu_ButtonBPressed
     *
     * Cancel (B) in the weapon list: clears BG 2, reopens the unit action menu on the side away
     * from the cursor ([Hooks.cursorScreenX], columns 1 and 22), hides the range squares and
     * returns `MENU_ACT_SKIPCURSOR | MENU_ACT_END | MENU_ACT_SND6B | MENU_ACT_CLEAR |
     * MENU_ACT_ENDFACE` (end the menu and the face, play the cancel sound).
     */
    public fun itemMenuButtonBPressed(menu: Menu.MenuProc, menuItem: Menu.MenuItemProc): Int {
        hardware.fill(hardware.mapBuffer(2), 0)
        hardware.enableBgSyncByMask(BG2_SYNC_BIT)

        hooks.resetTextFont()

        menus.startSemiCenteredOrphanMenu(Menu.UNIT_ACTION_MENU_DEF, hooks.cursorScreenX(), 1, 22)

        hooks.hideMoveRangeGraphics()

        return Menu.MENU_ACT_SKIPCURSOR or Menu.MENU_ACT_END or Menu.MENU_ACT_SND6B or
            Menu.MENU_ACT_CLEAR or Menu.MENU_ACT_ENDFACE
    }

    /**
     * Partially ported from src/bmmenu.c: ConvoyMenu_HelpBox (verified for `itemNumber < 5`
     * against `ram_trace_prologue_help_contexts` Contexts A1 and A2; `itemNumber >= 5` using
     * `gBmSt.um_tmp_item` is not exercised in `IS-help-cap`).
     *
     * Opens or retargets the item help box at `(menuItem.xTile shl 3, menuItem.yTile shl 3)` for
     * `gActiveUnit.items[menuItem.itemNumber]` when `itemNumber < 5`, or `gBmSt.um_tmp_item` when
     * `itemNumber >= 5`.
     */
    public fun convoyMenuHelpBox(menu: Menu.MenuProc, menuItem: Menu.MenuItemProc): Int {
        val item = if (menuItem.itemNumber >= UnitLoader.UNIT_ITEM_COUNT) {
            bmSt.umTmpItem
        } else {
            units.item(active.unit, menuItem.itemNumber)
        }
        hooks.startItemHelpBox(menuItem.xTile shl 3, menuItem.yTile shl 3, item)
        return 0
    }

    /**
     * Ported from src/bmitem.c: CanUnitUseWeaponNow
     *
     * Whether the unit at byte offset [o] in the unit table may wield [item] now: a weapon
     * (`IA_WEAPON`), not a magic weapon (`IA_MAGIC`) while the unit is magic-sealed
     * (`IsUnitMagicSealed`: `UNIT_STATUS_SILENCED` or [Hooks.isPositionMagicSealed]; not
     * verified: the captured weapons are not magic), and [UnitLoader.canUnitUseWeapon].
     */
    internal fun canUnitUseWeaponNow(o: Int, item: Int): Boolean {
        if (item == 0) return false

        val attributes = items.getItemAttributes(item)

        if (attributes and ItemInfo.IA_WEAPON == 0) return false

        if (attributes and ItemInfo.IA_MAGIC != 0 && isUnitMagicSealed(o)) return false

        return loader.canUnitUseWeapon(o, item)
    }

    /**
     * Transcribed from src/bmunit.c: IsUnitMagicSealed (not verified: no magic weapon)
     *
     * Whether the unit at byte offset [o] is silenced or stands on a tile an enemy magic-sealing
     * unit reaches.
     */
    private fun isUnitMagicSealed(o: Int): Boolean =
        (units.bytes[o + OFF_STATUS].toInt() and 0xF) == UnitLoader.UNIT_STATUS_SILENCED ||
            hooks.isPositionMagicSealed(
                units.bytes[o + OFF_X_POS].toInt(),
                units.bytes[o + OFF_Y_POS].toInt(),
            )

    /** ROM addresses and constants of the unit menu. */
    public companion object {
        /** ROM address of `AttackCommandUsability` (thumb). */
        public const val ATTACK_COMMAND_USABILITY: Int = 0x080249AD

        /** ROM address of `ItemCommandUsability` (thumb). */
        public const val ITEM_COMMAND_USABILITY: Int = 0x080232B9

        /** ROM address of `EffectWait` (thumb). */
        public const val EFFECT_WAIT: Int = 0x08022739

        /** ROM address of `AttackBallistaCommandUsability` (thumb). */
        public const val ATTACK_BALLISTA_COMMAND_USABILITY: Int = 0x08024A29

        /** ROM address of `DanceCommandUsability` (thumb). */
        public const val DANCE_COMMAND_USABILITY: Int = 0x08023195

        /** ROM address of `ChestCommandUsability` (thumb). */
        public const val CHEST_COMMAND_USABILITY: Int = 0x08023E1D

        /** ROM address of `DoorCommandUsability` (thumb). */
        public const val DOOR_COMMAND_USABILITY: Int = 0x08023DB5

        /** ROM address of `ArmoryCommandUsability` (thumb). */
        public const val ARMORY_COMMAND_USABILITY: Int = 0x08023FD9

        /** ROM address of `ArenaCommandUsability` (thumb). */
        public const val ARENA_COMMAND_USABILITY: Int = 0x080240ED

        /** ROM address of `DropUsability` (thumb). */
        public const val DROP_USABILITY: Int = 0x08022911

        /** ROM address of `ExitCommandUsability` (thumb). */
        public const val EXIT_COMMAND_USABILITY: Int = 0x0802494D

        /** ROM address of `GiveUsability` (thumb). */
        public const val GIVE_USABILITY: Int = 0x080229F5

        /** ROM address of `ItemSubMenu_IsTradeAvailable` (thumb). */
        public const val ITEM_SUB_MENU_IS_TRADE_AVAILABLE: Int = 0x08022F35

        /** ROM address of `PickCommandUsability` (thumb). */
        public const val PICK_COMMAND_USABILITY: Int = 0x08023E7D

        /** ROM address of `PlayCommandUsability` (thumb). */
        public const val PLAY_COMMAND_USABILITY: Int = 0x08023159

        /** ROM address of `RescueUsability` (thumb). */
        public const val RESCUE_USABILITY: Int = 0x080228A5

        /** ROM address of `RideCommandUsability` (thumb). */
        public const val RIDE_COMMAND_USABILITY: Int = 0x080248C5

        /** ROM address of `SecretShopCommandUsability` (thumb). */
        public const val SECRET_SHOP_COMMAND_USABILITY: Int = 0x08024091

        /** ROM address of `StaffCommandUsability` (thumb). */
        public const val STAFF_COMMAND_USABILITY: Int = 0x08023A55

        /** ROM address of `StealCommandUsability` (thumb). */
        public const val STEAL_COMMAND_USABILITY: Int = 0x0802418D

        /** ROM address of `SummonCommandUsability` (thumb). */
        public const val SUMMON_COMMAND_USABILITY: Int = 0x080243D9

        /** ROM address of `SupplyUsability` (thumb). */
        public const val SUPPLY_USABILITY: Int = 0x08023F65

        /** ROM address of `SupportCommandUsability` (thumb). */
        public const val SUPPORT_COMMAND_USABILITY: Int = 0x08023D15

        /** ROM address of `TakeUsability` (thumb). */
        public const val TAKE_USABILITY: Int = 0x0802298D

        /** ROM address of `VendorCommandUsability` (thumb). */
        public const val VENDOR_COMMAND_USABILITY: Int = 0x08024035

        /** ROM address of `TalkCommandUsability` (thumb). */
        public const val TALK_COMMAND_USABILITY: Int = 0x08023C81

        /** ROM address of `UnitActionMenu_CanSeize` (thumb). */
        public const val UNIT_ACTION_MENU_CAN_SEIZE: Int = 0x08022FDD

        /** ROM address of `VisitCommandUsability` (thumb). */
        public const val VISIT_COMMAND_USABILITY: Int = 0x08023041

        /** ROM address of `YobimaCommandUsability` (thumb). */
        public const val YOBIMA_COMMAND_USABILITY: Int = 0x080244FD

        /** ROM address of `UnitActionMenu_Attack` (thumb). */
        public const val UNIT_ACTION_MENU_ATTACK: Int = 0x08022B31

        /** ROM address of `DisplayUnitStandingAttackRange` (thumb). */
        public const val DISPLAY_UNIT_STANDING_ATTACK_RANGE: Int = 0x08022C31

        /** ROM address of `HideMoveRangeGraphicsWrapper` (thumb). */
        public const val HIDE_MOVE_RANGE_GRAPHICS_WRAPPER: Int = 0x08022C99

        /** ROM address of `WeaponSelectMenu_IsAvailable` (thumb). */
        public const val WEAPON_SELECT_MENU_IS_AVAILABLE: Int = 0x08022CA5

        /** ROM address of `WeaponSelectMenu_Draw` (thumb). */
        public const val WEAPON_SELECT_MENU_DRAW: Int = 0x08022D35

        /** ROM address of `WeaponSelectMenu_SwitchIn` (thumb). */
        public const val WEAPON_SELECT_MENU_SWITCH_IN: Int = 0x08022D85

        /** ROM address of `WeaponSelectMenu_Selected` (thumb). */
        public const val WEAPON_SELECT_MENU_SELECTED: Int = 0x08022CF1

        /** ROM address of `BallistaRangeMenu_SwitchOut` (thumb). */
        public const val BALLISTA_RANGE_MENU_SWITCH_OUT: Int = 0x08022DD9

        /** ROM address of `ItemMenu_ButtonBPressed` (thumb). */
        public const val ITEM_MENU_BUTTON_B_PRESSED: Int = 0x08022861

        /** ROM address of `ConvoyMenu_HelpBox` (thumb). */
        public const val CONVOY_MENU_HELP_BOX: Int = 0x08024589

        /** ROM address of `ItemCommandEffect` (thumb). */
        public const val ITEM_COMMAND_EFFECT: Int = 0x080232E9

        /** ROM address of `TradeCommandEffect` (thumb). */
        public const val TRADE_COMMAND_EFFECT: Int = 0x08022F89

        /** ROM address of `RescueEffect` (thumb). */
        public const val RESCUE_EFFECT: Int = 0x080228DD

        /** ROM address of `DropEffect` (thumb). */
        public const val DROP_EFFECT: Int = 0x08022949

        /** ROM address of `TakeEffect` (thumb). */
        public const val TAKE_EFFECT: Int = 0x080229D5

        /** ROM address of `GiveEffect` (thumb). */
        public const val GIVE_EFFECT: Int = 0x08022A3D

        /** ROM address of `UnitActionMenu_Seize` (thumb). */
        public const val UNIT_ACTION_MENU_SEIZE: Int = 0x08023021

        /** ROM address of `VisitCommandEffect` (thumb). */
        public const val VISIT_COMMAND_EFFECT: Int = 0x080230C1

        /** ROM address of `StaffCommandEffect` (thumb). */
        public const val STAFF_COMMAND_EFFECT: Int = 0x08023ACD

        /** ROM address of `StaffCommandRange` (thumb). */
        public const val STAFF_COMMAND_RANGE: Int = 0x08023B3D

        /** ROM address of `HideMoveRangeGraphicsWrapper2` (thumb). */
        public const val HIDE_MOVE_RANGE_GRAPHICS_WRAPPER_2: Int = 0x08023B85

        /** ROM address of `TalkCommandEffect` (thumb). */
        public const val TALK_COMMAND_EFFECT: Int = 0x08023CC5

        /** ROM address of `DoorCommandEffect` (thumb). */
        public const val DOOR_COMMAND_EFFECT: Int = 0x08023DF5

        /** ROM address of `ChestCommandEffect` (thumb). */
        public const val CHEST_COMMAND_EFFECT: Int = 0x08023E59

        /** ROM address of `ArmoryCommandEffect` (thumb). */
        public const val ARMORY_COMMAND_EFFECT: Int = 0x08024015

        /** ROM address of `VendorCommandEffect` (thumb). */
        public const val VENDOR_COMMAND_EFFECT: Int = 0x08024071

        /** ROM address of `StealCommandEffect` (thumb). */
        public const val STEAL_COMMAND_EFFECT: Int = 0x080241DD

        /** `UNIT_ACTION_WAIT`. */
        public const val UNIT_ACTION_WAIT: Int = 1

        /** `sizeof(struct MenuItemDef)`. */
        private const val ITEM_DEF_SIZE = 0x24

        /** The `LoadIconPalettes` destination: palette 4, `BGPAL_ICONS`. */
        private const val ICON_PALETTE_ID = 4

        /** Tiles per row of a BG tilemap (`TILEMAP_INDEX`). */
        private const val TILEMAP_WIDTH = 32

        /** `BG2_SYNC_BIT`. */
        private const val BG2_SYNC_BIT = 1 shl 2

        /** The unit face's pixel position in the weapon list (the `StartFace` literals). */
        private const val FACE_X = 0xB0
        private const val FACE_Y = 0xC

        /** The `StartFace` display type literal 2. */
        private const val FACE_DISP_KIND = 2

        /** The `SetFaceBlinkControlById` literal 5 (not named in the decomp). */
        private const val FACE_BLINK_CONTROL = 5

        /** The tile position of the item panel (the `ForceMenuItemPanel` literals). */
        private const val PANEL_X = 0xF
        private const val PANEL_Y = 0xB

        /** `US_HAS_MOVED` of `Unit.state`. */
        private const val US_HAS_MOVED = 1 shl 6

        /** `US_IN_BALLISTA` of `Unit.state`. */
        private const val US_IN_BALLISTA = 1 shl 11

        /** `CLASS_PHANTOM`. */
        private const val CLASS_PHANTOM = 0x51


        /** `CA_DANCE` of character/class attributes. */
        public const val CA_DANCE: Int = 1 shl 4

        /** `CA_PLAY` of character/class attributes. */
        public const val CA_PLAY: Int = 1 shl 5

        /** `CA_BALLISTAE` of character/class attributes. */
        public const val CA_BALLISTAE: Int = 1 shl 7

        /** `CA_SUPPLY` of character/class attributes. */
        public const val CA_SUPPLY: Int = 1 shl 9

        /** `CLASS_ROGUE`. */
        private const val CLASS_ROGUE = 0x33

        /** `ITEM_UNK_CD`, the item `PlayCommandUsability` stores in `gBmSt.um_tmp_item`. */
        public const val ITEM_UNK_CD: Int = 0xCD

        /** `BM_TAKEN_ACTION_TAKE` of `gBmSt.taken_action`. */
        public const val BM_TAKEN_ACTION_TAKE: Int = 1 shl 0

        /** `BM_TAKEN_ACTION_TRADE` of `gBmSt.taken_action`. */
        public const val BM_TAKEN_ACTION_TRADE: Int = 1 shl 1

        /** `BM_TAKEN_ACTION_BALLISTA` of `gBmSt.taken_action`. */
        public const val BM_TAKEN_ACTION_BALLISTA: Int = 1 shl 3

        /** `CA_STEAL` of character/class attributes. */
        public const val CA_STEAL: Int = 1 shl 2

        /** `CA_SUMMON` of character/class attributes. */
        public const val CA_SUMMON: Int = 1 shl 27

        /** `ITYPE_STAFF`. */
        public const val ITYPE_STAFF: Int = 4

        /** `TILE_COMMAND_SECRET`. */
        public const val TILE_COMMAND_SECRET: Int = 0x18

        /** `CHARACTER_EIRIKA`. */
        public const val CHARACTER_EIRIKA: Int = 0x01

        /** `CHARACTER_EPHRAIM`. */
        public const val CHARACTER_EPHRAIM: Int = 0x0F

        /** `CHAPTER_MODE_EPHRAIM`. */
        public const val CHAPTER_MODE_EPHRAIM: Int = 3

        /** ROM address of `gSummonConfig` (summoner, summoned character pairs). */
        private const val SUMMON_CONFIG = 0x0895F5A4

        /** The summoner rows `SummonCommandUsability` searches in `gSummonConfig`. */
        private const val SUMMON_CONFIG_SUMMONERS = 3

        /** `FACTION_BLUE` and `FACTION_GREEN`, the unit id ranges of the factions. */
        private const val FACTION_BLUE = 0x00
        private const val FACTION_GREEN = 0x40

        /** `TILE_COMMAND_VISIT`. */
        public const val TILE_COMMAND_VISIT: Int = 0x10

        /** `TILE_COMMAND_SEIZE`. */
        public const val TILE_COMMAND_SEIZE: Int = 0x11

        /** `TILE_COMMAND_VENDOR`. */
        public const val TILE_COMMAND_VENDOR: Int = 0x17

        /** `TERRAIN_VILLAGE_REGULAR`, `TERRAIN_HOUSE`, `TERRAIN_RUINS_VILLAGE`, `TERRAIN_INN`. */
        private const val TERRAIN_VILLAGE_REGULAR = 0x03
        private const val TERRAIN_HOUSE = 0x05
        private const val TERRAIN_RUINS_VILLAGE = 0x37
        private const val TERRAIN_INN = 0x38

        /** `CLASS_DEMON_KING`. */
        private const val CLASS_DEMON_KING = 0x66

        /** `FACTION_RED` and `FACTION_PURPLE`, the unit id ranges of the factions. */
        private const val FACTION_RED = 0x80
        private const val FACTION_PURPLE = 0xC0

        /** The unit count above which `YobimaCommandUsability` fails (the decomp's 0x27). */
        private const val YOBIMA_UNIT_LIMIT = 0x27

        /** `TERRAIN_ARENA_REGULAR`. */
        public const val TERRAIN_ARENA_REGULAR: Int = 0x08



        /** `TILE_COMMAND_ARMORY`. */
        public const val TILE_COMMAND_ARMORY: Int = 0x16





        /** `ITEM_DANCE`. */
        public const val ITEM_DANCE: Int = 0xA5

        /** `ITYPE_DANCE`. */
        public const val ITYPE_DANCE: Int = 12

        /** `Unit.items` (+0x1E): five u16 item words. */
        private const val OFF_ITEMS = 0x1E

        /** `Unit.xPos` and `Unit.yPos`. */
        private const val OFF_X_POS = 0x10
        private const val OFF_Y_POS = 0x11

        /** `Unit.statusIndex` (low nibble; the high nibble is the duration). */
        private const val OFF_STATUS = 0x30
    }
}
