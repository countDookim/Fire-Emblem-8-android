"""Self-test for tools/progress.py on a tiny fixture repo (run: python3 -m unittest discover tools/tests).

Verifies:
  1. System / Feature & Migration progress table sync from `docs/TASKS.md` into `README.md`.
  2. Live Architecture Migration metrics (`fe8.{data,domain,ui}.*` vs legacy `fe8.game.*`, remaining
     hardcoded ROM addresses, remaining `*Hooks` interfaces, and passing tests).
  3. Citation guards on legacy files: malformed KDocs fail `--check`, unknown function names are listed.
  4. No per-function status is written or printed (ADR 0017).
"""
from __future__ import annotations

import contextlib
import io
import sys
import tempfile
import textwrap
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
import progress  # noqa: E402

REFERENCE = """\
name\tfile\tline\tkind\tsystem\taddress
FuncPass\tsrc/a.c\t1\tc\talpha\t0x08000000
FuncSkip\tsrc/a.c\t2\tc\talpha\t0x08000010
FuncPartial\tsrc/b.c\t3\tc\tbeta\t0x08000050
LinkFn\tsrc/sio_x.c\t1\tc\tlink\t0x08000080
"""

TASKS_MD = """\
# Tasks

## Milestone Summary

| Track | Scope | Gameplay Status | Architecture Status | Open Tasks |
|---|---|---|---|---:|
| [`MOD`](#mod) | Modern Core | In progress | Modern | 4 |
| `M6-A` | Opening | Playable | Legacy | 0 |

---
"""

LEGACY_KT = """\
package fe8.game.prep

public interface LegacyHooks {
    public fun tick()
}

/** Ported from src/a.c: FuncPass */
fun a() {
    val addr = 0x0859A5D0
}

/** Ported from src/a.c: FuncSkip */
fun b() {}

/** Partially ported from src/b.c: FuncPartial */
fun c() {}

/** Ported from src/sio_x.c: LinkFn */
fun d() {}
"""

MODERN_KT = """\
package fe8.domain.prep

// Comment mentioning 0x0859A5D0 must not count as a ROM read.
public class TradeLogic
"""

LOADER_KT = """\
package fe8.data.loader

// One-time ROM loader is exempt from legacy ROM-read counts.
public object RomLoader {
    public const val TABLE = 0x08809B10
}
"""

TEST_KT = """\
package fx

class FxTest {
    @VerifiesPort("FuncPass")
    @Test fun passes() {}
    @VerifiesPort("FuncSkip")
    @Test fun skipped() {}
    @VerifiesPort("FuncPartial")
    @Test fun partialPasses() {}
    @VerifiesPort("LinkFn")
    @Test fun linkPasses() {}
}
"""

JUNIT_XML = """\
<?xml version="1.0" encoding="UTF-8"?>
<testsuite name="fx.FxTest" tests="4" skipped="1" failures="0" errors="0">
  <testcase name="passes()" classname="fx.FxTest" time="0.0"/>
  <testcase name="skipped()" classname="fx.FxTest" time="0.0"><skipped/></testcase>
  <testcase name="partialPasses()" classname="fx.FxTest" time="0.0"/>
  <testcase name="linkPasses()" classname="fx.FxTest" time="0.0"/>
</testsuite>
"""


def write(root: Path, rel: str, text: str) -> None:
    p = root / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(text, encoding="utf-8")


