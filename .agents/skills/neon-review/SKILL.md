---
name: neon-review
description: >-
  Run or resume a Fire Emblem 8 Android Reviewer session (Neon Medium; High optional for
  MOD-1..MOD-3 foundation reviews). Automatically inspects checkpoints, audits unpushed
  master commits for behavioral parity, modern Kotlin/moddability (ADR 0017), 0 B/frame
  allocations, and CI guards, writes .cache/neon-fix-list.md on issues, or pushes to
  origin/master and watches CI once clean.
---

# FE8 Reviewer Skill (`neon-review`)

Audit all unpushed Builder commits (`origin/master..master`) in `/home/dookim/FE8/Fire-Emblem-8-android` against `GEMINI.md`, [ADR 0017](../../docs/decisions/0017-modern-architecture-incremental-migration.md), and `/home/dookim/FE8/fireemblem8u/` (behavioral spec). Either write an actionable fix list to `.cache/neon-fix-list.md` **without pushing**, or — once 100% clean and verified — **push `master` to `origin/master`** and confirm CI succeeds.

---

## Stop Trigger Protocol (`"wrap up"`)

**Trigger phrases (case-insensitive):** `"wrap up"`, `"stop and save"`, or `"pause review"`.

Halt immediately when triggered:
1. Revert any temporary spot break-check mutation (`git status -sb`, `git checkout -- <file>`) so `master` stays clean. Do not push.
2. Save checkpoint to `/home/dookim/FE8/Fire-Emblem-8-android/.cache/neon-review-checkpoint.md` (UTC timestamp, `HEAD` SHA, commits audited, findings so far, remaining files/gates).
3. Output a 4–6 bullet checkpoint summary.

---

## Automatic Next-Action Selection (Zero-Prompt Startup)

When the user says `"go"`, `"review"`, or opens a chat without extra instructions:
1. `cd /home/dookim/FE8/Fire-Emblem-8-android`, run `git fetch origin`, `git status -sb`, `git log --oneline origin/master..master`, and `git diff --stat origin/master..master`. Read `GEMINI.md` and `HANDOFF.md`.
2. **Case A — Checkpoint exists (`.cache/neon-review-checkpoint.md`):**
   - If `HEAD` matches the checkpoint SHA, resume from the remaining files/gates.
   - If `HEAD` advanced (Helium applied fixes), re-audit every prior finding and all newly changed files first.
3. **Case B — Unpushed commits exist (`origin/master..master` non-empty):**
   - Run the **Four-Stage Audit** below automatically.
4. **Case C — Nothing unpushed (`origin/master..master` empty):**
   - Check the latest GitHub Actions CI run (`gh run list --repo countDookim/Fire-Emblem-8-android --branch master --limit 1 --json databaseId,conclusion,url`).
   - If CI failed, diagnose the failing step (`tail -n 80`) and write the fix item to `.cache/neon-fix-list.md`.
   - If CI is green, reply in 2 lines: *"Nothing unpushed and CI is green. Next ready task for `helium-milestone` is `<ID>` (`<short title>`)."*

**Role boundary:** Never silently rewrite gameplay code during review; write actionable findings to `.cache/neon-fix-list.md` so Helium fixes and verifies them cleanly.

---

## Four-Stage Audit Checklist

### Stage A — Fast Static, Layering & Policy Guards
```bash
export FE8_ASSETS=/home/dookim/FE8/Fire-Emblem-8-android/.assets
python3 tools/check_no_game_text_in_source.py
python3 tools/standins.py --check
python3 tools/unverified.py --check
python3 tools/progress.py --check
python3 -m unittest discover -s tools/tests
```
Also verify:
- `tools/tests/test_layering.py` passes (enforces `gba.*`, `gbafe.*`, AND modern `fe8.{data,domain,ui}.*` boundaries).
- `python3 tools/progress.py --write` produces zero uncommitted diff in `README.md`.
- No changed test introduces `assumeTrue` outside `FE8_ASSETS` or hardcodes `/home/dookim/`.

### Stage B — Modern Android/Kotlin Architecture & Moddability Gate (ADR 0017 — Blocking!)
**Migration gate (`GEMINI.md` rule 12, BLOCKING).** Start the audit here:
- Go through every rule 12 condition. Any broken one goes on the fix list, even if the code works and all tests pass.
- `git diff --diff-filter=A --name-only origin/master..HEAD -- game/src/commonMain/kotlin/fe8/game` must print nothing.
- Run the rule 12 measure command yourself and compare it with the baseline in `HANDOFF.md`. Do not rely on the Builder's numbers.
- Reject work on a paused `BUG-*`, `M6-*` or `M7` row unless rule 12 or the owner allows it.
- A task row, handoff note or earlier review is never a reason to accept an exception.

