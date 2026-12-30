"""Guardrail: every test file using AllocationMeter must tag its allocation test(s) @Tag("serial")."""

from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[2]
TEST_DIR = ROOT / "testing" / "src" / "test" / "kotlin"


class SerialTagGuardTest(unittest.TestCase):
    def test_every_allocation_meter_file_has_serial_tag(self) -> None:
        missing = []
        for path in sorted(TEST_DIR.rglob("*.kt")):
            text = path.read_text(encoding="utf-8")
            if "AllocationMeter" in text and '@Tag("serial")' not in text:
                missing.append(str(path.relative_to(ROOT)))
        self.assertEqual(
            missing,
            [],
            'Test files using AllocationMeter must annotate allocation tests with @Tag("serial") '
            "so they run in :testing:serialTest.",
        )


if __name__ == "__main__":
    unittest.main()
