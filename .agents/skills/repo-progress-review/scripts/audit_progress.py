#!/usr/bin/env python3
"""Outcome and health audit for the Fire-Emblem-8-android modern overhaul (ADR 0017).

The project rebuilds the exact same game as modern Kotlin; it is not a C port. So this script reports what
changed for the running game and the architecture, and never counts C functions or grades sessions:
  - modern `fe8.{data,domain,ui}.*` code, and how much of it the booted game references;
  - legacy `fe8.game.*` code, ROM address literals, and `*Hooks` interfaces that remain;
  - per-session outcomes, device-testing backlog, and guard / CI / workspace health.

"Referenced from boot" follows names through the source, starting at `:app` and `Fe8Boot.kt`. It is an upper
bound: it shows that code is wired in, not that a given line runs.

Usage:
    python3 .agents/skills/repo-progress-review/scripts/audit_progress.py
    python3 .agents/skills/repo-progress-review/scripts/audit_progress.py --write-sessions PATH.md
"""
from __future__ import annotations

import argparse
import datetime as dt
import json
import os
import re
import subprocess
import sys
import tempfile
from collections import defaultdict
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

ROOT = Path(__file__).resolve().parents[4]
sys.path.insert(0, str(ROOT / "tools"))
import progress  # noqa: E402

GH_REPO = "countDookim/Fire-Emblem-8-android"
ADR_PATH = "docs/decisions/0017-modern-architecture-incremental-migration.md"
CODE_EXTS = (".kt", ".java", ".py", ".sh", ".mjs", ".glsl", ".kts", ".c", ".h")
SOURCE_RX = re.compile(r"^(?:game|app)/src/(?:main|commonMain|jvmMain|androidMain)/.*\.kt$")
TASK_RX = re.compile(r"\b(?:BUG|MOD|MIG|PW|BA|IS|LG|POL|APP|EP|PP|PC|C\d+|D\d+|M\d+)-[A-Za-z0-9][\w-]*")
REVIEW_FIX_RX = re.compile(r"\breview(?:er)?(?:\s+(?:fix(?:es)?|findings?|list)\b|:)", re.I)
README_TESTS_RX = re.compile(r"\*\*Passing tests:\*\*\s*`(\d+)`")
DECL_RX = re.compile(
    r"^(?:@\w+(?:\([^)]*\))?\s+)*"
    r"(?:(?:public|internal|private|abstract|sealed|open|data|enum|value|annotation|fun|const|inline|expect"
    r"|actual|suspend|operator|tailrec|lateinit)\s+)*"
    r"(?:class|interface|object|typealias|fun|val|var)\s+(?:<[^>]*>\s*)?(?:[\w<>?, ]+\.)?(\w+)",
    re.M,
)
QUALIFIED_RX = re.compile(r"\bfe8\.(?:data|domain|ui|game)[\w.]*")
METRICS = (
    "modern_files", "modern_lines", "modern_live_files", "modern_live_lines",
    "legacy_files", "legacy_lines", "legacy_live_files", "rom_addr_reads", "hooks_interfaces",
)


def run_cmd(cmd: list[str], cwd: Path = ROOT, env: dict | None = None) -> subprocess.CompletedProcess:
    return subprocess.run(cmd, cwd=cwd, env=env, capture_output=True, text=True, errors="replace")


# --- Live-use scan -----------------------------------------------------------------------------------------


class SourceFile:
    """What one Kotlin file declares and mentions, with comments removed."""

    def __init__(self, text: str) -> None:
        code = re.sub(r"//[^\n]*", "", re.sub(r"/\*.*?\*/", "", text, flags=re.S))
        m = progress.PKG_RX.search(code)
        self.pkg = m.group(1) if m else ""
        self.declares = {d.group(1) for d in DECL_RX.finditer(code)}
        self.imports = set(re.findall(r"^import\s+([\w.*]+)", code, re.M))
        body = re.sub(r"^(?:package|import)\b[^\n]*", "", code, flags=re.M)
        self.words = set(re.findall(r"\w+", body))
        self.qualified = set(QUALIFIED_RX.findall(body))
        self.lines = sum(1 for line in code.splitlines() if line.strip())
        self.modern = bool(progress.MODERN_PKG_RX.match(self.pkg))
        self.legacy = bool(progress.LEGACY_GAME_PKG_RX.match(self.pkg))
        self.rom_reads = self.hooks = 0
        if (self.modern or self.legacy) and not progress.LOADER_EXEMPT_RX.match(self.pkg):
            kept = [progress.strip_comment(line) for line in text.splitlines()]
            self.rom_reads = sum(len(progress.ROM_ADDR_RX.findall(c)) for c in kept)
            self.hooks = sum(len(progress.HOOKS_IFACE_RX.findall(c)) for c in kept)


