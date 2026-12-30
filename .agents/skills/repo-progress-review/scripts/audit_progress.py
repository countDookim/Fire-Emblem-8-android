#!/usr/bin/env python3
"""Full-history commit, session, withdrawal, and health audit for Fire-Emblem-8-android.

Recounts verified functions across the entire git history with ONE consistent rule
(main-source `Ported from` KDoc, with or without backticks, AND test `@VerifiesPort` tag,
filtered to in-scope functions of `reference/decomp_functions.tsv`), clusters commits into
work sessions, tracks withdrawn claims, and checks live repo/CI/guard health.

Usage:
    python3 .agents/skills/repo-progress-review/scripts/audit_progress.py
    python3 .agents/skills/repo-progress-review/scripts/audit_progress.py \
        --write-sessions /home/dookim/FE8/session-ratings-2026-12-29.md
"""
from __future__ import annotations

import argparse
import datetime as dt
import json
import os
import re
import subprocess
import sys
from collections import Counter, defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parents[4]
sys.path.insert(0, str(ROOT / "tools"))
import progress  # noqa: E402

# Single consistent rule for historical recounting (handles plain and backticked citations).
HIST_PORTED_RX = re.compile(
    r"(?<![Pp]artially )Ported from `?((?:src|asm)/[\w./-]+)`?:\s*`?([\w, ]+)`?"
)
VERIFIES_RX = progress.VERIFIES_RX
README_VERIFIED_RX = re.compile(r"\((\d+)\s*/\s*(\d+)\s+functions in scope\)")
README_ADR17_RX = re.compile(
    r"\((\d+)\s+modern\s*/\s*(\d+)\s+game files\).*?"
    r"\*\*Legacy ROM reads:\*\*\s*`(\d+)`.*?"
    r"\*\*Legacy `\*Hooks`:\*\*\s*`(\d+)`.*?"
    r"\*\*Passing tests:\*\*\s*`(\d+)`"
)
MODERN_PATH_SEGMENTS = ("/fe8/data/", "/fe8/domain/", "/fe8/ui/")

MAIN_SEGMENTS = ("/src/main/kotlin/", "/src/commonMain/kotlin/", "/src/jvmMain/kotlin/")
TEST_SEGMENTS = ("/src/test/kotlin/", "/src/jvmTest/kotlin/")
CODE_EXTS = (".kt", ".java", ".py", ".sh", ".mjs", ".glsl", ".kts", ".c", ".h")


def run_cmd(cmd: list[str], cwd: Path = ROOT, check: bool = False) -> subprocess.CompletedProcess:
    return subprocess.run(cmd, cwd=cwd, capture_output=True, text=True, check=check)


def classify_kt(path: str) -> str | None:
    if not path.endswith(".kt") or path.startswith(".claude/") or "/build/" in path:
        return None
    if any(seg in path for seg in MAIN_SEGMENTS):
        return "main"
    if any(seg in path for seg in TEST_SEGMENTS):
        return "test"
    return None


def is_admin_commit(files: list[str], subject: str) -> bool:
    if not files:
        return True
    if any(f.endswith(CODE_EXTS) for f in files):
        return False
    return True


