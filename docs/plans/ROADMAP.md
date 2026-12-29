# Roadmap

Owner-approved 2026-11-11 (workflow updated 2026-12-23). It replaces the brief's single milestone 6
("remaining systems") with player-visible milestones, and the "≤ 20 min, by source file" task rule
with capture-first tasks. **All active milestone scopes and tasks live in one canonical file:
[TASKS](../TASKS.md).** Completed task history is archived in
[TASKS-done-archive](TASKS-done-archive.md) (and pre-2026-11-11 rows in
[TASKS-archive-2026-11-11](TASKS-archive-2026-11-11.md)).

## Two-chat milestone workflow (2026-12-23)

1. **Builder chat — one chat per milestone (Helium Medium):**
   - Open a fresh chat for a single milestone and point Helium Medium at [TASKS](../TASKS.md).
   - Helium completes that milestone's tasks **one by one directly** in dependency order (`CAP` → `INV` → `PORT` → `WIRE`), with no subagent delegation, no parallel worktrees, and no task-claiming locks.
   - After finishing the milestone's tasks, Helium runs the full verification suite (`:testing:test`, `jvmTest`, untargeted `:testing:serialTest --rerun-tasks` for `0 B/frame`, `dokkaGenerate -Pfe8.docs=true`, `check_no_game_text_in_source.py`, `standins.py`, `unverified.py`, `progress.py`, `sync_agent_instructions.py`, `tools/tests`), updates `MANUAL_TEST.md`, `TASKS.md`, and `HANDOFF.md`, and **commits locally on `master` without pushing**.
2. **Reviewer chat (Neon Medium):**
   - Open a second chat with Neon Medium to audit `origin/master..master` against all quality and correctness rules (Rule 3 no game text, Rule 4 `@VerifiesPort` + break-checks + honest `Ported`/`Partially ported`/`Transcribed (not verified: ...)` KDocs, Rule 6 `gbafe.*`/`fe8.*` layering + `explicitApi()` + `0 B/frame` steady allocations, Rule 8 Kotlin style, Rule 11 readability/KDoc accuracy vs C decomp, Rule 12 `MANUAL_TEST.md` + owner test checklist, Dokka, and generated tracking docs).
   - If issues are found, Neon writes an actionable fix list (exact files, lines, and rule citations) to paste back into Helium's Builder chat.
   - Once clean and verified, **Neon pushes `master` to `origin/master`** and checks CI.

## Why capture-first scoping is used

- Scoping by whole C source file left large unexercised sections written as unverified transcriptions
  (e.g., world-map opcodes and movers never run in the Prologue).
- Every sub-feature now starts with a real mGBA capture (`CAP`) and window inventory (`INV`), so each
  `PORT` row (`<= ~8` functions) writes and verifies only functions that actually run, followed by a
  `WIRE` task that delivers device-testable behavior through `Fe8Boot`.

## Owner decisions

- **Scope (2026-11-11):** link-cable play (all `sio_*`, 434 functions) and debug menus (`uidebug.c`,
  `bmdebug.c`, `bmcommanddbg.c`, `mapanim_debug.c`, 194 functions) are out of scope. `README.md` shows
  them separately and excludes them from the percentage. Any function with a retail caller stays in scope.
- **Battle animations (2026-11-11):** come after Prologue playable milestones (`M6-G`). Full-screen melee battle animations (`BA-w`/`BA-w2`) and title-idle Class Reel (`BA-reel-w`/`BA-reel-w2`) are now wired; remaining unported variants (spells, dragons, skill/triangle) are tracked in `M6-G`/`M6-J` and `MANUAL_TEST.md`.
- **Modding (2026-11-11 & 2026-11-15):** ROM-backed vanilla with per-table VFS overrides (ADR 0015) plus
  extensive executable logic, AI/rule replacement, camera/viewports, and semantic controls (ADR 0016).
  Open owner decisions (`D2`, `D4`, `D5`, `D6`, `D8`, `D9`, `D10`) gate their dependent `M7` implementation
  stages, not `M6` or `M7` design inventories.
- **Workflow (2026-12-23):** One Builder chat per milestone (Helium Medium, direct sequential work from
  `docs/TASKS.md`, local commits on `master`, no push) paired with one Reviewer chat (Neon Medium, full
  rule/decomp review, pushes `master` to `origin/master`). Replaces scheduled 6-hour runs, multi-subagent
  delegation, and `HANDOFF.md` claim locks.

## Task rules

