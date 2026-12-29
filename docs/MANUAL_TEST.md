# Manual testing

## Get the APK

Install `fe8-debug.apk` from the
[latest release](https://github.com/countDookim/Fire-Emblem-8-android/releases/tag/latest). It is rebuilt
from every master push that changes code; the release title names the commit and run number. Every build
needs your ROM, imported on first start.

| | Build | Date | Report |
|---|---|---|---|
| Latest APK | 0.1.939 (`ee71c24`) | 2026-11-30 | — |
| Last owner test | 0.1.938 (`88f71dc`) | 2026-11-30 | Issue #11: PP-enemy & Resume/Normal slots 2–3 OK; D-25/D-26/D-27 + Copy/Erase/Easy box gaps |
| Last full pass | 0.1.622 (`22cfc9d`) | 2026-11-12 | HANDOFF "Device status" |

Items are removed from this page once the owner confirms them; the history is in git and in
[HANDOFF](../HANDOFF.md) "Device status".

## 1. Test now

Install the next CI APK built after commit `f86b6953` (Wait until `Latest APK` above updates past `0.1.939`), then test these four fixes from issue `#11`:

- **D-25 (Restart Chapter confirm box):** From the title menu with a suspend save + completed slot, choose `Restart Chapter` and pick a save slot. Check that the full two-line `MSG_882` confirm help box renders completely without truncating either line.
- **D-26 (Save menu after difficulty select):** Choose `New Game`, pick a difficulty (`Normal`), and confirm (`A`). Check that the save-slot menu fades in visibly (BG tiles, sub-box text, chapter titles, and slot palettes all render instead of a black screen).
- **D-27 (Hard New Game startup):** Choose `New Game`, select the highest difficulty (`Hard`), pick a free save slot (or overwrite an existing slot with confirm), and advance into the Prologue. Check that the Prologue starts cleanly (selecting an occupied slot opens the confirm prompt defaulting to Cancel—use `Left, A` to overwrite or pick an empty slot).
- **PC-11l (Title menu wrap, `B` exit, slot-select D-pad/`B`, and `R` save-info help box):**
  - With empty SRAM, open the save menu (`Start`), verify `Up`/`Down` wraps on the two-item list, press `B` to fade back to the title screen, and press `Start` to reopen. Choose `New Game` -> `Easy`, verify `Down`/`Up` wraps across all three empty slots (`0 -> 1 -> 2 -> 0`, `0 -> 2`), and press `B` to slide back to the main list.
  - With occupied save slots and an empty slot (e.g. slots 1–2 occupied, slot 3 empty), verify `Up`/`Down` wraps on the main list, choose `Restart Chapter` and verify `Up`/`Down` skips the empty slot, press `R` on an occupied slot to open the save-info help box (`Base` / `LV` header) and close it with `B` or `R`, and press `B` to return to the main list. Choose `Copy Data`, pick a valid source slot with `A` (cursor jumps to the empty slot), press `R` on the empty slot (beeps without opening a help box), press `B` to cancel destination back to source, and `B` to return to the main list.
- **PC-11m (Title menu `MAIN_MENU_OPTION_COPY` & `MAIN_MENU_OPTION_ERASE` execution and persistence):**
  - With slot 1 occupied (and an active suspend save on slot 1), open `MAIN_MENU_OPTION_COPY`, pick slot 1 as source (`A`) and slot 2 as destination (`A`). Confirm slot 2 refreshes, `sus_slot` returns to slot 1, and after rebooting both slot 1 and slot 2 load cleanly via `MAIN_MENU_OPTION_RESTART`.
  - With all three slots occupied via `MAIN_MENU_OPTION_COPY` onto the last empty slot, confirm the menu slides back to the main list (`MAIN_MENU_OPTION_COPY` and `MAIN_MENU_OPTION_NEW_GAME` disappear).
  - Open `MAIN_MENU_OPTION_ERASE`, confirm `A` opens the confirm sub-box defaulting to cancel, verify `A` cancels, reopen and toggle `Left`/`Right`/`Left` + `A` to erase: first erase a slot without the active suspend save and verify the suspend bookmark stays; then erase the slot owning the active suspend save and verify the suspend bookmark spins off (`MAIN_MENU_OPTION_RESUME` disappears); finally erase the last valid slot and verify the menu slides back to the main list (`MAIN_MENU_OPTION_NEW_GAME` + `MAIN_MENU_OPTION_EXTRAS` only), persisting across reboot.
- **PC-9 (New Game difficulty, cancel, overwrite, and persistence):** From `New Game`, verify difficulty cursor wrapping (`Up`/`Down`), `B` cancel back to the title menu and re-entry, confirming with `A` or `Start` across Easy, Normal, and Hard, the suspend-overwrite prompt (`Cancel` keeps the prior save/suspend; `Left, A` overwrites and invalidates suspend), and that the new save persists across an app restart into `Restart Chapter` and Prologue.
- **PC-10y (Easy tutorial popups):** Choose `New Game`, pick `Easy`, advance past the Prologue opening to the first tutorial turn. Check that tutorial dialog boxes (`BoxDialogue`) render visibly with yellow box frames, palettes, and text instead of black popups (covered end-to-end by `PC-10` below).
- **PC-10 (Easy tutorial Prologue end-to-end):** Choose `New Game`, pick `Easy`, and play Prologue Turns 1–3 through the tutorial sequence: verify wrong-unit selection on Turn 1 (picking Seth snaps back to Eirika with the hint box), `R`/`Start`/`B` masking and off-tile snap during forced moves, Wait-only / Attack-only unit menus, the forecast tutorial box, scripted Turn 2–3 events (enemy spawns, Seth and O'Neill scripted clashes, Turn 3 flashing cursor), and Eirika's scripted crit kill on O'Neill. Save on slot 1 post-chapter, advance through Chapter 1's intro and opening event to Chapter 1 Turn 1, then restart and pick `Restart Chapter` on slot 1 to confirm Chapter 1 reloads cleanly (map animations stand in for battle animations per M6-G).
- **PC-w (Full Normal Prologue & game-over round-trip):** From the title menu (`Resume` or `New Game` on `Normal`), play Prologue through Turn 1–3, defeat the boss, save on slot 1 in the post-chapter menu, advance through the Chapter 1 intro and opening event to Chapter 1 Turn 1, then restart the app and choose `Restart Chapter` on slot 1 to confirm Chapter 1 reloads cleanly. Separately, trigger game-over in Prologue and verify both A-button dismiss and the ~25s idle timeout fade back to the title screen (`START` reopens the save menu).
- **PC-easy-w (M6-E close — Easy tutorial & Normal coexistence into Chapter 1):** With empty saves, choose `New Game` -> `Easy` on slot 1, play Prologue tutorial Turns 1–3 into post-chapter save on slot 1, advance through Chapter 1 intro/opening to Chapter 1 Turn 1 (verifying Eirika Lv 2 and the Chapter 1 tutorial prompt), restart the app and confirm `Restart Chapter` on slot 1 reloads Easy Chapter 1 cleanly. Then restart the app, pick `New Game` -> `Normal` (lands on slot 2, confirm suspend-overwrite with `Left, A` while slot 1 stays valid), play Normal Prologue Turns 1–3 into post-chapter save on slot 2 and Chapter 1 Turn 1 (verifying no Easy tutorial boxes/prompts and Eirika Lv 1), and confirm `Restart Chapter` reloads Normal Chapter 1 cleanly while slot 1 remains Easy Chapter 1.
- **IS-1 (Stat Screen through map `R`/`L` input):**
  - During Prologue Player Phase idle, press `L` to cycle cursor and camera across active player units (`Eirika <-> Seth`) with cancel SFX.
  - Press `R` on a player unit (`Eirika`, `Seth`) or enemy unit (`Soldier`, `Fighter`) to open the Stat Screen (portrait or class card, animated map sprite on platform, glowing halo, page name/number chrome, left panel, and Page 0 stats/bars).
  - Press `LEFT`/`RIGHT` to slide horizontally across Pages 0 (Personal Data), 1 (Items & Battle Stats), and 2 (Weapon Level & Supports).
  - Press `UP`/`DOWN` to slide vertically between same-faction units (`Eirika <-> Seth`), and verify the portrait, MU, left panel, and active page update cleanly.
  - Press `B` to close the Stat Screen back to the map, confirming the cursor/camera snaps to the last viewed unit (`ADJUSTFROMXI`) and the active page persists on reopen.
- **IS-2 (Live `R` help boxes in Stat Screen, weapon list, and battle forecast):**
  - **Stat Screen `R` help:** Open the Stat Screen (`R` on `Eirika` or `Seth`), press `R` on Page 0 to open the help box (`gHelpInfo_Ss0Pow`) with the pointing hand (`UiHand`), move across nodes with the D-pad (including character/class/stat/status nodes), press `B` (or `R`) to shrink-close the box and resume Stat Screen navigation, then switch to Page 1 (`RIGHT`), press `R` on slot 0 (`ITEM_SWORD_STEEL` weapon header + description), press `DOWN` through `ITEM_LANCE_SILVER` and `ITEM_VULNERARY` (plain non-weapon description), and press `B` to resume Stat Screen.
  - **Attack weapon list `R` help (`gWeaponSelectMenuDef`):** Open the unit action menu (`gUnitActionMenuDef`) on `Seth`, choose `Attack`, press `R` on slot 0 (`ITEM_SWORD_STEEL`), press `DOWN` to retarget to `ITEM_LANCE_SILVER` (confirming the menu cursor, `MenuItemPanel`, and portrait remain intact), press `B` to close the help box (confirming the cursor stays on slot 1), press `R` to reopen on slot 1, and press `B` twice to close help and return to `gUnitActionMenuDef`. Note: the `Item` unit-menu command (`gItemSelectMenuDef`) still awaits `M6-H` (only beeps).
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
- **BA-w (Melee battle animation preference dispatch):** Open `Options` during Player Phase idle, toggle battle animations (`PLAY_ANIMCONF_ON`, `PLAY_ANIMCONF_OFF`, `PLAY_ANIMCONF_SOLO_ANIM`, `PLAY_ANIMCONF_ON_UNIQUE_BG`), and initiate combat on Prologue Turn 1. Verify `PLAY_ANIMCONF_OFF` skips full-screen dispatch and uses map animations, while `ON` / `ON_UNIQUE_BG` dispatch through `MeleeBattleAnimationDispatcher` without hanging or regressing combat outcomes.
- **BA-reel-w (Title-screen idle Class Reel lifecycle):** Leave the title screen idle past its timeout and verify `GameControl` invokes the wired `ClassReelWire` hook cleanly without crashing, then press `A`/`B`/`START` to return to the title screen cleanly.
- **C14-w2 (`M6-H` live unit-command & phase wiring):**
  - During Prologue Player Phase idle, select a unit (`Eirika` / `Seth`) and verify the ported `M6-H` unit menu commands (`Item`, `Trade`, `Rescue`, `Drop`, `Take`, `Give`, `Visit`, `Seize`, `Talk`, `Staff`, `Door`, `Chest`, `Steal`, `Armory`, `Vendor`) are registered to real callbacks (no longer `registerMenuStandIns` refusal beeps).
  - Verify live action execution through `PlayerPhase.applyUnitAction`: injured Vulnerary use (`+10` HP, uses `-1`), Heal staff use (`target HP+`, uses `-1`), Rescue/Drop (sets/clears `US_RESCUING`/`US_RESCUED`/`US_HIDDEN` and links), Door/Chest key opening (`0x1E -> 0x0B`, `0x21 -> 0x20`, uses `-1`), Steal (transfers item from enemy to thief), Talk dispatch, `FogMap` vision refresh on fog chapters (`chapterVisionRange != 0`), and `GreenPhase` phase rotation (`BLUE -> RED -> GREEN -> BLUE`, turn `+1`).
  - **Honest remaining `M6-H` gaps (not yet ported/wired):** `ItemUse.actionStaffDoorChestUseItem` does not yet handle `ITEM_ELIXIR`; `UnitActionMenu` commands `Arena`, `Ride`, `Exit`, `Play`, `Dance`, `Summon`, `Yobima`, `Support`, `Supply`, `SecretShop`, and `Pick` remain on `registerMenuStandIns`; interactive submenu/target-cursor rendering popups for `UnitItemMenu`, `TradeMenu`, `ShopBuy`/`ShopSell` dialogue screens, and map-change table event triggers await their dedicated proc/UI ports.
- **IS-9 (Map `START` / `MinimapScreen`):**
  - During Player Phase idle, press `START` to open `MinimapScreen` (`ProcScr_Minimap`) with the rotating WIN0 HBlank open animation, BG0 unit dots, BG1 terrain tiles, and flashing viewport corners.
  - On larger chapters (Ch6), use directional keys to scroll `gBmSt.camera` in 8px steps (clamped to `cameraMax`); hold `L`/`R` for transparency blend; press `B` or `START` to trigger close animation, clearing HBlank and restoring map/cursor.

## 2. Open bugs (no fix yet)

_(none)_

## 3. Known gaps (not bugs)

Retest these only when a change to them is announced.

- **Combat:** full-screen melee battle animation preference dispatch is wired (`BA-w`), while visual battle-scene rendering polish continues in later work; no NO DAMAGE text (EP-24b), crit flash or screen shake (EP-23b), weapon-broke or item-drop popups (M6-H). Crit damage and misses themselves work.
  **D-24 (`MapAnimInfoBox` `TODO()` fixes, `4db61d20` / `0.1.892+`):** the 1-segment minimum HP bar (`curHp = 1`
  at `maxHp >= 45`) and `>= 100` HP overflow glyph fixes are verified in `MapAnimInfoBoxEdgeTest` (JVM) and
  not reachable on-device in vanilla Prologue or Chapter 1; reference-capture / device verification remains
  deferred to `EP-21cap`/`EP-21b` and `LG-dragon-*`.
- **Commands and screens:**
  - The `M6-H` unit commands (`Item`, `Trade`, `Rescue`, `Drop`, `Take`, `Give`, `Visit`, `Seize`, `Talk`, `Staff`, `Door`, `Chest`, `Steal`, `Armory`, `Vendor`), `FogMap`, and `GreenPhase` are now wired into `UnitActionMenu`, `PlayerPhaseWiring`, `PlayerPhase.applyUnitAction`, and `Fe8Boot` (`C14-w2`, pending device confirmation above). Unported commands (`Arena`, `Ride`, `Exit`, `Play`, `Dance`, `Summon`, `Yobima`, `Support`, `Supply`, `SecretShop`, `Pick`) and `ITEM_ELIXIR` action execution remain open.
  - Map `START` (minimap), `L` unit cycling, `R` stat screen (`IS-1`), `R` help boxes (`IS-2`), map-menu `Suspend` (`IS-4`), map-menu `Unit` (`IS-5`), map-menu `Status` (`IS-6`), map-menu `Options` (`IS-7`), and map-menu `Guide` (`IS-8`) are wired (pending device confirmation above).
- **Chapter 1 and saves:**
  - Selecting a unit and opening its menu crashes ("EvCheck05_LOCA is not ported yet", EP-35b).
  - Full-screen melee battle animation player (`BA-w2`, `MeleeBattleAnimPlayer`) is now wired multi-frame through `PlayerPhaseWiring` and `Fe8Boot.frame()` when `PLAY_ANIMCONF_ON` / `PLAY_ANIMCONF_ON_UNIQUE_BG` is active (loads battle BG/gauge VRAM, BG0 HP bar tiles, OBJ palettes/OAM, hit flash, screen quake, SFX, and BGM override/restore; returns cleanly to the map). Honest stand-ins: spells, dragons, arena, hensei, skill/triangle variants, and full ROM sheet-streamed fighter animation frames remain unported.
- **Map events and rules:** no staff range, traps, dialogue during the enemy phase, or records
  (M6-C, M6-E, M6-H; Easy Prologue tutorial events are wired for `PC-10` / `PC-easy-w`). The enemy and green phase banners are missing (D12-2).
- **Opening and title:**
  - Title-screen idle Class Reel (`BA-reel-w2`, `ClassReelPlayer`) is now wired multi-frame through `GameControl` (`call2` wait polarity fixed) with real ROM `gClassReelOrderedLut` / `ClassReelEnt` lookups, BG/VRAM/palette/OAM rendering, and clean `A`/`B`/`START` exit with fast BGM fade-out. Honest stand-in: Class Reel spell/magic FX sub-animations (`gClassReelSpellAnimFuncLut`) remain unported.
  - The chapter intro's closing sound-effect fade is missing.
  - World-map node icons are missing.
  - Difficulty selection opens on New Game: `D-26` (save-menu graphics reload), `D-27` (Hard startup into Prologue), `PC-9` (Easy/Normal/Hard persistence, `B` cancel, `Start` confirm, and suspend-overwrite prompt), `PC-10y` (Easy tutorial popup rendering), `PC-10` (Easy tutorial Prologue end-to-end), and `PC-easy-w` (Easy + Normal coexistence into Chapter 1) now have fixes/verification pending confirmation above; Hard enemy autoleveling (`PORT-hard1`) remains open.
  - Title menu main-list wrap, `B` exit, slot-select D-pad/`B`, `R` save-info help box (`PC-11l`), and `MAIN_MENU_OPTION_COPY` / `MAIN_MENU_OPTION_ERASE` execution (`PC-11m`) are now wired and pending confirmation above.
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
- **Game over (PC-8, 0.1.889):** Eirika's death fades to the game over screen and returns to the title/main menu on A (idle timeout PC-cap2c untested).
