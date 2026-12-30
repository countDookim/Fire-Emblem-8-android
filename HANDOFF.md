# HANDOFF

_Updated 2026-12-30 11:09Z — **`MOD-3` (`fe8.ui.*` semantic 2D UI & Scene Kit) + Neon review fixes complete; ready for Neon re-review.**
Rules: [GEMINI.md](GEMINI.md). Queue: [docs/TASKS.md](docs/TASKS.md). Roadmap: [docs/plans/ROADMAP.md](docs/plans/ROADMAP.md)._

## Current State

- **Branch:** `master` (local `MOD-3` + Neon review fix commits **ready for Neon re-review** — not pushed; rebased onto `origin/master` `ea7953ca` while leaving owner's separate local `app/`/`gba/input/`/`docs/MANUAL_TEST.md`/`docs/TASKS.md` edits untouched).
- **Workflow:** Both [`helium-milestone`](.agents/skills/helium-milestone/SKILL.md) and [`neon-review`](.agents/skills/neon-review/SKILL.md) **auto-select** their next action on startup (just type `go`). Reviewer writes fix lists directly to `.cache/neon-fix-list.md` for Builder to auto-load.
- **Completed this slice:** **`MOD-3`** + all 6 Neon review fixes — Built `fe8.ui.*` semantic 2D UI & Scene Kit (`UiInput.kt`, `SceneRenderer.kt`, `Screen.kt`, `UiAssets.kt`, `UiComponents.kt`) and isolated `fe8.ui.backend.GbaSceneRenderer` backed directly by `gba.render.RenderState` + `TileSheets` + `SoftwareRenderer` (directly consumable by Android OpenGL ES 3.0 `GpuFrame`) with zero `BgHardware`/`OamBuffer`/`Proc`/`0x08` leakage into screens. Neon review fixes applied: `drawNumberOrBlank` parity (`0` → `"0"`, `< 0`/`0xFF` → `"--"` via optional `fonts/special.{json,png}`), overlay `drawWindow` occluding covered `BG0`+`BG2` tiles, shared `BG_PAL_TEXT` bank for `WHITE..GREEN` + dedicated `BG2` highlight layer (`BLACK` on bank 5), `ItemList.draw` highlighting selected trailing empty slot, literal spec offsets in `UiKitTest` (`108`, `38`), and 100-col wrapping + rebase onto `origin/master`. Verified (`1969` passed, `:testing:serialTest --rerun-tasks` green, Dokka clean, `54/54` Python tests incl. `test_layering.py`). Unblocked `MOD-4` and `BA-variants`.
- **Next queued tasks for `helium-milestone`:** **`MOD-4`** (`PrepItemTrade` pilot migration onto `fe8.ui.prep.PrepItemTradeScreen` + `fe8.domain.prep.TradeLogic`, deleting legacy `PrepItemTrade.kt`), followed by **`MIG-1`** (Combat, Items & Level-Up migration).
  - *Tip:* `MOD-1..MOD-3` define the core APIs every future screen and modder will use—optionally run High effort for `MOD-3` Neon review, then drop back to Medium/Medium.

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
