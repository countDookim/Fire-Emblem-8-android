package fe8.game

import fe8.game.bm.ActiveUnit
import fe8.game.bm.AttackMapSelect
import fe8.game.bm.AttackRange
import fe8.game.bm.AttackTargets
import fe8.game.bm.BMapMain
import fe8.game.bm.BattleForecast
import fe8.game.bm.BattleForecastHelp
import fe8.game.bm.BattleGenerate
import fe8.game.bm.BattleMapNodes
import fe8.game.bm.BattleMapStart
import fe8.game.bm.BmBattle
import fe8.game.bm.BmMap
import fe8.game.bm.BmMapRender
import fe8.game.bm.BmSt
import fe8.game.bm.CamMove
import fe8.game.bm.ChapterData
import fe8.game.bm.ChapterMapGfx
import fe8.game.bm.ChapterTitle
import fe8.game.bm.CombatAction
import fe8.game.bm.DoorAndChestKey
import fe8.game.bm.EkrBattleMainLoop
import fe8.game.bm.EntityBmMaps
import fe8.game.bm.ItemInfo
import fe8.game.bm.ItemMenuLine
import fe8.game.bm.ItemUse
import fe8.game.bm.MapAnimApi
import fe8.game.bm.MapAnimExpBar
import fe8.game.bm.MapAnimInfoBox
import fe8.game.bm.MapAnimScanline
import fe8.game.bm.MapCursor
import fe8.game.bm.MapLevelUpFrame
import fe8.game.bm.MapLevelUpStats
import fe8.game.bm.MapMenu
import fe8.game.bm.MeleeBattleAnimationDispatcher
import fe8.game.bm.MenuItemPanel
import fe8.game.bm.MenuTargets
import fe8.game.bm.MoveLimitView
import fe8.game.bm.Mu
import fe8.game.bm.MuProc
import fe8.game.bm.MuUnit
import fe8.game.bm.PlaySt
import fe8.game.bm.PlayerInterface
import fe8.game.bm.PlayerPhase
import fe8.game.bm.ResetCursorPosition
import fe8.game.bm.SelectTargets
import fe8.game.bm.StealMenu
import fe8.game.bm.SupportReliance
import fe8.game.bm.TargetSelection
import fe8.game.bm.UnitActionMenu
import fe8.game.bm.UnitLoader
import fe8.game.bm.UnitFacing
import fe8.game.bm.UnitSpriteHandles
import fe8.game.bm.UnitSprites
import fe8.game.bm.UnitSpritesOam
import fe8.game.bm.UnitTable
import fe8.game.chapterstatus.ChapterStatusHelp
import fe8.game.chapterstatus.ChapterStatusInput
import fe8.game.chapterstatus.ChapterStatusScreen
import fe8.game.chapterstatus.ChapterStatusSprites
import fe8.game.chapterstatus.ChapterStatusText
import fe8.game.config.ConfigUiState
import fe8.game.config.OptionsScreen
import fe8.game.config.OptionsSprites
import fe8.game.guide.GuideDetails
import fe8.game.guide.GuideDraw
import fe8.game.guide.GuideListScroll
import fe8.game.guide.GuideScreen
import fe8.game.guide.GuideSprites
import fe8.game.guide.GuideState
import fe8.game.minimap.MinimapAnim
import fe8.game.minimap.MinimapInput
import fe8.game.minimap.MinimapPalette
import fe8.game.minimap.MinimapScreen
import fe8.game.minimap.MinimapState
import fe8.game.minimap.MinimapTerrain
import fe8.game.event.EventInfos
import fe8.game.mapanim.ApProcs
import fe8.game.mapanim.MapLevelUpAnnouncement
import fe8.game.mapanim.MapLevelUpGainLabels
import fe8.game.save.PidStats
import fe8.game.scene.FaceState
import fe8.game.scene.IntBinaryOperator
import fe8.game.scene.IntConsumer
import fe8.game.scene.IntSupplier
import fe8.game.scene.IntUnaryOperator
import fe8.game.scene.TalkScene
import fe8.game.statscreen.StatBarGfx
import fe8.game.statscreen.StatScreen
import fe8.game.statscreen.StatScreenChrome
import fe8.game.statscreen.StatScreenEffects
import fe8.game.statscreen.StatScreenFace
import fe8.game.statscreen.StatScreenHelp
import fe8.game.statscreen.StatScreenLeftPanel
import fe8.game.statscreen.StatScreenPage0
import fe8.game.statscreen.StatScreenPage1
import fe8.game.statscreen.StatScreenPage2
import fe8.game.statscreen.StatScreenState
import fe8.game.ui.GreenText
import fe8.game.ui.HelpBox
import fe8.game.ui.HelpBoxExtInfo
import fe8.game.ui.HelpBoxMoveCtrl
import fe8.game.ui.HelpPromptSprite
import fe8.game.ui.ItemIcon
import fe8.game.ui.Menu
import fe8.game.ui.MenuScrollBar
import fe8.game.ui.MsgSpecialPrefix
import fe8.game.ui.MuralBackground
import fe8.game.ui.UiFrame
import fe8.game.ui.UiHand
import fe8.game.unitlist.UnitListInput
import fe8.game.unitlist.UnitListPageSlide
import fe8.game.unitlist.UnitListPages
import fe8.game.unitlist.UnitListScreen
import fe8.game.unitlist.UnitListSort
import fe8.game.unitlist.UnitListSprites
import fe8.game.unitlist.UnitListState
import fe8.game.worldmap.WorldMapApHost
import gbafe.core.flags.EventFlags
import gbafe.input.KeyStatus
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.render.ArchivedPaletteFade
import gbafe.render.FadeCore
import gbafe.render.PaletteFade
import gbafe.render.ScreenFade
import gbafe.render.SpriteAnimPlayer

/**
 * Connects the ported player phase parts to [PlayerPhase.hooks] for the real game (PP-17): the
 * range squares, the unit and map menus, the side windows, the MU walk, the post-action events
 * and the suspend save. Everything is created once here; the hooks allocate nothing per frame.
 *
 * What stays a stand-in is listed with its plan row on the declarations below: the attack
 * (`M6-C`), the item commands and traps (`M6-H`), the info screens (`M6-F`), and chapter end
 * events (`M6-E`).
 */
