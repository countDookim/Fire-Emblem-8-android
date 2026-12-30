# HANDOFF

_Updated 2026-12-30 12:43Z — **`BUG-dev5`, `BUG-dev8`, and `BUG-dev9` + all 5 Neon review fixes complete; ready for Neon re-review.**
Rules: [GEMINI.md](GEMINI.md). Queue: [docs/TASKS.md](docs/TASKS.md). Roadmap: [docs/plans/ROADMAP.md](docs/plans/ROADMAP.md)._

## Current State

- **Branch:** `master` (2 local commits ahead of `origin/master` `a52b4a2b`, **ready for Neon review** — not pushed).
- **Workflow:** Both [`helium-milestone`](.agents/skills/helium-milestone/SKILL.md) and [`neon-review`](.agents/skills/neon-review/SKILL.md) **auto-select** their next action on startup (just type `go`). Reviewer writes fix lists directly to `.cache/neon-fix-list.md` for Builder to auto-load.
- **Completed this slice:** **`BUG-dev5`**, **`BUG-dev8`**, and **`BUG-dev9`** + Neon review fix list (`12:28Z`): (1) `BUG-dev9`: implemented `EventInfos.callEndEvent()` / `maybeCallEndEvent()` / `maybeCallEndEvent_()`, wired `EventInfoHooks.callEndEvent` in `Fe8Boot` and `h.maybeCallEndEvent` in `PlayerPhaseWiring`, and returned `m6hVisit.actionVisitAndSeize() != 0` (`false`) for Visit/Seize so `PlayerPhase` yields to cutscenes before running `endingSceneEvents`; (2) `BUG-dev5`: fixed `UnitListPages` Support page byte-offset lookup (`otherOff >= 0`, reading `OFF_CHARACTER`/`OFF_STATE` directly), wired `unitListPages.canUnitSupportNow`, and inserted `0` at `STATUS_NAME_TEXT_IDS[12]` (`UNIT_STATUS_12`) so `UNIT_STATUS_13` (`0x51A`) maps accurately; (3) `BUG-dev8`: delegated `PlayerPhaseWiring.unitPortraitId` to `unitLoader.getUnitPortraitId(unitId, playSt.chapterIndex)`; (4) `ItemIcon.clearIconGfx` C parity (no longer zeroes `References`), updated stale KDocs, updated `docs/MANUAL_TEST.md`, regenerated `README.md`/`docs/port_map.json`, and expanded `DeviceBugs01006Test` (5/5 green). Full verification: `1974` passed, `serialTest --rerun-tasks` green, Dokka clean, `54/54` Python tests.
- **Next queued tasks for `helium-milestone`:** **`BUG-dev1b`** (Class Reel glitched gfx), **`BUG-dev4b`** (Options exit flash), and **`BUG-dev2b`** (full-screen melee battle anims), then **`MOD-4`** (`PrepItemTrade` pilot migration).

## Pending Owner Device Confirmation (on latest CI APK)

- Confirmed on device: `M6-A`–`M6-D` (boot, Prologue player/enemy phase, map combat, boss AI, title Resume).
- Pending device check: `M6-E` (Prologue→Ch1, game-over screen, Easy tutorial, title menus), `M6-F` (info screens), `M6-G` (`BA-w2` melee battle anims, `BA-reel-w2` Class Reel), `M6-H` (`C14-w2` Ch1–4 unit commands, fog, green phase). See [docs/MANUAL_TEST.md](docs/MANUAL_TEST.md).

## Open Owner Decisions (`M7` advanced stages only — nothing blocks `MOD`, `M6-I`, or `MIG`)

- `D2`, `D4`, `D5`, `D6`, `D8`, `D9`, `D10` (summarized in [docs/TASKS.md](docs/TASKS.md)).

## Recent Milestones

- **2026-12-30 (`MOD-3` Neon fixes, ready for Neon re-review):** Fixed `PutNumberOrBlank` (`0` → `"0"`, `< 0`/`0xFF` → `"--"` via `specialFont`), overlay `drawWindow` occlusion on `BG0`+`BG2`, shared `BG_PAL_TEXT` + dedicated `BG2` highlight layer, selected trailing empty slot highlight in `ItemList.draw`, literal `HandCursor` spec assertions, 100-col wraps, and rebase onto `origin/master` (`1969` passed, `serialTest --rerun-tasks` green, Dokka clean, `54/54` Python tests).
- **2026-12-30 (`MOD-3`, ready for Neon review):** Built `fe8.ui.*` semantic 2D UI & Scene Kit and isolated `fe8.ui.backend.GbaSceneRenderer` backed by `RenderState`/`TileSheets`/`SoftwareRenderer` (and `GpuFrame`-compatible) with authentic 240×160 output, `0 B/frame` steady state (`1966` passed, `serialTest` green, Dokka clean, `54/54` Python tests).
- **2026-12-29 (`MOD-2b`, pushed):** Built temporary `fe8.game.bridge.LegacyEwramBridge` and test-only `fe8.testing.GbaStateCodec` with lossless round-trip parity on `ram_trace_prep_items_trade` and Prologue EWRAM dumps plus `0 B` serial sync (`1943` passed, `serialTest` green, Dokka clean, `54/54` Python tests).
- **2026-12-29 (`MOD-2a`, pushed):** Built `fe8.domain.*` pure Kotlin live game models (`GameUnit`, `Inventory`, `ItemStack`, `UnitRoster`, `PartyState`, `Convoy`, `BattleMapState`, `GameSession`) plus Neon review fixes (`deac744d` CI green).
- **2026-12-29 (`MOD-1b`, pushed):** Added `TextRepo`, `MapRepo`, `AssetRepo`, and isolated `fe8.data.loader.RomAssetLoaders`, plus all 6 Neon review fixes (`df009370` CI green).
- **2026-12-29 (`MOD-1a`, pushed):** Built `fe8.data.*` typed `GameDatabase`, `RomGameDatabaseLoader`, and VFS override support (`9e29e723` CI green).
- **2026-12-29 (ADR 0017):** Adopted Strangler-Fig modern Kotlin architecture (`fe8.{data,domain,ui}.*`), System / Feature & Migration progress tracking, single `GEMINI.md`, CI modern-boundary guard, and zero-prompt auto-selecting Builder/Reviewer skills.
- **2026-12-29 (`M6-I` Prep Menu/Deploy/Items pushed):** `PrepAtMenu`, `PrepUnitSelect`, `PrepItemScreen`, and `PrepItemTrade` (`PrepItemTrade` is the `MOD-4` migration pilot).
- **2026-12-29 (`M6-G` pushed):** `MeleeBattleAnimPlayer` (`BA-w2`) & `ClassReelPlayer` (`BA-reel-w2`), `0 B/frame`.
- **2026-12-28 (`M6-H` pushed):** Ch1–4 unit commands, `FogMap`, `GreenPhase` (`C14-w2`), `0 B/frame`.
- **2026-12-23 (`M6-F` pushed):** All map/field info screens (`IS-w`), `0 B/frame`.
