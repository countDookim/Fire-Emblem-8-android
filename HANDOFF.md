# HANDOFF

_Updated 2026-12-29 18:52Z — **`MOD-1a` Neon re-review fix complete and ready for re-review.**
Rules: [GEMINI.md](GEMINI.md). Queue: [docs/TASKS.md](docs/TASKS.md). Roadmap: [docs/plans/ROADMAP.md](docs/plans/ROADMAP.md)._

## Current State

- **Branch:** `master` (local commit for `MOD-1a`, **ready for Neon review** — not pushed).
- **Workflow:** Both [`helium-milestone`](.agents/skills/helium-milestone/SKILL.md) and [`neon-review`](.agents/skills/neon-review/SKILL.md) **auto-select** their next action on startup (just type `go`). Reviewer writes fix lists directly to `.cache/neon-fix-list.md` for Builder to auto-load.
- **Completed this slice:** **`MOD-1a`** — built modern `fe8.data.*` typed immutable models & `GameDatabase` (`GameEnums.kt`, `DataModels.kt`, `GameDatabase.kt`, `VfsGameDatabaseLoader.kt`) plus isolated `fe8.data.loader.RomGameDatabaseLoader` (`CharacterDef`, `ClassDef`, `ItemDef`, `TerrainDef`, `ChapterDef`, `WeaponTriangleTable`, `EffectivenessTable`), with VFS full-table and multi-layer partial `data/overrides/<table>.json` merging, ROM+VFS combined loading, `MapBgmSlot` + `ChapterDef.NO_BGM`, plain unmasked item IDs, sparse chapter indexing, and `0 B` steady-state reads. All 5 initial Neon review items (`052c973e`) and the re-review `ItemDef.coversRange` `Mag / 2` minimum range floor of `5` (`703906da`, `Spec: src/bmunit.c GetUnitMagBy2Range`) are resolved and `.cache/neon-fix-list.md` is cleared.
- **Next queued tasks for `helium-milestone`:** **`MOD-1b`** (`TextRepo`, `MapRepo`, `AssetRepo`) and **`MOD-2a`** (`fe8.domain.*` live game models — both now unblocked).
  - *Tip:* `MOD-1..MOD-3` define the core APIs every future screen and modder will use—optionally run High effort for their design or Neon review, then drop back to Medium/Medium.

## Pending Owner Device Confirmation (on latest CI APK)

- Confirmed on device: `M6-A`–`M6-D` (boot, Prologue player/enemy phase, map combat, boss AI, title Resume).
- Pending device check: `M6-E` (Prologue→Ch1, game-over screen, Easy tutorial, title menus), `M6-F` (info screens), `M6-G` (`BA-w2` melee battle anims, `BA-reel-w2` Class Reel), `M6-H` (`C14-w2` Ch1–4 unit commands, fog, green phase). See [docs/MANUAL_TEST.md](docs/MANUAL_TEST.md).

## Open Owner Decisions (`M7` advanced stages only — nothing blocks `MOD`, `M6-I`, or `MIG`)

- `D2`, `D4`, `D5`, `D6`, `D8`, `D9`, `D10` (summarized in [docs/TASKS.md](docs/TASKS.md)).

## Recent Milestones

- **2026-12-29 (`MOD-1a`, ready for Neon re-review):** Applied all 5 Neon review fixes: plain `GameDatabase.item(itemId)` (no `0xFF` mask, supports IDs > 255), removed `ItemDef.{encodedRange,effectiveMaxUses}`, added `MapBgmSlot`/`ChapterDef.NO_BGM`/`hasBgm` & semantic range helpers, added combined ROM+VFS and override-only ROM loading with `EffectivenessTable` parity & `"effectivenessKind"` override support, fixed sparse chapter indexing + `"mapCrackedWallHealth"` alias + `u8` `promotionGains`, wrapped all lines > 100 cols, and regenerated progress (`1921` tests passed, `1918` in README, `54/54` Python tests, Dokka clean, `0 B` steady reads).
- **2026-12-29 (ADR 0017):** Adopted Strangler-Fig modern Kotlin architecture (`fe8.{data,domain,ui}.*`), System / Feature & Migration progress tracking, single `GEMINI.md`, CI modern-boundary guard, and zero-prompt auto-selecting Builder/Reviewer skills.
- **2026-12-29 (`M6-I` Prep Menu/Deploy/Items pushed):** `PrepAtMenu`, `PrepUnitSelect`, `PrepItemScreen`, and `PrepItemTrade` (`PrepItemTrade` is the `MOD-4` migration pilot).
- **2026-12-29 (`M6-G` pushed):** `MeleeBattleAnimPlayer` (`BA-w2`) & `ClassReelPlayer` (`BA-reel-w2`), `0 B/frame`.
- **2026-12-28 (`M6-H` pushed):** Ch1–4 unit commands, `FogMap`, `GreenPhase` (`C14-w2`), `0 B/frame`.
- **2026-12-23 (`M6-F` pushed):** All map/field info screens (`IS-w`), `0 B/frame`.
