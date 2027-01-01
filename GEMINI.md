# Instructions for Gemini sessions

Development uses a **two-chat workflow** on `/home/dookim/FE8/Fire-Emblem-8-android` (C decomp behavioral spec at `/home/dookim/FE8/fireemblem8u/`, ROM capture repo at `/home/dookim/FE8/Fire-Emblem-8-rom`):

- **Chat 1 — Builder (`helium-milestone`, Helium Medium by default; High only for `MOD-1..MOD-3` API design if requested):** Automatically selects the next unblocked task (fix list → `wip/*` → failing CI → next `MIG` slice in `docs/TASKS.md`, rule 12), executes sequentially directly in the main checkout, verifies locally, and **commits on `master` without pushing**.
- **Chat 2 — Reviewer (`neon-review`, Neon Medium by default; High optional for `MOD-1..MOD-3` reviews):** Automatically audits `origin/master..master` for behavioral parity, modern Kotlin/moddability quality, `0 B/frame` steady allocations, and CI guards. If issues exist, writes `.cache/neon-fix-list.md` for Helium to auto-pick up without pushing; once clean, **pushes `master` to `origin/master`** and watches CI until green.

---

1. **Auto-start & priority.** Read `HANDOFF.md` and the active section of `docs/TASKS.md`; follow `docs/PROJECT_BRIEF.md` and `docs/decisions/0017-modern-architecture-incremental-migration.md`. No token/usage reporting. Check recent GitHub `user-report` issues (`gh issue list --state all --limit 10 --json number,title,state,updatedAt`) updated after `HANDOFF.md`'s `_Updated` timestamp; log bugs in `docs/TASKS.md` and reply on the issue, but do not fix them while rule 12 applies.
2. **Environment & disk hygiene.** Source `.assets.env` (or export `FE8_ASSETS=/home/dookim/FE8/Fire-Emblem-8-android/.assets` and `ANDROID_HOME=$HOME/android-sdk`). Temporary files go in `$HOME/.cache/fe8-tmp/<task-id>/` and are deleted when done. Keep the repo clean (`git fetch && git rebase --rebase-merges origin/master`, no extra copies or `.claude/worktrees/`). Stop Gradle daemons when idle (`flock -n /home/dookim/FE8/Fire-Emblem-8-android/.gradle/agent-checks.lock ./gradlew --stop || true`).
3. **Zero ROM or game content in source or APKs.** Never commit the ROM or anything extracted from it (bytes, text, glyphs, dumps, assets). **No APK—debug or release—bundles game data** (`docs/decisions/0011-player-supplied-rom.md`). CI's `check_no_game_content.py` guards APKs and `check_no_game_text_in_source.py` guards tracked sources/docs against multi-word game text (use decomp constants/IDs). Tests read runtime `FE8_ASSETS`.
4. **Modern Kotlin architecture — no C/GBA transliteration (ADR 0017).** Write scalable, idiomatic Kotlin that any Android developer can read and mod:
   - Treat the C decomp as a **behavioral spec** (exact rules, formulas, edge cases, RNG draw order, timing), **never** as a structural template.
   - All new and migrated code lives in `fe8.data.*` (typed definitions loaded once from ROM + VFS overrides), `fe8.domain.*` (pure Kotlin game models & rules), or `fe8.ui.*` (semantic 2D UI kit & screen state machines).
   - **Forbidden in `fe8.data.*`, `fe8.domain.*`, `fe8.ui.*` (CI-enforced):** `0x08xxxxxx`/`0x09xxxxxx` ROM address literals, `RomView`, `StructCodec`/EWRAM offsets, `unkXX`/bit-packed GBA struct fields, GBA PPU calls (`BgHardware`, `OamBuffer`, `BG_EnableSyncByMask`, `OAM2`, `DISPCNT`, `TileMap_FillRect`), GBA `Proc_Goto` scripts, and 30-method `*Hooks` callback interfaces.
   - Legacy `fe8.game.*` is being retired: never add files to it. Each subsystem is replaced slice by slice via temporary bridges (`LegacyEwramBridge`), then deleted (rule 12).
