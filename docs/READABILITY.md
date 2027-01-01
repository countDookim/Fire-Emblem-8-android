# Readability review

Owner, 2026-11-07 (updated 2026-12-23): every Builder milestone session reviews at least one
`todo` section below for human readability, until every section is done (Rule 11).

## What "reviewed" means

- **Names:** every `val`/`var`/parameter/function/class name says what it holds or does. Single letters only for
  loop indices, coordinates (`x`, `y`) and one-line lambdas. Decomp placeholders (`unk1C`, `sub800E640`,
  `gUnknown...`) stay only while their meaning is unknown; once known, rename and keep the decomp name in the KDoc
  (`` `unk1C` in the decomp``) so the code can still be traced to the C.
- **Docs:** every class, object, interface and non-trivial function (private too) has a KDoc saying what it does
  in game terms; non-obvious blocks have a comment saying why. Stale or wrong comments are fixed or removed.
- **Meaningful and correct (owner, 2026-11-11):** a comment tells a reader something the code does not: what it
  means in the game (which menu, which unit state, which rank), why it is done, or where it comes from. Every
  claim is checked against the decomp (function body, headers, `include/constants/*.h` names); magic numbers get
  their decomp constant name and meaning (`0x2B` → `CLASS_BISHOP`). No restating the code ("returns the value"),
  no guessed meanings: if the meaning is unknown, say so. Reviewer spot-checks new KDocs per file
  against the decomp during milestone review.
- **Untouched:** `Ported from` / `Transcribed from` lines and `@VerifiesPort` tags (only reworded, never
  upgraded), behaviour (renames and comments only), public API names that other modules use unless all callers
  are updated in the same commit.
- **Done when:** the section's files are read in full, comments pass the meaning check above, fixes are committed, `./gradlew jvmTest test` and the
  module's Dokka are green, and the row below says `done <date> <commit>`.

Rows marked done before 2026-11-11 10:00Z were reviewed for names and no behaviour change; their comments were
not checked for meaning against the decomp. They carry `audit todo` until a meaning audit is committed.

Sizes are main-source files/lines on 2026-11-07; counts for open rows were refreshed 2026-11-11 (done rows keep
their old counts); new packages get a row when they appear. Rows added 2026-11-15 cover the fe8.game.bm and
fe8.game.worldmap files that had none (sizes on that date).

