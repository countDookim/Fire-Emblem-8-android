# HANDOFF

_Updated 2026-12-29 10:47Z (Antigravity: **`M6-I` Battle Preparations main menu slice Neon Review fixes applied** — rebased onto `origin/master` `a54d0393`, 4 unexecuted functions moved to `Transcribed`, `initPrepScreenMainMenu`/`atMenuCtrlLoop` aligned 1:1 with C decomp, `Partially ported` KDocs & 100-col wrapping fixed, `UnitSort`/`AtMenuSetUnitStateAndEndFlag` EWRAM assertions strengthened, **26/26 break-checks**; unpushed, ready for Neon re-review). Read `CLAUDE.md` / `GEMINI.md` / `GPT.md` for session rules.
Decisions: [PROJECT_BRIEF](docs/PROJECT_BRIEF.md). Plan: [ROADMAP](docs/plans/ROADMAP.md). Single canonical task file: [TASKS](docs/TASKS.md)._

## Workflow quick reference

1. **Builder chat (Helium Medium — skill: [`helium-milestone`](.agents/skills/helium-milestone/SKILL.md)):**
   - Point Helium Medium at a single milestone section in [docs/TASKS.md](docs/TASKS.md).
   - Complete tasks sequentially one by one in dependency order (no subagents, no worktrees, no claim locks).
   - Run the full verification suite at milestone completion (`:testing:test`, `jvmTest`, untargeted `:testing:serialTest --rerun-tasks`, `dokkaGenerate -Pfe8.docs=true`, `check_no_game_text_in_source.py`, `standins.py`, `unverified.py`, `progress.py`, `sync_agent_instructions.py`, `tools/tests`), complete a `docs/READABILITY.md` pass (Rule 11), update `docs/MANUAL_TEST.md`, `docs/TASKS.md`, and `HANDOFF.md`, and **commit locally on `master` (do NOT push)**.
   - **Stop trigger (`"wrap up"`):** Halts immediately, reverts any mid-flight break-check mutation, saves unverified mid-task code to local `wip/<task-id>`, records a resume checkpoint in `docs/TASKS.md` + `HANDOFF.md` on `master`, and stops without pushing.
2. **Reviewer chat (Neon Medium — skill: [`neon-review`](.agents/skills/neon-review/SKILL.md)):**
   - Audit `origin/master..master` against Rules 3, 4, 6, 8, 11, 12, `0 B/frame` steady allocations, Dokka, and generated tracking docs.
   - Return an exact `file:line` + rule fix list for Helium if issues are found; once clean and verified, **push `master` to `origin/master`** and check CI.
   - **Stop trigger (`"wrap up"`):** Halts immediately, reverts any temporary spot-check mutation, saves a structured review checkpoint to `.cache/neon-review-checkpoint.md`, and summarizes partial findings + remaining files.

## NEEDS USER / Open owner decisions

- **Gameplay (`M6`):** Nothing blocks development.
  - **Device status:** Owner confirmed `M6-A..C` (`PP-17`, `MC-w2`/`MC-18`, 0.1.852/856), `EP-11` & `D-23` (0.1.889/892), and `PP-enemy` + title Resume/Normal slots 1–3 (0.1.938). Pending owner device confirmation on latest CI APK: `M6-E` (`D-25..D-27`, `PC-8c`, `PC-9`, `PC-w`, `PC-10y`, `PC-10`, `PC-easy-w`, `PC-11l`, `PC-11m`, `PC-11b2d`), `M6-F` (`IS-1..IS-9` info screens), `M6-H` (`C14-w2` live unit commands, `FogMap`, `GreenPhase`), and `M6-G` (`BA-w2` multi-frame melee battle anim, `BA-reel-w2` Class Reel).
  - **APP-icon2 (decided 2026-11-22):** Remove "Add to home screen" shortcut; keep Rule 3 intact (no bundled ROM data). Low-priority original vector launcher icon tracked as `APP-icon3`.
- **Modding (`M7`, [M7-modding.md](docs/plans/M7-modding.md)):** Extensive modding scope is accepted ([ADR 0016](docs/decisions/0016-faithful-vanilla-extensive-mods.md)); read-only design inventories `M7-25..32` are unblocked (`M7-24` is done). Staged `M7` implementation rows remain gated on open owner decisions: `D2`, `D4`, `D5`, `D6`, `D8`, `D9`, `D10` (summarized in [docs/TASKS.md](docs/TASKS.md)).

## Repo & next-milestone state

