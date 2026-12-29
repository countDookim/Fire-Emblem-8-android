"""Self-test for tools/check_verifies_in_calls.py."""
from __future__ import annotations

import contextlib
import io
import sys
import tempfile
import textwrap
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
import check_verifies_in_calls as audit  # noqa: E402

REFERENCE = """\
name\tfile\tline\tkind\tsystem\taddress
ObservedFn\tsrc/a.c\t1\tc\talpha\t0x08000000
DirectCallee\tsrc/a.c\t5\tc\talpha\t0x08000010
UncalledSibling\tsrc/a.c\t8\tc\talpha\t0x08000020
AllowlistedHelper\tsrc/a.c\t11\tc\talpha\t0x08000030
"""

DECOMP_A_C = """\
void ObservedFn(void) {
    DirectCallee();
}

void DirectCallee(void) {
}

void UncalledSibling(void) {
}

void AllowlistedHelper(void) {
}
"""

CALLS_TXT = """\
call_ObservedFn_1_entry 100 08000000 00000000 00000000 00000000 00000000
call_ObservedFn_1_exit 100 08000004 00000000 00000000 00000000 00000000
"""


def write(root: Path, rel: str, text: str) -> Path:
    p = root / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(textwrap.dedent(text), encoding="utf-8")
    return p


class CheckVerifiesInCallsTest(unittest.TestCase):
    def setUp(self) -> None:
        self._tmp = tempfile.TemporaryDirectory()
        self.root = Path(self._tmp.name)
        write(self.root, "reference/decomp_functions.tsv", REFERENCE)
        write(self.root, ".assets/reference/out/ram_trace_sample/calls.txt", CALLS_TXT)
        write(self.root, "decomp/src/a.c", DECOMP_A_C)

    def tearDown(self) -> None:
        self._tmp.cleanup()

    def run_audit(self, *args: str) -> tuple[int, str, str]:
        out, err = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            code = audit.main([
                "--root", str(self.root),
                "--assets", str(self.root / ".assets"),
                "--decomp", str(self.root / "decomp"),
                *args,
            ])
        return code, out.getvalue(), err.getvalue()

    def test_observed_direct_callee_and_allowlisted_pass(self) -> None:
        test_kt = write(
            self.root,
            "testing/src/test/kotlin/fe8/testing/GoodTest.kt",
            """\
            package fe8.testing
            class GoodTest {
                private val run = "ram_trace_sample"
                // calls-audit: AllowlistedHelper — verified via side-effect dump
                @VerifiesPort("ObservedFn", "DirectCallee", "AllowlistedHelper")
                @Test fun works() {}
            }
            """,
        )
        code, out, err = self.run_audit(str(test_kt))
        self.assertEqual(code, 0, err)
        self.assertIn("DirectCallee (indirect callee of observed `ObservedFn`)", out)
        self.assertIn("OK (1 calls.txt-backed test file(s) audited, 0 missing)", out)

    def test_uncalled_sibling_fails(self) -> None:
        test_kt = write(
            self.root,
            "testing/src/test/kotlin/fe8/testing/BadTest.kt",
            """\
            package fe8.testing
            class BadTest {
                private val run = "ram_trace_sample"
                @VerifiesPort("ObservedFn", "UncalledSibling")
                @Test fun overclaims() {}
            }
            """,
        )
        code, _, err = self.run_audit(str(test_kt))
        self.assertEqual(code, 1)
        self.assertIn("UncalledSibling", err)
        self.assertIn("ram_trace_sample", err)

    def test_non_tracecall_run_is_skipped(self) -> None:
        test_kt = write(
            self.root,
            "testing/src/test/kotlin/fe8/testing/LegacyTest.kt",
            """\
            package fe8.testing
            class LegacyTest {
                private val run = "ram_trace_without_calls"
                @VerifiesPort("UncalledSibling")
                @Test fun legacy() {}
            }
            """,
        )
        code, out, err = self.run_audit(str(test_kt))
        self.assertEqual(code, 0, err)
        self.assertIn("OK (0 calls.txt-backed test file(s) audited, 0 missing)", out)


if __name__ == "__main__":
    unittest.main()
