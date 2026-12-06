import os
import sys
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.dirname(HERE))
from fetch_cards import parse_detail, parse_list, parse_packages  # noqa: E402


def fx(name):
    with open(os.path.join(HERE, "fixtures", name + ".html"), encoding="utf-8") as f:
        return f.read()


class FetchCardsTest(unittest.TestCase):
    def test_unit(self):
        self.assertEqual(parse_detail(fx("GD01-001"), "GD01-001"),
                         {"id": "GD01-001", "name": "Gundam", "kind": "UNIT", "ap": 3, "hp": 3,
                          "set": "GD01", "pilotName": None})

    def test_pilot(self):
        self.assertEqual(parse_detail(fx("GD01-088"), "GD01-088")["kind"], "PILOT")
        self.assertEqual(parse_detail(fx("GD01-088"), "GD01-088")["ap"], 2)

    def test_command_pilot(self):
        c = parse_detail(fx("GD03-104"), "GD03-104")
        self.assertEqual((c["kind"], c["ap"], c["hp"], c["pilotName"], c["name"]),
                         ("COMMAND_PILOT", 1, 0, "Reccoa Londe", "Reccoa's Shadow"))

    def test_token(self):
        c = parse_detail(fx("T-011"), "T-011")
        self.assertEqual(c["kind"], "TOKEN_UNIT")
        self.assertEqual(c["set"], "GD01")

    def test_set_fallback_without_where_to_get_it(self):
        import re
        html = re.sub(r'<dt class="dataTit">Where to get it</dt>\s*<dd[^>]*>.*?</dd>', "", fx("T-011"), flags=re.S)
        self.assertNotIn("Where to get it", html)
        c = parse_detail(html, "T-011")
        self.assertEqual((c["kind"], c["set"]), ("TOKEN_UNIT", "T"))

    def test_skipped(self):
        self.assertIsNone(parse_detail(fx("GD01-100"), "GD01-100"))
        self.assertIsNone(parse_detail(fx("R-002"), "R-002"))

    def test_list(self):
        ids = parse_list(fx("list_GD01"))
        self.assertIn("GD01-001", ids)
        self.assertNotIn("GD01-001_p1", ids)
        self.assertEqual(len(ids), len(set(ids)))

    def test_list_alt_art_only(self):
        html = ('<a data-src="detail.php?detailSearch=EXB-001_p5"></a>'
                '<a data-src="detail.php?detailSearch=EXB-001_p6"></a>'
                '<a data-src="detail.php?detailSearch=GD01-002"></a>')
        self.assertEqual(parse_list(html), ["EXB-001", "GD01-002"])

    def test_packages(self):
        html = ('<a class="js-selectBtn-package is-current"\n data-val="">ALL</a>'
                '<a href="x" class="js-selectBtn-package"\n data-val="616101">GD01</a>')
        self.assertEqual(parse_packages(html), ["616101"])


if __name__ == "__main__":
    unittest.main()