- **Unpushed commits on `master` (ahead of `origin/master` `30c36994` — do NOT push without Neon review):**
  - **`M6-I` Battle Preparations main menu slice (`2026-12-29 10:33Z`):**
    1. `bb52a9eb` — `PW-fixtures`: `PrepAndWorldMapFixturesInventoryTest` (zero `@VerifiesPort`) verifying SHA-1 and slot headers for `chapter3.sav`, `chapter4.sav`, `chapter6.sav` (`SAVE_ID_GAME1`, `CHAPTER_L_6`, `PLAY_FLAG_PREPSCREEN`, 1210G -> `gProcScr_SALLYCURSOR` f1707), `chapter7.sav`, `chapter8.sav`, and `complete100.sav` (`SAVE_ID_GAME1`, `PLAY_FLAG_POSTGAME|PLAY_FLAG_COMPLETE|PLAY_FLAG_HARD`, 999999G -> `ProcScr_WorldMapMain` f1303); unblocked `PW-prep-*` and `PW-wm-*` `CAP` rows (noted `PW-prep-use-cap` needs a stat booster fixture or Secret Shop purchase on `complete100.sav`).
    2. `Fire-Emblem-8-rom` `1e36003` (`assets-1e36003`, 7 assets, 149 runs, `reference.tar.xz` 75.5 MB via `--sort=name` + `xz -9 -T0`) — `PW-prep-menu-cap`: `ram_trace_prep_main_menu` (`2173f`, `SALLYCURSOR` -> `AtMenu` -> `DOWN` x5 -> `PrepUnitSelect` -> `B` return -> `START` battle launch).
    3. `d4f7cf60` — `PW-prep-menu-cap` registration in `M4aRuns.kt` & `PW-prep-menu-inv`: `PrepMainMenuInventoryTest` (zero `@VerifiesPort`), froze `PW-prep-menu-p1..p4`.
    4. `PW-prep-menu-p1`: `PrepRoster.kt` (`MakePrepUnitList`, `GetUnitFromPrepList`, `RegisterPrepUnitList`, `PrepGetUnitAmount`, `PrepSetUnitAmount`, `IsCharacterForceDeployed`, `PrepAutoCapDeployUnits`; `CalcForceDeployedUnitCounts` marked `Transcribed`); `PrepRosterInitDifferentialTest` (7/7 break-checks).
    5. `PW-prep-menu-p2`: `PrepRoster.kt` (`PrepGetLatestCharId`, `PrepSetLatestCharId`, `IsUnitInCurrentRoster`; `PrepGetDeployedUnitAmt` marked `Transcribed`) + `UnitSort.kt` (`InitUnitStack`, `PushUnit`; `LoadPlayerUnitsFromUnitStack` transcribed); `PrepUnitSortDifferentialTest` (5/5 break-checks, byte-for-byte `gPrepUnitPool`/`gUnitArrayBlue` match).
    6. `PW-prep-menu-p3`: `PrepMenuProc.kt` (`StartPrepScreenMenu`, `PrepMenu_OnInit`, `PrepMenu_CtrlLoop`, `PrepMenu_OnEnd`, `SetPrepScreenMenuItem`, `SetPrepScreenMenuSelectedItem`, `SetPrepScreenMenuPosition`; `DrawPrepScreenMenuFrameAt` marked `Transcribed`); `PrepMenuProcDifferentialTest` (7/7 break-checks).
    7. `PW-prep-menu-p4`: `PrepAtMenu.kt` (`StartPrepAtMenu`, `PrepAtMenu_OnInit`, `AtMenu_Reinitialize`, `AtMenu_StartSubmenu`, `AtMenu_OnSubmenuEnd`, `AtMenuSetUnitStateAndEndFlag`, `InitPrepScreenMainMenu`; `AtMenu_CtrlLoop` marked `Transcribed`); `PrepAtMenuDifferentialTest` (7/7 break-checks, verified against `f02081`/`f02173`).
    8. Rebased onto `origin/master` (`a54d0393`); `docs/TASKS.md` summary updated (`M6-I`: `11/11/30/2/0 = 54`, `Total`: `48/51/125/16/1 = 241`). Next queued `M6-I` task: `PW-prep-deploy-cap`.
- **Branch state:** `master` is ahead of `origin/master` (`30c36994`).
- **Recommended next step:** Ready for **Neon Reviewer (`neon-review`)** review of `origin/master..master`, then continue `M6-I` at `PW-prep-deploy-cap`.
- **Other unblocked options:** remaining 6 `M6-G` variant rows (`BA-cap2`..`BA-p5d`), `M6-P` (12 independent rows), or `M6-D2` (45 non-Prologue AI/hazard/map-anim rows).
- **Superseded local WIP branches (safe for owner cleanup):** `wip/is-5d` (`91fcb414`), `wip/m6f-neon-fixes` (`a13bc58d`), and ROM-repo `wip/ep-29cap` / `wip/ep-23cap-crit`.

## Recent milestone progress

- **2026-12-29 (`M6-G` real visual wiring pushed — `BA-w2`, `BA-reel-w2`, `30c36994`):** Added `MeleeBattleAnimPlayer` (multi-frame `ProcScript` on `PROC_TREE_3`, real ROM battle BG/gauge/palettes, live `EkrGauge`/`EfxHpBar`/`EfxQuake`/`EfxFlashUnit`/`EfxDeath`/`EfxSound`, Player & Enemy Phase side/faction derivation, `CONFIG_MAPANIMS == 0` when animations on) and `ClassReelPlayer` (real ROM `opinfo.c` BG/TSA/palettes + `GameControl.hooks.startClassReel` `call2` polarity fix), both verified at `0 B/frame`.
- **2026-12-28 (`M6-H` live playable wiring pushed — `C14-w2`, `a83bb81e`):** Closed all 71 `M6-H` rows and wired all 15 ported unit commands (`Item`, `Trade`, `Rescue`, `Drop`, `Take`, `Give`, `Visit`, `Seize`, `Talk`, `Staff` + green staff range, `Door`, `Chest`, `Steal`, `Armory`, `Vendor`), live `PlayerPhase.applyUnitAction` dispatch, `FogMap` refresh on fog chapters, and `GreenPhase` phase rotation at `0 B/frame`.
- **2026-12-23 (`M6-F` complete — `IS-1..IS-9`, `IS-w`):** Wired `StatScreen`, `HelpBox`, `Map R/L`, `Suspend`, `UnitListScreen`, `ChapterStatus`, `Options`, `Guide`, and `Minimap` with `0 B/frame` steady alloc.
- **2026-12-01..07 (`M6-E` complete — `PC-w`, `PC-easy-w`):** Closed Normal & Easy Prologue end-to-end, post-chapter save into Chapter 1, game over, title Copy/Erase/help boxes, and `D-25..D-27`.