class LiveUseScanner:
    """Measures modern/legacy `:game` code, and what the app references, at any commit."""

    def __init__(self, root: Path = ROOT) -> None:
        self.root = root
        self.blobs: dict[str, SourceFile] = {}
        self.cache: dict[str, dict] = {}

    def _load(self, sha: str) -> dict[str, SourceFile]:
        listing = subprocess.run(
            ["git", "ls-tree", "-r", "-z", sha], cwd=self.root, check=True, capture_output=True
        ).stdout.decode("utf-8", errors="replace")
        paths: dict[str, str] = {}
        for entry in filter(None, listing.split("\0")):
            meta, path = entry.split("\t", 1)
            if SOURCE_RX.match(path):
                paths[path] = meta.split()[2]
        missing = sorted(set(paths.values()) - self.blobs.keys())
        if missing:
            data = subprocess.run(
                ["git", "cat-file", "--batch"], cwd=self.root, check=True, capture_output=True,
                input=("\n".join(missing) + "\n").encode("ascii"),
            ).stdout
            pos = 0
            for blob in missing:
                eol = data.index(b"\n", pos)
                size = int(data[pos:eol].split()[2])
                self.blobs[blob] = SourceFile(data[eol + 1:eol + 1 + size].decode("utf-8", errors="replace"))
                pos = eol + 2 + size
        return {path: self.blobs[blob] for path, blob in paths.items()}

    def snapshot(self, sha: str) -> dict:
        if sha in self.cache:
            return self.cache[sha]
        files = self._load(sha)
        declared: dict[str, dict[str, set[str]]] = defaultdict(lambda: defaultdict(set))
        for path, f in files.items():
            for name in f.declares:
                declared[f.pkg][name].add(path)

        def resolve(dotted: str) -> set[str]:
            parts = dotted.split(".")
            for k in range(len(parts) - 1, 0, -1):
                hit = declared.get(".".join(parts[:k]), {}).get(parts[k])
                if hit:
                    return hit
            return set()

        def references(f: SourceFile) -> set[str]:
            out: set[str] = set()
            packages = [f.pkg] + [i[:-2] for i in f.imports if i.endswith(".*")]
            for pkg in packages:
                names = declared.get(pkg, {})
                for name in f.words & names.keys():
                    out |= names[name]
            for dotted in f.imports | f.qualified:
                if not dotted.endswith("*"):
                    out |= resolve(dotted)
            return out

        live = {p for p in files if p.startswith("app/") or p.endswith("/Fe8Boot.kt")}
        todo = list(live)
        while todo:
            for path in references(files[todo.pop()]) - live:
                live.add(path)
                todo.append(path)

        modern = [p for p, f in files.items() if f.modern]
        legacy = [p for p, f in files.items() if f.legacy]
        snap = {
            "modern_files": len(modern),
            "modern_lines": sum(files[p].lines for p in modern),
            "modern_live_files": sum(p in live for p in modern),
            "modern_live_lines": sum(files[p].lines for p in modern if p in live),
            "legacy_files": len(legacy),
            "legacy_lines": sum(files[p].lines for p in legacy),
            "legacy_live_files": sum(p in live for p in legacy),
            "rom_addr_reads": sum(f.rom_reads for f in files.values()),
            "hooks_interfaces": sum(f.hooks for f in files.values()),
            "modern_not_live": sorted(p for p in modern if p not in live),
        }
        self.cache[sha] = snap
        return snap


