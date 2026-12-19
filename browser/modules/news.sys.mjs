/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. https://mozilla.org/MPL/2.0/ */
import { broadCity, NEWS_FEEDS, MAX_FEED_BYTES, parseNewsFeed, normalizeNewsCache } from './news-policy.sys.mjs';
import { setTimeout, clearTimeout } from 'resource://gre/modules/Timer.sys.mjs';

const activeRequests = new Map();
let cachePromise;
let refreshPromise;
let lastErrors = [];
const cachePath = () => PathUtils.join(PathUtils.profileDir, 'cyphra-news.json');
async function readCache() {
  if (!cachePromise) cachePromise = (async () => {
    try {
      if ((await IOUtils.stat(cachePath())).size > MAX_FEED_BYTES) return normalizeNewsCache(null);
      return normalizeNewsCache(await IOUtils.readJSON(cachePath()));
    } catch { return normalizeNewsCache(null); }
  })();
  return cachePromise;
}
async function request(feed) {
  const controller = new AbortController();
  const timeout = setTimeout(() => controller.abort(), 12000);
  activeRequests.set(feed.url, (activeRequests.get(feed.url) || 0) + 1);
  try {
    const response = await fetch(feed.url, {
      method: 'GET', credentials: 'omit', redirect: 'error', cache: 'no-store', referrerPolicy: 'no-referrer', signal: controller.signal,
      headers: { Accept: feed.id ? 'application/rss+xml, text/xml;q=0.9, application/xml;q=0.8' : 'application/json' },
    });
    if (!response.ok) throw new Error(`HTTP ${response.status}`);
    if (Number(response.headers.get('content-length')) > MAX_FEED_BYTES) throw new Error('The feed is too large.');
    if (!response.body) throw new Error('The publisher returned an empty response.');
    const reader = response.body.getReader();
    const decoder = new TextDecoder('utf-8', { fatal: true });
    let bytes = 0;
    let xml = '';
    while (true) {
      const { value, done } = await reader.read();
      if (done) break;
      bytes += value.byteLength;
      if (bytes > MAX_FEED_BYTES) { await reader.cancel(); throw new Error('The feed is too large.'); }
      xml += decoder.decode(value, { stream: true });
    }
    xml += decoder.decode();
    return feed.id ? parseNewsFeed(xml, feed.id) : JSON.parse(xml);
  } finally {
    clearTimeout(timeout);
    const left = (activeRequests.get(feed.url) || 1) - 1;
    if (left) activeRequests.set(feed.url, left); else activeRequests.delete(feed.url);
  }
}
export const News = {
  isActiveFeedRequest(url, method) { return method === 'GET' && activeRequests.has(url); },
  async weather(city) {
    const name = broadCity(city);
    if (!name) return null;
    const data = await request({ url: 'https://wttr.in/' + encodeURIComponent(name) + '?format=j1' });
    const temp = data?.current_condition?.[0]?.temp_C;
    return typeof temp === 'string' && /^-?\d{1,2}$/.test(temp) ? Number(temp) : null;
  },
  async state(provider) {
    const cache = await readCache();
    const articles = cache.articles.filter(item => item.source === provider);
    return { articles, updated: articles.length ? cache.updated : null, errors: lastErrors.filter(item => item.id === provider) };
  },
  async refresh({ isPrivate, provider }) {
    const feed = NEWS_FEEDS.find(item => item.id === provider);
    if (isPrivate !== false || !feed || refreshPromise) throw new Error('News unavailable.');
    refreshPromise = (async () => {
      try {
        const articles = await request(feed);
        const cache = normalizeNewsCache({ updated: Date.now(), articles });
        await IOUtils.writeJSON(cachePath(), cache, { tmpPath: cachePath() + '.tmp' });
        await IOUtils.setPermissions(cachePath(), 0o600);
        cachePromise = Promise.resolve(cache);
        lastErrors = [];
      } catch {
        lastErrors = [{ id: provider, source: feed.label, message: 'No new headlines available. Try again later.' }];
      }
      return this.state(provider);
    })();
    try { return await refreshPromise; } finally { refreshPromise = null; }
  },
};