5. **Behavioral verification & break-checking.** Headless mGBA captures remain the behavioral oracle:
   - **Modern code (`ARCH` / `BUILD` / `MIGRATE`):** Verify exact gameplay behavior, RNG order, edge cases, and visual parity against mGBA captures via test-only `GbaStateCodec` in `:testing` (translating mGBA RAM snapshots ↔ domain objects). Cite the relevant decomp file(s) in KDoc as behavioral reference (`Spec: src/<file>.c`). Break-check key behavioral invariants (mutate rule/math/transition → confirm test fails → revert → confirm green). Never add `assumeTrue` skips outside `FE8_ASSETS`.
   - **Legacy unmigrated code:** Keep existing `@VerifiesPort` tests passing until migrated; do not add new 1:1 C-function `PORT` boilerplate.
6. **Moddability, layering & two-tier optimization.**
   - **Moddable by construction (ADR 0016/0017):** Vanilla stays 1:1 bit-exact; expose clean repositories, strategy/policy interfaces (`CombatRules`, `AiStrategy`, `CameraPolicy`, `InputIntent`), and event hooks as systems are built or migrated.
   - **Strict package layering (CI-enforced):** `gba.*` imports neither `gbafe.*` nor `fe8.*`; `gbafe.*` never references `fe8.*`; `fe8.{data,domain,ui}.*` never references legacy GBA memory/PPU APIs. Respect `explicitApi()`.
   - **Structural performance now, micro-optimization later:** Enforce **`0 B/frame` steady-state allocations** (`:testing:serialTest`), one-time startup decoding into compact arrays/pools, O(1) lookups, and dirty-flag redraws while building. In `@Tag("serial")` allocation tests, always guard with `if (AllocationMeter.supported)` and use `AllocationMeter.measureMin(warmup = ..., iterations = ...)` (never single-pass `AllocationMeter.current()`, which flakes under CI JIT compilation). Never trade readability for GBA bit-packing; micro-optimize only measured hotspots after profiling on device.
7. **Branch, commit & push convention.** Default branch is `master`.
   - **Builder:** Commit locally on `master` after each completed, green task. If stopped mid-task before tests pass, save unfinished work on local `wip/<task-id>` and leave `master` clean. **Never push `Fire-Emblem-8-android` from Builder.**
   - **Reviewer:** Never silently rewrite gameplay code during review; write actionable `file:line` + rule findings to `.cache/neon-fix-list.md`. Once clean and verified, delete `.cache/neon-fix-list.md`, **push `master` to `origin/master`**, and watch CI until green.
8. **Token efficiency & verification suite.** Keep replies, commits, and `HANDOFF.md` concise. During work, run targeted tests (`./tools/test.sh <TestClass>` or `./gradlew :testing:test --tests ...` under `flock /home/dookim/FE8/Fire-Emblem-8-android/.gradle/agent-checks.lock`). At slice/milestone completion, run the full verification suite:
   - `./gradlew :testing:test jvmTest`
   - `./gradlew :testing:serialTest --rerun-tasks` (`0 B/frame` steady allocations)
   - `./gradlew :dokkaLint -Pfe8.docs=true` (or `./gradlew :dokkaGenerate -Pfe8.docs=true` for full HTML site)
   - `FE8_ASSETS=/home/dookim/FE8/Fire-Emblem-8-android/.assets python3 tools/check_no_game_text_in_source.py`
   - `python3 tools/standins.py --write && python3 tools/standins.py --check`
   - `python3 tools/unverified.py --write && python3 tools/unverified.py --check`
   - `python3 tools/progress.py --write --check`
   - `python3 tools/ci_summary.py true`
   - `python3 -m unittest discover -s tools/tests`
   On CI failure, check step conclusions first, then `tail -n 80` of the failing job.
