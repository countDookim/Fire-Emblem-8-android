# Roadmap

Owner-approved 2026-11-11 after a review of the whole forward plan. It replaces the brief's single
milestone 6 ("remaining systems") with player-visible milestones, and the "≤ 20 min, by source file"
task rule with capture-first tasks. Open rows live in [TASKS](../TASKS.md); this file holds the
milestones, the task rules and why they changed.

## Why the plan changed

- Nothing was planned past the Prologue opening; only four rows were `todo`.
- Tasks were scoped by source file. wm4–wm7 each ported a whole file and then found the Prologue
  never runs large parts of it (camera opcodes 83/84/86–89, the scroll manager, GmPalFade, spline
  movers, automu Type0). That code is written but unverified and uncounted.
- Verified work was not reaching the phone: the monologue and wm3–wm7 are standalone, with one large
  integration waiting at the end.
- Captures were not planned, so tasks ended "blocked: no reference run reaches it".

## Owner decisions (2026-11-11)

- **Scope:** link-cable play (all `sio_*`, 434 functions) and the debug menus (`uidebug.c`,
  `bmdebug.c`, `bmcommanddbg.c`, `mapanim_debug.c`, 194 functions) are out of scope. The README shows
  them separately and leaves them out of the percentage (task PROG-1). A function with a retail
  caller stays in scope.
- **Priority:** two lanes in parallel. Lane A finishes and wires the opening (M6-A); Lane B is the
  player phase (M6-B).
- **Battle animations** come after the Prologue is playable (M6-G). Until then combat resolves
  instantly, listed as a stand-in in MANUAL_TEST.
- **Scoping:** capture-first (rules below).
- **2026-11-12:** lanes after M6-A: Lane A = M6-C → M6-D → M6-E, Lane B = M6-B then M6-F. The Easy-mode
  tutorial belongs to M6-E (rows PC-cap3, PC-10).

## Task rules

1. Five kinds of task:
   - **CAP**: a new capture in the ROM repo. Old runs stay byte-identical; pack, update the
     manifest, publish, refresh assets. Every CAP has a downstream INV or PORT consumer.
   - **INV**: an inventory test of one capture window (which procs and functions run, and when).
     No port claim.
   - **PORT**: one behaviour in one capture window, at most about 8 functions from one decomp file.
     The acceptance names the fields compared. Every tag is break-checked (CLAUDE.md rule 4).
   - **WIRE**: connect into `Fe8Boot`/`GameControl`, with a headless end-to-end test, an allocation
     test, a MANUAL_TEST entry and an APK announcement.
   - **APP**: Android launcher/shell UI work in `:app` (no ROM data, Rule 3).
2. Write only functions the window runs. An untaken branch inside a ported function is transcribed
   and marked `(not verified: …)`. A whole function or file that no capture runs is not written
   until a CAP row for it exists. Never combine CAP and PORT in a single row.
3. A sub-lane starts CAP → INV. The INV result fixes the function lists of the PORT rows after it;
   correct those rows when it lands.
4. Every milestone ends with a WIRE task and a device check.
5. TASKS.md holds open rows only, with a status of at most 15 words. Details go to
   `docs/plans/<lane>.md`. A finished row is deleted and its ID added to the Done line.
6. When a lane has fewer than 5 open rows, break the next milestone below into rows.

## Milestones

Each ends in something the owner can test on the phone. Function counts are decomp totals for the
main files, not all of them reachable.