internal class PlayerPhaseWiring(
    private val engine: ProcEngine,
    private val rom: RomView,
    private val hw: gbafe.render.BgHardware,
    private val bm: BmSt,
    private val playSt: PlaySt,
    private val map: BmMap,
    private val units: UnitTable,
    private val flags: EventFlags,
    private val keys: KeyStatus,
    private val clock: IntSupplier,
    private val sound: SoundWrapper,
    private val loop: GameLoop,
    private val camMove: CamMove,
    private val render: BmMapRender,
    private val entityMaps: EntityBmMaps,
    private val talk: TalkScene,
    private val handles: UnitSpriteHandles,
    /** `InitBmBgLayers` and `LoadObjUIGfx` for the map animation's clean-up. */
    private val mapGfx: ChapterMapGfx,
    /** The per-line palette writes of the info box's gradient (`LineTable.writePalette`). */
    private val gradientLines: MapAnimScanline.PaletteLineWriter,
    private val mu: Mu,
    private val active: ActiveUnit,
    private val unitLoader: UnitLoader,
    private val battleMapKind: () -> Int,
    /** `gTrapArray`, read by the attack target list. */
    traps: ByteArray,
    /** `ResetIconGraphics`, called by the unit menu's Attack. */
    private val resetIcons: () -> Unit,
    /** `LoadIconPalettes(palId)`. */
    private val loadIconPalettes: IntConsumer,
    /** `DrawnIconLookupTable` and `IconGFXIDLookupTable`, read by the item rows. */
    private val drawnIconLookupTable: ByteArray,
    private val iconGfxIdLookupTable: ByteArray,
    private val mapCursor: MapCursor,
    /** The battle units and the forecast battle (`gBattleActor`, `BattleGenerateSimulation`). */
    internal val battle: BmBattle,
    private val battleGenerate: BattleGenerate,
    /** `EventEngineExists`, which the forecast waits on. */
    private val eventEngineExists: () -> Boolean,
    /** `BattleEventEngineExists`. */
    private val battleEventEngineExists: () -> Boolean = { false },
    /** Per-unit battle stats (`gPidStatsData`). */
    private val pidStats: PidStats? = null,
    /** `ApplyUnitSpritePalettes` for the stat screen graphics setup. */
    private val applyUnitSpritePalettes: () -> Unit = {},
    /** `BMapDispSuspend` for suspending map display while the stat screen is open. */
    private val bMapDispSuspend: () -> Unit = {},
    /** `BMapDispResume` for resuming map display when the stat screen closes. */
    private val bMapDispResume: () -> Unit = {},
    /** `IsFirstPlaythrough` for BWL record visibility on Page 0. */
    private val isFirstPlaythrough: () -> Boolean = { true },
    /** `gActionData.item` (`u16` packed item ID), read by `StringInsertSpecialPrefixByCtrl`. */
    private val actionItem: IntSupplier = IntSupplier { 0 },
    /** `CallSuspendPromptEvent()` for the map menu's Suspend command. */
    private val callSuspendPromptEvent: () -> Unit = {},
    private val screenFade: ScreenFade,
    private val fadeCore: FadeCore,
    private val unitSprites: UnitSprites,
    private val unitSpritesOam: UnitSpritesOam,
    private val chapterData: ChapterData,
    private val battleMapNodes: BattleMapNodes,
    private val chapterTitle: ChapterTitle,
    private val muralBackground: MuralBackground,
    private val getGlobalCompletionCount: () -> Int = { 0 },
    private val refreshUnitSprites: () -> Unit = {},
) {
    private val items = ItemInfo(rom)
    private val uiHand = UiHand(rom, loop.sprites)
    private val helpPrompt = HelpPromptSprite(engine, loop.sprites, hw, rom)
    private val specialPrefix = MsgSpecialPrefix(rom, talk.messages, playSt, actionItem::invoke)

    /** The shared help box controller of the stat screen, menus, and battle forecast. */
    internal val helpBox: HelpBox = HelpBox(
        engine = engine,
        layers = loop.sprites,
        hardware = hw,
        rom = rom,
        text = talk.text,
        helpPrompt = helpPrompt,
        messages = talk.messages,
        textSpeed = { playSt.textSpeed },
    ).also { box ->
        box.hooks.playSoundEffect = { song -> sound.playSoundEffect(song) }
        box.hooks.stringInsertSpecialPrefix = specialPrefix::stringInsertSpecialPrefixByCtrl
        box.hooks.uiHandPrevDisplay = { uiHand.prevX to uiHand.prevY }
        HelpBoxExtInfo(items, talk.messages, talk.text).wireExtInfo(box)
    }

    /** The moving help-box navigator shared by the stat screen and battle forecast. */
    internal val helpBoxMoveCtrl: HelpBoxMoveCtrl = HelpBoxMoveCtrl(
        engine = engine,
        helpBox = helpBox,
        uiHand = uiHand,
    ).also {
        it.hooks.newKeysSource = IntSupplier { keys.newKeys }
        it.hooks.repeatedKeysSource = IntSupplier { keys.repeatedKeys }
        it.hooks.clockSource = clock
        it.hooks.playSoundEffect = { song -> sound.playSoundEffect(song) }
    }

    /** The unit menu, the map menu and their callbacks. */
    val menu: Menu = Menu(
        engine, rom, hw, talk.text, talk.messages, keys, uiHand,
        GreenText(engine, rom, hw, clock), camMove.script,
    ).also {
        it.hooks.lockGame = { loop.lockGame() }
        it.hooks.unlockGame = { loop.unlockGame() }
        it.hooks.playSoundEffect = { song -> sound.playSoundEffect(song) }
        it.hooks.gameClock = clock
        it.hooks.loadHelpBoxGfx = helpBox::loadHelpBoxGfx
        it.hooks.closeHelpBox = helpBox::closeHelpBox
    }

    /** The range squares of the movement and attack range. */
    val moveLimitView: MoveLimitView = MoveLimitView(engine, bm, map, hw, rom, render).also {
        it.gameClock = clock
    }

    /** The terrain, goal and unit windows. */
    val playerInterface: PlayerInterface = PlayerInterface(
        engine, bm, playSt, units, rom, hw, loop.oam, talk.text, talk.messages, camMove.script,
        GreenText(engine, rom, hw, clock),
    )

    private val attackRange =
        AttackRange(map, units, items, entityMaps, unitLoader)
    internal val unitMenu =
        UnitActionMenu(units, active, items, unitLoader, map, attackRange, hw, bm, playSt)
    private val itemLine = ItemMenuLine(
        talk.text, items, talk.messages, hw, rom, drawnIconLookupTable, iconGfxIdLookupTable,
    )
    /** The battle forecast window; set once [wire] has run the attack select. */
    lateinit var forecast: BattleForecast
        private set

    /** Whether [forecast] has been built. */
    val isForecastReady: Boolean get() = this::forecast.isInitialized

    /** The battle forecast help controller; set once [wire] has run the attack select. */
    internal lateinit var battleForecastHelp: BattleForecastHelp
        private set

    /** Whether [battleForecastHelp] has been built. */
    val isBattleForecastHelpReady: Boolean get() = this::battleForecastHelp.isInitialized

    /** The map battle exp bar; set by [wireAction]. */
    lateinit var expBar: MapAnimExpBar
        private set

    /** The level-up announcement display started when exp passes 100; set by [wireAction]. */
    lateinit var levelUp: MapLevelUpAnnouncement
        private set

    /** The map animation API; set by [wireAction]. */
    internal lateinit var mapAnim: MapAnimApi
        private set
    private val menuItemPanel = MenuItemPanel(
        engine, units, battle, items, unitLoader, bm, talk.text, talk.messages, hw, rom,
        drawnIconLookupTable, iconGfxIdLookupTable,
    ) { x, y, isDown -> forecast.updateStatArrowSprites(x, y, isDown) }
    private val attackTargets =
        AttackTargets(map, units, items, attackRange, traps, SelectTargets())
    private val menuTargets = MenuTargets(
        attackTargets, entityMaps, units, rom, SupportReliance(rom, units, playSt),
    )
    private val targetSelection = TargetSelection(
        engine, attackTargets.targets, keys, camMove,
    ) { UiFrame.clearBg0Bg1(hw) }.also {
        it.hooks.playSoundEffect = { song -> sound.playSoundEffect(song) }
        it.hooks.endFaceById = { slot -> menu.hooks.endFaceById(slot) }
        it.hooks.putMapCursor =
            PlayerPhase.PutMapCursor { x, y, kind -> mapCursor.put(x, y, kind) }
        it.hooks.lockGame = { loop.lockGame() }
        it.hooks.unlockGame = { loop.unlockGame() }
    }

    private lateinit var attackSelect: AttackMapSelect

    private val mapMenu = MapMenu(
        engine, rom, playSt, flags, hw, talk.text, talk.messages,
    ) { fe8PlayerPhaseScript() }
    private val adjustFromXi = ResetCursorPosition(engine, bm, playSt, units, camMove)
    private lateinit var playerPhaseScript: () -> gbafe.proc.ProcScript

    private val greenText = GreenText(engine, rom, hw, clock)
    private val archivedFade = ArchivedPaletteFade(PaletteFade(hw, engine), hw, engine)
    private val effectivePidStats: PidStats = pidStats ?: PidStats(rom)
    private val statBarGfx = StatBarGfx()
    private val statScreenFace = StatScreenFace(rom)
    private val uiMuUnit = MuUnit(address = 0, xPos = 0, yPos = 0, classId = 0, state = 0)
    internal val statScreenState = StatScreenState()
    private val statScreenLeftPanel = StatScreenLeftPanel(
        state = statScreenState,
        hardware = hw,
        rom = rom,
        units = units,
        unitLoader = unitLoader,
        battle = battle,
        pidStats = effectivePidStats,
        playSt = playSt,
        bmSt = bm,
        text = talk.text,
        messages = talk.messages,
        isFirstPlaythrough = isFirstPlaythrough,
    )
    private val statScreenPage0 = StatScreenPage0(
        state = statScreenState,
        hardware = hw,
        rom = rom,
        units = units,
        battle = battle,
        reliance = battle.supportReliance,
        leftPanel = statScreenLeftPanel,
        text = talk.text,
        messages = talk.messages,
        statBarGfx = statBarGfx,
        drawnIconLookupTable = drawnIconLookupTable,
        iconGfxIdLookupTable = iconGfxIdLookupTable,
    )
    private val statScreenPage1 = StatScreenPage1(
        state = statScreenState,
        rom = rom,
        units = units,
        unitLoader = unitLoader,
        items = items,
        battle = battle,
        leftPanel = statScreenLeftPanel,
        text = talk.text,
        messages = talk.messages,
        itemMenuLine = itemLine,
    )
    private val statScreenPage2 = StatScreenPage2(
        state = statScreenState,
        hardware = hw,
        rom = rom,
        units = units,
        items = items,
        reliance = battle.supportReliance,
        text = talk.text,
        messages = talk.messages,
        statBarGfx = statBarGfx,
        drawnIconLookupTable = drawnIconLookupTable,
        iconGfxIdLookupTable = iconGfxIdLookupTable,
    )
    private val statScreenChrome = StatScreenChrome(
        engine = engine,
        rom = rom,
        hardware = hw,
        oam = loop.oam,
        layers = loop.sprites,
        state = statScreenState,
        gameClock = { clock() },
        units = units,
        updateStatArrowSprites = { x, y, isDown -> forecast.updateStatArrowSprites(x, y, isDown) },
        lcd = hw.lcd,
    ).also { it.clockSource = clock }
    private val statScreenEffects = StatScreenEffects(
        engine = engine,
        hardware = hw,
        state = statScreenState,
        units = units,
        lcd = hw.lcd,
    )
    internal val statScreen = StatScreen(
        engine = engine,
        rom = rom,
        hardware = hw,
        playSt = playSt,
        units = units,
        pidStats = effectivePidStats,
        state = statScreenState,
    )
    internal val statScreenHelp = StatScreenHelp(
        state = statScreenState,
        helpBox = helpBox,
        moveCtrl = helpBoxMoveCtrl,
        rom = rom,
        units = units,
        itemInfo = items,
        supportReliance = battle.supportReliance,
    )
    internal val chapterStatus = ChapterStatusScreen(
        engine = engine,
        rom = rom,
        hardware = hw,
        playSt = playSt,
        units = units,
        text = talk.text,
        fade = screenFade,
        helpPromptSprite = helpPrompt,
        unitSprites = unitSprites,
        battleMapNodes = battleMapNodes,
    )
    internal val chapterStatusText = ChapterStatusText(
        rom = rom,
        hardware = hw,
        playSt = playSt,
        units = units,
        unitLoader = unitLoader,
        chapterData = chapterData,
        text = talk.text,
        messages = talk.messages,
        unitSprites = unitSprites,
        battleMapNodes = battleMapNodes,
        statusScreenSt = chapterStatus.statusScreenSt,
        setupFont = chapterStatus::setupFont,
        putFaceChibi = playerInterface::putFaceChibi,
    )
    internal val chapterStatusHelp = ChapterStatusHelp(helpBox, helpBoxMoveCtrl)
    internal val chapterStatusSprites = ChapterStatusSprites(
        rom = rom,
        hardware = hw,
        sprites = loop.sprites,
        playSt = playSt,
        text = talk.text,
        chapterMapGfx = mapGfx,
        chapterTitle = chapterTitle,
        unitSprites = unitSprites,
        unitSpritesOam = unitSpritesOam,
        gameClock = loop.clock,
    )
    internal val chapterStatusInput = ChapterStatusInput(
        engine = engine,
        keys = keys,
        units = units,
        statScreenState = statScreenState,
        helpPromptSprite = helpPrompt,
        startChapterStatusHelpBox = chapterStatusHelp::startChapterStatusHelpBox,
        drawChapterStatusTextForUnit = chapterStatusText::drawChapterStatusTextForUnit,
        statusScreenSpriteDrawScript = { chapterStatusSprites.script },
        adjustsFromXiScript = { adjustFromXi.adjustsFromXiScript },
        playSoundEffect = { song -> sound.playSoundEffect(song) },
    )

    internal val menuScrollBar = MenuScrollBar(engine, rom, hw, loop.sprites)
    internal val configUiState = ConfigUiState()
    internal val optionsScreen = OptionsScreen(
        engine = engine,
        rom = rom,
        hardware = hw,
        playSt = playSt,
        chapterMapGfx = mapGfx,
        text = talk.text,
        messages = talk.messages,
        uiState = configUiState,
    )
    internal val optionsSprites = OptionsSprites(
        rom = rom,
        hardware = hw,
        sprites = loop.sprites,
        uiHand = uiHand,
        menuScrollBar = menuScrollBar,
        optionsScreen = optionsScreen,
        uiState = configUiState,
        gameClock = loop.clock,
        getGameOption = optionsScreen::getGameOption,
    )
    internal val guideState = GuideState()
    internal val guideScreen = GuideScreen(
        engine = engine,
        rom = rom,
        hardware = hw,
        playSt = playSt,
        flags = flags,
        text = talk.text,
        messages = talk.messages,
        state = guideState,
    )
    internal val guideDraw = GuideDraw(
        rom = rom,
        hardware = hw,
        flags = flags,
        text = talk.text,
        messages = talk.messages,
        state = guideState,
    )
    internal val guideSprites = GuideSprites(
        rom = rom,
        hardware = hw,
        sprites = loop.sprites,
        uiHand = uiHand,
        menuScrollBar = menuScrollBar,
        state = guideState,
        gameClock = loop.clock,
    )
    internal val guideListScroll = GuideListScroll(
        engine = engine,
        rom = rom,
        hardware = hw,
        flags = flags,
        keys = keys,
        text = talk.text,
        messages = talk.messages,
        state = guideState,
        draw = guideDraw,
        putBottomBarText = guideScreen::putGuideBottomBarText,
    )
    internal val guideDetails = GuideDetails(
        engine = engine,
        rom = rom,
        hardware = hw,
        flags = flags,
        keys = keys,
        text = talk.text,
        messages = talk.messages,
        state = guideState,
        draw = guideDraw,
        listScroll = guideListScroll,
        playSoundEffect = { song -> sound.playSoundEffect(song) },
        lockMenuScrollBar = menuScrollBar::lockMenuScrollBar,
        unlockMenuScrollBar = menuScrollBar::unlockMenuScrollBar,
        endMenuScrollBar = menuScrollBar::endMenuScrollBar,
        endMuralBackground = muralBackground::endMuralBackground,
        drawSpritesScript = { guideSprites.script },
    )
    internal val minimapState = MinimapState()
    internal val minimapTerrain = MinimapTerrain(map)
    internal val minimapScreen = MinimapScreen(
        engine = engine,
        rom = rom,
        hardware = hw,
        map = map,
        terrain = minimapTerrain,
        state = minimapState,
    )
    internal val minimapAnim = MinimapAnim(
        engine = engine,
        rom = rom,
        hardware = hw,
        state = minimapState,
    )
    internal val minimapPalette = MinimapPalette(
        hardware = hw,
        gameClock = loop.clock,
        state = minimapState,
    )
    internal val minimapInput = MinimapInput(
        engine = engine,
        hardware = hw,
        map = map,
        bmSt = bm,
        keys = keys,
        state = minimapState,
    )
    private val unitListDrawnIcons = ByteArray(ItemIcon.MAX_ICON_COUNT * ItemIcon.ICON_ENTRY_SIZE)
    private val unitListIconGfxIds = ByteArray(ItemIcon.MAX_ICON_GFX_COUNT)
    internal val unitListState = UnitListState()
    internal val unitList = UnitListScreen(
        engine = engine,
        rom = rom,
        hardware = hw,
        playSt = playSt,
        units = units,
        battle = battle,
        unitSprites = unitSprites,
        chapterMapGfx = mapGfx,
        greenText = greenText,
        helpBox = helpBox,
        screenFade = screenFade,
        text = talk.text,
        messages = talk.messages,
        state = unitListState,
        drawnIconLookupTable = unitListDrawnIcons,
        iconGfxIdLookupTable = unitListIconGfxIds,
    )
    internal val unitListPages = UnitListPages(
        rom = rom,
        hardware = hw,
        units = units,
        unitLoader = unitLoader,
        battle = battle,
        text = talk.text,
        messages = talk.messages,
        state = unitListState,
        items = items,
        drawnIconLookupTable = unitListDrawnIcons,
        iconGfxIdLookupTable = unitListIconGfxIds,
    )
    internal val unitListSort = UnitListSort(
        rom = rom,
        units = units,
        battle = battle,
        state = unitListState,
    )
    internal val unitListInput = UnitListInput(
        engine = engine,
        rom = rom,
        hardware = hw,
        keys = keys,
        playSt = playSt,
        units = units,
        statScreenState = statScreenState,
        greenText = greenText,
        helpBox = helpBox,
        text = talk.text,
        state = unitListState,
        drawnIconLookupTable = unitListDrawnIcons,
        iconGfxIdLookupTable = unitListIconGfxIds,
    )
    internal val unitListPageSlide = UnitListPageSlide(
        engine = engine,
        rom = rom,
        hardware = hw,
        state = unitListState,
        drawnIconLookupTable = unitListDrawnIcons,
        iconGfxIdLookupTable = unitListIconGfxIds,
    )
    internal val unitListSprites = UnitListSprites(
        engine = engine,
        rom = rom,
        hardware = hw,
        keys = keys,
        sprites = loop.sprites,
        uiHand = uiHand,
        menuScrollBar = menuScrollBar,
        unitSprites = unitSprites,
        unitSpritesOam = unitSpritesOam,
        unitListState = unitListState,
        clockSource = loop.clock,
    )

    private fun fe8PlayerPhaseScript() = playerPhaseScript()

    /**
     * Sets every hook of [phase] that has a ported implementation; the rest keeps its default
     * (stand-ins, M6-C to M6-I, listed on [PlayerPhase.Hooks]). [main] is the BMapMain whose
     * suspend save is written, [infos] the event lists.
     */
    fun wire(phase: PlayerPhase, main: BMapMain, infos: EventInfos) {
        playerPhaseScript = { phase.script }
        wireInterface(phase)
        wireMenus(phase, infos)
        wireRange(phase)
        wireMovement(phase)
        wireAction(phase, main, infos)
        wireStatScreen(phase)
        wireStatScreenReturn(phase)
        wireChapterStatus()
        wireUnitList()
        wireOptions()
        wireGuide()
        wireMinimap(phase)
        wireStandIns(phase)
    }

    private fun wireChapterStatus() {
        chapterStatus.hooks.apply {
            lockGame = { loop.lockGame() }
            unlockGame = { loop.unlockGame() }
            bMapDispSuspend = this@PlayerPhaseWiring.bMapDispSuspend
            bMapDispResume = this@PlayerPhaseWiring.bMapDispResume
            refreshBMapGraphics = this@PlayerPhaseWiring::refreshBMapGraphics
            getGlobalCompletionCount = this@PlayerPhaseWiring.getGlobalCompletionCount
            startMuralBackground = { parent, vramOffset, pal ->
                muralBackground.startMuralBackground(parent, vramOffset, pal)
            }
            endMuralBackground = { muralBackground.endMuralBackground() }
            drawText = chapterStatusText::drawText
            loopKeyHandler = chapterStatusInput::loopKeyHandler
            onEnd = chapterStatusInput::onEnd
            focusLeaderUnit = chapterStatusInput::focusLeaderUnit
            sub8013F58 = fadeCore::startFastFadeToDark
            statusScreenSpriteDrawScript = { chapterStatusSprites.script }
        }
    }

    private fun wireUnitList() {
        unitList.wireStatScreenCallbacks()
        unitList.hooks.apply {
            lockGame = { loop.lockGame() }
            unlockGame = { loop.unlockGame() }
            bMapDispSuspend = this@PlayerPhaseWiring.bMapDispSuspend
            bMapDispResume = this@PlayerPhaseWiring.bMapDispResume
            refreshBMapGraphics = this@PlayerPhaseWiring::refreshBMapGraphics
            endAllMus = { mu.endAllMus() }
            canUnitSupportNow = battle.supportReliance::canUnitSupportNow
            sortUnitList = unitListSort::sortUnitList
            drawSortKeyLabel = unitListPages::sub8090238
            putRow = unitListPages::putRow
            drawPageHeaders = unitListPages::sub8092298
            spriteProcScript = { unitListSprites.script }
            startMuralBackground = { parent, vramOffset, pal ->
                muralBackground.startMuralBackground(parent, vramOffset, pal)
            }
            loopMain = unitListInput::sub8091AEC
            onEnd = unitListInput::unitListOnEnd
            startPageChange = unitListPageSlide::startPageChange
            pageChangeOut = unitListPageSlide::sub8091D54
            pageChangeIn = unitListPageSlide::sub8091F10
            setStatScreenConfig = statScreenState::setStatScreenConfig
            getLastStatScreenUid = statScreenState::getLastStatScreenUid
            openStatScreen = statScreen::startStatScreen
        }
        unitListInput.hooks.apply {
            playSoundEffect = { song -> sound.playSoundEffect(song) }
            sortUnitList = unitListSort::sortUnitList
            putRow = unitListPages::putRow
            drawSortKeyLabel = unitListPages::sub8090238
            updateWeaponIconCache = unitListPages::sub8090358
        }
        unitListPageSlide.hooks.apply {
            putRow = unitListPages::putRow
            drawColumnNames = unitListPages::drawColumnNames
            drawSortKeyLabel = unitListPages::sub8090238
            drawPageHeaders = unitListPages::sub8092298
        }
    }

    private fun wireOptions() {
        optionsScreen.wireSelfCallbacks()
        optionsScreen.hooks.apply {
            keys = this@PlayerPhaseWiring.keys
            playSoundEffect = { song -> sound.playSoundEffect(song) }
            startMenuScrollBarExt = { parent, x, y, vramOff, pal ->
                menuScrollBar.startMenuScrollBarExt(parent, x, y, vramOff, pal)
            }
            endMenuScrollBar = menuScrollBar::endMenuScrollBar
            startMuralBackgroundExt = { parent, palERows, palFRows ->
                muralBackground.startMuralBackgroundExt(parent, palERows, palFRows, 0)
            }
            endMuralBackground = muralBackground::endMuralBackground
            drawSpritesScript = { optionsSprites.script }
            lockGame = { loop.lockGame() }
            unlockGame = { loop.unlockGame() }
            bMapDispSuspend = this@PlayerPhaseWiring.bMapDispSuspend
            bMapDispResume = this@PlayerPhaseWiring.bMapDispResume
            refreshBMapGraphics = this@PlayerPhaseWiring::refreshBMapGraphics
            endHelpBox = helpBox::endHelpBox
            newFadeOut = { speed, parent -> archivedFade.newFadeOut(speed, parent) }
            fadeOutExists = archivedFade::fadeOutExists
            newFadeIn = { speed, parent -> archivedFade.newFadeIn(speed, parent) }
            fadeInExists = archivedFade::exists
            startFastFadeToBlack = screenFade::startFastFadeToBlack
            startFastFadeFromBlack = { screenFade.startFadeFromBlack(0x40) }
            waitForFade = screenFade::waitForFade
        }
    }

    private fun wireGuide() {
        guideScreen.hooks.apply {
            startMuralBackgroundExt = { parent, a, b, palOffset ->
                muralBackground.startMuralBackgroundExt(parent, a, b, palOffset, 0)
            }
            startMenuScrollBarExt = { parent, x, y, chr, pal ->
                menuScrollBar.startMenuScrollBarExt(parent, x, y, chr, pal)
            }
            updateMenuScrollBarConfig = menuScrollBar::updateMenuScrollBarConfig
            unlockMenuScrollBar = menuScrollBar::unlockMenuScrollBar
            drawSpritesScript = { guideSprites.script }
            drawCategories = guideDraw::drawInitialCategories
            drawEntries = guideDraw::drawEntries
            mainLoop = guideDetails::guideMainLoop
            onEnd = guideDetails::guideOnEnd
            lockGame = { loop.lockGame() }
            unlockGame = { loop.unlockGame() }
            bMapDispSuspend = this@PlayerPhaseWiring.bMapDispSuspend
            bMapDispResume = this@PlayerPhaseWiring.bMapDispResume
            refreshBMapGraphics = this@PlayerPhaseWiring::refreshBMapGraphics
            startGreenText = greenText::startGreenText
            endGreenText = greenText::endGreenText
            startFastFadeToBlack = screenFade::startFastFadeToBlack
            startFastFadeFromBlack = { screenFade.startFadeFromBlack(0x40) }
            waitForFade = screenFade::waitForFade
        }
    }

    private fun wireMinimap(phase: PlayerPhase) {
        minimapAnim.playSoundEffect = { song -> sound.playSoundEffect(song) }
        minimapInput.hooks.apply {
            applyFlashPalette = minimapPalette::applyFlashPalette
            applyViewportFlashColor = minimapPalette::applyViewportFlashColor
            setCursorMapPosition = { x, y ->
                bm.playerCursorX = x
                bm.playerCursorY = y
                bm.playerCursorDisplayX = x * 16
                bm.playerCursorDisplayY = y * 16
            }
            pushViewportOam = { x, y, sprite ->
                loop.sprites.put(0, x, y, sprite, 0)
            }
        }
        minimapScreen.hooks.apply {
            lockGame = { loop.lockGame() }
            unlockGame = { loop.unlockGame() }
            clearBg0Bg1 = {
                hw.fill(hw.mapBuffer(0), 0)
                hw.fill(hw.mapBuffer(1), 0)
                hw.enableBgSyncByMask(3)
            }
            loadUiFrameGraphics = {
                UiFrame.loadUiFrameGraphics(hw, rom, playSt.windowColor)
            }
            resetText = { talk.text.resetText() }
            loadObjUiGfx = { mapGfx.loadObjUiGfx() }
            playSoundEffect = { song -> sound.playSoundEffect(song) }
            adjustDisplay = minimapInput::adjustDisplay
            initOpenAnim = minimapAnim::initOpenAnim
            openAnim = minimapAnim::openAnim
            initFlashPalette = minimapPalette::initFlashPalette
            main = minimapInput::main
            initCloseAnim = minimapAnim::initCloseAnim
            closeAnim = minimapAnim::closeAnim
            adjustCursorOnClose = minimapInput::adjustCursorOnClose
        }
        phase.hooks.startButton = gbafe.proc.ProcBoolFunc { proc ->
            minimapScreen.startMinimapPlayerPhase()
            engine.goto(proc, 9)
            true
        }
    }

    private fun refreshBMapGraphics() {
        hw.setupBackgrounds(
            cloudsWeather = playSt.chapterWeatherId == ChapterMapGfx.WEATHER_CLOUDS,
        )
        mapGfx.readGameSaveCoreGfx()
        mapGfx.unpackChapterMapGraphics(playSt.chapterIndex)
        render.renderBmMap()
        refreshUnitSprites()
        applyUnitSpritePalettes()
        talk.text.initSystemTextFont()
    }

    private fun wireStatScreen(phase: PlayerPhase) {
        statScreen.wireCoreCallbacks()
        statScreen.hooks.apply {
            sub80156D4 = { mapGfx.sub80156D4() }
            applyUnitSpritePalettes = this@PlayerPhaseWiring.applyUnitSpritePalettes
            unpackUiBarPalette = { palId ->
                UiFrame.unpackUiBarPalette(hw, rom, playSt.windowColor, palId)
            }
            clearSlide = { proc -> statScreenEffects.clearSlide(proc) }
            bMapDispSuspend = this@PlayerPhaseWiring.bMapDispSuspend
            bMapDispResume = this@PlayerPhaseWiring.bMapDispResume
            endAllMus = { mu.endAllMus() }
            startGreenText = { proc -> greenText.startGreenText(proc) }
            endGreenText = { greenText.endGreenText() }
            playSoundEffect = { song -> sound.playSoundEffect(song) }
            glowyBlendCtrlScript = { statScreenChrome.glowBlendCtrlScript }
            pageNameCtrlScript = { statScreenChrome.pageNameCtrlScript }
            pageNumCtrlScript = { statScreenChrome.pageNumCtrlScript }
            bgOffsetCtrlScript = { statScreenChrome.bgOffCtrlScript }
            newKeys = { keys.newKeys }
            repeatedKeys = { keys.repeatedKeys }
            resetText = { talk.text.resetText() }
            resetIconGraphics = resetIcons
            initTexts = { statScreenLeftPanel.initTexts() }
            displayLeftPanel = { statScreenLeftPanel.displayLeftPanel() }
            displayPage0 = { statScreenPage0.displayPage0() }
            displayPage1 = { statScreenPage1.displayPage1() }
            displayPage2 = { statScreenPage2.displayPage2() }
            putFace80x72 = { proc, tm, at, fid, tileId, palId ->
                statScreenFace.putFace80x72(proc, hw, rom, statBarGfx, tm, at, fid, tileId, palId)
            }
            getUnitPortraitId = { uid -> unitLoader.getUnitPortraitId(uid, playSt.chapterIndex) }
            startUiMu = { uid, x, y ->
                uiMuUnit.address = UnitTable.BLUE_ADDRESS + units.unitOffset(uid)
                uiMuUnit.xPos = units.xPos(uid)
                uiMuUnit.yPos = units.yPos(uid)
                uiMuUnit.classId = units.classId(uid)
                uiMuUnit.state = units.state(uid)
                uiMuUnit.ballistaItem = 0
                uiMuUnit.spritePalette = handles.getUnitSpritePalette(uid)
                mu.startUiMu(uiMuUnit, x, y)
            }
            startPageSlide = { key, newPage, parent ->
                statScreenEffects.startPageSlide(key, newPage, parent)
            }
            findNextUnit = { uid, dir -> statScreenEffects.findNextUnit(uid, dir) }
            startUnitSlide = { uid, dir, parent ->
                statScreenEffects.startUnitSlide(uid, dir, parent)
            }
            startStatScreenHelp = { pageId, proc ->
                statScreenHelp.startStatScreenHelp(pageId, proc)
            }
            getLastHelpBoxInfo = { helpBox.getLastHelpBoxInfo() }
            clearVCountInterrupt = { hw.hblank.setPrimary(null) }
        }

        statScreenEffects.hooks.apply {
            displayPage = { pageId -> statScreen.displayPage(pageId) }
            playSoundEffect = { song -> sound.playSoundEffect(song) }
            setMuScreenPosition = { muProc, x, y ->
                if (muProc is Proc) mu.setMuScreenPosition(muProc, x, y)
            }
            statScreenDisplay = { proc -> statScreen.display(checkNotNull(proc)) }
            findStatScreenProc = { engine.find(statScreen.script) }
            endGlowBlendCtrl = { proc -> statScreenChrome.endGlowBlendCtrl(proc) }
            startGlowBlendCtrl = { statScreenChrome.startGlowBlendCtrl() }
        }

        phase.hooks.setStatScreenConfig = { config ->
            statScreen.state.setStatScreenConfig(config)
        }
        phase.hooks.startStatScreen = { uid, proc ->
            statScreen.startStatScreen(uid, proc)
        }
        phase.hooks.getLastStatScreenUid = {
            statScreen.state.getLastStatScreenUid()
        }
    }

    private fun wireStatScreenReturn(phase: PlayerPhase) {
        val h = phase.hooks
        mapGfx.resetText = { talk.text.resetText() }
        mapGfx.loadUiFrameGraphics = { UiFrame.loadUiFrameGraphics(hw, rom, playSt.windowColor) }
        mapGfx.resetFaces = { talk.face.resetFaces() }
        mapGfx.resetIconGraphics = resetIcons
        mapGfx.loadIconPalettes = { palId -> loadIconPalettes(palId) }
        h.refreshBMapGraphics = ProcFunc { proc ->
            hw.setupBackgrounds(
                cloudsWeather = playSt.chapterWeatherId == ChapterMapGfx.WEATHER_CLOUDS,
            )
            mapGfx.readGameSaveCoreGfx()
            mapGfx.unpackChapterMapGraphics(playSt.chapterIndex)
            render.renderBmMap()
            h.refreshUnitSprites.invoke(proc)
            applyUnitSpritePalettes()
            talk.text.initSystemTextFont()
        }
        h.setDefaultColorEffects = { hw.lcd.setBlendConfig(0, 0x10, 0, 0) }
        adjustFromXi.getLastStatScreenUid = { h.getLastStatScreenUid() }
        h.adjustsFromXiScript = adjustFromXi.adjustsFromXiScript
    }

    private fun wireInterface(phase: PlayerPhase) {
        val pi = playerInterface
        pi.hooks.terrainAt = IntBinaryOperator { x, y -> map.terrain[y, x] }
        pi.hooks.unitIdAt = IntBinaryOperator { x, y -> map.unit[y, x] }
        // -1 is "no unit": the cursor can leave the unit before the box's slide-in ends, and the
        // original then reads a NULL unit (BIOS memory, not reproduced); the digits are not shown.
        pi.hooks.unitMaxHp = IntUnaryOperator { offset ->
            if (offset < 0) 0 else unitLoader.getUnitMaxHp(offset)
        }
        pi.hooks.objWindowDisabled = { flags.checkFlag(EVFLAG_OBJWINDOW_DISABLE) }
        pi.hooks.isSkirmish = { battleMapKind() == fe8.game.bm.BattleMapKind.SKIRMISH }
        phase.hooks.startSideWindows = ProcFunc { pi.startPlayerPhaseSideWindows() }
        phase.hooks.endSideWindows = ProcFunc { pi.endPlayerPhaseSideWindows() }
    }

    /**
     * `gSelectInfo_Attack`: [AttackMapSelect]. The battle forecast window slides in and shows
     * its numbers (its arrows and multipliers are MC-12b); A on a target runs the combat action
     * ([wireAction]).
     */
    private fun wireAttackSelect(phase: PlayerPhase) {
        val facing = UnitFacing(units, active, phase.workingMovementScript)
        facing.setAutoMuMoveScript = { script -> mu.setAutoMuMoveScript(script) }
        forecast = BattleForecast(
            engine, battle, battleGenerate, items, units, active, playSt, bm, map, hw, rom,
            talk.text, talk.messages, drawnIconLookupTable, iconGfxIdLookupTable,
            loop.sprites, clock, keys,
        )
        forecast.hooks.eventEngineExists = eventEngineExists
        val bfHelp = BattleForecastHelp(forecast, battle, helpBox, helpBoxMoveCtrl)
        battleForecastHelp = bfHelp
        val select = AttackMapSelect(
            engine, attackTargets.targets, active, units, facing, camMove, forecast, hw,
        )
        select.hooks.eventEngineExists = eventEngineExists
        select.hooks.hideMoveRangeGraphics = { moveLimitView.hideMoveRangeGraphics() }
        select.hooks.lockGame = { loop.lockGame() }
        select.hooks.unlockGame = { loop.unlockGame() }
        select.hooks.restartWeaponList = { unitMenu.unitActionMenuAttackFromProc() }
        select.hooks.startForecastHelp = bfHelp::startBattleForecastHelpBox
        attackSelect = select
    }

    private fun wireMenus(phase: PlayerPhase, infos: EventInfos) {
        wireAttackSelect(phase)
        unitMenu.hooks.weaponTargetCount = { unit, item ->
            attackTargets.makeTargetListForWeapon(unit, item)
            attackTargets.targets.getSelectTargetCount()
        }
        unitMenu.hooks.rescueTargetCount = { unit ->
            menuTargets.makeRescueTargetList(unit)
            menuTargets.targets.getSelectTargetCount()
        }
        unitMenu.hooks.takeTargetCount = { unit ->
            menuTargets.makeTakeTargetList(unit)
            menuTargets.targets.getSelectTargetCount()
        }
        menuTargets.hooks.checkForCharacterEvents = { a, b -> infos.checkForCharacterEvents(a, b) }
        menuTargets.hooks.canUnitSupportNow = battle.supportReliance::canUnitSupportNow
        unitMenu.hooks.tradeTargetCount = { unit ->
            menuTargets.makeTradeTargetList(unit)
            menuTargets.targets.getSelectTargetCount()
        }
        unitMenu.hooks.talkTargetCount = { unit ->
            menuTargets.makeTalkTargetList(unit)
            menuTargets.targets.getSelectTargetCount()
        }
        unitMenu.hooks.supportTargetCount = { unit ->
            menuTargets.makeTargetListForSupport(unit)
            menuTargets.targets.getSelectTargetCount()
        }
        unitMenu.hooks.makeTargetListForWeapon = { unit, item ->
            attackTargets.makeTargetListForWeapon(unit, item)
        }
        unitMenu.hooks.cursorScreenX = { bm.cursorTargetX - bm.cameraX }
        unitMenu.hooks.startAttackTargetSelection = {
            targetSelection.newTargetSelection(attackSelect)
        }
        unitMenu.hooks.drawItemMenuLine = UnitActionMenu.ItemLineDrawer { row, item, usable, at ->
            itemLine.drawItemMenuLine(row, item, usable, hw.mapBuffer(0), at)
        }
        unitMenu.hooks.chapterIndex = IntSupplier { playSt.chapterIndex }
        unitMenu.hooks.startFace = UnitActionMenu.FaceStarter { slot, fid, x, y, disp ->
            talk.face.startFace(slot, fid, x, y, disp)
        }
        unitMenu.hooks.setFaceBlinkControlById = UnitActionMenu.BlinkSetter { slot, control ->
            talk.face.setFaceBlinkControlById(slot, control)
        }
        unitMenu.hooks.forceMenuItemPanel = UnitActionMenu.PanelStarter { m, unit, x, y ->
            menuItemPanel.forceMenuItemPanel(m, unit, x, y)
        }
        unitMenu.hooks.updateMenuItemPanel =
            IntConsumer { slot -> menuItemPanel.updateMenuItemPanel(slot) }
        menu.hooks.endFaceById = { slot -> talk.face.endFaceById(slot) }
        unitMenu.hooks.resetTextFont = { talk.text.resetTextFont() }
        // `IsPositionMagicSealed` is not ported: no tile counts as magic-sealed.
        unitMenu.hooks.isPositionMagicSealed = { _, _ -> false }
        unitMenu.hooks.getAvailableTileEventCommand = { x, y ->
            infos.getAvailableTileEventCommand(x, y)
        }
        unitMenu.hooks.resetIconGraphics = resetIcons
        unitMenu.hooks.loadIconPalettes = loadIconPalettes
        unitMenu.hooks.displayMoveRangeGraphics =
            IntConsumer { flags -> moveLimitView.displayMoveRangeGraphics(flags) }
        unitMenu.hooks.hideMoveRangeGraphics = { moveLimitView.hideMoveRangeGraphics() }
        // The unit menu commands without a port are hidden.
        unitMenu.hooks.unportedUsability = { _, _ -> Menu.MENU_NOTSHOWN }
        val m6hItemInfo = ItemInfo(rom)
        val m6hItemUse = ItemUse(units, active, m6hItemInfo)
        val m6hDoorKey = DoorAndChestKey(units, active).also { dk ->
            dk.hooks.terrainAt = { x, y -> map.terrain[y, x] }
        }
        val m6hSteal = StealMenu(units, active).also { sm ->
            sm.hooks.getItemType = { item -> m6hItemInfo.getItemType(item) }
            sm.hooks.getItemCost = { item -> m6hItemInfo.getItemCost(item) }
            sm.hooks.clearRangeMap = { map.bmMapFill(map.range, 0) }
        }
        unitMenu.hooks.canUnitUseItem = { unit, item -> m6hItemUse.canUnitUseItem(unit, item) }
        unitMenu.hooks.canUnitUseChestKeyItem = { unit -> m6hDoorKey.canUnitUseChestKeyItem(unit) }
        unitMenu.hooks.doorTargetCount = { unit ->
            val ux = units.xPos(unit)
            val uy = units.yPos(unit)
            var count = 0
            if (ux > 0 && map.terrain[uy, ux - 1] == DoorAndChestKey.TERRAIN_DOOR) count++
            if (ux + 1 < map.sizeX && map.terrain[uy, ux + 1] == DoorAndChestKey.TERRAIN_DOOR) count++
            if (uy > 0 && map.terrain[uy - 1, ux] == DoorAndChestKey.TERRAIN_DOOR) count++
            if (uy + 1 < map.sizeY && map.terrain[uy + 1, ux] == DoorAndChestKey.TERRAIN_DOOR) count++
            count
        }
        unitMenu.hooks.stealTargetCount = { unit ->
            var count = 0
            m6hSteal.hooks.forEachAdjacentUnit = { x, y, cb ->
                if (x > 0) map.unit[y, x - 1].takeIf { it != 0 }?.let(cb)
                if (x + 1 < map.sizeX) map.unit[y, x + 1].takeIf { it != 0 }?.let(cb)
                if (y > 0) map.unit[y - 1, x].takeIf { it != 0 }?.let(cb)
                if (y + 1 < map.sizeY) map.unit[y + 1, x].takeIf { it != 0 }?.let(cb)
            }
            m6hSteal.hooks.addTarget = { _, _, _, _ -> count++ }
            m6hSteal.makeTargetListForSteal(unit)
            count
        }
        unitMenu.hooks.startItemHelpBox = { x, y, item -> helpBox.startItemHelpBox(x, y, item) }
        unitMenu.install(menu, rom)
        mapMenu.hooks.battleMapKind = battleMapKind
        // The map menu's Guide entry is wired to the real gGuideTable flags and screen.
        mapMenu.hooks.isGuideLocked = guideScreen::isGuideLocked
        mapMenu.hooks.guideTextShowGreenOrNormal = guideScreen::bmGuideTextShowGreenOrNormal
        mapMenu.hooks.startGuide = { engine.start(guideScreen.script, 3) }
        mapMenu.hooks.callSuspendPromptEvent = callSuspendPromptEvent
        mapMenu.hooks.startChapterStatusScreen = chapterStatus::startChapterStatusScreen
        mapMenu.hooks.startUnitListScreenField = unitList::startUnitListScreenField
        mapMenu.hooks.startConfigField = {
            engine.start(optionsScreen.fieldScript, 3)
        }
        mapMenu.install(menu, rom)
        for (def in intArrayOf(
            Menu.UNIT_ACTION_MENU_DEF, Menu.MAP_MENU_DEF, Menu.WEAPON_SELECT_MENU_DEF,
        )) {
            registerMenuStandIns(def)
        }
        phase.hooks.startUnitActionMenu = { x ->
            talk.text.resetTextFont() // `ResetTextFont` of PlayerPhase_ApplyUnitMovement
            menu.startSemiCenteredOrphanMenu(Menu.UNIT_ACTION_MENU_DEF, x, 1, 22)
        }
        phase.hooks.startMapMenu = { x ->
            menu.startOrphanMenuAdjusted(Menu.MAP_MENU_DEF, x, 1, 0x17)
        }
    }

    /**
     * For the menu `def` (a `MenuDef` address), registers a do-nothing callback for every
     * callback in the def and its `MenuItemDef`s that no port registered: the menu-level
     * `onInit`, `onEnd`, `onBPress` and `onRPress`, and each item's `onDraw`, `onIdle`,
     * `onSwitchIn` and `onSwitchOut`. The `onSelected` of an unported command plays the refusal
     * sound (`SONG_6C`) and returns 0 (keeps the menu open). Stand-in: Item and the other
     * commands (`M6-H`) and the map menu's Unit, Guide and Options (`M6-F`).
     */
    private fun registerMenuStandIns(def: Int) {
        for (offset in intArrayOf(0x0C, 0x10, 0x18, 0x1C)) {
            val callback = rom.u32(def + offset)
            if (callback != 0 && callback !in menu.callbacks) {
                menu.callbacks[callback] = Menu.MenuFunc { _, _, _, _ -> 0 }
            }
        }
        val refuse = Menu.MenuFunc { _, _, _, _ ->
            sound.playSoundEffect(SONG_REFUSED)
            0
        }
        val nothing = Menu.MenuFunc { _, _, _, _ -> 0 }
        val list = rom.u32(def + 8)
        var i = 0
        while (rom.u32(list + ITEM_DEF_SIZE * i + 0xC) != 0) {
            val item = list + ITEM_DEF_SIZE * i
            val select = rom.u32(item + 0x14)
            if (select != 0 && select !in menu.callbacks) menu.callbacks[select] = refuse
            for (offset in intArrayOf(0x10, 0x18, 0x1C, 0x20)) {
                val callback = rom.u32(item + offset)
                if (callback != 0 && callback !in menu.callbacks) menu.callbacks[callback] = nothing
            }
            i++
        }
    }

    private fun wireRange(phase: PlayerPhase) {
        val view = moveLimitView
        val h = phase.hooks
        h.displayMoveRangeGraphics = { flags -> view.displayMoveRangeGraphics(flags) }
        h.hideMoveRangeGraphics = ProcFunc { view.hideMoveRangeGraphics() }
        h.getUnitWeaponUsabilityBits = { unit -> weaponUsabilityBits(unit) }
        h.generateAttackRange = { unit ->
            // The part of `DisplayUnitEffectRange` for the weapon case; a unit with only a staff
            // or no usable weapon shows the blue squares alone (staff range: M6-C).
            map.bmMapFill(map.other, 0)
            map.bmMapFill(map.range, 0)
            if (weaponUsabilityBits(unit) == USEBIT_WEAPON) {
                attackRange.generateUnitCompleteAttackRange(unit)
                PlayerPhase.LIMITVIEW_RED or PlayerPhase.LIMITVIEW_BLUE
            } else {
                PlayerPhase.LIMITVIEW_BLUE
            }
        }
    }

    /**
     * Transcribed from src/bmunit.c: GetUnitWeaponUsabilityBits (not verified: no magic-seal
     *   capture; the staff bit is omitted until M6-C, which needs `CanUnitUseStaff`)
     *
     * The weapon bit only: [USEBIT_WEAPON] when the unit holds a weapon passing
     * [UnitLoader.canUnitUseWeapon], else 0. Like the C it uses `CanUnitUseWeapon`, not
     * `CanUnitUseWeaponNow`, so a magic seal on the unit's tile does not clear the bit.
     */
    internal fun weaponUsabilityBits(unit: Int): Int {
        val o = units.unitOffset(unit)
        for (i in 0 until UnitLoader.UNIT_ITEM_COUNT) {
            val item = units.item(unit, i) and 0xFFFF
            if (item == 0) break
            if (unitLoader.canUnitUseWeapon(o, item)) return USEBIT_WEAPON
        }
        return 0
    }

    private fun wireMovement(phase: PlayerPhase) {
        val h = phase.hooks
        h.muExists = gbafe.proc.ProcBoolFunc { mu.muExists() }
        h.muExistsActive = { mu.muExistsActive() }
        h.setAutoMuMoveScript = { script -> mu.setAutoMuMoveScript(script) }
        h.endAllMus = ProcFunc { mu.endAllMus() }
        h.showUnitSprite = { id -> handles.showUnitSprite(id) }
        h.hideUnitSprite = { id -> handles.hideUnitSprite(id) }
        h.startMu = phase.hover.hooks.startMu
        h.setAutoMuDefaultFacing = ProcFunc {
            val proc = engine.find(mu.script)
            if (proc != null) mu.setMuDefaultFacing(proc.state as MuProc)
        }
    }

    private fun wireAction(phase: PlayerPhase, main: BMapMain, infos: EventInfos) {
        val h = phase.hooks
        h.writeSuspendSave = { slot ->
            main.suspendPointType = active.action.suspendPointType
            main.hooks.writeSuspendSave(slot)
        }
        h.suspend = ProcFunc {
            active.action.suspendPointType = SUSPEND_POINT_PLAYERIDLE
            h.writeSuspendSave(BMapMain.SAVE_ID_SUSPEND)
        }
        h.checkForWaitEvents = {
            infos.checkForWaitEvents(units.xPos(active.unit), units.yPos(active.unit))
        }
        h.runWaitEvents = { infos.runWaitEvents(units.xPos(active.unit), units.yPos(active.unit)) }
        h.shouldCallEndEvent = { infos.shouldCallEndEvent() }
        h.startTutorialEvent = ProcFunc { infos.startPlayerPhaseStartTutorialEvent() }
        h.tryCallSelectEvents = ProcFunc { infos.tryCallSelectEvents() }
        h.startDestSelectedEvent = { infos.startDestSelectedEvent() }
        h.startAfterUnitMovedEvent = { infos.startAfterUnitMovedEvent() }
        forecast.hooks.tutorialPending = { infos.checkBattleForecastTutorialEvent() }
        forecast.hooks.startTutorialEvent = { infos.startBattleForecastTutorialEvent() }
        val combat = CombatAction(engine, battle, battleGenerate, units, active)
        combat.hooks.doesBmxFadeExist = gbafe.proc.ProcBoolFunc { p ->
            h.doesBmxFadeExist.invoke(p)
        }
        // Shared AP proc player for map battle effects (EP-24) and level-up labels (MC-18).
        val apHost = WorldMapApHost(rom, hw, loop.oam)
        val apPlayer = SpriteAnimPlayer({ rom.u16(it) }, loop.sprites, apHost).also { it.clearAll() }
        val apProcs = ApProcs(engine, apPlayer)
        // EP-13: the map battle animation start (MOVEUNITs and the animation proc).
        val mapAnim = MapAnimApi(
            engine, bm, battle, battleGenerate, units, unitLoader, mu, rom, hw, camMove, flags,
            apProcs = apProcs,
        )
        this.mapAnim = mapAnim
        mapAnim.hooks.renderBmMap = { render.renderBmMap() }
        mapAnim.hooks.hideUnitSprite = { id -> handles.hideUnitSprite(id) }
        mapAnim.hooks.showUnitSprite = { id -> handles.showUnitSprite(id) }
        mapAnim.hooks.spritePalette = { id -> handles.getUnitSpritePalette(id) }
        mapAnim.hooks.eventEngineExists = eventEngineExists
        mapAnim.hooks.resetText = { talk.text.resetText() }
        // `SetDefaultColorEffects` is `SetBlendNone`: without it the info box keeps the blend
        // the enemy phase left (alpha on BG1), which hides the frame (D-19).
        mapAnim.hooks.setDefaultColorEffects = { hw.lcd.setBlendConfig(0, 0x10, 0, 0) }
        mapAnim.hooks.battleEventEngineExists = battleEventEngineExists
        val spacialSe = SpacialSe(sound)
        mapAnim.hooks.playSeSpacial = fe8.game.bm.SeSpacial { song, x ->
            spacialSe.playSeSpacial(song, x)
        }
        mapAnim.hooks.callBattleQuoteEventsIfAny = { pidA, pidB ->
            infos.callBattleQuoteEventsIfAny(pidA, pidB)
        }
        val infoBox = MapAnimInfoBox(engine, mapAnim.state, rom, talk.text, talk.messages, hw)
        infoBox.scanline.paletteWriter = gradientLines
        mapAnim.hooks.startMapAnimInfoWindow = { x, y, p ->
            infoBox.startMapAnimInfoWindow(x, y, p)
        }
        mapAnim.hooks.endMapAnimInfoWindow = { infoBox.endMapAnimInfoWindow() }
        val battles = arrayOf(battle.actor, battle.target)
        val levelUpFrame = MapLevelUpFrame(
            rom,
            units,
            battles,
            talk.text,
            talk.messages,
            hw.tilemaps[0],
            hw.tilemaps[1],
            hw.palette,
            hw.vram,
            hw.tileDataOffset(1),
            hw,
        )
        val levelUpStats = MapLevelUpStats(rom, units, battles, talk.text, hw.tilemaps[0])
        val levelUpLabels = MapLevelUpGainLabels(engine, apProcs, hw, rom)
        val levelUpHooks = MapLevelUpAnnouncement.Hooks().apply {
            startFace = { slot, fid, x, y, disp ->
                talk.face.startFace(slot, fid, x, y, disp)
            }
            setFaceY = { y ->
                (talk.face.gFaces[0]?.state as? FaceState)?.yPos = y
            }
            resetDialogueScreen = {
                talk.resetDialogueScreen()
            }
        }
        val levelUpAnnouncement = MapLevelUpAnnouncement(
            engine,
            hw,
            rom,
            sound,
            bm,
            mapAnim.state,
            apProcs,
            talk.text,
            levelUpFrame,
            levelUpStats,
            levelUpLabels,
            levelUpHooks,
        )
        levelUp = levelUpAnnouncement
        val expBarInstance = MapAnimExpBar(engine, rom, infoBox, sound, hw, levelUpAnnouncement)
        expBar = expBarInstance
        mapAnim.hooks.startMapAnimExpBar = { p, from, to, actor ->
            expBarInstance.start(p, from, to, actor)
        }
        mapAnim.hooks.resetTextFont = { talk.text.resetTextFont() }
        mapAnim.hooks.initBmBgLayers = { mapGfx.initBmBgLayers() }
        mapAnim.hooks.loadUiFrameGraphics = {
            UiFrame.loadUiFrameGraphics(hw, rom, playSt.windowColor)
        }
        mapAnim.hooks.loadObjUiGfx = { mapGfx.loadObjUiGfx() }
        mapAnim.hooks.checkBattleDefeatTalk = { pid -> infos.checkBattleDefeatTalk(pid) }
        mapAnim.hooks.displayDefeatTalkForPid = { pid -> infos.displayDefeatTalkForPid(pid) }
        /** Pre-allocated battle animation dispatcher wired from `playSt.animationType`. */
        val battleMainLoop = EkrBattleMainLoop(
            object : EkrBattleMainLoop.Env {
                override val isArenaBattle: Boolean = false
                override val isHensei: Boolean = false
                override val debugMode: Int = 0
                override val gameLock: Int = 0
                override fun banimInitPosReal(): Int = 0
                override fun startBattleDeamonProc() {}
                override fun endBattleDeamonProc() {}
                override fun startEkrBattleStarting() {}
                override fun startEkrBattleEnding() {}
                override fun startEkrBattleProc() {}
                override fun endEkrBattleProc() {}
                override fun animClearAll() {}
                override fun setMainUpdateRoutine(routine: EkrBattleMainLoop.MainUpdate) {}
                override fun clearPrimaryHBlankHandler() {}
                override fun clearEkrEfxStatus() {}
                override fun playMainBgm() {}
                override fun lockGame() {}
                override fun unlockGame() {}
                override fun updateKeyStatus() {}
                override fun clearSprites() {}
                override fun unregisterEfxSoundSeExist() {}
                override fun runProcTree(tree: Int) {}
                override fun pushSpriteLayerObjects(layer: Int) {}
                override fun animUpdateAll() {}
                override fun execBattleAisCommands() {}
                override fun waitVBlank() {}
            },
        )
        val meleeDispatcher = MeleeBattleAnimationDispatcher(
            mainLoop = battleMainLoop,
            onMapFallback = {},
            onUniqueBgRequested = {},
            onLevelUpStarted = {},
        )
        combat.hooks.getBattleAnimPreconfType =
            CombatAction.PreconfType { playSt.animationType }
        mapAnim.hooks.battleAnimationsOn = {
            val mode = playSt.animationType
            mode == MeleeBattleAnimationDispatcher.PLAY_ANIMCONF_ON ||
                mode == MeleeBattleAnimationDispatcher.PLAY_ANIMCONF_ON_UNIQUE_BG
        }
        mapAnim.hooks.startFullScreenBattleAnim = {
            meleeDispatcher.beginBattle(playSt.animationType)
            meleeDispatcher.endBattle()
        }
        combat.hooks.beginBattleAnimations = ProcFunc { mapAnim.beginBattleAnimations() }
        h.actionCombat = gbafe.proc.ProcBoolFunc { combat.actionCombat(it) }
        h.battleAnimPreconfOff =
            { combat.hooks.getBattleAnimPreconfType.get() == CombatAction.PLAY_ANIMCONF_OFF }
        h.cursorSound = PlayerPhase.SoundEffect { song -> sound.playSoundEffect(song) }
        h.playSoundEffect = PlayerPhase.SoundEffect { song -> sound.playSoundEffect(song) }
        h.resetBattleScratch = { battle.sub802C334() }
        h.clearBattleActorItemEffectTarget = { battle.actor.hasItemEffectTarget = 0 }
    }

    /**
     * Turns on the A-button select flow ([PlayerPhase.Hooks.unitSelectEnabled]). The hooks left
     * at their defaults are stand-ins that never block the phase: the cursor, unit menu and Wait
     * keep working; the plan rows are on the hooks' declarations in [PlayerPhase.Hooks]
     * (`M6-C`, `M6-E`, `M6-F`, `M6-H`, `M6-I`).
     */
    private fun wireStandIns(phase: PlayerPhase) {
        phase.hooks.unitSelectEnabled = true
        if (pidStats != null) {
            phase.hooks.pidStatsAddActAmt = { pid -> pidStats.pidStatsAddActAmt(pid) }
            phase.hooks.pidStatsAddSquaresMoved = { charId, amount ->
                pidStats.pidStatsAddSquaresMoved(charId, amount)
            }
        }
    }

    private companion object {
        const val ITEM_DEF_SIZE = 0x24
        const val EVFLAG_OBJWINDOW_DISABLE = 102
        const val USEBIT_WEAPON = 1
        const val SUSPEND_POINT_PLAYERIDLE = 0
        const val SONG_REFUSED = 0x6C
    }
}
