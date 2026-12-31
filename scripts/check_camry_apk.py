"""Verify installed DEX definitions and the CI-provided runtime assets without logging secrets."""
import argparse
import re
import subprocess
from pathlib import Path
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]


def check_dex(apk, dexdump):
    with ZipFile(ROOT / 'shared/build/generated/pioneer/pal-client.jar') as jar:
        required = {name[:-6] for name in jar.namelist() if name.endswith('.class')}
    if 'com/tencent/tai/pal/input/CabinKeyEvent' not in required:
        raise ValueError('Missing PAL wheel event type')
    with subprocess.Popen([dexdump, str(apk)], stdout=subprocess.PIPE) as dump:
        for line in dump.stdout:
            match = re.match(rb"\s*Class descriptor\s*:\s*'L([^;]+);'", line)
            if match:
                name = match[1].decode('ascii', errors='replace')
                if name.startswith(('com/umeng/', 'com/efs/sdk/', 'com/shilapi/xcertplay/analytics/')):
                    raise ValueError(f'Unexpected usage or crash reporting code in APK: {name}')
                required.discard(name)
        if dump.wait():
            raise ValueError('DEX inspection failed')
    if required:
        raise ValueError(f'Missing {len(required)} PAL definitions, including {min(required)}')


def check_hud(apk):
    directory = ROOT / 'pioneer-adapter/build/generated/hud-filter-assets'
    with ZipFile(apk) as archive:
        for name in ('pioneer-hud-injector.xz', 'pioneer-hud-filter.js', 'pioneer-hud-filter-LICENSE'):
            source = directory / name
            if not source.stat().st_size or archive.read('assets/' + name) != source.read_bytes():
                raise ValueError('Missing or different HUD asset: ' + name)


def check_identity(apk):
    with ZipFile(apk) as archive:
        for name in ('identity.pk8', 'certificate.p7b'):
            entry = 'assets/offline-mfi/' + name
            source = ROOT / '.private/runtime-assets/offline-mfi' / name
            if archive.namelist().count(entry) != 1 or not source.stat().st_size or archive.read(entry) != source.read_bytes():
                raise ValueError('Runtime authentication asset missing or different: ' + name)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('apk', type=Path)
    parser.add_argument('--dexdump', required=True)
    args = parser.parse_args()
    check_dex(args.apk, args.dexdump)
    check_hud(args.apk)
    check_identity(args.apk)
    print('Verified PAL definitions, absence of Umeng, HUD and both provisioned authentication assets in the APK.')
