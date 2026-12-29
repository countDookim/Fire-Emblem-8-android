# HANDOFF

_Updated 2026-12-29 21:37Z — **`MOD-2a` complete; ready for Neon review.**
Rules: [GEMINI.md](GEMINI.md). Queue: [docs/TASKS.md](docs/TASKS.md). Roadmap: [docs/plans/ROADMAP.md](docs/plans/ROADMAP.md)._

## Current State

- **Branch:** `master` (local commit for `MOD-2a`, **ready for Neon review** — not pushed).
- **Workflow:** Both [`helium-milestone`](.agents/skills/helium-milestone/SKILL.md) and [`neon-review`](.agents/skills/neon-review/SKILL.md) **auto-select** their next action on startup (just type `go`). Reviewer writes fix lists directly to `.cache/neon-fix-list.md` for Builder to auto-load.
- **Completed this slice:** **`MOD-2a`** — built pure Kotlin live game models in `fe8.domain.*` (`DomainEnums.kt`, `ItemStack.kt`, `GameUnit.kt`, `UnitRoster.kt`, `PartyState.kt`, `BattleMapState.kt`, `GameSession.kt`) with pre-allocated pools (62 blue / 20 green / 50 red / 5 purple = 137 slots), `@JvmInline value class ItemStack` supporting modded IDs/uses up to 65,535 with zero boxing, dedicated `leaderCharId` (no support-slot aliasing), idiomatic enums/flags (`Faction`, `UnitStatus`, `UnitStateFlag`, `ChapterMode`, `PlayStateFlag`, `TakenActionFlag`, `BattleMapFlag`, `GameOptions`), and zero EWRAM/ROM/PPU leakage (ADR 0017 compliant). Verified by `DomainModelsTest` (`8/8`, `0 B` steady-state allocations via `AllocationMeter.measureMin`) and full verification suite (`1937` tests passed, `serialTest` green, Dokka clean, `54/54` Python tests, `4.3%` / `16` modern files).
- **Next queued tasks for `helium-milestone`:** **`MOD-2b`** (temporary `LegacyEwramBridge` + test-only `GbaStateCodec`) and **`MOD-3`** (`fe8.ui.*` semantic 2D UI & Scene Kit) — both are now unblocked `todo` tasks.
  - *Tip:* `MOD-1..MOD-3` define the core APIs every future screen and modder will use—optionally run High effort for their design or Neon review, then drop back to Medium/Medium.

## Pending Owner Device Confirmation (on latest CI APK)

- Confirmed on device: `M6-A`–`M6-D` (boot, Prologue player/enemy phase, map combat, boss AI, title Resume).
- Pending device check: `M6-E` (Prologue→Ch1, game-over screen, Easy tutorial, title menus), `M6-F` (info screens), `M6-G` (`BA-w2` melee battle anims, `BA-reel-w2` Class Reel), `M6-H` (`C14-w2` Ch1–4 unit commands, fog, green phase). See [docs/MANUAL_TEST.md](docs/MANUAL_TEST.md).

## Open Owner Decisions (`M7` advanced stages only — nothing blocks `MOD`, `M6-I`, or `MIG`)

- `D2`, `D4`, `D5`, `D6`, `D8`, `D9`, `D10` (summarized in [docs/TASKS.md](docs/TASKS.md)).

## Recent Milestones

- **2026-12-29 (`MOD-2a`, ready for Neon review):** Built `fe8.domain.*` pure Kotlin live game models (`GameUnit`, `Inventory`, `ItemStack`, `UnitRoster`, `PartyState`, `Convoy`, `BattleMapState`, `GameSession`) with `0 B` steady-state mutations (`1937` tests passed, `serialTest` green, Dokka clean, `54/54` Python tests, `4.3%` / `16` modern files).
- **2026-12-29 (`MOD-1b`, pushed):** Added `TextRepo`, `MapRepo`, `AssetRepo`, and isolated `fe8.data.loader.RomAssetLoaders`, plus all 6 Neon review fixes (`df009370` CI green).
- **2026-12-29 (`MOD-1a`, pushed):** Built `fe8.data.*` typed `GameDatabase`, `RomGameDatabaseLoader`, and VFS override support (`9e29e723` CI green).
- **2026-12-29 (ADR 0017):** Adopted Strangler-Fig modern Kotlin architecture (`fe8.{data,domain,ui}.*`), System / Feature & Migration progress tracking, single `GEMINI.md`, CI modern-boundary guard, and zero-prompt auto-selecting Builder/Reviewer skills.
- **2026-12-29 (`M6-I` Prep Menu/Deploy/Items pushed):** `PrepAtMenu`, `PrepUnitSelect`, `PrepItemScreen`, and `PrepItemTrade` (`PrepItemTrade` is the `MOD-4` migration pilot).
- **2026-12-29 (`M6-G` pushed):** `MeleeBattleAnimPlayer` (`BA-w2`) & `ClassReelPlayer` (`BA-reel-w2`), `0 B/frame`.
- **2026-12-28 (`M6-H` pushed):** Ch1–4 unit commands, `FogMap`, `GreenPhase` (`C14-w2`), `0 B/frame`.
- **2026-12-23 (`M6-F` pushed):** All map/field info screens (`IS-w`), `0 B/frame`.