| Module | Package | Files | Lines | Status |
|---|---|---:|---:|---|
| app | fe8.app (MainActivity, GameSurfaceView, TouchOverlayView, HardwareKeySource) | 4 | 989 | done 2026-11-09 1941586; audit done 2026-11-13 35336dc |
| app | fe8.app (GpuBackend, AudioTrackSink, RomImport, AssetLayer, FileRomSink) | 5 | 976 | done 2026-11-09 1941586; audit done 2026-11-13 3ecb9df |
| engine/core | gbafe.core.flags | 6 | 849 | done 2026-11-07 c7b7651; audit done 2026-11-12 02666d9 |
| engine/core | gbafe.core.math | 1 | 48 | done 2026-11-07 7fab3cc; audit done 2026-11-11 fce7054 |
| engine/core | gbafe.core.mechanics | 1 | 60 | done 2026-11-07 7fab3cc; audit done 2026-11-11 fce7054 |
| engine/core | gbafe.core.rng | 1 | 181 | done 2026-11-07 7fab3cc; audit done 2026-11-11 fce7054 |
| engine/core | gbafe.core.time | 1 | 30 | done 2026-11-07 7fab3cc; audit done 2026-11-11 fce7054 |
| engine/core | gbafe.proc | 2 | 573 | done 2026-11-07 c0f92eb; audit done 2026-11-11 44d2337 |
| engine/data | gbafe.data | 3 | 88 | done 2026-11-07 c0f92eb; audit done 2026-11-11 44d2337 |
| engine/extract | gbafe.extract | 5 | 197 | done 2026-11-07 200eae1; audit done 2026-11-11 f0b91dd |
| engine/extract | gbafe.extract.fe8 | 2 | 278 | done 2026-11-07 200eae1; audit done 2026-11-11 f0b91dd |
| engine/extract | gbafe.extract.fe8.chapters | 1 | 102 | done 2026-11-07 50ec53d; audit done 2026-11-11 f0b91dd |
| engine/extract | gbafe.extract.fe8.characters | 1 | 102 | done 2026-11-07 50ec53d; audit done 2026-11-11 f0b91dd |
| engine/extract | gbafe.extract.fe8.classes | 1 | 132 | done 2026-11-07 50ec53d; audit done 2026-11-11 f0b91dd |
| engine/extract | gbafe.extract.fe8.events | 4 | 2359 | done 2026-11-09 a0981c8; audit done 2026-11-13 65192467 |
| engine/extract | gbafe.extract.fe8.items | 1 | 111 | done 2026-11-07 21ee533; audit done 2026-11-11 e7a92eb |
| engine/extract | gbafe.extract.fe8.maps | 1 | 177 | done 2026-11-07 21ee533; audit done 2026-11-11 e7a92eb |
| engine/extract | gbafe.extract.fe8.mapsprites | 1 | 140 | done 2026-11-07 21ee533; audit done 2026-11-11 e7a92eb |
| engine/extract | gbafe.extract.fe8.portraits | 1 | 97 | done 2026-11-07 21ee533; audit done 2026-11-11 e7a92eb |
| engine/extract | gbafe.extract.fe8.terrains | 1 | 98 | done 2026-11-09 7c6df24; audit done 2026-11-13 82de2e5 |
| engine/extract | gbafe.extract.fe8.ui | 3 | 262 | done 2026-11-09 94e08df; audit done 2026-11-13 82de2e5 |
| engine/extract | gbafe.extract.fe8.units | 1 | 126 | done 2026-11-09 0dfc62b; audit done 2026-11-13 82de2e5 |
| engine/extract | gbafe.extract.font | 1 | 77 | done 2026-11-09 92119c9; audit done 2026-11-12 7d13c5d |
| engine/extract | gbafe.extract.m4a | 1 | 711 | done 2026-11-09 19d121b; audit done 2026-11-13 82de2e5 |
| engine/extract | gbafe.extract.text | 1 | 55 | done 2026-11-09 0194222; audit done 2026-11-12 7d13c5d |
| engine/input | gbafe.input | 2 | 238 | done 2026-11-07 697847c; audit done 2026-11-12 02666d9 |
| engine/render | gbafe.render | 10 | 1592 | done 2026-11-09 83f2cb6; audit done 2026-11-12 abaf60c |
| engine/save | gbafe.save | 7 | 621 | done 2026-11-09 d3b21d6; audit done 2026-11-12 ad1504f |
| engine/script | gbafe.script | 7 | 956 | done 2026-11-09 d3b21d6; audit done 2026-11-13 df021fa |
| engine/text | gbafe.text | 6 | 926 | done 2026-11-09 d3b21d6; audit done 2026-11-12 7d13c5d |
| game | fe8.game (GameControl, GameLoop) | 2 | 850 | done 2026-11-09 ee10196; audit done 2026-11-13 460fe3bc |
| game | fe8.game (BootRom, Fe8Game, Fe8Sound, RomView, SoundWrapper) | 5 | 836 | done 2026-11-09 ee10196; audit done 2026-11-13 dcad7a9a |
| game | fe8.game (PlayerPhaseWiring, WorldMapBoot) | 2 | 889 | done 2026-11-09 ee10196; audit done 2026-11-14 c269803b |
| game | fe8.game (Fe8Boot lines 1-680) | 1 | 680 | done 2026-11-09 ee10196; audit done 2026-11-14 807d1b8d |
| game | fe8.game (Fe8Boot lines 681-1350) | 1 | 670 | done 2026-11-09 ee10196; audit done 2026-11-14 60960a1a |
| game | fe8.game.bm (PlaySt, PlayConfig, BmSt, StructCodec) | 4 | 727 | done 2026-11-10 bac8ed1; audit done 2026-11-13 d2196f8 |
| game | fe8.game.bm (CamMove, MapCursor, ResetCursorPosition, MapMusic) | 4 | 711 | done 2026-11-10 bac8ed1; audit done 2026-11-13 3efb79c |
| game | fe8.game.bm (BmMap, BmMapRender, EntityBmMaps) | 3 | 720 | done 2026-11-10 bac8ed1; audit done 2026-11-13 fdfa97f |
| game | fe8.game.bm (BMapMain, BattleMapKind) | 2 | 653 | done 2026-11-10 bac8ed1; audit done 2026-11-13 0996517 |
| game | fe8.game.bm (ChapterData, ChapterMapGfx) | 2 | 370 | done 2026-11-10 bac8ed1; audit done 2026-11-13 ce5b043 |
| game | fe8.game.bm (battle: BattleGenerate, BattleUnit, BmBattle, ItemInfo) | 4 | 2316 | done 2026-11-11 49679cb; audit done 2026-11-11 39aa20b |
| game | fe8.game.bm (PhaseIntro, MapAnimations) | 2 | 840 | done 2026-11-11 d9263c3; audit done 2026-11-13 1dcdbfe |
| game | fe8.game.bm (UnitSprites, UnitSpriteHandles, UnitSpritesOam) | 3 | 774 | done 2026-11-11 d9263c3; audit done 2026-11-13 545c8cf |
| game | fe8.game.bm (UnitTable) | 1 | 389 | done 2026-11-11 d9263c3; audit done 2026-11-14 b14fbb50 |
| game | fe8.game.bm (UnitLoader lines 1-577: to before lastReda) | 1 | 577 | done 2026-11-14 254e577e |
| game | fe8.game.bm (UnitLoader lines 578-1108: lastReda to end) | 1 | 531 | done 2026-11-14 9c589540 |
| game | fe8.game.bm (Mu lines 1-462: to before setMuFacing) | 1 | 462 | done 2026-11-13 ef3792d1 |
| game | fe8.game.bm (Mu lines 463-997: setMuFacing to end) | 1 | 535 | done 2026-11-13 d091e5cc |
| game | fe8.game.bm (MuCtrl, MuSpriteAnim) | 2 | 655 | done 2026-11-13 62e76692 |
| game | fe8.game.bm (PlayerPhase lines 1-789: to before handlePlayerCursorMovement) | 1 | 789 | done 2026-11-13 817a650c |
| game | fe8.game.bm (PlayerPhase lines 790-1547: handlePlayerCursorMovement to end) | 1 | 758 | done 2026-11-13 6bce8583 |
| game | fe8.game.bm (BattleMapStart) | 1 | 624 | done 2026-11-13 25d9f084 |
| game | fe8.game.bm (CpPhase, CpUtility) | 2 | 710 | done 2026-11-15 cadb036d |
| game | fe8.game.bm (CpDecide) | 1 | 602 | done 2026-11-15 00f722ed |
| game | fe8.game.bm (CpBattle, CpScript) | 2 | 778 | done 2026-11-15 3db4a04b |
| game | fe8.game.bm (PlayerInterface lines 1-633: to before initPlayerPhaseInterface) | 1 | 633 | done 2026-11-15 d1940f95 |
| game | fe8.game.bm (PlayerInterface lines 634-1210: initPlayerPhaseInterface to before unitMiniPortraitId) | 1 | 577 | done 2026-11-15 c48b6119 |
| game | fe8.game.bm (PlayerInterface lines 1211-1814: unitMiniPortraitId to end) | 1 | 604 | done 2026-11-15 66398369 |
| game | fe8.game.bm (BattleForecast lines 1-514: to before battleForecastHitCountUpdate) | 1 | 514 | done 2026-11-15 83e31738 |
| game | fe8.game.bm (BattleForecast lines 515-936: battleForecastHitCountUpdate to end) | 1 | 422 | done 2026-11-15 9790308d |
| game | fe8.game.bm (ChapterIntro lines 1-551: to before setTimer) | 1 | 551 | done 2026-11-15 a9283c83 |
| game | fe8.game.bm (ChapterIntro lines 552-1117: setTimer to end) | 1 | 566 | done 2026-11-15 2c77e484 |
| game | fe8.game.bm (UnitActionMenu, ItemMenuLine) | 2 | 659 | done 2026-11-15 58f9173a |
| game | fe8.game.bm (MapMenu, MenuItemPanel, ChapterTitle, BmPhase, PhaseStartEnd) | 5 | 814 | done 2026-11-15 d3fadfe1 |
| game | fe8.game.bm (AttackMapSelect, AttackRange, AttackTargets) | 3 | 513 | done 2026-11-15 57c52073 |
| game | fe8.game.bm (SelectTargets, TargetSelection, CombatAction) | 3 | 730 | done 2026-11-15 ad2f9cf2 |
| game | fe8.game.bm (MovementMap, PathArrow) | 2 | 601 | done 2026-11-15 64d74db1 |
| game | fe8.game.bm (MoveLimitView, UnitFacing, UnitSpriteHover, ActiveUnit, BestMovementScript) | 5 | 617 | done 2026-11-15 b9433f12 |
| game | fe8.game.bm (CpPerform) | 1 | 479 | done 2026-11-21 0af1c5df |
| game | fe8.game.bm (CpEquip, BmxFade, MapAnimApi) | 3 | 1715 | done 2026-11-21 8b940d62 |
| game | fe8.game (SpacialSe) | 1 | 42 | done 2026-11-21 659406ef; source audit, no edits |
| app | fe8.app (IconActions, PortraitIcon) | 2 | 153 | done 2026-11-21 358064d3 |
| game | fe8.game.worldmap (WorldMapMain, WorldMapBeginning, WorldMapNodes, WorldMapApHost) | 4 | 769 | done 2026-11-15 9305e93a |
| game | fe8.game.worldmap (WorldMapMainScript, WorldMapBigMapEvents, WorldMapFaceEvents, WorldMapMiscEvents, WorldMapSpawnEvents, WorldMapTextEvents) | 6 | 717 | done 2026-11-15 9c716cea |
| game | fe8.game.worldmap (WorldMapUnitEvents, WorldMapSms) | 2 | 510 | done 2026-11-15 2c158a5c |
| game | fe8.game.worldmap (WorldMapAutoMu, WorldMapMuEntry) | 2 | 795 | done 2026-11-15 e7a32d80 |
| game | fe8.game.worldmap (WorldMapDot, WorldMapNodeIcons) | 2 | 612 | done 2026-11-15 2b13d2c4 |
| game | fe8.game.worldmap (WorldMapRoute, WorldMapPath) | 2 | 610 | done 2026-11-15 119688b2 |
| game | fe8.game.worldmap (WorldMapRmBorder, WorldMapLineFade) | 2 | 622 | done 2026-11-15 e3279927 |
| game | fe8.game.worldmap (WorldMapExit, WorldMapCursor, WorldMapHblank) | 3 | 711 | done 2026-11-15 4f1b2c56 |
| game | fe8.game.event (EventEngine, EventEngineProc, EventState, ReleaseEventStubs) | 4 | 973 | done 2026-11-10 ff286fe / 0bfe1ab; audit done 2026-11-13 139c8c3 |
| game | fe8.game.event (EventScrCore, EventPopup, EventFade, EventGiveItem) | 4 | 826 | done 2026-11-10 077a47d; audit done 2026-11-13 f7fec4f |
| game | fe8.game.event (EventInfo, EventText) | 2 | 819 | done 2026-11-10 077a47d; audit done 2026-11-13 a2d84eb |
| game | fe8.game.event (EventUnitLoads, EventUnitState, EventAsmCall, EventChangeMap) | 4 | 786 | done 2026-11-10 077a47d; audit done 2026-11-13 fa1925a |
| game | fe8.game.event (EventCursorCamera, EventTextTalkHost, EventMoveUnit) | 3 | 800 | done 2026-11-10 077a47d; audit done 2026-11-13 73a6222 |
| game | fe8.game.event (Fe8ScriptCommands, EventScriptBattle, EventTextBg, Fe8ScriptSymbols, EventBgm) | 5 | 873 | done 2026-11-10 077a47d; audit done 2026-11-13 aab61bc |
| game | fe8.game.flags | 1 | 69 | done 2026-11-09 0194222; audit done 2026-11-12 ad1504f |
| game | fe8.game.opanim (OpAnimHs, EarlyStartUi) | 2 | 519 | done 2026-11-11 8cf022f / 4735f55; audit done 2026-11-13 7449da4 |
| game | fe8.game.opanim (OpAnim lines 1-741: to before MergeBgState) | 1 | 741 | done 2026-11-11 8cf022f / 4735f55; audit done 2026-11-13 3432b3b |
| game | fe8.game.opanim (OpAnim lines 742-1381: MergeBgState to before setupCastDisplay) | 1 | 640 | done 2026-11-11 8cf022f / 4735f55; audit done 2026-11-13 2603a0f |
| game | fe8.game.opanim (OpAnim lines 1382-2060: setupCastDisplay to before faces1In) | 1 | 679 | done 2026-11-11 8cf022f / 4735f55; audit done 2026-11-13 eee46af |
| game | fe8.game.opanim (OpAnim lines 2061-2726: faces1In to end) | 1 | 666 | done 2026-11-11 8cf022f / 4735f55; audit done 2026-11-13 1099b8dd |
| game | fe8.game.opanim (OpSubtitle*.kt) | 7 | 913 | done 2026-11-10 f3ad834 / d05e87f; audit done 2026-11-13 300e7eb |
| game | fe8.game.save (BmSaveLib lines 1-520: header, checksums, block info, last save id) | 1 | 520 | done 2026-11-09 1941586; audit done 2026-11-13 937d9a1 |
| game | fe8.game.save (BmSaveLib lines 521-1080: playthrough ids, completion, supports, rankings, bonus, misc) | 1 | 560 | done 2026-11-09 1941586; audit done 2026-11-13 82e09d3 |
| game | fe8.game.save (BmSuspendSave, SuspendRam, Fe8SuspendLayout) | 3 | 792 | done 2026-11-09 1941586; audit done 2026-11-13 07c5cec |
| game | fe8.game.save (BmGameSave, Fe8SramLayout, NewGameRam, Fe8SavImporter) | 4 | 871 | done 2026-11-09 1941586; audit done 2026-11-13 321c975 |
| game | fe8.game.savemenu | 2 | 279 | done 2026-11-09 81db35b; audit done 2026-11-13 ae19ba8 |
| game | fe8.game.savemenu (DifficultyMenu, DifficultyMenuSprites, SaveMenuNewGame) | 3 | 1082 | done 2026-12-02 51091c64 |
| game | fe8.game.savemenu (SaveDraw, SaveDrawCursor, SaveDrawEffects) | 3 | 1114 | done 2026-12-07 f8cff30f |
| game | fe8.game.savemenu (SaveDrawSlots, SaveMenuScreen, SaveMenuSlotFlip, SaveSlotData) | 4 | 1088 | done 2026-12-15 de1d28bf |
| game | fe8.game.savemenu (SaveMenuPostChapter, PostSaveMenu, SaveMenuChoice, SaveMenuStart) | 4 | 1116 | done 2026-12-17 cf6d98a3 |
| game | fe8.game.savemenu (SaveMenuMainLoop, SaveMenuSelectLoop, SaveMenuAssembly) | 3 | 1044 | done 2026-12-21 d1775856 |
| game | fe8.game.chapterstatus (ChapterStatusProcState, ChapterStatusScreen, ChapterStatusText, ChapterStatusHelp, ChapterStatusInput, ChapterStatusSprites) | 6 | 1581 | done 2026-12-23 IS-w (KDoc/decomp alignment checked during M6-F close) |
| game | fe8.game.unitlist (UnitListState, UnitListScreen, UnitListPages, UnitListSort, UnitListInput, UnitListPageSlide, UnitListSprites) | 7 | 2281 | done 2026-12-23 IS-w (KDoc/decomp alignment checked during M6-F close) |
| game | fe8.game.config (ConfigUiState, OptionsScreen, OptionsSprites) | 3 | 1013 | done 2026-12-23 IS-w |
| game | fe8.game.guide (GuideState, GuideScreen, GuideDraw, GuideSprites, GuideListScroll, GuideDetails) | 6 | 1636 | done 2026-12-23 IS-w |
| game | fe8.game.minimap (MinimapTerrain, MinimapState, MinimapScreen, MinimapAnim, MinimapInput, MinimapPalette) | 6 | 1202 | done 2026-12-23 IS-w |
| game | fe8.game.opinfo (ClassReel, ClassNameIntro, ClassIntroSprites, ClassInfoDisplay, ClassReelWire) | 5 | 850 | done 2026-12-27 BA-reel-w |
| game | fe8.game.bm (MeleeBattleAnimationDispatcher, EkrLevelUpInit, EkrMainMini, EkrTerrainFx) | 4 | 880 | done 2026-12-27 BA-w |
| game | fe8.game.ui (MuralBackground, MenuScrollBar, UiVArrow) | 3 | 638 | done 2026-12-23 IS-w |
| game | fe8.game.scene | 7 | 3521 | done 2026-11-09 c3bb2ed; audit done 2026-11-12 24bb602 |
| game | fe8.game.text | 1 | 64 | done 2026-11-09 0194222; audit done 2026-11-12 24bb602 |
| game | fe8.game.title | 1 | 924 | done 2026-11-09 83f2cb6; audit done 2026-11-13 0efa0a2 |
| game | fe8.game.ui (Popup, PopupScript, GotItemPopup) | 3 | 811 | done 2026-11-11 262e4fc; audit done 2026-11-13 b7e5b45 |
| game | fe8.game.ui (Menu) | 1 | 811 | done 2026-11-11 262e4fc (MC-4a/MC-11 code since); audit done 2026-11-13 0673739 |
| game | fe8.game.ui (UiFrame, ItemIcon, UiHand, GreenText) | 4 | 672 | done 2026-11-11 262e4fc (MC-4a/MC-11 code since); audit done 2026-11-13 af01cfe |
| game | fe8.game.ui (BoxDialogue) | 1 | 1184 | done 2026-12-02 e11cb09c |
| game | fe8.game.ui (HelpBox, HelpPromptSprite, MenuOverrides) | 3 | 1016 | done 2026-12-02 bd9df056 |
| game | fe8.game.worldmap (WorldMapRm, WorldMapRmBaPalAnim, WorldMapPaletteFade, WorldMapText, WorldMapTextFadeEvents) | 5 | 1519 | done 2026-11-12 8f6f480 |
| game | fe8.game.worldmap (Nodes, WmNodeData, GmData, ApHost, Sms, Path, NodeIcons, Hblank, LineFade, Cursor, Beginning, Exit, MainScript; Text/Misc/Spawn/Face/BigMap events) | 18 | 2553 | done 2026-11-13 8dfd5f7 |
| game | fe8.game.worldmap (UnitEvents, MuEntry, RmBorder, AutoMu, Dot, Route, Main) | 7 | 3097 | done 2026-11-13 5e95a34 |
| game | fe8.game.worldmap (WorldMapFace) | 1 | 606 | done 2026-11-13 98805fa |
| game | fe8.game.worldmap (WorldMapScroll) | 1 | 661 | done 2026-11-13 85a15d0 |
| game | fe8.game.worldmap (WorldMapScreen) | 1 | 633 | done 2026-11-13 418759a |
| game | fe8.game.worldmap (WorldMapUnit) | 1 | 936 | done 2026-11-13 784af68 |
| game | fe8.game.worldmap (WorldMapMu) | 1 | 1066 | done 2026-11-13 2df8623 |
| gba/audio | gba.audio | 17 | 3162 | done 2026-11-09 1db6a62; audit done 2026-11-12 520ab72 |
| gba/core | gba.core | 1 | 22 | done 2026-11-07 697847c; audit done 2026-11-13 f9ac038 |
| gba/core | gba.core.event | 2 | 116 | done 2026-11-07 697847c; audit done 2026-11-13 f9ac038 |
| gba/core | gba.core.sram | 5 | 412 | done 2026-11-07 1b2b121; audit done 2026-11-13 f9ac038 |
| gba/core | gba.core.time | 2 | 133 | done 2026-11-07 697847c; audit done 2026-11-13 f9ac038 |
| gba/data | gba.data | 7 | 762 | done 2026-11-09 19d121b; audit done 2026-11-13 5a32978 |
| gba/extract | gba.extract | 9 | 793 | done 2026-11-09 19d121b; audit done 2026-11-13 d02077f |
| gba/input | gba.input | 3 | 432 | done 2026-11-07 52e07f0; audit done 2026-11-13 fcba338 |
| gba/render | gba.render | 10 | 1388 | done 2026-11-09 83f2cb6; audit done 2026-11-12 abaf60c |
| gba/testkit | gba.testkit | 5 | 491 | done 2026-11-09 19d121b; audit done 2026-11-13 f37a625 |
| gba/vfs | gba.vfs | 4 | 267 | done 2026-11-07 1b2b121; audit done 2026-11-13 fcba338 |
| testing | fe8.testing | 3 | 392 | done 2026-11-09 db51e13; audit done 2026-11-13 ae19ba8 |
| tools/extract | gbafe.extract | 3 | 262 | done 2026-11-09 81db35b; audit done 2026-11-13 f37a625 |
| tools/extract | gbafe.extract.fe8 | 1 | 40 | done 2026-11-09 81db35b; audit done 2026-11-13 f37a625 |
| game | fe8.game.bm (M6-H: UnitItemMenu, ItemUse, VisitAction, TradeMenu, RescueActions, TakeGiveActions, GreenPhase, FogMap, SeizeAction, MapShop, TalkRecruit, HealStaff, GoldBox, MuFogBump, CarrierDeathDrop, StaffMenu, StealMenu, DoorAndChestKey) | 18 | — | done 2026-12-28 (M6-H files reviewed with decomp constants & KDocs; Dokka 0 warnings) |
| game | fe8.game.shop (M6-H: ShopDialogue, ShopItemLines, ShopScroll, ShopBuy, ShopSell) | 5 | — | done 2026-12-28 (new M6-H shop package; explicitApi, decomp constants & KDocs; Dokka 0 warnings) |
| game | fe8.game.bm (BA-w2: MeleeBattleAnimPlayer) | 1 | 1102 | done 2026-12-29 30c36994 |
| game | fe8.game.opinfo (BA-reel-w2: ClassReelPlayer) | 1 | 604 | done 2026-12-29 30c36994 |
| game | fe8.game.prep (PW-prep-menu-p1..p4: PrepRoster, PrepMenuProc, PrepAtMenu) | 3 | 785 | done 2026-12-29 c7ddf250 (new M6-I prep package; explicitApi, decomp constants & KDocs) |
| game | fe8.game.bm (PW-prep-menu-p2: UnitSort) | 1 | 76 | done 2026-12-29 c7ddf250 |
| game | fe8.game.bm (BUG-dev13c1: BattleFighters, BattleFighterEffects) | 2 | 1201 | done 2026-12-31 BUG-dev13c1 |
| game | fe8.game.bm (BUG-dev13c2a: BattleHitPictures, BattleHpBarPulse) | 2 | 404 | done 2026-12-31 BUG-dev13c2a |
| game | fe8.game.bm (BUG-dev13c2b: BattleSprites, BattleRunningGauge, BattleWeaponFlash) | 3 | 241 | done 2026-12-31 BUG-dev13c2b |
| game | fe8.game.bm (BUG-dev13c2c: BattleSkillPictures, BattleStatusFlash) | 2 | 346 | todo |
| game | fe8.game.bm (BUG-dev13c3: BattleExpBar, BattleTransition) | 2 | 652 | done 2027-01-01 BUG-dev13c3 |