def parse_history(root: Path, in_scope: set[str]) -> list[dict]:
    """Stream all non-merge, non-CI commits and compute exact verified/withdrawn deltas."""
    # First pass: commit metadata + raw changed files + numstat in one git call.
    # Use raw for exact blob SHAs of .kt files and numstat for code line additions.
    raw_proc = subprocess.Popen(
        [
            "git", "log", "--no-merges", "--reverse", "--raw", "--no-renames", "--no-abbrev",
            "--format=COMMIT\t%H\t%at\t%an\t%s",
        ],
        cwd=root,
        stdout=subprocess.PIPE,
        text=True,
        errors="replace",
    )
    commits: list[dict] = []
    cur: dict | None = None
    needed_blobs: dict[str, str] = {}  # blob_sha -> kind ("main" or "test")

    assert raw_proc.stdout is not None
    for line in raw_proc.stdout:
        line = line.rstrip("\n")
        if line.startswith("COMMIT\t"):
            parts = line.split("\t", 4)
            sha, ts_s, author, subject = parts[1], parts[2], parts[3], parts[4]
            if author == "fe8-ci" or "[skip ci]" in subject:
                cur = None
                continue
            cur = {
                "sha": sha,
                "ts": int(ts_s),
                "author": author,
                "subject": subject,
                "files": [],
                "kt_changes": [],  # (kind, old_sha, new_sha)
                "code_added": 0,
                "modern_files_touched": set(),
            }
            commits.append(cur)
        elif cur is not None and line.startswith(":"):
            # :100644 100644 <old_sha> <new_sha> <status>\t<path>
            meta, path = line.split("\t", 1)
            fields = meta.split()
            old_sha, new_sha = fields[2], fields[3]
            cur["files"].append(path)
            kind = classify_kt(path)
            if kind is not None:
                cur["kt_changes"].append((kind, old_sha, new_sha))
                if kind == "main" and any(seg in path for seg in MODERN_PATH_SEGMENTS):
                    cur["modern_files_touched"].add(path)
                if old_sha != "0" * 40:
                    needed_blobs.setdefault(old_sha, kind)
                if new_sha != "0" * 40:
                    needed_blobs.setdefault(new_sha, kind)
    raw_proc.wait()

    # Numstat pass for Kotlin/code lines added per commit.
    num_proc = subprocess.Popen(
        ["git", "log", "--no-merges", "--reverse", "--numstat", "--format=COMMIT\t%H"],
        cwd=root,
        stdout=subprocess.PIPE,
        text=True,
        errors="replace",
    )
    by_sha = {c["sha"]: c for c in commits}
    cur_c: dict | None = None
    assert num_proc.stdout is not None
    for line in num_proc.stdout:
        line = line.rstrip("\n")
        if line.startswith("COMMIT\t"):
            cur_c = by_sha.get(line.split("\t", 1)[1])
        elif cur_c is not None and "\t" in line:
            add_s, _del_s, path = line.split("\t", 2)
            if add_s.isdigit() and path.endswith(CODE_EXTS):
                cur_c["code_added"] += int(add_s)
    num_proc.wait()

    # Batch-read all needed .kt blobs once via `git cat-file --batch`.
    blob_syms: dict[str, set[str]] = {}
    if needed_blobs:
        cat = subprocess.Popen(
            ["git", "cat-file", "--batch"],
            cwd=root,
            stdin=subprocess.PIPE,
            stdout=subprocess.PIPE,
        )
        assert cat.stdin is not None and cat.stdout is not None
        shas_ordered = list(needed_blobs.keys())
        # Feed in a separate writer or communicate in chunks? Write all SHAs via communicate:
        req = ("\n".join(shas_ordered) + "\n").encode("ascii")
        # Stream with threads to avoid pipe deadlock on large output.
        import threading

        def _feed() -> None:
            cat.stdin.write(req)
            cat.stdin.close()

        t = threading.Thread(target=_feed, daemon=True)
        t.start()
        for sha in shas_ordered:
            hdr = cat.stdout.readline().decode("ascii", errors="replace").strip()
            parts = hdr.split()
            if len(parts) < 3 or parts[1] == "missing":
                blob_syms[sha] = set()
                continue
            size = int(parts[2])
            data = cat.stdout.read(size)
            cat.stdout.read(1)  # trailing newline
            text = data.decode("utf-8", errors="replace")
            kind = needed_blobs[sha]
            syms: set[str] = set()
            if kind == "main":
                for m in HIST_PORTED_RX.finditer(text):
                    for n in (x.strip() for x in m.group(2).split(",")):
                        if n in in_scope:
                            syms.add(n)
            else:
                for m in VERIFIES_RX.finditer(text):
                    for n in re.findall(r'"([^"]+)"', m.group(1)):
                        if n in in_scope:
                            syms.add(n)
            blob_syms[sha] = syms
        t.join()
        cat.wait()

    # Replay history maintaining exact global refcounts of ported & verified tags.
    ported_refcount: Counter[str] = Counter()
    verifies_refcount: Counter[str] = Counter()
    currently_verified: set[str] = set()
    ever_verified: set[str] = set()

    for c in commits:
        touched: set[str] = set()
        for kind, old_sha, new_sha in c["kt_changes"]:
            counter = ported_refcount if kind == "main" else verifies_refcount
            old_syms = blob_syms.get(old_sha, set()) if old_sha != "0" * 40 else set()
            new_syms = blob_syms.get(new_sha, set()) if new_sha != "0" * 40 else set()
            for s in old_syms - new_syms:
                counter[s] -= 1
                if counter[s] <= 0:
                    counter.pop(s, None)
                touched.add(s)
            for s in new_syms - old_syms:
                counter[s] += 1
                touched.add(s)

        new_first: list[str] = []
        withdrawn: list[str] = []
        readded: list[str] = []
        for s in sorted(touched):
            now_v = ported_refcount[s] > 0 and verifies_refcount[s] > 0
            was_v = s in currently_verified
            if now_v and not was_v:
                currently_verified.add(s)
                if s not in ever_verified:
                    ever_verified.add(s)
                    new_first.append(s)
                else:
                    readded.append(s)
            elif was_v and not now_v:
                currently_verified.remove(s)
                withdrawn.append(s)

        c["new_verified"] = new_first
        c["withdrawn"] = withdrawn
        c["readded"] = readded
        c["total_verified"] = len(currently_verified)
        c["is_admin"] = is_admin_commit(c["files"], c["subject"])

    return commits


