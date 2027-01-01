---
name: fe8-loop
description: >-
  Automated Builder/Reviewer loop for Fire Emblem 8 Android. Alternates fresh
  Gemini Helium (Medium) (`helium-milestone`) and Gemini Neon (Medium)
  (`neon-review`) subagents (with an optional temporary `high` override) and
  strict token and safety guardrails (cycle cap, consecutive fix-list cap,
  dirty-tree/blocker stops). Run the coordinator chat on a lightweight model
  (e.g. Helium Low) so orchestration overhead stays minimal.
---

# FE8 Automated Builder/Reviewer Loop (`fe8-loop`)

Orchestrates alternating **Builder** (`helium-milestone` on `Gemini Helium (Medium)`) and
**Reviewer** (`neon-review` on `Gemini Neon (Medium)`) passes in
`/home/dookim/FE8/Fire-Emblem-8-android` without manual copy-paste or `/compact`.

Because both skills store all handoff state on disk (`HANDOFF.md`, `docs/TASKS.md`,
`.cache/neon-fix-list.md`, and `origin/master..master`), each pass runs in a **fresh**
subagent conversation with zero stale context.

---

## Parameters & Defaults

Parse optional arguments from the user's message:
- **Cycle cap (`N`):** default **`3`** (e.g., `/fe8-loop 5` → `N = 5`). One cycle = up to one
  Helium pass + one Neon pass.
- **Model tier:** default **`medium`** (`Gemini Helium (Medium)` for Builder,
  `Gemini Neon (Medium)` for Reviewer). Supports temporary overrides for the current run
  (or a single pass/cycle when requested mid-loop):
  - `high` (e.g., `/fe8-loop high` or `/fe8-loop 2 high`) → run both Builder and Reviewer on
    `High` (`Gemini Helium (High)` / `Gemini Neon (High)`).
  - `builder=high` or `reviewer=high` → bump only that role to `High`, keeping the other on
    `Medium`.
  - If the user asks mid-loop to switch to `high` (e.g. for a single complex cycle/task),
    apply it only for the requested scope and revert to `Medium` afterward.
- **Max consecutive fix-lists:** **`3`** (hard guardrail — stop if Neon rejects and writes
  `.cache/neon-fix-list.md` three times in a row without pushing).
- **Coordinator rules:**
  - Never edit gameplay code, fix tests, or push `master` directly in the coordinator.
  - Keep every subagent return prompt to **3–5 lines** so the coordinator context stays tiny.
  - Do **not** poll subagents; wait for reactive wakeup after each `invoke_subagent`.

---

## Stop Trigger Protocol (`"wrap up"` / `"stop"`)

- If the user says `"wrap up"`, `"stop"`, or `"pause"` **while a subagent is running**:
  1. Forward `"wrap up"` to the active subagent via `send_message`.
  2. Wait for its checkpoint summary, then exit the loop and print the **Final Summary**.
- If between passes: exit immediately and print the **Final Summary**.

---

## Loop Execution

Initialize `cycle = 0` and `consecutive_fix_lists = 0`.

### Pre-Flight State Check (before Cycle 1)

Run one lightweight command in `/home/dookim/FE8/Fire-Emblem-8-android`:
```bash
git status -sb && echo "AHEAD=$(git rev-list --count origin/master..master)" && test -f .cache/neon-fix-list.md && echo "FIX_LIST=yes" || echo "FIX_LIST=no"
```

- **Dirty working tree stop:** If `git status -sb` shows uncommitted tracked changes or
  unexpected untracked files (excluding `.cache/`), **stop immediately** and ask the user how
  to handle them.
- **Smart start:**
  - If `AHEAD > 0` and `FIX_LIST=no`: start directly at **Step B (Neon Reviewer)** for Cycle 1
    so we don't waste a Helium turn.
  - Otherwise: start at **Step A (Helium Builder)**.

### Repeat while `cycle < N`

Increment `cycle += 1`.

#### Step A — Launch Builder (`Gemini Helium (Medium)` / `High` if overridden)

