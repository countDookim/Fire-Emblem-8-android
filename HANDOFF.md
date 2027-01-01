# HANDOFF

_Updated 2027-01-01 05:39Z — **`BUG-dev13c6a` (level-up on the battle screen) with its Neon fixes is committed locally, ready for Neon review**; next is `BUG-dev13c6b`.
Rules: [GEMINI.md](GEMINI.md). Queue: [docs/TASKS.md](docs/TASKS.md). Roadmap: [docs/plans/ROADMAP.md](docs/plans/ROADMAP.md)._

## Current State

- **Branch:** `master`, ahead of `origin/master` by the `BUG-dev13c6a` commits (not pushed). `docs/MANUAL_TEST.md` names APK run 1037 (`ae75fa5`), which holds up to `BUG-dev13c5`.
- **Small follow-ups from the `c4` review (still open, none touched by `c5`):** no test covers the sheet copy of `BattleFighters.newEkrChienChr` (registering it at once in `step` fails neither `BattleRangedFightTest` nor the `*BattleFighter*` tests; the direct `registerSheetGraphics` path is covered); `callSpell` sets `waitFlag` before the back-layer check, where `banim-main.c` `C05` sets it after (no effect today: nothing sets the flag to 1); the `BattlePlatforms` KDoc links `[restore]`, which does not exist (`put`).
- **Intermittent on this PC:** `OpSubtitleBootTest` (`monologue steady frames allocate no bytes`) failed most `:testing:serialTest --rerun-tasks` runs on 2027-01-01 (64 to 640 B on a few ticks), 3/3 on the unchanged `c5e6cc34` too; it passed in the full `jvmTest` run on the final code.
- **Workflow:** Both [`helium-milestone`](.agents/skills/helium-milestone/SKILL.md) and [`neon-review`](.agents/skills/neon-review/SKILL.md) **auto-select** their next action on startup (just type `go`). Reviewer writes fix lists directly to `.cache/neon-fix-list.md` for Builder to auto-load.
- **Last completed slice (not pushed):** details in the [archive](docs/plans/TASKS-done-archive.md).
  - `BUG-dev13c6a` (issue #13): a fight that passes 100 experience plays the fanfare and the level-up (`BattleLevelUp`, `BattleLevelUpFanfare`). `BattleLevelUpScreenTest` matches `ram_trace_prologue_levelup_anim` in sprites, palettes, registers, video memory and panel pixels; 6/6 break-checks; `0 B` on steady frames. Fixed on the way: `EKR_LVUP_UI_BASE` is `0x50`, the stat rows start at tile row 11. Not verified: ranged and left-side level-ups, magic-user labels, three-tile platforms, the arrow of a lost stat. Neon fix: the panel reads the unit's own stats, not the fight's copy (weapon bonuses, halved Skl and Spd while rescuing). No GLSL change; the owner's video was not opened.
- **Known limits:** a ranged fight slides in and out without the unit zoom or turning platforms (`BUG-dev13c7`); no battle quote shows on the screen (`c8`, Valter's and the bosses'); no weapon-rank or broken-weapon popup shows (`c6b`); the unit-colour background appears and stays without a fade (`c6c`); spells have no animation of their own (the view pans and the blow lands, `LG-spells`); three-tile fights are transcribed only; resuming does not apply the map's changes (`BUG-dev18`, found now); the console's lag frames are not reproduced; `AnimPool.sort` allocates iterators on frames that switch a script; the first HP step of a bar run allocates 56 B once; Myrrh's dragonstone only stands.
- **Next queued tasks:** `BUG-dev13c6b`, `c6c`, `c8`, `c7`, then **`MIG-2b`**, `POL-hard` / `PW-prep-map` / `PW-prep-save-cap`. `BUG-dev16` (a Ch4 scripted fight would throw, read from source). `BUG-dev18`. `BUG-dev14` waits on a device log.

## Pending Owner Device Confirmation (on latest CI APK)

- Confirmed on device: `M6-A`–`M6-F` (boot, Prologue→Ch1, Easy tutorial, title/save menus, game-over, info screens & Minimap).
- Pending device retest on latest CI APK: `BUG-dev10` (Ch1 post-seize WM), `BUG-dev11` (Ch1 end resume), `BUG-dev12` (crash fixes), `BUG-dev13a` (Prologue duel animates), `BUG-dev13b` (battle screen), `BUG-dev13c1` (fighters attack), `BUG-dev13c2a` (hit pictures), `BUG-dev13c2b` (large HP figure, shake, effective weapon), `BUG-dev13c2c` (casting, status and skill pictures; run 1034), `BUG-dev13c3` (entry, exit, experience; run 1035), `BUG-dev13c4` (ranged fights) and `BUG-dev17` (unit menu in Ch2 to Ch4; run 1036), `BUG-dev13c5` (run 1037), `BUG-dev13c6a` (needs a build after run 1037), `M6-G` (`BUG-dev1c` Class Reel). `BUG-dev4b` (`Options` exit) confirmed fixed (#14). See [docs/MANUAL_TEST.md](docs/MANUAL_TEST.md).

## Open Owner Decisions (none block work)

- `M7` stages:
  `D2`, `D4`, `D5`, `D6`, `D8`, `D9`, `D10` (summarized in [docs/TASKS.md](docs/TASKS.md)).

## Recent Milestones

- **2026-12-31 (`MIG-1c` Neon review fixes, approved & pushed):** Reused `fe8.data.WeaponRank` in `ItemRules`/`CombatRules`, wired `gameDatabase` into `PlayerPhaseWiring.m6hItemUse`, added moddable `expRules: ExpAndGrowthRules` to `BattleGenerate`, guarded `charPtr == 0` in `syncExpCombatant`/`syncWexpCombatant`, added live adapter + `0 B/frame` tests in `ItemRulesAndExpWireTest` (2/2 break-checks caught), and synced `README.md` passing test count (`2014` via `progress.py`).
- **2026-12-31 (`MIG-1c` / `MIG-1` complete, approved & pushed):** Built `fe8.domain.item.ItemRules` + `WeaponRank` and battle EXP APIs on `VanillaExpAndGrowthRules`; wired `BattleGenerate`, `BmBattle`, and `ItemUse` with `GameDatabase` from `Fe8Boot` (`ItemRulesAndExpWireTest`, 3/3 break-checks, full suite green, `serialTest --rerun-tasks` green, Dokka clean, `66/66` Python tests).
- **2026-12-30 (`BUG-dev4` CI flake fix, pushed at `467a4906`):** Replaced single-pass `AllocationMeter.current()` in `DeviceBugRegressionsTest` with `AllocationMeter.measureMin(warmup = 30, iterations = 10)` (CI green `52758003176`).
- **2026-12-30 (`BUG-dev5`, `BUG-dev8`, `BUG-dev9`, pushed at `9c528978`):** Fixed UnitList `4`/`WEXP`/`SUPPORT` pages & status indices, Ch1 Visit portrait delegation, Seize command `0x11` & `endingSceneEvents` hook, and `ItemIcon.clearIconGfx` C parity (`1974` passed, `serialTest` green, Dokka clean, `54/54` Python tests).
- **2026-12-30 (`MOD-3` Neon fixes, pushed at `15491262`):** Fixed `PutNumberOrBlank` (`0` → `"0"`, `< 0`/`0xFF` → `"--"` via `specialFont`), overlay `drawWindow` occlusion on `BG0`+`BG2`, shared `BG_PAL_TEXT` + dedicated `BG2` highlight layer, selected trailing empty slot highlight in `ItemList.draw`, literal `HandCursor` spec assertions, 100-col wraps, and rebase onto `origin/master` (`1969` passed, `serialTest --rerun-tasks` green, Dokka clean, `54/54` Python tests).
- **2026-12-30 (`MOD-3`, pushed at `8922c6d5`):** Built `fe8.ui.*` semantic 2D UI & Scene Kit and isolated `fe8.ui.backend.GbaSceneRenderer` backed by `RenderState`/`TileSheets`/`SoftwareRenderer` (and `GpuFrame`-compatible) with authentic 240×160 output, `0 B/frame` steady state (`1966` passed, `serialTest` green, Dokka clean, `54/54` Python tests).
- **2026-12-29 (`MOD-2b`, pushed):** Built temporary `fe8.game.bridge.LegacyEwramBridge` and test-only `fe8.testing.GbaStateCodec` with lossless round-trip parity on `ram_trace_prep_items_trade` and Prologue EWRAM dumps plus `0 B` serial sync (`1943` passed, `serialTest` green, Dokka clean, `54/54` Python tests).
- **2026-12-29 (`MOD-2a`, pushed):** Built `fe8.domain.*` pure Kotlin live game models (`GameUnit`, `Inventory`, `ItemStack`, `UnitRoster`, `PartyState`, `Convoy`, `BattleMapState`, `GameSession`) plus Neon review fixes (`deac744d` CI green).
- **2026-12-29 (`MOD-1b`, pushed):** Added `TextRepo`, `MapRepo`, `AssetRepo`, and isolated `fe8.data.loader.RomAssetLoaders`, plus all 6 Neon review fixes (`df009370` CI green).
- **2026-12-29 (`MOD-1a`, pushed):** Built `fe8.data.*` typed `GameDatabase`, `RomGameDatabaseLoader`, and VFS override support (`9e29e723` CI green).
- **2026-12-29 (ADR 0017):** Adopted Strangler-Fig modern Kotlin architecture (`fe8.{data,domain,ui}.*`), System / Feature & Migration progress tracking, single `GEMINI.md`, CI modern-boundary guard, and zero-prompt auto-selecting Builder/Reviewer skills.
- **2026-12-29 (`M6-I` Prep Menu/Deploy/Items pushed):** `PrepAtMenu`, `PrepUnitSelect`, `PrepItemScreen`, and `PrepItemTrade` (`PrepItemTrade` is the `MOD-4` migration pilot).
- **2026-12-29 (`M6-G` pushed):** `MeleeBattleAnimPlayer` (`BA-w2`) & `ClassReelPlayer` (`BA-reel-w2`), `0 B/frame`.
- **2026-12-28 (`M6-H` pushed):** Ch1–4 unit commands, `FogMap`, `GreenPhase` (`C14-w2`), `0 B/frame`.
- **2026-12-23 (`M6-F` pushed):** All map/field info screens (`IS-w`), `0 B/frame`.
