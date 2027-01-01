---
name: helium-milestone
description: >-
  Run or resume a Fire Emblem 8 Android Builder session (Helium Medium; High optional for
  MOD-1..MOD-3 API design). Automatically chooses what to do next (Neon fix list, WIP resume,
  failing CI, or the next MIG slice in docs/TASKS.md), builds/migrates modern idiomatic Kotlin
  per ADR 0017, or executes the "wrap up" stop-and-save checkpoint protocol.
---

# FE8 Builder Skill (`helium-milestone`)

Execute work sequentially and directly in `/home/dookim/FE8/Fire-Emblem-8-android` (C decomp behavioral spec at `/home/dookim/FE8/fireemblem8u/`, ROM capture repo at `/home/dookim/FE8/Fire-Emblem-8-rom`), committing locally on `master` and **never pushing** to `origin/master`.

---

## Stop Trigger Protocol (`"wrap up"`)

**Trigger phrases (case-insensitive):** `"wrap up"`, `"stop and save"`, or `"pause milestone"`.

Halt immediately when triggered:
1. **Revert any temporary break-check mutation** (`git diff`) so broken logic is never saved.
2. **Save clean vs. in-flight work:**
   - Already verified work: archive its row to `docs/plans/TASKS-done-archive.md` and commit on `master`.
   - Mid-task / unverified work (`<ID>`): save on local branch `wip/<id-lowercase>` (`git checkout -B wip/<id-lowercase> && git add -A && git commit -m "WIP: <ID> (wrapped up at user request)" && git checkout master`).
3. **Checkpoint on `master`:** Mark `<ID>` as `wip: saved on wip/<id-lowercase> (<sha>) — <remaining>` in `docs/TASKS.md`, update `HANDOFF.md` (`_Updated YYYY-MM-DD HH:MMZ`), run `python3 tools/check_no_game_text_in_source.py`, and commit `docs/TASKS.md`, `docs/plans/TASKS-done-archive.md`, and `HANDOFF.md` locally on `master` (**do NOT push**).
4. **Short summary (4–6 bullets):** completed commits, saved `wip/*` branch (if any), and next task ID.

---

## Automatic Next-Task Selection (Zero-Prompt Startup)

When the user says `"go"`, `"continue"`, or opens a session without naming a specific task, inspect repo state and pick **automatically** in strict priority order:

1. `cd /home/dookim/FE8/Fire-Emblem-8-android`, run `git status -sb`, `git branch -v`, and `git rev-list --count origin/master..master`. Read `GEMINI.md` and `HANDOFF.md`.
2. **Priority 1 — Auto-apply Neon fix list:** Check `.cache/neon-fix-list.md`. If present, address every cited `file:line` + rule item in order, re-run affected tests & break-checks, delete `.cache/neon-fix-list.md`, and run **End-of-Slice Verification**.
3. **Priority 2 — Resume active `wip/*` task:** If `HANDOFF.md` or `docs/TASKS.md` marks a task `wip:` with a local `wip/<id>` branch, restore valid edits from `wip/<id>`, finish verification, commit on `master`, and delete the merged `wip/<id>` branch.
4. **Priority 3 — Failing CI:** Check `gh run list --branch master --limit 1 --json conclusion` and fix broken CI first. Also check `user-report` issues updated after `HANDOFF.md`'s `_Updated` timestamp: log new bugs in `docs/TASKS.md` and reply on the issue, but do not fix them while `GEMINI.md` rule 12 applies.
5. **Priority 4 — Prevent unreviewed pile-up:** If `origin/master..master` already has a verified slice marked `"ready for Neon review"` in `HANDOFF.md` (and the user did not explicitly say `"keep going"`), stop in 1–2 lines and report: *"Local `master` is ahead by N commits and ready for `neon-review`. Run Neon now, or reply `keep going` to stack the next slice."*
6. **Priority 5 — Next `MIG` slice (`GEMINI.md` rule 12):** In `docs/TASKS.md`, take the first unblocked `MIG` row and cut one slice from it (~300–600 changed lines, not counting deletions). Skip `BUG-*`, `M6-*` and `M7` rows unless the order at the top of `docs/TASKS.md` allows them. Before coding, state in 1–3 lines which legacy files or functions the slice deletes and what replaces them, then start immediately.
   - *Model hint:* If picking a foundational API design task (`MOD-1`, `MOD-2`, or `MOD-3`), note that owner may optionally run High effort for the interface design/review; proceed normally unless asked to pause.