def diff(before: dict, after: dict) -> dict:
    return {k: after[k] - before[k] for k in METRICS}


# --- History and sessions ----------------------------------------------------------------------------------


def parse_history(root: Path = ROOT) -> list[dict]:
    """All non-merge, non-bot commits, oldest first, with changed files and code lines added."""
    out = run_cmd(
        ["git", "log", "--no-merges", "--reverse", "--topo-order", "--numstat", "--no-renames",
         "--format=COMMIT%x09%H%x09%at%x09%an%x09%s"],
        cwd=root,
    ).stdout
    commits: list[dict] = []
    cur: dict | None = None
    for line in out.splitlines():
        if line.startswith("COMMIT\t"):
            _, sha, ts, author, subject = line.split("\t", 4)
            if author == "fe8-ci" or "[skip ci]" in subject:
                cur = None
                continue
            cur = {"sha": sha, "ts": int(ts), "subject": subject, "files": [], "code_added": 0}
            commits.append(cur)
        elif cur is not None and line.count("\t") >= 2:
            added, _removed, path = line.split("\t", 2)
            cur["files"].append(path)
            if added.isdigit() and path.endswith(CODE_EXTS):
                cur["code_added"] += int(added)
    for c in commits:
        c["docs_only"] = not any(f.endswith(CODE_EXTS) for f in c["files"])
        c["review_fix"] = not c["docs_only"] and bool(REVIEW_FIX_RX.search(c["subject"]))
        c["touches_game"] = any(SOURCE_RX.match(f) for f in c["files"])
    return commits


def cluster_sessions(commits: list[dict], gap_seconds: int = 7200) -> list[dict]:
    """Group commits into sessions wherever the author-time gap exceeds [gap_seconds]."""
    order = {c["sha"]: i for i, c in enumerate(commits)}
    groups: list[list[dict]] = []
    for c in sorted(commits, key=lambda c: c["ts"]):
        if groups and c["ts"] - groups[-1][-1]["ts"] <= gap_seconds:
            groups[-1].append(c)
        else:
            groups.append([c])
    sessions = []
    for i, cs in enumerate(groups, 1):
        tasks = dict.fromkeys(t for c in cs if not c["docs_only"] for t in TASK_RX.findall(c["subject"]))
        sessions.append({
            "index": i,
            "start_ts": cs[0]["ts"],
            "end_ts": cs[-1]["ts"],
            "hours": round((cs[-1]["ts"] - cs[0]["ts"]) / 3600.0, 1),
            "commits": len(cs),
            "code_added": sum(c["code_added"] for c in cs),
            "review_fixes": sum(c["review_fix"] for c in cs),
            "docs_only": sum(c["docs_only"] for c in cs),
            "tasks": list(tasks),
            "main_commit": max(cs, key=lambda c: c["code_added"])["subject"][:96],
            "last_sha": max(cs, key=lambda c: order[c["sha"]])["sha"],
            "commit_list": cs,
            "delta": None,
        })
    return sessions


def adr_timestamp(root: Path = ROOT) -> int | None:
    out = run_cmd(["git", "log", "--diff-filter=A", "--format=%at", "--", ADR_PATH], cwd=root).stdout.split()
    return int(out[-1]) if out else None


def attach_outcomes(root: Path, sessions: list[dict], scanner: LiveUseScanner) -> None:
    """Set `delta` on every session since ADR 0017; earlier ones built the legacy foundation."""
    adr_ts = adr_timestamp(root)
    if adr_ts is None:
        return
    for prev, s in zip([None, *sessions], sessions):
        if s["end_ts"] >= adr_ts and prev is not None:
            s["delta"] = diff(scanner.snapshot(prev["last_sha"]), scanner.snapshot(s["last_sha"]))