def grade_session(new_cnt: int, withdrawn_cnt: int, code_added: int) -> str:
    net = new_cnt - withdrawn_cnt
    if net >= 75:
        return "A+"
    if net >= 30:
        return "A"
    if net >= 10:
        return "B"
    if net >= 1:
        return "C"
    return "G" if code_added >= 400 else "D"


def cluster_sessions(commits: list[dict], gap_seconds: int = 7200) -> list[dict]:
    if not commits:
        return []
    ordered = sorted(commits, key=lambda c: c["ts"])
    sessions: list[dict] = []
    cur: list[dict] = [ordered[0]]
    for c in ordered[1:]:
        if c["ts"] - cur[-1]["ts"] > gap_seconds:
            sessions.append(_summarize_session(len(sessions) + 1, cur))
            cur = [c]
        else:
            cur.append(c)
    sessions.append(_summarize_session(len(sessions) + 1, cur))
    return sessions


def _summarize_session(idx: int, cs: list[dict]) -> dict:
    start_ts = min(c["ts"] for c in cs)
    end_ts = max(c["ts"] for c in cs)
    hours = round((end_ts - start_ts) / 3600.0, 1)
    new_v = sum(len(c["new_verified"]) for c in cs)
    wd = sum(len(c["withdrawn"]) for c in cs)
    code_added = sum(c["code_added"] for c in cs)
    modern_touched = len({p for c in cs for p in c["modern_files_touched"]})
    admin = sum(1 for c in cs if c["is_admin"])
    admin_pct = round(100.0 * admin / len(cs))
    # Pick representative main commit (most new verified, else most code added, else first).
    main_c = max(cs, key=lambda c: (len(c["new_verified"]), c["code_added"], -c["ts"]))
    return {
        "index": idx,
        "start_ts": start_ts,
        "end_ts": end_ts,
        "hours": hours,
        "commits": len(cs),
        "new": new_v,
        "withdrawn": wd,
        "net": new_v - wd,
        "code_added": code_added,
        "modern_touched": modern_touched,
        "admin_commits": admin,
        "admin_pct": admin_pct,
        "grade": grade_session(new_v, wd, code_added),
        "main_commit": main_c["subject"][:96],
        "commit_list": cs,
    }


