---
name: repo-progress-review
description: >-
  Review the progress and health of the Fire-Emblem-8-android modern overhaul: features playable on
  the owner's device, modern Kotlin code the live game uses, legacy code retired, moddability, CI,
  device-testing backlog, and workflow health, then propose prioritized fixes. Activate when the
  user asks to review commits, sessions, or repo progress, check first-pass quality, or diagnose
  workflow or CI issues.
---

# FE8 Repo Progress Review Skill

Review `/home/dookim/FE8/Fire-Emblem-8-android` against what the project is trying to become, find concrete
problems, and propose prioritized fixes.

**Read-only by default:** Do not change code, docs, or skills during the review unless the user asks.

---

## What This Project Is and Isn't

Read [PROJECT_BRIEF.md](../../../docs/PROJECT_BRIEF.md) and
[ADR 0017](../../../docs/decisions/0017-modern-architecture-incremental-migration.md) before judging anything.

- **It is** a complete modern overhaul: the exact same game (rules, RNG, timing, audio, 240×160 feel) as a
  scalable, native Kotlin Android app that any Android developer can read and mod.
- **It is** an incremental replacement: the APK stays playable while legacy `fe8.game.*` is replaced by
  `fe8.{data,domain,ui}.*` and then deleted.
- **It isn't** a port, an emulator, or a C transliteration. The decomp says how the game behaves, never how
  the Kotlin should be structured.

### Judge progress in this order
1. **Features:** playable in the app, and confirmed on the owner's device.
2. **Modern code in use:** `fe8.{data,domain,ui}.*` code the live game actually relies on. Foundation work that
   isn't wired in yet is real work, but report it as "built", not "in use".
3. **Legacy retired:** `fe8.game.*` code deleted; ROM address reads and `*Hooks` falling.
4. **Moddability:** data comes from typed repositories with overrides; rules sit behind clean interfaces.

### Quality gates (requirements, not progress)
Behavior matching the mGBA captures, `0 B/frame`, layering tests, no game content, and green CI. A failure is an
issue to report; a pass earns no progress.

### Never use as progress
- Function counts, percent of the decomp, functions per hour, or `@VerifiesPort` / `calls.txt` coverage.
  ADR 0017 retired them because they pushed agents into copying C.
- Letter grades or any other per-session score (owner decision, 2026-12-30).
- Commit counts, lines added, or file counts alone. They are context, and are easy to inflate.

Never recommend matching C code function by function or branch by branch. Legacy `@VerifiesPort` tests only need to
stay green until their system is migrated; losing one because its legacy code was replaced is expected.

---

## Procedure

### 1. Run the audit script

```bash
cd /home/dookim/FE8/Fire-Emblem-8-android
export FE8_ASSETS=/home/dookim/FE8/Fire-Emblem-8-android/.assets
python3 .agents/skills/repo-progress-review/scripts/audit_progress.py \
  --write-sessions /home/dookim/FE8/session-outcomes-$(date +%Y-%m-%d).md
```

Options: `--no-ci` when offline, `--days 14` for a wider recent window, `--json` for raw data. Omit
`--write-sessions` if the user only wants a summary.

How to read it:
- **"Referenced from boot"** follows names through the source from `:app` and `Fe8Boot.kt`. It shows that code is
  wired in, not that it runs. Confirm important cases by reading the call site.
- **Guards** run on a temporary clone of `HEAD`, so another agent's uncommitted work cannot fail them.
- **Local passing tests** read "unavailable" during a Gradle run or when results are partial. Do not report this as a
  regression, and never stop another agent's run to get a number.

### 2. Find the causes (do not guess)

Focus on the period the user asked about; otherwise use the recent window. Read the diffs, not just the subjects.

- **Features:** compare `docs/TASKS.md` with `docs/MANUAL_TEST.md`. Which player-visible problems were fixed,
  which are only claimed fixed, and which wait for the owner's device?
- **Priorities:** did sessions follow the migration-first order in `GEMINI.md` rule 12? Flag paused work that was
  done anyway, and any new file in `fe8.game.*`.
- **Modern code quality:** read new `fe8.{data,domain,ui}.*` files as an Android developer who has never seen the
  decomp. Look for C-shaped structure, GBA terms, magic sentinels, oversized classes, and rules a mod can't replace.
- **Unused modern code:** for each file listed as not in use, name the task that will wire it in. Flag it if none.
- **Legacy left behind:** after a `MIGRATE` task, was the replaced code deleted, or do two versions now exist?
- **Rising ROM reads or `*Hooks`:** find the commit and say whether a bug fix justified it.
- **Review-fix rounds:** group what the reviewer caught by cause. Repeated causes point to a missing check in
  [helium-milestone](../helium-milestone/SKILL.md), [neon-review](../neon-review/SKILL.md), or
  [GEMINI.md](../../../GEMINI.md).
- **CI failures:** give the failing step, the exact error, and whether a later commit fixed it.

### 3. Write the report

1. **Overall score (X/10) with reasons.** Base it on the four progress measures above, for the period reviewed. Say
   what would raise it.
2. **Outcomes.** A before/after table for the period: features finished or confirmed, modern code in use, modern code
   built, legacy left, ROM reads, `*Hooks`. Add a few lines on what each main piece of work achieved, and link the
   session table if one was written.
3. **Issues,** most serious first, each with its cause and commit SHA, file link, or CI run ID. Player-facing problems
   come before tooling and docs. List false alarms you ruled out in one line.
4. **Prioritized fixes:** (a) player-facing and architecture work, (b) repo, CI, and tooling, (c) skill or process
   changes, (d) device testing. Offer to apply them.
