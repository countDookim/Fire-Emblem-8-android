# HANDOFF

_Updated 2026-12-28 06:55Z (Antigravity: **M6-H Neon Reviewer fix list resolved — 20/20 break-checks, `27.4%` / `2121 / 7732`, unpushed, ready for Neon re-review**). Read `CLAUDE.md` / `GEMINI.md` / `GPT.md` for session rules.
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

- **Unpushed commits on `master` (ahead of `origin/master` `fb995421` — do NOT push without Neon review):**
  - Completed & verified **44 `M6-H` tasks** (**+80 net verified functions after Neon fix-list demotions**, `26.3%` -> **`27.4%` / `2121 / 7732`**, `745` `UNVERIFIED` entries with `0` missing reasons):
    - `C14-ma` (`df64ab55`): `MapBattleCoverageInventoryTest` (zero `@VerifiesPort`).
    - `C14-scout1` & `C14-scout2` (`63503461`): `Chapter1ScoutInventoryTest` & `Chapter2ScoutInventoryTest` (zero `@VerifiesPort`).
    - `C14-item-cap`, `C14-trade-cap`, `C14-visit-cap`, `C14-item-inv`, `C14-trade-inv`, `C14-visit-inv` (`b552fe54`, ROM `2a7435e` / `assets-2a7435e`, 7 assets, 127 runs): `ram_trace_ch1_item_use`, `ram_trace_ch1_trade`, `ram_trace_ch1_visit`.
    - `C14-item-p1..p3` (`def4ccc1`, `59b7e985`, `e0524608`): `UnitItemMenu.kt` (8/8 + 8/8), `ItemUse.kt` (8/8).
    - `C14-visit-p1` (`01b6ef02`): `VisitAction.kt` (4/4).
    - `C14-trade-p1..p3` (`5599056a`, `4ca0ebd4`, `1e69297d`): `TradeMenu.kt` (8/8 + 8/8 + 8/8).
    - `C14-rescue-cap`, `C14-green-cap`, `C14-rescue-inv`, `C14-green-inv` (`ac86d674`, ROM `6e31702` / `assets-6e31702`, 7 assets, 129 runs): `ram_trace_ch1_rescue_drop`, `ram_trace_ch2_green_phase`.
    - `C14-rescue-p1..p2` (`3f85cc2b`): `RescueActions.kt` (16/16).
    - `C14-green-p1` (`2f04dc4d`): `GreenPhase.kt` (5/5).
    - `C14-fog-cap`, `C14-fog-inv`, `C14-fog-p1` (`666d1ef7`): `FogOfWarInventoryTest` + `FogMap.kt` (4/4; `UpdateMapViewWithFog`/`FastUpdateMapViewWithFog` transcribed).
    - `C14-seize-cap`, `C14-seize-inv`, `C14-seize-p1` (`7d245a9b`, ROM `14ce287` / `assets-14ce287`, 7 assets, 130 runs): `ram_trace_ch1_seize`, `SeizeInventoryTest`, `SeizeAction.kt` (3/3).
    - `C14-shop-cap`, `C14-shop-inv`, `C14-shop-p1` (`1f9f4642`, ROM `8fe1951` / `assets-8fe1951`, 7 assets, 131 runs): `ram_trace_ch2_map_shop`, `MapShopInventoryTest`, `MapShop.kt` (8/8).
    - `C14-transfer-cap/inv/p1/p2`, `C14-recruit-cap/inv/p1`, `C14-heal-cap/inv/p1`, `C14-reinforce-cap/inv` (`430e7c2e`, ROM `6478825` / `assets-6478825`, 7 assets, 135 runs): `ram_trace_ch1_take_give`, `ram_trace_ch2_recruit`, `ram_trace_ch2_heal_staff`, `ram_trace_ch2_reinforce`; `TakeGiveActions.kt` (8/8), `TalkRecruit.kt` (8/8), `HealStaff.kt` (4/4).
    - **Neon fix list (this commit):** Fixed all 8 cited items (`FogMap.kt` byte `0x31` nibbles + `ExecTorchItem` + demoted 3 torch fns; `GreenPhase.kt` `CountGreenUnits` / `AreUnitsAllied` KDoc / `SwitchPhases` / `BmMain_ChangePhase` / `BuildAiUnitList` + demoted `PhaseIntro_InitGraphics` + EWRAM/AI watch assertions; `RescueActions.kt` `CanUnitRescue` / `RescueEffect` / `DropEffect` / `DropSelection_OnSelect` / `GenericSelection_BackToUM` / `ActionRescue` / `ActionDrop` + demoted 2 unexercised fns; `UnitItemMenu.kt` `ItemSubMenu_DiscardItem` + demoted 3 discard fns; `TradeMenu.kt` `TradeMenu_LoadForcedInitialHover` / `TradeMenu_HelpBox_OnInit` + demoted 2 unexercised fns; `MapShop.kt` `ArmoryCommandEffect` / `Shop_OnExit` + demoted 2 sell fns + data-driven `calls.txt`/gold assertions; `VisitAction.kt` `isSkirmish()` guard; `ItemUse.kt` `IA_STAFF` KDoc). Re-verified **20/20 individual break-checks**.
  - Full end-of-milestone verification suite green: `:testing:test jvmTest`, untargeted `:testing:serialTest --rerun-tasks`, `dokkaGenerate -Pfe8.docs=true`, `check_no_game_text_in_source.py` (25,132 fragments), `standins.py --check` (231), `unverified.py --check` (745, `missing-reason: 0`), `progress.py --write` (**27.4%**, `2121 / 7732`), `sync_agent_instructions.py --check`, `tools/tests` (58 OK).
  - `docs/READABILITY.md` updated for the 12 new `M6-H` `fe8.game.bm` files; `docs/MANUAL_TEST.md` updated with the Chapters 1–2 checklist.
- **Remaining fixture/capture-blocked `M6-H` rows:** `C14-scout3`, `C14-scout4`, `C14-key-cap`, `C14-steal-cap` (need `chapter3.sav`/`chapter4.sav`), `C14-deathdrop-cap` (needs low-HP carrier death capture), `C14-fog-p2` (needs hidden-enemy bump capture), `C14-shop-p2..p6` (Sell-flow & GoldBox tilemap captures), `C14-heal-p2..p3` (range/aid/mend & staff map-anim captures), `C14-reinforce-p1` (awaits `Event2C_LoadUnits` port), `C14-wmintro-cap..p2` (awaits `C14-scout4`), and `C14-w` (closing gate).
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
