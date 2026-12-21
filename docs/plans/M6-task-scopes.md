# M6 task scopes

Planning revision 2026-11-15. [TASKS](../TASKS.md) is the executable queue; this document supplies
scope and stop conditions. Existing capture results remain in [M6C-J-breakdown](M6C-J-breakdown.md).
No code, captures, tests or new port credits were produced by the original planning revision.
MC-18i subsequently completed: [inventory evidence](M6C-J-breakdown.md#mc-18i-display-inventory-2026-11-15).

## How to take a task

- **CAP:** record one named scenario, initial save/ROM/harness hashes, exact inputs, start/end markers,
  and RAM/proc state at the behavior boundaries. Include VRAM/OAM/palette/LCD for visible transitions;
  include SRAM before/after writes. Store everything in the private ROM repo, preserve old captures,
  publish and install the reference assets. Do not finish with only screenshots or an unpublished run.
- **INV:** inventory just the named window. List actually entered functions and branches, proc lifetimes,
  callers, fields/buffers to compare, and dump timing/coverage gaps. Check existing ports before adding work.
  Create or correct PORT rows of at most eight functions from one source file, with exact capture/frame
  boundaries, target Kotlin file, test class and command. Add a CAP for missing evidence. No port credit.
- **Candidate PORT:** the named source functions below are a planning shortlist, **not evidence that they
  all run**. Its INV dependency must freeze the observed subset and concrete window before coding starts.
  Remove unseen functions; split extra callees into separate tasks. Never pad a task to eight functions.
  Partial implementations stay explicitly Transcribed until original data and individual break checks
  justify a tag. A constant/default-only trace is not evidence for unseen nondefault behavior.
- **WIRE:** after its scoped ports, replay the captured inputs through Fe8Boot/GameControl; compare the
  named final state and intermediate boundaries, verify zero recurring frame allocations, update
  MANUAL_TEST and announce the exact APK. Device confirmation remains separate from local verification.
  A WIRE marked `blocked: inventory must add PORT deps` cannot start when only its INV is finished.
- New test names in these plans are proposed, not existing tests. Focused command after implementation:
  `:testing:test --tests fe8.testing.<Class>` under the shared Gradle lock. One parent full JVM run at
  integration; do not regenerate progress after filtered tests. No Gradle is needed for this docs-only plan.
- This M6 decomposition does not select M7 implementation choices. Extensive scope is now accepted
  in [ADR 0016](../decisions/0016-faithful-vanilla-extensive-mods.md); see [M7](M7-modding.md) for open choices.

Task aliases retained for older code/comments: EP-12 is now an evidence inventory, EP-34 is split into
EP-34a/b, MC-18 is the display integration gate, PC-4/6/8/9/10 and IS-1/2/5..9 are integration gates.
PC-7 is split into PC-7a/b; IS-cap2/IS-4 become individual screen CAP/INV rows.
BA-1, C14-0/1, PW-0/1 and LG-0 are replaced below; old links refer to their whole family, never one coding task.

## M6-D remaining broad tasks

### EP-34a: Rescue and take target lists

Candidate source: `src/bmtarget.c`: `ForEachAdjacentUnit`, `MakeRescueTargetList`, `TryAddUnitToRescueTargetList`, `MakeTakeTargetList`, `TryAddRescuedUnitToTakeTargetList`.
Window: EP-cap2 f4181; existing inventory says empty lists. Positive cases require the rescue capture. Compare: Ordered target list and callback results. Proposed test: `MenuTargetListsDifferentialTest`.

### EP-34b: Trade talk and support target lists

Candidate source: `src/bmtarget.c`: `MakeTradeTargetList`, `TryAddUnitToTradeTargetList`, `MakeTalkTargetList`, `TryAddUnitToTalkTargetList`, `MakeTargetListForSupport`.
Window: EP-cap2 f4181; do not count unentered callbacks or claim positive target coverage. Compare: Ordered target list and callback results. Proposed test: `MenuTargetListsDifferentialTest`.

EP-12 retains the original unentered-command backlog: cp_script commands 00–04, 07–0D,
0F–11, 13–1B; command 05 ignore-list branches and fallback A/B; dance/steal-after-move,
nearest-heal-point/action-after-move, rogue helpers, staff variants and offensive-action branches.
The first inventory maps **every** old hook/command to a scenario or a further CAP row. The listed
captures are initial bounded cases, not a claim that eight runs cover every command. Staff types,
dance/steal and escape fixtures that these runs cannot reach get separate CAPs before any implementation.
Do not patch RAM to manufacture a result. Select a reachable retail save and record input provenance;
if no fixture exists, add a fixture acquisition task, not a speculative port.

### MC-18a: Level-up announcement

Candidate source: `src/mapanim_lvup.c`: `StartManimLevelUp`, `InitManimLevelUpWindow`, `ManimLevelUp_DimBgm`, `ManimLevelUp_StartLevelUpText`, `ManimLevelUp_EndLevelUpText`, `ManimLevelUp_RestoreBgm`.
Window: MC-18i confirmed this display path; use its exact subwindow below and evidence limits, not every candidate branch. Compare: Actor ID, AP procs, sound/volume and announcement OAM. Proposed test: `MapLevelUpDifferentialTest`.

Confirmed inventory window: f6413..6518 announcement; audio not directly recorded. Per-frame EWRAM; full display snapshots every ten frames.

### MC-18b: Level-up base stat drawing

Candidate source: `src/mapanim_lvupfx.c`: `PutManimLevelUpFrame`, `PutManimLevelUpStat`, `GetManimLevelUpStatGain`, `GetManimLevelUpBaseStat`.
Window: MC-18i confirmed this display path; use its exact subwindow below and evidence limits, not every candidate branch. Compare: Frame/stat tilemaps and pre/post-gain values. Proposed test: `MapLevelUpDifferentialTest`.

Confirmed inventory window: f6519 and f6563..6669 frame/stat redraws. Per-frame EWRAM; full display snapshots every ten frames.

### MC-18c: Level-up gain label animation

Candidate source: `src/mapanim_lvupfx.c`: `ManimLevelUpStatGainLabel_Finish`, `StartManimLevelUpStatGainLabels`, `EndManimLevelUpStatGainLabels`, `StartManimLevelUpStatGainLabelAnim`.
Window: MC-18i confirmed this display path; use its exact subwindow below and evidence limits, not every candidate branch. Compare: Label AP lifecycle, OAM, tiles and palettes. Proposed test: `MapLevelUpDifferentialTest`.

Confirmed inventory window: f6519..6728 label/AP lifetimes. Per-frame EWRAM; full display snapshots every ten frames.

### MC-18d: Level-up stat panel lifecycle

Candidate source: `src/mapanim_lvup.c`: `ManimLevelUp_InitMainScreen`, `ManimLevelUp_ScrollIn`, `ManimLevelUp_ScrollOut`, `ManimLevelUp_PutStatGainLabels`, `ClearManimLevelUpWindow`, `ManimLevelUp_Clear`.
Window: MC-18i confirmed this display path; use its exact subwindow below and evidence limits, not every candidate branch. Compare: Panel proc fields, scroll offsets, tilemaps and cleanup. Proposed test: `MapLevelUpDifferentialTest`.

Confirmed inventory window: f6519..6745 panel, scroll and cleanup. Per-frame EWRAM; full display snapshots every ten frames.

### MC-18e: Level-up label palette cycle

Candidate source: `src/mapanim_lvup.c`: `ManimLevelUpLabelColor_Init`, `ManimLevelUpLabelColor_Loop`.
Window: MC-18i confirmed this display path; use its exact subwindow below and evidence limits, not every candidate branch. Compare: Color-cycle counter and palette at each observed step. Proposed test: `MapLevelUpDifferentialTest`.

Confirmed inventory window: f6520..6728 label palette cycle. Per-frame EWRAM; full display snapshots every ten frames.

### MC-18f: Exp-bar level-up dispatch

Candidate source: `src/mapanim_expbar.c`: `ProcMAExpBar_LevelUpIfPossible`.
Window: MC-18i confirmed this display path; use its exact subwindow below and evidence limits, not every candidate branch. Compare: Blocking parent and child start/end frames; exp-bar resume. Proposed test: `MapLevelUpDifferentialTest`.

## M6-E chapter completion and menus

Confirmed inventory window: f6413..6746 blocking parent; later resume timing still needs checking. Per-frame EWRAM; full display snapshots every ten frames.

### PC-4a1: Post-chapter save entry and LCD setup

Source: `src/savemenu.c` / `src/bmsave-lib.c`: `Make6C_SaveMenuPostChapter`, `SaveMenuInit`, `SaveMenu_SetLcdChapterIdx`, `SaveMenuDirectlySelectSlotOnPrepScreen`, `InitSaveMenuHelpTextSt`, `ReadLastGameSaveId` (already ported: `NewFadeIn`, `FadeInExists` in `ArchivedPaletteFade`).
Window: `ram_trace_prologue_end` (`PC-cap1`) `f9444`, `f9461..9493` (world-map / Frelia / prep-screen false branches unexercised). Compare: Save proc state, `main_sel_bitfile`, LCD/blend registers, `NewFadeIn(4)`. Proposed test: `PostChapterSaveMenuDifferentialTest`.

### PC-4a2: Save menu screen and title-BG setup

Source: `src/savemenu.c` / `src/chaptertitle.c`: `SaveMenu_InitScreen`, `SaveMenuPutChapterTitle`, `SaveMenuCopyPalette`, `SaveMenuInitSubBoxText`, `PutChapterTitleBG` (already ported: `PutChapterTitleGfx`, `SetObjAffine`).
Window: `ram_trace_prologue_end` (`PC-cap1`) `f9445..9459`. Compare: BG0..3 tilemaps/LCD, palettes, slot metadata setup. Proposed test: `PostChapterSaveMenuDifferentialTest`.

### PC-4b: Save background and HBlank lifecycle

Source: `src/savedraw.c` / `src/bg_vertical_scroll.c`: `StartSaveDraw`, `SaveDraw_Init`, `SaveDraw_OnEnd`, `sub_80AB548`, `StartBgVerticalScroll`, `SetBgVerticalScrollPosition`, `sub_8014EF4`, `EndBgVerticalScroll` (already ported: `SaveDraw_ScrollFogBG`, `HBlank_BgVerticalScroll`, `GetBgVerticalScrollBuffer`, `FlipBgVerticalScroll`, `BG_SetPosition`).
Window: `ram_trace_prologue_end` (`PC-cap1`) `f9459..9862`. Compare: child procs (`ProcScr_savedraw`, `ProcScr_ApProc`), `sHBlankHandler1`, BG scroll/offsets, cleanup on exit. Proposed test: `PostChapterSaveMenuDifferentialTest`.

### PC-4c1: Save slot boxes, banner and play time draw

Source: `src/savedraw.c`: `SaveDraw_Loop_Main`, `sub_80AB05C`, `sub_80AADE0`, `sub_80AA7EC`, `sub_80AAE90` (early exit), `sub_80AAF6C` (early exit), `BitfileToIndex` (main/extra/help-box branches uncaptured in `PC-cap1`).
Window: `ram_trace_prologue_end` (`PC-cap1`) `f9459..9862`. Compare: OAM slot/banner/play-time sprites and slot tilemaps. Proposed test: `PostChapterSaveMenuDifferentialTest`.

### PC-4c2: Save palette cycle, icon spin and particles

Source: `src/savedraw.c`: `sub_80AACBC`, `sub_80AA7AC`, `sub_80AB56C`.
Window: `ram_trace_prologue_end` (`PC-cap1`) `f9459..9862`. Compare: palette animation, suspend bookmark spin/scale (`gOam` affine 3, `unk_44`), fog particles. Proposed test: `PostChapterSaveMenuDifferentialTest`.

### PC-4d: Save cursor drawing

Source: `src/savedraw.c`: `StartSaveDrawCursor`, `SaveDrawCursor_Init`, `SaveDrawCursor_Loop`, `sub_80AB4F4` (`SaveMenuTryMoveSaveSlotCursor`, `SaveMenuModifySaveSlot`, `sub_80AB514` never run in `PC-cap1` and require a slot-nav CAP; `InitSaveMenuChoice` moved to `PC-4e2`).
Window: `ram_trace_prologue_end` (`PC-cap1`) `f9459..9862`. Compare: `gProcScr_SaveDrawCursor`, selected slot 0, cursor OAM. Proposed test: `PostChapterSaveMenuDifferentialTest`.

### PC-4e1: Save select and confirm loop

Source: `src/savemenu.c`: `SaveMenu_SaveSlotSelectLoop`, `SaveMenuWaitHelpBoxAnim`, `ExecSaveMenuMiscOption`, `SaveMenuHandleHelpBox`, `SaveMenuDrawSubSelBox`, `SaveMenuDrawSubSelBoxExt` (reuses already-ported `BmGameSave.writeGameSave` for the slot-0 write at `f9800..9802`).
Window: `ram_trace_prologue_end` (`PC-cap1`) `f9494..9802`. Compare: `A` confirm subbox (`f9600`, BG1 row 17, `cursor_config = 1`), slot-0 `WriteGameSave` dispatch (`s09799..s09802`) and clear (`f9802`). Proposed test: `PostChapterSaveMenuDifferentialTest`.

### PC-4e2: Post-write slot flip, option scan and fade-out

Source: `src/savemenu.c`: `SaveMenuRegisterSlotSelected`, `SaveMenuWaitSlotBoxScrolling`, `InitSaveMenuChoice`, `AddMainMenuOption`, `AddExtraMenuOption`, `NewFadeOut`, `FadeOutExists` (+ `bmsave-lib` `IsExtra*` availability checks).
Window: `ram_trace_prologue_end` (`PC-cap1`) `f9803..9861`. Compare: `gOam` affine 0 flip, slot-0 metadata refresh (`f9814`), `InitSaveMenuChoice`, `NewFadeOut(8)` (`f9845..9860`). Proposed test: `PostChapterSaveMenuDifferentialTest`.

### PC-4f: Save slot metadata and palettes

Source: `src/difficultymenu.c` / `src/savemenu.c`: `SaveMenuInitSaveSlotData`, `SaveMenuInitSlotPalette`, `SaveDrawSetDifficultSlotPalette`, `GetChapterTitleExtra`, `IsGameNotFirstChapter`, `LoadSavedEid8A`, `ReadGameSavePlaySt`, `ReadSuspendSavePlaySt` (already ported: `IsSaveValid`, `IsValidSuspendSave`, `sub_80895B4`).
Window: `ram_trace_prologue_end` (`PC-cap1`) `f9450..9458`, `f9812..9814`. Compare: occupied/empty metadata, chapter titles, slot palettes. Proposed test: `PostChapterSaveMenuDifferentialTest`.

### PC-4g: Save menu exit

Source: `src/savemenu.c`: `PostSaveMenuHandler` (already ported in `fe8.game.savemenu.PostSaveMenu`; verify `MAIN_MENU_OPTION_INVALID` branch on `f9862 -> f9863` and `Fe8Boot` wiring).
Window: `ram_trace_prologue_end` (`PC-cap1`) `f9862 -> f9863`. Compare: `ProcScr_savedraw`/`gProcScr_SaveDrawCursor` cleanup, `sHBlankHandler1 == 0`, unlocked `GameControl` with `nextAction = 2`. Proposed test: `PostChapterSaveMenuDifferentialTest`.

### PC-8a: Game-over background and scroll

Candidate source: `src/gameoverbgfx.c`: `StartGameOverScreen`, `GameOverScreen_Init`, `GameOverScreen_RandomScroll_Init`, `GameOverScreen_RandomScroll_Loop`, plus `PutScreenFogEffect`, `PutScreenFogEffectOverlayed` (PC-7i: `GameOverScreenHBlank` moved to PC-8h, needs PC-cap2b).
Window: PC-cap2 `f5953..6293` (proc `f5953`, scroll child `f5954`, scroll from `f5955`). Compare: Proc state, scroll RNG, scanline offsets and LCD. Proposed test: `GameOverScreenDifferentialTest`.

### PC-8b: Game-over fades and teardown

Candidate source: `src/gameoverbgfx.c`: `GameOverScreen_LoopFadeIn`, `GameOverScreen_BeginIdle`, `GameOverScreen_LoopIdle`, `GameOverScreen_BeginFadeOut`, `GameOverScreen_LoopFadeOut`, `GameOverScreen_End`.
Window: PC-cap2 fade in `f5954..6123`, idle `f6124..6260` (A at `f6260`; timeout path not captured, PC-cap2c), fade out `f6261..6293`, end `f6294`. Compare: Fade counters, palette, HBlank cleanup and child termination. Proposed test: `GameOverScreenDifferentialTest`.

### PC-9a: Difficulty screen lifecycle

Candidate source: `src/difficultymenu.c`: `NewNewGameDifficultySelect`, `InitDifficultySelectScreen`, `DifficultySelect_Init`, `DifficultySelect_OnEnd`.
Window: Existing menu run if sufficient; otherwise PC-9cap. Compare: Proc lifecycle, BG tiles, palettes and display restore. Proposed test: `DifficultyMenuDifferentialTest`.

### PC-9b: Difficulty input and selection

Candidate source: `src/difficultymenu.c`: `DrawDifficultyModeText`, `sub_80AC034`, `sub_80AC1BC`, `sub_80AC22C`, `DifficultySelect_Loop_KeyHandler`.
Window: Existing menu run if sufficient; otherwise PC-9cap. Compare: Selection, descriptions, A/B dispatch and difficulty result. Proposed test: `DifficultyMenuDifferentialTest`.

### PC-9c: Difficulty cursor and sprites

Candidate source: `src/difficultymenu.c`: `DrawDifficultySprite_Init`, `DrawDifficultyMenuCursorMaybe`, `sub_80AC4F8`, `DrawDifficultySprites_Loop`, `sub_80AC680`, `StartDrawDifficultyMenuSprites`.
Window: Existing menu run if sufficient; otherwise PC-9cap. Compare: Cursor motion, counters and OAM. Proposed test: `DifficultyMenuDifferentialTest`.

### PC-9d: New-game save-menu bridge

Candidate source: `src/savemenu.c`: `SaveMenu_NewGame`, `SaveMenuWriteNewGame`, `SaveMenu_ResetLcdFormDifficulty`, `SaveMenu_ReloadScreenFormDifficulty`, `SaveMenu_PostDifficultHandler`, `SaveMenu_SetDifficultyChoice`.
Window: PC-9cap or sufficiently dense existing New Game run; other menu callbacks are separate PC-9i follow-ups. Compare: Difficulty result, new-game slot, SRAM and scene dispatch. Proposed test: `NewGameSaveMenuDifferentialTest`.

## M6-F information screens

### IS-3: Map idle R/L keys and StatScreen return

Frozen source (`IS-0`): `src/playerphase.c`: `PlayerPhase_MainIdle` (R/L branches), `CanShowUnitStatScreen`, `TrySwitchViewedUnit`, `TrySetCursorOn`, `PlayerPhase_ReReadGameSaveGfx`; `src/bmcamadjust.c`: `ADJUSTFROMXI_MoveCameraOnSomeUnit` (6 observed functions; `GetLastStatScreenUid` read via `StatScreen` UID state).
Window: `ram_trace_prologue_statscreen` `f1275..1325`, `f1998..2006`, `f2085`, `f2148..2156` (unexercised: `CanShowUnitStatScreen` false, `TrySetCursorOn` skip branches, non-blue `TrySwitchViewedUnit`, `PlayerPhase_RangeDisplayIdle` R branch, `unit == NULL`). Compare: `gBmSt.playerCursor`, camera, sound, `gProcScr_PlayerPhase` labels, `StartStatScreen` dispatch. Proposed test: `PlayerPhaseStatScreenEntryDifferentialTest`.

### IS-1a: Stat-screen display setup

Frozen source (`IS-0`): `src/statscreen.c`: `StartStatScreen`, `StatScreen_BlackenScreen`, `StatScreen_InitDisplay`, `SetStatScreenConfig` (`SetLastStatScreenUid` not directly called; `StatScreen_OnClose` writes `sStatScreenInfo.unitId` directly; `GetLastStatScreenUid` moved to `IS-3`).
Window: `ram_trace_prologue_statscreen` `f1325..1331` (Eirika) and `f2085..2091` (Soldier 1); target `game/src/commonMain/kotlin/fe8/game/statscreen/StatScreen.kt`. Note: earliest post-init full VRAM/PAL/OAM dump is `f1350`. Compare: Initial screen state, LCD, tiles and palette. Proposed test: `StatScreenDifferentialTest` (or `StatScreenSetupDifferentialTest`).

### IS-1b: Stat-screen left panel

Frozen source (`IS-0`): `src/statscreen.c`: `InitTexts`, `DisplayTexts`, `DisplayLeftPanel`, `DisplayBwl` (reuses `TextSystem`, `BattleGenerateUiStats`, `PidStats`; `DisplayBwl` only takes early return in `IS-cap1`; `curHp/maxHp > 99` `--` unexercised).
Window: `ram_trace_prologue_statscreen` `f1331..1333` (Eirika), `f1480..1482` (Seth), `f1510..1512` (Eirika), `f1540..1542` (Seth), `f2091..2094` (Soldier 1); target `StatScreenLeftPanel.kt` / `StatScreen.kt`. Compare: Portrait/name/class/BWL fields and text tiles. Proposed test: `StatScreenDifferentialTest` (or `StatScreenLeftPanelDifferentialTest`).

### IS-1c: Stat-screen stats page

Frozen source (`IS-0`): `src/statscreen.c`: `DrawStatWithBar`, `DisplayPage0` (magic label, `US_RESCUING`, non-normal status, `total > 30` clamp, and bonus values unexercised).
Window: `ram_trace_prologue_statscreen` `f1331..1333`, `f1445..1458`, `f1480..1482`, `f1510..1512`, `f1540..1542`, `f2091..2094`; target `StatScreenPages.kt`. Compare: Stat values, bars and page tilemap. Proposed test: `StatScreenDifferentialTest`.

### IS-1d: Stat-screen inventory page

Frozen source (`IS-0`): `src/statscreen.c`: `DisplayPage1` (`UNIT_IS_GORGON_EGG`, `US_DROP_ITEM`, and unequipped weapon unexercised).
Window: `ram_trace_prologue_statscreen` `f1355..1367` (Eirika), `f1415..1427` (Eirika), `f1795..1808` (Seth), `f2115..2127` (Soldier 1); target `StatScreenPages.kt`. Compare: Inventory uses, equipment and battle values; tilemap/icons. Proposed test: `StatScreenDifferentialTest`.

### IS-1e: Stat-screen ranks and supports page

Frozen source (`IS-0`): `src/statscreen.c`: `DisplayWeaponExp`, `DisplaySupportList` (empty list only — support level == 0), `DisplayPage2` (magic ranks and `WPN_EXP_S` unexercised).
Window: `ram_trace_prologue_statscreen` `f1385..1397` (Eirika only); target `StatScreenPages.kt`. Compare: Rank/support fields and tilemaps. Proposed test: `StatScreenDifferentialTest`.

### IS-1f: Stat-screen page slide

Frozen source (`IS-0`): `src/statscreen.c`: `PageSlide_OnLoop`, `PageSlide_OnEnd`, `StartPageSlide` (91 loop calls; `Proc_Find` re-entry guard unexercised).
Window: `ram_trace_prologue_statscreen` `f1355..1368`, `f1385..1398`, `f1415..1428`, `f1445..1459`, `f1795..1809`, `f1975..1989`, `f2115..2128`; target `StatScreenEffects.kt`. Compare: Slide counter, direction, BG offsets and page buffers. Proposed test: `StatScreenDifferentialTest`.

### IS-1g: Stat-screen unit switch

Frozen source (`IS-0`): `src/statscreen.c`: `FindNextUnit`, `UnitSlide_InitFadeOut`, `UnitSlide_FadeOutLoop`, `UnitSlide_InitFadeIn`, `UnitSlide_FadeInLoop`, `UnitSlide_SetNewUnit`, `ClearSlide`, `StartUnitSlide` (Red/Green faction and non-valid skip flags unexercised).
Window: `ram_trace_prologue_statscreen` `f1475..1488` (`DOWN`), `f1505..1518` (`UP`), `f1535..1548` (`DOWN`); target `StatScreenEffects.kt`. Compare: Selected unit, fade timing and display refresh. Proposed test: `StatScreenDifferentialTest`.

### IS-1h: Stat-screen page-name animation

Frozen source (`IS-0`): `src/statscreen.c`: `DisplayPageNameSprite`, `PageNameCtrl_OnInit`, `PageNameCtrl_OnIdle`, `PageNameCtrl_AnimOut`, `PageNameCtrl_AnimIn`.
Window: `ram_trace_prologue_statscreen` `f1333..1997`, `f2094..2147`; target `StatScreenChrome.kt`. Compare: Page-name proc and OAM through slide. Proposed test: `StatScreenDifferentialTest`.

### IS-1i: Stat-screen page indicators

Frozen source (`IS-0`): `src/statscreen.c`: `PageNumCtrl_OnInit`, `PageNumCtrl_CheckSlide`, `PageNumCtrl_UpdateArrows`, `PageNumCtrl_UpdatePageNum`, `PageNumCtrl_DisplayMuPlatform`, `PageNumCtrl_DisplayBlinkIcons` (inner rescue/rescued branches unexercised).
Window: `ram_trace_prologue_statscreen` `f1333..1997`, `f2094..2147`; target `StatScreenChrome.kt`. Compare: Arrow/page indicators, MU platform and OAM. Proposed test: `StatScreenDifferentialTest`.

### IS-1j: Stat-screen glow and clipping

Frozen source (`IS-0`): `src/statscreen.c`: `GlowBlendCtrl_OnInit`, `GlowBlendCtrl_OnLoop`, `StartGlowBlendCtrl`, `EndGlowBlendCtrl`, `BgOffCtrl_OnLoop`.
Window: `ram_trace_prologue_statscreen` `GlowBlendCtrl` `f1333..1474`, `1488..1504`, `1518..1534`, `1548..1997`, `2094..2147`; `BgOffCtrl` `f1333..1997`, `2094..2147`; target `StatScreenChrome.kt`. Compare: Blend coefficients, clipping and palette phase. Proposed test: `StatScreenDifferentialTest`.

### IS-1k: Stat-screen input and close

Frozen source (`IS-0`): `src/statscreen.c`: `DisplayPage`, `StatScreen_Display`, `StatScreen_OnIdle`, `StatScreen_OnClose`, `StatScreen_ResumeFromHelp` (`A_BUTTON` rescue jump and `US_BIT23` portrait bump unexercised).
Window: `ram_trace_prologue_statscreen` `f1331..1998` (player) and `f2091..2148` (enemy); target `StatScreen.kt`. Compare: Page/unit input dispatch, close cleanup and map restoration. Proposed test: `StatScreenDifferentialTest`.

### IS-2a: Help-box sizing, clamping and origin

Frozen source (`IS-2i`): `src/statscreen.c` reusing `fe8.game.ui.HelpBox` (`PC-11e`): `HelpBox_OnOpen`/`OnLoop`/`OnClose`/`WaitClose` and `UpdateHelpBoxDisplay` already ported; remaining work verifies `ApplyHelpBoxContentSize` (`HB_EXTINFO_WEAPON` arm against `IS-cap1`, `HB_EXTINFO_STAFF` stays Transcribed), `ApplyHelpBoxPosition` (left/right clamp, Y flip, non-zero `sHbOrigin`), `SetHelpBoxInitPosition` (non-zero `sHbOrigin`), and multi-size retargeted `UpdateHelpBoxDisplay`.
Window: `IS-cap1` `f1566..1780`, `f1826..1960` (`sHbOrigin` for `IS-help-cap`). Target: `fe8.game.ui.HelpBox`. Proposed test: `HelpBoxDifferentialTest`.

### IS-2b: Help-box retargeting, item kind and start/close

Frozen source (`IS-2i`): `src/statscreen.c` reusing `fe8.game.ui.HelpBox` (`PC-11e`/`PC-11l`; `StartItemHelpBox`, `CloseHelpBox`, `ResetHelpBoxInitSize` already ported): port `GetHelpBoxItemInfoKind`, `HbPopulate_AutoItem`, `StartHelpBoxExt` (`proc != null` retargeting, `noHelpSprite = true`, `sLastHbi`), `GetLastHelpBoxInfo`, and `StartHelpBox`/`EndHelpBox`/`StartHelpBox_NoHelpSprite` as needed.
Window: `IS-cap1` `f1565..1780`, `f1825..1960` (`StartItemHelpBox`/`HbPopulate_AutoItem` for `IS-help-cap`). Target: `fe8.game.ui.HelpBox`. Proposed test: `HelpBoxDifferentialTest`.

### IS-2c: Moving help-box navigation

Frozen source (`IS-2i`): `src/statscreen.c`: `gProcScr_HelpBoxMoveCtrl` (Transcribed), `HbMoveCtrl_OnInitBox`, `HbMoveCtrl_OnIdle` (reuses `UiHand.displayUiHand`), `StartMovingHelpBox`, `StartMovingHelpBoxExt` (if used in `IS-help-cap`), `TryRelocateHbUp`, `TryRelocateHbDown`, `TryRelocateHbLeft`, `TryRelocateHbRight` (`HbMoveCtrl_OnEnd` is unused in decomp; inject `canMoveRight` predicate).
Window: `IS-cap1` `f1565..1781` (Window A, 7 Page 0 nodes) and `f1825..1961` (Window B, 3 Page 1 nodes). Target: `fe8.game.ui.HelpBoxMoveCtrl`. Proposed test: `HelpBoxMoveCtrlDifferentialTest`.

### IS-2d: Stat-screen help content

Frozen source (`IS-2i`): `src/statscreen.c`: `StartStatScreenHelp`, `HbPopulate_SSItem`, `HbPopulate_SSStatus`, `HbPopulate_SSPower`, `HbPopulate_SSWExp`, `HbPopulate_SSCharacter`, `HbPopulate_SSClass`, `HbRedirect_SSItem` (plus `HbRedirect_SSSupports` & `gHelpInfo_Ss0*`/`Ss1*`/`Ss2*`; magic/non-normal/empty-slot/Page 2 stay Transcribed unless captured in `IS-help-cap`).
Window: `IS-cap1` `f1565..1781` and `f1825..1961`. Target: `fe8.game.statscreen.StatScreenHelp`. Proposed test: `StatScreenHelpDifferentialTest`.

### IS-2e: Help-box graphics (verify `PC-11e` reuse)

Frozen source (`IS-2i`): `src/helpbox.c`: `LoadHelpBoxGfx` and `DisplayHelpBoxObj` are ALREADY 100% ported in `HelpBox.kt` (`PC-11e`); `sub_80898C4` has zero callers in decomp and is dropped. Verify `LoadHelpBoxGfx(0, -1)` default arms (`vram = 0x06013000`, `palId = 5 -> 0x15`, `oam2Base = 0x5180`) and partial-width multi-size `DisplayHelpBoxObj` (`r01574`, `f1590..1950`).
Window: `IS-cap1` `f1565..1960`. Target: `fe8.game.ui.HelpBox`. Proposed test: `HelpBoxDifferentialTest`.

### IS-2f: Help-box text progression (verify `PC-11f` reuse)

Frozen source (`IS-2i`): `src/helpbox.c`: `HelpBoxTextScroll_OnLoop`, `HelpBoxSetupstringLines`, `HelpBoxDrawstring`, `HelpBoxIntroDrawTexts`, `StartHelpBoxTextInit`, `ClearHelpBoxText` are ALREADY 100% ported in `HelpBox.kt` (`PC-11f`); `HelpBoxDrawOneLineExt` is `sioerror.c`-only and dropped. Verify `textSpeed = 1`, `pretextLines = 2`, and `HB_EXTINFO_WEAPON` dispatch once `IS-2g` hooks are wired.
Window: `IS-cap1` `f1566..1960`. Target: `fe8.game.ui.HelpBox`. Proposed test: `HelpBoxWeaponFieldsDifferentialTest` / `HelpBoxDifferentialTest`.

### IS-2g: Weapon/staff help fields & item display strings

Frozen source (`IS-2i`): `src/bmitem.c`: `GetItemDescId`, `GetWeaponTypeDisplayString`, `GetItemDisplayRankString`, `GetItemDisplayRangeString`; `src/helpbox.c`: `DrawHelpBoxWeaponLabels`, `DrawHelpBoxWeaponStats`, `DrawHelpBoxStaffLabels` (reusing `MenuItemPanel` / `TextSystem.textInsertDrawNumberOrBlank`; `DrawHelpBoxStaffLabels` Transcribed — `HB_EXTINFO_STAFF` uncaptured in `IS-cap1`).
Window: `IS-cap1` `f1826..1960` (`ITEM_SWORD_STEEL`, `ITEM_LANCE_SILVER`, `ITEM_VULNERARY`). Target: `fe8.game.bm.ItemInfo` and `fe8.game.ui.HelpBoxExtInfo` (wired via `HelpBox.Hooks`). Proposed test: `HelpBoxWeaponFieldsDifferentialTest`.

### IS-2h: Item/weapon menu auto-help callers

Frozen source (`IS-help-inv`, 7 functions): `src/uimenu.c`: `MenuAutoHelpBoxSelect`, `Menu_AutoHelpBox_OnInit` (with `sProc_MenuAutoHelpBox`), `Menu_AutoHelpBox_OnLoop`, `HasMenuChangedItem` (upgrade from `Transcribed`); `src/bmmenu.c`: `ConvoyMenu_HelpBox` (`itemNumber < 5` arm; `itemNumber >= 5` `gBmSt.um_tmp_item` stays `Partially ported`); `src/statscreen.c`: verify `StartItemHelpBox` and upgrade `HbPopulate_AutoItem` (`GetItemDescId` arm) in `fe8.game.ui.HelpBox`. Reuses `Menu.getMenuCursorPosition`, `applyMenuCursorVScroll`, `processMenuDpadInput`, `HelpBox.loadHelpBoxGfx`, `HelpBox.closeHelpBox`, `ProcEngine.gotoScript`, and `UiHand.displayUiHand`. Excluded (uncalled in `IS-help-cap`): `ItemMenu_HelpBox`, `ItemMenuHelpBox`, `BallistaRangeMenuHelpBox`, `MenuStdHelpBox`, `MenuFrozenHelpBox`, `Menu_FrozenHelpBox_OnLoop`, `EndAllMenus`.
Window: `ram_trace_prologue_help_contexts` `f1405..1600` (`gWeaponSelectMenuDef`) and `f1655..1850` (`gItemSelectMenuDef`); target `fe8.game.ui.Menu`, `fe8.game.bm.UnitActionMenu` (or `ConvoyMenuHelpBox` helper), and `fe8.game.ui.HelpBox`. Compare: `sProc_Menu` script transitions (`sProc_MenuMain` <-> `sProc_MenuAutoHelpBox`), `sMutableHbi`, `sLastHbi`, `gHelpBoxSt`, `gProcScr_HelpBox` / `ProcScr_HelpBoxIntro` / `gProcScr_HelpBoxTextScroll`, OAM/VRAM/palette, and preserved `itemCurrent`, `MenuItemPanel`, and `E_FACE`. Proposed test: `MenuAutoHelpBoxDifferentialTest`.

### IS-2j: Battle forecast help callers and non-zero origin

Frozen source (`IS-help-inv`, 7 functions): `src/bksel.c`: `StartBattleForecastHelpBox` (`frameKind = 1` / `side = -1, +1` arms; `proc == NULL`, `needContentUpdate != 0`, and `frameKind = 2` stay `Partially ported`), `GetBkselHelpBoxMsg` (`wt > 0` / `wt < 0` with `isEffective = 0`; `wt == 0` / `isEffective != 0` stay `Partially ported`), `HbPopulate_BkselWTriEffA`, `HbPopulate_BkselWTriEffB` (with `gHelpInfo_Mbp*` traversed and `gHelpInfo_Cbp*` `Transcribed`); `src/statscreen.c`: upgrade `StartMovingHelpBoxExt` (`HelpBoxMoveCtrl.kt`, `x = 0` & `x = 20`, `y = 0`) and `SetHelpBoxInitPosition` / `ApplyHelpBoxPosition` (`HelpBox.kt`, `sHbOrigin = (20, 0)`). Also verifies `HbMoveCtrl_OnIdle` non-zero `sHbOrigin` `UiHand` placement (`R_BUTTON` close remains unexercised).
Window: `ram_trace_prologue_help_contexts` `f1920..2650` (Turn 1 left side `sHbOrigin = (0, 0)`, 6 `Mbp*` nodes) and `f3395..3710` (Turn 2 right side `sHbOrigin = (20, 0)`); target `fe8.game.bm.BattleForecast`, `fe8.game.ui.HelpBox`, and `fe8.game.ui.HelpBoxMoveCtrl`. Compare: `sHbOrigin`, `sLastHbi`, `gHelpBoxSt`, `gProcScr_HelpBoxMoveCtrl` / `gProcScr_HelpBox` rects (incl. right-clamp `xBoxFinal = 72`), OAM `UiHand` +160 px shift, and preserved `TargetSelection` (`lockCnt`, `currentTarget`) and `BKSEL` state. Proposed test: `BattleForecastHelpDifferentialTest`.

### IS-4a: Talk yes/no choice

Frozen source (`IS-4i`, 3 functions; disjoint from `IS-4b` and runnable in parallel): `src/scene.c`: `StartTalkChoice` (`0x08007DE8`, replacing `NotImplementedError` at `TalkScene.kt:411`, with `gYesNoTalkChoice` `0x08591490` and `gProcScr_TalkChoice` `0x085914B0`; `gBuySellTalkChoice` / `onSwitchIn != null` remain unexercised -> `Partially ported`), `TalkChoice_OnIdle` (`0x08007E9C`, `B_BUTTON` -> `0`, `A_BUTTON` -> `selectedChoice`, `DPAD_LEFT`/`DPAD_RIGHT`, `DisplayUiHand`), and `TalkBgSync` (`TalkScene.kt:352`, upgrade from `Transcribed` for `TalkBgSync(1)` on `BG0`). Reuses `TextSystem.getCursor` / `insertDrawString` / `putText`, `Talk.setTalkChoiceResult` / `getTalkChoiceResult`, and `UiHand.displayUiHand` (`UiHand(rom, sprites)` inside `TalkScene` avoids touching callers).
Window: `ram_trace_prologue_suspend` `f1414..1466` (Cancel: `StartTalkChoice` `f1414`, 8-frame sleep `f1414..1421`, `RIGHT` `f1435`, `LEFT` `f1450`, `B` `f1465` -> `sTalkChoiceResult = 0`) and `f1679..1731` (Confirm: `StartTalkChoice` `f1679`, `RIGHT` `f1700`, `LEFT` `f1715`, `A` `f1730` -> `sTalkChoiceResult = 1`). Target: `fe8.game.scene.TalkScene`. Compare: `gBG0TilemapBuffer` row 6..7, `sTalkText[1].x` (`0 -> 67`), `gBG0SyncPending`, `gProcScr_TalkChoice` (`selectedChoice`, `xDisp=48`, `yDisp=48`, `sleep`), `UiHand` OAM `(x, 50)`, SFX, and `sTalkChoiceResult`. Proposed test: `TalkChoiceDifferentialTest` (`flock /home/dookim/FE8/Fire-Emblem-8-android/.gradle/agent-checks.lock ./gradlew :testing:test --tests fe8.testing.TalkChoiceDifferentialTest`).

### IS-4b: Map Suspend command, event prompt opcodes, and map teardown

Frozen source (`IS-4i`, 8 functions; disjoint from `IS-4a` and runnable in parallel): `src/bmmenu.c`: `MapMenu_SuspendCommand` (`0x080225D0` in `fe8.game.bm.MapMenu`; enabled arm -> `0x17`, `MENU_DISABLED` `MenuFrozenHelpBox` arm stays `Partially ported`); `src/uiarena.c`: `sub_80B5D3C` (`0x080B5D3C`) and `WriteSuspendPlayerIdle` (`0x080B5D5C`, sets `SUSPEND_POINT_PLAYERIDLE` and calls `WriteSuspendSave(3)`, ASMC handler in `EventAsmCall`); `src/event.c`: `CallSuspendPromptEvent` (`0x0800D37C`, calls `CallEvent(0x085920B8, EV_EXEC_CUTSCENE)`); `src/eventscr.c`: upgrade `Event10_ModifyEvBit` (`EventScrCore.kt`, `EVBIT_MODIFY(4)` -> `0x0030`), `Event13_BgmFadeIn` (`EventBgm.kt`, `MUSCMID(0x7fff)` subcode 4 -> `Sound_FadeOutBGM(4)`), and `Event2A_MoveToChapter` (`EventMoveToChapter.kt`, `EVSUBCMD_MNTS` -> `SetNextGameActionId(0)` + `EV_STATE_CHANGEGM | EV_STATE_CHANGECH`) from `Transcribed` to `Partially ported`; `src/bmio.c`: upgrade `EndBMapMain` (`0x080311F0` in `BattleMapStart.kt:556`) from `Transcribed` to `Ported`. Reuses `MapMenu_IsSuspendCommandAvailable`, `WriteSuspendSave`, `SetNextGameActionId`, and updates branch KDocs on already-ported/partial `Event1B_TEXTSHOW`/`sub_800E210` (`EvtTextShow2(0x8ff)`), `Event1D_WaitForLockTalk` (choice result), `EventEngine.callEvent` / `onEnd` (`EV_STATE_CHANGEGM`), and `GameControl.postChapterSwitch` (`GAME_ACTION_EVENT_RETURN`). Excluded (not entered in `IS-suspend-cap`): `sub_80B5D48` and `MenuFrozenHelpBox`. `IS-4` WIRE integrates `IS-4a` + `IS-4b` in `Fe8Boot` (registering `0x13` and `0x080B5D5C`) & `PlayerPhaseWiring` (registering `MapMenu_SuspendCommand`) and runs the end-to-end replay + Resume round-trip.
Window: `ram_trace_prologue_suspend` `f1295..1488` (Cancel `MapMenu_SuspendCommand` -> `EventScr_SuspendPrompt` -> `IfNoSelectedGoto(0)` -> `REMA` -> `EVBIT_T(7)` -> `ENDA` -> map idle, SRAM untouched) and `f1560..2450` (Confirm -> `WriteSuspendPlayerIdle` `f1735..1738` -> `EvtTextShow2(0x8ff)` `f1739..2013` -> `MUSCMID(0x7fff)` -> `FADI(4)` `f2017..2080` -> `MNTS(0)` `f2082` -> `REMA` -> `EVBIT_T(7)` -> `EndBMapMain` `f2097` -> `GameControl_PostChapterSwitch` `f2099` -> `TitleScreen` -> `ProcScr_SaveMenu` `f2369..2450`). Target: `fe8.game.bm.{MapMenu,BattleMapStart}`, `fe8.game.event.{EventEngine,EventScrCore,EventBgm,EventMoveToChapter,EventText}`, `fe8.game.GameControl`. Compare: `calls.txt` entries, `EventEngineProc`, `gActionData.suspendPointType`, 528-byte SRAM suspend diff (`0x63`, `0xb0..0xb3`, `0x204c..0x378d`), `gProc_BMapMain` teardown, `GameControl` (`lockCnt`, `nextAction`), and `ProcScr_SaveMenu`. Proposed test: `MapSuspendDifferentialTest` (`flock /home/dookim/FE8/Fire-Emblem-8-android/.gradle/agent-checks.lock ./gradlew :testing:test --tests fe8.testing.MapSuspendDifferentialTest`).

### IS-5a: Unit-list entry, roster, and display init

Frozen source (`IS-5i`, 8 functions): `src/bmmenu.c`: `MapMenu_UnitCommand` (`0x0802260C` in `fe8.game.bm.MapMenu`, `goto(10)` on `gProcScr_PlayerPhase` -> `StartUnitListScreenField`, returns `0x17`); `src/unitlistscreen.c`: `StartUnitListScreenField` (`0x080920C4`, `UNITLIST_MODE_FIELD`), `UnitList_Init` (`0x08091180`), `UnitList_SetBlendEffects` (`0x08091AB4`), `sub_8090B48` (`0x08090B48`), `sub_8090D00` (`0x08090D00`, `UNITLIST_MODE_FIELD` blue roster scan), `sub_8090D80` (`0x08090D80`, `unk_29 != 4` initial entry & `unk_29 == 4` StatScreen return setup); `src/prep_utils.c`: `sub_8097FDC` (`0x08097FDC`, populates `gUnknown_02013460` row glow colors from `Pal_08A1D448[windowColor]`). Uses `StartFastFadeFromBlack` (`ScreenFade.startFadeFromBlack(0x40)`) and hooks for sibling `IS-5b..f` callbacks (`SortUnitList`, `UnitList_PutRow`, `sub_8090238`, `sub_8092298`, `CanUnitSupportNow`, `StartMuralBackground`, `ProcScr_bmview`). Reuses `BattleGenerateUiStats`, `UnitSprites` (`ApplyUnitSpritePalettes`, `UseUnitSprite`, `GetUnitSMSId`), `BattleMapStart` (`BMapDispSuspend`, `BMapDispResume`, `RefreshBMapGraphics`), `ChapterMapGfx.loadObjUiGfx`, `UiFrame.loadUiFrameGraphics`, `ItemIcon` (`resetIconGraphics`, `loadIconPalettes`), `GreenText`, `TextSystem` (`resetText`, `resetTextFont`, `initText`, `initTextDb`, `clearText`, `putText`), `HelpBox.loadHelpBoxGfx`, `BgHardware.setupBackgrounds`, `BgTilemap.applyTsa`, `LcdControl`. Excluded: `sub_8090C58` (0 callers in decomp), `StartUnitListScreenPrepMenu`, `StartUnitListScreenForSoloAnim`, `StartUnitListScreenUnk`, `StartUnitListScreenWorldMap`, `UNITLIST_MODE_PREPMENU`/`SOLOANIM`/`WORLDMAP`, `gPlaySt.unk19` non-zero restore (`gPlaySt.unk19 == 0` on entry, `unk_29 == 4` on StatScreen return), and `sub_8090D80` `i < 20` EWRAM loop overrun past `gUnknown_0200F15C[8]`.
Window: `ram_trace_prologue_unit_list` `f1265..1290` (`A` `f1265` -> `ProcScr_FadeToBlack` `f1265..1269` -> `UnitList_Init` `f1272..1275` -> `ProcScr_FadeFromBlack` `f1278..1282` -> settled `f1290`). Target: `fe8.game.bm.MapMenu`, `fe8.game.unitlist` (`UnitListState`, `UnitListScreen`, `UnitListProcFields`). Compare: `calls.txt` (`MapMenu_UnitCommand`, `StartUnitListScreenField`, `UnitList_Init`), `gSortedUnitsBuf`, `gSortedUnits`, `gUnknown_0200F158`, `gUnknown_02013460`, `ProcScr_UnitListScreen_Field` fields (`+0x29..+0x44`), `BG0..3` tilemaps, `WIN0`/`WININ`/`WINOUT`/`BLDCNT`/`BLDALPHA`/`BG0VOFS`. Proposed test: `UnitListEntryDifferentialTest` (`flock /home/dookim/FE8/Fire-Emblem-8-android/.gradle/agent-checks.lock ./gradlew :testing:test --tests fe8.testing.UnitListEntryDifferentialTest`).

### IS-5b: Unit-list rows, headers, icon cache, and sorting

Frozen source (`IS-5i`, 7 functions): `src/unitlistscreen.c`: `sub_8090238` (`0x08090238`, sort-key label at BG2 `(21, 1)` excluding `i == 5` WEXP icon arm), `sub_8090324` (`0x08090324`, equipped weapon icon slot cache `gUnknown_0200F15C`), `sub_8090358` (`0x08090358`, post-sort icon cache scan; `!iconInUse`/`ClearIconGfx` unentered), `UnitList_DrawColumnNames` (`0x080921CC`, `UNITLIST_PAGE_1..3`), `sub_8092298` (`0x08092298`, page indicator `page/maxPages` & headers), `UnitList_PutRow` (`0x080922F0`, `UNITLIST_PAGE_1..3` with `putName = 0, 1`), `SortUnitList` (`0x08092BF0`, `UNITLIST_SORTKEY_1` ascending and `UNITLIST_SORTKEY_7` descending/ascending). Reuses `BmBattle` (`getUnitPower/Skill/Speed/Luck/Defense/Resistance`), `UnitLoader` (`getUnitCurrentHp`, `getUnitMaxHp`, `getUnitEquippedWeapon`), `SupportReliance.getUnitAffinityIcon`, `ItemInfo` (`getItemName`, `getItemIconId`), `ItemIcon.drawIcon`, `TextSystem` (`putDrawText`, `putNumber`, `putNumberOrBlank`, `putSpecialChar`). Excluded: `UNITLIST_PAGE_SOLOANIM`/`4`/`WEXP`/`SUPPORT`, `UNITLIST_SORTKEY_2..6`/`8..32`, `SortUnitList_GetUnitSoloAnimation`, `US_NOT_DEPLOYED` gray, force-deploy green, capped-stat green, no-weapon `MSG_537`, `affinity == -1`, `ClearIconGfx`.
Window: `ram_trace_prologue_unit_list` `f1273` (`SortUnitList(1, 0)`), `f1290` (Page 1), `f1345` (Page 2), `f1385` (Page 3), `f1470` (`SortUnitList(7, 0)`), `f1485` (`SortUnitList(7, 1)`), `f1584` (`SortUnitList(7, 1)`). Target: `fe8.game.unitlist` (`UnitListPages`, `UnitListSort`). Compare: `gSortedUnits`, `gUnknown_0200F15C`, `gBG0TilemapBuffer`, `gBG2TilemapBuffer`, `gUnknown_0200D7E0`, `gUnknown_0200DFE0`, `gUnitListScreenFields` (`0x08A17C48`). Proposed test: `UnitListSortAndRowsDifferentialTest` (`flock /home/dookim/FE8/Fire-Emblem-8-android/.gradle/agent-checks.lock ./gradlew :testing:test --tests fe8.testing.UnitListSortAndRowsDifferentialTest`).

### IS-5c: Unit-list input, page change, and map exit

Frozen source (`IS-5i`, 7 functions): `src/unitlistscreen.c`: `sub_809144C` (`0x0809144C`, list mode `R_BUTTON`, `DPAD_LEFT`, `DPAD_RIGHT`, `DPAD_UP` at row 0 -> header mode, `DPAD_DOWN` row `0 -> 1`), `sub_80917D8` (`0x080917D8`, header mode `DPAD_RIGHT`, `A_BUTTON` sort toggle, `DPAD_DOWN` -> list mode), `sub_8091AEC` (`0x08091AEC`, `B_BUTTON` exit + `unk_29 == 0, 3` dispatch), `UnitList_StartPageChange` (`0x08091CC0`), `sub_8091D54` (`0x08091D54`, slide-out over `gUnknown_08A17B30`), `sub_8091F10` (`0x08091F10`, slide-in over `gUnknown_08A17B36`), `UnitList_OnEnd` (`0x08091C00`, writes `gPlaySt.lastUnitSortType` & `gPlaySt.unk19`, clears BGs/Win0, ends `pSpriteProc`/`pMuralProc`/`EndGreenText`). Excluded: `L_BUTTON` speed 2, `A_BUTTON` field select / prep / solo, row scrolling `> 6` units (`unk_29 == 1, 2`), header `DPAD_LEFT`, edge-column page turn, `R_BUTTON` help (`helpActive != 0`), `UNITLIST_MODE_PREPMENU` `PrepSetLatestCharId`/`sub_809014C`, `UnitList_DeployUnit`/`UndeployUnit`/`TogglePrepDeployState`/`ToggleSoloAnimState`.
Window: `ram_trace_prologue_unit_list` `f1320..1425` (Page `1->2->3->2`), `f1440..1525` (header `UP`/`RIGHT`/`A`/`A`/`DOWN`/`DOWN`), `f1630..1675` (`B` -> `UnitList_OnEnd` `f1638` -> `BMapDispResume` -> `PlayerPhase_MainIdle` at `(5, 5)`). Target: `fe8.game.unitlist` (`UnitListInput`, `UnitListPageSlide`, `UnitListScreen`). Compare: `calls.txt` (`UnitList_StartPageChange` x3, `UnitList_OnEnd`), `gUnknown_0200D7E0`, `gUnknown_0200DFE0`, `gBG0TilemapBuffer`, `gBG2TilemapBuffer`, `ProcScr_UnitListScreen_Field` fields (`unk_29`, `unk_2a`, `unk_2c`, `unk_2d`, `page`, `pageTarget`, `unk_37`, `unk_38`, `unk_3c`), `gPlaySt.unk19` (`0x20`), `gPlaySt.lastUnitSortType` (`0x87`), `sStatScreenInfo.unitId` (`0`), `gProcScr_PlayerPhase` return. Proposed test: `UnitListInputAndPageDifferentialTest` (`flock /home/dookim/FE8/Fire-Emblem-8-android/.gradle/agent-checks.lock ./gradlew :testing:test --tests fe8.testing.UnitListInputAndPageDifferentialTest`).

### IS-5d: Unit-list sprites and stat-screen round-trip

Frozen source (`IS-5i`, 7 functions): `src/unitlistscreen.c`: `UnitListScreenSprites_Init` (`0x080906F8`), `UnitListScreenSprites_Main` (`0x08090784`), `UnitListScreenSprites_Dummy` (`0x08090B44`), `sub_8090418` (`0x08090418`, `unk == 0` `GetLastStatScreenUid` row `1` restore), `UnitList_StartStatScreen` (`0x08090620`), `UnitList_ResetFromStatScreen` (`0x080906AC`), `UnitList_ResetDispFromStatScreen` (`0x080906D8`). Reuses `StatScreen` (`SetStatScreenConfig`, `StartStatScreen`, `GetLastStatScreenUid`), `UnitSprites.forceSyncUnitSpriteSheet`, `UiHand.displayUiHand`, `SpriteLayers.putSpriteExt`, `LcdControl.setDispEnable`/`setWinEnable`, `Fe8Boot` clock & key states. Excluded: `sub_8090514` (row scroll window clipping, `unk_3a` never non-zero), `sub_80901BC` (0 callers in decomp), `sub_8090418` `unk != 0` (`PrepGetLatestCharId`) and `gUnknown_0200F158 >= 7` scroll paths, `UnitList_StartStatScreen` `UNITLIST_MODE_PREPMENU` config branch.
Window: `ram_trace_prologue_unit_list` `ProcScr_bmview` (`f1275..1530`, `f1586..1637`) and StatScreen round-trip (`f1530..1605`). Target: `fe8.game.unitlist` (`UnitListSprites`, `UnitListScreen`). Compare: `calls.txt` (`UnitList_StartStatScreen`, `UnitList_ResetFromStatScreen`), OAM slots (`Sprite_08A17B64` sort arrow w/ V-flip, `gSpriteArray_08A17C20[1..3]` page banners, `Sprite_08A17B6C` row bar vs `UiHand`, `gObject_8x8` spinning arrows + `LEFT`/`RIGHT` bounce, `PutUnitSprite` Eirika/Seth), `gPaletteBuffer[0x19E]` glow, `gPlaySt.lastUnitSortType` (`0x87`), `sStatScreenInfo.unitId` (`1`), restored Page `2` & row `1` Seth, `DISPCNT` (`0x2000` -> `0x3F00`). Proposed test: `UnitListSpritesAndStatReturnDifferentialTest` (`flock /home/dookim/FE8/Fire-Emblem-8-android/.gradle/agent-checks.lock ./gradlew :testing:test --tests fe8.testing.UnitListSpritesAndStatReturnDifferentialTest`).

### IS-5e: Unit-list shared mural, support check, and map-sprite draw helpers

Frozen source (`IS-5i`, 5 functions): `src/mural_background.c`: `StartMuralBackground` (`0x08086BB8`), `BackgroundSlide_Init` (`0x08086B74`), `BackgroundSlide_Loop` (`0x08086B7C`, `ProcScr_SlidingWallBg`); `src/bmreliance.c`: `CanUnitSupportNow` (`0x080287A4`, non-supporting Prologue path; also removes `MenuTargets.Hooks.canUnitSupportNow` stand-in on `IS-5` WIRE if desired); `src/bmudisp.c`: `PutUnitSprite` (`0x080279D8`, `16x16` & `16x32` arms; `32x32` arm stays `Partially ported`). Reuses `UnitSprites.useUnitSprite`, `UnitSpriteHandles.getUnitDisplayedSpritePalette`, `UnitTable.getUnitSmsId`, `SpriteLayers.putSprite`, `BgTilemap`, `SupportReliance.getUnitSupportLevel`/`getUnitTotalSupportLevel`. Excluded: `StartMuralBackgroundAlt`, `StartMuralBackgroundExt`, `EndMuralBackground`, `PutUnitSpriteForClassId`, `CanUnitSupportNow` `exp == maxExp` true arm.
Window: `ram_trace_prologue_unit_list` `f1272..1530` & `f1584..1637` (`ProcScr_SlidingWallBg` `BG3HOFS` `0..10`, `gBG3TilemapBuffer` + `Pal_CommGameBgScreenInShop` at bank `10..11`, `gSortedUnitsBuf[*].supportCount == 0`, `PutUnitSprite` OAM `#2/#3` `chr=0x15E`/`0x080`). Target: `fe8.game.ui.MuralBackground`, `fe8.game.bm.{SupportReliance,UnitSpritesOam}`. Compare: `ProcScr_SlidingWallBg`, `BG3HOFS`, `gBG3TilemapBuffer`, `gPaletteBuffer` banks `10..11`, `supportCount`, OAM `PutUnitSprite` entries. Proposed test: `UnitListSharedHelpersDifferentialTest` (`flock /home/dookim/FE8/Fire-Emblem-8-android/.gradle/agent-checks.lock ./gradlew :testing:test --tests fe8.testing.UnitListSharedHelpersDifferentialTest`).

### IS-5f: Menu scrollbar proc and image setup

Frozen source (`IS-5i`, 6 functions): `src/prep_menuscroll.c`: `MenuScroll_Init` (`0x080973B0`), `MenuScroll_Loop` (`0x080973E4`, `numTotalRows <= numVisibleRows` early return only), `StartMenuScrollBar` (`0x08097698`), `PutMenuScrollBarAt` (`0x080976AC`), `UpdateMenuScrollBarConfig` (`0x080976CC`), `InitMenuScrollBarImg` (`0x08097700`, `Img_MenuScrollBar` at OBJ `+0x7200`, `Pal_MenuScrollBar` at OBJ pal `1`). Excluded: `MenuScroll_Loop` `numTotalRows > numVisibleRows` bar/arrow sprite draw, `LockMenuScrollBar`, `UnlockMenuScrollBar`, `EndMenuScrollBar`, `StartMenuScrollBarExt`.
Window: `ram_trace_prologue_unit_list` `f1275..1530` & `f1586..1637` (`ProcScr_menu_scroll` child of `ProcScr_bmview`, `numTotalRows = 2 <= 6`). Target: `fe8.game.ui.MenuScrollBar`. Compare: `ProcScr_menu_scroll` fields (`xBase=224`, `yBase=64`, `numSegments=10`, `numTotalRows=2`, `numVisibleRows=6`, `oam2Chr=0x390`, `oam2Pal=0x1000`), OBJ VRAM `0x06017200`, OBJ palette bank `1`, zero emitted OAM bars. Proposed test: `MenuScrollBarDifferentialTest` (`flock /home/dookim/FE8/Fire-Emblem-8-android/.gradle/agent-checks.lock ./gradlew :testing:test --tests fe8.testing.MenuScrollBarDifferentialTest`).

### IS-6a: Chapter-status entry and counts

Frozen source (`IS-6i`, 8 functions): `src/bmmenu.c`: `MapMenu_StatusCommand` (`0x08022650` in `fe8.game.bm.MapMenu`, calls `StartChapterStatusScreen(NULL)`, returns `0x17`); `src/uichapterstatus.c`: `StartChapterStatusScreen` (`0x0808E764`, `parent == NULL` arm starting `gProcScr_ChapterStatusScreen` on `PROC_TREE_3` with `unk_3f = 0`), `ChapterStatus_Init` (`0x0808DF24`), `ChapterStatus_SetupFont` (`0x0808E3F4`), `ChapterStatus_ShowAllLayers` (`0x0808E3D4`), `GetEnemyBossUnit` (`0x0808DCF8`, Prologue `CA_BOSS` scan returning O'Neill `0x0202CFBC`), `CountEnemyBossUnits` (`0x0808DDC0`, returns `1`), `CountUnitsByFaction` (`0x0808DDF8`, `FACTION_BLUE` -> `2`, `FACTION_RED` -> `3`). Uses `StartFastFadeToBlack`, `StartFastFadeFromBlack` (`ScreenFade.startFadeFromBlack(0x40)`), `WaitForFade`, `LockGame`/`UnlockGame`, `BMapDispSuspend`/`BMapDispResume`/`RefreshBMapGraphics`, and hooks for sibling `IS-6b..d` / `IS-5e` callbacks (`ChapterStatus_DrawText`, `ChapterStatus_LoopKeyHandler`, `ChapterStatus_OnEnd`, `ChapterStatus_FocusLeaderUnit`, `sub_8013F58`, `StartMuralBackground`, `EndMuralBackground`, `ProcScr_StatusScreenSpriteDraw`). Reuses `BgHardware.setupBackgrounds`, `UiFrame.loadUiFrameGraphics`, `UiFrame.clearBg0Bg1`, `TextSystem.resetText`, `BgTilemap.applyTsa`, `UnitSprites` (`applyUnitSpritePalettes`, `useUnitSprite`, `forceSyncUnitSpriteSheet`), `UnitTable` (`getUnitFromCharId`, `getPlayerLeaderPid`, `getUnitSmsId`), `BmSaveLib.getGlobalCompletionCount`, `LcdControl` (`setDefaultColorEffects`, `setDispEnable`, `setWinEnable`, `setWin0Box`, `setWin0Layers`, `setWOutLayers`), `HelpPromptSprite.startHelpPromptSprite`. Excluded: `GetFirstValidBlueUnit_Unused` (`0` callers in decomp), `StartChapterStatusScreen_FromPrep` / `ProcScr_ChapterStatusScreen_FromPrep`, `StartChapterStatusScreen` `parent != NULL` blocking arm, `GetEnemyBossUnit` `CHAPTER_E_13`/`E_15`/`I_15`/`E_20`/`I_20` special-case arms, `CountUnitsByFaction` `US_UNAVAILABLE` skip arm, `ChapterStatus_Init` `US_UNSELECTABLE` (`restoreStateOnExit = true`) and `CountEnemyBossUnits() == 0` arms.
Window: `ram_trace_prologue_status` `f1270..1305` (`A` `f1270` -> `ProcScr_FadeToBlack` `f1270..1274` -> `ChapterStatus_Init` `f1277..1281` -> `ChapterStatus_ShowAllLayers` `f1282` -> settled `f1305`) & `f1875..1910`. Target: `fe8.game.bm.MapMenu`, `fe8.game.chapterstatus` (`ChapterStatusScreen`, `ChapterStatusProcState`). Compare: `calls.txt` (`MapMenu_StatusCommand`, `StartChapterStatusScreen`, `ChapterStatus_Init`), `ChapterStatusProc` fields (`+0x29..+0x40`), `BG2` (`Tsa_ChapterStatusUi`), BG `1/2..4/14..15` & OBJ `8..9` palettes, `DISPCNT` (`0x3F00`), `BG0..2` offsets, `WIN0`/`WININ`/`WINOUT`/`BLDCNT`/`BLDALPHA`. Proposed test: `ChapterStatusEntryDifferentialTest` (`flock /home/dookim/FE8/Fire-Emblem-8-android/.gradle/agent-checks.lock ./gradlew :testing:test --tests fe8.testing.ChapterStatusEntryDifferentialTest`).

### IS-6b: Chapter-status text and values

Frozen source (`IS-6i`, 8 functions): `src/uichapterstatus.c`: `SplitObjectiveTextOnNewline` (`0x0808DEBC`, Prologue single-line `NULL` arm), `DrawChapterStatusTextForUnit` (`0x0808E19C`), `UpdateUnitSpritePal` (`0x0808DEF0`, `isHidden = false` -> `ApplyUnitSpritePalettes`), `DrawChapterStatusStatValues` (`0x0808E43C`), `ChapterStatus_DrawText` (`0x0808E4AC`); `src/fontgrp.c`: `InitTextInitInfo` (`0x08003DAC` in `gbafe.text.TextSystem`), `Text_DrawNumberOrBlank` (`0x08004144` promoted to `gbafe.text.TextSystem`); `src/bmgold.c`: `GetPartyGoldAmount` (`0x08024DE8` in `fe8.game.bm.BmGold` or `PlaySt`). Reuses `TextSystem` (`initText`, `spriteTextDrawBackgroundExt`, `setColor`, `setCursor`, `drawString`, `getStringTextCenteredPos`, `textInsertDrawString`, `putText`, `putNumber`, `putNumberOrBlank`, `putSpecialChar`, `putTwoSpecialChar`), `PlayerInterface.putFaceChibi`, `UnitLoader` (`getUnitCurrentHp`, `getUnitMaxHp`), `ChapterData.statusObjectiveTextId`, `BattleMapKind.getBattleMapKind`, `LcdControl` (`setBlendAlpha`, `setBlendTargetA`/`B`, `setBlendBackdropA`/`B`). Excluded: `SplitObjectiveTextOnNewline` `CHFE_L_NL` two-line arm, `ChapterStatus_DrawText` `chapterVisionRange != 0` fog arm, `BATTLEMAP_KIND_SKIRMISH` (`MSG_1C0`) arm, `numObjectiveTextLines == 2` arm, `timesCompleted != 0` arm; `DrawChapterStatusTextForUnit` `unit == NULL`, `US_UNDER_A_ROOF | US_BIT9` hidden arm (`UpdateUnitSpritePal(true)`), and `hp >= 100` arms; `GetPartyGoldAmount` chapter-5 zero arm.
Window: `ram_trace_prologue_status` `f1281..1345` (`ChapterStatus_DrawText` `f1281..1282`, Blue Eirika `f1305`, `RIGHT` toggle to Red O'Neill `f1310..1325`, `LEFT` back to Eirika `f1330..1345`) & `f1886..1930`. Target: `fe8.game.chapterstatus` (`ChapterStatusText`), `fe8.game.bm.BmGold`, `gbafe.text.TextSystem`. Compare: `calls.txt` (`ChapterStatus_DrawText`), `gChapterStatusText[0..1]` (`chapstattext`), `gStatusScreenSt`, `BG0`/`BG1` tilemaps, BG `0x280..0x28F` & OBJ `0x3C0..0x3DF` VRAM, `BLDCNT` (`0x0844`), `BLDALPHA` (`0x030D`). Proposed test: `ChapterStatusTextDifferentialTest` (`flock /home/dookim/FE8/Fire-Emblem-8-android/.gradle/agent-checks.lock ./gradlew :testing:test --tests fe8.testing.ChapterStatusTextDifferentialTest`).

### IS-6c: Chapter-status input, help handoff, and exit

Frozen source (`IS-6i`, 6 functions): `src/uichapterstatus.c`: `ChapterStatus_LoopKeyHandler` (`0x0808E608`, `R_BUTTON`, `A_BUTTON`, `B_BUTTON`, `DPAD_LEFT`, `DPAD_RIGHT`), `ChapterStatus_OnEnd` (`0x0808E71C`, `restoreStateOnExit == 0`), `ChapterStatus_FocusLeaderUnit` (`0x0808E748`, `focusUnitOnExit == 0` no-op & `focusUnitOnExit == 1` `gProcScr_ADJUSTSFROMXI`), `StartChapterStatusHelpBox` (`0x0808DCAC`, `LoadHelpBoxGfx(0x280, 6)` + `StartMovingHelpBox(&sHelpInfo_ChapterStatus_AllyUnits)` + all 7 `sHelpInfo_ChapterStatus_*` nodes); `src/bmlib.c`: `sub_8013F58` (`0x08013F58` in `gbafe.render.ColorFade`, `start(3, 0x40, parent, darkenEndCallback)`); `src/mural_background.c`: `EndMuralBackground` (`0x08086DBC` in `fe8.game.ui.MuralBackground`; removes `GameControl.Hooks.endMuralBackground` stand-in on `IS-6` WIRE). Reuses `HelpBox.loadHelpBoxGfx`, `HelpBoxMoveCtrl.startMovingHelpBox`, `HelpPromptSprite.endHelpPromptSprite`, `StatScreenState.setLastStatScreenUid`, `ResetCursorPosition.adjustsFromXiScript` (`gProcScr_ADJUSTSFROMXI`), `SoundWrapper.playSoundEffect`. Excluded: `ChapterStatus_LoopKeyHandler` `A_BUTTON` `unit == NULL || hidden` arm, `ChapterStatus_OnEnd` `restoreStateOnExit != 0` arm.
Window: `ram_trace_prologue_status` `f1310..1850` (`RIGHT`/`LEFT` `f1310..1345`, `R` 7-node help traversal & `B` close `f1350..1810`, `B` exit to `(5, 5)` `f1815..1850`) & `f1915..2000` (`RIGHT` -> `A` `SetLastStatScreenUid(0x81)` -> `ChapterStatus_FocusLeaderUnit` -> cursor `(10, 8)` `f2000`). Target: `fe8.game.chapterstatus` (`ChapterStatusScreen`, `ChapterStatusHelp`), `gbafe.render.ColorFade`, `fe8.game.ui.MuralBackground`. Compare: `calls.txt` (`StartChapterStatusHelpBox`, `ChapterStatus_OnEnd`, `ChapterStatus_FocusLeaderUnit`), `gHelpBoxSt` (`helpboxst`), `gProcScr_HelpBoxMoveCtrl`/`gProcScr_HelpBox` across all 7 `sHelpInfo_ChapterStatus_*` nodes, `UiHand` OAM, `sStatScreenInfo.unitId` (`0` vs `0x81`), `ProcScr_FadeCore`, `DISPCNT` (`0x2000` -> `0x1F00`), `gBmSt` cursor `(5, 5)` vs `(10, 8)`. Proposed test: `ChapterStatusInputAndExitDifferentialTest` (`flock /home/dookim/FE8/Fire-Emblem-8-android/.gradle/agent-checks.lock ./gradlew :testing:test --tests fe8.testing.ChapterStatusInputAndExitDifferentialTest`).

### IS-6d: Chapter-status sprite draw, glow, and playtime

Frozen source (`IS-6i`, 5 functions): `src/uichapterstatus.c`: `StatusScreenSpriteDraw_Init` (`0x0808E7B4`), `StatusScreenSpriteDraw_Loop` (`0x0808E818`, `unk_3f == 0` drawing `Sprite_ChapterStatus_*`, unit text strips, and `PutUnitSprite` + `SyncUnitSpriteSheet`), `UpdateStatusFactionSelectorGlow` (`0x0808DE38`, updates `PAL_OBJ_COLOR(7, 14)` from `Pal_08A2E8F0[0x2F]` and resets `timer = 0` on `unitIndex` change); `src/fontgrp.c`: `FormatTime` (`0x08000D64`) & `PutTime` (`0x08004C68` in `gbafe.text.TextSystem`, `always_display_punctuation = false` colon blink at `BG0` `(22, 16)`/`(25, 16)`). Reuses `ChapterMapGfx.loadObjUiGfx`, `ChapterTitle` (`sub80895B4(0x80, 0x13)`, `putChapterTitleGfx(0xB80, ...)`, `getChapterTitleWM`), `SpriteLayers.putSprite`, `UnitSprites.syncUnitSpriteSheet`, `UnitSpritesOam.putUnitSprite` (hook until `IS-5e` lands), `GameClock`. Excluded: `StatusScreenSpriteDraw_Loop` `unk_3f != 0`, `units[unitIndex] == NULL`, and `timesCompleted != 0` (`Sprite_ChapterStatus_PlayCountLabel`) arms; `PutTime` `always_display_punctuation = true` and `hours >= 10` arms.
Window: `ram_trace_prologue_status` `f1282..1824` & `f1887..1944` (`ProcScr_StatusScreenSpriteDraw`). Target: `fe8.game.chapterstatus` (`ChapterStatusSprites`), `gbafe.text.TextSystem`. Compare: `calls.txt` (`StatusScreenSpriteDraw_Init`), OAM slots (`Sprite_ChapterStatus_*`, unit text `0x3C0..0x3D8`, `PutUnitSprite` Eirika/O'Neill), OBJ VRAM `0x06013000`/`0x06016800`/`0x06017000`, OBJ palettes `3/4/7/8/9/10`, `pal[0x17E]` (`PAL_OBJ_COLOR(7, 14)`) glow curve & toggle reset, `BG0` `PutTime` tiles `(21..27, 16..17)`. Proposed test: `ChapterStatusSpritesDifferentialTest` (`flock /home/dookim/FE8/Fire-Emblem-8-android/.gradle/agent-checks.lock ./gradlew :testing:test --tests fe8.testing.ChapterStatusSpritesDifferentialTest`).

### IS-7a: Options display

Candidate source: `src/uiconfig.c`: `Config_Init`, `DrawGameOptionIcon`, `DrawGameOptionHelpText`, `DrawGameOptionText`, `DrawOptionValueTexts`, `PutGameOptionRow`, `ConfigSprites_Init`, `DrawConfigUiSprites`.
Window: IS-7i names exact screen subwindows; unavailable branches get a CAP, not a synthetic expected value. Compare: Rows, descriptions, cursor OAM and colors. Proposed test: `OptionsDifferentialTest`.

### IS-7b: Options input and values

Candidate source: `src/uiconfig.c`: `Config_Loop_KeyHandler`, `Config_HandleExit`, `GetSelectedGameOption`, `GetSelectedOptionValue`, `GetGameOption`, `SetGameOption`, `GenericOptionChangeHandler`.
Window: IS-7i names exact screen subwindows; unavailable branches get a CAP, not a synthetic expected value. Compare: Selected option/value, config bytes, keys and exit. Proposed test: `OptionsDifferentialTest`.

### IS-7c: Options live color change

Candidate source: `src/uiconfig.c`: `WindowColorOptionChangeHandler`.
Window: IS-7i names exact screen subwindows; unavailable branches get a CAP, not a synthetic expected value. Compare: New window palette and restoration after reopening. Proposed test: `OptionsDifferentialTest`.

### IS-8a: Guide entry and initial drawing

Candidate source: `src/bmguide.c`: `IsGuideLocked`, `Guide_Init`, `Guide_SetBlend`, `GuideEntry_DrawInitial`, `PutGuideBottomBarText`, `GuideSpriteDraw_Init`, `GuideSpriteDraw_Loop`.
Window: IS-8i names exact screen subwindows; unavailable branches get a CAP, not a synthetic expected value. Compare: Lock result, category list, tilemaps and OAM. Proposed test: `GuideDifferentialTest`.

### IS-8b: Guide list movement

Candidate source: `src/bmguide.c`: `GuideEntry_RedrawUp`, `GuideEntry_RedrawDown`, `GuideMenuRefresh_SyncBg1`, `GuideMenuRefresh_SyncBg0Bg1`, `GetGuideAction`, `Guide_MainLoop`.
Window: IS-8i names exact screen subwindows; unavailable branches get a CAP, not a synthetic expected value. Compare: Category/entry selection, scrolling and proc actions. Proposed test: `GuideDifferentialTest`.

### IS-8c: Guide details and exit

Candidate source: `src/bmguide.c`: `GetStringNextLine`, `MoveGuideDetailText`, `GuideDetailsRedraw_Init`, `GuideDetailsRedraw_Loop`, `Guide_OnEnd`.
Window: IS-8i names exact screen subwindows; unavailable branches get a CAP, not a synthetic expected value. Compare: Text line positions, detail scroll and map restore. Proposed test: `GuideDifferentialTest`.

### IS-9a: Minimap terrain tile selection

Candidate source: `src/minimap.c`: `GetMinimapConnectKindAt`, `GetMinimapSeaKindAt`, `GetMinimapWaterKindAt`, `GetMinimapRiverKindAt`, `GetMinimapCliffKindAt`, `GetMinimapTileAt`.
Window: IS-9i names exact screen subwindows; unavailable branches get a CAP, not a synthetic expected value. Compare: Tile choices for terrain actually present; extra terrain helpers split by inventory. Proposed test: `MinimapDifferentialTest`.

### IS-9b: Minimap drawing and initialization

Candidate source: `src/minimap.c`: `GetMinimapTerrainCellAt`, `GetMinimapObjectCellAt`, `DrawMinimapInternal`, `ApplyMinimapGraphics`, `Minimap_Init`, `Minimap_InitProcVars`, `StartMinimapPlayerPhase`.
Window: IS-9i names exact screen subwindows; unavailable branches get a CAP, not a synthetic expected value. Compare: Terrain/object buffers and initial screen state. Proposed test: `MinimapDifferentialTest`.

### IS-9c: Minimap opening and closing

Candidate source: `src/minimap.c`: `InitMinimapWindowBuffers`, `Minimap_OnHBlank`, `Minimap_InitOpenAnim`, `Minimap_OpenAnim`, `Minimap_InitCloseAnim`, `Minimap_CloseAnim`.
Window: IS-9i names exact screen subwindows; unavailable branches get a CAP, not a synthetic expected value. Compare: Window buffers, per-scanline boundaries and animation counters. Proposed test: `MinimapDifferentialTest`.

### IS-9d: Minimap viewport and input

Candidate source: `src/minimap.c`: `Minimap_PutViewport`, `Minimap_AdjustDisplay`, `Minimap_HandleMoveInput`, `Minimap_AdjustCursorOnClose`, `Minimap_Main`.
Window: IS-9i names exact screen subwindows; unavailable branches get a CAP, not a synthetic expected value. Compare: Viewport, clamping, cursor and map return. Proposed test: `MinimapDifferentialTest`.

### IS-9e: Minimap palette animation

Candidate source: `src/minimap.c`: `InitMinimapFlashPalette`, `Minimap_ApplyFlashPalette`, `Minimap_ApplyViewportFlashColor`.
Window: IS-9i names exact screen subwindows; unavailable branches get a CAP, not a synthetic expected value. Compare: Flash phase and object/viewport palette entries. Proposed test: `MinimapDifferentialTest`.

IS-0/IS-2i must also assign the shared help prompt and any unlisted helpers to separate
rows if observed. Do not implement all of helpbox.c: much of it is unrelated dialogue machinery.
The guide may be locked in the current fixture; record that and add a reachable unlocked fixture CAP.
Minimap terrain variants absent in the Prologue need later terrain captures; no generic coverage claim.
Options music toggling, solo animation and prep/world-map callers are follow-ups, not implied by IS-7.

## M6-G melee battle animation

BA-0 is a boundary/coverage inventory, not a 400-function port. BA-i3 limits its first
implementation briefs to commands actually reached by one melee round; a different command gets another
window/row. BA-i6 splits flash, shake and sound into separate source-file PORTs. BA-i7 covers the exp-bar
VRAM/OAM/window draws (`f1861..1940`) and popup check (`f1982..1984`). BA-i9 inventories the unwired melee
frame/render pipeline (`BeginAnimsOnBattleAnimations`, `InBattleMainRoutine`/`MainUpdateEkrBattle`/`EkrMainEndExec`,
`AnimDisplayAll`/`AnimDisplayPrivate`, `NewEkrChienCHR`, and the pixel/register draw hooks left open in `BA-p1..p9`).
BA-i10 inventories the scripted Seth/Valter run (`ram_trace_prologue_battle` `f14467..15085`: quote arm
`ekrBattle_HandlePreEventMaybe`, `WindowAppear`/`NamewinAppear` type 1/2, miss `CheckRoundMiss`/`EfxAvoid`,
zero-exp jump, and `ScriptBattleDeamon` break arm). BA-death/level captures must prove those outcomes; do not
assume the existing player-attack run kills or levels. Full-animation level-up is separate from MC-18's map
panel. Title-idle class showcase (`opinfo.c`) follows `BA-w` via `BA-reel-inv` → `BA-reel-w`, and non-Prologue
variant captures (`BA-cap2` → `BA-i2b`, `BA-cap4` → `BA-i4c`) feed `LG-w` without blocking `BA-w`. CAP/INV can
proceed from original saves; Android integration waits for playable Prologue, preserving milestone order.

## M6-H early chapter systems

### C14-item: Consumable item

Source to inspect: bmitemuse.c, bmusemind.c.
Capture: use a Vulnerary after battle damage, then return to map.
Compare: HP, uses, action flags, popup and restored menu/map. Stop at return from this action; exclude sibling actions.

### C14-trade: Trade

Source to inspect: bmtrade.c.
Capture: exchange one occupied slot, move one item to an empty slot, cancel/finish.
Compare: Both inventories, cursor/menu state and moved-unit flags. Stop at return from this action; exclude sibling actions.

### C14-rescue: Rescue and drop

Source to inspect: bmmind.c, bmtarget.c, bmmenu.c.
Capture: rescue a unit, move carrier, choose one legal drop tile.
Compare: Rescue links, unit visibility, positions and action flags. Stop at return from this action; exclude sibling actions.

### C14-transfer: Take and give rescued unit

Source to inspect: bmmind.c, bmtarget.c.
Capture: transfer a carried ally between adjacent carriers.
Compare: Both rescue links, target order, capacity rejection and action flags. Stop at return from this action; exclude sibling actions.

### C14-deathdrop: Carrier death

Source to inspect: bmbattle.c, bmunit.c, mapanim callers.
Capture: kill a carrier holding an ally; stop after the drop settles.
Compare: Dropped unit location/state, cleared links, occupancy map and fade. Stop at return from this action; exclude sibling actions.

### C14-visit: Visit

Source to inspect: eventinfo.c, eventscr.c.
Capture: visit one settlement and accept its event reward.
Compare: Tile/event flag, inventory or gold, dialogue close and action flags. Stop at return from this action; exclude sibling actions.

### C14-seize: Seize

Source to inspect: bmmenu.c, eventinfo.c.
Capture: seize one chapter objective with the eligible lord.
Compare: Command availability, completion flag and ending-event dispatch. Stop at return from this action; exclude sibling actions.

### C14-recruit: Talk and recruit

Source to inspect: eventinfo.c, bmmenu.c, bmunit.c.
Capture: one player talk recruits one unit.
Compare: Faction/unit bytes, dialogue, maps, talk flag and action state. Stop at return from this action; exclude sibling actions.

### C14-green: Green phase

Source to inspect: bmphase.c and observed cp_* functions.
Capture: one green unit turn from banner through next phase.
Compare: Faction banner, AI decision, move/action and phase switch. Stop at return from this action; exclude sibling actions.

### C14-heal: Healing staff

Source to inspect: bmusemind.c, bmbattle.c, mapanim staff effect.
Capture: heal one damaged ally; also cancel target selection.
Compare: Target, HP, uses, exp, animation and action state. Stop at return from this action; exclude sibling actions.

### C14-key: Door and chest key

Source to inspect: bmitemuse.c, bmtrick.c, eventinfo.c.
Capture: open one door and one chest using their keys; inventory each action separately.
Compare: Terrain, trap/event flags, key uses and reward state. Stop at return from this action; exclude sibling actions.

### C14-steal: Steal

Source to inspect: bmmind.c, bmtarget.c.
Capture: steal one eligible item; inspect an ineligible target before confirming.
Compare: Target filtering, both inventories, exp and action flags. Stop at return from this action; exclude sibling actions.

### C14-shop: Map shop

Source to inspect: bmshop.c.
Capture: buy one item, sell one item, cancel and exit.
Compare: Gold, stock/held inventory, selection and transaction dialogue. Stop at return from this action; exclude sibling actions.

### C14-reinforce: Turn reinforcements

Source to inspect: eventinfo.c, eventscr.c, muctrl.c.
Capture: advance through one reinforcement trigger and following phase.
Compare: Turn/event flags, spawned units, movement and phase lock. Stop at return from this action; exclude sibling actions.

### C14-wmintro: Chapter world-map introduction

Source to inspect: worldmap_main.c and observed worldmap_*.
Capture: play the first unverified chapter 2 intro through map entry.
Compare: Node/path state, camera, script and map handoff. Stop at return from this action; exclude sibling actions.

### C14-fog: Fog reveal

Source to inspect: bmmap.c, bmfx.c and observed map callers.
Capture: move one vision source in a fog chapter; stop after refresh.
Compare: Fog/visibility maps, enemy visibility and renderer buffers. Stop at return from this action; exclude sibling actions.

C14-scout1..4 reorder captures by actual first use; labels are feature ownership, not a
promise every feature occurs in chapters 1–4. For later-only features, record the first reachable chapter
and keep their work after the early-chapter critical path. C14-w's inventory must remove such later-only
prerequisites and assign them to the appropriate later milestone before its implementation dependencies
are frozen. In particular, fog already has chapter-6 reference coverage to inspect before recapturing.
C14-key owns two action windows but produces separate door/chest PORT rows. C14-wmintro covers chapter 2
first; the scout creates distinct chapter 3/4 CAPs when their paths/nodes need new behavior.

## M6-I preparations and world-map play

### PW-prep-menu: Prep main menu

Source to inspect: prepscreen.c, prep_atmenu.c, prep_menuproc.c.
Capture: enter preparations, move between main choices, return from one submenu.
Compare: Menu/proc state, BG/OAM and chosen command. Stop at return from this action; exclude sibling actions.

### PW-prep-deploy: Prep deployment

Source to inspect: prep_unitselect.c.
Capture: toggle one optional unit, reject a forced-unit toggle, change selection.
Compare: Deployment bits/count, selected unit and UI. Stop at return from this action; exclude sibling actions.

### PW-prep-items: Prep item exchange

Source to inspect: prep_itemscreen.c, prep_itemtrade.c.
Capture: open one unit inventory, trade one item, cancel back.
Compare: Inventories, selected slots and submenu lifecycle. Stop at return from this action; exclude sibling actions.

### PW-prep-supply: Prep convoy

Source to inspect: prep_itemsupply.c, prep_itemlist.c.
Capture: deposit one item then withdraw it, changing one category.
Compare: Unit/convoy contents, category/scroll and count. Stop at return from this action; exclude sibling actions.

### PW-prep-use: Prep item use

Source to inspect: prep_itemuse.c, prep_itemusemind.c.
Capture: use one eligible consumable and return to inventory.
Compare: Item uses, affected stats/HP and item-use display. Stop at return from this action; exclude sibling actions.

### PW-prep-map: Prep view map and reposition

Source to inspect: prep_unitswap.c, prep_sallycursor.c.
Capture: enter view map, swap two deployable positions, cancel back.
Compare: Coordinates, deploy slots, cursor and restored menu. Stop at return from this action; exclude sibling actions.

### PW-prep-save: Prep save

Source to inspect: savemenu.c, savedraw.c, prep caller.
Capture: save once from preparations and reload the slot.
Compare: SRAM, deployment/inventory persistence and return state. Stop at return from this action; exclude sibling actions.

### PW-wm-travel: Free world-map travel

Source to inspect: worldmap_main.c, worldmap_mapmu.c, worldmap_player_interface.c.
Capture: move to one connected node, open/cancel its menu, enter a chapter.
Compare: Node/path, MU position, camera, menu and chapter dispatch. Stop at return from this action; exclude sibling actions.

### PW-wm-shop: World-map shop

Source to inspect: worldmap_basemenu.c, bmshop.c, prep_wm_sell.c.
Capture: buy and sell one item from a world-map shop.
Compare: Gold, inventory/convoy, shop state and map return. Stop at return from this action; exclude sibling actions.

### PW-wm-spawn: World-map monster merge

Source to inspect: worldmap_timemons.c, worldmap_main.c, worldmap_automu.c.
Capture: advance a natural monster spawn/move/merge event and re-enter map.
Compare: Monster/node state, RNG, path and icons; includes BUG-wminit evidence. Stop at return from this action; exclude sibling actions.

### PW-wm-skirmish: Skirmish

Source to inspect: worldmap_main.c and chapter entry/exit callers.
Capture: enter one skirmish and return after victory.
Compare: Encounter units, rewards, cleared node and world-map restoration. Stop at return from this action; exclude sibling actions.

### PW-wm-dungeon: Tower entry and retreat

Source to inspect: worldmap_main.c, bmdifficulty.c, bmmenu.c (`MapMenu_IsRetreatCommandAvailable`, `MapMenu_IsRecordsCommandAvailable`, and `Retreat` effect).
Capture: enter the Tower, clear one floor, open map menu (Records/Retreat), retreat on the next.
Compare: Dungeon progress, map-menu Retreat/Records availability, rewards/save state and world-map return. Stop at return from this action; exclude sibling actions.

The prep inventory adds separate CAPs for sorting, stat boosters, promotion and list variants
only when needed; it does not turn PW-prep-use into all item effects. PW-wm-dungeon covers a Tower floor
and retreat, not every Tower/Ruins rule: its inventory schedules distinct Ruins and final-floor completion
captures before claiming dungeon completion. PW-w is a milestone gate; it must include these discovered
required rows, not merely the first example scenario.

## M6-J late-game systems and extras

### LG-promote: Promotion choice

Source to inspect: classchg-*.c, banim-ekrclasschg.c.
Capture: open one two-choice promotion, cancel once, then confirm one choice.
Compare: Class, stat/item changes, menu, animation and return state. Stop at return from this action; exclude sibling actions.

### LG-arena: Arena round

Source to inspect: bmarena.c, banim-ekrarena.c.
Capture: accept one wager, complete one fight, exit; inventory loss/yield gaps.
Compare: Gold, opponent generation/RNG, HP, result and return. Stop at return from this action; exclude sibling actions.

### LG-support: Support conversation

Source to inspect: uisupport.c, bmreliance.c, eventinfo.c.
Capture: activate one available support rank and finish its conversation.
Compare: Support rank/exp, action flag, conversation and battle bonus inputs. Stop at return from this action; exclude sibling actions.

### LG-route: Route selection

Source to inspect: gamecontrol.c, eventcall.c and observed events.
Capture: reach route choice; record one selection and reload for the other.
Compare: Route/chapter flags, party state and next chapter for both choices. Stop at return from this action; exclude sibling actions.

### LG-dance: Dance

Source to inspect: bmmind.c, bmtarget.c, mapanim effect.
Capture: refresh one spent ally and act with it again.
Compare: Action states, target filtering, exp and display. Stop at return from this action; exclude sibling actions.

### LG-summon: Summon

Source to inspect: bmmind.c and observed summon callers.
Capture: summon one phantom, then exercise original replacement restriction.
Compare: Unit creation/removal, ownership, summon state and animation. Stop at return from this action; exclude sibling actions.

### LG-ballista: Player ballista

Source to inspect: bmmenu.c, bmmind.c, bmbattle.c.
Capture: ride, fire one shot, then dismount.
Compare: Rider link, range, uses, battle outcome and commands. Stop at return from this action; exclude sibling actions.

### LG-status: Status staff

Source to inspect: bmusemind.c, bmbattle.c, mapanim effect.
Capture: one status staff hit and subsequent status-expiry turn.
Compare: Status/duration, hit RNG, uses, exp and UI; miss gets separate capture. Stop at return from this action; exclude sibling actions.

### LG-trap: Trap damage

Source to inspect: bmtrick.c, bmtrap.c, bmusailment.c.
Capture: trigger one fire trap and advance its countdown.
Compare: Trap timer, target list, HP and effect procs. Stop at return from this action; exclude sibling actions.

### LG-weather: Weather transition

Source to inspect: bmfx.c Wfx family.
Capture: one original rain start, steady interval and stop.
Compare: Weather proc, particle/RNG state, OAM and cleanup. Stop at return from this action; exclude sibling actions.

### LG-ending: Ending sequence

Source to inspect: ending_details.c, ending_credits.c.
Capture: one chapter-end to character ending and credits segment, then skip/finish.
Compare: Ending records, text timing, portraits, credits scroll and next action. Stop at return from this action; exclude sibling actions.

### LG-sound: Sound room

Source to inspect: soundroom.c.
Capture: select/play one unlocked song, stop, change selection and exit.
Compare: Unlock mask, cursor, playback state and menu graphics. Stop at return from this action; exclude sibling actions.

### LG-bonus: Bonus claim

Source to inspect: bonusclaim*.c.
Capture: claim one available retail reward, then inspect it as claimed.
Compare: Claim bit, inventory/convoy and menu feedback. Stop at return from this action; exclude sibling actions.

### LG-records: Dungeon and Extra Records

Source to inspect: bmdifficulty.c and observed records screen UI files.
Capture: open unlocked Dungeon/Extra Records screen, browse pages, exit.
Compare: Dungeon/Extra record tables, page/cursor state, BG/OAM and return. Stop at return from this action; exclude sibling actions.

### LG-postgame: Creature Campaign

Source to inspect: gamecontrol.c, worldmap_main.c and observed event callers.
Capture: load a cleared save, enter one postgame encounter, return.
Compare: Postgame flags, encounter setup, rewards and world-map state. Stop at return from this action; exclude sibling actions.

These are initial scenario-sized tasks, not a declaration that one trap, weather type, spell
or ending covers its family. Each INV records remaining retail variants as distinct CAPs: e.g. arena loss/
yield, other status effects/staves, trap types, snow/sandstorm and other Wfx modes, paired/solo endings,
other retail extras (including opinfo.c), Ruins completion, spell hit/miss/critical variants and other
actors' dragon effects. LG-spell-index/LG-dragon-index must create the full per-family capture list;
`cap1` is not a wildcard to code the rest. LG-w cannot close with unassigned gaps.

## Integration order and safe parallel work

1. Finish current M6-D claims and ready EP rows; EP-28 unblocks EP-17. MC-18i can scope the existing
   level-up capture independently. Do not modify another agent's claim or worktree.
2. Independent lane B starts IS-cap1 → IS-0/IS-2i, then the frozen stat/help scopes. Small screen
   captures can run independently, but their ports await the corresponding inventory.
3. Lane A captures PC-cap1/2 and audits PC-9i; save-menu, game-over and difficulty sub-lanes remain
   independent until PC-w. PC-easy-w is the M6-E completion gate.
4. BA/C14/PW/LG discovery may use original saves before Android reaches those screens. Their WIRE
   gates preserve milestone order. Freeze each gate's concrete PORT dependencies after inventory;
   never run an entire screen or system in a single coding brief.
5. Planning does not resume readability work, change instruction profiles, alter port counts, or
   remove device-test requirements. M1–M5 and completed M6-A/B rows are unaffected.