def wiring_changes(root: Path, commits: list[dict], scanner: LiveUseScanner) -> list[dict]:
    """Commits that put modern code into the running game, or removed legacy files."""
    out = []
    for c in commits:
        if not c["touches_game"]:
            continue
        parent = run_cmd(["git", "rev-parse", "--verify", "-q", f"{c['sha']}^"], cwd=root).stdout.strip()
        if not parent:
            continue
        d = diff(scanner.snapshot(parent), scanner.snapshot(c["sha"]))
        if d["modern_live_files"] or d["legacy_files"] < 0:
            out.append({"sha": c["sha"][:8], "subject": c["subject"], "delta": d})
    return out


def collect_progress(root: Path = ROOT, days: int = 7, gap_hours: float = 2.0) -> dict:
    scanner = LiveUseScanner(root)
    commits = parse_history(root)
    sessions = cluster_sessions(commits, int(gap_hours * 3600))
    attach_outcomes(root, sessions, scanner)
    cutoff = max((c["ts"] for c in commits), default=0) - days * 86400
    recent = [c for c in commits if c["ts"] >= cutoff]
    adr_ts = adr_timestamp(root)
    since_adr = [c for c in recent if adr_ts is not None and c["ts"] >= adr_ts]
    return {
        "days": days,
        "commits": commits,
        "sessions": sessions,
        "recent": recent,
        "live": scanner.snapshot("HEAD"),
        "wiring": wiring_changes(root, since_adr, scanner),
    }


def signed(n: int) -> str:
    return f"{n:+,}" if n else "0"


def write_sessions_md(path: Path, sessions: list[dict], tz_offset: int) -> None:
    tz = dt.timezone(dt.timedelta(hours=tz_offset))
    lines = [
        "# FE8 Android: outcomes per work session",
        "",
        f"A session is a run of commits with no gap over the split limit (author time, UTC{tz_offset:+d}; CI bot and",
        "merges left out). The project is a modern rebuild, not a port (ADR 0017), so sessions show outcomes, not scores.",
        "",
        "- **Modern in use:** change in modern code lines referenced from boot. Wired in, not proof that it runs.",
        "- **Modern built:** change in all modern code lines, wired or not.",
        "- **Legacy, ROM reads, Hooks:** what is left to replace; falling is good.",
        "- Sessions before ADR 0017 built the legacy foundation, so only their activity is shown.",
        "",
        "| # | Start | Hours | Commits | Review fixes | Modern in use | Modern built | Legacy | ROM reads | Hooks "
        "| Tasks | Main commit |",
        "|---:|---|---:|---:|---:|---:|---:|---:|---:|---:|---|---|",
    ]
    for s in sessions:
        d = s["delta"]
        if d is None:
            cells = ["legacy foundation", "–", "–", "–", "–"]
        else:
            cells = [signed(d[k]) for k in
                     ("modern_live_lines", "modern_lines", "legacy_lines", "rom_addr_reads", "hooks_interfaces")]
        start = dt.datetime.fromtimestamp(s["start_ts"], tz).strftime("%Y-%m-%d %H:%M")
        tasks = ", ".join(s["tasks"][:8]) + (f" +{len(s['tasks']) - 8}" if len(s["tasks"]) > 8 else "")
        subject = s["main_commit"].replace("|", "\\|")
        lines.append(
            f"| {s['index']} | {start} | {s['hours']:.1f} | {s['commits']} | {s['review_fixes']} | "
            f"{' | '.join(cells)} | {tasks or '–'} | {subject} |"
        )
    path.write_text("\n".join(lines) + "\n", encoding="utf-8")


