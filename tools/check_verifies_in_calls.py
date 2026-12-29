#!/usr/bin/env python3
"""Audit `@VerifiesPort` symbols in `tracecall`-backed differential tests against `calls.txt`.

Prevents over-claiming decomp functions that never actually ran in the cited mGBA capture window.
For each Kotlin test file inspected:
  1. Collects all `ram_trace_<name>` runs referenced in the file that have a `calls.txt` file
     under `<FE8_ASSETS>/reference/out/<run>/calls.txt`.
  2. Parses every observed symbol from those `calls.txt` files (`call_<Symbol>_<n>_entry`).
  3. Checks every `@VerifiesPort("<Symbol>")` function (in `reference/decomp_functions.tsv`):
     - Direct hit in `calls.txt` -> PASS.
     - Explicit inline justification `// calls-audit: <Symbol> — <reason>` -> PASS.
     - When the C decomp (`$FE8U_DECOMP` or `/home/dookim/FE8/fireemblem8u`) is available,
       checks static reachability (up to depth 4) through C function bodies (and referenced
       `ProcCmd` scripts in the same file) starting from the observed `calls.txt` functions:
         * Reachable from an observed caller -> PASS (printed as indirect callee for branch review).
         * Unreachable from every observed `calls.txt` function -> FAIL (exit 1).

Test files that do not reference any `calls.txt`-bearing run are skipped so legacy RAM/PCM/frame
differential tests are unaffected.

Usage:
    python3 tools/check_verifies_in_calls.py testing/src/test/kotlin/fe8/testing/FooTest.kt
    python3 tools/check_verifies_in_calls.py --diff origin/master..master
"""
from __future__ import annotations

import argparse
import os
import re
import subprocess
import sys
from collections import deque
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import progress  # noqa: E402

ROOT = progress.ROOT
DEFAULT_DECOMP = Path("/home/dookim/FE8/fireemblem8u")
RUN_RX = re.compile(r"\bram_trace_[a-zA-Z0-9_]+\b")
CALL_ENTRY_RX = re.compile(r"^call_(.+)_\d+_entry\b")
ALLOW_RX = re.compile(r"//\s*calls-audit:\s*([A-Za-z_][A-Za-z0-9_]*)\b")
IDENT_RX = re.compile(r"\b[A-Za-z_][A-Za-z0-9_]*\b")
COMMENT_RX = re.compile(r"//[^\n]*|/\*.*?\*/", re.S)


def observed_calls(calls_file: Path) -> set[str]:
    syms: set[str] = set()
    for line in calls_file.read_text(encoding="utf-8", errors="replace").splitlines():
        m = CALL_ENTRY_RX.match(line)
        if m:
            syms.add(m.group(1))
    return syms


def diff_test_files(rev_range: str, root: Path) -> list[Path]:
    proc = subprocess.run(
        ["git", "diff", "--name-only", "--diff-filter=ACMR", rev_range],
        cwd=root,
        capture_output=True,
        text=True,
        check=True,
    )
    out = []
    for rel in proc.stdout.splitlines():
        if rel.endswith(".kt") and "/src/test/" in rel:
            p = root / rel
            if p.is_file():
                out.append(p)
    return sorted(out)


