"""Fail closed when a required Kotlin module or Swift test bundle ran no tests."""
import json
from pathlib import Path
import re
import runpy
import sys


MODULES = ("logging", "sab/protocol", "sab/session", "ios")
BUNDLES = ("OpenSABTests", "OpenSABUITests")


def targets(lines):
    """Emit only fully qualified tasks, never descriptions, flags or Gradle diagnostics."""
    names = {"tests": "iosSimulatorArm64Test", "device": "compileKotlinIosArm64"}
    tasks = set()
    for line in lines:
        name = line.partition(" - ")[0].rstrip()
        if name.split(":")[-1] not in names.values():
            continue
        # A new module must not silently disappear from the test set. Only pass
        # well-formed task paths through the line-based GitHub output protocol.
        if any(part in (".", "..") or not re.fullmatch(r"[\w.-]+", part)
               for part in name.split(":")):
            raise ValueError(f"Unsupported Kotlin task path: {name!r}")
        tasks.add(":" + name)
    outputs = {}
    for key, suffix in names.items():
        found = {task for task in tasks if task.endswith(":" + suffix)}
        required = {":" + module.replace("/", ":") + ":" + suffix for module in MODULES}
        missing = required - found
        if missing:
            raise ValueError(f"Missing Kotlin tasks: {sorted(missing)}")
        outputs[key] = " ".join(sorted(found))
    return outputs


def check_kotlin(root):
    # Reuse the repository's counts. X3 requires these modules even if their kexe is missing.
    counter = runpy.run_path(str(Path(__file__).resolve().parents[2] / ".github/scripts/count_ios_tests.py"))
    for module in MODULES:
        ran, failed = counter["count"](root / module / "build/test-results/iosSimulatorArm64Test")
        print(f"{module}: {ran} Kotlin tests run, {failed} failed")
        if ran <= 0 or failed:
            raise ValueError(f"{module}: missing or failed Kotlin tests")


def check_swift(tree):
    passed = dict.fromkeys(BUNDLES, 0)

    def visit(nodes, bundle=None):
        for node in nodes:
            kind = node.get("nodeType", "")
            owner = bundle
            if kind.lower().endswith("test bundle"):
                owner = node["name"].removesuffix(".xctest")
            if owner in passed and kind == "Test Case":
                if node.get("result") != "Passed":
                    raise ValueError(f"{owner}: expected a passing test case")
                passed[owner] += 1
            visit(node.get("children", []), owner)

    visit(tree["testNodes"])
    for bundle, count in passed.items():
        print(f"{bundle}: {count} passing tests")
        if not count:
            raise ValueError(f"{bundle}: missing or empty test bundle")


if __name__ == "__main__":
    if sys.argv[1:] == ["targets"]:
        for key, value in targets(sys.stdin).items():
            print(f"{key}={value}")
    elif sys.argv[1:] == ["kotlin"]:
        check_kotlin(Path.cwd())
    elif sys.argv[1:] == ["swift"]:
        check_swift(json.load(sys.stdin))
    else:
        sys.exit("Usage: check_tests.py targets | kotlin | swift")
