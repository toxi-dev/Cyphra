/* MPL-2.0. No profile, DNS or external requests. */
import test from 'node:test';
import assert from 'node:assert/strict';
import vm from 'node:vm';
import { readFileSync } from 'node:fs';
import * as policy from '../browser/modules/news-policy.sys.mjs';

function fixtures() {
  const calls = [];
  let response;
  let cache;
  const source = readFileSync(new URL('../browser/modules/news.sys.mjs', import.meta.url), 'utf8')
    .replace(/^import .*;$/gm, '').replace('export const News', 'const News');
  const news = vm.runInNewContext(source + '\nNews', {
    ...policy, AbortController, setTimeout, clearTimeout, TextDecoder,
    PathUtils: { join: () => 'synthetic-cache' },
    IOUtils: {
      stat: async () => ({ size: 0 }), readJSON: async () => cache,
      writeJSON: async (_, data) => { cache = data; }, setPermissions: async () => {},
    },
    fetch: async (url, options) => {
      calls.push({url, options});
      if (!response) throw new Error('offline synthetic marker');
      return response;
    },
  });
  return { news, calls, respond: body => { response = new Response(body); } };
}

test('weather rejects invalid locations, limits reads and distinguishes zero from empty', async () => {
  const { news, calls, respond } = fixtures();
  for (const city of ['', '1.2,3.4', 'a/b', 'a?key=fixture', 'a@b.test', 'London\nParis']) {
    assert.equal(await news.weather(city), null);
  }
  assert.equal(calls.length, 0);
  respond('{}');
  assert.equal(await news.weather('New York'), null);
  respond('{"current_condition":[{"temp_C":"0"}]}');
  const loading = news.weather('New York');
  const target = 'https://wttr.in/New%20York?format=j1';
  assert.equal(news.isActiveFeedRequest(target, 'GET'), true);
  assert.equal(news.isActiveFeedRequest(target, 'POST'), false);
  assert.equal(await loading, 0);
  assert.equal(news.isActiveFeedRequest(target, 'GET'), false);
  respond(' '.repeat(policy.MAX_FEED_BYTES + 1));
  await assert.rejects(news.weather('New York'));
  for (const { url, options } of calls) {
    assert.equal(url, target);
    assert.equal(options.credentials, 'omit');
    assert.equal(options.referrerPolicy, 'no-referrer');
    assert.equal(options.redirect, 'error');
  }
});

test('one publisher per refresh, no private fetch, scoped cache and generic failure', async () => {
  const { news, calls, respond } = fixtures();
  await assert.rejects(news.refresh({isPrivate:true,provider:'ncsc'}));
  await assert.rejects(news.refresh({isPrivate:false,provider:'unknown'}));
  await assert.rejects(news.refresh({isPrivate:false,provider:'bbc'}));
  assert.equal(calls.length, 0);
  const load = () => news.refresh({isPrivate:false,provider:'ncsc'});
  const offline = await load();
  assert.equal(offline.articles.length, 0);
  assert.equal(offline.errors.length, 1);
  assert.doesNotMatch(JSON.stringify(offline), /synthetic marker/);
  respond('<rss><item><title>Fixture</title><link>https://www.ncsc.gov.uk/news/test</link></item></rss>');
  assert.equal((await load()).articles[0].title, 'Fixture');
  assert.equal((await news.state('cisa')).articles.length, 0);
  respond('<rss></rss>');
  const empty = await load();
  assert.equal(empty.errors.length, 1);
  assert.equal(empty.articles[0].title, 'Fixture');
  assert.equal(calls.length, 3);
  assert.ok(calls.every(call => call.url === 'https://www.ncsc.gov.uk/api/1/services/v1/all-rss-feed.xml'));
});
