---
name: repo-progress-review
description: >-
  Audit the full git commit history, porting progress, session velocity, withdrawn
  verified claims, CI status, KDoc/progress counter accuracy, device-testing backlog,
  and workflow health of Fire-Emblem-8-android, then surface concrete issues and
  prioritized fixes. Activate when the user asks to review all commits, grade sessions,
  audit repo progress, check first-pass quality, or diagnose workflow/CI/counter issues.
---

# FE8 Repo Progress & Commit History Review Skill

Perform an evidence-backed, full-history audit of `/home/dookim/FE8/Fire-Emblem-8-android` (from the first commit to `HEAD`), grade work sessions under one consistent rule, identify concrete regressions or process issues, and propose prioritized fixes.

**Read-only by default:** Do not modify production code, docs, or skills during the review unless the user explicitly asks you to apply the fixes.

---

## Procedure

### 1. Run the Automated Full-History & Health Audit
Run the bundled helper script from the repository root:

```bash
cd /home/dookim/FE8/Fire-Emblem-8-android
export FE8_ASSETS=/home/dookim/FE8/Fire-Emblem-8-android/.assets
python3 .agents/skills/repo-progress-review/scripts/audit_progress.py \
  --write-sessions /home/dookim/FE8/session-ratings-$(date +%Y-%m-%d).md
```

*(Pass `--no-ci` if offline/without `gh` auth; pass `--days 14` to adjust the recent-window spotlight; omit `--write-sessions` if the user only wants an inline summary.)*

The script computes everything with **one consistent rule across all commits** (ignoring `fe8-ci` / `[skip ci]` bot commits and merges):
- Recounts every in-scope function that has both a `Ported from` KDoc (including backticked citations) and a `@VerifiesPort` test tag across the entire git history via `git cat-file --batch`.
- Tracks **first-time newly verified** functions and **withdrawn verified** claims per commit and per session (sessions = consecutive commits with gaps `<= 2h`).
- Grades every session (`A+` >= 75 net, `A` 30–74, `B` 10–29, `C` 1–9, `G` 0 net & >= 400 Kotlin lines added, `D` otherwise), computes velocity (`fns/hr`) and admin-commit %, and outputs period breakdowns + recent-window metrics.
- Runs live repo health checks:
  - ADR 0017 Architecture Migration metrics (`modern / total game files`, legacy ROM reads, legacy `*Hooks`, passing JVM tests) in `README.md` vs. live `tools/progress.py` scan, plus legacy `tools/progress.py --check` (`malformed-kdocs`, `unknown-verifies-names`).
  - Static policy guards (`test_layering.py`, `unverified.py --check`, `standins.py --check`, `check_no_game_text_in_source.py`, and `progress.py --check`).
  - Latest GitHub Actions CI runs (`gh run list` + failing step names and tail of any failed log).
  - Device testing backlog from `HANDOFF.md` and `docs/MANUAL_TEST.md`.
  - Branch hygiene (`origin/master..master`, stale local `wip/*` branches, lingering `.claude/worktrees/`).

### 2. Inspect Concrete Root Causes (Do Not Guess)
For every anomaly the script flags, verify the exact cause before reporting it:
- **Withdrawn verified claims:** Run `git show --stat <sha>` and inspect the KDoc/`@VerifiesPort` diff on the top withdrawal commits from the recent window to classify *why* claims were withdrawn (e.g. untaken C branches claimed as `Ported from` instead of `Partially ported from`, sibling functions not in `calls.txt`, decomp fidelity bugs, or weak tests).
- **CI failures:** Read the failing step name and `tail -n 60` of the failed log (`gh run view <id> --log-failed | tail -n 60`) and locate the exact file/line causing it (e.g. skipped tests under `ci_summary.py`, stale generated docs, or test regressions).
- **Counter drift:** Check whether `README.md` lags behind `HEAD` (e.g. CI skipped the `Commit progress` step, or KDoc syntax wasn't matched by `tools/progress.py`).
- **Workflow / skill drift:** If recurring first-pass issues appear in review-fix commits, inspect `.agents/skills/helium-milestone/SKILL.md`, `.agents/skills/neon-review/SKILL.md`, and `GEMINI.md` to see which gate is missing or too loose.

### 3. Present the Structured Review Report
Output a concise, high-signal report with these sections:

1. **Overall Summary & Score (X/10):**
   - Total days elapsed, total commits recounted, current verified functions & % of in-scope decomp, velocity (`fns/hr`), withdrawal rate, and admin-commit ratio.
2. **Progress Over Time & Session Distribution:**
   - Compact table by period / workflow era (sessions, hours, new verified, withdrawn, admin %, velocity `fns/hr`, rating).
   - Session grade distribution (`A+`, `A`, `B`, `C`, `G`, `D`), best sessions, weakest stretch, and clickable link to the generated `session-ratings-YYYY-MM-DD.md` file.
3. **Issues Found ("What to Watch"):**
   - Ordered by severity, citing exact commit SHAs, file paths (clickable `file://` links), CI run IDs, and root causes:
     - First-pass quality / withdrawal rate & dominant root causes
     - CI health (any failed or blocked `latest` APK release)
     - Counter / tracking-doc drift (`README.md`, `UNVERIFIED.md`, `STANDINS.md`, malformed KDocs)
     - Device-testing backlog (`HANDOFF.md` / `MANUAL_TEST.md`)
     - Branch / workspace hygiene (`wip/*`, unpushed commits, worktrees)
4. **Prioritized Fixes:**
   - Group into **(a) Immediate repo/CI/tooling fixes**, **(b) Builder/Reviewer skill & process adjustments**, and **(c) Cadence / device-testing recommendations**.
   - Offer to apply the concrete fixes if the user wants.