def write_sessions_md(path: Path, sessions: list[dict], tz_offset_hours: int) -> None:
    tz = dt.timezone(dt.timedelta(hours=tz_offset_hours))
    first_d = dt.datetime.fromtimestamp(sessions[0]["start_ts"], tz).strftime("%d %b")
    last_d = dt.datetime.fromtimestamp(sessions[-1]["end_ts"], tz).strftime("%d %b %Y")
    lines = [
        f"# FE8 Android: rating per work session ({first_d} to {last_d})",
        "",
        f"A session is a run of commits with no gap over 2 hours (author time, UTC{tz_offset_hours:+d}; CI bot and merges left out).",
        '"New" is functions first counted as verified; "Withdrawn" is functions whose verified claim was removed.',
        "Counted with one rule for the whole history, including backticked KDocs.",
        "",
        "Grade is by net output (new minus withdrawn): A+ 75 or more, A 30-74, B 10-29, C 1-9.",
        "With no net gain: G (groundwork) if 400+ code lines were added, otherwise D. Grades measure output, not difficulty.",
        "",
        "| # | Start | Hours | Commits | New | Withdrawn | Code lines added | Admin commits | Grade | Main commit |",
        "|---:|---|---:|---:|---:|---:|---:|---:|:-:|---|",
    ]
    for s in sessions:
        start_s = dt.datetime.fromtimestamp(s["start_ts"], tz).strftime("%m-%d %H:%M")
        subj = s["main_commit"].replace("|", "\\|")
        lines.append(
            f"| {s['index']} | {start_s} | {s['hours']:.1f} | {s['commits']} | {s['new']} | "
            f"{s['withdrawn']} | {s['code_added']} | {s['admin_pct']}% | {s['grade']} | {subj} |"
        )
    path.write_text("\n".join(lines) + "\n", encoding="utf-8")


