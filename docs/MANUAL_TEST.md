# Manual testing

## Get the APK

Install `fe8-debug.apk` from the
[latest release](https://github.com/countDookim/Fire-Emblem-8-android/releases/tag/latest). It is rebuilt
from every master push that changes code; the release title names the commit and run number. Every build
needs your ROM, imported on first start.

| | Build | Date | Report |
|---|---|---|---|
| Latest APK | latest (`9265b1d+`) | 2026-12-30 | — |
| Last owner test | latest (`343302f+`) | 2026-12-30 | Confirmed fixed: Map menu `Unit` list (`BUG-dev5`), Ch1 `Visit` (`BUG-dev8`), Ch1 `Seize` (`BUG-dev9`), and Class Reel glitched graphics (`BUG-dev1b`). Partially fixed: Class Reel still lacks unit battle animations and unit descriptions (`BUG-dev1c`). Video provided for `Options` exit flash (`BUG-dev4b`) — root cause identified as stale OBJ VRAM (missing `forceSyncUnitSpriteSheet()` in `PlayerPhaseWiring.refreshBMapGraphics()`). New bugs: Ch1 post-seize world map scene stalls then skips to end (`BUG-dev10`); closing app and resuming from end of Ch1 loads just before Seize and immediately crashes (`BUG-dev11`). `BUG-dev2b` (battle anims map fallback) remains open. |
| Last full pass | 0.1.622 (`22cfc9d`) | 2026-11-12 | HANDOFF "Device status" |

Items are removed from this page once the owner confirms them; the history is in git and in
[HANDOFF](../HANDOFF.md) "Device status".

## 1. Test now

Install the next CI APK after fixes for `BUG-dev4b`, `BUG-dev11`, `BUG-dev10`, `BUG-dev2b`, and `BUG-dev1c` land, then retest:

- **Crash fixes (`BUG-dev12`, needs the next APK):**
  - In Player Phase, open the map menu and press `R`; a help box appears, and `B` closes it. Repeat on a unit's action menu. Before this fix both crashed the app.
  - Map menu `Unit`: move to the column headers and press `A` repeatedly on each column of every page; the list re-sorts both ways without crashing.
  - Play the Prologue opening in Easy mode, pressing `A` and `B` through the tutorial boxes.
  - If the app still crashes, note the difficulty, the battle animation option and, if possible, `adb logcat` output (`BUG-dev14`, issue #12).
- **IS-7 (`Options` exit — retest after `BUG-dev4b`):** Open `Options` during Player Phase and close with `B`, verifying map unit sprites render cleanly on the very first fade-in frame with no brief corrupted-sprite flash before the map resumes.
- **Ch1 post-seize world map & resume (`BUG-dev10`, `BUG-dev11`):**
  - Seize on Chapter 1 and watch the post-battle world map scene play cleanly without getting stuck or skipping to the end (`BUG-dev10`).
  - Close the app and resume from the end of Chapter 1, verifying it loads cleanly without crashing (`BUG-dev11`).
- **BA-w2 (Full-screen melee battle animation — retest after `BUG-dev2b`):** With Options set to battle animations `ON` / `ON_UNIQUE_BG`, initiate combat in Prologue / Ch1 and verify real full-screen melee battle animations play (not map-battle fallback) with no corruption or crash.
- **BA-reel-w2 (Title-screen idle Class Reel — retest after `BUG-dev1c`):** Leave the title screen idle past its timeout and verify the showcase renders unit/terrain mini battle animations and class descriptions in addition to the clean intro/UI.
- **Remaining `M6-H` checks (later chapters):**
  - `Door` / `Chest` key opening (when reachable in later chapters).
  - **Honest remaining `M6-H` gaps (not yet wired to interactive UI):** `UnitActionMenu` commands `Item`, `Trade`, `Staff`, `Rescue`, `Drop`, `Take`, `Give`, `Talk`, `Steal`, `Armory`, and `Vendor` currently use safe refusal beeps (`MENU_ACT_SND6B`) in `PlayerPhaseWiring` until their interactive submenu/target-selector UIs are wired (`ItemUse`, `Rescue`, `Talk`, `Steal` execution hooks exist underneath but are not reachable from the unit menu yet); `Arena`, `Ride`, `Exit`, `Play`, `Dance`, `Summon`, `Yobima`, `Support`, `Supply`, `SecretShop`, `Pick`, and `ITEM_ELIXIR` also remain unported.

## 2. Open bugs

### Confirmed open on device (`2026-12-30`)

- **`BUG-dev4b` (`IS-7` `Options` exit corrupted-sprite flash — fixed in `9265b1d9`, pending device retest):** Added `unitSprites.forceSyncUnitSpriteSheet()` in `PlayerPhaseWiring.refreshBMapGraphics()` and `wireStatScreenReturn()` (`src/bmio.c: InitMoreBMapGraphics` parity).
- **`BUG-dev11` (Ch1 end resume immediate crash — fixed in `99b8f107`, pending device retest):** Serialized `ActionData` and restored the active unit on suspend resume so resuming from the end of Ch1 no longer crashes immediately.
- **`BUG-dev10` (Ch1 post-seize world map scene stuck/skip — fixed in `c318bf27`, pending device retest):** Wired `WorldMapBaseEntry` (`src/worldmap_entry.c`) and `WorldMapPathEvents` (`Event90..Event9B`) into `WorldMapBoot` so Ch2's post-seize beginning scene reveals Ide and opens `WM_PATH_01` without stalling or prematurely skipping. Known limit: free-roam `WorldMap_Loop` movement/entry to Ch2 remains queued under `M6-I` (`PW-wm-build`).
- **`BUG-dev2b` (`BA-w2` full-screen battle anims — fixed, pending device retest):** Re-enabled `battleAnimationsOn` for `ON`/`ON_UNIQUE_BG`, fixed `EkrBanimBg.BATTLE_BG_DATA_TABLE_ADDR` (`0x0875A79C` → `0x0875A794`), added dedicated BG/DISPCNT save/restore & 10-row BG palette copy, decoded real ROM `banim_data` fighter sheets/OAM/palettes, and restored map graphics via `refreshBMapGraphics()` on exit. Known limits: standing/first-attack frame playback (full multi-frame AIS script streaming, spells, dragons, arena, and post-combat map death-fade remain unported).
- **`BUG-dev1c` (`BA-reel-w2` Class Reel showcase — fixed, pending device retest):** Wired `EkrUnitMainMini` (`banim_data` + `character_battle_animation_palette_table`, `chr=0x180`, `pal=2`), `EkrTerrainfx` close-distance OBJ platforms (`battle_terrain_table`, `chr=0x380/0x3C0`, `pal=10/11`), ROM `ClassReelEnt.script` parsing, and 2-line class description text (`StartTalkMsg(2, 15, descTextId)`) into `ClassReelPlayer` & `Fe8Boot`. Known limit: spell/magic FX sub-animations (`gClassReelSpellAnimFuncLut`) remain unported.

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
- **Device fixes confirmed (`2026-12-30`):** Map menu `Unit` list (`IS-5` / `BUG-dev5`), Chapter 1 `Visit` (`BUG-dev8`), Chapter 1 `Seize` (`BUG-dev9`), and Class Reel glitched graphics (`BUG-dev1b`).