Call `invoke_subagent`:
- `TypeName`: `"self"`
- `Role`: `"FE8 Builder (cycle <cycle>)"`
- `Model`: `"Gemini Helium (Medium)"` (or `"Gemini Helium (High)"` when `high` / `builder=high` is active)
- `Workspace`: `"inherit"`
- `Prompt`:
  > Read `/home/dookim/FE8/Fire-Emblem-8-android/.agents/skills/helium-milestone/SKILL.md` and
  > execute a complete Builder session (`go`). Follow every rule in `GEMINI.md` and the skill
  > (never push to `origin/master`). Migration comes first: follow `GEMINI.md` rule 12.
  >
  > When finished, reply in **3–5 concise lines** only:
  > - Task ID & title worked on (or why you stopped)
  > - Local commit SHA(s) created (or `none`)
  > - Legacy code deleted, and the rule 12 measurements before and after
  > - Status: `READY_FOR_NEON`, `NO_WORK`, or `BLOCKED: <reason>`

Wait for the Builder subagent to finish. Then run the post-Builder check:
```bash
git status -sb && echo "AHEAD=$(git rev-list --count origin/master..master)" && test -f .cache/neon-fix-list.md && echo "FIX_LIST=yes" || echo "FIX_LIST=no"
```

**Builder guardrails (stop loop immediately if any trigger):**
1. Builder returned `BLOCKED` or `NO_WORK` (e.g., queue empty, needs owner phone retest, or
   needs a manual design decision), or worked on a task outside the `GEMINI.md` rule 12 order.
2. `AHEAD == 0` (Helium produced zero local commits to review).
3. Working tree is dirty (uncommitted tracked edits left behind).

#### Step B — Launch Reviewer (`Gemini Neon (Medium)` / `High` if overridden)

Call `invoke_subagent`:
- `TypeName`: `"self"`
- `Role`: `"FE8 Reviewer (cycle <cycle>)"`
- `Model`: `"Gemini Neon (Medium)"` (or `"Gemini Neon (High)"` when `high` / `reviewer=high` is active)
- `Workspace`: `"inherit"`
- `Prompt`:
  > Read `/home/dookim/FE8/Fire-Emblem-8-android/.agents/skills/neon-review/SKILL.md` and
  > execute a complete Reviewer session (`go`). Follow every rule in `GEMINI.md` and the skill.
  > Check `GEMINI.md` rule 12 (migration first) before anything else.
  >
  > When finished, reply in **3–5 concise lines** only:
  > - Outcome: `PUSHED`, `FIX_LIST`, `NO_WORK`, or `BLOCKED: <reason>`
  > - If `PUSHED`: pushed commit SHA, CI status, and rolling `latest` release run number
  > - If `FIX_LIST`: count of items and 1-line summary of the main issue(s)
  > - The rule 12 measurements before and after

Wait for the Reviewer subagent to finish. Then run the post-Reviewer check:
```bash
git status -sb && echo "AHEAD=$(git rev-list --count origin/master..master)" && test -f .cache/neon-fix-list.md && echo "FIX_LIST=yes" || echo "FIX_LIST=no"
```

**Reviewer guardrails:**
1. If Reviewer returned `PUSHED` (`AHEAD == 0` and `FIX_LIST=no`):
   - Set `consecutive_fix_lists = 0`.
   - Continue to next cycle (if `cycle < N`).
2. If `FIX_LIST=yes` (Reviewer wrote `.cache/neon-fix-list.md` without pushing):
   - Increment `consecutive_fix_lists += 1`.
   - If `consecutive_fix_lists >= 3`: **STOP immediately** (prevents infinite fix/review
     loops burning tokens). Report the fix-list summary to the user.
   - Otherwise, continue to next cycle so Helium auto-applies `.cache/neon-fix-list.md`
     (Priority 1).
3. If Reviewer returned `BLOCKED`, `NO_WORK`, or left a dirty working tree: **STOP
   immediately** and report to the user.

---

## Final Summary

When the loop ends (cap reached or guardrail triggered), output a concise report:
- **Cycles completed:** `<done> / <N>` and **stop reason**
- **Migration:** legacy lines, modern lines in use, ROM reads and `*Hooks` from start to end, and the
  legacy code deleted
- **Shipped commits:** list of pushed SHAs, task IDs, and latest CI run / rolling release
- **Pending state:** whether `.cache/neon-fix-list.md` or unpushed commits remain
- **Next queued task:** next `MIG` slice in `docs/TASKS.md`
