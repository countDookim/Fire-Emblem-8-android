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
 * Production assembly of the post-chapter save menu (PC-4): builds every part of
 * `gProcScr_SaveMenuPostChapter` and calls each `wire*` function of [SaveMenuPostChapter]
 * (`wireScreen` with the lifecycle, post-save handler, slots and effects; `wireSlotFlip`;
 * `wireSelectLoop`), with `WriteGameSave` supplied by the caller from
 * [fe8.game.save.BmGameSave.writeGameSave].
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

    /** Builds and fully wires the post-chapter save menu on [d]. */
    public fun assemble(d: Deps): Result {
        val cursor = SaveDrawCursor(d.engine, d.layers, d.rom)
        val lifecycle =
            SaveDrawLifecycle(d.engine, d.hardware, d.scroll, d.oam, cursor, d.apProcs, d.rom)
        val slotData = SaveSlotData(d.saveLib, d.chapterTitle, d.hardware, d.rom)
        val uiHand = UiHand(d.rom, d.layers)
        val slots = SaveDrawSlots(d.layers, d.rom, cursor, uiHand, d.apProcs, d.clock)
        slots.hooks.staticCursor = { y, proc -> cursor.setStaticCursor(1, y, proc) }
        val effects = SaveDrawEffects(
            d.hardware, d.oam, d.layers, slotData, d.lcg, lifecycle.particles, d.rom,
        )
        val menu = SaveMenuPostChapter(
            d.engine, d.hardware, d.playSt, d.bmSt, d.gmData, d.saveLib, d.archivedFade,
        )
        val postSaveMenu = PostSaveMenu(d.playSt, d.saveLib, d.setNextGameActionId)
        val screen = SaveMenuScreen(
            d.rom, d.hardware, d.oam, d.playSt, d.text, d.chapterTitle, slotData,
            menu::startSaveDraw, d.loadObjUiGfx,
        )
        menu.wireScreen(screen, lifecycle, postSaveMenu, slots, effects)
        val flip = SaveMenuSlotFlip(
            d.engine, d.rom, d.oam, d.chapterTitle, slotData,
            SaveMenuChoice(extras = SaveExtras(d.saveLib)),
        ).also {
            it.hooks.playSoundEffect = d.playSoundEffect
            it.hooks.modifySaveSlot = { slot, valid, position ->
                SaveMenuMainLoop.modifySaveSlot(d.saveLib, slot, valid, position)
            }
        }
        menu.wireSlotFlip(flip)
        val loop = SaveMenuSelectLoop(
            d.engine, d.hardware, d.text, d.messages, screen.subBoxFont, screen.subBoxText,
            bitfileToIndex = slots::bitfileToIndex,
        ).also {
            it.hooks.newKeys = d.newKeys
            it.hooks.playSoundEffect = d.playSoundEffect
            it.hooks.tryMoveSaveSlotCursor = { state, pos ->
                SaveMenuMainLoop.tryMoveSaveSlotCursor(d.saveLib, state, pos)
            }
            it.hooks.loadSaveMenuInfo = { slot -> menu.loadSaveMenuInfo(slot, d.rom) }
            it.hooks.writeGameSave = d.writeGameSave
            it.hooks.copyGameSave = d.saveLib::copyGameSave
            it.hooks.invalidateGameSave = d.saveLib::invalidateGameSave
        }
        menu.wireSelectLoop(loop)
        return Result(menu, lifecycle, slots, effects, flip, loop, slotData, postSaveMenu, screen)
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
     * Wires the New Game path of the save menu onto [result] (`PC-9`): the select loop's
     * `SaveMenu_NewGame` and `SaveMenuWriteNewGame` hooks become [SaveMenuNewGame.saveMenuNewGame]
     * and [SaveMenuNewGame.saveMenuWriteNewGame] (the write is `BmSaveLib.writeNewGameSave` on
     * [ram], then [afterWrite]); `ProcScr_SaveMenu` becomes the script
     * [SaveMenuPostChapter.saveMenuSetDifficultyChoice] searches; the difficulty select is a real
     * [DifficultyMenu] with [DifficultyMenuSprites] reading [keys], whose choice is written back
     * through [SaveMenuPostChapter.saveMenuSetDifficultyChoice]. `SameMenu_CtrlLoop`,
     * `SaveMenuScrollSlot`, `SaveMenuSlotSelDrawSprite` and `SaveMenuModifySaveSlot` are wired
     * through [SaveMenuMainLoop] (`PC-11c`); `SaveMenu_ReloadScreenFormDifficulty` graphics reload
     * is wired to [Result.screen]'s [SaveMenuScreen.reloadScreenGraphics]; the remaining setup
     * callbacks (`SaveMenu_Init`, ...) stay in [SaveMenuNewGame.Hooks] for the remaining `PC-11`
     * tasks.
     *
     * @param d the deps [assemble] was called with
     * @param ram `gPlaySt`, flags and convoy that `WriteNewGameSave` initialises
     * @param keys key status the difficulty select reads
     * @param startBgmVolumeChange `StartBgmVolumeChange`
     * @param afterWrite called after the new game is written (e.g. flush SRAM to storage)
     * @param readSuspendSave `ReadSuspendSave(slot)`, run by `PostSaveMenuHandler` on Resume
     * @param readGameSave `ReadGameSave(slot)`, run by `PostSaveMenuHandler` on Restart
     */
    public fun wireNewGame(
        result: Result,
        d: Deps,
        ram: NewGameRam,
        keys: KeyStatus,
        startBgmVolumeChange: (Int, Int, Int, Int) -> Unit = { _, _, _, _ -> },
        afterWrite: () -> Unit = {},
        readSuspendSave: (Int) -> Unit = {},
        readGameSave: (Int) -> Unit = {},
    ): NewGameWiring {
        val bridge = SaveMenuNewGame(d.engine, d.hardware, d.saveLib, ram, d.archivedFade)
        bridge.hooks.startBgmVolumeChange = startBgmVolumeChange
        bridge.hooks.postSaveMenuHandler = result.menu.hooks.postSaveMenuHandler
        bridge.hooks.saveSlotSelectLoop = result.menu.hooks.saveSlotSelectLoop
        val difficulty = DifficultyMenu(
            d.engine, d.hardware, d.rom, d.playSt, d.text, d.messages, d.archivedFade,
            keys = keys, layers = d.layers,
        )
        difficulty.hooks.playSoundEffect = d.playSoundEffect
        difficulty.hooks.setDifficultyChoice = { choice, b ->
            result.menu.saveMenuSetDifficultyChoice(choice, b)
        }
        val sprites = DifficultyMenuSprites(d.engine, d.hardware, d.layers, d.rom)
        difficulty.wireSprites(sprites)
        bridge.hooks.newNewGameDifficultySelect =
            ProcFunc { difficulty.newNewGameDifficultySelect(it) }
        bridge.hooks.reloadScreenGraphics = ProcFunc { result.screen.reloadScreenGraphics(it) }
        val mainLoop = SaveMenuMainLoop(d.engine, keys, d.saveLib)
        mainLoop.hooks.playSoundEffect = d.playSoundEffect
        mainLoop.hooks.startBgmVolumeChange = startBgmVolumeChange
        val helpPrompt = HelpPromptSprite(d.engine, d.layers, d.hardware, d.rom)
        mainLoop.hooks.startHelpPromptSprite = { x, y, z, parent ->
            helpPrompt.startHelpPromptSprite(x, y, z, parent)
        }
        val helpBox = HelpBox(
            d.engine, d.layers, d.hardware, d.rom, d.text, helpPrompt, d.messages,
            textSpeed = { d.playSt.textSpeed },
        )
        val specialPrefix = MsgSpecialPrefix(d.rom, d.messages, d.playSt, d.actionItem::invoke)
        val nodeData = WmNodeData(d.rom)
        helpBox.hooks.playSoundEffect = d.playSoundEffect
        helpBox.hooks.stringInsertSpecialPrefix = specialPrefix::stringInsertSpecialPrefixByCtrl
        helpBox.hooks.drawExtInfoLabels = { kind, _ ->
            if (kind == HelpBox.HB_EXTINFO_SAVEINFO) helpBox.drawHelpBoxSaveMenuLabels()
        }
        helpBox.hooks.drawExtInfoStats = { kind, _ ->
            if (kind == HelpBox.HB_EXTINFO_SAVEINFO) {
                helpBox.drawHelpBoxSaveMenuStats(
                    getWmNodeName = {
                        val rt = result.menu.rTextData
                        if (rt.pid == 0 || rt.nodeId < 0) {
                            null
                        } else {
                            val msgId = if (rt.nodeId < WmNodeData.NODE_COUNT) {
                                nodeData.nameTextId(rt.nodeId)
                            } else {
                                MSG_DASHES_WM
                            }
                            d.messages.getStringFromIndex(msgId)
                        }
                    },
                    getLeaderLevel = {
                        val rt = result.menu.rTextData
                        if (rt.pid == 0 || rt.level < 0) -1 else rt.level
                    },
                )
            }
        }
        result.selectLoop.hooks.tryMoveSaveSlotCursor = mainLoop::saveMenuTryMoveSaveSlotCursor
        result.selectLoop.hooks.loadSaveMenuInfo = { slot ->
            result.menu.loadSaveMenuInfo(slot, d.rom)
        }
        result.selectLoop.hooks.closeHelpBox = helpBox::closeHelpBox
        result.selectLoop.hooks.startSuspendLostHelpBox = {
            val chr = HelpBox.OBJCHR_SAVEMENU_SLOTSEL_HELPBOX
            helpBox.loadHelpBoxGfx(
                HelpBox.OBJ_VRAM0 + chr * HelpBox.TILE_SIZE_4BPP,
                HelpBox.OBJPAL_SAVEMENU_SLOTSEL_HELPBOX,
            )
            helpBox.startHelpBoxExtNoHelpSprite(48, 48, MSG_882)
        }
        result.selectLoop.hooks.startSlotInfoHelpBox = { y ->
            val chr = HelpBox.OBJCHR_SAVEMENU_SLOTSEL_HELPBOX
            helpBox.loadHelpBoxGfx(
                HelpBox.OBJ_VRAM0 + chr * HelpBox.TILE_SIZE_4BPP,
                HelpBox.OBJPAL_SAVEMENU_SLOTSEL_HELPBOX,
            )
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
            d.saveLib.copyGameSave(from, to)
            afterWrite()
        }
        result.selectLoop.hooks.invalidateGameSave = { slot ->
            d.saveLib.invalidateGameSave(slot)
            afterWrite()
        }
        result.postSaveMenu.effects.readSuspendSave = readSuspendSave
        result.postSaveMenu.effects.readGameSave = readGameSave
        result.postSaveMenu.effects.startBgmVolumeChange = {
            startBgmVolumeChange(BGM_EXIT_VOLUME, BGM_EXIT_END, BGM_EXIT_DURATION, 0)
        }
        val start = SaveMenuStart(
            d.engine, d.hardware, d.rom, d.playSt, bridge.script, result.menu,
            SaveMenuChoice(extras = SaveExtras(d.saveLib)),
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
            ProcFunc { d.engine.goto(it, SaveMenuNewGame.PL_MAIN_LOOP) }
        return NewGameWiring(bridge, difficulty, sprites, mainLoop, start)
    }

    private const val BGM_EXIT_VOLUME = 0xC0
    private const val BGM_EXIT_END = 0x100
    private const val BGM_EXIT_DURATION = 0x10

    /** `MSG_882`, the "suspended data will be lost" message of the confirm help box. */
    private const val MSG_882 = 0x882
    private const val MSG_DASHES_WM = 0x66D
    private const val SLOT_INFO_HELP_X = 0x50

    /** `Make6C_SaveMenuPostChapter` for [GameControl.Hooks.makeSaveMenuPostChapter]. */
    public fun makeHook(result: Result): (Proc) -> Unit = { parent ->
        result.menu.make6cSaveMenuPostChapter(parent)
    }
}
