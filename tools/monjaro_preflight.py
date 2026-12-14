#!/usr/bin/env python3
"""Read-only compatibility probe for Android 9 KX11 head units."""
import argparse
import json
import re
import subprocess
import sys

PROPERTIES = (
    "ro.build.version.sdk", "ro.build.version.release", "ro.product.model",
    "ro.product.device", "ro.product.board", "ro.build.display.id",
    "ro.product.cpu.abilist", "ro.build.fingerprint", "ro.product.name",
)
FEATURES = ("android.hardware.wifi", "android.hardware.wifi.direct",
            "android.hardware.bluetooth", "android.hardware.bluetooth_le")
PACKAGES = ("com.shihab.diplay", "com.lllhys.geeplay",
            "io.github.xiaoshengwpp.diplay.geely",
            "com.geely.desktop.vehicle.bridge")

def adb(args):
    return subprocess.run(["adb", *args], capture_output=True, text=True,
                          timeout=10, check=True).stdout.strip()

def select_device(listing, requested=None):
    devices = []
    for line in listing.splitlines():
        fields = line.split()
        if len(fields) >= 2 and fields[1] == "device":
            devices.append(fields[0])
    if requested is not None:
        if requested not in devices:
            raise ValueError("Selected device is not authorized and online.")
        return requested
    if len(devices) != 1:
        raise ValueError("Connect exactly one authorized device or use --serial.")
    return devices[0]

def display_geometry(raw):
    """Parse only logical display ID and real dimensions; never emit raw dumpsys data."""
    if raw is None:
        return None
    found = {}
    logical_displays = False
    section_id = None
    for line in raw.splitlines():
        if line and not line[0].isspace():
            logical_displays = line.startswith("Logical Displays:")
            section_id = None
        if logical_displays and line.startswith("  ") and not line.startswith("   "):
            header = re.fullmatch(r"  Display (\d+):\s*", line)
            section_id = int(header[1]) if header else None
        if "DisplayInfo{" not in line:
            continue
        ident = re.search(r"\bdisplayId\s*[=:]?\s*(\d+)", line)
        display_id = int(ident[1]) if ident else None
        # Android 9 puts the ID in the enclosing logical display section.
        section_records = ("mBaseDisplayInfo=DisplayInfo{", "mOverrideDisplayInfo=DisplayInfo{")
        if display_id is None and line.lstrip().startswith(section_records):
            display_id = section_id
        size = re.search(r"\breal\s+(\d+)\s*x\s*(\d+)", line)
        rotation = re.search(r"\brotation\s*[=:]?\s*(\d+)", line)
        if display_id is not None and size:
            entry = {"id": display_id, "width": int(size[1]), "height": int(size[2]),
                     "rotation": int(rotation[1]) if rotation else None}
            found.setdefault(entry["id"], []).append(entry)
    return [entries[0] for _, entries in sorted(found.items())
            if all(e == entries[0] for e in entries)]


def interfaces(raw):
    if raw is None:
        return None
    # Interface names only, no IP addresses, MAC addresses or network credentials.
    return sorted(set(re.findall(r"^\d+: ([a-zA-Z0-9_.-]+)(?:@[^:]+)?:", raw, re.M)))


def probe(run=adb, serial=None):
    target = select_device(run(["devices"]), serial)
    def shell(*args):
        return run(["-s", target, "shell", *args])
    def safe(*args):
        try:
            return shell(*args)
        except (subprocess.SubprocessError, OSError):
            return None
    props = {key: safe("getprop", key) for key in PROPERTIES}
    raw_features = safe("pm", "list", "features")
    feature_set = set(raw_features.splitlines()) if raw_features is not None else None
    features = {key: (f"feature:{key}" in feature_set if feature_set is not None else None)
                for key in FEATURES}
    raw_packages = safe("pm", "list", "packages")
    package_set = set(raw_packages.splitlines()) if raw_packages is not None else None
    packages = {key: (f"package:{key}" in package_set if package_set is not None else None)
                for key in PACKAGES}
    toggles = {key: safe("settings", "get", "global", key)
               for key in ("wifi_on", "bluetooth_on")}
    return {"properties": props, "features": features, "packages": packages,
            "radio_settings": toggles,
            "displays": display_geometry(safe("dumpsys", "display")),
            "network_interfaces": interfaces(safe("ip", "-o", "link", "show")),
            "limitations": "Feature declarations and radio settings do not prove wireless CarPlay works."}

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", help="ADB target if multiple devices are connected")
    args = parser.parse_args()
    try:
        print(json.dumps(probe(serial=args.serial), indent=2))
    except (ValueError, OSError, subprocess.SubprocessError) as exc:
        # Do not print subprocess arguments; they may include the device serial.
        print(str(exc) if isinstance(exc, ValueError) else "ADB failed or timed out.",
              file=sys.stderr)
        return 1
    return 0

if __name__ == "__main__":
    sys.exit(main())
