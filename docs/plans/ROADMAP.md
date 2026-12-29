# Roadmap

High-level milestone plan ([ADR 0017](decisions/0017-modern-architecture-incremental-migration.md)).
Active task queue: [docs/TASKS.md](../TASKS.md). Workflow rules: [GEMINI.md](../../GEMINI.md).
Completed history: [TASKS-done-archive.md](TASKS-done-archive.md).

## Architectural Direction (2026-12-29, ADR 0017)

1. **Exact same game, modern Android/Kotlin codebase:** Unmodded gameplay, RNG, audio, and 240×160 feel stay
   1:1 with vanilla FE8, while all new and migrated code uses clean, moddable Kotlin (`fe8.data.*`,
   `fe8.domain.*`, `fe8.ui.*`) with zero GBA EWRAM/ROM/PPU leakage.
2. **Incremental Strangler-Fig migration:** Keep the playable Android APK and existing differential tests
   green at every commit. Build the modern core (`MOD-1..MOD-4`), build all remaining features (`M6-I`,
   `M6-J`) directly on it, and replace legacy `fe8.game.*` subsystems slice by slice (`MIG-1..MIG-5`).
3. **Behavioral verification:** Headless mGBA captures remain the ground-truth oracle, verified against
   domain models via test-only `GbaStateCodec` in `:testing` and behavioral break-checks (replacing 1:1
   C-function counting).
4. **Structural performance now, micro-optimization later:** Enforce `0 B/frame` steady-state allocations
   (`:testing:serialTest`) and one-time startup decoding while building; micro-optimize only measured device
   hotspots after profiling.

## Owner Decisions

- **Scope (2026-11-11):** Link-cable play (`sio_*`) and retail GBA debug menus are out of scope.
- **No game content in repo or APKs (2026-11-08, ADR 0011):** Player supplies `.gba` on device; debug and
  release APKs bundle zero game data.
- **Extensive modding + faithful vanilla (2026-11-15, ADR 0016):** Data, maps, scripts, text, graphics,
  audio, and executable logic (AI, combat/turn rules, camera/viewport, semantic input) are all moddable;
  disabling mods restores exact vanilla behavior.
- **Modern architecture & incremental migration (2026-12-29, ADR 0017):** Replace 1:1 C-function porting
  with `fe8.{data,domain,ui}.*`, System / Feature & Migration progress tracking, single `GEMINI.md`, and
  auto-selecting `helium-milestone` / `neon-review` skills.
- **Open `M7` decisions:** `D2`, `D4`, `D5`, `D6`, `D8`, `D9`, `D10` (tracked in [TASKS.md](../TASKS.md)).

## Milestones

| Track | Milestone | Player-Visible Exit / Deliverable | Status |
|---|---|---|---|
| `M0`–`M5` | Engine, render, audio, extractors, VFS, saves | Playable boot to title; ROM import on device | Closed |
| `M6-A`–`M6-D` | Opening, Prologue Player Phase, Map Combat, Prologue Enemy Phase | Prologue playable through enemy phase | Closed (owner-confirmed) |
| `M6-E` | Prologue Victory, Save, Ch1 Handoff, game-over, Easy Tutorial | Full Prologue → Ch1 transition & title save menu | Wired (pending device check) |
| `M6-F` | Info Screens | Stat screen, help boxes, unit list, status, options, guide, minimap, suspend | Wired (pending device check) |
| `M6-G` | Battle Animations & Class Reel | Full-screen melee animations + title-idle Class Reel | Wired (pending device check); variants in `BA-variants` |
| `M6-H` | Chapters 1–4 Systems | Items, trade, rescue, visit, seize, talk/recruit, green phase, staves, keys, steal, shops, fog | Wired (pending device check) |
| **`MOD`** | **Modern Kotlin Foundation (`MOD-1..MOD-4`)** | `GameDatabase` (ROM + VFS), `GameUnit` + `GbaStateCodec`/`LegacyEwramBridge`, `UiKit`, `PrepItemTrade` pilot | **Next (Priority 1)** |
| **`M6-I`** | **Battle Preparations & Free-Roam WorldMap** | Complete Prep screens + world-map travel, shops, skirmishes, Tower dungeon (built on `MOD`) | In progress (Menu/Deploy/Items done) |
| **`MIG`** | **Strangler-Fig Legacy Migration (`MIG-1..MIG-5`)** | Migrate Combat, Map/Camera/Input, AI (incl. `M6-D2`), Events/Saves/Audio, and retire `Fe8Boot`/EWRAM | Queued after `MOD` |
| **`M6-J`** | **Late Game, Extras, Spells & Dragons** | Promotion, Arena, Supports, Route Split, Dance/Summon/Ballista/Staves/Traps/Weather, Endings, Extras, Spells, Dragons | Queued |
| **`M6-P`** | **Cross-Chapter Polish & Launcher Icon** | Hard autolevel, collisions, gold/overflow popups, rankings, original vector launcher icon (`APP-icon3`) | Queued |
| **`M7`** | **Mod Loader, Executable Logic & Debug Tools** | Turnkey `.zip`/folder mod loader, launcher mod manager, executable-logic runtime, debug menu, author SDK docs | Design + S1 ready |

## User-Report Issues

All earlier reported items (#4–#11) are resolved or tracked in `docs/TASKS.md`:
- Pending owner device confirmation on latest CI APK: `M6-E` (Prologue→Ch1, game-over, title menus),
  `M6-F` (info screens), `M6-G` (`BA-w2` melee anims, `BA-reel-w2` Class Reel), `M6-H` (Ch1–4 commands, fog,
  green phase).
- Open low-priority request: original vector Android launcher icon (`APP-icon3`, Issue #9).
