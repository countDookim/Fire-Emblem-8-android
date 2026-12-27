# HANDOFF

_Updated 2026-12-27 19:43Z (Antigravity: **M6-G Neon review fixes applied (all 6 items), verified & ready for re-review on `master`, unpushed**). Read `CLAUDE.md` / `GEMINI.md` / `GPT.md` for session rules.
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
  - **Device status:** Owner confirmed `M6-A..C` (`PP-17`, `MC-w2`/`MC-18`, 0.1.852/856), `EP-11` & `D-23` (0.1.889/892), and `PP-enemy` + title Resume/Normal slots 1–3 (0.1.938). Pending owner device confirmation on next published APK: `M6-E` fixes (`D-25`, `D-26`, `D-27`, `PC-8c`, `PC-9`, `PC-w`, `PC-10y`, `PC-10`, `PC-easy-w`, `PC-11l`, `PC-11m`, `PC-11b2d`) and wired `M6-F` screens (`IS-1` Stat Screen, `IS-2` Help Boxes, `IS-3` Map `R`/`L`, `IS-4` Map Suspend, `IS-5` UnitList, `IS-6` Chapter Status, `IS-7` Options, `IS-8` Guide, `IS-9` Minimap).
  - **APP-icon2 (decided 2026-11-22):** Remove "Add to home screen" shortcut; keep Rule 3 intact (no bundled ROM data). Low-priority original vector launcher icon tracked as `APP-icon3`.
- **Modding (`M7`, [M7-modding.md](docs/plans/M7-modding.md)):** Extensive modding scope is accepted ([ADR 0016](docs/decisions/0016-faithful-vanilla-extensive-mods.md)); read-only design inventories `M7-25..32` are unblocked (`M7-24` is done). Staged `M7` implementation rows remain gated on open owner decisions:
  - `D2` (first release cut / staging across required content & executable groups)
  - `D4` (keep existing extractor VFS paths vs rename)
  - `D5` (event notification list, timing, mutation permissions, and replacement conflict ordering)
  - `D6` (debug menu tool set and Compose vs in-game UI; debug builds only)
  - `D8` (mod save storage: `SaveContainer` vs sidecar, missing-mod policy, migrations)
  - `D9` (mod packaging folder/ZIP/`override/` layers, hot-reload, and schema-validation timing)
  - `D10` (executable-mod runtime/VM/plugin format and public API lifecycle)

## Local repo & active milestone state