def run_health_checks(root: Path, check_ci: bool, recent_days: int) -> dict:
    health: dict = {}
    # 1. README reported progress (ADR 0017 migration metrics + legacy fallback)
    readme = (root / "README.md").read_text(encoding="utf-8")
    m = README_VERIFIED_RX.search(readme)
    health["readme_verified"] = int(m.group(1)) if m else None
    health["readme_total"] = int(m.group(2)) if m else None

    mig_live = progress.scan_migration_metrics(root)
    live_total_game = mig_live["modern_files"] + mig_live["legacy_files"]
    live_passing = len(progress.passed_tests(root))
    health["migration_live"] = {
        **mig_live,
        "total_game_files": live_total_game,
        "passing_tests": live_passing,
    }
    am = README_ADR17_RX.search(readme)
    if am:
        readme_mig = {
            "modern_files": int(am.group(1)),
            "total_game_files": int(am.group(2)),
            "rom_addr_reads": int(am.group(3)),
            "hooks_interfaces": int(am.group(4)),
            "passing_tests": int(am.group(5)),
        }
        health["readme_migration"] = readme_mig
        health["readme_migration_drift"] = {
            k: health["migration_live"][k] - readme_mig[k]
            for k in readme_mig
            if health["migration_live"][k] != readme_mig[k]
        }
    else:
        health["readme_migration"] = None
        health["readme_migration_drift"] = None

    # 2. Static Python guards
    env = dict(os.environ)
    env.setdefault("FE8_ASSETS", str(root / ".assets"))
    guards = [
        ("layering_tests", [sys.executable, "-m", "unittest", "discover", "-s", "tools/tests"]),
        ("progress_check", [sys.executable, "tools/progress.py", "--check"]),
        ("unverified_check", [sys.executable, "tools/unverified.py", "--check"]),
        ("standins_check", [sys.executable, "tools/standins.py", "--check"]),
    ]
    if (root / ".assets").is_dir():
        guards.append(
            ("no_game_text", [sys.executable, "tools/check_no_game_text_in_source.py"])
        )
    guard_results = {}
    for name, cmd in guards:
        p = subprocess.run(cmd, cwd=root, env=env, capture_output=True, text=True)
        out_lines = (p.stdout + "\n" + p.stderr).strip().splitlines()
        summary = [l for l in out_lines if any(k in l for k in ("ERROR", "malformed-kdocs", "ported-without-tag", "missing-reason", "Out-of-date", "ok ("))]
        guard_results[name] = {
            "ok": p.returncode == 0,
            "summary": summary[:6] if summary else out_lines[-3:],
        }
    health["guards"] = guard_results

    # 3. calls.txt audit on commits from the last `recent_days`
    since_sha = run_cmd(
        ["git", "rev-list", "-n", "1", f"--before={recent_days}.days.ago", "HEAD"], cwd=root
    ).stdout.strip()
    if since_sha and (root / "tools" / "check_verifies_in_calls.py").is_file() and (root / ".assets").is_dir():
        p = subprocess.run(
            [sys.executable, "tools/check_verifies_in_calls.py", "--diff", f"{since_sha}..HEAD"],
            cwd=root,
            env=env,
            capture_output=True,
            text=True,
        )
        health["calls_audit_recent"] = {
            "range": f"{since_sha[:8]}..HEAD",
            "ok": p.returncode == 0,
            "output": (p.stdout + "\n" + p.stderr).strip().splitlines()[-15:],
        }

    # 4. Branch & working-tree hygiene
    status_lines = run_cmd(["git", "status", "-sb"], cwd=root).stdout.strip().splitlines()
    branches = run_cmd(["git", "branch", "--format=%(refname:short)"], cwd=root).stdout.strip().splitlines()
    wip_branches = [b for b in branches if b.startswith("wip/")]
    unpushed = run_cmd(["git", "log", "--oneline", "origin/master..HEAD"], cwd=root).stdout.strip().splitlines()
    worktrees = list((root / ".claude" / "worktrees").iterdir()) if (root / ".claude" / "worktrees").is_dir() else []
    health["git"] = {
        "status_header": status_lines[0] if status_lines else "",
        "dirty_count": max(0, len(status_lines) - 1),
        "unpushed_count": len(unpushed),
        "unpushed": unpushed[:10],
        "wip_branches": wip_branches,
        "worktrees": [w.name for w in worktrees],
    }

    # 5. Device testing backlog from HANDOFF.md
    handoff = (root / "HANDOFF.md").read_text(encoding="utf-8") if (root / "HANDOFF.md").is_file() else ""
    pending_line = next((l.strip() for l in handoff.splitlines() if "Pending owner device confirmation" in l), "")
    health["device_testing_pending"] = pending_line

    # 6. CI status via gh
    if check_ci:
        p = run_cmd(
            ["gh", "run", "list", "--repo", "countDookim/Fire-Emblem-8-android", "--limit", "5",
             "--json", "databaseId,status,conclusion,displayTitle,headSha,createdAt"],
            cwd=root,
        )
        if p.returncode == 0 and p.stdout.strip():
            runs = json.loads(p.stdout)
            ci_info = {"runs": runs, "latest_failure_steps": [], "latest_failure_tail": []}
            failed = next((r for r in runs if r.get("conclusion") == "failure"), None)
            if failed:
                rid = str(failed["databaseId"])
                sp = run_cmd(
                    ["gh", "run", "view", rid, "--repo", "countDookim/Fire-Emblem-8-android",
                     "--json", "jobs", "--jq", '.jobs[].steps[] | select(.conclusion=="failure") | .name'],
                    cwd=root,
                )
                ci_info["latest_failure_steps"] = [s for s in sp.stdout.splitlines() if s.strip()]
                lp = run_cmd(
                    ["gh", "run", "view", rid, "--repo", "countDookim/Fire-Emblem-8-android", "--log-failed"],
                    cwd=root,
                )
                ci_info["latest_failure_tail"] = lp.stdout.splitlines()[-25:]
            health["ci"] = ci_info
        else:
            health["ci"] = {"error": p.stderr.strip() or "gh unavailable"}

    return health


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawTextHelpFormatter)
    ap.add_argument("--days", type=int, default=7, help="Recent spotlight window in days (default: 7)")
    ap.add_argument("--gap-hours", type=float, default=2.0, help="Session split gap in hours (default: 2.0)")
    ap.add_argument("--tz-offset", type=int, default=2, help="Local timezone UTC offset for session table (default: +2)")
    ap.add_argument("--write-sessions", type=Path, default=None, help="Write per-session Markdown table to PATH")
    ap.add_argument("--no-ci", action="store_true", help="Skip GitHub Actions gh checks")
    ap.add_argument("--json", action="store_true", help="Output raw JSON summary")
    args = ap.parse_args(argv)

    ref = progress.load_reference(ROOT)
    in_scope = {n for n, r in ref.items() if not progress.is_out_of_scope(n, r)}
    commits = parse_history(ROOT, in_scope)
    sessions = cluster_sessions(commits, gap_seconds=int(args.gap_hours * 3600))
    health = run_health_checks(ROOT, check_ci=not args.no_ci, recent_days=args.days)

    if args.write_sessions and sessions:
        write_sessions_md(args.write_sessions, sessions, args.tz_offset)

    first_ts = commits[0]["ts"] if commits else 0
    last_ts = commits[-1]["ts"] if commits else 0
    days_span = max(1, round((last_ts - first_ts) / 86400.0))
    head_verified = commits[-1]["total_verified"] if commits else 0
    total_hours = sum(s["hours"] for s in sessions)
    total_new = sum(s["new"] for s in sessions)
    total_wd = sum(s["withdrawn"] for s in sessions)
    total_admin = sum(s["admin_commits"] for s in sessions)

    cutoff = last_ts - args.days * 86400
    recent_sessions = [s for s in sessions if s["end_ts"] >= cutoff]
    rec_hours = sum(s["hours"] for s in recent_sessions)
    rec_new = sum(s["new"] for s in recent_sessions)
    rec_wd = sum(s["withdrawn"] for s in recent_sessions)
    rec_commits = sum(s["commits"] for s in recent_sessions)
    rec_admin = sum(s["admin_commits"] for s in recent_sessions)
    rec_wd_commits = [
        {"sha": c["sha"][:8], "subject": c["subject"], "withdrawn": c["withdrawn"]}
        for s in recent_sessions
        for c in s["commit_list"]
        if c["withdrawn"]
    ]

    grades = Counter(s["grade"] for s in sessions)
    top_sessions = sorted(sessions, key=lambda s: (-s["net"], -s["new"]))[:5]

    if args.json:
        print(json.dumps({
            "days_span": days_span,
            "total_commits": len(commits),
            "total_sessions": len(sessions),
            "head_verified": head_verified,
            "in_scope_total": len(in_scope),
            "recent_window_days": args.days,
            "recent": {
                "sessions": len(recent_sessions),
                "hours": round(rec_hours, 1),
                "new_verified": rec_new,
                "withdrawn": rec_wd,
                "admin_pct": round(100.0 * rec_admin / rec_commits, 1) if rec_commits else 0.0,
                "withdrawn_commits": rec_wd_commits,
            },
            "grades": dict(grades),
            "health": health,
        }, indent=2))
        return 0

    tz = dt.timezone(dt.timedelta(hours=args.tz_offset))
    pct = 100.0 * head_verified / len(in_scope) if in_scope else 0.0
    print(f"=== FE8 Progress & Health Audit ===")
    print(f"History: {len(commits)} non-bot commits over {days_span} days ({len(sessions)} sessions, {total_hours:.1f}h)")
    mig_live = health["migration_live"]
    mig_pct = (
        100.0 * mig_live["modern_files"] / mig_live["total_game_files"]
        if mig_live["total_game_files"]
        else 0.0
    )
    print(
        f"ADR 0017 Migration (live): {mig_live['modern_files']} / {mig_live['total_game_files']} modern files "
        f"({mig_pct:.1f}%) | legacy ROM reads={mig_live['rom_addr_reads']} | "
        f"legacy *Hooks={mig_live['hooks_interfaces']} | passing JVM tests={mig_live['passing_tests']}"
    )
    if health["readme_migration"] is not None:
        drift = health["readme_migration_drift"]
        if drift:
            drift_s = ", ".join(f"{k}:{v:+d}" for k, v in drift.items())
            print(f"README.md ADR 0017 drift: {drift_s}")
        else:
            print("README.md ADR 0017 metrics: in sync")
    print(f"Legacy verified at HEAD: {head_verified} / {len(in_scope)} ({pct:.1f}%)")
    if health["readme_verified"] is not None:
        diff = head_verified - health["readme_verified"]
        print(f"README.md reports (legacy): {health['readme_verified']} / {health['readme_total']} (delta: {diff:+d})")
    print(
        f"All-time: new={total_new}, withdrawn={total_wd} "
        f"({(100.0 * total_wd / total_new if total_new else 0):.1f}%), "
        f"admin={round(100.0 * total_admin / len(commits)) if commits else 0}%"
    )
    rec_modern = len({p for s in recent_sessions for c in s["commit_list"] for p in c["modern_files_touched"]})
    print(
        f"Last {args.days}d: {len(recent_sessions)} sessions, {rec_hours:.1f}h, "
        f"new={rec_new}, withdrawn={rec_wd} "
        f"({(100.0 * rec_wd / rec_new if rec_new else 0):.1f}%), "
        f"velocity={(rec_new / rec_hours if rec_hours else 0):.1f} fns/h, "
        f"modern_files_touched={rec_modern}, "
        f"admin={round(100.0 * rec_admin / rec_commits) if rec_commits else 0}%"
    )
    print("Grades:", ", ".join(f"{g}={grades[g]}" for g in ("A+", "A", "B", "C", "G", "D")))
    print("\nTop 5 sessions by net new functions:")
    for s in top_sessions:
        st = dt.datetime.fromtimestamp(s["start_ts"], tz).strftime("%Y-%m-%d %H:%M")
        print(f"  #{s['index']} {st} ({s['hours']:.1f}h): +{s['new']} / -{s['withdrawn']} (net {s['net']}) — {s['main_commit']}")

    if rec_wd_commits:
        print(f"\nRecent commits with withdrawn verified claims (last {args.days}d):")
        for wc in rec_wd_commits:
            sample = ", ".join(wc["withdrawn"][:8])
            more = f" (+{len(wc['withdrawn']) - 8} more)" if len(wc["withdrawn"]) > 8 else ""
            print(f"  {wc['sha']} (-{len(wc['withdrawn'])}): {wc['subject']}")
            print(f"    withdrawn: {sample}{more}")

    print("\n=== Live Health Checks ===")
    for name, res in health["guards"].items():
        status = "OK" if res["ok"] else "FAIL"
        print(f"  [{status}] {name}")
        if not res["ok"]:
            for line in res["summary"]:
                print(f"      {line}")

    if "calls_audit_recent" in health:
        ca = health["calls_audit_recent"]
        print(f"  [{'OK' if ca['ok'] else 'WARN/FAIL'}] calls_audit ({ca['range']})")
        if not ca["ok"]:
            for line in ca["output"]:
                print(f"      {line}")

    g = health["git"]
    print(f"  [INFO] git: {g['status_header']} | dirty={g['dirty_count']} | unpushed={g['unpushed_count']} | wip_branches={g['wip_branches']} | worktrees={g['worktrees']}")
    if health["device_testing_pending"]:
        print(f"  [INFO] device testing: {health['device_testing_pending'][:220]}")

    if "ci" in health:
        ci = health["ci"]
        if "error" in ci:
            print(f"  [WARN] CI check error: {ci['error']}")
        else:
            print("  Recent CI runs:")
            for r in ci["runs"]:
                print(f"    {r['databaseId']} [{r['status']}/{r['conclusion']}] {r['headSha'][:8]} {r['displayTitle'][:60]}")
            if ci["latest_failure_steps"]:
                print(f"    Latest failure step(s): {', '.join(ci['latest_failure_steps'])}")
                for line in ci["latest_failure_tail"][-10:]:
                    print(f"      {line}")

    if args.write_sessions:
        print(f"\nWrote session ratings table to {args.write_sessions}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
