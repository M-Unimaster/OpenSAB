"""Check the two generated lab apps before treating local builds as evidence."""
from pathlib import Path
import plistlib
import sys


def check(info, platform):
    expected = {"CFBundleIdentifier": "com.opensab.ios.offline",
                "MinimumOSVersion": "27.0", "DTPlatformName": platform}
    for key, value in expected.items():
        if info.get(key) != value:
            raise ValueError(f"{platform}: unexpected {key}")
    for key in info:
        if key.endswith("UsageDescription") or key in {
            "UIBackgroundModes", "NSAppTransportSecurity", "CFBundleURLTypes",
            "NSSupportsLiveActivities", "LSApplicationQueriesSchemes"
        }:
            raise ValueError(f"{platform}: review {key} before enabling new capabilities")


if __name__ == "__main__":
    products = Path(sys.argv[1]) / "Build/Products"
    for config, platform in [("Debug", "iphonesimulator"), ("Release", "iphoneos")]:
        app = products / f"{config}-{platform}" / "OpenSAB.app"
        check(plistlib.loads((app / "Info.plist").read_bytes()), platform)
        print(f"{config} {platform}: offline lab manifest OK")
