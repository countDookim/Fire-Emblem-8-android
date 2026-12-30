# HANDOFF

_Updated 2026-12-30 07:47Z — **`MOD-2b` Neon review fixes complete; ready for Neon review.**
Rules: [GEMINI.md](GEMINI.md). Queue: [docs/TASKS.md](docs/TASKS.md). Roadmap: [docs/plans/ROADMAP.md](docs/plans/ROADMAP.md)._

## Current State

- **Branch:** `master` (local commits for `MOD-2b` + device-bug queue + Neon fixes, **ready for Neon review** — not pushed).
- **Workflow:** Both [`helium-milestone`](.agents/skills/helium-milestone/SKILL.md) and [`neon-review`](.agents/skills/neon-review/SKILL.md) **auto-select** their next action on startup (just type `go`). Reviewer writes fix lists directly to `.cache/neon-fix-list.md` for Builder to auto-load.
- **Completed this slice:** **`MOD-2b` Neon review fixes (items 1–3)** — reverted leftover break-check mutation in `LegacyEwramBridge.kt`, enforced slot-ID match in `syncUnitFromLegacy`/`syncUnitToLegacy` and unsigned masking in `GbaStateCodec.decodeUnit`, cleared stale `Convoy.overflowItem` in `syncConvoyFromBytes` and mirrored `bmSt.itemUnk2E` (`pendingConvoyItem`) in `syncSessionFromLegacy` and `GbaStateCodec.decodeSession`, rejected modded `ItemStack` `itemId`/`uses > 0xFF` in `encodeItem16`, added targeted unit tests in `GbaStateCodecRoundTripTest`, and deleted `.cache/neon-fix-list.md`. Full suite green (`1945` passed, `serialTest` green / `0 B`, Dokka clean, `54/54` Python tests, `4.3%` / `16` modern files).
- **Next queued tasks for `helium-milestone`:** **`BUG-dev1`–`BUG-dev4`** (Priority 0 regressions from `0.1.1003` device test, queued in `af372bce`), followed by **`MOD-3`** (`fe8.ui.*` semantic 2D UI & Scene Kit) and **`MIG-1`** (Combat, Items & Level-Up migration).
  - *Tip:* `MOD-1..MOD-3` define the core APIs every future screen and modder will use—optionally run High effort for their design or Neon review, then drop back to Medium/Medium.

## Pending Owner Device Confirmation (on latest CI APK)

- Confirmed on device: `M6-A`–`M6-D` (boot, Prologue player/enemy phase, map combat, boss AI, title Resume).
- Pending device check: `M6-E` (Prologue→Ch1, game-over screen, Easy tutorial, title menus), `M6-F` (info screens), `M6-G` (`BA-w2` melee battle anims, `BA-reel-w2` Class Reel), `M6-H` (`C14-w2` Ch1–4 unit commands, fog, green phase). See [docs/MANUAL_TEST.md](docs/MANUAL_TEST.md).

## Open Owner Decisions (`M7` advanced stages only — nothing blocks `MOD`, `M6-I`, or `MIG`)

- `D2`, `D4`, `D5`, `D6`, `D8`, `D9`, `D10` (summarized in [docs/TASKS.md](docs/TASKS.md)).

## Recent Milestones

- **2026-12-29 (`MOD-2b`, ready for Neon review):** Built temporary `fe8.game.bridge.LegacyEwramBridge` and test-only `fe8.testing.GbaStateCodec` with lossless round-trip parity on `ram_trace_prep_items_trade` and Prologue EWRAM dumps plus `0 B` serial sync (`1943` passed, `serialTest` green, Dokka clean, `54/54` Python tests).
- **2026-12-29 (`MOD-2a`, pushed):** Built `fe8.domain.*` pure Kotlin live game models (`GameUnit`, `Inventory`, `ItemStack`, `UnitRoster`, `PartyState`, `Convoy`, `BattleMapState`, `GameSession`) plus Neon review fixes (`deac744d` CI green).
- **2026-12-29 (`MOD-1b`, pushed):** Added `TextRepo`, `MapRepo`, `AssetRepo`, and isolated `fe8.data.loader.RomAssetLoaders`, plus all 6 Neon review fixes (`df009370` CI green).
- **2026-12-29 (`MOD-1a`, pushed):** Built `fe8.data.*` typed `GameDatabase`, `RomGameDatabaseLoader`, and VFS override support (`9e29e723` CI green).
- **2026-12-29 (ADR 0017):** Adopted Strangler-Fig modern Kotlin architecture (`fe8.{data,domain,ui}.*`), System / Feature & Migration progress tracking, single `GEMINI.md`, CI modern-boundary guard, and zero-prompt auto-selecting Builder/Reviewer skills.
- **2026-12-29 (`M6-I` Prep Menu/Deploy/Items pushed):** `PrepAtMenu`, `PrepUnitSelect`, `PrepItemScreen`, and `PrepItemTrade` (`PrepItemTrade` is the `MOD-4` migration pilot).
- **2026-12-29 (`M6-G` pushed):** `MeleeBattleAnimPlayer` (`BA-w2`) & `ClassReelPlayer` (`BA-reel-w2`), `0 B/frame`.
- **2026-12-28 (`M6-H` pushed):** Ch1–4 unit commands, `FogMap`, `GreenPhase` (`C14-w2`), `0 B/frame`.
- **2026-12-23 (`M6-F` pushed):** All map/field info screens (`IS-w`), `0 B/frame`.