def print_progress(p: dict, tz_offset: int) -> None:
    tz = dt.timezone(dt.timedelta(hours=tz_offset))
    live, sessions, recent = p["live"], p["sessions"], p["recent"]
    print("=== Modern overhaul at HEAD (ADR 0017) ===")
    print(f"Modern code: {live['modern_files']} files, {live['modern_lines']:,} lines; referenced from boot: "
          f"{live['modern_live_files']} files, {live['modern_live_lines']:,} lines")
    print(f"Legacy left: {live['legacy_files']} files, {live['legacy_lines']:,} lines "
          f"({live['legacy_files'] - live['legacy_live_files']} files not referenced from boot); "
          f"ROM reads {live['rom_addr_reads']}; *Hooks {live['hooks_interfaces']}")
    if live["modern_not_live"]:
        print("Modern but not in use yet:")
        for path in live["modern_not_live"]:
            print(f"  {path}")
    print("\nCommits that wired in modern code or removed legacy files:")
    for w in p["wiring"]:
        d = w["delta"]
        print(f"  {w['sha']} modern in use {signed(d['modern_live_files'])} files / "
              f"{signed(d['modern_live_lines'])} lines, legacy {signed(d['legacy_files'])} files / "
              f"{signed(d['legacy_lines'])} lines: {w['subject']}")
    if not p["wiring"]:
        print("  none in this window")
    print("\nSessions since ADR 0017 (change in lines):")
    for s in (s for s in sessions if s["delta"]):
        d = s["delta"]
        start = dt.datetime.fromtimestamp(s["start_ts"], tz).strftime("%Y-%m-%d %H:%M")
        print(f"  #{s['index']} {start} {s['hours']:.1f}h, {s['commits']} commits ({s['review_fixes']} review fixes): "
              f"in use {signed(d['modern_live_lines'])}, built {signed(d['modern_lines'])}, "
              f"legacy {signed(d['legacy_lines'])}, ROM reads {signed(d['rom_addr_reads'])}, "
              f"Hooks {signed(d['hooks_interfaces'])}; {', '.join(s['tasks']) or 'no task IDs'}")
    print(f"\nActivity (context only): {len(p['commits'])} commits in {len(sessions)} sessions; last {p['days']}d: "
          f"{len(recent)} commits, {sum(c['review_fix'] for c in recent)} review fixes, "
          f"{sum(c['docs_only'] for c in recent)} docs-only")


# --- Health ------------------------------------------------------------------------------------------------


def read(root: Path, rel: str) -> str:
    p = root / rel
    return p.read_text(encoding="utf-8") if p.is_file() else ""


def skipped_bugs(root: Path = ROOT) -> list[str]:
    """Unblocked device bugs (top priority) that HANDOFF.md's next-task line does not mention."""
    next_tasks = "\n".join(line for line in read(root, "HANDOFF.md").splitlines() if "next queued task" in line.lower())
    out, in_bugs = [], False
    for line in read(root, "docs/TASKS.md").splitlines():
        if line.startswith("## "):
            in_bugs = line.startswith("## Device Bugs")
        elif in_bugs and line.startswith("|"):
            cells = [c.strip(" `") for c in line.strip().strip("|").split("|")]
            if cells[-1].startswith("todo") and not re.search(rf"\b{re.escape(cells[1])}\b", next_tasks):
                out.append(cells[1])
    return out


def documented_builds(root: Path = ROOT) -> dict:
    text = read(root, "docs/MANUAL_TEST.md")

    def build(label: str) -> int | str | None:
        m = re.search(rf"^\|\s*{label}\s*\|\s*([^|]+?)\s*\|", text, re.M)
        if not m:
            return None
        cell = m.group(1).strip()
        num = re.match(r"\d+\.\d+\.(\d+)", cell)
        if num:
            return int(num.group(1))
        return cell or None

    return {"documented": build("Latest APK"), "tested": build("Last owner test")}


def lock_is_held(path: Path) -> bool:
    """Whether another process holds the Gradle lock; reads /proc/locks so it never takes the lock itself."""
    try:
        inode = path.stat().st_ino
        held = [line.split() for line in Path("/proc/locks").read_text().splitlines() if "->" not in line]
        return any(fields[5].endswith(f":{inode}") for fields in held)  # "->" lines are only waiting
    except (OSError, IndexError):
        return False


def usable_test_count(live: int, readme: int | None, lock_held: bool) -> int | None:
    """The local passing-test count, or None while a run is active or its results look partial."""
    if lock_held or (readme and live < 0.9 * readme):
        return None
    return live