| ID | Milestone | Exit on device | Main decomp files (functions) | Exit gate / status |
|---|---|---|---|---|
| M6-A | Opening wired (D-11) | New Game → monologue → world map → chapter title → castle; Start skips | ported already; `chapterintrofx.c` 41, `chapter_title.c` 11, `eventscr_gmap.c` handlers | Closed (owner-confirmed 0.1.852) |
| M6-B | Player phase | Select a unit, see range and arrow, move, Wait, End turn | `playerphase.c` 40, `bmidoten.c` 24, `bmpatharrowdisp.c` 18, `uimenu.c` 44, `player_interface.c` 55, part of `bmmenu.c` | Closed (`PP-17`, confirmed 0.1.852) |
| M6-C | Map combat, no animation | Attack: target, forecast, damage, exp/level, death, weapon uses | `uiselecttarget.c` 18, `bksel.c` 31, rest of `bmbattle.c` (84), part of `bmtarget.c` | Closed (`MC-w2`/`MC-18`, confirmed 0.1.852/856) |
| M6-D | Enemy phase and AI (Prologue) | Enemies move and attack; phases cycle; enemy banner (D12-2) | `bmphase.c` 6, `cp_phase/order/decide/perform` 48, used parts of `cp_script/utility/battle` | Prologue core closed (`EP-w`, `EP-11` confirmed 0.1.889/892); `D12-2` & scenario `EP12-*` open |
| M6-E | Prologue completable | Win → ending event → save → Chapter 1 map; game over works | `eventcall.c` 45, `savemenu.c` 66, `savedraw.c` 37, `difficultymenu.c` 21, `gameoverbgfx.c` 11 | All rows done (`PC-w`, `PC-easy-w`, `PC-11m`, `PC-11b2d`); pending owner device confirmation |
| M6-F | Info screens | R stat screen, help boxes, unit list, status, options, minimap, suspend | `statscreen.c` 93, `helpbox.c` 71, `unitlistscreen.c` 40, `uiconfig.c` 22, `minimap.c` 34 | Queued (`IS-w`) |
| M6-G | Battle animation core (melee) | Seth/Valter and melee fights animate (issue #5 item 2) | `banim-ekr*`/`efx*` core, about 400 of 1,495 | In progress (`BA-w`) |
| M6-H | Chapters 1–4 systems, as first needed | Items, trade, rescue, visit, talk, shops, fog, staves, reinforcements | `bmitemuse.c` 57, `bmtrade.c` 44, `bmusemind.c` 38, `bmshop.c` 81, `mapanim*` 358, spell efx per spell | Queued (`C14-w`) |
| M6-I | Prep screen and free-roam world map | Preparations; world-map travel, skirmishes, Tower/Ruins | `prep_*` 452, rest of `worldmap_*` (about 480) | Queued (`PW-w`) |
| M6-J | Late game and extras | Promotion, arena, supports, endings, sound room, records, remaining spell/dragon animations | `classchg*`, `bmarena.c`, `uisupport.c`, `ending_*`, `soundroom.c`, rest of battle_anim | Queued (`LG-w`) |
| M7 | Extensive modding | Loaded data/audio and executable AI/rule/camera/control mods; vanilla unchanged; author docs and debug tools | design M7-24..32, then staged implementation | Design active (`M7-23`) |

Planning updated 2026-11-15: [M6 task scopes](M6-task-scopes.md) splits the remaining broad M6-D/E/F
work into bounded inventories and candidate function groups, and M6-G..J into scenario captures/inventories.
Candidate PORT rows remain blocked until an inventory fixes the observed functions and exact windows;
later inventories still have to produce their implementation rows. M7 scope is accepted in ADR 0016; runtime/API/storage/packaging details remain open.
Historical call chains and capture results: [M6C-J-breakdown](M6C-J-breakdown.md). Lanes from 2026-11-12 (owner-approved):
Lane A carries the main line M6-C → M6-D → M6-E; Lane B finishes M6-B, then M6-F. The Easy-mode tutorial
(PC-cap3, PC-10) is part of M6-E, at its end; `PC-w` verifies Normal and `PC-easy-w` closes M6-E
with Easy included. Until then Easy plays without tutorials (stand-in). Earlier milestone numbering: M1–M5 and
"M6 part 1" are done (TASKS Done line; row details in
[TASKS-archive-2026-11-11](TASKS-archive-2026-11-11.md)).

Pace check, not a promise: about 42 verified functions a day over the first 18 days; about 6,970
remain in scope. The pace depends on captures.

## User-report issues

#4 closed 11-11; #5, #6, #7 closed 2026-11-24 after the owner confirmed D-13..D-22 on 0.1.852/0.1.856. #8 (0.1.868), #9 (app icon), #10 (0.1.892) and #11 (0.1.938) were deleted on GitHub (2026-11-30) after all items below were recorded.
What they reported and is still missing, and where it is tracked:

| Reported in | Missing | Task |
|---|---|---|
| #5 item 2, #6 | Battle animations (Seth vs Valter first) | M6-G, `BA-w` |
| #7 item 1 | Title-idle class showcase (the opening replays instead) | `BA-reel-inv` (after `BA-w`) |
| #5 item 5, #6, #7 item 6 | Item command and the other unit/map menu commands | M6-F (`IS-*`), M6-H (`C14-item-cap`/`-inv`, trade, ...) |
| #6, #8, #10 | The boss never moves or attacks | Resolved (`EP-11` & `D-23` confirmed on 0.1.889/0.1.892, 2026-11-25/26) |
| #6 | After the last enemy: no save menu, no Chapter 1 (save menu, intro and opening event confirmed on 0.1.868, #8) | Resolved (`PC-6` confirmed on 0.1.889, 2026-11-25) |
| #7 item 7, #8 | Eirika's death: no game over, enemies stop acting | Resolved (`PC-8` confirmed on 0.1.889, 2026-11-25; idle timeout `PC-cap2c` → `PC-8c` open) |
| #8, #11 | Power-on resumes the Chapter 1 suspend; no title menu to Continue from a slot | Partially confirmed (`PC-11`/`PC-11b2` Resume & Normal slots 1–3 OK on 0.1.938, #11; bugs `D-25..D-27` and extra arms `PC-11cap2a`/`b` → `PC-11l`/`m` open) |
| #8 | Chapter 1: opening a unit's menu crashes (`EvCheck05_LOCA`) | `EP-35cap` → `EP-35b` |
| #8, #11 | Selecting an enemy shows no range | Resolved (`PP-enemy` confirmed on 0.1.938, #11, 2026-11-30) |
| #9 | Launcher icon in main-menu style (original vector art only, Rule 3) | `APP-icon3` (low priority) |
| #11 | Restart Chapter confirm help box (`MSG_882`) truncates both lines | `D-25` |
| #11 | New Game → selecting difficulty turns the save menu black (input still works) | `D-26` |
| #11 | New Game on highest difficulty (Hard) cannot start | `D-27` (plus `PC-9cap`, `CAP-hard1` → `PORT-hard1`) |
| #11 | Copy Save cannot move slot cursor to target; Erase Save does nothing | Fixed locally (`PC-11l` & `PC-11m` verified; pending owner device confirmation) |
| #11 | Easy difficulty tutorial popups render completely black | `PC-10y` (plus `PC-10` wire) |

## Modding audit (M7-0, 2026-11-11)

[M7-modding](M7-modding.md) checks every "Modding groundwork" bullet of the brief against the code. Main
finding: the extracted JSON/Tiled/PNG/MIDI files exist, but no production code reads them; the game reads the
imported ROM by address (about 76 files in `game/`). Fourteen bullets are partial, the debug menu is missing, and
"all data in JSON, none hardcoded" was contradicted in that historical audit. **D1** selected ROM-backed
vanilla with per-table overrides (ADR 0015). **2026-11-15:** [ADR 0016](../decisions/0016-faithful-vanilla-extensive-mods.md)
adds extensive executable logic, AI/rule replacement, camera/viewports and new controls to the required scope,
including all content groups and audio. Vanilla defaults and original reference checks stay exact.
[M7-modding](M7-modding.md) records accepted direction and remaining choices; TASKS M7-24..32 are design
inventories. Runtime/API, storage and packaging proposals need review before dependent implementation.
M6 ports identify replaceable boundaries or small follow-ups while preserving capture-first verification.

## Launcher utilities

`APP-1` (**Delete save** button in the launcher, keeping the imported ROM) is resolved (`e39c730`, confirmed on `0.1.590`).
