# Manual testing

## Get the APK

Install `fe8-debug.apk` from the
[latest release](https://github.com/countDookim/Fire-Emblem-8-android/releases/tag/latest). It is rebuilt
from every master push that changes code; the release title names the commit and run number. Every build
needs your ROM, imported on first start.

| | Build | Date | Report |
|---|---|---|---|
| Latest APK | 0.1.1003 (`8a0cf8aa`) | 2026-12-30 | — |
| Last owner test | 0.1.1003 (`8a0cf8aa`) | 2026-12-30 | Title/save/difficulties & Prologue→Ch1 flow OK; bugs in Class Reel, melee battle anims + Ch1 crash, Item menu portrait, Options close flash |
| Last full pass | 0.1.622 (`22cfc9d`) | 2026-11-12 | HANDOFF "Device status" |

Items are removed from this page once the owner confirms them; the history is in git and in
[HANDOFF](../HANDOFF.md) "Device status".

## 1. Test now

Install the next CI APK after fixes for `BUG-dev1`–`BUG-dev4` land, then retest those fixes and complete the remaining unverified `M6-F` / `M6-G` / `M6-H` checks:

- **IS-1 (Stat Screen through map `R`/`L` input):**
  - During Prologue Player Phase idle, press `L` to cycle cursor and camera across active player units (`Eirika <-> Seth`) with cancel SFX.
  - Press `R` on a player unit (`Eirika`, `Seth`) or enemy unit (`Soldier`, `Fighter`) to open the Stat Screen (portrait or class card, animated map sprite on platform, glowing halo, page name/number chrome, left panel, and Page 0 stats/bars).
  - Press `LEFT`/`RIGHT` to slide horizontally across Pages 0 (Personal Data), 1 (Items & Battle Stats), and 2 (Weapon Level & Supports).
  - Press `UP`/`DOWN` to slide vertically between same-faction units (`Eirika <-> Seth`), and verify the portrait, MU, left panel, and active page update cleanly.
  - Press `B` to close the Stat Screen back to the map, confirming the cursor/camera snaps to the last viewed unit (`ADJUSTFROMXI`) and the active page persists on reopen.
- **IS-2 (Live `R` help boxes in Stat Screen, weapon list, and battle forecast):**
  - **Stat Screen `R` help:** Open the Stat Screen (`R` on `Eirika` or `Seth`), press `R` on Page 0 to open the help box (`gHelpInfo_Ss0Pow`) with the pointing hand (`UiHand`), move across nodes with the D-pad (including character/class/stat/status nodes), press `B` (or `R`) to shrink-close the box and resume Stat Screen navigation, then switch to Page 1 (`RIGHT`), press `R` on slot 0 (`ITEM_SWORD_STEEL` weapon header + description), press `DOWN` through `ITEM_LANCE_SILVER` and `ITEM_VULNERARY` (plain non-weapon description), and press `B` to resume Stat Screen.
  - **Attack weapon list `R` help (`gWeaponSelectMenuDef`):** Open the unit action menu (`gUnitActionMenuDef`) on `Seth`, choose `Attack`, press `R` on slot 0 (`ITEM_SWORD_STEEL`), press `DOWN` to retarget to `ITEM_LANCE_SILVER` (confirming the menu cursor, `MenuItemPanel`, and portrait remain intact), press `B` to close the help box (confirming the cursor stays on slot 1), press `R` to reopen on slot 1, and press `B` twice to close help and return to `gUnitActionMenuDef`.
  - **Battle Forecast `R` help (`gProcScr_BKSEL`):** From `Attack`, select a weapon to open the Battle Forecast on both the left side (`side = -1`, `sHbOrigin = (0, 0)`) and right side (`side = +1`, `sHbOrigin = (20, 0)`), press `R` to open `gHelpInfo_MbpHp`, use `UP`/`DOWN` to step through all six `gHelpInfo_Mbp*` nodes (including weapon-triangle / effectiveness nodes at top and bottom), verify the right-side box stays clamped inside the screen while the hand tracks the right panel, and press `B` (or `R`) to close the help box cleanly with `TargetSelection` and `gProcScr_BKSEL` intact.
- **IS-4 (Map menu `Suspend` & Resume round-trip):**
  - During Prologue Player Phase (non-tutorial Normal/Hard), press `A` on an empty tile to open the map menu, move to `Suspend`, and press `A` to open the yes/no prompt (`gProcScr_TalkChoice`).
  - Toggle `LEFT`/`RIGHT` and cancel with `B` (or `A` on No): verify the prompt closes cleanly and restores Player Phase idle on the map with the prior suspend state untouched.
  - Reopen `Suspend`, toggle `LEFT`/`RIGHT` to choice 1 (`Yes`) and confirm with `A`, dismiss `EvtTextShow2(0x8ff)` with `A`, and verify music/screen fade out to the title screen.
  - Press `START` to open the Save menu (`MAIN_MENU_OPTION_RESUME` / `Resume Chapter` selected by default), choose `Resume Chapter`, and verify Prologue Player Phase reloads cleanly with all units and cursor at their suspended positions (both directly and after restarting the app).
- **IS-5 (Map menu `Unit` / `UnitListScreen`):**
  - During Prologue Player Phase idle, press `A` on an empty tile to open `gMapMenuDef`, keep slot 0 highlighted, and press `A` to open `UnitListScreen` (`ProcScr_UnitListScreen_Field`, `ProcScr_bmview`, scrolling mural background, page banner, scrollbar, bobbing sort arrow, and spinning page-turn arrows).
  - Press `RIGHT`/`LEFT` to slide across Pages 1, 2, and 3; press `UP` onto the column header to display the hand cursor, move to `Str`, and press `A` to sort ascending/descending (`Eirika <-> Seth`).
  - Move down to row 1 (`Seth`) and press `A` (or `R`) to open the Stat Screen, then press `B` to return to `UnitListScreen` with Page 2 row 1 (`Seth`) restored.
  - Press `B` to exit back to the map, confirming `BG3`, tileset VRAM, palettes, cursor, and `DISPCNT` (`0x1F00`) are restored cleanly.
  - **Known limits (`IS-5`):** scrolling lists (`sortedUnitCount > 6`), `UNITLIST_MODE_PREPMENU` / `UNITLIST_MODE_SOLOANIM`, and sort keys other than default/Str are unexercised in Prologue captures and await later chapters (`M6-I`).
- **IS-6 (Map menu `Status` / Chapter Status screen):**
  - During Prologue Player Phase idle, press `A` on an empty tile to open the map menu (`gMapMenuDef`), press `DOWN` to highlight `Status`, and press `A` to open Chapter Status: verify the scrolling mural background, chapter banner and title graphic, 1-line objective text, ally/enemy counts, turn count, gold, ticking playtime (`PutTime` blinking colon), and blue leader (`Eirika` name, LV/HP, mini portrait, animated map sprite, glowing selector).
  - Press `RIGHT` to switch to the enemy boss (`O'Neill`), confirming the name, LV/HP, mini portrait, map sprite, and selector glow reset cleanly; press `LEFT` to switch back to `Eirika`.
  - Press `R` to open the help box (`sHelpInfo_ChapterStatus_AllyUnits`), traverse all 7 nodes with the D-pad (`AllyUnits`, `EnemyUnits`, `Goal`, `TurnCount`, `Funds`, `TimePlayed`, `Leader`), and press `B` (or `R`) to close the help box.
  - Press `B` to exit Chapter Status (`focusUnitOnExit = false`): confirm fade-out/fade-in completes cleanly with all map layers, tileset, unit palettes, side windows, and map cursor restored at the original tile.
  - Reopen `Status` from `gMapMenuDef`, press `RIGHT` (boss), and press `A` (`focusUnitOnExit = true`): confirm `ADJUSTSFROMXI` moves the cursor and camera to O'Neill's tile with all map layers restored cleanly.
  - **Known limits (`IS-6`):** two-line objective text (`SplitObjectiveTextOnNewline` `CHFE_L_NL`), fog-of-war enemy count dashes (`chapterVisionRange != 0`), skirmish objective text (`MSG_1C0`), completion count (`timesCompleted != 0`), hidden/rooftop unit dashes (`US_UNDER_A_ROOF | US_BIT9`), `hp >= 100` dashes, `A` on a null/hidden unit, `restoreStateOnExit = true`, and prep-screen entry (`StartChapterStatusScreen_FromPrep`) are unexercised in Prologue captures and await later chapters (`M6-H`/`M6-I`).
- **IS-7 (Map menu `OptionsScreen` / `ProcScr_Config_Field`):**
  - During Prologue Player Phase idle, press `A` on an empty tile to open `gMapMenuDef`, move to the `Options` slot, and press `A` to open `OptionsScreen` (scrolling mural, header sprite, frozen/active hands, 13-row scrollbar, and option icons/labels/values/help bar).
  - Use `LEFT`/`RIGHT` on `GAME_OPTION_TEXT_SPEED` (`1 -> 2 -> 1 -> 2 -> 3`) and verify immediate redraw and SFX.
  - Press `DOWN` through row 12 (`GAME_OPTION_WINDOW_COLOR`) verifying smooth 3-frame vertical scrolling (`bg1YOffset` `0 -> 112`), then toggle `LEFT`/`RIGHT` (`0 -> 1 -> 2`) and verify `PLTT[1]` window frames recolor live.
  - Press `B` to exit and reopen to verify `textSpeed` and `windowColor` persist across reopen and into `StatScreen`/`HelpBox`.
  - **Known limits (`IS-7`):** `MusicOptionChangeHandler` BGM toggle and `loadSoloAnimScreen` solo-animation branch are unexercised in Prologue captures.
- **IS-8 (Map menu `GuideScreen` / `ProcScr_E_Guide1`):**
  - Open `gMapMenuDef` and select the Guide slot (green when any unlocked `gGuideTable` entry has its `readFlag` clear, normal white once all unlocked entries are read).
  - Verify `SELECT` toggles between Topic and Chapter sort modes (updating flag `0xB3`).
  - Press `A` to enter the entry list, `A` to open detail view (marking `readFlag` set and locking the scrollbar), `A`/`RIGHT`/`LEFT`/`UP`/`DOWN` to scroll details, and `B` to back out through state `2 -> 1 -> 0` and restore the map cleanly.
- **IS-9 (Map `START` / `MinimapScreen`):**
  - During Player Phase idle, press `START` to open `MinimapScreen` (`ProcScr_Minimap`) with the rotating WIN0 HBlank open animation, BG0 unit dots, BG1 terrain tiles, and flashing viewport corners.
  - On larger chapters (Ch6), use directional keys to scroll `gBmSt.camera` in 8px steps (clamped to `cameraMax`); hold `L`/`R` for transparency blend; press `B` or `START` to trigger close animation, clearing HBlank and restoring map/cursor.
- **BA-w2 (Full-screen melee battle animation):** Open `Options` during Player Phase idle, toggle battle animations (`PLAY_ANIMCONF_ON`, `PLAY_ANIMCONF_ON_UNIQUE_BG`, `PLAY_ANIMCONF_OFF`), and initiate combat on Prologue / Chapter 1 (both Player Phase and Enemy Phase). Verify `OFF` uses map animations while `ON` / `ON_UNIQUE_BG` runs multi-frame `MeleeBattleAnimPlayer` with ROM battle BG, `EkrGauge` HP/stat panels, hit flash, screen quake, SFX/BGM override, and clean return to the map.
- **BA-reel-w2 (Title-screen idle Class Reel):** Leave the title screen idle past its timeout and verify `ClassReelPlayer` renders real ROM filigree, name-BG, lens-flare, and OAM sprites cleanly, then press `A`/`B`/`START` to exit with fast BGM fade-out back to the title screen.
- **C14-w2 (`M6-H` live unit-command & phase wiring):**
  - During Prologue Player Phase idle, select a unit (`Eirika` / `Seth`) and verify the ported `M6-H` unit menu commands (`Item`, `Trade`, `Rescue`, `Drop`, `Take`, `Give`, `Visit`, `Seize`, `Talk`, `Staff`, `Door`, `Chest`, `Steal`, `Armory`, `Vendor`) are registered to real callbacks (no longer `registerMenuStandIns` refusal beeps).
  - Verify live action execution through `PlayerPhase.applyUnitAction`: injured Vulnerary use (`+10` HP, uses `-1`), Heal staff use (`target HP+`, uses `-1`, plus green staff range preview on hover), Rescue/Drop (sets/clears `US_RESCUING`/`US_RESCUED`/`US_HIDDEN` and links), Door/Chest key opening (`0x1E -> 0x0B`, `0x21 -> 0x20`, uses `-1`), Steal (transfers item from enemy to thief), Talk dispatch, `FogMap` vision refresh on fog chapters (`chapterVisionRange != 0`), and `GreenPhase` phase rotation (`BLUE -> RED -> GREEN -> BLUE`, turn `+1`).
  - **Honest remaining `M6-H` gaps (not yet ported/wired):** `ItemUse.actionStaffDoorChestUseItem` does not yet handle `ITEM_ELIXIR`; `UnitActionMenu` commands `Arena`, `Ride`, `Exit`, `Play`, `Dance`, `Summon`, `Yobima`, `Support`, `Supply`, `SecretShop`, and `Pick` remain on `registerMenuStandIns`; interactive submenu/target-cursor rendering popups for `UnitItemMenu`, `TradeMenu`, `ShopBuy`/`ShopSell` dialogue screens, and map-change table event triggers await their dedicated proc/UI ports.

## 2. Open bugs (no fix yet)

Reported on device build `0.1.1003` (`2026-12-30`):

- **`BUG-dev1` (`BA-reel-w2` — Class Reel never triggers):** Leaving the title screen idle loops back to the opening cinematic instead of starting `ClassReelPlayer`. Root cause: `ProcEngine` `PROC_CALL_2` (`0x16`) advances `scrCur++` on the first call, whereas `Fe8Boot` `startClassReel` assumed per-frame polling (runs 1 frame, then jumps back to `LGAMECTRL_OP_ANIM`); also `ClassReel.GAME_ACTION_CLASS_REEL` (`6`) mismatches `GameControl.GAME_ACTION_CLASS_REEL` (`1`).
- **`BUG-dev2` (`BA-w2` — Melee battle anim screen corruption & Ch1 Seth vs Bandit crash):**
  - In both Easy and Normal modes across Prologue and Ch1, battles with animations enabled corrupt the screen instead of showing melee battle animations, then gameplay resumes cleanly after the battle ends (`MeleeBattleAnimPlayer.loadBattleGraphicsAndAnims` overwrites live map VRAM/BG3 without `setupBackgrounds` or scroll reset and renders placeholder sprites).
  - In Ch1, the first scripted Seth vs Bandit battle crashes the app (needs JVM repro; prime suspects: `EventScriptBattle` `check(weaponId == 0)` on scripted weapon override or `MeleeBattleAnimPlayer` runtime error).
  - *Note:* Prologue intro Valter vs Seth cutscene skips battle animation cleanly with no corruption because `EventScriptBattle.Host.startScriptBattleAnim` is still a no-op.
- **`BUG-dev3` (`C14-w2` — Unit `Item` menu spawns persistent glitched portrait):** Pressing `Item` on Eirika in Prologue displays only a large glitched portrait that remains stuck on screen even after closing (`PlayerPhaseWiring` wired `UnitItemMenu.itemCommandEffect` + `startFace` while leaving `startOrphanMenu` and `forceMenuItemPanel` unwired, so no submenu opens and `endFaceById(0)` is never called; audit `Trade`/`Staff` menu clicks for the same half-wired state).
- **`BUG-dev4` (`IS-7` — `OptionsScreen` close brief visual flash):** Entering and closing the Options menu in Prologue flashes stray visuals for a moment before returning to the map (`OptionsScreen.configHandleExit` ends child procs without clearing `WIN0`, alpha-blend, BG1 scroll, or tilemaps before `bMapDispResume` + `refreshBMapGraphics`).

## 3. Known gaps (not bugs)

Retest these only when a change to them is announced.

- **Combat:**
  - Full-screen melee battle animation (`BA-w2`) is wired above; honest unported stand-ins are battle spells, dragons, arena, hensei, skill/triangle variants, post-combat animations-on map death fades, and full ROM sheet-streamed fighter animation frames.
  - Map combat (`animations off`): no `NO DAMAGE` text (`EP-24b`), wall-break map anim (`EP-23c`), or weapon-broke / item-drop popups (`M6-H`). Crit damage, crit flash/shake (`EP-23b`), and misses work.
  - **D-24 (`MapAnimInfoBox` `TODO()` fixes, `4db61d20` / `0.1.892+`):** the 1-segment minimum HP bar (`curHp = 1` at `maxHp >= 45`) and `>= 100` HP overflow glyph fixes are verified in `MapAnimInfoBoxEdgeTest` (JVM) and not reachable on-device in vanilla Prologue or Chapter 1; reference-capture / device verification remains deferred to `LG-dragon-*`.
- **Commands and screens:**
  - Unported unit-menu commands (`Arena`, `Ride`, `Exit`, `Play`, `Dance`, `Summon`, `Yobima`, `Support`, `Supply`, `SecretShop`, `Pick`) and `ITEM_ELIXIR` action execution remain open.
  - Battle Preparations and Free-Roam WorldMap (`M6-I`) and late-game/extras screens (`M6-J`) remain unported.
- **Map events and rules:** no active obstacle traps (`EP-36`), dialogue during the enemy phase, or records (`M6-D2`, `M6-J`).
- **Opening and title:**
  - Class Reel spell/magic FX sub-animations (`gClassReelSpellAnimFuncLut`) remain unported.
  - The chapter intro's closing sound-effect fade and world-map node icons are missing.
  - Hard enemy autoleveling (`PORT-hard1`, `M6-P`) remains open.
- **Popups:** only the Rapier item popup is confirmed; the other branches are low priority (D09-3).

## 4. Confirmed earlier (report any regression)

- **App:** boot, ROM import, controls (touch and gamepad), GPU rendering, suspend and resume, Delete save.
- **Opening:**
  - The opening monologue and its Start skip; the world-map exposition and title card.
  - The castle scene with its audio (no stutter).
  - All cutscene skips fade to black.
  - Title idle does not hang.
- **Title menu (partial, PC-11b2, 0.1.938, issue #11):** Resume Chapter works; Normal New Game works on
  slots 1–3; Easy New Game starts (tutorial popups remain black, `PC-10y`).
- **Enemy range (PP-enemy, 0.1.938, issue #11):** selecting an enemy unit closes the info windows and
  highlights its movement and attack range squares.
- **Prologue turn 1 (0.1.852):**
  - Map windows, unit select and deselect, move range and path arrow, the unit menu, Wait.
  - Attack: weapon list, forecast, map battle with HP box, hits, misses and crits, kills, exp bar and
    the level-up panel.
  - End, the enemy phase (movement and attacks), the turn-2 banner, suspend and resume.
  - The step-by-step walkthrough is in git history (commit 948965e) if a regression needs it.
- **Prologue end to Chapter 1 (0.1.868 / PC-6 0.1.889):** the save menu after the ending, saving to slot 1, the
  Chapter 1 title card and opening event (green unit dies and fades out, Seth and Eirika stop in their
  correct positions), the first player phase.
- **Map:** the player phase banner, the hover cursor, the Rapier popup, exp and level-up sounds with no
  lingering beep.
- **Bug fixes (0.1.856):** after a kill the attacker stays on his tile (D-18); the HP box has its
  background when an enemy attacks (D-19); level-up numbers (D-21), the boss's name (D-22) and the menus after
  Eirika's death (D-20) have the normal colours.
- **App icon:** no home-screen shortcut, default launcher icon, Eirika's portrait in recents.
- **Game over (PC-8, 0.1.889 / 0.1.1003):** Eirika's death fades to the game-over screen and returns to the title/main menu on A (confirmed again on `0.1.1003`).
- **Title & save menus (0.1.1003, closes Issue #11 `D-25`..`D-27`, `PC-9`, `PC-11l`, `PC-11m`):** New Game across Easy, Normal, and Hard works; save-slot menu fades in cleanly; `R` save-info help box, `Copy`, `Erase`, and `Restart` confirm boxes all behave as expected.
- **Prologue to Ch1 gameplay flow (0.1.1003, `PC-10y` / `PC-10` / `PC-w` / `PC-easy-w`):** Easy tutorial popups render cleanly and Easy/Normal Prologue → Ch1 gameplay runs normally outside the battle-animation corruption/crash (`BUG-dev2`).
