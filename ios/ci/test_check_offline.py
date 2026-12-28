import unittest

from check_offline import check


class LabManifestTests(unittest.TestCase):
    def setUp(self):
        self.info = {"CFBundleIdentifier": "com.opensab.ios.offline",
                     "MinimumOSVersion": "27.0", "DTPlatformName": "iphoneos"}

    def test_platform_and_identity_are_required(self):
        check(self.info, "iphoneos")
        with self.assertRaises(ValueError):
            check(self.info, "iphonesimulator")
        for key in self.info:
            with self.subTest(key=key), self.assertRaises(ValueError):
                check({**self.info, key: "unexpected"}, "iphoneos")

    def test_no_privileged_or_background_entry(self):
        for key in ["NSBluetoothAlwaysUsageDescription", "NSLocationWhenInUseUsageDescription",
                    "UIBackgroundModes", "CFBundleURLTypes", "NSSupportsLiveActivities"]:
            with self.subTest(key=key), self.assertRaises(ValueError):
                check({**self.info, key: ""}, "iphoneos")
