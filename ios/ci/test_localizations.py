"""Require a nonempty English and German translation for every catalog entry."""
import json
from pathlib import Path
import unittest


class CatalogTests(unittest.TestCase):
    def test_supported_languages(self):
        path = Path(__file__).resolve().parents[1] / "App" / "Localizable.xcstrings"
        catalog = json.loads(path.read_text(encoding="utf-8"))
        self.assertEqual(catalog["sourceLanguage"], "en")
        self.assertTrue(catalog["strings"])
        for key, entry in catalog["strings"].items():
            for language in ("en", "de"):
                with self.subTest(key=key, language=language):
                    unit = entry["localizations"][language]["stringUnit"]
                    self.assertEqual(unit["state"], "translated")
                    self.assertTrue(unit["value"].strip())