---

## Execution Rules by Task Kind (Direct — No Subagents, No Worktrees)

Work directly in `/home/dookim/FE8/Fire-Emblem-8-android`. Keep diffs clean, focused, and zero-allocation in steady state. **Slice-size discipline:** target **`~300–600` changed lines** per reviewable slice (avoid `1,500–2,800`-line monoliths—split large `ARCH`/`BUILD`/`MIGRATE` tasks into logical sub-slices such as `a`/`b` so Neon can review cleanly on the first pass).

- **`ARCH` (Modern Foundation — `fe8.data.*`, `fe8.domain.*`, `fe8.ui.*`):**
  1. Design clean, idiomatic, Android-developer-friendly Kotlin APIs with `explicitApi()` and clear KDocs.
  2. Enforce [ADR 0017](../../docs/decisions/0017-modern-architecture-incremental-migration.md) boundaries: **zero** `0x08xxxxxx` ROM literals, `RomView`, `StructCodec`/EWRAM offsets, `BgHardware`, `OamBuffer`, or monolithic `*Hooks` inside `fe8.{data,domain,ui}.*`.
  3. Structural performance built in: decode ROM/VFS tables **once at load** into compact arrays/pools, O(1) lookups, and `0 B/frame` steady-state allocations. Never sacrifice readability for GBA bit-packing.
  4. Write unit + round-trip tests (and `GbaStateCodec` / `LegacyEwramBridge` parity tests where applicable). Run targeted tests (`./tools/test.sh <TestClass>`) and `python3 -m unittest discover -s tools/tests`, archive row, commit on `master`.

- **`CAP` (mGBA Behavioral Capture in `/home/dookim/FE8/Fire-Emblem-8-rom`):**
  1. Keep `CAP` separate from implementation commits. Start from a reachable retail `.sav` with natural key inputs; preserve all prior capture runs byte-identically.
  2. Record RAM/VRAM/OAM/palette watches, rebuild `dist/reference.tar.xz` and `dist/MANIFEST.sha1`, commit & push in `Fire-Emblem-8-rom`.
  3. Publish all **7 release assets** explicitly (`publish-assets.yml` is disabled):
     `gh release create assets-<short-sha> baserom.gba mgba-harness dist/reference.tar.xz dist/MANIFEST.sha1 dist/extracted.tar.xz fireemblem8.nm.txt fireemblem8.map --repo countDookim/Fire-Emblem-8-rom --title "assets-<short-sha>" --latest`
  4. Sync `.assets/` via `./tools/setup.sh`, register run in `M4aRuns.kt`, archive row, commit on `master`.

- **`BUILD` (New Feature / Screen in Modern Kotlin):**
  1. Read the relevant C decomp files in `/home/dookim/FE8/fireemblem8u/src/` and the mGBA capture **as a behavioral specification** — understand exact game rules, math, edge cases, RNG draw order, audio/SFX cues, and 59.73 Hz feel.
  2. Implement cleanly in `fe8.{data,domain,ui}.*` using `GameDatabase`, `GameUnit`/`GameSession`, and `UiKit`/`SceneRenderer` (sealed states, enums, clean strategy/mod interfaces — **never** 1:1 C transliteration, `unkXX`, bit-packed slots, or 30-method `*Hooks`).
  3. Cite the decomp behavioral spec in class/function KDoc (`Spec: src/<file>.c`).
  4. Write a behavioral differential test against the mGBA capture via `GbaStateCodec` (asserting real domain state, RNG state, edge cases, and visual/layout output).
  5. **Behavioral break-checks:** Mutate 1–3 core behavioral invariants (e.g., formula, swap/usability rule, cursor wrap, RNG order), confirm the test fails, revert, and re-run green.
  6. Archive row to `docs/plans/TASKS-done-archive.md` and commit locally on `master`.