class ProgressFixtureTest(unittest.TestCase):
    def setUp(self) -> None:
        self._tmp = tempfile.TemporaryDirectory()
        self.root = Path(self._tmp.name)
        write(self.root, "reference/decomp_functions.tsv", REFERENCE)
        write(self.root, "reference/DECOMP_VERSION", "fake-decomp 0000000\n")
        write(self.root, "docs/TASKS.md", TASKS_MD)
        write(self.root, "README.md", "# Fake\n\n<!-- progress:start -->\nold\n<!-- progress:end -->\n\ntail\n")
        write(self.root, "game/src/commonMain/kotlin/fe8/game/prep/Legacy.kt", LEGACY_KT)
        write(self.root, "game/src/commonMain/kotlin/fe8/domain/prep/TradeLogic.kt", MODERN_KT)
        write(self.root, "game/src/commonMain/kotlin/fe8/data/loader/RomLoader.kt", LOADER_KT)
        write(self.root, "testing/src/test/kotlin/fx/FxTest.kt", TEST_KT)
        write(self.root, "testing/build/test-results/test/TEST-fx.FxTest.xml", JUNIT_XML)

    def tearDown(self) -> None:
        self._tmp.cleanup()

    def run_progress(self, *args: str) -> str:
        out, err = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            self.assertEqual(progress.main(["--root", str(self.root), *args]), 0)
        return out.getvalue() + err.getvalue()

    def test_migration_metrics_and_readme_table_sync(self) -> None:
        self.run_progress("--write")
        readme = (self.root / "README.md").read_text(encoding="utf-8")
        self.assertNotIn("old", readme)
        self.assertTrue(readme.rstrip().endswith("tail"))
        # 2 modern files (TradeLogic + RomLoader), 1 legacy file -> 66.6% floored, 1 ROM read (Legacy only), 1 Hooks
        self.assertIn("(2 modern / 3 game files)", readme)
        self.assertIn("**Legacy ROM reads:** `1`", readme)
        self.assertIn("**Legacy `*Hooks`:** `1`", readme)
        self.assertIn("**Passing tests:** `3`", readme)
        # Anchor rewritten from (#mod) to (docs/TASKS.md#mod)
        self.assertIn("| [`MOD`](docs/TASKS.md#mod) | Modern Core | In progress | Modern | 4 |", readme)

    def test_write_only_touches_readme_and_reports_no_function_counts(self) -> None:
        def files() -> dict[str, bytes]:
            return {p.relative_to(self.root).as_posix(): p.read_bytes()
                    for p in self.root.rglob("*") if p.is_file()}

        before = files()
        out = self.run_progress("--write")
        after = files()
        self.assertEqual(set(after), set(before))
        self.assertEqual([f for f in after if after[f] != before[f]], ["README.md"])
        self.assertNotIn("verified-functions", out)

    def test_percentage_and_bar_floor(self) -> None:
        self.assertEqual(progress.pct_text(2, 3), "66.6")
        self.assertEqual(progress.pct_text(1, 2), "50")
        self.assertEqual(progress.pct_text(0, 10), "0")
        self.assertEqual(progress.bar(99, 100).count("█"), 19)

    def test_check_fails_on_malformed_legacy_kdoc(self) -> None:
        self.assertEqual(progress.main(["--root", str(self.root), "--check"]), 0)
        write(
            self.root,
            "game/src/commonMain/kotlin/fe8/game/Bad.kt",
            "package fe8.game\n/** Ported from a.c: FuncPass */\nfun bad() {}\n",
        )
        out, err = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            code = progress.main(["--root", str(self.root), "--check"])
        self.assertEqual(code, 1)
        self.assertIn("malformed-kdocs: 1", out.getvalue())
        self.assertIn("a.c: FuncPass", err.getvalue())

    def test_unknown_function_names_are_listed(self) -> None:
        self.assertIn("unknown-verifies-names: 0", self.run_progress())
        write(
            self.root,
            "game/src/commonMain/kotlin/fe8/game/Typo.kt",
            "package fe8.game\n/** Ported from src/a.c: FuncPas */\nfun typo() {}\n",
        )
        write(
            self.root,
            "testing/src/test/kotlin/fx/TypoTest.kt",
            'package fx\n\nclass TypoTest {\n    @VerifiesPort("FuncTypo")\n    @Test fun typo() {}\n}\n',
        )
        out = self.run_progress()
        self.assertIn("unknown-verifies-names: 1", out)
        self.assertIn("fx.TypoTest#typo: FuncTypo", out)
        self.assertIn("Typo.kt: FuncPas", out)

    def test_jvm_only_test_count(self) -> None:
        # Android unit-test XMLs outside jvmTest/test/serialTest must not skew CI vs local JVM test count.
        write(
            self.root,
            "app/build/test-results/testDebugUnitTest/TEST-AppTest.xml",
            '<testsuite name="AppTest" tests="1"><testcase name="ok()" classname="AppTest" time="0.0"/></testsuite>\n',
        )
        self.assertIn("**Passing tests:** `3`", self.run_progress())


if __name__ == "__main__":
    unittest.main()
