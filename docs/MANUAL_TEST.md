# Manual testing

## Get the APK

Install `fe8-debug.apk` from the
[latest release](https://github.com/countDookim/Fire-Emblem-8-android/releases/tag/latest). It is rebuilt
from every master push that changes code; the release title names the commit and run number. Every build
needs your ROM, imported on first start.

| | Build | Date | Report |
|---|---|---|---|
| Latest APK | 0.1.1004 (`29723705`) | 2026-12-30 | — |
| Last owner test | 0.1.1004 (`29723705`) | 2026-12-30 | Stat Screen, `R` help boxes, Suspend, Options (text speed & window color), Minimap OK; new bugs: Status `LEFT`/`RIGHT` crash (`BUG-dev5`), Guide missing detail lines 2–4 (`BUG-dev6`), Ch1 units uninteractable + Enemy Phase crash (`BUG-dev7`) |
| Last full pass | 0.1.622 (`22cfc9d`) | 2026-11-12 | HANDOFF "Device status" |

Items are removed from this page once the owner confirms them; the history is in git and in
[HANDOFF](../HANDOFF.md) "Device status".

## 1. Test now

Install the next CI APK after fixes for `BUG-dev1`–`BUG-dev6` land, then retest those fixes and complete the remaining unverified `M6-F` / `M6-G` / `M6-H` checks:

- **IS-5 (Map menu `Unit` / `UnitListScreen`):**
  - During Prologue Player Phase idle, press `A` on an empty tile to open `gMapMenuDef`, keep slot 0 highlighted, and press `A` to open `UnitListScreen` (`ProcScr_UnitListScreen_Field`, `ProcScr_bmview`, scrolling mural background, page banner, scrollbar, bobbing sort arrow, and spinning page-turn arrows).
  - Press `RIGHT`/`LEFT` to slide across Pages 1, 2, and 3; press `UP` onto the column header to display the hand cursor, move to `Str`, and press `A` to sort ascending/descending (`Eirika <-> Seth`).
  - Move down to row 1 (`Seth`) and press `A` (or `R`) to open the Stat Screen, then press `B` to return to `UnitListScreen` with Page 2 row 1 (`Seth`) restored.
  - Press `B` to exit back to the map, confirming `BG3`, tileset VRAM, palettes, cursor, and `DISPCNT` (`0x1F00`) are restored cleanly.
  - **Known limits (`IS-5`):** scrolling lists (`sortedUnitCount > 6`), `UNITLIST_MODE_PREPMENU` / `UNITLIST_MODE_SOLOANIM`, and sort keys other than default/Str are unexercised in Prologue captures and await later chapters (`M6-I`).
- **IS-6 (Map menu `Status` / Chapter Status — retest `LEFT`/`RIGHT` after `BUG-dev5`):**
  - Open `Status` from `gMapMenuDef`, press `RIGHT` / `LEFT` to toggle between Eirika and the enemy boss (`O'Neill`) without crashing, verify `R` help box, and confirm `B` (stay on tile) vs `A` (focus boss tile) exit cleanly.
- **IS-8 (Map menu `GuideScreen` — retest detail lines 2–4 after `BUG-dev6`):**
  - Open `Guide` from `gMapMenuDef`, open any entry detail view, and verify all 4 visible lines (lines 1–4) render cleanly and scroll properly with `UP`/`DOWN`/`A`/`LEFT`/`RIGHT`.
- **BA-w2 (Full-screen melee battle animation):** Open `Options` during Player Phase idle, toggle battle animations (`PLAY_ANIMCONF_ON`, `PLAY_ANIMCONF_ON_UNIQUE_BG`, `PLAY_ANIMCONF_OFF`), and initiate combat on Prologue / Chapter 1 (both Player Phase and Enemy Phase). Verify `OFF` uses map animations while `ON` / `ON_UNIQUE_BG` runs multi-frame `MeleeBattleAnimPlayer` with ROM battle BG, `EkrGauge` HP/stat panels, hit flash, screen quake, SFX/BGM override, and clean return to the map.
- **BA-reel-w2 (Title-screen idle Class Reel):** Leave the title screen idle past its timeout and verify `ClassReelPlayer` renders real ROM filigree, name-BG, lens-flare, and OAM sprites cleanly, then press `A`/`B`/`START` to exit with fast BGM fade-out back to the title screen.
- **C14-w2 (`M6-H` live unit-command & phase wiring):**
  - During Prologue Player Phase idle, select a unit (`Eirika` / `Seth`) and verify the ported `M6-H` unit menu commands (`Item`, `Trade`, `Rescue`, `Drop`, `Take`, `Give`, `Visit`, `Seize`, `Talk`, `Staff`, `Door`, `Chest`, `Steal`, `Armory`, `Vendor`) are registered to real callbacks (no longer `registerMenuStandIns` refusal beeps).
  - Verify live action execution through `PlayerPhase.applyUnitAction`: injured Vulnerary use (`+10` HP, uses `-1`), Heal staff use (`target HP+`, uses `-1`, plus green staff range preview on hover), Rescue/Drop (sets/clears `US_RESCUING`/`US_RESCUED`/`US_HIDDEN` and links), Door/Chest key opening (`0x1E -> 0x0B`, `0x21 -> 0x20`, uses `-1`), Steal (transfers item from enemy to thief), Talk dispatch, `FogMap` vision refresh on fog chapters (`chapterVisionRange != 0`), and `GreenPhase` phase rotation (`BLUE -> RED -> GREEN -> BLUE`, turn `+1`).
  - **Honest remaining `M6-H` gaps (not yet ported/wired):** `ItemUse.actionStaffDoorChestUseItem` does not yet handle `ITEM_ELIXIR`; `UnitActionMenu` commands `Arena`, `Ride`, `Exit`, `Play`, `Dance`, `Summon`, `Yobima`, `Support`, `Supply`, `SecretShop`, and `Pick` remain on `registerMenuStandIns`; interactive submenu/target-cursor rendering popups for `UnitItemMenu`, `TradeMenu`, `ShopBuy`/`ShopSell` dialogue screens, and map-change table event triggers await their dedicated proc/UI ports.

## 2. Open bugs

### No fix yet (reported on `0.1.1004`, `2026-12-30`)

- **`BUG-dev5` (`IS-6` Chapter Status `LEFT`/`RIGHT` crash):** Pressing `LEFT` or `RIGHT` inside the map menu `Status` screen crashes the game on device (all other parts of `Status` display normally).
- **`BUG-dev6` (`IS-8` Guide entry detail lines 2–4 missing):** Opening any entry in `Guide` displays only line 1 while lines 2–4 are missing. Root cause: `GuideDetails.moveGuideDetailText` decodes `details` into `MsgStrings`'s shared `buffer`, then calls `messages.getStringFromIndex` for the entry title before the 4-line loop, overwriting `details` in place with the 1-line title.
- **`BUG-dev7` (Ch1 Turn 1 units uninteractable + Enemy Phase crash after info-screen/Suspend pass):** On Chapter 1 Turn 1 (`0.1.1004`), after testing Stat Screen, `R` help boxes, `Suspend`/Resume, `Status`, `Options` (battle animations set to `OFF`), `Guide`, and `Minimap`, pressing `A` on any player unit opened the empty-tile Map Menu instead of selecting the unit; choosing `End` caused the first enemy unit to move and then crashed the game.

### Fixed locally — pending push & device retest (reported on `0.1.1003`, `2026-12-30`)

- **`BUG-dev1` (`BA-reel-w2` — fixed, retest):** Leaving the title screen idle now launches `ClassReelPlayer` inside a blocking child host proc (`sProcScr_ClassReelHost`), runs multiple frames, and exits cleanly back to `OpAnim` on `A`/`B`/`START` press.
- **`BUG-dev2` (`BA-w2` — safe fallback, retest):** Live battles with animations enabled now fall back cleanly to map battle animations until full battle-anim sheet rendering and dedicated BG setup are ready (eliminating screen corruption and the full-screen battle-anim path crash). Confirm both Prologue and Ch1 Easy/Normal combat run cleanly with no corruption or crash.
- **`BUG-dev3` (`C14-w2` — fixed, retest):** Pressing `Item`, `Trade`, or `Staff` on the unit menu now plays the refusal beep (`MENU_ACT_SND6B`) cleanly without spawning an orphaned `gFaces[0]` portrait or closing the menu dead.
- **`BUG-dev4` (`IS-7` — fixed, retest):** Closing `OptionsScreen` now clears `WIN0`, blend, BG0–3 scroll offsets, and BG0–3 tilemaps before map resume so no stray visuals flash on exit.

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
- **Info screens & Minimap (0.1.1004, `IS-1`, `IS-2`, `IS-4`, `IS-7`, `IS-9`):** Stat Screen (`L`/`R` cycling, 3 pages, unit switching, `B` snap-back), `R` help boxes (Stat Screen, weapon list, Battle Forecast), map menu `Suspend`/resume, `Options` (text speed & window color persistence; close flash `BUG-dev4` still present on `0.1.1004`), and `Minimap` (`START`) all work as expected.
