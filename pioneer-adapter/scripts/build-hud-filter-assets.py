#!/usr/bin/env python3
"""Package a pinned standalone injector; no frida-server, bridge, or host Python at runtime."""
import hashlib
import os
from pathlib import Path
import subprocess
import tempfile

root = Path(__file__).resolve().parents[1]
version = "17.9.1"
digest = "7569bd8f9016eba5ba30a082a5db85ef4aa93ef10dbc4d464a26582731d0b7db"
cache = Path(os.environ.get("GRADLE_USER_HOME", str(Path.home() / ".gradle"))) / "caches/diplay-hud-filter"
cache.mkdir(parents=True, exist_ok=True)
archive = cache / f"frida-inject-{version}-android-arm.xz"
if not archive.exists() or hashlib.sha256(archive.read_bytes()).hexdigest() != digest:
    with tempfile.NamedTemporaryFile(dir=cache, delete=False) as download:
        path = Path(download.name)
    try:
        subprocess.run(["curl", "--fail", "--location", "--silent", "--show-error", "--http1.1",
                        "--connect-timeout", "20", "--max-time", "420", "--retry", "2",
                        "--retry-all-errors", "--retry-max-time", "600",
                        f"https://github.com/frida/frida/releases/download/{version}/{archive.name}", "--output", str(path)], check=True)
        if hashlib.sha256(path.read_bytes()).hexdigest() != digest:
            raise RuntimeError("HUD injector checksum mismatch")
        path.replace(archive)
    finally:
        path.unlink(missing_ok=True)
output = root / "build/generated/hud-filter-assets"
output.mkdir(parents=True, exist_ok=True)
# Generated-asset directories persist between builds; drop payloads this script no longer emits.
for stale in output.iterdir():
    if stale.is_file() and stale.name in {"pioneer-hud-injector", "pioneer-hud-injector.xz"}:
        stale.unlink()
# Ship the verified xz archive; the root helper decompresses it on first use, which saves
# roughly 4 MB in the APK compared with the raw 21 MB injector.
payload = archive.read_bytes()
if payload[:6] != b"\xfd7zXZ\x00":
    raise RuntimeError("Expected the verified ARM32 injector archive")
(output / "pioneer-hud-injector.xz").write_bytes(payload)
source = root / "src/main/hud-filter"
(output / "pioneer-hud-filter.js").write_text((source / "lease-policy.js").read_text() + "\n" + (source / "agent.js").read_text())
(output / "pioneer-hud-filter-LICENSE").write_bytes((source / "FRIDA-LICENSE").read_bytes())
print("HUD standalone injector archive bytes=" + str(len(payload)))
