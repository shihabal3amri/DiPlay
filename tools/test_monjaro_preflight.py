import subprocess
import unittest
from monjaro_preflight import probe, select_device, display_geometry, interfaces

class PreflightTests(unittest.TestCase):
    def test_multiple_devices_requires_selection(self):
        listing = "List of devices attached\na\tdevice\nb\tdevice"
        with self.assertRaises(ValueError):
            select_device(listing)
        self.assertEqual(select_device(listing, "b"), "b")

    def test_unauthorized_target_rejected(self):
        with self.assertRaises(ValueError):
            select_device("a\tunauthorized", "a")

    def test_exact_package_and_feature_matching(self):
        def fake(args):
            if args == ["devices"]:
                return "List of devices attached\nprivate-serial\tdevice"
            cmd = args[3:]
            if cmd == ["pm", "list", "features"]:
                return "feature:android.hardware.wifi.direct\nfeature:android.hardware.bluetooth"
            if cmd == ["pm", "list", "packages"]:
                return "package:com.shihab.diplay.hudtest\npackage:com.lllhys.geeplay"
            if cmd[0] == "getprop":
                return "28" if cmd[1].endswith(".sdk") else ""
            return "1"
        result = probe(fake)
        self.assertTrue(result["features"]["android.hardware.wifi.direct"])
        self.assertFalse(result["features"]["android.hardware.wifi"])
        self.assertFalse(result["packages"]["com.shihab.diplay"])
        self.assertTrue(result["packages"]["com.lllhys.geeplay"])
        self.assertNotIn("private-serial", repr(result))

    def test_display_geometry_and_interface_names_only(self):
        raw = 'mDisplayInfo=DisplayInfo{"Private name", displayId 2, real 1920 x 1080, rotation 0}'
        self.assertEqual(display_geometry(raw), [{"id": 2, "width": 1920, "height": 1080, "rotation": 0}])
        self.assertEqual(display_geometry(raw + "\n" + raw.replace("1080", "720")), [])
        self.assertIsNone(display_geometry(None))
        self.assertEqual(interfaces("4: eth0.11@eth0: <UP> link/ether 01:02:03:04:05:06\n3: wlan1: <UP>"), ["eth0.11", "wlan1"])
        self.assertIsNone(interfaces(None))

    def test_android9_logical_display_sections(self):
        info = 'DisplayInfo{"Example", real 1920 x 720, rotation 0}'
        raw = "\n".join([
            "Logical Displays: size=2",
            "  Display 0:",
            "    mBaseDisplayInfo=" + info,
            "    mOverrideDisplayInfo=" + info,
            "  Display 2:",
            "    mBaseDisplayInfo=" + info.replace("720", "1080"),
            "Other section:",
            "    mOverrideDisplayInfo=" + info,
        ])
        self.assertEqual(display_geometry(raw), [
            {"id": 0, "width": 1920, "height": 720, "rotation": 0},
            {"id": 2, "width": 1920, "height": 1080, "rotation": 0},
        ])
        conflict = raw.replace("mOverrideDisplayInfo=" + info,
                               "mOverrideDisplayInfo=" + info.replace("720", "800"))
        self.assertEqual([d["id"] for d in display_geometry(conflict)], [2])

    def test_failed_queries_are_unknown_not_false(self):
        def fake(args):
            if args == ["devices"]:
                return "a\tdevice"
            raise subprocess.TimeoutExpired("adb", 10)
        result = probe(fake)
        self.assertIsNone(result["features"]["android.hardware.wifi.direct"])
        self.assertIsNone(result["packages"]["com.shihab.diplay"])
        self.assertIsNone(result["properties"]["ro.build.version.sdk"])

if __name__ == "__main__":
    unittest.main()
