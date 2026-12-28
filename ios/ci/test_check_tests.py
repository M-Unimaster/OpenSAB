from contextlib import redirect_stdout
import io
from pathlib import Path
import tempfile
import unittest

from check_tests import MODULES, check_kotlin, check_swift, targets


def bundle(name, status="Passed"):
    return {"nodeType": "Unit test bundle", "name": name, "children": [
        {"nodeType": "Test Suite", "children": [{"nodeType": "Test Case", "result": status}]}]}


class GateTests(unittest.TestCase):
    def test_discovers_extra_modules_and_rejects_missing_required_targets(self):
        required = [module.replace("/", ":") + ":" + task for module in MODULES
                    for task in ("iosSimulatorArm64Test", "compileKotlinIosArm64")]
        extra = ["new-lib:iosSimulatorArm64Test - tests", "new-lib:iosSimulatorArm64Test",
                 "nested:feature:compileKotlinIosArm64", "iosSimulatorArm64TestOther",
                 "tasks:unrelated"]
        output = targets(required + extra)
        self.assertEqual(len(output["tests"].split()), len(MODULES) + 1)
        self.assertIn(":new-lib:iosSimulatorArm64Test", output["tests"].split())
        self.assertIn(":nested:feature:compileKotlinIosArm64", output["device"].split())
        for invalid in ("--flag=unsafe", "..", "lib+extra", "new lib", "name\twithtab"):
            with self.assertRaises(ValueError):
                targets(required + [invalid + ":iosSimulatorArm64Test"])
        for missing in required:
            with self.assertRaises(ValueError):
                targets([task for task in required if task != missing] + extra)

    def test_requires_both_swift_targets_and_successful_cases(self):
        unit = bundle("OpenSABTests")
        ui = bundle("OpenSABUITests.xctest")
        with redirect_stdout(io.StringIO()):
            check_swift({"testNodes": [{"nodeType": "Test Plan", "children": [unit, ui]}]})
            for nodes in ([], [unit], [ui], [unit, dict(ui, children=[])],
                          [unit, bundle("OpenSABUITests", "Skipped")], [ui, bundle("OpenSABTests", "Failed")]):
                with self.assertRaises(ValueError):
                    check_swift({"testNodes": nodes})

    def test_missing_skipped_or_failed_kotlin_reports_fail_even_without_binary(self):
        with tempfile.TemporaryDirectory() as tmp, redirect_stdout(io.StringIO()):
            root = Path(tmp)
            with self.assertRaises(ValueError):
                check_kotlin(root)
            for module in MODULES:
                report = root / module / "build/test-results/iosSimulatorArm64Test/TEST-suite.xml"
                report.parent.mkdir(parents=True)
                report.write_text('<testsuite tests="1"/>')
            check_kotlin(root)
            for field in ("skipped", "errors", "failures"):
                report.write_text(f'<testsuite tests="1" {field}="1"/>')
                with self.assertRaises(ValueError):
                    check_kotlin(root)
