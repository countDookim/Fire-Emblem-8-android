# HANDOFF

_Updated 2026-12-29 21:00Z — **`MOD-1b` Neon fix list resolved; ready for Neon re-review.**
Rules: [GEMINI.md](GEMINI.md). Queue: [docs/TASKS.md](docs/TASKS.md). Roadmap: [docs/plans/ROADMAP.md](docs/plans/ROADMAP.md)._

## Current State

- **Branch:** `master` (local commits for `MOD-1b`, **ready for Neon review** — not pushed).
- **Workflow:** Both [`helium-milestone`](.agents/skills/helium-milestone/SKILL.md) and [`neon-review`](.agents/skills/neon-review/SKILL.md) **auto-select** their next action on startup (just type `go`). Reviewer writes fix lists directly to `.cache/neon-fix-list.md` for Builder to auto-load.
- **Completed this slice:** **`MOD-1b`** — extended `fe8.data.*` with `TextRepo` (`text/<lang>/messages.json` + multi-layer `overrides.json`), `MapRepo` / `MapDef` / `MapChangeDef` (Tiled `.tmj` + `maps/overrides/` with base-tileset fallback + extra modded chapters), and `AssetRepo` / `PaletteData` / portrait & sprite & icon defs (pre-resolved `TextureOverrides` hooks + lazy 64×80 face assembly), plus isolated `fe8.data.loader.{RomTextRepoLoader,RomMapRepoLoader,RomAssetRepoLoader}`. Addressed all 6 Neon review items (`MapRepo.kt:71` text-guard KDoc, `README.md:13` `MOD` count, portrait `(ptr, pal)` path deduplication, moving-sprite `img` dedup + AP `frameCount`/`animCount`, `RomAssetRepoLoader.load(rom, vfs)` VFS metadata merge preserving ROM 4-bank map-sprite palettes & face decoder, and `AssetRepo` palette bounds checks + KDoc). Verified parity across all 3,404 messages, all 79 maps + terrains + changes, 172 portraits (full `PortraitDef` equality), 107 standing sprites, 127 moving sprites (full `MovingSpriteDef` equality), palettes, assembled face pixels, VFS text/map/asset/texture overrides, and `0 B` steady-state reads (`1929` tests passed, `serialTest` green, Dokka clean, `54/54` Python tests).
- **Next queued tasks for `helium-milestone`:** **`MOD-2a`** (`fe8.domain.*` live game models — now the top unblocked `todo` task).
  - *Tip:* `MOD-1..MOD-3` define the core APIs every future screen and modder will use—optionally run High effort for their design or Neon review, then drop back to Medium/Medium.

## Pending Owner Device Confirmation (on latest CI APK)

- Confirmed on device: `M6-A`–`M6-D` (boot, Prologue player/enemy phase, map combat, boss AI, title Resume).
- Pending device check: `M6-E` (Prologue→Ch1, game-over screen, Easy tutorial, title menus), `M6-F` (info screens), `M6-G` (`BA-w2` melee battle anims, `BA-reel-w2` Class Reel), `M6-H` (`C14-w2` Ch1–4 unit commands, fog, green phase). See [docs/MANUAL_TEST.md](docs/MANUAL_TEST.md).

## Open Owner Decisions (`M7` advanced stages only — nothing blocks `MOD`, `M6-I`, or `MIG`)

- `D2`, `D4`, `D5`, `D6`, `D8`, `D9`, `D10` (summarized in [docs/TASKS.md](docs/TASKS.md)).

## Recent Milestones

- **2026-12-29 (`MOD-1b`, ready for Neon re-review):** Added `TextRepo`, `MapRepo`, `AssetRepo`, and isolated `fe8.data.loader.RomAssetLoaders`, plus all 6 Neon review fixes (`1929` tests passed, `serialTest` green, Dokka clean, `54/54` Python tests, `2.4%` / `9` modern files, `0 B` steady reads).
- **2026-12-29 (`MOD-1a`, pushed):** Built `fe8.data.*` typed `GameDatabase`, `RomGameDatabaseLoader`, and VFS override support (`9e29e723` CI green).
- **2026-12-29 (ADR 0017):** Adopted Strangler-Fig modern Kotlin architecture (`fe8.{data,domain,ui}.*`), System / Feature & Migration progress tracking, single `GEMINI.md`, CI modern-boundary guard, and zero-prompt auto-selecting Builder/Reviewer skills.
- **2026-12-29 (`M6-I` Prep Menu/Deploy/Items pushed):** `PrepAtMenu`, `PrepUnitSelect`, `PrepItemScreen`, and `PrepItemTrade` (`PrepItemTrade` is the `MOD-4` migration pilot).
- **2026-12-29 (`M6-G` pushed):** `MeleeBattleAnimPlayer` (`BA-w2`) & `ClassReelPlayer` (`BA-reel-w2`), `0 B/frame`.
- **2026-12-28 (`M6-H` pushed):** Ch1–4 unit commands, `FogMap`, `GreenPhase` (`C14-w2`), `0 B/frame`.
- **2026-12-23 (`M6-F` pushed):** All map/field info screens (`IS-w`), `0 B/frame`.
