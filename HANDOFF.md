# HANDOFF

_Updated 2026-12-28 11:24Z (Antigravity: **M6-H Neon fix list complete — `WorldMapPath.kt` restored, `MuFogBump.setApTileBase` fixed & break-checked, progress restored to `27.6%` (`2140 / 7732`), full verification green, unpushed, ready for Neon review**). Read `CLAUDE.md` / `GEMINI.md` / `GPT.md` for session rules.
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

- **Unpushed commits on `master` (ahead of `origin/master` `246e9484` / CI `f2f3a7ff` — do NOT push without Neon review):**
  - Completed & verified **8 `M6-H` tasks** (**+19 verified functions**, `19/19` individual break-checks + `setApTileBase` break-check):
    - `Fire-Emblem-8-rom` `5b59a28` (`assets-5b59a28`, 7 assets, 138 runs, `reference.tar.xz` 93 MB): added retail `.sav` fixtures (`chapter3.sav`, `chapter4.sav`, `chapter7.sav`, `chapter8.sav`) and 4 new captures (`ram_trace_ch3_scout`, `ram_trace_ch4_scout`, `ram_trace_ch2_map_shop_sell`, `ram_trace_ch6_fog_vision_and_bump`).
    - `C14-scout3` (`Chapter3ScoutInventoryTest`, zero `@VerifiesPort`): Ch. 3 `ch=0x03`, `17x16`, key droppers + 8/8 WM intro tracecalls.
    - `C14-scout4` (`Chapter4ScoutInventoryTest`, zero `@VerifiesPort`): Ch. 4 `ch=0x04`, `15x15`, 7 blue / 15 red.
    - `C14-shop-p2` (`GoldBox.kt`, `GoldBoxDifferentialTest`, 5/5 break-checks): `StartUiGoldBox`, `InitGoldBoxText`, `ClearGoldBoxTextTm2Line`, `DisplayGoldBoxText`, `GoldBox_OnLoop`.
    - `C14-shop-p6` partial (`MapShop.kt`, `MapShopSellDifferentialTest`, 3/3 break-checks): `GetItemSellPrice`, `IsItemSellable`, `Shop_HandleSellConfirmPrompt` (gold `5000->5225`).
    - `C14-fog-p2` (`MuFogBump.kt`, `MuFogBumpDifferentialTest`, 6/6 break-checks + `setApTileBase` `0x1180` fix): `StartMuFogBump`, `MuFogBump_Init`, `MuFogBump_ScaleLoop`, `MuFogBump_EndLoop`, `MU_IsFogBumpFxActive`, `Mu_OnStateBump`.
    - `C14-wmintro-cap` / `C14-wmintro-inv` (`ChapterWmIntroInventoryTest`, zero `@VerifiesPort`): all 8/8 WM intro tracecalls captured in `ram_trace_ch3_scout`.
    - `C14-wmintro-p1` (`GmData.kt`, `WorldMapPath.kt`, `WorldMapRoute.kt`, `WorldMapIntroPathDifferentialTest`, 4/4 break-checks): `AddGmPath`, `AddAndDrawGmPath`, `MapRoute_BeginRouteTransition`, `MapRoute_StartTransition`.
    - `C14-wmintro-p2` partial (`WorldMapAutoMu.kt`, `ChapterWmIntroScrollAndMuDifferentialTest`, 1/1 break-check): `StartGmapAutoMu_Type0`.
  - Full end-of-milestone verification suite green: `:testing:test jvmTest`, untargeted `:testing:serialTest --rerun-tasks`, `dokkaGenerate -Pfe8.docs=true`, `check_no_game_text_in_source.py` (25,132 fragments), `standins.py --check` (231), `unverified.py --check` (741, `missing-reason: 0`), `progress.py --write` (**restored to `27.6%` / `2140 / 7732`**, `Implemented but not yet verified: 1`), `sync_agent_instructions.py --check`, `tools/tests` (58 OK).
  - Previously pushed to `origin/master` (`246e9484` + CI `f2f3a7ff`): 44 `M6-H` tasks & Neon fix list (`27.4%` / `2121 / 7732`).
- **Remaining open `M6-H` rows:** `C14-deathdrop-cap..p1` (Ch. 2 carrier death-drop capture timing), `C14-key-cap..p2`, `C14-steal-cap..p2`, `C14-shop-p3..p5` & remaining `C14-shop-p6` UI dialogue helpers, `C14-heal-p2..p3` (`ram_trace_ch2_heal_staff` ready), `C14-reinforce-p1` (awaits `Event2C_LoadUnits` port), `C14-wmintro-p2` remaining (`StartGmScroll`), and `C14-w` (closing gate).
- **Exact next step:** Ready for **Neon Reviewer (`neon-review`)** re-review of `origin/master..master` and push to `origin/master`.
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
