#!/usr/bin/env python3
"""Install Cyphra's current published Linux desktop package, without sudo."""
# SPDX-License-Identifier: MPL-2.0
import ctypes
import fcntl
import hashlib
import json
import os
from pathlib import Path, PurePosixPath
import platform
import shutil
import stat
import subprocess
import sys
import tarfile
import tempfile
import urllib.request

VERSION = "0.8.5"
REPO = "toxi-dev/Cyphra"
ASSET = "Cyphra-Public-0.8.5-linux-x64.tar.gz"
SHA256 = "49cbf6f95767b26038c3ebde7c2bc9a323778a35dab5d8bd2575bf2a1fe66a7d"
SIZE = 163659933
EDITION = "public"
NAME = "Cyphra"
DESKTOP_FILE = "org.cyphra.browser.desktop"

def fail(message):
    raise RuntimeError(message)

def preflight():
    if sys.version_info < (3, 9):
        fail("Python 3.9 or later is required.")
    if sys.platform != "linux" or platform.machine() != "x86_64":
        fail("This release supports x86-64 Linux, not ARM or other architectures.")
    if os.geteuid() == 0:
        fail("Run as your ordinary desktop user, without sudo.")
    try:
        if not os.confstr("CS_GNU_LIBC_VERSION"):
            fail("This release requires glibc (not a musl-only system).")
    except (OSError, ValueError):
        fail("This release requires glibc (not a musl-only system).")
    for command in ("bash", "flock", "ldd"):
        if not shutil.which(command):
            fail("Install " + command + " using your distribution's package manager.")
    for library in ("libgtk-3.so.0", "libnss3.so", "libasound.so.2"):
        try:
            ctypes.CDLL(library)
        except OSError as error:
            fail("Install the GTK 3, NSS and ALSA desktop libraries for your distro: " + str(error))

def safe_absolute(path):
    if not path.is_absolute() or path.resolve() != path:
        fail("The install and app-menu folders must be absolute paths without symlinks.")
    if any(c in str(path) for c in ('\n', '\r', '"', '\\', '$', chr(96), '%')):
        fail("Unsupported special character in the desktop install path.")
    return path

def download(path):
    digest = hashlib.sha256()
    size = 0
    url = f"https://github.com/{REPO}/releases/download/v{VERSION}/{ASSET}"
    print(f"Downloading {NAME} {VERSION} from GitHub (~{SIZE // 1000000} MB)...", flush=True)
    with urllib.request.urlopen(url, timeout=60) as response, path.open("xb") as output:
        if not response.url.startswith("https://"):
            fail("Refusing a non-HTTPS download.")
        while True:
            block = response.read(1024 * 1024)
            if not block:
                break
            size += len(block)
            if size > SIZE:
                fail("Download exceeds the pinned release size.")
            digest.update(block)
            output.write(block)
    if size != SIZE or digest.hexdigest() != SHA256:
        fail("The downloaded archive does not match the pinned release. Nothing installed.")
    print("Release SHA-256 verified.", flush=True)

def unpack(archive, target):
    with tarfile.open(archive, "r:gz") as source:
        seen = set()
        for member in source.getmembers():
            path = PurePosixPath(member.name)
            if (not path.parts or path.parts[0] != "Cyphra" or ".." in path.parts
                    or path.is_absolute() or str(path) in seen
                    or not (member.isdir() or member.isfile())
                    or member.mode & 0o7022):
                fail("Unsafe archive member: " + member.name)
            seen.add(str(path))
        source.extractall(target)
    root = target / "Cyphra"
    metadata = json.loads((root / "cyphra.json").read_text())
    if (metadata.get("version") != VERSION or metadata.get("edition") != EDITION
            or metadata.get("repository") != REPO):
        fail("Unexpected browser edition or version.")
    for entry in ("cyphra", "cyphra-update", "runtime/librewolf"):
        if not os.access(root / entry, os.X_OK):
            fail("Missing executable in the verified archive: " + entry)
    for entry in ("runtime/librewolf", "runtime/libxul.so"):
        runtime_file = root / entry
        if not runtime_file.is_file():
            fail("Incomplete browser runtime: " + entry)
        env = dict(os.environ, LD_LIBRARY_PATH=str(root / "runtime"))
        result = subprocess.run(["ldd", str(runtime_file)], env=env, text=True,
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        if result.returncode or "not found" in result.stdout:
            missing = "\n".join(line.strip() for line in result.stdout.splitlines()
                                if "not found" in line)
            fail("Install the missing desktop runtime libraries:\n" + (missing or result.stdout))
    return root

def write_menu(root, menu):
    if not (root / DESKTOP_FILE).is_file() or not (root / "cyphra.png").is_file():
        fail("The verified package is missing its desktop integration.")
    lines = []
    for line in (root / DESKTOP_FILE).read_text().splitlines():
        if line.startswith("Exec=cyphra"):
            line = 'Exec="' + str(root / "cyphra") + '"' + line[len("Exec=cyphra"):]
        elif line == "Icon=cyphra":
            line = "Icon=" + str(root / "cyphra.png")
        lines.append(line)
    body = "\n".join(lines) + "\n"
    if menu.exists() or menu.is_symlink():
        if menu.is_symlink() or menu.read_text() != body:
            fail(f"An existing app-menu entry was left untouched: {menu}. "
                 f"You can still launch {root / 'cyphra'} directly.")
    else:
        with menu.open("x") as output:
            output.write(body)

def main():
    preflight()
    os.umask(0o077)
    data = safe_absolute(Path(os.environ.get("XDG_DATA_HOME") or Path.home() / ".local/share"))
    data.mkdir(parents=True, exist_ok=True)
    apps = safe_absolute(data / "applications")
    apps.mkdir(exist_ok=True)
    root = safe_absolute(data / ("cyphra-" + EDITION))
    menu = apps / DESKTOP_FILE
    lock_path = data / (".cyphra-" + EDITION + "-install.lock")
    fd = os.open(lock_path, os.O_CREAT | os.O_RDWR | os.O_NOFOLLOW, 0o600)
    with os.fdopen(fd, "w") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        if root.exists():
            if not root.is_dir():
                fail(f"The install path already exists: {root}")
            current = json.loads((root / "cyphra.json").read_text())
            if current.get("edition") != EDITION or current.get("repository") != REPO:
                fail(f"Existing installation at {root} was left untouched.")
            print(f"{NAME} {current.get('version')} is already installed. Use Settings → Updates.")
        else:
            if menu.exists() or menu.is_symlink():
                fail(f"An existing app-menu entry was left untouched: {menu}")
            with tempfile.TemporaryDirectory(prefix=".cyphra-install-", dir=data) as temporary:
                stage = Path(temporary)
                archive = stage / ASSET
                download(archive)
                extracted = unpack(archive, stage)
                extracted.rename(root)
        write_menu(root, menu)
    print(f"Installed. Open {NAME} from your system's app menu.\nLauncher: {root / 'cyphra'}")

if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, RuntimeError, tarfile.TarError) as error:
        print("Cyphra install: " + str(error), file=sys.stderr)
        sys.exit(1)
