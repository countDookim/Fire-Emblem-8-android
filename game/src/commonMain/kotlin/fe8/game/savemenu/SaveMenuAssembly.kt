package fe8.game.savemenu

import fe8.game.RomView
import fe8.game.bm.BmSt
import fe8.game.bm.ChapterTitle
import fe8.game.bm.PlaySt
import fe8.game.mapanim.ApProcs
import fe8.game.save.BmSaveLib
import fe8.game.save.NewGameRam
import fe8.game.save.SaveExtras
import fe8.game.scene.IntSupplier
import fe8.game.ui.HelpBox
import fe8.game.ui.HelpPromptSprite
import fe8.game.ui.MsgSpecialPrefix
import fe8.game.ui.UiHand
import fe8.game.worldmap.GmData
import fe8.game.worldmap.WmNodeData
import gbafe.core.rng.LcgRng
import gbafe.input.KeyStatus
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.render.ArchivedPaletteFade
import gbafe.render.BgHardware
import gbafe.render.BgVerticalScroll
import gbafe.render.OamBuffer
import gbafe.render.SpriteLayers
import gbafe.text.MsgStrings
import gbafe.text.TextSystem

/**
 * Production assembly of the post-chapter and title save menus (`PC-4`, `PC-9`, `PC-11`):
 * [assemble] builds every part of `gProcScr_SaveMenuPostChapter` and calls each `wire*` function
 * of [SaveMenuPostChapter] (`wireScreen` with the lifecycle, post-save handler, slots and effects;
 * `wireSlotFlip`; `wireSelectLoop`), with `WriteGameSave` supplied by the caller from
 * [fe8.game.save.BmGameSave.writeGameSave]. [wireNewGame] adds the title-screen `ProcScr_SaveMenu`
 * script, difficulty select, main loop, help prompt/box, and setup callbacks; [makeHook] adapts
 * [Result] for [GameControl.Hooks.makeSaveMenuPostChapter].
 */
public object SaveMenuAssembly {
    /** The shared game objects the save menu runs on. */
    public class Deps(
        /** Proc engine the menu procs run on. */
        public val engine: ProcEngine,
        /** BG/palette hardware buffers. */
        public val hardware: BgHardware,
        /** ROM view for graphics and tables. */
        public val rom: RomView,
        /** OAM buffer. */
        public val oam: OamBuffer,
        /** Sprite layers. */
        public val layers: SpriteLayers,
        /** BG vertical scroll procs. */
        public val scroll: BgVerticalScroll,
        /** AP (sprite animation) procs. */
        public val apProcs: ApProcs,
        /** `gPlaySt`. */
        public val playSt: PlaySt,
        /** `gBmSt`. */
        public val bmSt: BmSt,
        /** World map data (`gGMData`). */
        public val gmData: GmData,
        /** SRAM save helpers. */
        public val saveLib: BmSaveLib,
        /** Archived palette fade procs. */
        public val archivedFade: ArchivedPaletteFade,
        /** Chapter title drawing. */
        public val chapterTitle: ChapterTitle,
        /** Text system. */
        public val text: TextSystem,
        /** Message strings. */
        public val messages: MsgStrings,
        /** LCG random generator. */
        public val lcg: LcgRng,
        /** `LoadObjUIGfx`. */
        public val loadObjUiGfx: () -> Unit,
        /** `gGameClock` frame count (for the slot box animation). */
        public val clock: IntSupplier,
        /** `SetNextGameActionId`. */
        public val setNextGameActionId: (Int) -> Unit,
        /** `WriteGameSave(slot)`, i.e. `BmGameSave.writeGameSave(ram, slot)`. */
        public val writeGameSave: (slot: Int) -> Unit,
        /** `gKeyStatusPtr->newKeys`. */
        public val newKeys: IntSupplier,
        /** `PlaySoundEffect`. */
        public val playSoundEffect: (Int) -> Unit,
        /** `gActionData.item` (`u16` packed item ID), read by `StringInsertSpecialPrefixByCtrl`. */
        public val actionItem: IntSupplier = IntSupplier { 0 },
    )

