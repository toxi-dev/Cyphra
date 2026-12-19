"""Guided, loopback-only traffic check for a disposable Cyphra preview (MPL-2.0)."""
import argparse
import hashlib
import json
from pathlib import Path
import time
from urllib.parse import urlsplit

from shields_native import check_visit, fixture


def steps(platform, edition, urls):
    default = 'strict' if edition == 'team' else 'standard'
    enable = {'home': 'On', 'public': 'Standard', 'team': 'Strict'}[edition]
    if platform == 'android':
        enable = 'Shields for this site on'
    disable = 'Shields for this site off' if platform == 'android' else 'Off'
    return [
        ('fresh', default, 0, f'Open {urls[0]} in the fresh default profile.'),
        ('off', 'off', 0, f'Open Shields and select {disable}. Wait for its reload.'),
        ('other-site', default, 1, f'Open {urls[1]} in the same tab.'),
        ('return', 'off', 0, f'Navigate directly to {urls[0]} again.'),
        ('restart-off', 'off', 0, f'Fully quit. Restart the same profile and open {urls[0]} once.'),
        ('enabled', default, 0, f'Open Shields and select {enable}. Wait for its reload.'),
    ]


def verify(visits, sequence, urls):
    assert len(visits) == len(sequence), 'Unexpected visit count'
    for visit, (phase, mode, site, _) in zip(visits, sequence):
        assert visit['host'] == urlsplit(urls[site]).hostname, phase
        check_visit(visit, mode)
        visit.update(phase=phase, mode=mode)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('preview', type=Path, help='Variant preview.json')
    parser.add_argument('archive', type=Path, help='Exact reconstructed ZIP, APK or tar.gz')
    parser.add_argument('output', type=Path, help='New JSON evidence file')
    args = parser.parse_args()
    if not __debug__:
        parser.error('Run with assertions enabled.')
    meta = json.loads(args.preview.read_text())
    with args.archive.open('rb') as stream:
        assert hashlib.file_digest(stream, 'sha256').hexdigest() == meta['sha256']
    if args.output.exists():
        parser.error('The output file already exists.')
    android = meta['platform'] == 'android'
    print('Use the verified archive in a clean disposable environment. Keep the default mode.')
    print('This test checks traffic. The operator controls the browser and confirms its restart.')
    with fixture(android_emulator=android) as (visits, urls):
        if android:
            port = urlsplit(urls[0]).port
            print('Use an isolated Android Studio emulator. Forward only this unused port.')
            print(f'adb -s SERIAL reverse --no-rebind tcp:{port} tcp:{port}')
            print(f'After testing, remove that mapping with adb -s SERIAL reverse --remove tcp:{port}')
        sequence = steps(meta['platform'], meta['edition'], urls)
        for index, (phase, _, _, instruction) in enumerate(sequence):
            print(instruction, flush=True)
            deadline = time.monotonic() + 300
            while len(visits) <= index or visits[index]['loaded'] is None:
                if time.monotonic() > deadline:
                    raise TimeoutError(phase)
                time.sleep(.2)
            verify(visits, sequence[:index + 1], urls)
            print('PASS', phase, 'received', sorted(hit['name'] for hit in visits[index]['hits']))
    verify(visits, sequence, urls)
    with args.output.open('x') as out:
        json.dump(dict(archiveSHA256=meta['sha256'], platform=meta['platform'],
                       edition=meta['edition'], operatorControlled=True, visits=visits), out, indent=2)
        out.write('\n')


if __name__ == '__main__':
    main()