- **`MIGRATE` (Strangler-Fig Replacement of a Legacy `fe8.game.*` Subsystem):**
  1. Re-implement the target subsystem cleanly in `fe8.{data,domain,ui}.*` with clean moddable interfaces (`CombatRules`, `AiStrategy`, `CameraPolicy`, `InputIntent`, etc.).
  2. Wire it in place of the legacy `fe8.game.*` implementation (via `LegacyEwramBridge` if neighboring legacy callers still exist) and verify **all existing differential tests + new behavioral tests pass** with `0 B/frame`.
  3. **Delete the superseded legacy files/code** in the same slice so dead code never lingers — do not leave dual `if (db != null)` legacy fallback bodies behind (pass a test `GameDatabase` in legacy unit tests instead). Update `docs/READABILITY.md` if needed, archive row, and commit locally on `master`.

- **`WIRE` / `APP` (End-to-End Integration & Android Shell):**
  1. Connect modern screens/systems into `Fe8Boot` / `GameControl` (or build zero-ROM Android UI in `:app`).
  2. Add an end-to-end headless replay test + `@Tag("serial")` `0 B/frame` steady-allocation check (`./gradlew :testing:serialTest --rerun-tasks`).
  3. Update `docs/MANUAL_TEST.md` with concrete phone-test steps and commit locally on `master`.

*Blocked owner decisions (`D2`, `D4`..`D10` for advanced M7 stages):* Never invent answers; skip decision-blocked rows and pick the next unblocked row (or report the decision needed if nothing unblocked remains).

---

## End-of-Slice Verification Suite (Required Before Handing Off to Neon)

First run a quick **pre-commit self-audit** over `git diff origin/master..HEAD` (plus working tree):
- Every migration rule in `GEMINI.md` rule 12 holds. `git diff --diff-filter=A --name-only origin/master -- game/src/commonMain/kotlin/fe8/game` prints nothing. After committing, run the rule 12 measure command and compare it with the baseline in `HANDOFF.md`.
- New branches and edge cases each have a test, and every new per-frame path has a `0 B/frame` check (the two things reviews sent back most often).
- Zero ADR 0017 leaks in `fe8.{data,domain,ui}.*`, zero leftover debug/diagnostic tests or `TEMP BREAK-CHECK` mutations (`git status -sb` clean), 100-col line wraps, meaningful KDocs (no game text), and edge cases/clamps/nullability verified against the decomp spec.
- Any `@Tag("serial")` allocation check uses `if (AllocationMeter.supported)` + `AllocationMeter.measureMin(warmup = ..., iterations = ...)` (never single-pass `AllocationMeter.current()`).

Before finishing a slice or resolving a Neon fix list, run all gates in `/home/dookim/FE8/Fire-Emblem-8-android` and fix every failure:

```bash
export FE8_ASSETS=/home/dookim/FE8/Fire-Emblem-8-android/.assets
./gradlew :testing:test jvmTest
./gradlew :testing:serialTest --rerun-tasks
./gradlew :dokkaLint -Pfe8.docs=true
python3 tools/check_no_game_text_in_source.py
python3 tools/standins.py --write && python3 tools/standins.py --check
python3 tools/unverified.py --write && python3 tools/unverified.py --check
python3 tools/progress.py --write --check
python3 tools/ci_summary.py true
python3 -m unittest discover -s tools/tests
```

Then:
1. Update `HANDOFF.md` (`_Updated YYYY-MM-DD HH:MMZ` in UTC, concise summary of commits, mark `"ready for Neon review"`, list the legacy code deleted and the rule 12 measurements before and after, and note the next `MIG` slice). Re-run `python3 tools/check_no_game_text_in_source.py`.
2. Commit tracking updates (`README.md`, `docs/TASKS.md`, `docs/plans/TASKS-done-archive.md`, `docs/MANUAL_TEST.md`, `HANDOFF.md`) locally on `master`.
3. Confirm `git status -sb` is clean and **DO NOT PUSH**.
4. Report in 4–6 lines: what was built/migrated, legacy code deleted, rule 12 measurements before and after, commit range (`origin/master..master`), verification summary, and that it is ready for `neon-review`.
