#!/bin/bash
# Single entry point for the offline client. Never targets a connected iPhone.
set -euo pipefail
cd "$(dirname "$0")/.."
if [[ $# != 1 || ! "$1" =~ ^[[:xdigit:]-]{36}$ ]]; then
    echo "Usage: ios/verify.sh <available iOS 27 simulator UDID>" >&2
    exit 2
fi
sim="$1"
xcrun simctl list devices available -j | python3 -c '
import json, sys
devices = json.load(sys.stdin)["devices"]
if not any(d.get("isAvailable") is True and d["udid"] == sys.argv[1] and "iPhone" in d.get("deviceTypeIdentifier", "")
           for r, group in devices.items() if ".iOS-27-" in r for d in group):
    sys.exit("Select an available iPhone simulator with iOS 27.")
' "$sim"

options=(--max-workers=5)
if [[ "${OFFLINE:-0}" == 1 ]]; then options+=(--offline); fi
./gradlew "${options[@]}" :ios:linkDebugFrameworkIosSimulatorArm64 :ios:linkReleaseFrameworkIosArm64
xcodegen generate --spec ios/project.yml
args=(-project ios/OpenSAB.xcodeproj -scheme OpenSAB -derivedDataPath "${DERIVED_DATA:-$PWD/ios/.build/DerivedData}")
xcodebuild "${args[@]}" -configuration Debug -destination "platform=iOS Simulator,id=$sim" \
    -parallel-testing-enabled NO test
xcodebuild "${args[@]}" -configuration Release -destination 'generic/platform=iOS' \
    CODE_SIGNING_ALLOWED=NO build
python3 ios/ci/check_offline.py "${DERIVED_DATA:-$PWD/ios/.build/DerivedData}"