Inspect every new or migrated file in `git diff origin/master..master` through the eyes of an **Android/Kotlin developer trying to read or mod the game**:
- **Zero C/GBA transliteration in new/migrated code (BLOCKING):**
  - Reject raw `0x08xxxxxx`/`0x09xxxxxx` ROM addresses, `RomView`, `StructCodec`, EWRAM byte offsets, `unkXX` names, or GBA bit-packed slots (`slot + 8`, `0xFF` sentinels where nullable/sealed types fit, `ICON_OAM2_PAL4`, `FACE_DISP_LEFT`) in `fe8.{data,domain,ui}.*`.
  - Reject GBA PPU/Proc leaks (`BgHardware`, `OamBuffer`, `BG_EnableSyncByMask`, `TileMap_FillRect`, `Proc_Goto`) and monolithic `*Hooks` callback interfaces in gameplay or UI code.
  - Reject any new file in legacy `fe8.game.*`; new code lives in `fe8.{data,domain,ui}.*`.
- **Clean, scalable, moddable design:**
  - Data comes from typed repositories (`GameDatabase`) with VFS override support—not hardcoded tables or ROM pointers.
  - Screens use clear sealed states, enums, and shared `UiKit` primitives; gameplay rules expose clean strategy/policy interfaces where appropriate.
  - Public APIs respect `explicitApi()`, Kotlin style guide (4-space indent, 100 cols, no wildcard imports), and meaningful game-level KDocs (no multi-word game text per Rule 3).
- **Strangler-Fig cleanup (BLOCKING for `MIGRATE`):** Verify that superseded legacy files/code were actually deleted—reject slices that leave dual `if (db != null)` legacy fallback bodies behind instead of updating legacy unit tests to pass a `GameDatabase`.

### Stage C — Behavioral & Feel Parity + `0 B/frame` Performance Gate
- **Behavioral accuracy vs. decomp & mGBA:** Check key game rules, formulas, signedness/clamps, edge cases, `RngService` consumption order, and 59.73 Hz frame timing against `/home/dookim/FE8/fireemblem8u/src/` and the mGBA capture.
- **Test rigor & spot break-check:** Ensure behavioral tests assert real domain outcomes (stats, inventories, positions, RNG, UI state/frames via `GbaStateCodec`), not trivial mock calls. Spot-mutate one key rule in production code, verify the test fails, and **immediately revert** (`git checkout -- <file>`).
- **Structural performance (`0 B/frame`):** Audit per-frame update/render loops for hidden allocations (capturing lambdas, boxed primitives/`Int?`, `Pair`, `.map`/`.filter`, `String` concat, per-frame array/list creation) and check that ROM/VFS tables are decoded once at load, never per tick.
- **Tracking docs:** `docs/TASKS.md` archived cleanly to `docs/plans/TASKS-done-archive.md`, `docs/MANUAL_TEST.md` updated for player-visible changes, `HANDOFF.md` concise with UTC `HH:MMZ` timestamp, no stale `wip/*` strands.

### Stage D — Full Build, Test, Serial Allocation & Dokka Verification
```bash
export FE8_ASSETS=/home/dookim/FE8/Fire-Emblem-8-android/.assets
./gradlew :testing:test jvmTest
./gradlew :testing:serialTest --rerun-tasks
./gradlew :dokkaGenerate -Pfe8.docs=true
python3 tools/ci_summary.py true
```

---

## Verdict & Handoff

### Case 1 — Issues Found (`CHANGES REQUESTED` — Do NOT Push)
1. Confirm `git status -sb` is clean (zero leftover spot-check mutations) and **do NOT push**.
2. Write the numbered fix list to `/home/dookim/FE8/Fire-Emblem-8-android/.cache/neon-fix-list.md` (and update `.cache/neon-review-checkpoint.md`). Every item must include: **exact `file:line`**, **rule / ADR / spec citation**, **what is wrong**, and **exact fix + test required**.
3. Give the owner a concise summary and tell them to run `helium-milestone` (`"go"` — Helium will auto-load `.cache/neon-fix-list.md`).

### Case 2 — Clean & Verified (`APPROVED` — Push & Watch CI)
1. Confirm `git status -sb` is clean (zero leftover spot-check mutations or stray diagnostic edits) and remove `.cache/neon-fix-list.md` and `.cache/neon-review-checkpoint.md`.
2. Before pushing, verify `HANDOFF.md` won't remain stale after push: if `HANDOFF.md` still says `"ready for Neon review — not pushed"`, update its status line to reflect the push, record the new rule 12 baseline (and if player-visible changes are shipping, note that `docs/MANUAL_TEST.md`'s `Latest APK` row should reflect the new build on the next update) in a small tracking commit or fold it cleanly before push.
3. Push `master` to `origin/master`:
   ```bash
   git push origin master
   ```
4. Watch GitHub Actions CI until completion:
   ```bash
   RUN_ID=$(gh run list --repo countDookim/Fire-Emblem-8-android --branch master --limit 1 --json databaseId --jq '.[0].databaseId')
   gh run watch "$RUN_ID" --repo countDookim/Fire-Emblem-8-android --exit-status
   ```
   If CI fails, inspect failing step names and `gh run view "$RUN_ID" --repo countDookim/Fire-Emblem-8-android --log-failed | tail -n 80`, write the CI fix item to `.cache/neon-fix-list.md`, and report to the owner.
5. Report: pushed commit range, CI run status/URL, published rolling `latest` APK run number (`gh release view latest --json name --jq .name`), any new `docs/MANUAL_TEST.md` phone-test items, and the **exact next ready task** queued for `helium-milestone`.