class DecompCallGraph:
    """Lazy C decomp function-body / ProcCmd identifier extractor."""

    def __init__(self, decomp_dirs: list[Path], ref: dict[str, dict]) -> None:
        self.decomp_dirs = decomp_dirs
        self.ref = ref
        self._file_lines: dict[str, list[str]] = {}
        self._file_text: dict[str, str] = {}
        self._body_idents: dict[str, set[str]] = {}

    def _lines(self, rel: str) -> list[str]:
        if rel not in self._file_lines:
            text = ""
            for d in self.decomp_dirs:
                p = d / rel
                if p.is_file():
                    text = p.read_text(encoding="utf-8", errors="replace")
                    break
            self._file_text[rel] = text
            self._file_lines[rel] = text.splitlines()
        return self._file_lines[rel]

    def _extract_brace_block(self, lines: list[str], start_idx: int) -> str:
        depth = 0
        opened = False
        buf: list[str] = []
        for line in lines[start_idx:]:
            buf.append(line)
            cleaned = COMMENT_RX.sub("", line)
            for ch in cleaned:
                if ch == "{":
                    depth += 1
                    opened = True
                elif ch == "}":
                    depth -= 1
                    if opened and depth <= 0:
                        return "\n".join(buf)
        return "\n".join(buf)

    def callees(self, sym: str) -> set[str]:
        if sym in self._body_idents:
            return self._body_idents[sym]
        row = self.ref.get(sym)
        if not row or row.get("kind") != "c":
            self._body_idents[sym] = set()
            return set()
        rel = row["file"]
        lines = self._lines(rel)
        hint = max(0, int(row["line"]) - 1)
        start_idx = hint
        sym_pat = re.compile(rf"\b{re.escape(sym)}\s*\(")
        for off in (0, -1, 1, -2, 2, -3, 3):
            cand = hint + off
            if 0 <= cand < len(lines) and sym_pat.search(lines[cand]):
                start_idx = cand
                break
        body = COMMENT_RX.sub(" ", self._extract_brace_block(lines, start_idx))
        idents = set(IDENT_RX.findall(body))
        # Also expand any ProcCmd tables referenced by name in this function (same file),
        # or any ProcCmd table in the same file that contains this function as a callback.
        proc_names = [i for i in idents if "ProcScr" in i]
        proc_decl_rx = re.compile(r"\bstruct\s+ProcCmd\s+(\w+)\s*\[")
        for idx, line in enumerate(lines):
            m = proc_decl_rx.search(line)
            if not m:
                continue
            pname = m.group(1)
            if pname in proc_names:
                tbl = COMMENT_RX.sub(" ", self._extract_brace_block(lines, idx))
                idents.update(IDENT_RX.findall(tbl))
                continue
            tbl = COMMENT_RX.sub(" ", self._extract_brace_block(lines, idx))
            tbl_idents = set(IDENT_RX.findall(tbl))
            if sym in tbl_idents:
                idents.update(tbl_idents)
        found = {i for i in idents if i != sym and i in self.ref}
        self._body_idents[sym] = found
        return found

    def reachable_from(self, roots: set[str], max_depth: int = 4) -> dict[str, str]:
        """Return map of reachable symbol -> root observed caller (for symbols not in roots)."""
        via: dict[str, str] = {}
        q: deque[tuple[str, str, int]] = deque((r, r, 0) for r in sorted(roots) if r in self.ref)
        visited: set[str] = set(roots)
        while q:
            cur, root_caller, depth = q.popleft()
            if depth >= max_depth:
                continue
            for nxt in self.callees(cur):
                if nxt in visited:
                    continue
                visited.add(nxt)
                via[nxt] = root_caller
                q.append((nxt, root_caller, depth + 1))
        return via


def audit_file(
    path: Path,
    assets_dir: Path,
    ref: dict[str, dict],
    root: Path,
    graph: DecompCallGraph | None,
) -> tuple[list[str], list[str], list[str]]:
    """Return (runs_checked, indirect_notes, missing_findings) for one test file."""
    text = path.read_text(encoding="utf-8")
    verifies_matches = list(progress.VERIFIES_RX.finditer(text))
    if not verifies_matches:
        return [], [], []

    runs_with_calls: list[str] = []
    seen_runs: set[str] = set()
    observed: set[str] = set()
    for run in RUN_RX.findall(text):
        if run in seen_runs:
            continue
        seen_runs.add(run)
        calls_file = assets_dir / "reference" / "out" / run / "calls.txt"
        if calls_file.is_file():
            runs_with_calls.append(run)
            observed.update(observed_calls(calls_file))

    if not runs_with_calls:
        return [], [], []

    allowed = set(ALLOW_RX.findall(text))
    reachable = graph.reachable_from(observed) if graph is not None else {}
    rel = path.relative_to(root).as_posix() if path.is_relative_to(root) else str(path)
    indirect: list[str] = []
    missing: list[str] = []
    for m in verifies_matches:
        lineno = text.count("\n", 0, m.start()) + 1
        for sym in re.findall(r'"([^"]+)"', m.group(1)):
            if sym not in ref:
                continue  # non-function / unknown symbol handled by progress.py
            if sym in observed or sym in allowed:
                continue
            if sym in reachable:
                indirect.append(
                    f"{rel}:{lineno}: {sym} (indirect callee of observed `{reachable[sym]}`)"
                )
            else:
                missing.append(
                    f"{rel}:{lineno}: @VerifiesPort(\"{sym}\") not observed in calls.txt of "
                    f"[{', '.join(runs_with_calls)}] and unreachable from observed callers "
                    f"(add `// calls-audit: {sym} — <reason>` only if proven called in this capture)"
                )
    return runs_with_calls, indirect, missing


