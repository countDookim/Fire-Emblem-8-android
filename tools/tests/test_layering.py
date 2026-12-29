"""Layering guards enforced in CI:
1. ADR 0010 (`gbafe.*` vs `fe8.*`): shared `gbafe` code (except `gbafe.extract.<game>`) never
   references `fe8.*` and holds no hardcoded FE8 ROM addresses.
2. ADR 0012 (`gba.*`): game-neutral GBA code imports neither `gbafe.*` nor `fe8.*`.
3. ADR 0017 (modern Kotlin architecture): `fe8.data.*` (except `fe8.data.loader`), `fe8.domain.*`,
   and `fe8.ui.*` (except `fe8.ui.backend`) must stay free of GBA memory/PPU/ROM leakage
   (`0x08xxxxxx`/`0x09xxxxxx`, `RomView`, `StructCodec`, `BgHardware`, `OamBuffer`, `fe8.game.*`,
   and monolithic `*Hooks` interfaces).
"""
import pathlib
import re
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[2]
GAME_PACKAGES = re.compile(r"^gbafe\.extract\.(fe6|fe7|fe8)(\.|$)")
FE8_REF = re.compile(r"(^|[^\w.])fe8\.(?!extract\b)[a-z]")
ROM_ADDR_RX = re.compile(r"\b0x0[89][0-9A-Fa-f]{6}\b")
MODERN_PKG_RX = re.compile(r"^fe8\.(data|domain|ui)(\.|$)")
MODERN_LOADER_EXEMPT_RX = re.compile(r"^fe8\.(data\.loader|ui\.backend)(\.|$)")
MODERN_FORBIDDEN_CODE_RX = re.compile(
    r"\b(RomView|StructCodec|BgHardware|OamBuffer)\b"
    r"|^\s*import\s+fe8\.game\."
    r"|\binterface\s+\w*Hooks\b"
)


def strip_line_comment(line: str) -> str:
    """Return the code portion of a Kotlin line, ignoring single-line and KDoc `*` comment lines."""
    stripped = line.lstrip()
    if stripped.startswith("*") or stripped.startswith("/*") or stripped.startswith("//"):
        return ""
    return line.split("//", 1)[0]


def check_modern_kotlin_source(rel_path: str, text: str) -> list[str]:
    """Return ADR 0017 boundary violations for a single Kotlin file."""
    m = re.search(r"^package\s+([\w.]+)", text, re.M)
    if not m:
        return []
    pkg = m.group(1)
    if not MODERN_PKG_RX.match(pkg) or MODERN_LOADER_EXEMPT_RX.match(pkg):
        return []
    offenders = []
    for lineno, line in enumerate(text.splitlines(), 1):
        code = strip_line_comment(line)
        if not code:
            continue
        if ROM_ADDR_RX.search(code) or MODERN_FORBIDDEN_CODE_RX.search(code):
            offenders.append(f"{rel_path}:{lineno}: {line.strip()}")
    return offenders


class LayeringTest(unittest.TestCase):
    def test_shared_code_does_not_use_the_fe8_layer(self):
        offenders = []
        checked = 0
        for f in [p for d in ("main", "commonMain", "jvmMain") for p in ROOT.glob(f"**/src/{d}/kotlin/**/*.kt")]:
            if "build" in f.parts:
                continue
            text = f.read_text(encoding="utf-8")
            m = re.search(r"^package\s+([\w.]+)", text, re.M)
            if not m or not m.group(1).startswith("gbafe") or GAME_PACKAGES.match(m.group(1)):
                continue
            checked += 1
            for n, line in enumerate(text.splitlines(), 1):
                code = strip_line_comment(line)
                if not code:
                    continue
                if FE8_REF.search(code):
                    offenders.append(f"{f.relative_to(ROOT)}:{n}: {line.strip()}")
        self.assertGreater(checked, 10)
        self.assertEqual([], offenders)

    def test_shared_gbafe_code_has_no_fe8_rom_addresses(self):
        offenders = []
        checked = 0
        for f in [p for d in ("main", "commonMain", "jvmMain") for p in ROOT.glob(f"**/src/{d}/kotlin/**/*.kt")]:
            if "build" in f.parts:
                continue
            text = f.read_text(encoding="utf-8")
            m = re.search(r"^package\s+([\w.]+)", text, re.M)
            if not m or not m.group(1).startswith("gbafe") or GAME_PACKAGES.match(m.group(1)):
                continue
            checked += 1
            for n, line in enumerate(text.splitlines(), 1):
                code = strip_line_comment(line)
                if not code:
                    continue
                for match in ROM_ADDR_RX.finditer(code):
                    if match.group(0).lower() != "0x08000000":
                        offenders.append(f"{f.relative_to(ROOT)}:{n}: {line.strip()}")
        self.assertGreater(checked, 10)
        self.assertEqual([], offenders)

    def test_gba_code_uses_neither_gbafe_nor_fe8(self):
        offenders = []
        checked = 0
        for f in ROOT.glob("**/src/*/kotlin/**/*.kt"):
            if "build" in f.parts:
                continue
            text = f.read_text(encoding="utf-8")
            m = re.search(r"^package\s+([\w.]+)", text, re.M)
            if not m or not re.match(r"gba(\.|$)", m.group(1)):
                continue
            checked += 1
            for n, line in enumerate(text.splitlines(), 1):
                if re.match(r"\s*import\s+(gbafe|fe8)\.", line):
                    offenders.append(f"{f.relative_to(ROOT)}:{n}: {line.strip()}")
        self.assertGreater(checked, 0)
        self.assertEqual([], offenders)

    def test_modern_fe8_packages_stay_free_of_gba_and_rom_leakage(self):
        offenders = []
        for f in [p for d in ("main", "commonMain", "jvmMain") for p in ROOT.glob(f"**/src/{d}/kotlin/**/*.kt")]:
            if "build" in f.parts:
                continue
            rel = f.relative_to(ROOT).as_posix()
            offenders.extend(check_modern_kotlin_source(rel, f.read_text(encoding="utf-8")))
        self.assertEqual([], offenders)

    def test_modern_boundary_detector_catches_violations_and_allows_loaders(self):
        bad = "\n".join([
            "package fe8.domain.prep",
            "import fe8.game.RomView",
            "public interface TradeHooks",
            "val table = 0x0859A5D0",
            "val hp = StructCodec.u8(bytes, 0x13)",
            "fun draw(hw: BgHardware, oam: OamBuffer) {}",
        ])
        violations = check_modern_kotlin_source("fe8/domain/prep/Bad.kt", bad)
        self.assertEqual(len(violations), 5)

        exempt_loader = "package fe8.data.loader\nval addr = 0x0859A5D0\n"
        self.assertEqual([], check_modern_kotlin_source("fe8/data/loader/RomLoader.kt", exempt_loader))

        clean_domain = "\n".join([
            "package fe8.domain.prep",
            "// Spec: src/prep_itemtrade.c (no 0x08000000 in code)",
            "public class TradeScreenState(public val activeSlot: Int)",
        ])
        self.assertEqual([], check_modern_kotlin_source("fe8/domain/prep/Clean.kt", clean_domain))


if __name__ == "__main__":
    unittest.main()
