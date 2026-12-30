# Fire Emblem 8 (Android) — Canonical Task Queue

Single source of truth for active work ([ADR 0017](decisions/0017-modern-architecture-incremental-migration.md)).
Workflow rules live in [GEMINI.md](../GEMINI.md) and the [`helium-milestone`](../.agents/skills/helium-milestone/SKILL.md) / [`neon-review`](../.agents/skills/neon-review/SKILL.md) skills.
Completed history: [TASKS-done-archive.md](plans/TASKS-done-archive.md). High-level plan: [ROADMAP.md](plans/ROADMAP.md).

**Auto-selection order:** Builder picks the first unblocked `todo` row top-to-bottom below (`BUG` → `MOD` → `M6-I` → `MIG` → `M6-J` → `M6-P`/`M6-G` → `M7`).

## Milestone Summary

| Track | Scope | Gameplay Status | Architecture Status | Open Tasks |
|---|---|---|---|---:|
| `M0`–`M5` | Engine, GBA audio/render, extractors, VFS, saves | Complete | Reusable foundation | 0 |
| `M6-A`–`M6-E` | Boot, Prologue (Normal & Easy), Ch1 handoff, saves | Playable (confirmed on `0.1.1003` outside `BUG-dev2`) | Legacy (`MIG-1..5`) | 0 |
| `M6-F` | Info screens (`StatScreen`, `HelpBox`, `UnitListScreen`, `ChapterStatus`, `Options`, `Guide`, `Minimap`) | `IS-1/2/4/6/7/8/9` confirmed on `0.1.1006`; `IS-5` `RIGHT` crash (`BUG-dev5`); `Options` exit flash (`BUG-dev4b`) | Legacy (`MIG-2/5`) | 0 |
| `M6-G` | Full-screen melee battle anims & title Class Reel | Wired (`BUG-dev1b` Class Reel glitched gfx, `BUG-dev2b` battle anims fallback); 2 variant tasks left | Legacy (`MIG-5`) | 2 |
| `M6-H` | Chapters 1–4 mechanics (items, trade, rescue, visit, seize, shops, fog, green phase) | Ch1 reinforcements/death OK; `Visit` crash (`BUG-dev8`), `Seize` no-op (`BUG-dev9`); `Item`/`Trade`/`Rescue`/`Talk` UIs still stand-in beeps | Legacy (`MIG-1..3`) | 0 |
| [`BUG`](#bugs) | **Device Bugs (`0.1.1006`)** (`BUG-dev5` `UnitListScreen` `RIGHT` crash; `BUG-dev8` Ch1 `Visit` crash; `BUG-dev9` Ch1 `Seize` no-op; `BUG-dev1b` Class Reel glitched gfx; `BUG-dev4b` Options exit flash; `BUG-dev2b` full-screen battle anims still map-fallback; `BUG-dev3`/`BUG-dev6`/`BUG-dev7` confirmed fixed on `0.1.1006`) | 6 open (`0.1.1006`) | Legacy wiring / rendering fixes | 6 |
| [`MOD`](#mod) | **Modern Core Foundation** (`fe8.data`, `fe8.domain`, `fe8.ui`, `GbaStateCodec`, `PrepItemTrade` pilot) | Infrastructure + pilot | **Modern (`fe8.{data,domain,ui}.*`)** | 1 |
| [`M6-I`](#m6-i) | Battle Preparations & Free-Roam WorldMap | Menu/Deploy/Items done; Supply/Use/Map/Save/WM open | **Modern (`BUILD` on `MOD`)** | 12 |
| [`MIG`](#mig) | **Strangler-Fig Legacy Migration** (Combat, Map/Camera, AI, Events/Saves/WM, retire `Fe8Boot`/EWRAM) | Behavior preserved bit-exact | **Migrates legacy → Modern** | 5 |
| [`M6-J`](#m6-j) | Late Game, Extras, Spells & Dragon Battle Anims | Queued | **Modern (`BUILD` on `MOD`)** | 12 |
| [`M6-P`](#m6-p) | Cross-chapter polish (Hard autolevel, collisions, gold/popups, rankings, launcher icon) | Queued | **Modern (`BUILD`/`APP`)** | 5 |
| [`M7`](#m7) | Mod Loader, Executable Logic Runtime, Debug Menu & Author Docs | Design + S1 ready (`D2/D4..D10` open) | **Modern (built on `MOD`/`MIG`)** | 9 |

**Open `M7` owner decisions (never invent answers):** `D2` (first mod release cut), `D4` (VFS paths), `D5` (event/conflict contract), `D6` (debug menu tools/UI), `D8` (mod save format), `D9` (mod packaging/hot-reload), `D10` (executable-mod runtime). Decided: `D1` (ROM vanilla base + VFS overrides), `D3` (vanilla vs mod test isolation), `D7` (vanilla 240×160; moddable camera/viewport).

---

<a id="bugs"></a>
## Device Bugs (`0.1.1006`, Priority 0)

**Goal:** Fix device-reported regressions before further feature/migration work. (`BUG-dev3`, `BUG-dev6`, and `BUG-dev7` were confirmed fixed on `0.1.1006` (`b420cef`, resumed `0.1.1004` save); `ChapterStatus` (`IS-6`) also confirmed working.)

| # | ID | Kind | Deps | Scope & Confirmed Root Cause | Verification & Acceptance | Status |
|---:|---|---|---|---|---|---|
| 1 | `BUG-dev5` | `BUG` | — | **`UnitListScreen` (`IS-5`) crashes when pressing `RIGHT` a few times:** Clarified by owner — `ChapterStatus` (`IS-6`) works; the crash is in the **Unit** screen (`UnitListInput.kt` / `UnitListScreen.kt` / `UnitListSprites.kt`) when pressing `DPAD_RIGHT` repeatedly (`DPAD_LEFT` not yet tested on device; still crashes on `0.1.1006`). Reproduce in live `Fe8Boot` JVM test pressing `RIGHT` and `LEFT` across all pages/wrap boundaries and fix | JVM regression test reproduces & passes `UnitListScreen` repeated `RIGHT` and `LEFT` presses (incl. page wrap) on live `Fe8Boot` + `boot.render()` with zero exceptions | `todo` |
| 2 | `BUG-dev8` | `BUG` | — | **Chapter 1 `Visit` crashes after house background loads (`C14-w2`):** Choosing `Visit` on a Ch1 house enters the house, loads the house background, and then crashes (`PlayerPhaseWiring.kt:1548, 1605`, `VisitAction.kt`, `EventEngine` house event). Reproduce on live Ch1 `Fe8Boot` and fix | JVM regression test executes Ch1 house `Visit` end-to-end through house BG, dialogue/reward, and map return without crashing | `todo` |
| 3 | `BUG-dev9` | `BUG` | — | **Chapter 1 `Seize` waits on seize tile instead of finishing chapter (`C14-w2`):** Choosing `Seize` with Eirika on the Ch1 throne/gate tile makes her Wait instead of triggering the chapter clear/ending event (`PlayerPhaseWiring.kt:1547, 1604`, `SeizeAction.kt`, `VisitAction.actionVisitAndSeize`, `EventInfo` seize check). Reproduce on live Ch1 `Fe8Boot` and fix | JVM regression test executes Eirika `Seize` on Ch1 seize tile and verifies chapter end/victory event triggers cleanly | `todo` |
| 4 | `BUG-dev1b` | `BUG` | — | **Title-idle Class Reel renders completely glitched graphics (`BA-reel-w2`):** `BUG-dev1` fixed Class Reel launch on `0.1.1006`, so the right screen opens, but its graphics are completely glitched on device (`ClassReelPlayer.kt` / `ClassReelBoot` / VRAM, palette, or BG/OAM setup). Reproduce with live `Fe8Boot.render()` frame inspection/capture comparison and fix | JVM frame/render test verifies Class Reel BG/OAM/palette output matches expected visuals (no corrupted tiles/palettes) and exits cleanly on `A`/`B`/`START` | `todo` |
| 5 | `BUG-dev4b` | `BUG` | — | **`Options` screen exit still flashes misplaced graphics (`IS-7`):** Despite `BUG-dev4` clearing `WIN0`/blend/scroll/tilemaps, closing `Options` on `0.1.1006` still flashes different misplaced graphics briefly before the map restores (likely 1-frame render between `OptionsScreen` teardown and map VRAM/palette/BG restore, or stale OAM/VRAM bank). Reproduce on live `Fe8Boot.render()` frame-by-frame across `Options` exit and fix | JVM frame-by-frame test across `Options` close → map resume confirms zero stray/corrupted frames before map restores | `todo` |
| 6 | `BUG-dev2b` | `BUG` | — | **Full-screen melee battle animations still fall back to map battle when `ON` (`BA-w2`):** `BUG-dev2` stopped the corruption and Ch1 crash on `0.1.1006` by intentionally falling back to map battles; restore real full-screen melee battle-anim rendering (proper ROM sheet rendering & dedicated BG/OAM setup) when Options battle anims are `ON` / `ON_UNIQUE_BG` without corruption or crash | JVM + live `Fe8Boot.render()` test verifies Prologue & Ch1 melee combat runs full-screen battle animations cleanly when `ON` and map battles when `OFF` | `todo` |

---

<a id="mod"></a>
## MOD — Modern Kotlin Foundation (Priority 1)

**Goal:** Establish the clean, mod-ready `fe8.data.*`, `fe8.domain.*`, and `fe8.ui.*` core with zero GBA memory/PPU leakage, a test-only `GbaStateCodec` for behavioral mGBA verification, and one end-to-end migrated pilot screen (`PrepItemTradeScreen`). *(Optional: owner may use High effort on `MOD-1..MOD-3` API design/review.)*

| # | ID | Kind | Deps | Scope & Target Packages | Verification & Acceptance | Status |
|---:|---|---|---|---|---|---|
| 1 | `MOD-4` | `MIGRATE` | `MOD-2b`, `MOD-3` | **Pilot Migration:** Replace legacy `fe8.game.prep.PrepItemTrade` (481 lines + 30-method `*Hooks`) with clean `fe8.ui.prep.PrepItemTradeScreen` + `fe8.domain.prep.TradeLogic` using `GameDatabase`, `GameUnit`, and `UiKit`; wire through `LegacyEwramBridge` and **delete** legacy `PrepItemTrade.kt` | Behavioral test against `ram_trace_prep_items_trade` via `GbaStateCodec` (selection, cursor jump, swap, compaction, cancel, Link Arena guard, break-checked); `0 B/frame` serial check; APK builds green | `todo` |

---

<a id="m6-i"></a>
## M6-I — Battle Preparations & Free-Roam WorldMap

**Goal:** Complete Battle Preparations (`Supply`/`List`, `Use`, `PrepMapMenu_OnViewMap`/`Formation`, `Save`) and Free-Roam WorldMap (travel, HUD/radar, menus, shops/sell, monster spawns/skirmishes, Tower dungeon & retreat) directly on the modern `fe8.{data,domain,ui}.*` stack. *(Menu, Deploy, and Items/Trade captures are already done; `PrepItemTrade` is migrated in `MOD-4`.)*

| # | ID | Kind | Deps | Feature Scope & Behavioral Spec (`fireemblem8u`) | Target Modern Packages | Capture / Verification | Status |
|---:|---|---|---|---|---|---|---|
| 1 | `PW-prep-supply-cap` | `CAP` | — | Capture Preparations `Supply` & `List` (`Give`, category switch, `Take`, `Give All`, `List` owner browser) in `Fire-Emblem-8-rom` | ROM repo + `M4aRuns.kt` | New run `ram_trace_prep_supply_and_list` (published `assets-<sha>`, 7 assets) | `todo` |
| 2 | `PW-prep-supply` | `BUILD` | `MOD-4`, `PW-prep-supply-cap` | Build Convoy storage (`fe8.domain.prep.ConvoyRules`), `PrepSupplyScreen`, and `PrepItemListScreen` cleanly (`Spec: src/bmcontainer.c, src/prep_itemsupply.c, src/prep_itemlist.c`) | `fe8.domain.prep.*`, `fe8.ui.prep.*` | Behavioral differential test via `GbaStateCodec` against `ram_trace_prep_supply_and_list` (deposit/withdraw/compaction/tabs/owner list, break-checked) | `blocked: waits on MOD-4, PW-prep-supply-cap` |
| 3 | `PW-prep-use-cap` | `CAP` | — | Capture Preparations `Use` (stat booster preview, confirm prompt, stat boost & inventory consume) | ROM repo + `M4aRuns.kt` | New run `ram_trace_prep_item_use` (needs stat booster fixture or Secret Shop buy) | `blocked: needs stat booster fixture` |
| 4 | `PW-prep-use` | `BUILD` | `MOD-4`, `PW-prep-use-cap` | Build `PrepItemUseScreen` & stat-booster application (`Spec: src/prep_itemuse.c, src/prep_itemusemind.c, src/bmusemind.c`) | `fe8.domain.item.*`, `fe8.ui.prep.*` | Behavioral test via `GbaStateCodec` against `ram_trace_prep_item_use` (usability, stat gain, item consume, break-checked) | `blocked: waits on MOD-4, PW-prep-use-cap` |
| 5 | `PW-prep-map-cap` | `CAP` | — | Capture Preparations `PrepMapMenu_OnViewMap` & `Formation` (deploy tile highlight, locked vs movable unit check, unit swap animation) | ROM repo + `M4aRuns.kt` | New run `ram_trace_prep_map_formation` (published `assets-<sha>`, 7 assets) | `todo` |
| 6 | `PW-prep-map` | `BUILD` | `MOD-4`, `PW-prep-map-cap` | Build Preparations map view, formation highlights, and unit position swap (`Spec: src/prep_sallycursor.c, src/prep_unitswap.c, src/prep_sallycir.c`) | `fe8.domain.prep.*`, `fe8.ui.prep.*` | Behavioral test via `GbaStateCodec` against `ram_trace_prep_map_formation` (positions, lock check, swap, break-checked) | `blocked: waits on MOD-4, PW-prep-map-cap` |
| 7 | `PW-prep-save-cap` | `CAP` | — | Capture Preparations `Save` (modify deploy/items, save to slot, return to prep, reload slot into prep) | ROM repo + `M4aRuns.kt` | New run `ram_trace_prep_save_reload` (published `assets-<sha>`, 7 assets) | `todo` |
| 8 | `PW-prep-save` | `BUILD` | `MOD-4`, `PW-prep-save-cap` | Build Preparations save/reload flow (`Spec: src/prepscreen.c, src/prep_sallycursor.c, src/bmsave-lib.c`) | `fe8.domain.save.*`, `fe8.ui.prep.*` | Behavioral test verifying deployment, inventory, convoy, and prep-flag persistence vs `ram_trace_prep_save_reload` | `blocked: waits on MOD-4, PW-prep-save-cap` |
| 9 | `PW-prep-w` | `WIRE` | `PW-prep-supply`, `PW-prep-use`, `PW-prep-map`, `PW-prep-save` | Wire full Battle Preparations flow (also migrating remaining `PrepAtMenu`/`PrepUnitSelect`/`PrepItemScreen` onto `fe8.ui.prep`) into `Fe8Boot` | `fe8.ui.prep.*`, `fe8.game.Fe8Boot`, `docs/MANUAL_TEST.md` | End-to-end headless replays through Turn 1 start; `0 B/frame` serial check; `MANUAL_TEST.md` checklist | `blocked: waits on PW-prep-*` |
| 10 | `PW-wm-caps` | `CAP` | — | Capture Free-Roam WorldMap scenarios: road travel + HUD/radar/menus (`ram_trace_wm_free_travel`), node shop/sell (`ram_trace_wm_shop_and_sell`), monster spawn/merge (`ram_trace_wm_monster_spawn_merge`), skirmish (`ram_trace_wm_skirmish`), and Tower floor clear + Retreat (`ram_trace_wm_tower_retreat`) | ROM repo + `M4aRuns.kt` | Published `assets-<sha>` (7 assets) covering all 5 free-roam world-map scenarios (may split into 1 capture per commit) | `todo` |
| 11 | `PW-wm-build` | `BUILD` | `MOD-4`, `PW-wm-caps` | Build Free-Roam WorldMap cleanly in `fe8.domain.worldmap.*` & `fe8.ui.worldmap.*`: road pathfinding/travel, HUD/radar, menus, node shops/sell, monster spawns/merges (`BUG-wminit`), skirmish generation (exact RNG), and Tower dungeon state/Retreat (`Spec: src/worldmap_*.c, src/prep_wm_sell.c, src/monstergen.c, src/bmdifficulty.c`) — split into sub-slices (`travel`, `shop`, `skirmish`, `dungeon`) as needed | `fe8.domain.worldmap.*`, `fe8.ui.worldmap.*` | Behavioral tests via `GbaStateCodec` against all 5 world-map captures (exact node state, RNG monster gen, gold/inventory, dungeon records, break-checked) | `blocked: waits on MOD-4, PW-wm-caps` |
| 12 | `PW-w` | `WIRE` | `PW-prep-w`, `PW-wm-build` | `M6-I` closing gate: wire full Battle Preparations and Free-Roam WorldMap end-to-end with `0 B/frame` and device checklist | `fe8.game.{Fe8Boot,WorldMapBoot}`, `docs/MANUAL_TEST.md` | End-to-end headless replays + `@Tag("serial")` `0 B/frame` + `MANUAL_TEST.md` | `blocked: waits on PW-prep-w, PW-wm-build` |

---

<a id="mig"></a>
## MIG — Incremental Strangler-Fig Migration of Legacy Systems

**Goal:** Replace the remaining legacy C-ported subsystems in `fe8.game.*` slice by slice with clean, moddable Kotlin in `fe8.{data,domain,ui}.*`, preserving bit-exact vanilla behavior and deleting obsolete legacy code at each step.

| # | ID | Kind | Deps | Legacy Replaced → Modern Target & Mod Boundaries | Verification & Acceptance | Status |
|---:|---|---|---|---|---|---|
| 1 | `MIG-1` | `MIGRATE` | `MOD-2b` | **Combat, Items & Level-Up:** Replace legacy `BattleGenerate`, `BmBattle`, `ItemInfo`, `ItemUse` ROM/EWRAM reads with `fe8.domain.combat.*` (`CombatRules`, `BattleFormula`, `SkillHook`, `ExpAndGrowthRules`) using `GameDatabase` & `GameUnit`; delete superseded legacy files | All existing Prologue + Ch1–4 combat differential tests pass bit-exact (including exact `RngService` draws); custom `BattleFormula` mod test passes and disabling restores vanilla; `0 B/frame` | `todo` |
| 2 | `MIG-2` | `MIGRATE` | `MOD-3`, `MIG-1` | **Map, Camera, Semantic Input & Info Screens:** Replace legacy `PlayerPhase` (1,832 lines), `Camera`/`CamMove`, `BmMapRender`, and legacy info screens with `fe8.domain.map.*` + `fe8.ui.map.*` (`CameraPolicy`, `Viewport`, `PlayerIntent`, `ActionRegistry`, `MapScreen`); keep vanilla 240×160 frames & GBA key replays exact | All Prologue + Ch1–4 player-phase, camera, and info-screen tests pass; direct-touch `SelectTile` & custom `CameraPolicy` tests pass; `0 B/frame`; legacy `PlayerPhase` deleted | `blocked: waits on MIG-1` |
| 3 | `MIG-3` | `MIGRATE` | `MIG-2` | **Enemy AI & Phase Hazards (absorbs remaining `M6-D2`):** Replace legacy `CpPhase`/`CpDecide`/`CpScript`/`CpBattle`/`CpPerform` with `fe8.domain.ai.*` (`AiController`, `AiStrategy`, `AiDecisionValidator`, phase hazards/supports), covering remaining non-Prologue AI scenarios (heal, escape, berserk, ballista, thief/loot, steal, staff, magic seal) | Existing Prologue/Ch6 AI tests + new behavioral AI captures match mGBA decisions & RNG; custom `AiStrategy` mod test + illegal-decision rejection test pass; `0 B/frame`; legacy `Cp*` deleted | `blocked: waits on MIG-2` |
| 4 | `MIG-4` | `MIGRATE` | `MIG-2` | **Events, Saves, Audio Overrides & WorldMap Cutscenes:** Wire `fe8.domain.event.*` (`.fe8s` VFS overrides + `FlagRegistry`/`VarRegistry`), `SaveContainer` + `.sav` import + per-mod save sections (`D8`), VFS audio overrides behind `Fe8Sound`, and migrate cutscene WorldMap onto `fe8.ui.worldmap` | Prologue & Ch1–4 event/save/worldmap tests pass bit-exact; mod `.fe8s` script, `.sav` import, and audio override tests pass; `0 B/frame` | `blocked: waits on MIG-2` |
| 5 | `MIG-5` | `MIGRATE` | `MIG-3`, `MIG-4`, `PW-w` | **Retire Legacy Core & `Fe8Boot` Monolith:** Migrate remaining boot/title/battle-anim wrappers onto `fe8.{data,domain,ui}.*`, delete `LegacyEwramBridge`, `UnitTable`, and remaining legacy `fe8.game.*` C-transliterations; shrink `Fe8Boot` to a thin composition root | **Zero** `0x08` ROM literals, `StructCodec`, or legacy `*Hooks` left in `game/src/commonMain` outside data loaders; full suite + `0 B/frame` + APK green | `blocked: waits on MIG-3, MIG-4, PW-w` |

---

<a id="m6-j"></a>
## M6-J — Late Game, Extras & Special Battle Animations

**Goal:** Build all mid/late-game mechanics, postgame Extras, and spell/dragon battle animations cleanly on the modern stack (`fe8.{data,domain,ui}.*`), verified behaviorally against mGBA captures.

| # | ID | Kind | Deps | Feature Scope & Behavioral Spec (`fireemblem8u`) | Verification & Acceptance | Status |
|---:|---|---|---|---|---|---|
| 1 | `LG-fixtures` | `CAP` | — | Audit & prepare reachable retail `.sav` fixtures for all late-game features (`promote`, `arena`, `support`, `route`, `dance`, `summon`, `ballista`, `status`, `trap`, `weather`, `ending`, `sound`, `bonus`, `records`, `postgame`, `spell`, `dragon`) | Fixture ledger mapping each scenario to a retail `.sav` and input route | `todo` |
| 2 | `LG-promote` | `BUILD` | `MOD-4`, `LG-fixtures` | Capture + build branched class promotion UI, stat/rank bonuses, and promotion animation (`Spec: src/classchg-*.c, src/banim-ekrclasschg.c`) | Behavioral test vs `ram_trace_branch_promotion` via `GbaStateCodec` (class/level/stats/ranks/item consume) | `blocked: waits on MOD-4, LG-fixtures` |
| 3 | `LG-arena` | `BUILD` | `MIG-1`, `LG-fixtures` | Capture + build Map Arena matchup generation, wager/payout, yield/death rules, UI, and arena battle anim (`Spec: src/bmarena.c, src/uiarena.c, src/banim-ekrarena.c`) | Behavioral test vs `ram_trace_map_arena` (exact RNG opponent/wager/combat/payout) | `blocked: waits on MIG-1, LG-fixtures` |
| 4 | `LG-support` | `BUILD` | `MOD-4`, `LG-fixtures` | Capture + build in-map Support conversations, rank-up/bonuses, global support save flags, and Support Viewer (`Spec: src/bmreliance.c, src/uisupport.c`) | Behavioral test vs `ram_trace_support_convo_and_viewer` | `blocked: waits on MOD-4, LG-fixtures` |
| 5 | `LG-route` | `BUILD` | `MOD-4`, `LG-fixtures` | Capture + build Ch8 Eirika/Ephraim route-split selection screen & story mode branch (`Spec: src/worldmap_route*.c`) | Behavioral test vs route-split capture | `blocked: waits on MOD-4, LG-fixtures` |
| 6 | `LG-actions` | `BUILD` | `MIG-2`, `LG-fixtures` | Capture + build remaining late-game map actions: Dance/Play, Phantom Summon, player Ballista, Status Staves (Sleep/Berserk/Silence/Restore/Warp/Rescue/Torch/Unlock/Barrier), Map Traps (Fire/Gas/Arrow/Light Rune), and Weather (`Spec: src/bmmind.c, src/bmarch.c, src/bmtrick.c, src/bmitemuse.c`) — split per mechanic as captured | Behavioral tests via `GbaStateCodec` for each mechanic | `blocked: waits on MIG-2, LG-fixtures` |
| 7 | `LG-ending` | `BUILD` | `MOD-4`, `LG-fixtures` | Capture + build Epilogue, character endings, turn-count/battle records, and credits roll (`Spec: src/ending_*.c`) | Behavioral test vs ending capture | `blocked: waits on MOD-4, LG-fixtures` |
| 8 | `LG-extras` | `BUILD` | `MOD-4`, `LG-fixtures` | Capture + build `soundroom`, `bonusclaim`, Dungeon Records UI, and Creature Campaign postgame unlocks (`Spec: src/soundroom.c, src/bonusclaim*.c, src/bmdifficulty.c`) | Behavioral tests vs Extras captures | `blocked: waits on MOD-4, LG-fixtures` |
| 9 | `LG-spells` | `BUILD` | `MOD-3`, `LG-fixtures` | Capture + build retail ranged/magic/staff battle spell animation pipeline and spell families (`Spec: src/banim-efxmagic*.c`) — split by spell family | Behavioral & frame parity tests vs spell captures | `blocked: waits on LG-fixtures` |
| 10 | `LG-dragons` | `BUILD` | `LG-spells` | Capture + build `CLASS_MANAKETE_MYRRH`, `CLASS_DRACO_ZOMBIE`, and `CLASS_DEMON_KING` boss battle animations (`Spec: src/banim-ekrdragon*.c`) | Behavioral & frame parity tests vs dragon/boss captures | `blocked: waits on LG-spells` |
| 11 | `LG-w` | `WIRE` | `PW-w`, `LG-promote`..`LG-dragons` | `M6-J` closing gate: wire all late-game, Extras, spell, and dragon systems end-to-end | Full replays + `@Tag("serial")` `0 B/frame` + complete `MANUAL_TEST.md` walkthrough | `blocked: waits on LG-*` |

---

<a id="m6-g"></a>
<a id="m6-p"></a>
## M6-G & M6-P — Battle-Anim Variants & Cross-Chapter Polish

| # | ID | Kind | Deps | Scope | Acceptance | Status |
|---:|---|---|---|---|---|---|
| 1 | `BA-variants` | `BUILD` | `MOD-3` | Capture & build remaining melee battle-anim variants: non-default round/hit parse, `PIERCE`/skills, triangle attack, 2-range counter camera, 0-damage anim, and left-unit EXP bar | Behavioral + frame tests vs `ram_trace_banim_variants_*`; `0 B/frame` | `todo` |
| 2 | `POL-hard` | `BUILD` | `MIG-1` | Capture & verify Hard-mode autolevel / bonus / penalty unit loads (`Spec: src/bmunit.c`) | Behavioral test matching Hard-mode unit stats & RNG draws | `blocked: waits on MIG-1` |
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
