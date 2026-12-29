---
name: helium-milestone
description: >-
  Run or resume a Fire Emblem 8 Android Builder milestone session (Helium Medium)
  from the single canonical task file docs/TASKS.md, apply a Neon Reviewer fix list,
  or execute the "wrap up" stop-and-save checkpoint protocol. Activate when the user
  asks to build, continue, fix, or wrap up a milestone (M6-F, M6-D2, M6-G, M6-H,
  M6-I, M6-J, M6-P, or M7).
---

# FE8 Builder Milestone Skill (`Helium Medium`)

Execute **one milestone** sequentially and directly in `/home/dookim/FE8/Fire-Emblem-8-android` (referencing C decomp `/home/dookim/FE8/fireemblem8u/` and ROM capture repo `/home/dookim/FE8/Fire-Emblem-8-rom`), committing locally on `master` and **never pushing** to `origin/master`.

---

## Stop Trigger Protocol (`"wrap up"`)

**Trigger phrases (case-insensitive):** `"wrap up"`, `"stop and save"`, or `"pause milestone"`.

Whenever the user sends a message containing the stop trigger, **halt immediately** and execute this exact sequence instead of continuing milestone work:

1. **Stop Active Work Cleanly:**
   - Do **not** start any new task, sub-step, capture, or full test suite.
   - If a temporary `@VerifiesPort` break-check mutation is currently applied to production code, **revert that mutation immediately** (`git diff` check) so broken logic is never saved.
2. **Save Changes Without Polluting `master` With Unverified Claims:**
   - **Already-verified work:** If the current task already passed its differential test, break-checks, and Rule 3 game-text guard, move its row from `docs/TASKS.md` to `docs/plans/TASKS-done-archive.md` and commit it normally on `master`.
   - **Mid-task / unverified edits (`<ID>`):** Never leave unverified `@VerifiesPort` or `Ported from` claims on `master`. Instead:
     1. Switch to a local WIP branch: `git checkout -B wip/<id-lowercase>`
     2. Stage and commit all in-flight edits: `git add -A && git commit -m "WIP: <ID> (unverified, wrapped up at user request)"`
     3. Return to `master`: `git checkout master`
     *(If `/home/dookim/FE8/Fire-Emblem-8-rom` also has uncommitted capture changes, save them on a local `wip/<id-lowercase>` branch there and record its commit SHA.)*
3. **Document Where You Left Off (Committed on `master`):**
   - Update `<ID>`'s `Status` cell in `docs/TASKS.md` (e.g. `wip: saved on local branch wip/<id-lowercase> (<sha>) — <concise remaining work>`).
   - Update `HANDOFF.md` (`_Updated YYYY-MM-DD HH:MMZ` using UTC `date -u +"%Y-%m-%d %H:%MZ"` and `## Local repo & active milestone state`) noting:
     - Tasks completed & verified on `master` in this session (with commit SHAs).
     - Preserved WIP branch name + commit SHA (if mid-task) and what remains inside `<ID>`.
     - Exact next task ID in `docs/TASKS.md` to resume.
   - Run `FE8_ASSETS=/home/dookim/FE8/Fire-Emblem-8-android/.assets python3 tools/check_no_game_text_in_source.py`.
   - Stage and commit the checkpoint docs on `master`:
     `git add docs/TASKS.md docs/plans/TASKS-done-archive.md HANDOFF.md && git commit -m "Wrap up <milestone> at <ID> (unpushed checkpoint, HH:MMZ)"`
   - **Do NOT push** (`git push` is forbidden in Builder runs).
4. **Output a Short Checkpoint Summary (4–6 bullets max):**
   - Completed tasks on `master` (commit SHAs).
   - Saved WIP branch/commit (if any) and what is left in that task.
   - Exact one-line prompt the user can send later to resume.

---

## Normal Milestone Run Procedure

### 1. Startup & Resume Check
1. `cd /home/dookim/FE8/Fire-Emblem-8-android` and inspect `git status -sb` and `git branch -v`.
2. Read:
   - `GEMINI.md` (or `CLAUDE.md`) for non-negotiable repo rules (Rules 3, 4, 6, 8, 11, 12, 13, 14, 15).
   - `HANDOFF.md` for preserved `wip/*` branches and open owner decisions.
   - `docs/TASKS.md`: read the top **Builder & Reviewer Execution Contract** and **only the target milestone section** (do not read unrelated milestone tables).
