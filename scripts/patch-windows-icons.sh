#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
STAGE="${1:-$ROOT/build/windows/Cyphra}"

CYPHRA_EDITION="${2:-team}"
CYPHRA_COMPANY="Byte Team"
CYPHRA_PRODUCT="Cyphra"
case "$CYPHRA_EDITION" in
    team) ;;
    public) CYPHRA_COMPANY="Cyphra" ;;
    home) CYPHRA_COMPANY="Cyphra"; CYPHRA_PRODUCT="Cyphra Home" ;;
    *) echo "ERROR: Unknown Cyphra edition" >&2; exit 1 ;;
esac

ICON="$ROOT/assets/icon.ico"
RCEDIT="${RCEDIT:-$ROOT/tools/rcedit-x64.exe}"

if [ ! -f "$STAGE/runtime/librewolf.exe" ]; then
    echo "ERROR: Windows Gecko engine is missing: $STAGE/runtime/librewolf.exe" >&2
    exit 1
fi

if [ ! -s "$ICON" ]; then
    echo "ERROR: Cyphra icon is missing: $ICON" >&2
    exit 1
fi

# Optional offline repackaging of the same preview. Pin both sides of the
# resource edit, so no executable from another release or edition can be used.
if [ -n "${CYPHRA_BRANDED_ENGINE:-}" ]; then
    python3 - "$ROOT" "$STAGE" "$CYPHRA_EDITION" "$CYPHRA_BRANDED_ENGINE" <<'REUSE'
import hashlib, json, pathlib, sys
root, stage, source = map(pathlib.Path, (sys.argv[1], sys.argv[2], sys.argv[4]))
edition = sys.argv[3]
pin = json.loads((root / 'tools-lock.json').read_text())['windowsResourceCache']
metadata = json.loads((stage / 'cyphra.json').read_text())
engine = json.loads((stage / 'engine-lock.json').read_text())
target = stage / 'runtime/librewolf.exe'
if (metadata['edition'] != edition or metadata['version'] != pin['version']
        or engine['artifacts']['windows']['sha256'] != pin['engineArchiveSha256']):
    raise SystemExit('ERROR: No cached Windows resources for this build.')

def verified(path, digest):
    if path.is_file() and not path.is_symlink() and path.stat().st_size <= 16 * 1024 * 1024:
        data = path.read_bytes()
        if hashlib.sha256(data).hexdigest() == digest:
            return data
    raise SystemExit(f'ERROR: Windows resource cache mismatch for {path.name}.')

verified(root / 'assets/icon.ico', pin['iconSha256'])
verified(target, pin['originalSha256'])
target.write_bytes(verified(source, pin['brandedSha256'][edition]))
print(f'Verified and reused the resource-branded Windows executable for {edition}.')
REUSE
    exit 0
fi

if [ ! -s "$RCEDIT" ]; then
    echo "ERROR: rcedit is missing: $RCEDIT" >&2
    exit 1
fi

python3 - "$ROOT/tools-lock.json" "$RCEDIT" <<'VERIFY'
import hashlib, json, pathlib, sys
pin = json.loads(pathlib.Path(sys.argv[1]).read_text())['rcedit']
file = pathlib.Path(sys.argv[2])
if file.is_symlink() or file.stat().st_size != pin['bytes'] or hashlib.sha256(file.read_bytes()).hexdigest() != pin['sha256']:
    raise SystemExit('ERROR: rcedit does not match tools-lock.json; fetch the pinned tool.')
VERIFY

if ! command -v wine >/dev/null; then
    echo "ERROR: wine is required to run rcedit." >&2
    exit 1
fi

ENGINE="$STAGE/runtime/librewolf.exe"

echo "Branding Windows Gecko executable resources:"
echo "  $ENGINE"

WINEDEBUG=-all wine "$RCEDIT" "$ENGINE" \
  --set-icon "$ICON" \
  --set-version-string "CompanyName" "$CYPHRA_COMPANY" \
  --set-version-string "ProductName" "$CYPHRA_PRODUCT" \
  --set-version-string "FileDescription" "Cyphra Gecko Runtime" \
  --set-version-string "InternalName" "Cyphra" \
  --set-version-string "OriginalFilename" "librewolf.exe"

echo "PASS: Windows runtime resources branded as Cyphra."
