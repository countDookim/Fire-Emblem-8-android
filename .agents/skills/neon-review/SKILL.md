---
name: neon-review
description: >-
  Run or resume a Fire Emblem 8 Android Reviewer session (Neon Medium) auditing
  unpushed milestone commits (origin/master..master) against all repo rules and the
  C decomp, outputting an actionable fix list for Helium or pushing verified commits
  to origin/master, and handling the "wrap up" stop-and-save checkpoint protocol.
---

# FE8 Milestone Reviewer Skill (`Neon Medium`)

Audit all unpushed Builder commits (`origin/master..master`) in `/home/dookim/FE8/Fire-Emblem-8-android` against the C decomp (`/home/dookim/FE8/fireemblem8u/`) and every repository rule. Either emit a concrete `file:line` fix list for the Builder (`helium-milestone`) **without pushing**, or — once 100% clean and verified — **push `master` to `origin/master`** and check CI.

---

## Stop Trigger Protocol (`"wrap up"`)

**Trigger phrases (case-insensitive):** `"wrap up"`, `"stop and save"`, or `"pause review"`.

Whenever the user sends a message containing the stop trigger, **halt immediately** and execute this exact sequence:

1. **Stop & Restore Clean Working Tree:**
   - Do **not** audit further files, start new Gradle tasks, or push to `origin/master`.
   - Run `git status -sb` and `git diff` in `/home/dookim/FE8/Fire-Emblem-8-android`: if you applied a temporary spot break-check mutation while testing an assertion, **revert that mutation immediately** (`git checkout -- <file>`) so `master` remains completely clean and unmodified.
2. **Save Persistent Review Checkpoint on Disk:**
   - Write `/home/dookim/FE8/Fire-Emblem-8-android/.cache/neon-review-checkpoint.md` (inside gitignored `.cache/` so `master` history is not dirtied with throwaway commits) containing:
     - UTC timestamp (`date -u +"%Y-%m-%d %H:%MZ"`), target milestone, and `HEAD` SHA + `origin/master..master` commit list.
     - **Completed audit stages & files checked** (exact paths already verified against decomp/rules).
     - **Findings recorded so far** (`file:line`, violated rule / decomp line, required fix).
     - **Remaining files & verification gates** still left to audit on resume.
3. **Output a Short Checkpoint Summary (4–6 bullets max):**
   - Which commits/files and audit gates were completed.
   - Count of issues found so far (list any `Blocking` items found already).
   - Where the checkpoint was saved (`.cache/neon-review-checkpoint.md`) and what remains to audit when resumed.

---

## Normal Reviewer Run Procedure

### 1. Startup, Checkpoint Check & Diff Inventory
1. `cd /home/dookim/FE8/Fire-Emblem-8-android` and check:
   - `git status -sb`, `git branch -v`, `git log --oneline origin/master..master`, and `git diff --stat origin/master..master`.
   - Check whether `/home/dookim/FE8/Fire-Emblem-8-android/.cache/neon-review-checkpoint.md` is present from a prior `"wrap up"`: when `HEAD` matches the recorded SHA, resume from the remaining files/gates; when `HEAD` has new Helium fix commits, re-audit all newly modified files and prior findings first.
2. Read `GEMINI.md` (or `CLAUDE.md`), `HANDOFF.md`, the milestone section in `docs/TASKS.md`, and the new entries in `docs/plans/TASKS-done-archive.md`.
3. **Role boundary:** Neon reviews and verifies; **do not silently rewrite gameplay code** on Helium's behalf. Report all defects in a structured fix list for Helium so fixes go through Helium's full break-check loop.

### 2. Four-Stage Audit Checklist

#### Stage A — Fast Static & Policy Guards
Run all fast guards first:
```bash
export FE8_ASSETS=/home/dookim/FE8/Fire-Emblem-8-android/.assets
python3 tools/sync_agent_instructions.py --check
python3 tools/check_no_game_text_in_source.py
python3 tools/standins.py --check
python3 tools/unverified.py --check
python3 tools/progress.py --check
python3 tools/check_verifies_in_calls.py --diff origin/master..master
python3 -m unittest discover -s tools/tests
```
Also verify:
- `python3 tools/progress.py --write` produces zero uncommitted diff in `README.md` and reflects the exact expected delta of newly fully-ported functions.
- No changed test introduces `assumeTrue` on paths outside `FE8_ASSETS` or hardcodes `/home/dookim/` (`git diff origin/master..master -- '*/src/test/*' | grep -E 'assumeTrue|/home/dookim/'`).

#### Stage B — C Decomp Fidelity, `@VerifiesPort` Honesty & Readability (Rules 3, 4, 11, 14)
Inspect every changed Kotlin source and test file in `git diff origin/master..master`:
- **1:1 C Decomp Accuracy:** Open each cited C function in `/home/dookim/FE8/fireemblem8u/src/` and check:
  - Signed vs. unsigned byte/short loads (`u8`/`s8`/`u16`/`s16`), bitmasks, shifts, and integer division/overflow.
  - Struct/RAM field offsets, array bounds, proc script instruction order (`SLEEP`/`YIELD`/`CALL`/`REPEAT`), and `RngService` consumption order.
  - Early-return conditions and default/fallback arms.
