# HANDOFF

_Updated 2027-01-01 00:32Z — **`BUG-dev13c2c` (casting, status and skill pictures on the battle screen) is approved by Neon review and pushed**; next is `BUG-dev13c3`.
Rules: [GEMINI.md](GEMINI.md). Queue: [docs/TASKS.md](docs/TASKS.md). Roadmap: [docs/plans/ROADMAP.md](docs/plans/ROADMAP.md)._

## Current State

- **Branch:** `master`, pushed with the `BUG-dev13c2c` commits. `docs/MANUAL_TEST.md` still names APK run 1033 (`6ca6076`), which holds up to `BUG-dev13c2b`; set its `Latest APK` row to the build of this push on the next update.
- **Workflow:** Both [`helium-milestone`](.agents/skills/helium-milestone/SKILL.md) and [`neon-review`](.agents/skills/neon-review/SKILL.md) **auto-select** their next action on startup (just type `go`). Reviewer writes fix lists directly to `.cache/neon-fix-list.md` for Builder to auto-load.
- **Last completed slice:** **`BUG-dev13c2c`** (issue #13, approved): `BattleSkillPictures` (mage and sage casting circles; Sure Shot / Pierce and Great Shield backgrounds, which now hold the fighters, sound `0x3D1` and, for Great Shield, mark its user) and `BattleStatusFlash` over `EfxStatusUnit`'s newly ported flashing arms (poison, sleep, silence, berserk, petrify, the shield mark; poisoning blows; `C03` and death stop it). No capture holds these: real-boot tests against ROM pictures and palettes and the decomp's durations. 0 B is held on status-pulse and Great Shield background frames (the casting circle and the Pierce background have no allocation test). The death hook's `state3 and 0xFF` stand-in became the real `DisableEfxStatusUnits`. Neon fixes: tests for death ending a pulse, the sage's critical circle and its sound, the berserk (first 11 frames, until `C03`) and silenced colours and the skill backgrounds' frozen anims; a caster whose circle is skipped is now silent. 9/9 break-checks. Not covered: Sure Shot (unreachable until ranged fights), the casting circle's semaphore hold (the circle is over before `C05` in every vanilla script) and the skipped circle's silence through the real boot (no vanilla script reaches it; only `startCasting` is tested). The owner's video was not opened.
- **Known limits:** `AnimPool.sort` (from `BUG-dev13c1`) allocates iterators (128 B) on the frames that switch a fighter's animation script, not on steady frames; no entry/exit or EXP bar; the casting and skill pictures have only their adjacent-fight placing (`BUG-dev13c4`); the first HP step of a bar run allocates 56 B once (older than `c2b`, not traced); ranged fighters and Myrrh's dragonstone only stand; scripted `FIGHT`s still use the map animation.
- **Next queued tasks:** `BUG-dev13c3` (entry, exit, experience), `c4`, `c5`, then **`MIG-2b`**, `POL-hard` / `PW-prep-map` / `PW-prep-save-cap`. `BUG-dev16` (a Ch4 scripted fight would throw, read from source). `BUG-dev14` waits on a device log.

## Pending Owner Device Confirmation (on latest CI APK)

- Confirmed on device: `M6-A`–`M6-F` (boot, Prologue→Ch1, Easy tutorial, title/save menus, game-over, info screens & Minimap).
- Pending device retest on latest CI APK: `BUG-dev10` (Ch1 post-seize WM), `BUG-dev11` (Ch1 end resume), `BUG-dev12` (crash fixes), `BUG-dev13a` (Prologue duel animates), `BUG-dev13b` (battle screen), `BUG-dev13c1` (fighters attack), `BUG-dev13c2a` (hit pictures), `BUG-dev13c2b` (large HP figure, shake, effective weapon), `BUG-dev13c2c` (casting, status and skill pictures; needs a build after run 1033), `M6-G` (`BUG-dev1c` Class Reel). `BUG-dev4b` (`Options` exit) confirmed fixed (#14). See [docs/MANUAL_TEST.md](docs/MANUAL_TEST.md).

## Open Owner Decisions (none block work)

- **Interim for issue #13:** until `BUG-dev13c4` lands, when animations are `ON`, should ranged attacks show the map battle (which shows the hit) instead of the full screen with standing fighters? Not changed without an answer.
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
