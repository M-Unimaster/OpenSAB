import io
import unittest
from contextlib import redirect_stderr, redirect_stdout

from select_simulator import main, select


PREFIX = "com.apple.CoreSimulator.SimRuntime.iOS-"
PHONE = "com.apple.CoreSimulator.SimDeviceType.iPhone-17"
A = "00000000-0000-4000-8000-000000000001"
B = "00000000-0000-4000-8000-000000000002"


def device(udid=A, kind=PHONE, available=True):
    return {"udid": udid, "deviceTypeIdentifier": kind, "isAvailable": available}


class SelectionTests(unittest.TestCase):
    def test_numeric_runtime_including_patch_before_device_id(self):
        devices = {PREFIX + "27-9": [device()], PREFIX + "27-10": [device()],
                   PREFIX + "27-10-1": [device(B)]}
        self.assertEqual(select({"devices": devices}), B)
        self.assertEqual(select({"devices": dict(reversed(list(devices.items())))}), B)

    def test_stable_tie_independent_of_order_name_and_boot_state(self):
        renamed = dict(device(B), name="preferred", state="Booted")
        for group in ([renamed, device()], [device(), renamed]):
            self.assertEqual(select({"devices": {PREFIX + "27-0": group}}), A)

    def test_excludes_other_platforms_versions_and_previews(self):
        for runtime in [PREFIX + suffix for suffix in ("26-9", "28-0", "270-0", "27-1-beta")] + ["mock.iOS-27-0"]:
            with self.subTest(runtime=runtime), self.assertRaises(ValueError):
                select({"devices": {runtime: [device()]}})

    def test_rejects_malformed_unavailable_and_renamed_non_phones(self):
        invalid = [device(available=False), device(available="true"), device(udid=A + "\nextra"),
                   device(udid="-" * 36), dict(device(kind=PHONE.replace("iPhone", "iPad")), name="iPhone"),
                   {"udid": A, "deviceTypeIdentifier": PHONE}, {}, None]
        self.assertEqual(select({"devices": {PREFIX + "27-3": invalid + [device(B)]}}), B)
        with self.assertRaises(ValueError):
            select({"devices": {PREFIX + "27-3": invalid}})

    def test_invalid_input_fails_without_echoing_inventory(self):
        for raw in ('{"devices": {"private alias": []}}', 'not json', '{}', '[]', '{"devices": null}'):
            out, err = io.StringIO(), io.StringIO()
            with redirect_stdout(out), redirect_stderr(err):
                self.assertNotEqual(main(io.StringIO(raw)), 0)
            self.assertEqual(out.getvalue(), "")
            self.assertIn("iOS 27", err.getvalue())
            self.assertNotIn("private alias", err.getvalue())
