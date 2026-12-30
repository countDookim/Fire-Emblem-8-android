# HANDOFF

_Updated 2026-12-30 14:10Z — **`BUG-dev1b` Class Reel graphics fix & tooling/doc sync approved and pushed to `origin/master`.**
Rules: [GEMINI.md](GEMINI.md). Queue: [docs/TASKS.md](docs/TASKS.md). Roadmap: [docs/plans/ROADMAP.md](docs/plans/ROADMAP.md)._

## Current State

- **Branch:** `master` (synced with `origin/master` after Neon review approval of `343302f6` + `8909376b`; clean working tree).
- **Workflow:** Both [`helium-milestone`](.agents/skills/helium-milestone/SKILL.md) and [`neon-review`](.agents/skills/neon-review/SKILL.md) **auto-select** their next action on startup (just type `go`). Reviewer writes fix lists directly to `.cache/neon-fix-list.md` for Builder to auto-load.
- **Completed this slice:** Fixed **`BUG-dev1b`** (`ClassReelPlayer.kt`, `Fe8Boot.kt`): restored `ClassIntro_Init` mode 1 `INTRO_BG_CONFIG` (`BG2` tile offset `0x8000`, `screenSize=1`, prio 0; `BG0` off until flare), bottom-row-first `BgTilemap.applyTsa`/`applyByteTsa`, real `Copy2dChr` OBJ letter glyphs (`gUnknown_08A2F2C0`) with `"Kn."→"Knight"` expansion, affine letter scaling/fades (`sprites.putExt` + `oam.setObjAffine`), weapon icons (`sSpriteLut_08A2F1D0`), `FlareFX`/`BurstFX`, and showcase mode 0 `InfoBg`/`UiBox`/stats (`drawShowcaseStats`)/`WIN0` wipe-in/`Img_ClassReel_ClassNameLetters`/gauge pips/`gClassDisplayFontData` banner sprites, parallel 400-frame `sub_80B3C14` timer, and clean exit reset (removing placeholder sprite tiles & double sprite push). Verified in `ClassReelWireTest` (2/2 break-checks), `DeviceBugRegressionsTest`, and `TitleIdleBootTest` (`RUN_FRAMES = 14500`). Full verification: `1974` passed, `serialTest --rerun-tasks` green, Dokka clean, `54/54` Python tests, zero diff from `progress.py --write`.
- **Next queued tasks for `helium-milestone`:** **`BUG-dev4b`** (Options exit flash — note: Prologue `OptionsWireTest` `f1545..f1561` verified clean black `f1551..f1554` & monotonic fade-in `f1555..f1558`; check Ch1/`camera != 0` or Android GL sync next) and **`BUG-dev2b`** (full-screen melee battle anims), then **`MOD-4`** (`PrepItemTrade` pilot migration).

## Pending Owner Device Confirmation (on latest CI APK)

- Confirmed on device: `M6-A`–`M6-D` (boot, Prologue player/enemy phase, map combat, boss AI, title Resume).
- Pending device check: `M6-E` (Prologue→Ch1, game-over screen, Easy tutorial, title menus), `M6-F` (info screens), `M6-G` (`BA-w2` melee battle anims, `BA-reel-w2` Class Reel), `M6-H` (`C14-w2` Ch1–4 unit commands, fog, green phase). See [docs/MANUAL_TEST.md](docs/MANUAL_TEST.md).

## Open Owner Decisions (`M7` advanced stages only — nothing blocks `MOD`, `M6-I`, or `MIG`)

- `D2`, `D4`, `D5`, `D6`, `D8`, `D9`, `D10` (summarized in [docs/TASKS.md](docs/TASKS.md)).

## Recent Milestones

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