9. **Kotlin style & KDocs.** Follow Google's Android Kotlin style guide (4-space indent, 100 columns, no wildcard imports) for new/changed code; do not mass-reformat untouched files. Every public declaration has meaningful KDoc explaining what it does in game terms (never restating code or documenting raw GBA struct offsets in modern modules).
10. **Task kinds, ordering & UTC timestamps.** `docs/TASKS.md` is the single canonical queue; rule 12 sets the order. Task kinds:
    - `ARCH` — Modern foundation (`GameDatabase`, `GameUnit`/`GbaStateCodec`, `UiKit`).
    - `CAP` — New mGBA behavioral capture in `Fire-Emblem-8-rom` (all prior runs stay byte-identical; publish all 7 release assets via `gh release create assets-<sha> ... --latest` because `publish-assets` is disabled; sync `.assets/` and register in `M4aRuns.kt`).
    - `BUILD` — Implement a game feature/screen cleanly in `fe8.{data,domain,ui}.*`, verified behaviorally against mGBA.
    - `MIGRATE` — Strangle and replace a legacy `fe8.game.*` subsystem with modern Kotlin, deleting obsolete legacy code when tests pass.
    - `WIRE` / `APP` — End-to-end integration (`0 B/frame` + `MANUAL_TEST.md`) or Android shell work in `:app`.
    Move completed rows to `docs/plans/TASKS-done-archive.md`. Format all timestamps in UTC (`HH:MMZ` via `date -u +%H:%MZ`).
11. **Manual testing & release hygiene.** Update `docs/MANUAL_TEST.md` whenever player-visible behavior changes and give the owner concrete steps, expected outcomes, known limits, commit hash, and APK status. Retain only the latest successful `master` build outputs (CI prunes superseded artifacts).
12. **Migration first (owner decision, 2027-01-01).** Finishing `MIG-2`..`MIG-5` comes before bug fixes, battle-screen polish and new features. This rule overrides any other order in the docs or skills until every `MIG` row is done.
    - **Work order:** fix list → `wip/*` → failing CI → next `MIG` slice. Do not start `M6-*` or `M7` rows; the one exception is `M6-I`, once the only `MIG-5` work left depends on `PW-w`. `BUG-*` rows are paused. Fix a bug only if your slice caused it, if it is in the code being migrated (fix it in the modern version), or if the owner asks for it.
    - **Open owner decisions:** if part of a `MIG` task needs one (such as `D8`), leave that part out, record it, and do the rest.
    - **A slice that changes production code is pushed only if all of these are true:**
      - It adds no new files in `fe8.game.*`. Legacy code is edited only to delete it, connect it to modern code, or make a minimal fix for something the slice broke.
      - The live game uses the new modern code by the end of the slice. Code used only by tests does not count.
      - The replaced legacy code is deleted in the same slice, with no fallback copy.
      - Compared with `origin/master`, legacy lines go down, modern lines referenced from boot go up, and ROM reads and `*Hooks` do not go up.
      - It is a redesign, not legacy code moved or renamed into a modern package: an Android developer who has never seen the C code can read it, and a mod can replace its rules.
      - Existing behavior tests, mGBA comparisons and `0 B/frame` checks still pass, and none was weakened.
    - **Exempt from the legacy and modern line counts:** commits with only captures, tests, docs or tooling, and minimal CI or owner-requested fixes. They still add no legacy files.
    - **Measure** `HEAD` (committed work only) with `FE8_ASSETS=$PWD/.assets python3 .agents/skills/repo-progress-review/scripts/audit_progress.py --no-ci | grep -E "^(Modern code|Legacy left)"`. The baseline is the same command's output when `HEAD` was `origin/master`; `HANDOFF.md` records it after each push.
    - **Exceptions:** only the owner can grant one. A task row, handoff note or earlier review cannot. If a slice cannot meet these rules, make it smaller or stop with `BLOCKED: <reason>`; do not fall back to legacy code or switch to a bug.
