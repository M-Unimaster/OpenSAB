"""Read simctl's available devices JSON on stdin. Print one iPhone simulator UDID."""
import json
import re
import sys


RUNTIME = re.compile(r"com\.apple\.CoreSimulator\.SimRuntime\.iOS-27-([0-9]+)(?:-([0-9]+))?")
PHONE = "com.apple.CoreSimulator.SimDeviceType.iPhone-"
UDID = re.compile(r"[0-9A-Fa-f]{8}(?:-[0-9A-Fa-f]{4}){3}-[0-9A-Fa-f]{12}")


def select(inventory):
    groups = inventory.get("devices") if isinstance(inventory, dict) else None
    if not isinstance(groups, dict):
        raise ValueError("Invalid simulator inventory")
    candidates = []
    for runtime, devices in groups.items():
        version = RUNTIME.fullmatch(runtime)
        if not version or not isinstance(devices, list):
            continue
        minor, patch = map(int, version.groups("0"))
        for item in devices:
            if not isinstance(item, dict) or item.get("isAvailable") is not True:
                continue
            kind, udid = item.get("deviceTypeIdentifier"), item.get("udid")
            if not isinstance(kind, str) or not kind.startswith(PHONE):
                continue
            if isinstance(udid, str) and UDID.fullmatch(udid):
                candidates.append((-minor, -patch, kind, udid))
    if not candidates:
        raise ValueError("No matching simulator")
    return min(candidates)[-1]


def main(stream):
    try:
        print(select(json.load(stream)))
    except ValueError:
        print("Expected a valid simctl inventory with an available iOS 27 iPhone simulator.", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.stdin))