3. **Mode selection:**
   - **Applying a Neon Reviewer fix list:** Address every cited `file:line` + rule item in order, re-run affected tests & break-checks, then run **Step 3 (End-of-Milestone Verification)**.
   - **Resuming after a `"wrap up"` / `wip/<id>` branch:** Inspect `git log -n 3 wip/<id>` and `git diff master...wip/<id>`, bring valid changes onto `master` (`git checkout wip/<id> -- <paths>` or cherry-pick without deleting `wip/<id>` until `<ID>` is verified on `master`), finish verification & break-checks, then continue down the milestone table.
   - **Fresh milestone run:** Start at the first non-done row (`todo` or `wip`) in the milestone table whose `Deps` are satisfied.

### 2. Sequential Task Loop (Strictly Direct — No Subagents, No Worktrees, No Claim Locks)
Execute tasks **one by one in `docs/TASKS.md` row order (`#1, #2, ...`)**. Never invoke subagents, never create `.claude/worktrees/`, and never add claim locks to `HANDOFF.md`.

- **`CAP` (ROM Capture in `/home/dookim/FE8/Fire-Emblem-8-rom`):**
  1. Never combine `CAP` and `PORT` in the same task.
  2. Start from a reachable retail `.sav` fixture with natural key inputs (never patch RAM to manufacture unreachable states); preserve all existing capture runs byte-identically.
  3. Record required RAM/VRAM/OAM/palette/`tracecall` watches, rebuild `dist/reference.tar.xz` and `dist/MANIFEST.sha1`, and commit/push in `Fire-Emblem-8-rom`.
  4. Because `publish-assets.yml` is `disabled_manually`, publish the release explicitly with **all 7 assets**:
     `gh release create assets-<short-sha> baserom.gba mgba-harness dist/reference.tar.xz dist/MANIFEST.sha1 dist/extracted.tar.xz fireemblem8.nm.txt fireemblem8.map --repo countDookim/Fire-Emblem-8-rom --title "assets-<short-sha>" --latest`
  5. In `Fire-Emblem-8-android`, run `./tools/setup.sh`, register new runs in `M4aRuns.kt`, verify `:testing:test --tests "*M4a*"`, archive the `CAP` row to `docs/plans/TASKS-done-archive.md`, and commit locally on `master`.

- **`INV` (Capture Window Inventory — Zero Port Credit):**
  1. Write the proposed `*InventoryTest.kt` over the captured run (`calls.txt`, `procs`, RAM/VRAM/OAM/palette boundary dumps) and compare against `/home/dookim/FE8/fireemblem8u/src/`.
  2. Attach **zero** `@VerifiesPort` tags to `INV` tests.
  3. **Freeze downstream `Candidate` `PORT` rows in `docs/TASKS.md`:** replace `Candidate (...)` with `Frozen (<INV>, N fns): ...`, remove functions that never ran, and split into `<= 8`-fn sub-rows (`p1`, `p2`, ...) before coding if more than 8 functions ran. Add a new `CAP` row if required evidence is missing.
  4. Run the inventory test, archive the `INV` row, and commit locally on `master`.

- **`PORT` (`<= 8` Decomp Functions, Differential Test + Individual Break-Checks):**
  1. Read every target C function in `/home/dookim/FE8/fireemblem8u/src/` line by line (check signedness, 8/16/32-bit truncation, struct offsets, proc sleep/yield timing, and `RngService` draw order).
  2. **Calls-trace & branch-coverage gate (Rule 4 — zero over-claiming):**
     - **Verify every target ran in the capture:** Confirm every function you plan to tag `@VerifiesPort` appears in the cited capture's `calls.txt` (verified automatically by `tools/check_verifies_in_calls.py`). If a static/inlined callee does not appear directly in `calls.txt`, document the observed caller with `// calls-audit: <FuncName> — <reason>` in the test. Never port sibling functions from the same C file that never executed in the capture as `Ported from` — either defer them or mark them `Transcribed from src/foo.c: Bar (not verified: not in <run>)` from line 1.
     - **Audit every branch before writing `Ported from`:** Inspect every `if`/`else`/`switch`/early-return arm in the C function against the capture. If **any** arm was not executed in the capture (e.g. world-map flag, Link Arena guard, unpressed button, update-existing path), mark it `Partially ported from src/foo.c: Bar (unexercised: <arm>)` immediately — **never** `Ported from`.
  3. Port **only** functions and branches exercised in the capture window:
     - `gbafe.*` must never import `fe8.*` (`gba.*` imports neither); maintain `explicitApi()` and `0 B/frame` steady-state allocations (Rule 6).
     - Never embed ROM bytes or multi-word game text in Kotlin, tests, or KDocs — use decomp constants / hex IDs (Rule 3).
     - **Canonical KDoc attribution (no backticks around `src/...: Func`, always include `src/` or `asm/`):** `Ported from src/foo.c: Bar` (all branches verified), `Partially ported from src/foo.c: Bar (unexercised: <branch>)`, or `Transcribed from src/foo.c: Baz (not verified: <reason>)` (zero `@VerifiesPort` tag on transcribed helpers).
     - Never use `assumeTrue` on paths outside `FE8_ASSETS` (e.g. local `/home/dookim/FE8/Fire-Emblem-8-rom` checkouts) — CI fails if any test is skipped while `FE8_ASSETS` is present.
  4. Write the differential test with `@VerifiesPort("ExactDecompName", ...)` and run:
     `FE8_ASSETS=/home/dookim/FE8/Fire-Emblem-8-android/.assets ./gradlew :testing:test --tests "fe8.testing.<TestClass>"`
     and `FE8_ASSETS=/home/dookim/FE8/Fire-Emblem-8-android/.assets python3 tools/check_verifies_in_calls.py testing/src/test/kotlin/fe8/testing/<TestClass>.kt`.
  5. **Mandatory individual break-check (Rule 4):** For **every** function name in `@VerifiesPort`, mutate each exercised branch/behavior in its production Kotlin body, re-run the test to confirm it **fails**, and revert the mutation immediately (`N/N` break-checks). Re-run once clean to confirm green.
  6. Run `python3 tools/progress.py --check` and confirm the verified count increased by the exact number of newly fully-ported functions (`malformed-kdocs: 0`), archive the finished `PORT` row to `docs/plans/TASKS-done-archive.md` (recording commit/test/break-check count), and commit locally on `master`.
  - *Slice hygiene:* Prefer handing off to Neon Reviewer per capture window (~10–20 functions) rather than bundling 30–40 functions into a single review batch.

