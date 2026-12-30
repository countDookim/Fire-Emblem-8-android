#!/usr/bin/env python3
"""Compute System / Feature & Architecture Migration progress, regenerate README.md and docs/port_map.json.

Per ADR 0017, README.md displays:
  1. Live Architecture Migration metrics scanned from `game/src/{main,commonMain,jvmMain}/kotlin`:
     - Modern Kotlin files (`fe8.data.*`, `fe8.domain.*`, `fe8.ui.*`) vs legacy `fe8.game.*` files
     - Remaining hardcoded ROM address literals (`0x08xxxxxx`/`0x09xxxxxx`) in legacy game code
     - Remaining legacy `*Hooks` interfaces in game code
     - Passing JVM tests from JUnit XML
  2. The System / Feature & Migration progress table parsed from `docs/TASKS.md` ("## Milestone Summary").

Legacy `Ported from` / `@VerifiesPort` data continues to be written to `docs/port_map.json` and
validated by `--check` while legacy files are being migrated out.

    python3 tools/progress.py            # print summary (uses existing build/test-results)
    python3 tools/progress.py --write    # also rewrite README.md block + docs/port_map.json
    python3 tools/progress.py --check    # fail on malformed legacy KDoc citations
"""
from __future__ import annotations

import argparse
import csv
import json
import re
import sys
import xml.etree.ElementTree as ET
from collections import defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
PORTED_RX = re.compile(r"(?<![Pp]artially )Ported from `?((?:src|asm)/[\w./-]+)`?:\s*`?([\w, ]+)`?")
MALFORMED_KDOC_RX = re.compile(
    r"(?:Ported|Partially ported|Transcribed) from `?(?!(?:src|asm)/)([\w./-]+\.[csS])`?:\s*`?([\w, ]+)`?"
)
VERIFIES_RX = re.compile(r"@VerifiesPort\(([^)]*)\)")
FUN_RX = re.compile(r"\bfun\s+(`[^`]+`|\w+)\s*\(")
CLASS_RX = re.compile(r"^(?:@\w+(?:\([^)]*\))?\s+)*(?:\w+\s+)*(?:class|object)\s+(\w+)", re.M)
PKG_RX = re.compile(r"^package\s+([\w.]+)", re.M)
MODERN_PKG_RX = re.compile(r"^fe8\.(data|domain|ui)(\.|$)")
LEGACY_GAME_PKG_RX = re.compile(r"^fe8\.game(\.|$)")
LOADER_EXEMPT_RX = re.compile(r"^fe8\.data\.loader(\.|$)")
ROM_ADDR_RX = re.compile(r"\b0x0[89][0-9A-Fa-f]{6}\b")
HOOKS_IFACE_RX = re.compile(r"\binterface\s+\w*Hooks\b")
START, END = "<!-- progress:start -->", "<!-- progress:end -->"
BAR_WIDTH = 20

OUT_OF_SCOPE_FILES = frozenset({
    "src/uidebug.c",
    "src/bmdebug.c",
    "src/bmcommanddbg.c",
    "src/mapanim_debug.c",
})
OUT_OF_SCOPE_SYSTEMS = frozenset({"link"})
KEEP_IN_SCOPE: frozenset[str] = frozenset({
    "AreAnyEnemyUnitDead",
    "Get8",
    "CheckInLinkArena",
    "SioStrCpy",
    "sub_8042EA8",
    "CallEraseSaveEvent",
    "StartLinkArenaMainMenu",
    "LoadLinkArenaFogPlaceholder",
})

SOURCE_SETS = {"main": ("main", "commonMain", "jvmMain"), "test": ("test", "jvmTest")}


def is_out_of_scope(name: str, row: dict) -> bool:
    if name in KEEP_IN_SCOPE:
        return False
    f = row["file"]
    return f in OUT_OF_SCOPE_FILES or f.startswith("src/sio_") or row["system"] in OUT_OF_SCOPE_SYSTEMS


def load_reference(root: Path = ROOT) -> dict[str, dict]:
    ref_path = root / "reference" / "decomp_functions.tsv"
    if not ref_path.is_file():
        return {}
    with open(ref_path) as f:
        return {r["name"]: r for r in csv.DictReader(f, delimiter="\t")}


JVM_TEST_RESULT_DIRS = frozenset({"jvmTest", "test", "serialTest"})


def kotlin_files(kind: str, root: Path = ROOT) -> list[Path]:
    return sorted(
        (
            p
            for k in SOURCE_SETS.get(kind, (kind,))
            for p in root.glob(f"**/src/{k}/kotlin/**/*.kt")
            if "/build/" not in p.relative_to(root).as_posix()
            and not p.relative_to(root).as_posix().startswith(".claude/")
        ),
        key=lambda p: p.relative_to(root).as_posix(),
    )


def strip_comment(line: str) -> str:
    stripped = line.lstrip()
    if stripped.startswith("*") or stripped.startswith("/*") or stripped.startswith("//"):
        return ""
    return line.split("//", 1)[0]