def check_guards(root: Path) -> dict:
    """Run the static guards on a temporary clone of HEAD, so uncommitted work cannot fail them."""
    env = {**os.environ}
    env.setdefault("FE8_ASSETS", str(root / ".assets"))
    guards = {
        "python_tests": ["-m", "unittest", "discover", "-s", "tools/tests"],
        "progress_check": ["tools/progress.py", "--check"],
        "unverified_check": ["tools/unverified.py", "--check"],
        "standins_check": ["tools/standins.py", "--check"],
    }
    if Path(env["FE8_ASSETS"]).is_dir():
        guards["no_game_text"] = ["tools/check_no_game_text_in_source.py"]
    with tempfile.TemporaryDirectory(prefix="fe8-audit-") as tmp:
        clone = Path(tmp) / "head"
        made = run_cmd(["git", "clone", "-q", "--shared", "--no-tags", str(root), str(clone)])
        if made.returncode:
            return {"clone": {"ok": False, "summary": made.stderr.strip().splitlines()[-3:]}}

        def one(item: tuple[str, list[str]]) -> tuple[str, dict]:
            p = run_cmd([sys.executable, *item[1]], cwd=clone, env=env)
            lines = (p.stdout + "\n" + p.stderr).strip().splitlines()
            return item[0], {"ok": p.returncode == 0, "summary": lines[-6:]}

        with ThreadPoolExecutor(max_workers=3) as pool:
            return dict(pool.map(one, guards.items()))


def check_ci(root: Path) -> dict:
    def gh(*args: str) -> subprocess.CompletedProcess:
        return run_cmd(["gh", *args], cwd=root)

    try:
        p = gh("run", "list", "--repo", GH_REPO, "--branch", "master", "--limit", "10",
               "--json", "databaseId,status,conclusion,displayTitle,headSha")
    except OSError as e:
        return {"error": str(e)}
    if p.returncode or not p.stdout.strip():
        return {"error": p.stderr.strip() or "gh unavailable"}
    runs = json.loads(p.stdout)
    info: dict = {"runs": runs, "published_build": None, "failure": None}
    m = re.search(r"run (\d+)", gh("release", "view", "latest", "--repo", GH_REPO, "--json", "name").stdout)
    info["published_build"] = int(m.group(1)) if m else None
    failed = next((r for r in runs if r.get("conclusion") == "failure"), None)
    if failed:
        rid = str(failed["databaseId"])
        view = gh("run", "view", rid, "--repo", GH_REPO, "--json", "jobs")
        jobs = [j for j in json.loads(view.stdout or "{}").get("jobs", []) if j.get("conclusion") == "failure"]
        log = gh("run", "view", rid, "--repo", GH_REPO, "--log-failed").stdout
        if not log.strip():  # gh sometimes returns an empty failed log; the job endpoint still has it
            log = "\n".join(gh("api", f"repos/{GH_REPO}/actions/jobs/{j['databaseId']}/logs").stdout for j in jobs)
        lines = [re.sub(r"^.*?\d{4}-\d\d-\d\dT[\d:.]+Z\s?", "", line) for line in log.splitlines()]
        key = [line.strip() for line in lines if re.search(r"\bFAILED\b|AssertionFailed|##\[error\]|^e: ", line)]
        info["failure"] = {
            "run": rid,
            "steps": [s["name"] for j in jobs for s in j.get("steps", []) if s.get("conclusion") == "failure"],
            "log": key[:10] or lines[-15:],
        }
    return info


def collect_health(root: Path, with_ci: bool) -> dict:
    def lines(*args: str) -> list[str]:
        return [line for line in run_cmd(["git", *args], cwd=root).stdout.splitlines() if line.strip()]

    with ThreadPoolExecutor(max_workers=2) as pool:
        guards = pool.submit(check_guards, root)
        ci = pool.submit(check_ci, root) if with_ci else None
        m = README_TESTS_RX.search(read(root, "README.md"))
        readme_tests = int(m.group(1)) if m else None
        worktrees = root / ".claude" / "worktrees"
        return {
            "guards": guards.result(),
            "ci": ci.result() if ci else None,
            "readme_tests": readme_tests,
            "local_tests": usable_test_count(
                len(progress.passed_tests(root)), readme_tests, lock_is_held(root / ".gradle" / "agent-checks.lock")
            ),
            "dirty": lines("status", "--porcelain"),
            "unpushed": lines("log", "--oneline", "origin/master..HEAD"),
            "wip_branches": lines("branch", "--list", "wip/*", "--format=%(refname:short)"),
            "worktrees": sorted(w.name for w in worktrees.iterdir()) if worktrees.is_dir() else [],
            "skipped_bugs": skipped_bugs(root),
            "builds": documented_builds(root),
            "milestones": progress.extract_milestone_table(root),
        }


