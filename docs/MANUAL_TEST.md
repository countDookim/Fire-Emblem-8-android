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

Nothing new needs device testing on `0.1.939` (`ee71c24`) yet: it only adds the internal save-menu
zero-allocation cleanup (`PC-4`, optional quick post-chapter save-menu sanity check) and the Easy-tutorial
flashing cursor (`PC-10s`, wait until `PC-10y` fixes the black tutorial popups and `PC-10` finishes
Easy mode). Next device check will be announced once `D-25..D-27`, `PC-10y`, or `EP-35b` land.

## 2. Open bugs (no fix yet)

- **D-25 (found 11-30, 0.1.938, issue #11):** Restart Chapter → selecting a save slot opens the confirm
  help box (`MSG_882`) with both lines truncated after ~6–7 characters.
- **D-26 (found 11-30, 0.1.938, issue #11):** Title menu New Game → after selecting difficulty, the save
  menu renders completely black (inputs still work; `SaveMenu_ReloadScreenFormDifficulty` graphics reload
  is unwired).
- **D-27 (found 11-30, 0.1.938, issue #11):** Title menu New Game → selecting the highest difficulty
  (Hard) fails to start the game.

## 3. Known gaps (not bugs)

Retest these only when a change to them is announced.

- **Combat:** no battle animations (M6-G); no NO DAMAGE text (EP-24b), crit flash or screen shake (EP-23b),
  weapon-broke or item-drop popups (M6-G, M6-H). Crit damage and misses themselves work.
  **D-24 (`MapAnimInfoBox` `TODO()` fixes, `4db61d20` / `0.1.892+`):** the 1-segment minimum HP bar (`curHp = 1`
  at `maxHp >= 45`) and `>= 100` HP overflow glyph fixes are verified in `MapAnimInfoBoxEdgeTest` (JVM) and
  not reachable on-device in vanilla Prologue or Chapter 1; reference-capture / device verification remains
  deferred to `EP-21cap`/`EP-21b` and `LG-dragon-*`.
- **Commands and screens:**
  - The Item command only beeps (item menus: M6-F, M6-H).
  - The map menu's Unit, Status, Guide, Options and Suspend do nothing, and neither do R, L and Start on
    the map.
  - There is no help box, inventory or status screen (M6-E, M6-F, M6-H).
- **Chapter 1 and saves:**
  - Selecting a unit and opening its menu crashes ("EvCheck05_LOCA is not ported yet", EP-35b).
  - Battle animations in the Chapter 1 opening are skipped (M6-G).
- **Map events and rules:** no staff range, traps, after-move or tutorial events, dialogue during the
  enemy phase, or records (M6-C, M6-E, M6-H). The enemy and green phase banners are missing (D12-2).
- **Opening and title:**
  - Idling on the title replays the opening instead of the class showcase (BA-reel-inv, after M6-G).
  - The chapter intro's closing sound-effect fade is missing.
  - World-map node icons are missing.
  - Difficulty selection opens on New Game, though Easy tutorial popups render black (`PC-10y`,
    `Fe8Boot.boxDialogue` graphics/palette hooks unwired), Easy tutorial scripting (`PC-10`) is still open,
    and Hard mode cannot start yet (`D-27` / `PORT-hard1`).
  - Title menu Copy Save cannot move the slot cursor to a destination and Erase Save does nothing yet
    (unwired loop arms `PC-11l` / `PC-11m`).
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