    /** What [assemble] built, so callers (and tests) can reach the wired parts. */
    public class Result(
        /** The `ProcScr_SaveMenuPostChapter` menu. */
        public val menu: SaveMenuPostChapter,
        /** The save draw lifecycle procs. */
        public val lifecycle: SaveDrawLifecycle,
        /** Slot box drawing. */
        public val slots: SaveDrawSlots,
        /** Save draw effects. */
        public val effects: SaveDrawEffects,
        /** Post-write slot flip. */
        public val flip: SaveMenuSlotFlip,
        /** Slot select and confirm loop. */
        public val selectLoop: SaveMenuSelectLoop,
        /** Per-slot display data. */
        public val slotData: SaveSlotData,
        /** `PostSaveMenuHandler`, whose load effects [wireNewGame] connects. */
        public val postSaveMenu: PostSaveMenu,
        /** Save menu screen graphics loader (`SaveMenu_InitScreen` and difficulty reload). */
        public val screen: SaveMenuScreen,
    )

    /** Builds and fully wires the post-chapter save menu on [deps]. */
    public fun assemble(deps: Deps): Result {
        val cursor = SaveDrawCursor(deps.engine, deps.layers, deps.rom)
        val lifecycle = SaveDrawLifecycle(
            deps.engine, deps.hardware, deps.scroll, deps.oam, cursor, deps.apProcs, deps.rom,
        )
        val slotData = SaveSlotData(deps.saveLib, deps.chapterTitle, deps.hardware, deps.rom)
        val uiHand = UiHand(deps.rom, deps.layers)
        val slots = SaveDrawSlots(deps.layers, deps.rom, cursor, uiHand, deps.apProcs, deps.clock)
        slots.hooks.staticCursor = { y, proc ->
            cursor.setStaticCursor(STATIC_CURSOR_MODE_SLOT, y, proc)
        }
        val effects = SaveDrawEffects(
            deps.hardware, deps.oam, deps.layers, slotData, deps.lcg, lifecycle.particles, deps.rom,
        )
        val menu = SaveMenuPostChapter(
            deps.engine, deps.hardware, deps.playSt, deps.bmSt, deps.gmData, deps.saveLib,
            deps.archivedFade,
        )
        val postSaveMenu = PostSaveMenu(deps.playSt, deps.saveLib, deps.setNextGameActionId)
        val screen = SaveMenuScreen(
            deps.rom, deps.hardware, deps.oam, deps.playSt, deps.text, deps.chapterTitle, slotData,
            menu::startSaveDraw, deps.loadObjUiGfx,
        )
        menu.wireScreen(screen, lifecycle, postSaveMenu, slots, effects)
        val flip = SaveMenuSlotFlip(
            deps.engine, deps.rom, deps.oam, deps.chapterTitle, slotData,
            SaveMenuChoice(extras = SaveExtras(deps.saveLib)),
        ).also {
            it.hooks.playSoundEffect = deps.playSoundEffect
            it.hooks.modifySaveSlot = { slot, valid, position ->
                SaveMenuMainLoop.modifySaveSlot(deps.saveLib, slot, valid, position)
            }
        }
        menu.wireSlotFlip(flip)
        val selectLoop = SaveMenuSelectLoop(
            deps.engine, deps.hardware, deps.text, deps.messages, screen.subBoxFont,
            screen.subBoxText, bitfileToIndex = slots::bitfileToIndex,
        ).also {
            it.hooks.newKeys = deps.newKeys
            it.hooks.playSoundEffect = deps.playSoundEffect
            it.hooks.tryMoveSaveSlotCursor = { state, position ->
                SaveMenuMainLoop.tryMoveSaveSlotCursor(deps.saveLib, state, position)
            }
            it.hooks.loadSaveMenuInfo = { slot -> menu.loadSaveMenuInfo(slot, deps.rom) }
            it.hooks.writeGameSave = deps.writeGameSave
            it.hooks.copyGameSave = deps.saveLib::copyGameSave
            it.hooks.invalidateGameSave = deps.saveLib::invalidateGameSave
        }
        menu.wireSelectLoop(selectLoop)
        return Result(
            menu, lifecycle, slots, effects, flip, selectLoop, slotData, postSaveMenu, screen,
        )
    }

    /** What [wireNewGame] built. */
    public class NewGameWiring(
        /** The `ProcScr_SaveMenu` bridge (script, `SaveMenu_NewGame`, `SaveMenuWriteNewGame`). */
        public val saveMenu: SaveMenuNewGame,
        /** The `ProcScr_NewGameDifficultySelect` screen. */
        public val difficulty: DifficultyMenu,
        /** The difficulty screen's sprite child. */
        public val sprites: DifficultyMenuSprites,
        /** The main menu loop, slot scroll, slot-select sprite and slot search (`PC-11c`). */
        public val mainLoop: SaveMenuMainLoop,
        /** The setup callbacks and `StartSaveMenu` of the title menu (`PC-11`). */
        public val start: SaveMenuStart,
    )

