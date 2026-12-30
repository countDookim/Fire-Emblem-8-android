# HANDOFF

_Updated 2026-12-30 08:55Z — **`BUG-dev1`–`BUG-dev4` Neon review fixes complete; ready for Neon review.**
Rules: [GEMINI.md](GEMINI.md). Queue: [docs/TASKS.md](docs/TASKS.md). Roadmap: [docs/plans/ROADMAP.md](docs/plans/ROADMAP.md)._

## Current State

- **Branch:** `master` (local commits for `BUG-dev1`–`BUG-dev4` + Neon review fixes, **ready for Neon review** — not pushed).
- **Workflow:** Both [`helium-milestone`](.agents/skills/helium-milestone/SKILL.md) and [`neon-review`](.agents/skills/neon-review/SKILL.md) **auto-select** their next action on startup (just type `go`). Reviewer writes fix lists directly to `.cache/neon-fix-list.md` for Builder to auto-load.
- **Completed this slice:** **`BUG-dev1`–`BUG-dev4` Neon review fixes (items 1–5)** — implemented `evCheck0BArea` (`src/eventinfo.c:1004-1023`) and registered it at `gEventListCmdInfoTable[0x0B]` to fix the Chapter 1 `EventListScr_Ch1_Misc` crash (verified against real Ch1 ROM table); added `hw.setupBackgrounds(null)` + `setDefaultColorEffects()` in `ClassReelPlayer.reelEnv.setupBackgrounds()` and verified non-blank rendered pixels + `GAME_ACTION_EVENT_RETURN` (`0`) exit; restored safe `Menu.MENU_ACT_SND6B` refusal stand-ins for unwired `Rescue`/`Drop`/`Take`/`Give`/`Talk`/`Steal`/`Armory`/`Vendor` commands in `PlayerPhaseWiring`; removed premature `setBlendConfig(0, 0x10, 0, 0)` from `OptionsScreen.configHandleExit` so active black fades stay intact; re-ran the full unfiltered suite restoring `docs/port_map.json` (`verified`: `2247`, `1953 passed` / `1950` in `progress.py`, `serialTest` green / `0 B`, Dokka clean, `54/54` Python tests, `4.3%` / `16` modern files). Deleted `.cache/neon-fix-list.md`.
- **Next queued tasks for `helium-milestone`:** **`MOD-3`** (`fe8.ui.*` semantic 2D UI & Scene Kit), followed by **`MOD-4`** (`PrepItemTrade` pilot migration) and **`MIG-1`** (Combat, Items & Level-Up migration).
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
