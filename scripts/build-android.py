#!/usr/bin/env python3
"""Build and verify a signed Cyphra Android APK without packaging signing keys (MPL-2.0)."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import shutil
import stat
import subprocess
import sys
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parent.parent


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--edition', choices=('team', 'public', 'home'), required=True)
    parser.add_argument('--signing-config', type=Path, required=True)
    parser.add_argument('--version', default='0.7.4')
    parser.add_argument('--version-code', type=int, default=6)
    parser.add_argument('--gradle', default=str(ROOT / 'android/gradlew'))
    parser.add_argument('--dist', type=Path)
    parser.add_argument('--skip-build', action='store_true', help='Seal and verify an already-built exact unsigned release.')
    args = parser.parse_args()
    config_path = args.signing_config.resolve()
    if config_path.is_symlink() or stat.S_IMODE(config_path.stat().st_mode) & 0o077:
        raise RuntimeError('Signing configuration must be owner-readable only.')
    if config_path.is_relative_to(ROOT):
        raise RuntimeError('Keep Android signing configuration outside the source tree.')
    config = json.loads(config_path.read_text())
    key = Path(config['storeFile']).resolve()
    if key.is_relative_to(ROOT) or stat.S_IMODE(key.stat().st_mode) & 0o077:
        raise RuntimeError('Keep the protected signing key outside the source tree.')
    env = dict(os.environ)
    env.update(CYPHRA_ANDROID_KEYSTORE=str(key), CYPHRA_ANDROID_STORE_PASSWORD=config['storePassword'],
               CYPHRA_ANDROID_KEY_ALIAS=config['keyAlias'], CYPHRA_ANDROID_KEY_PASSWORD=config['keyPassword'])
    if not args.skip_build:
        subprocess.run([args.gradle, '--no-daemon', '--console=plain', '-p', str(ROOT / 'android'),
                        f'-PcyphraVersionName={args.version}', f'-PcyphraVersionCode={args.version_code}',
                        f':app:assemble{args.edition.title()}Release'], env=env, check=True)
    apk_dir = ROOT / f'android/app/build/outputs/apk/{args.edition}/release'
    unsigned = apk_dir / f'app-{args.edition}-release-unsigned.apk'
    if not unsigned.is_file():
        raise RuntimeError('Expected unsigned release APK missing; Gradle does not hold signing keys.')
    sdk = Path(env.get('ANDROID_HOME', env.get('ANDROID_SDK_ROOT', '')))
    tools = sdk / 'build-tools/36.0.0'
    signer = tools / 'apksigner'
    from edition_metadata import edition_config
    prefix = edition_config(args.edition)['assetPrefix']
    output = args.dist or ROOT / 'dist/android' / args.version / args.edition
    output.mkdir(parents=True, exist_ok=True)
    target = output / f'{prefix}-{args.version}-android-universal.apk'
    def verify_payload(apk):
        subprocess.run([sys.executable,str(ROOT/'scripts/patch-android-engine.py'),
                        'verify-apk','--apk',str(apk)],check=True)
        source=ROOT/'android/app/src/main/assets/shields'
        expected={'assets/shields/'+p.relative_to(source).as_posix():p for p in source.rglob('*') if p.is_file()}
        with zipfile.ZipFile(apk) as archive:
            actual={n for n in archive.namelist() if n.startswith('assets/shields/') and not n.endswith('/')}
            if actual!=set(expected):raise RuntimeError('APK Shields inventory differs from exact source')
            for n,p in expected.items():
                if hashlib.sha256(archive.read(n)).digest()!=hashlib.sha256(p.read_bytes()).digest():
                    raise RuntimeError('APK Shields asset differs: '+n)
        print(f'Verified {len(expected)} packaged Shields assets, including threat list and warning.',flush=True)
    verify_payload(unsigned)
    with tempfile.TemporaryDirectory(prefix='cyphra-sign-',dir=output) as temp:
        aligned=Path(temp)/'aligned.apk';sealed=Path(temp)/'signed.apk'
        subprocess.run([str(tools/'zipalign'),'-P','16','-f','4',str(unsigned),str(aligned)],check=True)
        subprocess.run([str(signer),'sign','--ks',str(key),'--ks-key-alias',config['keyAlias'],
                        '--ks-pass','env:CYPHRA_ANDROID_STORE_PASSWORD','--key-pass','env:CYPHRA_ANDROID_KEY_PASSWORD',
                        '--v4-signing-enabled','false','--out',str(sealed),str(aligned)],env=env,check=True)
        verify_payload(sealed)
        subprocess.run([str(signer),'verify','--verbose','--print-certs',str(sealed)],check=True)
        subprocess.run([str(tools/'zipalign'),'-c','-P','16','4',str(sealed)],check=True)
        badging=subprocess.check_output([str(tools/'aapt'),'dump','badging',str(sealed)],text=True)
        expected_package='org.cyphra.browser.'+args.edition
        if not (f"name='{expected_package}'" in badging and f"versionCode='{args.version_code}'" in badging and f"versionName='{args.version}'" in badging):
            raise RuntimeError('APK package identity or version differs from release')
        os.replace(sealed,target)
    digest = hashlib.sha256(target.read_bytes()).hexdigest()
    target.with_name(target.name + '.sha256').write_text(f'{digest}  {target.name}\n')
    print(f'Verified {target.name}: {target.stat().st_size:,} bytes; SHA-256 {digest}')


if __name__ == '__main__':
    main()
