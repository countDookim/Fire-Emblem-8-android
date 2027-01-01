# Fire Emblem 8 (Android) — Canonical Task Queue

Single source of truth for active work ([ADR 0017](decisions/0017-modern-architecture-incremental-migration.md)).
Workflow rules live in [GEMINI.md](../GEMINI.md) and the [`helium-milestone`](../.agents/skills/helium-milestone/SKILL.md) / [`neon-review`](../.agents/skills/neon-review/SKILL.md) skills.
Completed history: [TASKS-done-archive.md](plans/TASKS-done-archive.md). High-level plan: [ROADMAP.md](plans/ROADMAP.md).

**Auto-selection order (owner, 2027-01-01: migration first, [GEMINI.md](../GEMINI.md) rule 12):** While any `MIG` row is open, Builder picks only `MIG` work, top to bottom. `BUG` rows are paused, and no `M6-*` or `M7` row starts, except `M6-I` once the only `MIG-5` work left depends on `PW-w`. After `MIG`: `BUG` → `M6-I` → `M6-J` → `M6-P`/`M6-G` → `M7`.

## Milestone Summary

| Track | Scope | Gameplay Status | Architecture Status | Open Tasks |
|---|---|---|---|---:|
| `M0`–`M5` | Engine, GBA audio/render, extractors, VFS, saves | Complete | Reusable foundation | 0 |
| `M6-A`–`M6-E` | Boot, Prologue (Normal & Easy), Ch1 handoff, saves | Playable (confirmed on `0.1.1003` outside `BUG-dev2`) | Legacy (`MIG-1..5`) | 0 |
| `M6-F` | Info screens (`StatScreen`, `HelpBox`, `UnitListScreen`, `ChapterStatus`, `Options`, `Guide`, `Minimap`) | `IS-1/2/4/5/6/7/8/9` confirmed on device (`BUG-dev5` & `BUG-dev4b` fixed) | Legacy (`MIG-2/5`) | 0 |
| `M6-G` | Full-screen melee battle anims & title Class Reel | Class Reel graphics + showcase mini-anims/terrain/desc fixed (`BUG-dev1b`/`BUG-dev1c`, pending device retest); full-screen battle screen drawn (`BUG-dev13b`), adjacent fights animate (`BUG-dev13c1`) with hit, casting, status and skill pictures, the large HP figure and the effective-weapon flash (`BUG-dev13c2a`..`c2c`), entry, exit and the experience bar (`BUG-dev13c3`), ranged fights play with their pan, projectiles and shaking platforms (`BUG-dev13c4`), event fights play on it and the fights it cannot show use the map animation (`BUG-dev13c5`), level-ups play (`BUG-dev13c6a`) and the weapon-rank and broken-weapon popups show (`BUG-dev13c6b`), the terrain picture's fade, the ranged zoom and battle quotes open (`BUG-dev13c6c`..`c8`); 2 variant tasks left | Legacy (`MIG-5`) | 0 |
| `M6-H` | Chapters 1–4 mechanics (items, trade, rescue, visit, seize, shops, fog, green phase) | Ch1 reinforcements/death/Visit/Seize confirmed (`BUG-dev8`/`BUG-dev9` fixed); post-seize WM stuck/skip (`BUG-dev10`) & resume crash (`BUG-dev11`); `Item`/`Trade`/`Rescue`/`Talk` UIs still stand-in beeps | Legacy (`MIG-1..3`) | 0 |
| `BUG` | **Device Bugs (`0.1.1027`)** — paused until `MIG` is done (three reachable crashes fixed in `BUG-dev12`; the reported crash itself is not reproduced yet) | Crash (#12) and the rest of the battle screen (#13) open; scripted fights animate (`BUG-dev13a`), adjacent fighters attack on the battle screen (`BUG-dev13b`, `BUG-dev13c1`, `BUG-dev13c2a`, `BUG-dev13c2b`, `BUG-dev13c2c`, `BUG-dev13c3`, `BUG-dev13c4`, `BUG-dev13c5`, `BUG-dev13c6a`, `BUG-dev13c6b`) | Legacy wiring / rendering fixes | 7 |
| [`MOD`](#mod) | **Modern Core Foundation** (`fe8.data`, `fe8.domain`, `fe8.ui`, `GbaStateCodec`, `PrepItemTrade` pilot) | Infrastructure + pilot complete | **Modern (`fe8.{data,domain,ui}.*`)** | 0 |
| [`MIG`](#mig) | **Strangler-Fig Legacy Migration** (Combat, Map/Camera, AI, Events/Saves/WM, retire `Fe8Boot`/EWRAM) | Behavior preserved bit-exact | **Migrates legacy → Modern** | 4 |
| [`M6-I`](#m6-i) | Battle Preparations & Free-Roam WorldMap | Menu/Deploy/Items/Supply/Map-cap done; Use/Map/Save/WM open | **Modern (`BUILD` on `MOD`)** | 9 |
| [`M6-J`](#m6-j) | Late Game, Extras, Spells & Dragon Battle Anims | Queued | **Modern (`BUILD` on `MOD`)** | 12 |
| [`M6-P`](#m6-p) | Cross-chapter polish (Hard autolevel, collisions, gold/popups, rankings, launcher icon) | Queued | **Modern (`BUILD`/`APP`)** | 5 |
| [`M7`](#m7) | Mod Loader, Executable Logic Runtime, Debug Menu & Author Docs | Design + S1 ready (`D2/D4..D10` open) | **Modern (built on `MOD`/`MIG`)** | 9 |

**Open `M7` owner decisions (never invent answers):** `D2` (first mod release cut), `D4` (VFS paths), `D5` (event/conflict contract), `D6` (debug menu tools/UI), `D8` (mod save format), `D9` (mod packaging/hot-reload), `D10` (executable-mod runtime). Decided: `D1` (ROM vanilla base + VFS overrides), `D3` (vanilla vs mod test isolation), `D7` (vanilla 240×160; moddable camera/viewport).

---

<a id="mig"></a>
## MIG — Incremental Strangler-Fig Migration of Legacy Systems (Priority 0)

**Goal:** Replace the remaining legacy C-ported subsystems in `fe8.game.*` slice by slice with clean, moddable Kotlin in `fe8.{data,domain,ui}.*`, preserving bit-exact vanilla behavior and deleting obsolete legacy code at each step. Every slice must meet the migration rules in [GEMINI.md](../GEMINI.md) rule 12.

| # | ID | Kind | Deps | Legacy Replaced → Modern Target & Mod Boundaries | Verification & Acceptance | Status |
|---:|---|---|---|---|---|---|
| 1 | `MIG-2` | `MIGRATE` | `MOD-3`, `MIG-1` | **Map, Camera, Semantic Input & Info Screens** (`MIG-2a` camera policy, `MIG-2b` cursor movement and intents, `MIG-2c` button intents and selection rules, `MIG-2d` cursor sprite and unit hover and `MIG-2e` movement range screen with its return from the stat screen done, see archive; take the rest in `~300–600` line sub-slices `f`, `g`, ...): Replace legacy `PlayerPhase`, the `CamMove` proc shell, `BmMapRender`, and legacy info screens with `fe8.domain.map.*` + `fe8.ui.map.*` (`Viewport`, `PlayerIntent`'s confirm/cancel intents, `ActionRegistry`, `MapScreen`); keep vanilla 240×160 frames & GBA key replays exact. Still open around the range: the unit movement steps (`PlayerPhase_DisplayUnitMovement`, `WaitForUnitMovement`, `ApplyUnitMovement`, `UnitApplyWorkingMovementScript`), the range squares (`MoveLimitView`) and the path arrow. The movement steps must also finish a ballista rider's move (`UnitFinalizeMovement` throws today; not reachable while no chapter trap data is loaded, which has to come before or with it, here or in `MIG-3`) | All Prologue + Ch1–4 player-phase, camera, and info-screen tests pass; direct-touch `SelectTile` & custom `CameraPolicy` tests pass; `0 B/frame`; legacy `PlayerPhase` deleted | `todo` |
| 2 | `MIG-3` | `MIGRATE` | `MIG-2` | **Enemy AI & Phase Hazards (absorbs remaining `M6-D2`):** Replace legacy `CpPhase`/`CpDecide`/`CpScript`/`CpBattle`/`CpPerform` with `fe8.domain.ai.*` (`AiController`, `AiStrategy`, `AiDecisionValidator`, phase hazards/supports), covering remaining non-Prologue AI scenarios (heal, escape, berserk, ballista, thief/loot, steal, staff, magic seal) | Existing Prologue/Ch6 AI tests + new behavioral AI captures match mGBA decisions & RNG; custom `AiStrategy` mod test + illegal-decision rejection test pass; `0 B/frame`; legacy `Cp*` deleted | `blocked: waits on MIG-2` |
| 3 | `MIG-4` | `MIGRATE` | `MIG-2` | **Events, Saves, Audio Overrides & WorldMap Cutscenes:** Wire `fe8.domain.event.*` (`.fe8s` VFS overrides + `FlagRegistry`/`VarRegistry`), `SaveContainer` + `.sav` import + per-mod save sections (`D8`), VFS audio overrides behind `Fe8Sound`, and migrate cutscene WorldMap onto `fe8.ui.worldmap` | Prologue & Ch1–4 event/save/worldmap tests pass bit-exact; mod `.fe8s` script, `.sav` import, and audio override tests pass; `0 B/frame` | `blocked: waits on MIG-2` |
| 4 | `MIG-5` | `MIGRATE` | `MIG-3`, `MIG-4`; `PW-w` only for prep and world map | **Retire Legacy Core & `Fe8Boot` Monolith:** Take it in sub-slices, starting with the battle screen, title and boot; only the parts that replace legacy prep and world-map code wait on `PW-w`. Migrate remaining boot/title/battle-anim wrappers onto `fe8.{data,domain,ui}.*` (including replacing `BattleStandingScreen`, built in legacy `fe8.game.bm` with direct ROM reads under the `BUG-dev13b` row), delete `LegacyEwramBridge`, `UnitTable`, and remaining legacy `fe8.game.*` C-transliterations; shrink `Fe8Boot` to a thin composition root | **Zero** `0x08` ROM literals, `StructCodec`, or legacy `*Hooks` left in `game/src/commonMain` outside data loaders; full suite + `0 B/frame` + APK green | `blocked: waits on MIG-3, MIG-4` |

---

<a id="bugs"></a>
## Device Bugs (paused until `MIG` is done)

**Goal:** Fix device-reported regressions once the migration is done. Until then, log new reports here without fixing them. A bug is fixed earlier only if the current slice caused it, if it is in the code being migrated (fix it in the modern version), or if the owner asks for it. Fixed bugs are archived in [TASKS-done-archive.md](plans/TASKS-done-archive.md).

| # | ID | Kind | Deps | Scope & Confirmed Root Cause | Verification & Acceptance | Status |
|---:|---|---|---|---|---|---|
| 1 | `BUG-dev13c6c` | `MIGRATE` | — | **Unit-colour background fade.** `gBanimBG` is neither faded in nor out (`ekrBaStart_8055FE8`..`8056078`, `ekrBattleEnding_80560F0`..`80561C8`; `BattleTransition` takes the ordinary way and `EkrBanimBg` has the steps). `BattleStandingScreen.open()` does not hide the unused side for `EKR_DISTANCE_MONOCOMBAT` / `PROMOTION` (`ekrBaStart_InitBattleScreen`; not reachable today): port it before either distance can, without growing the class `MIG-5` replaces | State and frame tests against `ram_trace_banim_left_exp_and_bg` | `paused: after MIG` |
| 2 | `BUG-dev13c8` | `MIGRATE` | — | **Battle quotes on the battle screen.** With animations on, and in every event `FIGHT`, no battle quote shows and its flag is not set: only the map animation asks (`CallBattleQuoteEventsIfAny`). The game shows it over the open screen, the name boxes sliding away and back (`ShouldCallBattleQuote`, `ekrBattle` quote chain, `Spec: src/banim-ekrbattle.c, src/eventinfo.c`). `EkrBattleInit` and `EkrBattleQuote` are transcribed but not wired | State and frame tests against `ram_trace_prologue_battle_gfx` f14467..f14648 (Valter's quote; `ScriptedBattleAnimWireTest` skips those frames) | `paused: after MIG` |
| 3 | `BUG-dev13c7` | `MIGRATE` | — | **Ranged entry and exit.** A ranged fight's screen slides in and out without the unit zoom or the turning platforms: `BattleTransition` starts both only when adjacent, and `EkrBaseKaiten.start` throws for `FAR`/`FARFAR` (`NewEkrBaseKaiten` runs two procs there). `ram_trace_banim_far_attack` holds both ways | State or frame tests against `ram_trace_banim_far_attack` f1550..f1568 and f1833.. | `paused: after MIG` |
| 4 | `BUG-dev14` | `MIGRATE` | owner log | **Crash at the end of the Prologue and on reloading an older save** (issue #12, `0.1.1027`). Not reproduced headlessly: scripted Normal-mode boss kill, ending, world map, Chapter 1 and reload run cleanly on the JVM at about 25 MB heap. Needs `adb logcat` output, the difficulty chosen and the battle animation option | Reproducing test, then owner device check | `blocked: needs device log` |
| 5 | `BUG-dev15` | `MIGRATE` | — | `UnitItemMenu.G_ITEM_DISCARD_CONFIRM_MENU_DEF` holds the address of `gItemMenuDef`; `Discard` must open `gYesNoSelectionMenuDef`. Unreachable until the `Item` command is wired | Test that `Discard` opens the Yes/No menu | `paused: after MIG (low)` |
| 6 | `BUG-dev16` | `MIGRATE` | — | A `FIGHT` with an item override throws (`EventScriptBattle`: `item override is not ported`). The Ch4 opening passes item 63 in Artur's fight (`events/ch4-eventscript.h`; `Spec: src/eventscr3.c: StartEventBattle`). Read from source, not reproduced | Test that runs that `FIGHT` | `paused: after MIG` |
| 7 | `BUG-dev18` | `MIGRATE` | — | **Resuming does not apply the map's changes.** `BmMap.applyEnabledMapChanges` is still a stand-in (`ApplyEnabledMapChanges`, `Spec: src/bmtrick.c, src/bmmap.c`): on the resumed chapter 2 save of `ram_trace_banim_far_attack` the tile at (12, 3) keeps the village's terrain instead of ruins, so the defence and avoid bonuses, the map picture and the battle background are wrong. Visits and destroyed villages probably need the same call during play (not checked) | Resume that save and compare the terrain map and the forecast with the capture | `paused: after MIG` |

---

<a id="mod"></a>
## MOD — Modern Kotlin Foundation

**Goal:** Establish the clean, mod-ready `fe8.data.*`, `fe8.domain.*`, and `fe8.ui.*` core with zero GBA memory/PPU leakage, a test-only `GbaStateCodec` for behavioral mGBA verification, and one end-to-end migrated pilot screen (`PrepItemTradeScreen`). *(Complete — archived in [TASKS-done-archive.md](plans/TASKS-done-archive.md).)*

| # | ID | Kind | Deps | Scope & Target Packages | Verification & Acceptance | Status |
|---:|---|---|---|---|---|---|
| — | — | — | — | All `MOD-1`–`MOD-4` tasks complete | See [TASKS-done-archive.md](plans/TASKS-done-archive.md) | `done` |

---

<a id="m6-i"></a>
## M6-I — Battle Preparations & Free-Roam WorldMap

**Goal:** Complete Battle Preparations (`Supply`/`List`, `Use`, `PrepMapMenu_OnViewMap`/`Formation`, `Save`) and Free-Roam WorldMap (travel, HUD/radar, menus, shops/sell, monster spawns/skirmishes, Tower dungeon & retreat) directly on the modern `fe8.{data,domain,ui}.*` stack. *(Menu, Deploy, and Items/Trade captures are already done; `PrepItemTrade` is migrated in `MOD-4`.)*

| # | ID | Kind | Deps | Feature Scope & Behavioral Spec (`fireemblem8u`) | Target Modern Packages | Capture / Verification | Status |
|---:|---|---|---|---|---|---|---|
| 1 | `PW-prep-use-cap` | `CAP` | — | Capture Preparations `Use` (stat booster preview, confirm prompt, stat boost & inventory consume) | ROM repo + `M4aRuns.kt` | New run `ram_trace_prep_item_use` (needs stat booster fixture or Secret Shop buy) | `blocked: needs stat booster fixture` |
| 2 | `PW-prep-use` | `BUILD` | `MOD-4`, `PW-prep-use-cap` | Build `PrepItemUseScreen` & stat-booster application (`Spec: src/prep_itemuse.c, src/prep_itemusemind.c, src/bmusemind.c`) | `fe8.domain.item.*`, `fe8.ui.prep.*` | Behavioral test via `GbaStateCodec` against `ram_trace_prep_item_use` (usability, stat gain, item consume, break-checked) | `blocked: waits on MOD-4, PW-prep-use-cap` |
| 3 | `PW-prep-map` | `BUILD` | `MOD-4` | Build Preparations map view, formation highlights, and unit position swap (`Spec: src/prep_sallycursor.c, src/prep_unitswap.c, src/prep_sallycir.c`) | `fe8.domain.prep.*`, `fe8.ui.prep.*` | Behavioral test via `GbaStateCodec` against `ram_trace_prep_map_formation` (positions, lock check, swap, break-checked) | `todo` |
| 4 | `PW-prep-save-cap` | `CAP` | — | Capture Preparations `Save` (modify deploy/items, save to slot, return to prep, reload slot into prep) | ROM repo + `M4aRuns.kt` | New run `ram_trace_prep_save_reload` (published `assets-<sha>`, 7 assets) | `todo` |
| 5 | `PW-prep-save` | `BUILD` | `MOD-4`, `PW-prep-save-cap` | Build Preparations save/reload flow (`Spec: src/prepscreen.c, src/prep_sallycursor.c, src/bmsave-lib.c`) | `fe8.domain.save.*`, `fe8.ui.prep.*` | Behavioral test verifying deployment, inventory, convoy, and prep-flag persistence vs `ram_trace_prep_save_reload` | `blocked: waits on MOD-4, PW-prep-save-cap` |
| 6 | `PW-prep-w` | `WIRE` | `PW-prep-supply`, `PW-prep-map` | Wire completed modern Battle Preparations screens (`PrepItemTrade`, `PrepSupply`/`List`, `PrepMap`, plus remaining `PrepAtMenu`/`PrepUnitSelect`/`PrepItemScreen`) into `Fe8Boot` incrementally without waiting on `PW-prep-use`/`PW-prep-save` | `fe8.ui.prep.*`, `fe8.game.Fe8Boot`, `docs/MANUAL_TEST.md` | End-to-end headless replays through Turn 1 start; `0 B/frame` serial check; `MANUAL_TEST.md` checklist | `blocked: waits on PW-prep-map` |
| 7 | `PW-wm-caps` | `CAP` | — | Capture Free-Roam WorldMap scenarios: road travel + HUD/radar/menus (`ram_trace_wm_free_travel`), node shop/sell (`ram_trace_wm_shop_and_sell`), monster spawn/merge (`ram_trace_wm_monster_spawn_merge`), skirmish (`ram_trace_wm_skirmish`), and Tower floor clear + Retreat (`ram_trace_wm_tower_retreat`) | ROM repo + `M4aRuns.kt` | Published `assets-<sha>` (7 assets) covering all 5 free-roam world-map scenarios (may split into 1 capture per commit) | `todo` |
| 8 | `PW-wm-build` | `BUILD` | `MOD-4`, `PW-wm-caps` | Build Free-Roam WorldMap cleanly in `fe8.domain.worldmap.*` & `fe8.ui.worldmap.*`: road pathfinding/travel, HUD/radar, menus, node shops/sell, monster spawns/merges (`BUG-wminit`), skirmish generation (exact RNG), and Tower dungeon state/Retreat (`Spec: src/worldmap_*.c, src/prep_wm_sell.c, src/monstergen.c, src/bmdifficulty.c`) — split into sub-slices (`travel`, `shop`, `skirmish`, `dungeon`) as needed | `fe8.domain.worldmap.*`, `fe8.ui.worldmap.*` | Behavioral tests via `GbaStateCodec` against all 5 world-map captures (exact node state, RNG monster gen, gold/inventory, dungeon records, break-checked) | `blocked: waits on MOD-4, PW-wm-caps` |
| 9 | `PW-w` | `WIRE` | `PW-prep-w`, `PW-wm-build` | `M6-I` closing gate: wire full Battle Preparations and Free-Roam WorldMap end-to-end with `0 B/frame` and device checklist | `fe8.game.{Fe8Boot,WorldMapBoot}`, `docs/MANUAL_TEST.md` | End-to-end headless replays + `@Tag("serial")` `0 B/frame` + `MANUAL_TEST.md` | `blocked: waits on PW-prep-w, PW-wm-build` |

---

<a id="m6-j"></a>
## M6-J — Late Game, Extras & Special Battle Animations

**Goal:** Build all mid/late-game mechanics, postgame Extras, and spell/dragon battle animations cleanly on the modern stack (`fe8.{data,domain,ui}.*`), verified behaviorally against mGBA captures.

| # | ID | Kind | Deps | Feature Scope & Behavioral Spec (`fireemblem8u`) | Verification & Acceptance | Status |
|---:|---|---|---|---|---|---|
| 1 | `LG-fixtures` | `CAP` | — | Audit & prepare reachable retail `.sav` fixtures for all late-game features (`promote`, `arena`, `support`, `route`, `dance`, `summon`, `ballista`, `status`, `trap`, `weather`, `ending`, `sound`, `bonus`, `records`, `postgame`, `spell`, `dragon`) | Fixture ledger mapping each scenario to a retail `.sav` and input route | `todo` |
| 2 | `LG-promote` | `BUILD` | `MOD-4`, `LG-fixtures` | Capture + build branched class promotion UI, stat/rank bonuses, and promotion animation (`Spec: src/classchg-*.c, src/banim-ekrclasschg.c`) | Behavioral test vs `ram_trace_branch_promotion` via `GbaStateCodec` (class/level/stats/ranks/item consume) | `blocked: waits on MOD-4, LG-fixtures` |
| 3 | `LG-arena` | `BUILD` | `MIG-1`, `LG-fixtures` | Capture + build Map Arena matchup generation, wager/payout, yield/death rules, UI, and arena battle anim (`Spec: src/bmarena.c, src/uiarena.c, src/banim-ekrarena.c`) | Behavioral test vs `ram_trace_map_arena` (exact RNG opponent/wager/combat/payout) | `blocked: waits on LG-fixtures` |
| 4 | `LG-support` | `BUILD` | `MOD-4`, `LG-fixtures` | Capture + build in-map Support conversations, rank-up/bonuses, global support save flags, and Support Viewer (`Spec: src/bmreliance.c, src/uisupport.c`) | Behavioral test vs `ram_trace_support_convo_and_viewer` | `blocked: waits on MOD-4, LG-fixtures` |
| 5 | `LG-route` | `BUILD` | `MOD-4`, `LG-fixtures` | Capture + build Ch8 Eirika/Ephraim route-split selection screen & story mode branch (`Spec: src/worldmap_route*.c`) | Behavioral test vs route-split capture | `blocked: waits on MOD-4, LG-fixtures` |
| 6 | `LG-actions` | `BUILD` | `MIG-2`, `LG-fixtures` | Capture + build remaining late-game map actions: Dance/Play, Phantom Summon, player Ballista, Status Staves (Sleep/Berserk/Silence/Restore/Warp/Rescue/Torch/Unlock/Barrier), Map Traps (Fire/Gas/Arrow/Light Rune), and Weather (`Spec: src/bmmind.c, src/bmarch.c, src/bmtrick.c, src/bmitemuse.c`) — split per mechanic as captured | Behavioral tests via `GbaStateCodec` for each mechanic | `blocked: waits on MIG-2, LG-fixtures` |
| 7 | `LG-ending` | `BUILD` | `MOD-4`, `LG-fixtures` | Capture + build Epilogue, character endings, turn-count/battle records, and credits roll (`Spec: src/ending_*.c`) | Behavioral test vs ending capture | `blocked: waits on MOD-4, LG-fixtures` |
| 8 | `LG-extras` | `BUILD` | `MOD-4`, `LG-fixtures` | Capture + build `soundroom`, `bonusclaim`, Dungeon Records UI, and Creature Campaign postgame unlocks (`Spec: src/soundroom.c, src/bonusclaim*.c, src/bmdifficulty.c`) | Behavioral tests vs Extras captures | `blocked: waits on MOD-4, LG-fixtures` |
| 9 | `LG-spells` | `BUILD` | `MOD-3`, `LG-fixtures` | Capture + build retail ranged/magic/staff battle spell animation pipeline and spell families (`Spec: src/banim-efxmagic*.c`) — split by spell family | Behavioral & frame parity tests vs spell captures | `blocked: waits on LG-fixtures` |
| 10 | `LG-dragons` | `BUILD` | `LG-spells` | Capture + build `CLASS_MANAKETE_MYRRH`, `CLASS_DRACO_ZOMBIE`, and `CLASS_DEMON_KING` boss battle animations (`Spec: src/banim-ekrdragon*.c`). Until then `BattleFighters.isPlayable` keeps Myrrh's dragonstone animation (`0xC6`, whose attack scripts hold no hit) standing | Behavioral & frame parity tests vs dragon/boss captures | `blocked: waits on LG-spells` |
| 11 | `LG-w` | `WIRE` | `PW-w`, `LG-promote`..`LG-dragons` | `M6-J` closing gate: wire all late-game, Extras, spell, and dragon systems end-to-end | Full replays + `@Tag("serial")` `0 B/frame` + complete `MANUAL_TEST.md` walkthrough | `blocked: waits on LG-*` |

---

<a id="m6-g"></a>
<a id="m6-p"></a>
## M6-G & M6-P — Battle-Anim Variants & Cross-Chapter Polish

| # | ID | Kind | Deps | Scope | Acceptance | Status |
|---:|---|---|---|---|---|---|
| 1 | `BA-variants` | `BUILD` | `MOD-3` | Capture & build remaining melee battle-anim variants: non-default round/hit parse, `PIERCE`/skills, triangle attack, 2-range counter camera, 0-damage anim, and left-unit EXP bar | Behavioral + frame tests vs `ram_trace_banim_variants_*`; `0 B/frame` | `todo` |
| 2 | `POL-hard` | `BUILD` | `MIG-1` | Capture & verify Hard-mode autolevel / bonus / penalty unit loads (`Spec: src/bmunit.c`) | Behavioral test matching Hard-mode unit stats & RNG draws | `todo` |
| 3 | `POL-collide` | `BUILD` | `MIG-2` | Capture & verify occupied-tile unit load & REDA spiral fallback positioning (`Spec: src/muctrl.c`) | Behavioral test matching fallback coordinates | `blocked: waits on MIG-2` |
| 4 | `POL-gold-popups` | `BUILD` | `MOD-4` | Capture & verify give-gold popup (`999999` cap / Ch5 check), 6th-item overflow drop/convoy prompt, and pilfered item popup | Behavioral tests matching gold/inventory/popup behavior | `blocked: waits on MOD-4` |
| 5 | `POL-rankings` | `BUILD` | `MIG-4` | Capture & verify non-A chapter rankings (`tactics`/`survival`/`funds`/`combat`/`exp`) and total party+convoy gold worth (`Spec: src/gamerankings.c`) | Behavioral test matching SRAM rank bytes | `blocked: waits on MIG-4` |
| 6 | `APP-icon3` | `APP` | — | Original adaptive Android launcher icon inspired by main-menu palette/geometry showing stylized `"FE8"` (Issue #9; strictly original vector art, zero ROM assets per Rule 3) | Builds cleanly in `:app:assembleDebug`, passes `check_no_game_content.py` & `check_no_game_text_in_source.py`, `MANUAL_TEST.md` entry | `todo (low)` |

---

<a id="m7"></a>
## M7 — Mod Loader, Executable Logic, Debug Menu & Author Docs

**Goal:** Deliver turnkey modding without rebuilding the APK ([ADR 0016](decisions/0016-faithful-vanilla-extensive-mods.md), [ADR 0017](decisions/0017-modern-architecture-incremental-migration.md)). Data overrides (`GameDatabase`), `CombatRules`, `AiStrategy`, `CameraPolicy`, `PlayerIntent`, and audio/save hooks are built directly during `MOD` and `MIG`; `M7` delivers the mod manager, executable-logic runtime, debug tools, and author SDK docs.

| # | ID | Kind | Deps | Scope | Acceptance | Status |
|---:|---|---|---|---|---|---|
| 1 | `M7-1` | `BUILD` | — | `ModManifest` parser (`mod.json`: `id`, semver `version`, `formatVersion`, `dependencies`, `loadOrder`) in `gba:vfs` | Unit tests for valid & malformed manifests with named errors | `todo` |
| 2 | `M7-2` | `BUILD` | `M7-1` | Topological `ModResolver` (deps → `loadOrder` → `id`) with cycle & missing-dependency diagnostics | Unit tests covering DAGs, cycles, and missing/incompatible deps | `blocked: waits on M7-1` |
| 3 | `M7-3` | `BUILD` | `M7-1`, `D9` | `ZipVfsLayer` (JVM + Android) + debug `override/` layer with path-traversal protection | Unit tests: top layer wins, `list()` unions, `..`/absolute entries rejected | `blocked: needs D9, M7-1` |
| 4 | `M7-4` | `WIRE` | `M7-2`, `M7-3`, `D9` | Mount `VirtualFileSystem` (base + resolved mods) in `:app` & `Fe8Game`; Compose launcher UI to toggle mods and show errors | Headless mount/unmount test; disabling all mods restores exact vanilla; `0 B/frame`; `MANUAL_TEST.md` | `blocked: needs D9, M7-2, M7-3` |
| 5 | `M7-19` | `BUILD` | `M7-4`, `D9` | Debug-only (`BuildConfig.DEBUG`) folder hot-reload watcher invalidating `GameDatabase`/`AssetRepo` caches between ticks | Temp-dir edit takes effect next tick; absent in release builds | `blocked: needs D9, M7-4` |
| 6 | `M7-25` | `ARCH` | — | Design proposal for `D10` (executable-logic runtime format for Android/JVM) & `D5` (versioned mod API, notifications vs replacements, conflict ordering, fault isolation) | Concrete `D5`/`D10` ADR proposal ready for owner sign-off (no speculative runtime code) | `todo` |
| 7 | `M7-30a` | `BUILD` | `M7-4`, `M7-25`, `MIG-3`, `D5`, `D10` | Executable-logic mod host (`ModRuntime`, `ModApiRegistry`, semver check, fault isolation, scoped `RngService`/`GameClock`) + sample AI, Combat, Camera, and Control mods | Sample mods load without APK rebuild, alter behavior cleanly, and disabling restores exact vanilla | `blocked: needs D5, D10, M7-4, MIG-3` |
| 8 | `M7-20` | `WIRE` | `D6` | Debug-only (`BuildConfig.DEBUG`) Compose debug menu (warp, flags/vars, items, battles, inspect live `GameSession`) | Headless state tests + release absence guard + `MANUAL_TEST.md` | `blocked: needs D6` |
| 9 | `M7-23` | `WIRE` | `M7-4`, `M7-30a`, `M7-20`, `MIG-5`, `D2` | `M7` closing gate: author-facing `MODDING.md` + minimal non-ROM sample mods + full vanilla-isolation & `0 B/frame` suite | Every mod capability verified end-to-end; clean vanilla replay restored on disable | `blocked: waits on M7-* and MIG-5` |