- **Unpushed commits on `master` (ahead of `origin/master` `b3cc2c68` — do NOT push without Neon review):**
  - Completed & verified **20 `M6-G` tasks** (`b3cc2c68..a7e17acd` + tracking refresh):
    - `BA-p9g` (`adc9ecf4`, 7/7 break-checks): `EkrChienChr.kt` (`EkrChienChrDifferentialTest`).
    - `BA-level-cap` & `BA-cap4` (`62cd4114`, ROM `bd51925` / `assets-bd51925`, 7 assets, 123 runs): `ram_trace_prologue_levelup_anim` (`11042f`) & `ram_trace_banim_left_exp_and_bg` (`2664f`, bonus crit procs).
    - `BA-level-inv` (`864deb95`): `BattleLevelUpAnimInventoryTest`.
    - `BA-level-p1..p5` (`a812e615`, `58018f05`, `5e6bb936`, `1cf49c0d`, `dc42a4d4`): `EkrLvupFan.kt` (6/6), `EkrLevelUpInit.kt` (8/8), `EkrLevelUpMain.kt` (8/8), `EfxLevelUpScroll.kt` (6/6), `EkrLevelUpFinish.kt` (8/8).
    - `BA-i4c` (`82aa063c`): `BattleLeftExpAndBgInventoryTest`.
    - `BA-p8c` (`c5fbee16`, 8/8): `EkrBanimBg.kt` (`EkrUniqueBattleBgDifferentialTest`).
    - `BA-w` (`943a6255`, `e65eb7a0`): `MeleeBattleAnimationDispatcher.kt` + `OptionsScreen.kt` (`PLAY_ANIMCONF_SOLO_ANIM=2` / `PLAY_ANIMCONF_ON_UNIQUE_BG=3` fix) + `MeleeBattleAnimationWireTest` (`0 B/frame`).
    - `BA-reel-inv` (`d93ac0ba`): `ClassReelInventoryTest` over existing `ram_trace_title_idle_reel`.
    - `BA-reel-p1..p6` (`8914d4ee`, `99c08296`, `b2e8a35f`, `5a627b5b`, `94541789`, `5cd4ac6f`): `EkrMainMini.kt` (8/8), `EkrTerrainFx.kt` (8/8), `ClassReel.kt` (8/8), `ClassNameIntro.kt` (7/7), `ClassIntroSprites.kt` (8/8), `ClassInfoDisplay.kt` (8/8).
    - `BA-reel-w` (`a7e17acd`): `ClassReelWire.kt` + `ClassReelWireTest` (`0 B/frame`).
  - Only **7 `M6-G` tasks remain**, all blocked on extra `.sav`/capture fixtures not present in `Fire-Emblem-8-rom/reference/fixtures/`: `BA-death-p1` (defeat-talk kill), `BA-cap2`→`BA-i2b`→`BA-p2d..f` (crit/FAR/skill/devil/triangle), `BA-p5d` (`gain[L] != 0`).
  - Full verification suite green: `:testing:test jvmTest`, untargeted `:testing:serialTest --rerun-tasks`, `dokkaGenerate -Pfe8.docs=true`, `check_no_game_text_in_source.py` (25,132 fragments), `standins.py`, `unverified.py`, `progress.py --write` (**26.4%**, `2046 / 7732` functions in scope, `battle_anim`: `166 / 1495`), `sync_agent_instructions.py --check`, `tools/tests` (58 OK).
- **Exact next step:** Hand off `origin/master..master` to **Neon Reviewer (`neon-review M6-G`)**, then add the 3 extra fixture captures when available to close the last 7 blocked `M6-G` rows.
- **Preserved WIP branches:**
  - `Fire-Emblem-8-rom` `wip/ep-29cap` (`1744784`): Superseded by `87a99d3` (`assets-87a99d3`) and `00b63ca` (`assets-00b63ca`) on `master`.
  - `Fire-Emblem-8-rom` `wip/ep-23cap-crit` (`b498862`): Superseded by `102f447` (`assets-102f447`) on `master`.
  - `wip/m6f-neon-fixes` (`a13bc58d`): Superseded by the verified Neon fix commit on `master`; kept intact until Reviewer/owner cleans it up.
  - `wip/is-5d` (`91fcb414`): Superseded by committed `IS-5d` (`16f5aa5f`) on `master`; kept intact until Reviewer/owner cleans it up.

## Recent milestone progress

