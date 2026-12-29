# 0017 — Modern Kotlin architecture & Strangler-Fig incremental migration

**Status.** Accepted (owner, 2026-12-29). Supersedes the 1:1 C-function porting, ROM-only gameplay reads, and C-function progress counting of [0006](0006-verification-policy.md), [0014](0014-roadmap-scope-capture-first.md), and [0015](0015-rom-base-mod-overrides.md).

## Context
The project's original goal is the **exact same Fire Emblem 8 game**—identical gameplay rules, RNG, timing, audio, and 240×160 feel—written as a **modern, scalable, Android-native Kotlin app** that any Android developer can read and mod.

In practice, per-C-function progress tracking (`verified / 7732` decomp functions), `<= 8`-function `PORT` tasks, and `calls.txt` audits pushed agents into 1:1 C transliteration: raw EWRAM byte arrays (`UnitTable` at `0x0202BE4C`), 879 `0x08xxxxxx` ROM reads in `game/`, bit-packed GBA struct fields (`unk29`), GBA PPU register calls (`BG_EnableSyncByMask`, `OAM2`), and 30–50 method `*Hooks` glue interfaces. Meanwhile, the extracted JSON/Tiled/PNG/MIDI pipeline sits unused by production code.

## Decision
Adopt an **incremental Strangler-Fig migration** that keeps the Android APK playable and all existing tests green at every commit while replacing GBA-shaped internals from the inside out:

1. **Modern package boundaries inside `:game` (CI-enforced in `tools/tests/test_layering.py`):**
   - `fe8.data.*` — Typed read-only definitions (`CharacterDef`, `ClassDef`, `ItemDef`, `ChapterDef`, `MapDef`, `TextRepo`) loaded **once at startup** from the imported ROM plus VFS mod overrides into compact, zero-allocation tables.
   - `fe8.domain.*` — Pure Kotlin game state and rules (`GameUnit`, `Inventory`, `UnitRoster`, `BattleMap`, `CombatRules`, `AiStrategy`, `GameSession`), pre-allocated/pooled for `0 B/frame` steady state.
   - `fe8.ui.*` — Reusable 2D game UI kit and screen state machines (`Screen`, `ScreenStack`, `UiWindow`, `PortraitView`, `ItemList`, `HandCursor`, `MapView`, `ScreenFade`) rendering authentic 240×160 FE8 pixel art over the existing OpenGL ES 3.0 / software backend.
   - **Hard boundary rule:** Zero `0x08xxxxxx` ROM address literals, zero `RomView`, zero `StructCodec`/EWRAM offsets, zero `BgHardware`/`OamBuffer`/`Proc` imports, and zero monolithic `*Hooks` mirrors inside `fe8.data.*`, `fe8.domain.*`, or `fe8.ui.*`.
   - Existing `fe8.game.*` code stays untouched as **legacy** until migrated slice by slice via temporary bridges (`LegacyEwramBridge`), then deleted.

2. **Decomp = behavioral spec; mGBA = behavioral oracle (not a code template):**
   - Read the C decomp and mGBA captures to understand **exact game behavior, math, edge cases, RNG draw order, and timing**—then write clean, idiomatic, mod-friendly Kotlin.
   - Verify modern systems **behaviorally** against mGBA captures using a test-only `GbaStateCodec` in `:testing` (mapping mGBA EWRAM/VRAM snapshots ↔ `GameUnit`/`GameSession`/frame checks) and behavioral mutation break-checks—not 1:1 C-function names or `calls.txt` traces.
   - Existing legacy `@VerifiesPort` tests stay intact until their subsystems are migrated.

3. **Two-tier optimization policy:**
   - **Structural performance while building:** `0 B/frame` steady-state allocations (`:testing:serialTest`), one-time startup decoding, O(1) indexed lookups, dirty-flag redraws, and CI frame-time budget (`:testing:benchmark`).
   - **Micro-optimization only after profiling:** Never sacrifice readability for GBA-era bit-packing or manual bit-twiddling; optimize measured bottlenecks on real Android hardware after features work.

4. **System / Feature & Migration progress tracking:**
   - Replace the `README.md` C-function progress bar (`X / 7732`) with a **System / Feature & Migration table** plus automated **Modernization Health** metrics (modern vs. legacy file counts, remaining ROM-address reads, and remaining `*Hooks` interfaces in `game/`).

5. **Single instruction file (`GEMINI.md`) and auto-selecting skills:**
   - Retire multi-assistant sync (`CLAUDE.md`, `GPT.md`, `AGENT_INSTRUCTIONS.template.md`, `sync_agent_instructions.py`); edit `GEMINI.md` directly.
   - Builder (`helium-milestone`) and Reviewer (`neon-review`) skills automatically determine the next action from git state, `.cache/neon-fix-list.md`, `HANDOFF.md`, and `docs/TASKS.md`.

## Consequences
- New features (starting with `MOD-1..MOD-4`, then remaining `M6-I`/`M6-J` screens) are clean, scalable, and immediately moddable by any Android/Kotlin developer.
- Modding data overrides (`data/*.json`, `.tmj`, `text/*.json`) and clean interfaces (`CombatRules`, `AiStrategy`, `CameraController`, `InputIntent`) become part of the core architecture instead of an M7 retrofit.
- Legacy C-ported files are retired incrementally without breaking the playable APK or losing differential verification against mGBA.