def scan_migration_metrics(root: Path = ROOT) -> dict[str, int]:
    """Count modern vs legacy `:game` Kotlin files, remaining ROM address literals, and `*Hooks`."""
    modern_files = 0
    legacy_files = 0
    rom_addr_reads = 0
    hooks_interfaces = 0
    for p in kotlin_files("main", root):
        text = p.read_text(encoding="utf-8")
        m = PKG_RX.search(text)
        if not m:
            continue
        pkg = m.group(1)
        is_modern = bool(MODERN_PKG_RX.match(pkg))
        is_legacy = bool(LEGACY_GAME_PKG_RX.match(pkg))
        if not is_modern and not is_legacy:
            continue
        if is_modern:
            modern_files += 1
        else:
            legacy_files += 1
        if LOADER_EXEMPT_RX.match(pkg):
            continue
        for line in text.splitlines():
            code = strip_comment(line)
            if not code:
                continue
            rom_addr_reads += len(ROM_ADDR_RX.findall(code))
            hooks_interfaces += len(HOOKS_IFACE_RX.findall(code))
    return {
        "modern_files": modern_files,
        "legacy_files": legacy_files,
        "rom_addr_reads": rom_addr_reads,
        "hooks_interfaces": hooks_interfaces,
    }


def extract_milestone_table(root: Path = ROOT) -> list[str]:
    """Extract the `## Milestone Summary` markdown table from `docs/TASKS.md`."""
    tasks_path = root / "docs" / "TASKS.md"
    if not tasks_path.is_file():
        return []
    lines = tasks_path.read_text(encoding="utf-8").splitlines()
    in_section = False
    table: list[str] = []
    for line in lines:
        if line.strip() == "## Milestone Summary":
            in_section = True
            continue
        if not in_section:
            continue
        if line.startswith("|"):
            # Rewrite in-page anchor links `[MOD](#mod)` to `docs/TASKS.md#mod` for README.md.
            table.append(re.sub(r"\]\(#([\w-]+)\)", r"](docs/TASKS.md#\1)", line))
        elif table:
            break
    return table


def find_ported(ref: dict[str, dict], root: Path = ROOT) -> tuple[dict[str, str], list[str]]:
    ported, unknown = {}, []
    for p in kotlin_files("main", root):
        for m in PORTED_RX.finditer(p.read_text()):
            for name in (n.strip() for n in m.group(2).split(",")):
                if not name:
                    continue
                if name in ref:
                    ported.setdefault(name, p.relative_to(root).as_posix())
                else:
                    unknown.append(f"{p.relative_to(root)}: {name}")
    return ported, unknown


def find_malformed_kdocs(root: Path = ROOT) -> list[str]:
    out = []
    for p in sorted(kotlin_files("main", root)):
        rel = p.relative_to(root).as_posix()
        for lineno, line in enumerate(p.read_text().splitlines(), 1):
            for m in MALFORMED_KDOC_RX.finditer(line):
                out.append(f"{rel}:{lineno}: {m.group(1)}: {m.group(2).strip()}")
    return out


def unknown_verifies_names(tests: dict[tuple[str, str], list[str]], ref: dict[str, dict]) -> list[str]:
    return sorted(f"{cls}#{method}: {n}" for (cls, method), names in tests.items() for n in names if n not in ref)


def find_verifying_tests(root: Path = ROOT) -> dict[tuple[str, str], list[str]]:
    out = {}
    for p in kotlin_files("test", root):
        text = p.read_text()
        pkg = (PKG_RX.search(text) or [None, ""])[1]
        for m in VERIFIES_RX.finditer(text):
            names = re.findall(r'"([^"]+)"', m.group(1))
            fm = FUN_RX.search(text, m.end())
            if not fm:
                continue
            cls = None
            for cm in CLASS_RX.finditer(text, 0, m.start()):
                cls = cm.group(1)
            method = fm.group(1).strip("`")
            out[(f"{pkg}.{cls}" if pkg else cls, method)] = names
    return out


def passed_tests(root: Path = ROOT) -> set[tuple[str, str]]:
    ok = set()
    for x in sorted(root.glob("**/build/test-results/**/*.xml")):
        if x.relative_to(root).as_posix().startswith(".claude/"):
            continue
        if x.parent.name not in JVM_TEST_RESULT_DIRS:
            continue
        try:
            tree = ET.parse(x)
        except ET.ParseError:
            continue
        for tc in tree.iter("testcase"):
            if any(child.tag in ("failure", "error", "skipped") for child in tc):
                continue
            ok.add((tc.get("classname", ""), re.sub(r"\([^()]*\)(\[\w+\])?$", "", tc.get("name", ""))))
    return ok


def bar(done: int, total: int) -> str:
    frac = done / total if total else 0.0
    filled = int(frac * BAR_WIDTH)
    return "█" * filled + "░" * (BAR_WIDTH - filled)