- **2026-12-23 (`M6-F` Neon Reviewer fixes verified):** Applied all 6 Neon fix items (`MinimapAnim.onHBlank` scanline 159 guard + `boot.pack()` coverage, `GuideDraw` 4-byte `u32` stride on `gTextIds_GuideCategoriesChapter`, `MuralBackground` third BG3 tilemap loop + `Partially ported` KDoc, `GuideScreen.script` green text/fades/`yield()`, `OptionsScreen.fieldScript` fades/`yield()` + `E_CfExplReWrite` `sleep(1)` + `palERows`/`palFRows` + `OptionsWireTest` `assertNull`, `MANUAL_TEST.md` + `READABILITY.md` cleanup), fixed 2-tile-per-char `chrPosition * 64` assertions in `GuideDrawAndSpritesDifferentialTest` and `OptionsDisplayDifferentialTest`, updated `EnemyPhaseTimingInventoryTest` (`f1340` → `f1350` on `ProcScr_BmFadeIN`), passed break-checks for both `GuideDraw` and `MinimapAnim`, and passed the full end-of-milestone verification suite.
- **2026-12-23 (`M6-F` complete — `IS-5d` through `IS-w`):** Finished and wired `UnitListScreen` (`IS-5d`/`IS-5`), `OptionsScreen` (`IS-7i`/`IS-7a..d`/`IS-7`), `GuideScreen` (`IS-8i`/`IS-8a..d`/`IS-8`), and `MinimapScreen` (`IS-9i`/`IS-9a..e`/`IS-9`); closed `M6-F` with `IS-w` (`M6FInfoScreensCloseWireTest` 2/2 ok, `0 B/frame` steady alloc across all info screens, Rule 11 `docs/READABILITY.md` pass). Full verification suite green (`:testing:test`, `jvmTest`, untargeted `:testing:serialTest --rerun-tasks`, `dokkaGenerate -Pfe8.docs=true`, `check_no_game_text_in_source.py`, `standins.py`, `unverified.py`, `progress.py`, `sync_agent_instructions.py`, `tools/tests`).
- **2026-12-23 (`M6-F` captures `IS-options-cap`, `IS-guide-cap`, `IS-mini-cap`):** Published `Fire-Emblem-8-rom` `90a6f17` / `assets-90a6f17` (99 runs, 7 assets), synced `.assets/`, and registered `ram_trace_prologue_options` (`1865f`), `ram_trace_prologue_guide` (`1730f`), `ram_trace_prologue_minimap` (`1410f`), and `ram_trace_ch6_minimap` (`2045f`) in `M4aRuns.kt` (`3ec08fd4`).
- **2026-12-22 (`M6-F` ChapterStatus wired & UnitListScreen core):** Completed `IS-5e` (`MuralBackground`, `CanUnitSupportNow`, `PutUnitSprite`), `IS-6b..d`, `IS-6` WIRE (`ChapterStatusScreen` wired end-to-end through `Fe8Boot` with `0 B/frame` steady alloc), `IS-5f` (`MenuScrollBar`), `IS-5b` (`UnitListPages`, `UnitListSort`), `IS-5c` (`UnitListInput`, `UnitListPageSlide`), and fixed `tools/progress.py` nested-class attribution (`bcffb232`, `1,782 / 7,732` verified functions, `23%`).
- **2026-12-17..21 (`M6-F` Map Suspend & Unit/Status inventories):** Completed `IS-4i`, `IS-4a`, `IS-4b`, `IS-4` WIRE (Map menu `Suspend` + Resume round-trip wired in `Fe8Boot`), `IS-unit-cap`, `IS-5i`, `IS-5a`, `IS-status-cap`, `IS-6i`, `IS-6a`, and completed Rule 11 readability passes across all of `fe8.game.savemenu`.
- **2026-12-07..15 (`M6-F` Stat Screen & Help Boxes):** Completed `IS-cap1`, `IS-0`, `IS-2i`, `IS-3` (map `R`/`L` + `ADJUSTSFROMXI`), `IS-1a..k`, `IS-1` WIRE (full 3-page Stat Screen wired in `Fe8Boot`), `IS-help-cap`, `IS-help-inv`, `IS-2a..h`, `IS-2j`, `IS-2` WIRE (live `R` help boxes across Stat Screen, Weapon/Item Select, and Battle Forecast), and `IS-suspend-cap`.
- **2026-12-01..07 (`M6-E` completion):** Closed all `M6-E` rows including `D-25..D-27`, `PC-10y`, `PC-8c`, `PC-9`, `PC-w` (Normal Prologue → save → Ch1 + game-over wire gate), `PC-10t..x`, `PC-10` (Easy tutorial wire gate), `PC-easy-w` (Normal + Easy coexistence close gate), `PC-11l`/`PC-11m` (title slot nav, save-info `R` help, Copy/Erase), and `PC-11b2d` (`BoxDialogue` scroll VRAM, `YesNoChoice`, `StringInsertSpecialPrefixByCtrl`).