- **`WIRE` / `APP` (End-to-End Integration, `0 B/frame`, Readability & `MANUAL_TEST.md`):**
  1. Connect ported components into `Fe8Boot` / `WorldMapBoot` / `GameControl` (for `APP`, build original non-ROM UI/vector assets in `:app`).
  2. Add an end-to-end headless replay test plus a `@Tag("serial")` steady-state `0 B/frame` allocation assertion, and verify via untargeted `:testing:serialTest --rerun-tasks`.
  3. Complete a Rule 11 readability pass across touched packages and update `docs/READABILITY.md`.
  4. Update `docs/MANUAL_TEST.md` with concrete device verification steps (Rule 12).
  5. Archive the row to `docs/plans/TASKS-done-archive.md` and commit locally on `master`.

*Note on `M7` blocked rows:* Never invent answers to open owner decisions (`D2`, `D4`, `D5`, `D6`, `D8`, `D9`, `D10`). Execute all unblocked rows in the requested `M7` stage and stop cleanly at decision-blocked rows, listing the exact decisions needed.

### 3. End-of-Milestone Verification Suite (Required Before Handing Off to Neon)
Once all ready tasks in the milestone are complete (or all Neon fix-list items are resolved), run every gate below in `/home/dookim/FE8/Fire-Emblem-8-android` and fix any failure:

```bash
export FE8_ASSETS=/home/dookim/FE8/Fire-Emblem-8-android/.assets
./gradlew :testing:test jvmTest
./gradlew :testing:serialTest --rerun-tasks
./gradlew dokkaGenerate -Pfe8.docs=true
python3 tools/check_no_game_text_in_source.py
python3 tools/standins.py --write && python3 tools/standins.py --check
python3 tools/unverified.py --write && python3 tools/unverified.py --check
python3 tools/progress.py --write --check
python3 tools/check_verifies_in_calls.py --diff origin/master..master
python3 tools/ci_summary.py true
python3 tools/sync_agent_instructions.py --check
python3 -m unittest discover -s tools/tests
```

Then:
1. Update `HANDOFF.md` (`_Updated` UTC timestamp via `date -u +"%Y-%m-%d %H:%MZ"`, milestone completion summary, and next recommended milestone) and re-run `python3 tools/check_no_game_text_in_source.py`.
2. Commit tracking updates (`README.md`, `docs/STANDINS.md`, `docs/UNVERIFIED.md`, `docs/MANUAL_TEST.md`, `docs/READABILITY.md`, `docs/TASKS.md`, `docs/plans/TASKS-done-archive.md`, `HANDOFF.md`) locally on `master`.
3. Verify `git status` is clean and **DO NOT PUSH** (`master` stays ahead of `origin/master` for the `neon-review` chat).
4. Report the commit range (`origin/master..master`), completed task count, verification results, and tell the owner the milestone is ready for **Neon Reviewer (`neon-review`)**.