def pct_text(done: int, total: int) -> str:
    """Floored percentage (never rounded up): one decimal, two below 1%."""
    if not total or not done:
        return "0"
    if 100 * done < total:
        return f"{10000 * done // total / 100:.2f}"
    tenths = 1000 * done // total
    return f"{tenths // 10}" if tenths % 10 == 0 else f"{tenths / 10:.1f}"


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--write", action="store_true", help="rewrite README.md and docs/port_map.json")
    ap.add_argument("--check", action="store_true", help="fail if malformed KDoc citations are found")
    ap.add_argument("--root", type=Path, default=ROOT, help=argparse.SUPPRESS)
    args = ap.parse_args(argv)
    root: Path = args.root

    ref = load_reference(root)
    ported, unknown = find_ported(ref, root)
    malformed = find_malformed_kdocs(root)
    tests = find_verifying_tests(root)
    passed = passed_tests(root)
    verified_by: dict[str, list[str]] = defaultdict(list)
    for (cls, method), names in tests.items():
        if (cls, method) in passed:
            for n in names:
                verified_by[n].append(f"{cls}#{method}")

    out_of_scope = {n for n, r in ref.items() if is_out_of_scope(n, r)}
    all_done = sorted(n for n in ported if verified_by.get(n))
    done = [n for n in all_done if n not in out_of_scope]
    pending = sorted(n for n in ported if not verified_by.get(n))
    total = len(ref)
    in_scope_total = total - len(out_of_scope)

    mig = scan_migration_metrics(root)
    total_game_files = mig["modern_files"] + mig["legacy_files"]
    mig_pct = pct_text(mig["modern_files"], total_game_files)
    summary_line = (
        f"**Architecture Migration (ADR 0017):** `{bar(mig['modern_files'], total_game_files)} {mig_pct}% "
        f"({mig['modern_files']} modern / {total_game_files} game files)` · "
        f"**Legacy ROM reads:** `{mig['rom_addr_reads']}` · "
        f"**Legacy `*Hooks`:** `{mig['hooks_interfaces']}` · "
        f"**Passing tests:** `{len(passed)}`"
    )

    milestone_table = extract_milestone_table(root)
    lines = [
        START,
        summary_line,
        "",
        "<sub>System & migration status synced from [`docs/TASKS.md`](docs/TASKS.md), live Kotlin package metrics "
        "(`fe8.{data,domain,ui}.*` vs legacy `fe8.game.*`), and passing JVM test results. "
        "Generated by `tools/progress.py`; never edited by hand.</sub>",
        "",
    ]
    if milestone_table:
        lines.extend(milestone_table)
    else:
        lines.append("_No milestone table found in `docs/TASKS.md`._")
    lines.append(END)
    block = "\n".join(lines)

    print(summary_line)
    print(f"modern-files: {mig['modern_files']}, legacy-files: {mig['legacy_files']}, "
          f"rom-addr-reads: {mig['rom_addr_reads']}, hooks-interfaces: {mig['hooks_interfaces']}")
    print(f"legacy-verified-functions: {len(done)} / {in_scope_total} (pending: {len(pending)})")
    bad = unknown_verifies_names(tests, ref)
    print(f"unknown-verifies-names: {len(bad)}")
    for b in bad:
        print(f"  {b}")
    print(f"malformed-kdocs: {len(malformed)}")
    for m in malformed:
        print(f"  {m}")
    if unknown:
        print("WARNING: 'Ported from' names not in reference list:\n  " + "\n  ".join(unknown), file=sys.stderr)
    if malformed:
        print("ERROR: KDoc citations missing `src/` or `asm/` prefix:\n  " + "\n  ".join(malformed), file=sys.stderr)

    if args.write:
        readme = root / "README.md"
        text = readme.read_text(encoding="utf-8")
        if START in text and END in text:
            text = text[: text.index(START)] + block + text[text.index(END) + len(END):]
        else:
            text = block + "\n\n" + text
        readme.write_text(text, encoding="utf-8")
        decomp_ver_path = root / "reference" / "DECOMP_VERSION"
        decomp_ver = decomp_ver_path.read_text().split() if decomp_ver_path.is_file() else []
        port_map = {
            "generated_by": "tools/progress.py",
            "decomp": decomp_ver,
            "migration": {
                **mig,
                "total_game_files": total_game_files,
                "passing_tests": len(passed),
            },
            "summary": {
                "total": total,
                "in_scope_total": in_scope_total,
                "out_of_scope": len(out_of_scope),
                "verified": len(done),
                "implemented_unverified": len(pending),
            },
            "functions": {
                n: {
                    "decomp_file": ref[n]["file"],
                    "system": ref[n]["system"],
                    "in_scope": n not in out_of_scope,
                    "kotlin_file": ported[n],
                    "status": "verified" if n in all_done else "implemented",
                    "tests": sorted(verified_by.get(n, [])),
                }
                for n in sorted(ported)
            },
        }
        (root / "docs").mkdir(exist_ok=True)
        (root / "docs" / "port_map.json").write_text(json.dumps(port_map, indent=2) + "\n", encoding="utf-8")
    return 1 if args.check and malformed else 0


if __name__ == "__main__":
    raise SystemExit(main())