    /**
     * Wires the New Game and title-menu paths onto [result] (`PC-9`, `PC-11`): the select loop's
     * `SaveMenu_NewGame` and `SaveMenuWriteNewGame` hooks become [SaveMenuNewGame.saveMenuNewGame]
     * and [SaveMenuNewGame.saveMenuWriteNewGame] (writing via `BmSaveLib.writeNewGameSave` on
     * [ram], then calling [afterWrite]); `ProcScr_SaveMenu` becomes the script
     * [SaveMenuPostChapter.saveMenuSetDifficultyChoice] searches; the difficulty select is a real
     * [DifficultyMenu] with [DifficultyMenuSprites] reading [keys], whose choice is written back
     * through [SaveMenuPostChapter.saveMenuSetDifficultyChoice]. `SameMenu_CtrlLoop`,
     * `SaveMenuScrollSlot`, `SaveMenuSlotSelDrawSprite`, `SaveMenuTryMoveSaveSlotCursor`, and
     * `SaveMenuModifySaveSlot` are wired through [SaveMenuMainLoop];
     * `SaveMenu_ReloadScreenFormDifficulty` graphics reload is wired to
     * [Result.screen]'s [SaveMenuScreen.reloadScreenGraphics]; `HelpPromptSprite` and `HelpBox`
     * provide the R-button prompt, slot info box, and `MSG_882` warning box; [SaveMenuStart]
     * supplies the setup and return-to-main callbacks (`SaveMenu_Init`, `SaveMenu_InitScreen`,
     * `SaveMenu_LoadExtraMenuGraphics`, `SaveMenu_JumpToTarget`, `SaveMenuScrollBackToMain`)
     * alongside [SaveMenuPostChapter]'s slot-flip hooks, while `sub_80A9A68` uses a stand-in
     * returning to the main loop because the Extras list is not wired here.
     *
     * @param result the assembled post-chapter components from [assemble]
     * @param deps the deps [assemble] was called with
     * @param ram `gPlaySt`, flags and convoy that `WriteNewGameSave` initialises
     * @param keys key status the difficulty select reads
     * @param startBgmVolumeChange `StartBgmVolumeChange`
     * @param afterWrite called after the new game is written (e.g. flush SRAM to storage)
     * @param readSuspendSave `ReadSuspendSave(slot)`, run by `PostSaveMenuHandler` on Resume
     * @param readGameSave `ReadGameSave(slot)`, run by `PostSaveMenuHandler` on Restart
     */
    public fun wireNewGame(
        result: Result,
        deps: Deps,
        ram: NewGameRam,
        keys: KeyStatus,
        startBgmVolumeChange: (Int, Int, Int, Int) -> Unit = { _, _, _, _ -> },
        afterWrite: () -> Unit = {},
        readSuspendSave: (Int) -> Unit = {},
        readGameSave: (Int) -> Unit = {},
    ): NewGameWiring {
        val bridge = SaveMenuNewGame(
            deps.engine, deps.hardware, deps.saveLib, ram, deps.archivedFade,
        )
        bridge.hooks.startBgmVolumeChange = startBgmVolumeChange
        bridge.hooks.postSaveMenuHandler = result.menu.hooks.postSaveMenuHandler
        bridge.hooks.saveSlotSelectLoop = result.menu.hooks.saveSlotSelectLoop
        val difficulty = DifficultyMenu(
            deps.engine, deps.hardware, deps.rom, deps.playSt, deps.text, deps.messages,
            deps.archivedFade, keys = keys, layers = deps.layers,
        )
        difficulty.hooks.playSoundEffect = deps.playSoundEffect
        difficulty.hooks.setDifficultyChoice = { choice, unk3d ->
            result.menu.saveMenuSetDifficultyChoice(choice, unk3d)
        }
        val sprites = DifficultyMenuSprites(deps.engine, deps.hardware, deps.layers, deps.rom)
        difficulty.wireSprites(sprites)
        bridge.hooks.newNewGameDifficultySelect =
            ProcFunc { difficulty.newNewGameDifficultySelect(it) }
        bridge.hooks.reloadScreenGraphics = ProcFunc { result.screen.reloadScreenGraphics(it) }
        val mainLoop = SaveMenuMainLoop(deps.engine, keys, deps.saveLib)
        mainLoop.hooks.playSoundEffect = deps.playSoundEffect
        mainLoop.hooks.startBgmVolumeChange = startBgmVolumeChange
        val helpPrompt = HelpPromptSprite(deps.engine, deps.layers, deps.hardware, deps.rom)
        mainLoop.hooks.startHelpPromptSprite = { x, y, palId, parent ->
            helpPrompt.startHelpPromptSprite(x, y, palId, parent)
        }
        val helpBox = HelpBox(
            deps.engine, deps.layers, deps.hardware, deps.rom, deps.text, helpPrompt, deps.messages,
            textSpeed = { deps.playSt.textSpeed },
        )
        val specialPrefix = MsgSpecialPrefix(
            deps.rom, deps.messages, deps.playSt, deps.actionItem::invoke,
        )
        val nodeData = WmNodeData(deps.rom)
        helpBox.hooks.playSoundEffect = deps.playSoundEffect
        helpBox.hooks.stringInsertSpecialPrefix = specialPrefix::stringInsertSpecialPrefixByCtrl
        helpBox.hooks.drawExtInfoLabels = { kind, _ ->
            if (kind == HelpBox.HB_EXTINFO_SAVEINFO) helpBox.drawHelpBoxSaveMenuLabels()
        }
        helpBox.hooks.drawExtInfoStats = { kind, _ ->
            if (kind == HelpBox.HB_EXTINFO_SAVEINFO) {
                helpBox.drawHelpBoxSaveMenuStats(
                    getWmNodeName = {
                        val rTextData = result.menu.rTextData
                        if (rTextData.pid == 0 || rTextData.nodeId < 0) {
                            null
                        } else {
                            val msgId = if (rTextData.nodeId < WmNodeData.NODE_COUNT) {
                                nodeData.nameTextId(rTextData.nodeId)
                            } else {
                                MSG_DASHES_WM
                            }
                            deps.messages.getStringFromIndex(msgId)
                        }
                    },
                    getLeaderLevel = {
                        val rTextData = result.menu.rTextData
                        if (rTextData.pid == 0 || rTextData.level < 0) -1 else rTextData.level
                    },
                )
            }
        }
        result.selectLoop.hooks.tryMoveSaveSlotCursor = mainLoop::saveMenuTryMoveSaveSlotCursor
        result.selectLoop.hooks.loadSaveMenuInfo = { slot ->
            result.menu.loadSaveMenuInfo(slot, deps.rom)
        }
        result.selectLoop.hooks.closeHelpBox = helpBox::closeHelpBox
        result.selectLoop.hooks.startSuspendLostHelpBox = {
            loadSlotSelHelpBoxGfx(helpBox)
            helpBox.startHelpBoxExtNoHelpSprite(SUSPEND_LOST_HELP_X, SUSPEND_LOST_HELP_Y, MSG_882)
        }
        result.selectLoop.hooks.startSlotInfoHelpBox = { y ->
            loadSlotSelHelpBoxGfx(helpBox)
            helpBox.startItemHelpBox(SLOT_INFO_HELP_X, y, HelpBox.SAVE_INFO_ITEM)
        }
        bridge.hooks.funcs["SameMenu_CtrlLoop"] = ProcFunc { mainLoop.sameMenuCtrlLoop(it) }
        bridge.hooks.funcs["SaveMenuScrollSlot"] = ProcFunc { mainLoop.saveMenuScrollSlot(it) }
        bridge.hooks.funcs["SaveMenuSlotSelDrawSprite"] =
            ProcFunc { mainLoop.saveMenuSlotSelDrawSprite(it) }
        result.flip.hooks.modifySaveSlot = mainLoop::saveMenuModifySaveSlot
        result.menu.hooks.saveMenuProcScript = bridge.script
        result.selectLoop.hooks.newGame = { bridge.saveMenuNewGame(it) }
        result.selectLoop.hooks.writeNewGame = {
            bridge.saveMenuWriteNewGame(it)
            afterWrite()
        }
        result.selectLoop.hooks.copyGameSave = { from, to ->
            deps.saveLib.copyGameSave(from, to)
            afterWrite()
        }
        result.selectLoop.hooks.invalidateGameSave = { slot ->
            deps.saveLib.invalidateGameSave(slot)
            afterWrite()
        }
        result.postSaveMenu.effects.readSuspendSave = readSuspendSave
        result.postSaveMenu.effects.readGameSave = readGameSave
        result.postSaveMenu.effects.startBgmVolumeChange = {
            startBgmVolumeChange(BGM_EXIT_VOLUME, BGM_EXIT_END, BGM_EXIT_DURATION, 0)
        }
        val start = SaveMenuStart(
            deps.engine, deps.hardware, deps.rom, deps.playSt, bridge.script, result.menu,
            SaveMenuChoice(extras = SaveExtras(deps.saveLib)),
        )
        val funcs = bridge.hooks.funcs
        funcs["SaveMenu_Init"] = ProcFunc { start.saveMenuInit() }
        funcs["SaveMenu_InitScreen"] = ProcFunc { result.menu.hooks.initScreen.invoke(it) }
        funcs["SaveMenu_LoadExtraMenuGraphics"] =
            ProcFunc { start.saveMenuLoadExtraMenuGraphics(it) }
        funcs["SaveMenu_JumpToTarget"] = ProcFunc { start.saveMenuJumpToTarget(it) }
        funcs["SaveMenuRegisterSlotSelected"] =
            ProcFunc { result.menu.hooks.registerSlotSelected.invoke(it) }
        funcs["SaveMenuWaitSlotBoxScrolling"] =
            ProcFunc { result.menu.hooks.waitSlotBoxScrolling.invoke(it) }
        funcs["SaveMenu_EndHelpPromptSprite"] = ProcFunc { helpPrompt.endHelpPromptSprite() }
        funcs["SaveMenuScrollBackToMain"] = ProcFunc { start.saveMenuScrollBackToMain(it) }
        // Stand-in: the Extras list (no capture) is not run, A on Extras returns to the main
        // list instead of soft-locking on the unwired scroll.
        funcs["sub_80A9A68"] =
            ProcFunc { deps.engine.goto(it, SaveMenuNewGame.PL_MAIN_LOOP) }
        return NewGameWiring(bridge, difficulty, sprites, mainLoop, start)
    }