def resolve_decomp_dirs(explicit: Path | None, assets_dir: Path) -> list[Path]:
    candidates = [
        explicit,
        Path(os.environ["FE8U_DECOMP"]) if os.environ.get("FE8U_DECOMP") else None,
        DEFAULT_DECOMP,
        assets_dir / "decomp",
    ]
    out: list[Path] = []
    seen: set[Path] = set()
    for c in candidates:
        if c is not None and (c / "src").is_dir():
            rc = c.resolve()
            if rc not in seen:
                seen.add(rc)
                out.append(c)
    return out


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawTextHelpFormatter)
    ap.add_argument("files", nargs="*", type=Path, help="Kotlin test files to audit")
    ap.add_argument("--diff", metavar="RANGE", help="Audit test files changed in git diff RANGE")
    ap.add_argument("--assets", type=Path, default=None, help="FE8_ASSETS directory (default: $FE8_ASSETS or .assets)")
    ap.add_argument("--decomp", type=Path, default=None, help="FE8U C decomp root (default: $FE8U_DECOMP or /home/dookim/FE8/fireemblem8u)")
    ap.add_argument("--root", type=Path, default=ROOT, help=argparse.SUPPRESS)
    args = ap.parse_args(argv)

    root: Path = args.root
    assets_dir = args.assets or Path(os.environ.get("FE8_ASSETS") or (root / ".assets"))
    ref = progress.load_reference(root)
    decomp_dirs = resolve_decomp_dirs(args.decomp, assets_dir)
    graph = DecompCallGraph(decomp_dirs, ref) if decomp_dirs else None

    targets: list[Path] = []
    if args.diff:
        targets.extend(diff_test_files(args.diff, root))
    for f in args.files:
        p = f if f.is_absolute() else (root / f)
        if p.is_file():
            targets.append(p)
        else:
            print(f"ERROR: file not found: {f}", file=sys.stderr)
            return 2

    seen: set[Path] = set()
    unique_targets: list[Path] = []
    for p in targets:
        rp = p.resolve()
        if rp not in seen:
            seen.add(rp)
            unique_targets.append(p)

    if not unique_targets:
        print("check_verifies_in_calls: 0 test files to check")
        return 0

    checked_files = 0
    all_indirect: list[str] = []
    all_missing: list[str] = []
    for p in unique_targets:
        runs, indirect, missing = audit_file(p, assets_dir, ref, root, graph)
        if runs:
            checked_files += 1
        all_indirect.extend(indirect)
        all_missing.extend(missing)

    if all_indirect:
        print(f"Indirect callees (verify calling branch executed in capture, {len(all_indirect)}):")
        for note in all_indirect:
            print(f"  {note}")

    if all_missing:
        print(
            f"ERROR: {len(all_missing)} @VerifiesPort symbol(s) missing from calls.txt and unreachable:",
            file=sys.stderr,
        )
        for item in all_missing:
            print(f"  {item}", file=sys.stderr)
        return 1

    print(f"check_verifies_in_calls: OK ({checked_files} calls.txt-backed test file(s) audited, 0 missing)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
