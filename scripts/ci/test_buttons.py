"""The global rule of docs/DESIGN.md ("Air around words"): text never touches the edge of a button.

Every composable named ...Pill or ...Button that draws a Text must give it horizontal padding, and so must the web's .btn.
"""

import pathlib
import re
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[2]
UI = ROOT / "app/shared/src/commonMain/kotlin/io/github/vandmollevej/photopack/ui"
CSS = ROOT / "server/internal/httpapi/webapp/app.css"

SIDES = re.compile(r"padding\(\s*(horizontal|start)\s*=|\bTextSides\b")
# The segments share the width of the row between them; the words are centred in their share.
EXCEPT = {"PeriodPill"}


def functions(source):
    """(name, text) of every top-level function: it ends at the first closing brace at the start of a line."""
    for found in re.finditer(r"^(?:private |internal |public )?fun (\w+)\(.*?^\}", source, re.M | re.S):
        yield found.group(1), found.group(0)


class Buttons(unittest.TestCase):
    def test_app_buttons_have_air_at_the_sides(self):
        bare, seen = [], 0
        for path in sorted(UI.glob("*.kt")):
            for name, body in functions(path.read_text(encoding="utf-8")):
                if not name.endswith(("Pill", "Button")) or "Text(" not in body or name in EXCEPT:
                    continue
                seen += 1
                if not SIDES.search(body):
                    bare.append(f"{path.name}: {name}")
        self.assertGreater(seen, 0)
        self.assertEqual([], bare, "add .padding(horizontal = TextInset)")

    def test_web_buttons_have_air_at_the_sides(self):
        css = CSS.read_text(encoding="utf-8")
        self.assertRegex(css, r"\.btn\{[^}]*padding:0 [1-9]\d*px")
        for selectors, rules in re.findall(r"([^{}]+)\{([^{}]*)\}", css):
            if re.search(r"\.btn(?![\w-])(\.[\w-]+)*\s*(,|$)", selectors.strip()):
                self.assertNotRegex(rules, r"padding(-left|-right)?:\s*0\s*(;|$)", selectors)


if __name__ == "__main__":
    unittest.main()
