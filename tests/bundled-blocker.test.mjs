// MPL-2.0. Exercise the shipped blocker without npm, Gecko or network access.
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import vm from 'node:vm';
import { compileFilterLists, evaluateRequest } from '../browser/modules/privacy.sys.mjs';

function verified(path, hash) {
  const data = readFileSync(new URL('../browser/' + path, import.meta.url));
  assert.equal(createHash('sha256').update(data).digest('hex'), hash, path);
  return data;
}

test('bundled snapshot and refreshed lists block analytics and allow ordinary scripts', () => {
  const { files, engine } = JSON.parse(readFileSync(new URL('../browser/filters/manifest.json', import.meta.url)));
  const bundle = verified('vendor/adblock.js', engine.bundleSHA256);
  const api = vm.runInNewContext(bundle.toString() + '\nCyphraAdblock', { TextEncoder, TextDecoder, URL, Uint8Array });
  const snapshot = api.FiltersEngine.deserialize(verified('filters/engine.bin', engine.sha256));
  const lists = files.map(file => verified('filters/' + file.name, file.sha256).toString());
  const { replacement, count } = compileFilterLists(lists, api);
  assert.ok(count >= 50000);
  for (const engine of [snapshot, replacement]) {
    const decide = url => evaluateRequest({
      url, type: 'script', topURL: 'https://example.org/', mode: 'standard',
    }, { engine, Request: api.Request, getSiteKey: host => host.replace(/^www\./, '') });
    assert.equal(decide('https://example.org/ads/cbr.js'), 'filter');
    assert.equal(decide('https://www.google-analytics.com/analytics.js'), 'telemetry');
    assert.equal(decide('https://example.org/main.js'), null);
  }
});
