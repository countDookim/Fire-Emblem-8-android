# Architecture

## Principles
1. **Exact vanilla behavior, modern Kotlin design ([ADR 0017](docs/decisions/0017-modern-architecture-incremental-migration.md)):**
   The C decomp is the **behavioral specification** and headless mGBA is the **behavioral oracle**. New
   and migrated code is idiomatic, scalable Kotlin (`fe8.data.*`, `fe8.domain.*`, `fe8.ui.*`) with zero
   GBA memory mimicry, ROM address reads, or PPU register leakage.
2. **Strangler-Fig incremental migration:** Existing legacy `fe8.game.*` code continues running and passing
   differential tests through temporary bridges (`LegacyEwramBridge`) while features are built on—and
   legacy systems are migrated to—the modern core one vertical slice at a time.
3. **Moddable by construction ([ADR 0016](docs/decisions/0016-faithful-vanilla-extensive-mods.md), [MODDING.md](MODDING.md)):**
   The imported ROM is decoded once at load into typed `fe8.data.*` repositories layered with VFS mod
   overrides. Gameplay systems depend on clean interfaces (`CombatRules`, `AiStrategy`, `CameraPolicy`,
   `InputIntent`) and typed domain objects—never raw ROM pointers or proc internals.
4. **Structural performance built in; micro-optimization after profiling:**
   Zero per-frame allocations in steady state (`:testing:serialTest`), one-time startup decoding into
   compact arrays/pools, and CI frame-time budgets (`:testing:benchmark`). All modules except `:app` are
   pure Kotlin/JVM (Android-free).
5. **Strict module & package layering (CI-enforced in `tools/tests/test_layering.py`):**
   - `gba.*` knows neither `gbafe.*` nor `fe8.*` ([ADR 0012](docs/decisions/0012-gba-library.md)).
   - `gbafe.*` never references `fe8.*` ([ADR 0010](docs/decisions/0010-multi-game-reuse.md)).
   - Modern packages (`fe8.data.*`, `fe8.domain.*`, `fe8.ui.*`) never reference `0x08xxxxxx` ROM addresses,
     `RomView`, `StructCodec`, `BgHardware`, or `OamBuffer`.

## Target Layering inside `:game`

```
app (Android shell: GLES 3.0, AudioTrack, Compose launcher, ROM import)
 └─► game
      ├── fe8.ui.*      Semantic 2D UI kit & screen state machines (Screen, UiWindow, PortraitView, ...)
      ├── fe8.domain.*  Pure Kotlin game state & rules (GameUnit, Inventory, BattleMap, CombatRules, AiStrategy)
      ├── fe8.data.*    Typed repositories decoded once from ROM + VFS mod overrides (GameDatabase)
      └── fe8.game.*    Legacy C-ported subsystems + temporary bridges (shrunk & retired slice by slice)
           └─► engine:{core,data,input,render,script,text,save,extract}  (gbafe.*)
           └─► gba:{vfs,data,core,render,input,audio,extract}           (gba.*)
testing ──► game, gba:testkit (GbaStateCodec decodes mGBA RAM snapshots for behavioral tests)
tools:extract ──► engine:extract (CLI only; never shipped)
```

All `gba:*` (except `gba:testkit`), `engine:*`, and `game` are Kotlin Multiplatform (`commonMain`; `jvm` +
`android` targets, [ADR 0013](docs/decisions/0013-kmp-targets.md)); `gba:testkit`, `testing`, and
`tools:extract` are plain JVM; `app` is Android.