def print_health(h: dict) -> None:
    print("\n=== Features (docs/TASKS.md; confirm against docs/MANUAL_TEST.md) ===")
    for row in h["milestones"]:
        print(row)

    print("\n=== Player-facing checks ===")
    ci, builds = h["ci"], h["builds"]
    published = ci.get("published_build") if ci else None
    print(f"  Builds: published={published}, listed as latest={builds['documented']}, owner-tested={builds['tested']}")
    if published and isinstance(builds["documented"], int) and published > builds["documented"]:
        print("  [WARN] docs/MANUAL_TEST.md does not list the latest published build")
    if published and isinstance(builds["tested"], int) and published > builds["tested"]:
        print(f"  [INFO] owner testing is {published - builds['tested']} build(s) behind")
    if h["skipped_bugs"]:
        print(f"  [WARN] open priority bugs missing from HANDOFF.md's next tasks: {', '.join(h['skipped_bugs'])}")

    print("\n=== Quality gates (requirements, not progress) ===")
    for name, res in h["guards"].items():
        print(f"  [{'OK' if res['ok'] else 'FAIL'}] {name} (clean HEAD)")
        if not res["ok"]:
            for line in res["summary"]:
                print(f"      {line[:300]}")
    local = "unavailable (a test run is active or its results are partial)" if h["local_tests"] is None \
        else h["local_tests"]
    print(f"  Passing tests: README={h['readme_tests']}, local={local}")
    if ci is None:
        print("  CI: skipped")
    elif "error" in ci:
        print(f"  [WARN] CI check error: {ci['error']}")
    else:
        for r in ci["runs"]:
            print(f"  CI {r['databaseId']} [{r['conclusion'] or r['status']}] {r['headSha'][:8]} {r['displayTitle'][:70]}")
        if ci["failure"]:
            f = ci["failure"]
            print(f"  Latest failure: run {f['run']}, step(s): {', '.join(f['steps']) or 'unknown'}")
            for line in f["log"]:
                print(f"      {line[:300]}")

    print("\n=== Workspace ===")
    print(f"  unpushed={len(h['unpushed'])}, wip branches={h['wip_branches']}, worktrees={h['worktrees']}")
    for line in h["unpushed"][:10]:
        print(f"  unpushed: {line}")
    for line in h["dirty"]:
        print(f"  uncommitted: {line}")


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawTextHelpFormatter)
    ap.add_argument("--days", type=int, default=7, help="Recent window in days (default: 7)")
    ap.add_argument("--gap-hours", type=float, default=2.0, help="Session split gap in hours (default: 2.0)")
    ap.add_argument("--tz-offset", type=int, default=2, help="Local timezone UTC offset (default: +2)")
    ap.add_argument("--write-sessions", type=Path, default=None, help="Write the per-session table to PATH")
    ap.add_argument("--no-ci", action="store_true", help="Skip GitHub checks")
    ap.add_argument("--json", action="store_true", help="Output JSON")
    args = ap.parse_args(argv)

    result = collect_progress(ROOT, args.days, args.gap_hours)
    health = collect_health(ROOT, with_ci=not args.no_ci)
    if args.write_sessions:
        write_sessions_md(args.write_sessions, result["sessions"], args.tz_offset)
    if args.json:
        sessions = [{k: v for k, v in s.items() if k != "commit_list"} for s in result["sessions"]]
        print(json.dumps({"live": result["live"], "wiring": result["wiring"], "sessions": sessions, "health": health},
                         indent=2))
        return 0
    print_progress(result, args.tz_offset)
    print_health(health)
    if args.write_sessions:
        print(f"\nWrote session table to {args.write_sessions}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
