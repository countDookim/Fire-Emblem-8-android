package fe8.game.bm

import fe8.game.RomView
import fe8.game.ui.Menu
import gbafe.core.flags.FlagStore
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcScript
import gbafe.render.BgHardware
import gbafe.text.MsgStrings
import gbafe.text.TextSystem

/**
 * The map menu's item callbacks of src/bmmenu.c: the menu the player opens on an empty tile
 * during the player phase, `gMapMenuItems` of src/menu_def.c (Unit, Status, Guide, Records,
 * Options, Retreat, Suspend, End Phase). Written: the availability callbacks of Guide, Records,
 * Retreat and Suspend, the Guide item's draw, and the Suspend and End Phase effects. The effects
 * of the other items (Unit, Status, Guide, Records, Options, Retreat) are not, so selecting one
 * fails loudly in [Menu.callbacks]. [install] registers the written ones under the ROM addresses
 * the `MenuItemDef`s hold.
 */
public class MapMenu(
    private val engine: ProcEngine,
    private val rom: RomView,
    private val playSt: PlaySt,
    private val flags: FlagStore,
    private val hardware: BgHardware,
    private val text: TextSystem,
    private val messages: MsgStrings,
    /** `gProcScr_PlayerPhase`, which [commandEffectEndPlayerPhase] ends. */
    private val playerPhaseScript: () -> ProcScript,
) {
    /** Calls into other source files that this class needs and that are not wired by default. */
    public class Hooks {
        /** `GetBattleMapKind()` (worldmap_path.c, transcribed in [BattleMapKind]). */
        public var battleMapKind: () -> Int = { error("GetBattleMapKind is not wired") }

        /** `IsGuideLocked()` (bmguide.c, not ported): no guide entry is displayed yet. */
        public var isGuideLocked: () -> Boolean = { error("IsGuideLocked is not ported") }

        /**
         * `BmGuideTextShowGreenOrNormal()` (bmguide.c, not ported): false when a displayed guide
         * entry is still unread.
         */
        public var guideTextShowGreenOrNormal: () -> Boolean = {
            error("BmGuideTextShowGreenOrNormal is not ported")
        }

        /**
         * `CallSuspendPromptEvent()` (`src/event.c`, invoked via `sub_80B5D3C` in `src/uiarena.c`):
         * starts the map-menu suspend prompt event.
         */
        public var callSuspendPromptEvent: () -> Unit = {
            error("CallSuspendPromptEvent is not wired")
        }

        /**
         * `MenuFrozenHelpBox(menu, msgId)` (`src/uimenu.c`, not ported): shown when Suspend is
         * selected while `MENU_DISABLED` (during the tutorial).
         */
        public var menuFrozenHelpBox: (menu: Menu.MenuProc, msgId: Int) -> Unit = { _, _ ->
            error("MenuFrozenHelpBox is not ported")
        }

        /**
         * `StartUnitListScreenField()` (`src/unitlistscreen.c`): opens the field unit list
         * screen.
         */
        public var startUnitListScreenField: () -> Unit = {
            error("StartUnitListScreenField is not wired")
        }

        /**
         * `StartChapterStatusScreen(parent)` (`src/uichapterstatus.c`): opens the chapter status
         * screen (`parent == null` from the map menu).
         */
        public var startChapterStatusScreen: (parent: Proc?) -> Unit = {
            error("StartChapterStatusScreen is not wired")
        }

        /**
         * `Proc_Start(ProcScr_Config_Field, PROC_TREE_3)` (`src/bmmenu.c:
         * MapMenu_OptionsCommand`): opens the field options screen.
         */
        public var startConfigField: () -> Unit = {
            error("ProcScr_Config_Field is not wired")
        }

        /**
         * `Proc_Start(ProcScr_E_Guide1, PROC_TREE_3)` (`src/bmmenu.c: MapMenu_GuideCommand`):
         * opens the field guide screen.
         */
        public var startGuide: () -> Unit = {
            error("ProcScr_E_Guide1 is not wired")
        }
    }

    /** The outside calls; the boot wiring sets them (the defaults fail loudly). */
    public val hooks: Hooks = Hooks()

    /**
     * Registers the callbacks written here in [menu] under their ROM addresses (the `MenuItemDef`
     * function pointers). The [rom] parameter is unused.
     */
    public fun install(menu: Menu, rom: RomView) {
        menu.callbacks[UNIT_COMMAND] =
            Menu.MenuFunc { m, item, _, _ -> unitCommand(m!!, item!!) }
        menu.callbacks[GUIDE_USABILITY] =
            Menu.MenuFunc { _, _, def, number -> guideCommandUsability(def, number) }
        menu.callbacks[OPTIONS_COMMAND] =
            Menu.MenuFunc { m, item, _, _ -> optionsCommand(m!!, item!!) }
        menu.callbacks[STATUS_COMMAND] =
            Menu.MenuFunc { m, item, _, _ -> statusCommand(m!!, item!!) }
        menu.callbacks[GUIDE_COMMAND] =
            Menu.MenuFunc { m, item, _, _ -> guideCommand(m!!, item!!) }
        menu.callbacks[GUIDE_DRAW] = Menu.MenuFunc { m, item, _, _ ->
            guideCommandDraw(m!!, item!!)
        }
        menu.callbacks[RECORDS_USABILITY] =
            Menu.MenuFunc { _, _, def, number -> recordsCommandUsability(def, number) }
        menu.callbacks[RETREAT_USABILITY] =
            Menu.MenuFunc { _, _, def, number -> retreatCommandUsability(def, number) }
        menu.callbacks[SUSPEND_USABILITY] =
            Menu.MenuFunc { _, _, def, number -> suspendCommandUsability(def, number) }
        menu.callbacks[SUSPEND_COMMAND] =
            Menu.MenuFunc { m, item, _, _ -> suspendCommand(m!!, item!!) }
        menu.callbacks[COMMAND_EFFECT_END_PLAYER_PHASE] =
            Menu.MenuFunc { m, item, _, _ -> commandEffectEndPlayerPhase(m!!, item!!) }
    }

    /**
     * Ported from src/bmmenu.c: MapMenu_UnitCommand
     *
     * Advances `gProcScr_PlayerPhase` to label 10 (resume-from-unit-list adjustment), starts the
     * field unit list screen via [Hooks.startUnitListScreenField], and returns
     * `MENU_ACT_SKIPCURSOR | MENU_ACT_END | MENU_ACT_SND6A | MENU_ACT_CLEAR` (`0x17`).
     */
    public fun unitCommand(menu: Menu.MenuProc, menuItem: Menu.MenuItemProc): Int {
        engine.find(playerPhaseScript())?.let { engine.goto(it, PLAYER_PHASE_UNITLIST_LABEL) }
        hooks.startUnitListScreenField()

        return Menu.MENU_ACT_SKIPCURSOR or Menu.MENU_ACT_END or Menu.MENU_ACT_SND6A or
            Menu.MENU_ACT_CLEAR
    }

    /**
     * Ported from src/uiarena.c: sub_80B5D3C
     *
     * Calls `CallSuspendPromptEvent` ([Hooks.callSuspendPromptEvent]).
     */
    public fun sub80B5D3C() {
        hooks.callSuspendPromptEvent()
    }

    /**
     * Partially ported from src/bmmenu.c: MapMenu_SuspendCommand
     *
     * Verified: the enabled arm (`f1295`, `f1560` of `ram_trace_prologue_suspend`) calls
     * [sub80B5D3C] (`CallSuspendPromptEvent`) and returns `MENU_ACT_SKIPCURSOR`, `MENU_ACT_END`,
     * `MENU_ACT_SND6A` and `MENU_ACT_CLEAR` (`0x17`). The `MENU_DISABLED` arm
     * (`MenuFrozenHelpBox(menu, 0x864)` returning `MENU_ACT_SND6B`) is unverified:
     * `MenuFrozenHelpBox` is not ported and tutorial maps are outside `IS-suspend-cap`.
     */
    public fun suspendCommand(menu: Menu.MenuProc, menuItem: Menu.MenuItemProc): Int {
        if (menuItem.availability == Menu.MENU_DISABLED) {
            hooks.menuFrozenHelpBox(menu, SUSPEND_TUTORIAL_HELP_MSG)
            return Menu.MENU_ACT_SND6B
        }

        sub80B5D3C()

        return Menu.MENU_ACT_SKIPCURSOR or Menu.MENU_ACT_END or Menu.MENU_ACT_SND6A or
            Menu.MENU_ACT_CLEAR
    }

    /**
     * Ported from src/bmmenu.c: MapMenu_IsSuspendCommandAvailable
     *
     * The Suspend item is grayed out (`MENU_DISABLED`) while `PLAY_FLAG_TUTORIAL` is set, else
     * enabled.
     */
    public fun suspendCommandUsability(def: Int, number: Int): Int {
        if (playSt.chapterStateBits and PLAY_FLAG_TUTORIAL != 0) return Menu.MENU_DISABLED

        return Menu.MENU_ENABLED
    }

    /**
     * Ported from src/bmmenu.c: MapMenu_GuideCommand
     *
     * Starts `ProcScr_E_Guide1` on `PROC_TREE_3` via [Hooks.startGuide] and returns
     * `MENU_ACT_SKIPCURSOR | MENU_ACT_END | MENU_ACT_SND6A | MENU_ACT_CLEAR` (`0x17`).
     */
    public fun guideCommand(menu: Menu.MenuProc, menuItem: Menu.MenuItemProc): Int {
        hooks.startGuide()
        return Menu.MENU_ACT_SKIPCURSOR or Menu.MENU_ACT_END or Menu.MENU_ACT_SND6A or
            Menu.MENU_ACT_CLEAR
    }

    /**
     * Ported from src/bmmenu.c: MapMenu_OptionsCommand
     *
     * Starts `ProcScr_Config_Field` on `PROC_TREE_3` via [Hooks.startConfigField] and returns
     * `MENU_ACT_SKIPCURSOR | MENU_ACT_END | MENU_ACT_SND6A | MENU_ACT_CLEAR` (`0x17`).
     */
    public fun optionsCommand(menu: Menu.MenuProc, menuItem: Menu.MenuItemProc): Int {
        hooks.startConfigField()
        return Menu.MENU_ACT_SKIPCURSOR or Menu.MENU_ACT_END or Menu.MENU_ACT_SND6A or
            Menu.MENU_ACT_CLEAR
    }

    /**
     * Ported from src/bmmenu.c: MapMenu_StatusCommand
     *
     * Calls `StartChapterStatusScreen(NULL)` ([Hooks.startChapterStatusScreen]) and returns
     * `MENU_ACT_SKIPCURSOR | MENU_ACT_END | MENU_ACT_SND6A | MENU_ACT_CLEAR` (`0x17`).
     */
    public fun statusCommand(menu: Menu.MenuProc, menuItem: Menu.MenuItemProc): Int {
        hooks.startChapterStatusScreen(null)

        return Menu.MENU_ACT_SKIPCURSOR or Menu.MENU_ACT_END or Menu.MENU_ACT_SND6A or
            Menu.MENU_ACT_CLEAR
    }

    /**
     * Ported from src/bmmenu.c: MapMenu_IsGuideCommandAvailable
     *
     * The Guide item is not shown (`MENU_NOTSHOWN`) while the guide is locked
     * ([Hooks.isGuideLocked]), else enabled.
     */
    public fun guideCommandUsability(def: Int, number: Int): Int {
        if (hooks.isGuideLocked()) return Menu.MENU_NOTSHOWN

        return Menu.MENU_ENABLED
    }

    /**
     * Ported from src/bmmenu.c: MapMenu_GuideCommandDraw
     *
     * Draws the item's name (the `nameMsgId` at offset 4 of the `MenuItemDef`) onto the menu's
     * front BG, in green (`TEXT_COLOR_SYSTEM_GREEN`) when the guide has unread entries
     * ([Hooks.guideTextShowGreenOrNormal] false), in gray (`TEXT_COLOR_SYSTEM_GRAY`) when the
     * item is disabled. The C has no return statement here (`BUG?`); the port returns 0.
     */
    public fun guideCommandDraw(menu: Menu.MenuProc, menuItem: Menu.MenuItemProc): Int {
        if (!hooks.guideTextShowGreenOrNormal()) menuItem.text.colorId = TEXT_COLOR_SYSTEM_GREEN

        if (menuItem.availability == Menu.MENU_DISABLED) {
            menuItem.text.colorId = TEXT_COLOR_SYSTEM_GRAY
        }

        text.drawString(menuItem.text, messages.getStringFromIndex(rom.u16(menuItem.def + 4)))

        text.putText(
            menuItem.text, hardware.mapBuffer(menu.frontBg),
            menuItem.yTile * 32 + menuItem.xTile,
        )

        return 0
    }

    /**
     * Ported from src/bmmenu.c: MapMenu_IsRecordsCommandAvailable
     *
     * Only in a dungeon map (`BATTLEMAP_KIND_DUNGEON`; else not shown). On the ten chapters
     * from `CHAPTER_T_01` (0x24, the `CHAPTER_T_*` tower floors) the item is shown only once the seven
     * flags 0x71..0x77 are all set; on other dungeon chapters it is always shown. What the flags
     * mean is not named in the decomp. The dungeon branch is (not verified: the capture is a
     * story map, which returns not shown).
     */
    public fun recordsCommandUsability(def: Int, number: Int): Int {
        if (hooks.battleMapKind() != BattleMapKind.DUNGEON) return Menu.MENU_NOTSHOWN

        val chapterId = (playSt.chapterIndex - 0x24) and 0xFF

        if (chapterId > 9) return Menu.MENU_ENABLED

        for (flag in 0x71..0x77) {
            if (!flags.checkFlag(flag)) return Menu.MENU_NOTSHOWN
        }

        return Menu.MENU_ENABLED
    }

    /**
     * Ported from src/bmmenu.c: MapMenu_IsRetreatCommandAvailable
     *
     * The Retreat item is not shown in a story map (`BATTLEMAP_KIND_STORY`), else enabled (the
     * other branch is not verified: the capture is a story map).
     */
    public fun retreatCommandUsability(def: Int, number: Int): Int {
        if (hooks.battleMapKind() == BattleMapKind.STORY) return Menu.MENU_NOTSHOWN

        return Menu.MENU_ENABLED
    }

    /**
     * Ported from src/bmmenu.c: CommandEffectEndPlayerPhase
     *
     * The End Phase item: ends every `gProcScr_PlayerPhase` proc (which hands the turn to the
     * next faction) and returns the menu actions `MENU_ACT_SKIPCURSOR`, `MENU_ACT_END`,
     * `MENU_ACT_SND6A` and `MENU_ACT_CLEAR` (skip the cursor, end the menu, play sound 0x6A, clear
     * the menu BGs).
     */
    public fun commandEffectEndPlayerPhase(
        menu: Menu.MenuProc,
        menuItem: Menu.MenuItemProc,
    ): Int {
        engine.endEach(playerPhaseScript())

        return Menu.MENU_ACT_SKIPCURSOR or Menu.MENU_ACT_END or Menu.MENU_ACT_SND6A or
            Menu.MENU_ACT_CLEAR
    }

    /** ROM addresses and constants of the map menu. */
    public companion object {
        /** ROM address of `MapMenu_UnitCommand` (thumb). */
        public const val UNIT_COMMAND: Int = 0x0802260D

        /** ROM address of `MapMenu_OptionsCommand` (thumb). */
        public const val OPTIONS_COMMAND: Int = 0x08022629

        /** ROM address of `MapMenu_StatusCommand` (thumb). */
        public const val STATUS_COMMAND: Int = 0x08022651

        /** ROM address of `MapMenu_IsGuideCommandAvailable` (thumb). */
        public const val GUIDE_USABILITY: Int = 0x08022661

        /** ROM address of `MapMenu_GuideCommand` (thumb). */
        public const val GUIDE_COMMAND: Int = 0x080226E5

        /** ROM address of `MapMenu_GuideCommandDraw` (thumb). */
        public const val GUIDE_DRAW: Int = 0x08022679

        /** ROM address of `MapMenu_IsRecordsCommandAvailable` (thumb). */
        public const val RECORDS_USABILITY: Int = 0x08024C41

        /** ROM address of `MapMenu_IsRetreatCommandAvailable` (thumb). */
        public const val RETREAT_USABILITY: Int = 0x08024CCD

        /** ROM address of `MapMenu_IsSuspendCommandAvailable` (thumb). */
        public const val SUSPEND_USABILITY: Int = 0x080225B1

        /** ROM address of `MapMenu_SuspendCommand` (thumb). */
        public const val SUSPEND_COMMAND: Int = 0x080225D1

        /** ROM address of `CommandEffectEndPlayerPhase` (thumb). */
        public const val COMMAND_EFFECT_END_PLAYER_PHASE: Int = 0x080225F9

        /** Label on `gProcScr_PlayerPhase` visited when returning from the unit list screen. */
        private const val PLAYER_PHASE_UNITLIST_LABEL = 10

        /** Message id passed to `MenuFrozenHelpBox` when Suspend is disabled in the tutorial. */
        private const val SUSPEND_TUTORIAL_HELP_MSG = 0x864

        /** `PLAY_FLAG_TUTORIAL` (include/types.h). */
        private const val PLAY_FLAG_TUTORIAL = 1 shl 3

        /** `TEXT_COLOR_SYSTEM_GRAY` (= `TEXT_COLOR_0456`, include/fontgrp.h). */
        private const val TEXT_COLOR_SYSTEM_GRAY = 1

        /** `TEXT_COLOR_SYSTEM_GREEN` (= `TEXT_COLOR_0DEF`, include/fontgrp.h). */
        private const val TEXT_COLOR_SYSTEM_GREEN = 4
    }
}