    /** Loads the save-menu slot-select help box OBJ tiles and palette into [helpBox]. */
    private fun loadSlotSelHelpBoxGfx(helpBox: HelpBox) {
        helpBox.loadHelpBoxGfx(
            HelpBox.OBJ_VRAM0 + HelpBox.OBJCHR_SAVEMENU_SLOTSEL_HELPBOX * HelpBox.TILE_SIZE_4BPP,
            HelpBox.OBJPAL_SAVEMENU_SLOTSEL_HELPBOX,
        )
    }

    /**
     * `cursorMode` (`unk_3a` in `src/savedraw.c`) passed to `sub_80AB514` for the copy slot
     * cursor.
     */
    private const val STATIC_CURSOR_MODE_SLOT = 1

    /**
     * Initial BGM volume (`0xC0`) passed to `StartBgmVolumeChange` on exit to title
     * (`src/savemenu.c`).
     */
    private const val BGM_EXIT_VOLUME = 0xC0

    /** Target BGM volume (`0x100`, full) passed to `StartBgmVolumeChange` on exit to title. */
    private const val BGM_EXIT_END = 0x100

    /** BGM fade duration in frames (`0x10`) on exit to title (`src/savemenu.c`). */
    private const val BGM_EXIT_DURATION = 0x10

    /**
     * Screen X (`48` px) for `StartHelpBoxExt_NoHelpSprite` in `SaveMenuHandleHelpBox`
     * (`src/savemenu.c`).
     */
    private const val SUSPEND_LOST_HELP_X = 48

    /**
     * Screen Y (`48` px) for `StartHelpBoxExt_NoHelpSprite` in `SaveMenuHandleHelpBox`
     * (`src/savemenu.c`).
     */
    private const val SUSPEND_LOST_HELP_Y = 48

    /**
     * `MSG_882` (`include/constants/msg.h`): suspend-overwrite confirmation prompt in
     * `SaveMenuHandleHelpBox`.
     */
    private const val MSG_882 = 0x882

    /**
     * `MSG_66D` (`include/constants/msg.h`, `src/worldmap_screen2.c`): dashed placeholder when
     * node ID is out of range.
     */
    private const val MSG_DASHES_WM = 0x66D

    /**
     * Screen X (`0x50` px) for `StartItemHelpBox` in `SaveMenuWaitHelpBoxAnim`
     * (`src/savemenu.c`).
     */
    private const val SLOT_INFO_HELP_X = 0x50

    /** `Make6C_SaveMenuPostChapter` for [GameControl.Hooks.makeSaveMenuPostChapter]. */
    public fun makeHook(result: Result): (Proc) -> Unit = { parent ->
        result.menu.make6cSaveMenuPostChapter(parent)
    }
}
