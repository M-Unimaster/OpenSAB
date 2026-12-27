#!/bin/bash
# Compile only, never sign, install or launch the separate stationary target.
set -euo pipefail
cd "$(dirname "$0")/.."
options=(--max-workers=5)
if [[ "${OFFLINE:-0}" == 1 ]]; then options+=(--offline); fi
./gradlew "${options[@]}" :ios:linkReleaseFrameworkIosArm64
xcodegen generate --spec ios/stationary.yml
derived="${PILOT_DERIVED_DATA:-$PWD/ios/.build/Stationary}"
xcodebuild -project ios/OpenSABStationary.xcodeproj -scheme OpenSAB \
    -derivedDataPath "$derived" -configuration Release -destination 'generic/platform=iOS' \
    CODE_SIGNING_ALLOWED=NO build
python3 - "$derived/Build/Products/Release-iphoneos/OpenSAB.app" <<'PY'
from pathlib import Path
import plistlib
import sys

app = Path(sys.argv[1])
info = plistlib.loads((app / "Info.plist").read_bytes())
if (info.get("CFBundleIdentifier") != "com.opensab.ios.stationary"
        or not info.get("NSBluetoothAlwaysUsageDescription")
        or info.get("MinimumOSVersion") != "27.0"
        or "UIBackgroundModes" in info):
    sys.exit("Unexpected stationary manifest")
for language in ["en", "de"]:
    strings = app / f"{language}.lproj" / "InfoPlist.strings"
    if not strings.is_file():
        sys.exit(f"Missing {language} permission copy")
PY
