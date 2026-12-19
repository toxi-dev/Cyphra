/* MPL-2.0. Local files only. Never fetch release data or consult saved credentials. */
import { EDITION } from './edition.sys.mjs';
import { MANIFEST_NAME, MAX_MANIFEST_BYTES, MAX_PACKAGE_BYTES, PACKAGE_SUFFIXES,
  compareVersions, verifyManifest } from './update-policy.sys.mjs';

function packageVersion(name, platform) {
  const prefix = EDITION.assetPrefix + '-', suffix = '-' + PACKAGE_SUFFIXES[platform];
  if (!name.startsWith(prefix) || !name.endsWith(suffix)) {
    throw new Error(`Choose ${prefix}<version>${suffix} for this installation.`);
  }
  return name.slice(prefix.length, -suffix.length);
}

function checkFile(file, limit) {
  if (file.isSymlink() || !file.isFile() || file.fileSize < 1 || file.fileSize > limit) {
    throw new Error(`Choose a complete, regular file for ${file.leafName}.`);
  }
}

async function companion(file, name, limit) {
  const sibling = file.parent;
  sibling.append(name);
  if (!sibling.exists()) return null;
  checkFile(sibling, limit);
  const bytes = await IOUtils.read(sibling.path, { maxBytes: limit + 1 });
  if (bytes.length > limit || bytes.length !== sibling.fileSize) throw new Error(`${name} changed while reading it.`);
  return new TextDecoder('utf-8', { fatal: true }).decode(bytes);
}

// Reject obvious format mistakes before asking the user to close the browser.
// The Windows installer is a PE stub, even for an x64 browser. These checks
// do not identify the publisher. Only a pinned signature can do that.
async function checkHeader(file, platform) {
  const windows = platform === 'win-x64';
  const bytes = await IOUtils.read(file.path, { maxBytes: windows ? 4096 : 10 });
  if (windows) {
    if (bytes.length >= 64 && bytes[0] === 0x4d && bytes[1] === 0x5a) {
      const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
      const pe = view.getUint32(60, true);
      if (pe >= 64 && pe + 24 <= bytes.length && view.getUint32(pe, true) === 0x4550) return;
    }
  } else if (bytes.length === 10 && bytes[0] === 0x1f && bytes[1] === 0x8b && bytes[2] === 8) {
    return;
  }
  throw new Error('The file format does not match this platform.');
}

// The picker filter is only a hint. Bind the selected file to the installed
// edition, platform and version before handing it to the OS or closing Cyphra.
export async function inspectOfflineUpdate(file, os, currentVersion) {
  const platform = os === 'WINNT' ? 'win-x64' : os === 'Linux' ? 'linux-x64' : null;
  if (!platform) throw new Error('Offline updates require Windows or Linux.');
  const name = file.leafName;
  const version = packageVersion(name, platform);
  const order = compareVersions(version, currentVersion);
  if (order < 0) throw new Error(`Cyphra ${currentVersion} is already installed. Choose this version or a newer one.`);
  checkFile(file, MAX_PACKAGE_BYTES);
  const size = file.fileSize;
  await checkHeader(file, platform);

  // Never downgrade an invalid signature to a checksum or an unchecked file.
  const envelope = await companion(file, MANIFEST_NAME, MAX_MANIFEST_BYTES * 2);
  let expected;
  if (envelope !== null) {
    let parsed;
    try { parsed = JSON.parse(envelope); }
    catch { throw new Error('The cyphra-update.json file is unreadable. Get a fresh copy from the release.'); }
    const manifest = await verifyManifest(parsed);
    const asset = manifest.assets[platform];
    if (asset.name !== name || asset.size !== size) throw new Error('The signed release does not match this package.');
    expected = asset.sha256;
  }
  const checksum = await companion(file, name + '.sha256', 512);
  if (checksum !== null) {
    const line = checksum.replace(/\r?\n$/, '');
    const hash = line.slice(0, 64);
    if (!/^[a-f0-9]{64}$/.test(hash) || line !== hash + '  ' + name || (expected && expected !== hash)) {
      throw new Error('The SHA-256 file does not match this release.');
    }
    expected = hash;
  }
  const sha256 = await IOUtils.computeHexDigest(file.path, 'sha256');
  if (expected && sha256 !== expected) throw new Error('The package failed its SHA-256 check. Download a fresh copy.');
  return { name, version, reinstall: order === 0, signed: envelope !== null, checksum: checksum !== null, size, sha256 };
}

export async function recheckOfflineUpdate(file, inspected) {
  // The confirmation dialog can stay open while a file on a shared drive changes.
  checkFile(file, MAX_PACKAGE_BYTES);
  if (file.leafName !== inspected.name || file.fileSize !== inspected.size ||
      await IOUtils.computeHexDigest(file.path, 'sha256') !== inspected.sha256) {
    throw new Error('The package changed during confirmation. Select it again.');
  }
}
