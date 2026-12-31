"""Self-test for the repo-progress-review audit script on a tiny fixture repo.

Verifies that progress is reported as ADR 0017 outcomes (modern code the booted game references, legacy
code left), never as C-function counts or letter grades.
"""
from __future__ import annotations

import contextlib
import fcntl
import importlib.util
import io
import os
import re
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / ".agents" / "skills" / "repo-progress-review" / "scripts" / "audit_progress.py"
spec = importlib.util.spec_from_file_location("audit_progress", SCRIPT)
audit = importlib.util.module_from_spec(spec)
spec.loader.exec_module(audit)

GAME = "game/src/commonMain/kotlin/fe8/"
BOOT = GAME + "game/Fe8Boot.kt"
HOUR = 3600
T0 = 1_760_000_000


class AuditFixtureTest(unittest.TestCase):
    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.git("init", "-q", "-b", "master")
        self.put(BOOT, "package fe8.game\n/** Uses CombatRules one day. */\nclass Fe8Boot(val old: OldCombat)\n")
        self.put(
            GAME + "game/OldCombat.kt",
            "package fe8.game\nclass OldCombat { val rom = 0x08001234 }\ninterface OldHooks\n",
        )
        self.legacy = self.commit("Port old combat", T0)
        self.put(audit.ADR_PATH, "# ADR 0017\n")
        self.put(
            GAME + "domain/combat/CombatRules.kt",
            "package fe8.domain.combat\nimport fe8.data.ItemDef\nclass CombatRules(val item: ItemDef, val f: Formula)\n",
        )
        self.put(GAME + "domain/combat/Formula.kt", "package fe8.domain.combat\nclass Formula\n")
        self.put(GAME + "data/ItemDef.kt", "package fe8.data\nclass ItemDef\n")
        self.put(GAME + "ui/Screen.kt", "package fe8.ui\nclass Screen\n")
        self.built = self.commit("feat(MOD-1): modern rules", T0 + 10 * HOUR)

    def git(self, *args: str, ts: int = T0) -> str:
        env = {
            **os.environ,
            "GIT_AUTHOR_DATE": f"{ts} +0000", "GIT_COMMITTER_DATE": f"{ts} +0000",
            "GIT_AUTHOR_NAME": "t", "GIT_AUTHOR_EMAIL": "t@example.invalid",
            "GIT_COMMITTER_NAME": "t", "GIT_COMMITTER_EMAIL": "t@example.invalid",
            "GIT_CONFIG_GLOBAL": os.devnull, "GIT_CONFIG_NOSYSTEM": "1",
        }
        return subprocess.run(
            ["git", *args], cwd=self.root, env=env, check=True, capture_output=True, text=True
        ).stdout.strip()

    def put(self, rel: str, text: str) -> None:
        p = self.root / rel
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(text, encoding="utf-8")

    def commit(self, subject: str, ts: int) -> str:
        self.git("add", "-A")
        self.git("commit", "-q", "-m", subject, ts=ts)
        return self.git("rev-parse", "HEAD")

    def wire(self) -> str:
        self.put(
            BOOT,
            "package fe8.game\nimport fe8.domain.combat.CombatRules\n"
            "class Fe8Boot(val old: OldCombat, val rules: CombatRules)\n",
        )
        return self.commit("feat(MIG-1b): wire combat", T0 + 20 * HOUR)

    def test_unwired_modern_code_is_not_live_even_when_named_in_a_comment(self) -> None:
        snap = audit.LiveUseScanner(self.root).snapshot(self.built)
        self.assertEqual((4, 0), (snap["modern_files"], snap["modern_live_files"]))
        self.assertEqual((2, 2), (snap["legacy_files"], snap["legacy_live_files"]))
        self.assertEqual((1, 1), (snap["rom_addr_reads"], snap["hooks_interfaces"]))

    def test_wiring_makes_imports_and_same_package_dependencies_live(self) -> None:
        snap = audit.LiveUseScanner(self.root).snapshot(self.wire())
        self.assertEqual(3, snap["modern_live_files"])  # CombatRules, ItemDef (import), Formula (same package)
        self.assertEqual([GAME + "ui/Screen.kt"], snap["modern_not_live"])
        self.assertGreater(snap["modern_live_lines"], 0)

    def test_sessions_report_outcomes_and_pre_adr_sessions_only_activity(self) -> None:
        self.wire()
        commits = audit.parse_history(self.root)
        sessions = audit.cluster_sessions(commits)
        audit.attach_outcomes(self.root, sessions, audit.LiveUseScanner(self.root))
        self.assertEqual([None, 0, 3], [
            s["delta"] and s["delta"]["modern_live_files"] for s in sessions
        ])
        self.assertEqual(["MIG-1b"], sessions[-1]["tasks"])
        out = self.root / "sessions.md"
        audit.write_sessions_md(out, sessions, 0)
        table = out.read_text(encoding="utf-8")
        self.assertIn("legacy foundation", table)
        self.assertNotRegex(table, re.compile(r"grade|verified|withdrawn", re.I))

    def test_console_summary_has_no_grades_or_function_counts(self) -> None:
        self.wire()
        buf = io.StringIO()
        with contextlib.redirect_stdout(buf):
            audit.print_progress(audit.collect_progress(self.root, days=7), tz_offset=0)
        self.assertIn("referenced from boot", buf.getvalue())
        self.assertNotRegex(buf.getvalue(), re.compile(r"grade|verified|withdrawn|fns/h", re.I))

    def test_skipped_priority_bugs_and_builds(self) -> None:
        self.put(
            "docs/TASKS.md",
            "## Device Bugs\n\n| # | ID | Kind | Status |\n|---|---|---|---|\n"
            "| 1 | `BUG-a` | `BUG` | `todo` |\n| 2 | `BUG-b` | `BUG` | `todo` |\n"
            "| 3 | `BUG-c` | `BUG` | `blocked: x` |\n\n## MOD\n| 1 | `MOD-9` | `ARCH` | `todo` |\n",
        )
        self.put("HANDOFF.md", "- **Next queued tasks:** `BUG-b` then `MIG-2`\n- Notes on `BUG-a`\n")
        self.put("docs/MANUAL_TEST.md", "| Latest APK | 0.1.9 (`a`) |\n| Last owner test | 0.1.6 (`b`) |\n")
        self.assertEqual(["BUG-a"], audit.skipped_bugs(self.root))
        self.assertEqual({"documented": 9, "tested": 6}, audit.documented_builds(self.root))
        self.put(
            "docs/MANUAL_TEST.md",
            "| Latest APK | latest (`9265b1d+`) | 2026-12-30 |\n"
            "| Last owner test | latest (`343302f+`) | 2026-12-30 |\n",
        )
        self.assertEqual(
            {"documented": "latest (`9265b1d+`)", "tested": "latest (`343302f+`)"},
            audit.documented_builds(self.root),
        )

    def test_review_fix_subjects(self) -> None:
        for s in ("MOD-3: address Neon review fix list (11:09Z)", "Fix 6 Neon Reviewer findings on M6-D2",
                  "fix(MIG-1a): apply all 4 Neon round-2 review fixes"):
            self.assertTrue(audit.REVIEW_FIX_RX.search(s), s)
        for s in ("Fix CI skip and Builder/Reviewer skills", "docs: ready for Neon review"):
            self.assertFalse(audit.REVIEW_FIX_RX.search(s), s)

    def test_partial_test_results_are_unavailable_not_drift(self) -> None:
        self.assertIsNone(audit.usable_test_count(live=504, readme=1981, lock_held=False))
        self.assertIsNone(audit.usable_test_count(live=1981, readme=1981, lock_held=True))
        self.assertEqual(1985, audit.usable_test_count(live=1985, readme=1981, lock_held=False))

    @unittest.skipUnless(Path("/proc/locks").is_file(), "needs /proc/locks")
    def test_lock_check_sees_another_holder(self) -> None:
        lock = self.root / "agent.lock"
        lock.touch()
        self.assertFalse(audit.lock_is_held(lock))
        with lock.open() as f:
            fcntl.flock(f, fcntl.LOCK_EX)
            self.assertTrue(audit.lock_is_held(lock))


if __name__ == "__main__":
    unittest.main()
