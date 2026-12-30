# Manual testing

## Get the APK

Install `fe8-debug.apk` from the
[latest release](https://github.com/countDookim/Fire-Emblem-8-android/releases/tag/latest). It is rebuilt
from every master push that changes code; the release title names the commit and run number. Every build
needs your ROM, imported on first start.

| | Build | Date | Report |
|---|---|---|---|
| Latest APK | 0.1.1009 (`467a490`) | 2026-12-30 | — |
| Last owner test | 0.1.1006 (`b420cef`) | 2026-12-30 | Resumed `0.1.1004` save (save format unchanged). Confirmed fixed/OK: Guide detail lines 1–4 (`BUG-dev6`), Chapter Status (`IS-6`), Ch1 combat & Enemy Phase no longer crash, Ch1 reinforcements & ally death OK, unit menu portrait glitch gone (`BUG-dev3`), units selectable (`BUG-dev7`). Still broken / new bugs: Class Reel glitched graphics (`BUG-dev1b`), battle anims ON still falls back to map battle (`BUG-dev2b`), Options exit flash (`BUG-dev4b`), `Unit` list screen (`IS-5`) crashes after pressing `RIGHT` a few times (`LEFT` untested; `BUG-dev5`, clarified from `Status`), Ch1 `Visit` crashes after house BG loads (`BUG-dev8`), Ch1 `Seize` waits instead of finishing chapter (`BUG-dev9`). `Item`/`Trade`/`Rescue`/`Talk` beep cleanly (interactive submenu/target UIs still unported stand-ins). |
| Last full pass | 0.1.622 (`22cfc9d`) | 2026-11-12 | HANDOFF "Device status" |

Items are removed from this page once the owner confirms them; the history is in git and in
[HANDOFF](../HANDOFF.md) "Device status".

## 1. Test now

Install the next CI APK after fixes for `BUG-dev1b`, `BUG-dev2b`, `BUG-dev4b`, `BUG-dev5`, `BUG-dev8`, and `BUG-dev9` land, then retest those fixes and complete the remaining unverified `M6-F` / `M6-G` / `M6-H` checks:

- **IS-5 (Map menu `Unit` / `UnitListScreen` — retest `RIGHT`/`LEFT` crash after `BUG-dev5`):**
  - Open `Unit` from `gMapMenuDef` and press `LEFT` / `RIGHT` repeatedly across all pages (including wrapping) without crashing.
  - Press `UP` onto the column header to display the hand cursor, move to `Str`, and press `A` to sort ascending/descending (`Eirika <-> Seth`).
  - Move down to row 1 (`Seth`) and press `A` (or `R`) to open the Stat Screen, then press `B` to return to `UnitListScreen`, then `B` to exit back to the map cleanly.
  - **Known limits (`IS-5`):** scrolling lists (`sortedUnitCount > 6`), `UNITLIST_MODE_PREPMENU` / `UNITLIST_MODE_SOLOANIM`, and sort keys other than default/Str are unexercised in Prologue captures and await later chapters (`M6-I`).
- **BA-reel-w2 (Title-screen idle Class Reel — retest after `BUG-dev1b`):** Leave the title screen idle past its timeout and verify `ClassReelPlayer` renders clean, unglitched ROM intro (mode 1 filigree, name-BG, lens-flare sweep, affine class-name letters, weapon icons) and showcase (info BG, UI box, stat labels/numbers, gauge pips, class-name banner, `WIN0` wipe-in), then press `A`/`B`/`START` to exit cleanly back to the title screen. Known showcase stand-in: unit/terrain mini-anims (`EkrUnitMainMini`/`EkrTerrainfx`) and spell FX are not yet drawn inside the showcase box (no placeholder tile garbage).
- **BA-w2 (Full-screen melee battle animation — retest after `BUG-dev2b`):** With Options set to battle animations `ON` / `ON_UNIQUE_BG`, initiate combat in Prologue / Ch1 and verify real full-screen melee battle animations play (not map-battle fallback) with no corruption or crash.
- **IS-7 (`Options` exit — retest after `BUG-dev4b`):** Open `Options` during Player Phase and close with `B`, verifying there is no 1-frame flash of misplaced graphics before the map resumes.
- **C14-w2 (`M6-H` live unit commands — retest `Visit` & `Seize` after `BUG-dev8`/`BUG-dev9`):**
  - On Chapter 1, trigger `Visit` at a village/house tile and confirm the interior background, event scene, and map resume complete without crashing (`BUG-dev8`).
  - On Chapter 1, move Eirika onto the seize tile and choose `Seize`, verifying the chapter victory/end event triggers instead of waiting on the tile (`BUG-dev9`).
  - `Door` / `Chest` key opening (when reachable in later chapters).
  - **Honest remaining `M6-H` gaps (not yet wired to interactive UI):** `UnitActionMenu` commands `Item`, `Trade`, `Staff`, `Rescue`, `Drop`, `Take`, `Give`, `Talk`, `Steal`, `Armory`, and `Vendor` currently use safe refusal beeps (`MENU_ACT_SND6B`) in `PlayerPhaseWiring` until their interactive submenu/target-selector UIs are wired (`ItemUse`, `Rescue`, `Talk`, `Steal` execution hooks exist underneath but are not reachable from the unit menu yet); `Arena`, `Ride`, `Exit`, `Play`, `Dance`, `Summon`, `Yobima`, `Support`, `Supply`, `SecretShop`, `Pick`, and `ITEM_ELIXIR` also remain unported.

## 2. Open bugs

### Shipped in `0.1.1009` (`467a490`, ready for owner retest)

- **`BUG-dev5` (`IS-5` `UnitListScreen` `RIGHT`/`LEFT` crash):** Fixed in `9c528978` / `0.1.1009` — implemented `ItemIcon.clearIconGfx`, `UnitListPages` pages 4/WEXP/Support, WEXP icons, `affinity == -1` dash, `weapon == 0` text, `STATUS_NAME_TEXT_IDS` index `12`/`13`, `canUnitSupportNow` wiring, and Support byte-offset lookup.
- **`BUG-dev8` (`C14-w2` Ch1 `Visit` crash):** Fixed in `9c528978` / `0.1.1009` — wired `TalkScene.activeUnitPortrait` in `Fe8Boot` to `UnitLoader.getUnitPortraitId` for `[LoadActive]` (`0xFFFF`) portraits in house dialogues, and guarded `VisitAction.startAvailableTileEvent`.
- **`BUG-dev9` (`C14-w2` Ch1 `Seize` no-op):** Fixed in `9c528978` / `0.1.1009` — fixed `VisitAction.TILE_COMMAND_SEIZE` (`0x0F` → `0x11`), returned `actionVisitAndSeize() != 0` (`false`) for Visit/Seize, and wired `EventInfos.callEndEvent()` / `maybeCallEndEvent_()` so Ch1 `endingSceneEvents` starts after `Seize`.

### Fixed locally (pending Neon review & next CI APK)

- **`BUG-dev1b` (`BA-reel-w2` Class Reel glitched graphics):** Fixed locally (`343302f6`) — restored mode 1 `INTRO_BG_CONFIG`, `BgTilemap.applyTsa`/`applyByteTsa` (bottom-row-first), real `Copy2dChr` intro letter glyphs + affine scaling/fades, weapon icons, `FlareFX`/`BurstFX`, and showcase `InfoBg`/`UiBox`/stats/gauge pips/`gClassDisplayFontData` banner (removed placeholder sprite tiles & double sprite push).

### Confirmed open on `0.1.1006` (`b420cef`, `2026-12-30`, resumed `0.1.1004` save)
- **`BUG-dev4b` (`IS-7` `Options` exit flash persists):** Closing `Options` still shows a brief flash of different misplaced graphics each time before the map restores.
- **`BUG-dev2b` (`BA-w2` full-screen battle anims disabled via map fallback):** Ch1 no longer crashes (`BUG-dev2` crash/corruption fixed), but turning battle animations `ON` in Options still falls back to map battles because full-screen melee battle-anim rendering is intentionally gated off until sheet rendering & dedicated BG setup are completed.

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
- **Info screens & Minimap (0.1.1004–0.1.1006, `IS-1`, `IS-2`, `IS-4`, `IS-6`, `IS-7`, `IS-8`, `IS-9`):** Stat Screen (`L`/`R` cycling, 3 pages, unit switching, `B` snap-back), `R` help boxes (Stat Screen, weapon list, Battle Forecast), map menu `Suspend`/resume, `ChapterStatus` (`IS-6`, confirmed working since `0.1.1003`), `Options` (text speed & window color persistence; exit flash tracked in `BUG-dev4b`), `Guide` (`IS-8`, all 4 detail lines fixed on `0.1.1006`), and `Minimap` (`START`) all work as expected.
- **Chapter 1 fixes confirmed (`0.1.1006`, resumed `0.1.1004` save):** Scripted Ch1 combat & Enemy Phase no longer crash (`BUG-dev2` crash / `BUG-dev7`), units remain selectable (`BUG-dev7`), Franz dying doesn't crash, Ch1 reinforcements work, and unit menu `Item`/`Trade`/`Rescue` no longer corrupt portraits (`BUG-dev3`).