- **Port & KDoc Honesty (Rule 4 & Rule 14):**
  - Every `@VerifiesPort("FuncName")` symbol must be a real decomp symbol (`<= ~8` functions per `PORT` task) actually entered in the cited mGBA capture (`calls.txt` / watch window).
  - Zero `@VerifiesPort` tags on `*InventoryTest.kt` (`INV` tasks), `Transcribed` helpers, or `M7` modding infrastructure (ADR 0016).
  - Untaken branches inside an exercised function must say `Partially ported from src/foo.c: Func (unexercised: ...)` rather than claiming full `Ported from`.
  - Unexercised helpers must say `Transcribed from src/foo.c: Func (not verified: <concrete reason>)`.
  - **Spot break-checks:** For any weak-looking differential assertion (e.g. checking only proc completion without state/VRAM/OAM/palette assertions), temporarily mutate one line of production logic, run `:testing:test --tests <TestClass>` to verify it fails, and **immediately revert** the mutation.
- **Rule 3 & Rule 11 (`docs/READABILITY.md`):**
  - Zero hardcoded ROM bytes, asset blobs, or quoted multi-word game text anywhere in Kotlin, tests, KDocs, or `.md` docs.
  - Clear parameter/local/helper names, magic numbers/offsets documented or named as constants, accurate `explicitApi()` KDocs, and `docs/READABILITY.md` updated for newly wired packages.

#### Stage C — Architecture, `0 B/frame` Allocations & Tracking Docs (Rules 6, 8, 12)
- **Rule 6 Layering & API:** `gbafe.*` never imports `fe8.*`; `gba.*` imports neither; `explicitApi()` visibility/types clean; vanilla fidelity preserved when mods/flags are off.
- **Rule 6 `0 B/frame` Steady Allocations:** Audit per-frame callbacks (`onLoop`, `Main`, VSync/HBlank, sprite/OAM loops, input handlers) for hidden allocations (capturing lambdas, boxed primitives/`Int?`, `Pair`, collection `.map`/`.filter`, `String` concatenation, per-frame array construction).
- **Rule 8:** Android Kotlin style guide compliance.
- **Rule 12 & Task Hygiene:**
  - Every `WIRE` and `APP` change has clear, reproducible steps in `docs/MANUAL_TEST.md`.
  - Finished rows were removed from `docs/TASKS.md` and recorded in `docs/plans/TASKS-done-archive.md`; downstream `Candidate` `PORT` rows whose `INV` ran are properly frozen.
  - Check `git branch -v`: ensure no required task was accidentally left stranded on an unmerged `wip/*` branch while marked done.
  - `HANDOFF.md` is concise, accurate, and uses UTC timestamps (`HH:MMZ`).

#### Stage D — Full Build, Test, Serial Allocation & Dokka Verification
Before approving a push, run the full verification suite cleanly:
```bash
export FE8_ASSETS=/home/dookim/FE8/Fire-Emblem-8-android/.assets
./gradlew :testing:test jvmTest
./gradlew :testing:serialTest --rerun-tasks
./gradlew dokkaGenerate -Pfe8.docs=true
python3 tools/ci_summary.py true
```
`ci_summary.py true` enforces zero skipped tests when `FE8_ASSETS` is available — matching the CI `Summary` gate so a local-only test skip never breaks the rolling `latest` APK release.

---

### 3. Verdict & Closeout

#### Case 1 — Issues Found (`CHANGES REQUESTED` — Do NOT Push)
1. Confirm `git status` is clean (zero leftover spot-check mutations) and **do NOT push**.
2. Save or update `.cache/neon-review-checkpoint.md` with the findings so the next review pass can diff directly against them.
3. Output a copy-pasteable **`Helium Fix List`** block for the owner to paste into the Helium chat:
   - Number each finding `1..N`.
   - For every item include: **Exact `path/to/File.kt:line`**, **Rule / C decomp reference (`src/file.c:line`)**, **What is wrong**, and **Exact fix + test/break-check required**.

#### Case 2 — Clean & Verified (`APPROVED` — Push & Check CI)
1. Confirm `git status -sb` is completely clean.
2. Remove `/home/dookim/FE8/Fire-Emblem-8-android/.cache/neon-review-checkpoint.md` if present (`rm -f .cache/neon-review-checkpoint.md`).
3. Push `master` to `origin/master`:
   ```bash
   git push origin master
   ```
4. **Wait for GitHub Actions CI to finish and verify it succeeds** (do not sign off while a run is still `in_progress`):
   ```bash
   RUN_ID=$(gh run list --repo countDookim/Fire-Emblem-8-android --branch master --limit 1 --json databaseId --jq '.[0].databaseId')
   gh run watch "$RUN_ID" --repo countDookim/Fire-Emblem-8-android --exit-status
   ```
   If CI fails, check step conclusions first (`gh run view "$RUN_ID" --repo countDookim/Fire-Emblem-8-android --json jobs --jq '.jobs[].steps[] | select(.conclusion=="failure") | .name'`) and `gh run view "$RUN_ID" --repo countDookim/Fire-Emblem-8-android --log-failed | tail -n 80`, then report the exact failure to the owner instead of calling the push clean. Enforce Rule 15 artifact retention if needed (`python3 tools/prune_artifacts.py --repo countDookim/Fire-Emblem-8-android`).
5. Report:
   - Pushed commit range (`<old-sha>..<new-sha>`) and completed CI run status/URL.
   - Concise **Manual Device Test Checklist** from `docs/MANUAL_TEST.md` for the owner to verify on device (especially after any `WIRE` milestone).