1. Five kinds of task in [TASKS](../TASKS.md):
   - **CAP**: a new capture in `Fire-Emblem-8-rom`. Old runs stay byte-identical; update `dist/reference.tar.xz`
     and `dist/MANIFEST.sha1`, publish `assets-<sha>` via `gh release create ... --latest` with all 7 assets
     (`publish-assets` workflow is `disabled_manually`), sync `.assets/`, and register runs in `M4aRuns.kt`.
     Every `CAP` has a downstream `INV` or `PORT` consumer.
   - **INV**: an inventory test of one capture window (which procs, functions, and branches run, and when).
     Freezes/adjusts downstream candidate `PORT` function lists before coding. No port claim.
   - **PORT**: one behaviour in one capture window, at most ~8 functions. Names exact state/VRAM/OAM/palette
     fields compared and test class. Every `@VerifiesPort` tag is break-checked (Rule 4).
   - **WIRE**: connect into `Fe8Boot`/`GameControl`, with a headless end-to-end test, a `0 B/frame` steady
     allocation test (`@Tag("serial")`), a `MANUAL_TEST.md` entry, and an APK status note.
   - **APP**: Android launcher/shell UI work in `:app` (zero ROM data, Rule 3).
2. Port only functions the capture window runs. An untaken branch inside a partially exercised function is
   marked `Partially ported from ...` (naming the unexercised arm); a transcribed helper needed only for
   compilation/plumbing is marked `Transcribed from ... (not verified: ...)`. Never combine `CAP` and `PORT`
   in one task.
3. Where a `PORT` row depends on an unrecorded `CAP` + `INV`, its function list in `docs/TASKS.md` is
   explicitly marked **candidate (verify/adjust in `<INV>` before coding)**.
4. Every gameplay milestone ends with a `WIRE` closing gate and an owner device check.
5. Move completed rows out of `docs/TASKS.md` into [TASKS-done-archive](TASKS-done-archive.md) at milestone
   closeout so `docs/TASKS.md` stays self-contained and fast to read.

## Milestones

Each gameplay milestone ends in something the owner can test on the phone. Function counts are decomp totals
for the main files, not all of them reachable in a single scenario.

