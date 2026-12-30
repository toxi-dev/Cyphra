/* MPL-2.0. Exercise the installed Settings handlers without starting an installer. */
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { existsSync, lstatSync, mkdtempSync, rmSync, symlinkSync, writeFileSync } from 'node:fs';
import { open, readFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { basename, dirname, join, resolve } from 'node:path';
import test from 'node:test';
import vm from 'node:vm';
import { EDITION } from '../browser/modules/edition.sys.mjs';
import * as appearance from '../browser/modules/appearance.sys.mjs';

const settings = await readFile(new URL('../browser/chrome/settings-ui.js', import.meta.url), 'utf8');
const packageName = (version, suffix = 'win-x64.exe') => `${EDITION.assetPrefix}-${version}-${suffix}`;
const digest = data => createHash('sha256').update(data).digest('hex');
function installer(marker = 'fixture') {
  const data = Buffer.alloc(128);
  data.write('MZ');
  data.writeUInt32LE(64, 60);
  data.write('PE\0\0', 64);
  data.write(marker, 96);
  return data;
}

// Only implement the chrome elements and OS services that Settings uses.
// The actual panel installs its own tabs, buttons, event handlers and guards.
class Element extends EventTarget {
  attributes = new Map();
  children = [];
  value = '';
  setAttribute(name, value) { this.attributes.set(name, value); if (name === 'id') this.id = value; if (name === 'value') this.value = value; }
  getAttribute(name) { return this.attributes.get(name); }
  removeAttribute(name) { this.attributes.delete(name); }
  toggleAttribute(name, enabled) { if (enabled) this.setAttribute(name, ""); else this.removeAttribute(name); }
  append(...nodes) { for (const node of nodes) { node.parentElement = this; this.children.push(node); } }
  appendChild(node) { this.append(node); }
  contains(node) {
    for (let cursor = node; cursor; cursor = cursor.parentElement) if (cursor === this) return true;
    return false;
  }
  openPopup() { this.state = 'open'; }
  click() { if (!this.disabled) this.dispatchEvent(new Event('click')); }
}

class File {
  constructor(path) { this.path = path; }
  get leafName() { return basename(this.path); }
  get parent() { return new File(dirname(this.path)); }
  get fileSize() { return lstatSync(this.path).size; }
  clone() { return new File(this.path); }
  append(name) { this.path = join(this.path, name); }
  exists() { return existsSync(this.path); }
  isFile() { return lstatSync(this.path).isFile(); }
  isSymlink() { return lstatSync(this.path).isSymbolicLink(); }
  isExecutable() { return true; }
}

const disk = {
  async read(path, { maxBytes }) {
    const handle = await open(path, 'r');
    try {
      const buf = Buffer.alloc(maxBytes);
      const { bytesRead } = await handle.read(buf);
      return buf.subarray(0, bytesRead);
    } finally { await handle.close(); }
  },
  async computeHexDigest(path, algorithm) {
    const hash = createHash(algorithm);
    const handle = await open(path, 'r');
    try {
      for await (const chunk of handle.createReadStream()) hash.update(chunk);
      return hash.digest('hex');
    } finally { await handle.close(); }
  },
};

async function panel(t, { os = 'WINNT', version = '0.7.3', isPrivate = false, failAt, confirm = () => true } = {}) {
  const root = mkdtempSync(join(tmpdir(), 'cyphra-offline-'));
  t.after(() => rmSync(root, { force: true, recursive: true }));
  const nodes = [], events = [], prompts = [];
  const create = () => { const element = new Element(); nodes.push(element); return element; };
  const get = id => nodes.find(node => node.id === id);
  create().id = 'mainPopupSet';
  const win = Object.assign(new EventTarget(), {
    CyphraEdition: EDITION, matchMedia: () => ({ matches: false }),
    document: { createElementNS: create, createXULElement: create, getElementById: get, documentElement: create() },
    gBrowser: { selectedBrowser: { browsingContext: { originAttributes: { privateBrowsingId: Number(isPrivate) } } } },
  });
  win.document.documentElement.setAttribute('cyphra-version', version);
  const picker = { init() {}, appendFilter() {}, open(done) { events.push('picker'); done(this.file ? 0 : 1); } };
  const logs = [];
  const verifiedPath = join(root, 'Cyphra Ü', packageName('0.7.12'));
  function fail(stage) {
    if (failAt === stage) throw Object.assign(new Error(verifiedPath), { result: 123 });
  }
  const services = {
    console: { logStringMessage(message) { logs.push(message); } },
    appinfo: { OS: os }, prefs: { addObserver() {}, prefIsLocked: () => false, getBoolPref: () => false, getStringPref: (_, fallback) => fallback },
    dirsvc: { get: () => new File(join(root, 'Installed Cyphra', 'runtime')) },
    prompt: {
      BUTTON_TITLE_IS_STRING: 127, BUTTON_TITLE_CANCEL: 2, BUTTON_POS_0: 1, BUTTON_POS_1: 256, BUTTON_POS_1_DEFAULT: 1 << 24,
      confirmEx(_win, title, body, flags) {
        prompts.push({ title, body, flags });
        return confirm(picker.file) ? 0 : 1;
      },
    },
    startup: { quit(mode) { assert.equal(mode, 2); events.push('quit'); } },
  };
  const modules = {
    'appearance.sys.mjs': { ...appearance, Appearance: { read: () => appearance.readAppearance(services.prefs) } },
    'privacy.sys.mjs': { Privacy: { info: { updatedAt: null } } },
    'dns.sys.mjs': { DNS: { info: () => ({ selection: 'system', mode: 5 }) } },
    'sync.sys.mjs': { Sync: { info: () => ({ configured: false, scope: { edition: EDITION.id, mode: EDITION.defaultMode } }) } },
    'github-updates.sys.mjs': { GitHubUpdates: { info: () => ({ currentVersion: version, downloaded: { version: '0.7.12' } }),
      async prepareInstall() { events.push('verify'); fail('verify'); return verifiedPath; } } },
    'setup.sys.mjs': await import('../browser/modules/setup.sys.mjs'),
    'offline-update.sys.mjs': await import('../browser/modules/offline-update.sys.mjs'),
  };
  const scope = {
    Services: services, ChromeUtils: { importESModule: url => modules[url.split('/').at(-1)] },
    Ci: { nsIFilePicker: { modeOpen: 0, returnOK: 0, returnCancel: 1 }, nsIAppStartup: { eAttemptQuit: 2 } },
    Cc: {
      '@mozilla.org/file/local;1': { createInstance: () => ({
        initWithPath(path) { this.path = path; },
      }) },
      '@mozilla.org/filepicker;1': { createInstance: () => picker },
      '@mozilla.org/process/util;1': { createInstance: () => ({
        init(helper) { events.push(helper.path); fail('init'); },
        runwAsync(args, count, observer, weak) {
          events.push([...args]);
          if (os === 'WINNT') {
            assert.deepEqual([this.noShell, this.startHidden, count, observer, weak], [false, false, 0, null, false]);
            this.pid = failAt === 'process confirmation' ? 0 : 4812;
          }
          fail('runwAsync');
        },
      }) },
    },
  };
  globalThis.IOUtils = disk;
  t.after(() => { delete globalThis.IOUtils; });
  vm.runInNewContext(settings, scope);
  win.CyphraWebProtection = {info:{count:130169,updatedAt:"2026-12-25T10:00:00Z"},update:async()=>({})};
  scope.CyphraSettings.install(win);
  win.CyphraSettings.open(create());
  get('cyphra-settings-tab-updates').click();
  assert.equal(get('cyphra-settings-updates').hidden, false);
  const update = get('cyphra-install-update');
  return {
    root, events, prompts, update, logs, verifiedPath,
    async installGitHub() {
      const button = get('cyphra-github-install');
      assert.equal(button.disabled, isPrivate);
      button.click();
      await new Promise(resolve => setImmediate(resolve));
      assert.equal(button.disabled, isPrivate);
      return get('cyphra-settings-status').textContent;
    },
    choose(name, data = installer()) {
      if (!name) return this.select(null);
      assert.equal(basename(name), name);
      const path = join(root, name);
      if (data !== null) writeFileSync(path, data);
      return this.select(path);
    },
    async select(path, timeout = 5000) {
      picker.file = path ? new File(path) : null;
      update.click();
      await new Promise(resolve => setImmediate(resolve));
      if (!isPrivate) await t.waitFor(() => assert.equal(update.disabled, false), { interval: 5, timeout });
      return get('cyphra-settings-status').textContent;
    },
  };
}

test('Settings GitHub install starts the verified Windows executable before requesting quit', async t => {
  const ui = await panel(t, { version: '0.7.11' });
  await ui.installGitHub();
  assert.deepEqual(ui.events, ['verify', ui.verifiedPath, [], 'quit']);
  assert.match(ui.logs.join(' '), /Launch request accepted/);
  assert.ok(!ui.logs.join(' ').includes(ui.root));
});

for (const failAt of ['init', 'runwAsync']) {
  test('Settings GitHub install stays open on Windows ' + failAt + ' failure', async t => {
    const ui = await panel(t, { failAt });
    const status = await ui.installGitHub();
    assert.match(status, /Could not start the Windows installer/);
    assert.deepEqual(ui.events, ['verify', ui.verifiedPath, ...(failAt === 'init' ? [] : [[]])]);
    assert.ok(ui.logs.includes('[Cyphra Windows update] ' + failAt + ' failed nsresult=123'));
    assert.ok(!(status + ui.logs.join(' ')).includes(ui.root));
  });
}

test('Settings GitHub install remains open if Windows reports no installer process', async t => {
  const ui = await panel(t, { failAt: 'process confirmation' });
  assert.match(await ui.installGitHub(), /Could not start the Windows installer/);
  assert.deepEqual(ui.events, ['verify', ui.verifiedPath, []]);
  assert.match(ui.logs.join(' '), /process confirmation failed/);
});

test('Settings GitHub install stops before launch on verification failure', async t => {
  const ui = await panel(t, { failAt: 'verify' });
  await ui.installGitHub();
  assert.deepEqual(ui.events, ['verify']);
});

test('Settings disables GitHub install in private windows', async t => {
  const ui = await panel(t, { isPrivate: true });
  await ui.installGitHub();
  assert.deepEqual(ui.events, []);
});

test('Settings → Updates refuses wrong files and downgrades before closing the browser', async t => {
  const ui = await panel(t);
  for (const name of [packageName('0.7.2'), packageName('0.07.4'), packageName('0.7.4', 'linux-x64.tar.gz'),
    packageName('0.7.4') + '.zip', packageName('0.7.4', 'win-x64.zip'), packageName('0.7.4', 'arm64.exe'),
    (EDITION.id === 'home' ? 'Cyphra' : 'Cyphra-Home') + '-0.7.4-win-x64.exe']) {
    const error = await ui.choose(name);
    assert.deepEqual(ui.events.splice(0), ['picker'], name);
    assert.ok(error, name);
  }
  assert.equal(ui.prompts.length, 0);
});

test('a standalone installer asks for confirmation with Cancel as the default', async t => {
  const ui = await panel(t, { confirm: () => false });
  await ui.choose(null);
  assert.deepEqual(ui.events.splice(0), ['picker']);
  assert.equal(ui.prompts.length, 0);
  assert.match(await ui.choose(packageName('0.7.4')), /canceled/i);
  assert.deepEqual(ui.events, ['picker']);
  const [dialog] = ui.prompts;
  assert.match(dialog.title, /^Install .* 0\.7\.4\?$/);
  assert.match(dialog.body, /could not verify the publisher/);
  assert.ok(dialog.body.includes(digest(installer())));
  assert.ok(dialog.flags & (1 << 24));
});

test('same-version repair verifies a matching checksum without claiming a signature', async t => {
  const ui = await panel(t);
  const name = packageName('0.7.3'), data = installer();
  writeFileSync(join(ui.root, name + '.sha256'), digest(data) + '  ' + name + '\r\n');
  await ui.choose(name, data);
  assert.deepEqual(ui.events, ['picker', join(ui.root, name), [], 'quit']);
  assert.match(ui.prompts[0].title, /^Reinstall /);
  assert.match(ui.prompts[0].body, /checksum matches.*could not verify the publisher/);
});

test('the offline picker rejects mismatched, truncated and linked files', async t => {
  const ui = await panel(t);
  const name = packageName('0.7.4'), hashFile = join(ui.root, name + '.sha256');
  for (const data of ['', 'not a Windows installer', 'MZ', installer().fill(0xff, 60, 64), installer().fill(0, 64)]) {
    assert.ok(await ui.choose(name, data));
    assert.deepEqual(ui.events.splice(0), ['picker']);
  }
  for (const text of ['', 'x'.repeat(513), digest('wrong') + '  ' + name, digest(installer()) + '  other.exe']) {
    writeFileSync(hashFile, text);
    assert.ok(await ui.choose(name));
    assert.deepEqual(ui.events.splice(0), ['picker']);
  }
  if (process.platform !== 'win32') {
    rmSync(hashFile);
    symlinkSync(name, hashFile);
    assert.ok(await ui.choose(name));
    rmSync(hashFile);
    symlinkSync(name, join(ui.root, packageName('0.7.5')));
    assert.ok(await ui.choose(packageName('0.7.5'), null));
    assert.deepEqual(ui.events, ['picker', 'picker']);
  }
  assert.equal(ui.prompts.length, 0);
});

test('a matching checksum cannot override a broken or unrelated signed manifest', async t => {
  const ui = await panel(t);
  const name = packageName('0.7.4'), data = installer();
  const signed = JSON.parse(await readFile(new URL('./fixtures/signed-update.json', import.meta.url)));
  const tampered = { ...signed, signature: (signed.signature[0] === 'A' ? 'B' : 'A') + signed.signature.slice(1) };
  writeFileSync(join(ui.root, name + '.sha256'), digest(data) + '  ' + name);
  for (const input of ['{', JSON.stringify(tampered), JSON.stringify(signed)]) {
    writeFileSync(join(ui.root, 'cyphra-update.json'), input);
    assert.ok(await ui.choose(name, data));
    assert.deepEqual(ui.events.splice(0), ['picker']);
  }
  assert.equal(ui.prompts.length, 0);
});

test('replacing the package with different bytes during confirmation cancels launch', async t => {
  const ui = await panel(t, { confirm(file) { writeFileSync(file.path, installer('newer')); return true; } });
  assert.match(await ui.choose(packageName('0.7.4'), installer('older')), /changed/);
  assert.deepEqual(ui.events, ['picker']);
  assert.equal(ui.prompts.length, 1);
});

test('private windows cannot open the offline picker', async t => {
  const ui = await panel(t, { isPrivate: true });
  assert.equal(ui.update.disabled, true);
  await ui.choose(packageName('0.7.4'));
  assert.deepEqual(ui.events, []);
  assert.equal(ui.prompts.length, 0);
});

test('Linux offline install invokes the installed helper with the selected archive and waits for close', async t => {
  const ui = await panel(t, { os: 'Linux' });
  assert.ok(await ui.choose(packageName('0.7.4')));
  assert.deepEqual(ui.events.splice(0), ['picker']);
  const name = packageName('0.7.4', 'linux-x64.tar.gz');
  await ui.choose(name, Buffer.from([31,139,8,0,0,0,0,0,0,3]));
  const app = join(ui.root, 'Installed Cyphra');
  assert.deepEqual(ui.events, ['picker', join(app, 'cyphra-update'),
    ['--archive', join(ui.root, name), '--install', app, '--wait-for-close'], 'quit']);
});

// Optional read-only check for a real installer. Never pass this path to the
// fixture writer, OS shell or updater. Require independent release metadata.
if (process.env.CYPHRA_TEST_OFFLINE_PACKAGE) {
  test('Settings checks a supplied local release through the offline button', async t => {
    const path = resolve(process.env.CYPHRA_TEST_OFFLINE_PACKAGE);
    const os = path.endsWith('.exe') ? 'WINNT' : 'Linux';
    const version = basename(path).match(/-(\d+\.\d+\.\d+)-/)?.[1];
    assert.ok(version);
    const ui = await panel(t, { os, version });
    const status = await ui.select(path, 60000);
    assert.equal(ui.events.at(-1), 'quit', status);
    assert.equal(ui.prompts.length, 1);
    const signed = existsSync(join(dirname(path), 'cyphra-update.json'));
    assert.match(ui.prompts[0].body, signed ? /verified the signed release/ : /checksum matches.*could not verify the publisher/);
    assert.match(ui.prompts[0].title, /^Reinstall /);
  });
}