| Module | Holds | Status |
|---|---|---|
| `gba:vfs` | Layered VFS, mod manifest, texture overrides | working |
| `gba:data` | LZ77, tile, colour decoders; JSON reader | working |
| `gba:core` | Fixed-step clock + loop (59.7275 Hz), event bus, cart SRAM, `VerifiesPort` (legacy) | working |
| `gba:input` | `GameAction`, `InputFrame`, `TouchButtons`, `UiElements`, button map | working |
| `gba:render` | `RenderState`, `SoftwareRenderer`, `GpuFrame` + `PackedCompositor` (shader spec), `TileSheets`, `FrameBuffer`, `BgAffine`, `HBlankLines` | software + GPU |
| `gba:audio` | m4a sequencer, DirectSound mixer + CGB/PSG, `M4aDriver`, `PcmStream`, `AudioSink` | working |
| `gba:extract` | Generic extraction helpers (`Json`, `Symbols`, `IndexedPng`, `RomImporter`) | working |
| `gba:testkit` | `ReferenceData`, `RamSymbols`, `AllocationMeter`, `MgbaColorMath`, test-only `GbaStateCodec` (planned `MOD-2`) | working |
| `engine:core` | Game clock, vanilla-exact RNG, procs (legacy), flags/vars, feature flags, mechanics contracts | working |
| `engine:data` | TSA decoder; compiled table contracts | working |
| `engine:input` | `KeyStatus`, `KeyComboReset`, semantic input contracts | working |
| `engine:render` | Low-level render bridge (`LcdControl`, `BgHardware`, `OamBuffer`, fades, HBlank) backing the modern `fe8.ui` renderer | working |
| `engine:script` | `.fe8s` parser + assembler, `ScriptVm` contract | working |
| `engine:save` | Versioned `SaveContainer` v1, FE checksums, mod save sections | working |
| `engine:text` | Text tags, Huffman decoder | working |
| `engine:extract` | File-free ROM → asset extraction core (JSON/PNG/Tiled/MIDI/WAV/`.fe8s`), used by `:app` and `tools:extract` | working |
| `game` | Modern core (`fe8.data.*`, `fe8.domain.*`, `fe8.ui.*` — starting in `MOD-1..MOD-4`) + legacy playable `fe8.game.*` (Prologue, Ch1–4, info screens, melee battle anims, Class Reel, Prep menu/deploy/items) | migrating incrementally |
| `testing` | Behavioral & legacy differential tests vs headless mGBA, ROM golden tests, `0 B/frame` serial checks, benchmark | working |
| `app` | Android shell: ROM import, Compose launcher, GLES 3.0 `GpuBackend`, `AudioTrackSink`, gamepad + touch overlay | playable |

## Frame loop & rendering
`GameLoop.frame(now)` runs per display refresh on the GL thread. `FixedStepClock` steps at exact GBA frame
cadence (`2^24 Hz / 280 896 cycles ≈ 59.7275 Hz`) with a catch-up cap; logic never reads wall time so
headless tests replay mGBA input streams deterministically.

Rendering uses one semantic render state ([ADR 0008](docs/decisions/0008-render-model.md)) with two
pixel-matched backends: software (JVM reference) and OpenGL ES 3.0 (`app/GpuBackend` compositing 240×160
into an FBO with aspect-correct nearest scaling, verified via `tools/shader_parity.mjs`). Modern screens in
`fe8.ui.*` emit high-level 2D commands (`UiWindow`, `PortraitView`, `ItemList`, `MapView`, `SpriteActor`)
that compile down to this renderer without exposing GBA hardware registers to game code.

## Verification pipeline
```
ROM repo: rom/baserom.gba ─► mgba-harness (headless mGBA 0.10.5) + reference/scripts/*.txt
          ─► reference/out/<script>/{manifest,inputs.bin,<dump>.{ewram,iwram,frame.rgb,...}}
          ─► release assets-<sha> ─► $FE8_ASSETS (tools/setup.sh / CI)
code repo: :testing behavioral tests replay inputs & compare domain state/frames via GbaStateCodec
          ─► JUnit XML + repo metrics ─► tools/progress.py ─► README System/Feature & Migration table
```

- Active work queue: [docs/TASKS.md](docs/TASKS.md) (`MOD` foundation → modern `BUILD` & `MIGRATE` slices).
- Milestones & owner decisions: [docs/plans/ROADMAP.md](docs/plans/ROADMAP.md).
- Device testing checklist: [docs/MANUAL_TEST.md](docs/MANUAL_TEST.md).