| ID | Milestone | Exit on device | Main decomp files (functions) | Exit gate / status |
|---|---|---|---|---|
| M6-A | Opening wired (D-11) | New Game → monologue → world map → chapter title → castle; Start skips | `chapterintrofx.c` 41, `chapter_title.c` 11, `eventscr_gmap.c` handlers | Closed (owner-confirmed 0.1.852) |
| M6-B | Player phase | Select a unit, see range and arrow, move, Wait, End turn | `playerphase.c` 40, `bmidoten.c` 24, `bmpatharrowdisp.c` 18, `uimenu.c` 44, `player_interface.c` 55, part of `bmmenu.c` | Closed (`PP-17`, confirmed 0.1.852) |
| M6-C | Map combat, no animation | Attack: target, forecast, damage, exp/level, death, weapon uses | `uiselecttarget.c` 18, `bksel.c` 31, `bmbattle.c` 84, part of `bmtarget.c` | Closed (`MC-w2`/`MC-18`, confirmed 0.1.852/856) |
| M6-D | Enemy phase and AI (Prologue) | Enemies move and attack; phases cycle; boss AI | `bmphase.c` 6, `cp_phase/order/decide/perform` 48, Prologue `cp_script/utility/battle` | Prologue core closed (`EP-w`, `EP-11` confirmed 0.1.889/892); non-Prologue follow-ups split to `M6-D2` |
| M6-E | Prologue completable | Win → ending event → save → Chapter 1 map; game over; title & Easy tutorial | `eventcall.c` 45, `savemenu.c` 66, `savedraw.c` 37, `difficultymenu.c` 21, `gameoverbgfx.c` 11, `helpbox.c` BoxDialogue | Code & gates complete (`PC-w`, `PC-easy-w`, `PC-11m`, `PC-11b2d`); pending owner device confirmation |
| M6-F | Info screens | R stat screen, help boxes, unit list, status, options, guide, minimap, suspend | `statscreen.c` 93, `helpbox.c` 71, `unitlistscreen.c` 40, `uichapterstatus.c` 21, `uiconfig.c` 22, `bmguide.c` 29, `minimap.c` 34 | Done (`IS-w` wired & pushed; pending owner device check) |
| M6-D2 | Non-Prologue AI, phase & map-anim follow-ups | Ch1 unit menu (`EvCheck03/05`), enemy banner scanlines, phase ailments, supports, map-anim crit/wall/spell/0-dmg, full AI scenarios (`EP12-*`) | `eventinfo.c`, `phasechangefx.c`, `bmusailment.c`, `bmreliance.c`, `mapanim_*.c`, `cp_script/battle/utility/staff/perform/0803E2F4/extra` | In progress (29 done; 45 remaining rows need mid/late-game fixtures) |
| M6-G | Battle animation core (melee & class reel) | Seth/Valter and melee fights animate (issue #5 item 2); title-idle class reel (`opinfo.c`, issue #7 item 1) | `animedrv.c` 11, `banim-ekr*`/`efx*` melee core (~250), `opinfo.c` 49 | Wired & pushed (`BA-w`/`BA-w2`, `BA-reel-w`/`BA-reel-w2`); 6 variant rows remain |
| M6-H | Chapters 1–4 systems | Items, trade, rescue/give/take/drop, visit, seize, talk/recruit, green phase, heal staves, keys/doors/chests, steal, shops, reinforcements, Ch2–4 WM intro, fog | `bmitemuse.c` 57, `bmusemind.c` 38, `bmtrade.c` 44, `bmmind.c` 32, `bmtarget.c` 75, `bmmenu.c` 179, `bmshop.c` 81, `fogmap.c` 3 | Done (71/71 archived; `C14-w2` wired & pushed; pending owner device check) |
| M6-I | Prep screen and free-roam world map | Preparations (menu, deploy, items, supply, item use, map swap, save); world-map travel, shops, monster merge, skirmishes, Tower retreat | `prepscreen.c` + `prep_*` 430, `worldmap_*` (~350 remaining) | Ready (recommended next: starts at `PW-fixtures`) |
| M6-J | Late game and extras | Promotion, arena, support viewer/convos, route split, dance, summon, ballista, status staves, traps, weather, endings/credits, sound room, bonus claim, records, Creature Campaign, spells & dragons | `classchg*` 65, `banim-ekrclasschg.c` 30, `bmarena.c` + `uiarena.c` + `ekrarena.c` 66, `uisupport.c` 62, `ending_*` 74, `soundroom.c` 52, `bonusclaim*` 32, `bmdifficulty.c` 50, `banim-efxmagic*`/`ekrdragon*` | Queued (`LG-w`) |
| M7 | Extensive modding | Design inventories (`M7-25..32`), VFS/data/script/text/gfx/audio overrides, executable AI/rule/camera/control mods, versioned mod saves, debug menu, author docs | [M7-modding](M7-modding.md), [ADR 0016](../decisions/0016-faithful-vanilla-extensive-mods.md) | Design active (`M7-25..32` unblocked; implementation stages gated on `D2`/`D4..D6`/`D8..D10`) |

Historical call chains and completed inventory notes remain in [M6C-J-breakdown](M6C-J-breakdown.md) and
[M6B-player-phase](M6B-player-phase.md) as background reference only; [M6-task-scopes](M6-task-scopes.md) is
retired and merged into [TASKS](../TASKS.md).

## User-report issues

#4 closed 11-11; #5, #6, #7 closed 2026-11-24 after the owner confirmed D-13..D-22 on 0.1.852/0.1.856. #8 (0.1.868), #9 (app icon), #10 (0.1.892), and #11 (0.1.938) were deleted on GitHub (2026-11-30) after all items below were recorded:

| Reported in | Missing / reported behavior | Tracking milestone / task |
|---|---|---|
| #5 item 2, #6 | Battle animations (Seth vs Valter first) | Wired & pushed (`M6-G` `BA-w2`); pending owner device confirmation |
| #7 item 1 | Title-idle class showcase (replays opening as stand-in) | Wired & pushed (`M6-G` `BA-reel-w2`); pending owner device confirmation |
| #5 item 5, #6, #7 item 6 | Item command and remaining unit/map menu commands | Wired & pushed (`M6-F` `IS-w`, `M6-H` `C14-w2`); pending owner device confirmation |
| #6, #8, #10 | Boss never moves or attacks | Resolved (`EP-11` & `D-23` confirmed on 0.1.889/0.1.892) |
| #6 | Post-Prologue save menu and Chapter 1 transition | Resolved (`PC-6` confirmed on 0.1.889) |
| #7 item 7, #8 | Eirika death game-over screen | Resolved (`PC-8` confirmed on 0.1.889; timeout `PC-8c` verified locally, pending device check) |
| #8, #11 | Title menu Continue/New Game/Copy/Erase & `D-25..D-27` / `PC-10y` | Fixed & verified locally (`D-25..D-27`, `PC-10y`, `PC-10`, `PC-11l`, `PC-11m`, `PC-11b2d`); pending owner device confirmation |
| #8 | Chapter 1: opening a unit's menu crashes (`EvCheck05_LOCA`) | Fixed & archived (`M6-D2` `EP-35b`) |
| #8, #11 | Selecting an enemy shows no range | Resolved (`PP-enemy` confirmed on 0.1.938) |
| #9 | Launcher icon in main-menu style (original vector art only, Rule 3) | `M6-P` (`APP-icon3`, low priority) |

## Modding summary (M7)

[M7-modding](M7-modding.md) documents the ROM-read audit, **D1** (ROM-backed vanilla with per-table VFS overrides,
ADR 0015), and [ADR 0016](../decisions/0016-faithful-vanilla-extensive-mods.md) (replaceable executable logic for AI,
rules, camera/viewports, and semantic controls, plus all content groups and audio). `docs/TASKS.md` breaks `M7`
into read-only design inventories (`M7-S0`: `M7-25..32`) and staged implementation tasks (`M7-S1..S4` → `M7-23`), explicitly
flagging tasks blocked on open owner decisions (`D2`, `D4`, `D5`, `D6`, `D8`, `D9`, `D10`).
