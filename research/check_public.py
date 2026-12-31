"""Smoke checks for the public source subset. No private snapshots required."""
import importlib
from pathlib import Path
import sys
import unittest

ROOT = Path(__file__).resolve().parent
sys.path.insert(0, str(ROOT / "roles"))


class PublicChecks(unittest.TestCase):
    def test_research_modules(self):
        for script in sorted((ROOT / "roles").glob("*.py")):
            with self.subTest(script=script.name):
                importlib.import_module(script.stem)

    def test_empty_denominators(self):
        from core import metrics
        from p31 import matrix
        self.assertIsNone(metrics([])["coverage"])
        self.assertIsNone(matrix(0, 0, 0, 0)["recall"])

    def test_published_aggregate(self):
        from p31 import matrix
        counts = matrix(5, 7, 10, 11)
        self.assertEqual(counts["n"], 33)
        self.assertEqual(counts["recall"], 5 / 16)

    def test_missing_evidence(self):
        from evidence import correlation
        self.assertIsNone(correlation([], [])["value"])

    def test_registration_change(self):
        from confirm import scope
        self.assertEqual(scope("before", "after", True), "exploratory_new_holdout_required")


if __name__ == "__main__":
    unittest.main()
